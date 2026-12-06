package campus.core;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import campus.config.AppProperties;
import campus.mqtt.MqttBridge;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 환기장치 명령. 요청·응답이 없는 Pub/Sub 위에서 "요청·응답" 을 만든다:
 *   상관 ID(cmd_id) · 타임아웃 · 멱등성(Idempotency-Key).
 *
 * 흐름 (전체 13초 안에 응답 — 계약은 15초):
 *   1. cmd 발행 (QoS 1)
 *   2. ack 를 최대 3초 기다린다 → 오면 "acked"
 *   3. 안 오면 측정값의 state 가 요청한 값이 되는지 본다 → 되면 "state_confirmed"
 *      (no-ack·slow-ack 고장: 명령은 적용됐는데 ack 만 없거나 늦은 경우)
 *   4. 13초가 지나도 확인 못 하면 "failed"
 * 재전송은 하지 않는다. 같은 Idempotency-Key 로 다시 오면 저장해 둔 같은 응답을 돌려준다.
 */
@Service
public class CommandService {

    public record Result(String cmdId, String result, String state) {
    }

    private record Entry(long at, CompletableFuture<Result> future) {
    }

    private static final long IDEMPOTENCY_TTL_MS = 10 * 60_000L;

    private final AppProperties props;
    private final MqttBridge bridge;
    private final ObjectMapper mapper;
    private final Map<String, Entry> idempotent = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<JsonNode>> pending = new ConcurrentHashMap<>();

    public CommandService(AppProperties props, MqttBridge bridge, ObjectMapper mapper) {
        this.props = props;
        this.bridge = bridge;
        this.mapper = mapper;
    }

    public Result execute(DeviceState dev, String action, String key) throws Exception {
        if (key == null || key.isBlank()) {
            return run(dev, action);
        }
        String k = dev.id + "|" + key;
        while (true) {
            Entry mine = new Entry(System.currentTimeMillis(), new CompletableFuture<>());
            Entry prev = idempotent.putIfAbsent(k, mine);
            if (prev == null) {
                try {
                    Result r = run(dev, action);
                    mine.future().complete(r);
                    return r;
                } catch (Exception e) {
                    idempotent.remove(k, mine);
                    mine.future().completeExceptionally(e);
                    throw e;
                }
            }
            if (System.currentTimeMillis() - prev.at() > IDEMPOTENCY_TTL_MS) {
                idempotent.remove(k, prev); // 10분이 지난 키는 새 요청으로 본다
                continue;
            }
            try {
                // 같은 키의 요청이 아직 진행 중이면 그 결과를 같이 기다린다 (MQTT 를 또 보내지 않는다)
                return prev.future().get(20, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                idempotent.remove(k, prev); // 앞 요청이 예외로 끝났으면 다시 시도할 수 있게 한다
            } catch (TimeoutException e) {
                throw new IllegalStateException("앞선 같은 키 요청이 끝나지 않았습니다");
            }
        }
    }

    private Result run(DeviceState dev, String action) throws Exception {
        String cmdId = "c-" + UUID.randomUUID().toString().substring(0, 8);
        CompletableFuture<JsonNode> ackFuture = new CompletableFuture<>();
        pending.put(cmdId, ackFuture);
        try {
            long t0 = System.currentTimeMillis();
            String topic = bridge.prefix() + "/" + dev.room + "/vent/" + dev.id + "/cmd";
            String payload = mapper.writeValueAsString(Map.of("cmd_id", cmdId, "action", action));
            if (!bridge.publish(topic, payload, 1)) {
                return new Result(cmdId, "failed", dev.ventState);
            }
            JsonNode ack = waitAck(ackFuture, props.ackWaitMs());
            if (ack != null) {
                return fromAck(cmdId, ack, action, dev);
            }
            long deadline = t0 + props.commandDeadlineMs();
            while (System.currentTimeMillis() < deadline) {
                if (confirmed(dev, action)) {
                    return new Result(cmdId, "state_confirmed", action);
                }
                ack = waitAck(ackFuture, 100);
                if (ack != null) {
                    return fromAck(cmdId, ack, action, dev);
                }
            }
            return new Result(cmdId, "failed", dev.ventState);
        } finally {
            pending.remove(cmdId);
        }
    }

    private static JsonNode waitAck(CompletableFuture<JsonNode> f, long ms) throws InterruptedException {
        try {
            return f.get(ms, TimeUnit.MILLISECONDS);
        } catch (TimeoutException | ExecutionException e) {
            return null;
        }
    }

    private static Result fromAck(String cmdId, JsonNode ack, String action, DeviceState dev) {
        String result = ack.path("result").asText("");
        if (result.equals("ok")) {
            return new Result(cmdId, "acked", ack.path("state").asText(action));
        }
        return new Result(cmdId, "failed", dev.ventState); // rejected 등
    }

    /** 최근(60초 안)에 받은 vent 측정값의 state 가 요청한 값이면 켜진/꺼진 것이 확인된 것이다. */
    private static boolean confirmed(DeviceState dev, String action) {
        return action.equals(dev.ventState)
                && System.currentTimeMillis() - dev.ventStateAt < 60_000;
    }

    /** MessageProcessor 가 ack 를 받으면 기다리는 요청에 넘긴다. 이미 끝난 요청의 늦은 ack 는 버린다. */
    public void onAck(String cmdId, JsonNode ack) {
        CompletableFuture<JsonNode> f = pending.get(cmdId);
        if (f != null) {
            f.complete(ack);
        }
    }

    @Scheduled(fixedDelay = 60_000)
    void cleanup() {
        long now = System.currentTimeMillis();
        idempotent.entrySet().removeIf(e -> now - e.getValue().at() > IDEMPOTENCY_TTL_MS);
    }
}

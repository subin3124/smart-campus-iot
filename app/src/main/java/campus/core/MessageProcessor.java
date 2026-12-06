package campus.core;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import campus.core.DbWriter.WriteItem;
import campus.mqtt.MqttBridge;
import campus.mqtt.MqttBridge.Inbound;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 받은 메시지를 처리하는 파이프라인 (스레드 하나):
 *
 *   큐 → 토픽 해석 → 검증 → 중복 제거 → 상태 갱신 → 경보 → SSE → DB 쓰기 큐
 *
 * 한 스레드가 순서대로 처리하므로 기기별 seq·중복·구간 상태를 잠금 없이 다룰 수 있다.
 * 느린 일(DB 쓰기, SSE 전송)은 각자의 스레드로 넘긴다.
 */
@Component
public class MessageProcessor implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(MessageProcessor.class);

    private final MqttBridge bridge;
    private final DeviceRegistry registry;
    private final StatusMonitor status;
    private final AlertEngine alerts;
    private final SseHub sse;
    private final DbWriter writer;
    private final Stats stats;
    private final CommandService commands;
    private final ObjectMapper mapper;
    /** JSON 뒤에 쓰레기가 붙은 것도 깨진 메시지로 보기 위한 엄격한 매퍼 */
    private final ObjectMapper strict;
    private final String prefix;
    private volatile boolean running = true;
    private Thread thread;

    public MessageProcessor(MqttBridge bridge, DeviceRegistry registry, StatusMonitor status,
                            AlertEngine alerts, SseHub sse, DbWriter writer, Stats stats,
                            CommandService commands, ObjectMapper mapper) {
        this.bridge = bridge;
        this.registry = registry;
        this.status = status;
        this.alerts = alerts;
        this.sse = sse;
        this.writer = writer;
        this.stats = stats;
        this.commands = commands;
        this.mapper = mapper;
        this.strict = mapper.copy().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.prefix = bridge.prefix();
    }

    @PostConstruct
    void start() {
        thread = new Thread(this, "processor");
        thread.setDaemon(true);
        thread.start();
    }

    @PreDestroy
    void stop() {
        running = false;
    }

    @Override
    public void run() {
        BlockingQueue<Inbound> q = bridge.queue();
        while (running) {
            try {
                Inbound in = q.poll(500, TimeUnit.MILLISECONDS);
                if (in != null) {
                    handle(in);
                }
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                // 메시지 하나가 이상해도 처리 스레드는 계속 돈다
                log.warn("메시지 처리 오류", e);
            }
        }
    }

    private void handle(Inbound in) {
        String topic = in.topic();
        if (!topic.startsWith(prefix + "/")) {
            return;
        }
        // <prefix>/<방>/<종류>/<기기>[/status|/cmd|/ack]
        String[] p = topic.substring(prefix.length() + 1).split("/");
        if (p.length == 3) {
            data(p[0], p[1], p[2], in);
        } else if (p.length == 4) {
            switch (p[3]) {
                case "status" -> status(p[0], p[1], p[2], in);
                case "ack" -> ack(in);
                default -> { /* cmd: 우리가 보낸 명령이 되돌아온 것 */ }
            }
        }
    }

    private void data(String topicRoom, String kind, String device, Inbound in) {
        if (!Validator.KINDS.contains(kind)) {
            return;
        }
        stats.received.incrementAndGet();
        Validator.Parsed m = Validator.parse(strict, in.payload(), kind);
        if (m == null) {
            stats.invalid.incrementAndGet(); // 버린다: 저장·경보·SSE 어디에도 쓰지 않는다
            return;
        }
        DeviceState d = registry.getOrCreate(device, kind, m.room() != null ? m.room() : topicRoom);
        if (m.room() != null) {
            d.room = m.room();
        }

        // 시뮬레이터가 다시 시작하면 seq 가 1 부터 다시 시작한다 → 옛 기록을 비우고 새로 쌓는다
        if (m.seq() == 1 && d.maxSeq > 1) {
            writer.enqueue(new WriteItem.PurgeDevice(device));
            d.recent.clear();
            d.maxSeq = 0;
            stats.simRestarts.incrementAndGet();
        }
        // 중복 제거: 같은 (기기, seq) 는 한 번만. (DB 의 UNIQUE 제약이 마지막 안전망)
        if (d.recent.put(m.seq(), Boolean.TRUE) != null) {
            stats.duplicate.incrementAndGet();
            return;
        }
        d.maxSeq = Math.max(d.maxSeq, m.seq());
        stats.accepted.incrementAndGet();

        long now = in.recvMs();
        d.lastSeen = now;
        if ("vent".equals(kind)) {
            d.ventState = m.data().path("state").asText();
            d.ventStateAt = now;
        }
        status.emitIfChanged(d, now);
        alerts.onData(d, m.data(), now);

        if (!"imu".equals(kind)) { // imu 는 초당 5건이라 SSE 로는 보내지 않는다 (계약상 생략 가능)
            ObjectNode n = mapper.createObjectNode();
            n.put("device_id", device);
            n.put("seq", m.seq());
            n.put("ts", m.ts());
            n.set("data", m.data());
            sse.broadcast("reading", n.toString());
        }
        writer.enqueue(new WriteItem.Row(device, m.seq(), m.ts(), now, m.data().toString()));
    }

    private void status(String topicRoom, String kind, String device, Inbound in) {
        if (!Validator.KINDS.contains(kind)) {
            return;
        }
        String s = new String(in.payload(), StandardCharsets.UTF_8).trim();
        if (!s.equals("online") && !s.equals("offline")) {
            return;
        }
        DeviceState d = registry.getOrCreate(device, kind, topicRoom);
        d.statusMsg = s;
        if (s.equals("online")) {
            d.onlineSince = in.recvMs();
        }
        status.emitIfChanged(d, in.recvMs());
    }

    private void ack(Inbound in) {
        try {
            JsonNode n = strict.readTree(in.payload());
            if (n != null && n.hasNonNull("cmd_id")) {
                commands.onAck(n.get("cmd_id").asText(), n);
            }
        } catch (Exception e) {
            // 깨진 ack 는 무시한다
        }
    }
}

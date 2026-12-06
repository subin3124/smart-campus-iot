package campus.core;

import java.util.Map;
import java.util.UUID;

import campus.core.DbWriter.WriteItem;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

/**
 * 경보 규칙 (API 계약 5절). 핵심은 "경보 1건 = 구간(episode) 1개" 이다.
 *
 * 조건을 만족하는 메시지마다 경보를 만들면 같은 이상 상황에서 수백 건이 쏟아진다.
 * 그래서 기기마다 구간 상태를 기억한다:
 *   없음 ──조건 만족──▶ 진행 중(경보 1건 발생) ──조건 불만족──▶ 끝남
 *   끝남 ──60초 안에 다시 만족──▶ 같은 구간으로 이어 봄 (경보 없음)
 *   끝남 ──60초가 지난 뒤 만족──▶ 새 구간 (경보 1건)
 * 시각은 모두 서버가 메시지를 받은 시각이다 (기기 ts 는 어긋날 수 있다).
 */
@Component
public class AlertEngine {

    private static final long MERGE_GAP_MS = 60_000;
    private static final long DOOR_OPEN_LONG_MS = 120_000;
    private static final Map<String, String> ALERT_OF = Map.of(
            "env", "overheat", "co2", "co2_high", "power", "overload",
            "occupancy", "over_capacity", "imu", "fall");

    private final DbWriter writer;
    private final SseHub sse;
    private final ObjectMapper mapper;
    private final DeviceRegistry registry;

    public AlertEngine(DbWriter writer, SseHub sse, ObjectMapper mapper, DeviceRegistry registry) {
        this.writer = writer;
        this.sse = sse;
        this.mapper = mapper;
        this.registry = registry;
    }

    /** 검증을 통과한 데이터 메시지 하나를 규칙에 대 본다. */
    public synchronized void onData(DeviceState d, JsonNode data, long now) {
        if ("door".equals(d.type)) {
            if ("open".equals(data.path("state").asText())) {
                if (d.doorOpenedAt == 0) {
                    d.doorOpenedAt = now;
                    d.doorAlerted = false;
                }
            } else {
                d.doorOpenedAt = 0;
                d.doorAlerted = false;
            }
            return;
        }
        String type = ALERT_OF.get(d.type);
        if (type == null) {
            return;
        }
        String detail = detect(d.type, data);
        if (detail != null) {
            if (d.episode == 1) {
                return; // 같은 구간 — 경보를 또 내지 않는다
            }
            if (d.episode == 2 && now - d.episodeClosedAt <= MERGE_GAP_MS) {
                d.episode = 1; // 60초 안의 재발 — 같은 구간으로 이어 본다
                return;
            }
            d.episode = 1;
            raise(d, type, now, detail);
        } else if (d.episode == 1) {
            d.episode = 2;
            d.episodeClosedAt = now;
        }
    }

    /** 1초마다 호출. 문이 열린 채 120초가 지났는지는 메시지가 오지 않아도(문은 이벤트 때만 발행) 시계로 본다. */
    public synchronized void tick(long now) {
        for (DeviceState d : registry.all()) {
            if ("door".equals(d.type) && d.doorOpenedAt > 0 && !d.doorAlerted
                    && now - d.doorOpenedAt >= DOOR_OPEN_LONG_MS) {
                d.doorAlerted = true;
                raise(d, "door_open_long", d.doorOpenedAt + DOOR_OPEN_LONG_MS, "문이 120초 넘게 열려 있음");
            }
        }
    }

    private void raise(DeviceState d, String type, long startedAt, String message) {
        long now = System.currentTimeMillis();
        String id = "a-" + UUID.randomUUID().toString().substring(0, 8);
        writer.enqueue(new WriteItem.AlertItem(id, type, d.id, d.room, startedAt, now, message));
        ObjectNode n = mapper.createObjectNode();
        n.put("alert_id", id);
        n.put("type", type);
        n.put("device_id", d.id);
        n.put("room", d.room);
        n.put("started_at", startedAt);
        n.put("created_at", now);
        n.put("message", message);
        sse.broadcast("alert", n.toString());
    }

    /** 조건을 만족하면 설명 문장, 아니면 null. 필드가 없거나 숫자가 아니면 만족하지 않은 것으로 본다. */
    static String detect(String kind, JsonNode d) {
        switch (kind) {
            case "env": {
                JsonNode v = d.get("temperature");
                return Validator.isNum(v) && v.asDouble() >= 30.0
                        ? String.format("온도 %.1f°C", v.asDouble()) : null;
            }
            case "co2": {
                JsonNode v = d.get("co2");
                return Validator.isNum(v) && v.asDouble() >= 2500
                        ? "CO2 " + Math.round(v.asDouble()) + "ppm" : null;
            }
            case "power": {
                JsonNode v = d.get("power");
                return Validator.isNum(v) && v.asDouble() >= 600
                        ? "전력 " + Math.round(v.asDouble()) + "W" : null;
            }
            case "occupancy": {
                JsonNode c = d.get("count");
                JsonNode cap = d.get("capacity");
                return Validator.isNum(c) && Validator.isNum(cap) && c.asDouble() > cap.asDouble()
                        ? "인원 " + c.asLong() + "명 > 정원 " + cap.asLong() + "명" : null;
            }
            case "imu": {
                JsonNode samples = d.get("samples");
                if (samples == null || !samples.isArray()) {
                    return null;
                }
                for (JsonNode r : samples) {
                    if (r.isArray() && r.size() >= 3) {
                        double g = Math.sqrt(Math.pow(r.get(0).asDouble(), 2)
                                + Math.pow(r.get(1).asDouble(), 2) + Math.pow(r.get(2).asDouble(), 2));
                        if (g >= 2.5) {
                            return String.format("낙상 의심 (가속도 %.1fg)", g);
                        }
                    }
                }
                return null;
            }
            default:
                return null;
        }
    }
}

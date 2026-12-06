package campus.core;

import java.io.IOException;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 입력 검증 (API 계약 4절). 저장·경보·SSE 에 쓰기 전에 거른다.
 * 브로커는 깨진 메시지도 그대로 전달하므로 걸러 내는 일은 앱의 몫이다.
 */
public final class Validator {

    public static final Set<String> KINDS =
            Set.of("env", "co2", "occupancy", "door", "power", "imu", "vent");

    /** data 안의 이 이름의 값은 숫자여야 하고 범위 안에 있어야 한다. */
    private static final Map<String, double[]> RANGES = Map.of(
            "temperature", new double[]{-40, 85},
            "humidity", new double[]{0, 100},
            "co2", new double[]{0, 10000},
            "count", new double[]{0, 1000},
            "capacity", new double[]{0, 1000},
            "power", new double[]{0, 20000},
            "energy", new double[]{0, Double.MAX_VALUE});

    /** 검증을 통과한 메시지. room 은 payload 에 있을 때만 (없으면 null). */
    public record Parsed(long seq, long ts, JsonNode data, String room) {
    }

    private Validator() {
    }

    /**
     * 통과하면 Parsed, 하나라도 걸리면 null.
     * strict 매퍼는 JSON 뒤에 쓰레기가 붙은 것도 거부하도록 만든 것이다.
     */
    public static Parsed parse(ObjectMapper strict, byte[] payload, String kind) {
        JsonNode n;
        try {
            n = strict.readTree(payload);
        } catch (IOException e) {
            return null;
        }
        if (n == null || !n.isObject()) {
            return null;
        }
        JsonNode device = n.get("device_id");
        JsonNode seq = n.get("seq");
        JsonNode ts = n.get("ts");
        JsonNode data = n.get("data");
        if (device == null || seq == null || ts == null || data == null) {
            return null;
        }
        if (!data.isObject() || !seq.isIntegralNumber() || !isNum(ts)) {
            return null;
        }
        if (!validData(kind, data)) {
            return null;
        }
        String room = n.path("room").isTextual() ? n.get("room").asText() : null;
        return new Parsed(seq.asLong(), ts.asLong(), data, room);
    }

    static boolean isNum(JsonNode v) {
        return v != null && v.isNumber() && Double.isFinite(v.asDouble());
    }

    static boolean validData(String kind, JsonNode data) {
        switch (kind) {
            case "door":
                return oneOf(data.get("state"), "open", "closed");
            case "vent":
                return oneOf(data.get("state"), "on", "off");
            case "imu":
                return validImu(data.get("samples"));
            default:
                if (data.isEmpty()) {
                    return false;
                }
                var it = data.fields();
                while (it.hasNext()) {
                    var f = it.next();
                    double[] range = RANGES.get(f.getKey());
                    if (range == null) {
                        continue;
                    }
                    JsonNode v = f.getValue();
                    if (!isNum(v) || v.asDouble() < range[0] || v.asDouble() > range[1]) {
                        return false;
                    }
                }
                return true;
        }
    }

    private static boolean oneOf(JsonNode v, String a, String b) {
        return v != null && v.isTextual() && (v.asText().equals(a) || v.asText().equals(b));
    }

    /** 샘플 1개 이상, 각 샘플은 6개 이상의 숫자: 가속도(앞 3개) |값| ≤ 16, 자이로(뒤 3개) |값| ≤ 2000 */
    private static boolean validImu(JsonNode samples) {
        if (samples == null || !samples.isArray() || samples.isEmpty()) {
            return false;
        }
        for (JsonNode row : samples) {
            if (!row.isArray() || row.size() < 6) {
                return false;
            }
            for (int i = 0; i < row.size(); i++) {
                JsonNode x = row.get(i);
                if (!isNum(x)) {
                    return false;
                }
                double limit = i < 3 ? 16 : 2000;
                if (i < 6 && Math.abs(x.asDouble()) > limit) {
                    return false;
                }
            }
        }
        return true;
    }
}

package campus.web;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import campus.config.AppProperties;
import campus.core.CommandService;
import campus.core.DbWriter;
import campus.core.DeviceRegistry;
import campus.core.DeviceState;
import campus.core.SseHub;
import campus.core.Stats;
import campus.core.StatusMonitor;
import campus.mqtt.MqttBridge;
import campus.store.AlertRecord;
import campus.store.AlertRepository;
import campus.store.Reading;
import campus.store.ReadingRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** API 계약(CONTRACT.md 2절)의 엔드포인트. 권한은 SecurityConfig 가 정한다. */
@RestController
@RequestMapping("/api/v1")
public class ApiController {

    public record DeviceDto(String deviceId, String type, String room, String status, Long lastSeen) {
    }

    public record ReadingDto(String deviceId, long seq, long ts, long receivedAt, JsonNode data) {
    }

    public record ReadingPage(List<ReadingDto> items, String next) {
    }

    public record CommandRequest(String action) {
    }

    private static final int DEFAULT_LIMIT = 1000;
    private static final int MAX_LIMIT = 10000;

    private final DeviceRegistry registry;
    private final StatusMonitor status;
    private final ReadingRepository readings;
    private final AlertRepository alerts;
    private final CommandService commands;
    private final SseHub sse;
    private final ObjectMapper mapper;
    private final AppProperties props;
    private final MqttBridge bridge;
    private final Stats stats;
    private final DbWriter writer;

    public ApiController(DeviceRegistry registry, StatusMonitor status, ReadingRepository readings,
                         AlertRepository alerts, CommandService commands, SseHub sse, ObjectMapper mapper,
                         AppProperties props, MqttBridge bridge, Stats stats, DbWriter writer) {
        this.registry = registry;
        this.status = status;
        this.readings = readings;
        this.alerts = alerts;
        this.commands = commands;
        this.sse = sse;
        this.mapper = mapper;
        this.props = props;
        this.bridge = bridge;
        this.stats = stats;
        this.writer = writer;
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok");
    }

    @GetMapping("/devices")
    public List<DeviceDto> devices() {
        long now = System.currentTimeMillis();
        return registry.all().stream()
                .sorted(Comparator.comparing((DeviceState d) -> d.id))
                .map(d -> new DeviceDto(d.id, d.type, d.room, status.compute(d, now),
                        d.lastSeen > 0 ? d.lastSeen : null))
                .toList();
    }

    @GetMapping("/readings")
    public ReadingPage readings(@RequestParam(name = "device_id") String deviceId,
                                @RequestParam(name = "from", required = false) Long from,
                                @RequestParam(name = "to", required = false) Long to,
                                @RequestParam(name = "limit", required = false) Integer limit,
                                @RequestParam(name = "cursor", required = false) String cursor) {
        int lim = limit == null ? DEFAULT_LIMIT : limit;
        if (lim < 1) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "limit 은 1 이상이어야 합니다");
        }
        lim = Math.min(lim, MAX_LIMIT);
        long after = -1; // seq 는 1 부터 시작한다
        if (cursor != null && !cursor.isBlank()) {
            try {
                after = Long.parseLong(cursor);
            } catch (NumberFormatException e) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "cursor 가 올바르지 않습니다");
            }
        }
        // 한 건 더 읽어 보고, 남았으면 next 커서를 준다
        List<Reading> rows = readings.page(deviceId, after,
                from == null ? Long.MIN_VALUE : from, to == null ? Long.MAX_VALUE : to, lim + 1);
        boolean more = rows.size() > lim;
        if (more) {
            rows = rows.subList(0, lim);
        }
        if (rows.isEmpty() && registry.get(deviceId) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "없는 기기입니다");
        }
        List<ReadingDto> items = rows.stream()
                .map(r -> new ReadingDto(r.getDeviceId(), r.getSeq(), r.getTs(), r.getReceivedAt(), parse(r.getData())))
                .toList();
        String next = more ? String.valueOf(rows.get(rows.size() - 1).getSeq()) : null;
        return new ReadingPage(items, next);
    }

    @GetMapping("/alerts")
    public Map<String, List<AlertRecord>> alerts(@RequestParam(name = "from", required = false) Long from,
                                                 @RequestParam(name = "to", required = false) Long to) {
        return Map.of("items", alerts.findByCreatedAtBetweenOrderByCreatedAtAsc(
                from == null ? Long.MIN_VALUE : from, to == null ? Long.MAX_VALUE : to));
    }

    /** manager 만 (SecurityConfig). viewer 는 여기 오기 전에 403. */
    @PostMapping("/devices/{id}/commands")
    public CommandService.Result command(@PathVariable("id") String id,
                                         @RequestBody CommandRequest body,
                                         @RequestHeader(name = "Idempotency-Key", required = false) String key)
            throws Exception {
        DeviceState d = registry.get(id);
        if (d == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "없는 기기입니다");
        }
        if (!"vent".equals(d.type)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "환기장치(vent)가 아닙니다");
        }
        String action = body == null ? null : body.action();
        if (!"on".equals(action) && !"off".equals(action)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "action 은 on 또는 off 입니다");
        }
        return commands.execute(d, action, key);
    }

    /** SSE. 인증은 ?token= (JwtFilter 가 처리). */
    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events() {
        return sse.subscribe();
    }

    // ── 계약에 없는 추가 기능 (화면 표시와 점검용) ──

    @GetMapping("/info")
    public Map<String, Object> info() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("student_id", props.studentId());
        m.put("topic_prefix", bridge.prefix());
        m.put("mqtt_connected", bridge.connected());
        return m;
    }

    /** 처리 개수. docker compose exec sim simctl stats 의 기기별 발행 수와 비교해 손실을 가늠한다. */
    @GetMapping("/stats")
    public Map<String, Object> stats() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("received", stats.received.get());
        m.put("invalid", stats.invalid.get());
        m.put("duplicate", stats.duplicate.get());
        m.put("accepted", stats.accepted.get());
        m.put("stored", stats.stored.get());
        m.put("write_dropped", stats.writeDropped.get());
        m.put("queue_dropped", bridge.dropped());
        m.put("write_pending", writer.pending());
        m.put("sim_restarts", stats.simRestarts.get());
        m.put("sse_clients", sse.clients());
        return m;
    }

    private JsonNode parse(String json) {
        try {
            return mapper.readTree(json);
        } catch (Exception e) {
            return NullNode.getInstance();
        }
    }
}

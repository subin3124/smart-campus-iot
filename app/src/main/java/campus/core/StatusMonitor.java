package campus.core;

import campus.config.AppProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 기기 상태 판정 (API 계약 3절).
 *
 *   offline : 마지막 …/status 가 offline (LWT — 기기가 인사 없이 끊기면 브로커가 대신 보낸다)
 *   stale   : online 인데 마지막 데이터 수신 후 30초 넘게 데이터 없음 (vent 90초, door 는 판정 안 함)
 *   online  : 그 밖
 *
 * silent 고장은 연결이 살아 있어 LWT 가 오지 않으므로, 마지막 수신 시각을 직접 재서 잡는다.
 */
@Component
public class StatusMonitor {

    private final AppProperties props;
    private final DeviceRegistry registry;
    private final SseHub sse;
    private final ObjectMapper mapper;
    private final AlertEngine alerts;

    public StatusMonitor(AppProperties props, DeviceRegistry registry, SseHub sse,
                         ObjectMapper mapper, AlertEngine alerts) {
        this.props = props;
        this.registry = registry;
        this.sse = sse;
        this.mapper = mapper;
        this.alerts = alerts;
    }

    public String compute(DeviceState d, long now) {
        if ("offline".equals(d.statusMsg)) {
            return "offline";
        }
        long limitMs;
        switch (d.type) {
            case "door":
                return "online"; // 이벤트 때만 발행하므로 오래 조용한 것이 정상이다
            case "vent":
                limitMs = props.ventStaleSeconds() * 1000L;
                break;
            default:
                limitMs = props.staleSeconds() * 1000L;
        }
        // 기준점: 마지막 데이터 수신 또는 online 을 받은 시각 중 늦은 쪽.
        // (online 로 돌아온 직후에는 옛 lastSeen 때문에 곧바로 stale 이 되면 안 된다)
        long ref = Math.max(d.lastSeen, d.onlineSince);
        if (ref > 0 && now - ref > limitMs) {
            return "stale";
        }
        return "online";
    }

    /** 상태가 바뀌었으면 SSE 로 알린다. */
    public synchronized void emitIfChanged(DeviceState d, long now) {
        String s = compute(d, now);
        if (!s.equals(d.published)) {
            d.published = s;
            ObjectNode n = mapper.createObjectNode();
            n.put("device_id", d.id);
            n.put("status", s);
            sse.broadcast("status", n.toString());
        }
    }

    /** 1초마다: 시간이 지나서 바뀌는 상태(stale)와 문 열림 시간을 확인한다. */
    @Scheduled(fixedRate = 1000)
    void tick() {
        long now = System.currentTimeMillis();
        for (DeviceState d : registry.all()) {
            emitIfChanged(d, now);
        }
        alerts.tick(now);
    }
}

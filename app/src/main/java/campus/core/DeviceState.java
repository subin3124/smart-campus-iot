package campus.core;

import java.util.LinkedHashMap;
import java.util.Map;

/** 기기 한 대의 현재 상태 (메모리). 방 이름·종류는 코드에 적지 않고 받은 메시지에서 알아낸다. */
public class DeviceState {

    public final String id;
    public final String type;
    public volatile String room;

    /** 마지막 …/status 메시지: "online" · "offline" · 아직 못 받았으면 null */
    public volatile String statusMsg;
    /** 마지막으로 online 을 받은 시각 (서버 시각). stale 계산의 기준점 중 하나 */
    public volatile long onlineSince;
    /** 마지막 데이터 수신 시각 (서버 시각). 0 이면 아직 없음 */
    public volatile long lastSeen;
    /** 마지막으로 SSE 로 알린 상태 (변할 때만 알리기 위해) */
    public volatile String published;

    /** vent 전용: 마지막으로 받은 state 와 그 시각 (명령 확인에 쓴다) */
    public volatile String ventState;
    public volatile long ventStateAt;

    // ── MessageProcessor 스레드에서만 만지는 값 ──
    public long maxSeq;
    /** 최근 seq 기억 (중복 제거). 오래된 것부터 버려 크기를 제한한다. */
    public final Map<Long, Boolean> recent = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Boolean> eldest) {
            return size() > 5000;
        }
    };

    // ── AlertEngine 이 (synchronized 로) 만지는 값 ──
    /** 0 없음 · 1 진행 중 · 2 끝남(병합 대기) */
    int episode;
    long episodeClosedAt;
    long doorOpenedAt;
    boolean doorAlerted;

    public DeviceState(String id, String type, String room) {
        this.id = id;
        this.type = type;
        this.room = room;
    }
}

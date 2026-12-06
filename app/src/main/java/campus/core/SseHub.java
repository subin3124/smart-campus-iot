package campus.core;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * SSE (Server-Sent Events) 허브. 브라우저·채점기가 /api/v1/events 에 연결해 두면 새 값이 올 때마다 밀어 준다.
 *
 * 보내는 일은 전용 스레드 하나가 맡는다. 처리 스레드가 느린 클라이언트 때문에 멈추지 않게 하기 위해서다.
 * (SSE 생성기에서 time.sleep 처럼 막는 코드를 쓰면 서버 전체가 멈춘다 — 여기서는 쓰지 않는다.)
 */
@Component
public class SseHub {

    private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
    private final ExecutorService sender = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sse-sender");
        t.setDaemon(true);
        return t;
    });

    public SseEmitter subscribe() {
        SseEmitter emitter = new SseEmitter(0L); // 0 = 시간 제한 없음
        emitters.add(emitter);
        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> emitters.remove(emitter));
        emitter.onError(e -> emitters.remove(emitter));
        // 연결 직후 주석 한 줄을 보내 헤더를 바로 내보낸다 (연결됐다는 신호)
        sender.execute(() -> send(emitter, SseEmitter.event().comment("connected")));
        return emitter;
    }

    /** event: <이름> / data: <json> / (빈 줄) 형식으로 모든 연결에 보낸다. */
    public void broadcast(String event, String json) {
        if (emitters.isEmpty()) {
            return;
        }
        sender.execute(() -> {
            for (SseEmitter e : emitters) {
                send(e, SseEmitter.event().name(event).data(json));
            }
        });
    }

    /** 15초마다 주석 줄을 보내 끊어진 연결을 찾아 정리한다 (프록시의 유휴 타임아웃 방지에도 도움). */
    @Scheduled(fixedRate = 15_000)
    void heartbeat() {
        if (emitters.isEmpty()) {
            return;
        }
        sender.execute(() -> {
            for (SseEmitter e : emitters) {
                send(e, SseEmitter.event().comment("ping"));
            }
        });
    }

    public int clients() {
        return emitters.size();
    }

    private void send(SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (Exception ex) {
            emitters.remove(emitter);
            try {
                emitter.completeWithError(ex);
            } catch (Exception ignored) {
                // 이미 닫힌 연결
            }
        }
    }
}

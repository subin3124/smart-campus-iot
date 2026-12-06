package campus.core;

import java.util.concurrent.atomic.AtomicLong;

import org.springframework.stereotype.Component;

/** 처리 개수. simctl stats 의 기기별 발행 수와 비교해 손실을 가늠하는 데 쓴다 (GET /api/v1/stats). */
@Component
public class Stats {
    public final AtomicLong received = new AtomicLong();
    public final AtomicLong invalid = new AtomicLong();
    public final AtomicLong duplicate = new AtomicLong();
    public final AtomicLong accepted = new AtomicLong();
    public final AtomicLong stored = new AtomicLong();
    public final AtomicLong writeDropped = new AtomicLong();
    public final AtomicLong simRestarts = new AtomicLong();
}

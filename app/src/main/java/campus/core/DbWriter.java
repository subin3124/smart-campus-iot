package campus.core;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import campus.config.AppProperties;
import campus.store.AlertRecord;
import campus.store.AlertRepository;
import campus.store.ReadingRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * DB 쓰기 전담 스레드.
 *
 * SQLite 는 한 번에 한 곳만 쓸 수 있으므로 쓰는 곳을 이 스레드 하나로 모은다.
 * 메시지를 큐에 모았다가 한 트랜잭션으로 묶어 저장하면 폭주(burst) 때도 따라간다.
 */
@Component
public class DbWriter {

    private static final Logger log = LoggerFactory.getLogger(DbWriter.class);

    public sealed interface WriteItem {
        record Row(String deviceId, long seq, long ts, long receivedAt, String data) implements WriteItem {
        }

        record AlertItem(String alertId, String type, String deviceId, String room,
                         long startedAt, long createdAt, String message) implements WriteItem {
        }

        record PurgeDevice(String deviceId) implements WriteItem {
        }

        record PurgeBefore(long receivedAt) implements WriteItem {
        }
    }

    private final BlockingQueue<WriteItem> queue = new LinkedBlockingQueue<>(500_000);
    private final ReadingRepository readings;
    private final AlertRepository alerts;
    private final TransactionTemplate tx;
    private final Stats stats;
    private final AppProperties props;
    private volatile boolean running = true;
    private Thread thread;

    public DbWriter(ReadingRepository readings, AlertRepository alerts, PlatformTransactionManager tm,
                    Stats stats, AppProperties props) {
        this.readings = readings;
        this.alerts = alerts;
        this.tx = new TransactionTemplate(tm);
        this.stats = stats;
        this.props = props;
    }

    public void enqueue(WriteItem item) {
        if (!queue.offer(item)) {
            stats.writeDropped.incrementAndGet();
        }
    }

    public int pending() {
        return queue.size();
    }

    @PostConstruct
    void start() {
        thread = new Thread(this::loop, "db-writer");
        thread.setDaemon(true);
        thread.start();
    }

    @PreDestroy
    void stop() throws InterruptedException {
        running = false;
        thread.join(3000);
    }

    @Scheduled(fixedDelay = 3_600_000, initialDelay = 60_000)
    void purgeOld() {
        long before = System.currentTimeMillis() - props.retentionHours() * 3_600_000L;
        enqueue(new WriteItem.PurgeBefore(before));
    }

    private void loop() {
        List<WriteItem> batch = new ArrayList<>();
        while (running || !queue.isEmpty()) {
            try {
                WriteItem first = queue.poll(200, TimeUnit.MILLISECONDS);
                if (first == null) {
                    continue;
                }
                batch.clear();
                batch.add(first);
                queue.drainTo(batch, 2000);
                flush(batch);
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                log.error("DB 쓰기 루프 오류", e);
            }
        }
    }

    /** 한 트랜잭션으로 저장한다. 잠깐 잠겨 있는 등의 오류는 세 번까지 다시 시도한다. */
    private void flush(List<WriteItem> batch) throws InterruptedException {
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                int stored = tx.execute(status -> {
                    int n = 0;
                    for (WriteItem it : batch) {
                        n += apply(it);
                    }
                    return n;
                });
                stats.stored.addAndGet(stored);
                return;
            } catch (Exception e) {
                log.warn("DB 저장 실패 ({}회째, {}건): {}", attempt, batch.size(), e.toString());
                Thread.sleep(300L * attempt);
            }
        }
        log.error("DB 저장을 포기하고 {}건을 버렸다", batch.size());
    }

    private int apply(WriteItem item) {
        return switch (item) {
            case WriteItem.Row r ->
                    readings.insertIgnoreDuplicate(r.deviceId(), r.seq(), r.ts(), r.receivedAt(), r.data());
            case WriteItem.AlertItem a -> {
                alerts.save(new AlertRecord(a.alertId(), a.type(), a.deviceId(), a.room(),
                        a.startedAt(), a.createdAt(), a.message()));
                yield 0;
            }
            case WriteItem.PurgeDevice p -> {
                readings.deleteByDevice(p.deviceId());
                yield 0;
            }
            case WriteItem.PurgeBefore p -> {
                readings.deleteOlderThan(p.receivedAt());
                yield 0;
            }
        };
    }
}

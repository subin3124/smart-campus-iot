package campus.store;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReadingRepository extends JpaRepository<Reading, Long> {

    /**
     * 저장. (device_id, seq) 가 이미 있으면 조용히 건너뛴다 (중복 제거의 안전망).
     * JPA save() 로는 "충돌하면 무시" 를 표현할 수 없어서 네이티브 쿼리를 쓴다.
     * 반환값: 실제로 들어갔으면 1, 중복이라 건너뛰었으면 0.
     */
    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO reading (device_id, seq, ts, received_at, data)
            VALUES (:deviceId, :seq, :ts, :receivedAt, :data)
            ON CONFLICT (device_id, seq) DO NOTHING
            """)
    int insertIgnoreDuplicate(@Param("deviceId") String deviceId, @Param("seq") long seq,
                              @Param("ts") long ts, @Param("receivedAt") long receivedAt,
                              @Param("data") String data);

    /** seq 오름차순 한 페이지. after 보다 큰 seq 만 (커서). */
    @Query(nativeQuery = true, value = """
            SELECT * FROM reading
            WHERE device_id = :deviceId AND seq > :after
              AND received_at >= :from AND received_at <= :to
            ORDER BY seq ASC
            LIMIT :limit
            """)
    List<Reading> page(@Param("deviceId") String deviceId, @Param("after") long after,
                       @Param("from") long from, @Param("to") long to, @Param("limit") int limit);

    /** 시뮬레이터가 다시 시작해 seq 가 1 로 돌아갔을 때 옛 기록을 지운다. */
    @Modifying
    @Query(nativeQuery = true, value = "DELETE FROM reading WHERE device_id = :deviceId")
    int deleteByDevice(@Param("deviceId") String deviceId);

    /** 보관 기간이 지난 측정값 삭제. */
    @Modifying
    @Query(nativeQuery = true, value = "DELETE FROM reading WHERE received_at < :before")
    int deleteOlderThan(@Param("before") long before);
}

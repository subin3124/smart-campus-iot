package campus.store;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 검증을 통과한 측정값 한 건. 저장은 ReadingRepository 의 네이티브 쿼리가 맡고, 이 엔티티는 조회에 쓴다. */
@Entity
@Table(name = "reading")
public class Reading {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "device_id")
    private String deviceId;

    private long seq;
    private long ts;

    @Column(name = "received_at")
    private long receivedAt;

    /** 시뮬레이터가 보낸 data 객체를 JSON 문자열 그대로 보관한다. */
    private String data;

    protected Reading() {
    }

    public String getDeviceId() {
        return deviceId;
    }

    public long getSeq() {
        return seq;
    }

    public long getTs() {
        return ts;
    }

    public long getReceivedAt() {
        return receivedAt;
    }

    public String getData() {
        return data;
    }
}

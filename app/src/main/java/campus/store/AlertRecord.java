package campus.store;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 경보 한 건 (= 구간 하나). JSON 으로 그대로 나가므로 필드 이름이 API 계약의 alerts 항목이 된다. */
@Entity
@Table(name = "alert")
public class AlertRecord {

    @Id
    @Column(name = "alert_id")
    private String alertId;

    private String type;

    @Column(name = "device_id")
    private String deviceId;

    private String room;

    @Column(name = "started_at")
    private long startedAt;

    @Column(name = "created_at")
    private long createdAt;

    private String message;

    protected AlertRecord() {
    }

    public AlertRecord(String alertId, String type, String deviceId, String room,
                       long startedAt, long createdAt, String message) {
        this.alertId = alertId;
        this.type = type;
        this.deviceId = deviceId;
        this.room = room;
        this.startedAt = startedAt;
        this.createdAt = createdAt;
        this.message = message;
    }

    public String getAlertId() {
        return alertId;
    }

    public String getType() {
        return type;
    }

    public String getDeviceId() {
        return deviceId;
    }

    public String getRoom() {
        return room;
    }

    public long getStartedAt() {
        return startedAt;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public String getMessage() {
        return message;
    }
}

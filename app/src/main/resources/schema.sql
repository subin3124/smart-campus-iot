-- 측정값. (device_id, seq) 가 같은 메시지는 한 번만 들어간다 (UNIQUE) — 중복 제거의 마지막 안전망.
CREATE TABLE IF NOT EXISTS reading (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    device_id   TEXT    NOT NULL,
    seq         INTEGER NOT NULL,
    ts          INTEGER NOT NULL,
    received_at INTEGER NOT NULL,
    data        TEXT    NOT NULL,
    UNIQUE (device_id, seq)
);

CREATE INDEX IF NOT EXISTS idx_reading_device_received ON reading (device_id, received_at);
CREATE INDEX IF NOT EXISTS idx_reading_received ON reading (received_at);

-- 경보. 구간(episode) 하나에 한 건.
CREATE TABLE IF NOT EXISTS alert (
    alert_id   TEXT    PRIMARY KEY,
    type       TEXT    NOT NULL,
    device_id  TEXT    NOT NULL,
    room       TEXT,
    started_at INTEGER NOT NULL,
    created_at INTEGER NOT NULL,
    message    TEXT
);

CREATE INDEX IF NOT EXISTS idx_alert_created ON alert (created_at);

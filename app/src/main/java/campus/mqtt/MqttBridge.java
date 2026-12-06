package campus.mqtt;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

import campus.config.AppProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 브로커와의 MQTT 연결.
 *
 * - 받은 메시지는 처리하지 않고 큐에 넣기만 한다 (콜백 스레드는 가볍게 — 검증·저장은 MessageProcessor 스레드가 한다).
 * - 구독은 연결이 (재)성립될 때마다 다시 한다. 한 번만 하면 브로커가 재시작된 뒤 메시지가 오지 않는다.
 */
@Component
public class MqttBridge {

    private static final Logger log = LoggerFactory.getLogger(MqttBridge.class);

    /** 받은 메시지 + 앱이 받은 시각(서버 시각). 시간 판정의 기준은 항상 이 시각이다. */
    public record Inbound(String topic, byte[] payload, long recvMs) {
    }

    private final AppProperties props;
    private final BlockingQueue<Inbound> queue = new LinkedBlockingQueue<>(300_000);
    private final AtomicLong dropped = new AtomicLong();
    private volatile MqttClient client;
    private volatile boolean stopping;

    public MqttBridge(AppProperties props) {
        this.props = props;
    }

    public BlockingQueue<Inbound> queue() {
        return queue;
    }

    public long dropped() {
        return dropped.get();
    }

    public boolean connected() {
        MqttClient c = client;
        return c != null && c.isConnected();
    }

    public String prefix() {
        return props.mqtt().topicPrefix();
    }

    @PostConstruct
    void start() {
        String prefix = props.mqtt().topicPrefix();
        if (prefix == null || prefix.isBlank()) {
            throw new IllegalStateException(
                    "MQTT_TOPIC_PREFIX 가 비어 있습니다. 시뮬레이터 시작 화면의 prefix(예: inu/sb863)를 환경 변수로 주세요.");
        }
        Thread t = new Thread(this::connectLoop, "mqtt-connect");
        t.setDaemon(true);
        t.start();
    }

    private void connectLoop() {
        AppProperties.Mqtt m = props.mqtt();
        String uri = "tcp://" + m.host() + ":" + m.port();
        try {
            // client_id 는 접속할 때마다 다르게 한다 (같은 id 로 두 번 붙으면 브로커가 앞의 연결을 끊는다)
            MqttClient c = new MqttClient(uri, "bridge-" + UUID.randomUUID().toString().substring(0, 8),
                    new MemoryPersistence());
            c.setTimeToWait(5000);
            c.setCallback(new MqttCallbackExtended() {
                @Override
                public void connectComplete(boolean reconnect, String serverURI) {
                    try {
                        c.subscribe(m.topicPrefix() + "/#", 1);
                        log.info("MQTT {} 구독 시작: {}/# (재연결={})", serverURI, m.topicPrefix(), reconnect);
                    } catch (MqttException e) {
                        log.error("구독 실패 — 브로커 로그의 Denied 를 확인하세요", e);
                    }
                }

                @Override
                public void connectionLost(Throwable cause) {
                    log.warn("MQTT 연결 끊김: {}", cause.toString());
                }

                @Override
                public void messageArrived(String topic, MqttMessage message) {
                    if (!queue.offer(new Inbound(topic, message.getPayload(), System.currentTimeMillis()))) {
                        dropped.incrementAndGet();
                    }
                }

                @Override
                public void deliveryComplete(IMqttDeliveryToken token) {
                }
            });
            MqttConnectOptions o = new MqttConnectOptions();
            o.setUserName(m.user());
            o.setPassword(m.password().toCharArray());
            o.setCleanSession(true);
            o.setAutomaticReconnect(true);
            o.setKeepAliveInterval(30);
            o.setConnectionTimeout(10);
            o.setMaxInflight(200);
            client = c;
            while (!stopping) {
                try {
                    c.connect(o);
                    return;
                } catch (MqttException e) {
                    log.warn("브로커({}) 접속 실패, 2초 뒤 다시 시도: {}", uri, e.getMessage());
                    Thread.sleep(2000);
                }
            }
        } catch (Exception e) {
            log.error("MQTT 시작 실패", e);
        }
    }

    /** 명령 발행 (QoS 1). 연결이 없으면 false. */
    public boolean publish(String topic, String payload, int qos) {
        MqttClient c = client;
        if (c == null || !c.isConnected()) {
            return false;
        }
        try {
            c.publish(topic, payload.getBytes(StandardCharsets.UTF_8), qos, false);
            return true;
        } catch (MqttException e) {
            log.warn("발행 실패 {}: {}", topic, e.getMessage());
            return false;
        }
    }

    @PreDestroy
    void stop() {
        stopping = true;
        MqttClient c = client;
        if (c != null) {
            try {
                if (c.isConnected()) {
                    c.disconnect(1000);
                }
                c.close();
            } catch (MqttException ignored) {
                // 종료 중이므로 무시
            }
        }
    }
}

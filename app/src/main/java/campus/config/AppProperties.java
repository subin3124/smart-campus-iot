package campus.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** application.yml 의 app.* 설정. 값은 환경 변수로 바뀐다 (compose.yaml 참고). */
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        String studentId,
        Mqtt mqtt,
        String jwtSecret,
        String viewerPassword,
        String managerPassword,
        int retentionHours,
        int staleSeconds,
        int ventStaleSeconds,
        int ackWaitMs,
        int commandDeadlineMs) {

    public record Mqtt(String host, int port, String user, String password, String topicPrefix) {
    }
}

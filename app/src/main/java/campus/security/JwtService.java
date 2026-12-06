package campus.security;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Date;

import javax.crypto.SecretKey;

import campus.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** JWT 발급·검증. 서명 키는 코드에 적지 않는다: JWT_SECRET 이 비어 있으면 시작할 때 무작위로 만든다. */
@Service
public class JwtService {

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);
    private static final long TTL_MS = 12 * 3_600_000L;

    private final SecretKey key;

    public JwtService(AppProperties props) {
        String secret = props.jwtSecret();
        byte[] bytes;
        if (secret == null || secret.isBlank()) {
            bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            log.info("JWT_SECRET 이 비어 있어 무작위 서명 키를 만들었습니다 (재시작하면 발급한 토큰은 무효가 됩니다)");
        } else {
            bytes = secret.getBytes(StandardCharsets.UTF_8);
            if (bytes.length < 32) {
                throw new IllegalStateException("JWT_SECRET 은 32바이트 이상이어야 합니다");
            }
        }
        this.key = Keys.hmacShaKeyFor(bytes);
    }

    public String issue(String username, String role) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject(username)
                .claim("role", role)
                .issuedAt(new Date(now))
                .expiration(new Date(now + TTL_MS))
                .signWith(key)
                .compact();
    }

    /** 서명·만료가 올바르면 Claims, 아니면 JwtException (또는 IllegalArgumentException). */
    public Claims parse(String token) throws JwtException {
        return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
    }
}

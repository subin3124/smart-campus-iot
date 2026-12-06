package campus.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import campus.config.AppProperties;
import campus.security.JwtService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    public record LoginRequest(String username, String password) {
    }

    /** JSON 이름은 전역 snake_case 설정으로 access_token · token_type · role 이 된다. */
    public record LoginResponse(String accessToken, String tokenType, String role) {
    }

    private final AppProperties props;
    private final JwtService jwt;

    public AuthController(AppProperties props, JwtService jwt) {
        this.props = props;
        this.jwt = jwt;
    }

    @PostMapping("/login")
    public LoginResponse login(@RequestBody LoginRequest body) {
        if (body == null || body.username() == null || body.password() == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "username, password 가 필요합니다");
        }
        String expected = switch (body.username()) {
            case "viewer" -> props.viewerPassword();
            case "manager" -> props.managerPassword();
            default -> null;
        };
        if (expected == null || !sameSecret(expected, body.password())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "아이디 또는 비밀번호가 틀렸습니다");
        }
        return new LoginResponse(jwt.issue(body.username(), body.username()), "bearer", body.username());
    }

    /** 걸린 시간으로 비밀번호를 짐작하지 못하게 일정한 시간에 비교한다. */
    private static boolean sameSecret(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}

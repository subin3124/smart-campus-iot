package campus.security;

import java.io.IOException;
import java.util.List;

import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 토큰을 읽어 로그인 상태로 만든다.
 *  - 일반 API : Authorization: Bearer <토큰> 헤더
 *  - SSE (/api/v1/events) : ?token=<토큰> 쿼리 — 브라우저 EventSource 는 헤더를 못 붙인다.
 * 토큰이 없거나 틀리면 아무것도 하지 않는다. 그러면 뒤의 보안 설정이 401 로 막는다.
 */
public class JwtFilter extends OncePerRequestFilter {

    private final JwtService jwt;

    public JwtFilter(JwtService jwt) {
        this.jwt = jwt;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String token = null;
        if (req.getRequestURI().equals("/api/v1/events")) {
            token = req.getParameter("token");
        } else {
            String h = req.getHeader("Authorization");
            if (h != null && h.startsWith("Bearer ")) {
                token = h.substring(7).trim();
            }
        }
        if (token != null && !token.isEmpty()) {
            try {
                Claims c = jwt.parse(token);
                String role = c.get("role", String.class);
                if (role != null) {
                    var auth = new UsernamePasswordAuthenticationToken(c.getSubject(), null,
                            List.of(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase())));
                    SecurityContextHolder.getContext().setAuthentication(auth);
                }
            } catch (RuntimeException e) {
                // 서명 불일치·만료·형식 오류: 로그인되지 않은 것으로 둔다 → 401
            }
        }
        chain.doFilter(req, res);
    }
}

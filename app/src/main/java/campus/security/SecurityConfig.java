package campus.security;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * 누가 무엇을 할 수 있는가.
 *   health, login          : 누구나
 *   /api/v1/** (조회·SSE)   : viewer 또는 manager
 *   POST .../commands      : manager 만 (viewer 는 403)
 *   그 밖(웹 화면 파일)      : 누구나 — 화면은 로그인 전에도 떠야 한다
 * 토큰이 없거나 틀리면 401, 로그인은 했지만 권한이 없으면 403.
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, JwtService jwt) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)           // 쿠키 세션이 아니라 헤더 토큰이므로 CSRF 대상이 아니다
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        // SSE 가 끝날 때 일어나는 ASYNC 재디스패치까지 다시 검사하면 오류가 난다
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        .requestMatchers("/api/v1/health", "/api/v1/auth/login").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/devices/*/commands").hasRole("MANAGER")
                        .requestMatchers("/api/v1/**").hasAnyRole("VIEWER", "MANAGER")
                        .anyRequest().permitAll())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> json(res, 401, "unauthorized"))
                        .accessDeniedHandler((req, res, ex) -> json(res, 403, "forbidden")))
                .addFilterBefore(new JwtFilter(jwt), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /** 사용자 DB 가 없다. 이 빈이 없으면 스프링이 임시 비밀번호를 만들어 로그에 찍는다. */
    @Bean
    UserDetailsService noUsers() {
        return username -> {
            throw new UsernameNotFoundException(username);
        };
    }

    private static void json(jakarta.servlet.http.HttpServletResponse res, int status, String error)
            throws java.io.IOException {
        res.setStatus(status);
        res.setContentType("application/json;charset=UTF-8");
        res.getWriter().write("{\"error\":\"" + error + "\"}");
    }
}

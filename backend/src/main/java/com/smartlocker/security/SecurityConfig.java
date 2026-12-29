package com.smartlocker.security;

import com.smartlocker.audit.AuditService;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Cấu hình bảo mật trung tâm:
 * - Không dùng session (stateless JWT)
 * - Băm mật khẩu bằng BCrypt
 * - Phân quyền 4 vai trò ở backend: RECIPIENT, COURIER, OPERATOR, ADMIN
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    // Ứng dụng Android (Capacitor) và Desktop (Electron) luôn chạy từ các địa chỉ này trên chính máy người dùng
    private static final List<String> APP_ORIGINS = List.of(
            "https://localhost", "http://localhost", "http://localhost:[*]", "http://127.0.0.1:[*]"
    );

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final AuditService auditService;
    private final String allowedOrigins;

    public SecurityConfig(
            JwtAuthenticationFilter jwtAuthenticationFilter,
            AuditService auditService,
            @Value("${app.cors.allowed-origins:http://localhost:5173}") String allowedOrigins
    ) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.auditService = auditService;
        this.allowedOrigins = allowedOrigins;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // Trang báo lỗi nội bộ của Spring: nếu chặn thì mọi lỗi đều biến thành 401 "chưa đăng nhập"
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        // Các đường dẫn công khai
                        .requestMatchers("/actuator/health").permitAll()
                        .requestMatchers("/api/auth/**").permitAll()
                        // Phân quyền theo từng nhóm vai trò
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/operator/**").hasAnyRole("OPERATOR", "ADMIN")
                        .requestMatchers("/api/courier/**").hasRole("COURIER")
                        // Các API còn lại yêu cầu đã đăng nhập
                        .anyRequest().authenticated()
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((req, res, e) -> writeJsonError(
                                res, HttpServletResponse.SC_UNAUTHORIZED, "Vui lòng đăng nhập để tiếp tục."
                        ))
                        .accessDeniedHandler((req, res, e) -> {
                            auditService.recordDenied(req.getMethod(), req.getRequestURI());
                            writeJsonError(
                                    res, HttpServletResponse.SC_FORBIDDEN, "Bạn không có quyền truy cập chức năng này."
                            );
                        })
                )
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        List<String> origins = new ArrayList<>(APP_ORIGINS);
        Arrays.stream(allowedOrigins.split(","))
                // Bỏ dấu "/" thừa ở cuối vì trình duyệt không bao giờ gửi kèm dấu này
                .map(s -> s.trim().replaceAll("/+$", ""))
                .filter(s -> !s.isBlank())
                .forEach(origins::add);
        config.setAllowedOriginPatterns(origins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        config.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    private void writeJsonError(HttpServletResponse response, int status, String message) throws java.io.IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"message\":\"" + message + "\"}");
    }
}

package com.smartlocker.security;

import com.smartlocker.auth.User;
import com.smartlocker.auth.UserRepository;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Bộ lọc đọc header "Authorization: Bearer <token>" ở mỗi yêu cầu API,
 * xác thực JWT và gắn đúng vai trò người dùng vào Spring SecurityContext.
 * Vai trò luôn lấy từ CSDL (không lấy từ token) để khi Admin đổi vai trò thì quyền cũ mất hiệu lực ngay.
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserRepository userRepository;

    public JwtAuthenticationFilter(JwtService jwtService, UserRepository userRepository) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring(7).trim();
            // Kiểm tra lại tài khoản còn hoạt động trong CSDL (nếu Admin vừa khóa thì chặn ngay)
            readUserId(token)
                    .flatMap(userRepository::findById)
                    .filter(User::isActive)
                    .ifPresent(user -> {
                        var authority = new SimpleGrantedAuthority("ROLE_" + user.getRole().name());
                        var auth = new UsernamePasswordAuthenticationToken(user, null, List.of(authority));
                        SecurityContextHolder.getContext().setAuthentication(auth);
                    });
        }
        filterChain.doFilter(request, response);
    }

    // Token sai hoặc hết hạn -> coi như chưa đăng nhập, Spring Security sẽ trả 401
    private Optional<Long> readUserId(String token) {
        try {
            return Optional.of(jwtService.extractUserId(jwtService.parseClaims(token)));
        } catch (JwtException | IllegalArgumentException ex) {
            return Optional.empty();
        }
    }
}

package com.smartlocker.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Tạo sẵn 4 tài khoản mẫu cho 4 vai trò khi chạy local (app.seed-demo-users=true).
 * Khi triển khai demo công khai, đặt mật khẩu riêng bằng biến môi trường APP_DEMO_PASSWORD
 * (hoặc tắt cờ APP_SEED_DEMO_USERS=false) vì mật khẩu mặc định ai đọc mã nguồn cũng biết.
 */
@Component
@ConditionalOnProperty(name = "app.seed-demo-users", havingValue = "true")
public class DemoUserSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoUserSeeder.class);

    private static final String DEFAULT_PASSWORD = "Locker@123";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final String demoPassword;

    public DemoUserSeeder(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            @Value("${app.demo-password:}") String demoPassword
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.demoPassword = demoPassword.isBlank() ? DEFAULT_PASSWORD : demoPassword.trim();
    }

    @Override
    public void run(ApplicationArguments args) {
        if (DEFAULT_PASSWORD.equals(demoPassword)) {
            log.warn("Tai khoan mau dang dung mat khau mac dinh. Neu trien khai cong khai, hay dat APP_DEMO_PASSWORD.");
        }
        seedIfAbsent("recipient", "recipient@smartlocker.local", "0900000001", "Nguyễn Văn An", Role.RECIPIENT);
        seedIfAbsent("courier", "courier@smartlocker.local", "0900000002", "Phạm Quốc Hùng", Role.COURIER);
        seedIfAbsent("operator", "operator@smartlocker.local", "0900000003", "Trần Ngọc Lan", Role.OPERATOR);
        seedIfAbsent("admin", "admin@smartlocker.local", "0900000004", "Quốc Trung (Admin)", Role.ADMIN);
    }

    private void seedIfAbsent(String username, String email, String phone, String fullName, Role role) {
        Optional<User> existing = userRepository.findByUsernameIgnoreCase(username);
        if (existing.isPresent()) {
            replaceDefaultPassword(existing.get());
            return;
        }
        if (userRepository.existsByEmailIgnoreCase(email) || userRepository.existsByPhone(phone)) {
            log.warn("Bo qua tai khoan mau {}: email hoac so dien thoai da co nguoi dung", username);
            return;
        }
        User user = new User();
        user.setUsername(username);
        user.setEmail(email);
        user.setPhone(phone);
        user.setFullName(fullName);
        user.setPasswordHash(passwordEncoder.encode(demoPassword));
        user.setRole(role);
        user.setActive(true);
        userRepository.save(user);
        log.info("Da khoi tao tai khoan mau local: {} (vai tro {})", username, role);
    }

    // Vừa đặt APP_DEMO_PASSWORD: đổi cho tài khoản mẫu đang dùng mật khẩu mặc định, không đụng mật khẩu đã tự đổi
    private void replaceDefaultPassword(User user) {
        if (!DEFAULT_PASSWORD.equals(demoPassword) && passwordEncoder.matches(DEFAULT_PASSWORD, user.getPasswordHash())) {
            user.setPasswordHash(passwordEncoder.encode(demoPassword));
            userRepository.save(user);
            log.info("Da doi mat khau tai khoan mau {} theo APP_DEMO_PASSWORD", user.getUsername());
        }
    }
}

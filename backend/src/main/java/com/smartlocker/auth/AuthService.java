package com.smartlocker.auth;

import com.smartlocker.audit.AuditService;
import com.smartlocker.common.AfterCommit;
import com.smartlocker.common.ForbiddenActionException;
import com.smartlocker.common.PasswordRules;
import com.smartlocker.common.PhoneNumbers;
import com.smartlocker.common.RejectedAttemptException;
import com.smartlocker.notify.NotificationService;
import com.smartlocker.security.JwtService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Nghiệp vụ xác thực tài khoản (M1):
 * - Tự đăng ký luôn ép cứng vai trò RECIPIENT
 * - Đăng nhập bằng tên đăng nhập hoặc email, trả về JWT
 * - Quên mật khẩu qua Email (mã 6 số băm SHA-256 + khóa bí mật, hạn 15 phút, dùng 1 lần,
 *   nhập sai tối đa 5 lần, chỉ mã mới nhất có hiệu lực)
 */
@Service
public class AuthService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int MAX_RESET_ATTEMPTS = 5;

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository resetTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final NotificationService notificationService;
    private final AuditService auditService;
    private final String tokenSecret;
    private final long resetTokenMinutes;
    private final long resetCooldownSeconds;

    public AuthService(
            UserRepository userRepository,
            PasswordResetTokenRepository resetTokenRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            NotificationService notificationService,
            AuditService auditService,
            @Value("${app.security.otp-secret}") String tokenSecret,
            @Value("${app.security.reset-token-minutes:15}") long resetTokenMinutes,
            @Value("${app.security.reset-cooldown-seconds:60}") long resetCooldownSeconds
    ) {
        this.userRepository = userRepository;
        this.resetTokenRepository = resetTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.notificationService = notificationService;
        this.auditService = auditService;
        this.tokenSecret = tokenSecret;
        this.resetTokenMinutes = resetTokenMinutes;
        this.resetCooldownSeconds = resetCooldownSeconds;
    }

    @Transactional
    public AuthDtos.AuthResponse registerRecipient(AuthDtos.RegisterRequest request) {
        String username = request.username().trim();
        String email = request.email().trim().toLowerCase();
        String phone = PhoneNumbers.requireValid(request.phone());

        if (userRepository.existsByUsernameIgnoreCase(username)) {
            throw new IllegalArgumentException("Tên đăng nhập đã được sử dụng.");
        }
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new IllegalArgumentException("Email đã được đăng ký.");
        }
        if (userRepository.existsByPhone(phone)) {
            throw new IllegalArgumentException("Số điện thoại đã được đăng ký.");
        }

        User user = new User();
        user.setUsername(username);
        user.setEmail(email);
        user.setPhone(phone);
        user.setFullName(request.fullName().trim());
        user.setPasswordHash(passwordEncoder.encode(PasswordRules.requireValid(request.password())));
        // Luôn ép cứng vai trò RECIPIENT khi tự đăng ký (chống tự nâng quyền ADMIN/OPERATOR)
        user.setRole(Role.RECIPIENT);
        user.setActive(true);

        User saved = userRepository.save(user);
        auditService.record(saved.getId(), "REGISTER", "Đăng ký tài khoản người nhận mới: " + saved.getUsername());

        String token = jwtService.generateToken(saved);
        return new AuthDtos.AuthResponse(token, AuthDtos.UserProfileResponse.from(saved));
    }

    // noRollbackFor: đăng nhập sai vẫn phải lưu được dòng nhật ký LOGIN_FAILED / LOGIN_BLOCKED
    @Transactional(noRollbackFor = {RejectedAttemptException.class, ForbiddenActionException.class})
    public AuthDtos.AuthResponse login(AuthDtos.LoginRequest request) {
        String identifier = request.identifier().trim();
        Optional<User> userOpt = identifier.contains("@")
                ? userRepository.findByEmailIgnoreCase(identifier)
                : userRepository.findByUsernameIgnoreCase(identifier);

        if (userOpt.isEmpty()) {
            auditService.record(null, "LOGIN_FAILED", "Đăng nhập bằng tài khoản không tồn tại.");
            throw new RejectedAttemptException("Tên đăng nhập hoặc mật khẩu không đúng.");
        }
        User user = userOpt.get();

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            auditService.record(user.getId(), "LOGIN_FAILED", "Đăng nhập sai mật khẩu.");
            throw new RejectedAttemptException("Tên đăng nhập hoặc mật khẩu không đúng.");
        }

        if (!user.isActive()) {
            auditService.record(user.getId(), "LOGIN_BLOCKED", "Tài khoản đang bị khóa.");
            throw new ForbiddenActionException("Tài khoản của bạn đang bị khóa. Vui lòng liên hệ quản trị viên.");
        }

        auditService.record(user.getId(), "LOGIN", "Đăng nhập thành công với vai trò " + user.getRole());
        String token = jwtService.generateToken(user);
        return new AuthDtos.AuthResponse(token, AuthDtos.UserProfileResponse.from(user));
    }

    /**
     * Tạo mã đặt lại mật khẩu 6 chữ số, băm trước khi lưu CSDL và gửi qua Email.
     * Trả về mã chỉ dùng cho lớp test nội bộ; API public KHÔNG bao giờ trả mã ra ngoài.
     */
    @Transactional
    public Optional<String> requestPasswordReset(String rawEmail) {
        String email = rawEmail.trim().toLowerCase();
        Optional<User> userOpt = userRepository.findByEmailIgnoreCase(email);
        if (userOpt.isEmpty()) {
            // Không tiết lộ email có tồn tại hay không để tránh dò tài khoản
            return Optional.empty();
        }

        User user = userOpt.get();
        Instant now = Instant.now();
        List<PasswordResetToken> oldTokens =
                resetTokenRepository.findByUserIdAndUsedAtIsNullOrderByCreatedAtDesc(user.getId());
        // Chống spam hộp thư: vừa gửi mã xong thì chưa gửi thêm (trả lời giống hệt để không lộ thông tin)
        if (!oldTokens.isEmpty()
                && oldTokens.getFirst().getCreatedAt().plusSeconds(resetCooldownSeconds).isAfter(now)) {
            return Optional.empty();
        }
        // Chỉ mã mới nhất có hiệu lực: hủy các mã cũ chưa dùng
        oldTokens.forEach(t -> t.setUsedAt(now));

        String plainCode = String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));

        PasswordResetToken resetToken = new PasswordResetToken();
        resetToken.setUser(user);
        resetToken.setTokenHash(hashCode(user.getId(), plainCode));
        resetToken.setExpiresAt(now.plus(resetTokenMinutes, ChronoUnit.MINUTES));
        resetTokenRepository.save(resetToken);

        auditService.record(user.getId(), "PASSWORD_RESET_REQUEST", "Yêu cầu mã đặt lại mật khẩu qua Email.");
        AfterCommit.run(() -> notificationService.sendPasswordResetCode(
                user.getId(), user.getEmail(), user.getFullName(), plainCode, resetTokenMinutes));
        return Optional.of(plainCode);
    }

    @Transactional(noRollbackFor = RejectedAttemptException.class)
    public void resetPassword(AuthDtos.ResetPasswordRequest request) {
        String email = request.email().trim().toLowerCase();
        User user = userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new IllegalArgumentException("Mã xác nhận không hợp lệ hoặc đã hết hạn."));

        Instant now = Instant.now();
        // Khóa dòng mã mới nhất để 2 lần nhập cùng lúc vẫn được đếm đủ
        PasswordResetToken token = resetTokenRepository
                .findActiveForUpdate(user.getId(), PageRequest.of(0, 1)).stream().findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Mã xác nhận không hợp lệ hoặc đã hết hạn."));

        if (token.getFailedAttempts() >= MAX_RESET_ATTEMPTS) {
            throw new IllegalArgumentException("Bạn đã nhập sai quá nhiều lần. Vui lòng yêu cầu mã mới.");
        }
        if (token.getExpiresAt().isBefore(now)) {
            throw new IllegalArgumentException("Mã xác nhận đã hết hạn. Vui lòng yêu cầu mã mới.");
        }
        if (!token.getTokenHash().equals(hashCode(user.getId(), request.code().trim()))) {
            token.setFailedAttempts(token.getFailedAttempts() + 1);
            resetTokenRepository.save(token);
            auditService.record(user.getId(), "PASSWORD_RESET_FAILED",
                    "Nhập sai mã đặt lại mật khẩu (" + token.getFailedAttempts() + "/" + MAX_RESET_ATTEMPTS + ").");
            throw new RejectedAttemptException("Mã xác nhận không đúng.");
        }

        String newPasswordHash = passwordEncoder.encode(PasswordRules.requireValid(request.newPassword()));

        // Đánh dấu mã đã sử dụng để không thể dùng lại lần thứ 2
        token.setUsedAt(now);
        resetTokenRepository.save(token);

        user.setPasswordHash(newPasswordHash);
        userRepository.save(user);
        auditService.record(user.getId(), "PASSWORD_RESET", "Đặt lại mật khẩu thành công.");
    }

    // Băm SHA-256 kèm userId và khóa bí mật để không lưu mã đặt lại mật khẩu dạng chữ thường
    String hashCode(Long userId, String plainCode) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String payload = userId + ":" + plainCode + ":" + tokenSecret;
            byte[] digest = md.digest(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("Lỗi băm mã xác nhận", ex);
        }
    }
}

package com.smartlocker.notify;

import com.smartlocker.audit.AuditService;
import com.smartlocker.mail.EmailService;
import com.smartlocker.sms.SmsService;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * Gửi email/SMS ở luồng riêng (@Async) để người dùng và tủ khóa không phải chờ Gmail/SMS trả lời.
 * Kết quả gửi được ghi vào nhật ký, KHÔNG bao giờ ghi mã OTP hay mã đặt lại mật khẩu.
 */
@Service
public class NotificationService {

    private final EmailService emailService;
    private final SmsService smsService;
    private final AuditService auditService;

    public NotificationService(EmailService emailService, SmsService smsService, AuditService auditService) {
        this.emailService = emailService;
        this.smsService = smsService;
        this.auditService = auditService;
    }

    /** Dữ liệu cần để soạn tin báo OTP (chép sẵn giá trị vì luồng riêng không còn kết nối CSDL của đơn). */
    public record OtpNotice(
            Long deliveryId,
            Long recipientId,
            String recipientName,
            String recipientEmail,
            String recipientPhone,
            String lockerId,
            String lockerName,
            Integer compartmentNumber,
            String plainOtp,
            long otpHours,
            long storageHours,
            boolean resend
    ) {
    }

    @Async
    public void sendOtp(OtpNotice n) {
        String subject = n.resend()
                ? "[Smart Locker] Mã OTP mới cho đơn #" + n.deliveryId()
                : "[Smart Locker] Hàng đã vào tủ " + n.lockerId() + " — Ngăn #" + n.compartmentNumber();
        String body = "Xin chào " + n.recipientName() + ",\n\n"
                + "Đơn hàng #" + n.deliveryId() + " đang ở tủ " + n.lockerId()
                + " (" + n.lockerName() + "), ngăn số #" + n.compartmentNumber() + ".\n"
                + "Mã OTP mở ngăn của bạn là: " + n.plainOtp() + "\n"
                + "Mã có hiệu lực trong " + n.otpHours() + " giờ và dùng 1 lần.\n"
                + "Thời gian lưu hàng tối đa: " + n.storageHours() + " giờ.";
        SendResult email = emailService.sendText(n.recipientEmail(), subject, body);

        String smsText = "Smart Locker: Don #" + n.deliveryId() + " tai tu " + n.lockerId()
                + " ngan #" + n.compartmentNumber() + ". Ma OTP: " + n.plainOtp() + " (han " + n.otpHours() + "h).";
        SendResult sms = smsService.sendOtpSms(n.recipientPhone(), smsText);

        auditService.record(n.recipientId(), "OTP_NOTIFY",
                "Đơn #" + n.deliveryId() + ": Email " + email.getLabelVi() + ", SMS " + sms.getLabelVi() + ".");
    }

    @Async
    public void sendPasswordResetCode(Long userId, String email, String fullName, String plainCode, long minutes) {
        String body = "Xin chào " + fullName + ",\n\n"
                + "Mã xác nhận đặt lại mật khẩu Smart Locker của bạn là: " + plainCode + "\n"
                + "Mã có hiệu lực trong " + minutes + " phút và chỉ dùng một lần.\n\n"
                + "Nếu bạn không yêu cầu thao tác này, vui lòng bỏ qua email này.";
        SendResult result = emailService.sendText(email, "[Smart Locker] Mã đặt lại mật khẩu", body);
        auditService.record(userId, "PASSWORD_RESET_NOTIFY", "Email mã đặt lại mật khẩu " + result.getLabelVi() + ".");
    }
}

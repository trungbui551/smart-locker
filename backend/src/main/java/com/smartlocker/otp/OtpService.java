package com.smartlocker.otp;

import com.smartlocker.audit.AuditService;
import com.smartlocker.auth.Role;
import com.smartlocker.auth.User;
import com.smartlocker.common.AfterCommit;
import com.smartlocker.common.ForbiddenActionException;
import com.smartlocker.common.RejectedAttemptException;
import com.smartlocker.delivery.Delivery;
import com.smartlocker.delivery.DeliveryRepository;
import com.smartlocker.delivery.DeliveryService;
import com.smartlocker.delivery.DeliveryStatus;
import com.smartlocker.locker.Compartment;
import com.smartlocker.locker.CompartmentRepository;
import com.smartlocker.mqtt.CommandPurpose;
import com.smartlocker.mqtt.CommandStatus;
import com.smartlocker.mqtt.LockerCommand;
import com.smartlocker.mqtt.LockerCommandRepository;
import com.smartlocker.mqtt.LockerCommandService;
import com.smartlocker.notify.NotificationService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Nghiệp vụ mã OTP đa kênh (M3):
 * - Sinh OTP hạn 24 giờ khi đơn chuyển sang READY; gửi đồng thời Web/App + Gmail + SMS
 * - Kiểm tra OTP: đúng chủ đơn, sai tối đa 3 lần tự khóa, dùng 1 lần duy nhất
 * - Xin cấp lại OTP mới (chống spam giãn cách) cho Người nhận hoặc Nhân viên vận hành hỗ trợ
 *
 * OTP chỉ bị coi là "đã dùng" khi tủ báo cửa ĐÃ MỞ (markOtpUsed). Nhập đúng mã mà tủ không phản hồi
 * thì mã vẫn còn hiệu lực để người nhận thử lại.
 */
@Service
public class OtpService {

    private static final long STORAGE_HOURS = DeliveryService.STORAGE_HOURS;

    private final DeliveryRepository deliveryRepository;
    private final OtpCodeRepository otpCodeRepository;
    private final OtpCryptoHelper cryptoHelper;
    private final NotificationService notificationService;
    private final AuditService auditService;
    private final LockerCommandService lockerCommandService;
    private final LockerCommandRepository commandRepository;
    private final CompartmentRepository compartmentRepository;
    private final KeypadGuard keypadGuard;
    private final long otpExpirationHours;
    private final int maxFailedAttempts;
    private final long resendCooldownSeconds;

    public OtpService(
            DeliveryRepository deliveryRepository,
            OtpCodeRepository otpCodeRepository,
            OtpCryptoHelper cryptoHelper,
            NotificationService notificationService,
            AuditService auditService,
            LockerCommandService lockerCommandService,
            LockerCommandRepository commandRepository,
            CompartmentRepository compartmentRepository,
            KeypadGuard keypadGuard,
            @Value("${app.otp.expiration-hours:24}") long otpExpirationHours,
            @Value("${app.otp.max-failed-attempts:3}") int maxFailedAttempts,
            @Value("${app.otp.resend-cooldown-seconds:30}") long resendCooldownSeconds
    ) {
        this.deliveryRepository = deliveryRepository;
        this.otpCodeRepository = otpCodeRepository;
        this.cryptoHelper = cryptoHelper;
        this.notificationService = notificationService;
        this.auditService = auditService;
        this.lockerCommandService = lockerCommandService;
        this.commandRepository = commandRepository;
        this.compartmentRepository = compartmentRepository;
        this.keypadGuard = keypadGuard;
        this.otpExpirationHours = otpExpirationHours;
        this.maxFailedAttempts = maxFailedAttempts;
        this.resendCooldownSeconds = resendCooldownSeconds;
    }

    /**
     * Xác nhận thủ công đã bỏ hàng xong (khi tín hiệu đóng cửa từ tủ bị mất): STORING -> READY + phát hành OTP.
     * Shipper chỉ xác nhận được khi cửa đã từng mở; nhân viên vận hành xác nhận được sau khi kiểm tra tận nơi.
     */
    @Transactional
    public OtpDtos.OtpStatusResponse markDeliveryReadyAndIssueOtp(Long deliveryId, User actor) {
        lockCompartmentOf(deliveryId);
        Delivery delivery = getDelivery(deliveryId);

        boolean isOwner = actor.getRole() == Role.COURIER && delivery.getCourier().getId().equals(actor.getId());
        if (!isOwner && !isStaff(actor)) {
            throw new ForbiddenActionException("Bạn không có quyền xác nhận hoàn tất gửi cho đơn này.");
        }
        if (delivery.getStatus() != DeliveryStatus.STORING) {
            throw new IllegalArgumentException("Chỉ đơn đang ở trạng thái STORING mới chuyển sang READY được.");
        }
        if (!isStaff(actor) && !commandRepository.existsByDeliveryIdAndOpenedAtIsNotNull(deliveryId)) {
            throw new IllegalArgumentException("Ngăn chưa mở lần nào nên chưa thể xác nhận đã bỏ hàng.");
        }
        return toStatusResponse(completeDropoff(delivery, actor.getId()), null);
    }

    /**
     * Đơn chuyển READY và phát hành OTP 24h. Dùng chung cho xác nhận thủ công và sự kiện door_closed từ tủ
     * (nơi gọi phải khóa ngăn trước).
     */
    @Transactional
    public OtpCode completeDropoff(Delivery delivery, Long actorId) {
        Instant now = Instant.now();
        delivery.setStatus(DeliveryStatus.READY);
        delivery.setExpiresAt(now.plus(STORAGE_HOURS, ChronoUnit.HOURS));
        deliveryRepository.save(delivery);

        OtpCode otp = otpCodeRepository.findByDeliveryId(delivery.getId()).orElseGet(OtpCode::new);
        otp.setDelivery(delivery);
        issueNewCode(otp, delivery, now, false);

        auditService.record(actorId, "OTP_SENT", "Đơn #" + delivery.getId() + " chuyển READY và đã phát hành OTP.");
        return otp;
    }

    /**
     * Xem trạng thái OTP và mã OTP (chỉ giải mã trả về cho ĐÚNG chủ đơn RECIPIENT).
     */
    @Transactional(readOnly = true)
    public OtpDtos.OtpStatusResponse getOtpForOwner(Long deliveryId, User recipient) {
        Delivery delivery = getDelivery(deliveryId);
        if (!delivery.getRecipient().getId().equals(recipient.getId())) {
            throw new ForbiddenActionException("Bạn không có quyền xem mã OTP của người khác.");
        }
        OtpCode otp = otpCodeRepository.findByDeliveryId(deliveryId)
                .orElseThrow(() -> new IllegalArgumentException("Đơn hàng chưa có mã OTP."));

        boolean visible = delivery.getStatus() == DeliveryStatus.READY
                && otp.getUsedAt() == null && !otp.isLocked() && !isExpired(otp);
        return toStatusResponse(otp, visible ? cryptoHelper.decrypt(otp.getCodeEncrypted()) : null);
    }

    /**
     * Xác thực mã OTP người nhận nhập vào (chống brute-force 3 lần sai, dùng 1 lần, kiểm tra hạn 24h).
     * noRollbackFor: nhập sai vẫn phải lưu được số lần sai và nhật ký. Các lỗi khác (tủ ngoại tuyến...) thì hủy hết.
     */
    @Transactional(noRollbackFor = RejectedAttemptException.class)
    public OtpDtos.VerifyOtpResponse verifyOtp(Long deliveryId, String enteredCode, User recipient) {
        lockCompartmentOf(deliveryId);
        Delivery delivery = getDelivery(deliveryId);
        if (!delivery.getRecipient().getId().equals(recipient.getId())) {
            throw new ForbiddenActionException("Bạn không có quyền mở ngăn của người khác.");
        }
        if (delivery.getStatus() != DeliveryStatus.READY) {
            throw new IllegalArgumentException("Đơn hàng hiện không ở trạng thái chờ nhận.");
        }

        OtpCode otp = otpCodeRepository.findByDeliveryId(deliveryId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy mã OTP cho đơn hàng này."));

        if (otp.getUsedAt() != null) {
            throw new IllegalArgumentException("Mã OTP này đã được sử dụng.");
        }
        if (otp.isLocked()) {
            throw new IllegalArgumentException("Đơn hàng đang tạm khóa do nhập sai quá " + maxFailedAttempts + " lần. Hãy bấm xin cấp lại mã mới.");
        }
        if (isExpired(otp)) {
            throw new IllegalArgumentException("Mã OTP đã hết hạn " + otpExpirationHours + " giờ. Hãy bấm xin cấp lại mã mới.");
        }
        if (isWaitingForDoor(deliveryId)) {
            throw new IllegalArgumentException("Lệnh mở ngăn vừa được gửi. Vui lòng chờ tủ phản hồi trong vài giây.");
        }

        if (!cryptoHelper.hash(deliveryId, enteredCode.trim()).equals(otp.getCodeHash())) {
            throw registerWrongAttempt(otp, deliveryId, recipient);
        }

        LockerCommand cmd = openForPickup(delivery, "OTP_VERIFIED", "Xác thực OTP thành công trên Web/App");
        Integer number = delivery.getCompartment().getNumber();
        return new OtpDtos.VerifyOtpResponse(
                delivery.getId(),
                delivery.getCompartment().getLocker().getId(),
                number,
                true,
                cmd.getCorrelationId(),
                "Mã OTP hợp lệ! Đã gửi lệnh mở ngăn số " + number + "."
        );
    }

    /**
     * Xác thực mã OTP nhập trực tiếp từ bàn phím 4x4 gắn trên tủ khóa (qua MQTT locker/{id}/otp/submit).
     * Tìm đơn READY trong đúng tủ đó khớp mã băm OTP; nếu hợp lệ thì tự gửi lệnh mở ngăn cmd/open.
     */
    @Transactional
    public KeypadResult verifyKeypadOtpForLocker(String lockerId, String enteredCode) {
        String normalizedLocker = lockerId.trim().toUpperCase();
        long lockedSeconds = keypadGuard.remainingLockSeconds(normalizedLocker);
        if (lockedSeconds > 0) {
            return KeypadResult.locked(lockedSeconds);
        }

        String code = enteredCode == null ? "" : enteredCode.trim();
        Long deliveryId = code.matches("^\\d{6}$") ? findReadyDeliveryByCode(normalizedLocker, code) : null;
        if (deliveryId == null) {
            long lockSeconds = keypadGuard.recordFailure(normalizedLocker);
            auditService.record(null, "OTP_KEYPAD_FAILED",
                    "Nhập sai mã OTP từ bàn phím vật lý trên tủ " + normalizedLocker
                            + (lockSeconds > 0 ? " -> khóa bàn phím " + lockSeconds + " giây." : "."));
            return lockSeconds > 0 ? KeypadResult.locked(lockSeconds) : KeypadResult.wrong();
        }

        // Khóa ngăn rồi kiểm tra lại, vì cùng lúc đó người nhận có thể đang thao tác trên Web/App
        lockCompartmentOf(deliveryId);
        Delivery delivery = getDelivery(deliveryId);
        OtpCode otp = otpCodeRepository.findByDeliveryId(deliveryId).orElseThrow();
        if (delivery.getStatus() != DeliveryStatus.READY || otp.getUsedAt() != null || otp.isLocked() || isExpired(otp)) {
            return KeypadResult.expired();
        }
        if (isWaitingForDoor(deliveryId)) {
            return KeypadResult.busy();
        }
        openForPickup(delivery, "OTP_KEYPAD_VERIFIED", "Nhập đúng OTP trên bàn phím tủ");
        keypadGuard.reset(normalizedLocker);
        return KeypadResult.opening();
    }

    /**
     * Xin cấp lại mã OTP mới (khi hết hạn 24h hoặc bị khóa 3 lần sai).
     * Cho phép chính chủ RECIPIENT (có giãn cách chống spam) hoặc OPERATOR/ADMIN hỗ trợ ngay.
     * Nhân viên cấp lại được cả khi mã đã dùng mà đơn vẫn READY (tủ mất tín hiệu đóng cửa nên đơn bị treo).
     */
    @Transactional
    public OtpDtos.OtpStatusResponse resendOtp(Long deliveryId, User actor) {
        lockCompartmentOf(deliveryId);
        Delivery delivery = getDelivery(deliveryId);

        boolean isStaff = isStaff(actor);
        boolean isOwner = actor.getRole() == Role.RECIPIENT && delivery.getRecipient().getId().equals(actor.getId());
        if (!isStaff && !isOwner) {
            throw new ForbiddenActionException("Bạn không có quyền xin cấp lại OTP cho đơn này.");
        }
        if (delivery.getStatus() != DeliveryStatus.READY) {
            throw new IllegalArgumentException("Chỉ cấp lại OTP cho đơn đang chờ nhận (READY).");
        }

        OtpCode otp = otpCodeRepository.findByDeliveryId(deliveryId)
                .orElseThrow(() -> new IllegalArgumentException("Đơn hàng chưa có mã OTP."));
        if (otp.getUsedAt() != null && !isStaff) {
            throw new IllegalArgumentException(
                    "Mã OTP đã được dùng để mở ngăn. Nếu chưa lấy được hàng, hãy nhờ nhân viên vận hành cấp lại mã.");
        }

        Instant now = Instant.now();
        long waitSeconds = Duration.between(now, otp.getLastSentAt().plusSeconds(resendCooldownSeconds)).toSeconds();
        if (!isStaff && waitSeconds > 0) {
            throw new IllegalArgumentException("Vui lòng chờ " + waitSeconds + " giây trước khi xin cấp lại mã mới.");
        }

        otp.setResendCount(otp.getResendCount() + 1);
        String freshOtp = issueNewCode(otp, delivery, now, true);
        auditService.record(actor.getId(), "OTP_RESEND",
                (isStaff ? "Nhân viên hỗ trợ" : "Người nhận") + " cấp lại OTP mới cho đơn #" + deliveryId + ".");

        return toStatusResponse(otp, isOwner ? freshOtp : null);
    }

    /** Tủ báo cửa đã mở để lấy hàng: từ lúc này OTP mới hết hiệu lực (dùng 1 lần) và xóa luôn bản mã hóa. */
    @Transactional
    public void markOtpUsed(Long deliveryId) {
        otpCodeRepository.findByDeliveryId(deliveryId)
                .filter(otp -> otp.getUsedAt() == null)
                .ifPresent(otp -> {
                    otp.setUsedAt(Instant.now());
                    otp.setCodeEncrypted(null);
                    otpCodeRepository.save(otp);
                });
    }

    private LockerCommand openForPickup(Delivery delivery, String action, String detail) {
        String lockerId = delivery.getCompartment().getLocker().getId();
        Integer number = delivery.getCompartment().getNumber();
        auditService.record(delivery.getRecipient().getId(), action,
                detail + " cho đơn #" + delivery.getId() + " (" + lockerId + " ngăn #" + number + ").");
        return lockerCommandService.sendOpenCommand(
                lockerId, number, delivery.getId(), CommandPurpose.PICKUP, delivery.getRecipient(), null);
    }

    private RejectedAttemptException registerWrongAttempt(OtpCode otp, Long deliveryId, User recipient) {
        int fails = otp.getFailedAttempts() + 1;
        otp.setFailedAttempts(fails);
        boolean lock = fails >= maxFailedAttempts;
        if (lock) {
            otp.setLocked(true);
            otp.setCodeEncrypted(null);
        }
        otpCodeRepository.save(otp);
        auditService.record(recipient.getId(), lock ? "OTP_LOCKED" : "OTP_FAILED",
                "Đơn #" + deliveryId + " nhập sai OTP (" + fails + "/" + maxFailedAttempts + ")"
                        + (lock ? " -> tạm khóa." : "."));
        return new RejectedAttemptException(lock
                ? "Nhập sai OTP quá " + maxFailedAttempts + " lần. Đơn hàng đã tạm khóa — hãy bấm xin cấp lại mã mới."
                : "Mã OTP không đúng (sai " + fails + "/" + maxFailedAttempts + " lần).");
    }

    // Sinh mã mới cho đơn, lưu dạng băm + mã hóa rồi gửi tin nhắn sau khi lưu xong
    private String issueNewCode(OtpCode otp, Delivery delivery, Instant now, boolean isResend) {
        Compartment compartment = delivery.getCompartment();
        String plainOtp = generateUniqueCode(compartment.getLocker().getId());
        otp.setCodeHash(cryptoHelper.hash(delivery.getId(), plainOtp));
        otp.setCodeEncrypted(cryptoHelper.encrypt(plainOtp));
        otp.setExpiresAt(now.plus(otpExpirationHours, ChronoUnit.HOURS));
        otp.setFailedAttempts(0);
        otp.setLocked(false);
        otp.setUsedAt(null);
        otp.setLastSentAt(now);
        otpCodeRepository.save(otp);

        User recipient = delivery.getRecipient();
        var notice = new NotificationService.OtpNotice(
                delivery.getId(), recipient.getId(), recipient.getFullName(), recipient.getEmail(), recipient.getPhone(),
                compartment.getLocker().getId(), compartment.getLocker().getName(), compartment.getNumber(),
                plainOtp, otpExpirationHours, STORAGE_HOURS, isResend);
        AfterCommit.run(() -> notificationService.sendOtp(notice));
        return plainOtp;
    }

    // Trong cùng một tủ không được có 2 đơn trùng mã, nếu không bàn phím sẽ mở nhầm ngăn của người khác
    private String generateUniqueCode(String lockerId) {
        String code = cryptoHelper.generateSixDigitCode();
        while (findReadyDeliveryByCode(lockerId, code) != null) {
            code = cryptoHelper.generateSixDigitCode();
        }
        return code;
    }

    private Long findReadyDeliveryByCode(String lockerId, String code) {
        return otpCodeRepository.findCodeHashes(lockerId, DeliveryStatus.READY).stream()
                .filter(c -> cryptoHelper.hash(c.deliveryId(), code).equals(c.codeHash()))
                .map(OtpCodeRepository.CodeHash::deliveryId)
                .findFirst()
                .orElse(null);
    }

    private boolean isWaitingForDoor(Long deliveryId) {
        return commandRepository.existsByDeliveryIdAndPurposeAndStatus(
                deliveryId, CommandPurpose.PICKUP, CommandStatus.PENDING_OPEN);
    }

    private boolean isExpired(OtpCode otp) {
        return otp.getExpiresAt().isBefore(Instant.now());
    }

    private boolean isStaff(User user) {
        return user.getRole() == Role.OPERATOR || user.getRole() == Role.ADMIN;
    }

    private void lockCompartmentOf(Long deliveryId) {
        compartmentRepository.lockByDeliveryId(deliveryId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đơn hàng #" + deliveryId));
    }

    private Delivery getDelivery(Long deliveryId) {
        return deliveryRepository.findById(deliveryId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đơn hàng #" + deliveryId));
    }

    private OtpDtos.OtpStatusResponse toStatusResponse(OtpCode otp, String visibleCode) {
        return new OtpDtos.OtpStatusResponse(
                otp.getDelivery().getId(),
                visibleCode,
                otp.getExpiresAt(),
                otp.getFailedAttempts(),
                maxFailedAttempts,
                otp.isLocked(),
                isExpired(otp),
                otp.getUsedAt() != null,
                otp.getResendCount()
        );
    }
}

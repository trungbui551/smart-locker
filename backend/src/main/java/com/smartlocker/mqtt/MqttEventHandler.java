package com.smartlocker.mqtt;

import com.smartlocker.audit.AuditService;
import com.smartlocker.delivery.Delivery;
import com.smartlocker.delivery.DeliveryRepository;
import com.smartlocker.delivery.DeliveryService;
import com.smartlocker.delivery.DeliveryStatus;
import com.smartlocker.locker.Compartment;
import com.smartlocker.locker.CompartmentRepository;
import com.smartlocker.locker.CompartmentStatus;
import com.smartlocker.locker.LockerRepository;
import com.smartlocker.otp.KeypadResult;
import com.smartlocker.otp.OtpService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;

/**
 * Xử lý các sự kiện gửi từ tủ khóa ESP32 lên Backend theo docs/mqtt-contract.md:
 * - heartbeat -> cập nhật last_heartbeat_at & khôi phục ONLINE
 * - door_opened -> đánh dấu lệnh OPENED (bỏ qua nếu trùng correlationId); nếu là lấy hàng thì OTP hết hiệu lực
 * - door_closed -> hoàn tất DROPOFF (READY + sinh OTP), PICKUP (PICKED_UP + ngăn FREE) hoặc RETRIEVE (RETURNED + ngăn FREE)
 * - fault -> đánh dấu ngăn FAULT & ghi nhật ký cảnh báo
 *
 * Sự kiện tới muộn sau khi lệnh đã TIMED_OUT vẫn được xử lý, vì cửa tủ thật sự đã mở/đóng.
 */
@Service
public class MqttEventHandler {

    private static final Logger log = LoggerFactory.getLogger(MqttEventHandler.class);

    private final LockerRepository lockerRepository;
    private final CompartmentRepository compartmentRepository;
    private final LockerCommandRepository commandRepository;
    private final DeliveryRepository deliveryRepository;
    private final DeliveryService deliveryService;
    private final OtpService otpService;
    private final AuditService auditService;
    private final MqttPublisher mqttPublisher;

    public MqttEventHandler(
            LockerRepository lockerRepository,
            CompartmentRepository compartmentRepository,
            LockerCommandRepository commandRepository,
            DeliveryRepository deliveryRepository,
            DeliveryService deliveryService,
            OtpService otpService,
            AuditService auditService,
            MqttPublisher mqttPublisher
    ) {
        this.lockerRepository = lockerRepository;
        this.compartmentRepository = compartmentRepository;
        this.commandRepository = commandRepository;
        this.deliveryRepository = deliveryRepository;
        this.deliveryService = deliveryService;
        this.otpService = otpService;
        this.auditService = auditService;
        this.mqttPublisher = mqttPublisher;
    }

    @Transactional
    public void handleHeartbeat(String lockerId) {
        String id = lockerId.trim().toUpperCase();
        if (lockerRepository.touchHeartbeat(id, Instant.now()) == 0) {
            log.warn("Nhan heartbeat tu tu khong ton tai: {}", lockerId);
            return;
        }
        if (lockerRepository.markOnlineIfOffline(id) == 1) {
            auditService.record(null, "LOCKER_ONLINE", "Tủ " + id + " đã có heartbeat (ONLINE).");
        }
    }

    // Không đặt @Transactional ở đây: nếu gửi lệnh mở thất bại thì vẫn phải báo được lên màn hình LCD
    public void handleKeypadOtpSubmit(String lockerId, String otpCode) {
        String id = lockerId.trim().toUpperCase();
        if (!lockerRepository.existsById(id)) {
            log.warn("Nhan OTP tu tu khong ton tai: {}", lockerId);
            return;
        }
        KeypadResult result;
        try {
            result = otpService.verifyKeypadOtpForLocker(id, otpCode);
        } catch (RuntimeException ex) {
            log.warn("Khong mo duoc ngan tu ban phim tu {}: {}", id, ex.getMessage());
            result = KeypadResult.unavailable();
        }
        if (result.outcome() != KeypadResult.Outcome.OPENING) {
            mqttPublisher.publishDisplayMessage(id, result.line1(), result.line2());
        }
    }

    @Transactional
    public void handleEvent(String lockerId, String type, Integer compartmentNumber, String correlationId) {
        String id = lockerId.trim().toUpperCase();
        if (type == null || compartmentNumber == null) {
            log.warn("Bo qua su kien MQTT thieu du lieu tu tu {}", id);
            return;
        }

        // Kiểm tra ngăn tồn tại (PRD mục ⑤: bỏ qua sự kiện cho ngăn không tồn tại và ghi log).
        // Đồng thời khóa ngăn để không chạy song song với thao tác trên Web/App của cùng ngăn này.
        Optional<Compartment> compOpt = compartmentRepository.lockByLockerIdAndNumber(id, compartmentNumber);
        if (compOpt.isEmpty()) {
            log.warn("Bo qua su kien {} cho ngan khong ton tai {} #{}", type, id, compartmentNumber);
            auditService.record(null, "MQTT_UNKNOWN_COMPARTMENT",
                    "Nhận sự kiện " + type + " cho ngăn không tồn tại " + id + " #" + compartmentNumber);
            return;
        }

        Compartment compartment = compOpt.get();
        switch (type.trim().toLowerCase()) {
            case "door_opened" -> findCommand(id, compartmentNumber, correlationId, type).ifPresent(this::handleDoorOpened);
            case "door_closed" -> findCommand(id, compartmentNumber, correlationId, type)
                    .ifPresent(cmd -> handleDoorClosed(cmd, compartment));
            case "fault" -> handleFault(id, compartment);
            default -> log.warn("Loai su kien MQTT khong ho tro: {}", type);
        }
    }

    // Chỉ chấp nhận sự kiện khớp đúng tủ và đúng ngăn của lệnh, tránh tủ này làm hoàn tất đơn ở tủ khác
    private Optional<LockerCommand> findCommand(String lockerId, int number, String correlationId, String type) {
        if (correlationId == null || correlationId.isBlank()) {
            return Optional.empty();
        }
        Optional<LockerCommand> cmdOpt = commandRepository.findById(correlationId);
        if (cmdOpt.isEmpty()) {
            log.warn("Nhan {} voi correlationId khong ton tai: {}", type, correlationId);
            return Optional.empty();
        }
        LockerCommand cmd = cmdOpt.get();
        if (!cmd.getLockerId().equals(lockerId) || cmd.getCompartmentNumber() != number) {
            log.warn("Bo qua {} tu {} #{}: lenh {} thuoc {} #{}", type, lockerId, number,
                    correlationId, cmd.getLockerId(), cmd.getCompartmentNumber());
            auditService.record(null, "MQTT_MISMATCH", "Bỏ qua sự kiện " + type + " từ " + lockerId + " ngăn #" + number
                    + " vì lệnh thuộc " + cmd.getLockerId() + " ngăn #" + cmd.getCompartmentNumber() + ".");
            return Optional.empty();
        }
        return cmdOpt;
    }

    private void handleDoorOpened(LockerCommand cmd) {
        // Bỏ qua sự kiện trùng (idempotent)
        if (cmd.getStatus() != CommandStatus.PENDING_OPEN && cmd.getStatus() != CommandStatus.TIMED_OUT) {
            log.info("Bo qua door_opened trung correlationId={} (trang thai={})", cmd.getCorrelationId(), cmd.getStatus());
            return;
        }

        cmd.setStatus(CommandStatus.OPENED);
        cmd.setOpenedAt(Instant.now());
        commandRepository.save(cmd);
        auditService.record(cmd.getRequestedByUserId(), "DOOR_OPENED", "Tủ " + cmd.getLockerId()
                + " ngăn #" + cmd.getCompartmentNumber() + " đã mở (correlationId=" + cmd.getCorrelationId() + ").");

        if (cmd.getPurpose() == CommandPurpose.PICKUP && cmd.getDeliveryId() != null) {
            otpService.markOtpUsed(cmd.getDeliveryId());
        }
    }

    private void handleDoorClosed(LockerCommand cmd, Compartment compartment) {
        if (cmd.getStatus() == CommandStatus.CLOSED) {
            log.info("Bo qua door_closed trung correlationId={}", cmd.getCorrelationId());
            return;
        }

        Instant now = Instant.now();
        cmd.setStatus(CommandStatus.CLOSED);
        cmd.setClosedAt(now);
        commandRepository.save(cmd);

        auditService.record(cmd.getRequestedByUserId(), "DOOR_CLOSED", "Tủ " + cmd.getLockerId()
                + " ngăn #" + cmd.getCompartmentNumber() + " đã đóng (correlationId=" + cmd.getCorrelationId() + ").");

        if (cmd.getDeliveryId() == null) {
            return;
        }
        Delivery delivery = deliveryRepository.findById(cmd.getDeliveryId()).orElse(null);
        if (delivery == null) {
            return;
        }
        switch (cmd.getPurpose()) {
            case DROPOFF -> {
                if (delivery.getStatus() == DeliveryStatus.STORING) {
                    otpService.completeDropoff(delivery, cmd.getRequestedByUserId());
                }
            }
            case PICKUP -> {
                // EXPIRED: đơn vừa quá hạn đúng lúc người nhận đang mở cửa lấy hàng
                if (delivery.getStatus() == DeliveryStatus.READY || delivery.getStatus() == DeliveryStatus.EXPIRED) {
                    otpService.markOtpUsed(delivery.getId());
                    delivery.setPickedUpAt(now);
                    finish(delivery, DeliveryStatus.PICKED_UP, compartment, delivery.getRecipient().getId(),
                            "PICKUP_COMPLETED", "hoàn tất lấy hàng");
                }
            }
            case RETRIEVE -> {
                if (delivery.getStatus() == DeliveryStatus.EXPIRED) {
                    finish(delivery, DeliveryStatus.RETURNED, compartment, cmd.getRequestedByUserId(),
                            "DELIVERY_RETURNED", "quá hạn đã được nhân viên lấy ra để trả lại");
                }
            }
            case MANUAL -> {
                // Mở thủ công không gắn với đơn nào
            }
        }
    }

    private void finish(Delivery delivery, DeliveryStatus status, Compartment compartment,
                        Long actorId, String action, String detail) {
        delivery.setStatus(status);
        deliveryRepository.save(delivery);
        deliveryService.releaseCompartment(compartment);
        auditService.record(actorId, action, "Đơn #" + delivery.getId() + " " + detail + "; "
                + compartment.getLocker().getId() + " ngăn #" + compartment.getNumber()
                + " chuyển về " + compartment.getStatus() + ".");
    }

    private void handleFault(String lockerId, Compartment compartment) {
        // Tủ có thể báo lỗi nhiều lần liên tiếp: chỉ ghi nhận lần đầu
        if (compartment.getStatus() == CompartmentStatus.FAULT) {
            return;
        }
        compartment.setStatus(CompartmentStatus.FAULT);
        compartmentRepository.save(compartment);

        // Người đang chờ mở ngăn này cần được báo lỗi ngay thay vì chờ hết giờ
        commandRepository.findByLockerIdAndCompartmentNumberAndStatusIn(
                lockerId, compartment.getNumber(), EnumSet.of(CommandStatus.PENDING_OPEN, CommandStatus.OPENED)
        ).forEach(cmd -> {
            cmd.setStatus(CommandStatus.FAULT);
            commandRepository.save(cmd);
        });

        auditService.record(null, "DOOR_FAULT",
                "Cảnh báo lỗi (fault) tại tủ " + lockerId + " ngăn #" + compartment.getNumber() + ".");
    }
}

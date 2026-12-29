package com.smartlocker.mqtt;

import com.smartlocker.audit.AuditService;
import com.smartlocker.auth.Role;
import com.smartlocker.auth.User;
import com.smartlocker.common.AfterCommit;
import com.smartlocker.common.ForbiddenActionException;
import com.smartlocker.common.LockerUnavailableException;
import com.smartlocker.delivery.DeliveryRepository;
import com.smartlocker.locker.CompartmentRepository;
import com.smartlocker.locker.Locker;
import com.smartlocker.locker.LockerRepository;
import com.smartlocker.locker.LockerStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Điều phối lệnh mở ngăn qua MQTT, phát hiện quá hạn 10 giây không mở cửa
 * và phát hiện tủ ngoại tuyến khi mất 3 heartbeat liên tiếp.
 */
@Service
public class LockerCommandService {

    private static final Logger log = LoggerFactory.getLogger(LockerCommandService.class);

    private final LockerCommandRepository commandRepository;
    private final LockerRepository lockerRepository;
    private final CompartmentRepository compartmentRepository;
    private final DeliveryRepository deliveryRepository;
    private final MqttPublisher mqttPublisher;
    private final AuditService auditService;
    private final long openTimeoutSeconds;
    private final long heartbeatIntervalSeconds;
    private final int missedHeartbeatsOffline;

    public LockerCommandService(
            LockerCommandRepository commandRepository,
            LockerRepository lockerRepository,
            CompartmentRepository compartmentRepository,
            DeliveryRepository deliveryRepository,
            MqttPublisher mqttPublisher,
            AuditService auditService,
            @Value("${app.mqtt.open-timeout-seconds:10}") long openTimeoutSeconds,
            @Value("${app.mqtt.heartbeat-interval-seconds:10}") long heartbeatIntervalSeconds,
            @Value("${app.mqtt.missed-heartbeats-offline:3}") int missedHeartbeatsOffline
    ) {
        this.commandRepository = commandRepository;
        this.lockerRepository = lockerRepository;
        this.compartmentRepository = compartmentRepository;
        this.deliveryRepository = deliveryRepository;
        this.mqttPublisher = mqttPublisher;
        this.auditService = auditService;
        this.openTimeoutSeconds = openTimeoutSeconds;
        this.heartbeatIntervalSeconds = heartbeatIntervalSeconds;
        this.missedHeartbeatsOffline = missedHeartbeatsOffline;
    }

    /**
     * Tạo lệnh mở ngăn và gửi tới tủ. Lệnh MQTT chỉ được gửi SAU KHI đã lưu CSDL, để tủ trả lời nhanh
     * đến mấy thì backend cũng đã biết lệnh này, và nếu lưu thất bại thì tủ không bị mở nhầm.
     */
    @Transactional
    public LockerCommand sendOpenCommand(
            String lockerId,
            int compartmentNumber,
            Long deliveryId,
            CommandPurpose purpose,
            User actor,
            String reason
    ) {
        String normalizedId = lockerId.trim().toUpperCase();
        Locker locker = lockerRepository.findById(normalizedId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy tủ khóa: " + normalizedId));
        if (locker.getStatus() != LockerStatus.ONLINE) {
            throw new IllegalArgumentException("Tủ " + normalizedId + " đang ngoại tuyến, không thể gửi lệnh mở.");
        }
        if (!mqttPublisher.isConnected()) {
            throw new LockerUnavailableException("Máy chủ đang mất kết nối tới hệ thống tủ khóa (MQTT). Vui lòng thử lại sau.");
        }
        // Khóa ngăn để 2 người bấm mở cùng lúc chỉ tạo ra 1 lệnh
        compartmentRepository.lockByLockerIdAndNumber(normalizedId, compartmentNumber)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy ngăn #" + compartmentNumber + " của tủ " + normalizedId));
        if (commandRepository.existsByLockerIdAndCompartmentNumberAndStatus(
                normalizedId, compartmentNumber, CommandStatus.PENDING_OPEN)) {
            throw new IllegalArgumentException("Lệnh mở ngăn vừa được gửi. Vui lòng chờ tủ phản hồi trong vài giây.");
        }

        String correlationId = UUID.randomUUID().toString();
        LockerCommand cmd = new LockerCommand();
        cmd.setCorrelationId(correlationId);
        cmd.setLockerId(normalizedId);
        cmd.setCompartmentNumber(compartmentNumber);
        cmd.setDeliveryId(deliveryId);
        cmd.setPurpose(purpose);
        cmd.setStatus(CommandStatus.PENDING_OPEN);
        cmd.setRequestedByUserId(actor != null ? actor.getId() : null);
        cmd.setReason(reason);
        commandRepository.save(cmd);

        AfterCommit.run(() -> mqttPublisher.publishOpenCommand(normalizedId, compartmentNumber, correlationId));

        if (purpose == CommandPurpose.MANUAL) {
            auditService.record(actor != null ? actor.getId() : null, "MANUAL_OPEN",
                    "Mở thủ công " + normalizedId + " ngăn #" + compartmentNumber + " — Lý do: " + reason);
        } else {
            auditService.record(actor != null ? actor.getId() : null, "CMD_OPEN_SENT",
                    "Gửi lệnh mở " + normalizedId + " ngăn #" + compartmentNumber + " (" + purpose + ", id=" + correlationId + ").");
        }
        return cmd;
    }

    /**
     * Quá 10 giây không nhận được door_opened -> đánh dấu lệnh TIMED_OUT, KHÔNG đổi trạng thái đơn hàng.
     */
    @Scheduled(fixedDelay = 2000)
    @Transactional
    public int expireTimedOutCommands() {
        Instant cutoff = Instant.now().minusSeconds(openTimeoutSeconds);
        List<LockerCommand> timedOut = commandRepository.findByStatusAndCreatedAtBefore(CommandStatus.PENDING_OPEN, cutoff);
        int marked = 0;
        for (LockerCommand cmd : timedOut) {
            if (commandRepository.markTimedOutIfPending(cmd.getCorrelationId()) == 0) {
                continue;
            }
            marked++;
            auditService.record(cmd.getRequestedByUserId(), "OPEN_TIMEOUT",
                    "Quá " + openTimeoutSeconds + " giây không nhận door_opened cho "
                            + cmd.getLockerId() + " ngăn #" + cmd.getCompartmentNumber() + " (id=" + cmd.getCorrelationId() + ").");
        }
        return marked;
    }

    /**
     * Mất 3 heartbeat liên tiếp -> tự động đánh dấu tủ OFFLINE (theo docs/mqtt-contract.md).
     */
    @Scheduled(fixedDelay = 5000)
    @Transactional
    public int detectOfflineLockers() {
        long offlineThresholdSeconds = heartbeatIntervalSeconds * missedHeartbeatsOffline;
        Instant cutoff = Instant.now().minusSeconds(offlineThresholdSeconds);
        int marked = 0;

        for (Locker locker : lockerRepository.findAll()) {
            if (locker.getStatus() == LockerStatus.ONLINE
                    && lockerRepository.markOfflineIfSilent(locker.getId(), cutoff) == 1) {
                auditService.record(null, "LOCKER_OFFLINE",
                        "Tủ " + locker.getId() + " mất " + missedHeartbeatsOffline + " heartbeat liên tiếp -> OFFLINE.");
                log.warn("Tu {} mat heartbeat qua {}s -> danh dau OFFLINE", locker.getId(), offlineThresholdSeconds);
                marked++;
            }
        }
        return marked;
    }

    @Transactional(readOnly = true)
    public LockerCommand getCommandForUser(String correlationId, User user) {
        LockerCommand cmd = commandRepository.findById(correlationId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy lệnh mở: " + correlationId));
        boolean isStaff = user.getRole() == Role.OPERATOR || user.getRole() == Role.ADMIN;
        // Shipper vẫn theo dõi được đơn của mình khi nhân viên là người bấm mở lại ngăn
        boolean related = user.getId().equals(cmd.getRequestedByUserId())
                || (cmd.getDeliveryId() != null && deliveryRepository.findById(cmd.getDeliveryId())
                        .filter(d -> d.getCourier().getId().equals(user.getId())
                                || d.getRecipient().getId().equals(user.getId()))
                        .isPresent());
        if (!isStaff && !related) {
            throw new ForbiddenActionException("Bạn không có quyền xem lệnh mở ngăn của người khác.");
        }
        return cmd;
    }

    public boolean isBrokerConnected() {
        return mqttPublisher.isConnected();
    }
}

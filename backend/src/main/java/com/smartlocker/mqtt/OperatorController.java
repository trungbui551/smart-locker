package com.smartlocker.mqtt;

import com.smartlocker.audit.AuditService;
import com.smartlocker.auth.User;
import com.smartlocker.delivery.DeliveryRepository;
import com.smartlocker.delivery.DeliveryService;
import com.smartlocker.delivery.DeliveryStatus;
import com.smartlocker.locker.CompartmentRepository;
import com.smartlocker.locker.CompartmentStatus;
import com.smartlocker.locker.LockerRepository;
import com.smartlocker.locker.LockerStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/**
 * API Vận hành (S10 Trạng thái hệ thống, S11 Mở ngăn thủ công & đánh dấu lỗi, S12 lấy hàng quá hạn, S13 Nhật ký)
 * và API tra cứu trạng thái lệnh mở cửa theo correlationId.
 */
@RestController
public class OperatorController {

    private final LockerCommandService commandService;
    private final LockerRepository lockerRepository;
    private final CompartmentRepository compartmentRepository;
    private final DeliveryRepository deliveryRepository;
    private final DeliveryService deliveryService;
    private final CompartmentStatusService compartmentStatusService;
    private final AuditService auditService;

    public OperatorController(
            LockerCommandService commandService,
            LockerRepository lockerRepository,
            CompartmentRepository compartmentRepository,
            DeliveryRepository deliveryRepository,
            DeliveryService deliveryService,
            CompartmentStatusService compartmentStatusService,
            AuditService auditService
    ) {
        this.commandService = commandService;
        this.lockerRepository = lockerRepository;
        this.compartmentRepository = compartmentRepository;
        this.deliveryRepository = deliveryRepository;
        this.deliveryService = deliveryService;
        this.compartmentStatusService = compartmentStatusService;
        this.auditService = auditService;
    }

    @PostMapping("/api/operator/lockers/{lockerId}/compartments/{number}/open")
    public CommandView manualOpen(
            @PathVariable String lockerId,
            @PathVariable Integer number,
            @AuthenticationPrincipal User operator,
            @Valid @RequestBody ManualOpenRequest request
    ) {
        LockerCommand cmd = commandService.sendOpenCommand(
                lockerId, number, null, CommandPurpose.MANUAL, operator, request.reason().trim()
        );
        return CommandView.from(cmd);
    }

    @PatchMapping("/api/operator/lockers/{lockerId}/compartments/{number}/status")
    public CompartmentStatusResponse updateCompartmentStatus(
            @PathVariable String lockerId,
            @PathVariable Integer number,
            @AuthenticationPrincipal User operator,
            @Valid @RequestBody UpdateCompartmentStatusRequest request
    ) {
        String id = lockerId.trim().toUpperCase();
        CompartmentStatus status = compartmentStatusService.change(id, number, request.status(), operator);
        return new CompartmentStatusResponse(id, number, status);
    }

    @PostMapping("/api/operator/deliveries/{deliveryId}/retrieve")
    public CommandView retrieveExpired(@PathVariable Long deliveryId, @AuthenticationPrincipal User operator) {
        return CommandView.from(deliveryService.retrieveExpired(deliveryId, operator));
    }

    @GetMapping("/api/commands/{correlationId}")
    public CommandView getCommandStatus(@PathVariable String correlationId, @AuthenticationPrincipal User user) {
        return CommandView.from(commandService.getCommandForUser(correlationId, user));
    }

    @GetMapping("/api/operator/system-status")
    public SystemStatusResponse systemStatus() {
        // Các câu đếm bên dưới chạy được nghĩa là CSDL đang hoạt động
        return new SystemStatusResponse(
                "UP",
                "UP",
                commandService.isBrokerConnected(),
                lockerRepository.count(),
                lockerRepository.countByStatus(LockerStatus.ONLINE),
                compartmentRepository.count(),
                compartmentRepository.countByStatus(CompartmentStatus.OCCUPIED),
                compartmentRepository.countByStatus(CompartmentStatus.FAULT),
                deliveryRepository.countByStatus(DeliveryStatus.EXPIRED)
        );
    }

    @GetMapping("/api/operator/audit-logs")
    public List<AuditService.AuditLogView> listAuditLogs(@RequestParam(defaultValue = "500") int limit) {
        return auditService.latest(limit);
    }

    public record ManualOpenRequest(
            @NotBlank(message = "Vui lòng nhập lý do mở ngăn thủ công.")
            @Size(max = 200, message = "Lý do tối đa 200 ký tự.")
            String reason
    ) {
    }

    public record UpdateCompartmentStatusRequest(@NotNull(message = "Vui lòng chọn trạng thái ngăn.") CompartmentStatus status) {
    }

    public record CompartmentStatusResponse(String lockerId, Integer number, CompartmentStatus status) {
    }

    public record CommandView(
            String correlationId,
            String lockerId,
            Integer compartmentNumber,
            Long deliveryId,
            CommandPurpose purpose,
            CommandStatus status,
            Instant createdAt,
            Instant openedAt,
            Instant closedAt
    ) {
        public static CommandView from(LockerCommand c) {
            return new CommandView(
                    c.getCorrelationId(), c.getLockerId(), c.getCompartmentNumber(),
                    c.getDeliveryId(), c.getPurpose(), c.getStatus(),
                    c.getCreatedAt(), c.getOpenedAt(), c.getClosedAt()
            );
        }
    }

    public record SystemStatusResponse(
            String backendStatus,
            String databaseStatus,
            boolean mqttConnected,
            long totalLockers,
            long onlineLockers,
            long totalCompartments,
            long occupiedCompartments,
            long faultCompartments,
            long expiredDeliveries
    ) {
    }
}

package com.smartlocker.delivery;

import com.smartlocker.audit.AuditService;
import com.smartlocker.auth.Role;
import com.smartlocker.auth.User;
import com.smartlocker.auth.UserRepository;
import com.smartlocker.common.ForbiddenActionException;
import com.smartlocker.common.PhoneNumbers;
import com.smartlocker.locker.Compartment;
import com.smartlocker.locker.CompartmentRepository;
import com.smartlocker.locker.CompartmentStatus;
import com.smartlocker.locker.Locker;
import com.smartlocker.locker.LockerRepository;
import com.smartlocker.locker.LockerStatus;
import com.smartlocker.mqtt.CommandPurpose;
import com.smartlocker.mqtt.CommandStatus;
import com.smartlocker.mqtt.LockerCommand;
import com.smartlocker.mqtt.LockerCommandRepository;
import com.smartlocker.mqtt.LockerCommandService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Nghiệp vụ cấp ngăn theo kích cỡ và quản lý đơn giao nhận (M2).
 *
 * Quy tắc chống xung đột: mọi thao tác đổi trạng thái của một đơn đều KHÓA DÒNG NGĂN TỦ trước
 * (SELECT ... FOR UPDATE), nên 2 thao tác trên cùng một ngăn luôn chạy lần lượt.
 */
@Service
public class DeliveryService {

    public static final long STORAGE_HOURS = 72;

    private final LockerRepository lockerRepository;
    private final CompartmentRepository compartmentRepository;
    private final DeliveryRepository deliveryRepository;
    private final UserRepository userRepository;
    private final AuditService auditService;
    private final LockerCommandService lockerCommandService;
    private final LockerCommandRepository commandRepository;

    public DeliveryService(
            LockerRepository lockerRepository,
            CompartmentRepository compartmentRepository,
            DeliveryRepository deliveryRepository,
            UserRepository userRepository,
            AuditService auditService,
            LockerCommandService lockerCommandService,
            LockerCommandRepository commandRepository
    ) {
        this.lockerRepository = lockerRepository;
        this.compartmentRepository = compartmentRepository;
        this.deliveryRepository = deliveryRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
        this.lockerCommandService = lockerCommandService;
        this.commandRepository = commandRepository;
    }

    @Transactional
    public DeliveryDtos.DeliveryResponse allocateAndCreate(User courier, DeliveryDtos.CreateDeliveryRequest request) {
        if (courier.getRole() != Role.COURIER) {
            throw new ForbiddenActionException("Chỉ tài khoản Shipper mới được phép tạo đơn gửi hàng.");
        }

        Locker locker = lockerRepository.findById(request.lockerId().trim().toUpperCase())
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy tủ khóa: " + request.lockerId()));

        if (locker.getStatus() != LockerStatus.ONLINE) {
            throw new IllegalArgumentException("Tủ " + locker.getId() + " đang ngoại tuyến, không thể cấp ngăn mới.");
        }

        User recipient = findRecipient(request.recipientIdentifier().trim());

        // Khóa dòng ngăn trống đúng cỡ để chống 2 shipper cấp trùng ngăn
        List<Compartment> freeList = compartmentRepository.findAvailableForUpdate(
                locker.getId(), request.packageSize(), CompartmentStatus.FREE, DeliveryStatus.HOLDING_COMPARTMENT
        );
        if (freeList.isEmpty()) {
            throw new IllegalArgumentException(
                    "Tủ " + locker.getId() + " đã hết ngăn trống cỡ " + request.packageSize().getLabelVi() + "."
            );
        }

        Compartment allocated = freeList.getFirst();
        allocated.setStatus(CompartmentStatus.OCCUPIED);
        compartmentRepository.save(allocated);

        Delivery delivery = new Delivery();
        delivery.setCourier(courier);
        delivery.setRecipient(recipient);
        delivery.setCompartment(allocated);
        delivery.setPackageSize(request.packageSize());
        delivery.setStatus(DeliveryStatus.STORING);
        delivery.setExpiresAt(Instant.now().plus(STORAGE_HOURS, ChronoUnit.HOURS));
        Delivery saved = deliveryRepository.save(delivery);

        auditService.record(
                courier.getId(),
                "ALLOCATE_COMPARTMENT",
                "Cấp " + locker.getId() + " ngăn #" + allocated.getNumber()
                        + " (cỡ " + request.packageSize().getLabelVi() + ") cho đơn #" + saved.getId()
        );

        // Gửi lệnh mở ngăn qua MQTT để shipper bỏ hàng vào tủ
        LockerCommand cmd = lockerCommandService.sendOpenCommand(
                locker.getId(), allocated.getNumber(), saved.getId(), CommandPurpose.DROPOFF, courier, null
        );

        return DeliveryDtos.DeliveryResponse.from(saved, cmd.getCorrelationId());
    }

    /** Mở lại ngăn cho đơn đang gửi dở (tủ không phản hồi hoặc shipper chưa kịp bỏ hàng). */
    @Transactional
    public DeliveryDtos.DeliveryResponse reopenForDropoff(Long deliveryId, User actor) {
        Compartment compartment = lockCompartmentOf(deliveryId);
        Delivery delivery = getStoringDeliveryFor(deliveryId, actor);

        if (compartment.getStatus() == CompartmentStatus.FAULT) {
            throw new IllegalArgumentException("Ngăn #" + compartment.getNumber()
                    + " đang báo lỗi. Hãy hủy đơn này rồi gửi lại để được cấp ngăn khác.");
        }
        LockerCommand cmd = lockerCommandService.sendOpenCommand(
                compartment.getLocker().getId(), compartment.getNumber(), deliveryId, CommandPurpose.DROPOFF, actor, null
        );
        return DeliveryDtos.DeliveryResponse.from(delivery, cmd.getCorrelationId());
    }

    /** Hủy đơn đang gửi dở và trả ngăn về trống. Không cho hủy khi cửa đang mở vì hàng có thể đã ở trong ngăn. */
    @Transactional
    public DeliveryDtos.DeliveryResponse cancelDropoff(Long deliveryId, User actor) {
        Compartment compartment = lockCompartmentOf(deliveryId);
        Delivery delivery = getStoringDeliveryFor(deliveryId, actor);

        LockerCommand last = commandRepository
                .findFirstByDeliveryIdAndPurposeOrderByCreatedAtDesc(deliveryId, CommandPurpose.DROPOFF).orElse(null);
        if (last != null && last.getStatus() == CommandStatus.PENDING_OPEN) {
            throw new IllegalArgumentException("Lệnh mở ngăn vừa được gửi, vui lòng chờ tủ phản hồi rồi thử lại.");
        }
        // Nhân viên được hủy cả khi hệ thống chưa nhận tín hiệu đóng cửa, sau khi đã kiểm tra tận nơi
        boolean doorMayBeOpen = last != null && last.getOpenedAt() != null && last.getClosedAt() == null;
        if (doorMayBeOpen && !isStaff(actor)) {
            throw new IllegalArgumentException(
                    "Ngăn đang mở. Hãy lấy hàng ra và đóng cửa, hoặc nhờ nhân viên vận hành hủy giúp.");
        }

        delivery.setStatus(DeliveryStatus.CANCELLED);
        deliveryRepository.save(delivery);
        releaseCompartment(compartment);
        auditService.record(actor.getId(), "DELIVERY_CANCELLED",
                "Hủy đơn #" + deliveryId + " khi chưa gửi xong; " + compartment.getLocker().getId()
                        + " ngăn #" + compartment.getNumber() + " chuyển về " + compartment.getStatus() + ".");
        return DeliveryDtos.DeliveryResponse.from(delivery, null);
    }

    /** Nhân viên mở ngăn lấy đơn quá hạn ra; khi tủ báo đóng cửa thì đơn chuyển RETURNED và ngăn trống trở lại. */
    @Transactional
    public LockerCommand retrieveExpired(Long deliveryId, User staff) {
        Compartment compartment = lockCompartmentOf(deliveryId);
        Delivery delivery = getDelivery(deliveryId);
        if (delivery.getStatus() != DeliveryStatus.EXPIRED) {
            throw new IllegalArgumentException("Chỉ lấy hàng trả lại cho đơn đã quá hạn (EXPIRED).");
        }
        return lockerCommandService.sendOpenCommand(
                compartment.getLocker().getId(), compartment.getNumber(), deliveryId, CommandPurpose.RETRIEVE, staff, null
        );
    }

    /** Trả ngăn về trống khi đơn kết thúc. Ngăn đang báo lỗi thì giữ nguyên FAULT chờ nhân viên kiểm tra. */
    public void releaseCompartment(Compartment compartment) {
        if (compartment.getStatus() == CompartmentStatus.OCCUPIED) {
            compartment.setStatus(CompartmentStatus.FREE);
            compartmentRepository.save(compartment);
        }
    }

    @Transactional(readOnly = true)
    public List<DeliveryDtos.DeliveryResponse> listForCurrentUser(User currentUser) {
        List<Delivery> list = switch (currentUser.getRole()) {
            case RECIPIENT -> deliveryRepository.findByRecipientIdOrderByCreatedAtDesc(currentUser.getId());
            case COURIER -> deliveryRepository.findByCourierIdOrderByCreatedAtDesc(currentUser.getId());
            case OPERATOR, ADMIN -> deliveryRepository.findAllByOrderByCreatedAtDesc();
        };
        Map<Long, String> dropoffIds = latestDropoffIds(list);
        return list.stream().map(d -> DeliveryDtos.DeliveryResponse.from(d, dropoffIds.get(d.getId()))).toList();
    }

    @Transactional(readOnly = true)
    public DeliveryDtos.DeliveryResponse getByIdForUser(Long deliveryId, User currentUser) {
        Delivery delivery = getDelivery(deliveryId);

        boolean allowed = switch (currentUser.getRole()) {
            case ADMIN, OPERATOR -> true;
            case RECIPIENT -> delivery.getRecipient().getId().equals(currentUser.getId());
            case COURIER -> delivery.getCourier().getId().equals(currentUser.getId());
        };
        if (!allowed) {
            throw new ForbiddenActionException("Bạn không có quyền xem đơn hàng của người khác.");
        }
        return DeliveryDtos.DeliveryResponse.from(delivery, latestDropoffIds(List.of(delivery)).get(deliveryId));
    }

    // Tìm theo số điện thoại trước, sau đó email hoặc tên đăng nhập
    private User findRecipient(String identifier) {
        String phone = PhoneNumbers.normalize(identifier);
        Optional<User> found = PhoneNumbers.isValid(phone) ? userRepository.findByPhone(phone) : Optional.empty();
        if (found.isEmpty()) {
            found = identifier.contains("@")
                    ? userRepository.findByEmailIgnoreCase(identifier)
                    : userRepository.findByUsernameIgnoreCase(identifier);
        }
        User recipient = found.orElseThrow(
                () -> new IllegalArgumentException("Không tìm thấy người nhận: " + identifier));
        if (recipient.getRole() != Role.RECIPIENT || !recipient.isActive()) {
            throw new IllegalArgumentException("Tài khoản \"" + identifier + "\" không nhận hàng được"
                    + " (không phải tài khoản người nhận hoặc đang bị khóa).");
        }
        return recipient;
    }

    private Delivery getStoringDeliveryFor(Long deliveryId, User actor) {
        Delivery delivery = getDelivery(deliveryId);
        boolean isOwner = actor.getRole() == Role.COURIER && delivery.getCourier().getId().equals(actor.getId());
        if (!isOwner && !isStaff(actor)) {
            throw new ForbiddenActionException("Bạn không có quyền thao tác trên đơn của shipper khác.");
        }
        if (delivery.getStatus() != DeliveryStatus.STORING) {
            throw new IllegalArgumentException("Thao tác này chỉ dùng cho đơn đang gửi hàng (STORING).");
        }
        return delivery;
    }

    private Compartment lockCompartmentOf(Long deliveryId) {
        return compartmentRepository.lockByDeliveryId(deliveryId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đơn hàng #" + deliveryId));
    }

    private Delivery getDelivery(Long deliveryId) {
        return deliveryRepository.findById(deliveryId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đơn hàng #" + deliveryId));
    }

    // Mã lệnh bỏ hàng mới nhất của từng đơn còn STORING
    private Map<Long, String> latestDropoffIds(List<Delivery> deliveries) {
        List<Long> storingIds = deliveries.stream()
                .filter(d -> d.getStatus() == DeliveryStatus.STORING)
                .map(Delivery::getId)
                .toList();
        Map<Long, String> result = new HashMap<>();
        if (!storingIds.isEmpty()) {
            // Sắp xếp cũ -> mới nên lệnh mới nhất ghi đè lệnh cũ
            commandRepository.findByDeliveryIdInAndPurposeOrderByCreatedAtAsc(storingIds, CommandPurpose.DROPOFF)
                    .forEach(c -> result.put(c.getDeliveryId(), c.getCorrelationId()));
        }
        return result;
    }

    private boolean isStaff(User user) {
        return user.getRole() == Role.OPERATOR || user.getRole() == Role.ADMIN;
    }
}

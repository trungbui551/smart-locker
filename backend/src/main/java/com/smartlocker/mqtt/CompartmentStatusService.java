package com.smartlocker.mqtt;

import com.smartlocker.audit.AuditService;
import com.smartlocker.auth.User;
import com.smartlocker.delivery.Delivery;
import com.smartlocker.delivery.DeliveryRepository;
import com.smartlocker.delivery.DeliveryStatus;
import com.smartlocker.locker.Compartment;
import com.smartlocker.locker.CompartmentRepository;
import com.smartlocker.locker.CompartmentStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * Nhân viên vận hành đổi trạng thái ngăn (đánh dấu lỗi / khôi phục sau khi sửa).
 * Trạng thái ngăn phải khớp với đơn hàng thật: ngăn còn hàng thì không được chuyển về trống.
 */
@Service
public class CompartmentStatusService {

    private final CompartmentRepository compartmentRepository;
    private final DeliveryRepository deliveryRepository;
    private final AuditService auditService;

    public CompartmentStatusService(
            CompartmentRepository compartmentRepository,
            DeliveryRepository deliveryRepository,
            AuditService auditService
    ) {
        this.compartmentRepository = compartmentRepository;
        this.deliveryRepository = deliveryRepository;
        this.auditService = auditService;
    }

    @Transactional
    public CompartmentStatus change(String lockerId, Integer number, CompartmentStatus next, User operator) {
        Compartment comp = compartmentRepository.lockByLockerIdAndNumber(lockerId, number)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy ngăn #" + number + " của tủ " + lockerId));
        Optional<Delivery> active = deliveryRepository.findFirstByCompartmentIdAndStatusIn(
                comp.getId(), DeliveryStatus.HOLDING_COMPARTMENT);

        if (next == CompartmentStatus.FREE && active.isPresent()) {
            throw new IllegalArgumentException("Ngăn #" + number + " đang giữ đơn #" + active.get().getId()
                    + " nên không thể chuyển về trống. Hãy khôi phục về trạng thái đang chứa hàng.");
        }
        if (next == CompartmentStatus.OCCUPIED && active.isEmpty()) {
            throw new IllegalArgumentException("Ngăn #" + number + " không có đơn hàng nào nên không thể đánh dấu đang chứa hàng.");
        }

        comp.setStatus(next);
        compartmentRepository.save(comp);
        auditService.record(operator.getId(), "COMPARTMENT_STATUS",
                "Đổi trạng thái " + lockerId + " ngăn #" + number + " sang " + next);
        return next;
    }
}

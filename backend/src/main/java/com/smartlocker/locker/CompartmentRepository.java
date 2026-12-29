package com.smartlocker.locker;

import com.smartlocker.delivery.DeliveryStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CompartmentRepository extends JpaRepository<Compartment, Long> {

    List<Compartment> findByLockerIdOrderByNumberAsc(String lockerId);

    Optional<Compartment> findByLockerIdAndNumber(String lockerId, Integer number);

    /**
     * Tìm các ngăn đang trống đúng kích cỡ và KHÓA DỮ LIỆU (SELECT ... FOR UPDATE)
     * để 2 shipper gửi cùng lúc không bao giờ bị cấp trùng 1 ngăn.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT c FROM Compartment c
            WHERE c.locker.id = :lockerId
              AND c.size = :size
              AND c.status = :status
              AND NOT EXISTS (
                  SELECT d.id FROM Delivery d WHERE d.compartment = c AND d.status IN :holdingStatuses
              )
            ORDER BY c.number ASC
            """)
    List<Compartment> findAvailableForUpdate(
            @Param("lockerId") String lockerId,
            @Param("size") CompartmentSize size,
            @Param("status") CompartmentStatus status,
            @Param("holdingStatuses") Collection<DeliveryStatus> holdingStatuses
    );

    /** Khóa một ngăn trước khi đổi trạng thái của ngăn, đơn hoặc OTP thuộc ngăn đó. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Compartment c WHERE c.locker.id = :lockerId AND c.number = :number")
    Optional<Compartment> lockByLockerIdAndNumber(@Param("lockerId") String lockerId, @Param("number") Integer number);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Compartment c WHERE c.id = (SELECT d.compartment.id FROM Delivery d WHERE d.id = :deliveryId)")
    Optional<Compartment> lockByDeliveryId(@Param("deliveryId") Long deliveryId);

    long countByStatus(CompartmentStatus status);
}

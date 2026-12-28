package com.smartlocker.delivery;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface DeliveryRepository extends JpaRepository<Delivery, Long> {

    // EntityGraph: nạp luôn shipper, người nhận, ngăn, tủ trong 1 câu truy vấn (tránh truy vấn lặp cho từng đơn)
    @EntityGraph(attributePaths = {"courier", "recipient", "compartment", "compartment.locker"})
    List<Delivery> findByRecipientIdOrderByCreatedAtDesc(Long recipientId);

    @EntityGraph(attributePaths = {"courier", "recipient", "compartment", "compartment.locker"})
    List<Delivery> findByCourierIdOrderByCreatedAtDesc(Long courierId);

    @EntityGraph(attributePaths = {"courier", "recipient", "compartment", "compartment.locker"})
    List<Delivery> findAllByOrderByCreatedAtDesc();

    List<Delivery> findByStatusAndExpiresAtBefore(DeliveryStatus status, Instant cutoff);

    List<Delivery> findByCompartmentLockerIdAndStatus(String lockerId, DeliveryStatus status);

    Optional<Delivery> findFirstByCompartmentIdAndStatusIn(Long compartmentId, Collection<DeliveryStatus> statuses);

    long countByStatus(DeliveryStatus status);

    @Query("""
            SELECT COUNT(d) > 0 FROM Delivery d
            WHERE (d.courier.id = :userId OR d.recipient.id = :userId) AND d.status IN :statuses
            """)
    boolean existsForUserWithStatusIn(@Param("userId") Long userId, @Param("statuses") Collection<DeliveryStatus> statuses);

    // Chỉ đổi khi đơn VẪN còn READY: người nhận vừa lấy hàng xong thì không bị ghi đè thành EXPIRED
    @Modifying
    @Query("""
            UPDATE Delivery d SET d.status = com.smartlocker.delivery.DeliveryStatus.EXPIRED
            WHERE d.id = :id AND d.status = com.smartlocker.delivery.DeliveryStatus.READY
            """)
    int markExpiredIfReady(@Param("id") Long id);
}

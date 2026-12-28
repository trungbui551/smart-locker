package com.smartlocker.mqtt;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface LockerCommandRepository extends JpaRepository<LockerCommand, String> {

    List<LockerCommand> findByStatusAndCreatedAtBefore(CommandStatus status, Instant cutoff);

    Optional<LockerCommand> findFirstByDeliveryIdAndPurposeOrderByCreatedAtDesc(Long deliveryId, CommandPurpose purpose);

    List<LockerCommand> findByDeliveryIdInAndPurposeOrderByCreatedAtAsc(Collection<Long> deliveryIds, CommandPurpose purpose);

    List<LockerCommand> findByLockerIdAndCompartmentNumberAndStatusIn(
            String lockerId, Integer compartmentNumber, Collection<CommandStatus> statuses);

    boolean existsByDeliveryIdAndPurposeAndStatus(Long deliveryId, CommandPurpose purpose, CommandStatus status);

    boolean existsByLockerIdAndCompartmentNumberAndStatus(String lockerId, Integer compartmentNumber, CommandStatus status);

    boolean existsByDeliveryIdAndOpenedAtIsNotNull(Long deliveryId);

    // Chỉ đổi khi lệnh VẪN đang chờ: nếu door_opened vừa tới đúng lúc hết giờ thì giữ nguyên OPENED
    @Modifying
    @Query("""
            UPDATE LockerCommand c SET c.status = com.smartlocker.mqtt.CommandStatus.TIMED_OUT
            WHERE c.correlationId = :id AND c.status = com.smartlocker.mqtt.CommandStatus.PENDING_OPEN
            """)
    int markTimedOutIfPending(@Param("id") String correlationId);
}

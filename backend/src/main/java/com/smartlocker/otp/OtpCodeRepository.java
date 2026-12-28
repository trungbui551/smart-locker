package com.smartlocker.otp;

import com.smartlocker.delivery.DeliveryStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface OtpCodeRepository extends JpaRepository<OtpCode, Long> {

    Optional<OtpCode> findByDeliveryId(Long deliveryId);

    /** Chỉ lấy mã đơn và mã băm (không nạp cả bản ghi) để sau khi khóa ngăn vẫn đọc được dữ liệu mới nhất. */
    @Query("""
            SELECT new com.smartlocker.otp.OtpCodeRepository$CodeHash(d.id, o.codeHash)
            FROM OtpCode o JOIN o.delivery d
            WHERE d.compartment.locker.id = :lockerId AND d.status = :status
            """)
    List<CodeHash> findCodeHashes(@Param("lockerId") String lockerId, @Param("status") DeliveryStatus status);

    record CodeHash(Long deliveryId, String codeHash) {
    }
}

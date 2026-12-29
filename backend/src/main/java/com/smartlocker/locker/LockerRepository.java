package com.smartlocker.locker;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

/**
 * Các câu UPDATE dưới đây chỉ sửa đúng cột cần sửa và có điều kiện,
 * để heartbeat, tác vụ kiểm tra ngoại tuyến và Admin sửa tên tủ không ghi đè dữ liệu của nhau.
 */
public interface LockerRepository extends JpaRepository<Locker, String> {

    List<Locker> findAllByOrderByIdAsc();

    long countByStatus(LockerStatus status);

    @Modifying
    @Query("UPDATE Locker l SET l.lastHeartbeatAt = :now WHERE l.id = :id")
    int touchHeartbeat(@Param("id") String id, @Param("now") Instant now);

    @Modifying
    @Query("""
            UPDATE Locker l SET l.status = com.smartlocker.locker.LockerStatus.ONLINE
            WHERE l.id = :id AND l.status <> com.smartlocker.locker.LockerStatus.ONLINE
            """)
    int markOnlineIfOffline(@Param("id") String id);

    @Modifying
    @Query("""
            UPDATE Locker l SET l.status = com.smartlocker.locker.LockerStatus.OFFLINE
            WHERE l.id = :id AND l.status = com.smartlocker.locker.LockerStatus.ONLINE
              AND (l.lastHeartbeatAt IS NULL OR l.lastHeartbeatAt < :cutoff)
            """)
    int markOfflineIfSilent(@Param("id") String id, @Param("cutoff") Instant cutoff);
}

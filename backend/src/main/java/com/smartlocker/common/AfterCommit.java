package com.smartlocker.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Chạy một việc SAU KHI dữ liệu đã lưu chắc chắn vào CSDL (gửi lệnh MQTT, gửi email/SMS).
 * Nếu giao dịch bị hủy thì việc này không chạy: không bao giờ mở tủ hay gửi mã cho một đơn không tồn tại.
 */
public final class AfterCommit {

    private static final Logger log = LoggerFactory.getLogger(AfterCommit.class);

    private AfterCommit() {
    }

    public static void run(Runnable task) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            runSafely(task);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                runSafely(task);
            }
        });
    }

    // Dữ liệu đã lưu xong nên lỗi ở đây chỉ ghi log, không báo thao tác chính là thất bại
    private static void runSafely(Runnable task) {
        try {
            task.run();
        } catch (Exception ex) {
            log.error("Loi khi chay viec sau khi luu du lieu: {}", ex.getMessage(), ex);
        }
    }
}

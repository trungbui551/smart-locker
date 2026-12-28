package com.smartlocker.delivery;

import java.util.Set;

/**
 * Vòng đời đơn giao nhận:
 * STORING (shipper đang bỏ hàng) -> READY (chờ người nhận) -> PICKED_UP (đã nhận).
 * Các nhánh khác: STORING -> CANCELLED (hủy khi chưa bỏ được hàng vào tủ),
 * READY -> EXPIRED (quá 72 giờ) -> RETURNED (nhân viên đã lấy hàng ra để trả lại).
 */
public enum DeliveryStatus {
    STORING,
    READY,
    PICKED_UP,
    EXPIRED,
    CANCELLED,
    RETURNED;

    /** Các trạng thái mà đơn vẫn đang giữ ngăn tủ: ngăn này chưa được cấp cho đơn khác. */
    public static final Set<DeliveryStatus> HOLDING_COMPARTMENT = Set.of(STORING, READY, EXPIRED);
}

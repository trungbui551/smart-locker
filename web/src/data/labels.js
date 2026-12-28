// Nhãn tiếng Việt dùng chung cho mã trạng thái Backend trả về (người dùng không phải đọc READY, FAULT...)

export const DELIVERY_STATUS_LABELS = {
  STORING: 'Đang bỏ hàng',
  READY: 'Chờ nhận',
  PICKED_UP: 'Đã nhận',
  EXPIRED: 'Quá hạn 72h',
  CANCELLED: 'Đã hủy',
  RETURNED: 'Đã trả lại',
};

export const COMPARTMENT_STATUS_LABELS = {
  FREE: 'Trống',
  OCCUPIED: 'Đang chứa hàng',
  FAULT: 'Báo lỗi',
};

// Các đơn còn giữ ngăn tủ (khớp với DeliveryStatus.HOLDING_COMPARTMENT ở Backend)
export const HOLDING_STATUSES = ['STORING', 'READY', 'EXPIRED'];

/** Màu nhãn theo trạng thái đơn, lấy từ bộ giao diện đang dùng. */
export function deliveryBadgeClass(theme, status) {
  if (status === 'READY') return theme.badgeReady;
  if (status === 'PICKED_UP') return theme.badgeSuccess;
  if (status === 'STORING') return theme.badgeWarn;
  if (status === 'EXPIRED') return theme.badgeError;
  return theme.sizeTag;
}

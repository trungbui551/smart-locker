package com.smartlocker.common;

/**
 * Báo một lần nhập sai (mật khẩu, OTP, mã đặt lại mật khẩu).
 * Tách riêng để giao dịch KHÔNG bị hủy: số lần sai và nhật ký vẫn phải được lưu xuống CSDL
 * (dùng kèm @Transactional(noRollbackFor = RejectedAttemptException.class)).
 */
public class RejectedAttemptException extends IllegalArgumentException {

    public RejectedAttemptException(String message) {
        super(message);
    }
}

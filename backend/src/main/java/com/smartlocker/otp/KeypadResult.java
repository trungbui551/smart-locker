package com.smartlocker.otp;

/**
 * Kết quả nhập OTP trên bàn phím của tủ, kèm 2 dòng chữ hiện lên màn hình LCD 16x2
 * (tối đa 16 ký tự mỗi dòng, không dấu vì LCD không hiển thị được tiếng Việt có dấu).
 */
public record KeypadResult(Outcome outcome, String line1, String line2) {

    public enum Outcome { OPENING, WRONG, LOCKED, EXPIRED, BUSY, UNAVAILABLE }

    public static KeypadResult opening() {
        // Không cần gửi chữ: tủ tự hiện "Ngan # DA MO!" khi nhận lệnh mở
        return new KeypadResult(Outcome.OPENING, "", "");
    }

    public static KeypadResult wrong() {
        return new KeypadResult(Outcome.WRONG, "SAI MA OTP!", "Vui long thu lai");
    }

    public static KeypadResult locked(long seconds) {
        return new KeypadResult(Outcome.LOCKED, "KHOA BAN PHIM", "Doi " + seconds + " giay");
    }

    public static KeypadResult expired() {
        return new KeypadResult(Outcome.EXPIRED, "MA HET HIEU LUC", "Xin cap ma moi");
    }

    public static KeypadResult busy() {
        return new KeypadResult(Outcome.BUSY, "DANG MO TU...", "Vui long doi");
    }

    public static KeypadResult unavailable() {
        return new KeypadResult(Outcome.UNAVAILABLE, "TU DANG BAN", "Thu lai sau");
    }
}

package com.smartlocker.common;

/**
 * Chuẩn hóa số điện thoại về một dạng duy nhất để "0912 345 678" và "+84912345678" không bị coi là 2 số khác nhau.
 */
public final class PhoneNumbers {

    private PhoneNumbers() {
    }

    /** Bỏ khoảng trắng, dấu chấm, gạch ngang và đổi đầu +84 thành 0. */
    public static String normalize(String raw) {
        String clean = raw == null ? "" : raw.replaceAll("[\\s.\\-()]", "");
        return clean.startsWith("+84") ? "0" + clean.substring(3) : clean;
    }

    public static boolean isValid(String normalized) {
        return normalized.matches("^\\+?\\d{8,15}$");
    }

    public static String requireValid(String raw) {
        String phone = normalize(raw);
        if (!isValid(phone)) {
            throw new IllegalArgumentException("Số điện thoại không hợp lệ.");
        }
        return phone;
    }
}

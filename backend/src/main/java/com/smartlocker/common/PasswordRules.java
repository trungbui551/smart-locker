package com.smartlocker.common;

import java.nio.charset.StandardCharsets;

/**
 * BCrypt chỉ nhận tối đa 72 byte. Chữ có dấu tiếng Việt chiếm 2-3 byte nên phải đếm byte, không đếm ký tự.
 */
public final class PasswordRules {

    private static final int MAX_BYTES = 72;

    private PasswordRules() {
    }

    public static String requireValid(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new IllegalArgumentException("Mật khẩu quá dài. Hãy dùng mật khẩu ngắn hơn.");
        }
        return password;
    }
}

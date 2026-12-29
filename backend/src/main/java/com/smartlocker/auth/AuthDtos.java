package com.smartlocker.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Các kiểu dữ liệu (DTO) vào/ra cho API đăng ký, đăng nhập và quên mật khẩu.
 */
public final class AuthDtos {

    // Bắt buộc có chữ cái để tên đăng nhập không bao giờ trùng với số điện thoại của người khác
    public static final String USERNAME_PATTERN = "^(?=.*[A-Za-z])[A-Za-z0-9._-]{3,60}$";
    public static final String USERNAME_MESSAGE =
            "Tên đăng nhập từ 3 đến 60 ký tự, gồm chữ không dấu, số, dấu . _ - và có ít nhất 1 chữ cái.";

    private AuthDtos() {
    }

    public record RegisterRequest(
            @NotBlank(message = "Tên đăng nhập không được để trống.")
            @Pattern(regexp = USERNAME_PATTERN, message = USERNAME_MESSAGE)
            String username,

            @NotBlank(message = "Email không được để trống.")
            @Email(message = "Email không đúng định dạng.")
            @Size(max = 120, message = "Email tối đa 120 ký tự.")
            String email,

            @NotBlank(message = "Số điện thoại không được để trống.")
            @Size(min = 8, max = 20, message = "Số điện thoại không hợp lệ.")
            String phone,

            @NotBlank(message = "Họ tên không được để trống.")
            @Size(max = 120, message = "Họ tên tối đa 120 ký tự.")
            String fullName,

            @NotBlank(message = "Mật khẩu không được để trống.")
            @Size(min = 8, max = 72, message = "Mật khẩu từ 8 đến 72 ký tự.")
            String password
    ) {
    }

    public record LoginRequest(
            @NotBlank(message = "Vui lòng nhập tên đăng nhập hoặc email.")
            String identifier,

            @NotBlank(message = "Vui lòng nhập mật khẩu.")
            String password
    ) {
    }

    public record ForgotPasswordRequest(
            @NotBlank(message = "Vui lòng nhập email.")
            @Email(message = "Email không đúng định dạng.")
            String email
    ) {
    }

    public record ResetPasswordRequest(
            @NotBlank(message = "Vui lòng nhập email.")
            @Email(message = "Email không đúng định dạng.")
            String email,

            @NotBlank(message = "Vui lòng nhập mã xác nhận.")
            String code,

            @NotBlank(message = "Mật khẩu mới không được để trống.")
            @Size(min = 8, max = 72, message = "Mật khẩu mới từ 8 đến 72 ký tự.")
            String newPassword
    ) {
    }

    public record UserProfileResponse(
            Long id,
            String username,
            String email,
            String phone,
            String fullName,
            Role role,
            boolean active
    ) {
        public static UserProfileResponse from(User user) {
            return new UserProfileResponse(
                    user.getId(),
                    user.getUsername(),
                    user.getEmail(),
                    user.getPhone(),
                    user.getFullName(),
                    user.getRole(),
                    user.isActive()
            );
        }
    }

    public record AuthResponse(
            String token,
            UserProfileResponse user
    ) {
    }
}

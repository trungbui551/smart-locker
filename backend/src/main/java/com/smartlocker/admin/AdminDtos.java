package com.smartlocker.admin;

import com.smartlocker.auth.AuthDtos;
import com.smartlocker.auth.Role;
import com.smartlocker.locker.CompartmentSize;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Các kiểu dữ liệu (DTO) cho API Quản trị viên (S14 quản lý tài khoản, S15 quản lý tủ & ngăn).
 */
public final class AdminDtos {

    private AdminDtos() {
    }

    public record CreateUserRequest(
            @NotBlank(message = "Tên đăng nhập không được để trống.")
            @Pattern(regexp = AuthDtos.USERNAME_PATTERN, message = AuthDtos.USERNAME_MESSAGE)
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
            String password,

            @NotNull(message = "Vui lòng chọn vai trò.")
            Role role
    ) {
    }

    public record UpdateRoleRequest(@NotNull(message = "Vui lòng chọn vai trò.") Role role) {
    }

    public record UpdateActiveRequest(@NotNull(message = "Vui lòng chọn khóa hoặc mở khóa.") Boolean active) {
    }

    public record CreateLockerRequest(
            // Mã tủ nằm trong topic MQTT nên chỉ nhận chữ không dấu, số, gạch ngang và gạch dưới
            @NotBlank(message = "Mã tủ không được để trống.")
            @Pattern(regexp = "^[A-Za-z0-9_-]{2,20}$", message = "Mã tủ từ 2 đến 20 ký tự, chỉ gồm chữ không dấu, số, - và _.")
            String id,

            @NotBlank(message = "Tên tủ không được để trống.")
            @Size(max = 120, message = "Tên tủ tối đa 120 ký tự.")
            String name,

            @Size(max = 255, message = "Vị trí tối đa 255 ký tự.")
            String location
    ) {
    }

    public record UpdateLockerRequest(
            @NotBlank(message = "Tên tủ không được để trống.")
            @Size(max = 120, message = "Tên tủ tối đa 120 ký tự.")
            String name,

            @Size(max = 255, message = "Vị trí tối đa 255 ký tự.")
            String location
    ) {
    }

    public record UpdateCompartmentSizeRequest(
            @NotNull(message = "Vui lòng chọn kích cỡ ngăn.") CompartmentSize size
    ) {
    }
}

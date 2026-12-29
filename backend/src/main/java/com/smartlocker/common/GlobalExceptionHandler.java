package com.smartlocker.common;

import com.smartlocker.audit.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.Map;

/**
 * Chuyển đổi các lỗi nghiệp vụ và lỗi kiểm tra dữ liệu đầu vào thành JSON tiếng Việt dễ hiểu.
 * Mọi lỗi đều phải được xử lý ở đây: nếu để lọt ra ngoài, giao diện sẽ không biết chuyện gì đã xảy ra.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final AuditService auditService;

    public GlobalExceptionHandler(AuditService auditService) {
        this.auditService = auditService;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleBadRequest(IllegalArgumentException ex) {
        return error(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(ForbiddenActionException.class)
    public ResponseEntity<Map<String, String>> handleForbidden(ForbiddenActionException ex, HttpServletRequest request) {
        auditService.recordDenied(request.getMethod(), request.getRequestURI());
        return error(HttpStatus.FORBIDDEN, ex.getMessage());
    }

    @ExceptionHandler(LockerUnavailableException.class)
    public ResponseEntity<Map<String, String>> handleLockerUnavailable(LockerUnavailableException ex) {
        return error(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> handleValidation(MethodArgumentNotValidException ex) {
        String msg = ex.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(err -> err.getDefaultMessage() != null ? err.getDefaultMessage() : "Dữ liệu không hợp lệ.")
                .orElse("Dữ liệu không hợp lệ.");
        return error(HttpStatus.BAD_REQUEST, msg);
    }

    // JSON sai cú pháp, sai kiểu hoặc giá trị không có trong danh sách (ví dụ cỡ hàng "XXL")
    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<Map<String, String>> handleUnreadable(Exception ex) {
        return error(HttpStatus.BAD_REQUEST, "Dữ liệu gửi lên không đúng định dạng.");
    }

    // Hai yêu cầu cùng lúc tạo trùng dữ liệu duy nhất (tên đăng nhập, email, số ngăn...)
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, String>> handleConflict(DataIntegrityViolationException ex) {
        log.warn("Du lieu bi trung hoac vi pham rang buoc CSDL: {}", ex.getMostSpecificCause().getMessage());
        return error(HttpStatus.CONFLICT, "Dữ liệu bị trùng hoặc vừa được người khác thay đổi. Vui lòng thử lại.");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> handleUnexpected(Exception ex) throws Exception {
        // Lỗi phân quyền: trả lại cho Spring Security xử lý (401/403 + ghi nhật ký) trong SecurityConfig
        if (ex instanceof AccessDeniedException || ex instanceof AuthenticationException) {
            throw ex;
        }
        // Lỗi chuẩn của Spring MVC (404 sai đường dẫn, 405 sai phương thức...) giữ đúng mã lỗi
        if (ex instanceof ErrorResponse er) {
            HttpStatusCode status = er.getStatusCode();
            String msg = status.value() == 404 ? "Không tìm thấy đường dẫn yêu cầu." : "Yêu cầu không hợp lệ.";
            return error(status, msg);
        }
        log.error("Loi khong luong truoc", ex);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "Hệ thống gặp lỗi ngoài dự kiến. Vui lòng thử lại sau.");
    }

    private ResponseEntity<Map<String, String>> error(HttpStatusCode status, String message) {
        return ResponseEntity.status(status).body(Map.of("message", message == null ? "Lỗi không xác định." : message));
    }
}

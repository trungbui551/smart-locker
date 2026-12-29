package com.smartlocker.common;

/**
 * Người dùng làm việc không đúng quyền của mình (trả về HTTP 403 và ghi nhật ký ACCESS_DENIED).
 */
public class ForbiddenActionException extends RuntimeException {

    public ForbiddenActionException(String message) {
        super(message);
    }
}

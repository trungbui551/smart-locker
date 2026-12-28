package com.smartlocker.common;

/**
 * Backend đang mất kết nối tới MQTT broker nên chưa thể ra lệnh cho tủ (trả về HTTP 503).
 */
public class LockerUnavailableException extends RuntimeException {

    public LockerUnavailableException(String message) {
        super(message);
    }
}

package com.smartlocker.notify;

/** Kết quả gửi một tin nhắn ra ngoài (email hoặc SMS). */
public enum SendResult {
    SENT("đã gửi"),
    DISABLED("đang tắt nên không gửi"),
    FAILED("gửi bị lỗi");

    private final String labelVi;

    SendResult(String labelVi) {
        this.labelVi = labelVi;
    }

    public String getLabelVi() {
        return labelVi;
    }
}

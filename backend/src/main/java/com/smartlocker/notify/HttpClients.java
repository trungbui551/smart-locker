package com.smartlocker.notify;

import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/** Tạo RestClient có giới hạn thời gian chờ để dịch vụ ngoài bị treo không làm kẹt luồng gửi tin. */
public final class HttpClients {

    private HttpClients() {
    }

    public static RestClient withTimeouts() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(20));
        return RestClient.builder().requestFactory(factory).build();
    }
}

package com.smartlocker;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartlocker.mqtt.PahoMqttGateway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Backend chỉ được nối MQTT sau khi khởi động xong. Nối sớm hơn thì tin nhắn của tủ tới giữa lúc khởi động
 * làm luồng nhận tin bị kẹt, mọi tủ hiện OFFLINE cho tới khi khởi động lại.
 */
class MqttStartupTests {

    @Test
    void gatewayConnectsOnlyAfterApplicationIsReady() throws Exception {
        // Cổng mạng đóng vai broker: chỉ cần biết Backend có gọi tới hay chưa
        try (ServerSocket fakeBroker = new ServerSocket(0);
             AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getSystemProperties()
                    .put("app.mqtt.broker-url", "tcp://localhost:" + fakeBroker.getLocalPort());
            try {
                context.registerBean(ObjectMapper.class);
                context.register(PahoMqttGateway.class);
                context.refresh();

                fakeBroker.setSoTimeout(500);
                assertThrows(SocketTimeoutException.class, fakeBroker::accept,
                        "Backend đã nối MQTT khi chưa khởi động xong");

                Thread ready = new Thread(() -> context.publishEvent(new ApplicationReadyEvent(
                        new SpringApplication(), new String[0], context, Duration.ZERO)));
                ready.start();
                fakeBroker.setSoTimeout(5000);
                Socket connection = assertDoesNotThrow(fakeBroker::accept, "Khởi động xong mà không nối MQTT");
                connection.close();
                fakeBroker.close(); // Đóng luôn để Backend không chờ hết 10 giây
                ready.join(15_000);
            } finally {
                System.clearProperty("app.mqtt.broker-url");
            }
        }
    }
}

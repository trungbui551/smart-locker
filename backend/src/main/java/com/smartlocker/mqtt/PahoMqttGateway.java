package com.smartlocker.mqtt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.MqttCallback;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Kết nối MQTT thực tế bằng Eclipse Paho MQTTv3 tới Mosquitto (local hoặc broker online có xác thực).
 * Tuân thủ đúng topic & payload JSON trong docs/mqtt-contract.md.
 */
@Component
@ConditionalOnProperty(name = "app.mqtt.enabled", havingValue = "true", matchIfMissing = true)
public class PahoMqttGateway implements MqttPublisher, MqttCallback {

    private static final Logger log = LoggerFactory.getLogger(PahoMqttGateway.class);

    private final MqttEventHandler eventHandler;
    private final ObjectMapper objectMapper;
    private final String brokerUrl;
    private final String username;
    private final String password;
    private final String topicPrefix;

    // Xử lý tin nhắn trên 1 luồng riêng, đúng thứ tự nhận được. Không xử lý ngay trong luồng nhận tin của Paho
    // vì luồng đó mà gửi lệnh (trả lời bàn phím OTP) thì sẽ tự chờ chính mình.
    private final ExecutorService messageExecutor =
            Executors.newSingleThreadExecutor(r -> new Thread(r, "mqtt-events"));

    private volatile MqttClient client;

    public PahoMqttGateway(
            @Lazy MqttEventHandler eventHandler,
            ObjectMapper objectMapper,
            @Value("${app.mqtt.broker-url:tcp://localhost:1883}") String brokerUrl,
            @Value("${app.mqtt.username:}") String username,
            @Value("${app.mqtt.password:}") String password,
            @Value("${app.mqtt.topic-prefix:}") String topicPrefix
    ) {
        this.eventHandler = eventHandler;
        this.objectMapper = objectMapper;
        this.brokerUrl = normalizeBrokerUrl(brokerUrl);
        this.username = username;
        this.password = password;
        this.topicPrefix = normalizePrefix(topicPrefix);
    }

    /**
     * Chỉ kết nối khi Backend đã khởi động xong. Kết nối sớm hơn thì tin nhắn của tủ có thể tới lúc
     * các thành phần xử lý chưa tạo xong, làm luồng nhận tin bị kẹt và mọi tủ hiện OFFLINE mãi.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        connectAndSubscribe();
    }

    /**
     * Tự kiểm tra và nối lại MQTT mỗi 10 giây nếu kết nối bị rớt giữa chừng (ví dụ rớt Wi-Fi hoặc EMQX Cloud ngắt).
     */
    @Scheduled(fixedDelay = 10000, initialDelay = 10000)
    public void ensureConnected() {
        if (!isConnected()) {
            log.info("MQTT dang mat ket noi, thu ket noi lai toi {}...", brokerUrl);
            connectAndSubscribe();
        }
    }

    private synchronized void connectAndSubscribe() {
        if (isConnected()) {
            return;
        }
        closeQuietly();
        try {
            String clientId = "smart-locker-backend-" + UUID.randomUUID().toString().substring(0, 8);
            client = new MqttClient(brokerUrl, clientId, new MemoryPersistence());
            client.setCallback(this);
            // Không chờ vô hạn khi mạng chập chờn
            client.setTimeToWait(10_000);

            MqttConnectOptions options = new MqttConnectOptions();
            // Việc nối lại do ensureConnected() đảm nhiệm, tránh 2 cơ chế cùng nối lại một lúc
            options.setAutomaticReconnect(false);
            options.setCleanSession(true);
            options.setConnectionTimeout(10);
            options.setKeepAliveInterval(30);
            if (!username.isBlank()) {
                options.setUserName(username);
                options.setPassword(password.toCharArray());
            }

            client.connect(options);
            subscribeTopics();
            log.info("Da ket noi MQTT broker tai {} (prefix='{}')", brokerUrl, topicPrefix);
        } catch (Exception ex) {
            log.warn("Chua ket noi duoc MQTT broker tai {}: {} (se tu ket noi lai sau 10s)", brokerUrl, ex.getMessage());
            // Nối được nhưng đăng ký nhận tin thất bại thì cũng phải ngắt để lần sau làm lại từ đầu
            closeQuietly();
        }
    }

    @PreDestroy
    public void stop() {
        messageExecutor.shutdown();
        closeQuietly();
    }

    private synchronized void closeQuietly() {
        if (client == null) {
            return;
        }
        try {
            if (client.isConnected()) {
                client.disconnect(2_000);
            }
        } catch (MqttException ex) {
            log.debug("Loi khi ngat ket noi MQTT: {}", ex.getMessage());
        }
        try {
            client.close(true);
        } catch (MqttException ex) {
            log.debug("Loi khi dong MQTT client: {}", ex.getMessage());
        }
        client = null;
    }

    @Override
    public void publishOpenCommand(String lockerId, int compartmentNumber, String correlationId) {
        try {
            String topic = topicPrefix + "locker/" + lockerId + "/cmd/open";
            String payload = objectMapper.writeValueAsString(Map.of(
                    "compartment", compartmentNumber,
                    "correlationId", correlationId
            ));
            MqttMessage msg = new MqttMessage(payload.getBytes(StandardCharsets.UTF_8));
            msg.setQos(1);
            client.publish(topic, msg);
            log.info("Da gui MQTT {} -> {}", topic, payload);
        } catch (Exception ex) {
            // Lệnh đã lưu trong CSDL: không thấy door_opened thì sau 10 giây sẽ tự chuyển TIMED_OUT và báo người dùng
            log.error("Khong the gui lenh mo tu {} #{} qua MQTT: {}", lockerId, compartmentNumber, ex.getMessage());
        }
    }

    @Override
    public void publishDisplayMessage(String lockerId, String line1, String line2) {
        if (!isConnected()) {
            return;
        }
        try {
            String topic = topicPrefix + "locker/" + lockerId + "/display";
            String payload = objectMapper.writeValueAsString(Map.of(
                    "line1", line1 == null ? "" : line1,
                    "line2", line2 == null ? "" : line2
            ));
            MqttMessage msg = new MqttMessage(payload.getBytes(StandardCharsets.UTF_8));
            msg.setQos(0);
            client.publish(topic, msg);
            log.info("Da gui thong bao LCD {} -> {}", topic, payload);
        } catch (Exception ex) {
            log.warn("Khong the gui thong bao LCD toi {}: {}", lockerId, ex.getMessage());
        }
    }

    @Override
    public boolean isConnected() {
        MqttClient current = client;
        return current != null && current.isConnected();
    }

    @Override
    public void connectionLost(Throwable cause) {
        log.warn("Mat ket noi MQTT: {}", cause != null ? cause.getMessage() : "unknown");
    }

    @Override
    public void messageArrived(String topic, MqttMessage message) {
        byte[] payload = message.getPayload();
        try {
            messageExecutor.execute(() -> processMessage(topic, payload));
        } catch (RejectedExecutionException ex) {
            log.warn("May chu dang tat, bo qua tin nhan MQTT tren topic {}", topic);
        }
    }

    private void processMessage(String topic, byte[] payload) {
        try {
            if (!topic.startsWith(topicPrefix)) {
                return;
            }
            String[] parts = topic.substring(topicPrefix.length()).split("/");
            if (parts.length < 3 || !"locker".equals(parts[0])) {
                return;
            }
            String lockerId = parts[1];
            String channel = parts[2];
            String raw = new String(payload, StandardCharsets.UTF_8).replace("\uFEFF", "").trim();

            if (parts.length == 3 && "heartbeat".equals(channel)) {
                eventHandler.handleHeartbeat(lockerId);
            } else if (parts.length == 3 && "event".equals(channel)) {
                JsonNode node = objectMapper.readTree(raw);
                String type = node.has("type") ? node.get("type").asText() : null;
                Integer compartment = node.has("compartment") ? node.get("compartment").asInt() : null;
                String correlationId = node.has("correlationId") ? node.get("correlationId").asText() : null;
                eventHandler.handleEvent(lockerId, type, compartment, correlationId);
            } else if (parts.length == 4 && "otp".equals(channel) && "submit".equals(parts[3])) {
                JsonNode node = objectMapper.readTree(raw);
                String otp = node.has("otp") ? node.get("otp").asText() : "";
                eventHandler.handleKeypadOtpSubmit(lockerId, otp);
            }
        } catch (Exception ex) {
            log.error("Loi xu ly tin nhan MQTT tren topic {}", topic, ex);
        }
    }

    @Override
    public void deliveryComplete(IMqttDeliveryToken token) {
        // Không cần xử lý thêm
    }

    private void subscribeTopics() throws MqttException {
        client.subscribe(topicPrefix + "locker/+/event", 1);
        client.subscribe(topicPrefix + "locker/+/heartbeat", 0);
        client.subscribe(topicPrefix + "locker/+/otp/submit", 1);
    }

    // Chuẩn hóa địa chỉ broker: tự thêm ssl:// cho cổng 8883 hoặc đổi mqtts:// -> ssl:// cho Eclipse Paho
    private String normalizeBrokerUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return "tcp://localhost:1883";
        }
        String url = raw.trim();
        if (url.startsWith("mqtts://")) {
            return "ssl://" + url.substring("mqtts://".length());
        }
        if (url.startsWith("mqtt://")) {
            return "tcp://" + url.substring("mqtt://".length());
        }
        if (!url.contains("://")) {
            return url.endsWith(":8883") ? "ssl://" + url : "tcp://" + url;
        }
        return url;
    }

    private String normalizePrefix(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String clean = raw.trim();
        return clean.endsWith("/") ? clean : clean + "/";
    }
}

package com.smartlocker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartlocker.audit.AuditEventRepository;
import com.smartlocker.delivery.DeliveryRepository;
import com.smartlocker.delivery.DeliveryStatus;
import com.smartlocker.locker.CompartmentRepository;
import com.smartlocker.locker.CompartmentStatus;
import com.smartlocker.mqtt.CommandStatus;
import com.smartlocker.mqtt.LockerCommand;
import com.smartlocker.mqtt.LockerCommandRepository;
import com.smartlocker.mqtt.LockerCommandService;
import com.smartlocker.mqtt.MqttEventHandler;
import com.smartlocker.mqtt.NoOpMqttPublisher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/** Các hàm dùng chung cho bài test: gọi API kèm token, tạo tủ, tạo đơn và giả lập tủ gửi sự kiện. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
abstract class ApiTestBase {

    record Reply(int status, JsonNode body) {
        String message() {
            return body.path("message").asText();
        }
    }

    record Order(long id, String lockerId, int number, String correlationId) {
    }

    @Autowired
    protected MockMvc mockMvc;
    @Autowired
    protected ObjectMapper objectMapper;
    @Autowired
    protected NoOpMqttPublisher mqttPublisher;
    @Autowired
    protected MqttEventHandler lockerDevice;
    @Autowired
    protected LockerCommandService commandService;
    @Autowired
    protected LockerCommandRepository commandRepository;
    @Autowired
    protected DeliveryRepository deliveryRepository;
    @Autowired
    protected CompartmentRepository compartmentRepository;
    @Autowired
    protected AuditEventRepository auditEventRepository;

    protected Reply call(String method, String path, String token, String json) throws Exception {
        var builder = request(HttpMethod.valueOf(method), path);
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if (json != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        var response = mockMvc.perform(builder).andReturn().getResponse();
        String text = response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return new Reply(response.getStatus(), objectMapper.readTree(text.isBlank() ? "{}" : text));
    }

    protected Reply get(String path, String token) throws Exception {
        return call("GET", path, token, null);
    }

    protected Reply post(String path, String token, String json) throws Exception {
        return call("POST", path, token, json);
    }

    protected Reply patch(String path, String token, String json) throws Exception {
        return call("PATCH", path, token, json);
    }

    protected String login(String username) throws Exception {
        Reply r = post("/api/auth/login", null,
                "{\"identifier\":\"" + username + "\",\"password\":\"Locker@123\"}");
        assertThat(r.status()).isEqualTo(200);
        return r.body().get("token").asText();
    }

    protected void createOnlineLocker(String lockerId) throws Exception {
        Reply r = post("/api/admin/lockers", login("admin"), "{\"id\":\"" + lockerId + "\",\"name\":\"Tủ test\"}");
        assertThat(r.status()).isEqualTo(201);
        lockerDevice.handleHeartbeat(lockerId);
    }

    /** Shipper tạo đơn cỡ nhỏ cho tài khoản recipient, tủ CHƯA phản hồi. */
    protected Order drop(String lockerId) throws Exception {
        Reply r = post("/api/deliveries", login("courier"),
                "{\"lockerId\":\"" + lockerId + "\",\"recipientIdentifier\":\"recipient\",\"packageSize\":\"SMALL\"}");
        assertThat(r.status()).as(r.message()).isEqualTo(201);
        return new Order(r.body().get("id").asLong(), lockerId,
                r.body().get("compartmentNumber").asInt(), r.body().get("correlationId").asText());
    }

    /** Tạo đơn và cho tủ báo mở rồi đóng cửa -> đơn READY. */
    protected Order dropReady(String lockerId) throws Exception {
        Order order = drop(lockerId);
        opened(order, order.correlationId());
        closed(order, order.correlationId());
        assertThat(statusOf(order)).isEqualTo(DeliveryStatus.READY);
        return order;
    }

    protected void opened(Order o, String correlationId) {
        lockerDevice.handleEvent(o.lockerId(), "door_opened", o.number(), correlationId);
    }

    protected void closed(Order o, String correlationId) {
        lockerDevice.handleEvent(o.lockerId(), "door_closed", o.number(), correlationId);
    }

    /** Tua thời gian để lệnh mở bị coi là quá 10 giây không phản hồi. */
    protected void timeOut(String correlationId) {
        LockerCommand cmd = commandRepository.findById(correlationId).orElseThrow();
        ReflectionTestUtils.setField(cmd, "createdAt", Instant.now().minusSeconds(15));
        commandRepository.save(cmd);
        commandService.expireTimedOutCommands();
        assertThat(commandStatus(correlationId)).isEqualTo(CommandStatus.TIMED_OUT);
    }

    protected String otpOf(Order o) throws Exception {
        return get("/api/deliveries/" + o.id() + "/otp", login("recipient")).body().path("otpCode").asText();
    }

    protected Reply verify(Order o, String code) throws Exception {
        return post("/api/deliveries/" + o.id() + "/otp/verify", login("recipient"), "{\"code\":\"" + code + "\"}");
    }

    protected static String wrongCode(String code) {
        return code.equals("000000") ? "111111" : "000000";
    }

    protected DeliveryStatus statusOf(Order o) {
        return deliveryRepository.findById(o.id()).orElseThrow().getStatus();
    }

    protected CompartmentStatus compartmentOf(Order o) {
        return compartmentRepository.findByLockerIdAndNumber(o.lockerId(), o.number()).orElseThrow().getStatus();
    }

    protected CommandStatus commandStatus(String correlationId) {
        return commandRepository.findById(correlationId).orElseThrow().getStatus();
    }

    protected long auditCount(String action) {
        return auditEventRepository.findAll().stream().filter(e -> action.equals(e.getAction())).count();
    }
}

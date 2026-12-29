package com.smartlocker;

import com.smartlocker.auth.AuthService;
import com.smartlocker.auth.UserRepository;
import com.smartlocker.otp.KeypadGuard;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Bảo mật và báo lỗi đúng: nhật ký đăng nhập sai, quyền đổi có hiệu lực ngay, chống dò mã,
 * mã lỗi HTTP chính xác và ứng dụng Android/Desktop gọi được API.
 */
class SecurityHardeningTests extends ApiTestBase {

    @Autowired
    private AuthService authService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private KeypadGuard keypadGuard;

    @Test
    void failedAndBlockedLoginsAreWrittenToAuditLog() throws Exception {
        long failedBefore = auditCount("LOGIN_FAILED");
        long blockedBefore = auditCount("LOGIN_BLOCKED");
        assertThat(tryLogin("recipient", "SaiMatKhau").status()).isEqualTo(400);
        assertThat(tryLogin("khong_ton_tai", "SaiMatKhau").status()).isEqualTo(400);
        assertThat(auditCount("LOGIN_FAILED")).isEqualTo(failedBefore + 2);

        long id = register("khoa_thu", "0933000001");
        assertThat(patch("/api/admin/users/" + id + "/active", login("admin"), "{\"active\":false}").status()).isEqualTo(200);
        assertThat(tryLogin("khoa_thu", "Locker@123").status()).isEqualTo(403);
        assertThat(auditCount("LOGIN_BLOCKED")).isEqualTo(blockedBefore + 1);
    }

    @Test
    void roleChangeTakesEffectImmediatelyAndAdminCannotChangeOwnRole() throws Exception {
        String admin = login("admin");
        long id = register("admin_phu", "0933000002");
        assertThat(patch("/api/admin/users/" + id + "/role", admin, "{\"role\":\"ADMIN\"}").status()).isEqualTo(200);
        String oldToken = login("admin_phu");
        assertThat(get("/api/admin/users", oldToken).status()).isEqualTo(200);

        assertThat(patch("/api/admin/users/" + id + "/role", admin, "{\"role\":\"RECIPIENT\"}").status()).isEqualTo(200);
        long deniedBefore = auditCount("ACCESS_DENIED");
        assertThat(get("/api/admin/users", oldToken).status()).isEqualTo(403);
        assertThat(auditCount("ACCESS_DENIED")).isEqualTo(deniedBefore + 1);

        long adminId = userRepository.findByUsernameIgnoreCase("admin").orElseThrow().getId();
        assertThat(patch("/api/admin/users/" + adminId + "/role", admin, "{\"role\":\"RECIPIENT\"}").status()).isEqualTo(400);
        assertThat(patch("/api/admin/users/" + adminId + "/active", admin, "{\"active\":false}").status()).isEqualTo(400);
    }

    @Test
    void errorsReturnCorrectStatusInsteadOfAskingToLoginAgain() throws Exception {
        String courier = login("courier");
        assertThat(post("/api/deliveries", courier,
                "{\"lockerId\":\"L01\",\"recipientIdentifier\":\"recipient\",\"packageSize\":\"XXL\"}").status()).isEqualTo(400);
        assertThat(post("/api/deliveries", courier, "{sai cu phap").status()).isEqualTo(400);
        assertThat(get("/api/deliveries/abc", courier).status()).isEqualTo(400);
        assertThat(get("/api/khong-co-duong-dan-nay", courier).status()).isEqualTo(404);
        assertThat(call("DELETE", "/api/deliveries/my", courier, null).status()).isEqualTo(405);
        // Người không phải shipper tạo đơn -> 403 chứ không phải 500
        assertThat(post("/api/deliveries", login("recipient"),
                "{\"lockerId\":\"L01\",\"recipientIdentifier\":\"recipient\",\"packageSize\":\"SMALL\"}").status()).isEqualTo(403);
    }

    @Test
    void mobileAndDesktopAppsPassCorsButUnknownSitesDoNot() throws Exception {
        for (String origin : new String[]{"https://localhost", "http://localhost:5173", "http://127.0.0.1:4173"}) {
            mockMvc.perform(options("/api/auth/login").header("Origin", origin)
                            .header("Access-Control-Request-Method", "POST")
                            .header("Access-Control-Request-Headers", "authorization,content-type"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Access-Control-Allow-Origin", origin));
        }
        mockMvc.perform(options("/api/auth/login").header("Origin", "https://trang-la.example")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden());
    }

    @Test
    void resetCodeIsBlockedAfterFiveWrongTriesAndOnlyNewestCodeWorks() throws Exception {
        register("quen_mk", "0933000003");
        String email = "quen_mk@example.com";
        String code = authService.requestPasswordReset(email).orElseThrow();
        // Xin lại ngay lập tức -> không gửi thêm mã mới
        assertThat(authService.requestPasswordReset(email)).isEmpty();

        for (int i = 0; i < 5; i++) {
            assertThat(reset(email, wrongCode(code)).status()).isEqualTo(400);
        }
        assertThat(reset(email, code).message()).contains("quá nhiều lần");
        assertThat(auditCount("PASSWORD_RESET_FAILED")).isGreaterThanOrEqualTo(5);
    }

    @Test
    void keypadIsLockedAfterThreeWrongCodesAndOtherLockersStillWork() throws Exception {
        createOnlineLocker("K01");
        createOnlineLocker("K02");
        Order order = dropReady("K01");
        String otp = otpOf(order);
        mqttPublisher.clear();

        for (int i = 0; i < 3; i++) {
            lockerDevice.handleKeypadOtpSubmit("K01", wrongCode(otp));
        }
        // Đang bị khóa thì mã đúng cũng không mở được bằng bàn phím
        lockerDevice.handleKeypadOtpSubmit("K01", otp);
        assertThat(mqttPublisher.getSentCommands()).noneMatch(c -> c.lockerId().equals("K01"));
        assertThat(mqttPublisher.getDisplayMessages())
                .anyMatch(m -> m.lockerId().equals("K01") && m.line1().contains("KHOA BAN PHIM"))
                .allMatch(m -> m.line1().length() <= 16 && m.line2().length() <= 16);
        assertThat(keypadGuard.remainingLockSeconds("K02")).isZero();

        // Web/App vẫn mở được trong lúc bàn phím bị khóa
        assertThat(verify(order, otp).status()).isEqualTo(200);
    }

    @Test
    void keypadLockGetsLongerEachRoundAndSuccessClearsIt() {
        KeypadGuard guard = new KeypadGuard(1, 60);
        assertThat(guard.recordFailure("X")).isBetween(59L, 60L);
        assertThat(guard.recordFailure("X")).isBetween(119L, 120L);
        for (int i = 0; i < 20; i++) {
            guard.recordFailure("X");
        }
        assertThat(guard.remainingLockSeconds("X")).isBetween(899L, 900L);
        guard.reset("X");
        assertThat(guard.remainingLockSeconds("X")).isZero();
    }

    @Test
    void recipientIsFoundByPhoneAndOnlyActiveRecipientsCanReceive() throws Exception {
        createOnlineLocker("K03");
        String courier = login("courier");
        for (String phone : new String[]{"0900000001", "+84 900 000 001"}) {
            assertThat(post("/api/deliveries", courier, "{\"lockerId\":\"K03\",\"recipientIdentifier\":\"" + phone
                    + "\",\"packageSize\":\"LARGE\"}").status()).isEqualTo(201);
        }
        assertThat(post("/api/deliveries", courier,
                "{\"lockerId\":\"K03\",\"recipientIdentifier\":\"operator\",\"packageSize\":\"SMALL\"}").status()).isEqualTo(400);
        // Tên đăng nhập toàn số bị từ chối vì dễ nhầm với số điện thoại người khác
        assertThat(post("/api/auth/register", null, """
                {"username":"0900000001","email":"so@example.com","phone":"0933000009","fullName":"So","password":"Locker@123"}
                """).status()).isEqualTo(400);
    }

    @Test
    void commandStatusIsPrivateAndAdminCanEditLocker() throws Exception {
        createOnlineLocker("K04");
        Order order = drop("K04");
        register("nguoi_la", "0933000004");
        assertThat(get("/api/commands/" + order.correlationId(), login("nguoi_la")).status()).isEqualTo(403);
        assertThat(get("/api/commands/" + order.correlationId(), login("courier")).status()).isEqualTo(200);

        Reply edited = patch("/api/admin/lockers/K04", login("admin"), "{\"name\":\"Tên mới\",\"location\":\"Tầng 2\"}");
        assertThat(edited.status()).isEqualTo(200);
        assertThat(edited.body().get("name").asText()).isEqualTo("Tên mới");
        assertThat(edited.body().get("status").asText()).isEqualTo("ONLINE");
        assertThat(patch("/api/admin/lockers/K04", login("operator"), "{\"name\":\"x\"}").status()).isEqualTo(403);
    }

    @Test
    void roleCannotChangeWhileUserStillHasActiveOrders() throws Exception {
        createOnlineLocker("K05");
        drop("K05");
        long id = userRepository.findByUsernameIgnoreCase("recipient").orElseThrow().getId();
        assertThat(patch("/api/admin/users/" + id + "/role", login("admin"), "{\"role\":\"COURIER\"}").status()).isEqualTo(400);
    }

    @Test
    void systemStatusAndAuditLogShowUsefulData() throws Exception {
        String operator = login("operator");
        var status = get("/api/operator/system-status", operator).body();
        assertThat(status.get("databaseStatus").asText()).isEqualTo("UP");
        assertThat(status.get("totalLockers").asLong()).isGreaterThanOrEqualTo(2);

        var logs = get("/api/operator/audit-logs?limit=5", operator).body();
        assertThat(logs).hasSize(5);
        assertThat(logs.get(0).get("action").asText()).isEqualTo("LOGIN");
        assertThat(logs.get(0).get("actorUsername").asText()).isEqualTo("operator");
    }

    private Reply tryLogin(String identifier, String password) throws Exception {
        return post("/api/auth/login", null,
                "{\"identifier\":\"" + identifier + "\",\"password\":\"" + password + "\"}");
    }

    private Reply reset(String email, String code) throws Exception {
        return post("/api/auth/reset-password", null,
                "{\"email\":\"" + email + "\",\"code\":\"" + code + "\",\"newPassword\":\"MatKhauMoi@1\"}");
    }

    private long register(String username, String phone) throws Exception {
        Reply r = post("/api/auth/register", null, "{\"username\":\"" + username + "\",\"email\":\"" + username
                + "@example.com\",\"phone\":\"" + phone + "\",\"fullName\":\"Người test\",\"password\":\"Locker@123\"}");
        assertThat(r.status()).as(r.message()).isEqualTo(201);
        return r.body().get("user").get("id").asLong();
    }
}

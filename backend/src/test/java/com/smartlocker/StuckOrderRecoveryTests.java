package com.smartlocker;

import com.smartlocker.delivery.Delivery;
import com.smartlocker.delivery.DeliveryExpiryScheduler;
import com.smartlocker.delivery.DeliveryStatus;
import com.smartlocker.locker.CompartmentStatus;
import com.smartlocker.locker.LockerRepository;
import com.smartlocker.mqtt.CommandStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Đơn hàng không được kẹt vĩnh viễn khi tủ mất mạng, phản hồi muộn, báo lỗi hoặc đơn quá hạn.
 */
class StuckOrderRecoveryTests extends ApiTestBase {

    @Autowired
    private DeliveryExpiryScheduler expiryScheduler;

    @Autowired
    private LockerRepository lockerRepository;

    @Test
    void otpStaysValidWhenLockerDoesNotOpenAndIsUsedOnlyAfterDoorOpened() throws Exception {
        createOnlineLocker("S01");
        Order order = dropReady("S01");
        String otp = otpOf(order);

        String firstTry = verify(order, otp).body().get("correlationId").asText();
        // Bấm lại ngay khi tủ chưa phản hồi -> không gửi thêm lệnh thứ hai
        assertThat(verify(order, otp).status()).isEqualTo(400);

        timeOut(firstTry);
        assertThat(otpOf(order)).isEqualTo(otp);
        Reply retry = verify(order, otp);
        assertThat(retry.status()).isEqualTo(200);

        String secondTry = retry.body().get("correlationId").asText();
        opened(order, secondTry);
        // Cửa đã mở thì mã hết hiệu lực
        assertThat(verify(order, otp).message()).contains("đã được sử dụng");
        closed(order, secondTry);
        assertThat(statusOf(order)).isEqualTo(DeliveryStatus.PICKED_UP);
        assertThat(compartmentOf(order)).isEqualTo(CompartmentStatus.FREE);
    }

    @Test
    void correctOtpWhileLockerOfflineIsRejectedClearlyAndOtpIsKept() throws Exception {
        createOnlineLocker("S02");
        Order order = dropReady("S02");
        String otp = otpOf(order);

        takeOffline("S02");

        Reply r = verify(order, otp);
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.message()).contains("ngoại tuyến");

        lockerDevice.handleHeartbeat("S02");
        assertThat(verify(order, otp).status()).isEqualTo(200);
    }

    @Test
    void lateDoorEventsAfterTimeoutStillCompleteTheOrder() throws Exception {
        createOnlineLocker("S03");
        Order order = drop("S03");
        timeOut(order.correlationId());

        opened(order, order.correlationId());
        closed(order, order.correlationId());
        assertThat(statusOf(order)).isEqualTo(DeliveryStatus.READY);

        String pickup = verify(order, otpOf(order)).body().get("correlationId").asText();
        timeOut(pickup);
        opened(order, pickup);
        closed(order, pickup);
        assertThat(statusOf(order)).isEqualTo(DeliveryStatus.PICKED_UP);
    }

    @Test
    void eventsFromAnotherLockerOrCompartmentAreIgnored() throws Exception {
        createOnlineLocker("S04");
        createOnlineLocker("S05");
        Order order = drop("S04");
        opened(order, order.correlationId());

        lockerDevice.handleEvent("S05", "door_closed", order.number(), order.correlationId());
        lockerDevice.handleEvent("S04", "door_closed", order.number() + 1, order.correlationId());

        assertThat(statusOf(order)).isEqualTo(DeliveryStatus.STORING);
        assertThat(commandStatus(order.correlationId())).isEqualTo(CommandStatus.OPENED);
        assertThat(auditCount("MQTT_MISMATCH")).isGreaterThanOrEqualTo(2);
    }

    @Test
    void courierCanReopenAfterTimeoutAndDuplicateCloseIsIgnored() throws Exception {
        createOnlineLocker("S06");
        Order order = drop("S06");
        String courier = login("courier");

        // Lệnh đầu còn đang chờ thì chưa cho mở lại
        assertThat(post("/api/deliveries/" + order.id() + "/reopen", courier, null).status()).isEqualTo(400);
        timeOut(order.correlationId());

        Reply reopened = post("/api/deliveries/" + order.id() + "/reopen", courier, null);
        assertThat(reopened.status()).isEqualTo(200);
        String second = reopened.body().get("correlationId").asText();
        assertThat(second).isNotEqualTo(order.correlationId());
        // Tải lại trang vẫn lấy được mã lệnh mới nhất
        assertThat(get("/api/deliveries/" + order.id(), courier).body().get("correlationId").asText()).isEqualTo(second);

        opened(order, second);
        closed(order, second);
        String otp = otpOf(order);
        closed(order, second);
        assertThat(statusOf(order)).isEqualTo(DeliveryStatus.READY);
        assertThat(otpOf(order)).isEqualTo(otp);
    }

    @Test
    void cancelFreesCompartmentButNeverWhileDoorMayBeOpen() throws Exception {
        createOnlineLocker("S07");
        Order order = drop("S07");
        String courier = login("courier");
        String cancelPath = "/api/deliveries/" + order.id() + "/cancel";

        assertThat(post(cancelPath, courier, null).status()).isEqualTo(400);
        assertThat(post(cancelPath, login("recipient"), null).status()).isIn(400, 403);

        timeOut(order.correlationId());
        assertThat(post(cancelPath, courier, null).status()).isEqualTo(200);
        assertThat(statusOf(order)).isEqualTo(DeliveryStatus.CANCELLED);
        assertThat(compartmentOf(order)).isEqualTo(CompartmentStatus.FREE);

        // Cửa đang mở: shipper không tự hủy được, nhân viên hủy được sau khi kiểm tra
        Order opened = drop("S07");
        opened(opened, opened.correlationId());
        assertThat(post("/api/deliveries/" + opened.id() + "/cancel", courier, null).status()).isEqualTo(400);
        assertThat(post("/api/deliveries/" + opened.id() + "/cancel", login("operator"), null).status()).isEqualTo(200);
    }

    @Test
    void manualReadyNeedsDoorOpenedForCourierButNotForStaff() throws Exception {
        createOnlineLocker("S08");
        Order order = drop("S08");
        String readyPath = "/api/deliveries/" + order.id() + "/ready";
        assertThat(post(readyPath, login("courier"), null).status()).isEqualTo(400);

        opened(order, order.correlationId());
        // Tủ mất tín hiệu đóng cửa -> shipper tự xác nhận được
        assertThat(post(readyPath, login("courier"), null).status()).isEqualTo(200);
        assertThat(statusOf(order)).isEqualTo(DeliveryStatus.READY);

        Order neverOpened = drop("S08");
        timeOut(neverOpened.correlationId());
        assertThat(post("/api/deliveries/" + neverOpened.id() + "/ready", login("operator"), null).status()).isEqualTo(200);
    }

    @Test
    void faultCompartmentWithParcelCannotBecomeFreeOrBeReallocated() throws Exception {
        createOnlineLocker("S09");
        Order order = dropReady("S09");
        String operator = login("operator");
        String path = "/api/operator/lockers/S09/compartments/" + order.number() + "/status";

        lockerDevice.handleEvent("S09", "fault", order.number(), null);
        assertThat(compartmentOf(order)).isEqualTo(CompartmentStatus.FAULT);

        assertThat(patch(path, operator, "{\"status\":\"FREE\"}").status()).isEqualTo(400);
        assertThat(patch(path, operator, "{\"status\":\"OCCUPIED\"}").status()).isEqualTo(200);
        assertThat(drop("S09").number()).isNotEqualTo(order.number());

        // Ngăn trống thì không đánh dấu "đang chứa hàng" được
        assertThat(patch("/api/operator/lockers/S09/compartments/5/status", operator, "{\"status\":\"OCCUPIED\"}").status())
                .isEqualTo(400);
        assertThat(patch("/api/operator/lockers/S09/compartments/5/status", operator, "{\"status\":\"FAULT\"}").status())
                .isEqualTo(200);
        assertThat(patch("/api/operator/lockers/S09/compartments/5/status", operator, "{\"status\":\"FREE\"}").status())
                .isEqualTo(200);
    }

    @Test
    void doorClosedAfterFaultCompletesOrderButKeepsCompartmentFault() throws Exception {
        createOnlineLocker("S10");
        Order order = dropReady("S10");
        String pickup = verify(order, otpOf(order)).body().get("correlationId").asText();
        opened(order, pickup);
        lockerDevice.handleEvent("S10", "fault", order.number(), pickup);
        assertThat(commandStatus(pickup)).isEqualTo(CommandStatus.FAULT);

        closed(order, pickup);
        assertThat(statusOf(order)).isEqualTo(DeliveryStatus.PICKED_UP);
        assertThat(compartmentOf(order)).isEqualTo(CompartmentStatus.FAULT);
    }

    @Test
    void staffRetrievesExpiredParcelAndCompartmentIsFreeAgain() throws Exception {
        createOnlineLocker("S11");
        Order order = dropReady("S11");
        String operator = login("operator");
        String path = "/api/operator/deliveries/" + order.id() + "/retrieve";
        assertThat(post(path, operator, null).status()).isEqualTo(400);

        Delivery delivery = deliveryRepository.findById(order.id()).orElseThrow();
        delivery.setExpiresAt(Instant.now().minusSeconds(5));
        deliveryRepository.save(delivery);
        expiryScheduler.expireOverdueDeliveries();
        assertThat(statusOf(order)).isEqualTo(DeliveryStatus.EXPIRED);
        // Quá hạn thì người nhận không mở được và không còn thấy mã nữa
        assertThat(otpOf(order)).isIn("", "null");

        assertThat(post(path, login("recipient"), null).status()).isEqualTo(403);
        Reply retrieve = post(path, operator, null);
        assertThat(retrieve.status()).isEqualTo(200);
        String correlationId = retrieve.body().get("correlationId").asText();
        opened(order, correlationId);
        closed(order, correlationId);
        assertThat(statusOf(order)).isEqualTo(DeliveryStatus.RETURNED);
        assertThat(compartmentOf(order)).isEqualTo(CompartmentStatus.FREE);
    }

    @Test
    void staffCanReissueOtpWhenDoorOpenedButCloseSignalWasLost() throws Exception {
        createOnlineLocker("S12");
        Order order = dropReady("S12");
        opened(order, verify(order, otpOf(order)).body().get("correlationId").asText());

        String resend = "/api/deliveries/" + order.id() + "/otp/resend";
        assertThat(post(resend, login("recipient"), null).status()).isEqualTo(400);
        assertThat(post(resend, login("operator"), null).status()).isEqualTo(200);

        String again = verify(order, otpOf(order)).body().get("correlationId").asText();
        opened(order, again);
        closed(order, again);
        assertThat(statusOf(order)).isEqualTo(DeliveryStatus.PICKED_UP);
    }

    private void takeOffline(String lockerId) {
        var locker = lockerRepository.findById(lockerId).orElseThrow();
        locker.setLastHeartbeatAt(Instant.now().minusSeconds(40));
        lockerRepository.save(locker);
        commandService.detectOfflineLockers();
    }
}

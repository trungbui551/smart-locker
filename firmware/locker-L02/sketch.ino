/*
 * Smart Locker — Firmware ESP32 nâng cấp (Bàn phím 4x4 + LCD 16x2 + Servo + 6 LED + 2 nút)
 * Tuân thủ đầy đủ hợp đồng MQTT tại docs/mqtt-contract.md:
 *   - Subscribe: {prefix}locker/{LOCKER_ID}/cmd/open    -> Bật LED + xoay Servo 90° + báo door_opened
 *   - Subscribe: {prefix}locker/{LOCKER_ID}/display     -> Hiện thông báo lên màn hình LCD 16x2
 *   - Publish:   {prefix}locker/{LOCKER_ID}/otp/submit  -> Gửi 6 số OTP bấm trên bàn phím 4x4 + '#'
 *   - Publish:   {prefix}locker/{LOCKER_ID}/event       -> door_opened | door_closed | fault
 *   - Publish:   {prefix}locker/{LOCKER_ID}/heartbeat   -> Nhịp sống định kỳ
 * File này giống hệt nhau ở locker-L01 và locker-L02, chỉ khác config.h.
 */

#include <WiFi.h>
#include <WiFiClientSecure.h>
#include <PubSubClient.h>
#include <ArduinoJson.h>
#include <Wire.h>
#include <LiquidCrystal_I2C.h>
#include <Keypad.h>
#include <ESP32Servo.h>
#include <time.h>
#include "config.h"

// Backend cho phép tối đa 9 ngăn mỗi tủ; mạch Wokwi có 6 đèn LED cho ngăn 1-6: 1-2 (Nhỏ), 3-4 (Vừa), 5-6 (Lớn)
const int MAX_COMPARTMENTS = 9;
const int LED_COUNT = 6;
const int COMPARTMENT_PINS[LED_COUNT] = {13, 12, 14, 27, 26, 25};
const int SERVO_PIN = 23;           // Động cơ Servo mô phỏng chốt khóa cơ (0° = khóa, 90° = mở)
const int BTN_CLOSE_DOOR_PIN = 32;  // Nút xanh lá: cảm biến đóng cửa
const int BTN_FAULT_PIN = 33;       // Nút đỏ: giả lập lỗi cửa (fault)

// Cấu hình màn hình LCD 16x2 I2C (SDA=21, SCL=22)
LiquidCrystal_I2C lcd(0x27, 16, 2);

// Cấu hình động cơ Servo chốt khóa
Servo lockServo;

// Cấu hình bàn phím màng 4x4
const byte ROWS = 4;
const byte COLS = 4;
char KEY_MAP[ROWS][COLS] = {
  {'1', '2', '3', 'A'},
  {'4', '5', '6', 'B'},
  {'7', '8', '9', 'C'},
  {'*', '0', '#', 'D'}
};
byte ROW_PINS[ROWS] = {19, 18, 5, 17};
byte COL_PINS[COLS] = {16, 4, 15, 2};
Keypad keypad = Keypad(makeKeymap(KEY_MAP), ROW_PINS, COL_PINS, ROWS, COLS);

WiFiClient plainClient;
WiFiClientSecure tlsClient;
PubSubClient mqttClient;

// Trạng thái cửa của từng ngăn. Một ngăn đang mở có thể nhận thêm lệnh mở khác
// (ví dụ nhân viên mở thủ công), nên giữ hết mã lệnh để báo đóng cửa cho đủ.
const int MAX_IDS_PER_DOOR = 4;
struct Door {
  bool isOpen = false;
  String correlationIds[MAX_IDS_PER_DOOR];
  int idCount = 0;
  unsigned long openedAtMs = 0;
  bool alertSent = false;  // Đã báo "mở quá lâu" cho lần mở này chưa
};
Door doors[MAX_COMPARTMENTS + 1];  // Dùng chỉ số 1..9 trùng số ngăn
int lastOpened = -1;               // Ngăn mở gần nhất: nút xanh/đỏ tác động lên ngăn này

// Hàng đợi sự kiện: mất mạng thì giữ lại, có mạng gửi tiếp để Backend không bỏ sót
struct PendingEvent {
  const char* type;
  int compartment;
  String correlationId;
  String ts;
};
const int MAX_PENDING_EVENTS = 20;
PendingEvent pendingEvents[MAX_PENDING_EVENTS];
int pendingCount = 0;

// Chuỗi OTP đang bấm trên bàn phím
String typedOtp = "";
unsigned long lcdMessageUntilMs = 0;

unsigned long lastHeartbeatMs = 0;
unsigned long lastReconnectAttemptMs = 0;
unsigned long lastClosePressMs = 0;
unsigned long lastFaultPressMs = 0;

String topicCmdOpen;
String topicDisplay;
String topicOtpSubmit;
String topicEvent;
String topicHeartbeat;

void showLcd(const String& line1, const String& line2, unsigned long holdMs = 0) {
  lcd.clear();
  lcd.setCursor(0, 0);
  lcd.print(line1.substring(0, 16));
  lcd.setCursor(0, 1);
  lcd.print(line2.substring(0, 16));
  lcdMessageUntilMs = holdMs > 0 ? (millis() + holdMs) : 0;
}

// Danh sách ngăn đang mở, dạng "1,3" (rỗng nếu tất cả đã đóng)
String openDoorList() {
  String list = "";
  for (int i = 1; i <= MAX_COMPARTMENTS; i++) {
    if (!doors[i].isOpen) continue;
    if (list.length() > 0) list += ",";
    list += String(i);
  }
  return list;
}

void showIdleLcd() {
  String openList = openDoorList();
  if (typedOtp.length() > 0) {
    String stars = "";
    for (unsigned int i = 0; i < typedOtp.length(); i++) stars += "*";
    showLcd("Nhap OTP + #:", stars + " (" + String(typedOtp.length()) + "/6)");
  } else if (openList.length() > 0) {
    showLcd("DANG MO #" + openList, "Bam nut XANH!");
  } else if (!mqttClient.connected()) {
    showLcd("MAT KET NOI", "Dang noi lai...");
  } else {
    showLcd("SmartLocker " + String(LOCKER_ID), "Nhap 6 so + #");
  }
}

// Giờ hiện tại dạng ISO-8601; chuỗi rỗng nếu tủ chưa đồng bộ được giờ
String currentIsoTimestamp() {
  struct tm timeinfo;
  if (getLocalTime(&timeinfo, 10)) {
    char buf[32];
    strftime(buf, sizeof(buf), "%Y-%m-%dT%H:%M:%SZ", &timeinfo);
    return String(buf);
  }
  return "";
}

// Đưa sự kiện vào hàng đợi, việc gửi do sendPendingEvents() lo
void queueEvent(const char* type, int compartment, const String& correlationId) {
  if (pendingCount == MAX_PENDING_EVENTS) {
    // Hàng đợi đầy: bỏ sự kiện cũ nhất
    for (int i = 1; i < pendingCount; i++) pendingEvents[i - 1] = pendingEvents[i];
    pendingCount--;
  }
  pendingEvents[pendingCount].type = type;
  pendingEvents[pendingCount].compartment = compartment;
  pendingEvents[pendingCount].correlationId = correlationId;
  pendingEvents[pendingCount].ts = currentIsoTimestamp();
  pendingCount++;
}

// Báo cùng một sự kiện cho mọi lệnh mở đang gắn với ngăn (không có lệnh nào thì gửi không kèm mã lệnh)
void queueEventForDoor(const char* type, int compartment) {
  Door& door = doors[compartment];
  if (door.idCount == 0) {
    queueEvent(type, compartment, "");
  }
  for (int i = 0; i < door.idCount; i++) {
    queueEvent(type, compartment, door.correlationIds[i]);
  }
}

// Gửi lần lượt theo đúng thứ tự; gửi lỗi thì dừng lại, lần lặp sau thử tiếp
void sendPendingEvents() {
  while (pendingCount > 0 && mqttClient.connected()) {
    PendingEvent& event = pendingEvents[0];
    StaticJsonDocument<256> doc;
    doc["type"] = event.type;
    doc["compartment"] = event.compartment;
    if (event.correlationId.length() > 0) doc["correlationId"] = event.correlationId;
    if (event.ts.length() > 0) doc["ts"] = event.ts;

    String payload;
    serializeJson(doc, payload);
    bool ok = mqttClient.publish(topicEvent.c_str(), payload.c_str());
    Serial.printf("[%s] Gui su kien %s (ngan #%d) -> %s\n", LOCKER_ID, event.type, event.compartment, ok ? "OK" : "LOI, se gui lai");
    if (!ok) return;

    for (int i = 1; i < pendingCount; i++) pendingEvents[i - 1] = pendingEvents[i];
    pendingCount--;
  }
}

void publishHeartbeat() {
  StaticJsonDocument<128> doc;
  String ts = currentIsoTimestamp();
  if (ts.length() > 0) doc["ts"] = ts;

  String payload;
  serializeJson(doc, payload);
  if (payload == "null") payload = "{}";
  bool ok = mqttClient.publish(topicHeartbeat.c_str(), payload.c_str());
  Serial.printf("[%s] Gui heartbeat -> %s\n", LOCKER_ID, ok ? "OK" : "LOI");
}

void submitTypedOtp() {
  if (typedOtp.length() != 6) {
    showLcd("Can du 6 chu so", "Bam * de xoa", 2000);
    return;
  }
  StaticJsonDocument<128> doc;
  doc["otp"] = typedOtp;
  String ts = currentIsoTimestamp();
  if (ts.length() > 0) doc["ts"] = ts;

  String payload;
  serializeJson(doc, payload);
  bool ok = mqttClient.connected() && mqttClient.publish(topicOtpSubmit.c_str(), payload.c_str());
  typedOtp = "";
  if (ok) {
    Serial.printf("[%s] Da gui OTP tu ban phim len Backend de kiem tra...\n", LOCKER_ID);
    showLcd("Dang kiem tra", "Vui long cho...", 3000);
  } else {
    Serial.printf("[%s] Chua gui duoc OTP vi mat ket noi MQTT\n", LOCKER_ID);
    showLcd("MAT KET NOI", "Thu lai sau", 3000);
  }
}

// Mở khóa một ngăn: bật LED + xoay chốt Servo 90 độ
void openDoor(int compartment, const String& correlationId) {
  Door& door = doors[compartment];
  if (!door.isOpen) {
    door.isOpen = true;
    door.idCount = 0;
    door.alertSent = false;
  }
  door.openedAtMs = millis();
  lastOpened = compartment;

  // Nhớ mã lệnh (bỏ qua nếu Broker gửi lặp cùng một lệnh)
  bool known = false;
  for (int i = 0; i < door.idCount; i++) {
    if (door.correlationIds[i] == correlationId) known = true;
  }
  if (!known && correlationId.length() > 0) {
    if (door.idCount == MAX_IDS_PER_DOOR) {
      for (int i = 1; i < door.idCount; i++) door.correlationIds[i - 1] = door.correlationIds[i];
      door.idCount--;
    }
    door.correlationIds[door.idCount++] = correlationId;
  }

  if (compartment <= LED_COUNT) digitalWrite(COMPARTMENT_PINS[compartment - 1], HIGH);
  lockServo.write(90);
  typedOtp = "";

  showLcd("MO NGAN #" + String(compartment) + "!", "Nho dong cua!", 3000);
  Serial.printf("[%s] >>> DA MO NGAN #%d (Servo 90° + LED ON)!\n", LOCKER_ID, compartment);
  queueEvent("door_opened", compartment, correlationId);
}

void onMqttMessage(char* topic, byte* payload, unsigned int length) {
  String raw;
  raw.reserve(length);
  for (unsigned int i = 0; i < length; i++) {
    raw += (char)payload[i];
  }
  String topicStr = String(topic);
  Serial.printf("[%s] Nhan lenh tren %s: %s\n", LOCKER_ID, topic, raw.c_str());

  StaticJsonDocument<256> doc;
  if (deserializeJson(doc, raw)) {
    Serial.printf("[%s] JSON khong hop le!\n", LOCKER_ID);
    return;
  }

  // Nhận thông báo hiển thị lên LCD (ví dụ: SAI MA OTP!)
  if (topicStr == topicDisplay) {
    String l1 = doc["line1"] | "Thong bao";
    String l2 = doc["line2"] | "";
    showLcd(l1, l2, 3000);
    return;
  }

  // Nhận lệnh mở ngăn từ Backend (cmd/open)
  int compartment = doc["compartment"] | -1;
  String correlationId = doc["correlationId"] | "";
  if (compartment < 1 || compartment > MAX_COMPARTMENTS) {
    Serial.printf("[%s] Bo qua lenh mo ngan #%d (khong ton tai)\n", LOCKER_ID, compartment);
    return;
  }
  openDoor(compartment, correlationId);
}

void connectWifi() {
  showLcd("Dang noi Wi-Fi", WIFI_SSID);
  Serial.printf("[%s] Dang ket noi Wi-Fi %s", LOCKER_ID, WIFI_SSID);
  WiFi.mode(WIFI_STA);
  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
  while (WiFi.status() != WL_CONNECTED) {
    delay(300);
    Serial.print(".");
  }
  Serial.println(" THANH CONG!");
  configTime(0, 0, "pool.ntp.org", "time.nist.gov");
}

bool connectMqtt() {
  if (openDoorList().length() == 0) showLcd("Dang noi MQTT", MQTT_USE_TLS ? "Bao mat TLS..." : "Khong TLS...");
  String clientId = String("esp32-") + LOCKER_ID + "-" + String((uint32_t)ESP.getEfuseMac(), HEX);

  bool connected = strlen(MQTT_USER) > 0
      ? mqttClient.connect(clientId.c_str(), MQTT_USER, MQTT_PASS)
      : mqttClient.connect(clientId.c_str());

  if (connected) {
    mqttClient.subscribe(topicCmdOpen.c_str(), 1);
    mqttClient.subscribe(topicDisplay.c_str(), 0);
    Serial.printf("[%s] Ket noi MQTT THANH CONG! Lang nghe: %s\n", LOCKER_ID, topicCmdOpen.c_str());
    publishHeartbeat();
    lastHeartbeatMs = millis();
    showIdleLcd();
  } else {
    Serial.printf("[%s] Ket noi MQTT that bai (ma=%d)\n", LOCKER_ID, mqttClient.state());
    showIdleLcd();
  }
  return connected;
}

// Đóng cửa một ngăn (nút xanh lá). Còn ngăn khác đang mở thì bấm tiếp để đóng ngăn đó.
void closeDoor(int compartment) {
  if (compartment < 1 || compartment > MAX_COMPARTMENTS || !doors[compartment].isOpen) {
    showLcd("Khong co ngan mo", "Nhap 6 so + #", 1500);
    return;
  }
  queueEventForDoor("door_closed", compartment);
  doors[compartment].isOpen = false;
  doors[compartment].idCount = 0;
  if (compartment <= LED_COUNT) digitalWrite(COMPARTMENT_PINS[compartment - 1], LOW);

  // Chọn ngăn còn mở khác cho lần bấm sau; tất cả đã đóng thì mới xoay chốt Servo về 0 độ (KHÓA LẠI)
  lastOpened = -1;
  for (int i = 1; i <= MAX_COMPARTMENTS; i++) {
    if (doors[i].isOpen) lastOpened = i;
  }
  if (lastOpened == -1) lockServo.write(0);

  String openList = openDoorList();
  showLcd("DA DONG NGAN #" + String(compartment), openList.length() > 0 ? "Con mo: " + openList : "Cam on quy khach", 2500);
  Serial.printf("[%s] <<< DA DONG NGAN #%d (LED OFF).\n", LOCKER_ID, compartment);
}

// Báo lỗi cửa (nút đỏ): ngăn đang mở gần nhất, hoặc ngăn 5 nếu không có ngăn nào mở
void triggerDoorFault() {
  int comp = lastOpened >= 1 ? lastOpened : 5;
  showLcd("CANH BAO LOI!", "Ngan #" + String(comp) + " fault", 3000);
  Serial.printf("[%s] !!! MO PHONG LOI CUA (FAULT) TAI NGAN #%d.\n", LOCKER_ID, comp);
  queueEventForDoor("fault", comp);
}

// Cửa mở quá lâu không đóng lại: tự báo lỗi một lần để nhân viên vận hành kiểm tra
void checkDoorsLeftOpen() {
  for (int i = 1; i <= MAX_COMPARTMENTS; i++) {
    if (!doors[i].isOpen || doors[i].alertSent) continue;
    if (millis() - doors[i].openedAtMs < DOOR_OPEN_ALERT_MS) continue;
    doors[i].alertSent = true;
    showLcd("#" + String(i) + " CHUA DONG CUA", "Hay dong cua!", 5000);
    Serial.printf("[%s] !!! NGAN #%d MO QUA LAU, BAO FAULT.\n", LOCKER_ID, i);
    queueEventForDoor("fault", i);
  }
}

void setup() {
  Serial.begin(115200);
  delay(200);

  for (int i = 0; i < LED_COUNT; i++) {
    pinMode(COMPARTMENT_PINS[i], OUTPUT);
    digitalWrite(COMPARTMENT_PINS[i], LOW);
  }
  pinMode(BTN_CLOSE_DOOR_PIN, INPUT_PULLUP);
  pinMode(BTN_FAULT_PIN, INPUT_PULLUP);

  // Khởi tạo LCD 16x2 I2C và Servo ở vị trí khóa (0°)
  Wire.begin(21, 22);
  lcd.init();
  lcd.backlight();
  lockServo.attach(SERVO_PIN);
  lockServo.write(0);

  String prefix = String(MQTT_TOPIC_PREFIX);
  topicCmdOpen = prefix + "locker/" + LOCKER_ID + "/cmd/open";
  topicDisplay = prefix + "locker/" + LOCKER_ID + "/display";
  topicOtpSubmit = prefix + "locker/" + LOCKER_ID + "/otp/submit";
  topicEvent = prefix + "locker/" + LOCKER_ID + "/event";
  topicHeartbeat = prefix + "locker/" + LOCKER_ID + "/heartbeat";

  connectWifi();

  if (MQTT_USE_TLS) {
    tlsClient.setInsecure();
    mqttClient.setClient(tlsClient);
  } else {
    mqttClient.setClient(plainClient);
  }
  mqttClient.setServer(MQTT_HOST, MQTT_PORT);
  mqttClient.setBufferSize(512);
  mqttClient.setCallback(onMqttMessage);

  connectMqtt();
}

void loop() {
  unsigned long now = millis();

  // Mất kết nối thì thử nối lại mỗi 5 giây; các nút và bàn phím bên dưới vẫn hoạt động
  if (mqttClient.connected()) {
    mqttClient.loop();
  } else if (now - lastReconnectAttemptMs > 5000) {
    connectMqtt();
    lastReconnectAttemptMs = millis();
  }

  // Quay lại màn hình chờ sau khi hết thời gian hiện thông báo tạm trên LCD
  if (lcdMessageUntilMs > 0 && now >= lcdMessageUntilMs) {
    lcdMessageUntilMs = 0;
    showIdleLcd();
  }

  // Gửi heartbeat định kỳ
  if (mqttClient.connected() && now - lastHeartbeatMs >= HEARTBEAT_INTERVAL_MS) {
    lastHeartbeatMs = now;
    publishHeartbeat();
  }

  // Đọc phím bấm trên bàn phím màng 4x4
  char key = keypad.getKey();
  if (key) {
    if (key >= '0' && key <= '9') {
      if (typedOtp.length() < 6) {
        typedOtp += key;
        showIdleLcd();
      }
    } else if (key == '*') {
      typedOtp = "";
      showLcd("Da xoa ma OTP", "Nhap 6 so + #", 1000);
    } else if (key == '#') {
      submitTypedOtp();
    }
  }

  // Nút xanh lá: đóng cửa
  if (digitalRead(BTN_CLOSE_DOOR_PIN) == LOW && now - lastClosePressMs > 400) {
    lastClosePressMs = now;
    closeDoor(lastOpened);
  }

  // Nút đỏ: giả lập lỗi fault
  if (digitalRead(BTN_FAULT_PIN) == LOW && now - lastFaultPressMs > 400) {
    lastFaultPressMs = now;
    triggerDoorFault();
  }

  // Hỗ trợ gõ lệnh trong Serial Monitor: "close" (ngăn mở gần nhất), "close 3" (đúng ngăn 3), "fault"
  if (Serial.available()) {
    String cmd = Serial.readStringUntil('\n');
    cmd.trim();
    cmd.toLowerCase();
    if (cmd == "close") closeDoor(lastOpened);
    else if (cmd.startsWith("close ")) closeDoor(cmd.substring(6).toInt());
    else if (cmd == "fault") triggerDoorFault();
  }

  checkDoorsLeftOpen();
  sendPendingEvents();
}

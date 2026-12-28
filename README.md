# Smart Locker

Hệ thống tủ khóa thông minh quản lý giao nhận hàng hóa. Đồ án môn Phát triển hệ thống nhúng.

Phần cứng tủ được mô phỏng bằng ESP32 trên Wokwi, giao tiếp với backend qua MQTT.

## Cấu trúc thư mục

| Thư mục | Nội dung |
| --- | --- |
| `backend/` | Spring Boot 3 (Java 21): REST API, MQTT, PostgreSQL, gửi Email/SMS |
| `web/` | Giao diện React (Vite + Tailwind, PWA) dùng chung cho Web, Android và Desktop |
| `android/` | Ứng dụng Android (Capacitor, đóng gói từ `web/`) cho người nhận và shipper |
| `desktop/` | Ứng dụng Windows (Electron, đóng gói từ `web/`) cho nhân viên vận hành và quản trị viên |
| `firmware/` | Mã ESP32 (Arduino C++) và file mạch Wokwi (`diagram.json`) |
| `docs/` | Tài liệu: SRS, thiết kế, test, nhật ký dùng AI |
| `mosquitto/` | Cấu hình MQTT broker cho môi trường local |

Tài liệu dự án đầy đủ (kế hoạch, SRS, use case, thiết kế, kiểm thử): xem link trong `docs/README.md`.

## Chạy môi trường local

Yêu cầu: JDK 21, Node.js 22 trở lên, Git, Docker Desktop.

```bash
cp .env.example .env        # lần đầu; Windows PowerShell: Copy-Item .env.example .env
docker compose up -d        # bật PostgreSQL và Mosquitto
docker compose ps           # cả hai phải ở trạng thái running
```

Backend:

```bash
cd backend
./mvnw spring-boot:run      # Windows: mvnw.cmd spring-boot:run
# kiểm tra: http://localhost:8080/actuator/health  ->  {"status":"UP"}
```

Cổng 8080 đang bị chương trình khác dùng: thêm `SERVER_PORT=8081` vào `.env`, chạy lại Backend, rồi chọn **Local (8081)** ở màn hình S4 trên Web.

Web:

```bash
cd web
npm install                 # lần đầu
npm run dev                 # mở http://localhost:5173
```

App Desktop (PowerShell, chạy trong thư mục `web`):

```powershell
$env:VITE_APP_MODE="desktop"; npm run build; robocopy dist ..\desktop\renderer /MIR
cd ..\desktop; npm install; npm start          # đóng gói file .exe: npm run build:win
```

App Android (cần Android Studio; PowerShell, chạy trong thư mục `web`):

```powershell
$env:VITE_APP_MODE="mobile"; npm run build; npx cap sync android
cd ..\android; .\gradlew.bat assembleDebug
```

Tủ mô phỏng: làm theo [firmware/README.md](firmware/README.md). Tủ hiện `OFFLINE` cho tới khi Wokwi gửi nhịp sống đầu tiên.

## Tài khoản mẫu và cách khóa bản demo công khai

Lần chạy đầu, Backend tạo sẵn 4 tài khoản `recipient`, `courier`, `operator`, `admin` (mật khẩu `Locker@123`) để thử nhanh trên máy cá nhân.

Mật khẩu này ai đọc README cũng biết, nên khi đưa lên Internet hãy đổi:

1. Trên Render: đặt biến `APP_DEMO_PASSWORD` bằng một mật khẩu riêng. Tài khoản mẫu nào còn dùng mật khẩu cũ sẽ được đổi theo khi Backend khởi động lại.
2. Trên Vercel: đặt biến `VITE_SHOW_DEMO_LOGIN=false` rồi triển khai lại để ẩn 4 nút đăng nhập nhanh.

## Quy trình làm việc nhóm

Xem [CONTRIBUTING.md](CONTRIBUTING.md). Tóm tắt: không đẩy thẳng lên `main`, mỗi việc một nhánh `feature/...`, mở pull request, có ít nhất một người khác xem trước khi gộp.

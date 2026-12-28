# Hợp đồng MQTT

Mọi thay đổi ở file này phải báo cả nhóm. Backend và firmware cùng tuân theo.

| Topic | Hướng | Payload (JSON) | Ý nghĩa |
| --- | --- | --- | --- |
| `locker/{lockerId}/cmd/open` | Backend → tủ | `{"compartment": 3, "correlationId": "<uuid>"}` | Lệnh mở khóa một ngăn (bật LED + xoay Servo) |
| `locker/{lockerId}/event` | Tủ → backend | `{"type": "door_opened"\|"door_closed"\|"fault", "compartment": 3, "correlationId": "<uuid>", "ts": "<ISO-8601>"}` | Sự kiện cửa, lỗi |
| `locker/{lockerId}/heartbeat` | Tủ → backend | `{"ts": "<ISO-8601>"}` | Nhịp sống, gửi định kỳ |
| `locker/{lockerId}/otp/submit` | Tủ → backend | `{"otp": "482916", "ts": "<ISO-8601>"}` | Người nhận bấm 6 số OTP + `#` trên bàn phím 4×4 của tủ |
| `locker/{lockerId}/display` | Backend → tủ | `{"line1": "SAI MA OTP!", "line2": "Vui long thu lai"}` | Phản hồi hiển thị lên màn hình LCD 16×2 của tủ (tối đa 16 ký tự mỗi dòng, không dấu) |

Quy ước chung:
- `lockerId` dạng `L01`, `L02`... Số ngăn từ 1 đến 9.
- Tủ mới tạo ở trạng thái `OFFLINE`, nhận heartbeat đầu tiên mới chuyển `ONLINE`. Mất 3 heartbeat liên tiếp: backend đánh dấu tủ ngoại tuyến.
- `ts` có thể vắng khi tủ chưa đồng bộ được giờ. Backend luôn dùng giờ của máy chủ.
- Trên môi trường demo công khai (hoặc EMQX Cloud), thêm tiền tố ngẫu nhiên `MQTT_TOPIC_PREFIX` vào trước mọi topic.

Quy ước về sự kiện cửa (`event`):
- Tủ trả lại đúng `correlationId` của lệnh đã nhận.
- Một ngăn đang mở mà nhận thêm lệnh mở khác thì tủ nhớ cả hai mã. Khi đóng cửa, tủ gửi `door_closed` cho từng mã.
- Backend chỉ nhận sự kiện có `correlationId` khớp đúng tủ và đúng ngăn của lệnh. Không khớp thì bỏ qua và ghi nhật ký `MQTT_MISMATCH`.
- Sự kiện trùng lặp chỉ được xử lý một lần.
- `door_opened` hoặc `door_closed` tới sau khi lệnh đã quá 10 giây vẫn được ghi nhận, vì cửa thật đã mở hoặc đóng.
- Tủ mất mạng thì giữ sự kiện lại (tối đa 20) và gửi bù theo đúng thứ tự khi có mạng.

Quy ước về lỗi (`fault`):
- Tủ gửi `fault` khi bấm nút đỏ, hoặc khi cửa mở quá 3 phút chưa đóng (`DOOR_OPEN_ALERT_MS` trong `config.h`).
- Không có ngăn nào đang mở thì `fault` không kèm `correlationId`.
- Ngăn báo lỗi chuyển sang `FAULT` và không được cấp cho đơn mới. Cửa đóng lại sau đó vẫn hoàn tất đơn, nhưng ngăn giữ `FAULT` cho tới khi nhân viên kiểm tra và khôi phục ở màn hình S11.

Các dòng chữ backend gửi lên LCD sau khi nhận `otp/submit`:

| line1 | line2 | Khi nào |
| --- | --- | --- |
| `DANG MO TU...` | `Vui long doi` | Lệnh mở ngăn này vừa được gửi, đang chờ tủ |
| `SAI MA OTP!` | `Vui long thu lai` | Không có đơn nào của tủ này khớp mã |
| `KHOA BAN PHIM` | `Doi 60 giay` | Sai 3 lần liên tiếp. Khóa 60 giây, lần sau lâu gấp đôi, tối đa 15 phút |
| `MA HET HIEU LUC` | `Xin cap ma moi` | Mã đúng nhưng đã hết hạn 24 giờ hoặc bị khóa |
| `TU DANG BAN` | `Thu lai sau` | Chưa gửi được lệnh mở |

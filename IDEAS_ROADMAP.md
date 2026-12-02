# Tổng Hợp Ý Tưởng & Định Hướng Nâng Cấp Dự Án (Gọn Phòng / Nhà Trọ IoT)

Tài liệu này tổng hợp các ý tưởng kiến trúc, nghiệp vụ, phân quyền, AI miễn phí và tích hợp phần cứng ESP32 cho dự án **Do-An-20**.

---

## 1. Chuyển Đổi Mô Hình: Từ Quản Lý Người Dùng → Quản Lý Phòng Ở (Nhà Trọ)

Hiện tại trong codebase, phòng chỉ là chuỗi `roomName` và `esp32Id` nằm trên `UserModel` (`app/src/main/java/com/example/doan20/model/UserModel.kt`), còn `DeviceModel` gắn theo `userId`. Khi chuyển sang mô hình **Phòng ở → Người dùng → Thiết bị/Vật dụng** (phù hợp cho KTX, phòng ghép hoặc nhà trọ):

### A. Cấu trúc dữ liệu đề xuất
1. **Collection `rooms` (`RoomModel`) — Lấy Phòng làm trung tâm:**
   - `id`, `roomName` (VD: Phòng 101), `floor` (Tầng 1), `price` (giá thuê/tháng), `capacity` (sức chứa tối đa), `status` (`empty` | `occupied` | `maintenance`).
   - `esp32Id`: **gắn 1 mã ESP32 chung cho cả phòng** (thay vì gắn lên từng người dùng).
2. **Cập nhật `UserModel`:**
   - Thêm `roomId` (rỗng nếu mới đăng ký, chưa xếp phòng), `phone`, `roomRole` (`leader` | `member`), `moveInDate`.
   - **Khóa quyền tự sửa `roomName` và `esp32Id`** ở phía khách thuê (`EditProfileBottomSheet.kt`): người thuê chỉ nhận `esp32Id` từ phòng được Admin gán.
3. **Phân loại tài sản trong `DeviceModel`:**
   - Thêm `roomId` và `ownerType`:
     - `"room"` (**Tài sản chung của phòng trọ**): điều hòa, bình nóng lạnh, đèn trần, quạt, giường tủ do chủ trọ bàn giao.
     - `"personal"` (**Đồ cá nhân**): đồ dùng riêng của từng người thuê.
4. **Mở rộng nghiệp vụ nhà trọ (tùy chọn):**
   - `maintenance_requests`: phiếu báo hỏng tài sản phòng do khách gửi tới Admin.
   - `invoices`: hóa đơn tiền phòng + điện/nước hàng tháng.

### B. Luồng nghiệp vụ & Giao diện mới
- **Query thiết bị phía User (`MainActivity.kt`):**
  - Load **Thiết bị chung của phòng** (`roomId == user.roomId && ownerType == "room"`) **+** **Đồ cá nhân của mình** (`userId == uid && ownerType == "personal"`), giúp nhiều người ở ghép cùng phòng đều bật/tắt được đèn/quạt chung qua cùng 1 ESP32.
- **Kiểm tra trùng chân GPIO theo phòng:**
  - Khi thêm thiết bị IoT mới, kiểm tra trùng `gpioPin` trên toàn bộ thiết bị của **cùng phòng** để tránh 2 thành viên gán đè lên 1 chân ESP32.
- **Màn hình Admin (`AdminDashboardActivity` & Chi tiết phòng):**
  - **Dashboard:** Đổi sang danh sách **Phòng**; thẻ thống kê *Tổng phòng (đang thuê/trống)*, *Cư dân (đã xếp/chờ xếp phòng)*, *Thiết bị (hoạt động/hỏng/đang bật)*.
  - **Filter nhanh:** `Tất cả` · `Đang ở` · `Phòng trống` · `Đang bật điện` · `Có đồ hỏng`.
  - **Chi tiết phòng:** Xem & thêm/chuyển/xóa thành viên; tách nhóm *Tài sản phòng* vs *Đồ thành viên* vs *Đồ hỏng*; nút **"Tắt toàn bộ thiết bị phòng"** (hữu ích khi phòng trống quên tắt điện).
- **Màn hình Khách thuê:**
  - Nếu chưa có `roomId`: hiển thị trạng thái *"Chờ chủ trọ xếp phòng"* (hoặc nhập mã phòng do chủ trọ cấp).
  - Thêm nút **"Báo hỏng"** trên tài sản phòng để gửi yêu cầu sang Admin.

---

## 2. Phân Quyền (RBAC) & Bảo Mật

**Nên phân quyền rõ ràng** vì liên quan trực tiếp đến tài sản, điều khiển thiết bị IoT và quyền riêng tư:

| Vai trò | Quyền được phép | Giới hạn |
| :--- | :--- | :--- |
| **Chủ trọ (`admin`)** | • Tạo/sửa/xóa phòng, gắn `esp32Id`<br>• Xếp/chuyển/cho trả phòng<br>• Quản lý **tài sản phòng** (`ownerType == "room"`), xử lý báo hỏng<br>• Điều khiển điện phòng (nhất là phòng trống) | • Không sửa/xóa hoặc soi chi tiết **đồ cá nhân** (`personal`) của khách thuê |
| **Khách thuê (`user` / `tenant`)** | • Bật/tắt thiết bị chung của phòng mình<br>• Gửi báo hỏng tài sản phòng<br>• Toàn quyền thêm/sửa/xóa đồ cá nhân của mình | • Không tự đổi `roomId`, `esp32Id`<br>• Không được xóa hoặc sửa tài sản gốc do chủ trọ bàn giao<br>• Không xem/điều khiển phòng khác |
| **Trưởng phòng (`leader`)** *(tùy chọn khi ở ghép)* | • Như khách thuê + xem hóa đơn phòng, quản lý thành viên cùng phòng | • Không xóa tài sản chủ trọ |

> **Lưu ý bảo mật cần sửa trong `LoginActivity.kt`:**
> Hiện tại code đang kiểm tra `val isAdmin = role == "admin" || email.contains("admin", ignoreCase = true)`. Cần **bỏ điều kiện `email.contains("admin")`**, chỉ tin vào trường `role` trong DB và khóa quyền tự sửa `role`, `roomId`, `esp32Id` bằng Security Rules / Backend.

---

## 3. Kiến Trúc Backend: Giữ Firebase Hay Dựng Server Riêng?

### Lợi ích khi có Server riêng + MQTT Broker riêng (Mosquitto / EMQX)
1. **Bảo mật IoT:** Thay thế `broker.hivemq.com:1883` công khai bằng Broker riêng có `username/password` và phân quyền topic (ACL) theo từng phòng/ESP32.
2. **Đồng bộ trạng thái 24/7:** Server lắng nghe MQTT liên tục → ghi nhận trạng thái nút nhấn vật lý, trạng thái **Online/Offline (LWT)** của ESP32 và lịch sử bật/tắt ngay cả khi mọi điện thoại đều tắt app.
3. **Quản lý tài khoản & Cron:** Chủ trọ tạo/khóa tài khoản khách thuê không làm văng phiên đăng nhập Admin; chạy tác vụ hẹn giờ chốt hóa đơn hoặc cảnh báo phòng trống còn bật điện.
4. **Tối ưu lưu trữ ảnh & mở rộng Web:** Lưu ảnh dạng file/URL nhẹ thay cho chuỗi `imageBase64` nặng trong Firestore; dễ làm thêm trang Web Admin dùng chung API.

### 2 phương án triển khai
- **Phương án 1 (Server Full):** Backend riêng (Node.js/NestJS hoặc Python FastAPI) + DB (PostgreSQL/MongoDB) + Mosquitto MQTT; Android gọi API/WebSocket.
- **Phương án 2 (Hybrid — nhanh & giữ code cũ):** Giữ nguyên **Firebase Auth + Firestore** cho giao diện realtime trên Android; bổ sung **mini-server / Cloudflare Workers (0đ, không cần thẻ)** làm proxy bảo mật API Key AI và làm cầu nối khi cần.

---

## 4. Tích Hợp AI 100% Miễn Phí (0đ)

### A. Bộ Model Vision Miễn Phí & Chiến Lược Fallback
1. **Nguồn chính: `gemma-3-27b-it` (hoặc Gemini Flash Free Tier) qua Google AI Studio**
   - Miễn phí không cần thẻ tín dụng (~30 RPM, **14.400 request/ngày**, 15.000 TPM cho `gemma-3-27b-it`).
   - Nhận diện ảnh tốt, trả về tiếng Việt tự nhiên. *(Hoặc dùng **Firebase AI Logic** nếu muốn chạy thuần trong hệ sinh thái Firebase).*
   - *Lưu ý:* Chỉ dùng **Gemma 3** bản 4B/12B/27B (`-it`) vì hỗ trợ Vision (Gemma 2 và Gemma 3 1B chỉ hỗ trợ text).
2. **Nguồn dự phòng & Chuyên OCR: NVIDIA Nemotron VL / `openrouter/free` qua OpenRouter**
   - `nvidia/nemotron-3.5-super-vl:free` hoặc `nvidia/nemotron-nano-12b-v2-vl:free` (rất mạnh về đọc chữ/số OCR).
   - Hoặc dùng auto-router `openrouter/free` để tự chuyển sang model vision miễn phí đang hoạt động.
   - Hạn mức free OpenRouter: 20 RPM, 50 request/ngày (1.000/ngày nếu từng nạp ≥ $10).
3. **Dự phòng Offline trên Android:** **Google ML Kit** (chạy trực tiếp trên máy khi mất mạng, cần bảng map nhãn sang tiếng Việt).
4. **Mẹo tối ưu quota & bảo mật:**
   - Gọi AI thông qua Proxy/Server (giấu API Key, không nhúng vào APK).
   - Resize/nén ảnh xuống `640px – 800px` trước khi gửi AI.
   - Tránh gửi ảnh giấy tờ nhạy cảm (CCCD) lên gói AI miễn phí công cộng.

### B. Cách để AI đọc được dữ liệu vật dụng thật trong DB
- **Cách 1 — Context Injection (Dễ, hợp Gemma 3 & Nemotron):**
  - Lấy `deviceList` / tóm tắt phòng từ Firestore, **bắt buộc lọc bỏ `imageBase64`** (chỉ giữ `name`, `category`, `status`, `isOn`, `gpioPin`, `purchasePrice`, `note`) thành JSON gọn rồi nhồi vào prompt gửi AI.
- **Cách 2 — Function Calling / AI Agent (Khi nhiều phòng & điều khiển IoT):**
  - Định nghĩa các hàm `getRooms`, `getRoomDevices`, `controlDevice` để AI tự gọi truy vấn theo từng phòng và đề xuất lệnh MQTT qua `MqttManager` (luôn có bước **bấm Xác nhận** từ người dùng).

### C. Các tính năng AI cụ thể theo vai trò
- **Phía Khách thuê (User):**
  1. **Chụp ảnh tự điền form (`AddItemActivity.kt`):** Tự điền tên đồ vật, chọn danh mục (`Nội thất`, `Điện tử`, `Đồ dùng cá nhân`, `Khác`), gợi ý ghi chú; nếu là `Điện tử` tự mở phần nhập chân `GPIO`.
  2. **Báo hỏng thông minh:** Chụp ảnh đồ hư hỏng → AI mô tả sơ bộ tình trạng gửi Chủ trọ.
  3. **Chat hỏi đáp đồ trong phòng:** Hỏi đồ hỏng, thiết bị đang bật, tổng giá trị tài sản *(chỉ đọc dữ liệu đúng `roomId` của khách đó)*.
  4. **Quét camera bật/tắt nhanh IoT *(nâng cao)*:** Đưa camera vào đèn/quạt → AI nhận diện và hiện nút bật/tắt MQTT ngay.
- **Phía Chủ trọ (Admin):**
  1. **Kiểm kê bàn giao phòng qua ảnh (Check-in / Check-out):** Chụp góc phòng → AI đối chiếu ảnh với danh sách tài sản phòng trong DB để báo *đủ / thiếu / hư hỏng*.
  2. **Nhập nhanh tài sản & Đọc đồng hồ điện/nước (OCR):** Chụp đồ mới để auto-fill; chụp công tơ điện/nước (thế mạnh **Nemotron VL**) để đọc chỉ số lập hóa đơn.
  3. **Trợ lý tổng hợp toàn khu trọ:** Hỏi nhanh phòng trống, tổng hợp đồ hỏng, phòng trống nhưng quên tắt điện *(ẩn đồ cá nhân `personal` của khách)*.
  4. **Ra lệnh IoT hàng loạt & Cảnh báo ưu tiên:** Nhắn *"Tắt hết điện các phòng đang trống"* → AI gom danh sách thiết bị và chờ Admin **Xác nhận** gửi MQTT; tóm tắt bất thường (phòng trống bật điện, thiết bị/ESP32 lỗi).
  5. **Soạn thông báo cho khách thuê:** Tạo nhanh tin nhắn nhắc tiền phòng, lịch sửa chữa dựa trên dữ liệu thật của phòng.

---

## 5. Áp Dụng Repo `DACS` Vào `firmware_esp32`

Repo `DACS/DACS` là một phòng thông minh hoàn chỉnh gồm **Node.js Web Dashboard** (`server.js` + `web/`, cổng `3001`) và **Firmware ESP32** (NeoPixel GPIO `25`, radar hiện diện LD2410 GPIO `16, 17`, 2 cảm biến ánh sáng LDR GPIO `33, 35`, chiết áp POT GPIO `34`, Button GPIO `32`, LCD I2C `0x27`, đồng bộ giờ NTP).

### 2 hướng tích hợp vào `firmware_esp32`
1. **Gộp vào cùng 1 ESP32 (`firmware_esp32`):**
   - Copy thư viện phần cứng từ `DACS/DACS/lib/` (`Button`, `LCDDisplay`, `LD2410`, `LDRSensor`, `NeoPixelDisplay`, `POTSensor`) và `SystemState.h`, `StorageManager.*`, `TimeService.*` sang `firmware_esp32` (bỏ `WifiManager` và `MQTTManager` của `DACS` để dùng chung `NetworkManager` và `MqttService` của `firmware_esp32`).
   - **Khóa các chân GPIO bị `DACS` chiếm** trong `Device.cpp` (`isValidOutputPin`) và `DeviceManager.cpp` (`getAutoButtonPin`): **16, 17, 21, 22, 25, 32, 33, 34, 35** để không đụng khi App Android cấp phát Relay mới (còn lại các chân `4, 5, 13, 14, 15, 18, 19, 23, 26, 27`).
   - Chuẩn hóa topic MQTT theo `<MAC6>`: mở rộng `doan20/<MAC6>/smartlight/cmd` & `status` (hoặc ánh xạ bật/tắt NeoPixel qua `doan20/<MAC6>/device/<id>/switch` để App Android hiện tại điều khiển được ngay).
2. **Tách board riêng trong `firmware_esp32/platformio.ini` (Multi-env):**
   - Tạo `[env:room_relay]` cho phòng thường và `[env:room_smart_dacs]` cho phòng dùng phần cứng `DACS`, đồng thời sửa `DACS` lấy `<MAC6>` động theo chuẩn `doan20/<MAC6>/...`.

### Lưu ý khi nạp ESP32 trên máy hiện tại
- Kiểm tra đúng cổng COM (`COM4` - `Silicon Labs CP210x`, thay vì `COM6`), thêm `upload_speed = 115200` trong `platformio.ini`, hoặc cập nhật driver CP210x từ bản `6.7.6.2130` (2018) lên **CP210x Universal Windows Driver (v11.x)** để tránh lỗi `PermissionError(13, ..., 31)`.

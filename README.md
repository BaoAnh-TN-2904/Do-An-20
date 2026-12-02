# Gọn Phòng (Do-An-20)

Ứng dụng Android & Backend Node.js + SQLite quản lý nhà trọ / phòng ghép thông minh, phân quyền 2 vai trò (`admin` - Chủ nhà, `user` - Người thuê), tích hợp AI Gateway tự cấu hình qua `.env.ai` và điều khiển thiết bị IoT ESP32 qua MQTT.

---

## 📌 Công Nghệ Sử Dụng

- **Android App:** Kotlin, Android SDK 35 (ViewBinding, OkHttp REST + WebSocket, Edge-to-Edge UI).
- **Backend & Database:** Node.js (Express, WebSocket `ws`, `bcryptjs`, `jsonwebtoken`), SQLite (`node:sqlite`), đồng bộ MQTT.
- **AI Gateway:** Đọc cấu hình trực tiếp từ `.env.ai` (Primary Google AI Studio `gemma-3-27b-it`, Fallback OpenRouter Vision, Custom/Local OpenAI-compatible).
- **IoT ESP32 (Giữ nguyên):** MQTT (`broker.hivemq.com`) qua `MqttManager` và `firmware_esp32`.

---

## 🔑 Tài Khoản Mẫu & Phân Quyền (2 Role)

Cấu hình khởi tạo nằm trong `.env`:

| Vai trò | Email mẫu | Mật khẩu | Quyền hạn |
| :--- | :--- | :--- | :--- |
| **Chủ nhà (`admin`)** | `admin@gmail.com` | `123456` | Tạo/sửa/xóa phòng, gắn `esp32Id`, xếp/chuyển/gỡ cư dân, tạo tài khoản khách thuê, quản lý tài sản phòng (`room`), tắt toàn bộ điện phòng, xem trạng thái AI Gateway. **Không xem/sửa/xóa đồ cá nhân (`personal`) của khách.** |
| **Người thuê (`user`)** | `user@doan20.local` | `123456` | Nhập mã phòng hoặc chờ chủ nhà xếp phòng; bật/tắt & báo hỏng tài sản phòng (`room`); toàn quyền thêm/sửa/xóa đồ cá nhân (`personal`). **Không tự sửa `role`, `roomId`, `esp32Id`, không sửa/xóa tài sản phòng.** |

---

## 🤖 Tự Cấu Hình Model AI (`.env.ai`)

Mở file `.env.ai` ở thư mục gốc để tự cấu hình đường dẫn (`BASE_URL`), tên model (`MODEL`), API key (`API_KEY`) và thứ tự fallback (`AI_PROVIDER_ORDER=primary,fallback,local`):

- **Primary:** Google AI Studio (`gemma-3-27b-it`)
- **Fallback / OCR:** OpenRouter (`nvidia/nemotron-nano-12b-v2-vl:free` hoặc `openrouter/free`)
- **Custom / Local:** Ollama / LM Studio / endpoint OpenAI-compatible

Thay đổi trong `.env.ai` có hiệu lực ngay trên `/api/ai/*` mà không cần build lại APK.

---

## 🛠️ Chạy Backend & Ứng Dụng Android

1. **Khởi chạy Node.js Server:**
   ```bash
   cd server
   npm install
   npm start
   ```
   Kiểm tra test backend:
   ```bash
   cd server
   npm test
   ```
2. **Cấu hình kết nối Android:**
   - Emulator mặc định dùng `SERVER_BASE_URL=http://10.0.2.2:3000` trong `.env`.
   - Điện thoại thật cùng WiFi có thể dùng nút **"Cấu hình địa chỉ Server"** ngay trên màn hình Đăng nhập để nhập IP LAN (vd: `http://192.168.1.10:3000`).
3. **Biên dịch Android:**
   ```bash
   ./gradlew.bat assembleDebug
   ```

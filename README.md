# Gọn Phòng (Do-An-20)

**Gọn Phòng** là hệ thống quản lý nhà trọ / phòng ở thông minh gồm **ứng dụng Android (Kotlin)** và **Backend Node.js + SQLite**, hỗ trợ:
- Quản lý theo mô hình **Phòng → Người thuê → Tài sản/Thiết bị** (tách biệt tài sản chung của phòng và đồ cá nhân).
- Phân quyền **2 vai trò** rõ ràng: **`admin` (Chủ nhà)** và **`user` (Người thuê)**.
- Điều khiển thiết bị điện IoT (**ESP32**) qua giao thức **MQTT** theo thời gian thực.
- **Trợ lý AI** tự cấu hình qua file `.env.ai`: nhận diện ảnh tự điền thông tin vật dụng và chatbot hỏi đáp / thêm nhanh vật dụng 1 chạm.

---

## Kiến trúc dự án

```text
Do-An-20/
├── app/                # Ứng dụng Android (Kotlin, OkHttp REST + WebSocket, MQTT)
├── server/             # Backend Node.js (Express, SQLite, JWT, WebSocket, MQTT sync, AI Gateway)
├── firmware_esp32/     # Firmware IoT ESP32 (PlatformIO)
├── .github/workflows/  # GitHub Actions tự động test & build APK phát hành GitHub Releases
├── .env.example        # Mẫu cấu hình Backend, tài khoản mẫu, MQTT
└── .env.ai.example     # Mẫu cấu hình đường dẫn & API key các model AI
```

---

## Yêu cầu môi trường

- **Node.js** `>= 22` (khuyên dùng `v24+`, sử dụng `node:sqlite` tích hợp sẵn, không cần cài DB ngoài).
- **JDK 17+** (hoặc sử dụng JBR đi kèm Android Studio).
- **Android Studio** hoặc dòng lệnh **Gradle Wrapper** (`gradlew.bat` / `./gradlew`).
- *(Tùy chọn)* **Cloudflare Tunnel (`cloudflared`)** nếu muốn kết nối điện thoại thật từ xa qua 4G/Wi-Fi khác mạng.

---

## Hướng dẫn chạy Project

### Bước 1: Tạo file cấu hình `.env` và `.env.ai`
Tại thư mục gốc dự án, tạo 2 file từ bản mẫu:

```bash
cp .env.example .env
cp .env.ai.example .env.ai
```
*(Trên Windows PowerShell dùng `Copy-Item .env.example .env` và `Copy-Item .env.ai.example .env.ai`.)*

1. Mở `.env` để kiểm tra cấu hình server, cổng (`SERVER_PORT=3000`) và tài khoản seed mặc định:
   - **Chủ nhà (`admin`):** `admin@gmail.com` / `123456`
   - **Người thuê (`user`):** `user@doan20.local` / `123456`
2. Mở `.env.ai` để điền API Key miễn phí cho các model AI (có hiệu lực ngay trên server, không cần build lại APK):
   - **Primary (`AI_PRIMARY_API_KEY`):** Lấy tại https://aistudio.google.com/apikey (mặc định model `gemini-3.5-flash-lite`).
   - **Fallback (`AI_FALLBACK_API_KEY`):** Lấy tại https://openrouter.ai/keys (mặc định model `nvidia/nemotron-3.5-super-vl:free`).
   - **Local (`AI_LOCAL_ENABLED=true`):** Dùng cho Ollama / LM Studio chạy nội bộ.

### Bước 2: Cài đặt và khởi chạy Backend Node.js
```bash
cd server
npm install
npm test        # Chạy kiểm thử tự động RBAC, SQLite & AI Gateway
npm start       # Khởi động server tại cổng 3000
```
Khi khởi chạy lần đầu, hệ thống tự tạo database SQLite tại `server/data/doan20.db` cùng 2 phòng mẫu (`Phòng 101` mã `P101`, `Phòng 102` mã `P102`) và các tài khoản mẫu.

### Bước 3: Kết nối từ Ứng dụng Android
Bạn có thể mở bằng Android Studio hoặc build APK trực tiếp bằng dòng lệnh:
```powershell
.\gradlew.bat assembleDebug
```
File APK xuất ra tại `app\build\outputs\apk\debug\app-debug.apk`.

Tùy thiết bị chạy app, cấu hình địa chỉ kết nối tới server như sau:
- **Android Emulator:** Mặc định app tự trỏ `http://10.0.2.2:3000`.
- **Điện thoại thật (cùng Wi-Fi / Mobile Hotspot):** Mở màn hình **Đăng nhập** → chạm **"Cấu hình địa chỉ Server"** → nhập `http://<IP_MÁY_TÍNH>:3000` (lưu ý mở cổng TCP `3000` trên Windows Firewall nếu cần).
- **Điện thoại thật cắm cáp USB (`adb reverse`):**
  ```bash
  adb reverse tcp:3000 tcp:3000
  ```
  Sau đó nhập `http://127.0.0.1:3000` trong mục **"Cấu hình địa chỉ Server"**.
- **Điện thoại qua 4G / mạng khác (Cloudflare Quick Tunnel):**
  ```bash
  cloudflared tunnel --url http://localhost:3000
  ```
  Copy đường dẫn `https://....trycloudflare.com` dán vào mục **"Cấu hình địa chỉ Server"** trên app.

---

## Tạo bản Release tự động bằng GitHub Actions

Repo đã cấu hình sẵn workflow tại [release.yml](file:///C:/Users/HP/Desktop/Do-An-20/.github/workflows/release.yml):

1. **Cách 1 — Tạo Release khi đẩy tag phiên bản:**
   ```bash
   git tag v2.0.0
   git push origin v2.0.0
   ```
2. **Cách 2 — Chạy thủ công trên GitHub:**
   Vào tab **Actions** → chọn **Build and Release Android APK** → bấm **Run workflow** và nhập tag (mặc định `v2.0.0`).

Workflow sẽ tự động chạy `npm test` cho backend, biên dịch file `.apk` và đăng lên mục **Releases** của GitHub.
*(Nếu muốn ký bản `release` chính thức thay cho debug-signed và cố định URL server khi build CI, thêm các GitHub Secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`, và `SERVER_BASE_URL`.)*

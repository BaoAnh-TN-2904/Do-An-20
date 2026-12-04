#pragma once

// =============================================================================
// CẤU HÌNH HỆ THỐNG ESP32 (DO-AN-20)
// =============================================================================

namespace Config {
    // 1. Cấu hình WiFi
    constexpr const char* WIFI_SSID       = "ESP32_NCKH";
    constexpr const char* WIFI_PASSWORD   = "giaky123";

    // 2. Cấu hình MQTT Broker
    constexpr const char* MQTT_BROKER     = "broker.hivemq.com";
    constexpr int         MQTT_PORT       = 1883;

    // 3. Topic Prefix mặc định (ESP32 tự lấy 6 ký tự cuối MAC làm định danh)
    constexpr const char* TOPIC_ROOT      = "doan20";

    // 4. Cấu hình Relay / LED
    // true: Module Relay kích mức LOW (Active-LOW)
    // false: Module Relay kích mức HIGH (Active-HIGH, hoặc nối trực tiếp LED)
    constexpr bool RELAY_ACTIVE_LOW       = false;

    // 5. Cấu hình thời gian
    constexpr unsigned long MQTT_RETRY_INTERVAL = 5000; // ms
    constexpr unsigned long BUTTON_DEBOUNCE_MS  = 50;   // ms

#ifdef ROOM_SMART_SAMPLE
    // 6. Cấu hình phần cứng phòng mẫu thông minh (DACS)
    constexpr uint8_t PIN_POT                 = 34;
    constexpr uint8_t PIN_LDR_INDOOR          = 33;
    constexpr uint8_t PIN_LDR_OUTDOOR         = 35;
    constexpr uint8_t PIN_NEOPIXEL            = 25;
    constexpr uint16_t NEOPIXEL_COUNT         = 12;
    constexpr uint32_t NEOPIXEL_COLOR         = 0xFFFFFF;
    constexpr uint8_t PIN_MODE_BUTTON         = 32;
    constexpr uint8_t PIN_LD2410_RX           = 16;
    constexpr uint8_t PIN_LD2410_TX           = 17;
    constexpr uint8_t LCD_I2C_ADDR            = 0x27;
    constexpr int POT_MANUAL_OVERRIDE_THRESHOLD = 80;
    constexpr const char* NTP_SERVER_1        = "pool.ntp.org";
    constexpr const char* NTP_SERVER_2        = "time.nist.gov";
    constexpr int GMT_OFFSET_SECONDS          = 25200; // UTC+7
    constexpr int DAYLIGHT_OFFSET_SECONDS     = 0;
#endif
}

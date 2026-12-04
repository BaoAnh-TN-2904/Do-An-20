#include <Arduino.h>
#include "Config.h"
#include "DeviceManager.h"
#include "NetworkManager.h"
#include "MqttService.h"

#ifdef ROOM_SMART_SAMPLE
#include "SmartRoomController.h"
SmartRoomController smartRoom;
#endif

// =============================================================================
// KHỞI TẠO CÁC ĐỐI TƯỢNG (OOP CONTROLLERS)
// =============================================================================
DeviceManager   deviceManager;
NetworkManager  networkManager;
MqttService     mqttService;

void setup() {
    Serial.begin(115200);
    delay(500);

    Serial.println("\n=======================================================");
#ifdef ROOM_SMART_SAMPLE
    Serial.println("  HỆ THỐNG GỌN PHÒNG - ESP32 PHÒNG MẪU THÔNG MINH       ");
#else
    Serial.println("  HỆ THỐNG GỌN PHÒNG - ESP32 IOT OOP ARCHITECTURE       ");
#endif
    Serial.println("=======================================================");

    // 1. Khởi tạo danh sách thiết bị Relay và chân phần cứng
    deviceManager.init();

    // 2. Kết nối WiFi
    networkManager.setup(Config::WIFI_SSID, Config::WIFI_PASSWORD);

    // 3. Khởi tạo MQTT Service (tự động dùng 6 ký tự cuối MAC của ESP32)
    mqttService.setup(Config::MQTT_BROKER, Config::MQTT_PORT, Config::TOPIC_ROOT);

#ifdef ROOM_SMART_SAMPLE
    // 3b. Khởi tạo bộ điều khiển cảm biến + NeoPixel + LCD phòng mẫu
    smartRoom.begin(&mqttService);
    mqttService.setSmartCommandCallback([](const byte* payload, unsigned int length) {
        smartRoom.handleMqttCommand(payload, length);
    });
#endif

    // 4. Sau khi MQTT kết nối & nhận hết gói chờ -> đồng bộ trạng thái
    mqttService.setOnConnectedCallback([](bool isFirstBoot) {
        auto& devices = const_cast<std::vector<Device>&>(deviceManager.getDevices());
        for (auto& dev : devices) {
            if (isFirstBoot || dev.isPendingSync()) {
                mqttService.publishState(dev);
                dev.setPendingSync(false);
            }
        }
#ifdef ROOM_SMART_SAMPLE
        smartRoom.publishStatus(true);
#endif
    });

    // 5. Khi người dùng BẤM NÚT VẬT LÝ Relay tại phòng
    deviceManager.setOnButtonToggledCallback([](Device& dev) {
        Serial.printf("\n[SỰ KIỆN] Nút vật lý nhấn -> '%s' (GPIO %d) = %s\n",
                      dev.getId().c_str(), dev.getRelayPin(), dev.getState() ? "BẬT" : "TẮT");
        deviceManager.saveAllDevices();
        if (mqttService.isConnected()) {
            dev.setPendingSync(false);
            mqttService.publishState(dev);
        } else {
            dev.setPendingSync(true);
        }
    });

    // 6. Khi NHẬN LỆNH RELAY TỪ APP ANDROID gửi xuống
    mqttService.setCommandCallback([](const IncomingCommand& cmd) {
        if (cmd.action == "provision") {
            Serial.printf("[LỆNH PROVISION] Khởi tạo chân '%s' trên GPIO %d\n", cmd.deviceId.c_str(), cmd.targetGpio);
            String failReason = "";
            Device* dev = deviceManager.provisionDevice(cmd.deviceId, cmd.targetGpio, -1, &failReason);
            if (dev != nullptr) {
                mqttService.publishAck(
                    cmd.deviceId,
                    dev->getRelayPin(),
                    "READY",
                    "OK",
                    "Chân GPIO đã được khởi tạo thành công",
                    dev->getState() ? 1 : 0
                );
                mqttService.publishState(*dev);
            } else {
                const char* msg = "Không thể khởi tạo chân GPIO";
                if (failReason == "GPIO_FULL") {
                    msg = "ESP32 đã hết chân GPIO vật lý khả dụng!";
                } else if (failReason == "PIN_OCCUPIED") {
                    msg = "Chân GPIO này đã được sử dụng bởi vật dụng khác!";
                } else if (failReason == "INVALID_PIN") {
                    msg = "Chân GPIO không hợp lệ (hoặc đã dùng cho cảm biến phòng mẫu)!";
                }
                mqttService.publishAck(cmd.deviceId, cmd.targetGpio, "FAILED", failReason.c_str(), msg);
            }
        } else if (cmd.action == "remove") {
            Serial.printf("[LỆNH REMOVE] Xóa thiết bị '%s'\n", cmd.deviceId.c_str());
            deviceManager.removeDevice(cmd.deviceId);
            mqttService.clearRetainedState(cmd.deviceId);
            mqttService.publishAck(cmd.deviceId, cmd.targetGpio, "REMOVED", "OK", "Đã xóa thiết bị và giải phóng chân GPIO");
        } else {
            Device* dev = deviceManager.provisionDevice(cmd.deviceId, cmd.targetGpio);
            if (dev != nullptr) {
                dev->setState(cmd.targetState);
                dev->setPendingSync(false);
                deviceManager.saveAllDevices();
                mqttService.publishState(*dev);
                Serial.printf("[LỆNH SWITCH] '%s' trên GPIO %d -> %s\n",
                              dev->getId().c_str(), dev->getRelayPin(), dev->getState() ? "BẬT" : "TẮT");
            } else {
                Serial.printf("[LỆNH SWITCH] Bỏ qua '%s' (GPIO %d không hợp lệ hoặc bị chiếm)\n",
                              cmd.deviceId.c_str(), cmd.targetGpio);
            }
        }
    });
}

void loop() {
    networkManager.loop();
    mqttService.loop();
    deviceManager.loop();
#ifdef ROOM_SMART_SAMPLE
    smartRoom.loop();
#endif
}

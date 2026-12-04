#pragma once

#include <Arduino.h>

#ifdef ROOM_SMART_SAMPLE

#include <POTSensor.h>
#include <LDRSensor.h>
#include <LCDDisplay.h>
#include <NeoPixelDisplay.h>
#include <Button.h>
#include <LD2410.h>

#include "Config.h"
#include "SystemState.h"
#include "StorageManager.h"
#include "TimeService.h"
#include "MqttService.h"

class SmartRoomController {
public:
    void begin(MqttService* mqttService);
    void loop();
    void handleMqttCommand(const byte* payload, unsigned int length);
    void publishStatus(bool force = false);

private:
    POTSensor pot = POTSensor(Config::PIN_POT);
    LDRSensor ldrInDoor = LDRSensor(Config::PIN_LDR_INDOOR);
    LDRSensor ldrOutDoor = LDRSensor(Config::PIN_LDR_OUTDOOR);
    LCDDisplay lcd = LCDDisplay(Config::LCD_I2C_ADDR, 16, 2);
    NeoPixelDisplay neoPixel = NeoPixelDisplay(Config::NEOPIXEL_COUNT, Config::PIN_NEOPIXEL);
    StorageManager storage;
    Button button = Button(Config::PIN_MODE_BUTTON);
    LD2410 ld2410 = LD2410(Config::PIN_LD2410_RX, Config::PIN_LD2410_TX);
    TimeService timeService;
    MqttService* m_mqtt = nullptr;

    SystemState _systemState = SystemState::Manual;
    unsigned long _lastTickMs = 0;
    unsigned long _bootStartMs = 0;
    unsigned long _fastPublishUntil = 0;
    unsigned long _lastPublishStatus = 0;
    bool _publishStatusNow = false;
    bool _webControl = false;
    bool _timeSynced = false;

    uint8_t _manualBrightness = 0;       // 0..255
    uint8_t _lastNonZeroPercent = 80;    // 1..100 for power-on restore
    uint8_t _autoTargetLightPercent = 50;
    uint16_t _noPresenceOffSeconds = 10;
    bool _noPresenceOffEnabled = true;
    bool _nightAutoEnabled = false;
    uint32_t _lastPhysicalPotValue = 0;
    uint8_t _motionLevel = 0;

    void updateValue();
    void updateNeoPixel();
    void updateLCD();
    void changeState();
    void saveStorage();
    void updateTimeSync();
    void updateMotionLogic();
    void cancelWebOverride();
    bool didPotMoveManually();
    bool shouldAutoTurnOffForNoPresence();
    const char* getStateName() const;
};

#endif

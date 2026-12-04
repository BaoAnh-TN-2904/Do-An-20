#pragma once

#include <Arduino.h>
#include <Preferences.h>
#include "SystemState.h"

class StorageManager {
public:
    void begin();
    void load();
    uint8_t getSystemState();
    bool getWebControl();
    uint8_t getBrightness();
    uint8_t getTargetLightPercent();
    uint16_t getNoPresenceOffSeconds();
    bool getNoPresenceOffEnabled();
    bool getNightAutoEnabled();

    void save(
        SystemState systemState,
        bool webControl,
        uint8_t brightness,
        uint8_t targetLightPercent,
        uint16_t noPresenceOffSeconds,
        bool noPresenceOffEnabled,
        bool nightAutoEnabled
    );

private:
    Preferences _preferences;
    uint8_t _systemState = static_cast<uint8_t>(SystemState::Manual);
    bool _webControl = false;
    uint8_t _brightness = 0;
    uint8_t _targetLightPercent = 0;
    uint16_t _noPresenceOffSeconds = 10;
    bool _noPresenceOffEnabled = true;
    bool _nightAutoEnabled = false;
};

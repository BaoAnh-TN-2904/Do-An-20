#pragma once

#include <Arduino.h>
#include <MyLD2410.h>

class LD2410 {
public:
    LD2410(uint8_t rxPin, uint8_t txPin);

    bool begin();
    bool update();

    bool presenceDetected();
    bool movingTargetDetected();
    bool stationaryTargetDetected();

    int detectedDistance();

    int movingTargetDistance();
    int stationaryTargetDistance();

    int movingTargetSignal();
    int stationaryTargetSignal();

    int lightLevel();
    bool outputLevel();

    // Thời gian
    uint32_t noPersonSeconds();
    uint32_t noMovementSeconds();
    uint32_t presenceSeconds();
    uint32_t movementSeconds();

private:
    uint8_t _rxPin;
    uint8_t _txPin;

    MyLD2410* _sensor;

    unsigned long _lastPresenceTime = 0;
    unsigned long _lastMovementTime = 0;

    unsigned long _presenceStartTime = 0;
    unsigned long _movementStartTime = 0;

    bool _presenceActive = false;
    bool _movementActive = false; 
};
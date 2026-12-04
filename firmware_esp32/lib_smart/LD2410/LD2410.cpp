#include "LD2410.h"

#ifndef LD2410_BAUD_RATE
#define LD2410_BAUD_RATE 256000
#endif

LD2410::LD2410(uint8_t rxPin, uint8_t txPin) {
    _rxPin = rxPin;
    _txPin = txPin;
    _sensor = nullptr;
}

bool LD2410::begin() {

    Serial2.begin(
        LD2410_BAUD_RATE,
        SERIAL_8N1,
        _rxPin,
        _txPin
    );

    delay(2000);

    _sensor = new MyLD2410(Serial2);

    if (!_sensor->begin()) {
        return false;
    }

    _sensor->enhancedMode(true);

    return true;
}

bool LD2410::update() {

    if (_sensor == nullptr) {
        return false;
    }

    bool hasData =
        (_sensor->check() == MyLD2410::Response::DATA);

    if (!hasData) {
        return false;
    }

    bool presence = _sensor->presenceDetected();
    bool moving = _sensor->movingTargetDetected();

    unsigned long now = millis();

    // ===================== PRESENCE =====================
    if (presence) {

        _lastPresenceTime = now;

        if (!_presenceActive) {
            _presenceStartTime = now;
            _presenceActive = true;
        }

    } else {

        if ((now - _lastPresenceTime) > 2000) {
            _presenceActive = false;
        }
    }

    // ===================== MOVEMENT =====================
    if (moving) {

        _lastMovementTime = now;

        if (!_movementActive) {
            _movementStartTime = now;
            _movementActive = true;
        }

    } else {

        if ((now - _lastMovementTime) > 2000) {
            _movementActive = false;
        }
    }

    return true;
}

// ===================== RAW DATA =====================

bool LD2410::presenceDetected() {
    if (_sensor == nullptr) return false;
    return _sensor->presenceDetected();
}

bool LD2410::movingTargetDetected() {
    if (_sensor == nullptr) return false;
    return _sensor->movingTargetDetected();
}

bool LD2410::stationaryTargetDetected() {
    if (_sensor == nullptr) return false;
    return _sensor->stationaryTargetDetected();
}

int LD2410::detectedDistance() {
    if (_sensor == nullptr) return 0;
    return _sensor->detectedDistance();
}

int LD2410::movingTargetDistance() {
    if (_sensor == nullptr) return 0;
    return _sensor->movingTargetDistance();
}

int LD2410::stationaryTargetDistance() {
    if (_sensor == nullptr) return 0;
    return _sensor->stationaryTargetDistance();
}

int LD2410::movingTargetSignal() {
    if (_sensor == nullptr) return 0;
    return _sensor->movingTargetSignal();
}

int LD2410::stationaryTargetSignal() {
    if (_sensor == nullptr) return 0;
    return _sensor->stationaryTargetSignal();
}

int LD2410::lightLevel() {
    if (_sensor == nullptr) return -1;
    return _sensor->getLightLevel();
}

bool LD2410::outputLevel() {
    if (_sensor == nullptr) return false;
    return _sensor->getOutLevel();
}

// ===================== TIME =====================

uint32_t LD2410::noPersonSeconds() {
    return (millis() - _lastPresenceTime) / 1000;
}

uint32_t LD2410::noMovementSeconds() {
    return (millis() - _lastMovementTime) / 1000;
}

uint32_t LD2410::presenceSeconds() {
    if (!_presenceActive) return 0;
    return (millis() - _presenceStartTime) / 1000;
}

uint32_t LD2410::movementSeconds() {
    if (!_movementActive) return 0;
    return (millis() - _movementStartTime) / 1000;
}
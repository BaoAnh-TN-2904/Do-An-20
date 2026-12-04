#ifdef ROOM_SMART_SAMPLE

#include "SmartRoomController.h"
#include <WiFi.h>
#include <ArduinoJson.h>

void SmartRoomController::begin(MqttService* mqttService) {
    m_mqtt = mqttService;
    _bootStartMs = millis();

    pot.begin();
    ldrInDoor.begin();
    ldrOutDoor.begin();
    lcd.begin();
    neoPixel.begin();
    button.begin();
    storage.begin();

    if (!ld2410.begin()) {
        Serial.println("[SmartRoom] LD2410 init failed");
    }

    _systemState = static_cast<SystemState>(storage.getSystemState());
    _webControl = storage.getWebControl();
    _manualBrightness = storage.getBrightness();
    _autoTargetLightPercent = storage.getTargetLightPercent();
    _noPresenceOffSeconds = storage.getNoPresenceOffSeconds();
    _noPresenceOffEnabled = storage.getNoPresenceOffEnabled();
    _nightAutoEnabled = storage.getNightAutoEnabled();

    uint8_t initPct = map(_manualBrightness, 0, 255, 0, 100);
    if (initPct > 0) _lastNonZeroPercent = initPct;

    neoPixel.setColorBrightnessValue(Config::NEOPIXEL_COLOR, _manualBrightness);

    timeService.begin(
        Config::GMT_OFFSET_SECONDS,
        Config::DAYLIGHT_OFFSET_SECONDS,
        Config::NTP_SERVER_1,
        Config::NTP_SERVER_2
    );

    if (m_mqtt != nullptr) {
        lcd.printLine(0, "PHONG MAU SMART");
        lcd.printLine(1, "ESP32: " + m_mqtt->getDeviceCode());
    }
}

void SmartRoomController::loop() {
    unsigned long now = millis();
    if (now - _lastTickMs < 50) {
        return;
    }
    _lastTickMs = now;

    pot.update();
    neoPixel.update();
    button.update();

    if (_webControl && didPotMoveManually()) {
        cancelWebOverride();
    }

    updateValue();
    updateNeoPixel();
    updateLCD();
    changeState();
    saveStorage();

    ld2410.update();
    updateTimeSync();
    updateMotionLogic();

    if (m_mqtt != nullptr && m_mqtt->isConnected()) {
        if (_publishStatusNow) {
            _publishStatusNow = false;
            publishStatus(true);
        } else {
            publishStatus(false);
        }
    }
}

void SmartRoomController::updateTimeSync() {
    if (WiFi.status() != WL_CONNECTED) return;
    timeService.update();
    if (timeService.isSynced() && !_timeSynced) {
        _timeSynced = true;
        Serial.println("[SmartRoom] NTP synced via TimeService");
    }
}

void SmartRoomController::updateValue() {
    int potValue = pot.getValue();
    int manualValue = map(potValue, 0, 4095, 0, 255);
    int autoValue = map(potValue, 0, 4095, 0, 100);

    if (!_webControl) {
        _manualBrightness = manualValue;
        _autoTargetLightPercent = autoValue;
        int pct = map(_manualBrightness, 0, 255, 0, 100);
        if (pct > 0) _lastNonZeroPercent = static_cast<uint8_t>(pct);
        return;
    }

    if (_systemState == SystemState::Manual) {
        _autoTargetLightPercent = autoValue;
    } else {
        _manualBrightness = manualValue;
    }
}

void SmartRoomController::updateLCD() {
    // Hiển thị mã ESP32 lúc mới khởi động trong 2.5 giây đầu để Admin dễ nhìn và nhập vào App
    if (millis() - _bootStartMs < 2500) {
        return;
    }

    String row0Text = "TT: ";
    String row1Text = "DS: ";

    int brightness = neoPixel.getBrightness();
    int brightnessPercent = map(brightness, 0, 255, 0, 100);

    if (_systemState == SystemState::Manual) {
        row0Text += "Manual ";
        if (_webControl) row0Text += "APP";
        row1Text += String(brightnessPercent) + "%";
    } else if (_systemState == SystemState::Auto) {
        row0Text += "Auto ";
        if (_webControl) row0Text += "APP";
        row1Text += String(brightnessPercent) + "% | " + String(_autoTargetLightPercent) + "%";
    } else if (_systemState == SystemState::Auto2) {
        row0Text += "Auto2 ";
        if (_webControl) row0Text += "APP";
        row1Text += String(brightnessPercent) + "% | " + String(_autoTargetLightPercent) + "%";
    } else {
        row0Text += "Unknown";
        row1Text += "Unknown";
    }

    lcd.printLine(0, row0Text);
    lcd.printLine(1, row1Text);
}

void SmartRoomController::updateNeoPixel() {
    int ldrInDoorValue = ldrInDoor.read();
    int ldrOutDoorValue = ldrOutDoor.read();
    bool isNight = timeService.isNight();

    if (_systemState == SystemState::Manual) {
        neoPixel.setColorBrightnessValue(Config::NEOPIXEL_COLOR, _manualBrightness);
        return;
    }

    if (_systemState == SystemState::Auto) {
        if (shouldAutoTurnOffForNoPresence() || (isNight && _nightAutoEnabled && _motionLevel == 0)) {
            neoPixel.setColorBrightnessValue(Config::NEOPIXEL_COLOR, 0);
            return;
        }

        int currentLightPercent = map(ldrInDoorValue, 0, 4095, 0, 100);
        int error = _autoTargetLightPercent - currentLightPercent;
        int brightness = neoPixel.getBrightness();

        if (abs(error) > 3) {
            brightness += (error > 0) ? 2 : -2;
        }
        brightness = constrain(brightness, 0, 255);
        neoPixel.setColorBrightnessValue(Config::NEOPIXEL_COLOR, brightness);
        return;
    }

    if (_systemState == SystemState::Auto2) {
        if (shouldAutoTurnOffForNoPresence() || (isNight && _nightAutoEnabled && _motionLevel == 0)) {
            neoPixel.setColorBrightnessValue(Config::NEOPIXEL_COLOR, 0);
            return;
        }

        int out = map(ldrOutDoorValue, 0, 4095, 0, 100);
        int in = map(ldrInDoorValue, 0, 4095, 0, 100);
        int error = out - in;
        int brightness = neoPixel.getBrightness();

        if (abs(error) > 2) {
            brightness += (error > 0) ? 2 : -2;
        }
        int maxBrightness = map(_autoTargetLightPercent, 0, 100, 0, 255);
        brightness = constrain(brightness, 0, maxBrightness);
        neoPixel.setColorBrightnessValue(Config::NEOPIXEL_COLOR, brightness);
    }
}

void SmartRoomController::changeState() {
    if (button.wasPressed()) {
        if (_webControl) {
            cancelWebOverride();
        }
        _systemState = static_cast<SystemState>(
            (static_cast<int>(_systemState) + 1) % static_cast<int>(SystemState::MAX_STATES)
        );
        _publishStatusNow = true;
        _fastPublishUntil = millis() + 5000;
    }
}

void SmartRoomController::saveStorage() {
    storage.save(
        _systemState,
        _webControl,
        _manualBrightness,
        _autoTargetLightPercent,
        _noPresenceOffSeconds,
        _noPresenceOffEnabled,
        _nightAutoEnabled
    );
}

void SmartRoomController::handleMqttCommand(const byte* payload, unsigned int length) {
    JsonDocument doc;
    DeserializationError error = deserializeJson(doc, payload, length);
    if (error) {
        Serial.printf("[SmartRoom] MQTT JSON error: %s\n", error.c_str());
        return;
    }

    bool hasChange = false;

    if (doc["noPresenceOffSeconds"].is<int>()) {
        _noPresenceOffSeconds = constrain(doc["noPresenceOffSeconds"].as<int>(), 1, 3600);
        hasChange = true;
    }
    if (doc["noPresenceOffEnabled"].is<bool>()) {
        _noPresenceOffEnabled = doc["noPresenceOffEnabled"].as<bool>();
        hasChange = true;
    }
    if (doc["nightAutoEnabled"].is<bool>()) {
        _nightAutoEnabled = doc["nightAutoEnabled"].as<bool>();
        hasChange = true;
    }

    if (doc["mode"].is<const char*>()) {
        const char* mode = doc["mode"];
        if (strcasecmp(mode, "manual") == 0) {
            _systemState = SystemState::Manual;
            _webControl = true;
            hasChange = true;
        } else if (strcasecmp(mode, "auto") == 0) {
            _systemState = SystemState::Auto;
            _webControl = true;
            hasChange = true;
        } else if (strcasecmp(mode, "auto2") == 0) {
            _systemState = SystemState::Auto2;
            _webControl = true;
            hasChange = true;
        }
    }

    if (doc["brightness"].is<int>()) {
        int brightnessPercent = constrain(doc["brightness"].as<int>(), 0, 100);
        if (brightnessPercent > 0) {
            _lastNonZeroPercent = static_cast<uint8_t>(brightnessPercent);
        }
        _manualBrightness = map(brightnessPercent, 0, 100, 0, 255);
        _webControl = true;
        hasChange = true;
    }

    if (doc["targetLightPercent"].is<int>()) {
        _autoTargetLightPercent = constrain(doc["targetLightPercent"].as<int>(), 0, 100);
        _webControl = true;
        hasChange = true;
    }

    if (doc["power"].is<bool>()) {
        bool turnOn = doc["power"].as<bool>();
        _systemState = SystemState::Manual;
        if (turnOn) {
            uint8_t restorePct = _lastNonZeroPercent > 0 ? _lastNonZeroPercent : 80;
            _manualBrightness = map(restorePct, 0, 100, 0, 255);
        } else {
            int curPct = map(_manualBrightness, 0, 255, 0, 100);
            if (curPct > 0) _lastNonZeroPercent = static_cast<uint8_t>(curPct);
            _manualBrightness = 0;
        }
        _webControl = true;
        hasChange = true;
    }

    if (hasChange) {
        _fastPublishUntil = millis() + 5000;
        _lastPhysicalPotValue = pot.getValue();
        _publishStatusNow = true;
    }
}

void SmartRoomController::publishStatus(bool force) {
    if (m_mqtt == nullptr || !m_mqtt->isConnected()) return;

    unsigned long now = millis();
    unsigned long publishInterval = (_fastPublishUntil > now) ? 500 : 1000;
    if (!force && now - _lastPublishStatus < publishInterval) {
        return;
    }
    _lastPublishStatus = now;

    int ldrInDoorValue = ldrInDoor.read();
    int ldrOutDoorValue = ldrOutDoor.read();

    JsonDocument doc;
    doc["online"] = true;
    doc["mode"] = getStateName();
    doc["brightness"] = map(constrain(neoPixel.getBrightness(), 0, 255), 0, 255, 0, 100);
    doc["targetLightPercent"] = _autoTargetLightPercent;
    doc["noPresenceOffSeconds"] = _noPresenceOffSeconds;
    doc["noPresenceOffEnabled"] = _noPresenceOffEnabled;
    doc["nightAutoEnabled"] = _nightAutoEnabled;
    doc["webControlActive"] = _webControl;
    doc["ldrInDoor"] = ldrInDoorValue;
    doc["ldrOutDoor"] = ldrOutDoorValue;
    doc["ldrInDoorPercent"] = map(constrain(ldrInDoorValue, 0, 4095), 0, 4095, 0, 100);
    doc["ldrOutDoorPercent"] = map(constrain(ldrOutDoorValue, 0, 4095), 0, 4095, 0, 100);
    doc["presenceDetected"] = ld2410.presenceDetected();
    doc["presenceSeconds"] = ld2410.presenceDetected() ? ld2410.presenceSeconds() : ld2410.noPersonSeconds();
    doc["movingTargetDetected"] = ld2410.movingTargetDetected();
    doc["movingTargetSeconds"] = ld2410.movingTargetDetected() ? ld2410.movementSeconds() : ld2410.noMovementSeconds();

    char buffer[448];
    size_t length = serializeJson(doc, buffer, sizeof(buffer));
    m_mqtt->publishSmartStatus(buffer, length);
}

const char* SmartRoomController::getStateName() const {
    if (_systemState == SystemState::Manual) return "Manual";
    if (_systemState == SystemState::Auto) return "Auto";
    if (_systemState == SystemState::Auto2) return "Auto2";
    return "Manual";
}

void SmartRoomController::cancelWebOverride() {
    _webControl = false;
    _lastPhysicalPotValue = pot.getValue();
    _publishStatusNow = true;
    _fastPublishUntil = millis() + 5000;
}

bool SmartRoomController::didPotMoveManually() {
    int currentPotValue = pot.getValue();
    int diff = abs(currentPotValue - static_cast<int>(_lastPhysicalPotValue));
    return diff > Config::POT_MANUAL_OVERRIDE_THRESHOLD;
}

bool SmartRoomController::shouldAutoTurnOffForNoPresence() {
    return (
        _noPresenceOffEnabled &&
        !ld2410.presenceDetected() &&
        ld2410.noPersonSeconds() >= _noPresenceOffSeconds
    );
}

void SmartRoomController::updateMotionLogic() {
    if (!ld2410.presenceDetected()) {
        _motionLevel = 0;
        return;
    }
    if (ld2410.movementSeconds() >= 3) {
        _motionLevel = 1;
    }
    if (ld2410.noMovementSeconds() >= 3) {
        _motionLevel = 0;
    }
}

#endif

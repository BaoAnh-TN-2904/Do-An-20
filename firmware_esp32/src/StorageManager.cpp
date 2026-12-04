#ifdef ROOM_SMART_SAMPLE

#include "StorageManager.h"

void StorageManager::begin() {
    _preferences.begin("smart_cfg", false);
    load();
}

void StorageManager::load() {
    _systemState = _preferences.getUChar("systemState", static_cast<uint8_t>(SystemState::Manual));
    if (_systemState >= static_cast<uint8_t>(SystemState::MAX_STATES)) {
        _systemState = static_cast<uint8_t>(SystemState::Manual);
    }
    _webControl = _preferences.getBool("webControl", false);
    _brightness = _preferences.getUChar("brightness", 0);
    _targetLightPercent = _preferences.getUChar("lightPct", 50);
    _noPresenceOffSeconds = _preferences.getUShort("noPrsOffSec", 10);
    _noPresenceOffEnabled = _preferences.getBool("noPrsOffEn", true);
    _nightAutoEnabled = _preferences.getBool("nightAutoEn", false);
}

uint8_t StorageManager::getSystemState() { return _systemState; }
bool StorageManager::getWebControl() { return _webControl; }
uint8_t StorageManager::getBrightness() { return _brightness; }
uint8_t StorageManager::getTargetLightPercent() { return _targetLightPercent; }
uint16_t StorageManager::getNoPresenceOffSeconds() { return _noPresenceOffSeconds; }
bool StorageManager::getNoPresenceOffEnabled() { return _noPresenceOffEnabled; }
bool StorageManager::getNightAutoEnabled() { return _nightAutoEnabled; }

void StorageManager::save(
    SystemState systemState,
    bool webControl,
    uint8_t brightness,
    uint8_t targetLightPercent,
    uint16_t noPresenceOffSeconds,
    bool noPresenceOffEnabled,
    bool nightAutoEnabled
) {
    uint8_t stateVal = static_cast<uint8_t>(systemState);
    if (_systemState != stateVal) {
        _preferences.putUChar("systemState", stateVal);
        _systemState = stateVal;
    }
    if (_webControl != webControl) {
        _preferences.putBool("webControl", webControl);
        _webControl = webControl;
    }
    if (_brightness != brightness) {
        _preferences.putUChar("brightness", brightness);
        _brightness = brightness;
    }
    if (_targetLightPercent != targetLightPercent) {
        _preferences.putUChar("lightPct", targetLightPercent);
        _targetLightPercent = targetLightPercent;
    }
    if (_noPresenceOffSeconds != noPresenceOffSeconds) {
        _preferences.putUShort("noPrsOffSec", noPresenceOffSeconds);
        _noPresenceOffSeconds = noPresenceOffSeconds;
    }
    if (_noPresenceOffEnabled != noPresenceOffEnabled) {
        _preferences.putBool("noPrsOffEn", noPresenceOffEnabled);
        _noPresenceOffEnabled = noPresenceOffEnabled;
    }
    if (_nightAutoEnabled != nightAutoEnabled) {
        _preferences.putBool("nightAutoEn", nightAutoEnabled);
        _nightAutoEnabled = nightAutoEnabled;
    }
}

#endif

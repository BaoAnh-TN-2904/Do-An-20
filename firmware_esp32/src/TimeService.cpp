#ifdef ROOM_SMART_SAMPLE

#include "TimeService.h"

void TimeService::begin(int gmtOffsetSec, int daylightOffsetSec, const char* ntp1, const char* ntp2) {
    configTime(gmtOffsetSec, daylightOffsetSec, ntp1, ntp2);
    _configured = true;
    _synced = false;
    _lastCheck = 0;
}

bool TimeService::update() {
    if (!_configured) return false;
    if (_synced || millis() - _lastCheck < 5000) return _synced;
    _lastCheck = millis();

    struct tm timeInfo;
    if (!getLocalTime(&timeInfo, 10)) {
        return false;
    }
    _synced = true;
    return true;
}

int TimeService::getHour() {
    struct tm timeInfo;
    if (!getLocalTime(&timeInfo, 10)) {
        return -1;
    }
    return timeInfo.tm_hour;
}

bool TimeService::isNight() {
    int hour = getHour();
    if (hour == -1) return false;
    return (hour >= 22 || hour < 6);
}

#endif

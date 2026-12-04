#pragma once

#include <Arduino.h>
#include <time.h>

class TimeService {
public:
    void begin(int gmtOffsetSec, int daylightOffsetSec, const char* ntp1, const char* ntp2);
    bool update();
    int getHour();
    bool isSynced() const { return _synced; }
    bool isNight();

private:
    bool _configured = false;
    bool _synced = false;
    unsigned long _lastCheck = 0;
};

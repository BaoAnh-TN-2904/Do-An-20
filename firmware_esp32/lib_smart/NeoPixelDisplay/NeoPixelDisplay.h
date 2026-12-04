#pragma once
#include <Arduino.h>
#include <Adafruit_NeoPixel.h>

class NeoPixelDisplay {
public:
    NeoPixelDisplay(uint16_t numPixels, uint8_t pin);
    void begin();
    void update();
    void setColorBrightnessValue(uint32_t color, uint8_t brightness);
    int getBrightness();

private:
    Adafruit_NeoPixel _ring;
    int _currentBrightness = -1;
    uint32_t _currentColor = 0;
    int _targetBrightness = 0;
    uint32_t _targetColor = 0;
    int BRIGHTNESS_STEP = 5;

    void setColor(uint32_t color);
    void setBrightness(uint8_t brightness);
};
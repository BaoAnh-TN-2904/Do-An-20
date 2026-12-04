#pragma once
#include <Arduino.h>

class POTSensor {
public:
  POTSensor(uint8_t pin);

  void begin();
  void update();

  int getValue();
  int getRawValue();

private:
  int readPotAverage();

  uint8_t _pin;
  float _filteredValue = 0;
  float _alpha = 0.1f;
};
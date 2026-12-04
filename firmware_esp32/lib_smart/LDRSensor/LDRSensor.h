#pragma once
#include <Arduino.h>

class LDRSensor {
public:
  LDRSensor(uint8_t pin);

  void begin();
  int read();

private:
  uint8_t _pin;
};
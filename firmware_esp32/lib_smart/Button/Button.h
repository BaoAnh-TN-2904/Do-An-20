#pragma once

#include <Arduino.h>

class Button {
public:
  Button(uint8_t pin);

  void begin();
  void update();

  bool isPressed();
  bool isReleased();

  bool wasPressed();

private:
  uint8_t _pin;

  bool _currentState = HIGH;
  bool _lastState = HIGH;

  bool _pressedEvent = false;

  unsigned long _lastDebounceTime = 0;

  static const uint16_t DEBOUNCE_DELAY = 100;
};
#include "Button.h"

Button::Button(uint8_t pin) {
  _pin = pin;
}

void Button::begin() {
  pinMode(_pin, INPUT_PULLUP);

  _currentState = digitalRead(_pin);
  _lastState = _currentState;
}

void Button::update() {
  bool reading = digitalRead(_pin);

  if (reading != _lastState) {
    _lastDebounceTime = millis();
  }

  if (millis() - _lastDebounceTime > DEBOUNCE_DELAY) {

    if (reading != _currentState) {

      _currentState = reading;

      // HIGH -> LOW
      if (_currentState == LOW) {
        _pressedEvent = true;
      }
    }
  }

  _lastState = reading;
}

bool Button::isPressed() {
  return _currentState == LOW;
}

bool Button::isReleased() {
  return _currentState == HIGH;
}

bool Button::wasPressed() {
  if (_pressedEvent) {
    _pressedEvent = false;
    return true;
  }

  return false;
}
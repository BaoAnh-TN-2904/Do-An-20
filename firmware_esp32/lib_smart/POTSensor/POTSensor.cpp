#include "POTSensor.h"

POTSensor::POTSensor(uint8_t pin) {
  _pin = pin;
}

void POTSensor::begin() {
  pinMode(_pin, INPUT);
  _filteredValue = analogRead(_pin);
}

void POTSensor::update() {
  int raw = readPotAverage();

  _filteredValue =
      _alpha * raw +
      (1.0f - _alpha) * _filteredValue;
}

int POTSensor::getValue() {
  return (int)_filteredValue;
}

int POTSensor::getRawValue() {
  return analogRead(_pin);
}

int POTSensor::readPotAverage() {
  long sum = 0;

  for (int i = 0; i < 20; i++) {
    sum += analogRead(_pin);
    delayMicroseconds(500); //0.5ms
  }

  return sum / 20;
}
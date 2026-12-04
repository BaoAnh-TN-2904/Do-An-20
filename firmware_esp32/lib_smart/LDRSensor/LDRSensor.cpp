#include "LDRSensor.h"

LDRSensor::LDRSensor(uint8_t pin){
    _pin = pin;
}

void LDRSensor::begin(){
  pinMode(_pin, INPUT);
}

int LDRSensor::read(){
  return 4095 - analogRead(_pin);
}
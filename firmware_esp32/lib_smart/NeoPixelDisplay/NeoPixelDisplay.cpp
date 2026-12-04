#include "NeoPixelDisplay.h"

NeoPixelDisplay::NeoPixelDisplay(uint16_t numPixels, uint8_t pin)
  : _ring(numPixels, pin, NEO_GRB + NEO_KHZ800) {
}

void NeoPixelDisplay::begin() {
  _ring.begin();
  _ring.clear();
  _ring.show();
}

void NeoPixelDisplay::update(){
  if(_currentColor != _targetColor){
    setColor(_targetColor);
  }
  if(_currentBrightness != _targetBrightness){
    int brightnessDiff = _targetBrightness - _currentBrightness;

    int brightness = _currentBrightness + (brightnessDiff > 0 ? min(BRIGHTNESS_STEP, brightnessDiff) : max(-BRIGHTNESS_STEP, brightnessDiff));
    setBrightness(brightness);
  }
}

void NeoPixelDisplay::setColor(uint32_t color){
  _currentColor = color;
  for(int i = 0; i < _ring.numPixels(); i++){
    _ring.setPixelColor(i, color);
  }
  _ring.show();
}

void NeoPixelDisplay::setBrightness(uint8_t brightness) {
  _currentBrightness = brightness;
  _ring.setBrightness(brightness);

  setColor(_currentColor);
  _ring.show();
}

void NeoPixelDisplay::setColorBrightnessValue(uint32_t color, uint8_t brightness) {
  _targetColor = color;
  _targetBrightness = brightness;
}

int NeoPixelDisplay::getBrightness(){
  return _currentBrightness;
}
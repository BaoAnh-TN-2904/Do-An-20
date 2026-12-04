#pragma once
#include <Arduino.h>
#include <LiquidCrystal_I2C.h>

class LCDDisplay {
public:
  LCDDisplay(uint8_t address, uint8_t cols, uint8_t rows);

  void begin();

  void printLine(uint8_t row, String text);
  void clear();

private:
  LiquidCrystal_I2C _lcd;

  String _row0Text = "";
  String _row1Text = "";
};
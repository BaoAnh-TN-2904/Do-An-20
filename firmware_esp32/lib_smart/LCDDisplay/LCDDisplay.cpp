#include "LCDDisplay.h"

LCDDisplay::LCDDisplay(uint8_t address, uint8_t cols, uint8_t rows)
  : _lcd(address, cols, rows) {
}

void LCDDisplay::begin() {
  _lcd.init();
  _lcd.backlight();
}

void LCDDisplay::clear() {
  _lcd.clear();
}

void LCDDisplay::printLine(uint8_t row, String text) {
   if(row == 0){
    if(text == _row0Text){
      return;
    }
    _row0Text = text;
   }

   if(row == 1){
    if(text == _row1Text){
      return;
    }
    _row1Text = text;
   }
   
  _lcd.setCursor(0, row);

  // Xóa dòng cũ
  _lcd.print("                ");

  _lcd.setCursor(0, row);
  _lcd.print(text);
}
#pragma once

#include <Arduino.h>

enum class SystemState : uint8_t {
    Manual,
    Auto,
    Auto2,
    MAX_STATES
};

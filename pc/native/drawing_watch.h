#pragma once

#include <cstddef>
#include <string>

namespace am { struct Layer; }

struct DrawingState {
    const char* step = nullptr;
    const am::Layer* layer = nullptr;
    double time = 0;
    int width = 0, height = 0;
    long long pictures = 0;
    size_t cached = 0;
};

extern thread_local DrawingState Drawing;

struct DrawingStep {
    const char* before = Drawing.step;
    explicit DrawingStep(const char* step) { Drawing.step = step; }
    ~DrawingStep() {
        Drawing.step = before;
        if (!before) Drawing.layer = nullptr;
    }
};

void WatchDrawing(const std::string& file);

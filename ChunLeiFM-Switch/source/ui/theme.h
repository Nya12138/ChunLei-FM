#pragma once

#include <string>
#include <vector>
#include <cstdint>

namespace ui {

struct Color {
    uint8_t r = 0, g = 0, b = 0, a = 255;
    constexpr Color() = default;
    constexpr Color(uint8_t r_, uint8_t g_, uint8_t b_, uint8_t a_ = 255) : r(r_), g(g_), b(b_), a(a_) {}
};

inline Color rgb(uint32_t hex, uint8_t a = 255) {
    return Color((uint8_t)((hex >> 16) & 0xFF), (uint8_t)((hex >> 8) & 0xFF), (uint8_t)(hex & 0xFF), a);
}

inline Color alpha(Color c, uint8_t a) {
    c.a = a;
    return c;
}

inline Color mix(Color a, Color b, float t) {
    auto lerp = [t](uint8_t x, uint8_t y) { return (uint8_t)(x + (y - x) * t); };
    return Color(lerp(a.r, b.r), lerp(a.g, b.g), lerp(a.b, b.b), lerp(a.a, b.a));
}

struct Theme {
    std::string key;
    std::string label;
    std::string tagline;
    bool dark = true;
    int radius = 20;
    bool hard = false; // 潮纸新粗野风：黑描边 + 硬阴影

    Color bgTop, bgBottom, glowA, glowB;
    Color ink, inkSoft, muted;
    Color accent, accent2, accentOn, highlight;
    Color primaryBg, primaryInk;
    Color cardBg, cardBorder, shadow;
    Color chipBg, chipBorder, chipInk, chipOnBg, chipOnInk;
    Color navBg, navBorder, navInk, navOnInk;
    Color good, warn, danger;
    Color spectrumA, spectrumB;
    Color rowPlayingBg, rowPlayingInk;
};

const std::vector<Theme>& themes();
const Theme& themeByKey(const std::string& key);
int themeIndex(const std::string& key);

} // namespace ui

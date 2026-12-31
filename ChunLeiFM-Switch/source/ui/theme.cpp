#include "theme.h"

namespace ui {

const std::vector<Theme>& themes() {
    static const std::vector<Theme> list = []() {
        std::vector<Theme> v;

        // 墨夜调频 ink
        Theme ink;
        ink.key = "ink";
        ink.label = "墨夜调频";
        ink.tagline = "深色编辑风 · 珊瑚橙";
        ink.dark = true;
        ink.radius = 20;
        ink.hard = false;
        ink.bgTop = rgb(0x0E1219);
        ink.bgBottom = rgb(0x090B10);
        ink.glowA = rgb(0xFF5A3C, 0x3D);
        ink.glowB = rgb(0x5074FF, 0x24);
        ink.ink = rgb(0xF2F4F8);
        ink.inkSoft = rgb(0xC9D1DD);
        ink.muted = rgb(0x8D97A8);
        ink.accent = rgb(0xFF5A3C);
        ink.accent2 = rgb(0xFF8A6E);
        ink.accentOn = rgb(0x1A0D07);
        ink.highlight = rgb(0xFFC46B);
        ink.primaryBg = rgb(0xFF5A3C);
        ink.primaryInk = rgb(0x1A0D07);
        ink.cardBg = rgb(0x121722);
        ink.cardBorder = rgb(0xFFFFFF, 0x12);
        ink.shadow = rgb(0x000000, 0);
        ink.chipBg = rgb(0xFFFFFF, 0x0A);
        ink.chipBorder = rgb(0xFFFFFF, 0x1A);
        ink.chipInk = rgb(0xAEB7C6);
        ink.chipOnBg = rgb(0xF2F4F8);
        ink.chipOnInk = rgb(0x0B0E13);
        ink.navBg = rgb(0x0B0E13, 0xF2);
        ink.navBorder = rgb(0xFFFFFF, 0x12);
        ink.navInk = rgb(0x6F7B8D);
        ink.navOnInk = rgb(0xFF6A4D);
        ink.good = rgb(0x4ADE80);
        ink.warn = rgb(0xFFB347);
        ink.danger = rgb(0xFF5A3C);
        ink.spectrumA = rgb(0xFF7A5C);
        ink.spectrumB = rgb(0xFF5A3C);
        ink.rowPlayingBg = rgb(0xFF5A3C, 0x1F);
        ink.rowPlayingInk = rgb(0xFF8A6E);
        v.push_back(ink);

        // 柔光玻璃 glass
        Theme glass;
        glass.key = "glass";
        glass.label = "柔光玻璃";
        glass.tagline = "浅色渐变 · 毛玻璃";
        glass.dark = false;
        glass.radius = 26;
        glass.hard = false;
        glass.bgTop = rgb(0xF4E9FF);
        glass.bgBottom = rgb(0xE4F1FF);
        glass.glowA = rgb(0xFFB4D0, 0x8C);
        glass.glowB = rgb(0xAFCBFF, 0x8C);
        glass.ink = rgb(0x1E1B2E);
        glass.inkSoft = rgb(0x4A4463);
        glass.muted = rgb(0x7A7190);
        glass.accent = rgb(0x7C6BFF);
        glass.accent2 = rgb(0xFF5D93);
        glass.accentOn = rgb(0xFFFFFF);
        glass.highlight = rgb(0xFF8A5C);
        glass.primaryBg = rgb(0x8E7BFF);
        glass.primaryInk = rgb(0xFFFFFF);
        glass.cardBg = rgb(0xFFFFFF, 0x99);
        glass.cardBorder = rgb(0xFFFFFF, 0xE6);
        glass.shadow = rgb(0x8C78B4, 0x1F);
        glass.chipBg = rgb(0xFFFFFF, 0x8C);
        glass.chipBorder = rgb(0xFFFFFF, 0xE6);
        glass.chipInk = rgb(0x5B5375);
        glass.chipOnBg = rgb(0x241E3A);
        glass.chipOnInk = rgb(0xFFFFFF);
        glass.navBg = rgb(0xFFFFFF, 0xB8);
        glass.navBorder = rgb(0xFFFFFF, 0xF2);
        glass.navInk = rgb(0x817799);
        glass.navOnInk = rgb(0xFFFFFF);
        glass.good = rgb(0x16A874);
        glass.warn = rgb(0xF59E0B);
        glass.danger = rgb(0xF43F5E);
        glass.spectrumA = rgb(0x8E7BFF);
        glass.spectrumB = rgb(0xFF6B9A);
        glass.rowPlayingBg = rgb(0x8E7BFF, 0x1A);
        glass.rowPlayingInk = rgb(0x7C6BFF);
        v.push_back(glass);

        // 潮纸签名 signal
        Theme sig;
        sig.key = "signal";
        sig.label = "潮纸签名";
        sig.tagline = "米色纸面 · 新粗野";
        sig.dark = false;
        sig.radius = 14;
        sig.hard = true;
        sig.bgTop = rgb(0xF3EFE4);
        sig.bgBottom = rgb(0xF3EFE4);
        sig.glowA = rgb(0xF3EFE4, 0);
        sig.glowB = rgb(0xF3EFE4, 0);
        sig.ink = rgb(0x121212);
        sig.inkSoft = rgb(0x3A362D);
        sig.muted = rgb(0x6C6656);
        sig.accent = rgb(0x2F4BFF);
        sig.accent2 = rgb(0xFF5B37);
        sig.accentOn = rgb(0xFFFFFF);
        sig.highlight = rgb(0xD8F24B);
        sig.primaryBg = rgb(0x2F4BFF);
        sig.primaryInk = rgb(0xFFFFFF);
        sig.cardBg = rgb(0xFFFFFF);
        sig.cardBorder = rgb(0x121212);
        sig.shadow = rgb(0x121212);
        sig.chipBg = rgb(0xFFFFFF);
        sig.chipBorder = rgb(0x121212);
        sig.chipInk = rgb(0x121212);
        sig.chipOnBg = rgb(0x121212);
        sig.chipOnInk = rgb(0xD8F24B);
        sig.navBg = rgb(0xF3EFE4);
        sig.navBorder = rgb(0x121212);
        sig.navInk = rgb(0x121212);
        sig.navOnInk = rgb(0xFFFFFF);
        sig.good = rgb(0x15803D);
        sig.warn = rgb(0xD97706);
        sig.danger = rgb(0xFF5B37);
        sig.spectrumA = rgb(0x121212);
        sig.spectrumB = rgb(0xFF5B37);
        sig.rowPlayingBg = rgb(0x121212);
        sig.rowPlayingInk = rgb(0xFFFFFF);
        v.push_back(sig);

        // 光环调频 halo
        Theme halo;
        halo.key = "halo";
        halo.label = "光环调频";
        halo.tagline = "OLED 纯黑 · 霓虹光环";
        halo.dark = true;
        halo.radius = 20;
        halo.hard = false;
        halo.bgTop = rgb(0x05060A);
        halo.bgBottom = rgb(0x05060A);
        halo.glowA = rgb(0x4C8DFF, 0x40);
        halo.glowB = rgb(0xB36BFF, 0x1F);
        halo.ink = rgb(0xF4F6FB);
        halo.inkSoft = rgb(0xC7CEDD);
        halo.muted = rgb(0x7A8296);
        halo.accent = rgb(0x4C8DFF);
        halo.accent2 = rgb(0xB36BFF);
        halo.accentOn = rgb(0x06070C);
        halo.highlight = rgb(0x27E1C1);
        halo.primaryBg = rgb(0x4C8DFF);
        halo.primaryInk = rgb(0x06070C);
        halo.cardBg = rgb(0x0B0E16);
        halo.cardBorder = rgb(0xFFFFFF, 0x12);
        halo.shadow = rgb(0x000000, 0);
        halo.chipBg = rgb(0xFFFFFF, 0x08);
        halo.chipBorder = rgb(0xFFFFFF, 0x17);
        halo.chipInk = rgb(0x9BA3B8);
        halo.chipOnBg = rgb(0x4C8DFF);
        halo.chipOnInk = rgb(0x06070C);
        halo.navBg = rgb(0x05060A, 0xF2);
        halo.navBorder = rgb(0xFFFFFF, 0x00);
        halo.navInk = rgb(0x5B6379);
        halo.navOnInk = rgb(0xFFFFFF);
        halo.good = rgb(0x27E1C1);
        halo.warn = rgb(0xFFB347);
        halo.danger = rgb(0xFF5FA2);
        halo.spectrumA = rgb(0x27E1C1);
        halo.spectrumB = rgb(0x4C8DFF);
        halo.rowPlayingBg = rgb(0x4C8DFF, 0x29);
        halo.rowPlayingInk = rgb(0xF4F6FB);
        v.push_back(halo);

        return v;
    }();
    return list;
}

int themeIndex(const std::string& key) {
    const auto& list = themes();
    for (size_t i = 0; i < list.size(); i++) {
        if (list[i].key == key) return (int)i;
    }
    return 0;
}

const Theme& themeByKey(const std::string& key) {
    return themes()[(size_t)themeIndex(key)];
}

} // namespace ui

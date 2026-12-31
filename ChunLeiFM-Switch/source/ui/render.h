#pragma once

#include <SDL.h>
#include <SDL_ttf.h>
#include <string>
#include <unordered_map>
#include "theme.h"

namespace ui {

enum FontId { F_Tiny = 0, F_Small = 1, F_Body = 2, F_Title = 3, F_Hero = 4 };

class Canvas {
public:
    bool init(SDL_Renderer* renderer, const char* fontPath);
    void shutdown();

    SDL_Renderer* renderer() const { return r_; }

    void clear();
    void background(const Theme& th, int w, int h);

    void rect(int x, int y, int w, int h, Color c);
    void rounded(int x, int y, int w, int h, int rad, Color c);
    void roundedBordered(int x, int y, int w, int h, int rad, Color fill, Color border, int thickness);
    void circle(int cx, int cy, int r, Color c);
    void hGradient(int x, int y, int w, int h, Color left, Color right);
    void vGradient(int x, int y, int w, int h, Color top, Color bottom);

    int textWidth(FontId f, const std::string& s);
    int textHeight(FontId f);
    int text(int x, int y, FontId f, const std::string& s, Color c);
    int textRight(int rightX, int y, FontId f, const std::string& s, Color c);
    int textCenter(int cx, int y, FontId f, const std::string& s, Color c);
    int textClipped(int x, int y, FontId f, const std::string& s, Color c, int maxWidth);
    int textWrapped(int x, int y, FontId f, const std::string& s, Color c, int maxWidth, int lineHeight, int maxLines);

    void setClip(int x, int y, int w, int h);
    void clearClip();

private:
    SDL_Renderer* r_ = nullptr;
    TTF_Font* fonts_[5] = {nullptr, nullptr, nullptr, nullptr, nullptr};
    TTF_Font* rawFonts_[5] = {nullptr, nullptr, nullptr, nullptr, nullptr};

    struct Tex {
        SDL_Texture* t = nullptr;
        int w = 0, h = 0;
    };
    std::unordered_map<std::string, Tex> cache_;

    SDL_Texture* bgTex_ = nullptr;
    std::string bgKey_;
    int bgW_ = 0, bgH_ = 0;

    TTF_Font* font(FontId f) { return fonts_[(int)f]; }
    Tex* getTex(FontId f, Color c, const std::string& s);
    static void stepCodepoint(const std::string& s, size_t pos, size_t& nextLen);
    std::string truncateToWidth(FontId f, const std::string& s, int maxW);
    void buildBackground(const Theme& th, int w, int h);
};

} // namespace ui

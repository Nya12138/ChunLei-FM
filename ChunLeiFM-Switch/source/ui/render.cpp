#include "render.h"

#include <cmath>
#include <cstring>
#include <vector>
#include <algorithm>

namespace ui {

static const int kSizes[5] = {14, 16, 19, 26, 54};

bool Canvas::init(SDL_Renderer* renderer, const char* fontPath) {
    r_ = renderer;
    TTF_Init();
    for (int i = 0; i < 5; i++) {
        fonts_[i] = TTF_OpenFont(fontPath, kSizes[i]);
        if (!fonts_[i]) return false;
    }
    TTF_SetFontHinting(fonts_[F_Body], TTF_HINTING_LIGHT);
    return true;
}

void Canvas::shutdown() {
    for (auto& kv : cache_) {
        if (kv.second.t) SDL_DestroyTexture(kv.second.t);
    }
    cache_.clear();
    for (int i = 0; i < 5; i++) {
        if (fonts_[i]) TTF_CloseFont(fonts_[i]);
        fonts_[i] = nullptr;
    }
    if (bgTex_) SDL_DestroyTexture(bgTex_);
    bgTex_ = nullptr;
    TTF_Quit();
}

void Canvas::clear() {
    SDL_SetRenderDrawColor(r_, 0, 0, 0, 255);
    SDL_RenderClear(r_);
}

void Canvas::buildBackground(const Theme& th, int w, int h) {
    if (bgTex_) SDL_DestroyTexture(bgTex_);
    bgTex_ = SDL_CreateTexture(r_, SDL_PIXELFORMAT_ARGB8888, SDL_TEXTUREACCESS_STATIC, w, h);
    if (!bgTex_) return;
    bgW_ = w;
    bgH_ = h;
    std::vector<uint32_t> px((size_t)w * h);
    // 垂直渐变 + 两团柔光（径向衰减）
    float cxA = w * 0.18f, cyA = h * 0.12f, rA = w * 0.55f;
    float cxB = w * 0.86f, cyB = h * 0.88f, rB = w * 0.50f;
    for (int y = 0; y < h; y++) {
        float t = h > 1 ? (float)y / (h - 1) : 0;
        Color base = mix(th.bgTop, th.bgBottom, t);
        for (int x = 0; x < w; x++) {
            float br = base.r, bg = base.g, bb = base.b;
            auto addGlow = [&](float cx, float cy, float rad, Color col) {
                if (col.a == 0) return;
                float dx = x - cx, dy = y - cy;
                float d = std::sqrt(dx * dx + dy * dy) / rad;
                if (d >= 1.0f) return;
                float f = (1.0f - d);
                f = f * f;
                float a = (col.a / 255.0f) * f;
                br = br * (1 - a) + col.r * a;
                bg = bg * (1 - a) + col.g * a;
                bb = bb * (1 - a) + col.b * a;
            };
            addGlow(cxA, cyA, rA, th.glowA);
            addGlow(cxB, cyB, rB, th.glowB);
            uint32_t R = (uint32_t)std::min(255.0f, std::max(0.0f, br));
            uint32_t G = (uint32_t)std::min(255.0f, std::max(0.0f, bg));
            uint32_t B = (uint32_t)std::min(255.0f, std::max(0.0f, bb));
            px[(size_t)y * w + x] = (0xFFu << 24) | (R << 16) | (G << 8) | B;
        }
    }
    SDL_UpdateTexture(bgTex_, nullptr, px.data(), w * 4);
    SDL_SetTextureBlendMode(bgTex_, SDL_BLENDMODE_NONE);
}

void Canvas::background(const Theme& th, int w, int h) {
    if (!bgTex_ || bgKey_ != th.key || bgW_ != w || bgH_ != h) {
        buildBackground(th, w, h);
        bgKey_ = th.key;
    }
    if (bgTex_) {
        SDL_Rect dst{0, 0, w, h};
        SDL_RenderCopy(r_, bgTex_, nullptr, &dst);
    }
}

void Canvas::rect(int x, int y, int w, int h, Color c) {
    if (w <= 0 || h <= 0) return;
    SDL_SetRenderDrawColor(r_, c.r, c.g, c.b, c.a);
    SDL_Rect rr{x, y, w, h};
    SDL_RenderFillRect(r_, &rr);
}

void Canvas::circle(int cx, int cy, int r, Color c) {
    if (r <= 0) return;
    SDL_SetRenderDrawColor(r_, c.r, c.g, c.b, c.a);
    for (int dy = -r; dy <= r; dy++) {
        int dx = (int)std::sqrt((double)r * r - (double)dy * dy);
        SDL_Rect rr{cx - dx, cy + dy, 2 * dx + 1, 1};
        SDL_RenderFillRect(r_, &rr);
    }
}

void Canvas::rounded(int x, int y, int w, int h, int rad, Color c) {
    if (w <= 0 || h <= 0) return;
    if (rad <= 0) {
        rect(x, y, w, h, c);
        return;
    }
    rad = std::min(rad, std::min(w, h) / 2);
    SDL_SetRenderDrawColor(r_, c.r, c.g, c.b, c.a);
    SDL_Rect mid{x, y + rad, w, h - 2 * rad};
    SDL_RenderFillRect(r_, &mid);
    for (int dy = 0; dy < rad; dy++) {
        double yy = (double)(rad - dy);
        int dx = (int)std::sqrt((double)rad * rad - yy * yy + 0.5);
        int inset = rad - dx;
        if (inset < 0) inset = 0;
        SDL_Rect top{x + inset, y + dy, w - 2 * inset, 1};
        SDL_RenderFillRect(r_, &top);
        SDL_Rect bot{x + inset, y + h - 1 - dy, w - 2 * inset, 1};
        SDL_RenderFillRect(r_, &bot);
    }
}

void Canvas::roundedBordered(int x, int y, int w, int h, int rad, Color fill, Color border, int thickness) {
    if (thickness > 0 && border.a > 0) {
        rounded(x, y, w, h, rad, border);
        rounded(x + thickness, y + thickness, w - 2 * thickness, h - 2 * thickness,
                std::max(0, rad - thickness), fill);
    } else {
        rounded(x, y, w, h, rad, fill);
    }
}

void Canvas::hGradient(int x, int y, int w, int h, Color left, Color right) {
    if (w <= 0 || h <= 0) return;
    for (int i = 0; i < w; i++) {
        float t = w > 1 ? (float)i / (w - 1) : 0;
        Color c = mix(left, right, t);
        SDL_SetRenderDrawColor(r_, c.r, c.g, c.b, c.a);
        SDL_Rect rr{x + i, y, 1, h};
        SDL_RenderFillRect(r_, &rr);
    }
}

void Canvas::vGradient(int x, int y, int w, int h, Color top, Color bottom) {
    if (w <= 0 || h <= 0) return;
    for (int i = 0; i < h; i++) {
        float t = h > 1 ? (float)i / (h - 1) : 0;
        Color c = mix(top, bottom, t);
        SDL_SetRenderDrawColor(r_, c.r, c.g, c.b, c.a);
        SDL_Rect rr{x, y + i, w, 1};
        SDL_RenderFillRect(r_, &rr);
    }
}

Canvas::Tex* Canvas::getTex(FontId f, Color c, const std::string& s) {
    if (s.empty() || !font(f)) return nullptr;
    std::string k;
    k.reserve(s.size() + 12);
    k += (char)('A' + (int)f);
    k += (char)c.r;
    k += (char)c.g;
    k += (char)c.b;
    k += (char)c.a;
    k += '|';
    k += s;
    auto it = cache_.find(k);
    if (it != cache_.end()) return &it->second;
    if (cache_.size() > 800) {
        for (auto& kv : cache_) {
            if (kv.second.t) SDL_DestroyTexture(kv.second.t);
        }
        cache_.clear();
    }
    SDL_Color sc{c.r, c.g, c.b, c.a};
    SDL_Surface* surf = TTF_RenderUTF8_Blended(font(f), s.c_str(), sc);
    if (!surf) return nullptr;
    Tex tex;
    tex.w = surf->w;
    tex.h = surf->h;
    tex.t = SDL_CreateTextureFromSurface(r_, surf);
    SDL_FreeSurface(surf);
    if (!tex.t) return nullptr;
    SDL_SetTextureBlendMode(tex.t, SDL_BLENDMODE_BLEND);
    auto res = cache_.emplace(std::move(k), tex);
    return &res.first->second;
}

int Canvas::textWidth(FontId f, const std::string& s) {
    if (!font(f)) return 0;
    int w = 0, h = 0;
    TTF_SizeUTF8(font(f), s.c_str(), &w, &h);
    return w;
}

int Canvas::textHeight(FontId f) {
    return font(f) ? TTF_FontHeight(font(f)) : 0;
}

int Canvas::text(int x, int y, FontId f, const std::string& s, Color c) {
    Tex* t = getTex(f, c, s);
    if (!t) return 0;
    SDL_Rect dst{x, y, t->w, t->h};
    SDL_RenderCopy(r_, t->t, nullptr, &dst);
    return t->w;
}

int Canvas::textRight(int rightX, int y, FontId f, const std::string& s, Color c) {
    int w = textWidth(f, s);
    text(rightX - w, y, f, s, c);
    return w;
}

int Canvas::textCenter(int cx, int y, FontId f, const std::string& s, Color c) {
    int w = textWidth(f, s);
    text(cx - w / 2, y, f, s, c);
    return w;
}

void Canvas::stepCodepoint(const std::string& s, size_t pos, size_t& nextLen) {
    unsigned char c = (unsigned char)s[pos];
    if (c < 0x80) nextLen = 1;
    else if ((c >> 5) == 0x6) nextLen = 2;
    else if ((c >> 4) == 0xE) nextLen = 3;
    else if ((c >> 3) == 0x1E) nextLen = 4;
    else nextLen = 1;
    if (pos + nextLen > s.size()) nextLen = 1;
}

std::string Canvas::truncateToWidth(FontId f, const std::string& s, int maxW) {
    if (maxW <= 0) return "";
    if (textWidth(f, s) <= maxW) return s;
    const std::string ell = "…";
    int ellW = textWidth(f, ell);
    std::string out;
    size_t pos = 0;
    while (pos < s.size()) {
        size_t len = 1;
        stepCodepoint(s, pos, len);
        std::string cand = out + s.substr(pos, len);
        if (textWidth(f, cand) + ellW > maxW) break;
        out = cand;
        pos += len;
    }
    if (out.empty()) return ell; // 宽度不足以显示一个字时给省略号
    return out + ell;
}

int Canvas::textClipped(int x, int y, FontId f, const std::string& s, Color c, int maxW) {
    std::string t = truncateToWidth(f, s, maxW);
    return text(x, y, f, t, c);
}

int Canvas::textWrapped(int x, int y, FontId f, const std::string& s, Color c, int maxWidth, int lineHeight,
                        int maxLines) {
    if (s.empty() || maxWidth <= 0) return 0;
    int lines = 0;
    int cy = y;
    std::string line;
    size_t pos = 0;
    while (pos < s.size() && lines < maxLines) {
        size_t len = 1;
        if (s[pos] == '\n') {
            text(x, cy, f, line, c);
            line.clear();
            pos += 1;
            cy += lineHeight;
            lines++;
            continue;
        }
        stepCodepoint(s, pos, len);
        std::string cand = line + s.substr(pos, len);
        if (textWidth(f, cand) > maxWidth && !line.empty()) {
            text(x, cy, f, line, c);
            line.clear();
            cy += lineHeight;
            lines++;
            if (lines >= maxLines) return lines * lineHeight;
            continue; // 当前字符进入下一行
        }
        line = cand;
        pos += len;
    }
    if (!line.empty() && lines < maxLines) {
        text(x, cy, f, line, c);
        lines++;
        cy += lineHeight;
    }
    return cy - y;
}

void Canvas::setClip(int x, int y, int w, int h) {
    SDL_Rect rr{x, y, w, h};
    SDL_RenderSetClipRect(r_, &rr);
}

void Canvas::clearClip() {
    SDL_RenderSetClipRect(r_, nullptr);
}

} // namespace ui

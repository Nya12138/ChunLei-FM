#include "app.h"
#include "../core/util.h"

#include <algorithm>
#include <cmath>

namespace ui {

namespace {

constexpr int kW = 1280;
constexpr int kH = 720;
constexpr int kRowH = 62;
constexpr int kPlayerTop = 600;

constexpr int kIdTabBase = 100;
constexpr int kIdChinaSearch = 110;
constexpr int kIdChinaChipBase = 200;
constexpr int kIdChinaRowBase = 300;
constexpr int kIdGlobalSearch = 111;
constexpr int kIdGlobalRandom = 112;
constexpr int kIdGlobalChipBase = 210;
constexpr int kIdGlobalRowBase = 320;
constexpr int kIdFavAdd = 115;
constexpr int kIdFavChipBase = 220;
constexpr int kIdFavRowBase = 340;
constexpr int kIdSetRowBase = 360;
constexpr int kIdPrev = 400;
constexpr int kIdPlay = 401;
constexpr int kIdNext = 402;
constexpr int kIdFav = 403;
constexpr int kIdHero = 404;
constexpr int kIdVol = 405;
constexpr int kIdTitle = 406;
constexpr int kIdQuitYes = 501;
constexpr int kIdQuitNo = 502;
constexpr int kIdHelpClose = 503;
constexpr int kIdAddCancel = 504;
constexpr int kIdAddInput = 510;
constexpr int kIdAddConfirm = 511;
constexpr int kIdHeroClose = 505;

std::string domesticSubtitle(const core::Station& st) {
    std::string s = st.province;
    if (!st.city.empty() && st.city != st.province) s += " · " + st.city;
    if (!st.category.empty() && st.category != st.province && st.category != st.city) s += " · " + st.category;
    if (!st.freq.empty()) s += "  " + st.freq;
    return s;
}

void drawScrollbar(Canvas& cv, const Theme& th, int count, int listTop, int listH, int scroll) {
    int contentH = count * kRowH;
    if (contentH <= listH) return;
    int x = 1268;
    int trackY = listTop + 8;
    int trackH = listH - 16;
    int thumbH = std::max(36, trackH * listH / contentH);
    int maxScroll = contentH - listH;
    int thumbY = trackY;
    if (maxScroll > 0) thumbY = trackY + (trackH - thumbH) * scroll / maxScroll;
    cv.rounded(x, trackY, 4, trackH, 2, th.chipBg);
    cv.rounded(x, thumbY, 4, thumbH, 2, th.accent);
}

} // namespace

void App::drawRow(int y, const core::Station& st, bool selected, bool playing, int id, const std::string& subtitle) {
    const Theme& th = theme();
    int x = 16, w = kW - 32, h = kRowH - 6;
    if (selected) {
        if (th.hard) cv_.roundedBordered(x, y, w, h, 12, th.cardBg, th.cardBorder, 2);
        else cv_.rounded(x, y, w, h, 16, th.rowPlayingBg.a > 20 ? th.rowPlayingBg : th.chipBg);
    } else if (playing) {
        cv_.rounded(x, y, w, h, 16, th.cardBg);
    }
    int nameX = x + 26;
    if (playing) {
        cv_.circle(x + 13, y + h / 2, 4, th.accent);
        nameX += 4;
    }
    cv_.textClipped(nameX, y + 8, F_Body, st.name, selected ? th.ink : th.inkSoft, 760);
    cv_.textClipped(nameX, y + 34, F_Small, subtitle, th.muted, 820);
    std::string em = core::kindEmblem(st.kind);
    int ew = emblemWidth(em);
    drawEmblem(kW - 24 - ew - 12, y + (h - 24) / 2, em, playing);
    hit(0, y, kW - 14, kRowH, id);
}

void App::render() {
    const Theme& th = theme();
    hits_.clear();
    cv_.background(th, kW, kH);
    drawTopBar();
    switch (page_) {
        case P_China: drawChina(); break;
        case P_Global: drawGlobal(); break;
        case P_Fav: drawFavorites(); break;
        case P_Setting: drawSettings(); break;
    }
    drawPlayerBar();
    overlayHitStart_ = hits_.size();
    if (overlay_ != O_None) {
        if (overlay_ == O_Hero) drawHero();
        else if (overlay_ == O_Help) drawHelp();
        else if (overlay_ == O_Quit) drawQuit();
        else if (overlay_ == O_Add) drawAddOverlay();
    }
    drawToast();
    SDL_RenderPresent(ren_);
}

// ---------------------------------------------------------------------------
// 顶栏
// ---------------------------------------------------------------------------
void App::drawTopBar() {
    const Theme& th = theme();
    int tw = cv_.text(24, 11, F_Title, "春雷收音机", th.ink);
    cv_.text(24 + tw + 10, 23, F_Small, "Switch 版", th.accent);

    const char* tabs[4] = {"国内", "全球", "收藏", "设置"};
    int tabW = 96, gap = 8;
    int total = 4 * tabW + 3 * gap;
    int x0 = kW - 24 - total;
    for (int i = 0; i < 4; i++) {
        int x = x0 + i * (tabW + gap);
        bool sel = (int)page_ == i;
        if (sel) cv_.rounded(x, 10, tabW, 36, 18, th.chipOnBg);
        cv_.textCenter(x + tabW / 2, 17, F_Small, tabs[i], sel ? th.chipOnInk : th.chipInk);
        hit(x, 10, tabW, 36, kIdTabBase + i);
    }
    cv_.rect(0, 55, kW, 1, th.navBorder);
}

// ---------------------------------------------------------------------------
// 国内页
// ---------------------------------------------------------------------------
void App::drawChina() {
    const Theme& th = theme();
    // 搜索框
    int sx = 24, sy = 62, sw = 560, sh = 42;
    bool focus = (cur_ == -2) || (editing_ && editTarget_ == E_ChinaSearch);
    cv_.roundedBordered(sx, sy, sw, sh, 21, focus ? th.cardBg : th.chipBg, focus ? th.accent : th.chipBorder,
                        focus ? 2 : 1);
    if (query_.empty()) {
        cv_.textClipped(sx + 18, sy + 9, F_Body, "搜索电台（按 A 输入 名称 / 省份 / 分类）", th.muted, sw - 36);
    } else {
        cv_.textClipped(sx + 18, sy + 9, F_Body, query_, th.ink, sw - 36);
    }
    hit(sx, sy, sw, sh, kIdChinaSearch);

    // 右侧状态
    std::string rightTxt;
    if (dom_.loading && dom_.status.empty()) rightTxt = "正在更新国内目录…";
    else if (dom_.loading) rightTxt = dom_.status;
    else if (dom_.loaded)
        rightTxt = "显示 " + std::to_string(rows_.size()) + " / 共 " + std::to_string(dom_.stations.size()) + " 台";
    if (!rightTxt.empty()) {
        cv_.textClipped(kW - 520, sy + 11, F_Small, rightTxt, dom_.loading ? th.warn : th.muted, 492);
    }

    // 芯片
    int cy = 114;
    const auto& chips = dom_.chips;
    if (!chips.empty()) {
        int x = 24 - chipScroll_;
        for (int i = 0; i < (int)chips.size(); i++) {
            int w = drawChip(x, cy, chips[(size_t)i], i == chip_, kIdChinaChipBase + i);
            x += w + 8;
        }
    } else if (dom_.loading) {
        cv_.text(24, cy + 8, F_Small, "正在获取目录，首次加载约需 10~30 秒，之后走 24 小时缓存…", th.muted);
    }

    // 列表
    int listTop = 160;
    int listH = kPlayerTop - listTop;
    cv_.setClip(0, listTop, kW, listH);
    if (rows_.empty()) {
        std::string msg = dom_.loading ? "正在加载国内电台目录…" : "没有匹配的电台，试试换个关键词或芯片";
        if (!dom_.loading && !dom_.loaded && !dom_.status.empty()) msg = dom_.status;
        cv_.textCenter(kW / 2, listTop + listH / 2 - 30, F_Body, msg, th.muted);
        if (dom_.loading && dom_.total > 0) {
            int bw = 420;
            int bx = (kW - bw) / 2;
            int by = listTop + listH / 2 + 8;
            cv_.rounded(bx, by, bw, 8, 4, th.chipBg);
            int fw = (int)((float)bw * dom_.progress / std::max(1, dom_.total));
            if (fw > 0) cv_.rounded(bx, by, fw, 8, 4, th.accent);
        }
    } else {
        int first = scroll_ / kRowH;
        int last = (scroll_ + listH) / kRowH - 1;
        if (last >= (int)rows_.size()) last = (int)rows_.size() - 1;
        for (int i = first; i <= last; i++) {
            if (i < 0) continue;
            int y = listTop + i * kRowH - scroll_;
            bool sel = (cur_ == i);
            bool playing = hasNowPlaying_ && nowPlaying_.id == rows_[(size_t)i].id;
            drawRow(y, rows_[(size_t)i], sel, playing, kIdChinaRowBase + i, domesticSubtitle(rows_[(size_t)i]));
        }
    }
    cv_.clearClip();
    drawScrollbar(cv_, th, (int)rows_.size(), listTop, listH, scroll_);
}

// ---------------------------------------------------------------------------
// 全球页
// ---------------------------------------------------------------------------
void App::drawGlobal() {
    const Theme& th = theme();
    int sx = 24, sy = 62, sw = 500, sh = 42;
    bool focus = (gCur_ == -2) || (editing_ && editTarget_ == E_GlobalSearch);
    cv_.roundedBordered(sx, sy, sw, sh, 21, focus ? th.cardBg : th.chipBg, focus ? th.accent : th.chipBorder,
                        focus ? 2 : 1);
    if (gQuery_.empty()) {
        cv_.textClipped(sx + 18, sy + 9, F_Body, "搜索全球电台（按 A 输入英文/台名）", th.muted, sw - 36);
    } else {
        cv_.textClipped(sx + 18, sy + 9, F_Body, gQuery_, th.ink, sw - 36);
    }
    hit(sx, sy, sw, sh, kIdGlobalSearch);

    // 随机调台
    int rx = 536, rw = 148, rh = 42;
    bool rfocus = gCur_ == -3;
    cv_.rounded(rx, sy, rw, rh, 21, rfocus ? th.accent : th.chipBg);
    cv_.textCenter(rx + rw / 2, sy + 10, F_Small, "随机调台", rfocus ? th.accentOn : th.chipInk);
    hit(rx, sy, rw, rh, kIdGlobalRandom);

    // 提示条
    if (!gNote_.empty()) {
        bool warn = gNote_.find("备用源") != std::string::npos || gNote_.find("不可用") != std::string::npos ||
                    gNote_.find("没有匹配") != std::string::npos;
        cv_.textClipped(rx + rw + 18, sy + 11, F_Small, gNote_, warn ? th.warn : th.muted, kW - 24 - (rx + rw + 18));
    }

    // 分类芯片
    int cy = 114;
    const auto& chips = core::genreChips();
    int x = 24 - gChipScroll_;
    for (int i = 0; i < (int)chips.size(); i++) {
        int w = drawChip(x, cy, chips[(size_t)i].label, i == gChip_, kIdGlobalChipBase + i);
        x += w + 8;
    }

    int listTop = 160;
    int listH = kPlayerTop - listTop;
    cv_.setClip(0, listTop, kW, listH);
    if (gRows_.empty()) {
        const char* msg = gSearching_ ? "正在搜索全球电台…" : "输入关键词后按 A 搜索，或点「随机调台」听一个陌生国度的台";
        cv_.textCenter(kW / 2, listTop + listH / 2 - 30, F_Body, msg, th.muted);
    } else {
        int first = gScroll_ / kRowH;
        int last = (gScroll_ + listH) / kRowH - 1;
        if (last >= (int)gRows_.size()) last = (int)gRows_.size() - 1;
        for (int i = first; i <= last; i++) {
            if (i < 0) continue;
            int y = listTop + i * kRowH - gScroll_;
            bool sel = (gCur_ == i);
            bool playing = hasNowPlaying_ && nowPlaying_.id == gRows_[(size_t)i].id;
            std::string sub = gRows_[(size_t)i].subtitle + "  " + gRows_[(size_t)i].codec;
            if (gRows_[(size_t)i].bitrate > 0) sub += " " + std::to_string(gRows_[(size_t)i].bitrate) + "k";
            drawRow(y, gRows_[(size_t)i], sel, playing, kIdGlobalRowBase + i, sub);
        }
    }
    cv_.clearClip();
    drawScrollbar(cv_, th, (int)gRows_.size(), listTop, listH, gScroll_);
}

// ---------------------------------------------------------------------------
// 收藏页
// ---------------------------------------------------------------------------
void App::drawFavorites() {
    const Theme& th = theme();
    // 芯片：收藏 / 历史
    int x = 24, cy = 64;
    drawChip(x, cy, "收藏", favChip_ == 0, kIdFavChipBase + 0);
    x += chipWidth("收藏") + 8;
    drawChip(x, cy, "历史", favChip_ == 1, kIdFavChipBase + 1);

    // 添加按钮
    int aw = 240, ax = kW - 24 - aw, ay = 64, ah = 36;
    bool afocus = favCur_ == -2;
    cv_.roundedBordered(ax, ay, aw, ah, 18, afocus ? th.accent : th.chipBg, afocus ? th.accent : th.chipBorder, 1);
    cv_.textCenter(ax + aw / 2, ay + 7, F_Small, "＋ 添加自定义电台", afocus ? th.accentOn : th.chipInk);
    hit(ax, ay, aw, ah, kIdFavAdd);

    int listTop = 112;
    int listH = kPlayerTop - listTop;
    cv_.setClip(0, listTop, kW, listH);
    if (favRows_.empty()) {
        const char* msg = favChip_ == 0 ? "还没有收藏电台：播放时按 Y 即可收藏，也可以「＋ 添加自定义电台」"
                                         : "还没有收听记录";
        cv_.textCenter(kW / 2, listTop + listH / 2 - 30, F_Body, msg, th.muted);
    } else {
        int first = favScroll_ / kRowH;
        int last = (favScroll_ + listH) / kRowH - 1;
        if (last >= (int)favRows_.size()) last = (int)favRows_.size() - 1;
        for (int i = first; i <= last; i++) {
            if (i < 0) continue;
            int y = listTop + i * kRowH - favScroll_;
            const auto& st = favRows_[(size_t)i];
            bool sel = (favCur_ == i);
            bool playing = hasNowPlaying_ && nowPlaying_.id == st.id;
            drawRow(y, st, sel, playing, kIdFavRowBase + i, domesticSubtitle(st));
        }
    }
    cv_.clearClip();
    drawScrollbar(cv_, th, (int)favRows_.size(), listTop, listH, favScroll_);
}

// ---------------------------------------------------------------------------
// 设置页
// ---------------------------------------------------------------------------
void App::drawSettings() {
    const Theme& th = theme();
    std::string sleepVal;
    if (sleepActive_) {
        int64_t remain = (int64_t)sleepDeadline_ - util::nowMs();
        if (remain < 0) remain = 0;
        sleepVal = std::to_string(sleepMinutes_) + " 分钟 · 剩余 " + util::fmtClock((int)(remain / 1000));
    } else {
        sleepVal = sleepMinutes_ == 0 ? "关" : std::to_string(sleepMinutes_) + " 分钟";
    }
    std::string catalogVal = dom_.loading ? "正在更新…"
                                          : ("共 " + std::to_string(dom_.stations.size()) + " 台 · 按 A 更新");
    std::string vals[kSettingCount] = {
        theme().label + " · " + theme().tagline,
        std::to_string(state_.volume) + "%",
        sleepVal,
        catalogVal,
        "名称, 链接（按 A 输入）",
        "按键 / 触屏说明",
        "Nya · QQ 2512246855",
        "Switch 版 v1.0.0",
        "退出并返回 hbmenu",
    };
    const char* labels[kSettingCount] = {
        "外观主题", "音量", "睡眠定时", "国内电台目录", "添加自定义电台", "操作说明", "关于作者", "版本", "退出应用",
    };

    cv_.text(28, 66, F_Small, "设置 · 方向键上下选择，左右调节，A 确认", th.muted);
    for (int i = 0; i < kSettingCount; i++) {
        int y = 96 + i * 54;
        bool sel = (setCur_ == i);
        if (sel) {
            if (th.hard) cv_.roundedBordered(24, y, kW - 48, 48, 12, th.cardBg, th.cardBorder, 2);
            else cv_.rounded(24, y, kW - 48, 48, 14, th.rowPlayingBg.a > 20 ? th.rowPlayingBg : th.chipBg);
        }
        cv_.text(48, y + 11, F_Body, labels[i], sel ? th.ink : th.inkSoft);
        Color vc = th.muted;
        if (sel) vc = th.accent;
        else if (i == 0 || i == 1 || i == 2) vc = th.inkSoft;
        cv_.textRight(kW - 72, y + 11, F_Body, vals[i], vc);
        hit(24, y, kW - 48, 48, kIdSetRowBase + i);
    }
}

// ---------------------------------------------------------------------------
// 底部播放条
// ---------------------------------------------------------------------------
void App::drawPlayerBar() {
    const Theme& th = theme();
    cv_.rect(0, kPlayerTop, kW, kH - kPlayerTop, th.navBg);
    cv_.rect(0, kPlayerTop, kW, 1, th.navBorder);

    std::string name = hasNowPlaying_ ? nowPlaying_.name : "";
    int nameDrawnW = 0;
    if (!name.empty()) nameDrawnW = cv_.textClipped(28, 608, F_Body, name, th.ink, 520);
    int ex = 28 + nameDrawnW + 12;
    if (hasNowPlaying_) drawEmblem(ex, 606, core::kindEmblem(nowPlaying_.kind), false);
    int statusX = ex + (hasNowPlaying_ ? emblemWidth(core::kindEmblem(nowPlaying_.kind)) + 12 : 0);

    auto ps = player_.status();
    Color sc = th.muted;
    if (ps == player::Status::Playing) sc = th.good;
    else if (ps == player::Status::Buffering || ps == player::Status::Connecting) sc = th.warn;
    else if (ps == player::Status::Error) sc = th.danger;
    else if (ps == player::Status::Paused) sc = th.accent;
    std::string statusTxt = resolving_ ? "正在解析线路…" : player_.statusText();
    if (resolving_) sc = th.warn;
    int statusMaxW = 1000 - statusX;
    if (statusMaxW > 80) cv_.textClipped(statusX, 610, F_Small, statusTxt, sc, statusMaxW);

    if (hasNowPlaying_) {
        cv_.textRight(1016, 610, F_Small, util::fmtClock(player_.elapsedSec()), th.muted);
    }
    if (sleepActive_) {
        int64_t remain = (int64_t)sleepDeadline_ - util::nowMs();
        if (remain < 0) remain = 0;
        cv_.textRight(kW - 24, 610, F_Small, "睡眠 " + util::fmtClock((int)(remain / 1000)), th.warn);
    }

    std::string title = player_.nowTitle();
    if (!title.empty()) {
        cv_.textClipped(28, 632, F_Small, "♪ " + title, th.accent, 1000);
    } else {
        cv_.textClipped(28, 632, F_Small,
                        hasNowPlaying_ ? "MINUS / 点此打开全屏播放页 · Y 收藏 · X 暂停 · L/R 切台"
                                       : "在上方列表选择电台按 A 播放 · 触屏点按也可操作",
                        th.muted, 1000);
    }
    hit(0, kPlayerTop, 1040, 46, kIdTitle);

    // 控件
    drawPrevNext(50, 678, false);
    hit(24, 652, 52, 48, kIdPrev);

    cv_.circle(112, 678, 28, th.accent);
    drawPlayIcon(112, 678, ps == player::Status::Playing || ps == player::Status::Buffering ||
                               ps == player::Status::Connecting);
    hit(84, 650, 56, 56, kIdPlay);

    drawPrevNext(174, 678, true);
    hit(150, 652, 52, 48, kIdNext);

    bool fav = hasNowPlaying_ && state_.isFavorite(nowPlaying_.id);
    drawHeart(236, 676, fav, fav ? th.accent : th.inkSoft);
    hit(214, 652, 48, 48, kIdFav);

    cv_.text(286, 668, F_Small, "音量", th.muted);
    drawVolumeSlider(334, 676, 240, state_.volume);
    cv_.text(588, 668, F_Small, std::to_string(state_.volume) + "%", th.inkSoft);
    hit(326, 650, 256, 54, kIdVol);

    cv_.rounded(1080, 658, 176, 40, 20, th.chipBg);
    cv_.textCenter(1080 + 88, 668, F_Small, "播放页 (MINUS)", th.ink);
    hit(1080, 658, 176, 40, kIdHero);
}

// ---------------------------------------------------------------------------
// 叠加层
// ---------------------------------------------------------------------------
void App::drawHero() {
    const Theme& th = theme();
    cv_.rect(0, 0, kW, kH, Color(th.bgBottom.r, th.bgBottom.g, th.bgBottom.b, 246));
    hit(0, 0, kW, kH, kIdHeroClose);
    cv_.text(64, 24, F_Small, "正在播放 · 全屏播放页", th.muted);

    if (hasNowPlaying_) {
        drawEmblem(64, 54, core::kindEmblem(nowPlaying_.kind), true);
        cv_.textWrapped(64, 90, F_Hero, nowPlaying_.name, th.ink, 1140, 62, 2);
    } else {
        cv_.text(64, 90, F_Hero, "还没有播放电台", th.muted);
    }

    std::string title = player_.nowTitle();
    std::string mainLine = title.empty() ? player_.statusText() : title;
    cv_.textClipped(64, 232, F_Title, mainLine, title.empty() ? th.inkSoft : th.accent, 1150);
    std::string sub = player_.statusText();
    if (hasNowPlaying_) {
        std::string d = domesticSubtitle(nowPlaying_);
        if (!d.empty()) sub += "  ·  " + d;
    }
    cv_.textClipped(64, 272, F_Body, sub, th.muted, 1150);

    drawSpectrum(64, 318, 1152, 196, 48, true);

    auto ps = player_.status();
    std::string info = "线路 " + std::to_string(player_.candidateIndex() + 1) + "/" +
                       std::to_string(player_.candidateCount()) + "   ·   已播放 " + util::fmtClock(player_.elapsedSec()) +
                       "   ·   音量 " + std::to_string(state_.volume) + "%";
    if (ps == player::Status::Paused) info += "   ·   已暂停";
    cv_.textClipped(64, 540, F_Body, info, th.inkSoft, 1150);
    if (sleepActive_) {
        int64_t remain = (int64_t)sleepDeadline_ - util::nowMs();
        if (remain < 0) remain = 0;
        cv_.text(64, 574, F_Small, "睡眠定时剩余 " + util::fmtClock((int)(remain / 1000)) + "（最后 10 秒渐隐）", th.warn);
    }
    if (hasNowPlaying_ && !nowPlaying_.url.empty()) {
        cv_.textClipped(64, 574, F_Small, "直链主机：" + util::hostOf(nowPlaying_.url), th.muted, 1150);
    }
    cv_.text(64, 612, F_Small,
             "国内：云听 + radio.m3u + 喜马拉雅   全球：RoamDial / Radio Browser   解码：FFmpeg + mpg123",
             th.muted);
    cv_.textCenter(kW / 2, 676, F_Small,
                   "[B] 返回   [X] 播放/暂停   [Y] 收藏   [L/R] 上一台/下一台   [ZL/ZR] 音量   [MINUS] 关闭播放页",
                   th.inkSoft);
}

void App::drawHelp() {
    const Theme& th = theme();
    cv_.rect(0, 0, kW, kH, Color(0, 0, 0, 176));
    int w = 860, h = 566;
    int x = (kW - w) / 2, y = (kH - h) / 2;
    cv_.roundedBordered(x, y, w, h, 24, th.cardBg, th.cardBorder, th.hard ? 2 : 1);
    cv_.text(x + 36, y + 26, F_Title, "操作说明", th.ink);
    const char* lines[] = {
        "[方向键 上下]   选择电台 / 菜单项",
        "[方向键 左右]   切换芯片筛选 / 调节设置项",
        "[A]            播放选中电台 / 确认",
        "[B]            返回 / 关闭弹层",
        "[X]            播放 / 暂停（全局生效）",
        "[Y]            收藏 / 取消收藏当前电台",
        "[L] [R]        上一台 / 下一台（当前列表内循环）",
        "[ZL] [ZR]      音量 - / +",
        "[-] 播放页      全屏播放页（大字号 + 实时频谱）",
        "[+]            退出应用（返回 HOME 菜单 hbmenu）",
        "[触屏]         点按即选；可拖动音量条与电台列表；点搜索框输入",
        "[按下左/右摇杆]  切换到上一页 / 下一页（国内 / 全球 / 收藏 / 设置）",
        "",
        "曲库：国内 = 云听签名网关 + radio.m3u + 喜马拉雅直播（联网获取，24h 缓存）",
        "      全球 = 主源 RoamDial，无结果/不可达时自动切备用源 Radio Browser",
        "格式：HLS（AAC / MP3 分片）· MP3 · AAC(ADTS) · M4A    解码：FFmpeg + mpg123",
        "说明：本版只播放直播流；播单解析、录音、音效链、节目单、蓝牙同步暂未移植",
    };
    int ly = y + 76;
    for (const char* line : lines) {
        if (*line) cv_.textClipped(x + 36, ly, F_Small, line, th.inkSoft, w - 72);
        ly += 24;
    }
    int bw = 140, bh = 40, bx = (kW - bw) / 2, by = y + h - bh - 22;
    cv_.rounded(bx, by, bw, bh, 20, th.accent);
    cv_.textCenter(kW / 2, by + 9, F_Small, "关闭 (B)", th.accentOn);
    hit(bx, by, bw, bh, kIdHelpClose);
}

void App::drawQuit() {
    const Theme& th = theme();
    cv_.rect(0, 0, kW, kH, Color(0, 0, 0, 176));
    int w = 620, h = 250;
    int x = (kW - w) / 2, y = (kH - h) / 2;
    cv_.roundedBordered(x, y, w, h, 24, th.cardBg, th.cardBorder, th.hard ? 2 : 1);
    cv_.textCenter(kW / 2, y + 34, F_Title, "退出春雷收音机？", th.ink);
    cv_.textCenter(kW / 2, y + 88, F_Small, "退出后将返回 HOME 菜单（hbmenu），未保存的播放进度不会保留", th.muted);
    int bw = 160, bh = 46, gap = 24;
    int bx = kW / 2 - bw - gap / 2, by = y + 150;
    cv_.rounded(bx, by, bw, bh, 23, th.accent);
    cv_.textCenter(bx + bw / 2, by + 12, F_Body, "退出 (A)", th.accentOn);
    hit(bx, by, bw, bh, kIdQuitYes);
    cv_.rounded(bx + bw + gap, by, bw, bh, 23, th.chipBg);
    cv_.textCenter(bx + bw + gap + bw / 2, by + 12, F_Body, "取消 (B)", th.ink);
    hit(bx + bw + gap, by, bw, bh, kIdQuitNo);
}

void App::drawAddOverlay() {
    const Theme& th = theme();
    cv_.rect(0, 0, kW, kH, Color(0, 0, 0, 176));
    int w = 840, h = 330;
    int x = (kW - w) / 2, y = (kH - h) / 2;
    cv_.roundedBordered(x, y, w, h, 24, th.cardBg, th.cardBorder, th.hard ? 2 : 1);
    cv_.text(x + 36, y + 26, F_Title, "添加自定义电台", th.ink);
    cv_.textClipped(x + 36, y + 76, F_Small, "输入格式：名称, 链接   例：我的电台, http://example.com/stream", th.inkSoft, w - 72);
    cv_.textClipped(x + 36, y + 100, F_Small, "也可以只粘贴一个 http(s) 链接，名称自动取主机名", th.muted, w - 72);

    int fx = x + 36, fy = y + 138, fw = w - 72, fh = 58;
    bool focus = editing_ && editTarget_ == E_AddCustom;
    cv_.roundedBordered(fx, fy, fw, fh, 16, th.chipBg, focus ? th.accent : th.chipBorder, focus ? 2 : 1);
    if (editBuf_.empty()) {
        cv_.textClipped(fx + 18, fy + 16, F_Body, "按 A 打开系统键盘输入…", th.muted, fw - 36);
    } else {
        cv_.textClipped(fx + 18, fy + 16, F_Body, editBuf_, th.ink, fw - 36);
    }
    hit(fx, fy, fw, fh, kIdAddInput);

    int bw = 160, bh = 46, by = y + h - bh - 58;
    cv_.rounded(fx, by, bw, bh, 23, th.accent);
    cv_.textCenter(fx + bw / 2, by + 12, F_Body, "确认 (A)", th.accentOn);
    hit(fx, by, bw, bh, kIdAddConfirm);
    int cx2 = fx + bw + 20;
    cv_.rounded(cx2, by, bw, bh, 23, th.chipBg);
    cv_.textCenter(cx2 + bw / 2, by + 12, F_Body, "取消 (B)", th.ink);
    hit(cx2, by, bw, bh, kIdAddCancel);

    cv_.text(x + 36, y + h - 36, F_Small, "按 A / 触屏输入框打开系统键盘，确认后自动填入", th.muted);
}

void App::drawToast() {
    if (toast_.empty()) return;
    int64_t now = util::nowMs();
    if (now > toastUntil_) return;
    const Theme& th = theme();
    int tw = std::min(1160, cv_.textWidth(F_Small, toast_));
    int w = tw + 40;
    int x = (kW - w) / 2;
    int y = 544;
    cv_.rounded(x, y, w, 36, 18, Color(th.cardBg.r, th.cardBg.g, th.cardBg.b, 236));
    cv_.roundedBordered(x, y, w, 36, 18, Color(th.cardBg.r, th.cardBg.g, th.cardBg.b, 236), th.accent, 1);
    cv_.textCenter(kW / 2, y + 8, F_Small, toast_, th.ink);
}
} // namespace ui

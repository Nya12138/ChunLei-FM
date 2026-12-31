#pragma once

#include <SDL.h>
#include <atomic>
#include <functional>
#include <mutex>
#include <string>
#include <vector>

#include "../core/domestic.h"
#include "../core/globalapi.h"
#include "../core/store.h"
#include "../player/player.h"
#include "render.h"
#include "theme.h"

namespace ui {

class App {
public:
    bool init(SDL_Window* win, SDL_Renderer* ren);
    void shutdown();
    void run();

private:
    static constexpr int kW = 1280;
    static constexpr int kH = 720;

    // 资源
    SDL_Window* win_ = nullptr;
    SDL_Renderer* ren_ = nullptr;
    Canvas cv_;
    player::Player player_;
    core::AppState state_;

    // 页面
    enum Page { P_China = 0, P_Global = 1, P_Fav = 2, P_Setting = 3 };
    Page page_ = P_China;

    // 国内页
    core::DomCatalog dom_;
    std::vector<core::Station> rows_;
    int chip_ = 0;
    std::string query_;
    int cur_ = 0; // -2 搜索，-1 芯片，>=0 行
    int scroll_ = 0;
    int chipScroll_ = 0;

    // 全球页
    std::vector<core::Station> gRows_;
    std::string gNote_;
    int gChip_ = 0;
    std::string gQuery_;
    int gCur_ = 0; // -3 随机，-2 搜索，-1 芯片，>=0 行
    int gScroll_ = 0;
    int gChipScroll_ = 0;
    bool gSearching_ = false;

    // 收藏页
    int favChip_ = 0; // 0 收藏 1 历史
    int favCur_ = 0;  // -2 添加按钮，-1 芯片，>=0 行
    int favScroll_ = 0;
    std::vector<core::Station> favRows_;

    // 设置页
    static constexpr int kSettingCount = 9;
    int setCur_ = 0;
    int sleepMinutes_ = 0;
    int sleepDeadline_ = 0; // 0 = off
    int sleepBaseVolume_ = 0;
    int autoRetryCount_ = 0;
    bool sleepActive_ = false;

    // 叠加层
    enum Overlay { O_None = 0, O_Hero, O_Help, O_Quit, O_Add };
    Overlay overlay_ = O_None;
    bool editing_ = false;
    enum EditTarget { E_None = 0, E_ChinaSearch, E_GlobalSearch, E_AddCustom };
    EditTarget editTarget_ = E_None;
    std::string editBuf_;
    bool quitRequested_ = false;

    // 播放队列 / 当前电台
    std::vector<core::Station> queue_;
    int queueIdx_ = -1;
    core::Station nowPlaying_;
    bool hasNowPlaying_ = false;
    std::atomic<int> playReqGen_{0};
    bool resolving_ = false;

    // 任务队列（工作线程 → 主线程）
    std::mutex taskMu_;
    std::vector<std::function<void()>> taskQ_;
    std::atomic<bool> alive_{true};
    void post(std::function<void()> fn);
    void spawn(std::function<void()> fn);
    void runTasks();

    // 触屏命中
    struct Hit {
        SDL_Rect r;
        int id;
    };
    std::vector<Hit> hits_;
    size_t overlayHitStart_ = 0;
    void hit(int x, int y, int w, int h, int id);
    int hitTest(int x, int y) const;
    int draggingSlider_ = -1;
    bool listDragging_ = false;
    bool dragMoved_ = false;
    int dragStartY_ = 0;
    int dragStartScroll_ = 0;
    int dragPage_ = 0;
    int dragRowCount_ = 0;

    // 提示
    std::string toast_;
    int64_t toastUntil_ = 0;
    void showToast(const std::string& msg);
    player::Status lastPlayerStatus_ = player::Status::Idle;

    // 主题
    const Theme& theme() const { return themeByKey(state_.theme); }

    // 启动/事件
    void startCatalogLoad(bool forceRefresh);
    void handleEvent(const SDL_Event& e);
    void onKey(int keyCode); // 抽象按键
    void onFingerUp(int x, int y);
    void onFingerMotion(int x, int y);
    void onFingerDown(int x, int y);
    void frameLogic();

    // 键盘抽象
    enum Key { K_Up = 0, K_Down, K_Left, K_Right, K_Confirm, K_Back, K_Prev, K_Next, K_Fav, K_Pause, K_VolDown, K_VolUp, K_Hero, K_Exit };
    void handleNavKey(Key k);

    // 数据处理
    void applyChinaFilter();
    void applyGlobalResult(const core::GlobalSearchResult& res);
    void triggerGlobalSearch();
    void triggerRandom();
    void rebuildFavRows();
    void startPlayFromList(const std::vector<core::Station>& list, int idx);
    void playStationAsync(const core::Station& st);
    void playNext(int dir);
    void toggleFavoriteCurrent();
    void cycleTheme(int dir);
    void adjustVolume(int delta);
    void cycleSleep(int dir);
    void activateSetting(int idx, int dir);
    void beginEdit(EditTarget t, const std::string& initial);
    void endEdit(bool commit);
    void commitEdit();
    void closeOverlay();
    void switchTab(int dir);
    void openHero();

    // 渲染
    void render();
    void drawTopBar();
    void drawChina();
    void drawGlobal();
    void drawFavorites();
    void drawSettings();
    void drawPlayerBar();
    void drawHero();
    void drawHelp();
    void drawQuit();
    void drawAddOverlay();
    void drawToast();

    // 绘制辅助
    int drawChip(int x, int y, const std::string& label, bool selected, int id);
    int chipWidth(const std::string& label);
    void drawEmblem(int x, int y, const std::string& emblem, bool accent);
    int emblemWidth(const std::string& emblem);
    void drawRow(int y, const core::Station& st, bool selected, bool playing, int id, const std::string& subtitle);
    void drawSpectrum(int x, int y, int w, int h, int bars, bool mirrored);
    void drawPlayIcon(int cx, int cy, bool playing);
    void drawPrevNext(int cx, int cy, bool next);
    void drawHeart(int cx, int cy, bool filled, Color c);
    void drawVolumeSlider(int x, int y, int w, int vol);
    void ensureRowVisible(int row, int listTop, int listH, int rowH, int& scroll, size_t count);
    void ensureChipVisible(int idx, const std::vector<std::string>& labels, int& scroll);
    void scrollChipsBy(int delta, int& scroll, const std::vector<std::string>& labels);
};

} // namespace ui

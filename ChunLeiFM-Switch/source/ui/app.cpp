#include "app.h"

#include "../core/util.h"

#include <switch.h>
#include <algorithm>
#include <cmath>
#include <cstring>

namespace ui {

namespace {

constexpr int kRowH = 62;
constexpr int kPlayerTop = 600;

// 命中 ID 约定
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
constexpr int kIdAddInput = 510;
constexpr int kIdAddConfirm = 511;

bool s_trigL = false;
bool s_trigR = false;

core::Station stationFromGlobal(const core::GlobalStation& gs) {
    core::Station s;
    s.id = std::string("g-") + gs.source + "-" + gs.id;
    s.name = gs.name;
    s.province = gs.country;
    s.city = gs.city;
    s.countryCode = gs.countryCode;
    s.category = gs.genre;
    s.tags = gs.tags;
    s.codec = gs.codec;
    s.bitrate = gs.bitrate;
    s.freq = gs.frequency;
    s.kind = gs.source == "rb" ? core::StationKind::GlobalRadioBrowser : core::StationKind::GlobalRoamDial;
    s.playId = gs.id;
    s.url = gs.urlResolved;
    s.subtitle = gs.country;
    if (!gs.city.empty()) s.subtitle += " · " + gs.city;
    if (!gs.genre.empty()) s.subtitle += " · " + gs.genre;
    return s;
}

std::vector<player::Candidate> buildCandidatesFor(const core::Station& st) {
    std::vector<player::Candidate> out;
    std::vector<std::string> urls;
    if (st.kind == core::StationKind::GlobalRoamDial || st.kind == core::StationKind::GlobalRadioBrowser) {
        core::GlobalStation gs;
        gs.source = st.kind == core::StationKind::GlobalRoamDial ? "rd" : "rb";
        gs.id = st.playId;
        gs.urlResolved = st.url;
        gs.codec = st.codec;
        gs.bitrate = st.bitrate;
        urls = core::resolveGlobalUrls(gs);
    } else {
        urls = core::buildDomesticCandidates(st);
    }
    std::string em = core::kindEmblem(st.kind);
    for (const auto& u : urls) {
        if (out.size() >= 16) break;
        player::Candidate c;
        c.url = u;
        c.label = em;
        out.push_back(c);
    }
    return out;
}

} // namespace

// ---------------------------------------------------------------------------
// 任务队列
// ---------------------------------------------------------------------------
void App::post(std::function<void()> fn) {
    std::lock_guard<std::mutex> lk(taskMu_);
    taskQ_.push_back(std::move(fn));
}

void App::spawn(std::function<void()> fn) {
    std::thread([this, fn = std::move(fn)]() {
        if (!alive_.load()) return;
        fn();
    }).detach();
}

void App::runTasks() {
    std::vector<std::function<void()>> q;
    {
        std::lock_guard<std::mutex> lk(taskMu_);
        q.swap(taskQ_);
    }
    for (auto& fn : q) {
        if (fn) fn();
    }
}

// ---------------------------------------------------------------------------
// 初始化 / 启动
// ---------------------------------------------------------------------------
bool App::init(SDL_Window* win, SDL_Renderer* ren) {
    win_ = win;
    ren_ = ren;
    SDL_SetRenderDrawBlendMode(ren_, SDL_BLENDMODE_BLEND);
    if (!cv_.init(ren_, "romfs:/font.otf")) return false;
    state_.load();
    if (state_.theme.empty()) state_.theme = "ink";
    if (!player_.init()) return false;
    player_.setVolume(state_.volume);
    rebuildFavRows();
    startCatalogLoad(false);
    return true;
}

void App::shutdown() {
    alive_.store(false);
    player_.shutdown();
    cv_.shutdown();
}

void App::startCatalogLoad(bool forceRefresh) {
    if (dom_.loading) {
        if (forceRefresh) showToast("目录正在更新中，请稍候…");
        return;
    }
    dom_.loading = true;
    dom_.status = "正在更新国内电台目录…";
    dom_.progress = 0;
    dom_.total = 0;
    spawn([this, forceRefresh]() {
        core::DomCatalog tmp;
        std::string err;
        bool ok = core::loadDomesticCatalog(
            tmp, forceRefresh,
            [this](const std::string& st, int d, int t) {
                post([this, st, d, t]() {
                    dom_.status = st;
                    dom_.progress = d;
                    dom_.total = t;
                });
            },
            err);
        post([this, ok, tmp = std::move(tmp), err]() {
            dom_.loading = false;
            if (ok) {
                dom_ = tmp;
                dom_.loaded = true;
                dom_.loading = false;
                applyChinaFilter();
                if (rows_.empty()) cur_ = -1;
                showToast("国内电台目录就绪：共 " + std::to_string(dom_.stations.size()) + " 台");
            } else {
                dom_.status = err;
                if (!dom_.loaded) {
                    showToast(err);
                    cur_ = -2;
                }
            }
        });
    });
}

// ---------------------------------------------------------------------------
// 数据逻辑
// ---------------------------------------------------------------------------
void App::applyChinaFilter() {
    rows_.clear();
    std::string chipName = (chip_ >= 0 && chip_ < (int)dom_.chips.size()) ? dom_.chips[(size_t)chip_] : "全部";
    std::string q = util::lower(util::trim(query_));
    for (const auto& st : dom_.stations) {
        if (chipName != "全部" && st.province != chipName) continue;
        if (!q.empty()) {
            std::string hay = util::lower(st.name + " " + st.province + " " + st.category + " " + st.subtitle + " " +
                                         st.city);
            if (hay.find(q) == std::string::npos) continue;
        }
        rows_.push_back(st);
    }
    scroll_ = 0;
    if (rows_.empty()) {
        if (cur_ >= 0) cur_ = -1;
    } else if (cur_ >= (int)rows_.size()) {
        cur_ = 0;
    }
}

void App::applyGlobalResult(const core::GlobalSearchResult& res) {
    gSearching_ = false;
    gNote_ = res.note;
    gRows_.clear();
    for (const auto& gs : res.list) gRows_.push_back(stationFromGlobal(gs));
    gScroll_ = 0;
    if (!gRows_.empty()) gCur_ = 0;
    else if (gCur_ >= 0) gCur_ = -1;
}

void App::triggerGlobalSearch() {
    if (gSearching_) return;
    gSearching_ = true;
    gNote_ = "正在搜索…";
    std::string q = gQuery_;
    std::string genre = core::genreChips()[(size_t)gChip_].key;
    spawn([this, q, genre]() {
        core::GlobalSearchResult res = core::globalSearch(q, genre, "");
        post([this, res]() { applyGlobalResult(res); });
    });
}

void App::triggerRandom() {
    if (gSearching_) return;
    gSearching_ = true;
    gNote_ = "正在随机调台…";
    std::string genre = core::genreChips()[(size_t)gChip_].key;
    spawn([this, genre]() {
        core::GlobalStation gs;
        std::string err;
        bool ok = core::globalRandom(genre, gs, err);
        post([this, ok, gs, err]() {
            gSearching_ = false;
            if (!ok) {
                gNote_ = "";
                showToast(err.empty() ? "随机调台失败" : err);
                return;
            }
            gRows_.clear();
            gRows_.push_back(stationFromGlobal(gs));
            gNote_ = "随机调台 · " + gs.name;
            gScroll_ = 0;
            gCur_ = 0;
        });
    });
}

void App::rebuildFavRows() {
    favRows_ = favChip_ == 0 ? state_.favorites : state_.recents;
    if (favRows_.empty()) {
        if (favCur_ >= 0) favCur_ = -2;
    } else if (favCur_ >= (int)favRows_.size()) {
        favCur_ = 0;
    }
}

void App::startPlayFromList(const std::vector<core::Station>& list, int idx) {
    if (idx < 0 || idx >= (int)list.size()) return;
    queue_ = list;
    queueIdx_ = idx;
    playStationAsync(queue_[(size_t)idx]);
}

void App::playStationAsync(const core::Station& st) {
    resolving_ = true;
    int gen = playReqGen_.fetch_add(1) + 1;
    spawn([this, st, gen]() {
        std::vector<player::Candidate> cands = buildCandidatesFor(st);
        post([this, st, gen, cands = std::move(cands)]() {
            if (gen != playReqGen_.load()) return;
            resolving_ = false;
            if (cands.empty()) {
                showToast("该台暂无可用线路：" + st.name);
                return;
            }
            nowPlaying_ = st;
            hasNowPlaying_ = true;
            player_.play(st.id, st.name, cands);
            state_.pushRecent(st);
            rebuildFavRows();
            showToast("正在播放：" + st.name);
        });
    });
}

void App::playNext(int dir) {
    if (queue_.empty() || queueIdx_ < 0) {
        showToast("还没有播放队列，请先在列表中选台");
        return;
    }
    int n = (int)queue_.size();
    int idx = (queueIdx_ + dir + n) % n;
    queueIdx_ = idx;
    playStationAsync(queue_[(size_t)idx]);
}

void App::toggleFavoriteCurrent() {
    if (!hasNowPlaying_) {
        showToast("当前没有正在播放的电台");
        return;
    }
    if (state_.isFavorite(nowPlaying_.id)) {
        state_.removeFavorite(nowPlaying_.id);
        state_.save();
        showToast("已取消收藏：" + nowPlaying_.name);
    } else {
        state_.addFavorite(nowPlaying_);
        state_.save();
        showToast("已收藏：" + nowPlaying_.name);
    }
    rebuildFavRows();
}

void App::cycleTheme(int dir) {
    int idx = themeIndex(state_.theme);
    idx = (idx + dir + (int)themes().size()) % (int)themes().size();
    state_.theme = themes()[(size_t)idx].key;
    state_.save();
    showToast("主题：" + themes()[(size_t)idx].label);
}

void App::adjustVolume(int delta) {
    int v = state_.volume + delta;
    if (v < 0) v = 0;
    if (v > 100) v = 100;
    if (v == state_.volume) return;
    state_.volume = v;
    player_.setVolume(v);
    state_.save();
}

void App::cycleSleep(int dir) {
    static const int opts[] = {0, 15, 30, 60, 90};
    int curIdx = 0;
    for (int i = 0; i < 5; i++) {
        if (opts[i] == sleepMinutes_) curIdx = i;
    }
    curIdx = (curIdx + dir + 5) % 5;
    sleepMinutes_ = opts[curIdx];
    if (sleepMinutes_ == 0) {
        sleepActive_ = false;
        sleepDeadline_ = 0;
        player_.setVolume(state_.volume);
        showToast("睡眠定时：关");
    } else {
        sleepDeadline_ = (int)(util::nowMs() + (int64_t)sleepMinutes_ * 60000);
        sleepBaseVolume_ = state_.volume;
        sleepActive_ = true;
        showToast("睡眠定时：" + std::to_string(sleepMinutes_) + " 分钟后暂停");
    }
}

void App::beginEdit(EditTarget t, const std::string& initial) {
    editing_ = true;
    editTarget_ = t;
    editBuf_ = initial;
    SDL_StartTextInput();
}

void App::endEdit(bool commit) {
    if (!editing_) return;
    editing_ = false;
    SDL_StopTextInput();
    if (commit) commitEdit();
    editTarget_ = E_None;
}

void App::commitEdit() {
    EditTarget t = editTarget_;
    std::string text = util::trim(editBuf_);
    if (t == E_ChinaSearch) {
        query_ = text;
        applyChinaFilter();
        scroll_ = 0;
        cur_ = rows_.empty() ? -1 : 0;
    } else if (t == E_GlobalSearch) {
        gQuery_ = text;
        triggerGlobalSearch();
    } else if (t == E_AddCustom) {
        std::string name, url;
        if (core::parseLinkLine(text, name, url)) {
            core::Station st;
            st.id = "custom-" + util::md5HexUpper(url).substr(0, 8);
            st.name = name;
            st.url = url;
            st.kind = core::StationKind::Custom;
            st.province = "自定义";
            st.category = "自定义";
            st.subtitle = util::hostOf(url);
            if (state_.addCustom(st)) {
                state_.addFavorite(st);
                state_.save();
                overlay_ = O_None;
                page_ = P_Fav;
                favChip_ = 0;
                favCur_ = 0;
                rebuildFavRows();
                showToast("已添加自定义电台：" + name);
            } else {
                overlay_ = O_None;
                showToast("该链接已在自定义电台中");
            }
        } else {
            // 保持弹层，等待重新输入
            showToast("格式不对：请输入「名称, http://…」或直接粘贴链接");
        }
    }
}

void App::closeOverlay() {
    if (editing_) endEdit(false);
    overlay_ = O_None;
}

void App::switchTab(int dir) {
    if (editing_) endEdit(false);
    int n = 4;
    page_ = (Page)(((int)page_ + dir + n) % n);
    overlay_ = O_None;
    if (page_ == P_Global && gRows_.empty() && !gSearching_) triggerGlobalSearch();
    if (page_ == P_Fav) rebuildFavRows();
}

void App::openHero() {
    if (!hasNowPlaying_) {
        showToast("还没有正在播放的电台");
        return;
    }
    overlay_ = O_Hero;
}

void App::showToast(const std::string& msg) {
    toast_ = msg;
    toastUntil_ = util::nowMs() + 2600;
}

// ---------------------------------------------------------------------------
// 设置项动作
// ---------------------------------------------------------------------------
void App::activateSetting(int idx, int dir) {
    switch (idx) {
        case 0: cycleTheme(dir); break;
        case 1: adjustVolume(dir * 5); break;
        case 2: cycleSleep(dir); break;
        case 3: startCatalogLoad(true); break;
        case 4: overlay_ = O_Add; beginEdit(E_AddCustom, editBuf_.empty() ? "" : editBuf_); break;
        case 5: overlay_ = O_Help; break;
        case 6: showToast("作者 Nya · QQ " + std::string("2512246855")); break;
        case 7: showToast("春雷收音机 · Switch 版 " + std::string("1.0.0")); break;
        case 8: overlay_ = O_Quit; break;
        default: break;
    }
}

// ---------------------------------------------------------------------------
// 输入：键盘/手柄
// ---------------------------------------------------------------------------
void App::handleNavKey(Key k) {
    const Theme& th = theme();
    (void)th;
    switch (page_) {
        case P_China: {
            if (cur_ == -2) {
                if (k == K_Confirm) beginEdit(E_ChinaSearch, query_);
                else if (k == K_Down) cur_ = -1;
                else if (k == K_Left || k == K_Right) { /* 搜索框不响应 */ }
            } else if (cur_ == -1) {
                int n = (int)dom_.chips.size();
                if ((k == K_Left || k == K_Right) && n > 0) {
                    chip_ = (chip_ + (k == K_Left ? -1 : 1) + n) % n;
                    applyChinaFilter();
                    ensureChipVisible(chip_, dom_.chips, chipScroll_);
                } else if (k == K_Up) {
                    cur_ = -2;
                } else if (k == K_Down) {
                    cur_ = rows_.empty() ? -1 : 0;
                }
            } else {
                if (k == K_Up) {
                    cur_ = cur_ <= 0 ? -1 : cur_ - 1;
                } else if (k == K_Down) {
                    if (cur_ + 1 < (int)rows_.size()) cur_++;
                } else if (k == K_Confirm) {
                    if (cur_ >= 0 && cur_ < (int)rows_.size()) startPlayFromList(rows_, cur_);
                } else if (k == K_Left || k == K_Right) {
                    // 翻页式跳 5 行
                    int step = k == K_Left ? -5 : 5;
                    cur_ = std::max(0, std::min((int)rows_.size() - 1, cur_ + step));
                }
            }
            break;
        }
        case P_Global: {
            if (gCur_ == -3) {
                if (k == K_Confirm) triggerRandom();
                else if (k == K_Down) gCur_ = -2;
                else if (k == K_Right) gCur_ = -2;
            } else if (gCur_ == -2) {
                if (k == K_Confirm) beginEdit(E_GlobalSearch, gQuery_);
                else if (k == K_Down) gCur_ = -1;
                else if (k == K_Up) gCur_ = -3;
                else if (k == K_Left) gCur_ = -3;
            } else if (gCur_ == -1) {
                int n = (int)core::genreChips().size();
                if ((k == K_Left || k == K_Right) && n > 0) {
                    gChip_ = (gChip_ + (k == K_Left ? -1 : 1) + n) % n;
                    triggerGlobalSearch();
                } else if (k == K_Up) {
                    gCur_ = -2;
                } else if (k == K_Down) {
                    gCur_ = gRows_.empty() ? -1 : 0;
                }
            } else {
                if (k == K_Up) gCur_ = gCur_ <= 0 ? -1 : gCur_ - 1;
                else if (k == K_Down) { if (gCur_ + 1 < (int)gRows_.size()) gCur_++; }
                else if (k == K_Confirm) {
                    if (gCur_ >= 0 && gCur_ < (int)gRows_.size()) startPlayFromList(gRows_, gCur_);
                } else if (k == K_Left || k == K_Right) {
                    int step = k == K_Left ? -5 : 5;
                    gCur_ = std::max(0, std::min((int)gRows_.size() - 1, gCur_ + step));
                }
            }
            break;
        }
        case P_Fav: {
            if (favCur_ == -2) {
                if (k == K_Confirm) { overlay_ = O_Add; editBuf_.clear(); beginEdit(E_AddCustom, ""); }
                else if (k == K_Down) favCur_ = -1;
                else if (k == K_Right) favCur_ = -1;
            } else if (favCur_ == -1) {
                if (k == K_Left || k == K_Right || k == K_Confirm) {
                    favChip_ = 1 - favChip_;
                    favScroll_ = 0;
                    rebuildFavRows();
                } else if (k == K_Up) {
                    favCur_ = -2;
                } else if (k == K_Down) {
                    favCur_ = favRows_.empty() ? -1 : 0;
                }
            } else {
                if (k == K_Up) favCur_ = favCur_ <= 0 ? -1 : favCur_ - 1;
                else if (k == K_Down) { if (favCur_ + 1 < (int)favRows_.size()) favCur_++; }
                else if (k == K_Confirm) {
                    if (favCur_ >= 0 && favCur_ < (int)favRows_.size()) startPlayFromList(favRows_, favCur_);
                } else if (k == K_Left || k == K_Right) {
                    int step = k == K_Left ? -5 : 5;
                    favCur_ = std::max(0, std::min((int)favRows_.size() - 1, favCur_ + step));
                }
            }
            break;
        }
        case P_Setting: {
            if (k == K_Up) setCur_ = (setCur_ + kSettingCount - 1) % kSettingCount;
            else if (k == K_Down) setCur_ = (setCur_ + 1) % kSettingCount;
            else if (k == K_Left) activateSetting(setCur_, -1);
            else if (k == K_Right || k == K_Confirm) activateSetting(setCur_, 1);
            break;
        }
    }
    if (page_ == P_China && cur_ >= 0) ensureRowVisible(cur_, 160, kPlayerTop - 160, kRowH, scroll_, rows_.size());
    if (page_ == P_Global && gCur_ >= 0) ensureRowVisible(gCur_, 160, kPlayerTop - 160, kRowH, gScroll_, gRows_.size());
    if (page_ == P_Fav && favCur_ >= 0) ensureRowVisible(favCur_, 112, kPlayerTop - 112, kRowH, favScroll_, favRows_.size());
}

void App::onKey(int k) {
    Key key = (Key)k;
    // 文本编辑状态
    if (editing_) {
        if (key == K_Back) {
            endEdit(false);
            if (overlay_ == O_Add) {
                // 保留弹层可重新按 A 打开键盘
            }
        } else if (key == K_Confirm) {
            endEdit(true);
        }
        return;
    }

    // PLUS：退出 / 关闭弹层
    if (key == K_Exit) {
        if (overlay_ == O_Quit) { quitRequested_ = true; return; }
        if (overlay_ != O_None) { closeOverlay(); return; }
        overlay_ = O_Quit;
        return;
    }
    // MINUS：播放页
    if (key == K_Hero) {
        if (overlay_ == O_None) openHero();
        else if (overlay_ == O_Hero) overlay_ = O_None;
        else closeOverlay();
        return;
    }
    // 全局媒体键
    if (key == K_Pause) {
        if (hasNowPlaying_) player_.togglePause();
        return;
    }
    if (key == K_Fav) {
        if (hasNowPlaying_) toggleFavoriteCurrent();
        return;
    }
    if (key == K_Prev) { playNext(-1); return; }
    if (key == K_Next) { playNext(1); return; }
    if (key == K_VolDown) { adjustVolume(-5); return; }
    if (key == K_VolUp) { adjustVolume(5); return; }

    if (overlay_ != O_None) {
        if (key == K_Back) { closeOverlay(); return; }
        if (overlay_ == O_Quit && key == K_Confirm) { quitRequested_ = true; return; }
        if (overlay_ == O_Help && key == K_Confirm) { closeOverlay(); return; }
        if (overlay_ == O_Add) {
            if (key == K_Confirm) beginEdit(E_AddCustom, editBuf_);
            else if (key == K_Up || key == K_Down) { /* ignore */ }
            return;
        }
        return;
    }
    handleNavKey(key);
}

// ---------------------------------------------------------------------------
// 事件
// ---------------------------------------------------------------------------
void App::handleEvent(const SDL_Event& e) {
    switch (e.type) {
        case SDL_QUIT:
            quitRequested_ = true;
            break;
        case SDL_CONTROLLERDEVICEADDED:
            if (SDL_GameController *gc = SDL_GameControllerOpen(e.cdevice.which)) (void)gc;
            break;
        case SDL_CONTROLLERBUTTONDOWN: {
            switch (e.cbutton.button) {
                case SDL_CONTROLLER_BUTTON_DPAD_UP: onKey(K_Up); break;
                case SDL_CONTROLLER_BUTTON_DPAD_DOWN: onKey(K_Down); break;
                case SDL_CONTROLLER_BUTTON_DPAD_LEFT: onKey(K_Left); break;
                case SDL_CONTROLLER_BUTTON_DPAD_RIGHT: onKey(K_Right); break;
                case SDL_CONTROLLER_BUTTON_A: onKey(K_Confirm); break;
                case SDL_CONTROLLER_BUTTON_B: onKey(K_Back); break;
                case SDL_CONTROLLER_BUTTON_X: onKey(K_Pause); break;
                case SDL_CONTROLLER_BUTTON_Y: onKey(K_Fav); break;
                case SDL_CONTROLLER_BUTTON_LEFTSHOULDER: onKey(K_Prev); break;
                case SDL_CONTROLLER_BUTTON_RIGHTSHOULDER: onKey(K_Next); break;
                case SDL_CONTROLLER_BUTTON_BACK: onKey(K_Hero); break;
                case SDL_CONTROLLER_BUTTON_START: onKey(K_Exit); break;
                case SDL_CONTROLLER_BUTTON_LEFTSTICK:
                    if (!editing_ && overlay_ == O_None) switchTab(-1);
                    break;
                case SDL_CONTROLLER_BUTTON_RIGHTSTICK:
                    if (!editing_ && overlay_ == O_None) switchTab(1);
                    break;
                default: break;
            }
            break;
        }
        case SDL_CONTROLLERAXISMOTION: {
            const int thresh = 16000;
            if (e.caxis.axis == SDL_CONTROLLER_AXIS_TRIGGERLEFT) {
                bool down = e.caxis.value > thresh;
                if (down && !s_trigL) onKey(K_VolDown);
                s_trigL = down;
            } else if (e.caxis.axis == SDL_CONTROLLER_AXIS_TRIGGERRIGHT) {
                bool down = e.caxis.value > thresh;
                if (down && !s_trigR) onKey(K_VolUp);
                s_trigR = down;
            }
            break;
        }
        case SDL_KEYDOWN: {
            SDL_Keycode kc = e.key.keysym.sym;
            if (editing_) {
                if (kc == SDLK_BACKSPACE) {
                    // 删除最后一个 UTF-8 字符
                    while (!editBuf_.empty() && ((unsigned char)editBuf_.back() & 0xC0) == 0x80) editBuf_.pop_back();
                    if (!editBuf_.empty()) editBuf_.pop_back();
                    return;
                }
                if (kc == SDLK_RETURN || kc == SDLK_KP_ENTER) {
                    endEdit(true);
                    return;
                }
                if (kc == SDLK_ESCAPE) {
                    endEdit(false);
                    if (overlay_ == O_Add) overlay_ = O_None;
                    return;
                }
            }
            switch (kc) {
                case SDLK_UP: case SDLK_w: onKey(K_Up); break;
                case SDLK_DOWN: case SDLK_s: onKey(K_Down); break;
                case SDLK_LEFT: case SDLK_a: onKey(K_Left); break;
                case SDLK_RIGHT: case SDLK_d: onKey(K_Right); break;
                case SDLK_RETURN: case SDLK_KP_ENTER: onKey(K_Confirm); break;
                case SDLK_ESCAPE: case SDLK_BACKSPACE: onKey(K_Back); break;
                case SDLK_SPACE: onKey(K_Pause); break;
                case SDLK_f: onKey(K_Fav); break;
                case SDLK_q: onKey(K_Prev); break;
                case SDLK_e: onKey(K_Next); break;
                case SDLK_MINUS: onKey(K_VolDown); break;
                case SDLK_EQUALS: onKey(K_VolUp); break;
                case SDLK_TAB: onKey(K_Hero); break;
                case SDLK_LEFTBRACKET:
                    if (!editing_ && overlay_ == O_None) switchTab(-1);
                    break;
                case SDLK_RIGHTBRACKET:
                    if (!editing_ && overlay_ == O_None) switchTab(1);
                    break;
                default: break;
            }
            break;
        }
        case SDL_TEXTINPUT:
            if (editing_) {
                std::string t = e.text.text;
                // 去掉换行/回车
                while (!t.empty() && (t.back() == '\n' || t.back() == '\r')) t.pop_back();
                // Switch 的系统键盘（swkbd）一次返回整段文本：整体替换输入内容
                editBuf_ = t;
                if (overlay_ == O_Add) {
                    // 输入完成立刻尝试提交
                    endEdit(true);
                }
            }
            break;
        case SDL_FINGERDOWN: {
            int x = (int)(e.tfinger.x * kW);
            int y = (int)(e.tfinger.y * kH);
            onFingerDown(x, y);
            break;
        }
        case SDL_FINGERMOTION: {
            int x = (int)(e.tfinger.x * kW);
            int y = (int)(e.tfinger.y * kH);
            onFingerMotion(x, y);
            break;
        }
        case SDL_FINGERUP: {
            int x = (int)(e.tfinger.x * kW);
            int y = (int)(e.tfinger.y * kH);
            onFingerUp(x, y);
            break;
        }
        case SDL_MOUSEBUTTONDOWN: {
            if (e.button.button == SDL_BUTTON_LEFT) onFingerDown(e.button.x, e.button.y);
            break;
        }
        case SDL_MOUSEBUTTONUP: {
            if (e.button.button == SDL_BUTTON_LEFT) onFingerUp(e.button.x, e.button.y);
            break;
        }
        case SDL_MOUSEMOTION: {
            if (e.motion.state & SDL_BUTTON_LMASK) onFingerMotion(e.motion.x, e.motion.y);
            break;
        }
        default: break;
    }
}

void App::hit(int x, int y, int w, int h, int id) {
    Hit hst;
    hst.r.x = x;
    hst.r.y = y;
    hst.r.w = w;
    hst.r.h = h;
    hst.id = id;
    hits_.push_back(hst);
}

int App::hitTest(int x, int y) const {
    int start = 0;
    if (overlay_ != O_None && !editing_) start = (int)overlayHitStart_;
    for (int i = (int)hits_.size() - 1; i >= start; i--) {
        const SDL_Rect& r = hits_[(size_t)i].r;
        if (x >= r.x && x < r.x + r.w && y >= r.y && y < r.y + r.h) return hits_[(size_t)i].id;
    }
    return -1;
}

void App::onFingerDown(int x, int y) {
    if (editing_) {
        endEdit(false);
    }
    int id = hitTest(x, y);
    if (id == kIdVol) {
        draggingSlider_ = kIdVol;
        onFingerMotion(x, y);
        return;
    }
    // 列表拖动区域
    int listTop = 0, listBottom = 0;
    int count = 0;
    const std::vector<core::Station>* rows = nullptr;
    int* scroll = nullptr;
    if (page_ == P_China) { listTop = 160; listBottom = kPlayerTop; rows = &rows_; scroll = &scroll_; }
    else if (page_ == P_Global) { listTop = 160; listBottom = kPlayerTop; rows = &gRows_; scroll = &gScroll_; }
    else if (page_ == P_Fav) { listTop = 112; listBottom = kPlayerTop; rows = &favRows_; scroll = &favScroll_; }
    if (rows && scroll && y >= listTop && y < listBottom) {
        count = (int)rows->size();
        listDragging_ = true;
        dragMoved_ = false;
        dragStartY_ = y;
        dragStartScroll_ = *scroll;
        dragPage_ = (int)page_;
        dragRowCount_ = count;
    }
}

void App::onFingerMotion(int x, int y) {
    if (draggingSlider_ == kIdVol) {
        int v = (int)((x - 334) * 100.0f / 240.0f + 0.5f);
        if (v < 0) v = 0;
        if (v > 100) v = 100;
        if (v != state_.volume) {
            state_.volume = v;
            player_.setVolume(v);
        }
        return;
    }
    if (listDragging_) {
        int dy = y - dragStartY_;
        if (std::abs(dy) > 6) dragMoved_ = true;
        int listTop = dragPage_ == P_Fav ? 112 : 160;
        int listH = kPlayerTop - listTop;
        int contentH = dragRowCount_ * kRowH;
        int maxScroll = std::max(0, contentH - listH + 20);
        int ns = dragStartScroll_ - dy;
        if (ns < 0) ns = 0;
        if (ns > maxScroll) ns = maxScroll;
        int* scroll = nullptr;
        if (dragPage_ == P_China) scroll = &scroll_;
        else if (dragPage_ == P_Global) scroll = &gScroll_;
        else if (dragPage_ == P_Fav) scroll = &favScroll_;
        if (scroll) *scroll = ns;
    }
}

void App::onFingerUp(int x, int y) {
    if (draggingSlider_ == kIdVol) {
        draggingSlider_ = -1;
        state_.save();
        return;
    }
    if (listDragging_) {
        listDragging_ = false;
        if (dragMoved_) {
            dragMoved_ = false;
            return;
        }
    }
    int id = hitTest(x, y);
    if (id < 0) return;

    if (id >= kIdTabBase && id < kIdTabBase + 4) {
        if (editing_) endEdit(false);
        page_ = (Page)(id - kIdTabBase);
        overlay_ = O_None;
        if (page_ == P_Global && gRows_.empty() && !gSearching_) triggerGlobalSearch();
        return;
    }
    if (page_ == P_China) {
        if (id == kIdChinaSearch) {
            cur_ = -2;
            beginEdit(E_ChinaSearch, query_);
        } else if (id >= kIdChinaChipBase && id < kIdChinaChipBase + 100) {
            int idx = id - kIdChinaChipBase;
            if (idx >= 0 && idx < (int)dom_.chips.size()) {
                chip_ = idx;
                cur_ = -1;
                applyChinaFilter();
                ensureChipVisible(chip_, dom_.chips, chipScroll_);
            }
        } else if (id >= kIdChinaRowBase && id < kIdChinaRowBase + 200) {
            int idx = id - kIdChinaRowBase;
            if (idx >= 0 && idx < (int)rows_.size()) {
                cur_ = idx;
                startPlayFromList(rows_, idx);
            }
        }
    } else if (page_ == P_Global) {
        if (id == kIdGlobalSearch) {
            gCur_ = -2;
            beginEdit(E_GlobalSearch, gQuery_);
        } else if (id == kIdGlobalRandom) {
            gCur_ = -3;
            triggerRandom();
        } else if (id >= kIdGlobalChipBase && id < kIdGlobalChipBase + 100) {
            int idx = id - kIdGlobalChipBase;
            if (idx >= 0 && idx < (int)core::genreChips().size()) {
                gChip_ = idx;
                gCur_ = -1;
                triggerGlobalSearch();
            }
        } else if (id >= kIdGlobalRowBase && id < kIdGlobalRowBase + 200) {
            int idx = id - kIdGlobalRowBase;
            if (idx >= 0 && idx < (int)gRows_.size()) {
                gCur_ = idx;
                startPlayFromList(gRows_, idx);
            }
        }
    } else if (page_ == P_Fav) {
        if (id == kIdFavAdd) {
            favCur_ = -2;
            overlay_ = O_Add;
            editBuf_.clear();
            beginEdit(E_AddCustom, "");
        } else if (id >= kIdFavChipBase && id < kIdFavChipBase + 10) {
            favChip_ = id - kIdFavChipBase;
            favCur_ = -1;
            favScroll_ = 0;
            rebuildFavRows();
        } else if (id >= kIdFavRowBase && id < kIdFavRowBase + 200) {
            int idx = id - kIdFavRowBase;
            if (idx >= 0 && idx < (int)favRows_.size()) {
                favCur_ = idx;
                startPlayFromList(favRows_, idx);
            }
        }
    } else if (page_ == P_Setting) {
        if (id >= kIdSetRowBase && id < kIdSetRowBase + kSettingCount) {
            int idx = id - kIdSetRowBase;
            setCur_ = idx;
            activateSetting(idx, 1);
        }
    }
    // 播放条
    if (id == kIdPrev) { playNext(-1); return; }
    if (id == kIdNext) { playNext(1); return; }
    if (id == kIdPlay) { if (hasNowPlaying_) player_.togglePause(); return; }
    if (id == kIdFav) { if (hasNowPlaying_) toggleFavoriteCurrent(); return; }
    if (id == kIdHero || id == kIdTitle) { openHero(); return; }
    // 弹层按钮
    if (id == kIdQuitYes) { quitRequested_ = true; return; }
    if (id == 502 || id == 503 || id == 504) { closeOverlay(); return; }
    if (id == 505) { if (overlay_ == O_Hero) overlay_ = O_None; return; }
    if (id == kIdAddInput) {
        overlay_ = O_Add;
        beginEdit(E_AddCustom, editBuf_);
        return;
    }
    if (id == kIdAddConfirm) {
        overlay_ = O_Add;
        if (editBuf_.empty()) beginEdit(E_AddCustom, "");
        else { editTarget_ = E_AddCustom; editing_ = true; endEdit(true); }
        return;
    }
}

void App::frameLogic() {
    player_.tick();
    player_.updateSpectrum();

    auto st = player_.status();
    if (st == player::Status::Playing) autoRetryCount_ = 0;
    if (st != lastPlayerStatus_) {
        if (st == player::Status::Error) {
            if (hasNowPlaying_ && autoRetryCount_ < 2 && !resolving_) {
                autoRetryCount_++;
                showToast("播放失败，正在刷新线路重试 (" + std::to_string(autoRetryCount_) + "/2)…");
                playStationAsync(nowPlaying_);
            } else {
                showToast(player_.statusText());
            }
        }
        lastPlayerStatus_ = st;
    }
    if (sleepActive_) {
        int64_t now = util::nowMs();
        int64_t remain = (int64_t)sleepDeadline_ - now;
        if (remain <= 0) {
            sleepActive_ = false;
            sleepDeadline_ = 0;
            sleepMinutes_ = 0;
            auto ps = player_.status();
            if (ps == player::Status::Playing || ps == player::Status::Buffering) player_.togglePause();
            player_.setVolume(state_.volume);
            showToast("睡眠定时结束，已暂停播放");
        } else if (remain <= 10000) {
            int v = (int)((long long)sleepBaseVolume_ * remain / 10000);
            player_.setVolume(v);
        }
    }
}

void App::run() {
    while (!quitRequested_ && alive_.load() && appletMainLoop()) {
        SDL_Event e;
        while (SDL_PollEvent(&e)) handleEvent(e);
        runTasks();
        frameLogic();
        render();
        SDL_Delay(4);
    }
}

// ---------------------------------------------------------------------------
// 渲染辅助
// ---------------------------------------------------------------------------
int App::emblemWidth(const std::string& emblem) {
    return cv_.textWidth(F_Small, emblem) + 18;
}

void App::drawEmblem(int x, int y, const std::string& emblem, bool accent) {
    const Theme& th = theme();
    int w = emblemWidth(emblem);
    cv_.rounded(x, y, w, 24, 12, accent ? th.accent : th.chipBg);
    cv_.textCenter(x + w / 2, y + 2, F_Small, emblem, accent ? th.accentOn : th.chipInk);
}

void App::drawHeart(int cx, int cy, bool filled, Color c) {
    // 两个圆 + 下方倒三角组成的爱心
    cv_.circle(cx - 5, cy - 3, 6, c);
    cv_.circle(cx + 5, cy - 3, 6, c);
    int lines = 9;
    for (int i = 0; i < lines; i++) {
        int half = 10 - i;
        if (half < 0) break;
        cv_.rect(cx - half, cy + 1 + i, half * 2, 1, c);
    }
    if (filled) return;
    // 空心：用背景色挖出内部（简化为在中心画背景色心形）
    Color bg = theme().navBg;
    cv_.circle(cx - 5, cy - 3, 3, bg);
    cv_.circle(cx + 5, cy - 3, 3, bg);
    for (int i = 0; i < 6; i++) {
        int half = 6 - i;
        if (half <= 0) break;
        cv_.rect(cx - half, cy + 1 + i, half * 2, 1, bg);
    }
}

void App::drawPlayIcon(int cx, int cy, bool playing) {
    const Theme& th = theme();
    if (playing) {
        cv_.rounded(cx - 9, cy - 12, 7, 24, 3, th.primaryInk);
        cv_.rounded(cx + 2, cy - 12, 7, 24, 3, th.primaryInk);
    } else {
        for (int i = 0; i < 14; i++) {
            int half = 13 - i;
            if (half <= 0) break;
            cv_.rect(cx - 7 + i, cy - half, 1, half * 2 + 1, th.primaryInk);
        }
    }
}

void App::drawPrevNext(int cx, int cy, bool next) {
    const Theme& th = theme();
    Color c = th.ink;
    for (int i = 0; i < 11; i++) {
        int half = 11 - i;
        if (half <= 0) break;
        if (next) {
            cv_.rect(cx - 8 + i, cy - half, 1, half * 2 + 1, c);
        } else {
            cv_.rect(cx + 2 - i, cy - half, 1, half * 2 + 1, c);
        }
    }
    if (next) cv_.rect(cx + 6, cy - 10, 3, 21, c);
    else cv_.rect(cx - 9, cy - 10, 3, 21, c);
}

void App::drawVolumeSlider(int x, int y, int w, int vol) {
    const Theme& th = theme();
    cv_.rounded(x, y, w, 8, 4, th.chipBg);
    int fillW = (int)(w * vol / 100.0f);
    if (fillW < 8 && vol > 0) fillW = 8;
    if (fillW > 0) cv_.rounded(x, y, fillW, 8, 4, th.accent);
    cv_.circle(x + fillW, y + 4, 8, th.ink);
}

void App::drawSpectrum(int x, int y, int w, int h, int bars, bool mirrored) {
    const Theme& th = theme();
    const float* b = player_.bands();
    if (bars <= 0) return;
    int gap = 8;
    int bw = (w - gap * (bars - 1)) / bars;
    if (bw < 2) { bw = 2; gap = 2; }
    int totalW = bars * bw + (bars - 1) * gap;
    int sx = x + (w - totalW) / 2;
    for (int i = 0; i < bars; i++) {
        float t = bars > 1 ? (float)i / (bars - 1) : 0.5f;
        // 从 16 段频谱插值
        float fi = t * (player::kSpectrumBands - 1);
        int i0 = (int)fi;
        int i1 = std::min(i0 + 1, player::kSpectrumBands - 1);
        float v = b[i0] + (b[i1] - b[i0]) * (fi - i0);
        if (v < 0) v = 0;
        if (v > 1) v = 1;
        Color c = mix(th.spectrumA, th.spectrumB, t);
        int bh = (int)(v * (mirrored ? h / 2 : h));
        if (bh < 3) bh = 3;
        int bx = sx + i * (bw + gap);
        if (mirrored) {
            cv_.rounded(bx, y + h / 2 - bh, bw, bh * 2, bw / 2, c);
        } else {
            cv_.rounded(bx, y + h - bh, bw, bh, bw / 2, c);
        }
    }
}

int App::drawChip(int x, int y, const std::string& label, bool selected, int id) {
    const Theme& th = theme();
    int w = chipWidth(label);
    int h = 36;
    if (x + w > -10 && x < kW + 10) {
        if (selected) cv_.rounded(x, y, w, h, h / 2, th.chipOnBg);
        else cv_.rounded(x, y, w, h, h / 2, th.chipBg);
        if (!selected && th.hard) {
            // 潮纸风：淡描边（用细线近似）
        }
        cv_.textCenter(x + w / 2, y + 7, F_Small, label, selected ? th.chipOnInk : th.chipInk);
        if (id >= 0) hit(x, y, w, h, id);
    }
    return w;
}

int App::chipWidth(const std::string& label) {
    return cv_.textWidth(F_Small, label) + 32;
}

void App::ensureRowVisible(int row, int listTop, int listH, int rowH, int& scroll, size_t count) {
    (void)count;
    int y = row * rowH - scroll;
    if (y < 0) scroll = row * rowH;
    else if (y + rowH > listH) scroll = (row + 1) * rowH - listH;
    if (scroll < 0) scroll = 0;
}

void App::ensureChipVisible(int idx, const std::vector<std::string>& labels, int& scroll) {
    if (idx < 0 || idx >= (int)labels.size()) return;
    int x = 24;
    for (int i = 0; i < idx; i++) x += chipWidth(labels[(size_t)i]) + 8;
    int w = chipWidth(labels[(size_t)idx]);
    int left = x - scroll;
    int right = left + w;
    if (left < 24) scroll = x - 24;
    if (right > kW - 24) scroll = x + w - (kW - 24);
    if (scroll < 0) scroll = 0;
}

} // namespace ui

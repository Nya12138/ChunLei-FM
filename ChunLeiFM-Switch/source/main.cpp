#include <switch.h>
#include <SDL.h>

#include <cstdio>
#include <cstring>

#include "core/http.h"
#include "core/util.h"
#include "ui/app.h"

namespace {

void openFirstController() {
    int n = SDL_NumJoysticks();
    for (int i = 0; i < n; i++) {
        if (SDL_IsGameController(i)) {
            SDL_GameControllerOpen(i);
            break;
        }
    }
}

} // namespace

int main(int argc, char** argv) {
    (void)argc;
    (void)argv;

    // libnx 系统服务
    Result rc = socketInitializeDefault();
    if (R_FAILED(rc)) {
        // 没有网络仍可进入界面（国内目录会提示失败）
    }
    nifmInitialize(NifmServiceType_User);
    timeInitialize();

    // 挂载内置 romfs（字体等资源）
    romfsInit();

    // 存档目录（SD 卡：sdmc:/switch/ChunLeiFM/）
    util::ensureDir("sdmc:/switch/ChunLeiFM");
    util::ensureDir("sdmc:/switch/ChunLeiFM/cache");

    http::globalInit();

    SDL_SetHint(SDL_HINT_JOYSTICK_ALLOW_BACKGROUND_EVENTS, "1");
    if (SDL_Init(SDL_INIT_VIDEO | SDL_INIT_AUDIO | SDL_INIT_GAMECONTROLLER) != 0) {
        // 初始化失败直接退出（hbmenu 会显示错误日志）
        return 1;
    }

    SDL_Window* win = SDL_CreateWindow("春雷收音机", SDL_WINDOWPOS_CENTERED, SDL_WINDOWPOS_CENTERED, 1280, 720,
                                       SDL_WINDOW_FULLSCREEN);
    if (!win) win = SDL_CreateWindow("春雷收音机", SDL_WINDOWPOS_CENTERED, SDL_WINDOWPOS_CENTERED, 1280, 720, 0);
    if (!win) {
        SDL_Quit();
        return 1;
    }

    SDL_Renderer* ren = SDL_CreateRenderer(win, -1, SDL_RENDERER_ACCELERATED | SDL_RENDERER_PRESENTVSYNC);
    if (!ren) ren = SDL_CreateRenderer(win, -1, 0);
    if (!ren) {
        SDL_DestroyWindow(win);
        SDL_Quit();
        return 1;
    }
    SDL_RenderSetLogicalSize(ren, 1280, 720);

    openFirstController();

    ui::App app;
    if (app.init(win, ren)) {
        app.run();
    }
    app.shutdown();

    SDL_DestroyRenderer(ren);
    SDL_DestroyWindow(win);
    SDL_Quit();

    romfsExit();
    timeExit();
    nifmExit();
    socketExit();
    return 0;
}

# 春雷收音机 · Switch 版（Nintendo Switch 自制程序 NRO）

把手机端《春雷收音机》（Android 原生 Kotlin 版，见上级目录 `app/`）移植到 **Nintendo Switch 自制环境（Atmosphere / hbmenu / 模拟器）** 的独立版本：
**libnx + SDL2 + SDL_ttf + libcurl + mpg123 + FFmpeg(libavformat/libavcodec/swresample)** 的原生 C++17 程序，产物是标准的自制程序安装包 **`chunleifm.nro`**。

- 当前版本：**v1.0.0**（2026-12-30，对应 Android 版 v1.29.0 的国内三源 / 全球两源数据源基线）
- 产物：`dist/ChunLeiFM-radio-switch-1.0.0.nro`（约 30 MB，内置 Noto Sans SC 字体与全部静态库）
- 同目录 `更新日志.md` 记录完整变更与验证结果

> **安装方式（"像游戏一样可以安装"）**
>
> 1. 把 `chunleifm.nro` 放到 SD 卡：`sdmc:/switch/ChunLeiFM/chunleifm.nro`（放在 `/switch/` 下任意子目录都可以，hbmenu 会递归扫描 `.nro`）。
> 2. Switch 进入自制系统（Atmosphere 等）→ 进入 **相册（Album）** 打开 **Homebrew Menu（hbmenu）** → 选中「春雷收音机」按 A 启动。
> 3. 模拟器（Ryujinx 等）可直接把 `chunleifm.nro` 当游戏加载运行。
>
> 说明：NRO 是 Switch 自制程序的**通用安装包格式**（和游戏一样是可安装/可运行的成品，不需要自己编译）。**它不会在主屏出现游戏图标**——主屏图标需要「NSP Forwarder（转发器）」，那需要你自己的主机 `prod.keys` 与签名补丁（sigpatches），属于主机个性化操作，本仓库不提供也不分发这类文件。如需主屏图标，请自行用社区 forwarder 工具把你的 NRO 包一层（并用 GPL-3.0 保留本仓库源码声明）。
>
> 存档/缓存写在 SD 卡：`sdmc:/switch/ChunLeiFM/state.json`（收藏 / 历史 / 自定义电台 / 主题 / 音量）与 `sdmc:/switch/ChunLeiFM/cache/`（国内目录 24h 缓存）。

---

## 操作说明

支持 **手柄（Joy-Con / Pro 手柄）与掌机触屏**，两种方式都能完成全部操作：

| 按键 / 手势 | 作用 |
| --- | --- |
| 方向键 上/下 | 在 电台列表 / 搜索框 / 芯片栏 / 设置项 之间移动 |
| 方向键 左/右 | 切换芯片筛选（国内省份、全球分类、收藏/历史）；调节设置项（主题、音量、睡眠）；列表内快翻 5 行 |
| **A** | 播放选中电台 / 确认 / 打开系统键盘输入 |
| **B** | 返回 / 关闭弹层（播放页、说明、退出确认、添加电台） |
| **X** | 播放 / 暂停（全局生效） |
| **Y** | 收藏 / 取消收藏当前播放的电台 |
| **L / R 肩键** | 上一台 / 下一台（在当前点播的列表内循环） |
| **ZL / ZR** | 音量 − / +（每次 5%，0~100） |
| **MINUS (−)** | 打开 / 关闭 **全屏播放页**（大字号台名 + 实时频谱 + 线路/时长/音量信息） |
| **PLUS (+)** | 退出到 HOME 菜单（hbmenu）；有弹层时先关闭弹层 |
| 按下左/右摇杆 | 切换页面：国内 / 全球 / 收藏 / 设置 |
| 触屏 | 点按标签页、芯片、电台行、播放条按钮；拖动音量滑块 / 电台列表；点搜索框调起键盘；全屏播放页点一下即返回 |

**页面结构**

- **国内**：搜索框（按 A 调起 Switch 系统键盘输入中文/拼音，支持 名称 / 省份 / 分类 模糊搜索）→ 芯片栏（全部 / 云听各省含「央广」/ 喜马拉雅 / 其他）→ 电台列表（名称 + 省份·分类 + 来源徽标：云听 / 喜马拉雅 / 直连；正在播放的台有圆点标记）。
- **全球**：搜索框（英文台名 / 国家）→「随机调台」按钮 → 11 个分类芯片（全部/新闻/音乐/流行/摇滚/爵士/古典/怀旧/体育/谈话/文化）→ 结果列表；顶部提示条会明确显示当前是「主源 RoamDial · N 台」还是「已切备用源 Radio Browser」。
- **收藏**：芯片「收藏 / 历史（最近 20 条）」+ 右上「＋ 添加自定义电台」（输入 `名称, 链接` 或直接粘贴链接）→ 列表（可播放目录台、全球台、自定义链接）。
- **设置**：外观主题（4 套）、音量、睡眠定时（关/15/30/60/90 分钟，最后 10 秒渐隐后自动暂停）、国内电台目录（显示台数，按 A 强制重新抓取）、添加自定义电台、操作说明、关于作者（Nya · QQ 2512246855）、版本、退出应用。

**底部播放条**（任何页面常驻）：台名 + 来源徽标 + 状态文字（正在连接(i/n) / 正在缓冲 / 正在播放 / 已暂停 / 播放失败原因）；第二行是 ICY 实时曲目（`♪ 曲名`）或提示；右侧显示已播时长与睡眠倒计时；控制行是 上一台 / 播放暂停 / 下一台 / 收藏 / 音量滑块 / 播放页入口。

---

## v1.0.0 功能清单

### 1. 国内电台（三源在线目录，联网获取 + 24h 磁盘缓存）
- **云听官方签名网关**（`ytmsout.radio.cn`）：`/web/appProvince/list/all` + 32 省 × `/web/appBroadcast/list?provinceCode=..&categoryId=0`（MD5 签名、`equipmentId/platformCode/timestamp/sign` 请求头），按 `contentId` 去重；线程池 4 路并发抓取，界面显示进度。
- **radio.m3u**（fanmingming/live `worker/radio.m3u`，3 个镜像顺序回退）：解析 `#EXTINF tvg-name / group-title` 与 URL 中的 `id=`，补充云听目录里没有的台；其取流仍按 `id` 走云听实时接口。
- **喜马拉雅直播**（`m.ximalaya.com/radio-first-page-app` homePage + 各分类分页 search，3 路并发）：只补前两源没有的同名台；目录里的推荐位也并入。
- **合并规则**：云听为主（1228+ 台实测 1234 台）、m3u 去重补充、喜马拉雅同名去重后补充（实测约 246 台，合计 **约 1480 台**）；芯片由云听省份顺序 + 央广 / 喜马拉雅 / 其他组成。
- **在线更新**：目录缓存 `cache/domestic.json` 24 小时有效；过期自动重抓，失败回退旧缓存；设置页可手动「更新国内电台目录」。
- **实时取流（不缓存长期地址）**：
  - 云听（`yt-` 台）：`POST https://ytapi.radio.cn/ytsrv/srv/interactive/program/list`（`equipmentsource: WEB`），按 `broadcastPlayUrlHighMp3 → playUrlHigh → broadcastPlayUrlHigh → broadcastPlayUrl → broadcastPlayUrlMp3` 顺序收集候选（实际均为 HLS 清单地址，带时效 token）。
  - 喜马拉雅（`xm-` 台）：`GET https://live.ximalaya.com/live-web/v1/radio?radioId=`（iPhone UA + Referer），取 `playUrl` 的 `aac64 / aac24 / ts64 / ts24`。
  - 直连 / 自定义台：直接使用保存的链接。

### 2. 全球电台（主源 RoamDial · 备用源 Radio Browser）
- 搜索：`https://roamdial.com/api/public/stations?limit=25&q=&genre=`；主源失败或无结果时自动切换 **Radio Browser 多镜像**（de1/de2/fi1/all `.api.radio-browser.info` 的 `/json/stations/search`，`hidebroken/order=clickcount/reverse`），**绝不自动混排**，界面提示条写明来源。
- 随机调台：`/api/public/random?genre=`，失败切 Radio Browser `order=random`。
- 线路解析：RoamDial 走 `/api/stations/{id}` 的 `streams[]`（按 `ok → https → 非 HLS → 码率 → 编码` 排序），Radio Browser 用 `url_resolved`；最多 16 条候选。
- 结果可收藏（写入收藏 / 历史，之后从任意页面重播；RoamDial 台重播时重新解析线路）。

### 3. 播放引擎（独立解码线程 + 3 秒抖动缓冲 + 候选线路自动切换）
- **格式识别**（按 URL / Content-Type / 首包嗅探，支持无扩展名与 `#EXTM3U` 首包）：
  - **HLS（m3u8）**：支持 master 播放列表（选最低带宽变体）与媒体播放列表（`#EXT-X-MEDIA-SEQUENCE` / `TARGETDURATION` / `ENDLIST` 滑窗刷新）；分片按容器自动解复用：MPEG-TS（云听 10s 分片）、裸 ADTS（喜马拉雅 `.aac` 7s 分片）、fMP4 / 其它 FFmpeg 可识别格式，统一经 FFmpeg → `swresample` 输出 48kHz 立体声 S16。
  - **MP3 直播流**：`mpg123`（`FORCE_RATE=48000`，流式 feed）；请求 `Icy-MetaData: 1`，自研 ICY 元数据剥离器解析 `StreamTitle` 作为实时曲目。
  - **AAC(ADTS) 直连直播流**：自解析 ADTS 帧 + FFmpeg `aac` 解码器 + `swresample`，同样支持 ICY。
  - **M4A / MP4 直链**：整段下载（≤64MB）后内存解复用解码。
- **输出**：SDL2 音频设备（Switch 上为 audout）48kHz 立体声 S16；解码线程通过有界队列推送 PCM（队列满自动背压，实时流自然按实际播放速度拉取）；预缓冲 ≥700ms 后才放声，避免起播爆音/卡顿；音量在回调里做平滑增益（切音量无爆音）。
- **候选切换与重试**：单台最多 16 条候选；单条失败/结束自动换下一条；一轮全部失败 2 秒退避后重试，最多 3 轮；仍失败进入「播放失败」并在 2 次以内自动刷新线路（重新解析云听/喜马拉雅/全球 token 地址）重试。
- **切台**：取消旧解码线程（异步回收，不阻塞界面）、清队列、重新解析新台候选；`Player` 状态机： Connecting(i/n) → Buffering → Playing ⇄ Paused / Error。
- **实时频谱**：音频回调取最近 1024 个输出样本 → 1024 点基 2 FFT → 16 个对数频段（94Hz~18kHz）→ 全屏播放页 48 根镜像柱状频谱；暂停/空闲自动衰减。

### 4. 四套主题（令牌驱动，整界面换肤）
- **墨夜调频** `ink`：深色编辑风 · 珊瑚橙
- **柔光玻璃** `glass`：浅色渐变 · 毛玻璃
- **潮纸签名** `signal`：米色纸面 · 新粗野（黑描边卡片）
- **光环调频** `halo`：OLED 纯黑 · 霓虹（青→蓝→紫渐变光谱、青蓝主色调）
主题同时影响背景渐变与柔光、卡片、芯片、底部播放条、频谱配色、选中行、状态色；切换后立即生效并持久化。

### 5. 其它
- **睡眠定时**：关 / 15 / 30 / 60 / 90 分钟；最后 10 秒音量线性渐隐，到点自动暂停播放并恢复原音量、清除定时。
- **收藏 / 历史 / 自定义电台**：全部持久化到 `sdmc:/switch/ChunLeiFM/state.json`（播放时按 Y 收藏；历史保留 20 条；自定义链接支持 `名称, 链接` / `名称 链接` / 纯链接，自动容错全角标点与句末标点）。
- **操作说明弹层**（设置 → 操作说明）：按键表、数据源与已知限制。
- **内存中的 UI 文本缓存**：TTF 文本纹理按（字体+颜色+文本）缓存，超 800 条统一回收，降低每帧栅格化开销。

---

## 与 Android 版 v1.29.0 的差异（v1.0.0 未移植的功能）

以下 Android 版功能**暂未包含**在 Switch 首发版里，README 不回避，如实列出：

- 播单链接（喜马拉雅专辑 RSS / 蜻蜓频道页 / 播客 RSS / 蜻蜓 HMAC 签名地址）解析与顺序播放 —— 仅支持直播流与直链（M4A 整段解码）。
- 电台录制（WAV/M4A）、音效链（10 段 EQ / BassBoost / 环绕 / 混响 / BS.1770 LUFS 响度 / 调谐沙沙声 / 自定义过渡声）、真实频谱的延迟对齐（本版频谱直接取输出采样）。
- 云听 / 喜马拉雅台标图片与节目单（EPG）、列表当前节目提示。
- 一键体检 / 失效重配、音频线路多备用地址（仅候选列表）、批量多选管理、回收站 7 天清理、隐藏功能、预设 1–6、首页自定义分组芯片、车机模式、蓝牙 RFCOMM 同步、备份 JSON 导入/导出、定位本地省市台、应用内版本更新。
- 全球电台的全量离线目录（4 万台）与 GeoNames 国家/城市选择器（本版在线搜索 + 分类 + 随机）。
- 加密（`#EXT-X-KEY`）的 HLS 播放列表。

---

## 构建

环境：**devkitPro**（devkitA64 + libnx + switch portlibs）与这些库：`switch-sdl2`、`switch-sdl2_ttf`、`switch-freetype`、`switch-harfbuzz`、`switch-libpng`、`switch-curl`、`switch-mbedtls`、`switch-mpg123`、`switch-ffmpeg`（`libavformat/libavcodec/libavutil/libswresample`）、`switch-zlib`、`switch-bzip2`、`switch-libdav1d`。
官方 Docker 镜像 `devkitpro/devkita64:latest` 已自带全部依赖（本版即用它在容器内交叉编译）。

```bash
# 在装有 devkitPro 的环境里：
export DEVKITPRO=/opt/devkitpro
export PATH=$DEVKITPRO/devkitA64/bin:$DEVKITPRO/tools/bin:$PATH
make -j6            # 产物：chunleifm.nro + chunleifm.nacp

# Windows + Docker（Git Bash，注意 MSYS_NO_PATHCONV 防止路径被转换）：
MSYS_NO_PATHCONV=1 docker run --rm -v F:/WangLuoDianTai/ChunLeiFM-Switch:/work -w /work \
  devkitpro/devkita64:latest bash -lc \
  'export PATH=/opt/devkitpro/devkitA64/bin:/opt/devkitpro/tools/bin:$PATH; make -j6'
```

`Makefile` 要点：`TARGET=chunleifm`、`APP_TITLE=春雷收音机`、`APP_AUTHOR=Nya`、`APP_VERSION=1.0.0`、`ROMFS=romfs`（`romfs/font.otf` 经 `--romfsdir` 打进 NRO，运行时 `romfsInit()` 挂载后由 `TTF_OpenFont("romfs:/font.otf")` 读取）、`icon.jpg` 作为 NRO 图标。

### 源码目录

```
ChunLeiFM-Switch/
├─ Makefile
├─ icon.jpg                        # NRO 图标（256×256）
├─ romfs/
│  ├─ font.otf                     # Noto Sans SC Regular（SIL OFL 1.1，8.5MB）
│  └─ font_license.txt             # 字体许可说明
├─ source/
│  ├─ main.cpp                     # 入口：libnx 服务 / romfs / SDL 初始化 / 主循环
│  ├─ core/
│  │  ├─ common.h                  # 应用名 / 版本 / 作者 / 存档路径常量
│  │  ├─ util.h/.cpp               # 字符串、URL（编码/解码/相对解析/host/query）、MD5、UTF-8、文件原子读写
│  │  ├─ json.h/.cpp               # 自研 JSON DOM 解析/序列化（UTF-8 + \uXXXX 代理对 + 转义）
│  │  ├─ http.h/.cpp               # libcurl 同步请求 + curl_multi 流式拉流（带背压）+ ICY 元数据剥离/StreamTitle
│  │  ├─ stations.h                # Station 模型与来源枚举
│  │  ├─ domestic.h/.cpp           # 国内三源目录抓取/合并/24h 缓存、云听/喜马拉雅实时取流、候选线路、链接解析
│  │  ├─ globalapi.h/.cpp          # RoamDial 主源 + Radio Browser 备源搜索/随机/线路解析
│  │  └─ store.h/.cpp              # state.json：主题 / 音量 / 收藏 / 历史 / 自定义电台
│  ├─ player/
│  │  ├─ audio.h/.cpp              # SDL 音频输出、有界 PCM 队列、音量平滑、频谱采样、1024 点 FFT + 16 频段
│  │  ├─ decoders.h/.cpp           # HLS / MP3(mpg123) / AAC ADTS / M4A 解码与 FFmpeg 内存解复用
│  │  ├─ player.h/.cpp             # 播放状态机、候选切换、退避重试、ICY 标题、频谱平滑
│  └─ ui/
│     ├─ theme.h/.cpp              # 四套主题令牌（源自 Android 版 Theme.kt）
│     ├─ render.h/.cpp             # Canvas：预烘焙渐变背景、圆角/描边/渐变、TTF 文本（截断/换行/缓存）、裁剪区
│     ├─ app.h                     # App 页面/状态/任务队列/输入/渲染声明
│     ├─ app.cpp                   # 事件（手柄/键盘/触屏/文本输入）、页面导航、任务调度、数据动作
│     └─ app_render.cpp            # 各页面与弹层渲染（顶栏/国内/全球/收藏/设置/播放条/播放页/说明/退出/添加/Toast）
├─ tools/
│  ├─ host_test.cpp                # 主机端纯逻辑自测（JSON/URL/MD5/ICY/链接解析）
│  ├─ host_net_test.cpp            # 主机端联网自测（真实抓目录/取流/搜索/随机）
│  └─ md5_host.h                   # 主机自测用 MD5（与 mbedTLS 等价）
├─ dist/ChunLeiFM-radio-switch-1.0.0.nro   # 构建产物（本地放置）
├─ README.md                       # 本文件
└─ 更新日志.md
```

---

## 主机端自测（不需要 Switch 硬件）

`source/core` 的两个测试程序可在任意 Linux 主机 / devkitPro 镜像内用宿主编译器直接跑（不依赖 SDL / libnx）：

```bash
# 1) 纯逻辑自测：JSON 解析/转义/代理对、URL 工具、MD5 RFC1321 向量、ICY 拆分、parseLinkLine
g++ -std=c++17 -I source -I tools -I /opt/devkitpro/portlibs/switch/include \
  tools/host_test.cpp source/core/json.cpp source/core/util.cpp source/core/http.cpp source/core/domestic.cpp \
  -o /tmp/host_test -L/usr/lib/x86_64-linux-gnu -l:libcurl-gnutls.so.4 && /tmp/host_test

# 2) 真实接口联网自测（容器需能出网）：国内目录抓取 + 云听/喜马拉雅取流 + 全球搜索/随机
g++ -std=c++17 -O1 -I source -I tools -I /opt/devkitpro/portlibs/switch/include \
  tools/host_net_test.cpp source/core/json.cpp source/core/util.cpp source/core/http.cpp \
  source/core/domestic.cpp source/core/globalapi.cpp \
  -o /tmp/host_net -L/usr/lib/x86_64-linux-gnu -l:libcurl-gnutls.so.4 -lpthread && /tmp/host_net
```

本轮实测结果见 `更新日志.md`（`host_test` 60/60 通过；`host_net` 真实抓取 1234 云听 + 246 喜马拉雅 = 1480 台，云听/喜马拉雅取流各 4 条，全球搜索/随机成功）。

---

## 已知限制（v1.0.0 · 如实说明）

1. **⚠️ 尚未在真实 Switch 主机或模拟器上运行验证**：本轮没有 Switch 硬件与可运行 NRO 的模拟器环境；已完成的是 ①devkitA64 交叉编译干净通过（`-Wall` 无警告，NRO 31.6 MB 产出成功）②主机端纯逻辑自测 60/60 通过 ③主机端真实接口联网自测 PASS（目录/签名/取流/搜索/随机）④声部与界面的代码级自查。**音频解码（HLS/MP3/AAC/M4A 实际发声）、字体渲染与触屏/系统键盘输入需要在真机上首次验证**，遇到问题请带上 hbmenu 报错/现象反馈。
2. **字体**：内置 Noto Sans SC Regular（8.5MB，SIL OFL 1.1，见 `romfs/font_license.txt`），对 NRO 体积与内存占用有贡献；未做按需子集化（电台名是运行期动态中文，需要完整字库）。
3. **网络**：HTTPS 证书校验已关闭（`CURLOPT_SSL_VERIFYPEER/HOST=0`），以兼容自制环境下系统时钟不准的情况；所有电台均为公开流直连，不转码不代理。Switch 系统时间不准会导致云听目录缓存 24h 判定异常而反复抓取（不影响播放），联网后系统时间正常即可。
4. **直播特性**：HLS 分片时长（云听 10s / 喜马拉雅 7s）决定了首次出声需等当前分片下载+解码完成（通常 1~3 秒，弱网更久）；切台/换候选时可能在播放条看到「正在连接 / 正在缓冲」。
5. **全球电台**：RoamDial 搜索是前缀匹配且单次最多 25 条（与 Android 版一致），英文台名搜索效果最好；分类芯片同时传给 RoamDial `genre` 与 Radio Browser `tag`。
6. **收藏的全球台**：保存的是当前解析结果（`kind` + `playId` + 直链兜底），RoamDial 台重播时会重新请求 streams；若对方下线该台则提示「暂无可用线路」。
7. **未移植功能**见上一节列表；本版不支持播单台与加密 HLS，也不做录音与音效处理（只做音量与频谱）。
8. **NRO 主屏图标**：NRO 只在 hbmenu 中出现；主屏图标需自行用 forwarder NSP 封装（需自机 keys 与 sigpatch，不在本仓库分发）。

---

## 数据来源与开源协议

- 国内电台：云听官方签名网关（`ytmsout.radio.cn` / `ytapi.radio.cn`）、fanmingming/live `worker/radio.m3u`（经 gh-proxy 镜像）、喜马拉雅直播（`m.ximalaya.com` / `live.ximalaya.com`）。
- 全球电台：主源 RoamDial（`roamdial.com`，其目录源自 Radio Browser 快照并自做探测），备用源 Radio Browser（`radio-browser.info` 多镜像）。
- 字体：Noto Sans SC（Google / Adobe，SIL Open Font License 1.1）。
- 本工程继承仓库协议：**GNU GPL-3.0**（见上级目录 `LICENSE`）+ **NO CLAUDE 附加声明**（`LICENSE-MITNC`）。分发衍生程序时须保留原版权声明与许可声明，并以 GPL-3.0 开源对应源码。
- 版权所有人：Nya（Copyright © 2026 Nya · QQ 2512246855）。

# 春雷收音机 · 网络电台（原生 Kotlin / Android）

一个现代、干净、可换肤的 Android 网络收音机 App：国内电台在线聚合三源目录——云听官方签名网关 **1228 台**、radio.m3u **699 台**、喜马拉雅 **516 台**（运行时联网获取、不内置台表），接入 RoamDial / Radio Browser / GeoNames 覆盖全球 **4 万+** 电台、200+ 国家/地区；支持云听/喜马拉雅官方台标与节目单、按定位筛选本地台、全球搜索与随机调台、收藏与预设、自定义 m3u8 链接、M3U 批量导入、一键体检与失效电台重新配置、低带宽抗缓冲选源、后台播放与四套主题常驻通知控制台。

## 下载

- **最新版本**：[v1.22.2 · 春雷收音机](https://github.com/Nya12138/ChunLei-FM/releases/latest)
- **直链 APK**：[ChunLei-radio-1.22.2.apk](https://github.com/Nya12138/ChunLei-FM/releases/download/v1.22.2/ChunLei-radio-1.22.2.apk)（约 2.9 MB · minSdk 24 / Android 7.0+）
- 历史版本与版本说明见 [Releases](https://github.com/Nya12138/ChunLei-FM/releases)，完整变更记录见 [更新日志.md](更新日志.md)

- **国内在线目录**：云听签名网关（32 省并发抓取去重 1228 台，含地市台）+ radio.m3u 699 台首屏保底 + 喜马拉雅直播 516 台；三源 24h 磁盘缓存，过期自动重拉，失败回退缓存不影响收藏台；云听/喜马拉雅台标与节目单随取随显
- **四套可切换主题**：墨夜调频 / 柔光玻璃 / 潮纸签名 / 光环调频（界面上的一切——Hero 播放器、列表、导航、弹层、芯片、按钮——都随主题变化）
- **应用图标随主题切换**：四个 `activity-alias` 各配一套自适应图标与圆形图标，切换主题时热切换桌面图标
- **四套通知中心常驻播放控制台**：每个主题一套紧凑双行 RemoteViews 布局与配色（波段/状态/地区 + 大频率/台名 + 上一个/播放暂停/下一个）；无频点台自动隐藏数字并放大台名
- **播放队列跟随点播来源**：像音乐软件一样——在哪个页面/列表点的电台（首页芯片列表、中国页筛选、收藏、自定义、车机对应页、全球列表），上一台/下一台就在哪个列表内循环；切换页面不会改变队列，队列随本地状态持久化（重启续播后仍按原列表切换；隐藏/回收站台自动跳过；超 4000 条巨列表取以点播台为中心的环形窗口）
- **低带宽抗缓冲**：测速时同时估计源码率（MP3/AAC 帧头、HLS 优先 AVERAGE-BANDWIDTH/分片大小÷时长），按「实测吞吐 ÷ 源码率 ≥ 1.5 倍余量」选源；带宽不足时自动选余量最高的低码率源，余量充足时优先高码率音质；交互/点播测速共享并发上限 4、后台全量同步/自动修复限 2 防探测互抢带宽；播放流出错允许失败次数统一降到 1（首次 0ms 重试 1 次，再失败尽快切下一候选源）
- **真实音频频谱**：解码 PCM 旁路采样 → FFT 16 频段 → 首页波形 / 均衡条 / 卡片频谱随声音实时跳动（非模拟）
- **车机模式（横屏大屏）**：屏幕宽 ≥ 600dp 且横屏自动进入；四套主题、六个页面，结构对齐手机端（首页=播放页，底栏整条播放控制，音量按钮弹滑条）
- **蓝牙同步**：管理 → 蓝牙同步，两台设备通过蓝牙 RFCOMM 直传备份 JSON（收藏 / 隐藏 / 自定义电台 / 主题 / 预设 / 线路等全部设置）
- **频率可信且可自设**：只展示数据源真实标注的 FM/AM 频点（无频点不显示任何数字）；用户可为任意电台手动设置/清除频点
- **全球电台**：接入 RoamDial（Radio Browser 快照 + 真实探测 + ICY 曲目）、Radio Browser 多镜像与 GeoNames 离线地理库 —— 4 万+ 可播电台、200+ 国家/地区，支持搜索 / 分类 / 国家筛选 / 随机调台 / 一键加入频道簿
- 语言：100% Kotlin；UI：Jetpack Compose；播放：AndroidX Media3（ExoPlayer + HLS + MediaSessionService）
- **作者**：Nya · QQ 2512246855（内嵌于 App「管理 → 关于作者」卡片，可一键复制 QQ）
- **仓库**：<https://github.com/Nya12138/ChunLei-FM> · MIT License
- minSdk 24 / targetSdk 35 / versionName 1.22.2（版本以 `app/build.gradle.kts` 为准）

---

## 界面截图（真机实拍 · vivo V2419A · 墨夜调频主题）

| 首页 · 本地电台与 Hero 播放器 | 全部电台 · 央广 / 省份 / 分类筛选 |
| --- | --- |
| <img src="screenshots/01-home.jpg" width="280" alt="首页：本地电台、FM 97.4 北京音乐广播、快捷芯片与横向大卡片行"> | <img src="screenshots/02-all.jpg" width="280" alt="全部电台：央广列表、搜索、省份与分类芯片"> |

| 自定义电台 · 添加弹层 | 管理 · 体检 / 睡眠定时 / 备份恢复 |
| --- | --- |
| <img src="screenshots/03-custom.jpg" width="280" alt="自定义电台：添加自定义电台弹层（名称/流地址/备用地址/分类/地区/频率）"> | <img src="screenshots/04-manage.jpg" width="280" alt="管理页：电台体检测试、失效/隐藏/回收站、睡眠定时、备份与恢复"> |

> 其余三套主题（柔光玻璃 / 潮纸签名 / 光环调频）的渲染预览见 `previews/`。
>
> 车机模式四主题 × 六屏的设计稿与动效 GIF 见 `docs/carui/`（总览 `overview.png`，动效 `anim_ink.gif` / `anim_halo.gif`）。

---

## 一、四套主题（设置路径：底部「管理」→ 外观主题）

| 主题 | 气质 | 关键设计 |
| --- | --- | --- |
| 墨夜调频 `ink` | 深色编辑风 | 巨型频率数字（100sp 紧字距）、珊瑚橙波形、珊瑚渐变播放钮、深色圆角卡片 |
| 柔光玻璃 `glass` | 浅色渐变 · 毛玻璃 | 粉蓝渐变底 + 柔和光斑、白色半透明卡片与彩色投影、渐变圆钮、玻璃底栏 |
| 潮纸签名 `signal` | 米色纸面 · 新粗野 | 2dp 黑描边 + 硬阴影、电蓝 / 珊瑚 / 荧光黄块、方形播放钮、黑底滚动跑马条 |
| 光环调频 `halo` | OLED 纯黑 · 霓虹光环 | 360° 扫描渐变刻度环 + 弧端白点、中心频率与均衡条、霓虹渐变主按钮 |

切换主题时同时生效：
1. 界面（`AppTheme` 令牌驱动全部组件，状态栏图标明暗自动切换）
2. 桌面图标（`LauncherIcons.apply` 启用对应 `activity-alias`、停用其余三个；部分桌面需几秒刷新，个别 ROM 会重建快捷方式）
3. 通知控制台（正在播放时 `replaceMediaItem` 热更新元数据，通知立即换肤）
4. 选择持久化在本地（可随备份导出/导入）

---

## 二、功能清单

### 1. 内置全国电台 · 可自由删减隐藏 · 频点可自设
- 首页「本地电台」：按定位默认只展示 本市（市台）→ 本省省级（省台），不含央广；顶部快捷芯片保留「央广」可临时查看央广，另有 本市 / 本省 / 音乐 / 交通 / 新闻 筛选（央广也在「全部」页）。横向大卡片行展示**全部**本地电台（市台 + 省台，按列表原顺序，不截断、不排序、不置顶，点卡片即播放）；卡片行与页面滚动位置在切到其他标签页再切回时保持不变，**关闭 App 重开也会还原**（上次标签、快捷芯片、页面纵向与卡片行横向位置均持久化）。
- 「全部」页：搜索（名称 / 频率 / 城市 / 省份 / 分类）+ 省份芯片 + 城市芯片 + 12 个分类芯片 + 分页加载。
- 电台行右侧：`♥` 收藏、`⋯` 菜单（播放 / 收藏 / 存为预设 / 重新配置 / 复制地址 / 测试线路 / 标记失效 / 隐藏 / 删除）。
- **隐藏**：保留数据、不参与体检，可在「管理 → 已隐藏」恢复。
- **删除**：进「管理 → 已删除 · 回收站」，可恢复或彻底删除。
- 预设 1–6：在任意电台菜单里存入 / 清空。
- **频率规则**：只显示数据源里真实标注的频点（342 个台有 FM/AM 标注；不生成任何虚拟数字）。点 Hero 的大频率/台名、或电台菜单「设置频率」可手动设频（FM 87.5–108.5 / AM 500–1700，支持 `100.4`、`FM100.4`、`846`、`AM846` 写法），也可「清除频点」；内置台写入本地覆盖，与默认相同自动回到继承；修改立即同步到 Hero、卡片、列表与通知控制台。

### 1.5 国内电台 · 三源在线目录（云听官方签名网关 + radio.m3u + 喜马拉雅）

国内目录**全部运行时联网拉取，不在 APK 里内置台表**；24 小时磁盘缓存，过期自动重新获取；播放地址短缓存（≤10min）后实时重取，不缓存长期地址。

| 源 | 接口 | 台数（2026-12-22 实测） | 作用 |
| --- | --- | --- | --- |
| 云听官方签名网关 | `ytmsout.radio.cn`：`/web/appProvince/list/all`、`/web/appBroadcast/list`（MD5 签名，key 固定） | **1228** 台（32 省 × `categoryId=0`，去重） | 主力目录，含地市台；网关独有 644 台（m3u 未收录） |
| fanmingming/live radio.m3u | `worker/radio.m3u`（gh-proxy 镜像） | 699 台 | 先加载保证首屏；同名台优先保留其官方台名与 ID |
| 喜马拉雅直播 | `m.ximalaya.com/radio-first-page-app`（homePage / search）+ `live.ximalaya.com/live-web/v1/radio` | 516 台 | 仅补前两源没有的台，同名以云听为准 |

- **在线更新**：三源目录均为联网获取 + 24h 缓存；缓存失效或接口变更时自动降级到已缓存数据 / m3u，不影响已收藏台播放。
- **取流**：云听台（`yt-`）按 ID 走 `ytapi.radio.cn` 详情接口取 4 路 HLS/MP3；喜马拉雅台（`xm-`）走 `live-web/v1/radio` 取 aac64/aac24/ts；均为短缓存（≤10min）后实时重取，不缓存长期 token，测速选最快、失败切备用。
- **全量显示**：1228 台全部进入「中国/全部」页，列表分页加载（每批 240 条，滚动到底自动加载更多），最终可浏览全部台。
- **台标**：云听台用目录自带台标直链（预热缓存，零额外请求）+ 详情 `broadcastLiveImg` 兜底，覆盖全量台；喜马拉雅台用详情封面。云听/喜马拉雅台优先直取官方台标（通常一次请求），未命中才回退 fanmingming 图标库与 Radio Browser favicon（避免每个台先跑最多 40 次镜像探测导致图标慢且缺）。
- **节目单**：云听台按 `yt-{ID}` 直查当天节目（部分台官方无节目数据，弹层会提示）；喜马拉雅台显示正在播出的当前节目一条。
- **标签**：列表行对云听台显示蓝色「云听」、喜马拉雅台显示橙色「喜马拉雅」。
- **数据口径**：云听官方宣称「1500 余套」含多版本/回听，实际可直播去重台数以上表为准。

### 2. 全球电台 · RoamDial + Radio Browser + GeoNames（全部接入）
底部「全球」页：4 万+ 可播电台 · 200+ 国家/地区，支持关键词搜索、10 个分类芯片、国家/地区选择（中文 / English / ISO 码 / 首都均可搜）与「随手转地球 · 随机调台」。

**数据源优先级：主源 RoamDial，Radio Browser 仅作备用（不混排）**

| 顺序 | 数据源 | 什么时候用 | 在 App 中的作用 |
| --- | --- | --- | --- |
| ① 主源 | **RoamDial**（roamdial.com） | 默认、始终优先 | 搜索 / 分类 / 国家 / 随机调台 / 线路解析 / **ICY 实时曲目**。其目录基于 **Radio Browser** 快照，并自行做 HTTPS 过滤与线路探测（`health.probeLatencyMs`）；页面中英日三语署名与前端源码均写明「电台目录来自 Radio Browser · 地理数据来自 GeoNames」 |
| ② 备用源 | **Radio Browser**（radio-browser.info） | 仅当主源**无结果**或**连不上**（超时 / DNS / 5xx）时自动切换 | 社区电台库直连检索（`/json/stations/search`），多镜像自动切换（`fi1` 可达优先，其余失败自动换下一个）；也支持随机与手动补全 |
| ③ 地名 | **GeoNames** | 与检索无关，离线常驻 | `countryInfo.txt` + `cities15000.zip` → 离线 `world_geo.json`（252 个国家/地区、3,362 个城市，随 APK 分发）；把经纬度换算成国家/城市，供「我在哪里 / 听所在国」使用 |

- **绝不自动混排**：主源有结果就只显示主源结果；界面顶部用一条提示条标明当前是「主源 RoamDial · N 台」还是「已切备用源 Radio Browser」，切了备用源时用警示色。
- **需要更多结果时手动补全**：RoamDial 的关键词是**前缀匹配**（搜 `BBC` 只命中 `WBBC Chicago`，搜 `Radio 4` 才连中一批），所以主源结果偏少时提示条会出现「备用源补全」按钮 —— 点了才把备用源独有的台追加到末尾（主源结果永远排在前面、同「台名+国家」去重）。搜索 `BBC` 实测：主源 1 台 → 补全后 29 台（含 BBC World Service / Radio 4 / 6 Music 等）。

- **播放不转码、不代理**：播放前解析该台真实直连公开流（RoamDial `/api/stations/{id}` 的 `streams[]` 或 Radio Browser `url_resolved`），按 探测可用 → HTTPS → 非 HLS → 码率 → 编码 排序取最优、其余存为备用线路，交给现有 ExoPlayer（后台播放 / 四套主题 Hero / 通知控制台 / 真实频谱全部沿用）。
- **加入频道簿**：结果行「＋收藏」将全球台解析并写入「自定义」同时加入收藏，之后可改频率、体检、重新配置、导出备份；同流地址已存在时只补收藏不重复添加。
- **定位联动**：本地页定位成功后同步换算 GeoNames 国家/城市；海外 IP 时用 `ipwho.is` 经纬度 + GeoNames 最近城市识别所在国，顶部显示「我在：国家 · 城市」并可一键「听所在国」。
- **实时曲目**：播放 RoamDial 电台时每 20 秒刷新 ICY 曲目并显示在结果区顶部（Radio Browser 无 ICY 接口）。
- 全球电台的 `prov` 存 ISO 国家码，收藏 / 最近播放 / 通知里由国家名正常显示；国内电台走在线三源目录（见 1.5 节），逻辑与全球页互不干扰。
- **数据来源可复现**：`python tools/build_world_geo.py`（GeoNames，首次下载缓存到 `tools/.world_cache/`）。

### 3. 自定义 m3u8 等链接
- 「自定义」页：添加电台（名称、主地址、多条备用地址、分类、地区、城市、频率标注）；支持粘贴含 `#EXTINF` 的 M3U/M3U8 文本批量导入。
- 内置电台也可"重新配置"（名称 / 地址 / 备用地址 / 分类），作为本地覆盖，随时可"恢复内置默认配置"。
- 播放时最多准备 16 条候选（主地址 + 备用源），失败/缓冲超时（缓冲 >8s 或加载 14s 看门狗）自动换下一条；全部失败进入 2s~10s 退避重试循环，连续 3 轮全部候选仍失败（如该台上游未提供直播流）则停止重试并提示「该台暂无可用直播流」，不再一直显示“重试中…”；重新点播即重新开始。

### 4. 定位自动筛选本地省市级电台
- 首次启动静默 IP 定位并筛好本地电台；点击头部「定位」胶囊：系统定位（LocationManager，无 Google 依赖）→ 失败回退 3 个 IP 接口 → 再失败可手动选省。
- 离线匹配：31 省外包矩形（小面积优先）+ 省内最近城市（>170km 不判市）。

### 5. 一键体检 · 失效电台重新配置
- 「管理 → 电台体检」或首页「管理」：并发 6 路探测当前列表 + 已标记失效的台；进度条实时显示（体检并发独立，不与播放测速池共用；弱网时建议避免体检与全量同步同时进行）。
- 主线路失效但备用源可用 → 自动换源；全部不可用 → 自动隐藏并记入失效；之前失效的台复测可用 → 自动恢复。
- 「失效电台 · 重新配置」面板：逐台可改名称 / 主地址 / 备用地址，单独「重测」，「保存并启用」立即恢复显示；也可删除或忽略；支持「重新测试全部 / 自动换源 / 全部忽略」。

### 6. 实时频谱与首页卡片
- 通过 Media3 `AudioProcessor` 旁路读取解码后的 PCM（不改动声音），1024 点 FFT 计算 16 个对数频段，带自动增益与平滑下落；暂停/停止时自动淡出归零。
- Hero 实时波形、播放中的均衡条、首页「本地电台」横向大卡片的频谱条全部由真实声音驱动。

### 7. 车机模式（横屏大屏 UI）
- **自动进入**：`screenWidthDp >= 600` 且横屏（车机 / 平板大屏）时切换到车机界面；竖屏仍是手机界面（已移除竖屏锁定）。
- **四套主题全适配**：墨夜 / 柔光玻璃 / 潮纸 / 光环。不只是换色——圆角（20 / 26 / 14 / 20）、描边（半透明 / 白色高光 / 2px 纯黑）、投影（无 / 柔影 / 4px 硬偏移 / 光晕）、播放键形态（实色 / 三段渐变 / 蓝底硬投影 / 四色渐变）都按主题走。
- **对齐手机端**：频谱用手机端 `LiveWave` 同款（34 根、横向渐变、居中对称，不做平滑）；电台卡片直接用手机端 `StationCardsRow`；管理页直接用 `ManagePage`；全球页直接用 `GlobalPage`（保留虚拟化 + 骨架屏）。
- **自适配屏幕比例**：按 960×540 设计基准缩放密度，长屏 / 宽屏都铺满、无黑边。
- **首页 = 播放页**：左：台名 + 频谱（幅度为原设计的 2/3，居中）；右：本地电台方块卡片 + 「最近收听 / 收藏」可切换的方块卡片；底：整条播放控制（上一台 / 播放暂停 / 下一台、收藏、睡眠定时、音量按钮弹滑条、状态文字）。
- **其它五页**：中国（搜索 + 省份 + 分类 + 列表，虚拟化 + 底部骨架屏 + 滚到底自动加载）、全球（复用手机端）、收藏、自定义、管理（复用手机端）。
- **返回键**：车机内非首页时回首页。

### 8. 蓝牙同步（设备间直传）
- 路径：「管理 → 蓝牙同步」。
- 流程：接收方点「等待接收」（开 RFCOMM ServerSocket）→ 发送方在已配对设备里点「发送」→ 接收方自动 `importJson` 并提示。
- 协议：4 字节大端长度 + UTF-8 JSON；需要两台设备先在系统蓝牙里配对；权限 `BLUETOOTH_CONNECT`（Android 12+）。
- 传输内容：与「导出备份」一致（收藏 / 预设 / 隐藏删除 / 自定义电台 / 线路覆盖 / 失效记录 / 主题 / 首页芯片等）。

### 9. 其它
- **常驻通知控制台**：`MediaSessionService` + 自定义 `MediaNotification.Provider`，四套主题各一套 RemoteViews 布局；显示频率 / 波段 / 电台名 / 当前状态 + 上一个 / 播放暂停 / 下一个；应用退到后台时也能切台（VM 在场走完整逻辑，VM 被销毁时用持久化的本地队列兜底）。
- **睡眠定时**（15/30/60/90 分钟，最后 15 秒渐隐）、最近播放（20 条）、收藏；「收藏」页只展示收藏，不再混历史记录。
- **备份**：JSON 导出（剪贴板）/ 粘贴导入 / 恢复初始电台库。
- **关于作者**：「管理」页底部卡片显示作者 Nya、QQ 2512246855 与当前版本号（以 App 内实际显示为准），可一键复制 QQ。
- 后台播放细节：LoadControl 缓冲调优、HTTP 超时、跨协议重定向、音频焦点、拔出耳机暂停、熄屏待机（WakeMode）。

---

## 三、目录结构

```
WangLuoDianTai/
├─ app/src/main/java/com/chunlei/radio/
│  ├─ MainActivity.kt              # 入口 + AppRoot（主题注入、状态栏明暗、页面切换、弹层、Toast、权限）
│  ├─ theme/Theme.kt               # AppTheme 令牌 + 4 套 AppTheme（颜色/圆角/阴影/描边/胶囊/导航/弹层）
│  ├─ theme/LauncherIcons.kt       # 主题图标切换（activity-alias 启停）
│  ├─ data/Models.kt …             # 电台模型、内置库解析、本地持久化（新增 theme 字段）
│  ├─ data/CnGeo.kt                # 国内归属：台名匹配地区表 → 省份/地级市；state 字段映射
│  ├─ data/YunTingApi.kt           # 云听详情接口：按 ID 取流/台标/节目单（ytapi.radio.cn）
│  ├─ data/YunTingCatalog.kt       # 云听官方签名网关目录（ytmsout.radio.cn，1228 台，MD5 签名）
│  ├─ data/XimalayaApi.kt          # 喜马拉雅直播源：目录/详情流/台标/当前节目（516 台）
│  ├─ data/StationIcon.kt          # 台标解析：本地缓存 → 官方台标（云听/喜马拉雅）→ 图标库 → RB favicon
│  ├─ data/BluetoothSync.kt        # 蓝牙同步：RFCOMM 发送/接收备份 JSON
│  ├─ data/StationFormat.kt        # 频率/波段/副标题格式化（UI、通知、队列共用）
│  ├─ data/GlobalModels.kt         # 全球电台模型 / 分类映射 / 国旗与时延展示
│  ├─ data/GlobalApi.kt            # RoamDial + Radio Browser 多镜像 + 合并去重 + 解析可播线路
│  ├─ data/WorldGeo.kt             # GeoNames 离线国家/城市库（经纬度 → 国家/城市）
│  ├─ geo/GeoLocator.kt            # 系统定位 + IP 兜底 + 海外位置（ipwho.is + GeoNames）
│  ├─ probe/LinkProbe.kt           # 单流探测
│  ├─ player/PlaybackService.kt    # MediaSessionService（注册主题通知提供器）
│  ├─ player/ThemedNotificationProvider.kt  # 四套通知控制台布局/配色与按钮动作
│  ├─ player/RadioBridge.kt        # 通知按钮 → ViewModel / 服务兜底切台（队列 JSON 持久化）
│  ├─ player/NotifyActionReceiver.kt
│  ├─ vm/RadioViewModel.kt         # 业务逻辑 + 主题切换 + 本地队列 + 播放元数据
│  └─ ui/
│     ├─ Glyphs.kt                 # Canvas 手绘图标（导航/播放/操作菜单等 22 个，含地球）
│     ├─ Components.kt             # 主题背景、卡片、芯片、按钮、输入框、音量条、波形、电台行、提示条
│     ├─ HeroPlayer.kt             # 四套主题 Hero 播放器（INK/GLASS/SIGNAL/HALO）
│     ├─ Screens.kt                # 首页/全部/收藏/自定义/管理页、主题选择卡、五套底部导航
│     ├─ EpgSheet.kt               # 节目单弹层：云听全天节目 + 喜马拉雅当前节目
│     ├─ GlobalPage.kt             # 「全球」页：搜索/分类/国家选择/随机调台/加入频道簿
│     ├─ CarMode.kt                # 车机模式：首页(播放页)/中国/全球/收藏/自定义/管理
│     └─ Sheets.kt                 # 电台菜单、编辑器、预设、失效重配、导入导出、确认弹层
├─ app/src/main/java/com/chunlei/radio/
│  ├─ player/AudioSpectrum.kt      # PCM 旁路处理器 + FFT 频谱（真实声音驱动）
│  ├─ ui/Spectrum.kt               # LocalSpectrum + 33ms 轮询
│  ├─ ui/StationCards.kt           # 首页横向大卡片（四套主题；实时频谱）
├─ app/src/main/res/
│  ├─ layout/notification_{ink,glass,signal,halo}.xml   # 四套通知控制台布局（紧凑双行）
│  ├─ drawable/notif_*.xml / ic_notif_*.xml / ic_stat_radio.xml / ic_bg_*.xml
│  ├─ mipmap-anydpi-v26/ic_{ink,glass,signal,halo}.xml（自适应）＋各密度 PNG（普通/圆形/前景）
│  └─ values/ themes / colors / strings
├─ tools/
│  ├─ build_dataset.py             # 合并开源电台清单 → assets/stations.json（--probe 实测）
│  ├─ make_car_ui_v3.py            # 车机模式四主题六屏设计稿（Pillow 生成 PNG + 动效 GIF）
│  ├─ _gen_areas.py                # 生成 assets/cn_areas.json（省/市/区县 3,356 条）
│  ├─ build_world_geo.py           # GeoNames → assets/world_geo.json（国家/城市，离线）
│  ├─ make_icons.py                # 四套主题图标（SDF 抗锯齿，纯标准库生成 PNG）
│  ├─ gen_notif_res.py             # 生成通知控制台的 drawable / layout / 矢量图标
│  └─ raw/                         # 开源清单快照
├─ previews/                       # 四套 UI 的预览渲染图 + 源 HTML（本地预览用）
├─ screenshots/                    # 真机截图（墨夜调频：首页 / 全部 / 自定义 / 管理）
├─ dist/                           # 本地构建的 APK 产物（*.apk 已忽略，不入库）
├─ README.md / 更新日志.md
```

---

## 四、构建与安装

环境：JDK 17+、Android SDK Platform 35、Build-Tools 35（Gradle 8.11.1 / AGP 8.7.3 / Kotlin 2.0.21 / Compose BOM 2024.12.01 / Media3 1.5.1）。

```bash
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

重新生成资源（可选）：`python tools/build_dataset.py --probe`、`python tools/make_icons.py`、`python tools/gen_notif_res.py`。

---

## 五、数据来源

**全球电台**：RoamDial 目录 API（其目录源自 Radio Browser 快照，RoamDial 自做 HTTPS 过滤 / 线路探测 / ICY 曲目）＋ Radio Browser（radio-browser.info 多镜像）直连检索 ＋ GeoNames（`countryInfo.txt` / `cities15000`，CC BY 4.0）离线国家与城市库，用 `python tools/build_world_geo.py` 生成 `assets/world_geo.json`。

**国内电台（历史快照，已弃用内置）**：`tools/raw/` 保存早期合并快照：LX04-Radio `stations.json`（304 台实测）、reysc/M3U8 `museradio.m3u`（大陆 589 条）、Gitee 开源 `radio.m3u` 合集、jiexiang-radio `china-radio.m3u`。统一名称 → 推断省/市/分类 → 去重合并 → 实测线路排序（历史 719 台 / 32 省 / 163 城）。现国内台已改为 1.5 节的在线三源目录，APK 不再内置台表。

---

## 六、已知限制

1. 已在 vivo V2419A（1080×2344，360dp 宽）真机完成联调：启动/点播不闪退、四套主题切换 + 桌面图标入口切换、四套通知控制台、真实频谱、自设频率持久化均已验证；其他机型未逐一验证。
2. 频率来自开源清单的名称标注（342 个台）；没有标注的 377 个台默认不显示频点，可由用户自行设置；标注本身的准确性以原广播机构为准。
3. 主题图标通过 `activity-alias` 切换：部分桌面刷新有延迟，个别国产 ROM 在切换后可能关闭当前界面，重新打开即可（主题已 `commit` 落盘）。
4. 直播流来自公开渠道、时效性强；失效时用体检排查并重新配置。
5. 常驻通知在用户关闭通知权限（Android 13+）或系统限制后台时可能不可见/被回收。
6. IP 定位依赖第三方接口；失败时手动选省即可。
7. `previews/` 下的预览图是 390dp 宽的 HTML 渲染稿；实机已按屏宽等比缩放还原，但系统字体与 Compose 渲染仍会有细微差异。
8. 「全球」页依赖第三方公开接口：RoamDial（目录 / 探测 / ICY）、Radio Browser（多镜像，当前网络下 `fi1` 可达）、`ipwho.is`（海外定位）。任一不可达时页面会提示并自动降级到另一数据源；国内电台走在线三源目录（见 1.5 节），有 24h 磁盘缓存兜底，本地播放不依赖这些接口。
9. 全球电台的节目与流版权归各广播机构；App 只做直连播放，不转存、不转码、不代理。
10. 蓝牙同步需要两台设备先在系统蓝牙里配对；车机/手机任一未配对时发送会失败并给出提示。
11. 车机模式在横屏宽屏自动启用，手机横屏也会进入（退回竖屏即恢复手机界面）。

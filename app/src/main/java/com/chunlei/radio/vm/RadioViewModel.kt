package com.chunlei.radio.vm

import androidx.compose.ui.graphics.toArgb
import android.app.Application
import android.content.ComponentName
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.chunlei.radio.data.Cats
import com.chunlei.radio.data.DeadInfo
import com.chunlei.radio.data.GeoLoc
import com.chunlei.radio.data.GitHubUpdate
import com.chunlei.radio.data.GlobalApi
import com.chunlei.radio.data.CcshIptv
import com.chunlei.radio.data.CnrSatellite
import com.chunlei.radio.data.YunTingApi
import com.chunlei.radio.data.YunTingCatalog
import com.chunlei.radio.data.XimalayaApi
import com.chunlei.radio.data.CnGeo
import com.chunlei.radio.data.GlobalCatalog
import com.chunlei.radio.data.GlobalFmt
import com.chunlei.radio.data.HomeChips
import com.chunlei.radio.data.GlobalStation
import com.chunlei.radio.data.GlobalState
import com.chunlei.radio.data.Override
import com.chunlei.radio.data.ProgSlot
import com.chunlei.radio.data.ProgramCache
import com.chunlei.radio.data.RecycleBin
import com.chunlei.radio.data.AudioProbe
import com.chunlei.radio.data.RecFormat
import com.chunlei.radio.data.RecordingSegmentTracker
import com.chunlei.radio.data.RecordingItem
import com.chunlei.radio.data.RecordingMeta
import com.chunlei.radio.data.RecordingSettings
import com.chunlei.radio.data.RecordingStore
import com.chunlei.radio.data.Province
import com.chunlei.radio.data.StationSchedule
import com.chunlei.radio.data.RadioDb
import com.chunlei.radio.data.RadioPlaylistsM3u
import com.chunlei.radio.data.RadioBrowserApi
import com.chunlei.radio.data.RadioStore
import com.chunlei.radio.data.GlobalStream
import com.chunlei.radio.data.RoamDialApi
import com.chunlei.radio.data.ScanSummary
import com.chunlei.radio.data.SavedUi
import com.chunlei.radio.data.StationIcon
import com.chunlei.radio.data.StationSort
import com.chunlei.radio.data.StreamProbe
import com.chunlei.radio.data.PlaylistResolver
import com.chunlei.radio.data.PlaylistResolver.PlaylistTrack
import com.chunlei.radio.data.StationFmt
import com.chunlei.radio.data.Station
import com.chunlei.radio.data.StationGroup
import com.chunlei.radio.data.StreamStore
import com.chunlei.radio.data.StreamSync
import com.chunlei.radio.data.WorldGeo
import com.chunlei.radio.data.WorldLoc
import com.chunlei.radio.geo.GeoLocator
import com.chunlei.radio.player.PlaybackService
import com.chunlei.radio.player.AudioEq
import com.chunlei.radio.player.AudioSpectrum
import com.chunlei.radio.player.AudioFx
import com.chunlei.radio.player.AudioFxMath
import com.chunlei.radio.player.TuneCustomSound
import com.chunlei.radio.player.TuneNoise
import com.chunlei.radio.player.AudioLoudness
import com.chunlei.radio.player.AudioRecorder
import com.chunlei.radio.player.WavHeader
import com.chunlei.radio.player.RadioBridge
import com.chunlei.radio.probe.LinkProbe
import com.chunlei.radio.theme.LauncherIcons
import com.chunlei.radio.theme.ThemeId
import org.json.JSONArray
import org.json.JSONObject
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlin.coroutines.coroutineContext
import java.io.File
import java.util.Locale

enum class Playback { IDLE, LOADING, PLAYING, PAUSED, ERROR }


/** 带宽余量阈值：实测吞吐 ≥ 源码率 × 1.5 视为“带宽充足”，抗波动余量才够（避免选上刚好贴线的源） */
private const val SAFE_LINK_RATIO = 1.5f
/** 换台淡出：12 步 × 10ms ≈ 120ms（新流淡入由 AudioFxProcessor 约 200ms 完成） */
private const val SWITCH_FADE_OUT_STEPS = 12
private const val SWITCH_FADE_OUT_STEP_MS = 10L
/** 自定义过渡声音文件大小上限（32MB；复制时边读边限） */
private const val MAX_CUSTOM_SOUND_BYTES = 32L * 1024 * 1024

/** 探测不到源码率时的中性估计（典型电台码率；音质排序与余量计算共用同一估值，口径保持一致） */
private const val UNKNOWN_BITRATE_KBPS = 128

data class ScanState(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val dead: Int = 0,
    val skipped: Int = 0,
    val current: String = "",
)

/** 线路同步进度（手动触发，结果写入本地） */
data class SyncState(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val updated: Int = 0,
    val current: String = "",
    val lastAt: Long = 0L,
    val lastUpdated: Int = 0,
)

data class UiState(
    val ready: Boolean = false,
    val all: List<Station> = emptyList(),
    val visible: List<Station> = emptyList(),
    val provs: List<Province> = emptyList(),
    val provOrder: Map<String, Int> = emptyMap(),
    val geo: GeoLoc? = null,
    val locating: Boolean = false,
    /** 一次性信号：请求 UI 主动弹出系统定位权限申请（冷启动 / 点击重新定位时若无权限） */
    val requestLocatePermission: Boolean = false,
    val favs: Set<String> = emptySet(),
    val recent: List<String> = emptyList(),
    val presets: List<String?> = List(6) { null },
    val hidden: Set<String> = emptySet(),
    val deleted: Set<String> = emptySet(),
    /** 回收站内各电台的删除时间（毫秒）：用于展示「剩余 N 天」，满 7 天由启动/回前台自动彻底删除 */
    val deletedAt: Map<String, Long> = emptyMap(),
    val dead: Map<String, DeadInfo> = emptyMap(),
    val deadIgnored: Set<String> = emptySet(),
    val custom: List<Station> = emptyList(),
    /** 自定义分组电台（首页分组芯片） */
    val groups: List<StationGroup> = emptyList(),
    val current: Station? = null,
    val playback: Playback = Playback.IDLE,
    val playbackNote: String = "",
    val volume: Float = 0.8f,
    val scan: ScanState = ScanState(),
    val sync: SyncState = SyncState(),
    /** 首页显示哪些集合芯片（用户可自定义） */
    val homeChips: List<String> = HomeChips.defaultEnabled,
    /** 首页电台列表排序模式（StationSort.*：default / nameAsc / nameDesc / manual） */
    val homeSort: String = StationSort.DEFAULT,
    /** 手动排序顺序（电台 id，越靠前越优先；切换到其它模式仍保留，切回手动排序恢复上次排列） */
    val manualOrder: List<String> = emptyList(),
    val lastScan: ScanSummary? = null,
    val sleepRemainSec: Int? = null,
    val theme: String = "ink",
    /** 灵动岛 / 胶囊兼容开关 */
    val island: Boolean = false,
    /** GeoNames 世界位置（全球页「你在这里」；国内则为国家 CN + 城市） */
    val world: WorldLoc? = null,
    /** 全球电台页状态（搜索 / 分类 / 国家 / 结果 / 加载 / 正在解析） */
    val global: GlobalState = GlobalState(),
    /** 缓冲较多、建议更换主源的电台 id 集合 */
    val bufferWarn: Set<String> = emptySet(),
    /** 当前播出的节目名（云听节目单；查不到为空） */
    val nowProgram: String = "",
    /** 当前节目时间段（如 "22:00–23:00"） */
    val nowProgramTime: String = "",
    /** 当前节目起止分钟（自 00:00 算，-1 表示无）供进度条使用 */
    val nowProgStart: Int = -1,
    val nowProgEnd: Int = -1,
    /** 各电台的节目表缓存（key = "台id|日期"；每天第一次冷启动刷新一次、点击/切台强制刷新） */
    val schedules: Map<String, StationSchedule> = emptyMap(),
    /** 均衡器：开关 / 预设（-1 自定义）/ 10 段参考增益 dB（31Hz~16kHz） */
    val eqEnabled: Boolean = false,
    val eqPreset: Int = 0,
    val eqBands: List<Int> = List(10) { 0 },
    /** 响度均衡（BS.1770 K 加权 LUFS 感知响度 AGC + 软限幅）：开关与预设（0 柔和 / 1 标准 / 2 强力） */
    val loudnessEnabled: Boolean = false,
    val loudnessLevel: Int = 1,
    /** 扩展音效：BassBoost / 虚拟环绕声 / 混响（开关 + 档位） */
    val bassEnabled: Boolean = false,
    val bassLevel: Int = 1,
    val surroundEnabled: Boolean = false,
    val surroundLevel: Int = 0,
    val reverbEnabled: Boolean = false,
    val reverbPreset: Int = 0,
    /** 切台/缓冲留白时播放收音机调频沙沙声（跨台过渡，默认开启） */
    val tuneNoiseEnabled: Boolean = true,
    /** 沙沙声大小（0..1，用户可调；50% = 基准正常音量，默认 0.50） */
    val tuneNoiseVolume: Float = 0.50f,
    /** 沙沙起伏感（0..1，默认 0.50 → 深度 0.225；仅默认合成沙沙声） */
    val tuneNoiseFlutter: Float = 0.50f,
    /** 播放中缓冲/中断留白时是否也补过渡声（默认关：只在切台/换源过渡播放） */
    val tuneNoiseOnInterrupt: Boolean = false,
    /** 自定义过渡声音显示名（空 = 使用默认沙沙声；本机文件，不随备份/蓝牙同步） */
    val tuneCustomSoundName: String = "",
    /** GitHub 版本更新状态（管理页「版本更新」） */
    val updateStatus: String = "",
    val updateBusy: Boolean = false,
    val updateProgress: Float = -1f,
    val updateReadyPath: String = "",
    val updateLatestTag: String = "",
    /** 电台录制：总开关（默认开）/ 录制中状态 / 录制格式设置 / 本机录音列表 */
    val recEnabled: Boolean = true,
    val recActive: Boolean = false,
    val recElapsedMs: Long = 0L,
    val recSizeBytes: Long = 0L,
    val recTitle: String = "",
    /** 录制格式设置：编码（wav / m4a）、采样率（0=跟随原流/44100/48000）、声道（2/1）、AAC 码率 kbps */
    val recFormat: String = RecFormat.WAV,
    val recSampleRate: Int = 0,
    val recChannels: Int = 2,
    val recAacBitrate: Int = 128,
    /** 当前正在录制会话实际使用的格式/采样率/声道/码率（录制中修改设置不影响当前录音，仅下次生效） */
    val recActiveFormat: String = "",
    val recActiveSampleRate: Int = 0,
    val recActiveChannels: Int = 0,
    val recActiveBitrate: Int = 0,
    val recordings: List<RecordingItem> = emptyList(),
    /** 无法探测出有效音频的损坏/半成品录音文件（应用异常退出可能造成），可在录音页确认后清理 */
    val brokenRecordings: List<String> = emptyList(),
)

class RadioViewModel(app: Application) : AndroidViewModel(app) {

    private val application = app
    private val db = RadioDb.load(app) // CnGeo（省界多边形 371KB）在 init 的后台线程解析
    private val store = RadioStore(app)
    private val locator = GeoLocator(app, db)
    // WorldGeo（167KB 世界城市表）在 init 的后台线程加载；未就绪时用空库兜底，绝不阻塞主线程
    private val worldGeo: WorldGeo get() = WorldGeo.get() ?: WorldGeo.EMPTY

    private val _ui = MutableStateFlow(
        UiState(
            provs = db.provinces, provOrder = db.provOrder, volume = store.volume,
            recEnabled = RecordingSettings.enabled(app),
            recFormat = RecordingSettings.format(app),
            recSampleRate = RecordingSettings.sampleRate(app),
            recChannels = RecordingSettings.channels(app),
            recAacBitrate = RecordingSettings.aacBitrateKbps(app),
        )
    )
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    /** 一次性提示消息（Toast） */
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    // ------------------------------------------------------------ 播放器
    private var controller: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    /** 音量代际：用户手动调音量/睡眠渐隐介入时 +1，让进行中的换台淡出让位（不覆盖用户设置） */
    private var volumeEpoch = 0
    /** 睡眠定时到期时间（ms，0=未开启）；用于渐隐与淡出恢复基准共用同一剩余时间口径 */
    @Volatile
    private var sleepUntilMs = 0L
    /** 切台过渡中（从点击切台到新台真正出声）：期间保持调频沙沙声 */
    private var tuneNoiseHold = false
    /** 切台过渡期间旧台已被压到静音：阻挡 setVolume/睡眠等外部写入把旧台重新拉响，直到新 item 装载 */
    private var holdMuted = false
    /** 本次切台的新 item 是否已 setMediaItem（区分“旧流恢复出声”与“新台真正出声”） */
    private var switchTargetLoaded = false
    /** 点击切台时的旧台淡出斜坡（controller.volume → 0） */
    private var volumeRampJob: Job? = null
    /** 自定义过渡声音复制任务（重复选择时取消上一次，单飞） */
    private var customSoundJob: Job? = null
    /** 版本更新检查/下载任务 */
    private var updateJob: Job? = null
    /** 录音计时协程（录制中每 500ms 刷新已录时长/大小，并兜底捕捉播放异常） */
    private var recTicker: Job? = null
    /** 录音列表扫描代次（并发扫描时只采纳最新一次结果）与当前扫描任务 */
    private var recScanSeq = 0
    private var recScanJob: Job? = null
    /** ViewModel 已销毁：录音收尾回调不再更新 UI（但仍会补写最终元数据） */
    @Volatile
    private var recCleared = false
    /** 当前录制会话的输出文件路径与会话 ID（ID 用于区分同名路径的先后会话） */
    private var recPath: String = ""
    private var recSessionId: Long = 0L
    /** 每次录制会话（按会话 ID）的节目分段状态机；按会话归档，收尾回调晚到/ViewModel 重建时也能对应到原文件 */
    private val recTrackersBySession = HashMap<Long, RecordingSegmentTracker>()
    /** 录音收尾回调监听（保存为字段用于 onCleared 时安全摘除，避免旧 ViewModel 被单例长期持有） */
    private val recListener: (AudioRecorder.Finished) -> Unit = { f -> onRecFinished(f) }
    /** 录音文件探测缓存（按路径 + size:mtime 签名缓存 MediaExtractor/MMR 结果，避免每次刷新全量重探测） */
    private val recProbeCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, AudioProbe?>>()
    private var cands: List<String> = emptyList()
    private var candIdx = 0
    private var pendingStation: Station? = null
    /** 启动时自动续播上次电台（连接上服务后触发） */
    private var autoPlayPending = false
    private var currentStation: Station? = null
    private var tuneQueue: List<Station> = emptyList()
    /** id→台 并发索引：与 UiState 在同一把 indexLock 内成对替换/更新（见 refresh / patchStationInState） */
    @Volatile
    private var allIndex: Map<String, Station> = java.util.concurrent.ConcurrentHashMap()
    private val indexLock = Any()
    /** 交互/点播测速共享闸门（autoFetch/refetch/首播取流/yt/xm 共用，避免低带宽互相抢带宽） */
    private val probeSem = Semaphore(4)
    /** 后台批量（全量同步/自动修复）单独限流 2：不占用交互的 4 个许可，避免拖住首次起播探测 */
    private val syncProbeSem = Semaphore(2)
    private var watchdog: Job? = null
    /**
     * 播放队列：最近一次点播时所在列表的电台 id（像音乐软件：从哪个列表点的台，队列就是那个列表）。
     * 上一个/下一个只在该队列内循环，切到别的页面不会改变队列；随 RadioStore.playQueue 持久化。
     */
    @Volatile
    private var navScopeIds: List<String> = emptyList()
    @Volatile
    private var navScopeSet: Set<String> = emptySet()
    /** 最近一次打开行「更多」菜单时的台 id + 所在列表 id（只对该台生效，用后/换菜单/清空后失效） */
    @Volatile
    private var rowMenuQueueIds: List<String> = emptyList()
    @Volatile
    private var rowMenuStationId: String = ""

    /** 行「更多」被点击：记录「该台 + 该行所在列表」（只记候选队列，不改当前播放队列；仅打开该台的菜单有效） */
    fun noteRowMenuList(st: Station, stations: List<Station>) {
        val ids = stations.map { it.id }.filter { it.isNotBlank() }.distinct()
        rowMenuQueueIds = if (ids.isNotEmpty()) ids else emptyList()
        rowMenuStationId = if (ids.isNotEmpty()) st.id else ""
    }

    /** 清空行菜单候选队列（Hero/其它入口打开菜单、重置库时调用，避免陈旧 hint 误改队列） */
    fun clearRowMenuHint() {
        rowMenuQueueIds = emptyList()
        rowMenuStationId = ""
    }

    /**
     * 设置播放队列并同步写入 store（随 play 里的 scheduleSave 落盘）。
     * 超过 RadioStore.MAX_PLAY_QUEUE 的巨列表（如「全部」页数千条）：取「以点播台为中心的环形窗口」，
     * 内存队列与持久化队列都取同一窗口，保证重启前后行为一致（窗口内约可前后切 2000 台）。
     */
    private fun applyPlayQueue(ids: List<String>, anchorId: String? = null) {
        val clean = ids.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return
        val final = if (clean.size <= RadioStore.MAX_PLAY_QUEUE) clean else {
            val anchor = anchorId?.takeIf { it in clean } ?: clean.first()
            val ai = clean.indexOf(anchor)
            val start = ((ai - RadioStore.MAX_PLAY_QUEUE / 2) % clean.size + clean.size) % clean.size
            List(RadioStore.MAX_PLAY_QUEUE) { clean[(start + it) % clean.size] }
        }
        if (final == navScopeIds) return
        navScopeIds = final
        navScopeSet = final.toHashSet()
        store.playQueue.clear()
        store.playQueue.addAll(final)
    }

    /** 操作菜单「立即播放」：按打开菜单时所在列表定播放队列（hint 仅匹配该台，用后清空；不匹配则保持原队列） */
    fun playFromMenu(st: Station) {
        val hint = rowMenuQueueIds
        val match = rowMenuStationId == st.id && hint.contains(st.id)
        clearRowMenuHint()
        if (match) applyPlayQueue(hint, anchorId = st.id)
        play(st)
    }

    private var epgJob: Job? = null
    private var epgStationId: String = ""
    private var epgSeq: Int = 0
    private var pendingMediaStation: Station? = null
    @Volatile
    private var appInBackground: Boolean = false

    /**
     * 当前节目（云听节目单）轮询：写入 nowProgram/nowProgramTime/进度起止，并同步会话层（通知/原子岛第二行）。
     *  - 换台才清空旧节目（同台重播不清，避免闪现）；代次 epgSeq 防止被取消的旧协程回写
     *  - 失败/空结果由 YunTingApi 缓存与旧值回退兜底；按下一个节目边界对齐下一次刷新（15s~5min）
     */
    private fun activeIdForEpg(): String? = currentStation?.id ?: pendingMediaStation?.id

    private fun programExpired(): Boolean {
        val start = _ui.value.nowProgStart
        val end = _ui.value.nowProgEnd
        if (start < 0 || end <= start) return false
        val c = java.util.Calendar.getInstance()
        val mins = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
        // 当前节目区间 [start,end)：兼容 end=1440（00:00）与跨午夜 end>1440（次日凌晨按 mins+1440）
        val inProg = (mins >= start && mins < end) || (mins + 1440 >= start && mins + 1440 < end)
        return !inProg
    }

    private fun refreshNowProgram(st: Station, force: Boolean = false) {
        if (!force && epgJob?.isActive == true && epgStationId == st.id) return
        val changedStation = epgStationId.isNotEmpty() && epgStationId != st.id
        epgJob?.cancel()
        epgStationId = st.id
        val mySeq = ++epgSeq
        if (changedStation) {
            _ui.update { it.copy(nowProgram = "", nowProgramTime = "", nowProgStart = -1, nowProgEnd = -1) }
            PlaybackService.updateProgramText(null)
        }
        epgJob = viewModelScope.launch {
            val dayFmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            var epgForce = force // 仅首轮强制刷新（跳过 TTL），后续循环走缓存
            while (isActive) {
                if (activeIdForEpg() != st.id) return@launch
                // 播单电台：当前节目 = 当前曲目（不查云听 EPG、不写节目表；切曲时由播放流程直接刷新）
                val plNow = playlist
                if (plNow != null && plNow.stationId == st.id) {
                    plNow.tracks.getOrNull(plNow.index)?.let { publishPlaylistTrackUi(plNow, it) }
                    epgForce = false
                    delay(
                        if (appInBackground || _ui.value.playback == Playback.PAUSED || _ui.value.playback == Playback.IDLE) 300_000L
                        else 30_000L
                    )
                    continue
                }
                val today = dayFmt.format(java.util.Date())
                val days = try {
                    if (st.id.startsWith("xm-")) {
                        // 喜马拉雅详情只带当前节目一条，Hero/通知栏也用它，避免按台名误匹配云听同名台
                        val np = XimalayaApi.nowProgram(st.id.removePrefix("xm-"), force = epgForce)
                        if (np != null) listOf(YunTingApi.EpgDay(today, listOf(
                            YunTingApi.EpgProgram(np.name, np.startMin, np.endMin, np.startText, np.endText)
                        ))) else emptyList()
                    } else {
                        YunTingApi.epgFor(st.name, st.id, today, force = epgForce)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    emptyList()
                }
                if (mySeq != epgSeq || activeIdForEpg() != st.id) return@launch
                // 联网取 EPG 期间播单已接管该台（播单缓存命中较快）：本轮 EPG 结果作废，避免把曲名/通知第二行覆盖成空
                val plAfter = playlist
                if (plAfter != null && plAfter.stationId == st.id) {
                    plAfter.tracks.getOrNull(plAfter.index)?.let { publishPlaylistTrackUi(plAfter, it) }
                    epgForce = false
                    delay(
                        if (appInBackground || _ui.value.playback == Playback.PAUSED || _ui.value.playback == Playback.IDLE) 300_000L
                        else 30_000L
                    )
                    continue
                }
                val cal = java.util.Calendar.getInstance()
                val mins = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
                // 今天节目单按今天时刻直接匹配（不做午夜回看：00:30 时今天列表里 23:00–01:00 的是“今晚”那档，不是当前）
                // 例外：喜马拉雅详情返回的就是“此刻正在播的节目”（可能 23:00–01:00 跨午夜），需兼容 end>1440 的当前段
                val isXmNow = st.id.startsWith("xm-")
                var cur = days.firstOrNull { it.date.take(10) == today }?.programs?.firstOrNull {
                    (mins >= it.startMin && mins < it.endMin) ||
                        (isXmNow && it.endMin > 1440 && mins + 1440 >= it.startMin && mins + 1440 < it.endMin)
                }
                // 跨午夜回退：今天表无命中时，查昨天有效表里 end>1440 且现在仍覆盖的节目（如 23:00–01:00；喜马拉雅不参与本地节目表）
                if (cur == null && !st.id.startsWith("xm-")) {
                    val yCal = java.util.Calendar.getInstance()
                    yCal.add(java.util.Calendar.DAY_OF_YEAR, -1)
                    val yest = dayFmt.format(yCal.time)
                    val ydt = ProgramCache.dayTypeOf(yest)
                    val ys = ProgramCache.get(st.id, yest)
                    if (ys != null && ProgramCache.isFresh(ys, yest, ydt)) {
                        val slot = ys.slots.firstOrNull {
                            it.endMin > 1440 && mins + 1440 >= it.startMin && mins + 1440 < it.endMin
                        }
                        if (slot != null) {
                            cur = YunTingApi.EpgProgram(slot.name, slot.startMin, slot.endMin, slot.startText, slot.endText)
                        }
                    }
                }
                val newName = cur?.name ?: ""
                val newTime = cur?.let { "${it.startText}–${it.endText}" } ?: ""
                if (mySeq == epgSeq && activeIdForEpg() == st.id) {
                    val isXm = st.id.startsWith("xm-")
                    val dt = ProgramCache.dayTypeOf(today)
                    val schedKey = st.id + "|" + today
                    var publishSched: StationSchedule? = null
                    // 节目表缓存只作用于云听有节目表的源；喜马拉雅仅保留 nowProgram（Hero/通知/当前台列表实时显示用），不写节目表
                    if (!isXm) {
                        val dayPrograms = days.firstOrNull { it.date.take(10) == today }?.programs.orEmpty()
                        val rawSched = StationSchedule(
                            dayType = dt,
                            date = today,
                            at = System.currentTimeMillis(),
                            slots = dayPrograms.map {
                                ProgSlot(it.name, it.startMin, it.endMin, it.startText, it.endText)
                            },
                        )
                        val existingSched = ProgramCache.get(st.id, today)
                        // 本次结果为空时不覆盖已有有效节目表；旧表内容在显示层按时间取当前节目/过期隐藏
                        val keepOldSched = rawSched.slots.isEmpty() && existingSched != null && existingSched.slots.isNotEmpty()
                        val candidateSched = if (keepOldSched) existingSched ?: rawSched else rawSched
                        // 内容未变则复用旧 at，避免播放中每次轮询都落盘 + 触发 UiState.schedules 全量复制
                        val mergedSched = if (existingSched != null && existingSched.sameContent(candidateSched)) existingSched else candidateSched
                        // 无任何缓存且结果为空：不落盘/不发布空占位（下次可见或点击时再试）
                        publishSched = if (mergedSched.slots.isNotEmpty() || existingSched != null) mergedSched else null
                        if (publishSched != null && publishSched != existingSched) ProgramCache.put(st.id, publishSched)
                    }
                    _ui.update { s ->
                        val oldUi = s.schedules[schedKey]
                        val newUi: StationSchedule? = when {
                            publishSched == null -> oldUi
                            oldUi != null && oldUi.sameContent(publishSched) -> oldUi
                            else -> publishSched
                        }
                        val ns = if (newUi == oldUi) s.schedules else if (newUi == null) s.schedules - schedKey else s.schedules + (schedKey to newUi)
                        if (s.nowProgram == newName && s.nowProgramTime == newTime &&
                            s.nowProgStart == (cur?.startMin ?: -1) && s.nowProgEnd == (cur?.endMin ?: -1) &&
                            ns == s.schedules
                        ) s
                        else s.copy(
                            nowProgram = newName,
                            nowProgramTime = newTime,
                            nowProgStart = cur?.startMin ?: -1,
                            nowProgEnd = cur?.endMin ?: -1,
                            schedules = ns,
                        )
                    }
                    PlaybackService.updateProgramText(if (cur != null) "节目：${cur.name} · ${cur.startText}–${cur.endText}" else null)
                }
                epgForce = false
                var waitMs = cur?.endMin?.let { end ->
                    (((end - mins).coerceAtLeast(1)) * 60_000L).coerceIn(15_000L, 300_000L)
                } ?: (if (cur == null && !st.id.startsWith("yt-")) 300_000L else 90_000L)
                // 后台 / 用户暂停时降频（最少 5 分钟一次），省电省流量
                if (appInBackground || _ui.value.playback == Playback.PAUSED || _ui.value.playback == Playback.IDLE) {
                    waitMs = waitMs.coerceAtLeast(300_000L)
                }
                delay(waitMs)
            }
        }
    }

    // ============================================================ 各台节目表缓存（列表/卡片/车机；仅云听有节目表的源）

    private val programFetchJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val programWaiters = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
    private val programFetchLimit = Semaphore(4)
    private val programLock = Any()

    /**
     * 列表 / 方形卡片 / 车机列表的**当前可见行**进入组合时调用（挂起，随 LaunchedEffect 生命周期）：
     *  - 仅云听有节目表的源（yt- 或按台名匹配云听表）；喜马拉雅 xm- 跳过（不缓存节目表；当前台实时由 nowProgram 显示）；
     *  - 当天已有缓存（date==今天）→ 直接发布到 UiState，不联网；
     *  - 当天无缓存 → 同一台多个可见行共享一个拉取任务（并发限流 4 路），写内存+磁盘并发布；
     *  - **页面/滚动离开时 LaunchedEffect 取消 → 等待者减 1；没有任何等待者时取消该台的拉取任务（退出页面后停止缓存其他页面节目表）**；
     *  - 当前播放台由 refreshNowProgram（点击强刷/轮询）负责，这里不再并发拉取。
     */
    suspend fun ensureStationProgram(st: Station) {
        val id = st.id
        if (id.isBlank()) return
        // 节目表缓存只作用于云听有节目表的源；喜马拉雅不缓存节目表
        if (id.startsWith("xm-") || st.src == "ximalaya") return
        // 冷启动首屏：等磁盘缓存加载完成（最多 1.5s），避免已缓存却因加载中而误发请求
        ProgramCache.awaitReady()
        val today = ProgramCache.today()
        val dt = ProgramCache.dayTypeOf(today)
        val key = id + "|" + today
        val cached = ProgramCache.get(id, today)
        // 有效/新鲜判定：当天抓取的表当天有效（每天第一次打开刷新一次）
        val cachedFresh = cached != null && ProgramCache.isFresh(cached, today, dt)
        // 有效缓存直接发布显示（过期旧表不展示，避免把上周/昨天的节目当成“当前”）
        if (cached != null && cachedFresh && _ui.value.schedules[key] != cached) {
            _ui.update { s -> if (s.schedules[key] == cached) s else s.copy(schedules = s.schedules + (key to cached)) }
        }
        if (cachedFresh) return
        // 当前播放台由 refreshNowProgram（含点击强刷/轮询）负责更新其当天表，这里不并发拉取
        val isCur = currentStation?.id == id && _ui.value.playback != Playback.IDLE
        if (isCur) return

        // 登记当前可见行的等待者：同台多行共享一个任务；页面退出（等待者全部取消）即取消任务
        val registered: Pair<Job, java.util.concurrent.atomic.AtomicInteger>? = synchronized(programLock) {
            val counter = programWaiters.getOrPut(key) { java.util.concurrent.atomic.AtomicInteger(0) }
            counter.incrementAndGet()
            try {
                val running = programFetchJobs[key]
                val next = if (running != null && running.isActive) {
                    running
                } else {
                    viewModelScope.launch(start = CoroutineStart.LAZY) { runProgramScheduleFetch(key, st, today, dt) }
                        .also { programFetchJobs[key] = it }
                }
                next to counter
            } catch (_: Throwable) {
                // launch 失败：回滚计数，避免该 key 永远到不了 0
                val left = counter.decrementAndGet()
                if (left <= 0) programWaiters.remove(key, counter)
                null
            }
        }
        if (registered == null) return
        val job = registered.first
        val myCounter = registered.second
        job.start() // LAZY 任务在放进 map 之后启动；已在运行的任务 start() 为空操作
        try {
            job.join()
        } finally {
            val cancelJob: Job? = synchronized(programLock) {
                val left = myCounter.decrementAndGet()
                if (left <= 0) {
                    programWaiters.remove(key, myCounter)
                    val mapped = programFetchJobs.remove(key)
                    when {
                        mapped == null -> null
                        mapped === job -> mapped
                        mapped.isActive -> mapped
                        else -> null
                    }
                } else null
            }
            // 当前页面已不再显示该台（没有等待者）：停止拉取/不再写缓存（在途阻塞 HTTP 会自然结束，之后不再写缓存）
            if (cancelJob != null && cancelJob.isActive) cancelJob.cancel()
        }
    }

    /** 实际拉取某台当天节目表并写缓存/UI；被取消（页面离开）时协作式中止，不写 UI/缓存 */
    private suspend fun runProgramScheduleFetch(key: String, st: Station, today: String, dt: Int) {
        val id = st.id
        try {
            programFetchLimit.withPermit {
                val info: StationSchedule? = try {
                    fetchStationSchedule(st, today, dt)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    runCatching { android.util.Log.w("ProgramSchedule", "fetch failed: ${st.id}", e) }
                    null
                }
                if (info == null) return@withPermit // 请求失败/取消：保留旧表（若仍有效由显示层判断），下次可见再试
                coroutineContext.ensureActive() // 页面退出取消后不要继续写缓存/UI
                // 若期间用户点击该台（play 强制刷新）已写入更新结果（at 更大），不用旧结果覆盖
                val prev = ProgramCache.get(id, today)
                if (info.slots.isEmpty() && prev == null) return@withPermit // 无数据且无旧表：不写空占位
                val merged = when {
                    prev == null -> info
                    prev.at > info.at -> prev
                    prev.sameContent(info) -> prev
                    info.slots.isEmpty() && prev.slots.isNotEmpty() -> prev
                    else -> info
                }
                if (merged.slots.isEmpty() && prev == null) return@withPermit
                if (merged != prev) {
                    coroutineContext.ensureActive()
                    ProgramCache.put(id, merged)
                }
                coroutineContext.ensureActive()
                _ui.update { s ->
                    val oldUi = s.schedules[key]
                    val newUi = if (oldUi != null && oldUi.sameContent(merged)) oldUi else merged
                    if (oldUi == newUi) s else s.copy(schedules = s.schedules + (key to newUi))
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // 等待者全部离开（退出页面/滚动离开）→ 停止本次缓存写入（协作式取消，保留原异常）
            throw e
        } catch (e: Throwable) {
            runCatching { android.util.Log.w("ProgramSchedule", "apply failed: ${st.id}", e) }
        }
    }

    /** 拉取某台当天全天节目表（当天有效；仅云听有节目表的源使用） */
    private suspend fun fetchStationSchedule(st: Station, today: String, dt: Int): StationSchedule? {
        if (st.id.startsWith("xm-") || st.src == "ximalaya") return null
        val now = System.currentTimeMillis()
        val days = YunTingApi.epgFor(st.name, st.id, today, force = false)
        if (days.isEmpty()) return null // 可能网络异常/接口失败：不写缓存，下次可见再试
        val progs = days.firstOrNull { it.date.take(10) == today }?.programs.orEmpty()
        return StationSchedule(
            dayType = dt,
            date = today,
            at = now,
            slots = progs.map { ProgSlot(it.name, it.startMin, it.endMin, it.startText, it.endText) },
        )
    }

    private var retryJob: Job? = null
    private var retryCount = 0
    private var fetchRetryJob: Job? = null
    private var fetchRetryCount = 0
    /** 一整轮候选线路全部失败后最多再重试的轮数；超过则终止重试并明确提示该台暂无可用流 */
    private val maxRetryRounds = 3
    private var playRun = 0
    private val mainHandler = Handler(Looper.getMainLooper())
    private val saveRunnable = Runnable { store.save() }

    // ------------------------------------------------------------ 体检 / 睡眠
    private var scanJob: Job? = null
    private var scanToken = 0
    private var sleepJob: Job? = null
    private var syncCancel = false

    // ------------------------------------------------------------ 全球电台（RoamDial / Radio Browser / GeoNames）
    private var worldLoc: WorldLoc? = null
    private var globalJob: Job? = null
    /** 云听（radio.cn）699 个国内电台目录：台名/台标来自云听，主源默认云听） */
    @Volatile
    private var ytStations: List<Station> = emptyList()

    /** 变体台（高清 / HLS）被合并到主台后的 id 重定向：变体 id → 主台 id */
    @Volatile
    private var aliasIds: Map<String, String> = emptyMap()

    private fun alias(id: String?): String? = if (id == null) null else (aliasIds[id] ?: id)

    private var globalSeq = 0
    private var globalQueue: List<GlobalStation> = emptyList()
    private var globalCurrent: GlobalStation? = null

    private val netCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: android.net.Network) {
            runCatching { onNetworkBack() }
        }
    }
    private var netRegistered = false

    /** 网络恢复/切换时：立即结笟延时重试（不再等 2~10s 退避），仍在缓冲/无状态则重新准备 */
    private fun onNetworkBack() {
        // ConnectivityManager 回调在后台线程：涉及 controller/cands/缓冲状态的操作统一投到主线程
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            mainHandler.post { runCatching { onNetworkBack() } }
            return
        }
        val c = controller ?: return
        if (currentStation == null || _ui.value.playback == Playback.PAUSED) return
        if (retryJob?.isActive == true) {
            retryJob?.cancel()
            if (c.playWhenReady != false && cands.isNotEmpty()) {
                candIdx = (candIdx + 1) % cands.size
                android.util.Log.e("PlaySrc", "network back -> immediate retry cand=" + candIdx)
                playCandidate(candIdx)
            }
            return
        }
        val stt = c.playbackState
        if ((stt == Player.STATE_IDLE || stt == Player.STATE_BUFFERING) && c.playWhenReady) {
            android.util.Log.e("PlaySrc", "network back -> prepare")
            runCatching { c.prepare() }
        }
    }

    init {
        // 回收站保留 7 天：启动时先把已到期条目彻底清理，再进入首屏加载（避免过期条目短暂出现）
        runCatching { purgeExpiredRecycle() }
        StationIcon.init(application)
        AudioFx.init(application)
        CcshIptv.init(application)
        YunTingApi.init(application)
        YunTingCatalog.init(application)
        XimalayaApi.init(application)
        runCatching {
            val cm = application.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            cm.registerDefaultNetworkCallback(netCallback)
            netRegistered = true
        }
        connectController()
        RadioBridge.onStep = { dir -> stepStation(dir) }
        RadioBridge.onFav = { currentStation?.let { toggleFav(it.id) } }
        RadioBridge.isFav = { currentStation?.let { store.favs.contains(it.id) } == true }
        RadioBridge.onToggle = { togglePower() }
        runCatching {
            _ui.update {
                it.copy(
                    eqEnabled = AudioEq.isEnabled(application),
                    eqPreset = AudioEq.preset(application),
                    eqBands = AudioEq.bands(application).toList(),
                    loudnessEnabled = AudioLoudness.isEnabled(application),
                    loudnessLevel = AudioLoudness.levelOf(application),
                    bassEnabled = AudioFx.bassEnabled,
                    bassLevel = AudioFx.bassLevel,
                    surroundEnabled = AudioFx.surroundEnabled,
                    surroundLevel = AudioFx.surroundLevel,
                    reverbEnabled = AudioFx.reverbEnabled,
                    reverbPreset = AudioFx.reverbPreset,
                    tuneNoiseEnabled = AudioFx.tuneNoiseEnabled,
                    tuneNoiseVolume = AudioFx.tuneNoiseVolume,
                    tuneNoiseFlutter = AudioFx.tuneNoiseFlutter,
                    tuneNoiseOnInterrupt = AudioFx.tuneNoiseOnInterrupt,
                    tuneCustomSoundName = if (AudioFx.customTuneSoundFile(application) != null) AudioFx.tuneCustomSoundName else "",
                )
            }
        }
        // 切台/缓冲留白的调频沙沙声：播放状态、开关、音量/沙沙大小/起伏感变化时重新判定启停
        viewModelScope.launch {
            _ui.map { Triple(it.playback, it.tuneNoiseEnabled, Triple(it.volume, it.tuneNoiseVolume, it.tuneNoiseFlutter)) }
                .distinctUntilChanged()
                .collect { syncTuneNoise() }
        }
        // 电台录制：写线程收尾回调（主线程）→ 写最终元数据、复位状态、刷新录音列表并提示；冷启动扫描本机已有录音
        AudioRecorder.onFinished = recListener
        refreshRecordings()
        // 录制期间跟踪当前节目变化（节目边界）：按录制偏移自动切换节目段
        viewModelScope.launch {
            _ui.map { Triple(it.nowProgram, it.nowProgramTime, it.recActive) }
                .distinctUntilChanged()
                .collect { t -> if (t.third) onRecProgramChanged(t.first, t.second) }
        }

        // 重活（读 5MB 目录清单 / 建 5 万台列表）放后台线程，首帧立即显示，实现秒开
        viewModelScope.launch(Dispatchers.Default) {
            // 各台节目磁盘缓存：最先在后台线程加载（最多 3000 条），不阻塞首屏，也不与之后的刷新抢
            runCatching { ProgramCache.init(application) }
            // 三份资源互不依赖，并行解析（省 ~400ms 就绪延迟）
            val jWorld = async { WorldGeo.init(application) }
            val jCn = async { CnGeo.init(application, db.provinces) }
            val jCat = async { GlobalCatalog.loadCache(application) }
            val jIcon = async { runCatching { LauncherIcons.sync(app, store.theme) } }
            jWorld.await(); jCn.await(); jCat.await(); jIcon.await()
            val provIds = db.provinces.map { it.id }.toSet()
            worldLoc = worldGeo.fromGeo(store.geo, provIds)
            StreamStore.load(application)
            refresh()
            // 恢复上次点播所在列表作为播放队列（alias 映射用 refresh 里建好的 aliasIds）；放到主线程再写入并同步桥接队列，
            // 保证 restoreLast/maybeAutoPlay/已有的服务接管路径都用上恢复后的队列，也避免与 UI 点击并发写
            val restoredQueue = runCatching {
                store.playQueue.map { alias(it) ?: it }.filter { it.isNotBlank() }.distinct().take(RadioStore.MAX_PLAY_QUEUE)
            }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) {
                navScopeIds = restoredQueue
                navScopeSet = restoredQueue.toHashSet()
                updateQueue()
                restoreLast()
                maybeAutoPlay()
                autoLocateOnColdStart()
                // 本地还没有清单（首次安装）→ 后台拉一次；有清单就直接用，不打扰
                if (!GlobalCatalog.isLoaded) {
                    viewModelScope.launch {
                        runCatching { GlobalCatalog.refresh(application) }
                        refresh()
                    }
                }
            }
            // 云听目录：m3u 699 台先就绪，官方签名网关全量 1228 台与喜马拉雅 516 台随后补入
            val yt = runCatching { YunTingApi.entries() }.getOrDefault(emptyList())
            if (yt.isNotEmpty()) {
                val built = runCatching { buildYtStations(yt) }.getOrDefault(emptyList())
                withContext(Dispatchers.Main) {
                    ytStations = built
                    runCatching { refresh() }
                    if (currentStation == null && store.last != null) {
                        restoreLast()
                        maybeAutoPlay()
                    }
                }
            }
            // 官方签名网关：补 m3u 缺失的地市台（网关独有 644 台）；同名以 m3u 官方台名为准
            val ytFull = runCatching { YunTingCatalog.entries() }.getOrDefault(emptyList())
            if (ytFull.isNotEmpty()) {
                // 目录自带台标直链预热：台标零额外请求即可显示（详情接口仅作兜底）
                for (e in ytFull) if (e.image.isNotBlank()) YunTingApi.warmLogo(e.id, e.image)
                val built = runCatching { buildYtFullStations(ytFull) }.getOrDefault(emptyList())
                withContext(Dispatchers.Main) {
                    val names = ytStations.map { it.name.intern() }.toHashSet()
                    val ids = ytStations.map { it.id }.toHashSet()
                    val add = built.filter { it.name !in names && it.id !in ids }
                    ytStations = ytStations + add
                    runCatching { refresh() }
                    if (currentStation == null && store.last != null) {
                        restoreLast(); maybeAutoPlay()
                    }
                }
            }
            // 喜马拉雅直播电台：仅补云听没有的台，同名以云听为准
            val xm = runCatching { XimalayaApi.entries() }.getOrDefault(emptyList())
            if (xm.isNotEmpty()) {
                val built = runCatching { buildXmStations(xm) }.getOrDefault(emptyList())
                withContext(Dispatchers.Main) {
                    val keys = HashSet(ytStations.map { dedupKey(it.name, it.prov) })
                    val add = built.filter { dedupKey(it.name, it.prov) !in keys }
                    ytStations = ytStations + add
                    runCatching { refresh() }
                    if (currentStation == null && store.last != null) {
                        restoreLast(); maybeAutoPlay()
                    }
                }
            }
        }
    }

    /** 启动续播：控制器已就绪且当前没有在播内容时才起播（服务已在播则直接接管，不打断） */
    private fun maybeAutoPlay() {
        if (!autoPlayPending) return
        val c = controller ?: return
        if (c.currentMediaItem != null) {
            autoPlayPending = false
            // 服务已在播放（如从原子岛/通知栏回到应用、ViewModel 重建）：补拉当前节目与时间段
            (currentStation ?: pendingMediaStation)?.let { runCatching { refreshNowProgram(it) } }
            return
        }
        autoPlayPending = false
        currentStation?.let { st ->
            if (_ui.value.playback != Playback.PLAYING && _ui.value.playback != Playback.LOADING) {
                play(st)
            }
        }
    }

    // ============================================================ 列表构建

    /**
     * 把全球目录（RoamDial 全量快照 4 万多台）转成频道簿里的普通电台：
     * 参与「全部」页搜索、收藏、最近播放，但标记 world=true，不进本地页 / 体检 / 通知队列。
     * 目录未就绪时返回空列表。
     */
    /**
     * RoamDial 目录 → 频道簿电台（唯一数据源）。
     *
     * 现在不再内置任何电台，国内外全部来自这个目录：
     *  - 中国台（cc=CN）：标记为「国内」，进入「首页」与「中国」页、参与体检；
     *  - 其他国家的台：标记 world=true，只在「全球」页与搜索结果里出现。
     * 链接在第一次播放时获取并存本地（名称清单里没有地址）。
     */
    /** 云听条目 → Station（国内电台，省/市按台名与 group-title 推断） */
    private fun buildYtStations(list: List<YunTingApi.Entry>): List<Station> {
        if (list.isEmpty()) return emptyList()
        val out = ArrayList<Station>(list.size)
        val seen = HashSet<String>()
        for (e in list) {
            val name = e.name.trim()
            if (name.isEmpty() || !seen.add(name + "|" + e.id)) continue
            val area = CnGeo.areaOf(name)
            // group-title 是中文省名/央广：最高优先（避免 areaOf 把「河北」误命中天津河北区等区县名）
            val gProv = when {
                e.group == "央广" || e.group == "总台" -> "cn"
                else -> CnGeo.provIdOfZhGroup(e.group)
            }
            val prov = when {
                gProv.isNotBlank() -> gProv
                CnGeo.isNational(name) -> "cn"
                area != null && area.second.isNotBlank() -> area.second
                else -> CnGeo.provFromName(name).ifBlank { "other" }
            }
            val city = area?.first?.takeIf { it.isNotBlank() && area.second == prov } ?: ""
            out.add(
                Station(
                    id = "yt-" + e.id,
                    name = name,
                    prov = prov.intern(),
                    city = city.intern(),
                    cat = GlobalFmt.catOf("", emptyList()),
                    url = "",
                    alts = emptyList(),
                    src = "yunting",
                    freq = "",
                    builtin = true,
                    custom = false,
                    edited = false,
                    verified = false,
                    world = false,
                )
            )
        }
        return out
    }

    /** 云听官方签名网关条目 → Station（group 用中文省名，复用现有省市推断） */
    private fun buildYtFullStations(list: List<YunTingCatalog.Entry>): List<Station> {
        if (list.isEmpty()) return emptyList()
        val out = ArrayList<Station>(list.size)
        val seen = HashSet<String>()
        for (e in list) {
            val name = e.name.trim()
            if (name.isEmpty() || !seen.add(name + "|" + e.id)) continue
            val area = CnGeo.areaOf(name)
            val gProv = CnGeo.provIdOfZhGroup(e.province)
            val prov = when {
                gProv.isNotBlank() -> gProv
                e.province == "国家" || CnGeo.isNational(name) -> "cn"
                area != null && area.second.isNotBlank() -> area.second
                else -> CnGeo.provFromName(name).ifBlank { "other" }
            }
            val city = area?.first?.takeIf { it.isNotBlank() && area.second == prov } ?: ""
            out.add(
                Station(
                    id = "yt-" + e.id,
                    name = name,
                    prov = prov.intern(),
                    city = city.intern(),
                    cat = GlobalFmt.catOf("", emptyList()),
                    url = "",
                    alts = emptyList(),
                    src = "yunting",
                    freq = "",
                    builtin = true,
                    custom = false,
                    edited = false,
                    verified = false,
                    world = false,
                )
            )
        }
        return out
    }

    /** 喜马拉雅直播台 → Station（id 前缀 xm-；分类沿用统一分类口径） */
    private fun buildXmStations(list: List<XimalayaApi.Entry>): List<Station> {
        if (list.isEmpty()) return emptyList()
        val out = ArrayList<Station>(list.size)
        val seen = HashSet<String>()
        for (e in list) {
            val name = e.name.trim()
            if (name.isEmpty()) continue
            val area = CnGeo.areaOf(name)
            val prov = when {
                area != null && area.second.isNotBlank() -> area.second
                CnGeo.isNational(name) -> "cn"
                else -> CnGeo.provFromName(name).ifBlank { "other" }
            }
            // 喜马拉雅不同 radioId 可能同名，按「省份+归一名称」去重，保留各地同名台
            if (!seen.add(dedupKey(name, prov))) continue
            val city = area?.first?.takeIf { it.isNotBlank() && area.second == prov } ?: ""
            out.add(
                Station(
                    id = "xm-" + e.id,
                    name = name,
                    prov = prov.intern(),
                    city = city.intern(),
                    cat = GlobalFmt.catOf("", emptyList()),
                    url = "",
                    alts = emptyList(),
                    src = "ximalaya",
                    freq = "",
                    builtin = true,
                    custom = false,
                    edited = false,
                    verified = false,
                    world = false,
                )
            )
        }
        return out
    }

    /** 台名归一（去后缀/标点）用于跨源去重：喜马拉雅副本不得覆盖云听官方台 */
    private fun normalizeStationName(name: String): String {
        var s = name.trim()
        // 长后缀在前，否则「广播」会先命中导致「综合广播/新闻广播」不可达
        for (suffix in NAME_SUFFIXES) {
            if (s.endsWith(suffix)) s = s.removeSuffix(suffix)
        }
        return s.replace(NAME_PUNCT, "").lowercase()
    }

    private val NAME_SUFFIXES = listOf(
        "人民广播电台", "广播电台", "综合广播", "新闻广播", "交通广播", "音乐广播",
        "广播", "电台", "频率", "频道", "之声",
    )
    private val NAME_PUNCT = Regex("[\\s（）()·\\-—_.、,，]")

    /** 跨源去重键：台名归一 + 省份，避免多地同名台（如各地「新闻广播」）互相误删 */
    private fun dedupKey(name: String, prov: String): String = prov + "|" + normalizeStationName(name)

    private fun globalAsStations(): List<Station> {
        if (!GlobalCatalog.isLoaded) {
            val m0 = mergeVariants(ytStations)
            aliasIds = m0.second
            return m0.first
        }
        val rows = GlobalCatalog.all()
        val out = ArrayList<Station>(rows.size)
        val catCache = HashMap<String, String>(256)
        val streamEmpty = StreamStore.isEmpty()
        for (r in rows) {
            val isCn = r.cc.equals("CN", ignoreCase = true)
            val cat = catCache.getOrPut(r.genre) { GlobalFmt.catOf(r.genre, emptyList()).intern() }
            // 中国台归属，按**优先级**判定：
            //   1) 台名能匹配到地区表（区县/地级市）→ 用它给出的省份与地级市
            //      「怀远人民广播电台」→ 怀远县 → 蚌埠市 / 安徽（本地台名字基本都带地名）
            //   2) 台名匹配不到 → 用数据源的 state 字段映射省份
            //   3) state 也为空 → 全国性台归「央广」，其余归「其他」
            // 全程不用坐标：广播电台坐标极不可靠（CNR-3 坐标落安徽但它是中央台）。
            val area = if (isCn) CnGeo.areaOf(r.name) else null
            val provId = if (isCn) {
                when {
                    area != null && area.second.isNotBlank() -> area.second
                    r.state.isNotBlank() -> CnGeo.provOf(r.state, r.name).ifBlank {
                        if (CnGeo.isNational(r.name)) "cn" else "other"
                    }
                    else -> if (CnGeo.isNational(r.name)) "cn" else "other"
                }
            } else {
                r.cc.lowercase(Locale.US)
            }
            // 城市（「本市」筛选用）：优先台名匹配出的地级市（怀远 → 蚌埠），其次 state 填的城市
            val cityName = if (isCn) {
                area?.first?.takeIf { it.isNotBlank() }
                    ?: (if (r.state.isBlank()) "" else CnGeo.cityOf(r.state))
            } else {
                r.state
            }
            // 名称清单没有链接；只有播放过、链接已存本地的台才带上 url
            val cached = if (streamEmpty) null else StreamStore.get(application, "rd:" + r.id)
            out.add(
                Station(
                    id = "g-rd-" + r.id,
                    name = r.name,
                    prov = provId.intern(),
                    city = cityName.intern(),
                    cat = cat,
                    url = cached?.url.orEmpty(),
                    alts = cached?.alts.orEmpty(),
                    src = "roamdial",
                    freq = "",
                    // 国内台当成「本地台」对待：进首页/中国页、可体检
                    builtin = isCn,
                    custom = false,
                    edited = false,
                    verified = false,
                    world = !isCn,
                )
            )
        }
        // 云听目录放前面（同名合并时优先保留云听的官方台名与 yt- id），再接 RoamDial 目录
        val combined = ArrayList<Station>(ytStations.size + out.size)
        combined.addAll(ytStations)
        combined.addAll(out)
        val merged = mergeVariants(combined)
        aliasIds = merged.second
        // 恢复原逻辑：国内电台全部展示（云听目录台与 RoamDial 目录合并）；有云听源的台在 UI 上标注「云听」标签
        return merged.first
    }

    /** 变体后缀（去掉后同名视为同一个台） */
    private val variantSuffixes = listOf(
        "（HLS）", "(HLS)", "（hls）", "(hls)",
        " 高清", "高清", "（高清）", "(高清)",
        " 标清", "标清", "（标清）", "(标清)",
        " 超清", "超清", " 低清", "低清",
        " HLS", "HLS", " HD", "HD",
        "（低码率）", "(低码率)", " 低码率", "低码率",
    )

    private fun variantBase(name: String): String {
        var s = name.trim()
        var changed = true
        while (changed) {
            changed = false
            for (suf in variantSuffixes) {
                if (s.length > suf.length && s.endsWith(suf, ignoreCase = true)) {
                    s = s.dropLast(suf.length).trim()
                    changed = true
                }
            }
        }
        // 「福建新闻综合广播」与云听「福建新闻广播」视为同一台
        s = s.replace("新闻综合广播", "新闻广播")
        return s
    }

    /**
     * 合并同台变体：中国台按「省份 + 变体基名」分组，组内多于 1 个时：
     *  主台优先取与基名完全一致的那个（否则取名字最短的），其余台的源并入主台的 url/alts，
     *  被合并掉的台 id 记录到 alias 映射（收藏 / 最近 / 预设 / 上次播放自动指向主台）。
     * 全球台（world=true）不合并。
     */
    private fun mergeVariants(list: List<Station>): Pair<List<Station>, Map<String, String>> {
        val groups = LinkedHashMap<String, MutableList<Station>>()
        val order = ArrayList<String>()
        for (st in list) {
            val key = if (st.world) "w|" + st.id else {
                val base = variantBase(st.name)
                // 只有存在后缀变体（原名 ≠ 基名）或只有基名时才参与本地合并分组
                "l|" + st.prov + "|" + base.lowercase(Locale.US)
            }
            val g = groups[key]
            if (g == null) {
                groups[key] = ArrayList<Station>().also { it.add(st) }
                order.add(key)
            } else g.add(st)
        }
        val out = ArrayList<Station>(list.size)
        val alias = HashMap<String, String>()
        for (k in order) {
            val g = groups[k] ?: continue
            if (g.size <= 1) {
                out.add(g[0])
                continue
            }
            val base = variantBase(g[0].name)
            val main = g.firstOrNull { it.id.startsWith("yt-") && it.name.trim() == base }
                ?: g.firstOrNull { it.id.startsWith("yt-") }
                ?: g.firstOrNull { it.name.trim() == base }
                ?: g.minByOrNull { it.name.length } ?: g[0]
            val urls = LinkedHashSet<String>()
            for (s in g) {
                if (s.url.startsWith("http")) urls.add(s.url)
                s.alts.forEach { if (it.startsWith("http")) urls.add(it) }
            }
            val clean = urls.distinct().take(16)
            val newMain = if (clean.isEmpty()) main else main.copy(
                url = clean.first(),
                alts = clean.drop(1).ifEmpty { main.alts },
            )
            out.add(newMain)
            for (s in g) {
                if (s.id != main.id) alias[s.id] = main.id
            }
        }
        return out to alias
    }

    private fun rebuildAll() {
        refresh()
    }

    private fun refresh() {
        // 内置库已清空，这里恒为空；保留代码路径便于将来恢复内置兜底
        val builtin = db.stations.map { s ->
            val ov = store.overrides[s.id]
            if (ov == null) s else s.copy(
                url = ov.url?.takeIf { it.isNotBlank() } ?: s.url,
                alts = ov.alts?.takeIf { it.isNotEmpty() } ?: s.alts,
                name = ov.name?.takeIf { it.isNotBlank() } ?: s.name,
                cat = ov.cat?.takeIf { it.isNotBlank() } ?: s.cat,
                freq = ov.freq ?: s.freq,
                // 同步写入的覆盖不算「用户改源」：仍可被下次同步更新；用户手工改的才置 edited
                edited = !ov.synced && ov.manual,
                syncAt = ov.syncAt ?: 0L,
                syncFrom = ov.syncFrom.orEmpty(),
            )
        }
        val custom = store.custom.map { it.copy(builtin = false, custom = true, edited = false) }
        // 唯一数据源：RoamDial 目录。中国台 world=false（进首页/中国页），其余 world=true（只在全球页）
        val rd = globalAsStations().map { s ->
            val ov = store.overrides[s.id]
            if (ov == null) s else s.copy(
                url = ov.url?.takeIf { it.isNotBlank() } ?: s.url,
                alts = ov.alts?.takeIf { it.isNotEmpty() } ?: s.alts,
                name = ov.name?.takeIf { it.isNotBlank() } ?: s.name,
                cat = ov.cat?.takeIf { it.isNotBlank() } ?: s.cat,
                freq = ov.freq ?: s.freq,
                edited = !ov.synced && ov.manual,
                syncAt = ov.syncAt ?: 0L,
                syncFrom = ov.syncFrom.orEmpty(),
            )
        }
        // 彻底删除（回收站清空/到期自动清理）的目录台以 purged 墓碑永久过滤，避免刷新后重新出现。
        // 同台变体会随目录加载情况变化主 id（例如离线时主台是 g-rd-*，联网后可能合并为 yt-*）：
        // 任一合并组成员（alias 子 id 或主 id）命中墓碑，整个组一并过滤；自定义台只用 store.custom 保存，不受目录墓碑影响
        val purgedResolved = HashSet<String>(store.purged)
        for ((child, main) in aliasIds) {
            if (child in store.purged || main in store.purged) {
                purgedResolved.add(child)
                purgedResolved.add(main)
            }
        }
        val all = rd.filter { it.id !in purgedResolved } + custom
        val hidden = store.hidden.toSet()
        val deleted = store.deleted.toSet()
        val nowDeleted = System.currentTimeMillis()
        val deletedAtMap = deleted.associateWith { id -> store.deletedAt[id] ?: nowDeleted }
        val visible = all.filter { it.id !in hidden && it.id !in deleted }
        // id→台 索引：整表构建后原子替换（不原地 clear，避免并发读看到空表）；
        // 与 _ui.update 放在同一把 indexLock 内成对更新，避免 allIndex 与 UiState.all 来自不同批次
        val idx = java.util.concurrent.ConcurrentHashMap<String, Station>(all.size * 2)
        for (s in all) idx[s.id] = s
        synchronized(indexLock) {
            allIndex = idx
            // 修正当前电台对象（可能被重新配置过）：走索引 O(1)
            currentStation = currentStation?.let { cur -> allIndex[cur.id] ?: cur }
            _ui.update { st ->
                st.copy(
                    ready = true,
                    all = all,
                    visible = visible,
                    provs = db.provinces,
                    provOrder = db.provOrder,
                    geo = store.geo,
                    favs = store.favs.map { alias(it) ?: it }.toSet(),
                    recent = store.recent.map { alias(it) ?: it }.distinct().toList(),
                    presets = store.presets.map { it?.let { id -> alias(id) ?: id } },
                    hidden = hidden,
                    deleted = deleted,
                    deletedAt = deletedAtMap,
                    dead = store.dead.toMap(),
                    deadIgnored = store.deadIgnored.toSet(),
                    custom = custom,
                    groups = store.groups.map { StationGroup(it.id, it.name, it.ids.toList()) },
                    current = currentStation,
                    volume = store.volume,
                    lastScan = store.lastScan,
                    theme = store.theme,
                    island = store.island,
                    world = worldLoc,
                    global = st.global,
                    homeChips = store.homeChips.toList(),
                    homeSort = StationSort.normalize(store.homeSort),
                    manualOrder = store.manualOrder.toList(),
                    schedules = ProgramCache.snapshot(),
                )
            }
        }
        updateQueue()
    }

    private fun restoreLast() {
        val st = station(store.last) ?: return
        if (pendingMediaStation?.id == st.id) pendingMediaStation = null
        currentStation = st
        _ui.update { it.copy(current = st) }
        // 标记：服务连接后自动续播上次的电台
        autoPlayPending = true
    }

    private fun station(id: String?): Station? {
        if (id == null) return null
        return allIndex[alias(id) ?: id]
    }

    /** 队列内可播放的台：隐藏/回收站里的台不参与上一台/下一台（当前正在播的台除外） */
    private fun stationInQueue(id: String): Station? {
        val st = station(id) ?: return null
        val s = _ui.value
        if (st.id != currentStation?.id && (st.id in s.hidden || st.id in s.deleted)) return null
        return st
    }

    /** 省名；全球电台 / 全球收藏用 ISO 国家码作 prov 时返回 GeoNames 本地化国家名 */
    fun provName(id: String): String = db.provName(id).ifBlank {
        worldGeo.country(id)?.let { c -> c.zh.ifBlank { c.name }.ifBlank { c.code } } ?: ""
    }

    // ============================================================ 播放控制

    private fun connectController() {
        val token = SessionToken(application, ComponentName(application, PlaybackService::class.java))
        val future = MediaController.Builder(application, token).buildAsync()
        controllerFuture = future
        future.addListener({
            try {
                val c = future.get()
                controller = c
                c.addListener(playerListener)
                c.volume = _ui.value.volume
                // 服务可能仍在播放别的台（通知控制台兜底切台 / 上次会话残留）：以实际播放项为准接管
                if (c.currentMediaItem != null) {
                    val activeId = c.currentMediaItem?.mediaId.orEmpty()
                    if (activeId.isNotBlank() && activeId != currentStation?.id) {
                        station(activeId)?.let { st ->
                            currentStation = st
                            if (pendingMediaStation?.id == st.id) pendingMediaStation = null
                            store.last = st.id
                            store.save()
                            refresh()
                        }
                    }
                    currentStation?.let { runCatching { refreshNowProgram(it) } }
                    // ViewModel 重建时目录可能还未加载完：先用播放项 id + 标题构造临时台立即拉节目
                    // 仅当 currentStation 为空或就是这个 id 时才做，避免把旧台节目清空又没新数据
                    if (activeId.isNotBlank() && (currentStation == null || currentStation?.id == activeId) &&
                        station(activeId) == null && pendingMediaStation?.id != activeId) {
                        val title = c.currentMediaItem?.mediaMetadata?.title?.toString().orEmpty().trim()
                        if (title.isNotEmpty()) {
                            val stub = Station(id = activeId, name = title, prov = "cn", city = "", cat = "", url = "")
                            pendingMediaStation = stub
                            runCatching { refreshNowProgram(stub) }
                        }
                    }
                    when {
                        c.playbackState == Player.STATE_BUFFERING -> _ui.update { it.copy(playback = Playback.LOADING) }
                        c.isPlaying -> _ui.update { it.copy(playback = Playback.PLAYING) }
                        c.playWhenReady -> _ui.update { it.copy(playback = Playback.LOADING) }
                        else -> _ui.update { it.copy(playback = Playback.PAUSED, playbackNote = "") }
                    }
                    // 把当前主题/频率写回播放项元数据，保证通知控制台与界面一致
                    refreshMediaMetadata()
                }
                val p = pendingStation
                if (p != null) {
                    pendingStation = null
                    autoPlayPending = false
                    reallyPlay(p)
                } else {
                    // 打开软件自动播放上次的电台（若清单还没加载完，refresh 完成后会再次触发）
                    maybeAutoPlay()
                }
            } catch (e: Exception) {
                _ui.update { it.copy(playback = Playback.ERROR, playbackNote = "播放服务未就绪") }
                clearSwitchNoiseHold(restoreVolume = false)
            }
        }, ContextCompat.getMainExecutor(application))
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            // 切台过渡中旧流的状态回调（旧台恢复/缓冲/播完等）：不作为新台就绪处理，沙沙维持到新台 item 装载并真正出声
            if (tuneNoiseHold && !switchNewItemActive() &&
                (playbackState == Player.STATE_BUFFERING || playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED)
            ) {
                syncTuneNoise()
                return
            }
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    android.util.Log.e("PlaySrc", "state=BUFFERING url=" + (cands.getOrNull(candIdx) ?: "").take(90))
                    _ui.update { it.copy(playback = Playback.LOADING) }
                    armWatchdog(playRun)
                    watchBuffering()
                }
                Player.STATE_READY -> {
                    android.util.Log.e("PlaySrc", "state=READY url=" + (cands.getOrNull(candIdx) ?: "").take(90))
                    currentStation?.let { runCatching { refreshNowProgram(it, force = programExpired()) } }
                    watchdog?.cancel()
                    bufferWatch?.cancel()
                    resetRetry()
                    playlistFailStreak = 0
                    runCatching { demoteFailedSourceOnReady() }
                    val playing = controller?.playWhenReady == true
                    _ui.update { it.copy(playback = if (playing) Playback.PLAYING else Playback.PAUSED) }
                }
                Player.STATE_ENDED -> {
                    val pl = playlist
                    if (pl != null && currentStation != null && pl.stationId == currentStation?.id && pl.tracks.isNotEmpty()) {
                        // 播单电台：一曲播完自动播下一首（越界循环）
                        android.util.Log.e("PlaySrc", "playlist track ended, next=" + ((pl.index + 1) % pl.tracks.size))
                        playPlaylistTrack(pl.index + 1)
                    } else if (currentStation != null) tryNextCandidate("播放结束")
                }
                Player.STATE_IDLE -> {
                    // stop() 或尚未准备
                }
            }
            syncTuneNoise()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // 切台过渡中旧台恢复出声（旧流此前卡顿/刚缓冲恢复）：立即把旧台压回静音，UI 保持新台加载中，沙沙继续
            if (isPlaying && tuneNoiseHold && !switchNewItemActive()) {
                controller?.let { c ->
                    holdMuted = true
                    rampOldAudioToSilence(c)
                    armMainTapSuppress()
                }
                _ui.update { st -> if (st.playback == Playback.LOADING) st else st.copy(playback = Playback.LOADING, playbackNote = "") }
                syncTuneNoise()
                return
            }
            _ui.update { st ->
                when {
                    isPlaying -> st.copy(playback = Playback.PLAYING, playbackNote = "")
                    st.playback == Playback.PLAYING -> st.copy(playback = Playback.PAUSED)
                    else -> st
                }
            }
            if (isPlaying) {
                watchdog?.cancel(); resetRetry()
                tuneNoiseHold = false // 新台已真正出声：结束切台过渡，沙沙声淡出（与处理器 200ms 淡入交叉）
                holdMuted = false
                switchTargetLoaded = false
            }
            syncTuneNoise()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && tuneNoiseHold) {
                // 用户暂停/媒体键/音频焦点丢失/拔耳机等系统暂停：切台过渡立即结束、界面回 PAUSED、沙沙停
                _ui.update { st ->
                    if (st.playback == Playback.LOADING || st.playback == Playback.PLAYING) st.copy(playback = Playback.PAUSED, playbackNote = "") else st
                }
                val c = controller
                clearSwitchNoiseHold(restoreVolume = false)
                runCatching { c?.volume = effectiveBaseVolume() }
            }
            syncTuneNoise()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (currentStation == null) return
            if (tuneNoiseHold && !switchNewItemActive()) {
                // 切台过渡中旧流报错：忽略（新台尚未装载/出声），避免把新台的候选队列推进错位
                android.util.Log.e("PlaySrc", "ignore old-stream error during switch code=" + error.errorCodeName)
                syncTuneNoise()
                return
            }
            android.util.Log.e("PlaySrc", "onPlayerError code=" + error.errorCode + " " + error.errorCodeName + " msg=" + (error.message ?: "").take(160))
            tryNextCandidate(describe(error))
        }
    }

    private fun describe(e: PlaybackException): String = when (e.errorCode) {
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "源站返回错误状态"
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "连接超时或网络不可用"
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "地址不存在"
        PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE -> "返回内容不是音频流"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> "流格式无法解析"
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> "解码失败"
        else -> "播放失败"
    }

    /** 兜底看门狗：长时间卡在缓冲 → 自动切下一条候选线路 */
    private fun armWatchdog(run: Int) {
        watchdog?.cancel()
        watchdog = viewModelScope.launch {
            delay(14_000)
            if (run == playRun && _ui.value.playback == Playback.LOADING) {
                tryNextCandidate("连接超时")
            }
        }
    }

    private var lastFailedUrl: String? = null
    private var lastFailedStation: String? = null

    private fun tryNextCandidate(reason: String) {
        // 播单电台：单曲失败（地址过期/网络抖动）不直接判整台失效，先跳下一首（连续失败超限再走常规兜底）
        val plCur = playlist
        if (plCur != null && plCur.stationId == currentStation?.id && plCur.tracks.size > 1) {
            playlistFailStreak++
            if (playlistFailStreak <= MAX_PLAYLIST_TRACK_FAILS) {
                android.util.Log.e("PlaySrc", "playlist track failed(" + reason + "), skip next, streak=" + playlistFailStreak)
                playPlaylistTrack(plCur.index + 1)
                return
            }
        }
        if (candIdx in cands.indices) {
            lastFailedUrl = cands[candIdx]
            lastFailedStation = currentStation?.id
        }
        android.util.Log.e("PlaySrc", "tryNext reason=" + reason + " from=" + (cands.getOrNull(candIdx) ?: "").take(90))
        val next = candIdx + 1
        if (next < cands.size) {
            playCandidate(next)
        } else {
            // 所有候选线路都失败：不停止播放，进入无限重试（网络恢复后自动接上）
            scheduleRetry(reason)
        }
    }

    /** 网络中断 / 缓冲卡住时的兜底：按 2s→4s→6s…（上限 10s）退避重试，直到恢复或被用户暂停/切台；
     *  连续 [maxRetryRounds] 轮全部候选都失败则判定该台暂无可用流（如上游未给流），停止无限重试并明确提示 */
    private fun scheduleRetry(reason: String) {
        val c = controller ?: return
        if (currentStation == null) return
        if (cands.isEmpty()) return
        if (_ui.value.playback == Playback.PAUSED) return // 用户暂停：不进入“重试中”
        watchdog?.cancel()
        val run = playRun
        retryCount++
        if (retryCount > maxRetryRounds) {
            // 多轮全部候选失败：很可能是上游本身没有可用流（而非暂时断网），停下并给出明确提示，避免一直“重试中…”
            retryJob?.cancel()
            retryJob = null
            bufferWatch?.cancel()
            val st = currentStation ?: return
            tuneNoiseHold = false
            holdMuted = false
            switchTargetLoaded = false
            AudioSpectrum.setMainTapSuppressed(false)
            cancelVolumeRamp()
            runCatching { c.volume = effectiveBaseVolume() }
            _ui.update {
                it.copy(
                    playback = Playback.ERROR,
                    playbackNote = "该台暂无可用直播流（$reason）",
                )
            }
            syncTuneNoise()
            messages.tryEmit("无法播放「${st.name}」：多次重试仍失败，该台可能暂无可用直播流")
            return
        }
        val waitMs = minOf(2000L * retryCount, 10_000L)
        _ui.update {
            it.copy(
                playback = Playback.LOADING,
                playbackNote = "$reason · 第 ${retryCount} 次重试中…",
            )
        }
        retryJob?.cancel()
        retryJob = viewModelScope.launch {
            delay(waitMs)
            if (run != playRun) return@launch
            // 用户已暂停 / 停止（playWhenReady=false）则不再重试，并把 UI 从“重试中”恢复为已暂停
            if (c.playWhenReady == false) {
                _ui.update { if (it.playback == Playback.LOADING) it.copy(playback = Playback.PAUSED, playbackNote = "") else it }
                return@launch
            }
            candIdx = (candIdx + 1) % cands.size
            playCandidate(candIdx)
        }
    }

    /** 取流失败（网络异常）时的兜底重试：2s→4s…（上限 10s）反复尝试，直到取到地址或被用户暂停 / 切台 */
    private fun scheduleFetchRetry(st: Station, run: Int) {
        val c = controller ?: return
        if (_ui.value.playback == Playback.PAUSED) return // 用户已暂停：不把 UI 改回“重试中”
        watchdog?.cancel()
        fetchRetryCount++
        val waitMs = minOf(2000L * fetchRetryCount, 10_000L)
        _ui.update {
            it.copy(
                playback = Playback.LOADING,
                playbackNote = "取流失败 · 第 ${fetchRetryCount} 次重试中…",
            )
        }
        fetchRetryJob?.cancel()
        fetchRetryJob = viewModelScope.launch {
            delay(waitMs)
            if (run != playRun) return@launch
            if (c.playWhenReady == false) {
                _ui.update { if (it.playback == Playback.LOADING) it.copy(playback = Playback.PAUSED, playbackNote = "") else it }
                return@launch
            }
            fetchStreamThenPlay(st)
        }
    }

    /** 播放恢复成功：清空重试计数 */
    private fun resetRetry() {
        retryJob?.cancel()
        retryJob = null
        retryCount = 0
        fetchRetryJob?.cancel()
        fetchRetryJob = null
        fetchRetryCount = 0
    }

    /**
     * 选台并播放（直接用本地已保存的线路，不联网；要更新地址请手动「同步线路」）。
     * @param from 点击播放时所在的列表：作为「播放队列」记下（像音乐软件：点了哪个列表里的台，上下台就在那个列表内循环）；
     *             为空（程序内部续播/重试/切台等）则保持原播放队列不变。
     */
    fun play(st: Station, from: List<Station>? = null) {
        // 切到别的电台：先结束当前录制（保存已录部分），避免旧台被静音后的 PCM 混进新录音
        if (isRecordingNow() && currentStation?.id != st.id) stopRecording()
        if (from != null && from.isNotEmpty()) {
            val ids = from.map { it.id }.filter { it.isNotBlank() }
            applyPlayQueue(if (st.id in ids) ids else listOf(st.id) + ids, anchorId = st.id)
        }
        candToken++
        playlist = null
        playlistFailStreak = 0
        pendingMediaStation = null
        playRun++          // 作废上一台残留的 watchdog/arm 计时
        watchdog?.cancel()
        bufferWatch?.cancel()
        lastFailedUrl = null
        lastFailedStation = null
        // 没听过的台（不在最近记录里、从未同步过源）→ 播起来后自动获取全部源并测速，选最快源
        val unheard = st.id !in store.recent && st.id !in autoFetched && st.syncAt <= 0L &&
            !st.id.startsWith("yt-") && !st.id.startsWith("xm-") &&
            !PlaylistResolver.looksLikePlaylist(st.url)
        // 最近播放记录
        store.recent.remove(st.id)
        store.recent.add(0, st.id)
        while (store.recent.size > 20) store.recent.removeAt(store.recent.size - 1)
        store.last = st.id
        scheduleSave()
        val sameStation = currentStation?.id == st.id
        currentStation = st
        resetRetry()
        _ui.update { it.copy(current = st, playback = Playback.LOADING, playbackNote = "", recent = store.recent.toList()) }
        // 换台过渡：开启调频沙沙声时点击即开始「旧台淡出 + 沙沙淡入」交叉衔接（不等取流/测速）
        startTuneNoiseSwitch()
        // 通知控制台兜底切台队列同步为当前播放队列（点播所在列表）/ 本地队列
        updateQueue()
        // 点击/切换该台时强制刷新当前节目（写回节目缓存）；内部同台重播/续播沿用缓存 TTL
        refreshNowProgram(st, force = from != null || !sameStation)
        PlaybackService.refreshFavButton()
        val c = controller
        if (c == null) {
            pendingStation = st
            if (unheard && st.candidates.isNotEmpty()) autoFetchFastest(st)
            return
        }
        reallyPlay(st)
        if (unheard && st.candidates.isNotEmpty()) autoFetchFastest(st)
    }

    private fun reallyPlay(st: Station) {
        // 喜马拉雅直播台（id = xm-{ID}）：实时取详情里最新 HLS（aac64/aac24/ts）→ 测速 → 最快起播
        if (st.id.startsWith("xm-")) {
            playRun++
            watchdog?.cancel()
            _ui.update { it.copy(playback = Playback.LOADING, playbackNote = "正在获取喜马拉雅流…") }
            viewModelScope.launch {
                val token = ++candToken
                val ys: List<String> = runCatching { XimalayaApi.urlsForId(st.id.removePrefix("xm-")) }.getOrDefault(emptyList<String>())
                if (token != candToken || currentStation?.id != st.id) return@launch
                if (_ui.value.playback == Playback.PAUSED) return@launch
                android.util.Log.e("PlaySrc", "xm stream for " + st.name + " -> " + ys.joinToString(" | ") { it.take(70) })
                if (ys.isNotEmpty()) {
                    // 首播探测加超时：极端慢源/排队不无限等，超时直接用接口给的顺序起播（保持原顺序容错）
                    val ranked = withTimeoutOrNull(12_000) { rankBySpeed(ys) } ?: emptyList()
                    // 测速期间用户可能切台/暂停：二次校验，防旧请求覆盖新播放（与 yt- 分支一致）
                    if (token != candToken || currentStation?.id != st.id) return@launch
                    if (_ui.value.playback == Playback.PAUSED) return@launch
                    val primary = if (ranked.isEmpty()) ys.first() else (pickBest(ranked) ?: ranked.first()).url
                    val rest = if (ranked.isEmpty()) ys.filter { it != primary } else ranked.map { it.url }.filter { it != primary }
                    cands = (listOf(primary) + rest + st.candidates)
                        .filter { it.startsWith("http") }.distinct().take(16)
                    candIdx = 0
                    playRun++
                    playCandidate(0)
                } else {
                    cands = st.candidates
                    if (cands.isEmpty()) fetchStreamThenPlay(st) else {
                        candIdx = 0; playRun++; playCandidate(0)
                    }
                }
            }
            return
        }
        // 云听目录台（id = yt-{ID}）：直接按云听 ID 实时取多路流（带时效 token）→ 测速 → 最快起播
        if (st.id.startsWith("yt-")) {
            playRun++
            watchdog?.cancel()
            _ui.update { it.copy(playback = Playback.LOADING, playbackNote = "正在获取云听流…") }
            viewModelScope.launch {
                val token = ++candToken
                val ys = runCatching { YunTingApi.urlsForId(st.id.removePrefix("yt-")) }.getOrDefault(emptyList())
                if (token != candToken || currentStation?.id != st.id) return@launch
                if (_ui.value.playback == Playback.PAUSED) return@launch // 期间用户暂停：不要自动续播
                android.util.Log.e("PlaySrc", "yt stream for " + st.name + " -> " + ys.joinToString(" | ") { it.take(70) })
                if (ys.isNotEmpty()) {
                    // 首播探测超时兜底：超时直接用云听返回的顺序起播，避免界面长期停在“正在获取云听流…”
                    val ranked = withTimeoutOrNull(12_000) { rankBySpeed(ys) } ?: emptyList()
                    val primary = if (ranked.isEmpty()) ys.first() else (pickBest(ranked) ?: ranked.first()).url
                    val rest = if (ranked.isEmpty()) ys.filter { it != primary } else ranked.map { it.url }.filter { it != primary }
                    if (token != candToken || currentStation?.id != st.id) return@launch
                    if (_ui.value.playback == Playback.PAUSED) return@launch
                    cands = ((listOf(primary) + rest) + st.candidates + (StreamStore.get(application, "cn:" + st.id)?.let { listOf(it.url) + it.alts } ?: emptyList()))
                        .filter { it.startsWith("http") }.distinct().take(16)
                    candIdx = 0
                    playRun++
                    playCandidate(0)
                } else {
                    // 云听没拿到：回退旧流程
                    cands = st.candidates
                    if (cands.isEmpty()) fetchStreamThenPlay(st) else {
                        candIdx = 0; playRun++; playCandidate(0)
                    }
                }
            }
            return
        }
        // 播单电台（专辑 / 播客 RSS / 蜻蜓频道页链接）：解析成曲目播单后按顺序播放（一曲播完自动下一首）
        if (PlaylistResolver.looksLikePlaylist(st.url)) {
            playPlaylistStation(st)
            return
        }
        // 国内台：第一次播放时去 RoamDial 取一次链接并存本地（之后直接用本地/内置地址）
        if (!st.world && !st.id.startsWith("g-")) {
            val key = "cn:" + st.id
            val cached = StreamStore.get(application, key)
            if (cached != null) {
                val list = (st.candidates + listOf(cached.url) + cached.alts).distinct()
                    .filter { it.startsWith("http") }.take(16)
                cands = list.ifEmpty { st.candidates }
            } else {
                cands = st.candidates
                fetchAndStoreCn(st, key)
            }
        } else {
            cands = st.candidates
        }
        // 没有内置流地址（全球目录里的台、或内置库缺地址的台）：
        // 不能直接报错，先自动去取一次流地址再播
        if (cands.isEmpty()) {
            fetchStreamThenPlay(st)
            return
        }
        candIdx = 0
        playRun++
        playCandidate(0)
    }

    /**
     * 点击时没有流地址 → 自动获取后播放。
     *  - 全球目录的台（id = g-rd-xxx）：按目录 id 走 /api/stations/{id}，取到存本地
     *  - 内置库缺地址的台：按台名去 RoamDial 查一次
     */
    private fun fetchStreamThenPlay(st: Station) {
        if (_ui.value.playback == Playback.PAUSED) return // 用户已暂停：不要因联网取流回来自动起播
        val run = ++playRun
        candToken++
        val token = candToken
        autoFetched.add(st.id)
        _ui.update { it.copy(playback = Playback.LOADING, playbackNote = "正在获取全部源并测速…") }
        viewModelScope.launch {
            // 与首次自动测速同一套：多渠道获取 → 并发测速（带实测 kbps）→ 带宽余量优先选主源并保存
            val urls = runCatching { fetchMultiSources(st) }.getOrNull().orEmpty()
            if (run != playRun || currentStation?.id != st.id || token != candToken) return@launch
            if (_ui.value.playback == Playback.PAUSED) return@launch
            if (urls.isEmpty()) {
                scheduleFetchRetry(st, run)
                return@launch
            }
            // 测速加超时兜底：极端慢源/队列拥挤时不无限等待；超时直接用渠道顺序第一个地址起播，不把未测速结果写入 syncAt
            val ranked = withTimeoutOrNull(12_000) { rankBySpeed(urls) }
            if (run != playRun || currentStation?.id != st.id || token != candToken) return@launch
            if (_ui.value.playback == Playback.PAUSED) return@launch
            if (ranked == null) {
                val quick = urls.map { it.trim() }.filter { it.startsWith("http") }.distinct().take(16)
                if (quick.isEmpty()) {
                    scheduleFetchRetry(st, run)
                    return@launch
                }
                cands = quick
                candIdx = 0
                playCandidate(0)
                return@launch
            }
            val best = pickBest(ranked) ?: ranked.first()
            val ordered = ranked.map { it.url }
            val primary = best.url
            val alts = ordered.filter { it != primary }.take(16)
            val cur = station(st.id) ?: st
            val nowTs = System.currentTimeMillis()
            writeStationSources(cur, primary, alts, manual = false, syncAt = nowTs, syncFrom = "自动测速")
            patchStationInState(cur.copy(url = primary, alts = alts, edited = false, syncAt = nowTs))
            fetchRetryCount = 0
            // 主源放第一位：旧代码直接播 ordered[0]（按测速排序的第一条），可能与 pickBest 选出的主源不一致（如云听优先/音质优先）
            cands = (listOf(primary) + alts).distinct().take(16)
            candIdx = 0
            playCandidate(0)
        }
    }

    /** 后台为国内台取一次链接并存本地（不阻塞起播；失败就用内置地址） */
    private fun fetchAndStoreCn(st: Station, key: String) {
        if (st.edited) return
        viewModelScope.launch {
            runCatching { StreamStore.resolveLegacy(application, key, st) }
        }
    }

    private var candToken = 0

    /** 播单电台会话（专辑 / 播客 RSS / 蜻蜓频道）：按曲目顺序播放，一曲播完自动下一首，播完循环 */
    private class PlaylistSession(val stationId: String, val tracks: List<PlaylistTrack>, var index: Int)
    private var playlist: PlaylistSession? = null
    private var playlistFailStreak = 0
    private val MAX_PLAYLIST_TRACK_FAILS = 3

    /** 播单电台：解析链接 → 曲目列表（内存+磁盘缓存 6h）→ 从第一首开始播放；解析失败给出明确原因 */
    private fun playPlaylistStation(st: Station) {
        playRun++
        watchdog?.cancel()
        bufferWatch?.cancel()
        _ui.update { it.copy(playback = Playback.LOADING, playbackNote = "正在解析播单…") }
        viewModelScope.launch {
            val token = ++candToken
            val res = PlaylistResolver.resolve(application, st.url)
            if (token != candToken || currentStation?.id != st.id) return@launch
            if (_ui.value.playback == Playback.PAUSED) return@launch
            if (res.tracks.isEmpty()) {
                val why = res.error.ifBlank { "该链接无法解析为播单" }
                // 与既有「无可用线路」失败分支一致：结束切台过渡声、恢复音量/频谱抑制、清看门狗与缓冲看门狗
                watchdog?.cancel()
                bufferWatch?.cancel()
                tuneNoiseHold = false
                holdMuted = false
                switchTargetLoaded = false
                AudioSpectrum.setMainTapSuppressed(false)
                cancelVolumeRamp()
                runCatching { controller?.volume = effectiveBaseVolume() }
                _ui.update { it.copy(playback = Playback.ERROR, playbackNote = why) }
                syncTuneNoise()
                messages.tryEmit("无法播放「${st.name}」：$why")
                return@launch
            }
            playlist = PlaylistSession(st.id, res.tracks, 0)
            playlistFailStreak = 0
            playPlaylistTrack(0)
        }
    }

    /** 播放播单中的第 i 首（越界取模循环）；沿用现有候选线路 / 换台过渡 / 看门狗流程 */
    private fun playPlaylistTrack(i: Int) {
        val pl = playlist ?: return
        val st = currentStation ?: return
        if (pl.stationId != st.id || pl.tracks.isEmpty()) return
        val n = pl.tracks.size
        val idx = ((i % n) + n) % n
        pl.index = idx
        val trk = pl.tracks[idx]
        cands = listOf(PlaylistResolver.playableUrl(trk))
        candIdx = 0
        publishPlaylistTrackUi(pl, trk)
        playRun++
        playCandidate(0)
    }

    /** 播单播放时刷新界面当前节目与通知第二行（曲名 + 第 i/n 首） */
    private fun publishPlaylistTrackUi(pl: PlaylistSession, trk: PlaylistTrack) {
        val title = trk.title.take(80)
        val sub = "播单 ${pl.index + 1}/${pl.tracks.size}"
        _ui.update { s ->
            if (s.nowProgram == title && s.nowProgramTime == sub && s.nowProgStart == -1 && s.nowProgEnd == -1) s
            else s.copy(nowProgram = title, nowProgramTime = sub, nowProgStart = -1, nowProgEnd = -1)
        }
        PlaybackService.updateProgramText("播单：$title · ${pl.index + 1}/${pl.tracks.size}")
    }

    private fun playCandidate(i: Int) {
        val c = controller ?: return
        val st = currentStation ?: return
        // 用户已暂停：不要因超时/网络/错误切源把音乐又强行拉起来，也不要改 LOADING 下的状态
        if (_ui.value.playback == Playback.PAUSED && c.playWhenReady == false) return
        if (i >= cands.size) {
            _ui.update { it.copy(playback = Playback.ERROR, playbackNote = "线路均不可用") }
            clearSwitchNoiseHold()
            return
        }
        val token = ++candToken
        candIdx = i
        _ui.update { it.copy(playback = Playback.LOADING, playbackNote = if (i == 0) "" else "尝试备用线路 $i") }
        val plNow = playlist?.takeIf { it.stationId == st.id }
        // 播单曲目：每次起播重新生成真实地址（蜻蜓等带时效签名的地址不缓存）
        val url = if (plNow != null && i == 0 && plNow.index in plNow.tracks.indices) {
            PlaylistResolver.playableUrl(plNow.tracks[plNow.index]).also { cands = listOf(it) }
        } else cands[i]
        viewModelScope.launch {
            // 标准后缀立即返回；无扩展名直播流（如 /01、/320k）探测一次真实格式再起播
            val mime = StreamProbe.resolveMime(url)
            // 台标封面：首次无缓存时最多等 800ms（等不到就用主题波形封面，不再事后 replaceMediaItem 重建流导致短暂卡顿）
            if (StationIcon.cachedArtworkBytes(st.name, st.id) == null) {
                kotlinx.coroutines.withTimeoutOrNull(800L) {
                    runCatching { StationIcon.load(st.name, st.prov, st.id) }
                }
            }
            if (token != candToken || currentStation?.id != st.id || candIdx != i) return@launch
            if (_ui.value.playback == Playback.PAUSED) return@launch // 期间用户暂停：不要自动续播
            val cc = controller ?: return@launch
            val meta = buildMeta(st, plNow?.tracks?.getOrNull(plNow.index)?.title)
            android.util.Log.e("PlaySrc", "play cand=" + i + "/" + cands.size + " mime=" + mime + " url=" + url.take(110))
            val item = MediaItem.Builder()
                .setUri(url)
                .setMediaId(st.id)
                .setMediaMetadata(meta)
                .apply { if (mime != null) setMimeType(mime) }
                .build()
            // 换台淡出：开启调频沙沙声时，淡出与沙沙淡入已在 play() 点击瞬间开始（交叉衔接），这里不再重复渐隐；
            // 关闭沙沙声时保留原方案：旧台此刻还在出声 → 先用约 120ms 渐隐到 0 再换流；新流开头由 AudioFxProcessor 约 200ms 淡入
            val fadeEpoch = volumeEpoch
            if (!AudioFx.tuneNoiseEnabled && cc.isPlaying && cc.volume > 0.01f) {
                val from = cc.volume
                for (step in 1..SWITCH_FADE_OUT_STEPS) {
                    if (token != candToken || currentStation?.id != st.id || candIdx != i) {
                        runCatching { cc.volume = effectiveBaseVolume() }
                        return@launch
                    }
                    val pb = _ui.value.playback
                    if (pb == Playback.PAUSED || pb == Playback.IDLE || pb == Playback.ERROR) {
                        runCatching { cc.volume = effectiveBaseVolume() }
                        return@launch
                    }
                    if (fadeEpoch != volumeEpoch) break // 用户刚调音量/睡眠渐隐介入：让位，不改写音量
                    runCatching { cc.volume = from * AudioFxMath.fadeOutGain(step, SWITCH_FADE_OUT_STEPS) }
                    if (step < SWITCH_FADE_OUT_STEPS) delay(SWITCH_FADE_OUT_STEP_MS)
                }
                if (token != candToken || currentStation?.id != st.id || candIdx != i) {
                    runCatching { cc.volume = effectiveBaseVolume() }
                    return@launch
                }
                val pb2 = _ui.value.playback
                if (pb2 == Playback.PAUSED || pb2 == Playback.IDLE || pb2 == Playback.ERROR) {
                    runCatching { cc.volume = effectiveBaseVolume() }
                    return@launch
                }
            }
            // 开启调频沙沙声时：等旧台→沙沙的交叉淡出走完（≤110ms）再换流，避免旧台被中途硬切；期间若有新切台/暂停则退出
            if (AudioFx.tuneNoiseEnabled && tuneNoiseHold && volumeRampJob?.isActive == true) {
                val job = volumeRampJob
                if (job != null) {
                    try {
                        job.join()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    }
                }
                if (token != candToken || currentStation?.id != st.id || candIdx != i) return@launch
                val pb3 = _ui.value.playback
                if (pb3 == Playback.PAUSED || pb3 == Playback.IDLE || pb3 == Playback.ERROR) return@launch
            }
            cancelVolumeRamp()
            runCatching {
                cc.setMediaItem(item)
                switchTargetLoaded = true
                holdMuted = false
                AudioSpectrum.setMainTapSuppressed(false)
                cc.prepare()
                cc.play()
                cc.volume = effectiveBaseVolume()
            }.onFailure {
                _ui.update { s -> s.copy(playback = Playback.ERROR, playbackNote = "播放器调用失败") }
                clearSwitchNoiseHold()
            }
            armWatchdog(playRun)
            syncTuneNoise()
        }
    }

    /**
     * 播放项元数据：标题/副标题 + 通知与控制台需要的扩展字段（波段、频率、当前主题）。
     * 播单电台（[trackTitle] 非空）时标题用当前曲名、副标题用台名。
     */
    private fun buildMeta(st: Station, trackTitle: String? = null): MediaMetadata = MediaMetadata.Builder()
        .setTitle(trackTitle?.trim()?.takeIf { it.isNotEmpty() } ?: st.name)
        .setArtist(if (trackTitle.isNullOrBlank()) artistOf(st) else st.name)
        .apply {
            // 有台标的台：通知 / 原子岛 / 锁屏封面用台标；无台标回退主题波形封面
            val logoBytes = StationIcon.cachedArtworkBytes(st.name, st.id)
            if (logoBytes != null) {
                setArtworkData(logoBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            } else {
                artworkBytes(store.theme)?.let { bytes ->
                    setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                }
            }
        }
        .setExtras(Bundle().apply {
            putString("theme", store.theme)
            putString("band", StationFmt.bandOf(st))
            putString("freq", StationFmt.freqText(st))
        })
        .build()


    /** 用户手动设置电台图标（本地图片/网络图片均可）：立即生效于列表与通知/灵动岛封面 */
    fun setStationIcon(st: Station, bmp: android.graphics.Bitmap) {
        StationIcon.setCustom(st.id, st.name, bmp)
        messages.tryEmit("已更新「${st.name}」的电台图标")
        if (currentStation?.id == st.id) runCatching { refreshMediaMetadata() }
    }

    /** 恢复自动台标（删除自定义图标，重新按名匹配 fanmingming/live 图标库 / RB favicon） */
    fun clearStationIcon(st: Station) {
        StationIcon.clearCustom(st.id, st.name)
        messages.tryEmit("已恢复「${st.name}」的自动台标")
        if (currentStation?.id == st.id) {
            viewModelScope.launch {
                val bmp = runCatching { StationIcon.load(st.name, st.prov, st.id) }.getOrNull()
                if (bmp != null && currentStation?.id == st.id) runCatching { refreshMediaMetadata() }
            }
        }
    }

    // ============================================================ 线路 / 主源管理

    private fun writeStationSources(
        st: Station, newUrl: String, newAlts: List<String>, manual: Boolean = false,
        syncAt: Long? = null, syncFrom: String? = null,
    ) {
        if (st.custom) {
            val i = store.custom.indexOfFirst { it.id == st.id }
            if (i >= 0) {
                val cur = store.custom[i]
                store.custom[i] = cur.copy(
                    url = newUrl, alts = newAlts,
                    syncAt = syncAt ?: cur.syncAt,
                    syncFrom = syncFrom ?: cur.syncFrom,
                )
            }
        } else {
            val prev = store.overrides[st.id]
            store.overrides[st.id] = Override(
                url = newUrl,
                alts = newAlts,
                name = prev?.name,
                cat = prev?.cat,
                freq = prev?.freq,
                // 自动获取/切换的源不算手动修改（不标「已自定义」）；只有手动输入地址才置 manual
                synced = !manual,
                syncAt = syncAt ?: prev?.syncAt,
                syncFrom = syncFrom ?: prev?.syncFrom,
                manual = manual,
            )
        }
        store.save()
    }

    /** 把某个源设为主源（其余保留为备用），并立即用新主源重播当前台 */
    fun setPrimarySource(st: Station, url: String) {
        val u = url.trim()
        if (!u.startsWith("http://") && !u.startsWith("https://")) return
        val cur = station(st.id) ?: st
        val all = (listOf(cur.url) + cur.alts).map { it.trim() }.filter { it.startsWith("http") }.distinct()
        if (u !in all) return
        if (cur.url == u) return
        val newAlts = all.filter { it != u }.take(16)
        writeStationSources(cur, u, newAlts)
        bufferStrikes.remove(cur.id)
        bufferWatch?.cancel()
        refresh()
        _ui.update { it.copy(bufferWarn = it.bufferWarn - cur.id) }
        messages.tryEmit("已把该源设为主源并保存")
        if (_ui.value.current?.id == cur.id) {
            station(cur.id)?.let { play(it) }
        }
    }

    /** 给电台追加一个源（加入备用列表） */
    fun addSourceToStation(st: Station, url: String) {
        val u = url.trim()
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            messages.tryEmit("请输入 http(s) 开头的流地址")
            return
        }
        val cur = station(st.id) ?: st
        val all = (listOf(cur.url) + cur.alts).map { it.trim() }.filter { it.startsWith("http") }.distinct()
        if (u in all) {
            messages.tryEmit("这个源已经在列表里了")
            return
        }
        writeStationSources(cur, cur.url, (all - cur.url + u).take(16), manual = true)
        refresh()
        messages.tryEmit("已添加源（可在列表里设为主源）")
    }

    /**
     * 重新获取多个源（挂起版，供线路弹层等待后刷新列表）。
     * 复用「自动换源」同一套 fetchFreshUrls（全球台按目录 id 直取，其余按台名查 RoamDial），
     * 能拿到全部候选流地址；探测选出可用主源，其余存为备用，最多 16 个。
     */
    /**
     * 获取多个源（多渠道，按优先级）：
     *  渠道 1 Radio Browser（radio-browser.info 多镜像，优先）：按台名搜索，合并相近台的 url_resolved
     *  渠道 2 GitHub Radio Playlists（AlonDrilich + popocoding，按国家 m3u）
     *  渠道 2.5 央广卫星 CDN（satellitepull.cnr.cn，150 个地方电台编码表）
     *  渠道 2.6 CCSH/IPTV（每日更新 live.m3u，只取音频类 CDN：喜马拉雅 xmcdn、satellitepull、qtfm 等）
     *  渠道 2.7 云听（ytapi.radio.cn 实时接口，699 个台 ID 映射，返回带时效 token 的 HLS/MP3）
     *  渠道 3 RoamDial：合并同台多条记录的全部 streams
     *  渠道 4 本台已有候选 + StreamStore 缓存兜底
     * 去重后最多 16 条。
     */
    private suspend fun fetchMultiSources(st: Station): List<String> {
        // 播单电台（专辑/播客 RSS/蜻蜓频道页）：链接本身是播单源而非直播流，禁止被“同步线路 / 重新获取源 / 自动选源”
        // 按台名匹配成直播流并覆盖电台地址（会丢失播单链接）
        if (PlaylistResolver.looksLikePlaylist(st.url)) return emptyList()
        val out = LinkedHashSet<String>()
        // 云听自有台（id = yt-{云听ID}）：直接按 ID 实时取流（默认主源优先）
        if (st.id.startsWith("yt-")) {
            runCatching { YunTingApi.urlsForId(st.id.removePrefix("yt-")).forEach { u -> out.add(u.trim()) } }
        }
        // 喜马拉雅台（id = xm-{radioId}）：按 ID 取详情实时流，避免按台名误匹配云听同名台
        if (st.id.startsWith("xm-")) {
            runCatching { XimalayaApi.urlsForId(st.id.removePrefix("xm-")).forEach { u -> out.add(u.trim()) } }
        }
        val norm = { s: String ->
            s.replace(Regex("[\\(（\\[【][^\\)）\\]】]*[\\)）\\]】]"), "")
                .replace(Regex("\\s+"), "").lowercase(Locale.US)
        }
        val base = norm(st.name)
        val queries = LinkedHashSet<String>()
        queries.add(st.name)
        queries.add(st.name.replace("（HLS）", "").replace("(HLS)", "").trim())
        val cc = when {
            st.prov == "cn" -> "CN"
            st.prov.length == 2 -> st.prov.uppercase(Locale.US)
            else -> ""
        }

        // 渠道 1：Radio Browser（多镜像，优先）——按台名查询，对任何 id 形态（含 g-rd- 本地台）都执行
        run {
            runCatching {
                var added = false
                for (q in queries) {
                    if (added) break
                    val list = RadioBrowserApi.search(q, cc, "", 25)
                        .ifEmpty { if (cc.isNotEmpty()) RadioBrowserApi.search(q, "", "", 25) else emptyList() }
                    val matched = list.filter { g ->
                        val n = norm(g.name)
                        n.isNotEmpty() && base.isNotEmpty() && (n.contains(base) || base.contains(n))
                    }.take(8)
                    for (g in matched) {
                        if (g.urlResolved.startsWith("http") && out.add(g.urlResolved.trim())) added = true
                    }
                }
            }
        }

        // 渠道 2：GitHub Radio Playlists（AlonDrilich/radio-playlists，按国家 m3u）
        run {
            runCatching {
                val table = RadioPlaylistsM3u.load(if (cc.isNotEmpty()) cc else "CN")
                if (table.isNotEmpty()) {
                    val matched = table.filter { (n, _) ->
                        val nn = norm(n)
                        nn.isNotEmpty() && base.isNotEmpty() && (nn == base || nn.contains(base) || base.contains(nn))
                    }
                    matched.sortedByDescending { norm(it.first) == base }.take(8)
                        .forEach { (_, u) -> if (u.startsWith("http")) out.add(u.trim()) }
                }
            }
        }

        // 渠道 2.5：央广卫星 CDN（satellitepull.cnr.cn 地方台直播，150 个省市电台编码表）
        if (!st.world) {
            runCatching {
                CnrSatellite.urlsFor(st.name).forEach { u -> if (out.add(u.trim())) { /* added */ } }
            }
        }

        // 渠道 2.6：CCSH/IPTV（GitHub 每日更新，含喜马拉雅 xmcdn / 央广卫星 / 蜴蜓等电台音频源）
        if (!st.world) {
            runCatching {
                CcshIptv.urlsFor(st.name).forEach { u -> out.add(u.trim()) }
            }
        }

        // 渠道 2.7：云听（radio.cn 实时接口，worker/radio.m3u 699 个台的 ID 映射；返回 token 化 HLS/MP3 长效地址）
        if (!st.world) {
            runCatching {
                YunTingApi.urlsFor(st.name).forEach { u -> out.add(u.trim()) }
            }
        }

        // 渠道 3：RoamDial（合并同台多条记录的全部 streams）
        if (st.id.startsWith("g-rd-") && st.world) {
            // 真正的全球台：目录里是 id 直取，没有名字搜索
            runCatching { fetchFreshUrls(st) }.getOrNull()?.forEach { if (it.startsWith("http")) out.add(it.trim()) }
        } else {
            for (q in queries) {
                val list = runCatching { RoamDialApi.search(q, cc, "", "", "", 10) }.getOrNull()
                    ?: runCatching { RoamDialApi.search(q, "", "", "", "", 10) }.getOrNull()
                    ?: continue
                if (list.isEmpty()) continue
                val matched = list.filter { g ->
                    val n = norm(g.name)
                    n.isNotEmpty() && base.isNotEmpty() && (n.contains(base) || base.contains(n))
                }.take(8)
                if (matched.isEmpty()) continue
                for (g in matched) {
                    val streams = runCatching { RoamDialApi.streams(g.id) }.getOrNull().orEmpty()
                        .filter { it.url.startsWith("http") }
                        .sortedWith(compareBy<GlobalStream>({ if (it.ok) 0 else 1 }, { if (it.https) 0 else 1 }, { -it.br }))
                    streams.forEach { out.add(it.url.trim()) }
                }
                if (out.isNotEmpty()) break
            }
        }

        // 渠道 4：已有候选兜底
        st.candidates.forEach { out.add(it.trim()) }
        // 去重：保留 http/https 两种（同 host 的 http 与 https 可能是不同 CDN/限速策略，
        // 如福州新闻广播的蜴蜓 https 被限速到实时、http 反而更快）；仅去除完全相同 URL
        return out.map { it.trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .distinct().take(16)
    }

    /**
     * 换源成功（STATE_READY）后：把刚才播放失败的源降级到备用列表最后（主源改为当前能播的源并保存），
     * 避免“测速最快但放不了”的源下次又被当主源。
     */
    private fun demoteFailedSourceOnReady() {
        val failed = lastFailedUrl ?: return
        val curUrl = cands.getOrNull(candIdx) ?: return
        val st = currentStation ?: return
        if (lastFailedStation != st.id || curUrl == failed) {
            lastFailedUrl = null
            lastFailedStation = null
            return
        }
        lastFailedUrl = null
        lastFailedStation = null
        val target = station(st.id) ?: st
        // 播单电台：当前曲目地址是每次起播实时生成的一次性签名/临时地址，绝不能写回电台主源（否则播单链接被覆盖丢失）
        if (playlist?.stationId == st.id || PlaylistResolver.looksLikePlaylist(target.url)) return
        // 把失败源从候选列表里排除后再追加到末尾（确保真的降级，而不只是 distinct 保留原位）
        val others = target.candidates.filter { it != curUrl && it != failed }
        val alts = (others + failed).filter { it != curUrl && it.startsWith("http") }.distinct().take(16)
        val nowTs = System.currentTimeMillis()
        writeStationSources(target, curUrl, alts, manual = false, syncAt = nowTs)
        val patched = target.copy(url = curUrl, alts = alts, edited = false, syncAt = nowTs)
        patchStationInState(patched)
        messages.tryEmit("已自动切到可用源并调整为默认主源")
    }

    /** 仅替换状态里某一个台的对象（不重建全量目录，避免主线程卡顿）；索引与 UiState 同锁成对更新 */
    private fun patchStationInState(st: Station) {
        synchronized(indexLock) {
            _ui.update { s ->
                s.copy(
                    all = s.all.map { if (it.id == st.id) st else it },
                    visible = s.visible.map { if (it.id == st.id) st else it },
                    custom = s.custom.map { if (it.id == st.id) st else it },
                    current = if (s.current?.id == st.id) st else s.current,
                )
            }
            // id→台 索引单条更新（不再重建 5 万台 Map）；持锁期间 refresh 不会替换 Map
            (allIndex as? java.util.concurrent.ConcurrentHashMap<String, Station>)?.let { it[st.id] = st }
        }
        if (currentStation?.id == st.id) currentStation = st
    }

    data class SpeedRank(val url: String, val ok: Boolean, val ms: Long, val kbps: Int, val bitrate: Int = 0)

    /** 带宽余量倍数：实测吞吐 ÷ 源码率（码率未知按 UNKNOWN_BITRATE_KBPS 估算）。≥ SAFE_LINK_RATIO 才算“扛得住” */
    private fun linkRatio(r: SpeedRank): Float {
        if (!r.ok) return 0f
        val need = (if (r.bitrate > 0) r.bitrate else UNKNOWN_BITRATE_KBPS).coerceAtLeast(1)
        return r.kbps.toFloat() / need
    }

    /** 音质排序用码率：未知码率按 UNKNOWN_BITRATE_KBPS 参与排序，不再用 0 把未知源压到末位 */
    private fun qualityBitrate(r: SpeedRank): Int =
        if (r.bitrate > 0) r.bitrate else UNKNOWN_BITRATE_KBPS

    /** 带宽充足时的音质优先排序：源码率高 → 余量大 → 吞吐高 → 延迟低 */
    private fun qualityOrder(list: List<SpeedRank>): List<SpeedRank> =
        list.sortedWith(
            compareByDescending<SpeedRank> { qualityBitrate(it) }
                .thenByDescending { linkRatio(it) }
                .thenByDescending { it.kbps }
                .thenBy { it.ms }
        )

    /** 带宽紧张时的稳定性优先排序：余量倍数高（最扛得住）→ 吞吐高 → 延迟低 */
    private fun stabilityOrder(list: List<SpeedRank>): List<SpeedRank> =
        list.sortedWith(
            compareByDescending<SpeedRank> { linkRatio(it) }
                .thenByDescending { it.kbps }
                .thenBy { it.ms }
        )

    /** 选中源的测速摘要（提示文案用） */
    private fun speedNote(r: SpeedRank): String {
        val br = if (r.bitrate > 0) "/${r.bitrate}kbps码率" else ""
        return "${r.ms}ms/${r.kbps}kbps$br @${hostOf(r.url)}"
    }

    /**
     * 并发测速：交互/点播（autoFetch/refetch/首播取流/yt/xm）共用 `probeSem(4)`；后台批量（syncStreams/autoFixDead）用 `syncProbeSem(2)`，
     * 互不占用许可，避免后台全量同步拖住用户点击后的首播探测；低带宽下也避免多个探测互相抢带宽把吞吐测低。
     * 取消时显式重抛 CancellationException，不把它当普通探测失败吞掉。
     * 排序（同时是备用源/候选源的切换顺序，与 pickBest 共用同一策略）：
     *   达标云听源（音质序：码率高→余量大→吞吐高→延迟低）→ 其它达标源（同音质序）
     *   → 带宽紧张的可用源（稳定性序：余量倍数高→吞吐高→延迟低）→ 失败源（延迟升序）
     */
    private suspend fun rankBySpeed(urls: List<String>, sync: Boolean = false): List<SpeedRank> = coroutineScope {
        val sem = if (sync) syncProbeSem else probeSem
        val all = urls.map { u ->
            async {
                val r = sem.withPermit {
                    try {
                        LinkProbe.check(u, 5000)
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        null
                    }
                }
                SpeedRank(u, r?.ok == true, r?.ms ?: 99_999L, r?.kbps ?: 0, r?.bitrate ?: 0)
            }
        }.awaitAll()
        val ok = all.filter { it.ok }
        val safe = ok.filter { linkRatio(it) >= SAFE_LINK_RATIO }
        val ytSafe = safe.filter { YunTingApi.isYtUrl(it.url) }
        val otherSafe = safe.filter { !YunTingApi.isYtUrl(it.url) }
        val tight = ok.filter { linkRatio(it) < SAFE_LINK_RATIO }
        qualityOrder(ytSafe) + qualityOrder(otherSafe) + stabilityOrder(tight) + all.filter { !it.ok }.sortedBy { it.ms }
    }

    /**
     * 选主源：rankBySpeed 的排序已编码策略，直接取「第一个可用的」即可（全部失败时用第 1 个）。
     * 策略（低带宽优先不缓冲）：
     *  1) 带宽达标的云听源优先（同云听子集里按音质序：高码率→余量大→吞吐高→延迟低；修复 yt- 台高带宽反而降音质）
     *  2) 带宽充足（余量 ≥ 1.5）的其它源按音质序（源码率高者优先）
     *  3) 带宽紧张（没有余量达标）→ 选余量最高、最扛得住的源（通常低码率流，避免弱网选 128kbps 实时跟不上持续缓冲）
     * 码率未知的源按 UNKNOWN_BITRATE_KBPS 估算参与排序与余量计算（口径统一，不再把未知当 0 排末位）。
     * @param ranked 必须且只能是 [rankBySpeed] 返回的已排序结果（排序即策略，本函数不再二次排序）
     */
    private fun pickBest(ranked: List<SpeedRank>): SpeedRank? {
        if (ranked.isEmpty()) return null
        return ranked.firstOrNull { it.ok } ?: ranked.first()
    }

    private fun hostOf(url: String): String =
        url.substringAfter("://").substringBefore('/').take(46)

    /**
     * 重新获取多个源（挂起版，供线路弹层等待后刷新列表）：
     * 多渠道抓取 → 全部并发测速 → 最快且可用的作为主源，其余按速度排序存备用；结果缓存标记 syncAt。
     */
    suspend fun refetchSources(st: Station): String {
        val target = station(st.id) ?: st
        if (PlaylistResolver.looksLikePlaylist(target.url)) return "播单电台：播放时自动解析曲目，无需同步直播线路"
        val urls = fetchMultiSources(target)
        if (urls.isEmpty()) return "获取失败：未找到可用的源"
        val ranked = rankBySpeed(urls)
        val best = pickBest(ranked) ?: ranked.first()
        val ordered = ranked.map { it.url }
        val primary = best.url
        val alts = ordered.filter { it != primary }.take(16)
        writeStationSources(target, primary, alts, manual = false, syncAt = System.currentTimeMillis(), syncFrom = "多源测速")
        bufferStrikes.remove(target.id)
        bufferWatch?.cancel()
        refresh()
        _ui.update { it.copy(bufferWarn = it.bufferWarn - target.id) }
        val speedMsg = if (best.ok) "选中 ${speedNote(best)}" else "全部超时，暂用第 1 个"
        return "获取成功：共 ${urls.size} 个源，已测速（$speedMsg）"
    }

    private val autoFetched = HashSet<String>()

    /**
     * 首次点击「没听过」的电台：自动获取所有渠道的源 → 并发测速 → 默认使用最快源（若当前播的不是最快源则切过去重播）。
     */
    private fun autoFetchFastest(st: Station) {
        autoFetched.add(st.id)
        viewModelScope.launch {
            messages.tryEmit("首次收听「${st.name}」：正在自动获取全部源并测速…")
            val urls = runCatching { fetchMultiSources(st) }.getOrNull().orEmpty()
            if (urls.isEmpty()) {
                messages.tryEmit("未找到「${st.name}」的可用源，先用当前地址播放")
                return@launch
            }
            val ranked = rankBySpeed(urls)
            val best = pickBest(ranked) ?: ranked.first()
            val ordered = ranked.map { it.url }
            val primary = best.url
            val alts = ordered.filter { it != primary }.take(16)
            val cur = station(st.id) ?: st
            writeStationSources(cur, primary, alts, manual = false, syncAt = System.currentTimeMillis(), syncFrom = "自动测速")
            refresh()
            messages.tryEmit(
                if (best.ok) "已自动选择优质源（${speedNote(best)}，共 ${urls.size} 个源）"
                else "自动测速全部超时，暂用第 1 个源（共 ${urls.size} 个源）"
            )
            // 当前还在播这个台，且正在播的不是最快源 → 切到最快源重播（autoFetched 已记录，不会循环触发）
            if (currentStation?.id == st.id && _ui.value.playback != Playback.PAUSED && controller?.playWhenReady != false) {
                val playing = cands.getOrNull(candIdx)
                if (playing != primary) {
                    station(st.id)?.let { play(it) }
                }
            }
        }
    }

    // ---------- 缓冲卡顿监测：同一台连续卡顿 ≥ 2 次 → 提示更换主源
    private val bufferStrikes = HashMap<String, Int>()
    private var bufferWatch: Job? = null

    private fun watchBuffering() {
        val id = currentStation?.id ?: return
        val run = playRun
        val idx = candIdx
        bufferWatch?.cancel()
        bufferWatch = viewModelScope.launch {
            delay(8_000)
            val c = controller ?: return@launch
            if (run != playRun || idx != candIdx) return@launch
            if (currentStation?.id != id || c.playbackState != Player.STATE_BUFFERING) return@launch
            if (!c.playWhenReady) return@launch // 用户已暂停：不切源不重连
            val n = (bufferStrikes[id] ?: 0) + 1
            bufferStrikes[id] = n
            if (n >= 2) {
                _ui.update { st -> if (st.current?.id == id && id !in st.bufferWarn) st.copy(bufferWarn = st.bufferWarn + id) else st }
            }
            android.util.Log.e("PlaySrc", "buffering >8s url=" + (cands.getOrNull(candIdx) ?: "").take(90) + " cands=" + cands.size)
            if (cands.size > 1) {
                tryNextCandidate("缓冲过久")
            } else {
                // 单源：走退避重试（做暂停保护，不无限轮询）
                scheduleRetry("缓冲过久")
            }
        }
    }

    // ============================================================ 均衡器（EQ）

    fun setEqEnabled(v: Boolean) {
        AudioEq.setEnabled(application, v)
        _ui.update { it.copy(eqEnabled = v) }
    }

    fun setEqPreset(idx: Int) {
        AudioEq.setPreset(application, idx)
        _ui.update { it.copy(eqPreset = idx.coerceIn(0, AudioEq.PRESETS.lastIndex), eqBands = AudioEq.bands(application).toList(), eqEnabled = true) }
        AudioEq.setEnabled(application, true)
    }

    fun setEqBand(index: Int, db: Int) {
        val cur = _ui.value.eqBands.toMutableList()
        if (index !in cur.indices) return
        cur[index] = db.coerceIn(-12, 12)
        val arr = cur.toIntArray()
        AudioEq.setBands(application, arr)
        if (!_ui.value.eqEnabled) AudioEq.setEnabled(application, true)
        _ui.update { it.copy(eqBands = cur.toList(), eqPreset = AudioEq.CUSTOM, eqEnabled = true) }
    }

    // ------------------------------------------------------------ 响度均衡（软件 PCM 处理，实时生效；无需通知服务）

    fun setLoudnessEnabled(v: Boolean) {
        AudioLoudness.setEnabled(application, v)
        _ui.update { it.copy(loudnessEnabled = v) }
    }

    fun setLoudnessLevel(lv: Int) {
        val v = lv.coerceIn(0, 2)
        AudioLoudness.setLevel(application, v)
        _ui.update { it.copy(loudnessLevel = v, loudnessEnabled = true) }
    }

    // ------------------------------------------------------------ 扩展音效（BassBoost / 虚拟环绕声 / 混响；软件 PCM 链，实时生效）

    fun setBassEnabled(v: Boolean) {
        AudioFx.setBassEnabled(application, v)
        _ui.update { it.copy(bassEnabled = v) }
    }

    fun setBassLevel(lv: Int) {
        val v = lv.coerceIn(0, AudioFx.BASS_LABELS.lastIndex)
        AudioFx.setBassLevel(application, v)
        _ui.update { it.copy(bassLevel = v, bassEnabled = true) }
    }

    fun setSurroundEnabled(v: Boolean) {
        AudioFx.setSurroundEnabled(application, v)
        _ui.update { it.copy(surroundEnabled = v) }
    }

    fun setSurroundLevel(lv: Int) {
        val v = lv.coerceIn(0, AudioFx.SURROUND_LABELS.lastIndex)
        AudioFx.setSurroundLevel(application, v)
        _ui.update { it.copy(surroundLevel = v, surroundEnabled = true) }
    }

    fun setReverbEnabled(v: Boolean) {
        AudioFx.setReverbEnabled(application, v)
        _ui.update { it.copy(reverbEnabled = v) }
    }

    fun setReverbPreset(p: Int) {
        val v = p.coerceIn(0, AudioFx.REVERB_LABELS.lastIndex)
        AudioFx.setReverbPreset(application, v)
        _ui.update { it.copy(reverbPreset = v, reverbEnabled = true) }
    }

    /** 切台/缓冲留白的调频沙沙声开关（默认开；关闭后回退为“旧台淡出→静音等待→新台淡入”） */
    fun setTuneNoiseEnabled(v: Boolean) {
        AudioFx.setTuneNoiseEnabled(application, v)
        _ui.update { it.copy(tuneNoiseEnabled = v) }
        if (!v) {
            if (tuneNoiseHold) clearSwitchNoiseHold()
            AudioSpectrum.setMainTapSuppressed(false)
            stopTransitionSound()
        }
    }

    /** 沙沙/过渡声大小（0..1，拖动滑块即时生效；0=静音） */
    fun setTuneNoiseVolume(v: Float) {
        val nv = v.coerceIn(0f, 1f)
        AudioFx.setTuneNoiseVolume(application, nv)
        TuneNoise.setLevel(nv)
        TuneCustomSound.setLevel(nv)
        _ui.update { it.copy(tuneNoiseVolume = nv) }
    }

    /** 沙沙起伏感（0..1，仅默认合成沙沙声；0=平稳） */
    fun setTuneNoiseFlutter(v: Float) {
        val nv = v.coerceIn(0f, 1f)
        AudioFx.setTuneNoiseFlutter(application, nv)
        TuneNoise.setFlutter(nv)
        _ui.update { it.copy(tuneNoiseFlutter = nv) }
    }

    /** 播放中缓冲/中断留白是否补过渡声（默认关：只在切台/换源过渡播放） */
    fun setTuneNoiseOnInterrupt(v: Boolean) {
        AudioFx.setTuneNoiseOnInterrupt(application, v)
        _ui.update { it.copy(tuneNoiseOnInterrupt = v) }
        syncTuneNoise()
    }

    // ============================================================ GitHub 版本更新（管理页「版本更新」）

    /**
     * 点击管理页「版本更新」：检查 GitHub 最新 Release；有新版本自动下载 APK（带进度），
     * 已下载则直接调起安装；当前已是最新则提示。下载完自动尝试打开系统安装器。
     */
    fun checkAndDownloadUpdate(uiContext: android.content.Context? = null) {
        if (_ui.value.updateBusy) return
        updateJob?.cancel()
        updateJob = viewModelScope.launch {
            _ui.update {
                it.copy(
                    updateBusy = true, updateProgress = -1f,
                    updateStatus = "正在检查 GitHub 最新 Release…",
                )
            }
            try {
                val rel = GitHubUpdate.fetchLatest()
                if (rel == null) {
                    // 检查失败但本地已有下载好的安装包：允许离线直接安装（自愈）
                    val ready = _ui.value.updateReadyPath
                    val rf = if (ready.isNotBlank()) java.io.File(ready) else null
                    if (rf != null && rf.isFile) {
                        val tag = _ui.value.updateLatestTag.ifBlank { "安装包" }
                        markUpdateReady(
                            rf,
                            GitHubUpdate.ReleaseInfo(tag, tag, "", "", rf.name, rf.length()),
                            uiContext,
                        )
                        return@launch
                    }
                    updateFail("检查更新失败：无法获取 GitHub Release（网络/仓库/资产异常）")
                    return@launch
                }
                val cur = withContext(Dispatchers.IO) { GitHubUpdate.currentVersion(application) }
                if (!GitHubUpdate.isNewerVersion(rel.tag, cur)) {
                    withContext(Dispatchers.IO) { GitHubUpdate.clearDownloads(application) }
                    _ui.update {
                        it.copy(
                            updateBusy = false, updateProgress = -1f, updateReadyPath = "",
                            updateLatestTag = rel.tag,
                            updateStatus = "已是最新版本 v${cur.ifBlank { "?" }}（GitHub 最新 ${rel.tag}）",
                        )
                    }
                    messages.tryEmit("当前已是最新版本 v$cur")
                    return@launch
                }
                val cached = withContext(Dispatchers.IO) { GitHubUpdate.cachedApk(application, rel) }
                if (cached != null) {
                    markUpdateReady(cached, rel, uiContext)
                    return@launch
                }
                _ui.update {
                    it.copy(
                        updateStatus = "发现新版本 ${rel.tag}" +
                            (if (rel.sizeBytes > 0) "（${fmtBytes(rel.sizeBytes)}）" else "") + "，开始下载…",
                        updateProgress = 0f, updateReadyPath = "",
                    )
                }
                val apk = GitHubUpdate.download(application, rel) { done, total ->
                    val p = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else -1f
                    _ui.update { st ->
                        if (!st.updateBusy) st
                        else st.copy(
                            updateProgress = p,
                            updateStatus = if (p >= 0f) "正在下载 ${rel.tag} · ${(p * 100).toInt()}%" else "正在下载 ${rel.tag}…",
                        )
                    }
                }
                if (apk == null) {
                    updateFail("下载更新失败：请检查网络后重试")
                    return@launch
                }
                markUpdateReady(apk, rel, uiContext)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                updateFail("更新失败：请稍后重试")
            }
        }
    }

    private fun updateFail(msg: String) {
        _ui.update { it.copy(updateBusy = false, updateProgress = -1f, updateStatus = msg) }
        messages.tryEmit(msg)
    }

    private fun markUpdateReady(
        apk: java.io.File,
        rel: GitHubUpdate.ReleaseInfo,
        uiContext: android.content.Context? = null,
    ) {
        val res = GitHubUpdate.launchInstall(uiContext ?: application, apk)
        val note = when (res) {
            GitHubUpdate.InstallResult.LAUNCHED -> "已下载 ${rel.tag}，正在打开系统安装器…"
            GitHubUpdate.InstallResult.NEED_PERMISSION -> "已下载 ${rel.tag}，请允许「安装未知应用」后点击「安装更新」"
            GitHubUpdate.InstallResult.MISSING -> "安装包不完整，请重新检查更新"
            GitHubUpdate.InstallResult.FAILED -> "已下载 ${rel.tag}，点击「安装更新」重试"
        }
        _ui.update {
            it.copy(
                updateBusy = false, updateProgress = 1f,
                updateReadyPath = if (res == GitHubUpdate.InstallResult.MISSING) "" else apk.absolutePath,
                updateLatestTag = rel.tag, updateStatus = note,
            )
        }
        messages.tryEmit(note)
    }

    /** 管理页「版本更新」按钮：检查 GitHub 最新 Release；有新版自动下载；已下载则复核 tag 后调起安装（离线可直接装已有包） */
    fun onUpdateButtonClick(context: android.content.Context) {
        if (_ui.value.updateBusy) return
        checkAndDownloadUpdate(context)
    }

    private fun fmtBytes(b: Long): String =
        if (b >= 1024L * 1024) String.format(java.util.Locale.US, "%.1f MB", b / 1024f / 1024f)
        else if (b >= 1024L) String.format(java.util.Locale.US, "%.0f KB", b / 1024f)
        else "$b B"

    /** 选择自定义过渡声音文件（复制到应用内部存储，替换默认沙沙声；仅本机有效，不随备份/蓝牙同步） */
    fun setCustomTuneSound(uri: android.net.Uri) {
        customSoundJob?.cancel()
        customSoundJob = viewModelScope.launch {
            val res = try {
                withContext(Dispatchers.IO) { copyCustomTuneSound(uri) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (res == null) {
                messages.tryEmit("设置过渡声音失败：请选择常见音频文件（mp3/wav/m4a/aac/ogg/flac，≤32MB）")
                return@launch
            }
            val (fileName, display) = res
            val old = AudioFx.customTuneSoundFile(application)
            AudioFx.setCustomTuneSound(application, fileName, display)
            _ui.update { it.copy(tuneCustomSoundName = display) }
            // 新文件已写入并落库后再删除旧文件；失败时旧配置保持不动
            if (old != null && old.absolutePath != java.io.File(application.filesDir, fileName).absolutePath) {
                runCatching { old.delete() }
            }
            cleanupCustomSoundFiles(keep = fileName)
            messages.tryEmit("已更换过渡声音：$display")
            syncTuneNoise()
        }
    }

    /** 恢复默认调频沙沙声（删除自定义过渡声音文件） */
    fun clearCustomTuneSound() {
        customSoundJob?.cancel() // 取消在途复制，避免清完后被旧任务续写回自定义记录
        customSoundJob = null
        AudioFx.clearCustomTuneSound(application)
        cleanupCustomSoundFiles(keep = null)
        _ui.update { it.copy(tuneCustomSoundName = "") }
        messages.tryEmit("已恢复默认沙沙声")
        syncTuneNoise()
    }

    private suspend fun copyCustomTuneSound(uri: android.net.Uri): Pair<String, String>? {
        val res = application.contentResolver
        var display = ""
        var sizeHint = -1L
        runCatching {
            res.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE),
                null, null, null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    display = c.getString(0).orEmpty()
                    val si = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                    if (si >= 0 && !c.isNull(si)) sizeHint = c.getLong(si)
                }
            }
        }
        if (sizeHint > MAX_CUSTOM_SOUND_BYTES) return null
        val mime = runCatching { res.getType(uri) }.getOrNull().orEmpty()
        val ext = when {
            mime == "audio/mpeg" || mime == "audio/mp3" -> "mp3"
            mime == "audio/mp4" || mime == "audio/m4a" || mime == "audio/x-m4a" -> "m4a"
            mime == "audio/aac" || mime == "audio/x-aac" -> "aac"
            mime == "audio/wav" || mime == "audio/x-wav" || mime == "audio/wave" -> "wav"
            mime == "audio/ogg" || mime == "audio/vorbis" -> "ogg"
            mime == "audio/flac" || mime == "audio/x-flac" -> "flac"
            else -> {
                val e = display.substringAfterLast('.', "").lowercase(java.util.Locale.US)
                if (e in listOf("mp3", "m4a", "aac", "wav", "ogg", "flac", "opus")) e else "mp3"
            }
        }
        // 每次用唯一文件名：替换正在播放的自定义声时路径必变→MediaPlayer 重启读新文件；失败也不动旧文件
        val fileName = "tune_custom_sound_${System.currentTimeMillis()}_${kotlin.random.Random.nextInt(1000, 9999)}.$ext"
        val dst = java.io.File(application.filesDir, fileName)
        val tmp = java.io.File(application.filesDir, "$fileName.tmp")
        var ok = false
        try {
            res.openInputStream(uri)?.use { input ->
                java.io.FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        kotlin.coroutines.coroutineContext.ensureActive() // 重复选择时取消旧复制
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_CUSTOM_SOUND_BYTES) return null // 边读边限，避免先写爆内部存储
                        out.write(buf, 0, n)
                    }
                    out.flush()
                    runCatching { out.fd.sync() }
                }
            } ?: return null
            if (!tmp.isFile || tmp.length() <= 0L) return null
            // 同目录原子改名到唯一目标；不覆盖、不先删旧文件
            if (!tmp.renameTo(dst)) return null
            ok = true
        } finally {
            if (!ok) {
                runCatching { tmp.delete() }
                runCatching { dst.delete() }
            }
        }
        return fileName to display.trim().ifBlank { "自定义过渡声" }
    }

    /** 清理自定义过渡声音残留文件（旧代文件、.tmp），保留当前使用的 fileName */
    private fun cleanupCustomSoundFiles(keep: String?) {
        runCatching {
            application.filesDir.listFiles()?.forEach { f ->
                val n = f.name
                if (n.startsWith("tune_custom_sound") && n != keep) f.delete()
            }
        }
    }

    /** 灵动岛 / 胶囊兼容开关：切换系统 MediaStyle 通知，立即生效 */
    fun setIsland(v: Boolean) {
        if (store.island == v) return
        store.island = v
        store.saveSync()
        // 播放服务以独立布尔键读取（onCreate 时服务可能还没起来）
        application.getSharedPreferences("radio_state", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("island", v).apply()
        refresh()
        PlaybackService.reapplyNotificationStyle(application)
        // 让正在显示的通知立刻用新提供器重建（仅切换 provider 不会主动重发通知）
        runCatching {
            controller?.let { c ->
                val item = c.currentMediaItem
                if (item != null) c.replaceMediaItem(c.currentMediaItemIndex, item.buildUpon().build())
            }
        }
        messages.tryEmit(if (v) "已开启灵动岛 / 胶囊兼容（系统媒体通知）" else "已恢复主题通知")
    }

    /** 通知 / 灵动岛显示的封面：按主题色画一张 256x256 的台标图（无外部资源依赖） */
    private val artworkCache = HashMap<String, ByteArray>()
    private fun artworkBytes(themeKey: String): ByteArray? = runCatching {
        artworkCache[themeKey]?.let { return@runCatching it }
        val th = com.chunlei.radio.theme.AppThemes.of(themeKey)
        val bmp = android.graphics.Bitmap.createBitmap(256, 256, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        val bg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        bg.color = th.bgBase.toArgb()
        cv.drawRect(0f, 0f, 256f, 256f, bg)
        val bar = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        bar.color = th.accent.toArgb()
        val hs = floatArrayOf(64f, 120f, 88f, 150f, 96f, 132f, 72f)
        val gap = 256f / hs.size
        for (i in hs.indices) {
            val x = i * gap + gap * 0.22f
            bar.color = if (i % 2 == 0) th.accent.toArgb() else th.accent2.toArgb()
            cv.drawRoundRect(x, 128f - hs[i] / 2f, x + gap * 0.56f, 128f + hs[i] / 2f, gap * 0.28f, gap * 0.28f, bar)
        }
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        out.toByteArray().also { artworkCache[themeKey] = it }
    }.getOrNull()

    /** 切换主题后热更新封面 */
    /** 切换主题后热更新当前播放项元数据，让通知控制台立即换肤（不打断播放） */
    private fun refreshMediaMetadata() {
        val c = controller ?: return
        val item = c.currentMediaItem ?: return
        val st = currentStation ?: return
        val trkTitle = playlist?.takeIf { it.stationId == st.id }?.let { pl ->
            pl.tracks.getOrNull(pl.index)?.title
        }
        runCatching {
            c.replaceMediaItem(c.currentMediaItemIndex, item.buildUpon().setMediaMetadata(buildMeta(st, trkTitle)).build())
        }
    }

    /** 切换界面主题（同时切换桌面图标与通知控制台样式） */
    fun setTheme(key: String) {
        val id = ThemeId.of(key)
        if (store.theme == id.key) return
        store.theme = id.key
        store.saveSync()
        refresh()
        runCatching { LauncherIcons.apply(application, id.key) }
        refreshMediaMetadata()
        messages.tryEmit("已切换主题「${id.label}」，桌面图标与通知控制台同步更新")
    }

    /** 本地队列（本市 → 本省省级 → 央广），供通知控制台与首页“上台/下台”共用同一顺序 */
    private fun buildLocalQueue(): List<Station> {
        // 全球目录里的台不进本地队列（数量太大，且不属于「本地台」）
        val v = _ui.value.visible.filter { !it.world }
        val g = store.geo
        val list = ArrayList<Station>()
        if (g != null) {
            list.addAll(v.filter { it.prov == g.prov && g.city.isNotBlank() && it.city == g.city }.sortedBy { it.name })
            list.addAll(v.filter { it.prov == g.prov && it.city.isBlank() }.sortedBy { it.name })
        }
        list.addAll(v.filter { it.prov == "cn" }.sortedBy { it.name })
        return if (list.isEmpty()) v.sortedBy { it.name } else list
    }

    private fun writeBridgeQueue(q: List<Station>) {
        // 超过 80 条时以当前台为中心环形截取 80 条（前后约 40 步内相邻关系正确；再往外回绕会跨过截断边界）
        // 另外 RadioBridge 已被注入当前台，通常不会走这个兜底；仅 VM 被销毁时服务用它做相邻切台
        val n = q.size
        val win: List<Station> = if (n <= 80) q else {
            val curIdx = q.indexOfFirst { it.id == currentStation?.id }
            val start = if (curIdx < 0) 0 else ((curIdx - 40) % n + n) % n
            List(80) { q[(start + it) % n] }
        }
        val arr = JSONArray()
        win.forEach { st ->
            arr.put(JSONObject().apply {
                put("id", st.id)
                put("name", st.name)
                put("url", st.candidates.firstOrNull() ?: st.url)
                put("sub", artistOf(st))
                put("band", StationFmt.bandOf(st))
                put("freq", StationFmt.freqText(st))
            })
        }
        RadioBridge.saveQueue(application, arr.toString())
    }

    /** 把当前播放队列快照写给通知控制台兜底切台用；正在播放全球电台时只保留当前台（下一步由全球队列负责） */
    private fun updateQueue() {
        val cur = currentStation
        // 仅「全球页直连台」走单台桥接队列：world=true 且 id 为 g-*（RoamDial 国内台虽 g-rd- 前缀但 world=false，属于普通国内台，
        // 必须按播放队列/本地队列写桥接，否则通知栏兜底切台只有当前台）
        if (cur != null && cur.world && cur.id.startsWith("g-")) {
            writeBridgeQueue(listOf(cur))
            return
        }
        // 优先用播放队列（最近点播所在列表）：与页面/方向盘/通知里的「上一个/下一个」顺序一致；否则本地队列
        val scoped: List<Station> = if (cur != null && navScopeSet.contains(cur.id)) {
            navScopeIds.mapNotNull { stationInQueue(it) }
        } else emptyList()
        val q = if (scoped.isNotEmpty()) scoped else buildLocalQueue()
        tuneQueue = q
        writeBridgeQueue(q)
    }

    /**
     * 退后台：触发原子岛胶囊 —— 会话层伪暂停（底层音频不中断，不静音）。
     */
    fun onAppBackground() {
        appInBackground = true
        val c = controller ?: return
        if (c.isPlaying) PlaybackService.nudgeIsland()
    }

    /** 回到前台：立即撤销伪暂停（恢复为 PLAYING），不影响音频 */
    fun onAppForeground() {
        appInBackground = false
        runCatching {
            // 跨天/长时间后台回到前台时，清理回收站里已满 7 天的电台；
            // 仅在首次加载完成后执行（init 的启动清理已在后台刷新前同步做完，避免与后台 refresh 并发改动 store）
            if (_ui.value.ready && purgeExpiredRecycle() > 0) {
                refresh()
                messages.tryEmit("回收站中保留超过 ${RecycleBin.TTL_DAYS} 天的电台已自动彻底删除")
            }
        }
        PlaybackService.cancelIslandNudge()
        // 保底：从原子岛/通知栏回前台后，若节目丢失/已过节目结束点（后台/暂停降频期间）则强制重拉
        (currentStation ?: pendingMediaStation)?.let { st ->
            if (_ui.value.nowProgram.isBlank() || _ui.value.nowProgramTime.isBlank() || programExpired()) {
                runCatching { refreshNowProgram(st, force = true) }
            }
        }
    }

    /**
     * 上一个 / 下一个电台（首页按钮、方向盘、通知控制台、车机、原子岛共用）：
     * 像音乐软件一样按「播放队列」切换 —— 队列是最近一次点播时所在的列表：
     *  · 在收藏页点的台 → 队列 = 收藏列表，无论当前看哪个页面，上一台/下一台都在收藏列表里循环；
     *  · 在首页某芯片 / 中国页筛选结果 / 自定义页 / 车机对应页点的台同理；
     *  · 当前台在全球页点的 → 按全球队列（当前全球列表）循环；
     *  · 队列内个别台已失效（找不到）时跳过；队列为空时回退本地队列（老逻辑）。
     * 注意：与「当前正在浏览的页面」无关（切页面不会改变队列）。
     */
    fun stepStation(dir: Int) {
        val cur = currentStation
        val scope = navScopeIds
        val curInScope = cur != null && navScopeSet.contains(cur.id)
        var scopeExhausted = false
        if (curInScope) {
            val n = scope.size
            if (n > 1) {
                var i = scope.indexOf(cur!!.id)
                for (step in 1 until n) {
                    i = ((i + dir) % n + n) % n
                    val nextId = scope[i]
                    if (nextId == cur.id) continue
                    val next = stationInQueue(nextId) ?: continue
                    play(next)
                    return
                }
            }
            // 队列里没有其它可播台（单元素 / 其它都被隐藏、删除、回收站）→ 继续走本地队列兜底（不再静默无反应）
            scopeExhausted = true
        }
        // 全球页直连台（world=true 且 g-*）：按全球队列循环；RoamDial 国内台 world=false 不在此列
        if (cur != null && cur.world && cur.id.startsWith("g-") && globalQueue.isNotEmpty()) {
            if (globalQueue.size <= 1) return
            val idx = globalQueue.indexOfFirst { "g-${it.source}-${it.id}" == cur.id }
            if (idx >= 0) {
                val next = globalQueue[((idx + dir) % globalQueue.size + globalQueue.size) % globalQueue.size]
                if ("g-${next.source}-${next.id}" != cur.id) playGlobal(next, globalQueue)
                return
            }
        }
        // 兜底：本地队列（队列耗尽/当前台不在队列）。必须跳过当前台，不能把同一台重播一遍
        val q = if (scopeExhausted) buildLocalQueue() else tuneQueue.ifEmpty { buildLocalQueue() }
        if (q.isEmpty()) {
            messages.tryEmit("频道簿里还没有可播放的电台")
            return
        }
        val curId = currentStation?.id
        if (q.size == 1) {
            if (q[0].id != curId) play(q[0]) else messages.tryEmit("当前列表没有其它可播放的电台")
            return
        }
        val start = q.indexOfFirst { it.id == curId }
        if (start < 0) {
            play(q[if (dir > 0) 0 else q.lastIndex])
            return
        }
        for (step in 1 until q.size) {
            val cand = q[((start + dir * step) % q.size + q.size) % q.size]
            if (cand.id != curId) {
                play(cand)
                return
            }
        }
    }

    fun artistOf(st: Station): String {
        val prov = provName(st.prov)
        val sb = StringBuilder(prov)
        if (st.city.isNotBlank()) sb.append(" · ").append(st.city)
        sb.append(" · ").append(Cats.label(st.cat))
        return sb.toString()
    }

    /** 电源键：播放 / 暂停 / 恢复 / 重新起播 */
    fun togglePower() {
        val st = _ui.value
        val c = controller
        when (st.playback) {
            Playback.PLAYING, Playback.LOADING -> {
                // 暂停时同时停掉断网重试，避免“已暂停却还在后台重连”
                resetRetry()
                watchdog?.cancel()
                bufferWatch?.cancel()
                tuneNoiseHold = false
                switchTargetLoaded = false
                holdMuted = false
                AudioSpectrum.setMainTapSuppressed(false)
                cancelVolumeRamp()
                c?.pause()
                runCatching { c?.volume = effectiveBaseVolume() } // 先暂停再恢复音量，避免旧台在暂停瞬间冒声
                _ui.update { it.copy(playback = Playback.PAUSED) }
                syncTuneNoise()
            }
            Playback.PAUSED -> {
                val cur = c?.currentMediaItem
                val stt = c?.playbackState ?: Player.STATE_IDLE
                val ready = stt == Player.STATE_READY || stt == Player.STATE_BUFFERING
                if (c != null && cur != null && cur.mediaId == currentStation?.id && ready) {
                    if (programExpired()) currentStation?.let { st -> runCatching { refreshNowProgram(st, force = true) } }
                    runCatching { c.volume = effectiveBaseVolume() }
                    c.play()
                    if (stt == Player.STATE_BUFFERING) {
                        // 恢复时仍在缓冲：切回加载态让沙沙声填补留白
                        _ui.update { if (it.playback == Playback.PAUSED) it.copy(playback = Playback.LOADING, playbackNote = "") else it }
                    }
                    syncTuneNoise()
                } else currentStation?.let { play(it) }
            }
            Playback.IDLE, Playback.ERROR -> {
                val target = currentStation
                    ?: station(store.last)
                    ?: pickInitialStation()
                if (target != null) play(target) else messages.tryEmit("频道簿里还没有可播放的电台")
            }
        }
    }

    private fun pickInitialStation(): Station? {
        val g = store.geo
        val v = _ui.value.visible.filter { !it.world }
        if (g != null) {
            v.firstOrNull { it.prov == g.prov && g.city.isNotBlank() && it.city == g.city }?.let { return it }
            v.firstOrNull { it.prov == g.prov && it.city.isBlank() }?.let { return it }
        }
        return v.firstOrNull { it.prov == "cn" } ?: v.firstOrNull()
    }

    fun stopPlayback() {
        if (isRecordingNow()) stopRecording() // 停止播放前先结束录制，保存已录内容
        candToken++
        playlist = null
        playlistFailStreak = 0
        watchdog?.cancel()
        bufferWatch?.cancel()
        epgJob?.cancel()
        epgSeq++
        epgStationId = ""
        pendingMediaStation = null
        tuneNoiseHold = false
        switchTargetLoaded = false
        holdMuted = false
        AudioSpectrum.setMainTapSuppressed(false)
        cancelVolumeRamp()
        PlaybackService.updateProgramText(null)
        resetRetry()
        runCatching {
            controller?.let { c ->
                c.stop()
                c.volume = effectiveBaseVolume()
            }
        }
        _ui.update {
            it.copy(
                playback = Playback.IDLE, playbackNote = "",
                nowProgram = "", nowProgramTime = "", nowProgStart = -1, nowProgEnd = -1,
            )
        }
        syncTuneNoise()
    }

    // ============================================================ 电台录制

    /** 一次录音列表扫描的结果：可展示的录音 + 无法探测/损坏的文件路径 */
    private data class RecScanResult(val items: List<RecordingItem>, val broken: List<String>)

    private fun recDir(): File = File(application.filesDir, RecordingMeta.DIR)

    /**
     * 扫描 files/recordings 下的 WAV / M4A（IO 线程调用）：
     *  - 排除正在录制或已停止但写线程仍在收尾的文件（`AudioRecorder.isPathBusy`）；
     *  - 优先同名 `.meta.json`（台名/时间/格式/节目段），无 meta 或旧录音按文件名 + WAV 头 / M4A 媒体探测兜底；
     *  - 探测结果按 `路径 + (size:mtime)` 缓存，避免每次刷新全量重探测；文件变更后自动重新探测；
     *  - 探测失败 / 时长为 0 且无 meta 兜底的文件归入 broken（录音页可确认清理）；顺带清理孤儿 meta 与过期 tmp。
     */
    private fun scanRecordings(): RecScanResult {
        val dir = recDir()
        if (!dir.isDirectory) return RecScanResult(emptyList(), emptyList())
        runCatching { RecordingStore.cleanupOrphans(dir, System.currentTimeMillis()) }
        val files = dir.listFiles { f -> f.isFile && RecordingMeta.isAudioFile(f.name) }
            ?: return RecScanResult(emptyList(), emptyList())
        val out = ArrayList<RecordingItem>(files.size)
        val broken = ArrayList<String>()
        val seen = HashSet<String>()
        for (f in files) {
            if (AudioRecorder.isPathBusy(f.absolutePath)) continue
            seen.add(f.absolutePath)
            val format = RecordingMeta.formatOf(f.name)
            val meta = RecordingStore.read(f)
            val sig = f.length().toString() + ":" + f.lastModified()
            val cached = recProbeCache[f.absolutePath]
            val probe: AudioProbe?
            if (cached != null && cached.first == sig) {
                probe = cached.second
            } else {
                probe = runCatching { RecordingStore.probe(f, format) }.getOrNull()
                recProbeCache[f.absolutePath] = sig to probe
            }
            if (probe == null) {
                broken.add(f.absolutePath)
                continue
            }
            val dur = probe.durationMs.takeIf { it > 0L } ?: meta?.durationMs?.takeIf { it > 0L }
            if (dur == null) {
                broken.add(f.absolutePath)
                continue
            }
            val created = meta?.createdAtMs?.takeIf { it > 0L }
                ?: RecordingMeta.timestampOf(f.name) ?: f.lastModified()
            val sr: Int
            val ch: Int
            if (format == RecFormat.WAV) {
                sr = probe.sampleRate.takeIf { it > 0 } ?: meta?.sampleRate ?: 0
                ch = probe.channels.takeIf { it > 0 } ?: meta?.channels ?: 0
            } else {
                sr = meta?.sampleRate?.takeIf { it > 0 } ?: probe.sampleRate
                ch = meta?.channels?.takeIf { it > 0 } ?: probe.channels
            }
            out += RecordingItem(
                id = f.name, path = f.absolutePath,
                stationName = meta?.stationName?.takeIf { it.isNotBlank() } ?: RecordingMeta.titleOf(f.name),
                createdAtMs = created, durationMs = dur, sizeBytes = f.length(),
                format = format, sampleRate = sr, channels = ch,
                bitrateKbps = if (format == RecFormat.M4A) (meta?.bitrateKbps ?: 0) else 0,
                segments = meta?.segments.orEmpty(),
            )
        }
        // 清理缓存里已不存在文件的条目（busy 中的文件保留缓存）
        for (k in recProbeCache.keys.toList()) {
            if (k !in seen && !File(k).isFile && !AudioRecorder.isPathBusy(k)) recProbeCache.remove(k)
        }
        val sorted = out.sortedWith(compareByDescending<RecordingItem> { it.createdAtMs }.thenByDescending { it.id })
        return RecScanResult(sorted, broken)
    }

    /** 重新扫描本机录音列表（后台线程扫描，取消旧任务并只采纳最新一次结果） */
    fun refreshRecordings() {
        val seq = ++recScanSeq
        recScanJob?.cancel()
        recScanJob = viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { scanRecordings() }.getOrElse { RecScanResult(emptyList(), emptyList()) }
            }
            if (seq == recScanSeq) _ui.update { it.copy(recordings = res.items, brokenRecordings = res.broken) }
        }
    }

    /** 是否正在录制（含停止后写线程尚未回传结果的瞬间） */
    fun isRecordingNow(): Boolean = _ui.value.recActive || AudioRecorder.isRecording()

    fun toggleRecording() {
        if (isRecordingNow()) stopRecording() else startRecording()
    }

    // ---------- 录音功能总开关 / 录制格式设置（管理页）

    /** 录音功能总开关：关闭后底部「录音」页与播放页录制按钮隐藏（已录制文件保留）；正在录制则先结束保存 */
    fun setRecEnabled(v: Boolean) {
        val wasRec = isRecordingNow()
        if (RecordingSettings.enabled(application) != v) RecordingSettings.setEnabled(application, v)
        if (!v && wasRec) stopRecording()
        _ui.update { it.copy(recEnabled = v) }
        // 正在录制时由收尾回调统一提示「录制已保存…」，避免这里再发一条被随后覆盖
        if (!(v == false && wasRec)) {
            messages.tryEmit(if (v) "录音功能已开启" else "录音功能已关闭（已录制的文件仍保留）")
        }
    }

    fun setRecFormat(f: String) {
        val v = RecFormat.of(f)
        RecordingSettings.setFormat(application, v)
        _ui.update { it.copy(recFormat = v) }
        if (isRecordingNow()) messages.tryEmit("格式设置已保存，下次录制生效")
    }

    fun setRecSampleRate(rate: Int) {
        val v = if (rate in RecordingSettings.SAMPLE_RATE_OPTIONS) rate else RecordingSettings.SAMPLE_FOLLOW
        RecordingSettings.setSampleRate(application, v)
        _ui.update { it.copy(recSampleRate = v) }
        if (isRecordingNow()) messages.tryEmit("采样率设置已保存，下次录制生效")
    }

    fun setRecChannels(ch: Int) {
        val v = if (ch == 1) 1 else 2
        RecordingSettings.setChannels(application, v)
        _ui.update { it.copy(recChannels = v) }
        if (isRecordingNow()) messages.tryEmit("声道设置已保存，下次录制生效")
    }

    fun setRecAacBitrate(kbps: Int) {
        val v = if (kbps in RecordingSettings.BITRATE_OPTIONS) kbps else RecordingSettings.BITRATE_DEFAULT
        RecordingSettings.setAacBitrateKbps(application, v)
        _ui.update { it.copy(recAacBitrate = v) }
        if (isRecordingNow()) messages.tryEmit("AAC 码率设置已保存，下次录制生效")
    }

    fun startRecording() {
        val s = _ui.value
        val st = s.current
        if (isRecordingNow()) return
        if (!s.recEnabled) {
            messages.tryEmit("录音功能已关闭，可在管理页开启")
            return
        }
        if (st == null) {
            messages.tryEmit("请先选择一个电台")
            return
        }
        if (s.playback != Playback.PLAYING && s.playback != Playback.LOADING) {
            messages.tryEmit("播放中才能开始录制")
            return
        }
        // 切台过渡中（旧台已被压到静音、新台尚未出声）：此刻旁路里仍是旧台（已静音）的 PCM，等新台出声再录
        if (tuneNoiseHold && holdMuted) {
            messages.tryEmit("正在切换电台，稍候片刻再开始录制")
            return
        }
        if (AudioRecorder.freeBytes(application) < RecordingMeta.MIN_FREE_BYTES) {
            messages.tryEmit("存储空间不足（至少需要 ${RecordingMeta.formatSize(RecordingMeta.MIN_FREE_BYTES)}）")
            return
        }
        val config = RecordingSettings.config(application)
        val started = AudioRecorder.start(application, st.name, config)
        if (started == null) {
            messages.tryEmit("无法开始录制：${AudioRecorder.lastError ?: "未知错误"}")
            return
        }
        recPath = started.path
        recSessionId = started.sessionId
        val tracker = RecordingSegmentTracker()
        recTrackersBySession[recSessionId] = tracker
        // 录下开始录制时正在播出的节目（无节目信息则不建段，等节目信息出现时再记）
        tracker.onProgram(s.nowProgram, s.nowProgramTime, 0L)
        _ui.update {
            it.copy(
                recActive = true, recElapsedMs = 0L, recSizeBytes = 0L, recTitle = st.name,
                recActiveFormat = config.format, recActiveSampleRate = config.sampleRate,
                recActiveChannels = config.channels, recActiveBitrate = config.aacBitrateKbps,
            )
        }
        val fmtDesc = RecordingMeta.qualityText(
            config.format, config.sampleRate, config.channels,
            if (config.format == RecFormat.M4A) config.aacBitrateKbps else 0,
        )
        messages.tryEmit("开始录制：${st.name}（${fmtDesc.ifBlank { RecordingMeta.formatBadge(config.format) }}）")
        startRecTicker()
    }

    /** 录制期间当前节目变化（节目边界）：交给该会话的节目分段状态机（偏移 = 已录时长） */
    private fun onRecProgramChanged(name: String, timeText: String) {
        if (!_ui.value.recActive || !AudioRecorder.isRecording()) return
        recTrackersBySession[recSessionId]?.onProgram(name, timeText, AudioRecorder.elapsedMs())
    }

    /**
     * 结束录制（用户点击 / 切台 / 停止播放 / 播放异常 / 关闭录音功能）：
     * 先把节目段与格式落一份临时元数据（即使随后 ViewModel 销毁或进程被杀也能保留信息），
     * 状态立即复位，最终元数据与提示统一由 [onRecFinished] 收尾。
     */
    fun stopRecording() {
        if (!isRecordingNow()) return
        recTicker?.cancel()
        recTicker = null
        writeProvisionalMeta()
        AudioRecorder.stop()
        _ui.update { it.copy(recActive = false, recElapsedMs = 0L, recSizeBytes = 0L) }
    }

    private fun writeProvisionalMeta() {
        val path = recPath
        if (path.isBlank() || !AudioRecorder.isRecording()) return
        val bytes = AudioRecorder.bytesWritten()
        if (bytes <= 0L) return
        val file = File(path)
        val dur = AudioRecorder.elapsedMs()
        val fmt = AudioRecorder.currentFormat().ifBlank { RecordingMeta.formatOf(file.name) }
        val segs = recTrackersBySession[recSessionId]?.snapshot(dur).orEmpty()
        val item = RecordingItem(
            id = file.name, path = path,
            stationName = _ui.value.recTitle.ifBlank { RecordingMeta.titleOf(file.name) },
            createdAtMs = RecordingMeta.timestampOf(file.name) ?: System.currentTimeMillis(),
            durationMs = dur,
            sizeBytes = file.length().takeIf { it > 0L } ?: (bytes + WavHeader.SIZE),
            format = fmt,
            sampleRate = AudioRecorder.currentSampleRate(),
            channels = AudioRecorder.currentChannels(),
            bitrateKbps = AudioRecorder.currentBitrateKbps(),
            segments = segs,
        )
        RecordingStore.write(file, item)
    }

    private fun startRecTicker() {
        recTicker?.cancel()
        recTicker = viewModelScope.launch {
            while (isActive) {
                delay(500)
                val s = _ui.value
                if (!s.recActive) break
                if (!AudioRecorder.isRecording()) {
                    // 写线程已结束但收尾回调还没到/丢失：先复位录制状态（元数据与列表由回调或下次扫描补全）
                    _ui.update { it.copy(recActive = false, recElapsedMs = 0L, recSizeBytes = 0L) }
                    break
                }
                val el = AudioRecorder.elapsedMs()
                val fileLen = File(recPath).length()
                val by = if (fileLen > 0L) fileLen else AudioRecorder.bytesWritten()
                if (el != s.recElapsedMs || by != s.recSizeBytes) {
                    _ui.update { it.copy(recElapsedMs = el, recSizeBytes = by) }
                }
                // 播放异常/已停止（没有音频可采）：结束录制并保存已录部分
                if (s.playback == Playback.ERROR || s.playback == Playback.IDLE) {
                    stopRecording()
                    break
                }
            }
        }
    }

    /** 录制收尾回调（主线程，来自 AudioRecorder 写线程）：写最终元数据、刷新列表并按结果提示 */
    private fun onRecFinished(f: AudioRecorder.Finished) {
        val audioFile = File(f.path)
        val isCurrentSession = f.sessionId == recSessionId
        // 节目段：优先本次会话实时跟踪的；没有（ViewModel 重建后的晚到回调）则保留磁盘上已有的（临时元数据里的）
        val tracker = recTrackersBySession.remove(f.sessionId)
        // 极端情况：旧的 0 字节录音被删后同秒重启同名会话 → 旧收尾回调晚到且路径已被新会话占用，忽略以避免覆盖/清掉新会话状态与元数据
        if (!isCurrentSession && AudioRecorder.isRecording() && AudioRecorder.currentPath() == f.path) {
            recTrackersBySession.remove(f.sessionId)
            return
        }
        val segs = if (tracker != null) tracker.snapshot(f.durationMs)
        else RecordingStore.read(audioFile)?.segments.orEmpty()
        // 音频文件可能已被外部删除（极端情况）：此时不要为不存在的音频写孤儿 meta
        val saved = f.hasAudio && audioFile.isFile
        var metaWarn = ""
        if (saved) {
            val item = RecordingItem(
                id = audioFile.name, path = f.path,
                stationName = f.stationName.ifBlank { RecordingMeta.titleOf(audioFile.name) },
                createdAtMs = f.createdAtMs.takeIf { it > 0L }
                    ?: RecordingMeta.timestampOf(audioFile.name) ?: System.currentTimeMillis(),
                durationMs = f.durationMs, sizeBytes = f.sizeBytes,
                format = f.format, sampleRate = f.sampleRate, channels = f.channels,
                bitrateKbps = f.bitrateKbps, segments = segs,
            )
            if (!RecordingStore.write(audioFile, item)) metaWarn = "元数据保存失败（节目信息可能未写入）"
        } else {
            RecordingStore.removeMeta(audioFile)
        }
        if (isCurrentSession && recPath == f.path) recPath = ""
        if (recCleared) {
            // 已随 ViewModel 销毁：收尾元数据已写，顺手摘除单例上的监听（仅当仍是本实例的回调）
            if (AudioRecorder.onFinished === recListener) AudioRecorder.onFinished = null
            return
        }
        val dur = RecordingMeta.formatDuration(f.durationMs)
        var msg = when {
            !saved && !f.hasAudio && f.format == RecFormat.M4A ->
                if (f.note.isNotBlank()) "M4A 录音未保存：${f.note}" else "M4A 录音未保存"
            !saved && !f.hasAudio && f.note.isNotBlank() -> "没有录到声音，本次录制未保存（${f.note}）"
            !saved && !f.hasAudio -> "没有录到声音，本次录制未保存"
            !saved -> "录音文件不存在，本次录制未保存" + if (f.note.isNotBlank()) "（${f.note}）" else ""
            f.auto && f.note.isNotBlank() -> "录制已自动结束（${f.note}）：已保存 $dur"
            f.auto -> "录制已自动结束：已保存 $dur"
            f.note.isNotBlank() -> "录制已保存 $dur（${f.note}）"
            else -> "录制已保存：$dur · ${RecordingMeta.formatSize(f.sizeBytes)}"
        }
        if (saved && metaWarn.isNotBlank()) msg = "$msg（$metaWarn）"
        if (saved && !_ui.value.recEnabled) msg = "录音功能已关闭 · $msg"
        // 上一次录制的收尾回调可能晚于「下一次录制已开始」到达：此时不能动新会话的录制状态与计时协程
        if (!AudioRecorder.isRecording()) {
            recTicker?.cancel()
            recTicker = null
            if (_ui.value.recActive) {
                _ui.update { it.copy(recActive = false, recElapsedMs = 0L, recSizeBytes = 0L) }
            }
        }
        refreshRecordings()
        messages.tryEmit(msg)
    }

    fun deleteRecording(item: RecordingItem) {
        recProbeCache.remove(item.path)
        val ok = RecordingStore.delete(item)
        messages.tryEmit(if (ok) "已删除录音「${item.stationName}」" else "删除失败：文件不存在或无法删除")
        if (ok) refreshRecordings()
    }

    /** 清理损坏/半成品录音文件（扫描识别出的不可探测文件，含其孤儿侧车 meta；删除失败时保留 meta 便于重试） */
    fun deleteBrokenRecordings() {
        val paths = _ui.value.brokenRecordings
        if (paths.isEmpty()) return
        var n = 0
        for (p in paths) {
            if (AudioRecorder.isPathBusy(p)) continue
            val f = File(p)
            if (!f.isFile) {
                RecordingStore.removeMeta(f) // 音频已不在：清孤儿侧车
                continue
            }
            if (runCatching { f.delete() }.getOrDefault(false)) {
                n++
                recProbeCache.remove(p)
                RecordingStore.removeMeta(f)
            }
        }
        messages.tryEmit("已清理 $n 个损坏录音文件")
        refreshRecordings()
    }

    // ============================================================ 音量 / 睡眠定时

    fun setVolume(v: Float) {
        val nv = v.coerceIn(0f, 1f)
        volumeEpoch++ // 用户手动调音量：旧方案的换台淡出让位，直接按新音量输出
        store.volume = nv
        if (!holdMuted) controller?.volume = nv // 切台过渡中旧台保持静音，不因拖音量重新出声
        _ui.update { it.copy(volume = nv) }
        // 过渡声（默认沙沙/自定义）跟随应用总音量（即使淡出收尾也更新；真正播放由 syncTuneNoise 同步）
        TuneNoise.setVolume(nv)
        TuneCustomSound.setVolume(nv)
        scheduleSave()
    }

    /** 淡出/恢复用的基准音量：睡眠定时最后 15 秒按剩余毫秒线性衰减（与睡眠渐隐同一口径），否则为用户音量 */
    private fun effectiveBaseVolume(): Float {
        val s = _ui.value
        val until = sleepUntilMs
        if (until > 0L) {
            val rem = until - System.currentTimeMillis()
            if (rem in 0..15_000L) return s.volume * AudioFxMath.sleepFadeFactor(rem)
        }
        return s.volume
    }

    // ============================================================ 切台/缓冲留白的调频沙沙声

    /** 是否应播放调频沙沙声：切台过渡中（hold）或加载/缓冲且播放器尚未出声；暂停/停止/报错时不播 */
    private fun syncTuneNoise() {
        val s = _ui.value
        val c = controller
        val stopped = s.playback == Playback.PAUSED || s.playback == Playback.IDLE || s.playback == Playback.ERROR
        // 中途缓冲/中断留白是否补过渡声由独立开关决定（默认关：只在切台/换源过渡 hold 期间播放）
        val gap = s.tuneNoiseOnInterrupt && s.playback == Playback.LOADING && c != null && c.playWhenReady && !c.isPlaying
        val need = s.tuneNoiseEnabled && !stopped && (tuneNoiseHold || gap)
        if (need) startTransitionSound() else stopTransitionSound()
    }

    /** 按当前配置播放过渡声：有自定义过渡声音文件→播该文件；否则播合成沙沙声（含起伏感设置） */
    private fun startTransitionSound() {
        val s = _ui.value
        val custom = AudioFx.customTuneSoundFile(application)
        if (custom != null && !TuneCustomSound.failedFor(custom.absolutePath)) {
            TuneNoise.stop()
            TuneCustomSound.start(application, custom.absolutePath, effectiveBaseVolume(), s.tuneNoiseVolume)
            // prepare/播放失败可能异步到达（onPlayerError）：分段延迟复查，失败则回退默认沙沙
            val path = custom.absolutePath
            viewModelScope.launch {
                for (step in longArrayOf(250L, 600L, 1200L, 2600L)) {
                    delay(step)
                    if (TuneCustomSound.failedFor(path)) {
                        if (_ui.value.tuneNoiseEnabled) syncTuneNoise()
                        break
                    }
                }
            }
        } else {
            // 未设置/文件丢失/该文件已确认无法播放（格式损坏）→ 回退默认合成沙沙声
            TuneCustomSound.stop()
            TuneNoise.start(application, effectiveBaseVolume(), s.tuneNoiseVolume, s.tuneNoiseFlutter)
        }
    }

    private fun stopTransitionSound() {
        TuneNoise.stop()
        TuneCustomSound.stop()
    }

    /** 点击切台立即开始过渡：过渡声淡入 + 旧台淡出（交叉衔接，不等取流/测速） */
    private fun startTuneNoiseSwitch() {
        switchTargetLoaded = false
        AudioSpectrum.setMainTapSuppressed(false)
        if (!AudioFx.tuneNoiseEnabled) return
        tuneNoiseHold = true
        startTransitionSound()
        val c = controller ?: return
        if (!c.isPlaying) return
        holdMuted = true
        rampOldAudioToSilence(c)
        armMainTapSuppress()
    }

    private var tapSuppressToken = 0

    /** 旧台淡出约需 110ms；淡出后若仍在切台过渡/取流等待，暂停主播放器采点，避免已静音旧台贡献频谱 */
    private fun armMainTapSuppress() {
        if (!tuneNoiseHold || !holdMuted) return
        val token = ++tapSuppressToken
        viewModelScope.launch {
            delay(SWITCH_FADE_OUT_STEPS * SWITCH_FADE_OUT_STEP_MS)
            if (token == tapSuppressToken && tuneNoiseHold && holdMuted) AudioSpectrum.setMainTapSuppressed(true)
        }
    }

    /** 把当前出声的旧台在约 110ms 内压到 0（与沙沙 120ms 淡入交叉）；过渡期间 holdMuted 阻挡外部写入把旧台拉响 */
    private fun rampOldAudioToSilence(c: MediaController) {
        volumeRampJob?.cancel()
        volumeRampJob = null
        if (c.volume <= 0.01f) return
        val from = c.volume
        volumeRampJob = viewModelScope.launch {
            for (step in 1..SWITCH_FADE_OUT_STEPS) {
                runCatching { c.volume = from * AudioFxMath.fadeOutGain(step, SWITCH_FADE_OUT_STEPS) }
                if (step < SWITCH_FADE_OUT_STEPS) delay(SWITCH_FADE_OUT_STEP_MS)
            }
        }
    }

    /** 新台的 item 是否已真正装载并成为当前项（用于区分旧流回调与新台出声） */
    private fun switchNewItemActive(): Boolean {
        if (!switchTargetLoaded) return false
        val curId = controller?.currentMediaItem?.mediaId
        val targetId = currentStation?.id
        return curId == null || targetId == null || curId == targetId
    }

    private fun cancelVolumeRamp() {
        volumeRampJob?.cancel()
        volumeRampJob = null
    }

    /** 结束切台过渡 / 沙沙声：清 hold、解除旧台静音保护、取消斜坡（可选恢复基准音量）并刷新沙沙状态 */
    private fun clearSwitchNoiseHold(restoreVolume: Boolean = true) {
        tuneNoiseHold = false
        switchTargetLoaded = false
        holdMuted = false
        AudioSpectrum.setMainTapSuppressed(false)
        cancelVolumeRamp()
        if (restoreVolume) runCatching { controller?.volume = effectiveBaseVolume() }
        syncTuneNoise()
    }

    /** 音量旋钮：在当前音量基础上增减 */
    fun nudgeVolume(delta: Float) {
        setVolume(_ui.value.volume + delta)
    }

    /** 探测单个地址（失效电台重新配置面板使用）；播单链接不做直播流探测，直接视为可解析 */
    suspend fun probeUrl(url: String): LinkProbe.ProbeResult {
        if (PlaylistResolver.looksLikePlaylist(url)) {
            return LinkProbe.ProbeResult(ok = true, note = "播单链接（播放时自动解析曲目）")
        }
        return LinkProbe.check(url)
    }

    /** 保存重新配置（失效电台面板 / 手动编辑）：自定义台写回自定义列表，内置台写本地覆盖，并恢复显示 */
    fun saveReconfigured(st: Station, name: String, url: String, cat: String, alts: List<String>, freq: String = st.freq) {
        val u = url.trim()
        val nm = name.trim().ifEmpty { st.name }
        val cleanAlts = alts.map { it.trim() }.filter { it.startsWith("http") && it != u }.distinct()
        if (st.custom) {
            val i = store.custom.indexOfFirst { it.id == st.id }
            if (i >= 0) {
                store.custom[i] = store.custom[i].copy(
                    name = nm, url = u, cat = cat.ifBlank { st.cat }, alts = cleanAlts, freq = freq.trim(),
                )
            }
        } else {
            val manualInput = (u.isNotEmpty() && u != st.url) || nm != st.name
            store.overrides[st.id] = Override(
                url = u.ifEmpty { null }, alts = cleanAlts,
                name = nm.ifEmpty { null }, cat = cat.ifBlank { null },
                freq = store.overrides[st.id]?.freq,
                manual = manualInput,
            )
        }
        store.dead.remove(st.id)
        store.deadIgnored.remove(st.id)
        store.hidden.remove(st.id)
        store.save()
        refresh()
        messages.tryEmit("已保存并恢复「$nm」")
    }

    fun setSleep(minutes: Int) {
        sleepJob?.cancel()
        sleepJob = null
        if (minutes <= 0) {
            sleepUntilMs = 0L
            _ui.update { it.copy(sleepRemainSec = null) }
            volumeEpoch++
            if (!holdMuted) {
                cancelVolumeRamp()
                controller?.volume = _ui.value.volume
            }
            TuneNoise.setVolume(effectiveBaseVolume())
            TuneCustomSound.setVolume(effectiveBaseVolume())
            return
        }
        val until = System.currentTimeMillis() + minutes * 60_000L
        sleepUntilMs = until
        // 重新设定定时（可能在上一段渐隐/切台淡出中）：取消旧淡出并恢复基准音量，避免音量长时间停在低值；
        // 切台过渡静音旧台期间不取消斜坡、不把旧台拉响
        volumeEpoch++
        if (!holdMuted) {
            cancelVolumeRamp()
            controller?.volume = effectiveBaseVolume()
        }
        TuneNoise.setVolume(effectiveBaseVolume())
        TuneCustomSound.setVolume(effectiveBaseVolume())
        sleepJob = viewModelScope.launch {
            while (isActive) {
                val remain = until - System.currentTimeMillis()
                if (remain <= 0) break
                _ui.update { it.copy(sleepRemainSec = ((remain + 999) / 1000).toInt()) }
                // 最后 15 秒音量渐隐
                if (remain <= 15_000) {
                    volumeEpoch++
                    val f = _ui.value.volume * AudioFxMath.sleepFadeFactor(remain)
                    if (!holdMuted) controller?.volume = f
                    TuneNoise.setVolume(f)
                    TuneCustomSound.setVolume(f)
                }
                delay(500)
            }
            // 到点停止：作废进行中的切台/淡出流程，避免停止后又被切台协程重新拉起
            candToken++
            playRun++
            watchdog?.cancel()
            bufferWatch?.cancel()
            resetRetry()
            tuneNoiseHold = false
            switchTargetLoaded = false
            holdMuted = false
            AudioSpectrum.setMainTapSuppressed(false)
            cancelVolumeRamp()
            volumeEpoch++
            sleepUntilMs = 0L
            controller?.let { c ->
                runCatching { c.stop() }
                c.volume = _ui.value.volume
            }
            _ui.update { it.copy(sleepRemainSec = null, playback = Playback.IDLE, playbackNote = "") }
            syncTuneNoise()
            messages.tryEmit("睡眠定时已到，已停止播放")
        }
    }

    // ============================================================ 界面位置（关闭重开恢复）

    /** 读取上次的界面位置（AppRoot 初始化滚动状态用） */
    fun savedUi(): SavedUi = SavedUi(
        tab = store.uiTab,
        chip = store.uiChip,
        listIndex = store.uiListIndex,
        listOffset = store.uiListOffset,
        cardsIndex = store.uiCardsIndex,
        cardsOffset = store.uiCardsOffset,
    )

    /** 记录界面位置（切页 / 滚动后调用，延迟落盘；下一次打开 App 时还原） */
    fun persistUiPosition(tab: String, chip: String, listIndex: Int, listOffset: Int, cardsIndex: Int, cardsOffset: Int) {
        val s = store
        if (s.uiTab == tab && s.uiChip == chip && s.uiListIndex == listIndex && s.uiListOffset == listOffset &&
            s.uiCardsIndex == cardsIndex && s.uiCardsOffset == cardsOffset
        ) return
        s.uiTab = tab
        s.uiChip = chip
        s.uiListIndex = listIndex
        s.uiListOffset = listOffset
        s.uiCardsIndex = cardsIndex
        s.uiCardsOffset = cardsOffset
        scheduleSave()
    }

    // ============================================================ 收藏 / 预设 / 增删改

    fun toggleFav(id: String) {
        if (store.favs.contains(id)) store.favs.remove(id) else store.favs.add(id)
        store.save()
        // 只更新收藏集合，不重建全量列表（refresh() 会重建 5 万台对象，太慢）
        _ui.update { it.copy(favs = store.favs.map { alias(it) ?: it }.toSet()) }
        // 通知栏 / 灵动岛 / 锁屏的心形按钮跟随收藏状态
        PlaybackService.refreshFavButton()
    }

    /** 批量收藏 / 取消收藏（不重建全量列表；收藏多选一次只刷一次状态） */
    fun setFavBatch(ids: Set<String>, fav: Boolean) {
        // 回收站内的电台不改收藏
        val list = ids.filter { it.isNotBlank() && it !in store.deleted }.distinct()
        if (list.isEmpty()) return
        var changed = 0
        for (id in list) {
            val has = store.favs.contains(id)
            if (fav && !has) {
                store.favs.add(id)
                changed++
            } else if (!fav && has) {
                store.favs.remove(id)
                changed++
            }
        }
        store.save()
        _ui.update { it.copy(favs = store.favs.map { alias(it) ?: it }.toSet()) }
        PlaybackService.refreshFavButton()
        messages.tryEmit(
            when {
                changed == 0 -> if (fav) "选中的电台均已在收藏中" else "选中的电台均未收藏"
                fav -> "已收藏 ${list.size} 个电台"
                else -> "已取消收藏 ${list.size} 个电台"
            }
        )
    }

    fun setPreset(index: Int, id: String?) {
        if (index !in 0..5) return
        store.presets[index] = id
        store.save()
        refresh()
        messages.tryEmit(if (id == null) "已清空预设 ${index + 1}" else "已存入预设 ${index + 1}")
    }

    fun hide(id: String) {
        store.dead.remove(id) // 手动隐藏不再标记为失效
        store.hidden.add(id)
        store.save()
        refresh()
        messages.tryEmit("已隐藏，可在「管理 → 已隐藏」恢复")
    }

    fun unhide(id: String) {
        store.hidden.remove(id)
        store.save()
        refresh()
    }

    /** 批量隐藏 / 取消隐藏（取消隐藏用于「管理 → 已隐藏」的多选；正常列表不含隐藏台） */
    fun setHiddenBatch(ids: Set<String>, hidden: Boolean) {
        // 回收站内不重复隐藏（避免恢复后又处于隐藏态），文案按实际生效条数计数
        val list = ids.filter { it.isNotBlank() && !(hidden && it in store.deleted) }.distinct()
        if (list.isEmpty()) return
        for (id in list) {
            if (hidden) {
                store.dead.remove(id) // 手动隐藏不再标记为失效
                store.hidden.add(id)
            } else {
                store.hidden.remove(id)
            }
        }
        store.save()
        refresh()
        messages.tryEmit(
            if (hidden) "已隐藏 ${list.size} 个电台（可在「管理 → 已隐藏」恢复）"
            else "已恢复显示 ${list.size} 个电台"
        )
    }

    /** 单条删除（仅自定义电台；目录电台不支持删除，只能隐藏） */
    fun deleteStation(id: String) {
        deleteStations(setOf(id))
    }

    /**
     * 批量删除自定义电台（移入回收站，保留 7 天后自动彻底删除，期间可在「管理 → 回收站」恢复）。
     * 仅自定义电台可删除：目录电台（云听 / 喜马拉雅 / RoamDial / 全球等联网目录）没有删除入口，
     * 只能隐藏；混选时忽略其中的目录电台并在提示中说明。
     */
    fun deleteStations(ids: Set<String>) {
        // 已在回收站里的电台不重复删除/不重置 7 天倒计时
        val valid = ids.filter { it.isNotBlank() && it !in store.deleted }.distinct()
        if (valid.isEmpty()) return
        val customIds = store.custom.map { it.id }.toHashSet()
        val list = valid.filter { it in customIds }
        val skipped = valid.size - list.size
        if (list.isEmpty()) {
            // 全是目录电台（或不在自定义列表）：不动任何数据，只提示
            messages.tryEmit("目录电台不支持删除，只能隐藏（已跳过 ${skipped} 个）")
            return
        }
        val now = System.currentTimeMillis()
        var stopCurrent = false
        for (id in list) {
            store.hidden.remove(id)
            store.favs.remove(id)
            for (i in 0..5) if (store.presets[i] == id) store.presets[i] = null
            store.deleted.add(id)
            store.deletedAt[id] = now
            store.dead.remove(id)
            if (currentStation?.id == id) stopCurrent = true
            if (pendingStation?.id == id) pendingStation = null
        }
        if (stopCurrent) {
            stopPlayback()
            currentStation = null
            _ui.update { it.copy(current = null) }
            store.last = null
        }
        store.save()
        refresh()
        messages.tryEmit(
            "已将 ${list.size} 个自定义电台移入回收站（保留 ${RecycleBin.TTL_DAYS} 天，可在「管理 → 回收站」恢复）" +
                if (skipped > 0) "；已忽略 $skipped 个目录电台（不支持删除，只能隐藏）" else ""
        )
    }

    /** 从回收站恢复 */
    fun restoreDeleted(id: String) {
        restoreStations(setOf(id))
    }

    /** 批量从回收站恢复 */
    fun restoreStations(ids: Set<String>) {
        val list = ids.filter { store.deleted.contains(it) }
        if (list.isEmpty()) return
        for (id in list) {
            store.deleted.remove(id)
            store.deletedAt.remove(id)
            store.hidden.remove(id) // 兜底旧/异常数据：恢复后保证重新可见
        }
        store.save()
        refresh()
        messages.tryEmit("已恢复 ${list.size} 个电台")
    }

    /** 彻底移除（回收站里清掉） */
    fun purge(id: String) {
        purgeStored(setOf(id))
        store.save()
        refresh()
    }

    /** 批量彻底删除（仅处理回收站内的条目，避免误删正常电台） */
    fun purgeStations(ids: Set<String>) {
        val list = ids.filter { store.deleted.contains(it) }.toSet()
        if (list.isEmpty()) return
        purgeStored(list)
        store.save()
        refresh()
        messages.tryEmit("已彻底删除 ${list.size} 个电台")
    }

    /** 清空回收站（全部彻底删除） */
    fun clearRecycleBin() {
        val all = store.deleted.toSet()
        if (all.isEmpty()) return
        val realCount = all.count { allIndex.containsKey(it) }
        purgeStored(all)
        store.save()
        refresh()
        messages.tryEmit("已清空回收站（${realCount} 个电台彻底删除）")
    }

    /**
     * 彻底删除若干电台的全部本地数据（回收站/隐藏/收藏/预设/自定义配置/线路覆盖/失效记录/最近与队列），
     * 并写入 `store.purged` 墓碑（目录台本地无清单，否则刷新后会重新出现）；不负责 save/refresh。
     */
    private fun purgeStored(ids: Set<String>) {
        if (ids.isEmpty()) return
        // 只对当前清单中真实存在的 id 执行彻底删除。不在 allIndex 的「幽灵 id」（旧版本/旧别名遗留的回收站脏记录）
        // 仅清掉回收站记录本身，不写墓碑、不牵连其当前主台的数据，避免误删仍正常存在的电台
        val real = ids.filter { it.isNotBlank() && allIndex.containsKey(it) }.toSet()
        val ghosts = ids - real
        for (g in ghosts) {
            store.deleted.remove(g)
            store.deletedAt.remove(g)
        }
        if (real.isEmpty()) return

        // 合并组内所有成员 id（主台 + 当前 alias 子台）+ 旧 alias 源，一起清理本地数据；
        // 这样无论当前主 id 是 yt-* 还是 g-rd-*（离线/联网目录变化），彻底删除都会整组生效
        val groupIds = HashSet<String>()
        for (id in real) {
            val target = alias(id) ?: id
            groupIds.add(id)
            groupIds.add(target)
            for ((child, main) in aliasIds) if (main == target) groupIds.add(child)
        }
        val customIds = store.custom.map { it.id }.toHashSet()
        var removedCurrent = false
        for (id in groupIds) {
            store.deleted.remove(id)
            store.deletedAt.remove(id)
            store.hidden.remove(id)
            store.favs.remove(id)
            for (i in 0..5) if (store.presets[i] == id) store.presets[i] = null
            store.custom.removeAll { it.id == id }
            store.overrides.remove(id)
            store.dead.remove(id)
            store.deadIgnored.remove(id)
            store.recent.removeAll { it == id }
            store.playQueue.removeAll { it == id }
            if (store.last == id) store.last = null
            if (currentStation?.id == id) removedCurrent = true
            if (pendingStation?.id == id) pendingStation = null
        }
        // 墓碑只记录目录台（本地无清单，不写墓碑刷新后会重新出现）；自定义电台从 store.custom 移除即彻底消失，
        // 不写墓碑以免阻止日后通过备份/蓝牙重新导入同 id 自定义台
        for (id in groupIds) if (id !in customIds) store.purged.add(id)
        // 当前播放队列/兜底队列同步剔除（避免上下台或通知兜底继续命中已删除电台）
        navScopeIds = navScopeIds.filter { it !in groupIds }
        navScopeSet = navScopeIds.toHashSet()
        tuneQueue = tuneQueue.filter { it.id !in groupIds }
        if (removedCurrent) {
            stopPlayback()
            currentStation = null
            _ui.update { it.copy(current = null) }
        }
    }

    /**
     * 清理回收站中已满 7 天的电台并彻底删除其本地数据；返回清理数量。
     * 缺失时间戳的历史条目按「当前时间」起算（与 RadioStore.load 兜底一致），不会立即被清。
     */
    private fun purgeExpiredRecycle(): Int {
        val now = System.currentTimeMillis()
        val expired = HashSet<String>()
        for (id in store.deleted) {
            val at = store.deletedAt[id]
            if (at == null) {
                store.deletedAt[id] = now
                continue
            }
            if (RecycleBin.isExpired(at, now)) expired.add(id)
        }
        if (expired.isEmpty()) return 0
        purgeStored(expired)
        store.save()
        return expired.size
    }

    /** 新增或修改自定义电台 */
    fun saveCustom(st: Station) {
        val existing = store.custom.indexOfFirst { it.id == st.id }
        val clean = st.copy(
            builtin = false, custom = true, edited = false,
            freq = StationFmt.normalizeInput(st.freq).orEmpty(),
            alts = st.alts.map { it.trim() }.filter { it.startsWith("http") }.distinct(),
        )
        if (existing >= 0) store.custom[existing] = clean else {
            store.seq += 1
            store.custom.add(clean.copy(id = if (clean.id.isBlank() || clean.id.startsWith("new-")) "cus-${System.currentTimeMillis().toString(36)}" else clean.id))
        }
        store.save()
        refresh()
        messages.tryEmit(if (existing >= 0) "已保存修改" else "已添加到「自定义」")
    }

    fun newCustomId(): String = "new-${System.currentTimeMillis().toString(36)}"

    /** 重新配置内置电台（写入本地覆盖），并自动解除失效/隐藏状态 */
    fun saveOverride(id: String, name: String?, url: String, cat: String?, alts: List<String>, freqField: String? = null) {
        val cleanAlts = alts.map { it.trim() }.filter { it.startsWith("http") && it != url.trim() }.distinct()
        val prev = store.overrides[id]
        val baseNorm = StationFmt.normalizeInput(db.stations.firstOrNull { it.id == id }?.freq.orEmpty()) ?: ""
        val freqOv: String? = when {
            freqField == null -> prev?.freq
            else -> {
                val norm = StationFmt.normalizeInput(freqField) ?: prev?.freq ?: ""
                if (norm == baseNorm) null else norm   // 与内置默认一致 → 不覆盖；空串表示显式清除
            }
        }
        val curSt = station(id)
        val newUrl = url.trim().ifEmpty { null }
        val newName = name?.trim()?.ifEmpty { null }
        val manualInput = (newUrl != null && newUrl != curSt?.url) || (newName != null && newName != curSt?.name)
        store.overrides[id] = Override(
            url = newUrl,
            alts = cleanAlts,
            name = newName,
            cat = cat?.trim()?.ifEmpty { null },
            freq = freqOv,
            manual = manualInput,
        )
        store.dead.remove(id)
        store.deadIgnored.remove(id)
        store.hidden.remove(id)
        store.save()
        refresh()
        messages.tryEmit("已保存配置并恢复显示")
    }

    /**
     * 用户手动设置频率（内置台写本地覆盖；自定义台直接改）。
     * raw 为空 = 清除频点；"FM100.4" / "AM846" / "100.4" / "846" 由 StationFmt.normalizeInput 规范化。
     */
    fun saveStationFreq(st: Station, raw: String) {
        val norm = StationFmt.normalizeInput(raw)
        if (norm == null) {
            messages.tryEmit("频率格式不对：FM 87.5–108.5，AM 500–1700（整数）")
            return
        }
        if (st.custom) {
            val i = store.custom.indexOfFirst { it.id == st.id }
            if (i >= 0) store.custom[i] = store.custom[i].copy(freq = norm)
        } else {
            val prev = store.overrides[st.id]
            val baseNorm = StationFmt.normalizeInput(db.stations.firstOrNull { it.id == st.id }?.freq.orEmpty()) ?: ""
            val ovFreq: String? = when {
                norm == baseNorm -> null       // 和内置默认一致 → 回到继承
                else -> norm                    // 含 ""（显式清除）
            }
            val next = Override(url = prev?.url, alts = prev?.alts, name = prev?.name, cat = prev?.cat, freq = ovFreq, synced = prev?.synced ?: false, syncAt = prev?.syncAt, syncFrom = prev?.syncFrom, manual = prev?.manual ?: false)
            if (next.url == null && next.alts == null && next.name == null && next.cat == null && next.freq == null) {
                store.overrides.remove(st.id)
            } else {
                store.overrides[st.id] = next
            }
        }
        store.save()
        refresh()
        if (_ui.value.current?.id == st.id) refreshMediaMetadata()
        messages.tryEmit(if (norm.isEmpty()) "已清除「${st.name}」的频点" else "已设置「${st.name}」频点：$norm")
    }

    fun resetOverride(id: String) {
        store.overrides.remove(id)
        store.dead.remove(id)
        store.deadIgnored.remove(id)
        store.hidden.remove(id)
        store.save()
        refresh()
        messages.tryEmit("已恢复内置默认配置")
    }

    /** 标记失效（手动） */
    fun markDead(id: String) {
        val st = station(id) ?: return
        store.dead[id] = DeadInfo(System.currentTimeMillis(), st.candidates.firstOrNull() ?: "", "手动标记")
        store.hidden.add(id)
        store.save()
        refresh()
    }

    /** 忽略失效标记：恢复显示、不再视为失效 */
    fun ignoreDead(id: String) {
        store.dead.remove(id)
        store.hidden.remove(id)
        store.deadIgnored.add(id)
        store.save()
        refresh()
        messages.tryEmit("已忽略失效标记并恢复显示")
    }

    fun ignoreAllDead() {
        val ids = store.dead.keys.toList()
        ids.forEach { id ->
            store.dead.remove(id)
            store.hidden.remove(id)
            store.deadIgnored.add(id)
        }
        store.save()
        refresh()
        messages.tryEmit("已恢复 ${ids.size} 个失效电台的显示")
    }

    // ============================================================ 自定义批量导入（M3U）

    /**
     * 解析自定义源文本（多格式）：
     *  - M3U/M3U8：#EXTINF 行取名称，下一行取地址
     *  - 每行「名称,地址」/「名称，地址」/「名称|地址」/「名称\t地址」（名称可为中文、可带括号）
     *  - 只贴地址：自动用域名当名称
     * 地址支持 mp3 / aac / m3u8 / 无扩展名直播流等任意 http(s) 形式
     */
    fun parseM3u(text: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val seen = HashSet<String>()
        var pendingName: String? = null
        var unnamed = 0
        for (raw in text.replace("\r", "").replace("\r\n", "\n").split('\n')) {
            val line0 = raw.trim().trim('"', '\'', '「', '」')
            if (line0.isEmpty()) continue
            if (line0.startsWith("#EXTINF")) {
                pendingName = line0.substringAfter(',', "").trim().trim('"').ifEmpty { null }
                continue
            }
            if (line0.startsWith("#")) continue
            // 定位地址起点
            val iHttp = line0.indexOf("http://").takeIf { it >= 0 }
                ?: line0.indexOf("https://").takeIf { it >= 0 } ?: -1
            if (iHttp < 0) continue
            var url = line0.substring(iHttp)
            // 地址遇到空白 / 中文标点 / 括号 / 句末标点即截断（防止行尾带说明或句号）
            val cut = url.indexOfFirst {
                it == ' ' || it == '\t' || it == '，' || it == '）' || it == ')' || it == '】' ||
                    it == '。' || it == '、' || it == '」' || it == '〉' || it == '>'
            }
            if (cut > 0) url = url.substring(0, cut)
            url = url.trimEnd(',', '，', ';', '；', '|', '"', '\'', '。', '、', '」', '〉', '＞')
            if (!url.startsWith("http://") && !url.startsWith("https://")) continue
            var namePart = line0.substring(0, iHttp).trim()
            namePart = namePart.trimEnd(',', '，', '|', ':', '：', '-', '—', '—', '。', '.', ' ')
            val name = namePart.ifBlank { pendingName } ?: run {
                unnamed++
                val host = url.substringAfter("://").substringBefore('/').substringBefore(':')
                host.ifBlank { "电台$unnamed" }
            }
            pendingName = null
            val key = url
            if (seen.add(key)) out.add(name.take(40) to url)
        }
        return out
    }

    /**
     * 「用链接添加电台」单行输入拆解：兼容把整行「名称,地址」/「名称 地址」/ 只贴地址 粘进来；
     * 返回 (名称或 null, 链接)；不含 http(s) 地址时返回 null。
     */
    fun parseLinkLine(raw: String): Pair<String?, String>? {
        val line = raw.trim().trim('"', '\'', '「', '」')
        if (line.isEmpty()) return null
        val iHttp = line.indexOf("http://").takeIf { it >= 0 }
            ?: line.indexOf("https://").takeIf { it >= 0 } ?: return null
        var url = line.substring(iHttp)
        val cut = url.indexOfFirst {
            it == ' ' || it == '\t' || it == '，' || it == '）' || it == ')' || it == '】' ||
                it == '。' || it == '、' || it == '」' || it == '〉' || it == '>'
        }
        if (cut > 0) url = url.substring(0, cut)
        url = url.trimEnd(',', '，', ';', '；', '|', '"', '\'', '。', '、', '」', '〉', '＞')
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val name = line.substring(0, iHttp).trim()
            .trimEnd(',', '，', '|', ':', '：', '-', '—', '。', '.', '、', '」', ' ').ifEmpty { null }
        return name to url
    }

    fun importM3u(text: String): Int {
        val items = parseM3u(text)
        if (items.isEmpty()) return 0
        var n = 0
        val usedNames = HashSet<String>()
        items.forEach { (rawName, url) ->
            if (store.custom.any { it.url == url }) return@forEach
            var name = rawName.take(40)
            if (name in usedNames || store.custom.any { it.name == name }) {
                // 同名多线路（如「音乐, http://…/01 … /02」）：追加链接尾段/主机名区分，避免重名分不清
                val tail = url.substringBefore('?').trimEnd('/').substringAfterLast('/').take(12)
                    .ifBlank { url.substringAfter("://").substringBefore('/').take(18) }
                val suffix = " " + tail
                // 按最终 40 字上限预留「后缀 + 编号」空间：名字本身已满 40 字时若截断编号会死循环（主线程 ANR）
                fun build(num: String): String {
                    val head = rawName.take((40 - suffix.length - num.length).coerceAtLeast(1))
                    return (head + suffix + num).take(40)
                }
                var k = 2
                var cand = build("")
                while ((cand in usedNames || store.custom.any { it.name == cand }) && k < 1000) {
                    cand = build("($k)")
                    k++
                }
                name = cand
            }
            usedNames.add(name)
            store.seq += 1
            store.custom.add(
                Station(
                    id = "cus-${System.currentTimeMillis().toString(36)}-${store.seq}",
                    name = name, prov = "other", city = "", cat = guessCat(name), url = url,
                    alts = emptyList(), src = "import", freq = "", builtin = false, custom = true,
                )
            )
            n++
        }
        store.save()
        refresh()
        return n
    }

    private fun guessCat(name: String): String = when {
        name.contains("交通") || name.contains("汽车") || name.contains("车") -> "traffic"
        name.contains("音乐") || name.contains("金曲") -> "music"
        name.contains("经济") || name.contains("财经") || name.contains("股市") -> "econ"
        name.contains("文艺") || name.contains("戏曲") || name.contains("故事") || name.contains("评书") -> "culture"
        name.contains("体育") -> "sports"
        name.contains("乡村") || name.contains("农村") -> "rural"
        name.contains("新闻") || name.contains("综合") -> "news"
        else -> "other"
    }

    // ============================================================ 定位

    private var coldStartLocateDone = false
    private var pendingManualLocate = false
    /** 定位代次：清除定位 / 手动选择地区 / 新一轮定位会让在途定位结果作废（不覆盖用户操作） */
    private var locateSeq = 0

    /**
     * 冷启动定位一次：每次进程启动（ViewModel 首次创建）只尝试一次，与旋转/重组无关。
     * 有权限 → 系统定位（精度优先）；无权限 → 通知 UI 主动弹出系统权限申请（应用内只有冷启动与点击「重新定位」会触发定位）。
     * 用户手动选择的地区（src=manual）冷启动不打扰。
     */
    fun autoLocateOnColdStart() {
        if (coldStartLocateDone) return
        coldStartLocateDone = true
        if (_ui.value.locating) return
        if (store.geo?.src == "manual") return
        if (!locator.hasLocationPermission()) {
            pendingManualLocate = false
            _ui.update { it.copy(requestLocatePermission = true) }
            return
        }
        startLocate(manual = false)
    }

    /** 点击「重新定位」/「定位本地」：手动获取（无权限先通知 UI 弹权限申请） */
    fun locateManually() {
        if (_ui.value.locating || _ui.value.requestLocatePermission) return
        if (!locator.hasLocationPermission()) {
            pendingManualLocate = true
            _ui.update { it.copy(requestLocatePermission = true) }
            return
        }
        startLocate(manual = true)
    }

    /** UI 已弹出权限申请：消耗一次性信号（避免重组重复弹） */
    fun consumeLocatePermissionRequest() {
        _ui.update { if (it.requestLocatePermission) it.copy(requestLocatePermission = false) else it }
    }

    /** 系统权限申请结果回调（冷启动 / 手动触发共用） */
    fun onLocatePermissionResult(granted: Boolean) {
        val manual = pendingManualLocate
        pendingManualLocate = false
        if (granted) {
            startLocate(manual)
            return
        }
        if (manual) {
            messages.tryEmit("未授予定位权限，无法使用系统定位")
        } else if (store.geo == null) {
            // 冷启动被拒且从未定位过：复用统一起点（无权限跳过系统定位 → IP 兜底，标注网络位置可能不准）
            startLocate(manual = false)
        } else {
            messages.tryEmit("未授予定位权限，继续使用上次定位")
        }
    }

    /** 系统定位 →（手动点击或从未定位过）IP 兜底 → 海外兜底；冷启动自动定位不覆盖手动选的地区 */
    private fun startLocate(manual: Boolean) {
        if (_ui.value.locating) return
        val seq = ++locateSeq
        _ui.update { it.copy(locating = true) }
        viewModelScope.launch {
            try {
                val hadGeo = store.geo != null
                val gps = runCatching { locator.locateGps() }.getOrNull()
                if (seq != locateSeq) return@launch // 在途被用户手动选地区/清除定位作废
                val loc: GeoLoc? = gps ?: if (manual || !hadGeo) runCatching { locator.locateByIp() }.getOrNull() else null
                if (seq != locateSeq) return@launch
                if (loc != null) {
                    val cur = store.geo
                    if (!manual && cur?.src == "manual") {
                        messages.tryEmit("已保留手动选择的地区：${regionName(cur)}")
                    } else {
                        val changed = cur == null || cur.prov != loc.prov || cur.city != loc.city
                        applyGeo(loc)
                        if (manual || changed) messages.tryEmit("已定位：${regionName(loc)}（${locSrcLabel(loc.src)}）")
                    }
                } else if (manual || !hadGeo) {
                    // 系统定位无结果：海外/全球位置兜底（GeoNames 最近城市 + ipwho.is，不改中国省市筛选）
                    val w = runCatching { locator.locateWorldByIp(worldGeo) }.getOrNull()
                    if (seq == locateSeq) {
                        if (w != null) {
                            worldLoc = w
                            _ui.update { it.copy(world = w) }
                            messages.tryEmit("已定位：${w.countryName}${if (w.city.isNotBlank()) " · " + w.city else ""}（网络位置）")
                        } else if (manual) {
                            messages.tryEmit("定位失败：请检查定位权限或网络，也可手动选择地区")
                        }
                    }
                } // 冷启动且已有定位：系统定位失败时保留旧值，静默
            } finally {
                _ui.update { if (it.locating) it.copy(locating = false) else it }
            }
        }
    }

    private fun applyGeo(loc: GeoLoc) {
        store.geo = loc
        worldLoc = worldGeo.fromGeo(loc, db.provinces.map { it.id }.toSet())
        store.save()
        refresh()
    }

    fun regionName(loc: GeoLoc): String {
        val p = db.provName(loc.prov)
        return if (loc.city.isNotBlank()) "$p · ${loc.city}" else p
    }

    fun locSrcLabel(src: String): String = when (src) {
        "gps" -> "系统定位"
        "ip" -> "网络位置"
        else -> "手动选择"
    }

    fun setGeoManual(prov: String, city: String = "") {
        locateSeq++ // 在途定位作废
        val loc = GeoLoc(prov = prov, city = city, src = "manual", at = System.currentTimeMillis())
        applyGeo(loc)
        messages.tryEmit("已切换到：${regionName(loc)}")
    }

    fun clearGeo() {
        locateSeq++
        store.geo = null
        worldLoc = null
        store.save()
        _ui.update { it.copy(world = null) }
        refresh()
        messages.tryEmit("已清除定位")
    }

    /** 手动选城市列表：优先 CnGeo 地区表的地级市口径（与电台 city 字段一致），空则退回内置城市点 */
    fun cityNamesOfProv(prov: String): List<String> {
        val cl = runCatching { CnGeo.cityNamesOfProv(prov) }.getOrDefault(emptyList())
        if (cl.isNotEmpty()) return cl
        return db.province(prov)?.cities?.map { it.name } ?: emptyList()
    }

    // ============================================================ 失效检测（体检）

    /**
     * 体检单个电台：依次尝试候选线路（主线路 + 备用源），
     * 若主线路失效但备用可用，会自动写入本地覆盖（相当于自动重新配置）。
     * 返回对用户可读的结果说明。
     */
    suspend fun retestStation(st: Station, updateStore: Boolean = true): String {
        if (PlaylistResolver.looksLikePlaylist(st.url)) return "播单电台：播放时自动解析曲目列表，无需检测直播线路"
        val urls = st.candidates
        if (urls.isEmpty()) return "未配置有效的流地址"
        var okUrl: String? = null
        var lastNote = ""
        for (u in urls) {
            val r = LinkProbe.check(u)
            if (r.ok) {
                okUrl = u
                break
            } else {
                lastNote = r.note.ifEmpty { "不可用" }
            }
        }
        if (updateStore) {
            if (okUrl != null) {
                if (okUrl != urls.first()) {
                    // 自动切换到可用备用线路（自定义台写回自定义列表，内置台写本地覆盖）
                    applyReconfiguredUrl(st, okUrl, urls.filter { it != okUrl })
                }
                store.dead.remove(st.id)
                store.deadIgnored.remove(st.id)
                store.hidden.remove(st.id)
                store.save()
                refresh()
            } else {
                store.dead[st.id] = DeadInfo(System.currentTimeMillis(), urls.first(), lastNote)
                store.hidden.add(st.id)
                store.save()
                refresh()
            }
        }
        return if (okUrl != null) "线路可用" + (if (okUrl != urls.first()) "（已改用备用源）" else "") else "不可用：$lastNote"
    }

    /** 将重新配置后的线路写回：自定义台改自定义项，内置台写本地覆盖 */
    private fun applyReconfiguredUrl(st: Station, url: String, alts: List<String>) {
        if (st.custom) {
            val i = store.custom.indexOfFirst { it.id == st.id }
            if (i >= 0) store.custom[i] = store.custom[i].copy(url = url, alts = alts)
        } else {
            val prev = store.overrides[st.id]
            store.overrides[st.id] = Override(url = url, alts = alts, name = prev?.name, cat = prev?.cat, freq = prev?.freq, synced = true, syncAt = prev?.syncAt, syncFrom = prev?.syncFrom, manual = false)
        }
    }

    /** 一键体检：测试当前显示的电台 + 已标记失效的电台（若复活则自动恢复），全失效的自动隐藏 */
    fun startScan() {
        if (_ui.value.scan.running) return
        val state = _ui.value
        val targets = LinkedHashMap<String, Station>()
        state.visible.filter { !it.world }.forEach { targets[it.id] = it }
        state.all.filter { it.id in state.dead }.forEach { targets[it.id] = it }
        val testable = targets.values.filter {
            it.candidates.isNotEmpty() && it.id !in state.deleted && !PlaylistResolver.looksLikePlaylist(it.url)
        }
        val skipped = targets.size - testable.size
        if (testable.isEmpty()) {
            messages.tryEmit("没有可检测的电台")
            return
        }
        val token = ++scanToken
        _ui.update { it.copy(scan = ScanState(running = true, total = testable.size, skipped = skipped)) }
        scanJob = viewModelScope.launch {
            val deadFound = java.util.Collections.synchronizedList(ArrayList<Station>())
            val sem = Semaphore(6)
            try {
                coroutineScope {
                    testable.map { st ->
                        async {
                            sem.withPermit {
                                val urls = st.candidates.take(3)
                                var okUrl: String? = null
                                var note = ""
                                for (u in urls) {
                                    val r = LinkProbe.check(u)
                                    if (r.ok) {
                                        okUrl = u
                                        break
                                    }
                                    note = r.note.ifEmpty { "不可用" }
                                }
                                withContext(Dispatchers.Main) {
                                    if (scanToken != token) return@withContext
                                    val wasDead = state.dead.containsKey(st.id)
                                    if (okUrl != null) {
                                        if (okUrl != urls.first()) {
                                            applyReconfiguredUrl(st, okUrl, urls.filter { it != okUrl })
                                        }
                                        if (wasDead) {
                                            // 之前标记失效的台复活：解除失效并恢复显示
                                            store.dead.remove(st.id)
                                            store.hidden.remove(st.id)
                                        }
                                    } else {
                                        deadFound.add(st)
                                        store.dead[st.id] = DeadInfo(System.currentTimeMillis(), urls.first(), note)
                                        store.hidden.add(st.id)
                                    }
                                    _ui.update { s ->
                                        s.copy(
                                            scan = s.scan.copy(
                                                done = s.scan.done + 1,
                                                dead = deadFound.size,
                                                current = st.name,
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }.awaitAll()
                }
                if (scanToken != token) return@launch
                val summary = ScanSummary(System.currentTimeMillis(), testable.size, deadFound.size, skipped)
                store.lastScan = summary
                store.save()
                refresh()
                _ui.update { it.copy(scan = it.scan.copy(running = false), lastScan = summary) }
                messages.tryEmit(
                    if (deadFound.isEmpty()) "体检完成：共测试 ${testable.size} 台，全部可用"
                    else "体检完成：测试 ${testable.size} 台，失效 ${deadFound.size} 台已自动隐藏，可到「管理 → 失效电台」重新配置"
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                store.save()
                refresh()
                _ui.update { it.copy(scan = it.scan.copy(running = false)) }
                messages.tryEmit("已停止体检")
            }
        }
    }

    fun cancelScan() {
        scanToken++
        scanJob?.cancel()
        scanJob = null
        _ui.update { it.copy(scan = it.scan.copy(running = false)) }
    }

    /** 自动为失效电台换用可用的备用源 */
    /**
     * 失效电台「自动换源」：**先从网上重新拉地址**，再回退到本地候选。
     *
     * 顺序（每台）：
     *   1) 主源 RoamDial 按台名查最新流地址（这是关键：广播机构换 CDN 后，
     *      本地存的老地址、内置备用地址往往一起失效，只在本地轮换没有意义）
     *   2) 联网拿到的地址逐个探测，第一个能通的就用它写回本地
     *   3) 联网拿不到 / 都不通 → 再试本地已有候选（内置备用源 + 已缓存的链接）
     *   4) 全都不行 → 标记为仍未修复，提示手动填写
     */
    fun autoFixDead() {
        val list = _ui.value.all.filter { it.id in store.dead && it.id !in store.deleted }
        if (list.isEmpty()) {
            messages.tryEmit("当前没有失效电台")
            return
        }
        if (_ui.value.sync.running) {
            messages.tryEmit("正在更新中，请稍候再试")
            return
        }
        _ui.update {
            it.copy(
                sync = it.sync.copy(running = true, done = 0, total = list.size, updated = 0, current = ""),
                global = it.global.copy(catalogLoading = false),
            )
        }
        viewModelScope.launch {
            var fixed = 0
            var online = 0
            for ((idx, st) in list.withIndex()) {
                _ui.update {
                    it.copy(sync = it.sync.copy(done = idx, current = st.name, updated = fixed))
                }
                var okUrl: String? = null
                var rest: List<String> = emptyList()

                // ---- 1) 先联网拉最新地址 ----
                val fetched = fetchMultiSources(st)
                if (fetched.isNotEmpty()) {
                    val ranked = rankBySpeed(fetched, sync = true)
                    val best = pickBest(ranked) ?: ranked.first()
                    if (best.ok) {
                        okUrl = best.url
                        // 备用源按测速顺序（弱网优先更扛得住的源，正常带宽先高音质备源）
                        rest = ranked.map { it.url }.filter { it != okUrl }
                        online++
                    }
                }

                // ---- 2) 回退：本地候选 ----
                if (okUrl == null) {
                    val local = LinkedHashSet<String>()
                    st.candidates.forEach { local.add(it) }
                    st.alts.forEach { local.add(it) }
                    StreamStore.get(application, "cn:" + st.id)?.let {
                        local.add(it.url)
                        local.addAll(it.alts)
                    }
                    for (u in local) {
                        if (u == st.url && st.edited) continue
                        val r = try {
                            LinkProbe.check(u, 7000)
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            throw ce
                        } catch (_: Exception) {
                            null
                        }
                        if (r != null && r.ok) {
                            okUrl = u
                            rest = local.filter { it != u }
                            break
                        }
                    }
                }

                if (okUrl != null) {
                    applyReconfiguredUrl(st, okUrl, rest.take(16))
                    // 顺带把新地址写进本地链接库，之后播放直接用
                    runCatching { StreamStore.put(application, "cn:" + st.id, okUrl, rest.take(16)) }
                    store.dead.remove(st.id)
                    store.hidden.remove(st.id)
                    store.deadIgnored.remove(st.id)
                    fixed++
                    _ui.update { it.copy(sync = it.sync.copy(updated = fixed)) }
                }
            }
            store.save()
            refresh()
            _ui.update { it.copy(sync = it.sync.copy(running = false, current = "", lastAt = System.currentTimeMillis(), lastUpdated = fixed)) }
            messages.tryEmit(
                when {
                    fixed == 0 -> "联网也没取到可用地址，请手动填写（${list.size} 台全部失败）"
                    else -> "已修复 $fixed/${list.size} 个失效电台，其中 $online 台的地址是从网上的新拉取的"
                }
            )
        }
    }

    /** 失效电台取新地址：优先 RoamDial 目录 id，其次按台名搜索 */
    private suspend fun fetchFreshUrls(st: Station): List<String> {
        // 全球台（g-rd-<id>）：按目录 id 直接取
        if (st.id.startsWith("g-rd-")) {
            val row = GlobalCatalog.byId(st.id.removePrefix("g-rd-"))
            if (row != null) {
                return runCatching { StreamStore.resolve(application, GlobalCatalog.toStation(row)) }
                    .getOrNull().orEmpty()
            }
        }
        // 内置 / 自定义台：按台名去 RoamDial 查
        return runCatching {
            val e = StreamStore.resolveLegacy(application, "dead:" + st.id + ":" + System.currentTimeMillis(), st)
            if (e == null) emptyList() else (listOf(e.url) + e.alts)
        }.getOrNull().orEmpty()
    }

    // ============================================================ 全球电台（RoamDial + Radio Browser + GeoNames）

    /**
     * 准备全量目录：先读本地缓存（秒开），没有或过期再下载解析 44,020 台。
     * 完成后「全球」页就能列出全部电台，而不是被搜索接口的 25 条上限卡住。
     */
    /**
     * 「更新电台」：从 RoamDial 拉最新**名称清单**（不含流链接），存本地。
     * 只刷新名称 / 分类 / 国家；已存在本地的流链接完全不动（StreamStore 独立保存）。
     */
    fun updateStations() {
        if (_ui.value.global.catalogLoading) return
        _ui.update { it.copy(global = it.global.copy(catalogLoading = true, error = "")) }
        viewModelScope.launch {
            val r = runCatching { GlobalCatalog.refresh(application) }
            r.onSuccess { n ->
                _ui.update {
                    it.copy(
                        global = it.global.copy(
                            catalogLoading = false, catalogReady = true,
                            catalogSize = n, catalogBuiltAt = GlobalCatalog.snapshot,
                        ),
                        sync = it.sync.copy(lastAt = System.currentTimeMillis(), lastUpdated = n),
                    )
                }
                rebuildAll()
                val g = _ui.value.global
                if (g.loaded) globalSearch(g.query, g.genre, g.country, g.city)
                messages.tryEmit("电台清单已更新：$n 台（已存链接的电台不受影响）")
            }.onFailure { e ->
                _ui.update {
                    it.copy(global = it.global.copy(catalogLoading = false, error = "更新失败：" + GlobalApi.describeError(e)))
                }
                messages.tryEmit("更新电台失败：" + GlobalApi.describeError(e))
            }
        }
    }

    fun ensureCatalog(force: Boolean = false) {
        if (_ui.value.global.catalogLoading) return
        // 先读本地名称清单（有就直接用，不联网）
        if (!force && GlobalCatalog.loadCache(application)) {
            _ui.update {
                it.copy(global = it.global.copy(catalogReady = true, catalogSize = GlobalCatalog.size, catalogBuiltAt = GlobalCatalog.snapshot))
            }
            rebuildAll()
            return
        }
        // 本地没有（或强制刷新）：走「更新电台」
        _ui.update { it.copy(global = it.global.copy(catalogLoading = true, error = "")) }
        viewModelScope.launch {
            val r = runCatching { GlobalCatalog.refresh(application) }
            r.onSuccess { n ->
                _ui.update {
                    it.copy(
                        global = it.global.copy(
                            catalogLoading = false, catalogReady = true,
                            catalogSize = n, catalogBuiltAt = GlobalCatalog.snapshot,
                        ),
                        sync = it.sync.copy(lastAt = System.currentTimeMillis(), lastUpdated = n),
                    )
                }
                rebuildAll()
                // 首屏可能在清单就绪前用 25 条接口查过，这里自动重查
                val g = _ui.value.global
                if (g.loaded) globalSearch(g.query, g.genre, g.country, g.city)
                messages.tryEmit("电台清单已就绪：$n 台")
            }.onFailure { e ->
                _ui.update {
                    it.copy(global = it.global.copy(catalogLoading = false, error = "更新失败：" + GlobalApi.describeError(e)))
                }
            }
        }
    }

    /** 搜索全球电台：同时查 RoamDial（探测目录）与 Radio Browser（多镜像），按 台名+国家 去重合并 */
    private companion object {
        /** 首屏条数 / 每次自动加载的增量（流式加载） */
        const val PAGE_FIRST = 60
        const val PAGE_STEP = 60
        /** 单次检索最多保留的命中数（避免 4 万条全进内存） */
        const val CATALOG_HIT_CAP = 5000
    }

    /** 当前结果在主源全量目录里的完整命中数（用于分页） */
    private var catalogHits: List<GlobalStation> = emptyList()

    fun globalSearch(query: String, genre: String, country: String = "", city: String = "") {
        val seq = ++globalSeq
        _ui.update { it.copy(global = it.global.copy(query = query, genre = genre, country = country, city = city, loading = true, error = "")) }
        globalJob?.cancel()
        globalJob = viewModelScope.launch {
            val res = runCatching { GlobalApi.search(query, country, genre, city) }
            res.onSuccess { r ->
                if (seq != globalSeq) return@onSuccess
                // 主源全量目录命中：本地分页，先把前 PAGE_FIRST 台给界面
                val fromCatalog = GlobalCatalog.isLoaded && r.note.startsWith("主源 RoamDial 全量目录")
                catalogHits = if (fromCatalog) GlobalCatalog.search(query, genre, country, city, limit = CATALOG_HIT_CAP) else emptyList()
                val first = if (fromCatalog) catalogHits.take(PAGE_FIRST) else r.stations
                val truncated = fromCatalog && catalogHits.size > first.size
                _ui.update { st ->
                    st.copy(
                        global = st.global.copy(
                            loading = false, loaded = true,
                            stations = first,
                            sourceNote = if (fromCatalog) {
                                "主源 RoamDial 全量目录 ${GlobalCatalog.size} 台 · 命中 ${catalogHits.size} 台"
                            } else r.note,
                            truncated = truncated,
                            hitTotal = if (fromCatalog) catalogHits.size else r.stations.size,
                            catalogReady = GlobalCatalog.isLoaded,
                            catalogSize = GlobalCatalog.size,
                            error = if (first.isEmpty()) "没有找到匹配的电台，换个关键词或筛选条件试试" else "",
                        )
                    )
                }
            }.onFailure { e ->
                if (seq != globalSeq) return@onFailure
                catalogHits = emptyList()
                _ui.update { st ->
                    st.copy(
                        global = st.global.copy(
                            loading = false, loaded = true,
                            stations = emptyList(), sourceNote = "", truncated = false,
                            error = GlobalApi.describeError(e),
                        )
                    )
                }
            }
        }
    }

    /** 「继续加载」：从全量目录的命中结果里再取一批 */
    /**
     * 流式加载下一批（滚动到接近底部时自动触发）。
     * 只追加一页，避免一次性把几千条塞进列表导致卡顿。
     */
    fun globalLoadMore() {
        val cur = _ui.value.global
        if (cur.loadingMore || cur.loading) return
        if (cur.stations.size >= catalogHits.size) {
            if (cur.truncated) _ui.update { it.copy(global = it.global.copy(truncated = false)) }
            return
        }
        _ui.update { it.copy(global = it.global.copy(loadingMore = true)) }
        viewModelScope.launch {
            // 让骨架屏能显示出来（本地检索本身很快）
            yield()
            val nextSize = (cur.stations.size + PAGE_STEP).coerceAtMost(catalogHits.size)
            val next = catalogHits.subList(0, nextSize)
            _ui.update {
                it.copy(
                    global = it.global.copy(
                        stations = next,
                        loadingMore = false,
                        truncated = nextSize < catalogHits.size,
                    )
                )
            }
        }
    }

    /**
     * 手动用备用源补全当前列表：只在末尾追加主源没有的台（主源始终排前面）。
     * 主源结果偏少（前缀匹配）或想扩大范围时由用户点「备用源补全」触发。
     */
    fun globalSupplement() {
        val cur = _ui.value.global
        if (cur.loading || cur.stations.isEmpty()) return
        val seq = ++globalSeq
        _ui.update { it.copy(global = it.global.copy(loading = true, error = "")) }
        viewModelScope.launch {
            val res = runCatching { GlobalApi.supplementWithFallback(cur.query, cur.country, cur.genre, cur.stations) }
            res.onSuccess { r ->
                if (seq != globalSeq) return@onSuccess
                _ui.update { st ->
                    st.copy(
                        global = st.global.copy(
                            loading = false,
                            stations = r.stations,
                            sourceNote = r.note,
                            error = "",
                        )
                    )
                }
                val added = r.stations.size - cur.stations.size
                messages.tryEmit(if (added > 0) "已用备用源补全 $added 台" else "备用源没有更多可补充的电台")
            }.onFailure { e ->
                if (seq != globalSeq) return@onFailure
                _ui.update { it.copy(global = it.global.copy(loading = false)) }
                messages.tryEmit("补全失败：" + GlobalApi.describeError(e))
            }
        }
    }

    /**
     * 随手转地球：主源 RoamDial 随机调台（带 ICY 曲目）；
     * 主源连不上 → 备用源 Radio Browser 随机；两源都不行 → 从当前列表里随机挑一个。
     */
    fun globalRandom() {
        viewModelScope.launch {
            val f = _ui.value.global
            val rd = runCatching { RoamDialApi.random(f.country, f.genre) }
            val gs = rd.getOrNull()
            if (gs != null) {
                messages.tryEmit("转到了：${gs.name} · ${GlobalFmt.countryDisplay(gs)}")
                playGlobal(gs, emptyList())
                return@launch
            }
            val rb = runCatching { RadioBrowserApi.random(f.country, f.genre) }
            val alt = rb.getOrNull()
            if (alt != null) {
                messages.tryEmit("主源不可用，已用备用源转到了：${alt.name} · ${GlobalFmt.countryDisplay(alt)}")
                playGlobal(alt, emptyList())
                return@launch
            }
            val pool = _ui.value.global.stations
            if (pool.isNotEmpty()) {
                val pick = pool.random()
                messages.tryEmit("转到了（当前列表）：${pick.name} · ${GlobalFmt.countryDisplay(pick)}")
                playGlobal(pick, pool)
            } else {
                messages.tryEmit("随机调台失败：主源 " + GlobalApi.describeError(rd.exceptionOrNull() ?: RuntimeException("网络不可用")))
            }
        }
    }

    /** 播放全球电台：解析真实流地址（RoamDial /api/stations/{id} 或 RB url_resolved）→ 转 Station → 走现有播放器 */
    fun playGlobal(gs: GlobalStation, queue: List<GlobalStation> = emptyList()) {
        if (_ui.value.global.resolvingId == gs.id) return
        globalQueue = if (queue.isEmpty()) listOf(gs) else queue
        globalCurrent = gs
        val cached = StreamStore.has(application, gs.source + ":" + gs.id)
        _ui.update {
            it.copy(
                global = it.global.copy(
                    resolvingId = gs.id, nowTitle = gs.nowTitle, nowStationId = gs.id,
                    playbackHint = if (cached) "使用本地已存链接" else "首次播放，正在获取链接…",
                )
            )
        }
        viewModelScope.launch {
            // 第一次播放才取链接；取到写入本地，之后直接用本地
            val urls = runCatching { StreamStore.resolve(application, gs) }.getOrNull().orEmpty()
            if (urls.isEmpty()) {
                _ui.update { it.copy(global = it.global.copy(resolvingId = "", playbackHint = "")) }
                messages.tryEmit("无法播放「${gs.name}」：该台暂时取不到可用链接")
                return@launch
            }
            val st = GlobalApi.stationOf(gs, urls)
            _ui.update { it.copy(global = it.global.copy(resolvingId = "", playbackHint = "")) }
            play(st) // play() 内部已调用 updateQueue()
            if (gs.source == "rd") fetchGlobalNow(gs)
        }
    }

    private fun fetchGlobalNow(gs: GlobalStation) {
        viewModelScope.launch {
            val t = GlobalApi.nowTitle(gs)
            _ui.update { st ->
                if (st.global.nowStationId == gs.id) st.copy(global = st.global.copy(nowTitle = t)) else st
            }
        }
    }

    /** 刷新当前全球电台的实时曲目（ICY）；页面可见时定时调用 */
    fun refreshGlobalNow() {
        val gs = globalCurrent ?: return
        if (gs.source != "rd") return
        if (_ui.value.current?.id != "g-${gs.source}-${gs.id}") return
        fetchGlobalNow(gs)
    }

    /** 全球电台加入春雷频道簿（可同时收藏）：解析流 → 写入自定义电台 → refresh 后可见/可编辑/可体检 */
    fun saveGlobalStation(gs: GlobalStation, fav: Boolean = true) {
        viewModelScope.launch {
            messages.tryEmit("正在保存「${gs.name}」…")
            val res = runCatching { GlobalApi.toPlayable(gs) }
            res.onFailure {
                messages.tryEmit("保存失败：${GlobalApi.describeError(it)}")
                return@launch
            }
            val st0 = res.getOrThrow()
            val dup = _ui.value.all.firstOrNull { it.url == st0.url }
            val targetId: String
            if (dup != null) {
                targetId = dup.id
            } else {
                store.seq += 1
                val baseId = ("gc-" + gs.source + "-" + gs.id).replace(Regex("[^A-Za-z0-9_-]"), "").take(30)
                val id = if (store.custom.any { it.id == baseId } || db.stations.any { it.id == baseId }) {
                    "gc-${System.currentTimeMillis().toString(36)}"
                } else baseId
                store.custom.add(
                    st0.copy(
                        id = id, builtin = false, custom = true, edited = false,
                        src = if (gs.source == "rb") "radiobrowser" else "roamdial",
                        verified = gs.healthOk == true,
                    )
                )
                targetId = id
                store.save()
                refresh()
            }
            if (fav && targetId !in store.favs) {
                store.favs.add(targetId)
                store.save()
                refresh()
            }
            messages.tryEmit(
                when {
                    dup != null -> if (fav) "频道簿里已有「${dup.name}」，已加入收藏" else "频道簿里已有「${dup.name}」"
                    fav -> "已加入「我的电台」并收藏「${gs.name}」"
                    else -> "已把「${gs.name}」加入自定义电台"
                }
            )
        }
    }

    // ============================================================ 首页集合自定义

    /** 保存首页要显示的集合芯片（按传入顺序展示） */
    fun setHomeChips(keys: List<String>) {
        store.homeChips.clear()
        keys.distinct().forEach { k -> if (k.isNotBlank()) store.homeChips.add(k) }
        if (store.homeChips.isEmpty()) store.homeChips.addAll(HomeChips.defaultEnabled)
        store.save()
        refresh()
        messages.tryEmit("首页电台集合已更新（${store.homeChips.size} 项）")
    }

    /** 加/减一个集合芯片 */
    fun toggleHomeChip(key: String) {
        val cur = store.homeChips.toMutableList()
        if (cur.contains(key)) cur.remove(key) else cur.add(key)
        setHomeChips(cur)
    }

    fun resetHomeChips() {
        setHomeChips(HomeChips.defaultEnabled)
    }

    // ============================================================ 首页电台排序

    /**
     * 切换首页电台排序模式。
     *  - 切到其它模式不会清空手动顺序：之后切回「手动排序」会恢复上次手动排列；
     *  - 仅在「手动排序」且此前从未手工排过（manualOrder 为空）时，用 [seedOrder]（当前列表此刻的显示顺序）作为初始手动顺序，
     *    让用户从当前看到的顺序开始微调，避免首次切换时顺序跳变。
     */
    fun setHomeSort(mode: String, seedOrder: List<String> = emptyList()) {
        val m = StationSort.normalize(mode)
        store.homeSort = m
        if (m == StationSort.MANUAL && store.manualOrder.isEmpty() && seedOrder.isNotEmpty()) {
            val seed = StationSort.sanitize(seedOrder)
            if (seed.isNotEmpty()) {
                store.manualOrder.clear()
                store.manualOrder.addAll(seed)
            }
        }
        store.save()
        _ui.update { it.copy(homeSort = m, manualOrder = store.manualOrder.toList()) }
    }

    /** 手动排序：在当前首页列表可见电台 [visibleIds] 内把 [id] 上（-1）/ 下（+1）移 [delta] 位并保存（其它模式切换后仍保留） */
    fun moveManualStation(id: String, delta: Int, visibleIds: List<String>) {
        val cur = store.manualOrder.toList()
        val next = StationSort.move(cur, visibleIds, id, delta)
        if (next == cur) return
        store.manualOrder.clear()
        store.manualOrder.addAll(next)
        store.save()
        _ui.update { it.copy(manualOrder = store.manualOrder.toList()) }
    }

    // ============================================================ 自定义分组电台（首页分组芯片）

    /** 发布分组与首页芯片最新快照（只改这两项，不触发整表 refresh） */
    private fun publishGroups() {
        _ui.update {
            it.copy(
                groups = store.groups.map { g -> StationGroup(g.id, g.name, g.ids.toList()) },
                homeChips = store.homeChips.toList(),
            )
        }
    }

    /** 新建分组；[addToHome] 为真时同时把分组芯片加到首页芯片条末尾（芯片条「＋」弹层里新建时由弹层自己勾选保存） */
    fun createGroup(name: String, addToHome: Boolean = true): String? {
        val nm = name.trim().take(16)
        if (nm.isEmpty()) {
            messages.tryEmit("请填写分组名称")
            return null
        }
        val id = "g" + System.currentTimeMillis().toString(36) + store.groups.size
        store.groups.add(StationGroup(id, nm, emptyList()))
        val key = HomeChips.groupKey(id)
        if (addToHome && key !in store.homeChips) store.homeChips.add(key)
        store.save()
        publishGroups()
        messages.tryEmit("已新建分组「$nm」，可在电台 ⋯ 菜单「加入分组」里添加电台")
        return id
    }

    fun renameGroup(id: String, name: String) {
        val nm = name.trim().take(16)
        val i = store.groups.indexOfFirst { it.id == id }
        if (i < 0) return
        if (nm.isEmpty()) {
            messages.tryEmit("分组名称不能为空")
            return
        }
        store.groups[i] = store.groups[i].copy(name = nm)
        store.save()
        publishGroups()
        messages.tryEmit("分组已重命名为「$nm」")
    }

    /** 删除分组：同步移除首页芯片与已选中的芯片状态 */
    fun deleteGroup(id: String) {
        val i = store.groups.indexOfFirst { it.id == id }
        if (i < 0) return
        val g = store.groups.removeAt(i)
        val key = HomeChips.groupKey(id)
        store.homeChips.remove(key)
        if (store.homeChips.isEmpty()) store.homeChips.addAll(HomeChips.defaultEnabled)
        if (store.uiChip == key) store.uiChip = "all"
        store.save()
        publishGroups()
        messages.tryEmit("已删除分组「${g.name}」")
    }

    /** 把电台加入/移出分组（保持加入顺序；返回操作后是否在组内） */
    fun setGroupMember(groupId: String, stationId: String, member: Boolean): Boolean {
        val i = store.groups.indexOfFirst { it.id == groupId }
        if (i < 0) return false
        val g = store.groups[i]
        val ids = g.ids.toMutableList()
        if (member) {
            if (stationId !in ids) ids.add(stationId)
        } else ids.remove(stationId)
        store.groups[i] = g.copy(ids = ids)
        store.save()
        publishGroups()
        return member
    }

    // ============================================================ 线路同步（手动 → 存本地）

    /**
     * 手动同步线路：按台名去主源 RoamDial 取最新流地址，**写入本地保存**。
     * 之后播放直接用本地地址；想更新时再点一次即可。
     * @param scope "all" 全部可见台；"current" 只同步当前播放的台
     */
    fun syncStreams(scope: String = "all") {
        if (_ui.value.sync.running) return
        val targets = when (scope) {
            "current" -> listOfNotNull(_ui.value.current).filter { !PlaylistResolver.looksLikePlaylist(it.url) }
            else -> _ui.value.visible.filter { !it.id.startsWith("g-") && !PlaylistResolver.looksLikePlaylist(it.url) }
        }
        if (targets.isEmpty()) {
            messages.tryEmit("没有可同步的电台")
            return
        }
        _ui.update { it.copy(sync = it.sync.copy(running = true, done = 0, total = targets.size, updated = 0, current = "")) }
        syncCancel = false
        viewModelScope.launch {
            var done = 0
            var updated = 0
            for (st in targets) {
                if (syncCancel) break
                _ui.update { it.copy(sync = it.sync.copy(done = done, total = targets.size, updated = updated, current = st.name)) }
                val cur = station(st.id) ?: st
                val urls = runCatching { fetchMultiSources(cur) }.getOrNull().orEmpty()
                if (urls.isNotEmpty()) {
                    val ranked = rankBySpeed(urls, sync = true)
                    val best = pickBest(ranked) ?: ranked.first()
                    val ordered = ranked.map { it.url }
                    val primary = best.url
                    val alts = ordered.filter { it != primary }.take(16)
                    if (cur.url != primary || cur.alts != alts) {
                        writeStationSources(cur, primary, alts, manual = false, syncAt = System.currentTimeMillis(), syncFrom = "多源测速")
                        updated++
                    }
                }
                done++
                _ui.update { it.copy(sync = it.sync.copy(done = done, total = targets.size, updated = updated)) }
            }
            refresh()
            _ui.update {
                it.copy(
                    sync = it.sync.copy(
                        running = false, current = "",
                        lastAt = System.currentTimeMillis(), lastUpdated = updated,
                    )
                )
            }
            messages.tryEmit((if (syncCancel) "已停止，本次" else "已") + "同步 ${updated} 台线路（多渠道测速选主源）")
        }
    }

    /** 停止线路同步 */
    fun cancelSync() {
        syncCancel = true
        messages.tryEmit("正在停止同步…已同步的部分已保存")
    }

    /** 获取多个源（电台菜单里的「同步此台线路」与线路页「重新获取多个源」共用：多渠道 + 测速选最快） */
    fun syncOneStation(st: Station) {
        viewModelScope.launch {
            messages.tryEmit("正在获取「${st.name}」的多个源并测速…")
            val msg = refetchSources(st)
            messages.tryEmit(msg)
        }
    }

    // ============================================================ 备份 / 恢复

    fun exportJson(customOnly: Boolean = false): String {
        val o = store.toJson()
        if (customOnly) {
            runCatching { o.put("syncScope", "custom") }
        } else {
            // 音效设置（EQ / 响度均衡 / BassBoost / 环绕 / 混响）纳入整库备份与蓝牙同步
            runCatching {
                o.put("fx", JSONObject().apply {
                    put("eqEnabled", AudioEq.isEnabled(application))
                    put("eqPreset", AudioEq.preset(application))
                    put("eqBands", JSONArray(AudioEq.bands(application).toList()))
                    put("loudnessEnabled", AudioLoudness.isEnabled(application))
                    put("loudnessLevel", AudioLoudness.levelOf(application))
                    put("bassEnabled", AudioFx.bassEnabled)
                    put("bassLevel", AudioFx.bassLevel)
                    put("surroundEnabled", AudioFx.surroundEnabled)
                    put("surroundLevel", AudioFx.surroundLevel)
                    put("reverbEnabled", AudioFx.reverbEnabled)
                    put("reverbPreset", AudioFx.reverbPreset)
                    put("tuneNoiseEnabled", AudioFx.tuneNoiseEnabled)
                    put("tuneNoiseVolume", AudioFx.tuneNoiseVolume)
                    put("tuneNoiseVolumeScaled", true)
                    put("tuneNoiseFlutter", AudioFx.tuneNoiseFlutter)
                    put("tuneNoiseOnInterrupt", AudioFx.tuneNoiseOnInterrupt)
                })
            }
        }
        return o.toString(1)
    }

    /** 备份里的沙沙大小：新备份标了 tuneNoiseVolumeScaled=true；v1.26.0 旧备份为旧标定（旧 15%=新 50%）→ 换算 */
    private fun backupTuneNoiseVolume(fx: JSONObject): Float {
        if (!fx.has("tuneNoiseVolume")) return AudioFx.tuneNoiseVolume
        val raw = fx.optDouble("tuneNoiseVolume", AudioFx.tuneNoiseVolume.toDouble()).toFloat()
        return if (fx.optBoolean("tuneNoiseVolumeScaled", false)) raw.coerceIn(0f, 1f)
        else (raw / com.chunlei.radio.player.TuneNoiseSynth.LEVEL_SPAN).coerceIn(0f, 1f)
    }

    /** 备份/蓝牙导入时恢复音效设置（无 fx 字段的旧备份保持当前设置不变） */
    private fun applyFxFromBackup(o: JSONObject) {
        val fx = o.optJSONObject("fx") ?: return
        runCatching {
            val arr = fx.optJSONArray("eqBands")
            if (arr != null) {
                val list = ArrayList<Int>(arr.length())
                for (i in 0 until arr.length()) list.add(arr.optInt(i, 0))
                AudioEq.restore(application, fx.optBoolean("eqEnabled", false), fx.optInt("eqPreset", AudioEq.CUSTOM), list.toIntArray())
            } else {
                AudioEq.setEnabled(application, fx.optBoolean("eqEnabled", false))
            }
            AudioLoudness.restore(application, fx.optBoolean("loudnessEnabled", false), fx.optInt("loudnessLevel", 1))
            AudioFx.restore(
                application,
                bassEnabled = fx.optBoolean("bassEnabled", false),
                bassLevel = fx.optInt("bassLevel", 1),
                surroundEnabled = fx.optBoolean("surroundEnabled", false),
                surroundLevel = fx.optInt("surroundLevel", 0),
                reverbEnabled = fx.optBoolean("reverbEnabled", false),
                reverbPreset = fx.optInt("reverbPreset", 0),
                tuneNoiseEnabled = fx.optBoolean("tuneNoiseEnabled", AudioFx.tuneNoiseEnabled),
                tuneNoiseVolume = backupTuneNoiseVolume(fx),
                tuneNoiseFlutter = fx.optDouble("tuneNoiseFlutter", AudioFx.tuneNoiseFlutter.toDouble()).toFloat(),
                tuneNoiseOnInterrupt = fx.optBoolean("tuneNoiseOnInterrupt", AudioFx.tuneNoiseOnInterrupt),
            )
            _ui.update {
                it.copy(
                    eqEnabled = AudioEq.isEnabled(application),
                    eqPreset = AudioEq.preset(application),
                    eqBands = AudioEq.bands(application).toList(),
                    loudnessEnabled = AudioLoudness.isEnabled(application),
                    loudnessLevel = AudioLoudness.levelOf(application),
                    bassEnabled = AudioFx.bassEnabled,
                    bassLevel = AudioFx.bassLevel,
                    surroundEnabled = AudioFx.surroundEnabled,
                    surroundLevel = AudioFx.surroundLevel,
                    reverbEnabled = AudioFx.reverbEnabled,
                    reverbPreset = AudioFx.reverbPreset,
                    tuneNoiseEnabled = AudioFx.tuneNoiseEnabled,
                    tuneNoiseVolume = AudioFx.tuneNoiseVolume,
                    tuneNoiseFlutter = AudioFx.tuneNoiseFlutter,
                    tuneNoiseOnInterrupt = AudioFx.tuneNoiseOnInterrupt,
                )
            }
            TuneNoise.setLevel(AudioFx.tuneNoiseVolume)
            TuneNoise.setFlutter(AudioFx.tuneNoiseFlutter)
            TuneCustomSound.setLevel(AudioFx.tuneNoiseVolume)
            // 备份把调谐声恢复为关闭时：若正处于切台过渡，结束过渡并恢复音量/停沙沙
            if (!AudioFx.tuneNoiseEnabled && tuneNoiseHold) clearSwitchNoiseHold()
            syncTuneNoise()
        }
    }

    /** 蓝牙同步接收：payload 标记 syncScope=custom 时只合并自定义电台，否则按整库备份导入 */
    fun importSyncJson(text: String): Boolean {
        val scope = runCatching { JSONObject(text).optString("syncScope") }.getOrDefault("")
        if (scope == "custom") {
            val n = store.mergeCustom(text)
            if (n > 0) {
                messages.tryEmit("已合并 $n 个自定义电台")
                refresh()
            }
            return n >= 0 && text.isNotBlank()
        }
        return importJson(text)
    }

    fun importJson(text: String): Boolean {
        val ok = store.importJson(text)
        if (ok) {
            runCatching { applyFxFromBackup(JSONObject(text)) }
            // 导入的备份里回收站条目可能已超过 7 天：导入后立即按到期策略彻底清理
            runCatching { purgeExpiredRecycle() }
            refresh()
            // 导入后旧 currentStation 可能已被新备份删除/进回收站/墓碑：停止播放并清空，避免继续播放已不存在的台
            currentStation?.let { cur ->
                if (allIndex[cur.id] == null || store.deleted.contains(cur.id) || store.purged.contains(cur.id)) {
                    runCatching { stopPlayback() }
                    currentStation = null
                    _ui.update { it.copy(current = null) }
                }
            }
            val restored = store.playQueue.map { alias(it) ?: it }.filter { it.isNotBlank() }.distinct().take(RadioStore.MAX_PLAY_QUEUE)
            navScopeIds = restored
            navScopeSet = restored.toHashSet()
            updateQueue()
        }
        return ok
    }

    fun resetLibrary() {
        stopPlayback()
        store.resetAll()
        currentStation = null
        clearRowMenuHint()
        navScopeIds = emptyList()
        navScopeSet = emptySet()
        globalQueue = emptyList()
        globalCurrent = null
        worldLoc = null
        _ui.update { it.copy(global = GlobalState(), sync = SyncState()) }
        refresh()
        messages.tryEmit("已恢复到初始内置电台库")
    }

    // ============================================================ 其它

    private fun scheduleSave() {
        mainHandler.removeCallbacks(saveRunnable)
        mainHandler.postDelayed(saveRunnable, 400)
    }

    override fun onCleared() {
        // 服务可能还在后台播：不清会话层节目文本（仅停播/换台时清）
        epgJob?.cancel()
        epgSeq++
        pendingMediaStation = null
        if (netRegistered) {
            runCatching {
                val cm = application.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
                cm.unregisterNetworkCallback(netCallback)
            }
        }
        watchdog?.cancel()
        retryJob?.cancel()
        fetchRetryJob?.cancel()
        scanJob?.cancel()
        sleepJob?.cancel()
        globalJob?.cancel()
        mainHandler.removeCallbacks(saveRunnable)
        RadioBridge.onStep = null
        RadioBridge.onFav = null
        RadioBridge.isFav = null
        RadioBridge.onToggle = null
        store.save()
        tuneNoiseHold = false
        switchTargetLoaded = false
        holdMuted = false
        AudioSpectrum.setMainTapSuppressed(false)
        cancelVolumeRamp()
        TuneNoise.stop()
        TuneCustomSound.stop()
        // 录制收尾：先落临时元数据再停止；写线程收尾回调仍会补写最终元数据（recCleared 跳过 UI 更新）后自行摘除监听。
        // 没有在录制时直接摘除监听，避免单例长期持有已销毁的 ViewModel（服务仍后台播放、进程常驻时造成泄漏）。
        recCleared = true
        recTicker?.cancel()
        recTicker = null
        if (isRecordingNow()) {
            stopRecording()
        } else if (AudioRecorder.hasPendingFinish()) {
            // 已停止但写线程仍在收尾：保留监听，收尾回调写入最终元数据后会自行摘除
        } else if (AudioRecorder.onFinished === recListener) {
            AudioRecorder.onFinished = null
        }
        // 若恰在换台淡出/睡眠渐隐中途销毁：先把基准音量恢复再释放，避免后台服务一直处于静音/小音量
        sleepUntilMs = 0L
        runCatching { controller?.volume = effectiveBaseVolume() }
        runCatching { controller?.release() }
        controller = null
        super.onCleared()
    }
}

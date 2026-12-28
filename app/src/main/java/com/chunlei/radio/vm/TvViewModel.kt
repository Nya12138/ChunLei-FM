package com.chunlei.radio.vm

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.chunlei.radio.data.TvApi
import com.chunlei.radio.data.TvPrefs
import com.chunlei.radio.data.TvTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 电视直播页面状态（频道目录、节目单、收藏、清晰度与 30 秒时钟节拍） */
data class TvUiState(
    val ready: Boolean = false,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val channels: List<TvApi.TvChannel> = emptyList(),
    val error: String? = null,
    /** 频道目录联网更新时间（0 = 仅来自磁盘离线缓存，未标注具体时间） */
    val updatedAt: Long = 0L,
    /** pid → 当天节目单 */
    val epg: Map<String, List<TvApi.TvProgram>> = emptyMap(),
    /** 是否仍在后台批量补拉节目单（用于区分「加载中」与「该频道确实没有节目单」） */
    val epgLoading: Boolean = false,
    val favs: Set<String> = emptySet(),
    /** fhd 高清 / shd 标清 */
    val quality: String = "fhd",
    val nowSec: Long = System.currentTimeMillis() / 1000,
    val today: String = TvTime.today(),
)

/**
 * 电视直播 ViewModel：只负责数据（频道目录 / 节目单 / 收藏 / 清晰度 / 30 秒节拍），
 * 播放器实例由播放页持有（离开页面即释放，不占用电台的 MediaSessionService）。
 * 懒加载：冷启动不读偏好、不联网、不跑秒表；首次进入「电视」页才初始化并拉取；页面不可见时停表。
 */
class TvViewModel(app: Application) : AndroidViewModel(app) {
    private val _ui = MutableStateFlow(TvUiState())
    val ui: StateFlow<TvUiState> = _ui.asStateFlow()

    private var loadJob: Job? = null
    private var epgJob: Job? = null
    private var epgGen = 0
    private var ticker: Job? = null
    private var started = false
    private var prefsLoaded = false
    private var pageVisible = false

    /** 已尝试拉取过节目单的频道（含当天暂无节目单的空结果）；跨天清空，避免对无 EPG 频道反复联网 */
    private val epgAttempted = HashSet<String>()

    init {
        TvApi.init(app)
    }

    private fun loadPrefsOnce() {
        if (prefsLoaded) return
        prefsLoaded = true
        TvPrefs.init(getApplication())
        _ui.update { it.copy(favs = TvPrefs.favs(), quality = TvPrefs.quality()) }
    }

    /** 首次进入「电视」页时才联网拉取频道目录与节目单（不在 App 冷启动时预取，省流量/加快启动）；
     *  若上次进入时加载失败（离线）且现在没有数据，重新进入页面时自动再试一次 */
    fun ensureStarted() {
        loadPrefsOnce()
        if (started) {
            val cur = _ui.value
            if (cur.channels.isEmpty() && !cur.loading && !cur.refreshing && cur.error != null) refresh(false)
            return
        }
        started = true
        refresh(false)
    }

    /** 「电视」页可见性（由 TvPage 生命周期驱动）：可见时刷新一次时钟并启动 30 秒节拍，离开即停表 */
    fun setPageVisible(visible: Boolean) {
        if (pageVisible == visible) return
        pageVisible = visible
        if (visible) {
            tickOnce()
            ticker?.cancel()
            ticker = viewModelScope.launch {
                while (isActive) {
                    delay(30_000)
                    tickOnce()
                }
            }
        } else {
            ticker?.cancel()
            ticker = null
        }
    }

    /** 刷新频道目录（force=true 忽略 24h 缓存；联网失败回退磁盘缓存并把失败原因带出） */
    fun refresh(force: Boolean = false) {
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            val empty = _ui.value.channels.isEmpty()
            _ui.update {
                if (empty) it.copy(loading = true, error = null) else it.copy(refreshing = true, error = null)
            }
            val res = try {
                TvApi.channels(force)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                TvApi.ChannelsResult(emptyList(), fromCache = false, error = e.message?.takeIf { it.isNotBlank() })
            }
            val list = res.list
            if (list.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val old = _ui.value
                // 缓存命中不把「更新时间」伪造成刚刚；沿用旧值（磁盘离线缓存则保持 0）
                val updatedAt = when {
                    !res.fromCache -> now
                    old.channels.isNotEmpty() -> old.updatedAt
                    else -> 0L
                }
                _ui.update {
                    it.copy(
                        ready = true, loading = false, refreshing = false,
                        channels = list, updatedAt = updatedAt,
                        error = res.error, nowSec = now / 1000, today = TvTime.today(),
                    )
                }
                warmEpg(list)
            } else {
                _ui.update {
                    it.copy(
                        ready = true, loading = false, refreshing = false,
                        error = res.error?.takeIf { s -> s.isNotBlank() } ?: "无法获取电视频道列表，请检查网络后重试",
                    )
                }
            }
        }
    }

    /** 后台按 4 路并发补齐所有频道的今日节目单（逐个频道完成即更新 UI，列表边出节目边显示） */
    private fun warmEpg(list: List<TvApi.TvChannel>) {
        epgJob?.cancel()
        val gen = ++epgGen
        val have = _ui.value.epg
        val need = list.filter { it.pid !in have && it.pid !in epgAttempted }
        if (need.isEmpty()) {
            _ui.update { it.copy(epgLoading = false) }
            return
        }
        _ui.update { it.copy(epgLoading = true) }
        epgJob = viewModelScope.launch {
            try {
                for (chunk in need.chunked(4)) {
                    val got = chunk.map { ch ->
                        async {
                            val data = try {
                                TvApi.epg(ch.pid)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                emptyList()
                            }
                            ch.pid to data
                        }
                    }.awaitAll()
                    for ((pid, _) in got) epgAttempted.add(pid)
                    val ok = got.filter { it.second.isNotEmpty() }.toMap()
                    if (ok.isNotEmpty()) _ui.update { it.copy(epg = it.epg + ok) }
                }
            } finally {
                if (gen == epgGen) _ui.update { it.copy(epgLoading = false) }
            }
        }
    }

    /** 按需补拉单个频道节目单（节目单面板 force 刷新用）；返回是否成功拿到（或已有）非空节目单 */
    suspend fun ensureEpg(pid: String, force: Boolean = false): Boolean {
        if (pid.isBlank()) return false
        val cur = _ui.value.epg[pid]
        if (!force && !cur.isNullOrEmpty()) return true
        if (!force && cur.isNullOrEmpty() && pid in epgAttempted) return false
        val list = try {
            TvApi.epg(pid, force = force)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        epgAttempted.add(pid)
        if (list.isNotEmpty()) {
            _ui.update { it.copy(epg = it.epg + (pid to list)) }
            return true
        }
        return false
    }

    /** 实时换取播放地址（内存缓存仅 60 秒；force 强制重新签发） */
    suspend fun resolveStreams(channel: TvApi.TvChannel, force: Boolean = false): List<String> =
        TvApi.resolveStreams(channel, _ui.value.quality, force)

    fun toggleFav(pid: String) {
        loadPrefsOnce()
        val cur = _ui.value.favs
        val next = if (pid in cur) cur - pid else cur + pid
        TvPrefs.setFavs(next)
        _ui.update { it.copy(favs = next) }
    }

    fun setFavs(ids: Set<String>) {
        loadPrefsOnce()
        TvPrefs.setFavs(ids)
        _ui.update { it.copy(favs = ids) }
    }

    fun setQuality(q: String) {
        loadPrefsOnce()
        val norm = if (q == "shd") "shd" else "fhd"
        if (norm == _ui.value.quality) return
        TvPrefs.setQuality(norm)
        _ui.update { it.copy(quality = norm) }
    }

    private fun tickOnce() {
        val now = System.currentTimeMillis() / 1000
        val day = TvTime.today()
        if (day != _ui.value.today) {
            // 跨天：清空昨日节目单与「已尝试」记录，重新补齐今天的
            epgAttempted.clear()
            _ui.update { it.copy(nowSec = now, today = day, epg = emptyMap()) }
            warmEpg(_ui.value.channels)
        } else {
            _ui.update { it.copy(nowSec = now) }
        }
    }
}

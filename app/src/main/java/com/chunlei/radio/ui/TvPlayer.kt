package com.chunlei.radio.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.chunlei.radio.data.TvApi
import com.chunlei.radio.data.TvTime
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.TvUiState
import com.chunlei.radio.vm.TvViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private enum class TvPhase { LOADING, PLAYING, ERROR }

/**
 * 电视播放页（全屏覆盖）：ExoPlayer 播放 HLS 直播流；竖屏 = 上方画面 + 下方频道信息 / 控制 / 今日节目单，
 * 横屏 = 全屏画面 + 自动隐藏的悬浮控制条（换台 / 频道列表 / 节目单 / 清晰度 / 退出全屏）。
 * 播放地址每次进入、换台、清晰度切换、出错重试都会实时联网换取（不内置），取流失败自动尝试备用线路（最多 2 轮）。
 */
@Composable
fun TvPlayerScreen(
    theme: AppTheme,
    state: TvUiState,
    vm: TvViewModel,
    start: TvApi.TvChannel,
    onClose: () -> Unit,
    onToast: (String) -> Unit,
    /** 车机模式进入：设备已是横屏大屏，不修改屏幕方向、不提供「退出全屏」，返回直接关闭播放页 */
    inCarMode: Boolean = false,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val scope = rememberCoroutineScope()

    var current by remember { mutableStateOf(start) }
    var fullscreen by remember { mutableStateOf(false) }
    var phase by remember { mutableStateOf(TvPhase.LOADING) }
    var errorMsg by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var aspect by remember { mutableStateOf(16f / 9f) }
    var controlsVisible by remember { mutableStateOf(true) }
    var showChannels by remember { mutableStateOf(false) }
    var showEpg by remember { mutableStateOf(false) }
    var epgRefreshing by remember { mutableStateOf(false) }
    val quality = state.quality

    val player = remember {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent("qqlive")
            .setConnectTimeoutMs(7000)
            .setReadTimeoutMs(12000)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(mapOf("Referer" to "https://live.cctv.cn/"))
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .build()
            .apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    true,
                )
                // 耳机拔出时自动暂停，避免外放
                setHandleAudioBecomingNoisy(true)
            }
    }

    fun applyOrientation(full: Boolean) {
        runCatching {
            activity?.requestedOrientation =
                if (full) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    // 进入播放页：手机端锁竖屏（全屏时再转横屏）；离开时恢复系统默认方向（保留应用原本的横屏车机模式体验）
    // 车机模式进入时不动方向（本身就是横屏大屏）
    DisposableEffect(inCarMode) {
        if (!inCarMode) applyOrientation(false)
        onDispose {
            if (!inCarMode) runCatching { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        }
    }

    // 播放页状态栏/导航栏图标配色：状态栏压在黑色画面上始终用浅色；导航栏在竖屏铺的是主题底色（深色主题浅色图标、浅色主题深色图标），横屏为黑色用浅色
    DisposableEffect(landscape, theme.dark) {
        val w = activity?.window
        val c = w?.let { WindowCompat.getInsetsController(it, view) }
        c?.isAppearanceLightStatusBars = false
        c?.isAppearanceLightNavigationBars = if (landscape) false else !theme.dark
        onDispose {
            c?.isAppearanceLightStatusBars = !theme.dark
            c?.isAppearanceLightNavigationBars = !theme.dark
        }
    }

    // 退到后台 / 锁屏：暂停视频（回来点播放继续）
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                runCatching { player.pause() }
                controlsVisible = true
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    DisposableEffect(player) {
        onDispose {
            runCatching { player.stop() }
            runCatching { player.release() }
        }
    }

    val phaseNow by rememberUpdatedState(phase)
    // 播放中途断流的重连计数（同一频道内短时间最多自动重连 5 次，播放稳定 8 秒后清零，避免无限循环取流）
    // 注意：不能按 current.pid 重建（Player.Listener 只创建一次，闭包必须读写同一个 state 对象；换台由 switchChannel 显式清零）
    var reconnect by remember { mutableIntStateOf(0) }

    fun scheduleReconnect() {
        if (reconnect < 5) {
            reconnect += 1
            retry += 1
        } else {
            // 停止残留的加载/播放，避免错误界面下仍出声出画
            runCatching { player.stop() }
            phase = TvPhase.ERROR
            errorMsg = "播放中断，请稍后重试"
        }
    }

    LaunchedEffect(phase, current.pid) {
        if (phase == TvPhase.PLAYING) {
            delay(8000)
            if (phase == TvPhase.PLAYING) reconnect = 0
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                buffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_ENDED && phaseNow == TvPhase.PLAYING) scheduleReconnect()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onPlayerError(error: PlaybackException) {
                // 播放中途断流/失败：自动重新取流重连；加载阶段的错误由 awaitPlayable 处理
                if (phaseNow == TvPhase.PLAYING) scheduleReconnect()
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val w = videoSize.width
                val h = videoSize.height
                if (w > 0 && h > 0) {
                    val pwh = if (videoSize.pixelWidthHeightRatio > 0f) videoSize.pixelWidthHeightRatio else 1f
                    aspect = (w * pwh / h).coerceIn(1.0f, 2.6f)
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    fun switchChannel(ch: TvApi.TvChannel) {
        showChannels = false
        showEpg = false
        if (ch.pid == current.pid) return
        current = ch
        retry = 0
        reconnect = 0
        phase = TvPhase.LOADING
        errorMsg = ""
        buffering = true
        controlsVisible = true
    }

    // 实时取流 → 依次尝试主/备用线路：每轮最多 2 条（主+备），整轮失败自动重新取流最多 2 轮（共 3 轮）；
    // 整段限时 45 秒，避免网络黑洞时长期停在加载态；手动重试/中途断流重连都享有完整 3 轮
    LaunchedEffect(current.pid, retry, quality) {
        phase = TvPhase.LOADING
        errorMsg = ""
        buffering = true
        // 先停掉旧画面/声音（换台、切清晰度或重连时），再实时取流
        runCatching { player.stop() }
        var fatalMsg: String? = null
        val ok = withTimeoutOrNull(45_000) {
            var success = false
            var rounds = 0
            while (rounds < 3 && !success) {
                if (rounds > 0) delay(400)
                val urls = try {
                    vm.resolveStreams(current, force = retry > 0 || rounds > 0)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    fatalMsg = e.message?.takeIf { it.isNotBlank() } ?: "取流失败，请检查网络后重试"
                    emptyList()
                }
                if (urls.isNotEmpty()) {
                    fatalMsg = null
                    for (u in urls.take(2)) {
                        runCatching { player.stop() }
                        if (awaitPlayable(player, u)) {
                            // READY 瞬间出错/回落 IDLE 的空窗保护：不算成功，继续试下一条/下一轮
                            if (player.playerError != null || player.playbackState == Player.STATE_IDLE) continue
                            success = true
                            break
                        }
                    }
                }
                rounds += 1
            }
            success
        } ?: false
        if (ok) {
            phase = TvPhase.PLAYING
        } else {
            runCatching { player.stop() }
            phase = TvPhase.ERROR
            errorMsg = fatalMsg ?: "线路暂时不可用，请检查网络后重试"
        }
    }

    LaunchedEffect(current.pid) {
        vm.ensureEpg(current.pid)
    }

    // 横屏全屏且正在播放时控制条 4 秒自动隐藏（暂停时保持可见）
    LaunchedEffect(controlsVisible, landscape, phase, playing, current.pid) {
        if (landscape && controlsVisible && phase == TvPhase.PLAYING && playing) {
            delay(4000)
            controlsVisible = false
        }
    }

    BackHandler {
        when {
            showChannels -> showChannels = false
            showEpg -> showEpg = false
            inCarMode -> onClose()
            fullscreen || landscape -> {
                fullscreen = false
                applyOrientation(false)
            }
            else -> onClose()
        }
    }

    val programs = state.epg[current.pid].orEmpty()
    val nowSec = state.nowSec
    val curProg = remember(programs, nowSec) { TvTime.current(programs, nowSec) }
    // 空档（节目已结束、下一档未开始）沿用上一档只用于展示，不算「正在播」；进度条/正在播标记只在严格区间内显示
    val liveCur = curProg?.takeIf { nowSec < it.endSec }
    val nextProg = remember(programs, nowSec) { TvTime.next(programs, nowSec) }
    val fav = current.pid in state.favs

    fun prevNext(delta: Int): TvApi.TvChannel? {
        val list = state.channels
        if (list.isEmpty()) return null
        val idx = list.indexOfFirst { it.pid == current.pid }
        if (idx < 0) return null
        return list[((idx + delta) % list.size + list.size) % list.size]
    }

    fun togglePlay() {
        if (phase == TvPhase.ERROR) {
            phase = TvPhase.LOADING
            reconnect = 0
            retry += 1
            return
        }
        // 播放态下若播放器已出错/回落 IDLE（如选台黑屏），点播放改为重新取流，避免静默无响应
        if (phase == TvPhase.PLAYING && (player.playerError != null || player.playbackState == Player.STATE_IDLE)) {
            phase = TvPhase.LOADING
            reconnect = 0
            retry += 1
            return
        }
        if (player.isPlaying) player.pause() else runCatching { player.play() }
    }

    if (landscape) {
        // ============================ 横屏全屏 ============================
        Box(
            Modifier.fillMaxSize().background(Color.Black)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    controlsVisible = !controlsVisible
                },
        ) {
            VideoPane(player, aspect, Modifier.fillMaxSize())

            LoadingOverlay(phase == TvPhase.LOADING || (buffering && phase == TvPhase.PLAYING))

            if (phase == TvPhase.ERROR) {
                Column(
                    Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(errorMsg, color = Color.White, fontSize = 13.sp, lineHeight = 19.sp)
                    Spacer(Modifier.height(10.dp))
                    GlassBtn(text = "重试", onClick = { reconnect = 0; phase = TvPhase.LOADING; retry += 1 })
                }
            }

            if (controlsVisible) {
                // 顶部信息条
                Row(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent)))
                        .statusBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassBtn(glyph = GlyphKind.CLOSE, desc = "关闭播放页", onClick = onClose)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                current.displayName, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(6.dp))
                            LiveBadge(if (quality == "fhd") "LIVE · 高清" else "LIVE · 标清")
                        }
                        Text(
                            when {
                                liveCur != null -> "${liveCur.startText}–${liveCur.endText}  ${liveCur.name}"
                                programs.isEmpty() && state.epgLoading -> "节目单加载中…"
                                nextProg != null -> "即将播出 ${nextProg.startText} ${nextProg.name}"
                                programs.isNotEmpty() -> "今日节目已结束"
                                else -> "当前时段暂无节目信息"
                            },
                            color = Color(0xCCFFFFFF), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    GlassBtn(glyph = GlyphKind.HEART, desc = if (fav) "取消收藏" else "收藏", active = fav, onClick = { vm.toggleFav(current.pid) })
                }

                // 底部控制条
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                        .navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    if (liveCur != null) {
                        val frac = ((nowSec - liveCur.startSec).toFloat() / (liveCur.endSec - liveCur.startSec).coerceAtLeast(1L)).coerceIn(0f, 1f)
                        Box(Modifier.fillMaxWidth().height(2.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
                            Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(Color.White))
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassBtn(
                            glyph = if (playing) GlyphKind.PAUSE else GlyphKind.PLAY,
                            text = when {
                                phase == TvPhase.LOADING -> "加载中"
                                playing -> "暂停"
                                else -> "播放"
                            },
                            onClick = { togglePlay() },
                        )
                        GlassBtn(glyph = GlyphKind.PREV, text = "上一台", onClick = { prevNext(-1)?.let { switchChannel(it) } })
                        GlassBtn(glyph = GlyphKind.NEXT, text = "下一台", onClick = { prevNext(1)?.let { switchChannel(it) } })
                        Spacer(Modifier.width(4.dp))
                        GlassBtn(text = "频道", onClick = { showChannels = true })
                        GlassBtn(text = "节目单", onClick = { showEpg = true })
                        GlassBtn(text = if (quality == "fhd") "高清" else "标清", active = quality == "shd", onClick = {
                            vm.setQuality(if (quality == "fhd") "shd" else "fhd")
                            onToast(if (quality == "fhd") "已切换为标清（重新取流）" else "已切换为高清（重新取流）")
                        })
                        if (!inCarMode) {
                            GlassBtn(text = "退出全屏", onClick = {
                                fullscreen = false
                                controlsVisible = true
                                applyOrientation(false)
                            })
                        }
                    }
                }
            }

            if (showChannels) {
                TvChannelSheet(theme, state, current.pid, onPick = { switchChannel(it) }, onDismiss = { showChannels = false })
            }
            if (showEpg) {
                TvEpgSheet(
                    theme, current, programs, state.nowSec, epgRefreshing || state.epgLoading,
                    onRefresh = {
                        if (!epgRefreshing) {
                            epgRefreshing = true
                            scope.launch {
                                var ok = false
                                try {
                                    ok = vm.ensureEpg(current.pid, force = true)
                                } catch (e: CancellationException) {
                                    throw e
                                } finally {
                                    epgRefreshing = false
                                }
                                onToast(if (ok) "已刷新该频道节目单" else "节目单刷新失败，请检查网络后重试")
                            }
                        }
                    },
                    onDismiss = { showEpg = false },
                )
            }
        }
    } else {
        // ============================ 竖屏 ============================
        Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(theme.bgBase)) {
            Box(Modifier.fillMaxWidth().aspectRatio(aspect)) {
                VideoPane(player, aspect, Modifier.fillMaxSize())

                LoadingOverlay(phase == TvPhase.LOADING || (buffering && phase == TvPhase.PLAYING))

                // 画面区顶部：返回 / 直播标记 / 收藏
                Row(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent)))
                        .statusBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassBtn(glyph = GlyphKind.CLOSE, desc = "关闭播放页", onClick = onClose)
                    Spacer(Modifier.width(8.dp))
                    LiveBadge(if (quality == "fhd") "LIVE · 高清" else "LIVE · 标清")
                    Spacer(Modifier.weight(1f))
                    GlassBtn(glyph = GlyphKind.HEART, desc = if (fav) "取消收藏" else "收藏", active = fav, onClick = { vm.toggleFav(current.pid) })
                }

                if (phase == TvPhase.ERROR) {
                    Column(
                        Modifier.align(Alignment.Center).padding(horizontal = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(errorMsg, color = Color.White, fontSize = 12.5.sp, lineHeight = 18.sp)
                        Spacer(Modifier.height(8.dp))
                        GlassBtn(text = "重试", onClick = { reconnect = 0; phase = TvPhase.LOADING; retry += 1 })
                    }
                }
            }

            // 竖屏下方：频道信息 / 控制 / 节目单
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding()
                    .padding(horizontal = 16.dp),
            ) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(current.displayName, color = theme.ink, fontSize = 19.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp)
                        Text(
                            "${current.groupLabel} · 央视频直播 · ${if (quality == "fhd") "高清" else "标清"}",
                            color = theme.muted, fontSize = 11.sp, modifier = Modifier.padding(top = 1.dp),
                        )
                    }
                    if (liveCur != null) {
                        MiniTag("直播中", theme.danger)
                        Spacer(Modifier.width(6.dp))
                    }
                    IconBtn(
                        GlyphKind.HEART, if (fav) theme.danger else theme.muted,
                        size = 36.dp, iconSize = 18.dp, filled = fav,
                        modifier = Modifier.semantics { contentDescription = if (fav) "取消收藏 ${current.displayName}" else "收藏 ${current.displayName}" },
                        onClick = { vm.toggleFav(current.pid) },
                    )
                }

                Spacer(Modifier.height(8.dp))
                ListCard(theme) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        if (liveCur != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("正在播", color = theme.accent, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    liveCur.name, color = theme.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                                )
                            }
                            Spacer(Modifier.height(3.dp))
                            val frac = ((nowSec - liveCur.startSec).toFloat() / (liveCur.endSec - liveCur.startSec).coerceAtLeast(1L)).coerceIn(0f, 1f)
                            Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(theme.hairline)) {
                                Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(theme.accent))
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "${liveCur.startText}–${liveCur.endText}" + (nextProg?.let { " · 下一档 ${it.startText} ${it.name}" } ?: ""),
                                color = theme.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        } else if (nextProg != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("即将播出", color = theme.accent2, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    nextProg.name, color = theme.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text("${nextProg.startText}–${nextProg.endText} 开始", color = theme.muted, fontSize = 11.sp, maxLines = 1)
                        } else {
                            Text(
                                when {
                                    programs.isEmpty() && state.epgLoading -> "节目单加载中…"
                                    programs.isEmpty() -> "暂无今日节目单信息"
                                    else -> "今日节目已结束"
                                },
                                color = theme.muted, fontSize = 12.sp,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedButton(
                        theme,
                        text = when {
                            phase == TvPhase.LOADING -> "加载中"
                            playing -> "暂停"
                            else -> "播放"
                        },
                        modifier = Modifier.weight(1.15f),
                        tone = BtnTone.PRIMARY,
                        icon = if (playing) GlyphKind.PAUSE else GlyphKind.PLAY,
                        height = 42.dp, textSize = 13.sp,
                    ) { togglePlay() }
                    ThemedButton(
                        theme, "上一台", Modifier.weight(1f), BtnTone.SECONDARY,
                        icon = GlyphKind.PREV, height = 42.dp, textSize = 12.5.sp,
                    ) { prevNext(-1)?.let { switchChannel(it) } }
                    ThemedButton(
                        theme, "下一台", Modifier.weight(1f), BtnTone.SECONDARY,
                        icon = GlyphKind.NEXT, height = 42.dp, textSize = 12.5.sp,
                    ) { prevNext(1)?.let { switchChannel(it) } }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedButton(theme, "频道列表", Modifier.weight(1f), BtnTone.SECONDARY, height = 40.dp, textSize = 12.5.sp) {
                        showChannels = true
                    }
                    ThemedButton(theme, "全屏播放", Modifier.weight(1f), BtnTone.SECONDARY, height = 40.dp, textSize = 12.5.sp) {
                        fullscreen = true
                        controlsVisible = true
                        applyOrientation(true)
                    }
                    ThemedButton(
                        theme,
                        if (quality == "fhd") "画质：高清" else "画质：标清",
                        Modifier.weight(1f), BtnTone.SECONDARY, height = 40.dp, textSize = 12.5.sp,
                    ) {
                        vm.setQuality(if (quality == "fhd") "shd" else "fhd")
                        onToast(if (quality == "fhd") "已切换为标清（重新取流）" else "已切换为高清（重新取流）")
                    }
                }

                Spacer(Modifier.height(12.dp))
                SectionHeader(
                    theme, "今日节目单",
                    sub = if (programs.isEmpty()) (if (epgRefreshing) "加载中…" else "暂无数据") else "${programs.size} 档",
                    action = "刷新",
                    onAction = {
                        if (!epgRefreshing) {
                            epgRefreshing = true
                            scope.launch {
                                var ok = false
                                try {
                                    ok = vm.ensureEpg(current.pid, force = true)
                                } catch (e: CancellationException) {
                                    throw e
                                } finally {
                                    epgRefreshing = false
                                }
                                onToast(if (ok) "已刷新该频道节目单" else "节目单刷新失败，请检查网络后重试")
                            }
                        }
                    },
                )
                if (programs.isEmpty()) {
                    Text(
                        if (epgRefreshing) "正在获取节目单…" else "该频道暂无今日节目单数据",
                        color = theme.muted, fontSize = 12.5.sp,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        for (p in programs) {
                            val now = p.startSec <= state.nowSec && state.nowSec < p.endSec
                            val past = p.endSec <= state.nowSec
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (now) theme.accent.copy(alpha = 0.14f) else Color.Transparent)
                                    .padding(horizontal = 8.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${p.startText}–${p.endText}",
                                    color = if (now) theme.accent else if (past) theme.muted.copy(alpha = 0.6f) else theme.muted,
                                    fontSize = 11.5.sp, fontWeight = if (now) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier.width(84.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    p.name,
                                    color = if (now) theme.ink else if (past) theme.ink.copy(alpha = 0.55f) else theme.ink,
                                    fontSize = 12.5.sp, fontWeight = if (now) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f),
                                )
                                if (now) {
                                    Spacer(Modifier.width(6.dp))
                                    MiniTag("正在播", theme.danger)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "直播画面来自央视频（yangshipin.cn），播放地址每次实时联网换取、不内置；部分频道或节目受版权/地域限制可能不可用；仅限个人学习使用。",
                    color = theme.muted, fontSize = 10.5.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
            }
        }

        // 竖屏下的频道列表弹层（全屏覆盖，仍在本播放页内）
        if (showChannels) {
            TvChannelSheet(theme, state, current.pid, onPick = { switchChannel(it) }, onDismiss = { showChannels = false })
        }
        }
    }
}

/** 视频画面（TextureView + ExoPlayer，按视频宽高比在容器内等比居中显示） */
@Composable
private fun VideoPane(player: ExoPlayer, aspect: Float, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        val cw = maxWidth
        val ch = maxHeight
        val w: Dp
        val h: Dp
        if (cw <= 0.dp || ch <= 0.dp) {
            w = cw
            h = ch
        } else if (cw.value / ch.value > aspect) {
            h = ch
            w = ch * aspect
        } else {
            w = cw
            h = cw / aspect
        }
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).also { tv ->
                    runCatching { player.setVideoTextureView(tv) }
                }
            },
            modifier = Modifier.size(w.coerceAtLeast(1.dp), h.coerceAtLeast(1.dp)),
        )
    }
}

@Composable
private fun LoadingOverlay(visible: Boolean) {
    if (visible) {
        Box(Modifier.fillMaxSize().background(Color(0x33000000)), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.6.dp, modifier = Modifier.size(30.dp))
        }
    }
}

/** 视频画面上的半透明胶囊按钮（不随主题变化，保证在黑色画面上清晰可读） */
@Composable
private fun GlassBtn(
    text: String? = null,
    glyph: GlyphKind? = null,
    active: Boolean = false,
    desc: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fg = if (active) Color(0xFF111318) else Color.White
    val bg = if (active) Color(0xF2FFFFFF) else Color(0xCC101419)
    Row(
        (if (desc != null) modifier.semantics { contentDescription = desc } else modifier)
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = if (text != null) 12.dp else 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (glyph != null) Glyph(glyph, fg, size = 16.dp, filled = active, strokeWidth = 2.dp)
        if (text != null) Text(text, color = fg, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun LiveBadge(text: String) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Color(0xB3000000)).padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(5.dp).clip(RoundedCornerShape(50)).background(Color(0xFFFF4D4F)))
        Spacer(Modifier.width(4.dp))
        Text(text, color = Color.White, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** 尝试播放某地址：等待进入 READY（成功）或出错/超时（失败）；取消时立即解除监听 */
private suspend fun awaitPlayable(player: ExoPlayer, url: String): Boolean =
    withTimeoutOrNull(9_000) {
        suspendCancellableCoroutine { cont ->
            val listener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY && cont.isActive) {
                        runCatching { player.removeListener(this) }
                        cont.resume(true)
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (cont.isActive) {
                        runCatching { player.removeListener(this) }
                        cont.resume(false)
                    }
                }
            }
            player.addListener(listener)
            cont.invokeOnCancellation { runCatching { player.removeListener(listener) } }
            runCatching {
                player.setMediaItem(MediaItem.Builder().setUri(url).setMimeType(MimeTypes.APPLICATION_M3U8).build())
                player.prepare()
                player.play()
            }.onFailure {
                if (cont.isActive) {
                    runCatching { player.removeListener(listener) }
                    cont.resume(false)
                }
            }
        }
    } ?: false

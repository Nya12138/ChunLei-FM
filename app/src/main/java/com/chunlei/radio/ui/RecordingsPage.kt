package com.chunlei.radio.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.chunlei.radio.data.RecFormat
import com.chunlei.radio.data.RecSegment
import com.chunlei.radio.data.RecordingItem
import com.chunlei.radio.data.RecordingMeta
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.RadioViewModel
import com.chunlei.radio.vm.UiState
import kotlinx.coroutines.delay

/**
 * 底部「录音」页（受管理页「录音功能」总开关控制，关闭后入口隐藏）：
 *  - 顶部：总览（台数/段数/总大小）、录制中状态条（实时时长/大小 + 停止并保存）、当前录制设置摘要；
 *  - 列表：按台名分组（组头台名 + 段数 + 总时长，可折叠；组内按录制时间倒序），每条展示录制信息
 *    （时间、格式/采样率/声道/码率、时长、大小）与录制期间的节目分段（自动跟踪跨节目，回放时高亮当前段）；
 *  - 回放：页面内 MediaPlayer 播放/暂停、可拖动进度条、当前/总时长；不打断电台播放；离开本页自动停止；
 *  - 删除：行内二次确认（同时删除音频与同名 .meta.json）；分享：FileProvider + 系统分享面板。
 */
@Composable
fun RecordingsPage(
    theme: AppTheme,
    state: UiState,
    vm: RadioViewModel,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 118.dp,
) {
    val ctx = LocalContext.current
    var previewPath by remember { mutableStateOf<String?>(null) }
    var previewPaused by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var posMs by remember { mutableLongStateOf(0L) }
    var durMs by remember { mutableLongStateOf(0L) }
    var collapsed by remember { mutableStateOf(setOf<String>()) }
    var deleteId by remember { mutableStateOf<String?>(null) }
    var brokenConfirm by remember { mutableStateOf(false) }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }

    val stopPreview: () -> Unit = {
        player?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        player = null
        previewPath = null
        previewPaused = false
        posMs = 0L
        durMs = 0L
    }
    val playItem: (RecordingItem) -> Unit = { item ->
        stopPreview()
        val mp = MediaPlayer()
        val ok = runCatching {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setOnErrorListener { _, _, _ ->
                mainHandler.post {
                    // 比对播放器实例（同曲重开瞬间旧实例的错误回调不应停掉新播放器）
                    if (previewPath == item.path && player === mp) {
                        stopPreview()
                        vm.messages.tryEmit("无法播放该录音")
                    }
                }
                true
            }
            mp.setDataSource(item.path)
            mp.setOnCompletionListener {
                // 播完停在开头（暂停态），再点播放从头重播（仅当前实例生效）
                if (player === mp) {
                    previewPaused = true
                    posMs = 0L
                    runCatching { mp.seekTo(0) }
                }
            }
            mp.prepare()
            mp.start()
        }.isSuccess
        if (ok) {
            player = mp
            previewPath = item.path
            previewPaused = false
            posMs = 0L
            durMs = mp.duration.coerceAtLeast(0).toLong().takeIf { it > 0L } ?: item.durationMs
        } else {
            runCatching { mp.release() }
            vm.messages.tryEmit("无法播放该录音")
        }
    }
    val toggleItem: (RecordingItem) -> Unit = { item ->
        val mp = player
        if (mp != null && previewPath == item.path) {
            if (mp.isPlaying) {
                runCatching { mp.pause() }
                runCatching { mp.currentPosition }.getOrNull()?.let { p -> if (p >= 0) posMs = p.toLong() }
                previewPaused = true
            } else {
                if (durMs > 0L && posMs >= durMs - 150L) {
                    runCatching { mp.seekTo(0) }
                    posMs = 0L
                }
                val started = runCatching { mp.start() }.isSuccess
                if (started) {
                    previewPaused = false
                } else {
                    stopPreview()
                    vm.messages.tryEmit("无法播放该录音")
                }
            }
        } else {
            playItem(item)
        }
    }
    val seek: (Float) -> Unit = { frac ->
        val mp = player
        if (mp != null && durMs > 0L) {
            val target = (frac.coerceIn(0f, 1f) * durMs).toLong()
            runCatching { mp.seekTo(target.toInt()) }
            posMs = target
        }
    }

    LaunchedEffect(Unit) { vm.refreshRecordings() }
    // 离开页面（切 tab / 返回 / 车机切页）或 App 退到后台、锁屏（ON_STOP）都停止录音回放
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) stopPreview()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(obs)
            stopPreview()
        }
    }

    // 回放进度刷新（200ms）；暂停/播完时冻结进度，避免 PlaybackCompleted 态的 currentPosition 回弹闪现满格
    LaunchedEffect(previewPath) {
        if (previewPath == null) return@LaunchedEffect
        while (true) {
            if (!previewPaused) {
                val mp = player
                if (mp != null) {
                    runCatching {
                        val p = mp.currentPosition
                        if (p >= 0) posMs = p.toLong()
                        val d = mp.duration
                        if (d > 0) durMs = d.toLong()
                    }
                }
            }
            delay(200)
        }
    }

    val groups = remember(state.recordings) { RecordingMeta.groupByStation(state.recordings) }
    val totalSize = remember(state.recordings) { state.recordings.sumOf { it.sizeBytes } }
    val previewItem = state.recordings.firstOrNull { it.path == previewPath }
    // 正在回放的那条录音从列表消失（被删除/扫描失败）时释放播放器，避免无进度条的后台播放
    LaunchedEffect(previewPath, previewItem?.path) {
        if (previewPath != null && previewItem == null) stopPreview()
    }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 6.dp, bottom = bottomPadding + if (previewItem != null) 92.dp else 0.dp),
        ) {
            item(key = "recHeader") {
                RecordingsHeader(theme, state, groups.size, totalSize, onStopRecord = { vm.stopRecording() })
            }
            if (groups.isEmpty()) {
                item(key = "recEmpty") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp)) {
                        Text("还没有录音", color = theme.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "播放电台时点播放页的录制按钮（圆点图标），会把当前电台正在播出的声音录下来；" +
                                "录音格式（WAV / M4A、采样率、声道、AAC 码率）与录音功能开关在「管理 → 电台录制」。",
                            color = theme.muted, fontSize = 12.sp, lineHeight = 18.sp,
                        )
                    }
                }
            }
            groups.forEach { (station, groupItems) ->
                val isCollapsed = station in collapsed
                item(key = "g:$station") {
                    StationGroupHeader(
                        theme, station, groupItems, isCollapsed,
                        onToggle = { collapsed = if (isCollapsed) collapsed - station else collapsed + station },
                    )
                }
                if (!isCollapsed) {
                    items(groupItems, key = { it.id }) { item ->
                        RecordingCard(
                            theme = theme,
                            item = item,
                            playing = previewPath == item.path,
                            paused = previewPaused,
                            currentPosMs = if (previewPath == item.path) posMs else -1L,
                            deleting = deleteId == item.id,
                            onTogglePlay = { toggleItem(item) },
                            onShare = { shareRecording(ctx, item) { vm.messages.tryEmit(it) } },
                            onStartDelete = { deleteId = item.id },
                            onCancelDelete = { deleteId = null },
                            onConfirmDelete = {
                                deleteId = null
                                if (previewPath == item.path) stopPreview()
                                vm.deleteRecording(item)
                            },
                        )
                    }
                }
            }
            if (state.brokenRecordings.isNotEmpty()) {
                item(key = "recBroken") {
                    BrokenRecordingsCard(
                        theme = theme,
                        count = state.brokenRecordings.size,
                        confirming = brokenConfirm,
                        onAsk = { brokenConfirm = true },
                        onCancel = { brokenConfirm = false },
                        onConfirm = {
                            brokenConfirm = false
                            vm.deleteBrokenRecordings()
                        },
                    )
                }
            }
            item(key = "recNote") {
                Text(
                    "按台名归组；每条录音带录制时间、格式/采样率/声道/码率、时长、大小与录制期间的节目分段（高亮为当前回放位置对应的节目）。\n" +
                        "录音保存在本机（App 私有目录，系统云备份已排除该目录），删除录音或卸载应用会一并清除；不随应用内备份 / 蓝牙同步。\n" +
                        "WAV 无损（44.1kHz 立体声约 10MB/分钟；48kHz 约 11MB、单声道约 5MB）；M4A（AAC 压缩，约 1MB/分钟）在应用被强杀时可能无法完整收尾，重要录制建议 WAV。",
                    color = theme.muted.copy(alpha = 0.9f), fontSize = 10.5.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
        val barItem = previewItem
        if (barItem != null) {
            val segIdx = RecordingMeta.segmentIndexAt(barItem.segments, posMs)
            RecPlayerBar(
                theme = theme,
                item = barItem,
                playing = !previewPaused,
                posMs = posMs,
                durMs = durMs.takeIf { it > 0L } ?: barItem.durationMs,
                segmentIndex = segIdx,
                onToggle = { toggleItem(barItem) },
                onSeek = seek,
                onClose = stopPreview,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun RecordingsHeader(
    theme: AppTheme,
    state: UiState,
    stationCount: Int,
    totalSize: Long,
    onStopRecord: () -> Unit,
) {
    val accent = recAccent(theme)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("我的录音", color = theme.ink, fontSize = 22.sp, fontWeight = FontWeight.Black, letterSpacing = 0.3.sp)
            Spacer(Modifier.weight(1f))
            if (state.recordings.isNotEmpty()) {
                Text(
                    "$stationCount 台 · ${state.recordings.size} 段 · ${RecordingMeta.formatSize(totalSize)}",
                    color = theme.muted, fontSize = 11.sp, maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        if (state.recActive) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = 0.12f))
                    .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val pulse = rememberRecPulse()
                Box(Modifier.size(7.dp).clip(CircleShape).background(accent.copy(alpha = 0.40f + 0.60f * pulse)))
                Spacer(Modifier.width(7.dp))
                Column(Modifier.weight(1f)) {
                    Text("正在录制 · ${state.recTitle}", color = accent, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${RecordingMeta.formatDuration(state.recElapsedMs)} · ${RecordingMeta.formatSize(state.recSizeBytes)} · ${activeRecLine(state)}",
                        color = theme.ink, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                ThemedButton(theme, "停止并保存", height = 34.dp, textSize = 12.sp, tone = BtnTone.DANGER, onClick = onStopRecord)
            }
        }
        if (state.recEnabled) {
            Text(
                "当前录制设置：${recProgressLine(state)}（管理页可改，下次录制生效）",
                color = theme.muted, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/** 当前录制设置描述（采样率跟随原流时说明出来） */
private fun recProgressLine(state: UiState): String {
    val q = RecordingMeta.qualityText(
        state.recFormat, state.recSampleRate, state.recChannels,
        if (state.recFormat == RecFormat.M4A) state.recAacBitrate else 0,
    )
    return if (state.recSampleRate == 0) "$q · 采样率跟随原流" else q
}

/** 正在录制会话实际使用的格式描述（录制中改设置不影响当前录音） */
private fun activeRecLine(state: UiState): String {
    val fmt = state.recActiveFormat.ifBlank { state.recFormat }
    val ch = state.recActiveChannels.takeIf { it > 0 } ?: state.recChannels
    val br = if (fmt == RecFormat.M4A) state.recActiveBitrate.takeIf { it > 0 } ?: state.recAacBitrate else 0
    val q = RecordingMeta.qualityText(fmt, state.recActiveSampleRate, ch, br)
    return if (state.recActiveFormat.isNotBlank() && state.recActiveSampleRate == 0) "$q · 采样率跟随原流" else q
}

@Composable
private fun StationGroupHeader(
    theme: AppTheme,
    station: String,
    items: List<RecordingItem>,
    collapsed: Boolean,
    onToggle: () -> Unit,
) {
    val totalDur = remember(items) { items.sumOf { it.durationMs } }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (collapsed) "▸" else "▾", color = theme.accent, fontSize = 12.sp,
            fontWeight = FontWeight.Black, modifier = Modifier.padding(end = 6.dp),
        )
        Text(
            station, color = theme.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Black,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "${items.size} 段 · ${RecordingMeta.formatDuration(totalDur)}",
            color = theme.muted, fontSize = 11.sp, maxLines = 1,
        )
    }
}

@Composable
private fun RecordingCard(
    theme: AppTheme,
    item: RecordingItem,
    playing: Boolean,
    paused: Boolean,
    currentPosMs: Long,
    deleting: Boolean,
    onTogglePlay: () -> Unit,
    onShare: () -> Unit,
    onStartDelete: () -> Unit,
    onCancelDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
) {
    val dateText = remember(item.createdAtMs) { fmtRecDateTime(item.createdAtMs) }
    val shape = RoundedCornerShape(if (theme.isSignal) 10.dp else 16.dp)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(shape)
            .background(if (playing) theme.accent.copy(alpha = if (theme.dark) 0.10f else 0.06f) else theme.cardBg)
            .border(if (theme.isSignal) 2.dp else 1.dp, if (playing) theme.accent.copy(alpha = 0.7f) else theme.cardBorder, shape)
            .padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(CircleShape)
                    .background(if (playing) theme.accent else theme.accent.copy(alpha = 0.14f))
                    .clickable(onClick = onTogglePlay),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(
                    if (playing && !paused) GlyphKind.PAUSE else GlyphKind.PLAY,
                    if (playing) theme.accentOn else theme.accent,
                    size = 17.dp,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        dateText, color = theme.ink, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1,
                    )
                    Spacer(Modifier.width(6.dp))
                    FormatTag(theme, item)
                }
                Text(
                    "${RecordingMeta.formatDuration(item.durationMs)} · ${RecordingMeta.formatSize(item.sizeBytes)}",
                    color = theme.inkSoft, fontSize = 11.sp, maxLines = 1, modifier = Modifier.padding(top = 2.dp),
                )
                Text(
                    RecordingMeta.qualityText(item.format, item.sampleRate, item.channels, item.bitrateKbps)
                        .ifBlank { RecordingMeta.formatBadge(item.format) },
                    color = theme.muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
            if (!deleting) {
                IconBtn(GlyphKind.SHARE, theme.muted, size = 34.dp, iconSize = 15.dp, onClick = onShare)
                IconBtn(GlyphKind.TRASH, theme.muted, size = 34.dp, iconSize = 15.dp, onClick = onStartDelete)
            }
        }
        Spacer(Modifier.height(4.dp))
        val segs = item.segments
        if (segs.isEmpty()) {
            Text(
                "节目信息：无（录制时该台没有节目表数据）",
                color = theme.muted.copy(alpha = 0.85f), fontSize = 10.5.sp,
                modifier = Modifier.padding(start = 52.dp),
            )
        } else {
            val curIdx = if (currentPosMs >= 0L) RecordingMeta.segmentIndexAt(segs, currentPosMs) else -1
            var segsExpanded by remember(item.id) { mutableStateOf(false) }
            val showAll = segsExpanded || segs.size <= 3
            val visibleCount = if (showAll) segs.size else maxOf(3, curIdx + 1).coerceAtMost(segs.size)
            Column(Modifier.padding(start = 52.dp)) {
                segs.forEachIndexed { idx, seg ->
                    if (idx < visibleCount) {
                        val cur = idx == curIdx
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 1.dp)) {
                            Text("♪", color = if (cur) theme.accent else theme.muted, fontSize = 10.sp)
                            Spacer(Modifier.width(4.dp))
                            Text(
                                RecordingMeta.formatSegment(seg),
                                color = if (cur) theme.accent else theme.inkSoft, fontSize = 11.5.sp,
                                fontWeight = if (cur) FontWeight.Black else FontWeight.Medium,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (segs.size > 3) {
                    Text(
                        if (visibleCount < segs.size) "展开其余 ${segs.size - visibleCount} 段 ▾" else "收起 ▴",
                        color = theme.accent, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { segsExpanded = !segsExpanded }
                            .padding(top = 2.dp, bottom = 2.dp),
                    )
                }
            }
        }
        if (deleting) {
            Spacer(Modifier.height(8.dp))
            Text("删除这段录音？删除后无法恢复。", color = theme.danger, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemedButton(theme, "取消", Modifier.weight(1f), BtnTone.SECONDARY, height = 34.dp, textSize = 12.sp, onClick = onCancelDelete)
                ThemedButton(theme, "删除", Modifier.weight(1f), BtnTone.DANGER, height = 34.dp, textSize = 12.sp, onClick = onConfirmDelete)
            }
        }
    }
}

@Composable
private fun FormatTag(theme: AppTheme, item: RecordingItem) {
    val label = RecordingMeta.formatBadge(item.format)
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(theme.accent.copy(alpha = 0.13f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(label, color = theme.accent, fontSize = 9.5.sp, fontWeight = FontWeight.Black, maxLines = 1)
    }
}

@Composable
private fun RecPlayerBar(
    theme: AppTheme,
    item: RecordingItem,
    playing: Boolean,
    posMs: Long,
    durMs: Long,
    segmentIndex: Int,
    onToggle: () -> Unit,
    onSeek: (Float) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .then(if (theme.isSignal) Modifier.hardShadowLayer(theme, 18.dp, 2.dp) else Modifier)
            .clip(shape)
            .background(theme.cardBg)
            .border(if (theme.isSignal) 2.dp else 1.dp, theme.accent.copy(alpha = 0.55f), shape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(theme.accent).clickable(onClick = onToggle),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(if (playing) GlyphKind.PAUSE else GlyphKind.PLAY, theme.accentOn, size = 18.dp)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        item.stationName, color = theme.muted, fontSize = 10.5.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(6.dp))
                    FormatTag(theme, item)
                }
                val seg: RecSegment? = item.segments.getOrNull(segmentIndex)
                Text(
                    when {
                        seg != null -> "♪ ${RecordingMeta.formatSegment(seg)}"
                        item.segments.isNotEmpty() -> "当前时段无节目信息"
                        else -> "节目信息：无"
                    },
                    color = theme.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
                )
            }
            Spacer(Modifier.width(6.dp))
            IconBtn(GlyphKind.CLOSE, theme.muted, size = 34.dp, iconSize = 14.dp, onClick = onClose)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                RecordingMeta.formatDuration(posMs), color = theme.muted, fontSize = 10.5.sp,
                modifier = Modifier.width(48.dp),
            )
            RecProgressBar(
                progress = if (durMs > 0L) posMs.toFloat() / durMs else 0f,
                accent = theme.accent,
                track = theme.muted.copy(alpha = 0.30f),
                onSeek = onSeek,
                modifier = Modifier.weight(1f),
            )
            Text(
                RecordingMeta.formatDuration(durMs), color = theme.muted, fontSize = 10.5.sp,
                modifier = Modifier.width(48.dp),
            )
        }
    }
}

/** 自绘细进度条（点击/拖动定位，含白色滑块 + accent 描边） */
@Composable
private fun RecProgressBar(
    progress: Float,
    accent: Color,
    track: Color,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cb by rememberUpdatedState(onSeek)
    val p = progress.coerceIn(0f, 1f)
    var widthPx by remember { mutableIntStateOf(1) }
    Canvas(
        modifier.height(28.dp)
            .onSizeChanged { widthPx = it.width.coerceAtLeast(1) }
            .pointerInput(Unit) { detectTapGestures { off -> cb((off.x / widthPx).coerceIn(0f, 1f)) } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ -> cb((change.position.x / widthPx).coerceIn(0f, 1f)) }
            }
    ) {
        val cy = size.height / 2f
        val trackH = 4.dp.toPx()
        val knobR = 6.dp.toPx()
        drawRoundRect(track, Offset(0f, cy - trackH / 2f), Size(size.width, trackH), CornerRadius(trackH / 2f))
        if (p > 0f) {
            drawRoundRect(accent, Offset(0f, cy - trackH / 2f), Size(size.width * p, trackH), CornerRadius(trackH / 2f))
        }
        val kx = (size.width * p).coerceIn(knobR, (size.width - knobR).coerceAtLeast(knobR))
        drawCircle(Color.White, knobR, Offset(kx, cy))
        drawCircle(accent, knobR, Offset(kx, cy), style = Stroke(2.dp.toPx()))
    }
}

@Composable
private fun BrokenRecordingsCard(
    theme: AppTheme,
    count: Int,
    confirming: Boolean,
    onAsk: () -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val shape = RoundedCornerShape(if (theme.isSignal) 10.dp else 16.dp)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(shape)
            .background(theme.cardBg)
            .border(if (theme.isSignal) 2.dp else 1.dp, theme.danger.copy(alpha = 0.45f), shape)
            .padding(12.dp),
    ) {
        Text("发现 $count 个无法播放的录音文件", color = theme.danger, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
        Text(
            "通常是录制异常退出/收尾未完成留下的半成品，不会出现在录音列表里但占用空间，可确认后清理（只删这些无法播放的音频文件及其元数据）。",
            color = theme.muted, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(8.dp))
        if (!confirming) {
            ThemedButton(theme, "清理这些损坏文件", Modifier.fillMaxWidth(), BtnTone.DANGER, height = 36.dp, textSize = 12.sp, onClick = onAsk)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemedButton(theme, "取消", Modifier.weight(1f), BtnTone.SECONDARY, height = 36.dp, textSize = 12.sp, onClick = onCancel)
                ThemedButton(theme, "确认清理", Modifier.weight(1f), BtnTone.DANGER, height = 36.dp, textSize = 12.sp, onClick = onConfirm)
            }
        }
    }
}

/** 调起系统分享面板把录音交给其它应用（FileProvider 临时授予读权限；无需存储权限；WAV/M4A 各自 MIME） */
private fun shareRecording(ctx: Context, item: RecordingItem, onToast: (String) -> Unit) {
    runCatching {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", java.io.File(item.path))
        val send = Intent(Intent.ACTION_SEND).apply {
            type = RecordingMeta.mimeOf(item.format)
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, item.stationName)
            clipData = ClipData.newRawUri(item.stationName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(
            Intent.createChooser(send, "分享录音 · ${item.stationName}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.onFailure {
        onToast("分享失败：没有可用的分享目标或文件不可读")
    }
}

private fun fmtRecDateTime(ms: Long): String =
    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ms))

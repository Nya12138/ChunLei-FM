package com.chunlei.radio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.Popup
import com.chunlei.radio.data.StationFmt
import com.chunlei.radio.data.StreamSync
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.theme.ThemeId
import com.chunlei.radio.vm.Playback
import com.chunlei.radio.vm.RadioViewModel
import com.chunlei.radio.vm.UiState
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** 主题相关的 Hero 播放器：四套主题各自一套版式 */
@Composable
fun HeroPlayer(
    theme: AppTheme,
    state: UiState,
    vm: RadioViewModel,
    onMore: (com.chunlei.radio.data.Station) -> Unit,
    onEditFreq: (com.chunlei.radio.data.Station) -> Unit,
    onOpenLines: (com.chunlei.radio.data.Station) -> Unit = {},
    onOpenEq: () -> Unit = {},
    onOpenEpg: (com.chunlei.radio.data.Station) -> Unit = {},
    onOpenRecordings: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val st = state.current
    val playing = state.playback == Playback.PLAYING
    val loading = state.playback == Playback.LOADING
    val status = when (state.playback) {
        Playback.PLAYING -> {
            // 播出后标一句线路归属：本地同步过 / 内置原始
            if ((st?.syncAt ?: 0L) > 0) "正在播放 · 线路已同步" else "正在播放"
        }
        Playback.LOADING -> state.playbackNote.ifEmpty { "缓冲中…" }
        Playback.PAUSED -> "已暂停"
        Playback.ERROR -> state.playbackNote.ifEmpty { "播放失败" }
        Playback.IDLE -> if (st != null) "待机" else "未选台"
    }
    val fav = st != null && st.id in state.favs
    val band = st?.let { StationFmt.bandOf(it) } ?: ""
    val freq = StationFmt.freqText(st)
    val hasFreq = freq.isNotEmpty()
    val name = st?.name ?: "未选台"
    val sub = st?.let { StationFmt.subtitle(it, vm.provName(it.prov)) } ?: "从下方挑一个电台，开始收听"
    val onToggle: () -> Unit = { vm.togglePower() }
    val onPrev: () -> Unit = { vm.stepStation(-1) }
    val onNext: () -> Unit = { vm.stepStation(1) }
    val onHeart: () -> Unit = { st?.let { vm.toggleFav(it.id) } }
    val onVolume: (Float) -> Unit = { vm.setVolume(it) }

    Column(modifier.fillMaxWidth()) {
        when (theme.id) {
            ThemeId.INK -> InkHero(theme, state, vm, playing, loading, status, band, freq, hasFreq, name, sub, fav, onToggle, onPrev, onNext, onHeart, onVolume, { st?.let(onMore) }, { st?.let(onEditFreq) }, Modifier.fillMaxWidth(), onOpenEq = onOpenEq, onOpenEpg = onOpenEpg, onOpenRecordings = onOpenRecordings)
            ThemeId.GLASS -> GlassHero(theme, state, vm, playing, loading, status, band, freq, hasFreq, name, sub, fav, onToggle, onPrev, onNext, onHeart, onVolume, { st?.let(onMore) }, { st?.let(onEditFreq) }, Modifier.fillMaxWidth(), onOpenEq = onOpenEq, onOpenEpg = onOpenEpg, onOpenRecordings = onOpenRecordings)
            ThemeId.SIGNAL -> SignalHero(theme, state, vm, playing, loading, status, band, freq, hasFreq, name, sub, fav, onToggle, onPrev, onNext, onHeart, onVolume, { st?.let(onMore) }, { st?.let(onEditFreq) }, Modifier.fillMaxWidth(), onOpenEq = onOpenEq, onOpenEpg = onOpenEpg, onOpenRecordings = onOpenRecordings)
            ThemeId.HALO -> HaloHero(theme, state, vm, playing, loading, status, band, freq, hasFreq, name, sub, fav, onToggle, onPrev, onNext, onHeart, onVolume, { st?.let(onMore) }, { st?.let(onEditFreq) }, Modifier.fillMaxWidth(), onOpenEq = onOpenEq, onOpenEpg = onOpenEpg, onOpenRecordings = onOpenRecordings)
        }
        // 频繁缓冲提示：引导用户更换主源
        if (st != null && st.id in state.bufferWarn) {
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp)
                    .clip(RoundedCornerShape(12.dp)).background(theme.chipBg)
                    .clickable { onOpenLines(st) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "⚠ 该台经常缓冲，点此更换主源（共 ${st.candidates.size} 个源）→",
                    color = theme.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ============================================================ INK

@Composable
private fun InkHero(
    theme: AppTheme, state: UiState, vm: RadioViewModel, playing: Boolean, loading: Boolean, status: String,
    band: String, freq: String, hasFreq: Boolean, name: String, sub: String, fav: Boolean,
    onToggle: () -> Unit, onPrev: () -> Unit, onNext: () -> Unit, onHeart: () -> Unit,
    onVolume: (Float) -> Unit, onMore: () -> Unit, onFreq: () -> Unit, modifier: Modifier = Modifier,
    onOpenEq: () -> Unit = {}, onOpenEpg: (com.chunlei.radio.data.Station) -> Unit = {},
    onOpenRecordings: () -> Unit = {},
) {
    Column(modifier.fillMaxWidth().padding(top = 2.dp)) {
        if (hasFreq) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    Modifier.padding(top = 14.dp).clip(RoundedCornerShape(5.dp)).border(1.dp, theme.accent.copy(alpha = 0.55f), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(band.uppercase(), color = theme.accent2, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, maxLines = 1)
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    freq, color = theme.ink, fontSize = 100.sp, lineHeight = 98.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = (-4).sp, maxLines = 1, overflow = TextOverflow.Clip,
                    modifier = Modifier.clickable(onClick = onFreq),
                )
            }
            Text(name, color = theme.ink, fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        } else {
            // 无真实频点：台名作视觉主体，不编造频率数字
            Text(
                name, color = theme.ink, lineHeight = 44.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp,
                fontSize = when { name.length <= 6 -> 40.sp; name.length <= 10 -> 34.sp; else -> 28.sp },
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 12.dp).clickable(onClick = onFreq),
            )
        }
        Text(sub, color = theme.muted, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        if (state.playback == Playback.ERROR) {
            Text(status, color = theme.danger, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
        }
        LiveWave(theme, active = playing && state.volume > 0.01f, loading = loading, modifier = Modifier.fillMaxWidth().height(50.dp).padding(top = 6.dp), bars = 40)

        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            CircleBtn(theme, GlyphKind.PREV, theme.inkSoft, 40.dp, border = theme.chipBorder, onClick = onPrev)
            Spacer(Modifier.width(14.dp))
            PlayButton(theme, playing, 64.dp, onClick = onToggle)
            Spacer(Modifier.width(14.dp))
            CircleBtn(theme, GlyphKind.NEXT, theme.inkSoft, 40.dp, border = theme.chipBorder, onClick = onNext)
            Spacer(Modifier.weight(1f))
            FxEntryButton(theme, state, onClick = onOpenEq, compact = true, compactSize = 36.dp)
            Spacer(Modifier.width(6.dp))
            IconBtn(GlyphKind.HEART, if (fav) theme.accent else theme.inkSoft, size = 38.dp, iconSize = 19.dp, filled = fav, onClick = onHeart)
            IconBtn(GlyphKind.MORE, theme.muted, size = 36.dp, iconSize = 18.dp, onClick = onMore)
        }
        HeroVolumeAndProgram(theme, state, vm, onOpenRecordings, onVolume, onOpenEpg, Modifier.padding(top = 8.dp, bottom = 2.dp))
    }
}

// ============================================================ GLASS

@Composable
private fun GlassHero(
    theme: AppTheme, state: UiState, vm: RadioViewModel, playing: Boolean, loading: Boolean, status: String,
    band: String, freq: String, hasFreq: Boolean, name: String, sub: String, fav: Boolean,
    onToggle: () -> Unit, onPrev: () -> Unit, onNext: () -> Unit, onHeart: () -> Unit,
    onVolume: (Float) -> Unit, onMore: () -> Unit, onFreq: () -> Unit, modifier: Modifier = Modifier,
    onOpenEq: () -> Unit = {}, onOpenEpg: (com.chunlei.radio.data.Station) -> Unit = {},
    onOpenRecordings: () -> Unit = {},
) {
    Column(modifier.fillMaxWidth().cardSurface(theme, shape = RoundedCornerShape(30.dp), corner = 30.dp).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(54.dp).clip(RoundedCornerShape(18.dp)).background(tileBrush(theme, abs(name.hashCode()))), contentAlignment = Alignment.Center) {
                Text(name.take(1), color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Black)
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(name, color = theme.ink, fontSize = 19.5.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable(onClick = onFreq))
                Text(
                    if (hasFreq) "$band $freq · $sub" else sub, color = theme.muted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            val pillGrad = theme.primaryGrad ?: listOf(theme.accent, theme.accent2)
            Box(Modifier.clip(RoundedCornerShape(50)).background(Brush.horizontalGradient(pillGrad)).padding(horizontal = 9.dp, vertical = 5.dp)) {
                Text(if (playing) "ON AIR" else if (loading) "LOADING" else status, color = theme.primaryInk, fontSize = 9.5.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp, maxLines = 1)
            }
        }
        LiveWave(theme, active = playing && state.volume > 0.01f, loading = loading, modifier = Modifier.fillMaxWidth().height(36.dp).padding(top = 12.dp), bars = 32)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            CircleBtn(theme, GlyphKind.PREV, theme.inkSoft, 42.dp, bg = Color(0xB3FFFFFF), border = Color.White, onClick = onPrev)
            Spacer(Modifier.width(12.dp))
            PlayButton(theme, playing, 62.dp, onClick = onToggle)
            Spacer(Modifier.width(12.dp))
            CircleBtn(theme, GlyphKind.NEXT, theme.inkSoft, 42.dp, bg = Color(0xB3FFFFFF), border = Color.White, onClick = onNext)
            Spacer(Modifier.weight(1f))
            FxEntryButton(theme, state, onClick = onOpenEq, compact = true, compactSize = 42.dp)
            Spacer(Modifier.width(8.dp))
            CircleBtn(theme, GlyphKind.HEART, if (fav) Color.White else theme.inkSoft, 42.dp, bg = if (fav) theme.accent2 else Color(0xB3FFFFFF), border = Color.White, filled = fav, onClick = onHeart)
            Spacer(Modifier.width(8.dp))
            CircleBtn(theme, GlyphKind.MORE, theme.inkSoft, 42.dp, bg = Color(0xB3FFFFFF), border = Color.White, onClick = onMore)
        }
        HeroVolumeAndProgram(theme, state, vm, onOpenRecordings, onVolume, onOpenEpg, Modifier.padding(top = 8.dp, bottom = 2.dp))
    }
}

// ============================================================ SIGNAL

@Composable
private fun SignalHero(
    theme: AppTheme, state: UiState, vm: RadioViewModel, playing: Boolean, loading: Boolean, status: String,
    band: String, freq: String, hasFreq: Boolean, name: String, sub: String, fav: Boolean,
    onToggle: () -> Unit, onPrev: () -> Unit, onNext: () -> Unit, onHeart: () -> Unit,
    onVolume: (Float) -> Unit, onMore: () -> Unit, onFreq: () -> Unit, modifier: Modifier = Modifier,
    onOpenEq: () -> Unit = {}, onOpenEpg: (com.chunlei.radio.data.Station) -> Unit = {},
    onOpenRecordings: () -> Unit = {},
) {
    Column(
        modifier.fillMaxWidth().cardSurface(theme, shape = RoundedCornerShape(16.dp), corner = 16.dp).padding(14.dp)
    ) {
        Box(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(end = 112.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.clip(RoundedCornerShape(4.dp)).background(theme.ink).padding(horizontal = 7.dp, vertical = 3.dp)) {
                        Text(if (hasFreq) band.uppercase() else "RADIO", color = theme.highlight, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp, maxLines = 1)
                    }
                    Text(if (playing) "ON AIR · 正在播放" else status, color = theme.muted, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                if (hasFreq) {
                    Text(
                        freq, color = theme.ink, fontSize = 82.sp, lineHeight = 82.sp, fontWeight = FontWeight.Black,
                        letterSpacing = (-2.5).sp, maxLines = 1, overflow = TextOverflow.Clip,
                        modifier = Modifier.padding(top = 4.dp).clickable(onClick = onFreq),
                    )
                    Text(name, color = theme.ink, fontSize = 24.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    Text(
                        name, color = theme.ink, lineHeight = 36.sp, fontWeight = FontWeight.Black,
                        fontSize = when { name.length <= 6 -> 32.sp; name.length <= 10 -> 27.sp; else -> 22.sp },
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp).clickable(onClick = onFreq),
                    )
                }
                Text(sub, color = theme.muted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
            }
            Row(
                Modifier.align(Alignment.TopEnd),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FxEntryButton(theme, state, onClick = onOpenEq, compact = true, compactSize = 40.dp)
                PlayButton(theme, playing, 60.dp, onClick = onToggle)
            }
        }
        LiveWave(theme, active = playing && state.volume > 0.01f, loading = loading, modifier = Modifier.fillMaxWidth().height(26.dp).padding(top = 6.dp), bars = 34)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedButton(theme, "← 上台", Modifier.weight(1f), BtnTone.SECONDARY, height = 36.dp, textSize = 12.sp, onClick = onPrev)
            ThemedButton(theme, "下台 →", Modifier.weight(1f), BtnTone.SECONDARY, height = 36.dp, textSize = 12.sp, onClick = onNext)
            ThemedButton(
                theme, if (fav) "♥ 已收藏" else "♡ 收藏", Modifier.weight(1f),
                if (fav) BtnTone.PRIMARY else BtnTone.SECONDARY, height = 36.dp, textSize = 12.sp, onClick = onHeart,
            )
        }
        HeroVolumeAndProgram(theme, state, vm, onOpenRecordings, onVolume, onOpenEpg, Modifier.padding(top = 8.dp))
    }
}

// ============================================================ HALO

@Composable
private fun HaloHero(
    theme: AppTheme, state: UiState, vm: RadioViewModel, playing: Boolean, loading: Boolean, status: String,
    band: String, freq: String, hasFreq: Boolean, name: String, sub: String, fav: Boolean,
    onToggle: () -> Unit, onPrev: () -> Unit, onNext: () -> Unit, onHeart: () -> Unit,
    onVolume: (Float) -> Unit, onMore: () -> Unit, onFreq: () -> Unit, modifier: Modifier = Modifier,
    onOpenEq: () -> Unit = {}, onOpenEpg: (com.chunlei.radio.data.Station) -> Unit = {},
    onOpenRecordings: () -> Unit = {},
) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val c = Offset(size.width / 2f, size.height / 2f)
                val stroke = 10.dp.toPx()
                val inset = 16.dp.toPx()
                val half = size.minDimension / 2f
                val sweep = Brush.sweepGradient(theme.spectrum, center = c)
                // 底轨
                drawCircle(color = Color(0x14FFFFFF), radius = half - inset, center = c, style = Stroke(stroke))
                // 外圈刻度点
                for (i in 0 until 72) {
                    val a = Math.toRadians(i * 5.0)
                    val r1 = half - 2.dp.toPx()
                    val r2 = r1 - (if (i % 6 == 0) 5.dp.toPx() else 2.5.dp.toPx())
                    drawLine(
                        color = Color(0x30FFFFFF),
                        start = Offset(c.x + cos(a).toFloat() * r1, c.y + sin(a).toFloat() * r1),
                        end = Offset(c.x + cos(a).toFloat() * r2, c.y + sin(a).toFloat() * r2),
                        strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round,
                    )
                }
                // 霓虹弧 + 光晕
                val arcLeft = Offset(inset, inset)
                val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
                val arcAlpha = if (playing || loading) 1f else 0.55f
                drawArc(brush = sweep, startAngle = 200f, sweepAngle = 270f, useCenter = false, topLeft = arcLeft, size = arcSize, style = Stroke(stroke * 2.4f, cap = StrokeCap.Round), alpha = 0.18f * arcAlpha)
                drawArc(brush = sweep, startAngle = 200f, sweepAngle = 270f, useCenter = false, topLeft = arcLeft, size = arcSize, style = Stroke(stroke, cap = StrokeCap.Round), alpha = arcAlpha)
                // 弧端白点
                val end = Math.toRadians(110.0)
                val rr = half - inset
                val px = c.x + cos(end).toFloat() * rr
                val py = c.y + sin(end).toFloat() * rr
                drawCircle(color = Color(0x55FFFFFF), radius = 10.dp.toPx(), center = Offset(px, py))
                drawCircle(color = Color.White, radius = 5.dp.toPx(), center = Offset(px, py))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 34.dp)) {
                Box(Modifier.clip(RoundedCornerShape(50)).border(1.dp, theme.accent.copy(alpha = 0.45f), RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 3.dp)) {
                    Text(if (hasFreq) "$band · ${if (playing) "正在播放" else status}" else (if (playing) "正在播放" else status), color = Color(0xFF8FB4FF), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.8.sp, maxLines = 1)
                }
                if (hasFreq) {
                    Text(freq, color = theme.ink, fontSize = 54.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1.5).sp, lineHeight = 60.sp, maxLines = 1, modifier = Modifier.padding(top = 6.dp).clickable(onClick = onFreq))
                    Text(name, color = theme.ink, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                } else {
                    Text(name, color = theme.ink, fontSize = 21.sp, fontWeight = FontWeight.Bold, lineHeight = 26.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp).clickable(onClick = onFreq))
                }
                Text(sub, color = theme.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
                EqMini(theme.spectrum, Modifier.padding(top = 8.dp), barWidth = 2.5.dp, height = 14.dp, animating = playing && state.volume > 0.01f)
            }
        }
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CircleBtn(theme, GlyphKind.PREV, theme.inkSoft, 44.dp, bg = Color(0x08FFFFFF), border = theme.chipBorder, onClick = onPrev)
            PlayButton(theme, playing, 66.dp, onClick = onToggle)
            CircleBtn(theme, GlyphKind.NEXT, theme.inkSoft, 44.dp, bg = Color(0x08FFFFFF), border = theme.chipBorder, onClick = onNext)
            FxEntryButton(theme, state, onClick = onOpenEq, compact = true, compactSize = 44.dp)
            CircleBtn(theme, GlyphKind.HEART, if (fav) theme.accent2 else theme.inkSoft, 44.dp, bg = Color(0x08FFFFFF), border = theme.chipBorder, filled = fav, onClick = onHeart)
        }
        HeroVolumeAndProgram(theme, state, vm, onOpenRecordings, onVolume, onOpenEpg, Modifier.padding(top = 12.dp, start = 22.dp, end = 22.dp, bottom = 2.dp))
    }
}

// ============================================================ 节目时间条 + 折叠音量

private fun heroNowMinute(): Int {
    val c = Calendar.getInstance()
    return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
}

/**
 * 播放页底部操作区：有当前节目时展示「节目名 + 时间段 + 进度条」（名字与时间加大加粗显眼）；
 * 原来的音量滑杆默认折叠为一行小按钮，点击展开/收起。
 * 另含电台录制入口：录制中时在上方显示「● 录制中 mm:ss」胶囊（点击打开我的录音），本行音量按钮左侧是录制按钮。
 */
@Composable
private fun HeroVolumeAndProgram(
    theme: AppTheme,
    state: UiState,
    vm: RadioViewModel,
    onOpenRecordings: () -> Unit,
    onVolume: (Float) -> Unit,
    onOpenEpg: (com.chunlei.radio.data.Station) -> Unit,
    modifier: Modifier = Modifier,
) {
    var volOpen by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val popupOffsetY = remember(density) { with(density) { 42.dp.roundToPx() } }
    var nowMin by remember { mutableIntStateOf(heroNowMinute()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            nowMin = heroNowMinute()
        }
    }
    // 节目条点击打开节目目录（仅云听有节目表的电台；喜马拉雅/全球/自定义台不参与）
    val epgStation = state.current?.takeIf {
        !it.id.startsWith("xm-") && it.src != "ximalaya" &&
            !it.id.startsWith("g-") && !it.custom && !it.world
    }
    Column(modifier.fillMaxWidth()) {
        if (state.recEnabled && state.recActive) {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                RecPill(theme, state.recElapsedMs, onClick = onOpenRecordings)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (state.nowProgram.isNotBlank()) {
                Column(
                    Modifier.weight(1f).then(
                        if (epgStation != null) Modifier.clickable { onOpenEpg(epgStation) } else Modifier
                    )
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "节目", color = theme.accent, fontSize = 10.5.sp,
                            fontWeight = FontWeight.Black, letterSpacing = 1.sp,
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            state.nowProgram, color = theme.ink, fontSize = 15.sp, fontWeight = FontWeight.Black,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        if (state.nowProgramTime.isNotBlank()) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                state.nowProgramTime, color = theme.accent2,
                                fontSize = 13.sp, fontWeight = FontWeight.Black, maxLines = 1,
                            )
                        }
                        if (epgStation != null) {
                            Spacer(Modifier.width(3.dp))
                            Text("›", color = theme.accent, fontSize = 16.sp, fontWeight = FontWeight.Black, maxLines = 1)
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    val total = (state.nowProgEnd - state.nowProgStart).coerceAtLeast(1)
                    val frac = if (state.nowProgStart >= 0 && state.nowProgEnd > state.nowProgStart) {
                        ((nowMin - state.nowProgStart).toFloat() / total).coerceIn(0f, 1f)
                    } else 0f
                    Box(
                        Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                            .background(theme.muted.copy(alpha = 0.25f)),
                    ) {
                        Box(
                            Modifier.fillMaxWidth(frac).height(4.dp).clip(RoundedCornerShape(2.dp))
                                .background(Brush.horizontalGradient(listOf(theme.accent, theme.accent2))),
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
            } else {
                Spacer(Modifier.weight(1f))
            }
            // 录制按钮（音量按钮左侧，同款圆形底）：未录制点击开始录制当前电台，录制中点击停止并保存；录音功能关闭时隐藏
            if (state.recEnabled) {
                RecEntryButton(theme, state, onClick = { vm.toggleRecording() })
                Spacer(Modifier.width(8.dp))
            }
            // 音量按钮（参考音乐 App：圆形图标按钮，点击弹出悬浮音量窗）
            Box {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(theme.chipBg)
                        .clickable { volOpen = true },
                    contentAlignment = Alignment.Center,
                ) { SpeakerGlyph(theme.ink, 17.dp) }
                if (volOpen) {
                    Popup(
                        alignment = Alignment.TopEnd,
                        offset = IntOffset(0, popupOffsetY),
                        onDismissRequest = { volOpen = false },
                        properties = PopupProperties(focusable = true),
                    ) {
                        Column(
                            Modifier.width(232.dp).clip(RoundedCornerShape(14.dp))
                                .background(theme.cardBg)
                                .border(1.dp, theme.chipBorder, RoundedCornerShape(14.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("音量", color = theme.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.weight(1f))
                                Text(
                                    "${(state.volume * 100).toInt().coerceIn(0, 100)}%",
                                    color = theme.accent, fontSize = 12.sp, fontWeight = FontWeight.Black,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            VolumeBar(theme, state.volume, onVolume, Modifier.fillMaxWidth(), label = "")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpeakerGlyph(tint: Color, size: Dp = 17.dp) {
    Canvas(Modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val body = Path().apply {
            moveTo(4f * u, 9f * u)
            lineTo(8f * u, 9f * u)
            lineTo(13f * u, 5f * u)
            lineTo(13f * u, 19f * u)
            lineTo(8f * u, 15f * u)
            lineTo(4f * u, 15f * u)
            close()
        }
        drawPath(body, tint)
        val sw = 2f * u
        drawArc(tint, -45f, 90f, false, topLeft = Offset(12f * u, 8.5f * u), size = Size(7f * u, 7f * u), style = Stroke(sw, cap = StrokeCap.Round))
        drawArc(tint, -45f, 90f, false, topLeft = Offset(12f * u, 6f * u), size = Size(11f * u, 12f * u), style = Stroke(sw, cap = StrokeCap.Round))
    }
}


package com.chunlei.radio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.data.Cats
import com.chunlei.radio.data.Station
import com.chunlei.radio.data.StationFmt
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.theme.ThemeId
import com.chunlei.radio.vm.Playback
import com.chunlei.radio.vm.RadioViewModel
import com.chunlei.radio.vm.UiState
import kotlin.math.abs
import kotlin.math.sin

/**
 * 首页「本地电台」横向大卡片（预览稿里的组件）：
 * 频率大字 + 台名 + 分类/城市 + 频谱条 + 状态脚注；播放中的卡片频谱使用真实 PCM 频谱驱动。
 */
@Composable
fun StationCardsRow(
    theme: AppTheme,
    state: UiState,
    vm: RadioViewModel,
    list: List<Station>,
    cardsState: LazyListState = rememberLazyListState(),
) {
    // 展示传入列表的【全部】电台卡片（市台 + 省台 + 央广），顺序与原列表完全一致（不截断、不排序、不置顶）。
    // 滚动状态由外层持有（cardsState）：切到其他标签页再切回「本地」时，卡片行横向滚动位置保持不变。
    LazyRow(
        state = cardsState,
        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(list, key = { _, st -> st.id }) { i, st ->
            StationCard(theme, state, vm, st, i, onClick = { vm.play(st, list) })
        }
    }
}

@Composable
private fun StationCard(theme: AppTheme, state: UiState, vm: RadioViewModel, st: Station, index: Int, onClick: () -> Unit) {
    val cur = state.current?.id == st.id
    val active = isCurrentRow(state, st)
    LaunchedEffect(st.id, ProgramClock.today) { vm.ensureStationProgram(st) }
    val live = cur && state.playback == Playback.PLAYING
    val band = StationFmt.bandOf(st)
    val freq = StationFmt.freqText(st)
    val hasFreq = freq.isNotEmpty()
    val name = st.name
    val shortMeta = "${Cats.label(st.cat)} · ${st.city.ifBlank { vm.provName(st.prov) }}"
    val prog = programLineOf(state, st, pausedPrefix = true)
    val status = when {
        prog.isNotBlank() -> prog
        live -> "正在播放 · 信号良好"
        cur && state.playback == Playback.LOADING -> state.playbackNote.ifEmpty { "缓冲中…" }
        cur && state.playback == Playback.PAUSED -> "已暂停"
        cur && state.playback == Playback.ERROR -> state.playbackNote.ifEmpty { "线路异常" }
        else -> "点击播放"
    }

    when (theme.id) {
        ThemeId.GLASS -> {
            Column(
                Modifier.width(170.dp).cardSurface(theme, shape = RoundedCornerShape(24.dp), corner = 24.dp)
                    .clickable(onClick = onClick).padding(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(38.dp).clip(RoundedCornerShape(13.dp)).background(tileBrush(theme, abs(st.id.hashCode()))),
                        contentAlignment = Alignment.Center,
                    ) { Text(name.take(1), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black) }
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name, color = theme.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (hasFreq) "$band $freq · $shortMeta" else shortMeta, color = theme.muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                    }
                    if (live) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(50))
                                .background(Brush.horizontalGradient(theme.primaryGrad ?: listOf(theme.accent, theme.accent2)))
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                        ) { Text("ON AIR", color = theme.primaryInk, fontSize = 8.sp, fontWeight = FontWeight.Black, letterSpacing = 0.8.sp, maxLines = 1) }
                    }
                }
                CardSpectrum(theme, live, listOf(theme.accent2, theme.accent), index, Modifier.fillMaxWidth().padding(top = 10.dp).height(28.dp), 14)
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(5.dp).clip(CircleShape).background(if (active) theme.accent2 else theme.muted))
                    Text(status, color = if (active) theme.accent2 else theme.muted, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        ThemeId.SIGNAL -> {
            Column(
                Modifier.width(160.dp).cardSurface(theme, shape = RoundedCornerShape(15.dp), corner = 15.dp)
                    .clickable(onClick = onClick).padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.clip(RoundedCornerShape(4.dp)).background(theme.ink).padding(horizontal = 6.dp, vertical = 2.dp)) {
                        Text(if (hasFreq) band else "RADIO", color = theme.highlight, fontSize = 9.5.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp, maxLines = 1)
                    }
                    Spacer(Modifier.weight(1f))
                    if (active) Box(Modifier.size(7.dp).clip(CircleShape).background(theme.accent2))
                }
                if (hasFreq) {
                    Text(freq, color = theme.ink, fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Black, letterSpacing = (-1).sp, maxLines = 1, modifier = Modifier.padding(top = 5.dp))
                } else {
                    Spacer(Modifier.height(6.dp))
                }
                Text(name, color = theme.ink, fontSize = if (hasFreq) 14.sp else 20.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
                Text(shortMeta, color = theme.muted, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                CardSpectrum(theme, live, if (active) listOf(theme.accent2, theme.ink) else listOf(Color(0x2E121212), Color(0x1E121212)), index, Modifier.fillMaxWidth().padding(top = 8.dp).height(22.dp), 13)
                Text(status, color = if (active) theme.accent else theme.muted, fontSize = 9.5.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp))
            }
        }
        ThemeId.HALO -> {
            Column(
                Modifier.width(160.dp).cardSurface(theme, shape = RoundedCornerShape(20.dp), corner = 20.dp)
                    .clickable(onClick = onClick).padding(13.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (hasFreq) {
                        Text(freq, color = theme.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp, maxLines = 1)
                        Spacer(Modifier.width(4.dp))
                        Text(band, color = theme.muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1, modifier = Modifier.padding(top = 5.dp))
                    } else {
                        Text("RADIO", color = if (active) theme.accent else theme.muted, fontSize = 10.5.sp, fontWeight = FontWeight.Black, letterSpacing = 1.8.sp, maxLines = 1)
                    }
                    Spacer(Modifier.weight(1f))
                    if (active) Box(Modifier.size(6.dp).clip(CircleShape).background(theme.highlight))
                }
                Text(name, color = theme.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp))
                Text(shortMeta, color = theme.muted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                CardSpectrum(theme, live, if (active) theme.spectrum else listOf(Color(0x1AFFFFFF), Color(0x0DFFFFFF)), index, Modifier.fillMaxWidth().padding(top = 8.dp).height(24.dp), 15)
                Row(Modifier.padding(top = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(5.dp).clip(CircleShape).background(if (active) theme.highlight else theme.muted))
                    Text(status, color = if (active) theme.accent else theme.muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        else -> { // INK（与预览稿一致：深色小卡 + 珊瑚大数字 + 珊瑚频谱）
            Column(
                Modifier.width(150.dp).height(152.dp).clip(RoundedCornerShape(20.dp))
                    .background(
                        Brush.linearGradient(
                            if (active) listOf(Color(0xFF241A19), Color(0xFF12151D))
                            else listOf(Color(0xFF171E2A), Color(0xFF10151E))
                        )
                    )
                    .border(1.dp, if (active) theme.accent.copy(alpha = 0.55f) else theme.cardBorder, RoundedCornerShape(20.dp))
                    .clickable(onClick = onClick).padding(start = 13.dp, end = 13.dp, top = 12.dp, bottom = 11.dp),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    if (hasFreq) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                            Text(freq, color = if (active) theme.accent2 else theme.ink, fontSize = 19.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp, lineHeight = 22.sp, maxLines = 1)
                            Spacer(Modifier.width(3.dp))
                            Text(band, color = theme.muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1, modifier = Modifier.padding(bottom = 3.dp))
                        }
                    } else {
                        Text(
                            "ONLINE", color = if (active) theme.accent2 else theme.muted, fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp, maxLines = 1,
                            modifier = Modifier.weight(1f).padding(bottom = 3.dp),
                        )
                    }
                    if (live) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(Modifier.size(5.dp).clip(CircleShape).background(theme.accent))
                            Text("ON", color = theme.accent2, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        }
                    }
                }
                Text(name, color = theme.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                Text(shortMeta, color = theme.muted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
                Spacer(Modifier.weight(1f))
                CardSpectrum(theme, live, if (active) listOf(theme.accent2, theme.accent) else listOf(Color(0x38FFFFFF), Color(0x26FFFFFF)), index, Modifier.fillMaxWidth().height(24.dp), 11)
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(5.dp).clip(CircleShape).background(if (active) theme.accent2 else theme.muted))
                    Text(status, color = if (active) theme.accent2 else theme.muted, fontSize = 9.5.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, letterSpacing = 0.4.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** 卡片频谱条：live=true 时由真实 PCM 频谱驱动（draw 阶段读取，只重绘不重组），否则按种子生成静态装饰条 */
@Composable
fun CardSpectrum(
    theme: AppTheme,
    live: Boolean,
    colors: List<Color>,
    seed: Int,
    modifier: Modifier = Modifier,
    barCount: Int = 14,
) {
    val spectrumState = LocalSpectrum.current
    Spacer(modifier.drawWithCache {
        val n = barCount
        val gap = size.width / n
        val bw = gap * 0.60f
        val brush = Brush.verticalGradient(colors, startY = size.height, endY = 0f)
        val staticColor = colors.first()
        onDrawBehind {
            val spec = if (live) spectrumState.value else emptyList()
            var maxV = 0f
            for (x in spec) if (x > maxV) maxV = x
            val useReal = live && spec.size >= 2 && maxV > 0.012f
            for (i in 0 until n) {
                val v = when {
                    useReal -> {
                        val pos = i.toFloat() / (n - 1).coerceAtLeast(1) * (spec.size - 1)
                        val lo = pos.toInt()
                        val hi = (lo + 1).coerceAtMost(spec.size - 1)
                        val fr = pos - lo
                        val mixed = spec[lo] + (spec[hi] - spec[lo]) * fr
                        (0.10f + 0.90f * mixed).coerceIn(0.08f, 1f)
                    }
                    live -> 0.10f + 0.16f * abs(sin(i * 0.9f + seed.toFloat()))
                    else -> 0.22f + 0.55f * abs(sin(i * 1.31f + seed * 1.7f)) * (0.55f + 0.45f * abs(sin(i * 0.33f + seed)))
                }
                val h = (size.height * v).coerceAtLeast(bw * 0.85f)
                val x = i * gap + (gap - bw) / 2f
                if (useReal) {
                    drawRoundRect(
                        brush = brush, topLeft = Offset(x, size.height - h), size = Size(bw, h),
                        cornerRadius = CornerRadius(bw / 2.6f), alpha = 0.95f,
                    )
                } else {
                    drawRoundRect(
                        color = staticColor, topLeft = Offset(x, size.height - h), size = Size(bw, h),
                        cornerRadius = CornerRadius(bw / 2.6f),
                    )
                }
            }
        }
    })
}

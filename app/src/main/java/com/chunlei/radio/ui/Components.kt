package com.chunlei.radio.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.drawWithCache
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.data.ProgramCache
import com.chunlei.radio.data.Station
import com.chunlei.radio.data.StationFmt
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.theme.AppThemes
import com.chunlei.radio.theme.ThemeId
import com.chunlei.radio.vm.Playback
import com.chunlei.radio.vm.UiState
import kotlin.math.abs
import kotlin.math.sin

// ============================================================================
// 背景与容器
// ============================================================================

@Composable
fun AppBackground(theme: AppTheme, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier
            .background(Brush.verticalGradient(theme.bgGrad))
            .drawBehind {
                when (theme.id) {
                    ThemeId.INK -> {
                        drawRect(Brush.radialGradient(listOf(theme.glowA, Color.Transparent), center = Offset(size.width * 0.86f, -size.height * 0.02f), radius = size.width * 0.95f))
                        drawRect(Brush.radialGradient(listOf(theme.glowB, Color.Transparent), center = Offset(-size.width * 0.1f, size.height * 0.95f), radius = size.width * 0.9f))
                    }
                    ThemeId.GLASS -> {
                        drawRect(Brush.radialGradient(listOf(theme.glowA, Color.Transparent), center = Offset(size.width * 0.06f, size.height * 0.30f), radius = size.width * 0.72f))
                        drawRect(Brush.radialGradient(listOf(theme.glowB, Color.Transparent), center = Offset(size.width * 0.98f, size.height * 0.56f), radius = size.width * 0.8f))
                    }
                    ThemeId.HALO -> {
                        drawRect(Brush.radialGradient(listOf(theme.glowA, Color.Transparent), center = Offset(size.width * 0.5f, size.height * 0.16f), radius = size.width * 0.85f))
                        drawRect(Brush.radialGradient(listOf(theme.glowB, Color.Transparent), center = Offset(size.width * 0.8f, size.height * 0.42f), radius = size.width * 0.8f))
                    }
                    ThemeId.SIGNAL -> Unit
                }
            },
        content = content,
    )
}

/** 卡片表面：按主题处理圆角、玻璃投影 / 粗黑描边 / 硬阴影 / 深色细边 */
fun Modifier.cardSurface(
    theme: AppTheme,
    shape: Shape = RoundedCornerShape(theme.cardRadius),
    bg: Color = theme.cardBg,
    borderOverride: Color? = null,
    corner: Dp = theme.cardRadius,
    hardOffset: Dp = theme.hardOffset,
): Modifier {
    var m: Modifier = this
    if (theme.cardShadow > 0.dp) {
        m = m.shadow(theme.cardShadow, shape, clip = false, ambientColor = Color(0x337860A0), spotColor = Color(0x337860A0))
    }
    if (theme.hardShadow != null) {
        val hs = theme.hardShadow
        m = m.drawBehind {
            val o = hardOffset.toPx()
            drawRoundRect(color = hs, topLeft = Offset(o, o), size = Size(size.width, size.height), cornerRadius = CornerRadius(corner.toPx()))
        }
    }
    m = m.clip(shape).background(bg, shape)
    m = if (theme.outline != null) m.border(theme.outlineW, borderOverride ?: theme.outline, shape)
    else m.border(1.dp, borderOverride ?: theme.cardBorder, shape)
    return m
}

/** 仅硬阴影层（用于按键等自带背景的控件） */
fun Modifier.hardShadowLayer(theme: AppTheme, corner: Dp = 10.dp, offset: Dp = 2.5.dp): Modifier {
    val hs = theme.hardShadow ?: return this
    return this.drawBehind {
        val o = offset.toPx()
        drawRoundRect(color = hs, topLeft = Offset(o, o), size = Size(size.width, size.height), cornerRadius = CornerRadius(corner.toPx()))
    }
}

@Composable
fun ListCard(theme: AppTheme, modifier: Modifier = Modifier, bg: Color = theme.cardBg, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().cardSurface(theme, bg = bg).padding(vertical = 4.dp),
        content = content,
    )
}

// ============================================================================
// 标题 / 胶囊 / 按钮
// ============================================================================

@Composable
fun SectionHeader(
    theme: AppTheme,
    title: String,
    modifier: Modifier = Modifier,
    sub: String? = null,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    action2: String? = null,
    onAction2: (() -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title, color = theme.ink,
            fontSize = 16.sp, fontWeight = if (theme.isSignal) FontWeight.Black else FontWeight.Bold, letterSpacing = 0.3.sp,
        )
        if (sub != null) {
            Spacer(Modifier.width(8.dp))
            if (theme.isSignal) {
                Box(Modifier.clip(RoundedCornerShape(5.dp)).background(theme.accent).padding(horizontal = 6.dp, vertical = 1.dp)) {
                    Text(sub, color = theme.accentOn, fontSize = 10.sp, fontWeight = FontWeight.Black, maxLines = 1)
                }
            } else {
                Text(sub, color = theme.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.weight(1f))
        if (action2 != null && onAction2 != null) {
            Text(
                text = action2,
                color = if (theme.isSignal || theme.isGlass) theme.accent else theme.accent2,
                fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onAction2)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        if (action != null && onAction != null) {
            Text(
                text = action,
                color = if (theme.isSignal || theme.isGlass) theme.accent else theme.accent2,
                fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
fun ThemedChip(
    theme: AppTheme,
    text: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: Int? = null,
) {
    val shape = RoundedCornerShape(50)
    val brush: Brush = when {
        active && theme.chipOnBg != null -> Brush.verticalGradient(listOf(theme.chipOnBg, theme.chipOnBg))
        active && theme.id == ThemeId.HALO -> Brush.horizontalGradient(theme.primaryGrad ?: listOf(theme.accent, theme.accent2))
        active -> Brush.verticalGradient(listOf(theme.chipOnBg ?: theme.accent, theme.chipOnBg ?: theme.accent))
        else -> Brush.verticalGradient(listOf(theme.chipBg, theme.chipBg))
    }
    val fg = if (active) theme.chipOnInk else theme.chipInk
    Row(
        modifier
            .height(34.dp)
            .clip(shape)
            .background(brush, shape)
            .then(
                if (theme.isSignal) Modifier.border(2.dp, theme.outline ?: theme.ink, shape)
                else if (!active) Modifier.border(1.dp, theme.chipBorder, shape)
                else Modifier
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text, color = fg, fontSize = 12.5.sp, fontWeight = if (active || theme.isSignal) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
        if (badge != null) {
            Text(badge.toString(), color = fg.copy(alpha = 0.65f), fontSize = 10.5.sp, maxLines = 1)
        }
    }
}

@Composable
fun ChipScroller(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

enum class BtnTone { PRIMARY, SECONDARY, DANGER, GHOST }

@Composable
fun ThemedButton(
    theme: AppTheme,
    text: String,
    modifier: Modifier = Modifier,
    tone: BtnTone = BtnTone.PRIMARY,
    icon: GlyphKind? = null,
    enabled: Boolean = true,
    height: Dp = 46.dp,
    textSize: TextUnit = 13.5.sp,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(if (theme.isSignal) 11.dp else if (theme.isGlass) 16.dp else 12.dp)
    var brush: Brush = SolidColor(Color.Transparent)
    var fg = theme.ink
    var borderColor: Color? = null
    var shadow = false
    when (tone) {
        BtnTone.PRIMARY -> {
            brush = theme.primaryGrad?.let { Brush.horizontalGradient(it) } ?: SolidColor(theme.primaryBg)
            fg = theme.primaryInk
            if (theme.isSignal) { borderColor = theme.outline; shadow = true }
        }
        BtnTone.DANGER -> {
            brush = SolidColor(theme.danger)
            fg = if (theme.isSignal) theme.accentOn else Color.White
            if (theme.isSignal) { borderColor = theme.outline; shadow = true }
        }
        BtnTone.SECONDARY -> {
            brush = when {
                theme.isSignal -> SolidColor(Color.White)
                theme.isGlass -> SolidColor(Color(0x99FFFFFF))
                theme.isInk -> SolidColor(Color(0xFF171D28))
                else -> SolidColor(Color(0xFF10141F))
            }
            fg = if (theme.isSignal) theme.ink else theme.ink
            borderColor = when {
                theme.isSignal -> theme.outline
                theme.isGlass -> Color(0xF2FFFFFF)
                else -> theme.cardBorder
            }
            if (theme.isSignal) shadow = true
        }
        BtnTone.GHOST -> {
            brush = SolidColor(Color.Transparent)
            fg = theme.inkSoft
        }
    }
    Box(
        modifier
            .height(height)
            .then(if (shadow) Modifier.hardShadowLayer(theme, if (theme.isSignal) 11.dp else 12.dp, 2.5.dp) else Modifier)
            .clip(shape)
            .background(brush, shape)
            .then(if (borderColor != null) Modifier.border(if (theme.isSignal) 2.dp else 1.dp, borderColor, shape) else Modifier)
            .clickable(enabled = enabled, interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null) Glyph(icon, if (enabled) fg else fg.copy(alpha = 0.45f), size = 15.dp, strokeWidth = 2.dp)
            Text(
                text = text, color = if (enabled) fg else fg.copy(alpha = 0.45f),
                fontSize = textSize, fontWeight = if (theme.isSignal) FontWeight.Black else FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ============================================================================
// 输入框
// ============================================================================

@Composable
fun ThemedField(
    theme: AppTheme,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    minHeight: Dp = 44.dp,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val shape = RoundedCornerShape(if (theme.isSignal) 10.dp else if (theme.isGlass) 15.dp else 12.dp)
    BasicTextField(
        value = value,
        onValueChange = onChange,
        maxLines = if (singleLine) 1 else 6,
        textStyle = TextStyle(color = theme.fieldInk, fontSize = 13.5.sp),
        cursorBrush = SolidColor(if (theme.isSignal) theme.accent else theme.accent2),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = if (singleLine) ImeAction.Done else ImeAction.Default),
        modifier = modifier,
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().heightIn(min = minHeight)
                    .clip(shape)
                    .background(theme.fieldBg, shape)
                    .border(if (theme.isSignal) 2.dp else 1.dp, if (theme.isSignal) theme.ink else theme.fieldBorder, shape)
                    .padding(horizontal = 12.dp, vertical = if (singleLine) 0.dp else 10.dp),
                contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
            ) {
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    Text(placeholder, color = theme.muted.copy(alpha = 0.75f), fontSize = 13.sp, maxLines = if (singleLine) 1 else 2, overflow = TextOverflow.Ellipsis)
                }
                inner()
            }
        },
    )
}

/** 可点击的搜索胶囊（首页用，点一下跳到「全部」并聚焦搜索） */
@Composable
fun SearchPill(theme: AppTheme, text: String, trailing: String?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier.fillMaxWidth().height(46.dp).clip(shape)
            .background(if (theme.isSignal) Color.White else theme.fieldBg, shape)
            .then(if (theme.isSignal) Modifier.hardShadowLayer(theme, 23.dp, 2.5.dp).border(2.dp, theme.ink, shape) else Modifier.border(1.dp, theme.fieldBorder, shape))
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Glyph(GlyphKind.SEARCH, theme.muted, size = 16.dp, strokeWidth = 2.dp)
        Text(text, color = theme.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (trailing != null) {
            Box(Modifier.clip(RoundedCornerShape(50)).background(if (theme.isSignal) theme.accent else theme.accent.copy(alpha = 0.14f)).padding(horizontal = 9.dp, vertical = 4.dp)) {
                Text(trailing, color = if (theme.isSignal) Color.White else theme.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

// ============================================================================
// 图标按钮 / 播放键 / 动效
// ============================================================================

@Composable
fun IconBtn(
    kind: GlyphKind,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 34.dp,
    iconSize: Dp = 18.dp,
    filled: Boolean = false,
    bg: Color? = null,
    border: Color? = null,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(bg ?: Color.Transparent, CircleShape)
            .then(if (border != null) Modifier.border(1.dp, border, CircleShape) else Modifier)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Glyph(kind, tint, size = iconSize, filled = filled, strokeWidth = 1.9.dp)
    }
}

@Composable
fun PlayButton(theme: AppTheme, playing: Boolean, size: Dp, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = if (theme.isSignal) RoundedCornerShape(12.dp) else CircleShape
    val brush: Brush = theme.primaryGrad?.let { if (theme.isHalo || theme.isGlass) Brush.linearGradient(it) else Brush.horizontalGradient(it) }
        ?: SolidColor(theme.primaryBg)
    Box(
        modifier
            .size(size)
            .then(if (theme.isSignal) Modifier.hardShadowLayer(theme, 12.dp, 3.dp) else Modifier)
            .clip(shape)
            .background(brush, shape)
            .then(if (theme.isSignal) Modifier.border(2.dp, theme.outline ?: theme.ink, shape) else Modifier)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Glyph(if (playing) GlyphKind.PAUSE else GlyphKind.PLAY, theme.primaryInk, size = size * 0.5f, filled = true)
    }
}

@Composable
fun CircleBtn(
    theme: AppTheme,
    kind: GlyphKind,
    tint: Color,
    size: Dp = 42.dp,
    bg: Color? = null,
    border: Color? = null,
    filled: Boolean = false,
    onClick: () -> Unit,
) = IconBtn(kind, tint, Modifier, size, size * 0.4f, filled, bg, border, onClick)

@Composable
fun EqMini(
    colors: List<Color>,
    modifier: Modifier = Modifier,
    barWidth: Dp = 2.5.dp,
    height: Dp = 12.dp,
    animating: Boolean = true,
) {
    val spectrumState = LocalSpectrum.current
    Canvas(modifier.size(barWidth * 3 + 4.dp, height)) {
        val bw = barWidth.toPx()
        val gap = 2.dp.toPx()
        val total = bw * 3 + gap * 2
        var x = (size.width - total) / 2f
        // 真实频谱：低 / 中 / 高 三段各取平均；无数据时退回轻量动画
        val spec = if (animating) spectrumState.value else emptyList()
        val real = spec.size >= 6
        for (i in 0..2) {
            val v = if (real) {
                val from = i * spec.size / 3
                val to = maxOf(from + 1, (i + 1) * spec.size / 3)
                var s = 0f
                for (k in from until to) s += spec[k]
                (0.20f + 0.80f * (s / (to - from)).coerceIn(0f, 1f))
            } else if (animating) {
                0.20f // 无真实频谱（静音/延迟起始期）保持低平，不再用假动画冒充
            } else {
                0.45f + 0.2f * i
            }
            val h = size.height * v
            drawRoundRect(
                color = colors[i % colors.size],
                topLeft = Offset(x, size.height - h),
                size = Size(bw, h),
                cornerRadius = CornerRadius(bw / 2f),
            )
            x += bw + gap
        }
    }
}

/** 实时波形（首页 Hero 使用）：播放时起伏、缓冲时扫动、待机时低振幅静止 */
@Composable
fun LiveWave(theme: AppTheme, active: Boolean, loading: Boolean, modifier: Modifier = Modifier, bars: Int = 40) {
    // 轻量相位：20fps 计时器替代 60fps 的 InfiniteTransition（不空转 Choreographer，也不在待机时耗电）
    val phase = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    LaunchedEffect(active, loading) {
        if (!loading) return@LaunchedEffect // phase 仅用于“加载中”明确示意，不再给普通播放兜底假动画
        val start = android.os.SystemClock.uptimeMillis()
        while (isActive) {
            phase.floatValue = ((android.os.SystemClock.uptimeMillis() - start) % 1600L) / 1600f
            delay(50)
        }
    }
    val spectrumState = LocalSpectrum.current
    // drawWithCache：渐变 Brush 只在尺寸/主题变化时创建一次，不再每帧 new
    Spacer(modifier.drawWithCache {
        val colors = theme.spectrum
        val brush = Brush.horizontalGradient(colors, startX = 0f, endX = size.width)
        val dimBrush = Brush.horizontalGradient(listOf(theme.muted.copy(alpha = 0.5f), theme.muted.copy(alpha = 0.35f)))
        val n = bars
        val gap = size.width / n
        val bw = gap * 0.52f
        onDrawBehind {
            // 播放中：使用真实 PCM 频谱（16 段插值到 n 根柱子），没有数据时用轻量占位
            val spec = spectrumState.value
            var specMax = 0f
            for (x in spec) if (x > specMax) specMax = x
            // 过渡加载期间也可能有真实频谱（沙沙/自定义过渡声）；有真实数据就显示真实频谱
            val useReal = (active || loading) && spec.size >= 2 && specMax > 0.012f
            for (i in 0 until n) {
                val base = 0.25f + 0.55f * abs(sin(i * 0.62f + 0.5f)) * (0.6f + 0.4f * abs(sin(i * 0.21f)))
                val v = when {
                    useReal -> {
                        val pos = i.toFloat() / (n - 1).coerceAtLeast(1) * (spec.size - 1)
                        val lo = pos.toInt()
                        val hi = (lo + 1).coerceAtMost(spec.size - 1)
                        val fr = pos - lo
                        val mixed = spec[lo] + (spec[hi] - spec[lo]) * fr
                        val prev = if (lo > 0) spec[lo - 1] else mixed
                        val nb = (prev + mixed * 2f + spec[hi]) / 4f
                        (0.10f + 0.90f * nb).coerceIn(0.08f, 1f)
                    }
                    active -> 0.07f // 真实静音/延迟起始期：低平不再摆动（与实际无声一致）
                    loading -> (0.18f + 0.5f * abs(sin(phase.floatValue * 6.2832f * 2f - i * 0.35f))).coerceIn(0.08f, 0.8f)
                    else -> base * 0.55f
                }
                val h = (size.height * v).coerceAtLeast(bw)
                val x = i * gap + (gap - bw) / 2f
                drawRoundRect(
                    brush = if (active || loading) brush else dimBrush,
                    topLeft = Offset(x, (size.height - h) / 2f),
                    size = Size(bw, h),
                    cornerRadius = CornerRadius(bw / 2f),
                    alpha = if (active || loading) 1f else 0.7f,
                )
            }
        }
    })
}

/** 音量条（触控/拖动） */
@Composable
fun VolumeBar(theme: AppTheme, volume: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, label: String = "VOLUME") {
    val cb by rememberUpdatedState(onChange)
    val trackColor = if (theme.isSignal) theme.ink else theme.muted.copy(alpha = 0.4f)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = if (theme.isSignal) theme.ink else theme.muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
        Spacer(Modifier.width(10.dp))
        Canvas(
            Modifier.weight(1f).height(30.dp)
                .pointerInput(Unit) {
                    detectTapGestures { off -> cb((off.x / size.width).coerceIn(0f, 1f)) }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        cb((change.position.x / size.width).coerceIn(0f, 1f))
                    }
                },
        ) {
            val cy = size.height / 2f
            val v = volume.coerceIn(0f, 1f)
            drawRoundRect(color = trackColor.copy(alpha = 0.35f), topLeft = Offset(0f, cy - 1.5.dp.toPx()), size = Size(size.width, 3.dp.toPx()), cornerRadius = CornerRadius(2.dp.toPx()))
            drawRoundRect(brush = Brush.horizontalGradient(theme.spectrum, endX = size.width), topLeft = Offset(0f, cy - 1.5.dp.toPx()), size = Size(size.width * v, 3.dp.toPx()), cornerRadius = CornerRadius(2.dp.toPx()))
            val tx = size.width * v
            drawCircle(color = Color.White, radius = 6.5.dp.toPx(), center = Offset(tx, cy))
            if (theme.isHalo || theme.isGlass) drawCircle(color = theme.accent.copy(alpha = 0.35f), radius = 10.dp.toPx(), center = Offset(tx, cy))
            else drawCircle(color = theme.accent.copy(alpha = 0.45f), radius = 3.2.dp.toPx(), center = Offset(tx, cy))
        }
        Spacer(Modifier.width(10.dp))
        Text(((volume.coerceIn(0f, 1f) * 10f).toInt()).toString(), color = theme.inkSoft, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(18.dp))
    }
}

// ============================================================================
// 电台行
// ============================================================================

fun tileBrush(theme: AppTheme, seed: Int): Brush {
    val grads = theme.tileGrads
    val g = grads[((seed % grads.size) + grads.size) % grads.size]
    return Brush.linearGradient(g, start = Offset(0f, 0f), end = Offset(140f, 140f))
}

/**
 * 全局“今天/当前分钟”时钟（Compose State，30 秒刷新一次）：
 * 列表里的节目时段判断读取它，页面停留跨节目边界/跨午夜时会自动重组更新显示（不需要整页数据刷新）。
 */
object ProgramClock {
    var nowMin by mutableIntStateOf(
        java.util.Calendar.getInstance().let { it.get(java.util.Calendar.HOUR_OF_DAY) * 60 + it.get(java.util.Calendar.MINUTE) }
    )
        private set
    var today by mutableStateOf(java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()))
        private set
    var yesterday by mutableStateOf(dateMinus(1))
        private set
    /** 0=工作日（周一~周五）/1=周六/2=周日；用于选对应类型的节目表缓存 */
    var dayType by mutableIntStateOf(ProgramCache.dayTypeOf(today))
        private set
    var yestDayType by mutableIntStateOf(ProgramCache.dayTypeOf(yesterday))
        private set

    private fun dateMinus(days: Int): String = runCatching {
        val cal = java.util.Calendar.getInstance()
        cal.add(java.util.Calendar.DAY_OF_YEAR, -days)
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(cal.time)
    }.getOrDefault("")

    fun refresh() {
        val cal = java.util.Calendar.getInstance()
        nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        val t = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        if (t != today) {
            today = t
            dayType = ProgramCache.dayTypeOf(t)
            yesterday = dateMinus(1)
            yestDayType = ProgramCache.dayTypeOf(yesterday)
        }
    }

    /** 在界面根部调用一次即可（手机/车机共用） */
    @Composable
    fun Ticker() {
        LaunchedEffect(Unit) {
            while (true) {
                refresh()
                delay(30_000)
            }
        }
    }
}

/**
 * 节目行文本：仅云听有节目表的源参与「节目表缓存」；喜马拉雅 xm- 只有“正在播放”时显示实时节目（不走节目表缓存）；
 * 当前播放台走实时 nowProgram（节目名 · 起止时间；暂停按 pausedPrefix 加前缀）；
 * 未播放台 / 当前台实时为空时读本台当天（按日子类型）节目表缓存，按当前分钟取节目并带上起止时间；
 * 跨日/跨日子类型以 ProgramClock.dayType 选表，过期/无节目返回空串。
 */
fun programLineOf(state: UiState, st: Station, pausedPrefix: Boolean = false): String {
    val id = st.id
    val isXm = id.startsWith("xm-") || st.src == "ximalaya"
    val cur = state.current?.id == id
    if (cur) {
        if (state.playback == Playback.IDLE || state.playback == Playback.ERROR) return ""
        if (state.nowProgram.isNotBlank()) {
            val t = if (state.nowProgramTime.isNotBlank()) " · ${state.nowProgramTime}" else ""
            val prefix = if (pausedPrefix && state.playback == Playback.PAUSED) "已暂停 · " else ""
            return prefix + state.nowProgram + t
        }
        // 喜马拉雅没有全天节目表：当前台实时为空时没有缓存可回退
        if (isXm) return ""
    }
    // 非播放的喜马拉雅台不显示（也不参与节目表缓存）
    if (isXm) return ""
    // 节目表缓存：key = 电台 id | 日子类型（0 工作日 / 1 周六 / 2 周日）
    val dt = ProgramClock.dayType
    val pre = if (cur && pausedPrefix && state.playback == Playback.PAUSED) "已暂停 · " else ""
    fun fmt(slot: com.chunlei.radio.data.ProgSlot): String {
        val time = if (slot.startText.isNotBlank() || slot.endText.isNotBlank()) " · ${slot.startText}–${slot.endText}" else ""
        return pre + slot.name + time
    }
    // 今天（按日期缓存，昨天表保留供跨午夜回退）的有效表：仅当天表才展示
    val sched = state.schedules[id + "|" + ProgramClock.today]
    if (sched != null && sched.dayType == dt && ProgramCache.isFresh(sched, ProgramClock.today, dt)) {
        val slot = ProgramCache.slotAt(sched, ProgramClock.nowMin)
        if (slot != null) return fmt(slot)
    }
    // 跨午夜回退：昨天有效表里 end>1440 且现在仍覆盖的节目（如 23:00–01:00 的 00:00–01:00 段）
    val ys = state.schedules[id + "|" + ProgramClock.yesterday]
    if (ys != null && ys.dayType == ProgramClock.yestDayType &&
        ProgramCache.isFresh(ys, ProgramClock.yesterday, ProgramClock.yestDayType)
    ) {
        val eff = ProgramClock.nowMin + 1440
        val slot = ys.slots.firstOrNull { it.endMin > 1440 && eff >= it.startMin && eff < it.endMin }
        if (slot != null) return fmt(slot)
    }
    return ""
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.stationRowTap(tap: () -> Unit, longTap: (() -> Unit)?): Modifier =
    if (longTap != null) this.combinedClickable(onClick = tap, onLongClick = longTap) else this.clickable(onClick = tap)

@Composable
fun StationRowThemed(
    theme: AppTheme,
    st: Station,
    index: Int,
    playing: Boolean,
    fav: Boolean,
    meta: String,
    onClick: () -> Unit,
    onFav: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    tags: List<Pair<String, Color>> = emptyList(),
    /** 当前播放台正在播出的节目（节目名 · 时间），空串不显示 */
    program: String = "",
    /** 批量多选模式：整行点击=切换选中，隐藏行内收藏/更多按钮，左侧显示圆形选择框 */
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
    /** 非选择模式下长按进入批量多选（传 null 则不启用） */
    onLongPress: (() -> Unit)? = null,
) {
    val freq = StationFmt.tagOf(st).takeIf { it.isNotEmpty() }
    val tap: () -> Unit = if (selectionMode) ({ onToggleSelect?.invoke() }) else onClick
    val longTap: (() -> Unit)? = if (selectionMode) null else onLongPress
    when (theme.id) {
        ThemeId.INK -> {
            Row(
                modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(
                        if (selected) theme.accent.copy(alpha = 0.16f)
                        else if (playing) theme.rowPlayingBg ?: Color.Transparent
                        else Color.Transparent
                    )
                    .stationRowTap(tap, longTap).padding(start = 10.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) {
                    if (selectionMode) {
                        SelectionCheck(theme, selected, onDark = playing && theme.isInk)
                    } else {
                        val logo = rememberStationLogo(st.name, st.id)
                        when {
                            logo != null -> Image(logo.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(24.dp).clip(RoundedCornerShape(7.dp)))
                            playing -> EqMini(listOf(theme.accent, theme.accent2), height = 13.dp)
                            else -> Text(((index + 1).toString()).padStart(2, '0'), color = Color(0xFF5E6878), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            st.name, color = if (playing) theme.rowPlayingInk ?: theme.accent2 else theme.ink,
                            fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (freq != null) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                freq, color = theme.inkSoft, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                                modifier = Modifier.clip(RoundedCornerShape(5.dp)).border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                    Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(meta, color = theme.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        tags.forEach { (t, c) -> MiniTag(t, c) }
                    }
                    if (program.isNotBlank()) {
                        Text(
                            "♪ $program", color = if (playing) theme.accent2 else theme.muted,
                            fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                    }
                }
                if (!selectionMode) {
                    IconBtn(GlyphKind.HEART, if (fav) theme.accent else Color(0xFF5E6878), size = 32.dp, iconSize = 17.dp, filled = fav, onClick = onFav)
                    IconBtn(GlyphKind.MORE, Color(0xFF5E6878), size = 30.dp, iconSize = 18.dp, onClick = onMore)
                }
            }
        }
        ThemeId.GLASS -> {
            Row(
                modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                    .then(
                        when {
                            selected -> Modifier.background(theme.accent.copy(alpha = 0.16f))
                            playing -> Modifier.background(Color(0x66FFFFFF))
                            else -> Modifier
                        }
                    )
                    .stationRowTap(tap, longTap).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selectionMode) {
                    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { SelectionCheck(theme, selected) }
                } else {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(15.dp)).background(tileBrush(theme, abs(st.id.hashCode()))), contentAlignment = Alignment.Center) {
                        val logo = rememberStationLogo(st.name, st.id)
                        if (logo != null) {
                            Image(logo.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(44.dp))
                        } else {
                            Text(st.name.take(1), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Black)
                        }
                    }
                }
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(st.name, color = theme.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (playing) { Spacer(Modifier.width(6.dp)); EqMini(listOf(theme.accent2, theme.accent), height = 11.dp) }
                        tags.forEach { (t, c) -> Spacer(Modifier.width(4.dp)); MiniTag(t, c) }
                    }
                    Text(meta, color = theme.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                    if (program.isNotBlank()) {
                        Text(
                            "♪ $program", color = theme.accent,
                            fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                    }
                }
                if (freq != null) {
                    Text(
                        freq, color = theme.inkSoft, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xB3FFFFFF)).border(1.dp, Color(0xF2FFFFFF), RoundedCornerShape(8.dp)).padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
                if (!selectionMode) {
                    IconBtn(GlyphKind.HEART, if (fav) theme.accent2 else Color(0xFFC9C2DA), size = 32.dp, iconSize = 16.dp, filled = fav, onClick = onFav)
                    IconBtn(GlyphKind.MORE, theme.muted, size = 30.dp, iconSize = 18.dp, onClick = onMore)
                }
            }
        }
        ThemeId.SIGNAL -> {
            val rowShape = RoundedCornerShape(12.dp)
            Row(
                modifier.fillMaxWidth()
                    .cardSurface(
                        theme, shape = rowShape,
                        bg = if (playing) theme.ink else if (selected) Color(0xFFE7EBFF) else Color.White,
                        corner = 12.dp, hardOffset = 3.dp,
                    )
                    // 正在播放的选中行保持深色底，用主题色描边 + 左侧选择框共同表示选中
                    .then(if (selected && playing) Modifier.border(2.dp, theme.accent, rowShape) else Modifier)
                    .stationRowTap(tap, longTap).padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selectionMode) {
                    Box(Modifier.width(28.dp), contentAlignment = Alignment.CenterStart) { SelectionCheck(theme, selected, onDark = playing) }
                } else {
                    val rowLogo = rememberStationLogo(st.name, st.id)
                    if (rowLogo != null) {
                        Image(rowLogo.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)))
                        Spacer(Modifier.width(4.dp))
                    } else {
                        Text(
                            ((index + 1).toString()).padStart(2, '0'), color = if (playing) theme.highlight else Color(0xFF8C8574),
                            fontSize = 11.sp, fontWeight = FontWeight.Black, modifier = Modifier.width(24.dp),
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(st.name, color = if (playing) Color.White else theme.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (playing) { Spacer(Modifier.width(6.dp)); EqMini(listOf(theme.highlight, theme.accent2), height = 11.dp) }
                        tags.forEach { (t, c) -> Spacer(Modifier.width(4.dp)); MiniTag(t, c, onDark = playing) }
                    }
                    Text(meta, color = if (playing) Color(0xFFC9C3B2) else theme.muted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                    if (program.isNotBlank()) {
                        Text(
                            "♪ $program", color = if (playing) theme.highlight else theme.accent,
                            fontSize = 10.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                    }
                }
                if (freq != null) {
                    Text(
                        freq, color = if (playing) theme.ink else theme.ink, fontSize = 11.sp, fontWeight = FontWeight.Black, maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (playing) theme.highlight else theme.bgBase, RoundedCornerShape(6.dp))
                            .border(2.dp, if (playing) theme.highlight else theme.ink, RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (!selectionMode) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier.size(30.dp).clip(RoundedCornerShape(8.dp))
                            .background(if (fav) theme.accent2 else Color.White, RoundedCornerShape(8.dp))
                            .border(2.dp, theme.ink, RoundedCornerShape(8.dp))
                            .clickable(onClick = onFav),
                        contentAlignment = Alignment.Center,
                    ) { Glyph(GlyphKind.HEART, if (fav) Color.White else theme.ink, size = 15.dp, filled = fav) }
                    Spacer(Modifier.width(4.dp))
                    IconBtn(GlyphKind.MORE, if (playing) Color(0xFFC9C3B2) else theme.ink, size = 28.dp, iconSize = 18.dp, onClick = onMore)
                }
            }
        }
        else -> { // HALO
            val activeGrad = Brush.horizontalGradient(listOf(Color(0x334C8DFF), Color(0x14B36BFF), Color.Transparent))
            Row(
                modifier.fillMaxWidth()
                    .background(
                        when {
                            selected -> Brush.horizontalGradient(listOf(theme.accent.copy(alpha = 0.18f), Color.Transparent))
                            playing -> activeGrad
                            else -> Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                        }
                    )
                    .stationRowTap(tap, longTap).padding(horizontal = 13.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selectionMode) {
                    Box(Modifier.width(26.dp), contentAlignment = Alignment.CenterStart) { SelectionCheck(theme, selected, onDark = playing) }
                } else {
                    Box(
                        Modifier.width(4.dp).height(30.dp).clip(RoundedCornerShape(3.dp))
                            .background(Brush.verticalGradient(listOf(theme.spectrum[abs(st.id.hashCode()) % theme.spectrum.size], theme.spectrum[(abs(st.id.hashCode()) + 1) % theme.spectrum.size]))),
                    )
                }
                Column(Modifier.weight(1f).padding(start = 11.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(st.name, color = theme.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (playing) { Spacer(Modifier.width(6.dp)); EqMini(listOf(theme.highlight, theme.accent), height = 11.dp) }
                        tags.forEach { (t, c) -> Spacer(Modifier.width(4.dp)); MiniTag(t, c) }
                    }
                    Text(meta, color = theme.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                    if (program.isNotBlank()) {
                        Text(
                            "♪ $program", color = theme.accent,
                            fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                    }
                }
                if (freq != null) {
                    Text(freq, color = theme.inkSoft, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(end = 2.dp))
                }
                if (!selectionMode) {
                    IconBtn(GlyphKind.HEART, if (fav) theme.accent2 else Color(0xFF5B6379), size = 30.dp, iconSize = 16.dp, filled = fav, onClick = onFav)
                    IconBtn(GlyphKind.MORE, Color(0xFF5B6379), size = 28.dp, iconSize = 17.dp, onClick = onMore)
                }
            }
        }
    }
}

@Composable
fun MiniTag(text: String, color: Color, onDark: Boolean = false) {
    Box(
        Modifier.clip(RoundedCornerShape(4.dp)).border(1.dp, color.copy(alpha = 0.7f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 0.dp),
    ) {
        Text(text, color = if (onDark) color else color, fontSize = 9.sp, lineHeight = 12.sp, maxLines = 1, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun EmptyHintCard(
    theme: AppTheme,
    title: String,
    desc: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().cardSurface(theme).padding(horizontal = 18.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, color = theme.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp)
        Spacer(Modifier.height(6.dp))
        Text(desc, color = theme.muted, fontSize = 12.5.sp, lineHeight = 19.sp)
        if (action != null) {
            Spacer(Modifier.height(12.dp))
            action()
        }
    }
}

@Composable
fun NoticeBar(
    theme: AppTheme,
    text: String,
    modifier: Modifier = Modifier,
    warn: Boolean = false,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val base = if (warn) theme.danger else theme.warn
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(if (theme.isSignal) 10.dp else 14.dp))
            .background(if (theme.isSignal) Color.White else base.copy(alpha = if (theme.dark) 0.14f else 0.16f))
            .then(if (theme.isSignal) Modifier.border(2.dp, theme.ink, RoundedCornerShape(10.dp)) else Modifier.border(1.dp, base.copy(alpha = 0.45f), RoundedCornerShape(14.dp)))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = if (theme.isSignal) theme.ink else theme.ink.copy(alpha = 0.92f), fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f))
        if (actionText != null && onAction != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                actionText, color = if (theme.isSignal) theme.accent else if (warn) theme.danger else theme.accent2,
                fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAction).padding(horizontal = 4.dp, vertical = 3.dp),
            )
        }
    }
}

/** 取主题强调色的便捷函数（用于标签等） */
fun accentOf(theme: AppTheme): Color = if (theme.isSignal) theme.accent else theme.accent2

@Suppress("unused")
private fun unusedLerp(a: Color, b: Color, t: Float): Color = lerp(a, b, t)

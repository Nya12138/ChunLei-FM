package com.chunlei.radio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.theme.ThemeId
import com.chunlei.radio.vm.UiState

/** 是否开启了任一音效（Hero / 车机「音效」入口高亮状态用） */
fun anyFxEnabled(state: UiState): Boolean =
    state.eqEnabled || state.bassEnabled || state.surroundEnabled || state.reverbEnabled || state.loudnessEnabled

/**
 * 首页播放页 / 车机首页统一的「音效」入口按钮（替代原先通用的筛选 chip，视觉更贴合音乐 App 播放页的功能键）：
 *  - 胶囊按钮：图标（三根均衡柱）+「音效」+ 开启时右侧小圆点；未开启为低对比半透明/玻璃底，开启时用主题 accent 渐变底 + 描边
 *  - 四套主题各自处理底面/描边/文字色，SIGNAL 保留硬阴影
 */
@Composable
fun FxEntryButton(
    theme: AppTheme,
    state: UiState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    compactSize: Dp = 34.dp,
) {
    val active = anyFxEnabled(state)
    val bg: Brush = when (theme.id) {
        ThemeId.GLASS -> if (active) {
            Brush.horizontalGradient(listOf(theme.accent.copy(alpha = 0.22f), theme.accent2.copy(alpha = 0.22f)))
        } else {
            Brush.horizontalGradient(listOf(Color(0xCCFFFFFF), Color(0x99FFFFFF)))
        }
        ThemeId.SIGNAL -> Brush.verticalGradient(listOf(Color.White, Color.White))
        ThemeId.HALO -> if (active) {
            Brush.horizontalGradient(listOf(theme.accent.copy(alpha = 0.26f), theme.accent2.copy(alpha = 0.22f)))
        } else {
            Brush.horizontalGradient(listOf(Color(0x14FFFFFF), Color(0x0AFFFFFF)))
        }
        else -> if (active) {
            Brush.horizontalGradient(listOf(theme.accent.copy(alpha = 0.22f), theme.accent2.copy(alpha = 0.16f)))
        } else {
            Brush.horizontalGradient(listOf(Color(0x16FFFFFF), Color(0x0AFFFFFF)))
        }
    }
    val borderColor = when (theme.id) {
        ThemeId.SIGNAL -> theme.ink
        ThemeId.GLASS -> if (active) theme.accent.copy(alpha = 0.65f) else Color(0xF2FFFFFF)
        else -> if (active) theme.accent.copy(alpha = 0.65f) else theme.chipBorder
    }
    val fg = when {
        theme.isGlass -> if (active) theme.accent else theme.inkSoft
        theme.isSignal -> theme.ink
        active -> theme.accent
        else -> theme.inkSoft
    }
    if (compact) {
        // 紧凑圆形图标按钮（与播放控制行的收藏/更多同排，不挤占节目条与音量行）
        val circle = androidx.compose.foundation.shape.CircleShape
        Box(
            modifier
                .size(compactSize)
                .then(if (theme.isSignal) Modifier.hardShadowLayer(theme, 50.dp, 2.dp) else Modifier)
                .clip(circle)
                .background(bg)
                .border(if (theme.isSignal) 2.dp else 1.dp, borderColor, circle)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            FxEqGlyph(if (theme.isGlass && active) theme.accent else fg, if (theme.isGlass && active) theme.accent else fg, compactSize * 0.44f)
            if (active) {
                Box(
                    Modifier.align(Alignment.TopEnd)
                        .padding(top = compactSize * 0.14f, end = compactSize * 0.14f)
                        .size(compactSize * 0.15f).clip(CircleShape)
                        .background(if (theme.isSignal) theme.accent else fg),
                )
            }
        }
        return
    }
    val shape = RoundedCornerShape(50)
    Row(
        modifier
            .height(34.dp)
            .then(if (theme.isSignal) Modifier.hardShadowLayer(theme, 50.dp, 2.dp) else Modifier)
            .clip(shape)
            .background(bg)
            .border(if (theme.isSignal) 2.dp else 1.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(start = 11.dp, end = if (active) 9.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FxEqGlyph(fg, if (theme.isGlass && active) theme.accent else fg, 14.dp)
        Text(
            "音效",
            color = fg,
            fontSize = 12.sp,
            fontWeight = if (theme.isSignal) FontWeight.Black else FontWeight.Bold,
            letterSpacing = 0.4.sp,
            maxLines = 1,
        )
        if (active) {
            Box(Modifier.size(5.dp).clip(CircleShape).background(if (theme.isSignal) theme.accent else fg))
        }
    }
}

/** 三根均衡柱图标（中间高两侧低，圆角柱） */
@Composable
private fun FxEqGlyph(tint: Color, accentTint: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val barW = w * 0.20f
        val radius = CornerRadius(barW * 0.48f, barW * 0.48f)
        val gap = (w - barW * 3) / 2f
        val heights = floatArrayOf(0.52f, 0.96f, 0.68f)
        for (i in 0 until 3) {
            val bh = h * heights[i]
            val x = i * (barW + gap)
            drawRoundRect(
                color = if (i == 1) accentTint else tint,
                topLeft = Offset(x, (h - bh) * 0.5f),
                size = Size(barW, bh),
                cornerRadius = radius,
            )
        }
    }
}

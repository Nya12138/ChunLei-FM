package com.chunlei.radio.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.data.RecordingMeta
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.UiState

/** 录制红：深色主题用亮红、浅色主题（白/米色底）用加深深红，保证小字对比度达标 */
private val RecRedDark = Color(0xFFE5484D)
private val RecRedLight = Color(0xFFC62828)

/** 当前主题的录制指示色 */
internal fun recAccent(theme: AppTheme): Color = if (theme.dark) RecRedDark else RecRedLight

/** 录制中指示灯的呼吸闪烁系数（0..1） */
@Composable
internal fun rememberRecPulse(): Float {
    val t = rememberInfiniteTransition(label = "recPulse")
    val a by t.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(650, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "recPulseAlpha",
    )
    return a
}

/**
 * 播放页底部操作行（音量按钮左侧）的「录制」圆形按钮：
 *  - 未录制：与音量按钮同款的低对比圆形底 + 录制图标（圆环+圆点），点击立即开始录制当前电台；
 *  - 录制中：录制红底/描边 + 呼吸脉冲，图标变为停止方块，点击结束并保存。
 */
@Composable
fun RecEntryButton(
    theme: AppTheme,
    state: UiState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 34.dp,
) {
    val active = state.recActive
    val accent = recAccent(theme)
    val pulse = if (active) rememberRecPulse() else 0f
    val bg: Color = if (active) accent.copy(alpha = 0.16f + 0.12f * pulse) else theme.chipBg
    val border: Color = if (active) accent.copy(alpha = 0.50f + 0.40f * pulse) else theme.chipBorder
    val tint: Color = if (active) accent else theme.inkSoft
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(bg)
            .border(if (theme.isSignal) 2.dp else 1.dp, border, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Glyph(
            if (active) GlyphKind.STOP else GlyphKind.REC,
            tint,
            size = size * 0.52f,
            filled = active,
            strokeWidth = if (active) 1.8.dp else 1.6.dp,
        )
    }
}

/** 录制中状态胶囊：「● 录制中 mm:ss ›」，点击打开录音页；外层多留一点透明热区，视觉尺寸不变 */
@Composable
fun RecPill(theme: AppTheme, elapsedMs: Long, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val accent = recAccent(theme)
    val pulse = rememberRecPulse()
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .clip(shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .clip(shape)
                .background(accent.copy(alpha = 0.14f))
                .border(if (theme.isSignal) 2.dp else 1.dp, accent.copy(alpha = 0.45f), shape)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(6.5.dp).clip(CircleShape).background(accent.copy(alpha = 0.40f + 0.60f * pulse)))
            Spacer(Modifier.width(5.dp))
            Text("录制中", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Spacer(Modifier.width(5.dp))
            Text(
                RecordingMeta.formatDuration(elapsedMs),
                color = theme.ink, fontSize = 11.sp, fontWeight = FontWeight.Black, maxLines = 1,
            )
            Spacer(Modifier.width(3.dp))
            Text("›", color = accent, fontSize = 12.sp, fontWeight = FontWeight.Black, maxLines = 1)
        }
    }
}

package com.chunlei.radio.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.player.AudioEq
import com.chunlei.radio.player.AudioFx
import com.chunlei.radio.player.AudioLoudness
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.RadioViewModel
import com.chunlei.radio.vm.UiState
import kotlin.math.roundToInt

/**
 * 「音效」弹层（参考 QQ 音乐 / 网易云音乐音效页：顶部横向分类 + 单页分区卡片 + 开关/选项卡/滑杆）：
 *  - 均衡器（软件 10 段图形 EQ，31Hz~16kHz ±12dB）/ 低音增强 BassBoost（三档）/ 虚拟环绕声（宽声场/环绕增强）/
 *    混响（房间/大厅/现场）/ 响度均衡（柔和/标准/强力）
 *  - 各效果相互独立可同时叠加；全部在软件 PCM 链处理，限幅器始终最后，实时生效并自动保存
 */
@Composable
fun EqSheet(theme: AppTheme, state: UiState, vm: RadioViewModel, onDismiss: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    val tabs = listOf("均衡", "低音", "环绕", "混响", "响度")
    val summary = buildList {
        if (state.eqEnabled) add("EQ ${AudioEq.presetLabel(state.eqPreset)}")
        if (state.bassEnabled) add("低音 ${AudioFx.BASS_LABELS.getOrElse(state.bassLevel) { "" }}")
        if (state.surroundEnabled) add("环绕 ${AudioFx.SURROUND_LABELS.getOrElse(state.surroundLevel) { "" }}")
        if (state.reverbEnabled) add("混响 ${AudioFx.REVERB_LABELS.getOrElse(state.reverbPreset) { "" }}")
        if (state.loudnessEnabled) add("响度 ${AudioLoudness.levelLabel(state.loudnessLevel)}")
    }.joinToString(" + ").ifEmpty { "全部关闭" }

    SheetFrame(theme, "音效", onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max = 500.dp).verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("当前音效：$summary", color = theme.sheetMuted, fontSize = 11.5.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f))
                if (state.eqEnabled || state.bassEnabled || state.surroundEnabled || state.reverbEnabled || state.loudnessEnabled) {
                    Text(
                        "全部关闭",
                        color = theme.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable {
                            vm.setEqEnabled(false)
                            vm.setBassEnabled(false)
                            vm.setSurroundEnabled(false)
                            vm.setReverbEnabled(false)
                            vm.setLoudnessEnabled(false)
                        }.padding(start = 10.dp, top = 2.dp, bottom = 2.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEachIndexed { i, name ->
                    ThemedChip(theme, name, tab == i, { tab = i })
                }
            }
            Spacer(Modifier.height(10.dp))

            when (tab) {
                0 -> EqPanel(theme, state, vm)
                1 -> BassPanel(theme, state, vm)
                2 -> SurroundPanel(theme, state, vm)
                3 -> ReverbPanel(theme, state, vm)
                else -> LoudnessPanel(theme, state, vm)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "处理顺序：10 段 EQ → 低音增强 → 虚拟环绕 → 混响 → 响度均衡 → 软限幅（限幅始终在最后，避免叠加后削波）；全部为软件处理，不依赖机型系统音效。",
                color = theme.sheetMuted, fontSize = 10.5.sp, lineHeight = 15.sp,
            )
        }
    }
}

// ============================================================ 各音效面板

@Composable
private fun EqPanel(theme: AppTheme, state: UiState, vm: RadioViewModel) {
    FxCard(theme) {
        FxHeader(
            theme, "均衡器 · 10 段",
            "软件图形均衡 · 31Hz–16kHz · ±12dB",
            if (state.eqEnabled) AudioEq.presetLabel(state.eqPreset) else null,
            state.eqEnabled,
            { vm.setEqEnabled(!state.eqEnabled) },
        )
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AudioEq.PRESET_NAMES.forEachIndexed { i, name ->
                ThemedChip(theme, name, state.eqEnabled && state.eqPreset == i, { vm.setEqPreset(i) })
            }
        }
        Spacer(Modifier.height(4.dp))
        AudioEq.REF_LABELS.forEachIndexed { i, label ->
            val db = state.eqBands.getOrElse(i) { 0 }
            Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = theme.sheetMuted, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(44.dp))
                Slider(
                    value = db.toFloat(),
                    onValueChange = { v -> vm.setEqBand(i, v.roundToInt()) },
                    valueRange = -12f..12f,
                    steps = 23,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = theme.accent,
                        activeTrackColor = theme.accent,
                        inactiveTrackColor = theme.sheetMuted.copy(alpha = 0.3f),
                        activeTickColor = Color.Transparent,
                        inactiveTickColor = Color.Transparent,
                    ),
                )
                Text(
                    (if (db > 0) "+" else "") + "$db dB",
                    color = theme.sheetInk, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.width(52.dp),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        FxNote(theme, "软件 biquad 峰值滤波，对耳机 / 外放 / 蓝牙均生效；旧 5 段设置会自动迁移到 10 段。")
    }
}

@Composable
private fun BassPanel(theme: AppTheme, state: UiState, vm: RadioViewModel) {
    FxCard(theme) {
        FxHeader(
            theme, "低音增强 · BassBoost",
            "低架滤波 ~90Hz，增强低频量感与下潜",
            if (state.bassEnabled) AudioFx.BASS_LABELS.getOrElse(state.bassLevel) { "" } else null,
            state.bassEnabled,
            { vm.setBassEnabled(!state.bassEnabled) },
        )
        Spacer(Modifier.height(10.dp))
        FxOptionCards(theme, AudioFx.BASS_LABELS, AudioFx.BASS_TAGS, state.bassLevel, state.bassEnabled) { vm.setBassLevel(it) }
        Spacer(Modifier.height(8.dp))
        FxNote(theme, "档位越高低频增益越大（+3 / +6 / +9 dB）；与均衡器低频段叠加时建议适度，避免浑浊或轰头。")
    }
}

@Composable
private fun SurroundPanel(theme: AppTheme, state: UiState, vm: RadioViewModel) {
    FxCard(theme) {
        FxHeader(
            theme, "虚拟环绕声",
            "M/S 声场展宽 + 短延时反相串音（Haas）",
            if (state.surroundEnabled) AudioFx.SURROUND_LABELS.getOrElse(state.surroundLevel) { "" } else null,
            state.surroundEnabled,
            { vm.setSurroundEnabled(!state.surroundEnabled) },
        )
        Spacer(Modifier.height(10.dp))
        FxOptionCards(theme, AudioFx.SURROUND_LABELS, AudioFx.SURROUND_TAGS, state.surroundLevel, state.surroundEnabled) { vm.setSurroundLevel(it) }
        Spacer(Modifier.height(8.dp))
        FxNote(theme, "宽声场为纯 M/S 展宽（单声道兼容好）；环绕增强叠加约 9ms 反相串音，空间感更强，仅双声道输入生效。")
    }
}

@Composable
private fun ReverbPanel(theme: AppTheme, state: UiState, vm: RadioViewModel) {
    FxCard(theme) {
        FxHeader(
            theme, "混响",
            "Schroeder 混响（4 梳状 + 2 全通，带高频阻尼）",
            if (state.reverbEnabled) AudioFx.REVERB_LABELS.getOrElse(state.reverbPreset) { "" } else null,
            state.reverbEnabled,
            { vm.setReverbEnabled(!state.reverbEnabled) },
        )
        Spacer(Modifier.height(10.dp))
        FxOptionCards(theme, AudioFx.REVERB_LABELS, AudioFx.REVERB_TAGS, state.reverbPreset, state.reverbEnabled) { vm.setReverbPreset(it) }
        Spacer(Modifier.height(8.dp))
        FxNote(theme, "湿声比例与反馈、空间尺寸随档位增大（房间 → 大厅 → 现场）；新闻/人声节目建议房间或关闭。")
    }
}

@Composable
private fun LoudnessPanel(theme: AppTheme, state: UiState, vm: RadioViewModel) {
    FxCard(theme) {
        FxHeader(
            theme, "响度均衡",
            "自动拉平不同电台 / 节目的音量差异",
            if (state.loudnessEnabled) "已开启" else null,
            state.loudnessEnabled,
            { vm.setLoudnessEnabled(!state.loudnessEnabled) },
        )
        Spacer(Modifier.height(10.dp))
        FxOptionCards(
            theme,
            AudioLoudness.LEVEL_LABELS,
            listOf("保留动态", "推荐", "拉平明显"),
            state.loudnessLevel,
            state.loudnessEnabled,
        ) { vm.setLoudnessLevel(it) }
        Spacer(Modifier.height(8.dp))
        FxNote(theme, "软件 RMS AGC + 静音门 + 软限幅；档位越高，安静台被拉得越接近，动态更紧。")
    }
}

// ============================================================ 通用小组件

@Composable
private fun FxCard(theme: AppTheme, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(theme.sheetInk.copy(alpha = 0.045f))
            .border(1.dp, theme.sheetInk.copy(alpha = 0.08f), shape).padding(12.dp),
        content = content,
    )
}

@Composable
private fun FxHeader(
    theme: AppTheme,
    title: String,
    subtitle: String,
    badge: String?,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, color = theme.sheetInk, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                if (badge != null) {
                    Text(
                        badge,
                        color = theme.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(theme.accent.copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Text(subtitle, color = theme.sheetMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
        }
        FxSwitch(theme, enabled, onToggle)
    }
}

@Composable
private fun FxOptionCards(
    theme: AppTheme,
    labels: List<String>,
    tags: List<String>,
    selectedIndex: Int,
    enabled: Boolean,
    onPick: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, name ->
            val selected = enabled && selectedIndex == i
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                    .background(if (selected) theme.accent.copy(alpha = 0.16f) else theme.sheetInk.copy(alpha = 0.05f))
                    .border(1.dp, if (selected) theme.accent else theme.sheetInk.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                    .clickable { onPick(i) }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(name, color = if (selected) theme.accent else theme.sheetInk, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(tags.getOrElse(i) { "" }, color = theme.sheetMuted, fontSize = 9.5.sp, modifier = Modifier.padding(top = 2.dp), maxLines = 1)
            }
        }
    }
}

@Composable
private fun FxNote(theme: AppTheme, text: String) {
    Text(text, color = theme.sheetMuted, fontSize = 10.5.sp, lineHeight = 15.sp)
}

/** 音乐 App 风格开关（药丸轨道 + 滑块动画） */
@Composable
private fun FxSwitch(theme: AppTheme, on: Boolean, onClick: () -> Unit) {
    val thumbStart by animateDpAsState(
        targetValue = if (on) 23.dp else 3.dp,
        animationSpec = tween(160),
        label = "fxSwitchThumb",
    )
    Box(
        Modifier.width(46.dp).height(26.dp).clip(RoundedCornerShape(50))
            .background(if (on) theme.accent else theme.sheetMuted.copy(alpha = 0.35f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier.padding(start = thumbStart).size(20.dp).clip(CircleShape).background(Color.White),
        )
    }
}

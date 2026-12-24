package com.chunlei.radio.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.player.AudioEq
import com.chunlei.radio.player.AudioFx
import com.chunlei.radio.player.AudioLoudness
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.RadioViewModel
import com.chunlei.radio.vm.UiState
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 「音效」弹层（对标 QQ 音乐 / 网易云音乐音效页的视觉语言，重做新增控件样式）：
 *  - 顶部状态条（小圆点 + 当前音效汇总 + 轻量「全部关闭」胶囊按钮）
 *  - 分段式 Tab Bar（药丸分段底 + 选中项 accent 填充 + 颜色过渡动画，替代原先的通用筛选 chip）
 *  - 各分类分区卡片：渐变微底 + 细描边 + 药丸动画开关 + 渐变选项卡片（选中带圆点/高亮描边）+ 细胶囊预设 chip + 细滑杆
 */
@Composable
fun EqSheet(theme: AppTheme, state: UiState, vm: RadioViewModel, onDismiss: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    val tabs = listOf("均衡", "低音", "环绕", "混响", "响度", "调谐")
    // 文件选择器放在弹层顶层（不随 tab 切换/条件组合销毁重建，避免系统选择结果丢失）
    val customSoundPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.setCustomTuneSound(uri)
    }
    val anyOn = anyFxEnabled(state)
    val summary = buildList {
        if (state.eqEnabled) add("EQ ${AudioEq.presetLabel(state.eqPreset)}")
        if (state.bassEnabled) add("低音 ${AudioFx.BASS_LABELS.getOrElse(state.bassLevel) { "" }}")
        if (state.surroundEnabled) add("环绕 ${AudioFx.SURROUND_LABELS.getOrElse(state.surroundLevel) { "" }}")
        if (state.reverbEnabled) add("混响 ${AudioFx.REVERB_LABELS.getOrElse(state.reverbPreset) { "" }}")
        if (state.loudnessEnabled) add("响度 ${AudioLoudness.levelLabel(state.loudnessLevel)}")
    }.joinToString(" · ").ifEmpty { "全部关闭" }

    SheetFrame(theme, "音效", onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max = 500.dp).verticalScroll(rememberScrollState())) {
            // 顶部状态条
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(6.dp).clip(CircleShape)
                        .background(if (anyOn) theme.accent else theme.sheetMuted.copy(alpha = 0.45f)),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    "当前音效",
                    color = theme.sheetMuted, fontSize = 11.sp,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    summary,
                    color = if (anyOn) theme.sheetInk else theme.sheetMuted,
                    fontSize = 11.5.sp, fontWeight = if (anyOn) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1, modifier = Modifier.weight(1f),
                )
                if (anyOn) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(theme.sheetInk.copy(alpha = 0.05f))
                            .border(1.dp, theme.sheetInk.copy(alpha = 0.09f), RoundedCornerShape(50))
                            .clickable {
                                vm.setEqEnabled(false)
                                vm.setBassEnabled(false)
                                vm.setSurroundEnabled(false)
                                vm.setReverbEnabled(false)
                                vm.setLoudnessEnabled(false)
                            }
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                    ) {
                        Text("全部关闭", color = theme.sheetMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))

            // 分段式 tabs（药丸分段底 + 选中填充）
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
                    .background(theme.sheetInk.copy(alpha = 0.055f))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                tabs.forEachIndexed { i, name ->
                    val sel = tab == i
                    val bg by animateColorAsState(
                        targetValue = if (sel) theme.accent else Color.Transparent,
                        animationSpec = tween(170), label = "fxTabBg",
                    )
                    val fg by animateColorAsState(
                        targetValue = if (sel) theme.accentOn else theme.sheetMuted,
                        animationSpec = tween(170), label = "fxTabFg",
                    )
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(50)).background(bg)
                            .clickable { tab = i }.padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            name, color = fg, fontSize = 11.5.sp,
                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                            textAlign = TextAlign.Center, maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            when (tab) {
                0 -> EqPanel(theme, state, vm)
                1 -> BassPanel(theme, state, vm)
                2 -> SurroundPanel(theme, state, vm)
                3 -> ReverbPanel(theme, state, vm)
                4 -> LoudnessPanel(theme, state, vm)
                else -> TunePanel(theme, state, vm) { customSoundPicker.launch(arrayOf("audio/*")) }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "处理顺序：10 段 EQ → 低音增强 → 虚拟环绕 → 混响 → 响度均衡（输入侧测量、效果后施加增益）→ 软限幅（限幅始终在最后，避免叠加后削波）；全部为软件处理，不依赖机型系统音效。",
                color = theme.sheetMuted.copy(alpha = 0.85f), fontSize = 10.sp, lineHeight = 15.sp,
            )
        }
    }
}

// ============================================================ 各音效面板

@Composable
private fun EqPanel(theme: AppTheme, state: UiState, vm: RadioViewModel) {
    FxCard(theme) {
        FxHeader(
            theme, "均衡器", "10 段图形均衡 · 31Hz–16kHz · ±12dB",
            if (state.eqEnabled) AudioEq.presetLabel(state.eqPreset) else null,
            state.eqEnabled,
            { vm.setEqEnabled(!state.eqEnabled) },
        )
        Spacer(Modifier.height(11.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AudioEq.PRESET_NAMES.forEachIndexed { i, name ->
                FxChip(theme, name, state.eqEnabled && state.eqPreset == i) { vm.setEqPreset(i) }
            }
        }
        Spacer(Modifier.height(8.dp))
        AudioEq.REF_LABELS.forEachIndexed { i, label ->
            val db = state.eqBands.getOrElse(i) { 0 }
            Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = theme.sheetMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(40.dp))
                FxSlider(
                    value = db.toFloat(),
                    onChange = { v -> vm.setEqBand(i, v.roundToInt()) },
                    theme = theme,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    (if (db > 0) "+" else "") + "$db dB",
                    color = if (db != 0) theme.sheetInk else theme.sheetMuted,
                    fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.width(48.dp), textAlign = TextAlign.End,
                )
            }
        }
        Spacer(Modifier.height(5.dp))
        FxNote(theme, "软件 biquad 峰值滤波，对耳机 / 外放 / 蓝牙均生效；旧 5 段设置会自动迁移到 10 段。")
    }
}

@Composable
private fun BassPanel(theme: AppTheme, state: UiState, vm: RadioViewModel) {
    FxCard(theme) {
        FxHeader(
            theme, "低音增强", "低架滤波 ~90Hz，增强低频量感与下潜",
            if (state.bassEnabled) AudioFx.BASS_LABELS.getOrElse(state.bassLevel) { "" } else null,
            state.bassEnabled,
            { vm.setBassEnabled(!state.bassEnabled) },
        )
        Spacer(Modifier.height(11.dp))
        FxOptionCards(theme, AudioFx.BASS_LABELS, AudioFx.BASS_TAGS, state.bassLevel, state.bassEnabled) { vm.setBassLevel(it) }
        Spacer(Modifier.height(10.dp))
        FxNote(theme, "档位越高低频增益越大（+3 / +6 / +9 dB）；与均衡器低频段叠加时建议适度，避免浑浊或轰头。")
    }
}

@Composable
private fun SurroundPanel(theme: AppTheme, state: UiState, vm: RadioViewModel) {
    FxCard(theme) {
        FxHeader(
            theme, "虚拟环绕声", "M/S 声场展宽 + 短延时反相串音（Haas）",
            if (state.surroundEnabled) AudioFx.SURROUND_LABELS.getOrElse(state.surroundLevel) { "" } else null,
            state.surroundEnabled,
            { vm.setSurroundEnabled(!state.surroundEnabled) },
        )
        Spacer(Modifier.height(11.dp))
        FxOptionCards(theme, AudioFx.SURROUND_LABELS, AudioFx.SURROUND_TAGS, state.surroundLevel, state.surroundEnabled) { vm.setSurroundLevel(it) }
        Spacer(Modifier.height(10.dp))
        FxNote(theme, "宽声场为纯 M/S 展宽（单声道兼容好）；环绕增强叠加约 9ms 反相串音，空间感更强，仅双声道输入生效。")
    }
}

@Composable
private fun ReverbPanel(theme: AppTheme, state: UiState, vm: RadioViewModel) {
    FxCard(theme) {
        FxHeader(
            theme, "混响", "Schroeder 混响（4 梳状 + 2 全通，带高频阻尼）",
            if (state.reverbEnabled) AudioFx.REVERB_LABELS.getOrElse(state.reverbPreset) { "" } else null,
            state.reverbEnabled,
            { vm.setReverbEnabled(!state.reverbEnabled) },
        )
        Spacer(Modifier.height(11.dp))
        FxOptionCards(theme, AudioFx.REVERB_LABELS, AudioFx.REVERB_TAGS, state.reverbPreset, state.reverbEnabled) { vm.setReverbPreset(it) }
        Spacer(Modifier.height(10.dp))
        FxNote(theme, "湿声比例与反馈、空间尺寸随档位增大（房间 → 大厅 → 现场）；新闻/人声节目建议房间或关闭。")
    }
}

@Composable
private fun LoudnessPanel(theme: AppTheme, state: UiState, vm: RadioViewModel) {
    FxCard(theme) {
        FxHeader(
            theme, "响度均衡", "按感知响度（BS.1770 K 加权 LUFS）自动拉平不同电台 / 节目的响度差异",
            if (state.loudnessEnabled) "已开启" else null,
            state.loudnessEnabled,
            { vm.setLoudnessEnabled(!state.loudnessEnabled) },
        )
        Spacer(Modifier.height(11.dp))
        FxOptionCards(
            theme,
            AudioLoudness.LEVEL_LABELS,
            listOf("-16 LUFS", "-15 LUFS", "-14 LUFS"),
            state.loudnessLevel,
            state.loudnessEnabled,
        ) { vm.setLoudnessLevel(it) }
        Spacer(Modifier.height(10.dp))
        FxNote(theme, "柔和保留动态 / 标准推荐 / 强力拉平更明显。K 加权（高频搁架 + RLB 高通）在音效前（输入侧）测 400ms 滑窗 LUFS（≥50ms 起测）→ 目标增益 + 静音门（-41 LUFS）在效果后施加；软限幅兜底。")
    }
}

@Composable
private fun TunePanel(theme: AppTheme, state: UiState, vm: RadioViewModel, onPickCustomSound: () -> Unit) {
    FxCard(theme) {
        FxHeader(
            theme, "切台调谐声", "切台/缓冲留白时用过渡声衔接（默认收音机调频沙沙，可换自定义音频）",
            if (state.tuneNoiseEnabled) "已开启" else null,
            state.tuneNoiseEnabled,
            { vm.setTuneNoiseEnabled(!state.tuneNoiseEnabled) },
        )
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "过渡声大小",
                color = theme.sheetMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.width(64.dp),
            )
            FxPercentSlider(
                value = state.tuneNoiseVolume,
                onChange = { vm.setTuneNoiseVolume(it) },
                theme = theme,
                modifier = Modifier.weight(1f),
                midTick = state.tuneCustomSoundName.isBlank(), // 自定义过渡声按原音量 0–100%，不显示 50% 基准线
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "${(state.tuneNoiseVolume * 100f).roundToInt()}%",
                color = if (state.tuneNoiseVolume > 0.01f) theme.sheetInk else theme.sheetMuted,
                fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.width(40.dp), textAlign = TextAlign.End,
            )
        }
        if (state.tuneCustomSoundName.isBlank()) {
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "沙沙起伏感",
                    color = theme.sheetMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.width(64.dp),
                )
                FxPercentSlider(
                    value = state.tuneNoiseFlutter,
                    onChange = { vm.setTuneNoiseFlutter(it) },
                    theme = theme,
                    modifier = Modifier.weight(1f),
                    midTick = false,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "${(state.tuneNoiseFlutter * 100f).roundToInt()}%",
                    color = theme.sheetInk, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.width(40.dp), textAlign = TextAlign.End,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("过渡声音", color = theme.sheetMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (state.tuneCustomSoundName.isBlank()) "默认沙沙声" else "自定义：${state.tuneCustomSoundName}",
                    color = theme.sheetInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (state.tuneCustomSoundName.isNotBlank()) {
                FxChip(theme, "恢复默认", false) { vm.clearCustomTuneSound() }
                Spacer(Modifier.width(6.dp))
            }
            FxChip(theme, if (state.tuneCustomSoundName.isBlank()) "更换声音" else "更换", false, onClick = onPickCustomSound)
        }
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(theme.sheetInk.copy(alpha = 0.04f))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("播放中断时补沙沙声", color = theme.sheetInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "关闭（默认）：只在切台/换源过渡播放；开启：播放中网络中断/缓冲留白也补过渡声",
                    color = theme.sheetMuted, fontSize = 10.5.sp, lineHeight = 14.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            FxSwitch(theme, state.tuneNoiseOnInterrupt) { vm.setTuneNoiseOnInterrupt(!state.tuneNoiseOnInterrupt) }
        }
        Spacer(Modifier.height(8.dp))
        FxNote(theme, "开启：点击台2 立即开始「台1 淡出 + 过渡声淡入」交叉过渡（取流/缓冲期间保持过渡声），台2 出声瞬间「过渡声淡出 + 台2 淡入」。关闭：回到「台1 淡出 → 安静等待 → 台2 淡入」。默认沙沙大小 50% 为正常基准（受应用总音量与系统媒体音量控制）、起伏感 0–100%（0=平稳）仅作用于默认沙沙；可「更换声音」用本机音频替换中间过渡声（仅本机有效、不随备份/蓝牙同步；自定义时大小按文件原音量 0–100%）。暂停/停止不播放；调谐为独立过渡开关，不计入顶部当前音效汇总与「全部关闭」。")
    }
}

// ============================================================ 通用小组件（精致版）
@Composable
private fun FxCard(theme: AppTheme, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(Brush.verticalGradient(listOf(theme.sheetInk.copy(alpha = 0.055f), theme.sheetInk.copy(alpha = 0.028f))))
            .border(1.dp, theme.sheetInk.copy(alpha = 0.07f), shape)
            .padding(horizontal = 14.dp, vertical = 13.dp),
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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(title, color = theme.sheetInk, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp)
                if (badge != null) {
                    Text(
                        badge,
                        color = theme.accent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(theme.accent.copy(alpha = 0.13f))
                            .padding(horizontal = 7.dp, vertical = 2.5.dp),
                    )
                }
            }
            Text(subtitle, color = theme.sheetMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp))
        }
        Spacer(Modifier.width(10.dp))
        FxSwitch(theme, enabled, onToggle)
    }
}

/** 分段选择卡片（柔和 / 标准 / 强力等）：选中用 accent 渐变微底 + 高亮描边 + 圆点，未选中低对比玻璃底 */
@Composable
private fun FxOptionCards(
    theme: AppTheme,
    labels: List<String>,
    tags: List<String>,
    selectedIndex: Int,
    enabled: Boolean,
    onPick: (Int) -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, name ->
            val selected = enabled && selectedIndex == i
            val bg = if (selected) {
                Brush.verticalGradient(listOf(theme.accent.copy(alpha = 0.22f), theme.accent.copy(alpha = 0.07f)))
            } else {
                Brush.verticalGradient(listOf(theme.sheetInk.copy(alpha = 0.055f), theme.sheetInk.copy(alpha = 0.025f)))
            }
            Column(
                Modifier.weight(1f).height(58.dp).clip(shape)
                    .background(bg)
                    .border(
                        if (selected) 1.25.dp else 1.dp,
                        if (selected) theme.accent.copy(alpha = 0.8f) else theme.sheetInk.copy(alpha = 0.07f),
                        shape,
                    )
                    .clickable { onPick(i) }
                    .padding(horizontal = 6.dp, vertical = 9.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (selected) {
                        Box(Modifier.size(5.dp).clip(CircleShape).background(theme.accent))
                    }
                    Text(
                        name, color = if (selected) theme.accent else theme.sheetInk,
                        fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    )
                }
                Text(
                    tags.getOrElse(i) { "" },
                    color = if (selected) theme.accent.copy(alpha = 0.8f) else theme.sheetMuted,
                    fontSize = 9.5.sp, modifier = Modifier.padding(top = 3.dp), maxLines = 1,
                )
            }
        }
    }
}

/** 细胶囊预设 chip（均衡器预设行） */
@Composable
private fun FxChip(theme: AppTheme, text: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier.clip(shape)
            .background(if (selected) theme.accent.copy(alpha = 0.16f) else theme.sheetInk.copy(alpha = 0.05f))
            .border(1.dp, if (selected) theme.accent.copy(alpha = 0.75f) else theme.sheetInk.copy(alpha = 0.07f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text, color = if (selected) theme.accent else theme.sheetMuted,
            fontSize = 11.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1,
        )
    }
}

@Composable
private fun FxNote(theme: AppTheme, text: String) {
    Text(text, color = theme.sheetMuted.copy(alpha = 0.9f), fontSize = 10.5.sp, lineHeight = 15.sp)
}

/**
 * 音乐 App 风格的细滑杆（替换原先粗壮的 Material3 滑杆）：
 *  - 4dp 细轨道 + 以中点（0dB）为原点的双向填充（负值向左、正值向右）+ 中点小刻度 + 14dp 白色描边圆滑块
 *  - 整行仅 30dp 高（10 段 EQ 可在弹层内几乎一屏排下），支持点按定位与横向拖动，整数 dB 步进
 */
@Composable
private fun FxSlider(
    value: Float,
    onChange: (Float) -> Unit,
    theme: AppTheme,
    modifier: Modifier = Modifier,
) {
    var widthPx by remember { mutableIntStateOf(1) }
    val density = LocalDensity.current
    val thumbR = with(density) { 7.dp.toPx() }
    val frac = ((value + 12f) / 24f).coerceIn(0f, 1f)

    fun valueFromX(x: Float): Float {
        val usable = (widthPx - thumbR * 2).coerceAtLeast(1f)
        val f = ((x - thumbR) / usable).coerceIn(0f, 1f)
        return (-12f + f * 24f).roundToInt().toFloat()
    }

    Canvas(
        modifier.height(30.dp).fillMaxWidth()
            .onSizeChanged { widthPx = it.width }
            .pointerInput(Unit) {
                detectTapGestures { off -> onChange(valueFromX(off.x)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(onDragStart = { off -> onChange(valueFromX(off.x)) }) { change, _ ->
                    onChange(valueFromX(change.position.x))
                    change.consume()
                }
            },
    ) {
        val w = size.width
        val h = size.height
        val cy = h / 2f
        val usable = (w - thumbR * 2).coerceAtLeast(1f)
        val x = thumbR + usable * frac
        val centerX = w / 2f
        val trackH = 4.dp.toPx()
        // 细轨道（浅底）
        drawRoundRect(
            color = theme.sheetMuted.copy(alpha = 0.22f),
            topLeft = Offset(thumbR, cy - trackH / 2f),
            size = Size(usable, trackH),
            cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
        )
        // 自中点为原点向当前值延伸（负值向左、正值向右），更符合均衡器直觉
        if (abs(x - centerX) > 0.5f) {
            val left = minOf(x, centerX)
            val right = maxOf(x, centerX)
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(theme.accent, theme.accent2),
                    startX = left, endX = right.coerceAtLeast(left + 1f),
                ),
                topLeft = Offset(left, cy - trackH / 2f),
                size = Size(right - left, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
            )
        }
        // 中点刻度
        drawRoundRect(
            color = theme.sheetMuted.copy(alpha = 0.55f),
            topLeft = Offset(centerX - 0.5.dp.toPx(), cy - 5.dp.toPx()),
            size = Size(1.dp.toPx(), 10.dp.toPx()),
            cornerRadius = CornerRadius(0.5.dp.toPx(), 0.5.dp.toPx()),
        )
        // 白色滑块 + accent 细描边
        drawCircle(color = Color.White, radius = thumbR, center = Offset(x, cy))
        drawCircle(
            color = theme.accent, radius = thumbR - 0.8.dp.toPx(), center = Offset(x, cy),
            style = Stroke(width = 2.dp.toPx()),
        )
    }
}

/** 音乐 App 风格药丸开关：选中 accent 渐变轨道 + 光滑滑块（42×24dp，无冗余描边） */
/**
 * 单向百分比滑杆（0..1）：细轨道 + 从左到拇指的渐变填充 + 白色描边圆滑块，支持点按/拖动，用于沙沙声大小
 */
@Composable
private fun FxPercentSlider(
    value: Float,
    onChange: (Float) -> Unit,
    theme: AppTheme,
    modifier: Modifier = Modifier,
    midTick: Boolean = true,
) {
    var widthPx by remember { mutableIntStateOf(1) }
    val density = LocalDensity.current
    val thumbR = with(density) { 7.dp.toPx() }
    val frac = value.coerceIn(0f, 1f)

    fun valueFromX(x: Float): Float {
        val usable = (widthPx - thumbR * 2).coerceAtLeast(1f)
        val f = ((x - thumbR) / usable).coerceIn(0f, 1f)
        return (f * 100f).roundToInt() / 100f
    }

    Canvas(
        modifier.height(30.dp).fillMaxWidth()
            .onSizeChanged { widthPx = it.width }
            .pointerInput(Unit) {
                detectTapGestures { off -> onChange(valueFromX(off.x)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(onDragStart = { off -> onChange(valueFromX(off.x)) }) { change, _ ->
                    onChange(valueFromX(change.position.x))
                    change.consume()
                }
            },
    ) {
        val w = size.width
        val cy = size.height / 2f
        val usable = (w - thumbR * 2).coerceAtLeast(1f)
        val x = thumbR + usable * frac
        val trackH = 4.dp.toPx()
        drawRoundRect(
            color = theme.sheetMuted.copy(alpha = 0.22f),
            topLeft = Offset(thumbR, cy - trackH / 2f),
            size = Size(usable, trackH),
            cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
        )
        if (x > thumbR + 0.5f) {
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(theme.accent, theme.accent2),
                    startX = thumbR, endX = x,
                ),
                topLeft = Offset(thumbR, cy - trackH / 2f),
                size = Size(x - thumbR, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
            )
        }
        // 50% 基准刻度线（仅大小滑杆显示；起伏感滑杆不需要基准）
        if (midTick) {
            drawRoundRect(
                color = theme.sheetMuted.copy(alpha = 0.55f),
                topLeft = Offset(w / 2f - 0.5.dp.toPx(), cy - 5.dp.toPx()),
                size = Size(1.dp.toPx(), 10.dp.toPx()),
                cornerRadius = CornerRadius(0.5.dp.toPx(), 0.5.dp.toPx()),
            )
        }
        drawCircle(color = Color.White, radius = thumbR, center = Offset(x, cy))
        drawCircle(color = theme.accent, radius = thumbR, center = Offset(x, cy), style = Stroke(width = 1.5.dp.toPx()))
    }
}

@Composable
private fun FxSwitch(theme: AppTheme, on: Boolean, onClick: () -> Unit) {
    val trackColor by animateColorAsState(
        targetValue = if (on) theme.accent else theme.sheetInk.copy(alpha = 0.14f),
        animationSpec = tween(170), label = "fxSwitchTrack",
    )
    val thumbStart by animateDpAsState(if (on) 20.dp else 2.dp, tween(170), label = "fxSwitchThumb")
    Box(
        Modifier.width(42.dp).height(24.dp).clip(RoundedCornerShape(50))
            .background(
                if (on) Brush.horizontalGradient(theme.primaryGrad ?: listOf(theme.accent, theme.accent2))
                else Brush.horizontalGradient(listOf(trackColor, trackColor))
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier.padding(start = thumbStart).size(20.dp).clip(CircleShape).background(Color.White),
        )
    }
}

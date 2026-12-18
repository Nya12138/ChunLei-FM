package com.chunlei.radio.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.player.AudioEq
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.RadioViewModel
import com.chunlei.radio.vm.UiState

/** 均衡器弹层：开关 + 预设 + 5 段增益滑杆（实时生效并持久化） */
@Composable
fun EqSheet(theme: AppTheme, state: UiState, vm: RadioViewModel, onDismiss: () -> Unit) {
    SheetFrame(theme, "均衡器 · EQ", onDismiss) {
        Text(
            "对耳机 / 外放均生效；关闭开关时不做任何音染。5 段参考频点会自动映射到设备实际均衡频段。",
            color = theme.sheetMuted, fontSize = 11.5.sp, lineHeight = 17.sp,
        )
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                Text("启用均衡器", color = theme.sheetInk, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (state.eqEnabled) "当前：" + AudioEq.presetLabel(state.eqPreset) else "已关闭",
                    color = theme.sheetMuted, fontSize = 11.sp,
                )
            }
            ThemedButton(
                theme, if (state.eqEnabled) "已开启" else "已关闭",
                Modifier.width(96.dp),
                if (state.eqEnabled) BtnTone.PRIMARY else BtnTone.SECONDARY,
                height = 40.dp,
                onClick = { vm.setEqEnabled(!state.eqEnabled) },
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AudioEq.PRESET_NAMES.forEachIndexed { i, name ->
                ThemedChip(theme, name, state.eqPreset == i, { vm.setEqPreset(i) })
            }
        }
        Spacer(Modifier.height(6.dp))
        AudioEq.REF_LABELS.forEachIndexed { i, label ->
            val db = state.eqBands.getOrElse(i) { 0 }
            Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = theme.sheetMuted, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(44.dp))
                Slider(
                    value = db.toFloat(),
                    onValueChange = { v -> vm.setEqBand(i, v.toInt()) },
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
    }
}

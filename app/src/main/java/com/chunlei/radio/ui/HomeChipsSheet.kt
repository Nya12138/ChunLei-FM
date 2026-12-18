package com.chunlei.radio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.data.HomeChips
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.RadioViewModel
import com.chunlei.radio.vm.UiState

/**
 * 首页电台集合自定义：勾选哪些集合显示在首页芯片条里（并可调整顺序）。
 * 首项固定为「全部本地」，其余按用户选择顺序展示。
 */
@Composable
fun HomeChipsSheet(
    theme: AppTheme,
    vm: RadioViewModel,
    state: UiState,
    onDismiss: () -> Unit,
) {
    var enabled by remember(state.homeChips) { mutableStateOf(state.homeChips.toList()) }
    val hasGeo = state.geo != null

    SheetFrame(theme, "自定义首页电台集合", onDismiss) {
        Text(
            "勾选后按顺序显示在首页芯片条里；首项固定为「全部本地（本市＋省台）」，「本省」列出本省全部电台。",
            color = theme.sheetMuted, fontSize = 11.5.sp, lineHeight = 17.sp,
        )
        Spacer(Modifier.height(10.dp))

        // 已选中的（可上移 / 下移 / 移除）
        if (enabled.isNotEmpty()) {
            Text("已选 ${enabled.size} 项（按此顺序展示）", color = theme.sheetMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Column(Modifier.fillMaxWidth().heightIn(max = 170.dp).verticalScroll(rememberScrollState())) {
                enabled.forEachIndexed { i, key ->
                    val label = HomeChips.label(key)
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).padding(horizontal = 6.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${i + 1}", color = theme.sheetMuted, fontSize = 11.sp, modifier = Modifier.width(18.dp))
                        Text(
                            label, color = theme.sheetInk, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        if (i > 0) {
                            Text(
                                "↑", color = theme.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                                    val l = enabled.toMutableList()
                                    val t = l[i]; l[i] = l[i - 1]; l[i - 1] = t
                                    enabled = l
                                }.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                        Text(
                            "✕", color = theme.danger, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                                enabled = enabled.toMutableList().also { it.removeAt(i) }
                            }.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        Text("可选的集合", color = theme.sheetMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Column(Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
            HomeChips.optional.forEach { (key, _) ->
                if ((key == "city" || key == "prov") && !hasGeo) return@forEach
                val on = key in enabled
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                        enabled = if (on) enabled.toMutableList().also { it.remove(key) }
                        else enabled + key
                    }.padding(horizontal = 8.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier.width(18.dp).height(18.dp).clip(RoundedCornerShape(5.dp))
                            .then(if (on) Modifier.background(theme.accent) else Modifier.background(theme.fieldBg)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (on) Glyph(GlyphKind.CHECK, theme.accentOn, size = 12.dp)
                    }
                    Text(
                        HomeChips.label(key), color = if (on) theme.accent else theme.sheetInk,
                        fontSize = 13.5.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    if (on) Text("已添加", color = theme.sheetMuted, fontSize = 10.5.sp)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedButton(theme, "恢复默认", Modifier.weight(0.4f), BtnTone.SECONDARY, height = 44.dp) {
                enabled = HomeChips.defaultEnabled.toList()
            }
            ThemedButton(theme, "保存", Modifier.weight(0.6f), BtnTone.PRIMARY, height = 44.dp) {
                vm.setHomeChips(enabled)
                onDismiss()
            }
        }
    }
}

package com.chunlei.radio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.data.StationFmt
import com.chunlei.radio.data.StationSort
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.RadioViewModel
import com.chunlei.radio.vm.UiState

/**
 * 首页电台排序弹层：
 *  - 选择排序模式（默认顺序 / 名称正序 / 名称倒序 / 手动排序）即时生效；
 *  - 手动排序：列出当前首页列表的可见电台（按手动顺序），每行 ↑ ↓ 调整并自动保存；
 *  - 手动顺序独立保留：切到其它模式不会清空，切回「手动排序」恢复上次排列（随备份/蓝牙同步/重启保存）。
 */
@Composable
fun HomeSortSheet(
    theme: AppTheme,
    vm: RadioViewModel,
    state: UiState,
    ids: List<String>,
    onDismiss: () -> Unit,
) {
    val mode = StationSort.normalize(state.homeSort)
    val byId = remember(state.visible) { state.visible.associateBy { it.id } }
    // 打开弹层时首页当前芯片列表的可见电台（顺序按打开时传入兜底；各模式实际显示顺序由 StationSort 实时计算）
    val stations = remember(ids, state.visible) { ids.mapNotNull { byId[it] }.distinctBy { it.id } }
    val stationIds = remember(stations) { stations.map { it.id } }
    val ordered = remember(stations, state.manualOrder, mode) {
        if (mode == StationSort.MANUAL) StationSort.apply(stations, StationSort.MANUAL, state.manualOrder) else emptyList()
    }

    SheetFrame(theme, "电台排序", onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).verticalScroll(rememberScrollState())) {
            Text(
                "选择首页电台列表的排序方式，首页各个芯片列表都按所选方式显示；切换排序不会丢失手动顺序，切回「手动排序」会恢复上次调整的排列。",
                color = theme.sheetMuted, fontSize = 11.5.sp, lineHeight = 17.sp,
            )
            Spacer(Modifier.height(8.dp))
            StationSort.MODES.forEach { m ->
                val selected = m == mode
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp))
                        .then(if (selected) Modifier.background(theme.accent.copy(alpha = 0.14f)) else Modifier)
                        .clickable {
                            // 仅在手动顺序为空（从未手动排过）时用当前显示顺序做初始手动排列；已有手动顺序则原样恢复
                            val seed = if (m == StationSort.MANUAL && state.manualOrder.isEmpty()) {
                                StationSort.apply(stations, mode, state.manualOrder).map { it.id }
                            } else emptyList()
                            vm.setHomeSort(m, seed)
                        }.padding(horizontal = 8.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(18.dp).clip(CircleShape)
                            .border(1.5.dp, if (selected) theme.accent else theme.sheetMuted.copy(alpha = 0.55f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) Box(Modifier.size(9.dp).clip(CircleShape).background(theme.accent))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                StationSort.label(m),
                                color = if (selected) theme.accent else theme.sheetInk,
                                fontSize = 13.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            )
                            if (selected) {
                                Spacer(Modifier.width(6.dp))
                                Text("当前", color = theme.accent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Text(StationSort.desc(m), color = theme.sheetMuted, fontSize = 10.5.sp, lineHeight = 15.sp)
                    }
                }
            }
            if (mode == StationSort.MANUAL) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "手动顺序（当前列表 ${ordered.size} 台）",
                    color = theme.sheetMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "用 ↑ ↓ 调整顺序，越靠前越优先；调整自动保存，切到其它排序模式后也会记住，切回手动排序沿用上次排列。",
                    color = theme.sheetMuted, fontSize = 10.5.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
                )
                if (ordered.isEmpty()) {
                    Text(
                        "当前列表没有电台可调整（先切到有电台的首页芯片再来）。",
                        color = theme.sheetMuted, fontSize = 11.5.sp, modifier = Modifier.padding(vertical = 6.dp),
                    )
                } else {
                    Column(Modifier.fillMaxWidth()) {
                        ordered.forEachIndexed { i, st ->
                            val meta = listOf(StationFmt.tagOf(st), st.city).filter { it.isNotBlank() }.joinToString(" · ")
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).padding(horizontal = 6.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("${i + 1}", color = theme.sheetMuted, fontSize = 11.sp, modifier = Modifier.width(24.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        st.name, color = theme.sheetInk, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    if (meta.isNotBlank()) {
                                        Text(meta, color = theme.sheetMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Text(
                                    "↑",
                                    color = if (i > 0) theme.accent else theme.sheetMuted.copy(alpha = 0.35f),
                                    fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(enabled = i > 0) {
                                        vm.moveManualStation(st.id, -1, stationIds)
                                    }.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                                Text(
                                    "↓",
                                    color = if (i < ordered.lastIndex) theme.accent else theme.sheetMuted.copy(alpha = 0.35f),
                                    fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(enabled = i < ordered.lastIndex) {
                                        vm.moveManualStation(st.id, 1, stationIds)
                                    }.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            ThemedButton(theme, "完成", Modifier.fillMaxWidth(), BtnTone.SECONDARY, height = 42.dp, onClick = onDismiss)
        }
    }
}

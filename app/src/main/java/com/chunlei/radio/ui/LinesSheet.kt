package com.chunlei.radio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.data.Station
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.RadioViewModel
import com.chunlei.radio.vm.UiState
import kotlinx.coroutines.launch

/** 线路 / 主源管理：查看多个源、重新获取多个源、切换主源、手动追加源 */
@Composable
fun LinesSheet(
    theme: AppTheme,
    vm: RadioViewModel,
    state: UiState,
    stIn: Station,
    onDismiss: () -> Unit,
    onToast: (String) -> Unit,
) {
    val st = state.all.firstOrNull { it.id == stIn.id } ?: stIn
    val sources = remember(st.url, st.alts) {
        (listOf(st.url) + st.alts).map { it.trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .distinct()
    }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var newUrl by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }

    SheetFrame(theme, "线路 / 主源", onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max = 450.dp).verticalScroll(rememberScrollState())) {
            Text(
                st.name,
                color = theme.sheetInk, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "共 ${sources.size} 个源（按速度排序，第 1 个为主源）。重新获取会查 Radio Browser / GitHub 电台列表 / RoamDial 多渠道并自动测速选最快；点「设为主源」立即切换并重播。",
                color = theme.sheetMuted, fontSize = 11.5.sp, lineHeight = 17.sp,
            )
            if (stIn.id in state.bufferWarn) {
                Spacer(Modifier.height(6.dp))
                Text("⚠ 该台最近缓冲较多，建议换一个更稳的主源", color = theme.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(8.dp))
            ThemedButton(
                theme,
                if (busy) "正在获取多个源…" else "重新获取多个源",
                Modifier.fillMaxWidth(),
                BtnTone.PRIMARY,
                height = 42.dp,
                onClick = {
                    if (!busy) {
                        busy = true
                        status = "正在获取多个源，请稍候…"
                        scope.launch {
                            val msg = runCatching { vm.refetchSources(stIn) }.getOrElse { "获取失败：请检查网络后重试" }
                            busy = false
                            status = msg
                            onToast(msg)
                        }
                    }
                },
            )
            if (status.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    status,
                    color = if (status.startsWith("获取成功")) theme.accent else theme.sheetMuted,
                    fontSize = 11.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(8.dp))
            sources.forEachIndexed { i, u ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp)
                        .clip(RoundedCornerShape(12.dp)).background(theme.sheetCard)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (i == 0) "主源" else "备用源 $i",
                            color = if (i == 0) theme.accent else theme.sheetMuted,
                            fontSize = 10.5.sp, fontWeight = FontWeight.Bold,
                        )
                        Text(
                            u, color = theme.sheetInk, fontSize = 11.5.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (i != 0) {
                        Spacer(Modifier.width(6.dp))
                        ThemedButton(
                            theme, "设为主源", Modifier.width(86.dp), BtnTone.SECONDARY,
                            height = 34.dp, textSize = 11.sp,
                            onClick = {
                                vm.setPrimarySource(st, u)
                                onToast("已设为主源")
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedField(
                    theme, newUrl, { newUrl = it.trim() }, Modifier.weight(1f),
                    placeholder = "手动加一个源 https://…", minHeight = 40.dp, keyboardType = KeyboardType.Uri,
                )
                ThemedButton(
                    theme, "添加源", Modifier.width(74.dp), BtnTone.SECONDARY,
                    height = 40.dp, textSize = 11.sp,
                    onClick = {
                        if (newUrl.isBlank()) onToast("请先填写流地址")
                        else {
                            vm.addSourceToStation(st, newUrl)
                            newUrl = ""
                        }
                    },
                )
            }
        }
    }
}

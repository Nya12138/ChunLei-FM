package com.chunlei.radio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.data.Station
import com.chunlei.radio.data.YunTingApi
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.UiState
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private fun minutesNow(): Int {
    val c = Calendar.getInstance()
    return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
}

private fun shiftDate(base: String, days: Int): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    return runCatching {
        val c = Calendar.getInstance()
        c.time = fmt.parse(base)!!
        c.add(Calendar.DAY_OF_YEAR, days)
        fmt.format(c.time)
    }.getOrDefault(base)
}

/** 节目单弹层：云听今日节目单，高亮正在播出 + 进度条 + 接下来节目；点击/长按/左右滑动切换 昨天·今天·明天 */
@Composable
fun EpgSheet(
    theme: AppTheme,
    state: UiState,
    stIn: Station,
    onDismiss: () -> Unit,
) {
    val st = state.all.firstOrNull { it.id == stIn.id } ?: stIn
    var todayStr by remember { mutableStateOf(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())) }
    var offset by remember { mutableIntStateOf(0) } // -1 昨天 / 0 今天 / 1 明天
    val dateStr = remember(offset, todayStr) { shiftDate(todayStr, offset) }
    var nowMin by remember { mutableIntStateOf(minutesNow()) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var retryKey by remember { mutableIntStateOf(0) }
    var forceOnce by remember { mutableStateOf(false) }
    var reqSeq by remember { mutableIntStateOf(0) }
    var programs by remember { mutableStateOf<List<YunTingApi.EpgProgram>>(emptyList()) }
    val listState = rememberLazyListState()

    LaunchedEffect(dateStr, retryKey) {
        val my = ++reqSeq
        loading = true
        failed = false
        val force = forceOnce
        forceOnce = false
        val days = try {
            YunTingApi.epgFor(st.name, st.id, dateStr, force = force)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // 切日被取消：不能把旧请求的空结果写回状态
        } catch (_: Throwable) {
            emptyList()
        }
        if (my != reqSeq) return@LaunchedEffect
        val matched = days.firstOrNull { it.date.take(10) == dateStr }?.programs ?: emptyList()
        programs = matched
        failed = matched.isEmpty()
        loading = false
        val cur = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
        val idx = if (offset == 0 && programs.isNotEmpty()) {
            val c = programs.indexOfFirst { cur >= it.startMin && cur < it.endMin }
            if (c >= 0) c else programs.indexOfFirst { it.startMin >= cur }.let { if (it < 0) programs.size - 1 else it }
        } else 0
        if (programs.isNotEmpty()) runCatching { listState.scrollToItem(idx.coerceIn(0, programs.size - 1)) }
    }
    // 每 15 秒刷新一次“现在”/今天日期，进度条与当前节目高亮跟着走（跨午夜也自适应）
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            nowMin = minutesNow()
            val newToday = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            if (newToday != todayStr) todayStr = newToday
        }
    }

    val isToday = dateStr == todayStr
    val curIndex = if (isToday) programs.indexOfFirst { nowMin >= it.startMin && nowMin < it.endMin } else -1
    val dateLabel = when (offset) {
        -1 -> "昨天"
        0 -> "今天"
        1 -> "明天"
        else -> dateStr
    }

    SheetFrame(theme, "节目单", onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max = 530.dp)) {
            // 电台名 + 日期（左右滑动 / 长按切换昨天·今天·明天）
            Column(
                Modifier.fillMaxWidth()
                    .pointerInput(offset) {
                        var total = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { total = 0f },
                            onHorizontalDrag = { _, drag -> total += drag },
                            onDragEnd = {
                                if (total > 80f) offset = (offset - 1).coerceAtLeast(-1)
                                else if (total < -80f) offset = (offset + 1).coerceAtMost(1)
                            },
                        )
                    }
                    .pointerInput(offset) {
                        detectTapGestures(onLongPress = {
                            // 长按循环切换：昨天 → 今天 → 明天 → 昨天
                            offset = if (offset >= 1) -1 else offset + 1
                        })
                    }
                    .padding(bottom = 2.dp),
            ) {
                Text(
                    st.name, color = theme.sheetInk, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "云听节目单 · $dateLabel（$dateStr）· 左右滑动/长按切换日期",
                    color = theme.sheetMuted, fontSize = 10.5.sp, lineHeight = 15.sp,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                ThemedChip(theme, "◀ 昨天", offset == -1, { offset = -1 })
                ThemedChip(theme, "今天", offset == 0, { offset = 0 })
                ThemedChip(theme, "明天 ▶", offset == 1, { offset = 1 })
            }
            Spacer(Modifier.height(6.dp))
            when {
                loading -> {
                    Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                        Text("正在加载节目单…", color = theme.sheetMuted, fontSize = 12.sp)
                    }
                }
                failed || programs.isEmpty() -> {
                    Column(
                        Modifier.fillMaxWidth().height(130.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            "该台暂无云听节目单（可能不在云听节目库，或当天尚未发布 / 网络异常）",
                            color = theme.sheetMuted, fontSize = 12.sp, lineHeight = 18.sp,
                        )
                        Spacer(Modifier.height(8.dp))
                        ThemedButton(theme, "重新加载", Modifier.width(110.dp), BtnTone.SECONDARY, height = 34.dp, textSize = 11.sp, onClick = { forceOnce = true; retryKey++ })
                    }
                }
                else -> {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().weight(1f)) {
                        itemsIndexed(programs, key = { i, p -> "$i-${p.startMin}-${p.name}" }) { i, p ->
                            val isCur = isToday && i == curIndex
                            val isPast = offset < 0 || (isToday && p.endMin <= nowMin) // 昨天全部置灰 / 今天已播完置灰
                            val isNext = isToday && curIndex >= 0 && i == curIndex + 1
                            val total = (p.endMin - p.startMin).coerceAtLeast(1)
                            val frac = if (isCur) ((nowMin - p.startMin).toFloat() / total).coerceIn(0f, 1f) else 0f
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 3.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isCur) theme.chipBg else theme.sheetCard)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "${p.startText}–${p.endText}",
                                        color = if (isCur) theme.accent else theme.sheetMuted,
                                        fontSize = 10.5.sp, fontWeight = FontWeight.Bold,
                                        modifier = Modifier.width(88.dp),
                                    )
                                    Text(
                                        p.name,
                                        color = if (isPast) theme.sheetMuted else theme.sheetInk,
                                        fontSize = 12.5.sp,
                                        fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (isCur) {
                                        Text("正在播出", color = theme.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    } else if (isNext) {
                                        Text("接下来", color = theme.sheetMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                if (isCur) {
                                    Spacer(Modifier.height(6.dp))
                                    Box(
                                        Modifier.fillMaxWidth().height(4.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(theme.sheetMuted.copy(alpha = 0.25f)),
                                    ) {
                                        Box(
                                            Modifier.fillMaxWidth(frac).height(4.dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(theme.accent),
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "已播 ${nowMin - p.startMin} 分钟 · 剩余 ${(p.endMin - nowMin).coerceAtLeast(0)} 分钟",
                                        color = theme.sheetMuted, fontSize = 10.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

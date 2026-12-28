package com.chunlei.radio.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.data.TvApi
import com.chunlei.radio.data.TvNames
import com.chunlei.radio.data.TvTime
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.TvUiState
import com.chunlei.radio.vm.TvViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 台标内存缓存（LRU，最多 80 张）；取不到返回 null 由调用方回退文字徽标 */
internal object TvLogoCache {
    private const val MAX = 80
    private val map = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > MAX
    }
    private val failed = HashSet<String>()

    fun cached(url: String): Bitmap? = synchronized(map) { map[url] }

    suspend fun load(url: String): Bitmap? {
        if (url.isBlank()) return null
        synchronized(map) { map[url] }?.let { return it }
        synchronized(failed) { if (url in failed) return null }
        return withContext(Dispatchers.IO) {
            runCatching {
                var conn: HttpURLConnection? = null
                try {
                    conn = (URL(url).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 6000
                        readTimeout = 10000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36")
                    }
                    if (conn.responseCode in 200..299) conn.inputStream.use { BitmapFactory.decodeStream(it) } else null
                } finally {
                    runCatching { conn?.disconnect() }
                }
            }.getOrNull()?.also {
                synchronized(map) { map[url] = it }
            } ?: run {
                synchronized(failed) { failed.add(url) }
                null
            }
        }
    }
}

internal fun tvLogoText(name: String): String {
    val d = TvNames.display(name)
    val m = Regex("^CCTV-(\\d+)(\\+?)?").find(d)
    if (m != null) return "CCTV\n" + m.groupValues[1] + m.groupValues[2]
    val cgtn = Regex("^CGTN(.*)$").find(d)
    if (cgtn != null) return "CGTN"
    return d.take(2)
}

/** 频道台标（网络加载 + 失败回退文字徽标） */
@Composable
internal fun TvLogo(channel: TvApi.TvChannel, size: Dp, modifier: Modifier = Modifier) {
    val bmp by produceState<Bitmap?>(initialValue = TvLogoCache.cached(channel.logo), channel.logo) {
        value = TvLogoCache.load(channel.logo)
    }
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(if (size >= 44.dp) 11.dp else 8.dp))
            .background(Color(0xFFF4F5F7)),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) {
            Image(
                bitmap = b.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize().padding(3.dp),
                contentScale = ContentScale.Fit,
            )
        } else {
            Text(
                tvLogoText(channel.name),
                color = Color(0xFF3A4152),
                fontSize = if (size >= 44.dp) 9.5.sp else 7.5.sp,
                lineHeight = if (size >= 44.dp) 11.sp else 9.sp,
                fontWeight = FontWeight.Black,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Clip,
            )
        }
    }
}

/** 电视直播页：频道目录（央视频联网获取）+ 分类/收藏筛选 + 当前节目与下一档（EPG） */
@Composable
fun TvPage(
    theme: AppTheme,
    state: TvUiState,
    vm: TvViewModel,
    onPlay: (TvApi.TvChannel) -> Unit,
    onToast: (String) -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 126.dp,
) {
    var filter by rememberSaveable { mutableStateOf("all") }
    LaunchedEffect(Unit) { vm.ensureStarted() }
    // 页面生命周期驱动 30 秒节拍：离开电视页即停（避免 AppRoot 在别处也每 30 秒重组）
    DisposableEffect(Unit) {
        vm.setPageVisible(true)
        onDispose { vm.setPageVisible(false) }
    }
    val groups = remember(state.channels) {
        val order = listOf("yangshi", "weishi")
        val present = state.channels.map { it.group }.distinct()
        val sorted = present.sortedWith(compareBy({ order.indexOf(it).let { i -> if (i < 0) 99 else i } }, { it }))
        sorted
    }
    val cats = buildList {
        add("all" to "全部")
        if (state.favs.isNotEmpty()) add("fav" to "收藏")
        for (g in groups) add(g to TvNames.groupLabel(g))
    }
    // 收藏清空后「收藏」胶囊消失：此时回退到「全部」；分组消失同理
    val effFilter = when {
        filter == "fav" && state.favs.isEmpty() -> "all"
        filter != "all" && filter != "fav" && filter !in groups -> "all"
        else -> filter
    }
    LaunchedEffect(effFilter) { if (effFilter != filter) filter = effFilter }

    Column(modifier.fillMaxSize()) {
        // 页头
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("电视直播", color = theme.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp)
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.clip(RoundedCornerShape(5.dp)).background(theme.accent.copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 1.5.dp)) {
                        Text("央视频", color = theme.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                val sub = when {
                    state.loading && state.channels.isEmpty() -> "正在获取频道目录…"
                    state.refreshing -> "正在刷新频道目录…"
                    state.channels.isEmpty() -> "尚未获取到频道"
                    else -> {
                        val fmt = remember(state.updatedAt) { SimpleDateFormat("HH:mm", Locale.CHINA) }
                        val t = if (state.updatedAt > 0) " · ${fmt.format(Date(state.updatedAt))} 更新" else " · 离线缓存"
                        val epgDone = state.channels.count { !state.epg[it.pid].isNullOrEmpty() }
                        "${state.channels.size} 个免费频道 · 节目单 $epgDone/${state.channels.size}$t"
                    }
                }
                Text(sub, color = theme.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconBtn(
                GlyphKind.REFRESH, if (state.refreshing) theme.muted.copy(alpha = 0.5f) else theme.ink,
                size = 36.dp, iconSize = 18.dp,
                modifier = Modifier.semantics { contentDescription = "刷新电视频道目录" },
            ) {
                when {
                    state.refreshing || state.loading -> onToast("正在刷新，请稍候…")
                    else -> {
                        vm.refresh(true)
                        onToast("正在刷新电视频道与节目单")
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        ChipScroller {
            for ((key, label) in cats) {
                val count = when (key) {
                    "all" -> state.channels.size
                    "fav" -> state.channels.count { it.pid in state.favs }
                    else -> state.channels.count { it.group == key }
                }
                ThemedChip(theme, label, active = effFilter == key, onClick = { filter = key }, badge = count.takeIf { it > 0 })
            }
        }
        Spacer(Modifier.height(6.dp))

        // 已有缓存频道时刷新失败：顶部提示原因 + 重试（保留缓存列表不覆盖）
        if (state.channels.isNotEmpty() && state.error != null && !state.refreshing) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)) {
                NoticeBar(
                    theme,
                    state.error,
                    warn = true,
                    actionText = "重试",
                    onAction = { vm.refresh(true) },
                )
            }
            Spacer(Modifier.height(4.dp))
        }

        when {
            state.loading && state.channels.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = theme.accent, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("正在联网获取央视频频道目录与节目单…", color = theme.muted, fontSize = 12.sp)
                }
            }
            state.channels.isEmpty() -> Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.TopCenter) {
                NoticeBar(
                    theme,
                    state.error ?: "无法获取电视频道列表，请检查网络后重试",
                    warn = true,
                    actionText = "重试",
                    onAction = { vm.refresh(true) },
                )
            }
            else -> {
                val favList = remember(state.channels, state.favs) { state.channels.filter { it.pid in state.favs } }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = bottomPadding),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    if (effFilter == "fav") {
                        item(key = "h_fav") { SectionHeader(theme, "收藏的电视频道", sub = "${favList.size} 个") }
                        if (favList.isEmpty()) {
                            item(key = "e_fav") {
                                EmptyHintCard(theme, "还没有收藏频道", "点频道行右侧的 ♥ 可收藏常看的台，之后在这里快速打开。")
                            }
                        } else {
                            items(favList, key = { "fav_${it.pid}" }) { ch ->
                                TvChannelCard(theme, ch, state.epg[ch.pid].orEmpty(), state.epgLoading, state.nowSec, true, onPlay) {
                                    vm.toggleFav(ch.pid)
                                }
                            }
                        }
                    } else if (effFilter == "all") {
                        val allFav = state.favs.isNotEmpty()
                        if (allFav) {
                            item(key = "h_fav_all") { SectionHeader(theme, "收藏", sub = "${favList.size} 个") }
                            items(favList, key = { "af_${it.pid}" }) { ch ->
                                TvChannelCard(theme, ch, state.epg[ch.pid].orEmpty(), state.epgLoading, state.nowSec, true, onPlay) {
                                    vm.toggleFav(ch.pid)
                                }
                            }
                        }
                        for (g in groups) {
                            val list = state.channels.filter { it.group == g }
                            if (list.isEmpty()) continue
                            item(key = "h_$g") {
                                SectionHeader(
                                    theme,
                                    if (g == "yangshi") "央视频道" else if (g == "weishi") "卫视频道" else TvNames.groupLabel(g),
                                    sub = "${list.size} 个 · 点频道播放",
                                )
                            }
                            items(list, key = { "ch_${it.pid}" }) { ch ->
                                TvChannelCard(theme, ch, state.epg[ch.pid].orEmpty(), state.epgLoading, state.nowSec, ch.pid in state.favs, onPlay) {
                                    vm.toggleFav(ch.pid)
                                }
                            }
                        }
                    } else {
                        val list = state.channels.filter { it.group == effFilter }
                        item(key = "h_$effFilter") {
                            SectionHeader(
                                theme,
                                if (effFilter == "yangshi") "央视频道" else if (effFilter == "weishi") "卫视频道" else TvNames.groupLabel(effFilter),
                                sub = "${list.size} 个 · 点频道播放",
                            )
                        }
                        items(list, key = { "fc_${it.pid}" }) { ch ->
                            TvChannelCard(theme, ch, state.epg[ch.pid].orEmpty(), state.epgLoading, state.nowSec, ch.pid in state.favs, onPlay) {
                                vm.toggleFav(ch.pid)
                            }
                        }
                    }
                    item(key = "foot") {
                        Text(
                            "频道目录、今日节目单与播放地址均实时取自央视频（yangshipin.cn）公开接口，不内置频道表或播放地址；央视部分频道/节目受地域版权限制可能无法播放。",
                            color = theme.muted, fontSize = 10.5.sp, lineHeight = 15.sp,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

/** 频道行：台标 + 名称 + 分组徽标 +「正在播 / 下一档」+ 进度条 + 收藏 */
@Composable
private fun TvChannelCard(
    theme: AppTheme,
    ch: TvApi.TvChannel,
    programs: List<TvApi.TvProgram>,
    epgLoading: Boolean,
    nowSec: Long,
    fav: Boolean,
    onPlay: (TvApi.TvChannel) -> Unit,
    onFav: () -> Unit,
) {
    val cur = remember(programs, nowSec) { TvTime.current(programs, nowSec) }
    // 空档时 TvTime.current 会沿用上一档：只有严格在有效区间内才算「正在播」
    val liveCur = cur?.takeIf { nowSec < it.endSec }
    val nxt = remember(programs, nowSec) { TvTime.next(programs, nowSec) }
    Row(
        Modifier
            .fillMaxWidth()
            .cardSurface(theme, shape = RoundedCornerShape(14.dp), corner = 14.dp)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onPlay(ch) }
            .padding(start = 10.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvLogo(ch, 46.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    ch.displayName, color = theme.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
                MiniTag(ch.groupLabel, if (theme.isSignal) theme.ink else theme.accent)
            }
            Spacer(Modifier.height(3.dp))
            if (liveCur != null) {
                val frac = ((nowSec - liveCur.startSec).toFloat() / (liveCur.endSec - liveCur.startSec).coerceAtLeast(1L)).coerceIn(0f, 1f)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(5.dp).clip(RoundedCornerShape(50)).background(theme.danger))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "正在播：${liveCur.name}",
                        color = theme.inkSoft, fontSize = 11.5.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    "${liveCur.startText}–${liveCur.endText}" + (nxt?.let { "  ·  下一档 ${it.startText} ${it.name}" } ?: ""),
                    color = theme.muted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth().height(2.5.dp).clip(RoundedCornerShape(2.dp)).background(theme.hairline)) {
                    Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(theme.accent))
                }
            } else if (nxt != null) {
                Text(
                    "即将播出：${nxt.name}",
                    color = theme.inkSoft, fontSize = 11.5.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "${nxt.startText}–${nxt.endText} 开始",
                    color = theme.muted, fontSize = 10.5.sp, maxLines = 1,
                )
            } else {
                Text(
                    when {
                        programs.isEmpty() && epgLoading -> "节目单加载中…"
                        programs.isEmpty() -> "今日暂无节目信息"
                        else -> "今日节目已结束"
                    },
                    color = theme.muted, fontSize = 11.sp, maxLines = 1,
                )
            }
        }
        IconBtn(
            GlyphKind.HEART,
            if (fav) theme.danger else theme.muted,
            size = 34.dp, iconSize = 16.dp, filled = fav,
            modifier = Modifier.semantics { contentDescription = if (fav) "取消收藏 ${ch.displayName}" else "收藏 ${ch.displayName}" },
            onClick = onFav,
        )
    }
}

/** 频道选择面板（播放页内切换频道用；按分类筛选 + 当前节目） */
@Composable
internal fun TvChannelSheet(
    theme: AppTheme,
    state: TvUiState,
    currentPid: String,
    onPick: (TvApi.TvChannel) -> Unit,
    onDismiss: () -> Unit,
) {
    var filter by rememberSaveable { mutableStateOf("all") }
    val groups = remember(state.channels) {
        val order = listOf("yangshi", "weishi")
        state.channels.map { it.group }.distinct()
            .sortedWith(compareBy({ order.indexOf(it).let { i -> if (i < 0) 99 else i } }, { it }))
    }
    val list = remember(state.channels, filter) {
        when (filter) {
            "all" -> state.channels
            else -> state.channels.filter { it.group == filter }
        }
    }
    Box(
        Modifier.fillMaxSize().background(Color(0xD9000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.82f)
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(theme.sheetBg)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("切换频道", color = theme.sheetInk, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                Text("${state.channels.size} 个免费频道", color = theme.sheetMuted, fontSize = 11.sp)
                Spacer(Modifier.weight(1f))
                IconBtn(GlyphKind.CLOSE, theme.sheetInk, size = 34.dp, iconSize = 17.dp, onClick = onDismiss)
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedChip(theme, "全部", active = filter == "all", onClick = { filter = "all" })
                for (g in groups) {
                    ThemedChip(theme, TvNames.groupLabel(g), active = filter == g, onClick = { filter = g })
                }
            }
            Spacer(Modifier.height(6.dp))
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(list, key = { "pick_${it.pid}" }) { ch ->
                    val programs = state.epg[ch.pid].orEmpty()
                    val cur0 = remember(programs, state.nowSec) { TvTime.current(programs, state.nowSec) }
                    val cur = cur0?.takeIf { state.nowSec < it.endSec }
                    val nxt = remember(programs, state.nowSec) { TvTime.next(programs, state.nowSec) }
                    val selected = ch.pid == currentPid
                    Row(
                        Modifier.fillMaxWidth()
                            .cardSurface(
                                theme, shape = RoundedCornerShape(12.dp), corner = 12.dp,
                                bg = if (selected) theme.accent.copy(alpha = 0.14f) else theme.sheetCard,
                            )
                            .clickable { onPick(ch) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvLogo(ch, 38.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    ch.displayName, color = theme.sheetInk, fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                                )
                                Spacer(Modifier.width(5.dp))
                                MiniTag(ch.groupLabel, theme.accent)
                                if (selected) {
                                    Spacer(Modifier.width(5.dp))
                                    MiniTag("正在播放", theme.danger)
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                when {
                                    cur != null -> "${cur.startText}–${cur.endText} ${cur.name}"
                                    nxt != null -> "即将播出 ${nxt.startText} ${nxt.name}"
                                    programs.isEmpty() && state.epgLoading -> "节目单加载中…"
                                    programs.isNotEmpty() -> "今日节目已结束"
                                    else -> "暂无节目单信息"
                                },
                                color = theme.sheetMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 节目单面板（全屏播放页用；今天全天节目，当前档高亮并自动定位） */
@Composable
internal fun TvEpgSheet(
    theme: AppTheme,
    channel: TvApi.TvChannel,
    programs: List<TvApi.TvProgram>,
    nowSec: Long,
    loading: Boolean,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cur = remember(programs, nowSec) { TvTime.current(programs, nowSec) }
    val listState = rememberLazyListState()
    val curIndex = remember(programs, cur) { if (cur == null) -1 else programs.indexOf(cur) }
    LaunchedEffect(programs.size, channel.pid) {
        if (curIndex > 1) listState.scrollToItem(curIndex - 1)
    }
    Box(
        Modifier.fillMaxSize().background(Color(0xD9000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.8f)
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(theme.sheetBg)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("${channel.displayName} · 今日节目单", color = theme.sheetInk, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (loading) "正在获取节目单…" else "共 ${programs.size} 档 · 来源央视频 EPG",
                        color = theme.sheetMuted, fontSize = 11.sp,
                    )
                }
                IconBtn(GlyphKind.REFRESH, if (loading) theme.sheetMuted.copy(alpha = 0.5f) else theme.sheetInk, size = 34.dp, iconSize = 17.dp) {
                    if (!loading) onRefresh()
                }
                IconBtn(GlyphKind.CLOSE, theme.sheetInk, size = 34.dp, iconSize = 17.dp, onClick = onDismiss)
            }
            if (programs.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                    Text(if (loading) "正在获取节目单…" else "暂无今日节目单（该频道可能不提供节目单数据）", color = theme.sheetMuted, fontSize = 12.5.sp)
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    items(programs, key = { "epg_${channel.pid}_${it.startSec}_${it.id}" }) { p ->
                        val now = p.startSec <= nowSec && nowSec < p.endSec
                        val past = p.endSec <= nowSec
                        val rowBg = if (now) theme.accent.copy(alpha = 0.16f) else Color.Transparent
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(rowBg).padding(horizontal = 8.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${p.startText}–${p.endText}",
                                color = if (now) theme.accent else if (past) theme.sheetMuted.copy(alpha = 0.65f) else theme.sheetMuted,
                                fontSize = 11.5.sp, fontWeight = if (now) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.width(84.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                p.name,
                                color = if (now) theme.sheetInk else if (past) theme.sheetInk.copy(alpha = 0.55f) else theme.sheetInk,
                                fontSize = 12.5.sp, fontWeight = if (now) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.weight(1f),
                            )
                            if (now) {
                                Spacer(Modifier.width(6.dp))
                                MiniTag("正在播", theme.danger)
                            }
                        }
                    }
                }
            }
        }
    }
}

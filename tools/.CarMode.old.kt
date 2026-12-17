package com.chunlei.radio.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.data.Cats
import com.chunlei.radio.data.Station
import com.chunlei.radio.data.StationFmt
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.Playback
import com.chunlei.radio.vm.RadioViewModel
import com.chunlei.radio.vm.UiState
import kotlin.math.abs
import kotlin.math.sin

private val CAR_TABS = listOf(
    "local" to "首页",
    "all" to "中国",
    "global" to "全球",
    "fav" to "收藏",
    "custom" to "自定义",
    "manage" to "管理",
)

/**
 * 车机模式：横屏大屏 UI。
 *   播放页 = 左「台名 + 大频谱 + 控制」/ 右「横向拖动电台卡片 + 最近收听」
 *   其余五页 = 左侧竖排导航 + 内容区 + 底部常驻迷你播放条
 * 四套主题（墨夜 / 柔光玻璃 / 潮纸 / 光环）共用同一套结构，差异由 AppTheme 字段驱动。
 */
@Composable
fun CarModeRoot(
    vm: RadioViewModel,
    state: UiState,
    theme: AppTheme,
    groups: LocalGroups,
    recentList: List<Station>,
    favList: List<Station>,
    customList: List<Station>,
    provNameMap: Map<String, String>,
    onMore: (Station) -> Unit,
    onEditFreq: (Station) -> Unit,
    onOpenDead: () -> Unit,
    onBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    onResetLib: () -> Unit,
    onBluetooth: () -> Unit,
    onAddCustom: () -> Unit,
    onImportM3u: () -> Unit,
    onLocate: () -> Unit,
    onPickProvince: (String) -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf("local") }
    var query by rememberSaveable { mutableStateOf("") }
    var provFilter by rememberSaveable { mutableStateOf("all") }
    var catFilter by rememberSaveable { mutableStateOf("all") }

    // 返回键：非首页时回首页，首页再返回退出
    BackHandler(enabled = tab != "local") { tab = "local" }

    // 中国页：与手机端相同的筛选口径（排除海外台）
    val allList = remember(state.visible, provFilter, catFilter, query, provNameMap) {
        val q = query.trim().lowercase()
        state.visible.filter { !it.world }.filter { st ->
            (provFilter == "all" || st.prov == provFilter) &&
                (catFilter == "all" || st.cat == catFilter) &&
                (q.isEmpty() || st.name.lowercase().contains(q) || st.freq.lowercase().contains(q) ||
                    st.city.lowercase().contains(q) || (provNameMap[st.prov] ?: "").contains(q) ||
                    Cats.label(st.cat).contains(q))
        }
    }

    // 等比缩放：内部按 960x540 设计稿布局，再整体缩放到可用区域（任何屏幕都不溢出）
    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
            val sc = minOf(maxWidth / 960.dp, maxHeight / 540.dp)
            Box(
                Modifier.requiredSize(960.dp, 540.dp)
                    .graphicsLayer {
                        scaleX = sc
                        scaleY = sc
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                    }
            ) {
        AppBackground(theme, Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().weight(1f)) {
                    CarSideNav(theme, tab, deadCount = state.dead.size, onTab = {
                        tab = it
                        if (it != "all") { query = "" }
                    })
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        AnimatedContent(
                            targetState = tab,
                            transitionSpec = {
                                (fadeIn(tween(220)) + slideInHorizontally(tween(240)) { it / 10 }) togetherWith
                                    (fadeOut(tween(160)) + slideOutHorizontally(tween(200)) { -it / 12 })
                            },
                            label = "carTab",
                        ) { t ->
                            when (t) {
                                "local" -> CarBrowsePage(vm, state, theme, groups, provNameMap)
                                "now" -> CarNowPage(
                                    vm, state, theme, groups, recentList, favList, provNameMap,
                                    onBack = { tab = "local" },
                                )
                                "all" -> CarChinaPage(
                                    vm, state, theme, allList, provNameMap,
                                    query, { query = it },
                                    provFilter, { provFilter = it },
                                    catFilter, { catFilter = it },
                                    onMore, onEditFreq,
                                )
                                "global" -> Box(Modifier.fillMaxSize()) {
                                    GlobalPage(theme, state, vm, onLocate, Modifier.fillMaxSize())
                                }
                                "fav" -> CarFavPage(
                                    vm, state, theme, favList, provNameMap,
                                    onMore, onOpenAll = { tab = "all" },
                                )
                                "custom" -> CarCustomPage(vm, state, theme, customList, provNameMap, onAddCustom, onMore)
                                else -> CarManagePage(
                                    vm, state, theme, onOpenDead, onBackup, onRestoreBackup,
                                    onResetLib, onLocate, onPickProvince, onBluetooth,
                                )
                            }
                        }
                    }
                }
                // 底部常驻迷你播放条（播放页除外）
                if (tab != "now") {
                    CarMiniBar(theme, state, onOpen = { tab = "now" }, onPrev = { vm.stepStation(-1) }, onNext = { vm.stepStation(1) }, onPower = { vm.togglePower() })
                }
            }
        }
            }
        }
    }
}

// ============================================================ 导航 / 迷你条

@Composable
private fun CarSideNav(theme: AppTheme, tab: String, deadCount: Int, onTab: (String) -> Unit) {
    Column(
        Modifier.fillMaxHeight().width(120.dp)
            .background(theme.navBg)
            .drawBehind {
                drawLine(theme.navBorder, Offset(size.width, 0f), Offset(size.width, size.height), 1.dp.toPx())
            }
            .padding(top = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CAR_TABS.forEach { (key, label) ->
            val on = key == tab
            val r = when {
                theme.isInk -> 10.dp
                theme.isGlass -> 16.dp
                theme.isSignal -> 8.dp
                else -> 12.dp
            }
            val bg = when {
                !on -> Color.Transparent
                theme.isSignal -> theme.ink
                theme.isGlass -> Color(0xFF241E3A)
                else -> theme.chipBg
            }
            val fg = when {
                !on -> theme.navInk
                theme.isSignal -> theme.highlight
                theme.isGlass -> Color.White
                else -> theme.ink
            }
            Box(
                Modifier.padding(horizontal = 7.dp).padding(bottom = 12.dp)
                    .fillMaxWidth().height(38.dp)
                    .clip(RoundedCornerShape(r))
                    .background(bg)
                    .then(if (on && theme.isSignal) Modifier.border(2.dp, theme.ink, RoundedCornerShape(r)) else Modifier)
                    .clickable { onTab(key) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = fg,
                    fontSize = 13.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CarMiniBar(
    theme: AppTheme,
    state: UiState,
    onOpen: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onPower: () -> Unit,
) {
    val cur = state.current
    val playing = state.playback == Playback.PLAYING || state.playback == Playback.LOADING
    Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(theme.navBorder))
        Row(
            Modifier.fillMaxWidth().height(48.dp).background(theme.bgBase)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 封面块：主题渐变 + 小频谱
            Box(
                Modifier.size(32.dp).clip(RoundedCornerShape(8.dp))
                    .background(Brush.linearGradient(listOf(theme.accent, theme.accent2))),
                contentAlignment = Alignment.Center,
            ) {
                CarSpectrum(theme, Modifier.width(18.dp).height(16.dp), listOf(Color.White, Color.White), bars = 4, live = false)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).clickable { onOpen() }) {
                Text(
                    cur?.name ?: "未选择电台",
                    color = theme.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (playing) "正在播放" else "点击展开播放页",
                    color = if (playing) theme.accent else theme.muted, fontSize = 10.sp, maxLines = 1,
                )
            }
            CarIconButton(theme, size = 34.dp, onClick = onPrev) { CarGlyph.PREV }
            CarIconButton(theme, size = 34.dp, onClick = onPower, solid = true) { if (playing) CarGlyph.PAUSE else CarGlyph.PLAY }
            CarIconButton(theme, size = 34.dp, onClick = onNext) { CarGlyph.NEXT }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.clip(RoundedCornerShape(50)).clickable { onOpen() }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text("展开", color = theme.muted, fontSize = 11.sp)
            }
        }
    }
}

// ============================================================ 播放页

@Composable
private fun CarNowPage(
    vm: RadioViewModel,
    state: UiState,
    theme: AppTheme,
    groups: LocalGroups,
    recentList: List<Station>,
    favList: List<Station>,
    provNameMap: Map<String, String>,
    onBack: () -> Unit,
) {
    val cur = state.current
    val playing = state.playback == Playback.PLAYING || state.playback == Playback.LOADING
    var sleepStep by remember { mutableStateOf(0) }

    Row(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 14.dp)) {
        // ---------- 左：台名 + 大频谱 + 控制
        Column(Modifier.weight(0.46f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { onBack() }) {
                    CarGlyphBack(theme)
                    Spacer(Modifier.width(6.dp))
                    Text("返回", color = theme.muted, fontSize = 11.sp)
                }
                Spacer(Modifier.height(16.dp))
                Text("正在播放", color = theme.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    cur?.name ?: "未选择电台",
                    color = theme.ink, fontSize = 33.sp, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 38.sp,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    cur?.let { st ->
                        val prov = provNameMap[st.prov] ?: ""
                        buildList {
                            if (prov.isNotBlank()) add(prov)
                            if (st.city.isNotBlank()) add(st.city)
                            add(Cats.label(st.cat))
                            if (st.freq.isNotBlank()) add(st.freq)
                        }.joinToString(" · ")
                    } ?: "从右侧选一个电台开始收听",
                    color = theme.muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }

            // 大频谱
            CarSpectrum(
                theme,
                Modifier.fillMaxWidth().height(96.dp),
                colors = when {
                    theme.isGlass -> listOf(Color(0xFF8E7BFF), Color(0xFFFF6B9A), Color(0xFFFFA35C))
                    theme.isSignal -> listOf(theme.ink, theme.accent2)
                    theme.isHalo -> listOf(Color(0xFF27E1C1), Color(0xFF4C8DFF), Color(0xFFB36BFF), Color(0xFFFF5FA2))
                    else -> listOf(theme.accent2, theme.accent)
                },
                bars = 30, live = playing, seed = 3,
            )

            // 控制区
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CarIconButton(theme, size = 46.dp, onClick = { vm.stepStation(-1) }) { CarGlyph.PREV }
                    Spacer(Modifier.width(10.dp))
                    CarPlayButton(theme, playing) { vm.togglePower() }
                    Spacer(Modifier.width(10.dp))
                    CarIconButton(theme, size = 46.dp, onClick = { vm.stepStation(1) }) { CarGlyph.NEXT }
                    Spacer(Modifier.width(16.dp))
                    VolumeBar(theme, state.volume) { vm.setVolume(it) }
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // 收藏
                    val fav = cur != null && state.favs.contains(cur.id)
                    CarIconButton(theme, size = 40.dp, onClick = { cur?.let { vm.toggleFav(it.id) } }, active = fav) { CarGlyph.HEART }
                    Spacer(Modifier.width(12.dp))
                    // 睡眠定时：关 → 15 → 30 → 60 → 关
                    val sleepOn = state.sleepRemainSec != null
                    CarIconButton(theme, size = 40.dp, onClick = {
                        sleepStep = (sleepStep + 1) % 4
                        vm.setSleep(when (sleepStep) { 1 -> 15; 2 -> 30; 3 -> 60; else -> 0 })
                    }, active = sleepOn) { CarGlyph.TIMER }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        state.sleepRemainSec?.let { s -> "%d:%02d".format(s / 60, s % 60) }
                            ?: when (sleepStep) { 1 -> "15 分钟"; 2 -> "30 分钟"; 3 -> "60 分钟"; else -> "定时关闭" },
                        color = if (sleepOn) theme.accent else theme.muted, fontSize = 11.sp,
                    )
                    Spacer(Modifier.weight(1f))
                    val note = when (state.playback) {
                        Playback.PLAYING -> "正在播放"
                        Playback.LOADING -> state.playbackNote.ifBlank { "缓冲中…" }
                        Playback.PAUSED -> "已暂停"
                        Playback.ERROR -> state.playbackNote.ifBlank { "线路异常" }
                        else -> "未播放"
                    }
                    Text(note, color = if (state.playback == Playback.PLAYING) theme.good else theme.muted, fontSize = 11.sp)
                }
            }
        }

        Spacer(Modifier.width(22.dp))

        // ---------- 右：本地电台卡片行 + 最近收听
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text("本地电台", color = theme.ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "${groups.cityName.ifBlank { groups.provName.ifBlank { "未定位" } }} · ${groups.city.size + groups.province.size} 台",
                        color = theme.muted, fontSize = 11.sp,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            CarLocalCards(theme, state, groups, provNameMap, vm)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(4.dp).clip(CircleShape).background(theme.accent))
                Spacer(Modifier.width(5.dp))
                Text("左右拖动查看更多", color = theme.muted.copy(alpha = 0.75f), fontSize = 10.sp)
            }
            Spacer(Modifier.height(12.dp))
            // 下方：最近收听 / 收藏 可切换的方块选台
            var rightTab by remember { mutableStateOf("recent") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                CarChip(theme, "最近收听", rightTab == "recent") { rightTab = "recent" }
                Spacer(Modifier.width(8.dp))
                CarChip(theme, "收藏 ${favList.size}", rightTab == "fav") { rightTab = "fav" }
            }
            Spacer(Modifier.height(8.dp))
            val cards = if (rightTab == "recent") recentList else favList
            LazyRow(
                Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(end = 12.dp, bottom = 4.dp),
            ) {
                if (cards.isEmpty()) {
                    item {
                        Text(
                            if (rightTab == "recent") "还没有收听记录" else "还没有收藏，点播放页爱心加入",
                            color = theme.muted, fontSize = 12.sp,
                        )
                    }
                }
                itemsIndexed(cards, key = { _, st -> "r" + st.id }) { i, st ->
                    CarStationCard(
                        theme = theme, st = st, provNameMap = provNameMap,
                        isCurrent = state.current?.id == st.id,
                        playing = state.playback == Playback.PLAYING && state.current?.id == st.id,
                        seed = i, onClick = { vm.play(st) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CarLocalCards(
    theme: AppTheme,
    state: UiState,
    groups: LocalGroups,
    provNameMap: Map<String, String>,
    vm: RadioViewModel,
) {
    val list = remember(groups, state.current, state.playback) {
        groups.city + groups.province
    }
    LazyRow(
        Modifier.fillMaxWidth().height(132.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(end = 12.dp),
    ) {
        itemsIndexed(list, key = { _, st -> st.id }) { i, st ->
            CarStationCard(
                theme = theme, st = st, provNameMap = provNameMap,
                isCurrent = state.current?.id == st.id,
                playing = state.playback == Playback.PLAYING && state.current?.id == st.id,
                seed = i, onClick = { vm.play(st) },
            )
        }
    }
}

// ============================================================ 中国页

@Composable
private fun CarChinaPage(
    vm: RadioViewModel,
    state: UiState,
    theme: AppTheme,
    allList: List<Station>,
    provNameMap: Map<String, String>,
    query: String,
    onQuery: (String) -> Unit,
    provFilter: String,
    onProv: (String) -> Unit,
    catFilter: String,
    onCat: (String) -> Unit,
    onMore: (Station) -> Unit,
    onEditFreq: (Station) -> Unit,
) {
    var limit by rememberSaveable { mutableStateOf(200) }
    val shown = remember(allList, limit) { allList.take(limit) }
    val hasMore = allList.size > shown.size
    val listState = rememberLazyListState()
    // 滑到距底 8 项自动加载下一批（与手机端「中国」页一致）
    LaunchedEffect(listState, hasMore, shown.size) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 8
        }.collect { near ->
            if (near && hasMore) limit += 200
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("中国电台", color = theme.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("${allList.size} 台 · 按省与分类筛选", color = theme.muted, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        // 搜索条
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(theme.cardRadius - 4.dp))
                    .background(theme.fieldBg)
                    .border(if (theme.isSignal) 2.dp else 1.dp, theme.fieldBorder, RoundedCornerShape(theme.cardRadius - 4.dp))
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) Text("搜索电台名称 / 频率 / 城市", color = theme.muted, fontSize = 12.sp)
                else Text(query, color = theme.fieldInk, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(theme.cardRadius - 4.dp))
                    .background(theme.accent).clickable { onQuery("") },
                contentAlignment = Alignment.Center,
            ) { Text("清", color = theme.accentOn, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(10.dp))
        // 省 chips
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val chips = listOf("all" to "全部") + listOf("cn" to "央广", "other" to "其他") +
                state.provs.filter { it.id != "cn" && it.id != "other" }.map { it.id to it.name }
            items(chips) { (id, label) ->
                CarChip(theme, label, provFilter == id) {
                    onProv(id)
                    limit = 200
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        // 分类 chips
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val cats = listOf("all" to "全部") + Cats.order.map { it to Cats.label(it) }
            items(cats) { (id, label) ->
                CarChip(theme, label, catFilter == id) {
                    onCat(id)
                    limit = 200
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // 列表（LazyColumn 虚拟化 + 底部骨架屏）
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = 8.dp),
        ) {
            items(shown, key = { it.id }) { st ->
                CarStationRow(
                    theme, st, provNameMap,
                    state.current?.id == st.id,
                    state.playback == Playback.PLAYING && state.current?.id == st.id,
                ) { vm.play(st) }
            }
            if (hasMore) {
                items(3) { CarSkeletonRow(theme) }
                item(key = "more") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                        Text("继续下滑加载更多", color = theme.muted, fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

// ============================================================ 收藏页

@Composable
private fun CarFavPage(
    vm: RadioViewModel,
    state: UiState,
    theme: AppTheme,
    favs: List<Station>,
    provNameMap: Map<String, String>,
    onMore: (Station) -> Unit,
    onOpenAll: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("我的收藏", color = theme.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("${favs.size} 台 · 点击直接播放", color = theme.muted, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        if (favs.isEmpty()) {
            Text("还没有收藏，在播放页点爱心即可加入", color = theme.muted, fontSize = 13.sp)
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(favs, key = { it.id }) { st ->
                    CarStationRow(
                        theme, st, provNameMap,
                        state.current?.id == st.id,
                        state.playback == Playback.PLAYING && state.current?.id == st.id,
                    ) { vm.play(st) }
                }
            }
        }
    }
}

// ============================================================ 自定义页

@Composable
private fun CarCustomPage(
    vm: RadioViewModel,
    state: UiState,
    theme: AppTheme,
    customs: List<Station>,
    provNameMap: Map<String, String>,
    onAdd: () -> Unit,
    onMore: (Station) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("自定义电台", color = theme.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("${customs.size} 台 · 手填流地址添加", color = theme.muted, fontSize = 11.sp)
            }
            Box(
                Modifier.clip(RoundedCornerShape(theme.cardRadius - 4.dp)).background(theme.accent)
                    .clickable { onAdd() }.padding(horizontal = 18.dp, vertical = 10.dp),
            ) { Text("添加电台", color = theme.accentOn, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(12.dp))
        if (customs.isEmpty()) {
            Text("还没有自定义电台，点右上角添加", color = theme.muted, fontSize = 13.sp)
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(customs, key = { it.id }) { st ->
                    CarStationRow(theme, st, provNameMap, state.current?.id == st.id,
                        state.playback == Playback.PLAYING && state.current?.id == st.id) { vm.play(st) }
                }
            }
        }
    }
}

// ============================================================ 管理页

@Composable
private fun CarManagePage(
    vm: RadioViewModel,
    state: UiState,
    theme: AppTheme,
    onOpenDead: () -> Unit,
    onBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    onResetLib: () -> Unit,
    onLocate: () -> Unit,
    onPickProvince: (String) -> Unit,
    onBluetooth: () -> Unit = {},
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 14.dp)) {
        Text("管理", color = theme.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("体检 · 同步 · 主题 · 定位", color = theme.muted, fontSize = 11.sp)
        Spacer(Modifier.height(12.dp))
        val tiles = listOf(
            Triple("体检", "失效电台 ${state.dead.size} 台", onOpenDead),
            Triple("蓝牙同步", "发送 / 接收电台库与设置", onBluetooth),
            Triple("备份", "导出电台库", onBackup),
            Triple("恢复备份", "从剪贴板导入", onRestoreBackup),
            Triple("主题", "当前：${theme.id.label}", { vm.setTheme(nextTheme(theme)) }),
            Triple("定位", "自动定位当前位置", onLocate),
            Triple("重置", "恢复初始电台库", onResetLib),
        )
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val rows = tiles.chunked(3)
            items(rows) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { (t1, t2, action) ->
                        CarTile(theme, t1, t2, Modifier.weight(1f), action)
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private fun nextTheme(theme: AppTheme): String = when (theme.id.name) {
    "INK" -> "glass"
    "GLASS" -> "signal"
    "SIGNAL" -> "halo"
    else -> "ink"
}

// ============================================================ 组件

@Composable
private fun CarTile(theme: AppTheme, title: String, sub: String, mod: Modifier, onClick: () -> Unit) {
    Column(
        mod.clip(RoundedCornerShape(theme.cardRadius))
            .background(theme.cardBg)
            .then(
                when {
                    theme.isSignal -> Modifier.border(2.dp, theme.ink, RoundedCornerShape(theme.cardRadius))
                    theme.isGlass -> Modifier.border(1.dp, Color.White, RoundedCornerShape(theme.cardRadius))
                    else -> Modifier.border(1.dp, theme.cardBorder, RoundedCornerShape(theme.cardRadius))
                }
            )
            .clickable { onClick() }
            .padding(14.dp),
    ) {
        CarSpectrum(theme, Modifier.width(60.dp).height(18.dp), listOf(theme.accent2, theme.accent), bars = 9, live = false)
        Spacer(Modifier.height(8.dp))
        Text(title, color = theme.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(2.dp))
        Text(sub, color = theme.muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CarChip(theme: AppTheme, label: String, on: Boolean, onClick: () -> Unit) {
    val r = RoundedCornerShape(50)
    Box(
        Modifier.clip(r)
            .background(if (on) theme.chipOnBg ?: theme.chipBg else theme.chipBg)
            .then(if (theme.isSignal) Modifier.border(2.dp, theme.chipBorder, r) else Modifier)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            color = if (on) (theme.chipOnInk ?: theme.ink) else theme.chipInk,
            fontSize = 11.sp,
            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
        )
    }
}

@Composable
private fun CarStationCard(
    theme: AppTheme,
    st: Station,
    provNameMap: Map<String, String>,
    isCurrent: Boolean,
    playing: Boolean,
    seed: Int,
    mod: Modifier = Modifier.width(150.dp).height(132.dp),
    onClick: () -> Unit,
) {
    val freq = StationFmt.freqText(st)
    val band = StationFmt.bandOf(st)
    val meta = "${Cats.label(st.cat)} · ${st.city.ifBlank { provNameMap[st.prov] ?: "" }}"
    val shape = RoundedCornerShape(theme.cardRadius)
    val bg = when {
        theme.isInk && isCurrent -> Brush.linearGradient(listOf(Color(0xFF241A19), Color(0xFF12151D)))
        theme.isInk -> Brush.linearGradient(listOf(Color(0xFF171E2A), Color(0xFF10151E)))
        else -> Brush.linearGradient(listOf(theme.cardBg, theme.cardBg))
    }
    val border = when {
        isCurrent -> theme.accent
        theme.isSignal -> theme.ink
        theme.isGlass -> Color.White
        else -> theme.cardBorder
    }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, tween(140), label = "cardScale")

    Box(
        mod.scale(scale).clip(shape).background(bg)
            .then(if (theme.isSignal && isCurrent) Modifier.drawBehind {
                val o = 3.dp.toPx()
                drawRoundRect(color = theme.ink, topLeft = Offset(o, o), size = Size(size.width, size.height),
                    cornerRadius = CornerRadius(theme.cardRadius.toPx()))
            } else Modifier)
            .border(if (isCurrent) 2.dp else if (theme.isSignal) 2.dp else 1.dp, border, shape)
            .clickable(interactionSource = interaction, indication = null) { onClick() }
            .padding(11.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.Bottom) {
                if (freq.isNotEmpty()) {
                    Text(freq, color = if (isCurrent) theme.accent2 else theme.ink, fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Spacer(Modifier.width(4.dp))
                    Text(band, color = theme.muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                } else {
                    Text("ONLINE", color = if (isCurrent) theme.accent2 else theme.muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(st.name, color = theme.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(meta, color = theme.muted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            CarSpectrum(
                theme,
                Modifier.fillMaxWidth().height(22.dp),
                colors = if (isCurrent && playing) specColors(theme) else listOf(theme.muted.copy(alpha = 0.30f), theme.muted.copy(alpha = 0.18f)),
                bars = 16,
                live = isCurrent && playing,
                seed = seed + 2,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(4.dp).clip(CircleShape).background(if (isCurrent && playing) theme.accent2 else theme.muted))
                Spacer(Modifier.width(4.dp))
                Text(
                    if (isCurrent && playing) "正在播放" else "点击播放",
                    color = if (isCurrent && playing) theme.accent2 else theme.muted,
                    fontSize = 9.sp, maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CarStationRow(
    theme: AppTheme,
    st: Station,
    provNameMap: Map<String, String>,
    active: Boolean,
    playing: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(theme.cardRadius - 4.dp)
    val freq = StationFmt.freqText(st)
    val meta = "${Cats.label(st.cat)} · ${st.city.ifBlank { provNameMap[st.prov] ?: "" }}${if (freq.isNotBlank()) " · ${st.freq}" else ""}"
    Row(
        Modifier.fillMaxWidth().height(52.dp).clip(shape)
            .background(if (active) theme.rowPlayingBg ?: theme.chipBg else theme.cardBg)
            .then(if (theme.isSignal) Modifier.border(1.dp, theme.ink.copy(alpha = 0.18f), shape) else Modifier)
            .clickable { onClick() }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CarSpectrum(
            theme, Modifier.width(44.dp).height(22.dp),
            colors = if (active) specColors(theme) else listOf(theme.muted.copy(alpha = 0.3f), theme.muted.copy(alpha = 0.16f)),
            bars = 8, live = active && playing, seed = st.name.hashCode() % 13,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(st.name, color = if (active) (theme.rowPlayingInk ?: theme.accent) else theme.ink,
                fontSize = 14.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(meta, color = theme.muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (active && playing) {
            Text("播放中", color = theme.accent2, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// ---- 图标按钮

@Composable
private fun CarIconButton(
    theme: AppTheme,
    size: Dp = 44.dp,
    solid: Boolean = false,
    active: Boolean = false,
    onClick: () -> Unit,
    glyph: @Composable () -> CarGlyph,
) {
    val bg = when {
        solid && theme.isGlass -> theme.accent
        solid -> theme.accent
        theme.isSignal -> theme.cardBg
        theme.isGlass -> Color.White
        else -> theme.chipBg
    }
    val fg = when {
        solid -> theme.accentOn
        active -> theme.accent
        theme.isSignal -> theme.ink
        else -> theme.inkSoft
    }
    val shape = CircleShape
    Box(
        Modifier.size(size).clip(shape).background(bg)
            .then(if (theme.isSignal) Modifier.border(2.dp, theme.ink, shape) else Modifier)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) { CarIcon(glyph(), fg, size * 0.42f) }
}

@Composable
private fun CarPlayButton(theme: AppTheme, playing: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.93f else 1f, tween(140), label = "playScale")
    val shape = CircleShape
    val bg: Brush = when {
        theme.isGlass -> Brush.linearGradient(listOf(Color(0xFF8E7BFF), Color(0xFFC86BFF), Color(0xFFFF6B9A)))
        theme.isHalo -> Brush.linearGradient(listOf(Color(0xFF27E1C1), Color(0xFF4C8DFF), Color(0xFFB36BFF), Color(0xFFFF5FA2)))
        else -> Brush.linearGradient(listOf(theme.accent, theme.accent))
    }
    val fg = if (theme.isGlass || theme.isHalo) Color.White else theme.accentOn
    Box(
        Modifier.size(76.dp).scale(scale).clip(shape).background(bg)
            .then(if (theme.isSignal) Modifier.border(2.dp, theme.ink, shape) else Modifier)
            .clickable(interactionSource = interaction, indication = null) { onClick() },
        contentAlignment = Alignment.Center,
    ) { CarIcon(if (playing) CarGlyph.PAUSE else CarGlyph.PLAY, fg, 26.dp) }
}

@Composable
private fun VolumeBar(theme: AppTheme, value: Float, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CarIcon(CarGlyph.VOLUME, theme.muted, 14.dp)
        Spacer(Modifier.width(4.dp))
        Slider(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.width(120.dp),
            colors = SliderDefaults.colors(
                thumbColor = theme.ink,
                activeTrackColor = theme.accent,
                inactiveTrackColor = theme.chipBg,
            ),
        )
    }
}

// ---- 极简矢量图标（Canvas 绘制，不依赖图标库）

enum class CarGlyph { PREV, NEXT, PLAY, PAUSE, HEART, TIMER, VOLUME, BACK }

@Composable
private fun CarIcon(glyph: CarGlyph, color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        when (glyph) {
            CarGlyph.PLAY -> {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.22f, h * 0.10f)
                    lineTo(w * 0.22f, h * 0.90f)
                    lineTo(w * 0.88f, h * 0.50f)
                    close()
                }
                drawPath(path, color)
            }
            CarGlyph.PAUSE -> {
                drawRect(color, Offset(w * 0.24f, h * 0.14f), Size(w * 0.18f, h * 0.72f))
                drawRect(color, Offset(w * 0.58f, h * 0.14f), Size(w * 0.18f, h * 0.72f))
            }
            CarGlyph.PREV -> {
                drawPath(androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.72f, h * 0.14f); lineTo(w * 0.72f, h * 0.86f); lineTo(w * 0.20f, h * 0.50f); close()
                }, color)
                drawPath(androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.98f, h * 0.14f); lineTo(w * 0.98f, h * 0.86f); lineTo(w * 0.46f, h * 0.50f); close()
                }, color)
            }
            CarGlyph.NEXT -> {
                drawPath(androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.28f, h * 0.14f); lineTo(w * 0.28f, h * 0.86f); lineTo(w * 0.80f, h * 0.50f); close()
                }, color)
                drawPath(androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.02f, h * 0.14f); lineTo(w * 0.02f, h * 0.86f); lineTo(w * 0.54f, h * 0.50f); close()
                }, color)
            }
            CarGlyph.HEART -> {
                val r = w * 0.22f
                drawCircle(color, r, Offset(w * 0.32f, h * 0.36f))
                drawCircle(color, r, Offset(w * 0.68f, h * 0.36f))
                drawPath(androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.08f, h * 0.46f); lineTo(w * 0.92f, h * 0.46f); lineTo(w * 0.50f, h * 0.92f); close()
                }, color)
            }
            CarGlyph.TIMER -> {
                drawCircle(color, w * 0.38f, Offset(w * 0.5f, h * 0.56f), style = androidx.compose.ui.graphics.drawscope.Stroke(2.2f))
                drawLine(color, Offset(w * 0.5f, h * 0.56f), Offset(w * 0.5f, h * 0.32f), strokeWidth = 2.2f)
                drawLine(color, Offset(w * 0.5f, h * 0.56f), Offset(w * 0.68f, h * 0.62f), strokeWidth = 2.2f)
            }
            CarGlyph.VOLUME -> {
                drawPath(androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.06f, h * 0.36f); lineTo(w * 0.06f, h * 0.64f); lineTo(w * 0.30f, h * 0.64f)
                    lineTo(w * 0.62f, h * 0.92f); lineTo(w * 0.62f, h * 0.08f); lineTo(w * 0.30f, h * 0.36f); close()
                }, color)
            }
            CarGlyph.BACK -> {
                drawLine(color, Offset(w * 0.78f, h * 0.16f), Offset(w * 0.30f, h * 0.50f), strokeWidth = 2.4f)
                drawLine(color, Offset(w * 0.30f, h * 0.50f), Offset(w * 0.78f, h * 0.84f), strokeWidth = 2.4f)
            }
        }
    }
}

@Composable
private fun CarGlyphBack(theme: AppTheme) {
    CarIcon(CarGlyph.BACK, theme.inkSoft, 12.dp)
}

private fun specColors(theme: AppTheme): List<Color> = when {
    theme.isGlass -> listOf(Color(0xFF8E7BFF), Color(0xFFFF6B9A), Color(0xFFFFA35C))
    theme.isSignal -> listOf(theme.ink, theme.accent2)
    theme.isHalo -> listOf(Color(0xFF27E1C1), Color(0xFF4C8DFF), Color(0xFFB36BFF), Color(0xFFFF5FA2))
    else -> listOf(theme.accent2, theme.accent)
}


/**
 * 车机频谱：与手机端 CardSpectrum 同构（竖条 + 底部到顶部渐变 + 圆角）。
 * live=true 且实时频谱可用时由 PCM 频谱驱动，否则按 seed 画静态装饰。
 */
@Composable
private fun CarSpectrum(
    theme: AppTheme,
    modifier: Modifier,
    colors: List<Color>,
    bars: Int = 30,
    live: Boolean = true,
    seed: Int = 0,
) {
    val spectrumState = LocalSpectrum.current
    Canvas(modifier) {
        val n = bars.coerceAtLeast(1)
        val gap = size.width / n
        val bw = gap * 0.58f
        val spec = spectrumState.value
        var maxV = 0f
        for (v in spec) if (v > maxV) maxV = v
        val useReal = live && spec.size >= 2 && maxV > 0.012f
        val brush = Brush.verticalGradient(colors, startY = size.height, endY = 0f)
        for (i in 0 until n) {
            val v = when {
                useReal -> {
                    val pos = i.toFloat() / (n - 1).coerceAtLeast(1) * (spec.size - 1)
                    val lo = pos.toInt()
                    val hi = (lo + 1).coerceAtMost(spec.size - 1)
                    val fr = pos - lo
                    val mixed = spec[lo] + (spec[hi] - spec[lo]) * fr
                    (0.10f + 0.90f * mixed).coerceIn(0.08f, 1f)
                }
                live -> 0.18f + 0.55f * abs(sin(i * 0.62f + seed * 1.7f)) *
                    (0.55f + 0.45f * abs(sin(i * 0.31f + seed)))
                else -> 0.22f + 0.45f * abs(sin(i * 1.31f + seed * 1.7f)) *
                    (0.5f + 0.5f * abs(sin(i * 0.33f + seed)))
            }
            val h = (size.height * v).coerceAtLeast(bw * 0.85f)
            val x = i * gap + (gap - bw) / 2f
            drawRoundRect(
                brush = brush,
                topLeft = Offset(x, size.height - h),
                size = Size(bw, h),
                cornerRadius = CornerRadius(bw / 2.4f),
                alpha = if (useReal) 0.96f else 0.62f,
            )
        }
    }
}

// ============================================================ 首页

@Composable
private fun CarBrowsePage(
    vm: RadioViewModel,
    state: UiState,
    theme: AppTheme,
    groups: LocalGroups,
    provNameMap: Map<String, String>,
) {
    val list = remember(groups) { groups.city + groups.province }
    Column(Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("本地电台", color = theme.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(
                    "定位 ${groups.cityName.ifBlank { groups.provName.ifBlank { "未定位" } }} · ${list.size} 台",
                    color = theme.muted, fontSize = 11.sp,
                )
            }
            Box(
                Modifier.clip(RoundedCornerShape(theme.cardRadius - 4.dp)).background(theme.chipBg)
                    .clickable { vm.locate() }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) { Text("重新定位", color = theme.chipInk, fontSize = 11.sp) }
        }
        Spacer(Modifier.height(10.dp))
        if (list.isEmpty()) {
            Text("还没有可用的本地电台，点右上角重新定位", color = theme.muted, fontSize = 12.sp)
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(list, key = { "r" + it.id }) { st ->
                    CarStationRow(
                        theme, st, provNameMap, state.current?.id == st.id,
                        state.playback == Playback.PLAYING && state.current?.id == st.id,
                    ) { vm.play(st) }
                }
            }
        }
    }
}


/** 骨架行：与 CarStationRow 同高，呼吸动画占位 */
@Composable
private fun CarSkeletonRow(theme: AppTheme) {
    val transition = rememberInfiniteTransition(label = "carSk")
    val alpha by transition.animateFloat(
        initialValue = 0.32f, targetValue = 0.72f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "carSkA",
    )
    val shape = RoundedCornerShape(theme.cardRadius - 4.dp)
    Row(
        Modifier.fillMaxWidth().height(52.dp).clip(shape).background(theme.cardBg)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(44.dp).height(22.dp).clip(RoundedCornerShape(4.dp)).background(theme.muted.copy(alpha = alpha * 0.25f)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.fillMaxWidth(0.42f).height(11.dp).clip(RoundedCornerShape(4.dp)).background(theme.ink.copy(alpha = alpha * 0.18f)))
            Box(Modifier.fillMaxWidth(0.26f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(theme.muted.copy(alpha = alpha * 0.24f)))
        }
    }
}

package com.chunlei.radio.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.chunlei.radio.data.Cats
import com.chunlei.radio.data.Station
import com.chunlei.radio.data.StationFmt
import com.chunlei.radio.data.TvApi
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.Playback
import com.chunlei.radio.vm.RadioViewModel
import com.chunlei.radio.vm.TvUiState
import com.chunlei.radio.vm.TvViewModel
import com.chunlei.radio.vm.UiState
import kotlin.math.abs
import kotlin.math.sin

private val CAR_TABS = listOf(
    "local" to "首页",
    "all" to "中国",
    "global" to "全球",
    "fav" to "收藏",
    "custom" to "自定义",
    "tv" to "电视",
    "recordings" to "录音",
    "manage" to "管理",
)

/**
 * 车机模式：横屏大屏 UI。
 *   首页 = 播放页（左：台名 + 大频谱；右：本地电台方块 + 最近/收藏 方块；底：整条播放控制）
 *   其余七页 = 左侧竖排导航 + 列表 + 底部常驻迷你播放条（含「电视」直播页，复用手机端 TvPage；点频道进入电视播放页）
 * 四套主题（墨夜 / 柔光玻璃 / 潮纸 / 光环）共用同一结构，差异由 AppTheme 字段驱动。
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
    tvState: TvUiState,
    tvVm: TvViewModel,
    onPlayTv: (TvApi.TvChannel) -> Unit,
    initialTab: String = "local",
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
    onCopyQq: () -> Unit = {},
    onOpenEq: () -> Unit = {},
    onOpenEpg: (Station) -> Unit = {},
    onPickFile: () -> Unit = {},
    onTvToast: (String) -> Unit = {},
) {
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var query by rememberSaveable { mutableStateOf("") }
    var provFilter by rememberSaveable { mutableStateOf("all") }
    var catFilter by rememberSaveable { mutableStateOf("all") }

    BackHandler(enabled = tab != "local") { tab = "local" }
    // 录音功能关闭时：若停在「录音」页则退回首页（侧栏「录音」入口同时隐藏）
    LaunchedEffect(state.recEnabled) {
        if (!state.recEnabled && tab == "recordings") tab = "local"
    }
    val openRecordings: () -> Unit = { tab = "recordings" }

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

    // 适配任意屏幕比例：按 960x540 设计基准缩放密度（不固定画幅、不出现黑边）
    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        val base = LocalDensity.current
        val k = minOf(maxWidth / 960.dp, maxHeight / 540.dp).coerceIn(0.62f, 2.4f)
        CompositionLocalProvider(LocalDensity provides Density(base.density * k, base.fontScale)) {
            Box(Modifier.fillMaxSize()) {
                AppBackground(theme, Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().weight(1f)) {
                            CarSideNav(theme, tab, {
                                tab = it
                                if (it != "all") query = ""
                            }, showRec = state.recEnabled)
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                AnimatedContent(
                                    targetState = tab,
                                    transitionSpec = {
                                        (fadeIn(tween(200)) + slideInHorizontally(tween(220)) { it / 12 }) togetherWith
                                            (fadeOut(tween(150)) + slideOutHorizontally(tween(180)) { -it / 14 })
                                    },
                                    label = "carTab",
                                ) { t ->
                                    when (t) {
                                        "local" -> CarHomePage(
                                            vm, state, theme, groups, recentList, favList, provNameMap,
                                            onOpenEq = onOpenEq, onOpenEpg = onOpenEpg,
                                            onOpenRecordings = openRecordings,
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
                                        "fav" -> CarFavPage(vm, state, theme, favList, provNameMap, onMore)
                                        "custom" -> CarCustomPage(vm, state, theme, customList, provNameMap, onAddCustom, onMore)
                                        "tv" -> TvPage(
                                            theme = theme, state = tvState, vm = tvVm,
                                            onPlay = onPlayTv,
                                            onToast = onTvToast,
                                            modifier = Modifier.fillMaxSize(),
                                            bottomPadding = 10.dp,
                                        )
                                        "recordings" -> Box(Modifier.fillMaxSize()) {
                                            RecordingsPage(
                                                theme = theme, state = state, vm = vm,
                                                modifier = Modifier.fillMaxSize(), bottomPadding = 10.dp,
                                            )
                                        }
                                        else -> CarManagePage(
                                            vm, state, theme, onOpenDead, onBackup, onRestoreBackup,
                                            onResetLib, onLocate, onPickProvince, onBluetooth, onCopyQq,
                                            onOpenEq = onOpenEq, onAddByLink = onAddCustom,
                                            onPickFile = onPickFile, onImportM3u = onImportM3u,
                                            onOpenRecordings = openRecordings,
                                        )
                                    }
                                }
                            }
                        }
                        if (tab != "local") {
                            CarMiniBar(
                                theme, state,
                                onOpen = { tab = "local" },
                                onPrev = { vm.stepStation(-1) },
                                onNext = { vm.stepStation(1) },
                                onPower = { vm.togglePower() },
                            )
                        }
                    }
                }
            }
        }
    }
}

// ============================================================ 导航 / 迷你条

@Composable
private fun CarSideNav(theme: AppTheme, tab: String, onTab: (String) -> Unit, showRec: Boolean = true) {
    val tabs = remember(showRec) { if (showRec) CAR_TABS else CAR_TABS.filter { it.first != "recordings" } }
    Column(
        Modifier.fillMaxHeight().width(112.dp)
            .background(theme.navBg)
            .drawBehind { drawLine(theme.navBorder, Offset(size.width, 0f), Offset(size.width, size.height), 1.dp.toPx()) }
            .padding(top = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        tabs.forEach { (key, label) ->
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
                Modifier.padding(horizontal = 7.dp).padding(bottom = 10.dp)
                    .fillMaxWidth().height(34.dp)
                    .clip(RoundedCornerShape(r))
                    .background(bg)
                    .then(if (on && theme.isSignal) Modifier.border(2.dp, theme.ink, RoundedCornerShape(r)) else Modifier)
                    .clickable { onTab(key) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = fg, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
            }
        }
        Spacer(Modifier.weight(1f))
        Text(theme.id.label, color = theme.muted.copy(alpha = 0.7f), fontSize = 10.sp, modifier = Modifier.padding(bottom = 12.dp))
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
            Modifier.fillMaxWidth().height(46.dp).background(theme.bgBase).padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(8.dp))
                    .background(Brush.linearGradient(listOf(theme.accent, theme.accent2))),
                contentAlignment = Alignment.Center,
            ) {
                CarSpectrum(theme, Modifier.width(18.dp).height(14.dp), listOf(Color.White, Color.White), bars = 4, live = false)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).clickable { onOpen() }) {
                Text(cur?.name ?: "未选择电台", color = theme.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val miniSub = when {
                    state.nowProgram.isNotBlank() && playing ->
                        "正在播放 · ${state.nowProgram}" + (if (state.nowProgramTime.isNotBlank()) " ${state.nowProgramTime}" else "")
                    state.nowProgram.isNotBlank() && state.playback == Playback.PAUSED ->
                        "已暂停 · ${state.nowProgram}" + (if (state.nowProgramTime.isNotBlank()) " ${state.nowProgramTime}" else "")
                    playing -> "正在播放"
                    else -> "点击展开播放页"
                }
                Text(
                    miniSub,
                    color = if (playing) theme.accent else theme.muted, fontSize = 10.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            CarIconButton(theme, size = 34.dp, onClick = onPrev) { CarGlyph.PREV }
            CarIconButton(theme, size = 34.dp, onClick = onPower, solid = true) { if (playing) CarGlyph.PAUSE else CarGlyph.PLAY }
            CarIconButton(theme, size = 34.dp, onClick = onNext) { CarGlyph.NEXT }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.clip(RoundedCornerShape(50)).clickable { onOpen() }.padding(horizontal = 10.dp, vertical = 6.dp)) {
                Text("展开", color = theme.muted, fontSize = 11.sp)
            }
        }
    }
}

// ============================================================ 首页 = 播放页

@Composable
private fun CarHomePage(
    vm: RadioViewModel,
    state: UiState,
    theme: AppTheme,
    groups: LocalGroups,
    recentList: List<Station>,
    favList: List<Station>,
    provNameMap: Map<String, String>,
    onOpenEq: () -> Unit = {},
    onOpenEpg: (Station) -> Unit = {},
    onOpenRecordings: () -> Unit = {},
) {
    val cur = state.current
    val playing = state.playback == Playback.PLAYING || state.playback == Playback.LOADING
    val epgStation = cur?.takeIf {
        !it.id.startsWith("xm-") && it.src != "ximalaya" &&
            !it.id.startsWith("g-") && !it.custom && !it.world
    }
    var showVol by remember { mutableStateOf(false) }
    var sleepStep by remember { mutableStateOf(0) }
    var rightTab by remember { mutableStateOf("recent") }
    var carNowMin by remember { mutableIntStateOf(carNowMinute()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(15_000)
            carNowMin = carNowMinute()
        }
    }
    // 播放队列由点播时所在列表决定（VM 维护），不再随右侧「最近收听/收藏」Tab 变化改队列
    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 12.dp)) {
        // ---------- 上：左 台名+大频谱 / 右 方块选台
        Row(Modifier.fillMaxWidth().weight(1f)) {
            // 左：台名 + 大频谱（居中；幅度为原设计的 2/3）
            Column(
                Modifier.weight(0.42f).fillMaxHeight(),
                verticalArrangement = Arrangement.Center,
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(if (playing) theme.accent else theme.muted))
                    Spacer(Modifier.width(6.dp))
                    Text("正在播放", color = if (playing) theme.accent else theme.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    if (state.recEnabled) {
                        if (state.recActive) {
                            RecPill(theme, state.recElapsedMs, onClick = onOpenRecordings)
                            Spacer(Modifier.width(8.dp))
                        }
                        RecEntryButton(theme, state, onClick = { vm.toggleRecording() }, size = 34.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    FxEntryButton(theme, state, onClick = onOpenEq)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    cur?.name ?: "未选择电台",
                    color = theme.ink, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 35.sp,
                )
                Spacer(Modifier.height(6.dp))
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
                    color = theme.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (state.nowProgram.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Column(
                        Modifier.fillMaxWidth().then(
                            if (epgStation != null) Modifier.clickable { onOpenEpg(epgStation) } else Modifier
                        )
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("当前节目", color = theme.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                state.nowProgram, color = theme.ink, fontSize = 17.sp, fontWeight = FontWeight.Black,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            )
                            if (state.nowProgramTime.isNotBlank()) {
                                Spacer(Modifier.width(8.dp))
                                Text(state.nowProgramTime, color = theme.accent2, fontSize = 14.sp, fontWeight = FontWeight.Black, maxLines = 1)
                            }
                            if (epgStation != null) {
                                Spacer(Modifier.width(3.dp))
                                Text("›", color = theme.accent, fontSize = 16.sp, fontWeight = FontWeight.Black, maxLines = 1)
                            }
                        }
                        Spacer(Modifier.height(5.dp))
                        val total = (state.nowProgEnd - state.nowProgStart).coerceAtLeast(1)
                        val frac = if (state.nowProgStart >= 0 && state.nowProgEnd > state.nowProgStart) {
                            ((carNowMin - state.nowProgStart).toFloat() / total).coerceIn(0f, 1f)
                        } else 0f
                        Box(
                            Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                                .background(theme.muted.copy(alpha = 0.25f)),
                        ) {
                            Box(
                                Modifier.fillMaxWidth(frac).height(4.dp).clip(RoundedCornerShape(2.dp))
                                    .background(Brush.horizontalGradient(listOf(theme.accent, theme.accent2))),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                // 大频谱：与手机端 LiveWave 同款（横向渐变 + 居中对称），幅度取 2/3
                CarSpectrum(
                    theme,
                    Modifier.fillMaxWidth().height(132.dp),
                    colors = switchSpec(theme),
                    bars = 34, live = playing && state.volume > 0.01f, seed = 3, amp = 0.66f,
                )
            }

            Spacer(Modifier.width(20.dp))

            // 右：本地电台 + 最近/收藏 两行方块选台
            Column(Modifier.weight(0.58f).fillMaxHeight()) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Text("本地电台", color = theme.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "${groups.cityName.ifBlank { groups.provName.ifBlank { "未定位" } }} · ${groups.city.size + groups.province.size} 台",
                            color = theme.muted, fontSize = 10.5.sp,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                val local = remember(groups) { groups.city + groups.province }
                StationCardsRow(theme, state, vm, local)

                Spacer(Modifier.height(10.dp))
                // 最近收听 / 收藏 切换
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CarChip(theme, "最近收听", rightTab == "recent", h = 28.dp, sz = 11.sp) { rightTab = "recent" }
                    Spacer(Modifier.width(6.dp))
                    CarChip(theme, "收藏 ${favList.size}", rightTab == "fav", h = 28.dp, sz = 11.sp) { rightTab = "fav" }
                    Spacer(Modifier.weight(1f))
                    Text("左右拖动查看更多", color = theme.muted.copy(alpha = 0.75f), fontSize = 10.sp)
                }
                Spacer(Modifier.height(6.dp))
                val cards = if (rightTab == "recent") recentList else favList
                if (cards.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                        Text(
                            if (rightTab == "recent") "还没有收听记录" else "还没有收藏，点播放底栏爱心加入",
                            color = theme.muted, fontSize = 12.sp,
                        )
                    }
                } else {
                    StationCardsRow(theme, state, vm, cards)
                }
            }
        }

        // ---------- 下：整条播放控制（设备底栏）
        Spacer(Modifier.height(8.dp))
        CarControlBar(
            theme = theme,
            state = state,
            playing = playing,
            sleepStep = sleepStep,
            onPrev = { vm.stepStation(-1) },
            onNext = { vm.stepStation(1) },
            onPower = { vm.togglePower() },
            onFav = { cur?.let { vm.toggleFav(it.id) } },
            onSleep = {
                sleepStep = (sleepStep + 1) % 4
                vm.setSleep(when (sleepStep) { 1 -> 15; 2 -> 30; 3 -> 60; else -> 0 })
            },
            showVol = showVol,
            onToggleVol = { showVol = !showVol },
            onDismissVol = { showVol = false },
            onVolume = { vm.setVolume(it) },
        )
    }
}

@Composable
private fun CarCardRow(
    theme: AppTheme,
    state: UiState,
    list: List<Station>,
    provNameMap: Map<String, String>,
    vm: RadioViewModel,
    mod: Modifier,
) {
    LazyRow(
        mod.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(end = 10.dp),
    ) {
        itemsIndexed(list, key = { _, st -> st.id }) { i, st ->
            LaunchedEffect(st.id, ProgramClock.today) { vm.ensureStationProgram(st) }
            CarStationCard(
                theme = theme, st = st, provNameMap = provNameMap,
                isCurrent = state.current?.id == st.id,
                playing = state.playback == Playback.PLAYING && state.current?.id == st.id,
                seed = i, fill = true,
                program = programLineOf(state, st, pausedPrefix = true),
                onClick = { vm.play(st, list) },
            )
        }
    }
}

@Composable
private fun CarControlBar(
    theme: AppTheme,
    state: UiState,
    playing: Boolean,
    sleepStep: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onPower: () -> Unit,
    onFav: () -> Unit,
    onSleep: () -> Unit,
    showVol: Boolean,
    onToggleVol: () -> Unit,
    onDismissVol: () -> Unit,
    onVolume: (Float) -> Unit,
) {
    Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(theme.navBorder))
        Row(
            Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CarIconButton(theme, size = 40.dp, onClick = onPrev) { CarGlyph.PREV }
            Spacer(Modifier.width(8.dp))
            CarPlayButton(theme, playing, size = 50.dp, onClick = onPower)
            Spacer(Modifier.width(8.dp))
            CarIconButton(theme, size = 40.dp, onClick = onNext) { CarGlyph.NEXT }

            Spacer(Modifier.width(18.dp))
            val cur = state.current
            val fav = cur != null && state.favs.contains(cur.id)
            CarIconButton(theme, size = 36.dp, onClick = onFav, active = fav) { CarGlyph.HEART }
            Spacer(Modifier.width(8.dp))
            val sleepOn = state.sleepRemainSec != null
            CarIconButton(theme, size = 36.dp, onClick = onSleep, active = sleepOn) { CarGlyph.TIMER }
            Spacer(Modifier.width(6.dp))
            Text(
                state.sleepRemainSec?.let { s -> "%d:%02d".format(s / 60, s % 60) }
                    ?: when (sleepStep) { 1 -> "15 分"; 2 -> "30 分"; 3 -> "60 分"; else -> "定时" },
                color = if (sleepOn) theme.accent else theme.muted, fontSize = 10.5.sp,
            )

            Spacer(Modifier.weight(1f))

            val note = when (state.playback) {
                Playback.PLAYING -> "正在播放"
                Playback.LOADING -> state.playbackNote.ifBlank { "缓冲中…" }
                Playback.PAUSED -> "已暂停"
                Playback.ERROR -> state.playbackNote.ifBlank { "线路异常" }
                else -> "已停止"
            }
            Text(note, color = if (state.playback == Playback.PLAYING) theme.good else theme.muted, fontSize = 10.5.sp)
            Spacer(Modifier.width(14.dp))

            // 音量：按钮 + 弹出滑条
            Box {
                CarIconButton(theme, size = 36.dp, onClick = onToggleVol, active = showVol) { CarGlyph.VOLUME }
                if (showVol) {
                    Popup(
                        alignment = Alignment.TopEnd,
                        offset = IntOffset(-30, -58),
                        properties = PopupProperties(focusable = true),
                        onDismissRequest = onDismissVol,
                    ) {
                        Row(
                            Modifier.clip(RoundedCornerShape(24.dp)).background(theme.sheetBg)
                                .border(1.dp, theme.sheetBorder, RoundedCornerShape(24.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CarIcon(CarGlyph.VOLUME, theme.muted, 12.dp)
                            Spacer(Modifier.width(4.dp))
                            Slider(
                                value = state.volume,
                                onValueChange = onVolume,
                                modifier = Modifier.width(150.dp),
                                colors = SliderDefaults.colors(
                                    thumbColor = theme.ink,
                                    activeTrackColor = theme.accent,
                                    inactiveTrackColor = theme.chipBg,
                                ),
                            )
                            Text("${(state.volume * 100).toInt()}%", color = theme.muted, fontSize = 10.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.width(4.dp))
        }
    }
}

// ============================================================ 中国页（列表 + 虚拟化 + 骨架屏）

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
    LaunchedEffect(listState, hasMore, shown.size) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 8
        }.collect { near ->
            if (near && hasMore) limit += 200
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("中国电台", color = theme.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("${allList.size} 台 · 按省与分类筛选", color = theme.muted, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(theme.cardRadius - 4.dp))
                    .background(theme.fieldBg)
                    .border(if (theme.isSignal) 2.dp else 1.dp, theme.fieldBorder, RoundedCornerShape(theme.cardRadius - 4.dp))
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) Text("搜索电台名称 / 频率 / 城市", color = theme.muted, fontSize = 12.sp)
                else Text(query, color = theme.fieldInk, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(theme.cardRadius - 4.dp))
                    .background(theme.accent).clickable { onQuery("") },
                contentAlignment = Alignment.Center,
            ) { Text("清", color = theme.accentOn, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val chips = listOf("all" to "全部") + listOf("cn" to "央广", "other" to "其他") +
                state.provs.filter { it.id != "cn" && it.id != "other" }.map { it.id to it.name }
            items(chips) { (id, label) ->
                CarChip(theme, label, provFilter == id, h = 28.dp, sz = 11.sp) {
                    onProv(id)
                    limit = 200
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val cats = listOf("all" to "全部") + Cats.order.map { it to Cats.label(it) }
            items(cats) { (id, label) ->
                CarChip(theme, label, catFilter == id, h = 28.dp, sz = 11.sp) {
                    onCat(id)
                    limit = 200
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = 8.dp),
        ) {
            items(shown, key = { it.id }) { st ->
                LaunchedEffect(st.id, ProgramClock.today) { vm.ensureStationProgram(st) }
                CarStationRow(
                    theme, st, provNameMap,
                    state.current?.id == st.id,
                    state.playback == Playback.PLAYING && state.current?.id == st.id,
                    programLineOf(state, st, pausedPrefix = true),
                ) { vm.play(st, allList) }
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
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 12.dp)) {
        Text("我的收藏", color = theme.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text("${favs.size} 台 · 点击直接播放", color = theme.muted, fontSize = 11.sp)
        Spacer(Modifier.height(10.dp))
        if (favs.isEmpty()) {
            Text("还没有收藏，在首页点爱心即可加入", color = theme.muted, fontSize = 13.sp)
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(favs, key = { it.id }) { st ->
                    LaunchedEffect(st.id, ProgramClock.today) { vm.ensureStationProgram(st) }
                    CarStationRow(
                        theme, st, provNameMap,
                        state.current?.id == st.id,
                        state.playback == Playback.PLAYING && state.current?.id == st.id,
                        programLineOf(state, st, pausedPrefix = true),
                    ) { vm.play(st, favs) }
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
    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("自定义电台", color = theme.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("${customs.size} 台 · 手填流地址添加", color = theme.muted, fontSize = 11.sp)
            }
            Box(
                Modifier.clip(RoundedCornerShape(theme.cardRadius - 4.dp)).background(theme.accent)
                    .clickable { onAdd() }.padding(horizontal = 16.dp, vertical = 9.dp),
            ) { Text("添加电台", color = theme.accentOn, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(10.dp))
        if (customs.isEmpty()) {
            Text("还没有自定义电台，点右上角添加", color = theme.muted, fontSize = 13.sp)
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(customs, key = { it.id }) { st ->
                    LaunchedEffect(st.id, ProgramClock.today) { vm.ensureStationProgram(st) }
                    CarStationRow(
                        theme, st, provNameMap, state.current?.id == st.id,
                        state.playback == Playback.PLAYING && state.current?.id == st.id,
                        programLineOf(state, st, pausedPrefix = true),
                    ) { vm.play(st, customs) }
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
    onCopyQq: () -> Unit = {},
    onOpenEq: () -> Unit = {},
    onAddByLink: () -> Unit = {},
    onPickFile: () -> Unit = {},
    onImportM3u: () -> Unit = {},
    onOpenRecordings: () -> Unit = {},
) {
    // 管理页直接复用手机端页面：内容 / 分组 / 主题样式与手机完全一致
    ManagePage(
        theme = theme, state = state, vm = vm,
        onOpenDead = onOpenDead,
        onBackup = onBackup,
        onRestoreBackup = onRestoreBackup,
        onResetLib = onResetLib,
        onCopyQq = onCopyQq,
        onBluetooth = onBluetooth,
        onOpenEq = onOpenEq,
        onOpenRecordings = onOpenRecordings,
        onAddByLink = onAddByLink,
        onPickFile = onPickFile,
        onImportM3u = onImportM3u,
        modifier = Modifier.fillMaxSize(),
    )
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
        mod.clip(RoundedCornerShape(theme.cardRadius)).background(theme.cardBg)
            .then(
                when {
                    theme.isSignal -> Modifier.border(2.dp, theme.ink, RoundedCornerShape(theme.cardRadius))
                    theme.isGlass -> Modifier.border(1.dp, Color.White, RoundedCornerShape(theme.cardRadius))
                    else -> Modifier.border(1.dp, theme.cardBorder, RoundedCornerShape(theme.cardRadius))
                }
            )
            .clickable { onClick() }.padding(12.dp),
    ) {
        CarSpectrum(theme, Modifier.width(56.dp).height(16.dp), listOf(theme.accent2, theme.accent), bars = 9, live = false)
        Spacer(Modifier.height(6.dp))
        Text(title, color = theme.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(2.dp))
        Text(sub, color = theme.muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CarChip(theme: AppTheme, label: String, on: Boolean, h: Dp = 30.dp, sz: TextUnit = 11.sp, onClick: () -> Unit) {
    val r = RoundedCornerShape(50)
    Box(
        Modifier.height(h).clip(r)
            .background(if (on) (theme.chipOnBg ?: theme.chipBg) else theme.chipBg)
            .then(if (theme.isSignal) Modifier.border(2.dp, theme.chipBorder, r) else Modifier)
            .clickable { onClick() }
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, color = if (on) theme.chipOnInk else theme.chipInk,
            fontSize = sz, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, maxLines = 1,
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
    fill: Boolean = false,
    program: String = "",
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
        Modifier.scale(scale)
            .then(if (fill) Modifier.fillMaxHeight() else Modifier.height(124.dp))
            .width(148.dp)
            .clip(shape).background(bg)
            .border(if (isCurrent || theme.isSignal) 2.dp else 1.dp, border, shape)
            .clickable(interactionSource = interaction, indication = null) { onClick() }
            .padding(10.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.Bottom) {
                if (freq.isNotEmpty()) {
                    Text(freq, color = if (isCurrent) theme.accent2 else theme.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Spacer(Modifier.width(3.dp))
                    Text(band, color = theme.muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                } else {
                    Text("ONLINE", color = if (isCurrent) theme.accent2 else theme.muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(1.dp))
            Text(st.name, color = theme.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(meta, color = theme.muted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            CarSpectrum(
                theme, Modifier.fillMaxWidth().height(20.dp),
                colors = if (isCurrent && playing) switchSpec(theme) else listOf(theme.muted.copy(alpha = 0.30f), theme.muted.copy(alpha = 0.18f)),
                bars = 16, live = isCurrent && playing, seed = seed + 2,
            )
            Spacer(Modifier.height(3.dp))
            val statusText = when {
                program.isNotBlank() -> "♪ $program"
                isCurrent && playing -> "正在播放"
                else -> "点击播放"
            }
            val statusColor = when {
                program.isNotBlank() -> if (isCurrent && playing) theme.accent2 else if (isCurrent) theme.accent else theme.muted
                isCurrent && playing -> theme.accent2
                else -> theme.muted
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(4.dp).clip(CircleShape).background(if (isCurrent && playing) theme.accent2 else theme.muted))
                Spacer(Modifier.width(4.dp))
                Text(
                    statusText,
                    color = statusColor,
                    fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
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
    program: String = "",
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(theme.cardRadius - 4.dp)
    val freq = StationFmt.freqText(st)
    val meta = "${Cats.label(st.cat)} · ${st.city.ifBlank { provNameMap[st.prov] ?: "" }}${if (freq.isNotBlank()) " · ${st.freq}" else ""}"
    val showProgram = program.isNotBlank()
    val replaceMeta = active && showProgram // 当前台：第二行改显节目；非当前台保留 meta 并追加节目行
    val sub = if (replaceMeta) "♪ $program" else meta
    Row(
        Modifier.fillMaxWidth().height(if (!active && showProgram) 60.dp else 50.dp).clip(shape)
            .background(if (active) theme.rowPlayingBg ?: theme.chipBg else theme.cardBg)
            .then(if (theme.isSignal) Modifier.border(1.dp, theme.ink.copy(alpha = 0.18f), shape) else Modifier)
            .clickable { onClick() }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CarSpectrum(
            theme, Modifier.width(44.dp).height(20.dp),
            colors = if (active) switchSpec(theme) else listOf(theme.muted.copy(alpha = 0.3f), theme.muted.copy(alpha = 0.16f)),
            bars = 8, live = active && playing, seed = st.name.hashCode() % 13,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                st.name, color = if (active) (theme.rowPlayingInk ?: theme.accent) else theme.ink,
                fontSize = 14.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                sub,
                color = when {
                    replaceMeta && theme.isSignal -> (theme.rowPlayingInk?.copy(alpha = 0.85f) ?: theme.accent)
                    replaceMeta -> theme.accent
                    active && theme.isSignal -> (theme.rowPlayingInk?.copy(alpha = 0.7f) ?: theme.muted)
                    else -> theme.muted
                },
                fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!active && showProgram) {
                Text(
                    "♪ $program",
                    color = theme.accent,
                    fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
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
private fun CarPlayButton(theme: AppTheme, playing: Boolean, size: Dp = 66.dp, onClick: () -> Unit) {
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
        Modifier.size(size).scale(scale).clip(shape).background(bg)
            .then(if (theme.isSignal) Modifier.border(2.dp, theme.ink, shape) else Modifier)
            .clickable(interactionSource = interaction, indication = null) { onClick() },
        contentAlignment = Alignment.Center,
    ) { CarIcon(if (playing) CarGlyph.PAUSE else CarGlyph.PLAY, fg, size * 0.42f) }
}

// ---- 极简矢量图标

enum class CarGlyph { PREV, NEXT, PLAY, PAUSE, HEART, TIMER, VOLUME, BACK }

@Composable
private fun CarIcon(glyph: CarGlyph, color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        when (glyph) {
            CarGlyph.PLAY -> {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.22f, h * 0.10f); lineTo(w * 0.22f, h * 0.90f); lineTo(w * 0.88f, h * 0.50f); close()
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
                drawCircle(color, w * 0.38f, Offset(w * 0.5f, h * 0.56f), style = androidx.compose.ui.graphics.drawscope.Stroke(2.0f))
                drawLine(color, Offset(w * 0.5f, h * 0.56f), Offset(w * 0.5f, h * 0.32f), strokeWidth = 2.0f)
                drawLine(color, Offset(w * 0.5f, h * 0.56f), Offset(w * 0.68f, h * 0.62f), strokeWidth = 2.0f)
            }
            CarGlyph.VOLUME -> {
                drawPath(androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.06f, h * 0.36f); lineTo(w * 0.06f, h * 0.64f); lineTo(w * 0.30f, h * 0.64f)
                    lineTo(w * 0.62f, h * 0.92f); lineTo(w * 0.62f, h * 0.08f); lineTo(w * 0.30f, h * 0.36f); close()
                }, color)
            }
            CarGlyph.BACK -> {
                drawLine(color, Offset(w * 0.78f, h * 0.16f), Offset(w * 0.30f, h * 0.50f), strokeWidth = 2.2f)
                drawLine(color, Offset(w * 0.30f, h * 0.50f), Offset(w * 0.78f, h * 0.84f), strokeWidth = 2.2f)
            }
        }
    }
}

private fun switchSpec(theme: AppTheme): List<Color> = when {
    theme.isGlass -> listOf(Color(0xFF8E7BFF), Color(0xFFFF6B9A), Color(0xFFFFA35C))
    theme.isSignal -> listOf(theme.ink, theme.accent2)
    theme.isHalo -> listOf(Color(0xFF27E1C1), Color(0xFF4C8DFF), Color(0xFFB36BFF), Color(0xFFFF5FA2))
    else -> listOf(theme.accent2, theme.accent)
}

/**
 * 车机频谱：与手机端 CardSpectrum 同构（竖条 + 底部到顶部渐变 + 圆角）。
 */
@Composable
private fun CarSpectrum(
    theme: AppTheme,
    modifier: Modifier,
    colors: List<Color>,
    bars: Int = 34,
    live: Boolean = true,
    seed: Int = 0,
    amp: Float = 1f,
) {
    val spectrumState = LocalSpectrum.current
    Canvas(modifier) {
        val n = bars.coerceAtLeast(1)
        val gap = size.width / n
        val bw = gap * 0.52f
        val brush = Brush.horizontalGradient(colors, startX = 0f, endX = size.width)
        val dimBrush = Brush.horizontalGradient(listOf(theme.muted.copy(alpha = 0.5f), theme.muted.copy(alpha = 0.35f)))
        val spec = spectrumState.value
        var specMax = 0f
        for (x in spec) if (x > specMax) specMax = x
        val useReal = live && spec.size >= 2 && specMax > 0.012f
        for (i in 0 until n) {
            val base = 0.25f + 0.55f * abs(sin(i * 0.62f + 0.5f)) * (0.6f + 0.4f * abs(sin(i * 0.21f)))
            val v = when {
                useReal -> {
                    val pos = i.toFloat() / (n - 1).coerceAtLeast(1) * (spec.size - 1)
                    val lo = pos.toInt()
                    val hi = (lo + 1).coerceAtMost(spec.size - 1)
                    val fr = pos - lo
                    val mixed = spec[lo] + (spec[hi] - spec[lo]) * fr
                    val prev = if (lo > 0) spec[lo - 1] else mixed
                    val nb = (prev + mixed * 2f + spec[hi]) / 4f
                    (0.10f + 0.90f * nb).coerceIn(0.08f, 1f)
                }
                live -> 0.08f // 无真实频谱（静音/延迟起始期）：低平不摆动，不再假动画冒充
                else -> base * 0.55f
            }
            val h = (size.height * (v * amp)).coerceAtLeast(bw)
            val x = i * gap + (gap - bw) / 2f
            drawRoundRect(
                brush = if (live) brush else dimBrush,
                topLeft = Offset(x, (size.height - h) / 2f),
                size = Size(bw, h),
                cornerRadius = CornerRadius(bw / 2f),
                alpha = if (live) 1f else 0.7f,
            )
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
        Modifier.fillMaxWidth().height(50.dp).clip(shape).background(theme.cardBg).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(44.dp).height(20.dp).clip(RoundedCornerShape(4.dp)).background(theme.muted.copy(alpha = alpha * 0.25f)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.fillMaxWidth(0.42f).height(10.dp).clip(RoundedCornerShape(4.dp)).background(theme.ink.copy(alpha = alpha * 0.18f)))
            Box(Modifier.fillMaxWidth(0.26f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(theme.muted.copy(alpha = alpha * 0.24f)))
        }
    }
}

private fun carNowMinute(): Int {
    val c = java.util.Calendar.getInstance()
    return c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
}

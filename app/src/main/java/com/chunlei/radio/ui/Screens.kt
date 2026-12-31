package com.chunlei.radio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import android.content.Intent
import android.provider.Settings
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.data.Cats
import com.chunlei.radio.data.HomeChips
import com.chunlei.radio.data.RecFormat
import com.chunlei.radio.data.RecycleBin
import com.chunlei.radio.data.RecordingMeta
import com.chunlei.radio.data.RecordingSettings
import com.chunlei.radio.data.StreamStore
import com.chunlei.radio.data.Station
import com.chunlei.radio.data.StationFmt
import com.chunlei.radio.data.StationSort
import com.chunlei.radio.data.visibleStations
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.theme.AppThemes
import com.chunlei.radio.theme.ThemeId
import com.chunlei.radio.vm.Playback
import com.chunlei.radio.vm.RadioViewModel
import com.chunlei.radio.vm.UiState
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.runtime.snapshotFlow
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// ============================================================================
// 数据与工具
// ============================================================================

data class LocalGroups(
    val hasGeo: Boolean = false,
    val provName: String = "",
    val cityName: String = "",
    val srcLabel: String = "",
    val city: List<Station> = emptyList(),
    /** 省台（台名以省名开头） */
    val province: List<Station> = emptyList(),
    /** 全省所有电台（含各地市台） */
    val provAll: List<Station> = emptyList(),
    val national: List<Station> = emptyList(),
    val others: List<Station> = emptyList(),
)

fun isCurrentRow(state: UiState, st: Station): Boolean =
    state.current?.id == st.id && state.playback != Playback.IDLE && state.playback != Playback.ERROR

fun tagsOf(st: Station, state: UiState): List<Pair<String, Color>> {
    val out = ArrayList<Pair<String, Color>>()
    if (st.id in state.dead) out.add("失效" to Color(0xFFE5484D))
    // 有云听源的台（云听目录来源 / 同名合并为 yt- id）标注「云听」
    if (st.id.startsWith("yt-") || st.src == "yunting") out.add("云听" to Color(0xFF2F8BFF))
    if (st.id.startsWith("xm-") || st.src == "ximalaya") out.add("喜马拉雅" to Color(0xFFFF7A45))
    if (st.custom) out.add("自定义" to Color(0xFF16A874))
    if (st.edited) out.add("已自定义" to Color(0xFF8E6BFF))
    return out
}

/** 组件里拿 Application（读本地链接计数用） */
@Composable
private fun appContext(): android.content.Context = LocalContext.current.applicationContext

fun stationMeta(st: Station, vm: RadioViewModel, dead: Boolean = false): String {
    val sb = StringBuilder(StationFmt.regionLine(st, vm.provName(st.prov)))
    if (dead) sb.append(" · 已失效")
    return sb.toString()
}

@Composable
fun StationListItem(
    theme: AppTheme,
    state: UiState,
    vm: RadioViewModel,
    st: Station,
    index: Int,
    onMore: (Station) -> Unit,
    modifier: Modifier = Modifier,
    onPlay: ((Station) -> Unit)? = null,
    batch: BatchState? = null,
    candidateIds: List<String> = emptyList(),
) {
    val outer = if (theme.isInk) modifier.padding(horizontal = 6.dp) else modifier.padding(horizontal = 16.dp, vertical = 3.dp)
    LaunchedEffect(st.id, ProgramClock.today) { vm.ensureStationProgram(st) }
    val selecting = batch?.let { it.active && it.kind == BatchKind.NORMAL } == true
    StationRowThemed(
        theme = theme, st = st, index = index,
        playing = isCurrentRow(state, st), fav = st.id in state.favs,
        meta = stationMeta(st, vm, st.id in state.dead),
        onClick = { if (onPlay != null) onPlay(st) else vm.play(st) },
        onFav = { vm.toggleFav(st.id) },
        onMore = { onMore(st) },
        modifier = outer,
        tags = tagsOf(st, state),
        program = programLineOf(state, st, pausedPrefix = true),
        selectionMode = selecting,
        selected = selecting && st.id in (batch?.selected ?: emptySet()),
        onToggleSelect = { batch?.toggle(st.id) },
        onLongPress = if (batch != null && !selecting) ({ batch.start(BatchKind.NORMAL, st.id, candidateIds) }) else null,
    )
}

/** 列表渲染：INK/SIGNAL 一行一项；GLASS/HALO 每 12 行包进一张玻璃卡/暗卡 */
/** 列表骨架屏：与 StationListItem 同高，带呼吸动画 */
@Composable
private fun StationRowSkeleton(theme: AppTheme) {
    val transition = rememberInfiniteTransition(label = "sk")
    val alpha by transition.animateFloat(
        initialValue = 0.32f, targetValue = 0.72f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a",
    )
    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = if (theme.isInk) 6.dp else 16.dp, vertical = 3.dp)
            .cardSurface(theme, bg = theme.cardBg)
            .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(theme.muted.copy(alpha = alpha * 0.32f)))
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.fillMaxWidth(0.58f).height(12.dp).clip(RoundedCornerShape(4.dp)).background(theme.ink.copy(alpha = alpha * 0.2f)))
            Box(Modifier.fillMaxWidth(0.36f).height(9.dp).clip(RoundedCornerShape(4.dp)).background(theme.muted.copy(alpha = alpha * 0.26f)))
        }
        Spacer(Modifier.width(10.dp))
        Box(Modifier.size(22.dp).clip(CircleShape).background(theme.muted.copy(alpha = alpha * 0.24f)))
    }
}

private fun LazyListScope.stationItems(
    theme: AppTheme,
    state: UiState,
    vm: RadioViewModel,
    list: List<Station>,
    onMore: (Station) -> Unit,
    onPlay: ((Station) -> Unit)? = null,
    queueList: List<Station>? = null,
    batch: BatchState? = null,
) {
    // 点击行：播放队列 = 当前页面列表（像音乐软件：点哪个列表里的台，上下台就在那个列表内循环）
    // queueList：显示分页时（如中国页只显示前 120 台）队列仍取完整筛选结果
    val ql = queueList ?: list
    val play: (Station) -> Unit = onPlay ?: { st -> vm.play(st, ql) }
    // 「更多」菜单：记下该行所在列表，菜单里「立即播放」据此确定播放队列
    val more: (Station) -> Unit = { st -> vm.noteRowMenuList(st, ql); onMore(st) }
    // 批量多选的全选候选 = 当前实际展示的列表（分页时只含已加载条数）
    val candIds = list.map { it.id }
    if (theme.isGlass || theme.isHalo) {
        val chunks = list.chunked(12)
        itemsIndexed(chunks, key = { ci, chunk -> "c-" + (chunk.firstOrNull()?.id ?: ci) }) { ci, chunk ->
            ListCard(theme, Modifier.padding(horizontal = 16.dp, vertical = 3.dp)) {
                chunk.forEachIndexed { i, st -> StationListItem(theme, state, vm, st, ci * 12 + i, more, onPlay = play, batch = batch, candidateIds = candIds) }
            }
        }
    } else {
        itemsIndexed(list, key = { _, st -> st.id }) { i, st -> StationListItem(theme, state, vm, st, i, more, onPlay = play, batch = batch, candidateIds = candIds) }
    }
}

// ============================================================================
// 首页头部（四套皮肤）
// ============================================================================

@Composable
fun LocPill(theme: AppTheme, text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    val dotColor = when (theme.id) {
        ThemeId.GLASS -> Color(0xFF37C98B)
        ThemeId.SIGNAL -> theme.accent
        else -> theme.highlight
    }
    Row(
        modifier
            .then(if (theme.isSignal) Modifier.hardShadowLayer(theme, 50.dp, 2.dp) else Modifier)
            .clip(shape)
            .background(
                when (theme.id) {
                    ThemeId.GLASS -> Color(0xA6FFFFFF)
                    ThemeId.SIGNAL -> Color.White
                    else -> Color(0x0AFFFFFF)
                }, shape
            )
            .then(
                when (theme.id) {
                    ThemeId.SIGNAL -> Modifier.border(2.dp, theme.outline ?: theme.ink, shape)
                    ThemeId.GLASS -> Modifier.border(1.dp, Color(0xF2FFFFFF), shape)
                    else -> Modifier.border(1.dp, Color(0x1AFFFFFF), shape)
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(Modifier.size(7.dp)) { drawCircle(dotColor) }
        Text(
            text, color = if (theme.isGlass) Color(0xFF4A3B7A) else theme.inkSoft,
            fontSize = 11.5.sp, fontWeight = if (theme.isSignal) FontWeight.Black else FontWeight.Bold, maxLines = 1,
        )
    }
}

@Composable
fun HomeHeader(
    theme: AppTheme,
    state: UiState,
    vm: RadioViewModel,
    onOpenSearch: () -> Unit,
    onLocate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val geo = state.geo
    val locText = if (geo != null) {
        val p = vm.provName(geo.prov)
        if (geo.city.isNotBlank()) "$p · ${geo.city}" else p
    } else "点此定位"
    val playing = state.playback == Playback.PLAYING
    Row(modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        when (theme.id) {
            ThemeId.INK -> {
                val onAirStatus = when (state.playback) {
                    Playback.PLAYING -> "正在播放"
                    Playback.LOADING -> state.playbackNote.ifEmpty { "缓冲中…" }
                    Playback.PAUSED -> "已暂停"
                    Playback.ERROR -> "线路异常"
                    Playback.IDLE -> "待机"
                }
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Canvas(Modifier.size(7.dp)) { drawCircle(theme.accent) }
                    Text(
                        "ON AIR · $onAirStatus",
                        color = theme.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.2.sp, maxLines = 1,
                    )
                }
                IconBtn(GlyphKind.SEARCH, theme.inkSoft, size = 36.dp, iconSize = 16.dp, bg = theme.chipBg, border = theme.chipBorder, onClick = onOpenSearch)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(36.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFFFF7A5C), Color(0xFFFFB05C)))), contentAlignment = Alignment.Center) {
                    Text("春", color = Color(0xFF1A0E08), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
            ThemeId.GLASS -> {
                Column(Modifier.weight(1f)) {
                    Text("下午好，春雷", color = theme.muted, fontSize = 11.5.sp, letterSpacing = 0.6.sp)
                    Text("想听点什么？", color = theme.ink, fontSize = 22.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(top = 1.dp))
                }
                LocPill(theme, locText, onLocate)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(38.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF8A6BFF), Color(0xFFFF6B9A)))), contentAlignment = Alignment.Center) {
                    Text("春", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Black)
                }
            }
            ThemeId.SIGNAL -> {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Box(Modifier.size(32.dp).clip(RoundedCornerShape(5.dp)).background(theme.ink), contentAlignment = Alignment.Center) {
                        Text("FM", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Black)
                    }
                    Column {
                        Text("春雷收音机", color = theme.ink, fontSize = 16.sp, fontWeight = FontWeight.Black)
                        Text("${state.all.size} 台国内 · 全球见「全球」页", color = theme.muted, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp)
                    }
                }
                LocPill(theme, locText, onLocate)
            }
            else -> { // HALO
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Canvas(Modifier.size(26.dp)) {
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val r = size.minDimension / 2f - 2.5.dp.toPx()
                        drawArc(
                            brush = Brush.sweepGradient(theme.spectrum, center = c),
                            startAngle = 200f, sweepAngle = 270f, useCenter = false,
                            topLeft = Offset(c.x - r, c.y - r), size = Size(r * 2, r * 2),
                            style = Stroke(2.6.dp.toPx(), cap = StrokeCap.Round),
                        )
                        drawCircle(Color(0xFF05060A), r * 0.46f, c)
                    }
                    Text(
                        "HALO FM",
                        style = TextStyle(brush = Brush.horizontalGradient(theme.spectrum), fontSize = 15.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp),
                    )
                    Text("春雷 · 网络电台", color = theme.muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
                }
                LocPill(theme, locText, onLocate)
            }
        }
    }
}

@Composable
private fun SignalMarquee(theme: AppTheme, state: UiState, vm: RadioViewModel, groups: LocalGroups, modifier: Modifier = Modifier) {
    val st = state.current
    val txt = if (st != null) {
        "● ON AIR　${st.name} ${StationFmt.freqText(st)} ${StationFmt.bandOf(st)}　正在播放　·　本地 ${groups.city.size + groups.province.size} 台　·　已定位 ${groups.provName}"
    } else {
        "● 网络收音机　国内 ${state.all.size} 台　·　本地 ${groups.city.size + groups.province.size} 台　·　全球 4 万+ 见「全球」页　·　点下面任意电台开始收听"
    }
    Box(modifier.fillMaxWidth().padding(top = 8.dp).height(28.dp).clip(RoundedCornerShape(4.dp)).background(theme.accent), contentAlignment = Alignment.CenterStart) {
        Text(txt, color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.Black, letterSpacing = 1.2.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp))
    }
}

// ============================================================================
// 首页
// ============================================================================

@Composable
fun HomePage(
    theme: AppTheme,
    state: UiState,
    vm: RadioViewModel,
    batch: BatchState,
    groups: LocalGroups,
    chip: String,
    onChip: (String) -> Unit,
    onLocate: () -> Unit,
    onPickProvince: (String) -> Unit,
    onOpenAll: () -> Unit,
    onOpenSearch: () -> Unit,
    onMore: (Station) -> Unit,
    onEditFreq: (Station) -> Unit,
    onOpenLines: (Station) -> Unit = {},
    onOpenEq: () -> Unit = {},
    onOpenEpg: (Station) -> Unit = {},
    onOpenRecordings: () -> Unit = {},
    onOpenFav: () -> Unit = {},
    onOpenRecent: () -> Unit = {},
    onCustomizeChips: () -> Unit = {},
    /** 打开「电台排序」弹层（参数 = 当前首页芯片列表此刻显示的电台 id 顺序，用于首次进入手动排序时的初始排列） */
    onOpenSort: (List<String>) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    cardsState: LazyListState = rememberLazyListState(),
    modifier: Modifier = Modifier,
) {
    // 首页主列表：本市 + 本省（不含央广）。央广、收藏、历史由芯片切换
    val full = remember(groups.city, groups.province) { groups.city + groups.province }
    // 首页「收藏/历史」芯片：只取当前可见电台（隐藏/回收站内的电台不应继续出现在首页芯片列表）
    val favList = remember(state.favs, state.visible) {
        state.favs.mapNotNull { id -> state.visible.firstOrNull { it.id == id } }
    }
    val recentList = remember(state.recent, state.visible) {
        state.recent.mapNotNull { id -> state.visible.firstOrNull { it.id == id } }
    }
    // 自定义分组芯片：分组被删除/已不存在时回退到「全部本地」，避免停在空筛选
    val chipEff = if (HomeChips.isGroupKey(chip) && state.groups.none { HomeChips.groupKey(it.id) == chip }) "all" else chip
    val chipLabel: (String) -> String = { key ->
        if (HomeChips.isGroupKey(key)) {
            val gid = key.removePrefix(HomeChips.GROUP_PREFIX)
            state.groups.firstOrNull { it.id == gid }?.name ?: "分组"
        } else HomeChips.label(key)
    }
    // 首页各芯片的原始列表（未套用排序模式前的「默认顺序」）
    val base = remember(full, chipEff, favList, recentList, state.all, state.groups, state.visible) {
        when {
            chipEff == "prov" -> groups.provAll
            chipEff == "cn" -> groups.national
            chipEff == "other" -> groups.others
            chipEff == "fav" -> favList
            chipEff == "recent" -> recentList
            HomeChips.isGroupKey(chipEff) -> {
                // 分组电台：按分组内保存的顺序取当前可见电台（隐藏/回收站内的自动跳过，可跨目录台/自定义台）
                val gid = chipEff.removePrefix(HomeChips.GROUP_PREFIX)
                val grp = state.groups.firstOrNull { it.id == gid }
                val byId = state.visible.associateBy { it.id }
                grp?.visibleStations(byId) ?: emptyList()
            }
            chipEff.startsWith("cat:") -> full.filter { it.cat == chipEff.removePrefix("cat:") }
            else -> full
        }
    }
    // 套用首页排序模式（默认 / 名称正序 / 名称倒序 / 手动）：卡片行、列表、播放队列与批量候选都按此顺序
    val filtered = remember(base, state.homeSort, state.manualOrder) {
        StationSort.apply(base, state.homeSort, state.manualOrder)
    }
    // 上一个/下一个电台：按「点播所在列表」的播放队列切换（见 VM stepStation），此处不再随页面变化改队列
    val batchActive = batch.active && batch.kind == BatchKind.NORMAL
    val filteredIds = remember(filtered) { filtered.map { it.id } }
    LaunchedEffect(batchActive, filteredIds) { if (batchActive) batch.updateCandidates(filteredIds) }
    LazyColumn(
        state = listState, modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = if (batchActive) 58.dp else 4.dp,
            bottom = 118.dp + if (batchActive) 72.dp else 0.dp,
        ),
    ) {
        if (!batchActive) {
            item(key = "head") {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    HomeHeader(theme, state, vm, onOpenSearch, onLocate)
                    if (theme.isSignal) SignalMarquee(theme, state, vm, groups)
                    Spacer(Modifier.height(if (theme.isSignal) 12.dp else 6.dp))
                    HeroPlayer(theme, state, vm, { st -> vm.clearRowMenuHint(); onMore(st) }, onEditFreq, onOpenLines = onOpenLines, onOpenEq = onOpenEq, onOpenEpg = onOpenEpg, onOpenRecordings = onOpenRecordings)
                }
            }
            if (!theme.isInk) {
                item(key = "search") {
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        SearchPill(theme, "搜索国内电台、频率或城市", "${state.all.size} 台", onClick = onOpenSearch)
                    }
                }
            }
            item(key = "chips") {
                ChipScroller {
                    ThemedChip(theme, "全部本地", chipEff == "all", { onChip("all") })
                    // 首页显示哪些集合芯片 + 自定义分组芯片（用户可自定义；芯片条末尾「＋」可改）
                    state.homeChips.forEach { key ->
                        ThemedChip(theme, chipLabel(key), chipEff == key, { onChip(key) })
                    }
                    ThemedChip(theme, "＋", false, { onCustomizeChips() })
                }
            }
            item(key = "sort") {
                val sortActive = state.homeSort != StationSort.DEFAULT
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.homeSort == StationSort.MANUAL && filtered.isNotEmpty()) {
                        Text(
                            "手动排序中，可在排序里用 ↑ ↓ 调整顺序",
                            color = theme.muted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    Text(
                        text = "排序：" + StationSort.label(state.homeSort) + " ▾",
                        color = if (!sortActive) theme.inkSoft else if (theme.isSignal || theme.isGlass) theme.accent else theme.accent2,
                        fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onOpenSort(filtered.map { it.id }) }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
            }
            item(key = "sec") {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    val secTitle = when {
                        chipEff == "prov" -> "本省电台"
                        chipEff == "cn" -> "央广电台"
                        chipEff == "fav" -> "我收藏的电台"
                        chipEff == "recent" -> "播放历史"
                        HomeChips.isGroupKey(chipEff) -> "「${chipLabel(chipEff)}」分组"
                        chipEff.startsWith("cat:") -> HomeChips.label(chipEff) + "电台"
                        else -> "本地电台"
                    }
                    SectionHeader(
                        theme, secTitle,
                        sub = if (chipEff == "fav" || chipEff == "recent" || HomeChips.isGroupKey(chipEff)) "${filtered.size} 台"
                        else if (groups.hasGeo) "${filtered.size} 台 · ${groups.cityName.ifBlank { groups.provName }}"
                        else "${filtered.size} 台",
                        action = "全部 →", onAction = onOpenAll,
                        action2 = if (filtered.isNotEmpty()) "批量管理" else null,
                        onAction2 = { batch.start(BatchKind.NORMAL, null, filteredIds) },
                    )
                }
            }
            if (filtered.isNotEmpty() && (groups.hasGeo || HomeChips.isGroupKey(chipEff))) {
                item(key = "cards") {
                    StationCardsRow(theme, state, vm, filtered, cardsState)
                }
            }
        }
        if (!batchActive && !groups.hasGeo) {
            item(key = "cta") {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    EmptyHintCard(
                        theme, "定位本地电台",
                        "允许定位后自动筛出本市、本省与央广电台；也可以直接手动选择省份。",
                        action = {
                            ThemedButton(
                                theme, if (state.locating) "定位中…" else "定位本地电台", Modifier.width(190.dp),
                                BtnTone.PRIMARY, icon = GlyphKind.PIN, onClick = onLocate,
                            )
                        },
                    )
                    Text("手动选择省份", color = theme.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
                    state.provs.filter { it.id != "cn" }.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { p ->
                                ThemedButton(theme, p.name, Modifier.weight(1f), BtnTone.SECONDARY, height = 38.dp, textSize = 12.sp, onClick = { onPickProvince(p.id) })
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
        if (!batchActive && filtered.isEmpty() && (groups.hasGeo || HomeChips.isGroupKey(chipEff))) {
            item(key = "empty") {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    when {
                        chipEff == "fav" -> EmptyHintCard(theme, "还没有收藏", "点电台行右侧的 ♥ 就能收藏，会出现在这里。")
                        chipEff == "recent" -> EmptyHintCard(theme, "还没有播放历史", "听过的电台会自动记在这里，最多 20 个。")
                        HomeChips.isGroupKey(chipEff) -> EmptyHintCard(
                            theme, "「${chipLabel(chipEff)}」分组还没有电台",
                            "在任意电台的 ⋯ 菜单里选「加入分组」就能把它拉进来；也可在首页芯片条「＋」里管理分组。",
                        )
                        else -> EmptyHintCard(theme, "这个筛选下没有电台", "换个筛选，或者去「全部」里逛逛。")
                    }
                }
            }
        }
        if (filtered.isNotEmpty()) {
            stationItems(theme, state, vm, filtered, onMore, onPlay = { st ->
                // 首页点击：直接播放当前电台（不再跳到收藏 / 历史页）；播放队列 = 当前首页芯片的列表
                vm.play(st, filtered)
            }, batch = batch)
        }
    }
}

// ============================================================================
// 全部
// ============================================================================

@Composable
fun AllPage(
    theme: AppTheme,
    state: UiState,
    vm: RadioViewModel,
    batch: BatchState,
    list: List<Station>,
    provFilter: String,
    onProvFilter: (String) -> Unit,
    cityFilter: String,
    onCityFilter: (String) -> Unit,
    catFilter: String,
    onCatFilter: (String) -> Unit,
    query: String,
    onQuery: (String) -> Unit,
    hasMore: Boolean,
    onShowMore: () -> Unit,
    onMore: (Station) -> Unit,
    queueList: List<Station> = list,
    modifier: Modifier = Modifier,
) {
    val cities = remember(state.provs, provFilter) {
        state.provs.firstOrNull { it.id == provFilter }?.cities ?: emptyList()
    }
    // 流式加载：滑到距底 8 项时自动加载下一批（虚拟化由 LazyColumn 保证）
    val allListState = rememberLazyListState()
    LaunchedEffect(allListState, hasMore, list.size, batch.active) {
        snapshotFlow {
            val info = allListState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 8
        }.collect { nearEnd ->
            // 批量多选期间冻结分页加载，避免可全选/已选集合随滚动不停变化
            if (!batch.active && nearEnd && hasMore) onShowMore()
        }
    }
    val batchActive = batch.active && batch.kind == BatchKind.NORMAL
    val listIds = remember(list) { list.map { it.id } }
    LaunchedEffect(batchActive, listIds) { if (batchActive) batch.updateCandidates(listIds) }
    LazyColumn(
        state = allListState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = if (batchActive) 58.dp else 4.dp,
            bottom = 118.dp + if (batchActive) 72.dp else 0.dp,
        ),
    ) {
        if (!batchActive) {
            item(key = "search") {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    ThemedField(theme, query, onQuery, Modifier.fillMaxWidth(), placeholder = "搜索电台名称 / 频率 / 城市", singleLine = true)
                }
            }
            item(key = "prov") {
                ChipScroller {
                    ThemedChip(theme, "全部", provFilter == "all", { onProvFilter("all") })
                    ThemedChip(theme, "央广", provFilter == "cn", { onProvFilter("cn") })
                    ThemedChip(theme, "其他", provFilter == "other", { onProvFilter("other") })
                    state.provs.filter { it.id != "cn" && it.id != "other" }.forEach { p ->
                        ThemedChip(theme, p.name, provFilter == p.id, { onProvFilter(p.id) })
                    }
                }
            }
            if (cities.isNotEmpty() && provFilter != "cn" && provFilter != "other") {
                item(key = "city") {
                    Box(Modifier.padding(top = 8.dp)) {
                        ChipScroller {
                            ThemedChip(theme, "全省", cityFilter.isEmpty(), { onCityFilter("") })
                            cities.forEach { c ->
                                ThemedChip(theme, c.name, cityFilter == c.name, { onCityFilter(if (cityFilter == c.name) "" else c.name) })
                            }
                        }
                    }
                }
            }
            item(key = "cat") {
                Box(Modifier.padding(top = 8.dp)) {
                    ChipScroller {
                        ThemedChip(theme, "全部分类", catFilter == "all", { onCatFilter("all") })
                        Cats.formOptions.forEach { (code, label) ->
                            ThemedChip(theme, label, catFilter == code, { onCatFilter(code) })
                        }
                    }
                }
            }
            item(key = "sec") {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    SectionHeader(
                        theme, if (query.isBlank()) "全部电台" else "搜索结果", sub = "${list.size}",
                        action = if (list.isNotEmpty()) "批量管理" else null,
                        onAction = if (list.isNotEmpty()) ({ batch.start(BatchKind.NORMAL, null, listIds) }) else null,
                    )
                }
            }
        }
        if (list.isEmpty()) {
            if (!batchActive) item(key = "empty") { Box(Modifier.padding(horizontal = 16.dp)) { EmptyHintCard(theme, "没有找到电台", "换个关键词或筛选条件试试。") } }
        } else {
            stationItems(theme, state, vm, list, onMore, queueList = queueList, batch = batch)
        }
        if (!batchActive && hasMore) {
            // 骨架屏：滑动到这里时下一批已在加载，占位行避免白屏跳动
            items(3) { StationRowSkeleton(theme) }
            item(key = "more") {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("继续下滑加载更多", color = theme.muted, fontSize = 11.sp)
                }
            }
        }
    }
}

// ============================================================================
// 收藏
// ============================================================================

@Composable
fun FavPage(
    theme: AppTheme,
    state: UiState,
    vm: RadioViewModel,
    batch: BatchState,
    recent: List<Station>,
    favs: List<Station>,
    onMore: (Station) -> Unit,
    modifier: Modifier = Modifier,
) {
    val batchActive = batch.active && batch.kind == BatchKind.NORMAL
    val favIds = remember(favs) { favs.map { it.id } }
    LaunchedEffect(batchActive, favIds) { if (batchActive) batch.updateCandidates(favIds) }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = if (batchActive) 58.dp else 6.dp,
            bottom = 118.dp + if (batchActive) 72.dp else 0.dp,
        ),
    ) {
        if (!batchActive) {
            item(key = "h_fav") {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    SectionHeader(
                        theme, "我的收藏", sub = "${favs.size}",
                        action = if (favs.isNotEmpty()) "批量管理" else null,
                        onAction = if (favs.isNotEmpty()) ({ batch.start(BatchKind.NORMAL, null, favIds) }) else null,
                    )
                }
            }
        }
        if (favs.isEmpty()) {
            item(key = "empty") { Box(Modifier.padding(horizontal = 16.dp)) { EmptyHintCard(theme, "还没有收藏", "在电台行里点 ♥，或在播放器上点收藏。") } }
        } else {
            stationItems(theme, state, vm, favs, onMore, batch = batch)
        }
    }
}

// ============================================================================
// 自定义
// ============================================================================

@Composable
fun CustomPage(
    theme: AppTheme,
    state: UiState,
    vm: RadioViewModel,
    batch: BatchState,
    list: List<Station>,
    onMore: (Station) -> Unit,
    modifier: Modifier = Modifier,
) {
    val batchActive = batch.active && batch.kind == BatchKind.NORMAL
    val listIds = remember(list) { list.map { it.id } }
    LaunchedEffect(batchActive, listIds) { if (batchActive) batch.updateCandidates(listIds) }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = if (batchActive) 58.dp else 8.dp,
            bottom = 118.dp + if (batchActive) 72.dp else 0.dp,
        ),
    ) {
        if (!batchActive) {
            item(key = "sec") {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    SectionHeader(
                        theme, "我的自定义电台", sub = "${list.size}",
                        action = if (list.isNotEmpty()) "批量管理" else null,
                        onAction = if (list.isNotEmpty()) ({ batch.start(BatchKind.NORMAL, null, listIds) }) else null,
                    )
                }
            }
        }
        if (list.isEmpty()) {
            item(key = "empty") {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    EmptyHintCard(theme, "还没有自定义电台", "到「管理」→ 自定义电台 里添加：直接用链接添加、选取 M3U/TXT 文件导入，或粘贴文本批量导入。")
                }
            }
        } else {
            stationItems(theme, state, vm, list, onMore, batch = batch)
        }
    }
}

// ============================================================================
// 管理（体检 / 失效重配 / 隐藏 / 回收站 / 睡眠 / 备份 / 主题）
// ============================================================================

@Composable
private fun ManageCard(
    theme: AppTheme,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).cardSurface(theme).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = theme.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp)
            if (subtitle != null) {
                Spacer(Modifier.width(8.dp))
                Text(subtitle, color = theme.muted, fontSize = 11.sp, maxLines = 1)
            }
        }
        Spacer(Modifier.height(6.dp))
        content()
    }
}

@Composable
private fun ManageRow(theme: AppTheme, name: String, meta: String, actions: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp).clip(RoundedCornerShape(if (theme.isSignal) 8.dp else 14.dp))
            .background(if (theme.isSignal) Color.White.copy(alpha = 0.75f) else theme.cardBg.copy(alpha = 0.6f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, color = theme.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(meta, color = theme.muted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { actions() }
    }
}

@Composable
fun ManagePage(
    theme: AppTheme,
    state: UiState,
    vm: RadioViewModel,
    batch: BatchState? = null,
    onBatchConfirm: (BatchConfirmKind, List<String>) -> Unit = { _, _ -> },
    onOpenDead: () -> Unit,
    onBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    onBluetooth: () -> Unit = {},
    onToggleIsland: (Boolean) -> Unit = {},
    onOpenEq: () -> Unit = {},
    onOpenRecordings: () -> Unit = {},
    onAddByLink: () -> Unit = {},
    onPickFile: () -> Unit = {},
    onImportM3u: () -> Unit = {},
    onResetLib: () -> Unit,
    onCopyQq: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val deadList = remember(state.all, state.dead) { state.all.filter { it.id in state.dead } }
    val hiddenList = remember(state.all, state.hidden, state.dead) { state.all.filter { it.id in state.hidden && it.id !in state.dead } }
    val deletedList = remember(state.all, state.deleted) { state.all.filter { it.id in state.deleted } }
    var geoPickOpen by remember { mutableStateOf(false) }
    var geoPickProv by remember { mutableStateOf<String?>(null) }
    val nowRecycle = System.currentTimeMillis()

    // 回收站/已隐藏的批量多选：与其它列表共用顶部选择条与底部操作条（AppRoot 按 batch.kind 给动作）
    val batchSelecting = batch != null && batch.active &&
        (batch.kind == BatchKind.HIDDEN || batch.kind == BatchKind.DELETED)
    if (batchSelecting) {
        val b = batch!!
        val kind = b.kind
        val selList = if (kind == BatchKind.HIDDEN) hiddenList else deletedList
        val selIds = selList.map { it.id }
        LaunchedEffect(kind, selIds) { b.updateCandidates(selIds) }
        LazyColumn(
            modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 58.dp, bottom = 190.dp),
        ) {
            item(key = "bsel_head") {
                Column(Modifier.fillMaxWidth()) {
                    Box(Modifier.padding(horizontal = 16.dp)) {
                        SectionHeader(
                            theme,
                            if (kind == BatchKind.HIDDEN) "已隐藏 · 批量管理" else "回收站 · 批量管理",
                            sub = "${selList.size} 台",
                        )
                    }
                    Text(
                        if (kind == BatchKind.HIDDEN) "勾选后可在底部批量取消隐藏；自定义电台还可批量删除（目录电台只能隐藏）。"
                        else "勾选后可在底部批量恢复或彻底删除；回收站内电台保留 ${RecycleBin.TTL_DAYS} 天后自动彻底删除。",
                        color = theme.muted, fontSize = 11.5.sp, lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    )
                }
            }
            if (selList.isEmpty()) {
                item(key = "bsel_empty") {
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        EmptyHintCard(theme, "列表为空", "没有可批量操作的电台。")
                    }
                }
            } else {
                itemsIndexed(selList, key = { _, st -> "bsel_${st.id}" }) { idx, st ->
                    val meta = stationMeta(st, vm) + recycleSuffix(state.deletedAt[st.id], nowRecycle, kind == BatchKind.DELETED)
                    StationRowThemed(
                        theme = theme, st = st, index = idx, playing = isCurrentRow(state, st), fav = st.id in state.favs, meta = meta,
                        onClick = { b.toggle(st.id) }, onFav = {}, onMore = {},
                        selectionMode = true, selected = st.id in b.selected,
                        onToggleSelect = { b.toggle(st.id) },
                        modifier = if (theme.isInk) Modifier.padding(horizontal = 6.dp) else Modifier.padding(horizontal = 16.dp, vertical = 3.dp),
                        tags = tagsOf(st, state),
                        program = programLineOf(state, st, pausedPrefix = true),
                    )
                }
            }
        }
        return
    }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 124.dp)) {
        // 定位与地区（手动重新定位 / 手动选择地区 / 清除定位）
        item(key = "geo") {
            val g = state.geo
            val geoInfo = if (g == null) {
                "尚未定位：冷启动或点击「重新定位」时会主动请求系统定位权限；也可手动选择地区。"
            } else buildString {
                append("当前：").append(vm.provName(g.prov))
                if (g.city.isNotBlank()) append(" · ").append(g.city)
                append("（").append(vm.locSrcLabel(g.src))
                g.acc?.let { append(" · 精度约 ").append(fmtAcc(it)) }
                if (g.at > 0) append(" · ").append(fmtTime(g.at))
                append("）")
            }
            ManageCard(theme, "定位与地区", subtitle = if (state.locating) "定位中…" else g?.let { vm.locSrcLabel(it.src) } ?: "未定位") {
                Text(geoInfo, color = theme.muted, fontSize = 12.sp, lineHeight = 18.sp)
                if (g?.src == "ip") {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "当前是网络位置（按运营商出口 IP 估算），可能不准；可点「重新定位」用系统定位，或手动选择地区。",
                        color = theme.muted, fontSize = 11.sp, lineHeight = 16.sp,
                    )
                }
                Spacer(Modifier.height(10.dp))
                ThemedButton(
                    theme,
                    if (state.locating) "定位中…" else "重新定位",
                    Modifier.fillMaxWidth(), BtnTone.PRIMARY, icon = GlyphKind.PIN,
                    enabled = !state.locating, height = 44.dp,
                    onClick = { vm.locateManually() },
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedButton(
                        theme, if (geoPickOpen) "收起手动选择" else "手动选择地区",
                        Modifier.weight(1f), BtnTone.SECONDARY, height = 38.dp, textSize = 12.sp,
                        onClick = { geoPickOpen = !geoPickOpen; geoPickProv = null },
                    )
                    if (g != null) {
                        ThemedButton(
                            theme, "清除定位", Modifier.weight(1f), BtnTone.SECONDARY, height = 38.dp, textSize = 12.sp,
                            onClick = { geoPickOpen = false; geoPickProv = null; vm.clearGeo() },
                        )
                    }
                }
                if (geoPickOpen) {
                    Spacer(Modifier.height(10.dp))
                    val provs = state.provs.filter { it.id != "cn" && it.id != "other" }
                    val pickP = geoPickProv
                    if (pickP == null) {
                        Text("选择省份", color = theme.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        provs.chunked(3).forEach { row ->
                            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEach { p ->
                                    ThemedButton(theme, p.name, Modifier.weight(1f), BtnTone.SECONDARY, height = 36.dp, textSize = 11.sp, onClick = { geoPickProv = p.id })
                                }
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    } else {
                        val p = provs.firstOrNull { it.id == pickP }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ThemedButton(theme, "◀ 返回省份", Modifier.width(110.dp), BtnTone.SECONDARY, height = 34.dp, textSize = 11.sp, onClick = { geoPickProv = null })
                            Text("${p?.name ?: ""} · 选择城市", color = theme.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(8.dp))
                        if (p != null) {
                            ThemedButton(
                                theme, "仅选 ${p.name}（不指定城市）", Modifier.fillMaxWidth(), BtnTone.SECONDARY, height = 36.dp, textSize = 11.sp,
                                onClick = { geoPickOpen = false; geoPickProv = null; vm.setGeoManual(p.id) },
                            )
                            Spacer(Modifier.height(6.dp))
                            vm.cityNamesOfProv(p.id).chunked(3).forEach { row ->
                                Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    row.forEach { c ->
                                        ThemedButton(theme, c, Modifier.weight(1f), BtnTone.SECONDARY, height = 36.dp, textSize = 11.sp, onClick = { geoPickOpen = false; geoPickProv = null; vm.setGeoManual(p.id, c) })
                                    }
                                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            }
        }
        // 体检
        item(key = "scan") {
            ManageCard(theme, "电台体检 · 一键测试") {
                Text(
                    "逐个探测当前列表：失效的自动隐藏并记入「失效电台」。之后可用「自动换源」联网重新获取地址，或逐个手动重新配置。",
                    color = theme.muted, fontSize = 12.sp, lineHeight = 18.sp,
                )
                Spacer(Modifier.height(10.dp))
                if (state.scan.running) {
                    val frac = if (state.scan.total > 0) state.scan.done.toFloat() / state.scan.total else 0f
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(theme.muted.copy(alpha = 0.25f))) {
                        Box(Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).fillMaxHeight().background(Brush.horizontalGradient(theme.spectrum)))
                    }
                    Text(
                        "正在检测 ${state.scan.done}/${state.scan.total} · 当前：${state.scan.current} · 失效 ${state.scan.dead}",
                        color = theme.muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(8.dp))
                    ThemedButton(theme, "停止体检", Modifier.fillMaxWidth(), BtnTone.SECONDARY, onClick = { vm.cancelScan() })
                } else {
                    ThemedButton(theme, "开始体检（当前 ${state.visible.size} 台）", Modifier.fillMaxWidth(), BtnTone.PRIMARY, icon = GlyphKind.WAVE, onClick = { vm.startScan() })
                }
                state.lastScan?.let { ls ->
                    Text(
                        "上次体检：${fmtTime(ls.at)} · 测试 ${ls.total} 台，失效 ${ls.dead} 台" + if (ls.skipped > 0) "（${ls.skipped} 台无地址跳过）" else "",
                        color = theme.muted, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
        // 线路同步（手动 → 存本地）
        item(key = "sync") {
            val sy = state.sync
            val g = state.global
            ManageCard(theme, "更新电台", subtitle = "主源 RoamDial") {
                Text(
                    "从 RoamDial 拉取最新的电台名称清单（这个网站的台列表会不定期更新）。" +
                        "只更新名称 / 分类 / 国家，**不会改动已存在本地的流链接**；" +
                        "没有链接的台会在第一次播放时自动获取并保存。",
                    color = theme.muted, fontSize = 12.sp, lineHeight = 18.sp,
                )
                Spacer(Modifier.height(10.dp))
                if (g.catalogLoading) {
                    Text("正在更新电台清单…（约 4.4 万台，首次约 3-10 秒）", color = theme.ink, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    ThemedButton(theme, "更新中…", Modifier.fillMaxWidth(), BtnTone.SECONDARY, enabled = false, height = 44.dp, onClick = {})
                } else {
                    ThemedButton(
                        theme,
                        if (g.catalogReady) "更新电台清单（当前 ${g.catalogSize} 台）" else "更新电台清单",
                        Modifier.fillMaxWidth(), BtnTone.PRIMARY, icon = GlyphKind.REFRESH, height = 46.dp,
                        onClick = { vm.updateStations() },
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        when {
                            sy.lastAt > 0 -> "上次更新：${fmtTime(sy.lastAt)}"
                            g.catalogReady -> "已缓存 ${g.catalogSize} 台名称" + if (g.catalogBuiltAt.isNotBlank()) " · 快照 ${g.catalogBuiltAt.take(16)}" else ""
                            else -> "尚未更新过，进入「全球」页会自动更新一次"
                        },
                        color = theme.muted, fontSize = 11.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "已缓存流链接：${StreamStore.count(appContext())} 台（播放过一次即保存）",
                        color = theme.muted, fontSize = 11.sp,
                    )
                }
            }
        }
        // 失效电台
        item(key = "dead") {
            ManageCard(theme, "失效电台", subtitle = "${deadList.size} 台") {
                if (deadList.isEmpty()) {
                    Text("暂无失效电台。体检失败或被手动标记的电台会出现在这里。", color = theme.muted, fontSize = 12.sp, lineHeight = 18.sp)
                } else {
                    Text(
                        "已自动隐藏。「自动换源」会先从网上重新拉取这些台的最新地址（主源 RoamDial），" +
                            "拿到能用的就写回本地；联网也不通时才回退本地备用源。",
                        color = theme.muted, fontSize = 12.sp, lineHeight = 18.sp,
                    )
                    deadList.take(3).forEach { st ->
                        Text("· ${st.name}" + if (st.city.isNotBlank()) "（${st.city}）" else "", color = theme.ink, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
                    }
                    if (deadList.size > 3) Text("… 共 ${deadList.size} 个", color = theme.muted, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp))
                    Spacer(Modifier.height(10.dp))
                    val fixing = state.sync.running
                    if (fixing) {
                        Text(
                            "正在联网换源 ${state.sync.done}/${state.sync.total} · 已修复 ${state.sync.updated} 台" +
                                if (state.sync.current.isNotBlank()) "\n当前：${state.sync.current}" else "",
                            color = theme.ink, fontSize = 12.sp, lineHeight = 18.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ThemedButton(theme, "重新配置", Modifier.weight(1f), BtnTone.SECONDARY, icon = GlyphKind.EDIT, height = 42.dp, onClick = onOpenDead)
                            ThemedButton(theme, "停止", Modifier.weight(1f), BtnTone.DANGER, height = 42.dp, onClick = { vm.cancelSync() })
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ThemedButton(theme, "重新配置", Modifier.weight(1f), BtnTone.PRIMARY, icon = GlyphKind.EDIT, height = 42.dp, onClick = onOpenDead)
                            ThemedButton(theme, "自动换源（联网）", Modifier.weight(1f), BtnTone.SECONDARY, icon = GlyphKind.REFRESH, height = 42.dp, onClick = { vm.autoFixDead() })
                        }
                    }
                }
            }
        }
        // 已隐藏
        item(key = "hid_head") {
            ManageCard(theme, "已隐藏", subtitle = "${hiddenList.size} 台") {
                Text(
                    if (hiddenList.isEmpty()) "没有被隐藏的电台。" else "隐藏的电台不再出现在列表与体检中，数据保留，可随时恢复；目录电台不支持删除，只能隐藏。",
                    color = theme.muted, fontSize = 12.sp, lineHeight = 18.sp,
                )
                if (hiddenList.isNotEmpty() && batch != null) {
                    Spacer(Modifier.height(10.dp))
                    ThemedButton(
                        theme, "批量管理已隐藏电台", Modifier.fillMaxWidth(), BtnTone.SECONDARY, height = 36.dp, textSize = 12.sp,
                        onClick = { batch.start(BatchKind.HIDDEN, null, hiddenList.map { it.id }) },
                    )
                }
            }
        }
        itemsIndexed(hiddenList, key = { _, s -> "hid_${s.id}" }) { _, st ->
            ManageRow(theme, st.name, stationMeta(st, vm)) {
                ThemedButton(theme, "恢复", height = 30.dp, textSize = 11.5.sp, tone = BtnTone.SECONDARY, onClick = { vm.unhide(st.id) })
            }
        }
        // 回收站（保留 7 天，到期自动彻底删除）
        item(key = "del_head") {
            ManageCard(theme, "已删除 · 回收站", subtitle = "${deletedList.size} 台") {
                Text(
                    if (deletedList.isEmpty()) "回收站是空的（删除的自定义电台保留 ${RecycleBin.TTL_DAYS} 天后自动彻底删除）。"
                    else "删除的自定义电台会进这里，保留 ${RecycleBin.TTL_DAYS} 天后自动彻底删除；可恢复或立即彻底移除。",
                    color = theme.muted, fontSize = 12.sp, lineHeight = 18.sp,
                )
                if (deletedList.isNotEmpty() && batch != null) {
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemedButton(
                            theme, "批量管理", Modifier.weight(1f), BtnTone.SECONDARY, height = 36.dp, textSize = 12.sp,
                            onClick = { batch.start(BatchKind.DELETED, null, deletedList.map { it.id }) },
                        )
                        ThemedButton(
                            theme, "清空回收站", Modifier.weight(1f), BtnTone.DANGER, height = 36.dp, textSize = 12.sp,
                            onClick = { onBatchConfirm(BatchConfirmKind.CLEAR_RECYCLE, deletedList.map { it.id }) },
                        )
                    }
                }
            }
        }
        itemsIndexed(deletedList, key = { _, s -> "del_${s.id}" }) { _, st ->
            val meta = stationMeta(st, vm) + recycleSuffix(state.deletedAt[st.id], nowRecycle, true)
            ManageRow(theme, st.name, meta) {
                ThemedButton(theme, "恢复", height = 30.dp, textSize = 11.5.sp, tone = BtnTone.SECONDARY, onClick = { vm.restoreDeleted(st.id) })
                ThemedButton(
                    theme, "彻底删除", height = 30.dp, textSize = 11.5.sp, tone = BtnTone.DANGER,
                    onClick = {
                        // 手机端走二次确认（车机管理页未接入批量弹层时保持直接删除原行为）
                        if (batch != null) onBatchConfirm(BatchConfirmKind.PURGE, listOf(st.id)) else vm.purge(st.id)
                    },
                )
            }
        }
        // 睡眠定时
        item(key = "sleep") {
            ManageCard(theme, "睡眠定时") {
                val remain = state.sleepRemainSec
                Text(
                    if (remain != null) "将在 ${remain / 60} 分 ${remain % 60} 秒后停止播放（最后 15 秒渐隐）" else "到点自动停止播放，适合睡前收听。",
                    color = theme.muted, fontSize = 12.sp, lineHeight = 18.sp,
                )
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to "关闭", 15 to "15 分", 30 to "30 分", 60 to "60 分", 90 to "90 分").forEachIndexed { i, (min, label) ->
                        ThemedChip(theme, label, remain == null && min == 0, { vm.setSleep(min) }, Modifier.weight(1f), null)
                    }
                }
            }
        }
        // 备份恢复
        item(key = "backup") {
            ManageCard(theme, "备份与恢复") {
                Text("备份内容：收藏、预设、隐藏/删除、自定义电台、改过的线路、失效记录与定位。", color = theme.muted, fontSize = 12.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedButton(theme, "导出备份", Modifier.weight(1f), BtnTone.SECONDARY, icon = GlyphKind.COPY, height = 42.dp, onClick = onBackup)
                    ThemedButton(theme, "导入备份", Modifier.weight(1f), BtnTone.SECONDARY, icon = GlyphKind.REFRESH, height = 42.dp, onClick = onRestoreBackup)
                }
                Spacer(Modifier.height(8.dp))
                ThemedButton(theme, "蓝牙同步到另一台设备", Modifier.fillMaxWidth(), BtnTone.PRIMARY, icon = GlyphKind.GLOBE, height = 42.dp, onClick = onBluetooth)
                Spacer(Modifier.height(8.dp))
                ThemedButton(theme, "恢复初始电台库（清空本地改动）", Modifier.fillMaxWidth(), BtnTone.SECONDARY, icon = GlyphKind.BAN, height = 42.dp, onClick = onResetLib)
            }
        }
        // 音效 · 均衡器（EQ + 响度均衡 + 低音 / 环绕 / 混响）
        item(key = "eq") {
            ManageCard(theme, "音效 · EQ / 低音 / 环绕 / 混响 / 响度 / 调谐") {
                val eqLine = if (state.eqEnabled) "EQ 已开启 · 预设：${com.chunlei.radio.player.AudioEq.presetLabel(state.eqPreset)}"
                else "EQ 已关闭（打开后可选预设或手动拖动 10 段增益，点滑杆/档位会自动开启，实时生效）"
                val loudLine = if (state.loudnessEnabled) "响度均衡已开启 · ${com.chunlei.radio.player.AudioLoudness.levelLabel(state.loudnessLevel)}（自动拉平各台音量）"
                else "响度均衡已关闭（按台自动拉平音量）"
                val tuneLine = if (state.tuneNoiseEnabled) {
                    if (state.tuneCustomSoundName.isBlank()) "切台调谐声已开启（默认调频沙沙声衔接）"
                    else "切台调谐声已开启（自定义过渡声：${state.tuneCustomSoundName}）"
                } else "切台调谐声已关闭"
                val fxExtra = com.chunlei.radio.player.AudioFx.labelOfState().let { if (it.isNotBlank()) "\n$it" else "" }
                Text(
                    "$eqLine\n$loudLine\n$tuneLine$fxExtra",
                    color = theme.muted, fontSize = 12.sp, lineHeight = 18.sp,
                )
                Spacer(Modifier.height(10.dp))
                ThemedButton(theme, "打开音效设置", Modifier.fillMaxWidth(), BtnTone.SECONDARY, height = 42.dp, onClick = onOpenEq)
            }
        }
        // 电台录制（总开关 + 录制格式设置 + 我的录音入口）
        item(key = "rec") {
            ManageCard(
                theme, "电台录制",
                subtitle = when {
                    !state.recEnabled -> "已关闭"
                    state.recActive -> "录制中"
                    else -> "${state.recordings.size} 段"
                },
            ) {
                // 录音功能总开关（默认开启）：关闭后底部「录音」页与播放页录制按钮隐藏，已录制文件保留
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("录音功能", color = theme.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(
                            if (state.recEnabled) "开启中：底部显示「录音」页，播放页显示录制按钮"
                            else "已关闭：底部「录音」页与播放页录制按钮隐藏（已录制的文件仍保留）",
                            color = theme.muted, fontSize = 11.sp, lineHeight = 16.sp,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    ThemedChip(theme, "关闭", !state.recEnabled, { vm.setRecEnabled(false) })
                    Spacer(Modifier.width(6.dp))
                    ThemedChip(theme, "开启", state.recEnabled, { vm.setRecEnabled(true) })
                }
                if (state.recEnabled) {
                    Spacer(Modifier.height(12.dp))
                    Text("录制格式（下次录制生效）", color = theme.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(5.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ThemedChip(theme, RecordingMeta.formatLabel(RecFormat.WAV), state.recFormat == RecFormat.WAV, { vm.setRecFormat(RecFormat.WAV) })
                        ThemedChip(theme, RecordingMeta.formatLabel(RecFormat.M4A), state.recFormat == RecFormat.M4A, { vm.setRecFormat(RecFormat.M4A) })
                    }
                    Spacer(Modifier.height(9.dp))
                    Text("采样率", color = theme.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(5.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ThemedChip(theme, "跟随原流", state.recSampleRate == RecordingSettings.SAMPLE_FOLLOW, { vm.setRecSampleRate(RecordingSettings.SAMPLE_FOLLOW) })
                        ThemedChip(theme, "44.1 kHz", state.recSampleRate == 44100, { vm.setRecSampleRate(44100) })
                        ThemedChip(theme, "48 kHz", state.recSampleRate == 48000, { vm.setRecSampleRate(48000) })
                    }
                    Spacer(Modifier.height(9.dp))
                    Text("声道", color = theme.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(5.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ThemedChip(theme, "立体声", state.recChannels == 2, { vm.setRecChannels(2) })
                        ThemedChip(theme, "单声道", state.recChannels == 1, { vm.setRecChannels(1) })
                    }
                    if (state.recFormat == RecFormat.M4A) {
                        Spacer(Modifier.height(9.dp))
                        Text("AAC 码率（仅 M4A）", color = theme.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(5.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            RecordingSettings.BITRATE_OPTIONS.forEach { kbps ->
                                ThemedChip(theme, "$kbps kbps", state.recAacBitrate == kbps, { vm.setRecAacBitrate(kbps) })
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    val recLine = when {
                        state.recActive -> "正在录制：${state.recTitle} · ${RecordingMeta.formatDuration(state.recElapsedMs)} · ${RecordingMeta.formatSize(state.recSizeBytes)}"
                        state.recordings.isEmpty() -> "还没有录音：播放电台时点播放页的录制按钮（圆点图标）即可开始。"
                        else -> "已录 ${state.recordings.size} 段 · 共 ${RecordingMeta.formatSize(state.recordings.sumOf { it.sizeBytes })} · 最新：${state.recordings.first().stationName}"
                    }
                    val fmtNow = buildString {
                        append(RecordingMeta.qualityText(
                            state.recFormat, state.recSampleRate, state.recChannels,
                            if (state.recFormat == RecFormat.M4A) state.recAacBitrate else 0,
                        ))
                        if (state.recSampleRate == 0) append(" · 采样率跟随原流")
                    }
                    val activeNow = if (state.recActive) buildString {
                        val af = state.recActiveFormat.ifBlank { state.recFormat }
                        val ach = state.recActiveChannels.takeIf { it > 0 } ?: state.recChannels
                        val abr = if (af == RecFormat.M4A) state.recActiveBitrate.takeIf { it > 0 } ?: state.recAacBitrate else 0
                        append(RecordingMeta.qualityText(af, state.recActiveSampleRate, ach, abr))
                        if (state.recActiveFormat.isNotBlank() && state.recActiveSampleRate == 0) append(" · 采样率跟随原流")
                    } else ""
                    Text(
                        buildString {
                            append(recLine)
                            append("\n当前设置（下次录制生效）：").append(fmtNow)
                            if (activeNow.isNotEmpty()) append("\n本次录制：").append(activeNow)
                        },
                        color = theme.muted, fontSize = 12.sp, lineHeight = 18.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    ThemedButton(
                        theme, if (state.recActive) "查看我的录音（录制中…）" else "打开我的录音",
                        Modifier.fillMaxWidth(), BtnTone.SECONDARY, height = 42.dp, onClick = onOpenRecordings,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "录音保存在本机（不随应用内备份 / 蓝牙同步；系统云备份已排除该目录）；" +
                        "WAV 无损（44.1kHz 立体声约 10MB/分钟，48kHz 约 11MB、单声道约 5MB），M4A 压缩（约 1MB/分钟）。" +
                        "M4A 在应用被强杀时可能无法完整收尾，重要录制建议用 WAV。",
                    color = theme.muted, fontSize = 10.5.sp, lineHeight = 15.sp,
                )
            }
        }
        // 自定义电台：添加入口（链接 / 选取文件 / 粘贴文本）
        item(key = "customAdd") {
            ManageCard(theme, "自定义电台") {
                Text(
                    "当前已添加 ${state.custom.size} 台。支持 mp3 / aac / m4a / m3u8 / 无扩展名直播流，也支持专辑·播客 RSS·蜻蜓频道页等播单链接（自动解析曲目顺序播放）；可粘贴每行「名称,地址」的多行文本。",
                    color = theme.muted, fontSize = 12.sp, lineHeight = 18.sp,
                )
                Spacer(Modifier.height(10.dp))
                ThemedButton(theme, "用链接添加电台", Modifier.fillMaxWidth(), BtnTone.PRIMARY, icon = GlyphKind.PLUS, height = 42.dp, onClick = onAddByLink)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedButton(theme, "选取文件导入", Modifier.weight(1f), BtnTone.SECONDARY, height = 42.dp, onClick = onPickFile)
                    ThemedButton(theme, "粘贴文本导入", Modifier.weight(1f), BtnTone.SECONDARY, height = 42.dp, onClick = onImportM3u)
                }
            }
        }
        // 灵动岛 / 胶囊兼容
        item(key = "island") {
            ManageCard(theme, "灵动岛 / 胶囊兼容") {
                Text(
                    "开启后改用系统 MediaStyle 通知（带封面 + 上一台 / 下一台），更容易被小米焦点通知、OPPO 流体云、荣耀灵动胶囊等系统胶囊识别，锁屏媒体卡片也会显示封面。",
                    color = theme.muted, fontSize = 12.sp, lineHeight = 18.sp,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "vivo（OriginOS 5+）：原子岛需要在「原子随身听 → 设置 → 更多设置 → 音源应用管理」里手动勾选本应用，才会显示在原子岛 / 锁屏 / 通知中心；未勾选时先显示在锁屏媒体卡片。",
                    color = theme.accent, fontSize = 12.sp, lineHeight = 18.sp,
                )
                Spacer(Modifier.height(10.dp))
                ThemedButton(
                    theme,
                    if (state.island) "已开启 · 点击恢复主题通知" else "已关闭 · 点击开启兼容",
                    Modifier.fillMaxWidth(),
                    if (state.island) BtnTone.PRIMARY else BtnTone.SECONDARY,
                    height = 42.dp,
                    onClick = { onToggleIsland(!state.island) },
                )
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedButton(
                        theme, "复制 vivo 设置路径", Modifier.weight(1f), BtnTone.SECONDARY, height = 42.dp,
                        onClick = {
                            clipboard.setText(AnnotatedString("原子随身听 → 设置 → 更多设置 → 音源应用管理"))
                        },
                    )
                    ThemedButton(
                        theme, "打开通知设置", Modifier.weight(1f), BtnTone.SECONDARY, height = 42.dp,
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }.onFailure {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                            .setData(android.net.Uri.parse("package:" + context.packageName))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }
        // 主题
        item(key = "theme") { ThemeChooserCard(theme, state.theme, { vm.setTheme(it) }) }
        // 版本更新（GitHub Release：检查到新版本自动下载 APK 并引导安装）
        item(key = "update") {
            val ctx = LocalContext.current
            UpdateCard(theme, state, onAction = { vm.onUpdateButtonClick(ctx) })
        }
        // 作者信息（内嵌）
        item(key = "author") { AuthorCard(theme, onCopyQq) }
        // 说明
        item(key = "about") {
            val cn = state.all.count { !it.world }
            val world = state.all.count { it.world }
            val g = state.global
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Text(
                    "电台总量：$cn 台国内 ＋ $world 台海外" +
                        if (g.catalogReady) "（目录共 ${g.catalogSize} 台）" else "",
                    color = theme.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, lineHeight = 18.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "· 全部电台统一来自 RoamDial 主源目录，App 内不再内置任何电台数据；国内台按省份归类，进入「首页」「中国」页。\n" +
                        "· 首次启动会拉一次电台清单（约 4 万条名称，含分类与国家），之后从本地缓存秒开；想拉最新名单点「更新电台」。\n" +
                        "· 流地址不在清单里：每台在第一次播放时自动获取并保存到本地，之后播放直接用本地地址。\n" +
                        "· 播放失败可在「体检」里批量测速，失效的用「自动换源」联网重新获取。",
                    color = theme.muted, fontSize = 11.sp, lineHeight = 17.sp,
                )
            }
        }
    }
}

/** 版本更新（管理页）：点击检查 GitHub 最新 Release；发现新版本自动下载 APK，完成后引导打开系统安装器 */
@Composable
private fun UpdateCard(theme: AppTheme, state: UiState, onAction: () -> Unit) {
    val ctx = LocalContext.current
    val curVersion = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()
    }
    ManageCard(theme, "版本更新", subtitle = "GitHub Release") {
        val status = state.updateStatus.ifBlank {
            "当前版本 v${curVersion.ifEmpty { "?" }} · 点击「版本更新」检查 GitHub 最新 Release；发现新版本会自动下载安装包并打开系统安装器。"
        }
        Text(status, color = theme.muted, fontSize = 12.sp, lineHeight = 18.sp)
        if (state.updateBusy && state.updateProgress >= 0f) {
            Spacer(Modifier.height(8.dp))
            val frac = state.updateProgress.coerceIn(0f, 1f)
            Box(
                Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp))
                    .background(theme.muted.copy(alpha = 0.22f)),
            ) {
                Box(
                    Modifier.fillMaxWidth(frac).height(5.dp).clip(RoundedCornerShape(3.dp))
                        .background(Brush.horizontalGradient(listOf(theme.accent, theme.accent2))),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        val ready = state.updateReadyPath.isNotBlank()
        val label = when {
            state.updateBusy && state.updateProgress >= 0f -> "下载中 ${(state.updateProgress * 100f).toInt()}%"
            state.updateBusy && state.updateStatus.contains("下载") -> "下载中…"
            state.updateBusy -> "正在检查更新…"
            ready -> "安装更新（${state.updateLatestTag.ifBlank { "新版本" }}）"
            else -> "版本更新（检查并下载）"
        }
        ThemedButton(
            theme, label, Modifier.fillMaxWidth(),
            if (ready) BtnTone.PRIMARY else BtnTone.SECONDARY,
            enabled = !state.updateBusy, height = 42.dp, onClick = onAction,
        )
    }
}

/** 关于作者（内嵌作者信息：Nya / QQ 2512246855 + 当前版本 + 一键复制 QQ） */
@Composable
private fun AuthorCard(theme: AppTheme, onCopyQq: () -> Unit) {
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).cardSurface(theme).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(Brush.linearGradient(theme.spectrum)),
                contentAlignment = Alignment.Center,
            ) {
                Text("N", color = theme.primaryInk, fontSize = 19.sp, fontWeight = FontWeight.Black)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "作者 · Nya", color = theme.ink, fontSize = 15.sp,
                        fontWeight = if (theme.isSignal) FontWeight.Black else FontWeight.Bold,
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.clip(RoundedCornerShape(4.dp)).background(theme.accent.copy(alpha = 0.14f)).padding(horizontal = 5.dp, vertical = 1.dp)) {
                        Text(
                            "春雷收音机 v${version.ifEmpty { "1.4.0" }}", color = theme.accent, fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1,
                        )
                    }
                }
                Text(
                    "QQ 2512246855", color = theme.inkSoft, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = 0.4.sp, modifier = Modifier.padding(top = 2.dp),
                )
            }
            ThemedButton(theme, "复制 QQ", height = 34.dp, textSize = 11.5.sp, tone = BtnTone.SECONDARY, icon = GlyphKind.COPY, onClick = onCopyQq)
        }
        Spacer(Modifier.height(8.dp))
        Text("由作者 Nya 内嵌于 App · 反馈 / 交流 QQ：2512246855", color = theme.muted, fontSize = 11.sp)
    }
}

private fun fmtTime(ts: Long): String =
    java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ts))

private fun fmtAcc(acc: Float): String =
    if (acc >= 1000f) String.format(java.util.Locale.US, "%.1f km", acc / 1000f) else "${acc.toInt()} m"

// ============================================================================
// 主题选择卡
// ============================================================================

@Composable
fun ThemeIconPreview(id: ThemeId, size: Dp = 46.dp, modifier: Modifier = Modifier) {
    val t = AppThemes.of(id)
    Box(
        modifier.size(size).clip(RoundedCornerShape(13.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            when (id) {
                ThemeId.INK -> {
                    drawRect(Brush.linearGradient(listOf(Color(0xFF121722), Color(0xFF0B0E13)), start = Offset(0f, 0f), end = Offset(w, h)))
                    val hs = listOf(0.30f, 0.52f, 0.76f, 0.44f, 0.86f, 0.56f, 0.34f)
                    val bw = w * 0.075f
                    val gap = w * 0.045f
                    val total = hs.size * bw + (hs.size - 1) * gap
                    var x = (w - total) / 2f
                    hs.forEach { hf ->
                        val bh = h * 0.5f * hf
                        drawRoundRect(
                            brush = Brush.verticalGradient(listOf(Color(0xFFFF8A66), Color(0xFFFF4E31)), startY = (h - bh) / 2f, endY = (h + bh) / 2f),
                            topLeft = Offset(x, (h - bh) / 2f), size = Size(bw, bh), cornerRadius = CornerRadius(bw / 2f),
                        )
                        x += bw + gap
                    }
                }
                ThemeId.GLASS -> {
                    drawRect(Brush.linearGradient(listOf(Color(0xFFF4E9FF), Color(0xFFFFE9DD), Color(0xFFE4F1FF), Color(0xFFE8FBF1)), start = Offset(0f, 0f), end = Offset(w, h)))
                    drawRoundRect(color = Color(0xF2FFFFFF), topLeft = Offset(w * 0.17f, h * 0.17f), size = Size(w * 0.66f, h * 0.66f), cornerRadius = CornerRadius(w * 0.17f))
                    val cx = w / 2f
                    val cy = h / 2f
                    drawCircle(brush = Brush.linearGradient(listOf(Color(0xFF8E7BFF), Color(0xFFC86BFF), Color(0xFFFF6B9A)), start = Offset(cx - w * 0.2f, cy - h * 0.2f), end = Offset(cx + w * 0.2f, cy + h * 0.2f)), radius = w * 0.21f, center = Offset(cx, cy))
                    val path = androidx.compose.ui.graphics.Path().apply {
                        moveTo(cx - w * 0.06f, cy - h * 0.1f); lineTo(cx - w * 0.06f, cy + h * 0.1f); lineTo(cx + w * 0.11f, cy); close()
                    }
                    drawPath(path, Color.White)
                }
                ThemeId.SIGNAL -> {
                    drawRect(Color(0xFFF3EFE4))
                    drawRoundRect(color = Color(0xFF121212), topLeft = Offset(w * 0.20f, h * 0.20f), size = Size(w * 0.64f, h * 0.64f), cornerRadius = CornerRadius(w * 0.12f))
                    drawRoundRect(color = Color.White, topLeft = Offset(w * 0.16f, h * 0.16f), size = Size(w * 0.64f, h * 0.64f), cornerRadius = CornerRadius(w * 0.12f))
                    drawRoundRect(color = Color(0xFF121212), topLeft = Offset(w * 0.16f, h * 0.16f), size = Size(w * 0.64f, h * 0.64f), cornerRadius = CornerRadius(w * 0.12f), style = Stroke(w * 0.055f))
                    drawCircle(Color(0xFFFF5B37), w * 0.13f, Offset(w * 0.37f, h * 0.52f))
                    drawCircle(Color(0xFF121212), w * 0.13f, Offset(w * 0.37f, h * 0.52f), style = Stroke(w * 0.04f))
                    drawRoundRect(Color(0xFF2F4BFF), Offset(w * 0.55f, h * 0.30f), Size(w * 0.15f, h * 0.15f), CornerRadius(w * 0.03f))
                }
                ThemeId.HALO -> {
                    drawRect(Color(0xFF05060A))
                    val c = Offset(w / 2f, h / 2f)
                    val r = w * 0.32f
                    drawArc(brush = Brush.sweepGradient(listOf(Color(0xFF27E1C1), Color(0xFF4C8DFF), Color(0xFFB36BFF), Color(0xFFFF5FA2), Color(0xFF27E1C1)), center = c), startAngle = 200f, sweepAngle = 270f, useCenter = false, topLeft = Offset(c.x - r, c.y - r), size = Size(r * 2, r * 2), style = Stroke(w * 0.085f, cap = StrokeCap.Round))
                    val a = Math.toRadians(110.0)
                    drawCircle(Color.White, w * 0.055f, Offset(c.x + cos(a).toFloat() * r, c.y + sin(a).toFloat() * r))
                }
            }
        }
    }
}

@Composable
fun ThemeChooserCard(theme: AppTheme, currentKey: String, onPick: (String) -> Unit) {
    val current = ThemeId.of(currentKey)
    ManageCard(theme, "外观主题", subtitle = "图标与通知控制台同步切换") {
        Text("四套主题可随时切换；切换后桌面图标与通知中心常驻控制台会一起换肤（部分桌面需几秒刷新图标）。", color = theme.muted, fontSize = 12.sp, lineHeight = 18.sp)
        Spacer(Modifier.height(10.dp))
        ThemeId.entries.toList().chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { id ->
                    val target = AppThemes.of(id)
                    val selected = id == current
                    val shape = RoundedCornerShape(16.dp)
                    Column(
                        Modifier.weight(1f)
                            .then(if (target.isSignal) Modifier.hardShadowLayer(target, 16.dp, 2.5.dp) else Modifier)
                            .clip(shape)
                            .background(if (target.dark) target.bgBase else Color.White, shape)
                            .border(if (selected) 2.dp else 1.dp, if (selected) target.accent else theme.cardBorder, shape)
                            .clickable { onPick(id.key) }
                            .padding(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ThemeIconPreview(id, 44.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(target.id.label, color = if (target.dark) Color(0xFFF2F4F8) else Color(0xFF1E1B2E), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                Text(target.id.tagline, color = if (target.dark) Color(0xFF8D97A8) else Color(0xFF7A7190), fontSize = 9.5.sp, maxLines = 2, lineHeight = 13.sp, modifier = Modifier.padding(top = 2.dp))
                            }
                            if (selected) {
                                Box(Modifier.size(18.dp).clip(CircleShape).background(target.accent), contentAlignment = Alignment.Center) {
                                    Glyph(GlyphKind.CHECK, target.accentOn, size = 11.dp, strokeWidth = 2.6.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// 底部导航（四套主题各自的导航样式）
// ============================================================================

private data class NavItem(val key: String, val label: String, val glyph: GlyphKind)

private val NAV_ITEMS = listOf(
    NavItem("local", "首页", GlyphKind.PIN),
    NavItem("all", "中国", GlyphKind.GRID),
    NavItem("global", "全球", GlyphKind.GLOBE),
    NavItem("fav", "收藏", GlyphKind.HEART),
    NavItem("custom", "自定义", GlyphKind.PLUS),
    NavItem("recordings", "录音", GlyphKind.REC),
    NavItem("manage", "管理", GlyphKind.SLIDERS),
)

@Composable
fun BottomNav(
    theme: AppTheme,
    tab: String,
    onTab: (String) -> Unit,
    badges: Map<String, Int>,
    modifier: Modifier = Modifier,
    showRec: Boolean = true,
) {
    val items = remember(showRec) { if (showRec) NAV_ITEMS else NAV_ITEMS.filter { it.key != "recordings" } }
    val noIndication = remember { MutableInteractionSource() }
    when (theme.id) {
        ThemeId.INK -> Row(
            modifier.fillMaxWidth().background(theme.navBg)
                .drawBehind { drawLine(theme.navBorder, Offset(0f, 0f), Offset(size.width, 0f), 1f) }
                .padding(top = 9.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val active = item.key == tab
                val badge = badges[item.key] ?: 0
                Column(
                    Modifier.weight(1f).clickable(interactionSource = noIndication, indication = null) { onTab(item.key) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box {
                        Glyph(item.glyph, if (active) theme.accent else theme.navInk, size = 21.dp, filled = active && item.glyph == GlyphKind.HEART, strokeWidth = 1.8.dp)
                        if (badge > 0) {
                            Box(Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-3).dp).size(6.dp).clip(CircleShape).background(theme.accent))
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(item.label, color = if (active) theme.navOnInk else theme.navInk, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp, maxLines = 1)
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.size(4.dp).clip(CircleShape).background(if (active) theme.accent else Color.Transparent))
                }
            }
        }
        ThemeId.GLASS -> Row(
            modifier.fillMaxWidth().padding(horizontal = 14.dp).height(64.dp)
                .cardSurface(theme, shape = RoundedCornerShape(26.dp), bg = theme.navBg, borderOverride = theme.navBorder, corner = 26.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val active = item.key == tab
                val badge = badges[item.key] ?: 0
                val shape = RoundedCornerShape(19.dp)
                Box(
                    Modifier.weight(1f).padding(horizontal = 2.dp).height(46.dp)
                        .then(if (active) Modifier.background(Brush.horizontalGradient(listOf(Color(0xFF8E7BFF), Color(0xFFFF6B9A))), shape) else Modifier)
                        .clickable(interactionSource = noIndication, indication = null) { onTab(item.key) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (active) {
                        // 7 个入口时横排图标+文字会挤压：选中项改为「图标在上、文字在下」的竖排胶囊
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Glyph(item.glyph, Color.White, size = 18.dp, filled = item.glyph == GlyphKind.HEART, strokeWidth = 1.8.dp)
                            Spacer(Modifier.height(1.dp))
                            Text(item.label, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    } else {
                        Box {
                            Glyph(item.glyph, theme.navInk, size = 19.dp, filled = false, strokeWidth = 1.8.dp)
                            if (badge > 0) Box(Modifier.align(Alignment.TopEnd).offset(x = 5.dp, y = (-2).dp).size(6.dp).clip(CircleShape).background(theme.accent2))
                        }
                    }
                }
            }
        }
        ThemeId.SIGNAL -> Row(
            modifier.fillMaxWidth().background(theme.navBg)
                .drawBehind { drawLine(theme.navBorder, Offset(0f, 0f), Offset(size.width, 0f), 2.dp.toPx()) }
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val active = item.key == tab
                val shape = RoundedCornerShape(10.dp)
                Column(
                    Modifier.weight(1f).padding(horizontal = 3.dp)
                        .then(if (active) Modifier.hardShadowLayer(theme, 10.dp, 2.dp) else Modifier)
                        .clip(shape)
                        .background(if (active) theme.navOnBg ?: theme.accent else Color.Transparent, shape)
                        .then(if (active) Modifier.border(2.dp, theme.outline ?: theme.ink, shape) else Modifier)
                        .clickable(interactionSource = noIndication, indication = null) { onTab(item.key) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box {
                        Glyph(item.glyph, if (active) Color.White else theme.navInk, size = 19.dp, filled = active && item.glyph == GlyphKind.HEART, strokeWidth = 2.1.dp)
                        if (badges[item.key] ?: 0 > 0) Box(Modifier.align(Alignment.TopEnd).offset(x = 5.dp, y = (-2).dp).size(6.dp).clip(CircleShape).background(theme.accent2))
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(item.label, color = if (active) Color.White else theme.navInk, fontSize = 10.sp, fontWeight = FontWeight.Black, maxLines = 1)
                }
            }
        }
        else -> Row(
            modifier.fillMaxWidth().background(theme.navBg).padding(top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val active = item.key == tab
                val badge = badges[item.key] ?: 0
                Column(
                    Modifier.weight(1f).clickable(interactionSource = noIndication, indication = null) { onTab(item.key) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box {
                        Glyph(item.glyph, if (active) theme.accent else theme.navInk, size = 20.dp, filled = active && item.glyph == GlyphKind.HEART, strokeWidth = 1.7.dp)
                        if (badge > 0) Box(Modifier.align(Alignment.TopEnd).offset(x = 5.dp, y = (-2).dp).size(6.dp).clip(CircleShape).background(theme.accent2))
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(if (active) item.label else item.label, color = if (active) theme.ink else theme.navInk, fontSize = 10.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                    Spacer(Modifier.height(4.dp))
                    Box(
                        Modifier.width(16.dp).height(3.dp).clip(RoundedCornerShape(2.dp))
                            .background(if (active) Brush.horizontalGradient(theme.spectrum) else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent)))
                    )
                }
            }
        }
    }
}

/** 回收站条目的剩余保留时间后缀：` · 回收站 · 剩余 7 天（12-31 10:00 到期）`；非回收站或缺失时间戳返回空串 */
private fun recycleSuffix(deletedAtMs: Long?, nowMs: Long, inRecycle: Boolean): String {
    if (!inRecycle || deletedAtMs == null) return ""
    return " · 回收站 · ${RecycleBin.remainingLabel(deletedAtMs, nowMs)}（${RecycleBin.expireAtLabel(deletedAtMs)} 到期）"
}

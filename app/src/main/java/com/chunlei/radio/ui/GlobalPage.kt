package com.chunlei.radio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.data.GlobalFmt
import com.chunlei.radio.data.GlobalGenres
import com.chunlei.radio.data.GlobalStation
import com.chunlei.radio.data.WorldGeo
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.Playback
import com.chunlei.radio.vm.RadioViewModel
import com.chunlei.radio.vm.UiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween

/**
 * 「全球电台」页：
 *  - 目录：RoamDial（Radio Browser 快照 + 真实探测 / ICY 曲目）＋ Radio Browser 多镜像补充
 *  - 位置：GeoNames 离线国家/城市库（未在本地页定位时也可识别所在国家）
 *  - 点播：解析真实直连流（Third-party 公开流）后用现有 ExoPlayer 播放；可一键加入频道簿并收藏
 */
@Composable
fun GlobalPage(
    theme: AppTheme,
    state: UiState,
    vm: RadioViewModel,
    onLocate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val g = state.global
    var query by remember { mutableStateOf(g.query) }
    var showCountries by remember { mutableStateOf(false) }
    val countries = remember { WorldGeo.get()?.countries ?: emptyList() }
    val curGlobalId = state.current?.id?.takeIf { it.startsWith("g-") }
    val isGlobalPlaying = curGlobalId != null && state.playback != Playback.IDLE && state.playback != Playback.ERROR

    // 第一次进入自动加载（之后由搜索框 / 芯片触发）
    LaunchedEffect(Unit) {
        // 先把全量目录备好（44,020 台，本地缓存），然后再出第一屏结果
        vm.ensureCatalog()
        if (!g.loaded && !g.loading) vm.globalSearch(query, g.genre, g.country, g.city)
    }
    // 输入防抖；分类 / 国家切换由点击直接触发
    LaunchedEffect(query, g.genre, g.country) {
        if (query != g.query) {
            delay(450)
            vm.globalSearch(query, g.genre, g.country, g.city)
        }
    }
    // 正在播放 RoamDial 台时每 20 秒刷新一次 ICY 曲目
    LaunchedEffect(curGlobalId) {
        if (curGlobalId == null) return@LaunchedEffect
        while (isActive) {
            delay(20_000)
            vm.refreshGlobalNow()
        }
    }

    // 流式加载：滚动到接近底部时自动追加下一批（虚拟化由 LazyColumn 负责，只渲染可见项）
    val listState = rememberLazyListState()
    LaunchedEffect(listState, g.stations.size, g.truncated, g.loading, g.loadingMore) {
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            // 剩余不到 8 项时预取，滑动不会等到触底才加载
            info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 8
        }.collect { nearEnd ->
            if (nearEnd && g.truncated && !g.loading && !g.loadingMore && g.stations.isNotEmpty()) {
                vm.globalLoadMore()
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 4.dp, bottom = 118.dp),
        ) {
            item(key = "head") {
                GlobalHeader(
                    theme = theme,
                    state = state,
                    vm = vm,
                    query = query,
                    onQuery = { query = it },
                    onOpenCountries = { showCountries = true },
                    onLocate = onLocate,
                    isGlobalPlaying = isGlobalPlaying,
                )
            }

            val title = when {
                g.query.isNotBlank() -> "搜索「${g.query}」"
                g.genre.isNotEmpty() || g.country.isNotEmpty() -> "全球筛选"
                else -> "全球全部电台"
            }
            item(key = "sec") {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    SectionHeader(
                        theme, title,
                        sub = when {
                            g.catalogLoading -> "正在准备全量目录…"
                            g.loading -> "正在搜索…"
                            g.catalogReady -> "${g.stations.size} / ${g.catalogSize} 台"
                            else -> "${g.stations.size} 台"
                        },
                        action = "刷新",
                        onAction = {
                            vm.ensureCatalog()
                            vm.globalSearch(query, g.genre, g.country, g.city)
                        },
                    )
                }
            }
            if (g.sourceNote.isNotBlank() && !g.loading) {
                item(key = "note") {
                    Box(Modifier.padding(horizontal = 16.dp)) {
                        // 主源 / 已切备用源要一眼看得出：备用源用警示色
                        val fallback = !g.sourceNote.startsWith("主源")
                        NoticeBar(
                            theme,
                            g.sourceNote,
                            warn = fallback,
                            // 主源有结果时，可选地手动引入备用源补全（不自动混排）
                            actionText = if (!fallback && g.query.isNotBlank()) "备用源补全" else null,
                            onAction = if (!fallback && g.query.isNotBlank()) ({ vm.globalSupplement() }) else null,
                        )
                    }
                }
            }

            if (g.stations.isEmpty()) {
                if (g.loading || g.catalogLoading) {
                    // 骨架屏：首屏检索时先铺 6 个占位行，比空白卡片更接近最终布局
                    item(key = "state-hint") {
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                            Text(
                                if (g.catalogLoading) "正在准备电台目录…" else "正在检索…",
                                color = theme.muted, fontSize = 11.sp,
                            )
                        }
                    }
                    items(6) { GlobalRowSkeleton(theme) }
                } else {
                    item(key = "state") {
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                            EmptyHintCard(
                                theme, "暂时没有结果",
                                g.error.ifBlank { "换个关键词、分类或国家试试。" },
                                action = {
                                    ThemedButton(
                                        theme, "重新搜索", Modifier.fillMaxWidth(), BtnTone.SECONDARY, icon = GlyphKind.REFRESH,
                                        height = 42.dp, onClick = { vm.globalSearch(query, g.genre, g.country, g.city) },
                                    )
                                },
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(
                    g.stations,
                    // key 只用台标识，不能带索引：追加新一批时索引会变，带着索引会导致整列表重组
                    key = { _, gs -> gs.source + ":" + gs.id },
                ) { _, gs ->
                    val myId = "g-${gs.source}-${gs.id}"
                    val isCur = state.current?.id == myId
                    val playing = isCur && (state.playback == Playback.PLAYING || state.playback == Playback.LOADING)
                    GlobalRow(
                        theme = theme,
                        gs = gs,
                        playing = playing,
                        resolving = g.resolvingId == gs.id,
                        onClick = {
                            if (isCur) vm.togglePower() else vm.playGlobal(gs, g.stations)
                        },
                        onSave = { vm.saveGlobalStation(gs, true) },
                    )
                }
                // 骨架屏：追加下一批的位置先放 3 个占位行
                if (g.truncated && (g.loadingMore || g.stations.size < 10)) {
                    items(3) { GlobalRowSkeleton(theme) }
                }
            }

            item(key = "foot") {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    if (g.truncated) {
                        // 已改成滑动自动加载；这里只作兜底提示（网络/数据异常时也能手动触发）
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "继续下滑自动加载更多 · 已显示 ${g.stations.size} / ${g.hitTotal.coerceAtLeast(g.stations.size)} 台",
                                color = theme.muted, fontSize = 11.sp,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            ThemedButton(
                                theme, "手动加载下一批", Modifier.fillMaxWidth(), BtnTone.SECONDARY,
                                icon = GlyphKind.PLUS, height = 42.dp, onClick = { vm.globalLoadMore() },
                            )
                        }
                    } else {
                        Text(
                            "已显示全部 ${g.stations.size} 台。" +
                                if (g.catalogReady) "（全量目录 ${g.catalogSize} 台，可按关键词 / 分类 / 国家缩小范围）" else "",
                            color = theme.muted, fontSize = 10.5.sp, lineHeight = 16.sp,
                        )
                    }
                }
            }

            item(key = "credit") {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text(
                        "数据源优先级：主源 RoamDial 全球目录（roamdial.com，目录基于 Radio Browser 快照并自行探测 / 提供 ICY 曲目，关键词为前缀匹配）；" +
                            "仅当主源无结果或连不上时，才自动切到备用源 Radio Browser 社区库（radio-browser.info 多镜像）；还可手动点「备用源补全」追加。地名与坐标来自 GeoNames。" +
                            "播放时直连各电台公开流，节目与流版权归各广播机构；遇到失效请在「管理 → 电台体检」处理。",
                        color = theme.muted, fontSize = 10.sp, lineHeight = 15.sp,
                    )
                }
            }
        }

        if (showCountries) {
            Box(
                Modifier.matchParentSize().background(theme.sheetScrim)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { showCountries = false }
            )
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                CountryPickerSheet(
                    theme = theme, countries = countries, selected = g.country,
                    onPick = { code ->
                        showCountries = false
                        vm.globalSearch(query, g.genre, code, "")
                    },
                    onClose = { showCountries = false },
                )
            }
        }
    }
}

@Composable
private fun GlobalHeader(
    theme: AppTheme,
    state: UiState,
    vm: RadioViewModel,
    query: String,
    onQuery: (String) -> Unit,
    onOpenCountries: () -> Unit,
    onLocate: () -> Unit,
    isGlobalPlaying: Boolean,
) {
    val g = state.global
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    "全球电台", color = theme.ink, fontSize = 22.sp,
                    fontWeight = if (theme.isSignal) FontWeight.Black else FontWeight.Bold, letterSpacing = 0.3.sp,
                )
                Spacer(Modifier.width(8.dp))
                Text("RoamDial · Radio Browser · GeoNames", color = theme.muted, fontSize = 10.sp, maxLines = 1, modifier = Modifier.padding(bottom = 3.dp))
            }
            Spacer(Modifier.height(2.dp))
            Text("4 万+ 可播电台 · 200+ 国家/地区 · 按定位发现当地电台", color = theme.muted, fontSize = 11.sp)
            Spacer(Modifier.height(8.dp))
            val w = state.world
            if (w != null) {
                val onWorld = g.country.equals(w.countryCode, ignoreCase = true)
                val where = w.countryName + if (w.city.isNotBlank()) " · ${w.city}" else ""
                LocPill(
                    theme,
                    if (onWorld) "正在看：$where（点按取消）" else "我在：$where · 听所在国",
                    onClick = {
                        if (onWorld) vm.globalSearch(query, g.genre, "", "")
                        else vm.globalSearch(query, g.genre, w.countryCode, "")
                    },
                )
            } else {
                LocPill(theme, if (state.locating) "正在定位…" else "定位我所在的国家 / 城市", onClick = onLocate)
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.padding(horizontal = 16.dp)) {
            ThemedField(theme, query, onQuery, Modifier.fillMaxWidth(), placeholder = "搜索全球电台：名称 / 关键词 / 城市", singleLine = true)
        }
        Spacer(Modifier.height(10.dp))
        ChipScroller {
            ThemedChip(theme, "全部分类", g.genre.isEmpty(), { vm.globalSearch(query, "", g.country, g.city) })
            GlobalGenres.all.forEach { gg ->
                ThemedChip(theme, gg.label, g.genre == gg.slug, {
                    vm.globalSearch(query, if (g.genre == gg.slug) "" else gg.slug, g.country, g.city)
                })
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            ThemedChip(
                theme,
                if (g.country.isBlank()) "🌐 全部国家 / 地区" else "${GlobalFmt.flagOf(g.country)} ${WorldGeo.labelOf(g.country)}",
                g.country.isNotBlank(),
                onOpenCountries,
            )
            if (g.country.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    "清除", color = theme.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .clickable { vm.globalSearch(query, g.genre, "", "") }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemedButton(
                theme,
                if (g.resolvingId.isNotBlank()) "正在连接…" else "随手转地球 · 随机调台",
                Modifier.weight(1f), BtnTone.PRIMARY, icon = GlyphKind.GLOBE, height = 46.dp,
                enabled = g.resolvingId.isBlank(), onClick = { vm.globalRandom() },
            )
            IconBtn(
                GlyphKind.REFRESH, theme.accent, size = 44.dp, iconSize = 19.dp,
                bg = theme.fieldBg, border = theme.fieldBorder,
                onClick = { vm.globalSearch(query, g.genre, g.country, g.city) },
            )
        }
        if (isGlobalPlaying && g.nowTitle.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().cardSurface(theme).padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(theme.accent))
                Spacer(Modifier.width(8.dp))
                Text("ICY 实时曲目：${g.nowTitle}", color = theme.ink, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * 骨架屏占位行：与 GlobalRow 同高（约 62dp），带呼吸动画。
 * 用于「首屏正在检索」与「滑到底部追加下一批」两种场景，避免白屏跳动。
 */
@Composable
private fun GlobalRowSkeleton(theme: AppTheme) {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "alpha",
    )
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp)
            .cardSurface(theme, bg = theme.cardBg)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 封面方块
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(theme.muted.copy(alpha = alpha * 0.35f))
        )
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // 台名
            Box(
                Modifier.fillMaxWidth(0.62f).height(12.dp).clip(RoundedCornerShape(4.dp))
                    .background(theme.ink.copy(alpha = alpha * 0.22f))
            )
            // 国家 / 分类
            Box(
                Modifier.fillMaxWidth(0.4f).height(9.dp).clip(RoundedCornerShape(4.dp))
                    .background(theme.muted.copy(alpha = alpha * 0.28f))
            )
        }
        Spacer(Modifier.width(10.dp))
        // 右侧操作圆点
        Box(Modifier.size(22.dp).clip(CircleShape).background(theme.muted.copy(alpha = alpha * 0.25f)))
    }
}

@Composable
private fun GlobalRow(
    theme: AppTheme,
    gs: GlobalStation,
    playing: Boolean,
    resolving: Boolean,
    onClick: () -> Unit,
    onSave: () -> Unit,
) {
    val bg = if (playing) (theme.rowPlayingBg ?: theme.cardBg) else theme.cardBg
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp)
            .cardSurface(theme, bg = bg)
            .clickable(enabled = !resolving, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(if (theme.isSignal) 8.dp else 11.dp))
                .background(if (playing) theme.accent.copy(alpha = 0.16f) else theme.chipBg),
            contentAlignment = Alignment.Center,
        ) {
            if (playing) EqMini(listOf(theme.accent, theme.accent2), height = 15.dp)
            else Text(GlobalFmt.flagOf(gs.countryCode), fontSize = 19.sp)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(gs.name, color = theme.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(GlobalFmt.regionText(gs), color = theme.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            val meta = buildString {
                val q = GlobalFmt.quality(gs.codec, gs.bitrate, gs.hls)
                if (q.isNotBlank()) append(q)
                val h = GlobalFmt.healthText(gs)
                if (h.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(h)
                }
                if (isNotEmpty()) append(" · ")
                append(GlobalFmt.sourceLabel(gs))
            }
            Text(meta, color = if (theme.isHalo) theme.accent else theme.muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(6.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (resolving) {
                Text("连接中", color = theme.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            } else {
                IconBtn(
                    GlyphKind.PLUS, theme.accent, size = 32.dp, iconSize = 15.dp,
                    bg = theme.accent.copy(alpha = 0.12f), onClick = onSave,
                )
                Spacer(Modifier.height(2.dp))
                Text("收藏", color = theme.muted, fontSize = 9.sp)
            }
        }
    }
}

@Composable
private fun CountryPickerSheet(
    theme: AppTheme,
    countries: List<WorldGeo.Country>,
    selected: String,
    onPick: (String) -> Unit,
    onClose: () -> Unit,
) {
    var q by remember { mutableStateOf("") }
    val filtered = remember(q, countries) {
        val k = q.trim().lowercase()
        if (k.isEmpty()) countries else countries.filter {
            it.code.lowercase() == k || it.zh.contains(k) || it.name.lowercase().contains(k) ||
                it.capital.lowercase().contains(k) || it.continent.lowercase() == k
        }
    }
    SheetFrame(theme, "选择国家 / 地区（${countries.size}）", onClose) {
        ThemedField(theme, q, { q = it }, Modifier.fillMaxWidth(), placeholder = "搜索国家 / 地区：中文 / English / ISO 码", singleLine = true)
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().heightIn(max = 390.dp).verticalScroll(rememberScrollState())) {
            CountryRow(theme, "🌐", "全部国家 / 地区", "不限制国家", selected.isBlank()) { onPick("") }
            filtered.forEach { c ->
                CountryRow(
                    theme,
                    GlobalFmt.flagOf(c.code),
                    c.zh.ifBlank { c.name },
                    c.name + " · " + c.code + if (c.continent.isNotBlank()) " · " + c.continent else "",
                    selected.equals(c.code, ignoreCase = true),
                ) { onPick(c.code) }
            }
            if (filtered.isEmpty()) {
                Text("没有找到国家 / 地区", color = theme.sheetMuted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 14.dp))
            }
        }
    }
}

@Composable
private fun CountryRow(theme: AppTheme, flag: String, title: String, sub: String, active: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(flag, fontSize = 19.sp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title, color = if (active) theme.accent else theme.sheetInk, fontSize = 13.5.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(sub, color = theme.sheetMuted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (active) Glyph(GlyphKind.CHECK, theme.accent, size = 16.dp)
    }
}

package com.chunlei.radio

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.chunlei.radio.data.Cats
import com.chunlei.radio.data.RecycleBin
import com.chunlei.radio.data.Station
import com.chunlei.radio.theme.AppThemes
import com.chunlei.radio.theme.LocalAppTheme
import com.chunlei.radio.ui.ActionSheet
import com.chunlei.radio.ui.BatchAction
import com.chunlei.radio.ui.BatchActionBar
import com.chunlei.radio.ui.BatchConfirmKind
import com.chunlei.radio.ui.BatchKind
import com.chunlei.radio.ui.BatchState
import com.chunlei.radio.ui.BatchTopBar
import com.chunlei.radio.ui.BtnTone
import com.chunlei.radio.ui.GlyphKind
import com.chunlei.radio.ui.AllPage
import com.chunlei.radio.ui.AppBackground
import com.chunlei.radio.ui.BluetoothSyncSheet
import com.chunlei.radio.ui.BottomNav
import com.chunlei.radio.ui.CarModeRoot
import com.chunlei.radio.ui.ConfirmSheet
import com.chunlei.radio.ui.CustomPage
import com.chunlei.radio.ui.DeadSheet
import com.chunlei.radio.ui.ProgramClock
import com.chunlei.radio.ui.EditorSheet
import com.chunlei.radio.ui.ExportSheet
import com.chunlei.radio.ui.FreqSheet
import com.chunlei.radio.ui.FavPage
import com.chunlei.radio.ui.GlobalPage
import com.chunlei.radio.ui.EpgSheet
import com.chunlei.radio.ui.EqSheet
import com.chunlei.radio.ui.IconEditorSheet
import com.chunlei.radio.ui.LinesSheet
import com.chunlei.radio.ui.HomeChipsSheet
import com.chunlei.radio.ui.HomeSortSheet
import com.chunlei.radio.ui.GroupPickSheet
import com.chunlei.radio.ui.HomePage
import com.chunlei.radio.ui.ImportSheet
import com.chunlei.radio.ui.LocalGroups
import com.chunlei.radio.ui.LocalSpectrum
import com.chunlei.radio.ui.M3uImportSheet
import com.chunlei.radio.ui.ManagePage
import com.chunlei.radio.ui.PresetSheet
import com.chunlei.radio.ui.RecordingsPage
import com.chunlei.radio.ui.rememberLiveSpectrum
import com.chunlei.radio.ui.hardShadowLayer
import com.chunlei.radio.vm.Playback
import com.chunlei.radio.vm.RadioViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val vm: RadioViewModel by viewModels()

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) vm.onAppBackground()
    }

    override fun onStart() {
        super.onStart()
        vm.onAppForeground()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            // 以 390dp 宽为设计稿基准：窄屏（如 360dp）整体等比缩小还原预览比例，宽屏不放大；字体不随系统缩放
            val baseDensity = LocalDensity.current
            val config = LocalConfiguration.current
            val scale = (config.screenWidthDp / 390f).coerceIn(0.78f, 1f)
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density * scale, fontScale = 1f)
            ) {
                val state by vm.ui.collectAsStateWithLifecycle()
                val theme = remember(state.theme) { AppThemes.of(state.theme) }
                // 只有界面在前台可见时才跑频谱轮询（后台/熄屏时省电）
                val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                var resumed by remember { mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) }
                DisposableEffect(lifecycleOwner) {
                    val obs = androidx.lifecycle.LifecycleEventObserver { _, _ ->
                        resumed = lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                    }
                    lifecycleOwner.lifecycle.addObserver(obs)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
                }
                val spectrumActive = (state.playback == Playback.PLAYING || state.playback == Playback.LOADING) && resumed
                val spectrum = rememberLiveSpectrum(active = spectrumActive)
                CompositionLocalProvider(LocalAppTheme provides theme, LocalSpectrum provides spectrum) {
                    ProgramClock.Ticker() // 30s 节拍刷新今天/当前分钟：列表节目过期/跨午夜显示自动重组
                    AppRoot(vm)
                }
            }
        }
    }
}

private sealed interface Sheet {
    data class Action(val st: Station) : Sheet
    data class Editor(val target: Station?) : Sheet
    data class Preset(val st: Station) : Sheet
    data class Freq(val st: Station) : Sheet
    data object Dead : Sheet
    data object HomeChipsEdit : Sheet
    data object Export : Sheet
    data object Import : Sheet
    data object ImportM3u : Sheet
    data object ResetConfirm : Sheet
    data object Bluetooth : Sheet
    data object Eq : Sheet
    data class BatchConfirm(val kind: BatchConfirmKind, val ids: List<String>) : Sheet
    data class Lines(val st: Station) : Sheet
    data class Icon(val st: Station) : Sheet
    data class Epg(val st: Station) : Sheet
    data class GroupPick(val st: Station) : Sheet
    /** 首页电台排序弹层：ids = 打开时首页当前芯片列表的显示顺序（首次进入手动排序的初始排列） */
    data class HomeSort(val ids: List<String>) : Sheet
}

@Composable
fun AppRoot(vm: RadioViewModel) {
    val state by vm.ui.collectAsStateWithLifecycle()
    val theme = remember(state.theme) { AppThemes.of(state.theme) }

    // 数据未就绪：只组合最轻的启动页（不做任何列表派生 / 权限注册 / 滚动恢复），首帧最快出
    if (!state.ready) {
        AppBackground(theme, Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "春雷收音机",
                        color = theme.ink, fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("正在载入电台…", color = theme.muted, fontSize = 12.sp)
                }
            }
        }
        return
    }

    val context = LocalContext.current
    val view = LocalView.current
    val clipboard = LocalClipboardManager.current

    // ---------------- 界面状态
    // 上次界面位置（关闭重开恢复）：标签 / 首页快捷芯片 / 本地页与卡片行滚动位置
    val savedUi = remember { vm.savedUi() }
    var tab by rememberSaveable {
        val restored = savedUi.tab
        // 录音功能已关闭时不恢复到隐藏的「录音」页（避免首帧闪现后又被 LaunchedEffect 退回）
        mutableStateOf(if (restored == "recordings" && !state.recEnabled) "local" else restored)
    }
    var homeChip by rememberSaveable { mutableStateOf(savedUi.chip) }
    var provFilter by rememberSaveable { mutableStateOf("all") }
    var cityFilter by rememberSaveable { mutableStateOf("") }
    var catFilter by rememberSaveable { mutableStateOf("all") }
    var query by rememberSaveable { mutableStateOf("") }
    var limit by rememberSaveable { mutableIntStateOf(120) }
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    // 电台批量多选（首页/全部/收藏/自定义/已隐藏/回收站共用；切换标签页或返回时退出）
    val batch = remember { BatchState() }

    // 状态栏 / 导航栏图标明暗随主题
    LaunchedEffect(theme.id) {
        val w = (context as? Activity)?.window ?: return@LaunchedEffect
        val c = WindowCompat.getInsetsController(w, view)
        c.isAppearanceLightStatusBars = !theme.dark
        c.isAppearanceLightNavigationBars = !theme.dark
    }

    // VM 消息 → toast
    LaunchedEffect(Unit) {
        vm.messages.collect { msg -> toast = msg }
    }

    // ---------------- 权限
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        vm.onLocatePermissionResult(res.values.any { it })
    }
    // 定位权限申请：由 VM 的一次性信号驱动（冷启动或点击「重新定位」且无权限时主动弹出）
    LaunchedEffect(state.requestLocatePermission) {
        if (state.requestLocatePermission) {
            vm.consumeLocatePermissionRequest()
            runCatching {
                locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }.onFailure { vm.onLocatePermissionResult(false) }
        }
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val filePickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.use { ins ->
                    val bytes = ins.readBytes()
                    String(bytes, 0, minOf(bytes.size, 512 * 1024), Charsets.UTF_8)
                }
            }.getOrNull()
            if (text.isNullOrBlank()) {
                toast = "读取文件失败或文件为空"
            } else {
                val n = vm.importM3u(text)
                toast = if (n > 0) "已从文件导入 $n 个电台" else "文件里没有识别到电台地址"
            }
        }
    }
    // 导出备份为 .json 文件（系统「另存为」，CreateDocument → 返回 Uri 后写入导出内容；取消则不写）
    var pendingBackupText by remember { mutableStateOf<String?>(null) }
    val backupExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = pendingBackupText
        pendingBackupText = null
        if (uri != null) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write((text ?: vm.exportJson()).toByteArray(Charsets.UTF_8))
                    out.flush()
                } ?: error("no output stream")
            }.isSuccess
            toast = if (ok) "已导出备份文件：${displayNameOf(context, uri)}" else "导出文件失败，请重试或改用「复制全部」"
        }
    }
    // 从 .json 文件导入备份：后台读内容后交给导入弹层，由用户点「确认导入」生效
    var backupPicked by remember { mutableStateOf<String?>(null) }
    var backupPickTick by remember { mutableIntStateOf(0) }
    val appScope = rememberCoroutineScope()
    val backupImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            // 读文件可能较慢（云盘/SAF provider），放到 IO 线程，读完再填输入框
            appScope.launch {
                val text = withContext(Dispatchers.IO) { readPickedText(context, uri) }
                if (text.isNullOrBlank()) {
                    toast = "读取备份文件失败（文件为空、过大或不是文本）"
                } else {
                    backupPicked = text
                    backupPickTick += 1
                    toast = "已读取备份文件，点「确认导入」生效"
                }
            }
        }
    }
    // 关闭导入弹层（点遮罩/返回键等任何路径）时清掉已读取的文件内容，下次打开不残留
    LaunchedEffect(sheet) { if (sheet !is Sheet.Import) backupPicked = null }
    val ensureNotificationPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    LaunchedEffect(state.playback) {
        if (state.playback == Playback.LOADING || state.playback == Playback.PLAYING) ensureNotificationPermission()
    }
    val onLocate: () -> Unit = { vm.locateManually() }

    // ---------------- 派生列表
    val provNameMap = remember(state.provs) { state.provs.associate { it.id to it.name } }
    val provOrder = state.provOrder

    val localGroups: LocalGroups = remember(state.visible, state.geo, state.provs) {
        val g = state.geo
        if (g == null) {
            LocalGroups(hasGeo = false)
        } else {
            val v = state.visible.filter { !it.world }
            // 首页 = 「本市台」+「省台」。
            //  city 已由「台名匹配地区表 → 地级市」算出，所以：
            //    「怀远人民广播电台」→ city=蚌埠 → 只在蚌埠首页出现，不会跑到合肥
            //  省台 = 台名以省名开头（「安徽生活广播」）
            val provZh = provNameMap[g.prov] ?: ""
            val provAll = v.filter { it.prov == g.prov }

            val provStations = provAll.filter { st ->
                provZh.isNotBlank() && st.name.startsWith(provZh)
            }
            val cityStations = if (g.city.isNotBlank()) {
                // 本市 = city 字段就是本市（台名匹配到的地级市）
                provAll.filter { st -> st.city == g.city }
            } else emptyList()

            val provIds = provStations.map { it.id }.toSet()
            val cityOnly = cityStations.filter { it.id !in provIds }
            val national = v.filter { it.prov == "cn" }.sortedBy { it.name }
            val others = v.filter { it.prov == "other" }.sortedBy { it.name }
            LocalGroups(
                hasGeo = true,
                provName = provZh,
                cityName = g.city,
                srcLabel = vm.locSrcLabel(g.src),
                city = cityOnly.sortedBy { it.name },
                province = provStations.sortedBy { it.name },
                provAll = provAll.sortedBy { it.name },
                national = national,
                others = others,
            )
        }
    }

    val allFiltered: List<Station> = remember(state.visible, provFilter, cityFilter, catFilter, query) {
        val q = query.trim().lowercase()
        state.visible
            // 「中国」页只列国内台：必须排除海外台（world=true），否则会混进美国/德国等台
            .filter { !it.world }
            .filter { st ->
                (provFilter == "all" || st.prov == provFilter) &&
                    (cityFilter.isEmpty() || st.city == cityFilter) &&
                    (catFilter == "all" || st.cat == catFilter) &&
                    (
                        q.isEmpty() || st.name.lowercase().contains(q) || st.freq.lowercase().contains(q) ||
                            st.city.lowercase().contains(q) || (provNameMap[st.prov] ?: "").contains(q) ||
                            Cats.label(st.cat).contains(q)
                        )
            }.sortedWith(compareBy<Station>({ provOrder[it.prov] ?: 99 }, { if (it.city.isBlank()) "0" else it.city }, { it.name }))
    }
    val shownAll = allFiltered.take(limit)
    val favList = remember(state.visible, state.favs) {
        state.favs.mapNotNull { id -> state.visible.firstOrNull { it.id == id } }
    }
    val recentList = remember(state.visible, state.recent) {
        state.recent.mapNotNull { id -> state.visible.firstOrNull { it.id == id } }
    }
    val customList = remember(state.visible) { state.visible.filter { it.custom } }
    val navBadges = remember(state.favs.size, state.custom.size, state.dead.size) {
        mapOf("fav" to state.favs.size, "custom" to state.custom.size, "manage" to state.dead.size)
    }

    // 本地页的纵向滚动位置与「本地电台」卡片行的横向滚动位置提升到这里保存：
    // 切到其他标签页再切回来时，这一栏的位置保持不变（不回到开头）。
    val homeListState = rememberLazyListState(savedUi.listIndex, savedUi.listOffset)
    val homeCardsState = rememberLazyListState(savedUi.cardsIndex, savedUi.cardsOffset)

    // 滚动 / 切页 / 换芯片后延迟 220ms 落盘；关闭 App 重开后按上次位置还原
    LaunchedEffect(homeListState, homeCardsState) {
        snapshotFlow {
            listOf(
                tab, homeChip,
                homeListState.firstVisibleItemIndex, homeListState.firstVisibleItemScrollOffset,
                homeCardsState.firstVisibleItemIndex, homeCardsState.firstVisibleItemScrollOffset,
            )
        }.collectLatest { v ->
            delay(220)
            // 批量多选期间页面头部/卡片项被临时隐藏，LazyColumn 下标会变化：此时不落盘，避免记住错位位置
            if (!batch.active) {
                vm.persistUiPosition(
                    v[0] as String, v[1] as String,
                    v[2] as Int, v[3] as Int, v[4] as Int, v[5] as Int,
                )
            }
        }
    }

    // 车机模式：横屏且宽度 >= 600dp（平板/车机大屏）自动进入
    val cfg = LocalConfiguration.current
    val baseCar = cfg.screenWidthDp >= 600 && cfg.screenWidthDp > cfg.screenHeightDp
    val isCar = baseCar

    // 返回键：先关弹层（同时清行菜单候选队列），再退出批量多选，最后回「本地」标签（车机模式由 CarModeRoot 自己接管，不在此处理）
    BackHandler(enabled = !isCar && (sheet != null || batch.active || tab != "local")) {
        when {
            sheet != null -> {
                vm.clearRowMenuHint()
                sheet = null
            }
            batch.active -> batch.exit()
            else -> tab = "local"
        }
    }

    // 当前首页芯片是已删除/不存在的分组芯片时，回退到「全部本地」（并让落盘的位置一起纠正）
    // 注意必须等 state.ready：首帧 groups 还是默认空列表，过早判断会把上次选中的分组芯片误清成「全部本地」
    LaunchedEffect(state.groups, state.ready) {
        if (!state.ready) return@LaunchedEffect
        if (com.chunlei.radio.data.HomeChips.isGroupKey(homeChip) &&
            state.groups.none { com.chunlei.radio.data.HomeChips.groupKey(it.id) == homeChip }
        ) homeChip = "all"
    }

    // 切换标签页时退出批量多选（避免把上一页的选中项带到另一页）
    LaunchedEffect(tab) { batch.exit() }

    // 录音功能关闭时：若当前正停在「录音」页则退回首页（底部「录音」入口同时隐藏）
    LaunchedEffect(state.recEnabled) {
        if (!state.recEnabled && tab == "recordings") tab = "local"
    }

    // 批量多选只用于手机端列表；旋转/投屏切入车机时退出，避免选择条不显示而状态残留
    LaunchedEffect(isCar) { if (isCar) batch.exit() }

    Box(Modifier.fillMaxSize()) {
        if (isCar) {
            CarModeRoot(
                vm = vm, state = state, theme = theme, groups = localGroups,
                recentList = recentList, favList = favList, customList = customList,
                provNameMap = provNameMap,
                onMore = { sheet = Sheet.Action(it) },
                onEditFreq = { sheet = Sheet.Freq(it) },
                onOpenDead = { sheet = Sheet.Dead },
                onBackup = { sheet = Sheet.Export },
                onRestoreBackup = { sheet = Sheet.Import },
                onResetLib = { sheet = Sheet.ResetConfirm },
                onBluetooth = { sheet = Sheet.Bluetooth },
                onAddCustom = { sheet = Sheet.Editor(null) },
                onImportM3u = { sheet = Sheet.ImportM3u },
                onLocate = onLocate,
                onPickProvince = { prov -> vm.setGeoManual(prov) },
                onOpenEq = { sheet = Sheet.Eq },
                onOpenEpg = { st -> vm.clearRowMenuHint(); sheet = Sheet.Epg(st) },
                onPickFile = {
                    runCatching { filePickLauncher.launch(arrayOf("*/*")) }
                        .onFailure { toast = "没有可用的文件选择器" }
                },
                onCopyQq = {
                    clipboard.setText(AnnotatedString("2512246855"))
                    toast = "已复制作者 QQ：2512246855"
                },
            )
        } else {
        AppBackground(theme, Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                // 页面内容
                Box(Modifier.fillMaxWidth().weight(1f).statusBarsPadding()) {
                    when (tab) {
                        "local" -> HomePage(
                            theme = theme, state = state, vm = vm, batch = batch, groups = localGroups,
                            chip = homeChip, onChip = { homeChip = it },
                            onOpenFav = { tab = "fav" },
                            onOpenRecent = { tab = "fav" },
                            onCustomizeChips = { sheet = Sheet.HomeChipsEdit },
                            onOpenSort = { ids -> sheet = Sheet.HomeSort(ids) },
                            onOpenLines = { sheet = Sheet.Lines(it) },
                            onOpenEq = { sheet = Sheet.Eq },
                            onOpenEpg = { st -> vm.clearRowMenuHint(); sheet = Sheet.Epg(st) },
                            onOpenRecordings = { tab = "recordings" },
                            onLocate = onLocate,
                            onPickProvince = { prov -> vm.setGeoManual(prov) },
                            onOpenAll = { tab = "all" },
                            onOpenSearch = { tab = "all" },
                            onMore = { sheet = Sheet.Action(it) },
                            onEditFreq = { sheet = Sheet.Freq(it) },
                            listState = homeListState,
                            cardsState = homeCardsState,
                            modifier = Modifier.fillMaxSize(),
                        )
                        "all" -> AllPage(
                            theme = theme, state = state, vm = vm, batch = batch, list = shownAll,
                            provFilter = provFilter, onProvFilter = { provFilter = it; cityFilter = ""; limit = 120 },
                            cityFilter = cityFilter, onCityFilter = { cityFilter = it; limit = 120 },
                            catFilter = catFilter, onCatFilter = { catFilter = it; limit = 120 },
                            query = query, onQuery = { query = it; limit = 120 },
                            hasMore = allFiltered.size > shownAll.size,
                            onShowMore = { limit += 240 },
                            onMore = { sheet = Sheet.Action(it) },
                            queueList = allFiltered,
                            modifier = Modifier.fillMaxSize(),
                        )
                        "global" -> GlobalPage(
                            theme = theme, state = state, vm = vm,
                            onLocate = onLocate, modifier = Modifier.fillMaxSize(),
                        )
                        "fav" -> FavPage(
                            theme = theme, state = state, vm = vm, batch = batch, recent = recentList, favs = favList,
                            onMore = { sheet = Sheet.Action(it) }, modifier = Modifier.fillMaxSize(),
                        )
                        "custom" -> CustomPage(
                            theme = theme, state = state, vm = vm, batch = batch, list = customList,
                            onMore = { sheet = Sheet.Action(it) }, modifier = Modifier.fillMaxSize(),
                        )
                        "recordings" -> RecordingsPage(
                            theme = theme, state = state, vm = vm, modifier = Modifier.fillMaxSize(),
                        )
                        else -> ManagePage(
                            theme = theme, state = state, vm = vm,
                            batch = batch,
                            onBatchConfirm = { kind, ids -> sheet = Sheet.BatchConfirm(kind, ids) },
                            onOpenDead = { sheet = Sheet.Dead },
                            onBackup = { sheet = Sheet.Export },
                            onRestoreBackup = { sheet = Sheet.Import },
                            onResetLib = { sheet = Sheet.ResetConfirm },
                            onBluetooth = { sheet = Sheet.Bluetooth },
                            onToggleIsland = { vm.setIsland(it) },
                            onOpenEq = { sheet = Sheet.Eq },
                            onOpenRecordings = { tab = "recordings" },
                            onAddByLink = { sheet = Sheet.Editor(null) },
                            onPickFile = {
                                runCatching { filePickLauncher.launch(arrayOf("*/*")) }
                                    .onFailure { toast = "没有可用的文件选择器" }
                            },
                            onImportM3u = { sheet = Sheet.ImportM3u },
                            onCopyQq = {
                                clipboard.setText(AnnotatedString("2512246855"))
                                toast = "已复制作者 QQ：2512246855"
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    // 批量多选：顶部选择条 + 底部操作条（按当前语境给动作；选中为空时按钮禁用）
                    if (batch.active) {
                        BatchTopBar(theme, batch, Modifier.align(Alignment.TopCenter))
                        val ids = batch.selected
                        // 仅自定义电台可删除：目录电台（云听/喜马拉雅/RoamDial/全球等）只能收藏/隐藏；
                        // 删除动作只在已选中包含自定义电台时出现，且只处理其中的自定义电台
                        val customIdsOfState = state.custom.map { it.id }.toHashSet()
                        val deletable = ids.filter { it in customIdsOfState }
                        val actions: List<BatchAction> = when (batch.kind) {
                            BatchKind.NORMAL -> buildList {
                                val allFav = ids.isNotEmpty() && ids.all { it in state.favs }
                                add(
                                    BatchAction(if (allFav) "取消收藏" else "收藏", GlyphKind.HEART, BtnTone.SECONDARY) {
                                        vm.setFavBatch(ids, !allFav)
                                        batch.exit()
                                    },
                                )
                                add(
                                    BatchAction("隐藏", GlyphKind.EYE_OFF, BtnTone.SECONDARY) {
                                        vm.setHiddenBatch(ids, true)
                                        batch.exit()
                                    },
                                )
                                if (deletable.isNotEmpty()) {
                                    add(
                                        BatchAction("删除", GlyphKind.TRASH, BtnTone.DANGER) {
                                            sheet = Sheet.BatchConfirm(BatchConfirmKind.TO_RECYCLE, ids.toList())
                                        },
                                    )
                                }
                            }
                            BatchKind.HIDDEN -> buildList {
                                add(
                                    BatchAction("取消隐藏", GlyphKind.CHECK, BtnTone.SECONDARY) {
                                        vm.setHiddenBatch(ids, false)
                                        batch.exit()
                                    },
                                )
                                if (deletable.isNotEmpty()) {
                                    add(
                                        BatchAction("删除", GlyphKind.TRASH, BtnTone.DANGER) {
                                            sheet = Sheet.BatchConfirm(BatchConfirmKind.TO_RECYCLE, ids.toList())
                                        },
                                    )
                                }
                            }
                            BatchKind.DELETED -> listOf(
                                BatchAction("恢复", GlyphKind.CHECK, BtnTone.SECONDARY) {
                                    vm.restoreStations(ids)
                                    batch.exit()
                                },
                                BatchAction("彻底删除", GlyphKind.TRASH, BtnTone.DANGER) {
                                    sheet = Sheet.BatchConfirm(BatchConfirmKind.PURGE, ids.toList())
                                },
                            )
                        }
                        BatchActionBar(
                            theme, actions, enabled = ids.isNotEmpty(),
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
                // 底部导航
                Box(
                    Modifier.fillMaxWidth().navigationBarsPadding()
                        .padding(bottom = if (theme.isGlass) 10.dp else 0.dp, top = if (theme.isGlass) 6.dp else 0.dp),
                ) {
                    BottomNav(theme, tab, { tab = it }, navBadges, Modifier.fillMaxWidth(), showRec = state.recEnabled)
                }
            }
        }
        }

        // ======================= 弹层 =======================
        if (sheet != null) {
            Box(
                Modifier.matchParentSize().background(theme.sheetScrim)
                    .pointerInput(Unit) { detectTapGestures { vm.clearRowMenuHint(); sheet = null } }
            )
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().imePadding().navigationBarsPadding().statusBarsPadding()
                    .pointerInput(Unit) { detectTapGestures { } }
            ) {
                when (val s = sheet) {
                    is Sheet.Action -> ActionSheet(
                        theme, vm, state, s.st,
                        onDismiss = { vm.clearRowMenuHint(); sheet = null },
                        onEdit = { vm.clearRowMenuHint(); sheet = Sheet.Editor(it) },
                        onPreset = { vm.clearRowMenuHint(); sheet = Sheet.Preset(it) },
                        onEditFreq = { vm.clearRowMenuHint(); sheet = Sheet.Freq(it) },
                        onToast = { toast = it },
                        onCopy = { clipboard.setText(AnnotatedString(it)) },
                        onLines = { vm.clearRowMenuHint(); sheet = Sheet.Lines(it) },
                        onIcon = { vm.clearRowMenuHint(); sheet = Sheet.Icon(it) },
                        onEpg = { vm.clearRowMenuHint(); sheet = Sheet.Epg(it) },
                        onGroup = { vm.clearRowMenuHint(); sheet = Sheet.GroupPick(it) },
                    )
                    is Sheet.Editor -> EditorSheet(theme, vm, state, s.target, onDismiss = { sheet = null }, onToast = { toast = it })
                    is Sheet.Preset -> PresetSheet(theme, vm, state, s.st, onDismiss = { sheet = null })
                    is Sheet.Freq -> FreqSheet(theme, vm, s.st, onDismiss = { sheet = null }, onToast = { toast = it })
                    Sheet.Dead -> DeadSheet(theme, vm, state, onDismiss = { sheet = null }, onToast = { toast = it })
                    Sheet.HomeChipsEdit -> HomeChipsSheet(theme, vm, state, onDismiss = { sheet = null })
                    Sheet.Export -> ExportSheet(
                        theme, vm, onDismiss = { sheet = null }, onToast = { toast = it }, onCopy = { clipboard.setText(AnnotatedString(it)) },
                        onExportFile = {
                            pendingBackupText = vm.exportJson()
                            runCatching { backupExportLauncher.launch(backupDefaultFileName()) }.onFailure {
                                pendingBackupText = null
                                toast = "无法打开文件保存界面，请改用「复制全部」"
                            }
                        },
                    )
                    Sheet.Import -> ImportSheet(
                        theme, vm,
                        onDismiss = { sheet = null; backupPicked = null },
                        onToast = { toast = it },
                        onPaste = { clipboard.getText()?.text },
                        pickedText = backupPicked,
                        pickedSeq = backupPickTick,
                        onPickFile = {
                            runCatching { backupImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }.onFailure { toast = "没有可用的文件选择器" }
                        },
                    )
                    Sheet.ImportM3u -> M3uImportSheet(theme, vm, onDismiss = { sheet = null }, onToast = { toast = it })
                    Sheet.Bluetooth -> BluetoothSyncSheet(theme, vm, onDismiss = { sheet = null }, onToast = { toast = it })
                    Sheet.Eq -> EqSheet(theme, state, vm, onDismiss = { sheet = null })
                    is Sheet.Lines -> LinesSheet(theme, vm, state, s.st, onDismiss = { sheet = null }, onToast = { toast = it })
                    is Sheet.Icon -> IconEditorSheet(theme, vm, state, s.st, onDismiss = { sheet = null }, onToast = { toast = it })
                    is Sheet.Epg -> EpgSheet(theme, state, s.st, onDismiss = { sheet = null })
                    is Sheet.GroupPick -> GroupPickSheet(theme, vm, state, s.st, onDismiss = { vm.clearRowMenuHint(); sheet = null })
                    is Sheet.HomeSort -> HomeSortSheet(theme, vm, state, s.ids, onDismiss = { sheet = null })
                    is Sheet.BatchConfirm -> {
                        val ids = s.ids
                        val title: String
                        val message: String
                        val btn: String
                        when (s.kind) {
                            BatchConfirmKind.TO_RECYCLE -> {
                                val customIds = state.custom.map { it.id }.toHashSet()
                                val customCount = ids.count { it in customIds }
                                val skipped = ids.size - customCount
                                title = "删除自定义电台"
                                message = buildString {
                                    append("将删除选中的 ").append(customCount).append(" 个自定义电台，移入回收站？\n")
                                    if (skipped > 0) {
                                        append("其中 ").append(skipped).append(" 个目录电台不支持删除，将自动忽略（目录电台只能隐藏）。\n")
                                    }
                                    append("回收站保留 ").append(RecycleBin.TTL_DAYS).append(" 天后会自动彻底删除，期间可在「管理 → 回收站」恢复。")
                                }
                                btn = "移入回收站"
                            }
                            BatchConfirmKind.PURGE -> {
                                title = "彻底删除"
                                message = "将彻底删除选中的 ${ids.size} 个电台及其本地数据（自定义电台配置、收藏、隐藏与本地线路覆盖等），无法恢复。"
                                btn = "彻底删除"
                            }
                            BatchConfirmKind.CLEAR_RECYCLE -> {
                                title = "清空回收站"
                                message = "将彻底删除回收站内的 ${ids.size} 个电台及其本地配置，无法恢复。"
                                btn = "清空回收站"
                            }
                        }
                        ConfirmSheet(
                            theme, title, message, btn, danger = true,
                            onConfirm = {
                                when (s.kind) {
                                    BatchConfirmKind.TO_RECYCLE -> vm.deleteStations(ids.toSet())
                                    BatchConfirmKind.PURGE -> vm.purgeStations(ids.toSet())
                                    BatchConfirmKind.CLEAR_RECYCLE -> vm.clearRecycleBin()
                                }
                                batch.exit()
                            },
                            onDismiss = { sheet = null },
                        )
                    }
                    Sheet.ResetConfirm -> ConfirmSheet(
                        theme, "恢复初始电台库",
                        "会清空收藏、预设、隐藏 / 删除、自定义电台以及所有线路修改和失效记录，且无法撤销。",
                        "确认恢复", danger = true,
                        onConfirm = { vm.resetLibrary() }, onDismiss = { sheet = null },
                    )
                    null -> Unit
                }
            }
        }

        // ======================= Toast =======================
        val tmsg = toast
        if (tmsg != null) {
            LaunchedEffect(tmsg) {
                delay(2600)
                if (toast == tmsg) toast = null
            }
            Box(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                    .padding(bottom = 92.dp, start = 24.dp, end = 24.dp),
            ) {
                Box(
                    Modifier
                        .then(if (theme.isSignal) Modifier.hardShadowLayer(theme, 22.dp, 3.dp) else Modifier)
                        .clip(RoundedCornerShape(50))
                        .background(if (theme.isSignal) Color.White else if (theme.isGlass) Color(0xF21E1B2E) else Color(0xF2101520))
                        .then(
                            when {
                                theme.isSignal -> Modifier.border(2.dp, theme.ink, RoundedCornerShape(50))
                                theme.isHalo -> Modifier.border(1.dp, Color(0x404C8DFF), RoundedCornerShape(50))
                                else -> Modifier
                            }
                        )
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                ) {
                    Text(
                        tmsg, color = if (theme.isSignal) theme.ink else Color(0xFFFFE9C4),
                        fontSize = 12.5.sp, lineHeight = 18.sp, textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** 导出备份默认文件名：chunlei-backup-YYYYMMDD-HHmm.json */
private fun backupDefaultFileName(): String =
    "chunlei-backup-" + java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date()) + ".json"

/** 读取系统文件选择返回的 Uri 文本（最多 [maxBytes]，超限/失败返回 null） */
private fun readPickedText(context: android.content.Context, uri: android.net.Uri, maxBytes: Int = 2 * 1024 * 1024): String? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { ins ->
        val bos = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        var overflow = false
        while (true) {
            val n = ins.read(buf)
            if (n < 0) break
            if (total + n > maxBytes) {
                overflow = true
                break
            }
            total += n
            bos.write(buf, 0, n)
        }
        if (overflow) null else String(bos.toByteArray(), Charsets.UTF_8)
    }
}.getOrNull()

/** 查询导出 Uri 的显示文件名（失败退回路径尾段） */
private fun displayNameOf(context: android.content.Context, uri: android.net.Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment.orEmpty()

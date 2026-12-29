package com.chunlei.radio.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.chunlei.radio.data.BluetoothSync
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.data.Cats
import com.chunlei.radio.data.RecycleBin
import com.chunlei.radio.data.Station
import com.chunlei.radio.data.StationFmt
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.RadioViewModel
import com.chunlei.radio.vm.UiState
import kotlinx.coroutines.launch

// ============================================================================
// 弹层外框
// ============================================================================

@Composable
fun SheetFrame(
    theme: AppTheme,
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(theme.sheetBg, shape)
            .then(if (theme.isSignal) Modifier.border(2.dp, theme.outline ?: theme.ink, shape) else Modifier),
    ) {
        Row(
            Modifier.fillMaxWidth().height(52.dp).padding(start = 18.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title, color = theme.sheetInk, fontSize = 15.5.sp,
                fontWeight = if (theme.isSignal) FontWeight.Black else FontWeight.Bold,
                letterSpacing = 0.4.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            IconBtn(GlyphKind.CLOSE, theme.sheetMuted, size = 34.dp, iconSize = 15.dp, bg = theme.sheetInk.copy(alpha = 0.06f), onClick = onClose)
        }
        Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            content = content,
        )
    }
}

@Composable
private fun ActRow(
    theme: AppTheme,
    glyph: GlyphKind,
    label: String,
    sub: String? = null,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = if (danger) theme.danger else theme.accent
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Glyph(glyph, tint, size = 15.dp)
        }
        Spacer(Modifier.width(12.dp))
        Text(label, color = if (danger) theme.danger else theme.sheetInk, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 1)
        if (sub != null) {
            Text(sub, color = theme.sheetMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(if (theme.isInk || theme.isHalo) Color(0x14FFFFFF) else Color(0x1F3A362D)))
}

@Composable
private fun FieldLabel(theme: AppTheme, text: String, modifier: Modifier = Modifier) {
    Text(text, color = theme.sheetMuted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.3.sp, modifier = modifier.padding(bottom = 5.dp))
}

// ============================================================================
// 电台操作菜单
// ============================================================================

@Composable
fun ActionSheet(
    theme: AppTheme,
    vm: RadioViewModel,
    state: UiState,
    st: Station,
    onDismiss: () -> Unit,
    onEdit: (Station) -> Unit,
    onPreset: (Station) -> Unit,
    onEditFreq: (Station) -> Unit,
    onToast: (String) -> Unit,
    onCopy: (String) -> Unit,
    onLines: (Station) -> Unit = {},
    onIcon: (Station) -> Unit = {},
    onEpg: (Station) -> Unit = {},
    onGroup: (Station) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val fav = st.id in state.favs
    val inDead = st.id in state.dead
    val inGroups = state.groups.filter { st.id in it.ids }
    SheetFrame(theme, st.name, onDismiss) {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            Text(
                stationMeta(st, vm) + StationFmt.tagOf(st).let { if (it.isNotEmpty()) " · $it" else "" },
                color = theme.sheetMuted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp),
            )
            ActRow(theme, GlyphKind.WAVE, "节目单", sub = "今日·昨天·明天 · 云听") { onEpg(st) }
            if (st.id in state.bufferWarn) {
                ActRow(theme, GlyphKind.WAVE, "最近缓冲较多 · 更换主源", sub = "建议换一个更稳的源") { onLines(st) }
            }
            ActRow(theme, GlyphKind.PLAY, "立即播放") { vm.playFromMenu(st); onDismiss() }
            ActRow(theme, GlyphKind.HEART, if (fav) "取消收藏" else "收藏") { vm.toggleFav(st.id) }
            ActRow(
                theme, GlyphKind.BOOKMARK, "加入分组",
                sub = if (inGroups.isEmpty()) "未加入分组 · 点此选择首页分组芯片" else "已在：" + inGroups.joinToString("、") { it.name }.take(18),
            ) { onGroup(st) }
            ActRow(theme, GlyphKind.BOOKMARK, "存为预设（1–6）") { onPreset(st) }
            ActRow(theme, GlyphKind.WAVE, "设置频率", sub = StationFmt.tagOf(st).ifEmpty { "未标注频点" }) { onEditFreq(st) }
            if (!st.id.startsWith("g-")) {
                ActRow(
                    theme, GlyphKind.REFRESH, "同步此台线路",
                    sub = if (st.syncAt > 0) "已同步 ${com.chunlei.radio.data.StreamSync.fmtTime(st.syncAt)}" else "取最新地址并存本地",
                ) { vm.syncOneStation(st); onDismiss() }
            }
            ActRow(theme, GlyphKind.BOOKMARK, "线路 / 主源管理", sub = "共 ${st.candidates.size} 个源 · 可切换主源") { onLines(st) }
            ActRow(
                theme, GlyphKind.EDIT, "设置电台图标",
                sub = if (com.chunlei.radio.data.StationIcon.hasCustom(st.id)) "已自定义图标" else "默认：自动台标库",
            ) { onIcon(st) }
            ActRow(theme, GlyphKind.EDIT, if (st.builtin) "重新配置线路 / 改名" else "编辑电台", sub = if (st.edited) "已自定义" else null) { onEdit(st) }
            ActRow(theme, GlyphKind.COPY, "复制流地址", sub = st.url.take(24) + if (st.url.length > 24) "…" else "") {
                onCopy(st.url); onToast("已复制流地址")
            }
            ActRow(theme, GlyphKind.WAVE, "测试此台线路") {
                scope.launch {
                    val r = vm.retestStation(st)
                    vm.messages.tryEmit("「${st.name}」$r")
                    if (r.startsWith("线路可用")) onDismiss()
                }
            }
            if (st.edited) {
                ActRow(theme, GlyphKind.REFRESH, "恢复内置默认配置") { vm.resetOverride(st.id); onDismiss() }
            }
            if (inDead) {
                ActRow(theme, GlyphKind.CHECK, "忽略失效标记并恢复显示") { vm.ignoreDead(st.id); onDismiss() }
            } else {
                ActRow(theme, GlyphKind.BAN, "标记为失效并隐藏") { vm.markDead(st.id); onDismiss() }
            }
            ActRow(theme, GlyphKind.EYE_OFF, "隐藏（保留数据，可恢复）") { vm.hide(st.id); onDismiss() }
            // 仅自定义电台可删除；目录电台（云听/喜马拉雅/RoamDial/全球等）只能隐藏
            if (st.custom) {
                ActRow(theme, GlyphKind.TRASH, "删除自定义电台（进回收站，${RecycleBin.TTL_DAYS} 天后自动彻底删除）", danger = true) {
                    vm.deleteStation(st.id); onDismiss()
                }
            }
        }
    }
}

// ============================================================================
// 添加 / 编辑电台
// ============================================================================

@Composable
private fun InlineChipRow(theme: AppTheme, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
fun EditorSheet(
    theme: AppTheme,
    vm: RadioViewModel,
    state: UiState,
    target: Station?,
    onDismiss: () -> Unit,
    onToast: (String) -> Unit,
) {
    val editing = target != null
    val builtinTarget = editing && target?.builtin == true
    val geo = state.geo

    var name by remember(target?.id) { mutableStateOf(target?.name ?: "") }
    var url by remember(target?.id) { mutableStateOf(target?.url ?: "") }
    var altsText by remember(target?.id) { mutableStateOf(target?.alts?.joinToString("\n") ?: "") }
    var freq by remember(target?.id) { mutableStateOf(target?.let { StationFmt.tagOf(it) } ?: "") }
    var prov by remember(target?.id) { mutableStateOf(target?.prov ?: geo?.prov ?: "cn") }
    var city by remember(target?.id) { mutableStateOf(target?.city ?: "") }
    var cat by remember(target?.id) { mutableStateOf(target?.cat ?: "news") }

    val allProvs = remember(state.provs) { listOf("cn" to "央广") + state.provs.filter { it.id != "cn" }.map { it.id to it.name } + ("other" to "其他") }

    SheetFrame(theme, if (editing) (if (builtinTarget) "重新配置电台" else "编辑自定义电台") else "添加自定义电台", onDismiss) {
        Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                FieldLabel(theme, "电台名称 *")
                ThemedField(theme, name, { name = it.take(30) }, Modifier.fillMaxWidth(), placeholder = "例如：增城电台 FM89.0")
            }
            Column {
                FieldLabel(theme, "链接地址 *（直播流 / 专辑·播客 RSS / 蜻蜓频道）")
                ThemedField(theme, url, { url = it.trim() }, Modifier.fillMaxWidth(), placeholder = "直播流地址，或直接粘贴「名称, 链接」", keyboardType = KeyboardType.Uri)
            }
            Column {
                FieldLabel(theme, "备用地址（每行一个，可选）")
                ThemedField(theme, altsText, { altsText = it }, Modifier.fillMaxWidth(), placeholder = "主地址失效时依次尝试这些备用线路", singleLine = false, minHeight = 64.dp, keyboardType = KeyboardType.Uri)
            }
            if (builtinTarget) {
                Text(
                    "所属地区：${vm.provName(target!!.prov)}${if (target.city.isNotBlank()) " · ${target.city}" else ""}（内置电台的地区不可改；名称、频率、线路可本地覆盖）",
                    color = theme.sheetMuted, fontSize = 12.sp, lineHeight = 18.sp,
                )
                Column {
                    FieldLabel(theme, "频率（可选：FM 87.5–108.5 / AM 500–1700）")
                    ThemedField(theme, freq, { freq = it.take(12) }, Modifier.fillMaxWidth(), placeholder = "如 FM100.4 或 AM846，留空表示不标注")
                }
            } else {
                Column {
                    FieldLabel(theme, "分类")
                    InlineChipRow(theme) {
                        Cats.formOptions.forEach { (code, label) ->
                            ThemedChip(theme, label, cat == code, { cat = code })
                        }
                    }
                }
                Column {
                    FieldLabel(theme, "所属地区")
                    InlineChipRow(theme) {
                        allProvs.forEach { (id, label) ->
                            ThemedChip(theme, label, prov == id, { prov = id })
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        FieldLabel(theme, "城市（可选）")
                        ThemedField(theme, city, { city = it.take(10) }, Modifier.fillMaxWidth(), placeholder = "如：广州")
                    }
                    Column(Modifier.weight(1f)) {
                        FieldLabel(theme, "频率标注（可选）")
                        ThemedField(theme, freq, { freq = it.take(12) }, Modifier.fillMaxWidth(), placeholder = "如 FM97.4")
                    }
                }
            }
            if (builtinTarget) {
                Text("修改只保存在本机（作为本地覆盖），随时可在电台菜单里「恢复内置默认配置」。", color = theme.sheetMuted, fontSize = 11.5.sp, lineHeight = 17.sp)
            }
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemedButton(theme, "取消", Modifier.weight(1f), BtnTone.SECONDARY, onClick = onDismiss)
                ThemedButton(theme, if (editing) "保存修改" else "保存电台", Modifier.weight(1f), BtnTone.PRIMARY, onClick = {
                    // 兼容整行粘贴「名称,链接」/「名称 链接」：自动拆出名称与链接
                    val parsed = vm.parseLinkLine(url.trim())
                    val nm = name.trim().ifEmpty { parsed?.first.orEmpty() }
                    val u = parsed?.second.orEmpty()
                    if (nm.isEmpty() && u.isEmpty()) {
                        onToast("请填写电台名称和链接")
                    } else if (nm.isEmpty()) {
                        onToast("请填写电台名称")
                    } else if (u.isEmpty()) {
                        onToast("链接需要包含 http:// 或 https:// 地址")
                    } else {
                        val alts = altsText.lines().map { it.trim() }.map { vm.parseLinkLine(it)?.second ?: it }
                            .filter { it.startsWith("http") && it != u }.distinct()
                        if (editing) {
                            val t = target!!
                            if (builtinTarget) {
                                vm.saveOverride(t.id, nm, u, cat, alts, freqField = freq)
                            } else {
                                vm.saveCustom(t.copy(name = nm, url = u, alts = alts, prov = prov, city = city.trim(), cat = cat, freq = freq.trim()))
                            }
                        } else {
                            vm.saveCustom(
                                Station(
                                    id = vm.newCustomId(), name = nm, prov = prov, city = city.trim(), cat = cat, url = u,
                                    alts = alts, src = "custom", freq = freq.trim(), builtin = false, custom = true,
                                )
                            )
                        }
                        onDismiss()
                    }
                })
            }
        }
    }
}

// ============================================================================
// 预设位选择
// ============================================================================

@Composable
fun PresetSheet(theme: AppTheme, vm: RadioViewModel, state: UiState, st: Station, onDismiss: () -> Unit) {
    SheetFrame(theme, "把「${st.name}」存入预设位", onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("预设用于快速调出常用电台；也可以在任意电台的菜单里管理预设位。", color = theme.sheetMuted, fontSize = 11.5.sp, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 2.dp))
            for (i in 0..5) {
                val cur = state.presets.getOrNull(i)?.let { id -> state.all.firstOrNull { it.id == id } }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(theme.sheetCard).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("预设 ${i + 1}", color = theme.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(52.dp))
                    Text(
                        cur?.name ?: "（空）", color = if (cur == null) theme.sheetMuted else theme.sheetInk,
                        fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    ThemedButton(theme, "存入", height = 30.dp, textSize = 11.5.sp, tone = BtnTone.SECONDARY, onClick = { vm.setPreset(i, st.id); onDismiss() })
                    if (cur != null) {
                        Spacer(Modifier.width(6.dp))
                        ThemedButton(theme, "清空", height = 30.dp, textSize = 11.5.sp, tone = BtnTone.SECONDARY, onClick = { vm.setPreset(i, null) })
                    }
                }
            }
        }
    }
}

// ============================================================================
// 手动设置频率
// ============================================================================

@Composable
fun FreqSheet(
    theme: AppTheme,
    vm: RadioViewModel,
    st: Station,
    onDismiss: () -> Unit,
    onToast: (String) -> Unit,
) {
    val curBand = StationFmt.bandOf(st).ifEmpty { "FM" }
    val curNum = StationFmt.freqText(st)
    var band by remember(st.id) { mutableStateOf(curBand) }
    var num by remember(st.id) { mutableStateOf(curNum) }
    var error by remember(st.id) { mutableStateOf<String?>(null) }

    val preview: String = run {
        val v = num.trim().toFloatOrNull()
        when {
            num.isBlank() -> "待输入"
            v == null -> "格式不正确"
            band == "FM" && v in 87.5f..108.5f -> "FM " + String.format(java.util.Locale.US, "%.1f", v)
            band == "AM" && !num.contains('.') && v.toInt() in 500..1700 -> "AM " + v.toInt()
            band == "FM" -> "FM 范围 87.5 – 108.5"
            else -> "AM 范围 500 – 1700（整数）"
        }
    }
    val previewOk = preview.startsWith("FM ") || preview.startsWith("AM ")

    SheetFrame(theme, "设置频率 · ${st.name}", onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "没有频点标注的电台不会显示任何数字；你可以手动为它设置真实频点（只保存在本机，可随时清除）。",
                color = theme.sheetMuted, fontSize = 11.5.sp, lineHeight = 17.sp,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                ThemedChip(theme, "FM 调频", band == "FM", { band = "FM"; error = null; if (num.contains('.')) Unit })
                Spacer(Modifier.width(8.dp))
                ThemedChip(theme, "AM 中波", band == "AM", { band = "AM"; error = null; num = num.substringBefore('.') })
                Spacer(Modifier.weight(1f))
                Text(preview, color = if (previewOk) theme.accent else theme.muted, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Column {
                FieldLabel(theme, if (band == "FM") "频率（MHz）" else "频率（kHz）")
                ThemedField(
                    theme, num,
                    { input ->
                        num = input.filter { it.isDigit() || it == '.' }.take(6)
                        error = null
                    },
                    Modifier.fillMaxWidth(),
                    placeholder = if (band == "FM") "如 100.4" else "如 846",
                    keyboardType = KeyboardType.Decimal,
                )
            }
            if (error != null) {
                Text(error!!, color = theme.danger, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(
                if (band == "FM") "FM 调频范围 87.5 – 108.5 MHz（可带一位小数）" else "AM 中波范围 500 – 1700 kHz（整数）",
                color = theme.sheetMuted, fontSize = 11.sp,
            )
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemedButton(theme, "清除频点", Modifier.weight(0.8f), BtnTone.SECONDARY, height = 42.dp, textSize = 12.sp, onClick = {
                    vm.saveStationFreq(st, "")
                    onDismiss()
                })
                ThemedButton(theme, "保存频点", Modifier.weight(1f), BtnTone.PRIMARY, height = 42.dp, textSize = 12.sp, onClick = {
                    val raw = (if (band == "FM") "FM" else "AM") + num.trim()
                    val norm = StationFmt.normalizeInput(raw)
                    if (norm.isNullOrEmpty()) {
                        error = if (band == "FM") "请输入 87.5 – 108.5 之间的数值，如 100.4" else "请输入 500 – 1700 之间的整数，如 846"
                    } else {
                        vm.saveStationFreq(st, norm)
                        onDismiss()
                    }
                })
            }
        }
    }
}

// ============================================================================
// 失效电台 · 重新配置
// ============================================================================

@Composable
private fun DeadCard(
    theme: AppTheme,
    vm: RadioViewModel,
    st: Station,
    deadNote: String,
    onDismiss: () -> Unit,
    onToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var url by remember(st.id) { mutableStateOf(st.url) }
    var altsText by remember(st.id) { mutableStateOf(st.alts.joinToString("\n")) }
    var name by remember(st.id) { mutableStateOf(st.name) }
    var testing by remember(st.id) { mutableStateOf(false) }
    var note by remember(st.id) { mutableStateOf<String?>(null) }
    var noteOk by remember(st.id) { mutableStateOf(false) }

    Column(
        Modifier.fillMaxWidth().padding(vertical = 5.dp)
            .cardSurface(theme, shape = RoundedCornerShape(16.dp), bg = theme.sheetCard, corner = 16.dp)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(st.name, color = theme.sheetInk, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Box(Modifier.clip(RoundedCornerShape(4.dp)).background(theme.danger.copy(alpha = 0.16f)).padding(horizontal = 5.dp, vertical = 1.dp)) {
                Text("失效", color = theme.danger, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text(
            stationMeta(st, vm, dead = true) + if (deadNote.isNotBlank()) " · $deadNote" else "",
            color = theme.sheetMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp),
        )
        Spacer(Modifier.height(8.dp))
        FieldLabel(theme, "名称")
        ThemedField(theme, name, { name = it.take(30) }, Modifier.fillMaxWidth(), minHeight = 40.dp)
        Spacer(Modifier.height(6.dp))
        FieldLabel(theme, "直播流地址（可改成新的 m3u8 / mp3 地址）")
        ThemedField(theme, url, { url = it.trim() }, Modifier.fillMaxWidth(), placeholder = "https://…", minHeight = 40.dp, keyboardType = KeyboardType.Uri)
        Spacer(Modifier.height(6.dp))
        FieldLabel(theme, "备用地址（每行一个）")
        ThemedField(theme, altsText, { altsText = it }, Modifier.fillMaxWidth(), placeholder = "可选", singleLine = false, minHeight = 50.dp, keyboardType = KeyboardType.Uri)

        if (note != null) {
            Text(note!!, color = if (noteOk) theme.good else theme.danger, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ThemedButton(theme, if (testing) "测试中…" else "重测", Modifier.weight(1f), BtnTone.SECONDARY, height = 34.dp, textSize = 12.sp, onClick = {
                if (!testing) {
                    testing = true
                    note = null
                    scope.launch {
                        val cand = (listOf(url.trim()) + altsText.lines().map { it.trim() }).filter { it.startsWith("http") }.distinct()
                        var okMsg: String? = null
                        var last = "无有效地址"
                        for (u in cand.take(3)) {
                            val r = vm.probeUrl(u)
                            if (r.ok) {
                                okMsg = "✓ 可用（${r.ms}ms）" + if (u != url.trim()) " —— 备用地址更好，可点「保存并启用」" else ""
                                break
                            }
                            last = r.note.ifEmpty { "不可用" }
                        }
                        note = okMsg ?: "✗ 不可用：$last"
                        noteOk = okMsg != null
                        testing = false
                    }
                }
            })
            ThemedButton(theme, "保存并启用", Modifier.weight(1.15f), BtnTone.PRIMARY, height = 34.dp, textSize = 12.sp, onClick = {
                val u = url.trim()
                if (!u.startsWith("http://") && !u.startsWith("https://")) {
                    onToast("地址需要以 http:// 或 https:// 开头")
                } else {
                    val alts = altsText.lines().map { it.trim() }.filter { it.startsWith("http") && it != u }.distinct()
                    vm.saveReconfigured(st, name, u, st.cat, alts)
                    onDismiss()
                }
            })
            // 仅自定义电台可删除；目录电台失效后只能重新配置或忽略（隐藏）
            if (st.custom) {
                ThemedButton(theme, "删除", Modifier.weight(0.8f), BtnTone.DANGER, height = 34.dp, textSize = 12.sp, onClick = { vm.deleteStation(st.id); onDismiss() })
            }
            ThemedButton(theme, "忽略", Modifier.weight(0.8f), BtnTone.SECONDARY, height = 34.dp, textSize = 12.sp, onClick = { vm.ignoreDead(st.id); onDismiss() })
        }
    }
}

@Composable
fun DeadSheet(theme: AppTheme, vm: RadioViewModel, state: UiState, onDismiss: () -> Unit, onToast: (String) -> Unit) {
    val deadList = state.all.filter { it.id in state.dead }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    SheetFrame(theme, "失效电台 · 重新配置（${deadList.size}）", onDismiss) {
        Column(Modifier.heightIn(max = 600.dp).verticalScroll(rememberScrollState())) {
            if (deadList.isEmpty()) {
                Text("没有失效电台。体检中不可用的电台会列在这里，等你来重新配置。", color = theme.sheetMuted, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.padding(vertical = 18.dp))
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ThemedButton(theme, if (busy) "处理中…" else "重新测试全部", Modifier.weight(1f), BtnTone.SECONDARY, height = 38.dp, textSize = 12.sp, onClick = {
                        if (!busy) {
                            busy = true
                            scope.launch {
                                var ok = 0
                                var fail = 0
                                for (st in deadList) {
                                    val r = vm.retestStation(st)
                                    if (r.startsWith("线路可用")) ok++ else fail++
                                }
                                busy = false
                                onToast("复测完成：恢复 $ok 台，仍不可用 $fail 台")
                            }
                        }
                    })
                    ThemedButton(theme, "自动换源（联网）", Modifier.weight(1f), BtnTone.SECONDARY, height = 38.dp, textSize = 12.sp, onClick = { vm.autoFixDead(); onDismiss() })
                    ThemedButton(theme, "全部忽略", Modifier.weight(1f), BtnTone.SECONDARY, height = 38.dp, textSize = 12.sp, onClick = { vm.ignoreAllDead(); onDismiss() })
                }
                Text(
                    "点「重测」验证改好的地址；「保存并启用」立刻恢复显示；「忽略」保留显示并移出失效列表。",
                    color = theme.sheetMuted, fontSize = 11.5.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                )
                deadList.forEach { st -> DeadCard(theme, vm, st, state.dead[st.id]?.note ?: "", onDismiss, onToast) }
            }
        }
    }
}

// ============================================================================
// 备份导出 / 导入 / M3U 导入 / 确认
// ============================================================================

@Composable
fun ExportSheet(
    theme: AppTheme,
    vm: RadioViewModel,
    onDismiss: () -> Unit,
    onToast: (String) -> Unit,
    onCopy: (String) -> Unit,
    onExportFile: () -> Unit = {},
) {
    val text = remember { vm.exportJson() }
    SheetFrame(theme, "导出备份", onDismiss) {
        Text("把备份复制到剪贴板，或直接导出为 .json 文件（存到手机 / 发到聊天窗口）；换机或重装后在「导入备份」里粘贴或从文件导入即可恢复。", color = theme.sheetMuted, fontSize = 12.sp, lineHeight = 18.sp)
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier.fillMaxWidth().heightIn(max = 280.dp).cardSurface(theme, shape = RoundedCornerShape(14.dp), bg = theme.sheetCard, corner = 14.dp).padding(10.dp),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(text, color = theme.sheetInk, fontSize = 11.sp, lineHeight = 15.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedButton(theme, "复制全部", Modifier.weight(1f), BtnTone.SECONDARY, icon = GlyphKind.COPY, onClick = { onCopy(text); onToast("已复制备份内容") })
            ThemedButton(theme, "导出 JSON 文件", Modifier.weight(1.15f), BtnTone.PRIMARY, icon = GlyphKind.SHARE, onClick = onExportFile)
        }
        Spacer(Modifier.height(8.dp))
        ThemedButton(theme, "关闭", Modifier.fillMaxWidth(), BtnTone.SECONDARY, onClick = onDismiss)
    }
}

@Composable
fun ImportSheet(
    theme: AppTheme,
    vm: RadioViewModel,
    onDismiss: () -> Unit,
    onToast: (String) -> Unit,
    onPaste: () -> String?,
    pickedText: String? = null,
    pickedSeq: Int = 0,
    onPickFile: () -> Unit = {},
) {
    // 从文件选择到备份内容时替换输入框内容：pickedSeq 每次选文件自增，连选同一个文件也会重置（覆盖手动改过的文本）
    var text by remember(pickedText, pickedSeq) { mutableStateOf(pickedText ?: "") }
    SheetFrame(theme, "导入备份", onDismiss) {
        Text("粘贴之前导出的备份内容，或点「从文件选择」读取导出的 .json 备份；导入会覆盖当前的收藏、隐藏、自定义电台、线路配置、分组与音效设置（EQ / 响度均衡 / 低音 / 环绕 / 混响）。", color = theme.sheetMuted, fontSize = 12.sp, lineHeight = 18.sp)
        Spacer(Modifier.height(8.dp))
        ThemedField(theme, text, { text = it }, Modifier.fillMaxWidth(), placeholder = "在此粘贴备份 JSON，或从文件选择…", singleLine = false, minHeight = 140.dp)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedButton(theme, "从文件选择…", Modifier.weight(1f), BtnTone.SECONDARY, onClick = onPickFile)
            ThemedButton(theme, "粘贴", Modifier.weight(0.72f), BtnTone.SECONDARY, onClick = { onPaste()?.let { text = it } })
        }
        Spacer(Modifier.height(8.dp))
        ThemedButton(theme, "确认导入", Modifier.fillMaxWidth(), BtnTone.PRIMARY, onClick = {
            if (text.isBlank()) {
                onToast("请先粘贴或选择备份文件")
            } else if (vm.importJson(text.trim())) {
                onToast("导入成功")
                onDismiss()
            } else {
                onToast("内容不是有效的备份 JSON")
            }
        })
    }
}

@Composable
fun M3uImportSheet(theme: AppTheme, vm: RadioViewModel, onDismiss: () -> Unit, onToast: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    SheetFrame(theme, "导入 M3U / M3U8 列表", onDismiss) {
        Text("支持 M3U（#EXTINF）、每行「名称,地址」/「名称，地址」/「名称|地址」/「名称 地址」，也支持只贴地址。地址可为 mp3 / aac / m4a / m3u8 / 无扩展名直播流（起播时自动识别流类型），也可以是专辑页、播客 RSS、蜻蜓频道页等播单链接（播放时自动解析曲目顺序播放）。", color = theme.sheetMuted, fontSize = 12.sp, lineHeight = 18.sp)
        Spacer(Modifier.height(8.dp))
        ThemedField(
            theme, text, { text = it }, Modifier.fillMaxWidth(),
            placeholder = "#EXTM3U\n#EXTINF:-1,我的电台\nhttp://example.com/live.m3u8",
            singleLine = false, minHeight = 150.dp,
        )
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedButton(theme, "取消", Modifier.weight(1f), BtnTone.SECONDARY, onClick = onDismiss)
            ThemedButton(theme, "解析并导入", Modifier.weight(1f), BtnTone.PRIMARY, onClick = {
                if (text.isBlank()) {
                    onToast("请先粘贴 M3U 内容")
                } else {
                    val n = vm.importM3u(text)
                    if (n > 0) {
                        onToast("已导入 $n 个电台")
                        onDismiss()
                    } else {
                        onToast("没有解析到新的电台地址")
                    }
                }
            })
        }
    }
}

@Composable
fun ConfirmSheet(
    theme: AppTheme,
    title: String,
    message: String,
    confirmText: String,
    danger: Boolean = true,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    SheetFrame(theme, title, onDismiss) {
        Text(message, color = theme.sheetInk.copy(alpha = 0.86f), fontSize = 13.sp, lineHeight = 20.sp)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedButton(theme, "取消", Modifier.weight(1f), BtnTone.SECONDARY, onClick = onDismiss)
            ThemedButton(theme, confirmText, Modifier.weight(1f), if (danger) BtnTone.DANGER else BtnTone.PRIMARY, onClick = { onConfirm(); onDismiss() })
        }
    }
}


@Composable
fun BluetoothSyncSheet(
    theme: AppTheme,
    vm: RadioViewModel,
    onDismiss: () -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    var devices by remember { mutableStateOf(listOf<android.bluetooth.BluetoothDevice>()) }
    var status by remember { mutableStateOf("") }
    var receiving by remember { mutableStateOf(false) }
    var customOnly by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        devices = BluetoothSync.bonded()
        if (devices.isEmpty()) status = "没有已配对设备，请先在系统蓝牙设置里配对"
    }

    LaunchedEffect(Unit) {
        val need = Build.VERSION.SDK_INT >= 31 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        if (need) launcher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
        else {
            devices = BluetoothSync.bonded()
            if (devices.isEmpty()) status = "没有已配对设备，请先在系统蓝牙设置里配对"
        }
    }
    DisposableEffect(Unit) { onDispose { BluetoothSync.stopReceive() } }

    SheetFrame(theme, "蓝牙同步", onDismiss) {
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
        Text(
            if (customOnly) "只把本机的「自定义电台」通过蓝牙合并到另一台设备（按地址去重，不改动对方的收藏 / 线路 / 设置）。两台设备需先在系统蓝牙里配对。"
            else "把本机的电台库与设置（收藏 / 隐藏 / 自定义电台 / 主题 / 预设 / 线路 / 音效）通过蓝牙直传给另一台设备。两台设备需先在系统蓝牙里配对。",
            color = theme.sheetMuted, fontSize = 12.sp, lineHeight = 18.sp,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedChip(theme, "全部内容", !customOnly, { customOnly = false })
            ThemedChip(theme, "仅自定义电台", customOnly, { customOnly = true })
        }
        Spacer(Modifier.height(10.dp))
        ThemedButton(
            theme,
            if (receiving) "停止等待" else "等待接收",
            Modifier.fillMaxWidth(),
            if (receiving) BtnTone.DANGER else BtnTone.PRIMARY,
            onClick = {
                if (receiving) {
                    BluetoothSync.stopReceive()
                    receiving = false
                    status = "已停止等待"
                } else {
                    receiving = true
                    status = "正在等待对方发送…"
                    BluetoothSync.startReceive(
                        onPayload = { text ->
                            Handler(Looper.getMainLooper()).post {
                                val ok = vm.importSyncJson(text)
                                receiving = false
                                status = if (ok) "已接收并导入（${text.length / 1024}KB）" else "接收到的数据无法解析"
                                if (ok) onToast("蓝牙同步完成")
                            }
                        },
                        onError = { err ->
                            Handler(Looper.getMainLooper()).post {
                                receiving = false
                                status = err
                            }
                        },
                    )
                }
            },
        )
        if (status.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(status, color = theme.sheetMuted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(12.dp))
        Text("发送到已配对设备", color = theme.sheetInk, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        if (devices.isEmpty()) {
            Text("没有已配对设备", color = theme.sheetMuted, fontSize = 12.sp)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                devices.forEach { d ->
                    Row(
                        Modifier.fillMaxWidth()
                            .cardSurface(theme, shape = RoundedCornerShape(12.dp), bg = theme.sheetCard, corner = 12.dp)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                BluetoothSync.deviceName(d), color = theme.sheetInk, fontSize = 13.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Text(d.address ?: "", color = theme.sheetMuted, fontSize = 10.sp)
                        }
                        Spacer(Modifier.width(8.dp))
                        ThemedButton(
                            theme, "发送", Modifier.width(76.dp), BtnTone.PRIMARY,
                            onClick = {
                                status = "正在发送到 ${BluetoothSync.deviceName(d)}…"
                                val payload = vm.exportJson(customOnly)
                                BluetoothSync.send(d, payload) { ok, msg ->
                                    Handler(Looper.getMainLooper()).post {
                                        status = msg
                                        if (ok) onToast("已发送到 ${BluetoothSync.deviceName(d)}")
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
            }
}
}

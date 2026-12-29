package com.chunlei.radio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.data.HomeChips
import com.chunlei.radio.data.Station
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.RadioViewModel
import com.chunlei.radio.vm.UiState

/**
 * 首页电台集合自定义：勾选哪些集合显示在首页芯片条里（并可调整顺序）。
 * 首项固定为「全部本地」，其余按用户选择顺序展示。
 */
@Composable
fun HomeChipsSheet(
    theme: AppTheme,
    vm: RadioViewModel,
    state: UiState,
    onDismiss: () -> Unit,
) {
    // 不把 state.homeChips 作 remember key：删除分组/外部发布 homeChips 时不会重置弹层内尚未保存的勾选与排序
    var enabled by remember { mutableStateOf(state.homeChips.toList()) }
    val visibleIds = remember(state.visible) { state.visible.mapTo(HashSet()) { it.id } }
    var newGroupName by remember { mutableStateOf("") }
    var editingGid by remember { mutableStateOf<String?>(null) }
    var editName by remember { mutableStateOf("") }
    val hasGeo = state.geo != null
    val chipLabel: (String) -> String = { key ->
        if (HomeChips.isGroupKey(key)) {
            val gid = key.removePrefix(HomeChips.GROUP_PREFIX)
            state.groups.firstOrNull { it.id == gid }?.name ?: "分组"
        } else HomeChips.label(key)
    }

    SheetFrame(theme, "自定义首页电台集合", onDismiss) {
        Text(
            "勾选后按顺序显示在首页芯片条里；首项固定为「全部本地（本市＋省台）」，「本省」列出本省全部电台。" +
                "下方「我的分组」是自定义分组电台芯片：分组在电台 ⋯ 菜单「加入分组」里攒电台，显示顺序也在这里调整。",
            color = theme.sheetMuted, fontSize = 11.5.sp, lineHeight = 17.sp,
        )
        Spacer(Modifier.height(10.dp))
        // 整个弹层内容统一纵向滚动（小屏也不遮挡「保存」按钮），内部列表不再各自滚动
        Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).verticalScroll(rememberScrollState())) {

        // 已选中的（可上移 / 下移 / 移除）
        if (enabled.isNotEmpty()) {
            Text("已选 ${enabled.size} 项（按此顺序展示）", color = theme.sheetMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Column(Modifier.fillMaxWidth()) {
                enabled.forEachIndexed { i, key ->
                    val label = chipLabel(key)
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).padding(horizontal = 6.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${i + 1}", color = theme.sheetMuted, fontSize = 11.sp, modifier = Modifier.width(18.dp))
                        Text(
                            label, color = theme.sheetInk, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        if (i > 0) {
                            Text(
                                "↑", color = theme.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                                    val l = enabled.toMutableList()
                                    val t = l[i]; l[i] = l[i - 1]; l[i - 1] = t
                                    enabled = l
                                }.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                        Text(
                            "✕", color = theme.danger, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                                enabled = enabled.toMutableList().also { it.removeAt(i) }
                            }.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        Text("可选的集合", color = theme.sheetMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Column(Modifier.fillMaxWidth()) {
            HomeChips.optional.forEach { (key, _) ->
                if ((key == "city" || key == "prov") && !hasGeo) return@forEach
                val on = key in enabled
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                        enabled = if (on) enabled.toMutableList().also { it.remove(key) }
                        else enabled + key
                    }.padding(horizontal = 8.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier.width(18.dp).height(18.dp).clip(RoundedCornerShape(5.dp))
                            .then(if (on) Modifier.background(theme.accent) else Modifier.background(theme.fieldBg)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (on) Glyph(GlyphKind.CHECK, theme.accentOn, size = 12.dp)
                    }
                    Text(
                        HomeChips.label(key), color = if (on) theme.accent else theme.sheetInk,
                        fontSize = 13.5.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    if (on) Text("已添加", color = theme.sheetMuted, fontSize = 10.5.sp)
                }
            }
        }
        // 我的分组：自定义分组电台芯片（勾选显示到首页芯片条；可改名 / 删除 / 新建）
        Spacer(Modifier.height(10.dp))
        Text("我的分组（首页分组芯片）", color = theme.sheetMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Column(Modifier.fillMaxWidth()) {
            state.groups.forEach { g ->
                val key = HomeChips.groupKey(g.id)
                val on = key in enabled
                if (editingGid == g.id) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ThemedField(theme, editName, { editName = it.take(16) }, Modifier.weight(1f), placeholder = "分组名称", minHeight = 40.dp)
                        Text(
                            "保存", color = theme.accent, fontSize = 12.5.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                                vm.renameGroup(g.id, editName)
                                editingGid = null
                            }.padding(horizontal = 6.dp, vertical = 6.dp),
                        )
                        Text(
                            "取消", color = theme.sheetMuted, fontSize = 12.5.sp,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { editingGid = null }.padding(horizontal = 6.dp, vertical = 6.dp),
                        )
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                            enabled = if (on) enabled.filter { it != key } else enabled + key
                        }.padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier.width(18.dp).height(18.dp).clip(RoundedCornerShape(5.dp))
                                .then(if (on) Modifier.background(theme.accent) else Modifier.background(theme.fieldBg)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (on) Glyph(GlyphKind.CHECK, theme.accentOn, size = 12.dp)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                g.name, color = if (on) theme.accent else theme.sheetInk,
                                fontSize = 13.5.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            )
                            Text(
                                "${g.ids.count { it in visibleIds }} 台 · ${if (on) "显示在首页芯片条" else "未显示"}（电台 ⋯ 菜单里加入/移出电台）",
                                color = theme.sheetMuted, fontSize = 10.5.sp, maxLines = 1,
                            )
                        }
                        Text(
                            "改名", color = theme.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                                editingGid = g.id
                                editName = g.name
                            }.padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                        Text(
                            "删除", color = theme.danger, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                                vm.deleteGroup(g.id)
                                enabled = enabled.filter { it != key }
                            }.padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            if (state.groups.isEmpty()) {
                Text(
                    "还没有分组：在下面新建一个，再到任意电台的 ⋯ 菜单「加入分组」把电台拉进来。",
                    color = theme.sheetMuted, fontSize = 11.sp, lineHeight = 16.sp,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemedField(
                theme, newGroupName, { newGroupName = it.take(16) }, Modifier.weight(1f),
                placeholder = "新分组名称，如：儿童故事", minHeight = 40.dp,
            )
            ThemedButton(theme, "新建分组", Modifier.width(96.dp), BtnTone.PRIMARY, height = 40.dp, textSize = 12.sp) {
                val nm = newGroupName.trim()
                if (nm.isEmpty()) {
                    vm.messages.tryEmit("请填写分组名称")
                } else {
                    // 不直接写进首页芯片：先勾选进本地 enabled，点「保存」后随芯片顺序一起落盘
                    val id = vm.createGroup(nm, addToHome = false)
                    if (id != null) {
                        enabled = enabled + HomeChips.groupKey(id)
                        newGroupName = ""
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedButton(theme, "恢复默认", Modifier.weight(0.4f), BtnTone.SECONDARY, height = 44.dp) {
                enabled = HomeChips.defaultEnabled.toList()
            }
            ThemedButton(theme, "保存", Modifier.weight(0.6f), BtnTone.PRIMARY, height = 44.dp) {
                vm.setHomeChips(enabled)
                onDismiss()
            }
        }
        }
    }
}

/**
 * 「加入分组」弹层：把某个电台勾选进一个或多个自定义分组（首页分组芯片），或直接新建分组并加入。
 * 勾选变化即时生效（取消勾选即移出分组）。
 */
@Composable
fun GroupPickSheet(
    theme: AppTheme,
    vm: RadioViewModel,
    state: UiState,
    st: Station,
    onDismiss: () -> Unit,
) {
    var newName by remember { mutableStateOf("") }
    val visibleIds = remember(state.visible) { state.visible.mapTo(HashSet()) { it.id } }
    SheetFrame(theme, "「${st.name.take(14)}」加入分组", onDismiss) {
        Text(
            "勾选后该电台会出现在对应的首页分组芯片里（按加入顺序展示）；芯片是否显示、排序在首页芯片条「＋」里调整。",
            color = theme.sheetMuted, fontSize = 11.5.sp, lineHeight = 17.sp,
        )
        Spacer(Modifier.height(10.dp))
        if (state.groups.isEmpty()) {
            Text(
                "还没有分组：在下面新建一个，会自动把该电台加进去。",
                color = theme.sheetMuted, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(vertical = 6.dp),
            )
        } else {
            Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                state.groups.forEach { g ->
                    val on = st.id in g.ids
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable { vm.setGroupMember(g.id, st.id, !on) }
                            .padding(horizontal = 8.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.width(18.dp).height(18.dp).clip(RoundedCornerShape(5.dp))
                                .then(if (on) Modifier.background(theme.accent) else Modifier.background(theme.fieldBg)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (on) Glyph(GlyphKind.CHECK, theme.accentOn, size = 12.dp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                g.name, color = if (on) theme.accent else theme.sheetInk,
                                fontSize = 13.5.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            )
                            Text(
                                "${g.ids.count { it in visibleIds }} 台" + if (on) " · 已加入（点此移出）" else "",
                                color = theme.sheetMuted, fontSize = 10.5.sp,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemedField(
                theme, newName, { newName = it.take(16) }, Modifier.weight(1f),
                placeholder = "新建分组名称并加入", minHeight = 42.dp,
            )
            ThemedButton(theme, "新建并加入", Modifier.width(104.dp), BtnTone.PRIMARY, height = 42.dp, textSize = 12.sp) {
                val nm = newName.trim()
                if (nm.isEmpty()) {
                    vm.messages.tryEmit("请填写分组名称")
                } else {
                    val id = vm.createGroup(nm)
                    if (id != null) {
                        vm.setGroupMember(id, st.id, true)
                        newName = ""
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        ThemedButton(theme, "完成", Modifier.fillMaxWidth(), BtnTone.SECONDARY, height = 42.dp, onClick = onDismiss)
    }
}

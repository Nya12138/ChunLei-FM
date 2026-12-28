package com.chunlei.radio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.theme.AppTheme

/** 批量管理所处的列表语境：普通电台列表（收藏/隐藏/删除）/ 已隐藏 / 回收站 */
enum class BatchKind { NORMAL, HIDDEN, DELETED }

/** 需要二次确认的批量操作 */
enum class BatchConfirmKind { TO_RECYCLE, PURGE, CLEAR_RECYCLE }

/**
 * 全 App 共用的电台批量多选状态（由 AppRoot 持有并传给各列表页，页面切换/返回时退出选择模式）：
 *  - 参考成熟商业软件逻辑：长按行或点「批量管理」进入；顶部条显示「已选 N 项 + 全选」，底部操作条按语境给动作；
 *  - [candidates] 是当前语境下可全选的全部条目（页面在列表变化时同步，选中的 id 会自动裁剪到 candidates 内）。
 */
@Stable
class BatchState {
    // 注意：必须是 Compose snapshot state（by mutableStateOf）才会驱动重组；普通 var 即使标 @Stable 也不会刷新界面
    var active: Boolean by mutableStateOf(false)
        private set
    var kind: BatchKind by mutableStateOf(BatchKind.NORMAL)
        private set
    var selected: Set<String> by mutableStateOf(emptySet())
        private set
    var candidates: List<String> by mutableStateOf(emptyList())
        private set

    fun start(kind: BatchKind, initialId: String? = null, candidateIds: List<String> = emptyList()) {
        this.kind = kind
        val cand = candidateIds.filter { it.isNotBlank() }.distinct()
        candidates = cand
        // 只有候选集为空（调用方未提供列表）或初始项确实在当前候选集内才带选，避免出现选中了列表里看不到的条目
        val init = initialId?.takeIf { it.isNotBlank() }
        selected = if (init != null && (cand.isEmpty() || init in cand)) setOf(init) else emptySet()
        active = true
    }

    fun toggle(id: String) {
        if (id.isBlank()) return
        // 候选集已确定时只允许选择当前列表内条目（隐藏/过滤/分页变化后旧 id 不会被误选）
        if (candidates.isNotEmpty() && id !in candidates) return
        selected = if (id in selected) selected - id else selected + id
    }

    /** 页面集合变化时更新可选项，并把已选裁剪到当前集合内 */
    fun updateCandidates(ids: List<String>) {
        val cand = ids.filter { it.isNotBlank() }.distinct()
        candidates = cand
        val candSet = cand.toHashSet()
        val pruned = selected.filter { it in candSet }.toSet()
        if (pruned != selected) selected = pruned
    }

    fun selectAll() {
        selected = candidates.toSet()
    }

    fun clearSelection() {
        selected = emptySet()
    }

    fun allSelected(): Boolean = candidates.isNotEmpty() && candidates.all { it in selected }

    fun exit() {
        active = false
        selected = emptySet()
        candidates = emptyList()
        kind = BatchKind.NORMAL
    }
}

/** 圆形选择框（选中：主题 accent 填充 + 对勾；未选：空心圆）；带语义描述便于无障碍朗读 */
@Composable
fun SelectionCheck(theme: AppTheme, checked: Boolean, modifier: Modifier = Modifier, size: Dp = 22.dp, onDark: Boolean = false) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(if (checked) theme.accent else Color.Transparent)
            .border(
                if (theme.isSignal) 2.dp else 1.5.dp,
                when {
                    checked -> theme.accent
                    onDark -> Color.White.copy(alpha = 0.85f)
                    else -> theme.muted.copy(alpha = 0.7f)
                },
                CircleShape,
            )
            .semantics { contentDescription = if (checked) "已选中" else "未选中" },
        contentAlignment = Alignment.Center,
    ) {
        if (checked) Glyph(GlyphKind.CHECK, theme.accentOn, size = size * 0.62f, strokeWidth = 2.4.dp)
    }
}

/** 批量选择顶部条：取消(×) / 已选 N 项 / 全选（全部已选时变「取消全选」） */
@Composable
fun BatchTopBar(theme: AppTheme, batch: BatchState, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(theme.sheetBg)
            .drawBehind {
                drawLine(theme.navBorder, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            }
            .padding(start = 8.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBtn(GlyphKind.CLOSE, theme.inkSoft, size = 36.dp, iconSize = 15.dp, onClick = { batch.exit() })
        Spacer(Modifier.width(4.dp))
        Text(
            "已选 ${batch.selected.size} 项",
            color = theme.ink, fontSize = 15.sp,
            fontWeight = if (theme.isSignal) FontWeight.Black else FontWeight.Bold, maxLines = 1,
        )
        if (batch.candidates.isNotEmpty()) {
            Spacer(Modifier.width(6.dp))
            Text("共 ${batch.candidates.size} 项", color = theme.muted, fontSize = 11.sp, maxLines = 1)
        }
        Spacer(Modifier.weight(1f))
        val all = batch.allSelected()
        Text(
            if (all) "取消全选" else "全选",
            color = if (batch.candidates.isEmpty()) theme.muted.copy(alpha = 0.5f) else theme.accent,
            fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = batch.candidates.isNotEmpty()) {
                    if (all) batch.clearSelection() else batch.selectAll()
                }
                .padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

/** 底部批量操作条的一个动作按钮定义 */
data class BatchAction(
    val label: String,
    val icon: GlyphKind?,
    val tone: BtnTone,
    val onClick: () -> Unit,
)

/** 批量操作底部条：按钮等宽排布；未选中任何项时全部禁用（仅全选可用） */
@Composable
fun BatchActionBar(
    theme: AppTheme,
    actions: List<BatchAction>,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .background(theme.sheetBg)
            .drawBehind {
                drawLine(theme.navBorder, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx())
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        actions.forEach { a ->
            ThemedButton(
                theme = theme,
                text = a.label,
                modifier = Modifier.weight(1f),
                tone = a.tone,
                icon = a.icon,
                enabled = enabled,
                height = 40.dp,
                textSize = 12.sp,
                onClick = a.onClick,
            )
        }
    }
}

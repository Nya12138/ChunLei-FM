package com.chunlei.radio.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 批量多选状态机纯逻辑单测（BatchState 只依赖 Compose snapshot state，不依赖 Android 运行时）：
 * 覆盖进入/长按带选、点选切换、候选集更新时裁剪、全选/取消全选、退出清空。
 */
class BatchStateTest {

    @Test
    fun startWithLongPressSelectsInitialItemAndSetsKind() {
        val b = BatchState()
        assertFalse(b.active)
        b.start(BatchKind.NORMAL, "a", listOf("a", "b", "c", "a", " "))
        assertTrue(b.active)
        assertEquals(BatchKind.NORMAL, b.kind)
        assertEquals(setOf("a"), b.selected)
        assertEquals(listOf("a", "b", "c"), b.candidates) // 去重 + 去空
        assertFalse(b.allSelected())
    }

    @Test
    fun toggleAddsAndRemovesSelection() {
        val b = BatchState()
        b.start(BatchKind.DELETED, null, listOf("x", "y"))
        assertTrue(b.selected.isEmpty())
        b.toggle("x")
        assertEquals(setOf("x"), b.selected)
        b.toggle("y")
        assertEquals(setOf("x", "y"), b.selected)
        assertTrue(b.allSelected())
        b.toggle("x")
        assertEquals(setOf("y"), b.selected)
        assertFalse(b.allSelected())
        b.toggle("") // 空 id 忽略
        assertEquals(setOf("y"), b.selected)
    }

    @Test
    fun updateCandidatesPrunesSelectionToCurrentList() {
        val b = BatchState()
        b.start(BatchKind.NORMAL, null, listOf("a", "b", "c"))
        b.selectAll()
        assertEquals(setOf("a", "b", "c"), b.selected)
        // 列表过滤/刷新后 c 不在候选内 → 自动从已选移除，避免对不可见条目执行批量操作
        b.updateCandidates(listOf("a", "b"))
        assertEquals(setOf("a", "b"), b.selected)
        assertEquals(listOf("a", "b"), b.candidates)
        assertTrue(b.allSelected())
        // 候选清空时已选也随之清空
        b.updateCandidates(emptyList())
        assertTrue(b.selected.isEmpty())
        assertFalse(b.allSelected())
    }

    @Test
    fun selectAllAndClearSelectionToggle() {
        val b = BatchState()
        b.start(BatchKind.HIDDEN, null, listOf("1", "2", "3"))
        assertFalse(b.allSelected())
        b.selectAll()
        assertEquals(3, b.selected.size)
        assertTrue(b.allSelected())
        b.clearSelection()
        assertTrue(b.selected.isEmpty())
        assertFalse(b.allSelected())
    }

    @Test
    fun exitResetsActiveSelectionCandidatesAndKind() {
        val b = BatchState()
        b.start(BatchKind.DELETED, "1", listOf("1", "2"))
        b.toggle("2")
        b.exit()
        assertFalse(b.active)
        assertTrue(b.selected.isEmpty())
        assertTrue(b.candidates.isEmpty())
        assertEquals(BatchKind.NORMAL, b.kind)
        // 退出后可重新进入另一种语境
        b.start(BatchKind.HIDDEN, null, listOf("h"))
        assertTrue(b.active)
        assertEquals(BatchKind.HIDDEN, b.kind)
        assertTrue(b.selected.isEmpty())
    }

    @Test
    fun toggleRejectsNonCandidateAndStartIgnoresInitialOutsideCandidates() {
        val b = BatchState()
        b.start(BatchKind.NORMAL, "ghost", listOf("a", "b"))
        // 初始项不在候选集（例如列表已变化）时不带选，避免选中列表里不可见的条目
        assertTrue(b.selected.isEmpty())
        b.toggle("a")
        assertEquals(setOf("a"), b.selected)
        // 非候选 id 不可选
        b.toggle("ghost")
        b.toggle("zzz")
        assertEquals(setOf("a"), b.selected)
        // 候选集为空时（调用方未提供列表）允许自由选择
        val free = BatchState()
        free.start(BatchKind.NORMAL, null, emptyList())
        free.toggle("any")
        assertEquals(setOf("any"), free.selected)
    }
}

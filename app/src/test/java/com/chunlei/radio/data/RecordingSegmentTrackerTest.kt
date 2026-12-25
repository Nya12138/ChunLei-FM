package com.chunlei.radio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 录制期间节目分段状态机纯逻辑单测（无 Android 依赖） */
class RecordingSegmentTrackerTest {

    @Test
    fun emptyOrBlankProgramIsIgnoredUntilValidProgramAppears() {
        val t = RecordingSegmentTracker()
        t.onProgram("", "08:00–09:00", 0L)
        t.onProgram("   ", "", 1_000L)
        assertTrue(t.snapshot(5_000L).isEmpty())
        t.onProgram(" 新闻联播 ", " 19:00–19:30 ", 2_000L)
        val segs = t.snapshot(10_000L)
        assertEquals(1, segs.size)
        assertEquals("新闻联播", segs[0].name)
        assertEquals("19:00–19:30", segs[0].timeText)
        assertEquals(2_000L, segs[0].startMs)
        assertEquals(10_000L, segs[0].endMs)
    }

    @Test
    fun programChangesClosePreviousSegmentAndOpenNextAtElapsed() {
        val t = RecordingSegmentTracker()
        t.onProgram("早间新闻", "07:00–08:00", 0L)
        t.onProgram("交通路况", "08:00–09:00", 60_000L)
        t.onProgram("音乐时间", "09:00–10:00", 120_000L)
        val segs = t.snapshot(180_000L)
        assertEquals(3, segs.size)
        assertEquals(listOf("早间新闻", "交通路况", "音乐时间"), segs.map { it.name })
        assertEquals(listOf(0L to 60_000L, 60_000L to 120_000L, 120_000L to 180_000L), segs.map { it.startMs to it.endMs })
    }

    @Test
    fun duplicateProgramSameNameAndTimeTextIsIgnored() {
        val t = RecordingSegmentTracker()
        t.onProgram("音乐时间", "09:00–10:00", 0L)
        t.onProgram("音乐时间", "09:00–10:00", 5_000L) // 轮询重复回报同一节目
        t.onProgram("音乐时间", "10:00–11:00", 30_000L) // 同名但新时段 → 新段
        val segs = t.snapshot(50_000L)
        assertEquals(2, segs.size)
        assertEquals("09:00–10:00", segs[0].timeText)
        assertEquals(0L, segs[0].startMs)
        assertEquals(30_000L, segs[0].endMs)
        assertEquals("10:00–11:00", segs[1].timeText)
        assertEquals(30_000L, segs[1].startMs)
    }

    @Test
    fun blankProgramBetweenSameProgramDoesNotSplitSegment() {
        val t = RecordingSegmentTracker()
        t.onProgram("新闻", "08:00–09:00", 0L)
        t.onProgram("", "", 4_000L) // 暂时取不到节目表：不切段
        t.onProgram("新闻", "08:00–09:00", 6_000L) // 恢复后同节目：去重
        val segs = t.snapshot(10_000L)
        assertEquals(1, segs.size)
        assertEquals(0L, segs[0].startMs)
        assertEquals(10_000L, segs[0].endMs)
    }

    @Test
    fun zeroLengthSegmentAtSameElapsedIsReplacedByNewProgram() {
        // 起播瞬间/暂停期间节目切换：同一录制偏移连续换节目，只保留最后真正有音频的段
        val t = RecordingSegmentTracker()
        t.onProgram("A", "t1", 0L)
        t.onProgram("B", "t2", 0L)
        var segs = t.snapshot(5_000L)
        assertEquals(1, segs.size)
        assertEquals("B", segs[0].name)
        assertEquals(0L, segs[0].startMs)
        assertEquals(5_000L, segs[0].endMs)

        // 暂停在 5000ms 处发生两次节目切换：B 结束与 C 开始都被压成零长度 → 仅保留 A 与 D
        t.onProgram("C", "t3", 5_000L)
        t.onProgram("D", "t4", 5_000L)
        segs = t.snapshot(12_000L)
        assertEquals(listOf("B", "D"), segs.map { it.name })
        assertEquals(5_000L, segs[0].endMs)
        assertEquals(5_000L, segs[1].startMs)
        assertEquals(12_000L, segs[1].endMs)
    }

    @Test
    fun negativeElapsedIsClampedToZeroAndSnapshotIsRepeatable() {
        val t = RecordingSegmentTracker()
        t.onProgram("节目", "", -50L)
        val first = t.snapshot(1_000L)
        val second = t.snapshot(2_000L)
        assertEquals(0L, first[0].startMs)
        assertEquals(1_000L, first[0].endMs)
        // snapshot 不改内部状态：可反复取不同收尾时长（停止时写临时元数据、最终回调再写最终值）
        assertEquals(2_000L, second[0].endMs)
        // 时长为 0（未录到任何音频）→ 过滤成空
        assertTrue(t.snapshot(0L).isEmpty())
    }
}

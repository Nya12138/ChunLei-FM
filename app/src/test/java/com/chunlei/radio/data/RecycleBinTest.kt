package com.chunlei.radio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 回收站 7 天保留策略纯逻辑单测（无 Android 依赖） */
class RecycleBinTest {

    private val t0 = 1_766_000_000_000L

    @Test
    fun ttlIsExactlySevenDays() {
        assertEquals(7, RecycleBin.TTL_DAYS)
        assertEquals(7L * 24 * 60 * 60 * 1000, RecycleBin.TTL_MS)
        assertEquals(t0 + RecycleBin.TTL_MS, RecycleBin.expireAt(t0))
    }

    @Test
    fun isExpiredBoundary() {
        assertFalse(RecycleBin.isExpired(t0, t0))
        assertFalse(RecycleBin.isExpired(t0, t0 + RecycleBin.TTL_MS - 1))
        assertTrue(RecycleBin.isExpired(t0, t0 + RecycleBin.TTL_MS))
        assertTrue(RecycleBin.isExpired(t0, t0 + RecycleBin.TTL_MS + 12345))
    }

    @Test
    fun remainingDaysRoundsUpAndClampsAtZero() {
        assertEquals(7, RecycleBin.remainingDays(t0, t0))
        assertEquals(7, RecycleBin.remainingDays(t0, t0 + 1))
        assertEquals(6, RecycleBin.remainingDays(t0, t0 + RecycleBin.DAY_MS))
        assertEquals(2, RecycleBin.remainingDays(t0, t0 + 5 * RecycleBin.DAY_MS))
        assertEquals(1, RecycleBin.remainingDays(t0, t0 + 6 * RecycleBin.DAY_MS))
        assertEquals(1, RecycleBin.remainingDays(t0, t0 + RecycleBin.TTL_MS - 1))
        assertEquals(0, RecycleBin.remainingDays(t0, t0 + RecycleBin.TTL_MS))
        assertEquals(0, RecycleBin.remainingDays(t0, t0 + 99 * RecycleBin.DAY_MS))
        // 非法/极端时间不崩溃
        assertEquals(0, RecycleBin.remainingDays(Long.MIN_VALUE / 2, 0L))
    }

    @Test
    fun remainingLabelShowsDaysTodayAndExpired() {
        assertEquals("剩余 7 天", RecycleBin.remainingLabel(t0, t0))
        assertEquals("剩余 2 天", RecycleBin.remainingLabel(t0, t0 + 5 * RecycleBin.DAY_MS))
        // 不到 1 天 / 正好 1 天 → 今天到期
        assertEquals("今天到期", RecycleBin.remainingLabel(t0, t0 + 6 * RecycleBin.DAY_MS))
        assertEquals("今天到期", RecycleBin.remainingLabel(t0, t0 + RecycleBin.TTL_MS - 1))
        assertEquals("已到期", RecycleBin.remainingLabel(t0, t0 + RecycleBin.TTL_MS))
        // 刚过 1 天（剩 23 小时）仍显示「今天到期」，剩余天数向上取整为 1
        assertEquals("今天到期", RecycleBin.remainingLabel(t0, t0 + 6 * RecycleBin.DAY_MS + 3_600_000L))
        assertEquals(1, RecycleBin.remainingDays(t0, t0 + 6 * RecycleBin.DAY_MS + 1))
    }

    @Test
    fun extremeTimestampsDoNotOverflowCrash() {
        // 极大/极小时间戳下只做钳制，不抛异常
        assertTrue(RecycleBin.isExpired(0L, Long.MAX_VALUE))
        assertEquals(0, RecycleBin.remainingDays(0L, Long.MAX_VALUE))
        assertEquals("已到期", RecycleBin.remainingLabel(0L, Long.MAX_VALUE))
        // 删除时间极大（溢出后 expireAt 为负）也安全返回 0/已到期
        assertEquals(0, RecycleBin.remainingDays(Long.MAX_VALUE, 0L))
    }

    @Test
    fun expireAtLabelIsFormatted() {
        val label = RecycleBin.expireAtLabel(t0)
        assertTrue(Regex("^\\d{2}-\\d{2}$").matches(label))
    }
}

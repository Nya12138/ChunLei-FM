package com.chunlei.radio.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 回收站策略（纯逻辑，可 JVM 单测）：电台移入回收站后保留 [TTL_DAYS] 天，到期自动彻底删除。
 *  - [deletedAt] 记录移入回收站的时间（毫秒）；旧版本没有时间戳的记录在加载时按「当前时间」兜底，
 *    避免升级瞬间把历史回收站条目全部清空；
 *  - 到期后由应用启动 / 回到前台时统一彻底清理（见 RadioViewModel.purgeExpiredRecycle）。
 */
object RecycleBin {
    const val TTL_DAYS = 7
    const val DAY_MS = 24L * 60 * 60 * 1000
    const val TTL_MS = TTL_DAYS * DAY_MS

    fun expireAt(deletedAtMs: Long): Long = deletedAtMs + TTL_MS

    /** 是否到达/超过自动彻底删除时间 */
    fun isExpired(deletedAtMs: Long, nowMs: Long): Boolean = nowMs >= expireAt(deletedAtMs)

    /** 剩余天数（向上取整；已到期返回 0） */
    fun remainingDays(deletedAtMs: Long, nowMs: Long): Int {
        val remain = expireAt(deletedAtMs) - nowMs
        if (remain <= 0L) return 0
        return ((remain + DAY_MS - 1) / DAY_MS).toInt()
    }

    /** 列表中展示的剩余时间文案：已到期 / 今天到期 / 剩余 N 天 */
    fun remainingLabel(deletedAtMs: Long, nowMs: Long): String {
        val remain = expireAt(deletedAtMs) - nowMs
        if (remain <= 0L) return "已到期"
        return if (remain <= DAY_MS) "今天到期" else "剩余 ${remainingDays(deletedAtMs, nowMs)} 天"
    }

    /** 到期日期展示（MM-dd，够 7 天保留期精度，列表文案更紧凑不易被截断） */
    fun expireAtLabel(deletedAtMs: Long): String =
        SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(expireAt(deletedAtMs)))
}

package com.chunlei.radio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 电台录制：命名 / 分组 / 节目段 / 格式标签 / 时长与大小格式化 纯逻辑单测（无 Android 依赖） */
class RecordingMetaTest {

    private fun item(id: String, station: String, at: Long, dur: Long = 60_000L) = RecordingItem(
        id = id, path = "F:/x/$id", stationName = station, createdAtMs = at,
        durationMs = dur, sizeBytes = 1_000_000L,
    )

    @Test
    fun sanitizeTitleReplacesIllegalAndControlCharsAndCollapsesSpaces() {
        assertEquals("央广 中国之声 FM 100.4", RecordingMeta.sanitizeTitle("央广  中国之声/FM:100.4?"))
        assertEquals("A B C", RecordingMeta.sanitizeTitle("A\nB\tC"))
        assertEquals("A B", RecordingMeta.sanitizeTitle("A\u007FB")) // DEL 控制字符
        assertEquals("a b b", RecordingMeta.sanitizeTitle("  a\\b/b  "))
        // 全是非法/空白字符 → 兜底「电台」
        assertEquals("电台", RecordingMeta.sanitizeTitle("   "))
        assertEquals("电台", RecordingMeta.sanitizeTitle("///:::***"))
        assertEquals("电台", RecordingMeta.sanitizeTitle(""))
    }

    @Test
    fun sanitizeTitleCapsLengthAt24() {
        val long = "一二三四五六七八九十".repeat(4) // 40 字
        val s = RecordingMeta.sanitizeTitle(long)
        assertEquals(24, s.length)
        assertEquals(long.take(24), s)
    }

    @Test
    fun fileNameAndTimestampRoundTripForWavAndM4a() {
        val time = 1_766_000_000_000L // 固定时刻
        val sdf = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
        val truncated = sdf.parse(sdf.format(Date(time)))!!.time

        val fw = RecordingMeta.fileName("广东音乐之声", time)
        assertTrue(fw.startsWith("广东音乐之声_"))
        assertTrue(fw.endsWith(".wav"))
        assertEquals(RecFormat.WAV, RecordingMeta.formatOf(fw))
        assertEquals("广东音乐之声", RecordingMeta.titleOf(fw))
        assertEquals(truncated, RecordingMeta.timestampOf(fw))

        val fm = RecordingMeta.fileName("广东音乐之声", time, RecFormat.M4A)
        assertTrue(fm.endsWith(".m4a"))
        assertEquals(RecFormat.M4A, RecordingMeta.formatOf(fm))
        assertEquals("广东音乐之声", RecordingMeta.titleOf(fm))
        assertEquals(truncated, RecordingMeta.timestampOf(fm))
        assertEquals(fw.removeSuffix(".wav"), RecordingMeta.baseNameOf(fm))
        // 非法格式回退 WAV
        assertEquals(RecFormat.WAV, RecFormat.of("bogus"))
        assertTrue(RecordingMeta.fileName("台", time, "bogus").endsWith(".wav"))
    }

    @Test
    fun titleWithUnderscoreOrBadCharsStillRoundTrips() {
        val time = 1_733_000_000_000L
        val f = RecordingMeta.fileName("FM_100.4 音乐/台", time)
        // 非法字符被替换、下划线保留；标题按最后一个下划线切分仍能完整还原
        assertEquals("FM_100.4 音乐 台", RecordingMeta.titleOf(f))
        assertEquals(time / 1000L, RecordingMeta.timestampOf(f)!! / 1000L)
    }

    @Test
    fun titleOfAndTimestampOfFallBackGracefullyAndAudioFileRecognition() {
        assertEquals("无后缀名", RecordingMeta.titleOf("无后缀名"))
        assertEquals("旧格式", RecordingMeta.titleOf("旧格式.wav"))
        assertEquals("旧格式M4A", RecordingMeta.titleOf("旧格式M4A.m4a"))
        assertNull(RecordingMeta.timestampOf("旧格式.wav"))
        assertNull(RecordingMeta.timestampOf("台名_20261225.wav"))
        assertEquals("电台", RecordingMeta.titleOf("_20261225-103000.wav"))
        assertTrue(RecordingMeta.isAudioFile("a.wav"))
        assertTrue(RecordingMeta.isAudioFile("a.M4A"))
        assertTrue(!RecordingMeta.isAudioFile("a.meta.json"))
        assertTrue(!RecordingMeta.isAudioFile("a.wav.tmp"))
    }

    @Test
    fun groupByStationSortsGroupsAndItemsByTimeDescending() {
        val a1 = item("a1.wav", "台A", 1000L)
        val a2 = item("a2.wav", "台A", 3000L)
        val b1 = item("b1.m4a", "台B", 2000L)
        val c1 = item("c1.wav", "台C", 5000L, 120_000L)
        val groups = RecordingMeta.groupByStation(listOf(a1, b1, a2, c1))
        // 组间按最新一段的录制时间：C(5000) → A(3000) → B(2000)
        assertEquals(listOf("台C", "台A", "台B"), groups.map { it.first })
        // 组内按录制时间倒序
        assertEquals(listOf("a2.wav", "a1.wav"), groups[1].second.map { it.id })
        assertTrue(RecordingMeta.groupByStation(emptyList()).isEmpty())
    }

    @Test
    fun segmentIndexAtUsesStartEndRangesAndReturnsMinusOneOutside() {
        val segs = listOf(
            RecSegment("早间新闻", "07:00–08:00", 0L, 600_000L),
            RecSegment("交通路况", "08:00–09:00", 600_000L, 1_200_000L),
            RecSegment("音乐时间", "09:00–10:00", 1_200_000L, 1_800_000L),
        )
        assertEquals(-1, RecordingMeta.segmentIndexAt(emptyList(), 0L))
        assertEquals(-1, RecordingMeta.segmentIndexAt(segs, -1L))
        assertEquals(0, RecordingMeta.segmentIndexAt(segs, 0L))
        assertEquals(0, RecordingMeta.segmentIndexAt(segs, 599_999L))
        assertEquals(1, RecordingMeta.segmentIndexAt(segs, 600_000L))
        assertEquals(1, RecordingMeta.segmentIndexAt(segs, 1_199_999L))
        assertEquals(2, RecordingMeta.segmentIndexAt(segs, 1_200_000L))
        assertEquals(2, RecordingMeta.segmentIndexAt(segs, 1_799_999L))
        // 末段结束之后不再高亮末段
        assertEquals(-1, RecordingMeta.segmentIndexAt(segs, 1_800_000L))
        assertEquals(-1, RecordingMeta.segmentIndexAt(segs, 9_999_999L))
        // 首段晚开始 / 段间空隙 / 未结束段（仅 endMs<0 视为持续到结尾）
        val late = listOf(
            RecSegment("A", "", 1_000L, 2_000L),
            RecSegment("B", "", 3_000L, -1L),
        )
        assertEquals(-1, RecordingMeta.segmentIndexAt(late, 0L))
        assertEquals(-1, RecordingMeta.segmentIndexAt(late, 999L))
        assertEquals(0, RecordingMeta.segmentIndexAt(late, 1_000L))
        assertEquals(0, RecordingMeta.segmentIndexAt(late, 1_999L))
        assertEquals(-1, RecordingMeta.segmentIndexAt(late, 2_000L))
        assertEquals(-1, RecordingMeta.segmentIndexAt(late, 2_999L))
        assertEquals(1, RecordingMeta.segmentIndexAt(late, 3_000L))
        assertEquals(1, RecordingMeta.segmentIndexAt(late, 999_999L))
        // 零长度段（endMs==startMs）不被当作开放到结尾的段
        val zero = listOf(RecSegment("A", "", 0L, 0L), RecSegment("B", "", 1_000L, 2_000L))
        assertEquals(-1, RecordingMeta.segmentIndexAt(zero, 0L))
        assertEquals(-1, RecordingMeta.segmentIndexAt(zero, 500L))
        assertEquals(1, RecordingMeta.segmentIndexAt(zero, 1_000L))
        assertEquals(-1, RecordingMeta.segmentIndexAt(zero, 2_000L))
    }

    @Test
    fun timestampRejectsInvalidDatesAndFileNameSuffixStaysWithin24Chars() {
        // 宽松日期滚动会误解析：严格模式应判为非法
        assertNull(RecordingMeta.timestampOf("台名_20261399-999999.wav"))
        assertNull(RecordingMeta.timestampOf("台名_20261225-246000.wav"))
        val time = 1_766_000_000_000L
        val longName = "台".repeat(30) // sanitize 截到 24 字
        val f1 = RecordingMeta.fileName(longName, time, RecFormat.WAV, 1)
        val f2 = RecordingMeta.fileName(longName, time, RecFormat.WAV, 2)
        assertTrue(f1 != f2)
        assertEquals(24, RecordingMeta.titleOf(f1).length)
        assertEquals(24, RecordingMeta.titleOf(f2).length)
        assertEquals(RecordingMeta.titleOf(f1).take(21) + "(2)", RecordingMeta.titleOf(f2))
        assertTrue(f2.contains("(2)_"))
    }

    @Test
    fun formatSegmentJoinsNameAndTimeAndOmitsBlankParts() {
        assertEquals("新闻联播 · 19:00–19:30", RecordingMeta.formatSegment(RecSegment("新闻联播", "19:00–19:30", 0L)))
        assertEquals("新闻联播", RecordingMeta.formatSegment(RecSegment(" 新闻联播 ", "", 0L)))
        assertEquals("19:00–19:30", RecordingMeta.formatSegment(RecSegment("", "19:00–19:30", 0L)))
    }

    @Test
    fun sampleRateAndChannelLabels() {
        assertEquals("44.1 kHz", RecordingMeta.sampleRateLabel(44100))
        assertEquals("48 kHz", RecordingMeta.sampleRateLabel(48000))
        assertEquals("22.05 kHz", RecordingMeta.sampleRateLabel(22050))
        assertEquals("32 kHz", RecordingMeta.sampleRateLabel(32000))
        assertEquals("", RecordingMeta.sampleRateLabel(0))
        assertEquals("", RecordingMeta.sampleRateLabel(-44100))
        assertEquals("立体声", RecordingMeta.channelsLabel(2))
        assertEquals("单声道", RecordingMeta.channelsLabel(1))
        assertEquals("6 声道", RecordingMeta.channelsLabel(6))
        assertEquals("", RecordingMeta.channelsLabel(0))
    }

    @Test
    fun qualityTextBadgeLabelAndMimeForWavAndM4a() {
        assertEquals("WAV · 16-bit · 44.1 kHz · 立体声", RecordingMeta.qualityText(RecFormat.WAV, 44100, 2, 0))
        assertEquals("WAV · 16-bit · 48 kHz · 单声道", RecordingMeta.qualityText(RecFormat.WAV, 48000, 1, 0))
        assertEquals("M4A · AAC 128kbps · 44.1 kHz · 立体声", RecordingMeta.qualityText(RecFormat.M4A, 44100, 2, 128))
        assertEquals("M4A · AAC 192kbps · 48 kHz · 单声道", RecordingMeta.qualityText(RecFormat.M4A, 48000, 1, 192))
        // 缺失信息不出现多余分隔符
        assertEquals("M4A", RecordingMeta.qualityText(RecFormat.M4A, 0, 0, 0))
        assertEquals("WAV · 16-bit", RecordingMeta.qualityText(RecFormat.WAV, 0, 0, 0))
        assertEquals("WAV", RecordingMeta.formatBadge(RecFormat.WAV))
        assertEquals("M4A", RecordingMeta.formatBadge(RecFormat.M4A))
        assertEquals("WAV（无损）", RecordingMeta.formatLabel(RecFormat.WAV))
        assertEquals("M4A（AAC 压缩）", RecordingMeta.formatLabel(RecFormat.M4A))
        assertEquals("audio/x-wav", RecordingMeta.mimeOf(RecFormat.WAV))
        assertEquals("audio/mp4", RecordingMeta.mimeOf(RecFormat.M4A))
    }

    @Test
    fun formatDurationCoversMinuteHourAndClampsNegative() {
        assertEquals("00:00", RecordingMeta.formatDuration(0))
        assertEquals("00:00", RecordingMeta.formatDuration(999))
        assertEquals("00:00", RecordingMeta.formatDuration(-5000))
        assertEquals("00:01", RecordingMeta.formatDuration(1000))
        assertEquals("00:59", RecordingMeta.formatDuration(59_999))
        assertEquals("01:00", RecordingMeta.formatDuration(60_000))
        assertEquals("59:59", RecordingMeta.formatDuration(3_599_999))
        assertEquals("1:00:00", RecordingMeta.formatDuration(3_600_000))
        assertEquals("1:01:01", RecordingMeta.formatDuration(3_661_000))
        assertEquals("2:00:00", RecordingMeta.formatDuration(RecordingMeta.MAX_DURATION_MS))
    }

    @Test
    fun formatSizeUsesBinaryUnitsAndClampsNegative() {
        assertEquals("0 B", RecordingMeta.formatSize(0))
        assertEquals("0 B", RecordingMeta.formatSize(-10))
        assertEquals("512 B", RecordingMeta.formatSize(512))
        assertEquals("1 KB", RecordingMeta.formatSize(1024))
        assertEquals("10 KB", RecordingMeta.formatSize(10_240))
        assertEquals("1.5 MB", RecordingMeta.formatSize(1_572_864))
        assertEquals("10.6 MB", RecordingMeta.formatSize(11_111_111))
        assertEquals("1.00 GB", RecordingMeta.formatSize(1L shl 30))
    }

    @Test
    fun limitsFitInsideRiff32BitSize() {
        // 2 小时 44.1k 立体声 16-bit 的 PCM 字节数必须落在 RIFF 32 位长度上限内
        val maxBytes = 44_100L * 2 * 2 * (RecordingMeta.MAX_DURATION_MS / 1000L)
        assertTrue(maxBytes < 0xFFFFFFFFL - 36L)
        assertEquals(7_200_000L, RecordingMeta.MAX_DURATION_MS)
    }
}

package com.chunlei.radio.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 录制容器格式 */
object RecFormat {
    const val WAV = "wav"
    const val M4A = "m4a"
    const val EXT_WAV = ".wav"
    const val EXT_M4A = ".m4a"

    fun of(raw: String?): String = if (raw == M4A) M4A else WAV
}

/** 录制输出配置（编码格式 / 采样率 / 声道 / AAC 码率） */
data class RecConfig(
    /** [RecFormat.WAV] 或 [RecFormat.M4A] */
    val format: String = RecFormat.WAV,
    /** 0 = 跟随音频流原始采样率；否则 44100 / 48000 */
    val sampleRate: Int = 0,
    /** 2 = 立体声，1 = 单声道 */
    val channels: Int = 2,
    /** AAC 码率（kbps，仅 M4A 生效） */
    val aacBitrateKbps: Int = 128,
)

/** 录制过程中自动跟踪的节目段（当前电台的节目表变化时切段）；endMs = -1 表示录制结束时才收尾 */
data class RecSegment(
    val name: String,
    val timeText: String,
    val startMs: Long,
    val endMs: Long = -1L,
)

/** 一段本地录音的元信息（由文件名 + 同名 `.meta.json` 侧车文件得到，不额外维护单一索引） */
data class RecordingItem(
    val id: String,
    val path: String,
    val stationName: String,
    val createdAtMs: Long,
    val durationMs: Long,
    val sizeBytes: Long,
    /** [RecFormat.WAV] / [RecFormat.M4A] */
    val format: String = RecFormat.WAV,
    val sampleRate: Int = 0,
    val channels: Int = 0,
    /** AAC 码率 kbps（WAV 为 0 / 未知） */
    val bitrateKbps: Int = 0,
    val segments: List<RecSegment> = emptyList(),
)

/**
 * 电台录制的命名 / 展示格式约定（纯 Kotlin，可 JVM 单测）：
 *  - 文件名 =「台名_yyyyMMdd-HHmmss.wav|.m4a」：台名经非法字符清理，时间戳作为后缀，标题与时间均可从文件名反解；
 *  - 录音与同名 `.meta.json`（台名/时间/格式/采样率/声道/码率/节目段）一起保存在应用私有目录 files/recordings/；
 *  - 旧录音（无 meta）按文件名与文件头 / 媒体探测兜底展示，节目段为空。
 */
object RecordingMeta {
    const val DIR = "recordings"
    const val EXT_WAV = RecFormat.EXT_WAV
    const val EXT_M4A = RecFormat.EXT_M4A

    /** 单段录音时长上限（2 小时；44.1kHz 立体声 16-bit WAV 约 1.27GB，仍在 RIFF 32 位长度上限内） */
    const val MAX_DURATION_MS = 2L * 60 * 60 * 1000

    /** 开始录制前要求的最小可用空间（100MB ≈ 10 分钟 44.1k 立体声 WAV） */
    const val MIN_FREE_BYTES = 100L * 1024 * 1024

    /** 录制中可用空间低于该值自动结束（32MB） */
    const val LOW_FREE_BYTES = 32L * 1024 * 1024

    private const val MAX_TITLE_LEN = 24
    private const val TS_PATTERN = "yyyyMMdd-HHmmss"
    private val TS_RE = Regex("^\\d{8}-\\d{6}$")
    private const val BAD_CHARS = "\\/:*?\"<>|"

    fun extOf(format: String): String = if (RecFormat.of(format) == RecFormat.M4A) EXT_M4A else EXT_WAV

    /** 按扩展名判断容器格式（未知按 WAV） */
    fun formatOf(fileName: String): String =
        if (fileName.endsWith(EXT_M4A, ignoreCase = true)) RecFormat.M4A else RecFormat.WAV

    fun isAudioFile(fileName: String): Boolean =
        fileName.endsWith(EXT_WAV, ignoreCase = true) || fileName.endsWith(EXT_M4A, ignoreCase = true)

    /**
     * 录音文件名（不含目录）；[seq] >= 2 时追加「(seq)」去重后缀，
     * 后缀计入 24 字标题上限（先截断台名再拼后缀），避免 24 字台名把后缀截掉后仍撞名。
     */
    fun fileName(stationName: String, timeMs: Long, format: String = RecFormat.WAV, seq: Int = 1): String {
        val raw = sanitizeTitle(stationName)
        val suffix = if (seq >= 2) "($seq)" else ""
        val title = if (suffix.isEmpty()) raw
        else (raw.take((MAX_TITLE_LEN - suffix.length).coerceAtLeast(1)) + suffix).take(MAX_TITLE_LEN)
        return title + "_" + tsFormat(timeMs) + extOf(format)
    }

    /** 清理台名作为文件名标题：替换路径/保留非法字符与控制字符、压缩空白、限制长度；空则「电台」 */
    fun sanitizeTitle(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw.trim()) {
            val bad = ch.code < 0x20 || ch.code == 0x7F || ch in BAD_CHARS
            sb.append(if (bad) ' ' else ch)
        }
        var cleaned = sb.toString().replace(Regex("\\s+"), " ").trim()
        if (cleaned.length > MAX_TITLE_LEN) cleaned = cleaned.take(MAX_TITLE_LEN).trim()
        return cleaned.ifEmpty { "电台" }
    }

    /** 去掉音频扩展名后的文件名主干（供同名 .meta.json 命名） */
    fun baseNameOf(fileName: String): String = fileBase(fileName)

    /** 从文件名取台名标题；无下划线时直接去扩展名 */
    fun titleOf(fileName: String): String {
        val base = fileBase(fileName)
        val i = base.lastIndexOf('_')
        val t = if (i < 0) base else base.substring(0, i)
        return t.ifBlank { "电台" }
    }

    /** 从文件名解析录制开始时间（毫秒）；不符合命名规则或日期非法返回 null */
    fun timestampOf(fileName: String): Long? {
        val base = fileBase(fileName)
        val i = base.lastIndexOf('_')
        if (i < 0) return null
        val ts = base.substring(i + 1)
        if (!TS_RE.matches(ts)) return null
        return runCatching {
            val sdf = SimpleDateFormat(TS_PATTERN, Locale.US)
            sdf.isLenient = false
            sdf.parse(ts)?.time
        }.getOrNull()
    }

    /** 按台名归组：组内按录制时间倒序，组间按最新一段的录制时间倒序 */
    fun groupByStation(items: List<RecordingItem>): List<Pair<String, List<RecordingItem>>> {
        val map = LinkedHashMap<String, MutableList<RecordingItem>>()
        for (it in items) map.getOrPut(it.stationName) { ArrayList() }.add(it)
        return map.map { (k, v) ->
            k to v.sortedWith(compareByDescending<RecordingItem> { it.createdAtMs }.thenByDescending { it.id })
        }.sortedByDescending { (_, v) -> v.maxOfOrNull { it.createdAtMs } ?: 0L }
    }

    /** 回放位置（相对录制起点毫秒）落在第几个节目段 [startMs, endMs)；落在任何段之外返回 -1（无节目段 / 段前段后间隙） */
    fun segmentIndexAt(segments: List<RecSegment>, posMs: Long): Int {
        for (i in segments.indices) {
            val s = segments[i]
            // 仅 endMs<0（未收尾）视为开放段；endMs==startMs 的零长度段不命中任何位置
            val end = if (s.endMs < 0L) Long.MAX_VALUE else s.endMs
            if (posMs >= s.startMs && posMs < end) return i
        }
        return -1
    }

    /** 节目段展示文案：「节目名 · 起止时间」（缺失部分省略） */
    fun formatSegment(seg: RecSegment): String =
        listOf(seg.name.trim(), seg.timeText.trim()).filter { it.isNotEmpty() }.joinToString(" · ")

    /** 采样率显示：44.1 kHz / 48 kHz / 22.05 kHz；<=0 返回空串 */
    fun sampleRateLabel(rate: Int): String = when {
        rate <= 0 -> ""
        rate == 44100 -> "44.1 kHz"
        rate == 48000 -> "48 kHz"
        rate % 1000 == 0 -> "${rate / 1000} kHz"
        else -> java.text.DecimalFormat("0.###", java.text.DecimalFormatSymbols(Locale.US)).format(rate / 1000.0) + " kHz"
    }

    /** 声道显示：单声道 / 立体声 / N 声道；<=0 返回空串 */
    fun channelsLabel(ch: Int): String = when {
        ch <= 0 -> ""
        ch == 1 -> "单声道"
        ch == 2 -> "立体声"
        else -> "$ch 声道"
    }

    /** 录音规格一行文案，如「WAV · 16-bit · 44.1 kHz · 立体声」/「M4A · AAC 128kbps · 44.1 kHz · 立体声」 */
    fun qualityText(format: String, sampleRate: Int, channels: Int, bitrateKbps: Int): String {
        val parts = ArrayList<String>(4)
        if (RecFormat.of(format) == RecFormat.M4A) {
            parts.add("M4A")
            if (bitrateKbps > 0) parts.add("AAC ${bitrateKbps}kbps")
        } else {
            parts.add("WAV")
            parts.add("16-bit")
        }
        sampleRateLabel(sampleRate).takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        channelsLabel(channels).takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        return parts.joinToString(" · ")
    }

    /** 格式徽标短文本：WAV / M4A */
    fun formatBadge(format: String): String = if (RecFormat.of(format) == RecFormat.M4A) "M4A" else "WAV"

    /** 格式选项长文本（设置界面用） */
    fun formatLabel(format: String): String =
        if (RecFormat.of(format) == RecFormat.M4A) "M4A（AAC 压缩）" else "WAV（无损）"

    /** 分享用 MIME 类型 */
    fun mimeOf(format: String): String = if (RecFormat.of(format) == RecFormat.M4A) "audio/mp4" else "audio/x-wav"

    /** 时长显示：mm:ss（≥1 小时为 h:mm:ss） */
    fun formatDuration(ms: Long): String {
        val sec = ms.coerceAtLeast(0L) / 1000L
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    /** 文件大小显示（B / KB / MB / GB） */
    fun formatSize(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b >= 1L shl 30 -> String.format(Locale.US, "%.2f GB", b / (1024.0 * 1024.0 * 1024.0))
            b >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024.0))
            b >= 1024L -> String.format(Locale.US, "%.0f KB", b / 1024.0)
            else -> "$b B"
        }
    }

    private fun fileBase(fileName: String): String = when {
        fileName.endsWith(EXT_WAV, ignoreCase = true) -> fileName.dropLast(EXT_WAV.length)
        fileName.endsWith(EXT_M4A, ignoreCase = true) -> fileName.dropLast(EXT_M4A.length)
        else -> fileName
    }

    private fun tsFormat(ms: Long): String = SimpleDateFormat(TS_PATTERN, Locale.US).format(Date(ms))
}


/**
 * 录制期间节目分段状态机（纯 Kotlin，可 JVM 单测）：
 *  - [onProgram]：节目名非空时，若与最近一段节目（名 + 时间段）不同 → 结束上一段（偏移 = 已录时长）并开新段；
 *    空节目名忽略（暂时取不到节目表不切段）；同名同时间段去重；
 *    暂停期间/起播瞬间切换产生的 0 长度段用新节目替换；播放偏移取「已录时长」而非墙钟（暂停期间不前进）。
 *  - [snapshot]：收尾视图（未结束段补 endMs = durationMs，过滤空段）；可反复调用（停止时写临时元数据、最终回调再写最终值）。
 */
class RecordingSegmentTracker {
    private val list = ArrayList<RecSegment>()
    private var lastKey: String? = null

    fun onProgram(name: String, timeText: String, elapsedMs: Long) {
        val nm = name.trim()
        if (nm.isEmpty()) return // 暂时取不到节目信息时不切段
        val tt = timeText.trim()
        val key = nm + "\u0001" + tt
        if (key == lastKey) return
        val el = elapsedMs.coerceAtLeast(0L)
        if (list.isNotEmpty()) {
            val last = list[list.size - 1]
            if (last.endMs < 0L) list[list.size - 1] = last.copy(endMs = el)
        }
        // 暂停期间切换节目 / 起播瞬间切换：上一段被压成 0 长度 → 用新节目替换，避免留下空段
        if (list.isNotEmpty()) {
            val last = list[list.size - 1]
            if (last.startMs == el && last.endMs == el) list.removeAt(list.size - 1)
        }
        list.add(RecSegment(nm, tt, startMs = el, endMs = -1L))
        lastKey = key
    }

    /** 收尾视图：未结束段补 endMs，过滤空段 */
    fun snapshot(durationMs: Long): List<RecSegment> =
        list.map { if (it.endMs < 0L) it.copy(endMs = durationMs) else it }
            .filter { it.name.isNotBlank() && it.endMs > it.startMs }
}

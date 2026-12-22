package com.chunlei.radio.probe

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import kotlin.math.roundToInt

/**
 * 单条直播流可用性 + 起播延迟 + 真实吞吐 + 源码率 检测（原生 HttpURLConnection）。
 *  - HTTP 非 2xx → 失效
 *  - HLS（#EXTM3U / mpegurl）：解析主列表→变体→媒体列表，校验 #EXTINF/#EXT-X-TARGETDURATION，
 *    抓第一个分片并读最多 64KB / 1.8s 统计吞吐 kbps（分片 2xx 且非 HTML 才算可用）
 *  - 非 HLS：读最多 24KB / 2s 统计吞吐 kbps；音频魔数或 Content-Type 音频类才算可用，HTML/纯文本错误页拒绝；
 *    读到一半异常：样本 <4KB 判「读取中断」失败，样本足够保留可用且吞吐按保守 ≤64kbps 计（避免误判或误选主源）
 *  - ms = 起播耗时；kbps = 实测吞吐；bitrate = 源码率估计（kbps，0=未知）：
 *      · MP3：跳过 ID3v2（含 footer）后解析 MPEG Layer III 帧头码率表（并用下一帧同版本/同层/合法索引校验，防假同步）
 *      · AAC：ADTS 帧头（帧长×采样率/1024 推算）
 *      · HLS：#EXT-X-STREAM-INF 行优先 AVERAGE-BANDWIDTH、回退 BANDWIDTH（排除 I-FRAME-STREAM-INF）；
 *             无则用首个分片 Content-Length（或正常读完的完整字节）÷ EXTINF 时长；分片读异常判失败不按半截字节算
 *    有了 kbps 与 bitrate 就能算「带宽余量倍数 = 实测吞吐 ÷ 源码率」，低带宽时选余量最大的源
 */
object LinkProbe {

    data class ProbeResult(
        val ok: Boolean,
        val code: Int = 0,
        val note: String = "",
        val ms: Long = 0,
        val kbps: Int = 0,
        /** 源码率估计（kbps）；0 表示探测不到（如 Ogg/FLAC 或分片无 Content-Length） */
        val bitrate: Int = 0,
    )

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    private fun open(url: String, timeoutMs: Int): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = minOf(timeoutMs, 3000)
            instanceFollowRedirects = true
            useCaches = false
            requestMethod = "GET"
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "*/*")
            setRequestProperty("Connection", "close")
        }

    private fun resolve(base: String, rel: String): String {
        if (rel.startsWith("http://") || rel.startsWith("https://")) return rel
        if (rel.startsWith("//")) {
            return runCatching { URL(base).protocol + ":" + rel }.getOrDefault("https:" + rel)
        }
        if (rel.startsWith("/")) {
            return runCatching { URL(base).let { it.protocol + "://" + it.authority + rel } }.getOrDefault(rel)
        }
        val i = base.lastIndexOf('/')
        return (if (i >= 0) base.substring(0, i + 1) else "") + rel
    }

    private fun firstUri(playlist: String, base: String, wantVariant: Boolean): String? {
        val lines = playlist.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (wantVariant) {
            val i = lines.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF") }
            if (i >= 0) lines.drop(i + 1).firstOrNull { !it.startsWith("#") }?.let { return resolve(base, it) }
            return null
        }
        val uri = lines.firstOrNull { !it.startsWith("#") } ?: return null
        return resolve(base, uri)
    }

    /** 播放列表里是否已有完整的「#EXT-X-STREAM-INF 行 + 紧随的 URI 行」（避免首包截断时重复拉取、或漏拉变体） */
    private fun hasVariantUri(playlist: String): Boolean {
        val lines = playlist.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val i = lines.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF") }
        return i >= 0 && lines.drop(i + 1).any { it.isNotEmpty() && !it.startsWith("#") }
    }

    private fun fetchText(url: String, timeoutMs: Int, maxBytes: Int = 4096): String {
        var conn: HttpURLConnection? = null
        try {
            conn = open(url, timeoutMs)
            if (conn.responseCode !in 200..299) return ""
            val buf = ByteArray(maxBytes)
            var total = 0
            val ins = conn.inputStream
            val start = SystemClock.elapsedRealtime()
            while (total < maxBytes && SystemClock.elapsedRealtime() - start < 4000) {
                val n = runCatching { ins.read(buf, total, maxBytes - total) }.getOrDefault(-1)
                if (n <= 0) break
                total += n
                val s = String(buf, 0, total, Charsets.ISO_8859_1)
                if (s.contains("#EXTINF") || total >= maxBytes) break
                val ls = s.lines().map { it.trim() }
                val idx = ls.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF") }
                if (idx >= 0 && ls.drop(idx + 1).any { t -> t.isNotEmpty() && !t.startsWith("#") }) break
            }
            return if (total > 0) String(buf, 0, total, Charsets.ISO_8859_1) else ""
        } catch (_: Exception) {
            return ""
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    // ------------------------------------------------------------ 源码率探测

    private fun u8(b: Byte): Int = b.toInt() and 0xFF

    /** 主列表 #EXT-X-STREAM-INF 的 BANDWIDTH（bps → kbps）：只在 STREAM-INF 行内取（排除 I-FRAME-STREAM-INF），优先 AVERAGE-BANDWIDTH 平均值 */
    private fun parseHlsBandwidthKbps(text: String): Int {
        // 注意可能是 “:BANDWIDTH=…”（紧跟冒号）或 “,BANDWIDTH=…”；排除 AVERAGE-BANDWIDTH（前面是 -）
        val line = text.lines().firstOrNull { it.trimStart().startsWith("#EXT-X-STREAM-INF") } ?: return 0
        val avg = Regex("(?:^|[:,\\s])AVERAGE-BANDWIDTH=(\\d+)").find(line)
        val bw = Regex("(?:^|[:,\\s])BANDWIDTH=(\\d+)").find(line)
        val bps = (avg ?: bw)?.groupValues?.get(1)?.toLongOrNull() ?: return 0
        return if (bps <= 0L) 0 else (bps / 1000L).toInt().coerceIn(1, 20_000)
    }

    /** 媒体列表第一个 #EXTINF 的时长（秒） */
    private fun parseFirstExtinfSec(text: String): Double {
        val i = text.indexOf("#EXTINF:")
        if (i < 0) return 0.0
        val s = text.substring(i + 8).substringBefore(',').substringBefore('\n').trim()
        return s.toDoubleOrNull() ?: 0.0
    }

    /** 从音频流开头字节探测源码率（MP3 Layer III / AAC ADTS） */
    private fun detectBitrateKbps(buf: ByteArray, n: Int): Int {
        val mp3 = mp3BitrateKbps(buf, n)
        if (mp3 > 0) return mp3
        return aacAdtsBitrateKbps(buf, n)
    }

    /**
     * MPEG Layer III 帧头码率：
     *  - 跳过 ID3v2（"ID3" + 版本 + flags + 4 字节 synchsafe 大小）
     *  - 扫描 0xFFEx 同步字，解析版本/采样率/码率索引，用帧长定位下一帧同步字做校验（防随机数据假同步）
     */
    private fun mp3BitrateKbps(buf: ByteArray, n: Int): Int {
        if (n < 8) return 0
        var off = 0
        if (u8(buf[0]) == 0x49 && u8(buf[1]) == 0x44 && u8(buf[2]) == 0x33) {
            if (n < 10) return 0
            val flags = u8(buf[5])
            val size = ((u8(buf[6]) and 0x7F) shl 21) or ((u8(buf[7]) and 0x7F) shl 14) or
                ((u8(buf[8]) and 0x7F) shl 7) or (u8(buf[9]) and 0x7F)
            // ID3v2.4 footer 标志位（flags bit4）时标签尾还带 10 字节 footer
            off = 10 + size + (if ((flags and 0x10) != 0) 10 else 0)
            if (off < 0 || off + 8 > n) return 0
        }
        val brV1L3 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
        val brV2L3 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
        val srV1 = intArrayOf(44100, 48000, 32000)
        var i = off
        val end = n - 4
        while (i <= end) {
            val b0 = u8(buf[i])
            val b1 = u8(buf[i + 1])
            if (b0 != 0xFF || (b1 and 0xE0) != 0xE0) { i++; continue }
            val ver = (b1 ushr 3) and 0x03   // 3=MPEG1, 2=MPEG2, 0=MPEG2.5, 1=保留
            val layer = (b1 ushr 1) and 0x03 // 1=Layer III
            if (ver == 1 || layer != 1) { i++; continue }
            val idx = (u8(buf[i + 2]) ushr 4) and 0x0F
            val sri = (u8(buf[i + 2]) ushr 2) and 0x03
            if (idx <= 0 || idx >= 15 || sri >= 3) { i++; continue }
            val isV1 = ver == 3
            val br = if (isV1) brV1L3[idx] else brV2L3[idx]
            val sr = when (ver) {
                3 -> srV1[sri]
                2 -> srV1[sri] / 2
                else -> srV1[sri] / 4
            }
            if (br <= 0 || sr <= 0) { i++; continue }
            val pad = (u8(buf[i + 2]) ushr 1) and 0x01
            val frameLen = (if (isV1) 144 else 72) * br * 1000 / sr + pad
            if (frameLen < 24) { i++; continue }
            val next = i + frameLen
            val hasNext = next + 3 < n
            val nextSync = hasNext &&
                u8(buf[next]) == 0xFF &&
                (u8(buf[next + 1]) and 0xE0) == 0xE0 &&
                ((u8(buf[next + 1]) ushr 3) and 0x03) == ver &&
                ((u8(buf[next + 1]) ushr 1) and 0x03) == layer &&
                ((u8(buf[next + 2]) ushr 4) and 0x0F) in 1..14 &&
                ((u8(buf[next + 2]) ushr 2) and 0x03) < 3
            if (nextSync) return br
            // 缓冲末尾不足以校验下一帧：只接受开头附近的首个完整帧头（避免随机数据假同步）
            if (!hasNext && i - off < 512) return br
            i++
        }
        return 0
    }

    /** AAC ADTS：帧长 13 bit、采样率索引 4 bit → 码率 = 帧字节 × 8 × 采样率 ÷ 1024 ÷ 1000 */
    private fun aacAdtsBitrateKbps(buf: ByteArray, n: Int): Int {
        if (n < 8) return 0
        val srTab = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)
        var i = 0
        val end = n - 7
        while (i <= end) {
            val b0 = u8(buf[i])
            val b1 = u8(buf[i + 1])
            // 12 bit 同步字 + layer 字段必须为 00（b1 的低两位看起来是 00，掩码排除 ID/protection 位）
            if (b0 != 0xFF || (b1 and 0xF6) != 0xF0) { i++; continue }
            val sri = (u8(buf[i + 2]) ushr 2) and 0x0F
            if (sri >= srTab.size) { i++; continue }
            val frameLen = ((u8(buf[i + 3]) and 0x03) shl 11) or (u8(buf[i + 4]) shl 3) or ((u8(buf[i + 5]) ushr 5) and 0x07)
            if (frameLen < 24) { i++; continue }
            val next = i + frameLen
            val nextSync = next + 1 < n && u8(buf[next]) == 0xFF && (u8(buf[next + 1]) and 0xF6) == 0xF0
            if (nextSync) {
                val kbps = frameLen * 8L * srTab[sri] / 1024L / 1000L
                if (kbps > 0) return kbps.toInt().coerceIn(1, 2000)
            }
            i++
        }
        return 0
    }

    // ------------------------------------------------------------ 探测主流程

    suspend fun check(url: String, timeoutMs: Int = 5000): ProbeResult {
        return withContext(Dispatchers.IO) {
            val t0 = SystemClock.elapsedRealtime()
            var conn: HttpURLConnection? = null
            try {
                conn = open(url, timeoutMs)
                val code = conn.responseCode
                val ct = (conn.contentType ?: "").lowercase()
                if (code < 200 || code > 299) {
                    return@withContext ProbeResult(false, code, "HTTP $code", SystemClock.elapsedRealtime() - t0)
                }
                val ins = conn.inputStream
                val firstBuf = ByteArray(4096)
                val n0 = runCatching { ins.read(firstBuf) }.getOrDefault(-1)
                val firstMs = SystemClock.elapsedRealtime() - t0
                if (n0 <= 0) return@withContext ProbeResult(false, code, "无有效数据", firstMs)
                val head = String(firstBuf, 0, n0, Charsets.ISO_8859_1)
                val isPlaylist = head.contains("#EXTM3U", ignoreCase = true) || ct.contains("mpegurl")

                if (isPlaylist) {
                    runCatching { conn.disconnect() }
                    var pl = head
                    // 首包可能截断在任意位置：既无完整媒体列表（EXTINF）也无完整主列表（STREAM-INF+URI）时再拉一次完整列表
                    if (!pl.contains("#EXTINF") && !hasVariantUri(pl)) {
                        val more = fetchText(url, timeoutMs, 8192)
                        if (more.length > pl.length) pl = more
                    }
                    var base = url
                    var depth = 0
                    var bandwidthKbps = parseHlsBandwidthKbps(pl)
                    while (depth < 2) {
                        val variant = firstUri(pl, base, wantVariant = true) ?: break
                        val vtext = fetchText(variant, timeoutMs, 4096)
                        if (!vtext.contains("#EXTM3U", ignoreCase = true)) {
                            return@withContext ProbeResult(false, 0, "变体列表无效", SystemClock.elapsedRealtime() - t0)
                        }
                        if (bandwidthKbps <= 0) bandwidthKbps = parseHlsBandwidthKbps(pl)
                        pl = vtext
                        base = variant
                        depth++
                    }
                    if (!pl.contains("#EXTINF")) {
                        return@withContext ProbeResult(false, 0, "播放列表无分片", SystemClock.elapsedRealtime() - t0)
                    }
                    if (!pl.contains("#EXT-X-TARGETDURATION")) {
                        return@withContext ProbeResult(false, 0, "缺少TARGETDURATION", SystemClock.elapsedRealtime() - t0)
                    }
                    val extinfSec = parseFirstExtinfSec(pl)
                    val seg = firstUri(pl, base, wantVariant = false)
                        ?: return@withContext ProbeResult(false, 0, "播放列表无分片", SystemClock.elapsedRealtime() - t0)
                    val segStart = SystemClock.elapsedRealtime()
                    var c3: HttpURLConnection? = null
                    try {
                        c3 = open(seg, timeoutMs)
                        val sc = c3.responseCode
                        if (sc < 200 || sc > 299) {
                            return@withContext ProbeResult(false, sc, "分片不可用", SystemClock.elapsedRealtime() - t0)
                        }
                        val contentLen = c3.contentLengthLong
                        val sIns = c3.inputStream
                        val buf = ByteArray(65536)
                        var total = 0
                        var firstSegMs = -1L
                        var segFinished = false
                        var segReadErr = false
                        while (total < buf.size && SystemClock.elapsedRealtime() - segStart < 1800) {
                            val r = try {
                                sIns.read(buf, total, buf.size - total)
                            } catch (_: Exception) {
                                segReadErr = true
                                -2
                            }
                            if (r == -1) { segFinished = true; break } // 正常 EOF = 分片读完
                            if (r <= 0) break // 读异常/0：不能当作完整分片
                            total += r
                            if (firstSegMs < 0) firstSegMs = SystemClock.elapsedRealtime() - t0
                        }
                        if (segReadErr) {
                            return@withContext ProbeResult(false, sc, "分片读取中断", firstSegMs.coerceAtLeast(0L))
                        }
                        if (total <= 0 || firstSegMs < 0) {
                            return@withContext ProbeResult(false, sc, "分片无数据", SystemClock.elapsedRealtime() - t0)
                        }
                        val segHead = String(buf, 0, minOf(total, 64), Charsets.ISO_8859_1).trimStart()
                        if (segHead.startsWith("<")) {
                            return@withContext ProbeResult(false, sc, "分片返回网页", firstSegMs)
                        }
                        val dt = (SystemClock.elapsedRealtime() - segStart).coerceAtLeast(1L)
                        val kbps = ((total.toLong() * 8L * 1000L) / dt).toInt()
                        // 源码率：BANDWIDTH（主列表）→ 分片 Content-Length/完整字节 ÷ EXTINF 时长 → 分片帧头兜底
                        var br = bandwidthKbps
                        if (br <= 0 && extinfSec > 0.0) {
                            val bytes = when {
                                contentLen > 0L -> contentLen
                                segFinished -> total.toLong()
                                else -> 0L
                            }
                            if (bytes > 0L) br = (bytes * 8.0 / extinfSec / 1000.0).roundToInt()
                        }
                        if (br <= 0) br = detectBitrateKbps(buf, total)
                        return@withContext ProbeResult(true, sc, "", firstSegMs, kbps, br.coerceIn(0, 20_000))
                    } catch (e: Exception) {
                        return@withContext ProbeResult(false, 0, "分片超时", SystemClock.elapsedRealtime() - t0)
                    } finally {
                        runCatching { c3?.disconnect() }
                    }
                }

                // 非 HLS：继续读最多 24KB / 2s 统计吞吐
                val buf = ByteArray(24576)
                var total = minOf(n0, buf.size)
                System.arraycopy(firstBuf, 0, buf, 0, total)
                val start = SystemClock.elapsedRealtime()
                var bodyErr = false
                while (total < buf.size && SystemClock.elapsedRealtime() - start < 2000) {
                    val r = try {
                        ins.read(buf, total, buf.size - total)
                    } catch (_: Exception) {
                        bodyErr = true
                        -2
                    }
                    if (r <= 0) break
                    total += r
                }
                if (bodyErr && total < 4096) return@withContext ProbeResult(false, code, "读取中断", firstMs)
                val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
                val kbpsRaw = ((total.toLong() * 8L * 1000L) / elapsed).toInt()
                // 读到一半中断（但已有足够样本）：保留可用，吞吐按保守低值（≤64kbps）计，避免被误选为主源
                val kbps = if (bodyErr) minOf(kbpsRaw, 64) else kbpsRaw
                val html = head.trimStart().startsWith("<")
                val b0 = if (head.isNotEmpty()) head[0].code else -1
                val b1 = if (head.length > 1) head[1].code else -1
                val audioMagic = head.startsWith("ID3") ||
                    (b0 == 0xFF && b1 != -1 && (b1 and 0xE0) == 0xE0) ||
                    (b0 == 0x47 && head.length > 188 && head[188].code == 0x47) ||
                    head.startsWith("fLaC") || head.startsWith("OggS") ||
                    (head.length > 8 && head.regionMatches(4, "ftyp", 0, 4))
                val typeOk = ct.contains("audio") || ct.contains("mpeg") || ct.contains("aac") ||
                    ct.contains("ogg") || ct.contains("mp2t") || ct.contains("opus") || ct.contains("flac")
                val ok = !html && (audioMagic || (typeOk && head.isNotEmpty()))
                val note = when {
                    ok -> ""
                    html -> "返回网页"
                    else -> "无有效音频数据"
                }
                val br = if (ok) detectBitrateKbps(buf, total) else 0
                ProbeResult(ok, code, note, firstMs, kbps, br)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: SocketTimeoutException) {
                ProbeResult(false, 0, "超时", SystemClock.elapsedRealtime() - t0)
            } catch (e: IOException) {
                val timeout = e.message?.contains("timed out", ignoreCase = true) == true
                ProbeResult(false, 0, if (timeout) "超时" else "无法连接", SystemClock.elapsedRealtime() - t0)
            } catch (e: Exception) {
                ProbeResult(false, 0, e.javaClass.simpleName, SystemClock.elapsedRealtime() - t0)
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
    }
}

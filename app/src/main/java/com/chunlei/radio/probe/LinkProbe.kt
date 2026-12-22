package com.chunlei.radio.probe

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * 单条直播流可用性 + 起播延迟 + 真实吞吐 检测（原生 HttpURLConnection）。
 *  - HTTP 非 2xx → 失效
 *  - HLS（#EXTM3U / mpegurl）：解析主列表→变体→媒体列表，校验 #EXTINF/#EXT-X-TARGETDURATION，
 *    抓第一个分片并读最多 64KB / 1.8s 统计吞吐 kbps（分片 2xx 且非 HTML 才算可用）
 *  - 非 HLS：读最多 24KB / 2s 统计吞吐 kbps；音频魔数或 Content-Type 音频类才算可用，HTML/纯文本错误页拒绝
 *  - ms = 起播耗时；kbps = 实测吞吐（用于“带宽够优先”的选源策略，避免首字节快但被限速到实时的源）
 */
object LinkProbe {

    data class ProbeResult(val ok: Boolean, val code: Int = 0, val note: String = "", val ms: Long = 0, val kbps: Int = 0)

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
                    if (!pl.contains("#EXTINF") && !pl.contains("#EXT-X-STREAM-INF")) {
                        val more = fetchText(url, timeoutMs, 4096)
                        if (more.length > pl.length) pl = more
                    }
                    var base = url
                    var depth = 0
                    while (depth < 2) {
                        val variant = firstUri(pl, base, wantVariant = true) ?: break
                        val vtext = fetchText(variant, timeoutMs, 4096)
                        if (!vtext.contains("#EXTM3U", ignoreCase = true)) {
                            return@withContext ProbeResult(false, 0, "变体列表无效", SystemClock.elapsedRealtime() - t0)
                        }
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
                        val sIns = c3.inputStream
                        val buf = ByteArray(65536)
                        var total = 0
                        var firstSegMs = -1L
                        while (total < buf.size && SystemClock.elapsedRealtime() - segStart < 1800) {
                            val r = runCatching { sIns.read(buf, total, buf.size - total) }.getOrDefault(-1)
                            if (r <= 0) break
                            total += r
                            if (firstSegMs < 0) firstSegMs = SystemClock.elapsedRealtime() - t0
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
                        return@withContext ProbeResult(true, sc, "", firstSegMs, kbps)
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
                while (total < buf.size && SystemClock.elapsedRealtime() - start < 2000) {
                    val r = runCatching { ins.read(buf, total, buf.size - total) }.getOrDefault(-1)
                    if (r <= 0) break
                    total += r
                }
                val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
                val kbps = ((total.toLong() * 8L * 1000L) / elapsed).toInt()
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
                ProbeResult(ok, code, note, firstMs, kbps)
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

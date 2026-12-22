package com.chunlei.radio.probe

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * 单条直播流可用性 + 起播速度检测（原生 HttpURLConnection）。
 * 判定规则：
 *  - HTTP 非 2xx → 失效
 *  - 返回 #EXTM3U → 进一步校验：解析变体/媒体列表并抓取第一个分片（≤256 字节），分片 2xx 且非 HTML 才算可用
 *    （避免“m3u8 秒回 200 但分片 404/无数据”的假可用源被当成最快）
 *  - 非播放列表：Content-Type 为 mpegurl/audio/octet-stream/mpeg/aac/ogg 或能读到音频字节 → 可用
 *  - 返回 HTML 错误页 → 失效
 * 耗时 ms 为整条链路（含分片首包）的总时间，用于多源测速排序。
 */
object LinkProbe {

    data class ProbeResult(val ok: Boolean, val code: Int = 0, val note: String = "", val ms: Long = 0)

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    private fun open(url: String, timeoutMs: Int): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            useCaches = false
            requestMethod = "GET"
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "*/*")
            setRequestProperty("Connection", "close")
        }

    private fun readText(ins: java.io.InputStream, max: Int): String {
        val buf = ByteArray(max)
        var total = 0
        var rounds = 0
        // 最多读几轮（防止流式音频无限阻塞）
        while (total < max && rounds < 16) {
            rounds++
            val n = runCatching { ins.read(buf, total, max - total) }.getOrDefault(-1)
            if (n <= 0) break
            total += n
            val s = String(buf, 0, total, Charsets.ISO_8859_1)
            if (s.contains("#EXTM3U")) {
                if (total >= max / 2) break
                val ls = s.replace("\r", "").split('\n')
                // 媒体列表：#EXTINF 后必须已经有一条完整的 URI 行（行尾有换行，即不是被截断的最后一段）
                val idxInf = ls.indexOfFirst { it.trim().startsWith("#EXTINF") }
                if (idxInf >= 0) {
                    for (k in idxInf + 1 until ls.size) {
                        val t = ls[k].trim()
                        if (t.isEmpty() || t.startsWith("#")) continue
                        if (k < ls.lastIndex) break
                        break
                    }
                    val completeUri = (idxInf + 1 until ls.lastIndex).any { k ->
                        val t = ls[k].trim(); t.isNotEmpty() && !t.startsWith("#") && ls[k + 1].isNotEmpty()
                    }
                    if (completeUri) break
                }
                // 主列表：STREAM-INF 后的非注释 URI 行已完整（后面还有换行）
                val idxSt = ls.indexOfFirst { it.trim().startsWith("#EXT-X-STREAM-INF") }
                if (idxSt >= 0 && (idxSt + 1 until ls.lastIndex).any { k ->
                        val t = ls[k].trim(); k > idxSt && t.isNotEmpty() && !t.startsWith("#")
                    }) break
            }
        }
        return String(buf, 0, total, Charsets.ISO_8859_1)
    }

    private fun resolve(base: String, rel: String): String {
        if (rel.startsWith("http://") || rel.startsWith("https://")) return rel
        if (rel.startsWith("//")) {
            // 协议相对：//cdn.example/x.m3u8 → 继承 base 的协议
            return runCatching { java.net.URL(base).protocol + ":" + rel }.getOrDefault("https:" + rel)
        }
        if (rel.startsWith("/")) {
            // 根相对路径：/live/x.m3u8 → 协议+主机 + 路径
            return runCatching {
                val u = java.net.URL(base)
                u.protocol + "://" + u.authority + rel
            }.getOrDefault(rel)
        }
        val i = base.lastIndexOf('/')
        val prefix = if (i >= 0) base.substring(0, i + 1) else ""
        return prefix + rel
    }

    private fun firstUri(playlist: String, base: String, wantVariant: Boolean): String? {
        val lines = playlist.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (wantVariant) {
            val i = lines.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF") }
            if (i >= 0) {
                val next = lines.drop(i + 1).firstOrNull { !it.startsWith("#") } ?: return null
                return resolve(base, next)
            }
            return null
        }
        val uri = lines.firstOrNull { !it.startsWith("#") } ?: return null
        return resolve(base, uri)
    }

    suspend fun check(url: String, timeoutMs: Int = 8000): ProbeResult {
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
                val head = runCatching { conn.inputStream.use { readText(it, 4096) } }.getOrDefault("")
                val playlist = head.contains("#EXTM3U", ignoreCase = true) || ct.contains("mpegurl")
                if (playlist) {
                    runCatching { conn.disconnect() }
                    var pl = head
                    var base = url
                    var variantOk = false
                    // 主播放列表 → 取第一个变体播放列表（最多两层）
                    var depth = 0
                    while (depth < 2) {
                        val variant = firstUri(pl, base, wantVariant = true)
                        if (variant == null) break
                        variantOk = true
                        var c2: HttpURLConnection? = null
                        val vtext = try {
                            c2 = open(variant, timeoutMs)
                            if (c2.responseCode !in 200..299) return@withContext ProbeResult(false, c2.responseCode, "变体列表不可用", SystemClock.elapsedRealtime() - t0)
                            c2.inputStream.use { readText(it, 4096) }
                        } catch (e: Exception) {
                            return@withContext ProbeResult(false, 0, "变体列表超时", SystemClock.elapsedRealtime() - t0)
                        } finally {
                            runCatching { c2?.disconnect() }
                        }
                        if (!vtext.contains("#EXTM3U", ignoreCase = true)) {
                            return@withContext ProbeResult(false, 0, "变体列表无效", SystemClock.elapsedRealtime() - t0)
                        }
                        pl = vtext
                        base = variant
                        depth++
                    }
                    // 媒体列表必需标签（ExoPlayer 解析强制要求）
                    if (!pl.contains("#EXTINF")) {
                        return@withContext ProbeResult(false, 0, "播放列表无分片", SystemClock.elapsedRealtime() - t0)
                    }
                    if (!pl.contains("#EXT-X-TARGETDURATION")) {
                        return@withContext ProbeResult(false, 0, "缺少TARGETDURATION", SystemClock.elapsedRealtime() - t0)
                    }
                    // 抓取第一个媒体分片，验证真的能拿到数据
                    val seg = firstUri(pl, base, wantVariant = false)
                        ?: return@withContext ProbeResult(false, 0, "播放列表无分片", SystemClock.elapsedRealtime() - t0)
                    var c3: HttpURLConnection? = null
                    try {
                        c3 = open(seg, timeoutMs)
                        val sc = c3.responseCode
                        if (sc < 200 || sc > 299) {
                            return@withContext ProbeResult(false, sc, "分片不可用", SystemClock.elapsedRealtime() - t0)
                        }
                        val buf = ByteArray(256)
                        val n = runCatching { c3.inputStream.use { it.read(buf) } }.getOrDefault(-1)
                        val segHead = if (n > 0) String(buf, 0, n, Charsets.UTF_8).trim() else ""
                        if (n <= 0) return@withContext ProbeResult(false, sc, "分片无数据", SystemClock.elapsedRealtime() - t0)
                        if (segHead.startsWith("<")) return@withContext ProbeResult(false, sc, "分片返回网页", SystemClock.elapsedRealtime() - t0)
                        return@withContext ProbeResult(true, sc, "", SystemClock.elapsedRealtime() - t0)
                    } catch (e: Exception) {
                        return@withContext ProbeResult(false, 0, "分片超时", SystemClock.elapsedRealtime() - t0)
                    } finally {
                        runCatching { c3?.disconnect() }
                    }
                }

                val html = head.trimStart().startsWith("<")
                val b0 = if (head.isNotEmpty()) head[0].code else -1
                // 音频/容器特征魔数（ISO-8859-1 读取保留原始字节）
                val b1 = if (head.length > 1) head[1].code else -1
                val audioMagic = head.startsWith("ID3") ||
                    (b0 == 0xFF && b1 != -1 && (b1 and 0xE0) == 0xE0) || // MP3/AAC 同步字
                    (b0 == 0x47 && head.length > 188 && head[188].code == 0x47) || // MPEG-TS：需两个包同步字节（避免 G 开头文本误判）
                    head.startsWith("fLaC") || head.startsWith("OggS") ||
                    (head.length > 8 && head.regionMatches(4, "ftyp", 0, 4))
                val typeOk = ct.contains("mpegurl") || ct.contains("audio") || ct.contains("mpeg") ||
                    ct.contains("aac") || ct.contains("ogg") || ct.contains("mp2t") || ct.contains("opus") || ct.contains("flac")
                // 非 HLS：要么符合音频魔数，要么 Content-Type 明确为音频类且有数据；纯文本/JSON 错误页不再当可用
                val ok = !html && (audioMagic || (typeOk && head.isNotEmpty()))
                val note = when {
                    ok -> ""
                    html -> "返回网页"
                    else -> "无有效音频数据"
                }
                ProbeResult(ok, code, note, SystemClock.elapsedRealtime() - t0)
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

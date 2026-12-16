package com.chunlei.radio.probe

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * 单条直播流可用性检测（原生 HttpURLConnection）。
 * 判定规则：
 *  - HTTP 非 2xx → 失效
 *  - 返回 #EXTM3U → 可用（HLS 播放列表）
 *  - Content-Type 为 mpegurl / audio 系列 / octet-stream / mpeg → 可用
 *  - 返回 HTML 错误页 → 失效
 *  - 其余能读到数据按可用处理
 */
object LinkProbe {

    data class ProbeResult(val ok: Boolean, val code: Int = 0, val note: String = "", val ms: Long = 0)

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    suspend fun check(url: String, timeoutMs: Int = 8000): ProbeResult {
        return withContext(Dispatchers.IO) {
            val t0 = SystemClock.elapsedRealtime()
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    instanceFollowRedirects = true
                    useCaches = false
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", UA)
                    setRequestProperty("Accept", "*/*")
                    setRequestProperty("Connection", "close")
                }
                val code = conn.responseCode
                val ct = (conn.contentType ?: "").lowercase()
                val ms = SystemClock.elapsedRealtime() - t0
                if (code < 200 || code > 299) {
                    return@withContext ProbeResult(false, code, "HTTP $code", ms)
                }

                val buf = ByteArray(256)
                val n = runCatching { conn.inputStream.read(buf) }.getOrDefault(-1)
                val head = if (n > 0) String(buf, 0, n, Charsets.UTF_8).trim() else ""

                val playlist = head.contains("#EXTM3U", ignoreCase = true)
                val html = head.startsWith("<") && !playlist
                val typeOk = ct.contains("mpegurl") || ct.contains("audio") || ct.contains("octet-stream") ||
                    ct.contains("mpeg") || ct.contains("aac") || ct.contains("ogg")
                val ok = playlist || (!html && (typeOk || n > 0))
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

package com.chunlei.radio.data

import androidx.media3.common.MimeTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * 自定义/无扩展名直播流的格式识别：
 *  - 常见后缀直接映射 MIME（mp3 / aac / m3u8 / m3u / flac / ogg / opus）
 *  - 无扩展名时发一次 Range GET 探测：响应头 Content-Type + 前 1KB 内容嗅探（#EXTM3U / ID3 / ADTS / fLaC / OggS）
 *  - 结果进程内缓存；同时提供从地址猜码率（/64k.mp3、192k.aac、/320k、128kbps）
 */
object StreamProbe {
    private val cache = ConcurrentHashMap<String, String>()

    fun mimeFromUrl(url: String): String? {
        val path = url.substringBefore('#').substringBefore('?').lowercase()
        return when {
            path.endsWith(".m3u8") -> MimeTypes.APPLICATION_M3U8
            path.endsWith(".m3u") -> MimeTypes.APPLICATION_M3U8
            path.endsWith(".mp3") -> MimeTypes.AUDIO_MPEG
            path.endsWith(".aac") -> MimeTypes.AUDIO_AAC
            path.endsWith(".flac") -> MimeTypes.AUDIO_FLAC
            path.endsWith(".ogg") || path.endsWith(".oga") -> MimeTypes.AUDIO_OGG
            path.endsWith(".opus") -> MimeTypes.AUDIO_OPUS
            else -> null
        }
    }

    /** 解析地址对应的流 MIME：标准后缀零延迟；无扩展名做一次探测（带缓存） */
    suspend fun resolveMime(url: String): String? {
        mimeFromUrl(url)?.let { return it }
        cache[url]?.let { return it }
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val m = withContext(Dispatchers.IO) { runCatching { probe(url) }.getOrNull() }
        if (!m.isNullOrBlank()) cache[url] = m
        return m
    }

    private fun probe(url: String): String? {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 4000
                instanceFollowRedirects = true
                setRequestProperty("Range", "bytes=0-2047")
                setRequestProperty("Icy-MetaData", "0")
                setRequestProperty("User-Agent", "ChunleiRadio/1.0 (Android)")
            }
            if (conn.responseCode >= 400) return null
            val ct = conn.contentType?.lowercase().orEmpty()
            val buf = ByteArray(1024)
            var n = 0
            runCatching { conn.inputStream.use { ins -> n = ins.read(buf) } }
            if (n < 0) n = 0
            val body = String(buf, 0, n, Charsets.ISO_8859_1)
            val b = buf
            return when {
                body.contains("#EXTM3U") -> MimeTypes.APPLICATION_M3U8
                ct.contains("mpegurl") || ct.contains("vnd.apple.mpegurl") -> MimeTypes.APPLICATION_M3U8
                ct.contains("audio/mpeg") || ct.contains("audio/mp3") -> MimeTypes.AUDIO_MPEG
                ct.contains("audio/aac") || ct.contains("audio/aacp") || ct.contains("audio/x-aac") -> MimeTypes.AUDIO_AAC
                ct.contains("audio/mp4") || ct.contains("audio/m4a") -> MimeTypes.AUDIO_AAC
                ct.contains("audio/flac") || ct.contains("audio/x-flac") -> MimeTypes.AUDIO_FLAC
                ct.contains("audio/ogg") -> MimeTypes.AUDIO_OGG
                ct.contains("audio/opus") -> MimeTypes.AUDIO_OPUS
                n >= 4 && body.startsWith("ID3") -> MimeTypes.AUDIO_MPEG
                n >= 4 && b[0] == 'f'.code.toByte() && b[1] == 'L'.code.toByte() && b[2] == 'a'.code.toByte() && b[3] == 'C'.code.toByte() -> MimeTypes.AUDIO_FLAC
                n >= 4 && b[0] == 'O'.code.toByte() && b[1] == 'g'.code.toByte() && b[2] == 'g'.code.toByte() && b[3] == 'S'.code.toByte() -> MimeTypes.AUDIO_OGG
                n >= 2 && (b[0].toInt() and 0xFF) == 0xFF && (b[1].toInt() and 0xE0) == 0xE0 -> {
                    val b1 = b[1].toInt() and 0xFF
                    // ADTS AAC 头（layer 位为 0）→ AAC；其余按 MPEG 音频
                    if ((b1 and 0xF6) == 0xF0) MimeTypes.AUDIO_AAC else MimeTypes.AUDIO_MPEG
                }
                else -> null
            }
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /** 从地址猜码率（/64k.mp3、192k.aac、/320k、128kbps…），失败返回 0（bps） */
    fun guessBitrateFromUrl(url: String): Int {
        val m = Regex("(?i)(\\d{2,3})\\s*k(?:bps|b)?(?![a-z])").find(url) ?: return 0
        val v = m.groupValues[1].toIntOrNull() ?: return 0
        return if (v in 16..1024) v * 1000 else 0
    }

    fun codecLabel(mime: String?, url: String): String {
        val m = mime?.lowercase().orEmpty()
        return when {
            m.contains("mpeg") && !m.contains("mp4") -> "MP3"
            m.contains("aac") || m.contains("mp4a") || m.contains("audio/mp4") -> "AAC"
            m.contains("flac") -> "FLAC"
            m.contains("opus") -> "OPUS"
            m.contains("ogg") -> "OGG"
            m.contains("mpegurl") || url.contains(".m3u8", true) -> "HLS"
            url.contains(".aac", true) && !url.contains(".m3u", true) -> "AAC"
            url.contains(".mp3", true) -> "MP3"
            else -> ""
        }
    }
}

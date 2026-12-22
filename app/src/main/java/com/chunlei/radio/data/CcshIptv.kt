package com.chunlei.radio.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * CCSH/IPTV（GitHub 每日自动更新）的电台音频源渠道：
 *  - 拉取 live.m3u（约 1.5MB，gh-proxy → ghproxy.net 镜像），磁盘缓存（cacheDir/ccsh/live.m3u，12 小时有效）
 *  - 只保留音频类 CDN 地址（喜马拉雅 xmcdn / 央广卫星 satellitepull / 蜻蜓 qtfm·qingting / ngcdn / cnlive / sk.cri / lhttp / ls-hw 等），
 *    过滤掉移动 PLTV / rtp / .ts 等电视流，避免把电视频道误当电台
 *  - 台名做归一化变体匹配（如「福建新闻综合广播」→「福建新闻」→ 命中 CCSH 的“福建新闻”条目 18 条里的音频源）
 */
object CcshIptv {
    private const val TTL = 12L * 3600 * 1000

    private val MIRRORS = listOf(
        "https://gh-proxy.com/https://raw.githubusercontent.com/CCSH/IPTV/main/live.m3u",
        "https://ghproxy.net/https://raw.githubusercontent.com/CCSH/IPTV/main/live.m3u",
    )

    /** 视为音频源的域名/特征 */
    private val AUDIO_HOSTS = listOf(
        "satellitepull.cnr.cn", "xmcdn.com", "qtfm.cn", "qingting.fm",
        "ngcdn", "cnlive.cnr.cn", "sk.cri.cn", "lhttp", "ls-hw",
        "iill.top", "myalicdn.com",
    )

    @Volatile
    private var cache: Map<String, List<String>> = emptyMap()

    @Volatile
    private var at = 0L

    @Volatile
    private var dir: File? = null

    private val loadMutex = Mutex()

    fun init(ctx: Context) {
        if (dir == null) {
            runCatching {
                dir = File(ctx.applicationContext.cacheDir, "ccsh").apply { mkdirs() }
            }
        }
    }

    private fun file(): File? = dir?.let { File(it, "live.m3u") }

    private fun isAudio(url: String): Boolean {
        val u = url.lowercase()
        if (u.contains("ottrrs") || u.contains("/pltv/") || u.endsWith(".ts") || u.contains("/rtp/") || u.contains("/video/")) return false
        if (u.contains(".m3u8") || u.contains(".mp3") || u.contains(".aac") || u.contains("audio")) return true
        return AUDIO_HOSTS.any { u.contains(it) }
    }

    private fun norm(s: String): String = s
        .replace("（HLS）", "").replace("(HLS)", "")
        .replace("高清", "").replace("标清", "").replace("超清", "")
        .replace(" ", "").trim()

    private fun variants(name: String): List<String> {
        val out = LinkedHashSet<String>()
        val a = norm(name)
        out.add(a)
        out.add(a.replace("新闻综合广播", "新闻广播"))
        out.add(a.replace("新闻综合广播", "新闻"))
        out.add(a.replace("新闻综合", "新闻"))
        out.add(a.replace("综合广播", "新闻广播"))
        out.add(a.replace("综合广播", ""))
        out.add(a.replace("综合", ""))
        out.add(a.replace("广播", ""))
        return out.filter { it.isNotEmpty() }
    }

    suspend fun urlsFor(name: String): List<String> {
        val table = load()
        if (table.isEmpty()) return emptyList()
        val vs = variants(name)
        val keys = table.keys
        val hit = keys.firstOrNull { k -> vs.any { v -> norm(k) == v } }
            ?: keys.filter { k ->
                val kn = norm(k)
                vs.any { v -> kn.contains(v) || (v.contains(kn) && kn.length >= 3) }
            }.sortedByDescending { it.length }.take(1).firstOrNull()
        return hit?.let { table[it] }.orEmpty().distinct()
    }

    suspend fun load(): Map<String, List<String>> = withContext(Dispatchers.IO) {
      loadMutex.withLock {
        val now = System.currentTimeMillis()
        val c = cache
        if (c.isNotEmpty() && now - at < TTL) return@withContext c
        val f = file()
        if (c.isEmpty() && f != null && f.exists() && now - f.lastModified() < TTL) {
            val parsed = runCatching { parse(f.readText()) }.getOrNull()
            if (!parsed.isNullOrEmpty()) {
                cache = parsed
                at = now
                return@withContext parsed
            }
        }
        var text = ""
        for (u in MIRRORS) {
            val t = runCatching { fetch(u) }.getOrNull()
            if (!t.isNullOrBlank() && t.contains("#EXTM3U") && t.contains("#EXTINF")) {
                text = t
                break
            }
        }
        if (text.isBlank()) text = runCatching { f?.readText() }.getOrNull() ?: ""
        if (text.isBlank()) return@withContext cache
        val parsed = runCatching { parse(text) }.getOrDefault(emptyMap())
        if (parsed.isNotEmpty()) {
            cache = parsed
            at = now
            runCatching {
                if (f != null) {
                    val tmp = File(f.path + "." + System.nanoTime() + ".tmp")
                    tmp.writeText(text)
                    if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
                }
            }
        }
        cache
      }
    }

    /** 取 #EXTINF 属性之后（引号外的第一个逗号）后的台名 */
    private fun extinfName(l: String): String {
        var q = false
        for (i in l.indices) {
            val c = l[i]
            if (c == '"') q = !q
            if (c == ',' && !q) return l.substring(i + 1).trim()
        }
        return l.substringAfterLast(',', "").trim()
    }

    private fun parse(text: String): Map<String, List<String>> {
        val map = LinkedHashMap<String, MutableList<String>>()
        var name: String? = null
        for (raw in text.replace("\r", "").split('\n')) {
            val l = raw.trim()
            if (l.startsWith("#EXTINF")) {
                val afterComma = extinfName(l)
                val tvg = Regex("tvg-name=\"([^\"]+)\"").find(l)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                name = afterComma.ifEmpty { tvg }
            } else if (l.startsWith("http") && name != null) {
                if (isAudio(l)) map.getOrPut(name) { ArrayList() }.add(l)
                name = null
            }
        }
        return map
    }

    private fun fetch(url: String): String {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 20000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "ChunleiRadio/1.0 (Android)")
                setRequestProperty("Accept-Encoding", "identity")
            }
            if (conn.responseCode >= 400) return ""
            return conn.inputStream.use { ins ->
                val buf = ByteArray(2 * 1024 * 1024)
                var n = 0
                while (n < buf.size) {
                    val r = ins.read(buf, n, buf.size - n)
                    if (r <= 0) break
                    n += r
                }
                String(buf, 0, n, Charsets.UTF_8)
            }
        } finally {
            runCatching { conn?.disconnect() }
        }
    }
}

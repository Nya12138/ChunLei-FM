package com.chunlei.radio.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * GitHub 上每周自动重建的电台 M3U 列表：AlonDrilich/radio-playlists
 * （数据来自 Radio Browser 公共目录，68,000+ 可用电台，按国家/分类分文件；如 countries/cn.m3u ≈ 300 台）。
 * raw.githubusercontent 在国内不可直连，走 ghproxy 镜像；每个国家文件进程内缓存 6 小时。
 */
object RadioPlaylistsM3u {
    private const val TTL = 6 * 3600_000L

    private data class Entry(val at: Long, val list: List<Pair<String, String>>)

    private val cache = ConcurrentHashMap<String, Entry>()

    /** 国家代码（小写，如 cn / us）→ 该国家的 (台名, 地址) 列表（合并多个 GitHub 电台列表仓库） */
    suspend fun load(country: String): List<Pair<String, String>> {
        val cc = country.trim().lowercase().takeIf { it.length == 2 } ?: "cn"
        val now = System.currentTimeMillis()
        cache[cc]?.let { if (now - it.at < TTL && it.list.isNotEmpty()) return it.list }
        val list = withContext(Dispatchers.IO) {
            val merged = LinkedHashMap<String, Pair<String, String>>()
            for (u in urls(cc)) {
                val txt = runCatching { fetch(u) }.getOrNull()
                if (!txt.isNullOrBlank()) {
                    for (p in parse(txt)) merged[p.first + "|" + p.second] = p
                }
            }
            merged.values.toList()
        }
        if (list.isNotEmpty()) {
            cache[cc] = Entry(now, list)
            return list
        }
        return cache[cc]?.list ?: emptyList()
    }

    private fun urls(cc: String): List<String> {
        val out = ArrayList<String>()
        // popocoding/awesome-m3u（radio/cn.m3u ≈ 1800 台，另有 de/ru/sg/uk/us）
        if (cc in setOf("cn", "de", "ru", "sg", "uk", "us")) {
            val raw = "https://raw.githubusercontent.com/popocoding/awesome-m3u/main/radio/$cc.m3u"
            out.add("https://gh-proxy.com/$raw")
            out.add("https://ghproxy.net/$raw")
        }
        // AlonDrilich/radio-playlists（每周重建，185 个国家）
        val raw2 = "https://raw.githubusercontent.com/AlonDrilich/radio-playlists/main/countries/$cc.m3u"
        out.add("https://gh-proxy.com/$raw2")
        out.add("https://ghproxy.net/$raw2")
        return out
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

    private fun parse(text: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        var name: String? = null
        for (raw in text.replace("\r", "").split('\n')) {
            val l = raw.trim()
            if (l.startsWith("#EXTINF")) {
                name = extinfName(l).takeIf { it.isNotEmpty() }
            } else if (l.startsWith("http") && name != null) {
                out.add(name to l)
                name = null
            }
        }
        return out
    }

    private fun fetch(url: String): String {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 8000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "ChunleiRadio/1.0 (Android)")
            }
            if (conn.responseCode >= 400) return ""
            return conn.inputStream.use { ins ->
                val buf = ByteArray(524288)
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

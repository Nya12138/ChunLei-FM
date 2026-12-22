package com.chunlei.radio.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 云听（radio.cn）实时源渠道：
 *  - 台名→云听 ID 映射来自 fanmingming/live 的 worker/radio.m3u（699 个台，gh-proxy/ghproxy 镜像，24h 内存缓存）
 *  - 实时接口：POST https://ytapi.radio.cn/ytsrv/srv/interactive/program/list
 *      header: equipmentsource: WEB
 *      body:   startdate=&enddate=YYYY-MM-DD&broadCastId={id}
 *    返回 broadcastPlayUrlHighMp3 / playUrlHigh / broadcastPlayUrl / broadcastPlayUrlHigh / broadcastPlayUrlMp3（token 化 HLS/MP3，数小时有效）
 *    以及 broadcastLiveImg（台标）
 *  - 因为 URL 带时效 token：不长期缓存地址（10 分钟内复用），每次获取源都实时请求
 *  - 匹配台名做归一化变体（福建新闻综合广播 → 福建新闻广播 → id 470）
 */
object YunTingApi {
    private const val API = "https://ytapi.radio.cn/ytsrv/srv/interactive/program/list"
    private val RADIO_M3U_URLS = listOf(
        "https://gh-proxy.com/https://raw.githubusercontent.com/fanmingming/live/main/worker/radio.m3u",
        "https://ghproxy.net/https://raw.githubusercontent.com/fanmingming/live/main/worker/radio.m3u",
        "https://gh-proxy.com/https://raw.githubusercontent.com/saggadaddy/fanmingminglive/main/worker/radio.m3u",
    )
    private const val MAP_TTL = 24L * 3600 * 1000
    private const val URL_TTL = 10L * 60 * 1000

    @Volatile
    private var mapCache: Map<String, String> = emptyMap()

    @Volatile
    private var mapAt = 0L

    private val urlCache = ConcurrentHashMap<String, Pair<Long, List<String>>>()
    private val logoCache = ConcurrentHashMap<String, String>()
    private val missing = Collections.synchronizedSet(HashSet<String>())

    data class Entry(val name: String, val id: String, val group: String)

    @Volatile
    private var entriesCache: List<Entry> = emptyList()

    private fun now() = System.currentTimeMillis()

    /** 云听电台列表（名称 / ID / 分组，用于国内电台目录） */
    suspend fun entries(): List<Entry> {
        val c = entriesCache
        if (c.isNotEmpty() && now() - mapAt < MAP_TTL) return c
        table()
        return entriesCache.ifEmpty { c }
    }

    /** 是否为云听（radio.cn ytcast/ytlive）流地址 */
    fun isYtUrl(url: String): Boolean {
        val u = url.lowercase()
        return u.contains("radio.cn") && (u.contains("ytcast") || u.contains("ytlive"))
    }

    /** 按云听 ID 实时取流（供 yt- 开头的云听目录台直接用） */
    suspend fun urlsForId(id: String): List<String> = withContext(Dispatchers.IO) {
        val now = now()
        val cached = urlCache[id]
        if (cached != null && now - cached.first < URL_TTL && cached.second.isNotEmpty()) return@withContext cached.second
        val info = fetchInfo(id) ?: return@withContext emptyList()
        val urls = urlsFromInfo(info)
        if (urls.isNotEmpty()) urlCache[id] = now to urls
        urls
    }

    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    /** 加载 台名→云听ID 表（699 台） */
    suspend fun table(): Map<String, String> {
        val c = mapCache
        if (c.isNotEmpty() && now() - mapAt < MAP_TTL) return c
        val m = withContext(Dispatchers.IO) {
            for (u in RADIO_M3U_URLS) {
                val txt = runCatching { fetchText(u) }.getOrNull()
                if (!txt.isNullOrBlank() && txt.contains("#EXTM3U")) {
                    val es = parseEntries(txt)
                    if (es.isNotEmpty()) {
                        entriesCache = es
                        return@withContext es.associate { it.name to it.id }
                    }
                }
            }
            emptyMap<String, String>()
        }
        if (m.isNotEmpty()) {
            mapCache = m
            mapAt = now()
            return m
        }
        return mapCache
    }

    private fun fetchText(u: String): String {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(u).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 15000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "ChunleiRadio/1.0 (Android)")
                setRequestProperty("Accept-Encoding", "identity")
            }
            if (conn.responseCode >= 400) return ""
            return conn.inputStream.use { it.bufferedReader(Charsets.UTF_8).readText() }
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun parseEntries(text: String): List<Entry> {
        val out = ArrayList<Entry>()
        val lines = text.replace("\r", "").split('\n')
        var pendingName: String? = null
        var pendingId: String? = null
        var pendingGroup: String = ""
        val nameRe = Regex("tvg-name=\"([^\"]+)\"")
        val idRe = Regex("id=(\\d+)")
        val groupRe = Regex("group-title=\"([^\"]*)\"")
        for (raw in lines) {
            val l = raw.trim()
            if (l.startsWith("#EXTINF")) {
                pendingName = nameRe.find(l)?.groupValues?.getOrNull(1)?.trim()
                pendingGroup = groupRe.find(l)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                pendingId = idRe.find(l)?.groupValues?.getOrNull(1)
            } else if (l.startsWith("#")) {
                continue
            } else if (l.isNotEmpty()) {
                val id = idRe.find(l)?.groupValues?.getOrNull(1) ?: pendingId
                if (id != null && pendingName != null) out.add(Entry(pendingName, id, pendingGroup))
                pendingName = null
                pendingId = null
                pendingGroup = ""
            }
        }
        return out
    }

    private fun norm(s: String): String = s
        .replace("（HLS）", "").replace("(HLS)", "")
        .replace("高清", "").replace("标清", "").replace("超清", "")
        .replace(" ", "").trim()

    private fun variants(name: String): List<String> {
        val a = norm(name)
        val out = LinkedHashSet<String>()
        out.add(a)
        out.add(a.replace("新闻综合广播", "新闻广播"))
        out.add(a.replace("新闻综合广播", "新闻"))
        out.add(a.replace("综合广播", "广播"))
        out.add(a.replace("新闻综合", "新闻"))
        out.add(a.replace("综合广播", ""))
        out.add(a.replace("综合", ""))
        out.add(a.replace("广播", ""))
        return out.filter { it.isNotEmpty() }
    }

    private fun matchIds(name: String, table: Map<String, String>): List<String> {
        val vs = variants(name)
        val keys = table.keys
        val exact = keys.filter { k -> vs.any { v -> norm(k) == v } }
        if (exact.isNotEmpty()) return exact.mapNotNull { table[it] }.distinct().take(2)
        val contains = keys.filter { k ->
            val kn = norm(k)
            vs.any { v -> kn.contains(v) || (v.contains(kn) && kn.length >= 3) }
        }.sortedByDescending { it.length }.take(1)
        return contains.mapNotNull { table[it] }.distinct()
    }

    /** 实时请求云听接口（按 ID），返回 JSON（带缓存 10 分钟避免同一轮多次重复请求） */
    private fun fetchInfo(id: String): JSONObject? {
        val today = today()
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 8000
                doOutput = true
                requestMethod = "POST"
                setRequestProperty("equipmentsource", "WEB")
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }
            val body = "startdate=&enddate=$today&broadCastId=$id"
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.use { it.bufferedReader(Charsets.UTF_8).readText() }
            return JSONObject(text)
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun urlsFromInfo(o: JSONObject): List<String> {
        val out = LinkedHashSet<String>()
        for (k in listOf("broadcastPlayUrlHighMp3", "playUrlHigh", "broadcastPlayUrlHigh", "broadcastPlayUrl", "broadcastPlayUrlMp3")) {
            val v = o.optString(k, "").trim()
            if (v.startsWith("http://") || v.startsWith("https://")) out.add(v)
        }
        return out.toList()
    }

    /** 按台名实时获取云听直播地址（HLS/MP3 多路，带实时 token） */
    suspend fun urlsFor(name: String): List<String> = withContext(Dispatchers.IO) {
        val table = table()
        if (table.isEmpty()) return@withContext emptyList()
        val ids = matchIds(name, table)
        if (ids.isEmpty()) return@withContext emptyList()
        val out = LinkedHashSet<String>()
        val now = now()
        for (id in ids) {
            val cached = urlCache[id]
            if (cached != null && now - cached.first < URL_TTL && cached.second.isNotEmpty()) {
                out.addAll(cached.second)
                continue
            }
            val info = fetchInfo(id) ?: continue
            val urls = urlsFromInfo(info)
            if (urls.isNotEmpty()) {
                urlCache[id] = now to urls
                out.addAll(urls)
            }
            val logo = info.optString("broadcastLiveImg", "").trim()
            if (logo.startsWith("http")) logoCache[name] = logo
        }
        out.toList()
    }

    /** 云听台标兜底（自动台标解析用）：按台名查 broadcastLiveImg */
    suspend fun logoFor(name: String): String? = withContext(Dispatchers.IO) {
        logoCache[name]?.let { return@withContext it }
        if (name in missing) return@withContext null
        val table = table()
        if (table.isEmpty()) return@withContext null
        val ids = matchIds(name, table)
        if (ids.isEmpty()) {
            missing.add(name)
            return@withContext null
        }
        for (id in ids) {
            val info = fetchInfo(id) ?: continue
            val logo = info.optString("broadcastLiveImg", "").trim()
            if (logo.startsWith("http")) {
                logoCache[name] = logo
                return@withContext logo
            }
        }
        missing.add(name)
        null
    }
}

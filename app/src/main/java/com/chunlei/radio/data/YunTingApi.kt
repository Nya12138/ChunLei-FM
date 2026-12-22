package com.chunlei.radio.data

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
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

    data class EpgProgram(val name: String, val startMin: Int, val endMin: Int, val startText: String, val endText: String)

    data class EpgDay(val date: String, val programs: List<EpgProgram>)

    @Volatile
    private var entriesCache: List<Entry> = emptyList()

    private val tableMutex = Mutex()
    private val infoCache = ConcurrentHashMap<String, Pair<Long, JSONObject>>()
    private const val INFO_TTL = 5L * 60 * 1000
    private const val RADIO_M3U_TTL = 24L * 3600 * 1000

    @Volatile
    private var cacheDir: File? = null

    fun init(ctx: Context) {
        if (cacheDir == null) {
            runCatching { cacheDir = File(ctx.applicationContext.cacheDir, "yunting").apply { mkdirs() } }
        }
    }

    private fun m3uFile(): File? = cacheDir?.let { File(it, "radio.m3u") }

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
        val info = infoCached(id) ?: return@withContext emptyList()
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
            tableMutex.withLock {
                val c2 = mapCache
                if (c2.isNotEmpty() && now() - mapAt < MAP_TTL) return@withLock c2
                // 磁盘缓存（24h）
                val f = m3uFile()
                if (entriesCache.isEmpty() && f != null && f.exists() && now() - f.lastModified() < RADIO_M3U_TTL) {
                    val es = runCatching { parseEntries(f.readText()) }.getOrDefault(emptyList())
                    if (es.isNotEmpty()) {
                        entriesCache = es
                        val mm = es.associate { it.name to it.id }
                        mapCache = mm
                        mapAt = now()
                        return@withLock mm
                    }
                }
                var parsed: Map<String, String> = emptyMap()
                for (u in RADIO_M3U_URLS) {
                    val txt = runCatching { fetchText(u) }.getOrNull()
                    if (!txt.isNullOrBlank() && txt.contains("#EXTM3U")) {
                        val es = parseEntries(txt)
                        if (es.isNotEmpty()) {
                            entriesCache = es
                            missing.clear()
                            parsed = es.associate { it.name to it.id }
                            runCatching {
                                if (f != null) {
                                    val tmp = File(f.path + "." + System.nanoTime() + ".tmp")
                                    tmp.writeText(txt)
                                    if (!tmp.renameTo(f)) { f.writeText(txt); tmp.delete() }
                                }
                            }
                            break
                        }
                    }
                }
                if (parsed.isNotEmpty()) {
                    mapCache = parsed
                    mapAt = now()
                }
                parsed
            }
        }
        return if (m.isNotEmpty()) m else mapCache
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
            vs.any { v -> v.length >= 2 && kn.contains(v) && (v.length >= 4 || kn.startsWith(v)) || (v.contains(kn) && kn.length >= 4) }
        }.sortedByDescending { it.length }.take(1)
        return contains.mapNotNull { table[it] }.distinct()
    }

    /** 实时请求云听接口（按 ID），返回 JSON（带缓存 10 分钟避免同一轮多次重复请求） */
    private fun fetchInfo(id: String): JSONObject? = postApi(id, "", today())

    /** 云听 ytapi POST：startdate/enddate 都非空（yyyy-MM-dd）时返回按天节目单（con[].progamlist[]） */
    private fun postApi(id: String, startDate: String, endDate: String): JSONObject? {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 9000
                doOutput = true
                requestMethod = "POST"
                setRequestProperty("equipmentsource", "WEB")
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }
            val body = "startdate=$startDate&enddate=$endDate&broadCastId=$id"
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

    // ============================================================ 节目单（EPG）

    private val epgCache = ConcurrentHashMap<String, Pair<Long, List<EpgDay>>>()
    private val epgInflight = ConcurrentHashMap<String, CompletableDeferred<List<EpgDay>>>()
    private const val EPG_TTL = 5L * 60 * 1000
    private const val EPG_EMPTY_TTL = 2L * 60 * 1000

    /** HH:mm → 分钟；非法返回 -1；24:00 → 1440 */
    private fun parseTime(t: String): Int {
        val parts = t.trim().split(':')
        if (parts.size < 2) return -1
        val h = parts[0].toIntOrNull() ?: return -1
        val m = parts[1].toIntOrNull() ?: return -1
        if (h < 0 || m !in 0..59) return -1
        if (h == 24 && m == 0) return 1440
        if (h >= 24) return -1
        return h * 60 + m
    }

    private fun normalizeDate(d: String): String = if (d.length >= 10) d.take(10) else d

    /**
     * 取节目单（单日）：优先按 stationId="yt-{云听ID}" 直查，否则按台名匹配云听表。
     * force=true 跳过缓存（重试按钮）；并发按 key 去重（同台同日只发一次，不再全局互斥）；
     * 网络失败回退旧缓存；空结果短缓存（2 分钟）。
     */
    suspend fun epgFor(name: String, stationId: String?, date: String, force: Boolean = false): List<EpgDay> = withContext(Dispatchers.IO) {
        val want = normalizeDate(date)
        val ids: List<String> = if (stationId != null && stationId.startsWith("yt-")) {
            listOf(stationId.removePrefix("yt-"))
        } else {
            matchIds(name, table())
        }
        if (ids.isEmpty()) return@withContext emptyList()
        val key = ids[0] + "|" + want
        if (!force) {
            val cached = epgCache[key]
            if (cached != null) {
                val ttl = if (cached.second.isEmpty()) EPG_EMPTY_TTL else EPG_TTL
                if (now() - cached.first < ttl) return@withContext cached.second
            }
        }
        val def = CompletableDeferred<List<EpgDay>>()
        val prev = epgInflight.putIfAbsent(key, def)
        if (prev != null) return@withContext prev.await()
        try {
            val res = fetchEpg(key, ids[0], want)
            def.complete(res)
            return@withContext res
        } catch (e: kotlinx.coroutines.CancellationException) {
            def.complete(epgCache[key]?.second ?: emptyList())
            throw e
        } catch (_: Throwable) {
            val fb = epgCache[key]?.second ?: emptyList()
            def.complete(fb)
            return@withContext fb
        } finally {
            epgInflight.remove(key, def)
        }
    }

    private fun fetchEpg(key: String, id: String, want: String): List<EpgDay> {
        val cached = epgCache[key]
        val root = postApi(id, want, want)
        if (root == null) return cached?.second ?: emptyList()
        val con = root.optJSONArray("con")
        val days = ArrayList<EpgDay>()
        if (con != null) for (i in 0 until con.length()) {
            val d = con.optJSONObject(i) ?: continue
            val dt = normalizeDate(d.optString("datetime", "").ifBlank { want })
            val pl = d.optJSONArray("progamlist") ?: continue
            val progs = ArrayList<EpgProgram>()
            for (j in 0 until pl.length()) {
                val p = pl.optJSONObject(j) ?: continue
                val nm = p.optString("name", "").trim()
                if (nm.isEmpty()) continue
                val stText = p.optString("startTime", "").trim()
                val etText = p.optString("endTime", "").trim()
                val stMin = parseTime(stText)
                if (stMin < 0 || stMin >= 1440) continue
                var etMin = parseTime(etText)
                if (etMin < 0) etMin = (stMin + 30).coerceAtMost(1440)
                else if (etMin == 0 && stMin > 0) etMin = 1440
                else if (etMin <= stMin) etMin += 1440
                if (etMin <= stMin) etMin = (stMin + 30).coerceAtMost(1440)
                progs.add(EpgProgram(nm, stMin, etMin, stText, etText))
            }
            progs.sortBy { it.startMin }
            days.add(EpgDay(dt, progs))
        }
        if (epgCache.size > 200) epgCache.clear()
        epgCache[key] = now() to days
        return days
    }

    /** 带 5 分钟缓存的云听信息获取（urlsFor/urlsForId/logoFor 共用，避免重复 POST） */
    private fun infoCached(id: String, force: Boolean = false): JSONObject? {
        val now = now()
        val c = infoCache[id]
        if (!force && c != null && now - c.first < INFO_TTL && c.second.length() > 0) return c.second
        val o = fetchInfo(id) ?: return null
        if (o.length() > 0) {
            if (infoCache.size > 400) infoCache.clear()
            infoCache[id] = now to o
        }
        return o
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
            val info = infoCached(id) ?: continue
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
            val info = infoCached(id) ?: continue
            val logo = info.optString("broadcastLiveImg", "").trim()
            if (logo.startsWith("http")) {
                logoCache[name] = logo
                return@withContext logo
            }
        }
        missing.add(name)
        null
    }

    /**
     * 云听台标兜底：按云听 ID 直取 broadcastLiveImg。
     * 覆盖签名网关全量 1228 台（logoFor 按台名只查 m3u 699 表，网关独有台查不到）。
     */
    suspend fun logoForId(id: String, force: Boolean = false): String? = withContext(Dispatchers.IO) {
        val key = "id:" + id
        if (!force) logoCache[key]?.let { return@withContext it }
        val info = infoCached(id, force) ?: return@withContext null
        val logo = info.optString("broadcastLiveImg", "").trim()
        if (logo.startsWith("http")) {
            logoCache[key] = logo
            logo
        } else null
    }

    /** 用目录自带的台标直链预热缓存（网关目录已带 image，免去逐台详情请求） */
    fun warmLogo(id: String, url: String) {
        if (url.startsWith("http")) logoCache["id:" + id] = url
    }

    /** 预热直链失效时清除缓存，让 logoForId 强制重拉详情 broadcastLiveImg（服务端可能已换新图） */
    fun invalidateLogo(id: String) {
        logoCache.remove("id:" + id)
        infoCache.remove(id)
    }
}

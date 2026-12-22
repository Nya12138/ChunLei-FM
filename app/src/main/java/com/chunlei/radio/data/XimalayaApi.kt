package com.chunlei.radio.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * 喜马拉雅电台直播源（m.ximalaya.com + live.ximalaya.com，无需签名，iPhone UA + Referer）。
 * 实测 2026-12-22：全部分类目录翻页去重 516 台，首页/目录条目自带 playUrl；
 * 详情页 live-web/v1/radio?radioId= 取最新 token 化 HLS（aac24/aac64/ts24/ts64），不缓存地址。
 */
object XimalayaApi {
    private const val UA = "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.0 Mobile/15E148 Safari/604.1"
    private const val REFERER = "https://m.ximalaya.com/"
    private const val TTL = 24L * 3600 * 1000

    data class Entry(val id: String, val name: String, val category: String, val cover: String)

    @Volatile
    private var cache: List<Entry> = emptyList()
    @Volatile
    private var cacheAt = 0L
    private val mutex = Mutex()
    private var cacheDir: File? = null
    private val urlCache = ConcurrentHashMap<String, Pair<Long, List<String>>>()
    private const val URL_TTL = 10L * 60 * 1000

    fun init(ctx: Context) {
        if (cacheDir == null) {
            runCatching { cacheDir = File(ctx.applicationContext.cacheDir, "ximalaya").apply { mkdirs() } }
        }
    }

    private fun cacheFile(): File? = cacheDir?.let { File(it, "stations.json") }

    /** 全量直播电台目录（去重，24h 磁盘缓存；失败返回空） */
    suspend fun entries(): List<Entry> = withContext(Dispatchers.IO) {
        val c = cache
        if (c.isNotEmpty() && System.currentTimeMillis() - cacheAt < TTL) return@withContext c
        mutex.withLock {
            val c2 = cache
            if (c2.isNotEmpty() && System.currentTimeMillis() - cacheAt < TTL) return@withLock c2
            val f = cacheFile()
            if (f != null && f.exists() && System.currentTimeMillis() - f.lastModified() < TTL) {
                val cached = runCatching { parse(f.readText()) }.getOrDefault(emptyList())
                if (cached.isNotEmpty()) {
                    cache = cached
                    cacheAt = System.currentTimeMillis()
                    return@withLock cached
                }
            }
            val home = get("https://m.ximalaya.com/radio-first-page-app/homePage") ?: return@withLock emptyList()
            val mods = home.optJSONObject("data")?.optJSONArray("modules")
            val catIds = ArrayList<Pair<Int, String>>()
            if (mods != null) for (i in 0 until mods.length()) {
                val m = mods.optJSONObject(i) ?: continue
                if (m.optString("type") != "SEARCH") continue
                val cats = m.optJSONArray("categories") ?: continue
                for (j in 0 until cats.length()) {
                    val c = cats.optJSONObject(j) ?: continue
                    val name = c.optString("name").trim()
                    if (name.isEmpty()) continue
                    catIds.add(c.optInt("id") to name)
                }
            }
            if (catIds.isEmpty()) catIds.add(0 to "全部")

            val byId = LinkedHashMap<String, Entry>()
            for ((cid, cname) in catIds) {
                val rows = ArrayList<Entry>()
                val seenIds = HashSet<String>()
                var page = 1
                while (page <= 40) {
                    val url = "https://m.ximalaya.com/radio-first-page-app/search?" +
                        "categoryId=$cid&locationId=0&locationTypeId=0&pageNum=$page&pageSize=50"
                    val root = get(url) ?: break
                    val data = root.optJSONObject("data") ?: break
                    val radios = data.optJSONArray("radios") ?: break
                    if (radios.length() == 0) break
                    var addedThisPage = 0
                    for (i in 0 until radios.length()) {
                        val o = radios.optJSONObject(i) ?: continue
                        val id = o.optString("id").trim()
                        val name = o.optString("name").trim()
                        if (id.isEmpty() || name.isEmpty() || !seenIds.add(id)) continue
                        rows.add(Entry(id, name, cname, o.optString("coverSmall").trim()))
                        addedThisPage++
                    }
                    // 按去重数判断终止，避免跨页重复导致提前结束；整页无新增也终止
                    if (addedThisPage == 0 || seenIds.size >= data.optInt("total", Int.MAX_VALUE)) break
                    page++
                }
                for (e in rows) byId.putIfAbsent(e.id, e)
            }
            // 首页推荐里带 playUrl 的台也补进来（部分不在分类目录）
            for (i in 0 until (mods?.length() ?: 0)) {
                val m = mods?.optJSONObject(i) ?: continue
                val radios = m.optJSONArray("radios") ?: continue
                for (j in 0 until radios.length()) {
                    val o = radios.optJSONObject(j) ?: continue
                    val id = o.optString("id").trim()
                    val name = o.optString("name").trim()
                    if (id.isEmpty() || name.isEmpty()) continue
                    byId.putIfAbsent(id, Entry(id, name, o.optString("categoryName").ifBlank { "推荐" }, o.optString("coverSmall").trim()))
                }
            }
            val list = byId.values.toList()
            if (list.isNotEmpty()) {
                cache = list
                cacheAt = System.currentTimeMillis()
                runCatching {
                    if (f != null) {
                        val tmp = File(f.path + "." + System.nanoTime() + ".tmp")
                        tmp.writeText(serialize(list))
                        if (!tmp.renameTo(f)) { f.writeText(serialize(list)); tmp.delete() }
                    }
                }
            }
            list
        }
    }

    private val infoCache = ConcurrentHashMap<String, Pair<Long, JSONObject>>()
    private const val INFO_TTL = 10L * 60 * 1000

    /** 详情（10 分钟缓存，urlsForId / logoForId 共用一次请求；force 跳缓存用于节目跨段刷新） */
    private fun infoCached(id: String, force: Boolean = false): JSONObject? {
        val now = System.currentTimeMillis()
        val c = infoCache[id]
        if (!force && c != null && now - c.first < INFO_TTL) return c.second
        val root = get("https://live.ximalaya.com/live-web/v1/radio?radioId=" + URLEncoder.encode(id, "UTF-8")) ?: return null
        val data = root.optJSONObject("data") ?: return null
        infoCache[id] = now to data
        return data
    }

    /** 当前节目（喜马拉雅详情只有一条：programName + start/end 分钟） */
    data class NowProgram(val name: String, val startMin: Int, val endMin: Int, val startText: String, val endText: String)

    suspend fun nowProgram(id: String, force: Boolean = false): NowProgram? = withContext(Dispatchers.IO) {
        val data = infoCached(id, force) ?: return@withContext null
        val name = data.optString("programName", "").trim()
        if (name.isEmpty()) return@withContext null
        fun toMin(v: Any?): Int {
            val s = v?.toString()?.trim().orEmpty()
            if (s.contains(":")) {
                val p = s.split(":")
                val h = p.getOrNull(0)?.toIntOrNull() ?: return -1
                val m = p.getOrNull(1)?.toIntOrNull() ?: return -1
                if (h !in 0..24 || m !in 0..59) return -1
                return if (h == 24 && m == 0) 1440 else h * 60 + m
            }
            return s.toIntOrNull()?.takeIf { it in 0..1440 } ?: -1
        }
        val sm = toMin(data.opt("start"))
        var em = toMin(data.opt("end"))
        if (sm < 0 || em < 0) return@withContext null
        if (em == sm) return@withContext null
        if (em < sm) em += 1440 // 跨午夜节目（如 23:00–01:00）
        fun fmt(m: Int) = "%02d:%02d".format((m % 1440) / 60, m % 60)
        NowProgram(name, sm, em, fmt(sm), fmt(em))
    }

    /** 喜马拉雅台标兜底：详情封面 coverLarge / coverSmall */
    suspend fun logoForId(id: String): String? = withContext(Dispatchers.IO) {
        val data = infoCached(id) ?: return@withContext null
        val logo = data.optString("coverLarge", "").ifBlank { data.optString("coverSmall", "") }.trim()
        // 保留原协议：manifest 已放行明文，强制 https 会让仅 http 的图床加载失败
        if (logo.startsWith("http")) logo else null
    }

    /** 按电台 ID 实时取最新 HLS（aac24/aac64/ts24/ts64），10 分钟缓存 */
    suspend fun urlsForId(id: String): List<String> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cached = urlCache[id]
        if (cached != null && now - cached.first < URL_TTL && cached.second.isNotEmpty()) return@withContext cached.second
        val data = infoCached(id) ?: return@withContext emptyList()
        val urls = data.optJSONObject("playUrl")
        val out = LinkedHashSet<String>()
        if (urls != null) for (k in listOf("aac64", "aac24", "ts64", "ts24")) {
            val v = urls.optString(k, "").trim()
            if (v.startsWith("http://") || v.startsWith("https://")) out.add(v)
        }
        val list = out.toList()
        if (list.isNotEmpty()) urlCache[id] = now to list
        list
    }

    private fun get(url: String): JSONObject? {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 15000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Referer", REFERER)
            }
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.use { it.bufferedReader(Charsets.UTF_8).readText() }
            return runCatching { JSONObject(text) }.getOrNull()
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun serialize(list: List<Entry>): String = buildString {
        for (e in list) append(e.id).append('\u0001').append(e.name).append('\u0001').append(e.category)
            .append('\u0001').append(e.cover).append('\n')
    }

    private fun parse(text: String): List<Entry> = text.lineSequence().mapNotNull { line ->
        val p = line.split('\u0001')
        if (p.size >= 2 && p[0].isNotBlank()) Entry(p[0], p[1], p.getOrNull(2).orEmpty(), p.getOrNull(3).orEmpty()) else null
    }.toList()
}

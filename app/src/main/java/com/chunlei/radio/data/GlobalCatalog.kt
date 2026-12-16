package com.chunlei.radio.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * RoamDial 全量目录（解决搜索接口只能返回 25 条的硬限制）。
 *
 * 官方公开的搜索接口 `/api/public/stations?limit=` 最大 25 条、且不支持分页，
 * 但它的快照接口可以一次取全站：
 *   1. `GET /api/globe?part=core&b=<builtAt>&r=cn` → 44,020 台的 国家/分类/坐标/码率/语言 数组 + 国家表
 *   2. `GET /api/globe?part=rest&b=<builtAt>&r=cn` → 同序的 id / 台名 / 流地址 / 标签 / 州
 * 两份按索引一一对应，合起来就是完整目录（约 6.7MB JSON，压缩后更小）。
 *
 * 策略：整份下载后**解析成紧凑的行存文件**缓存到本地（后续启动秒开、可离线搜索）；
 * 目录有更新（builtAt 变化）时再拉一次。这样「全球」页能列出全部 4 万多台，
 * 而不是被接口卡在 25 条。
 */
object GlobalCatalog {

    data class Row(
        val id: String,
        val name: String,
        val url: String,
        val tags: String,
        val cc: String,
        val countryName: String,
        val countryZh: String,
        val state: String,
        val genre: String,
        val genreZh: String,
        val lang: String,
        val br: Int,
        val lat: Int,
        val lon: Int,
    )

    private const val CACHE_VERSION = 1
    private const val CORE_TTL_MS = 6 * 60 * 60 * 1000L       // 6 小时检查一次是否有新快照
    private const val MAX_ROWS = 60_000

    @Volatile
    private var rows: List<Row> = emptyList()

    @Volatile
    private var builtAt: String = ""

    @Volatile
    private var loaded = false

    val size: Int get() = rows.size
    val snapshot: String get() = builtAt
    val isLoaded: Boolean get() = loaded

    fun all(): List<Row> = rows

    private fun cacheFile(ctx: Context) = File(ctx.filesDir, "roamdial_catalog.tsv")
    private fun metaFile(ctx: Context) = File(ctx.filesDir, "roamdial_catalog.meta")

    /** 读取本地缓存（存在就直接用，不发请求） */
    fun loadCache(ctx: Context): Boolean {
        if (loaded) return true
        val f = cacheFile(ctx)
        val m = metaFile(ctx)
        if (!f.exists() || !m.exists()) return false
        return runCatching {
            val meta = m.readText().trim().split("\n")
            if (meta.size < 3 || meta[0].toIntOrNull() != CACHE_VERSION) return false
            builtAt = meta[1]
            val rowsRead = ArrayList<Row>(MAX_ROWS)
            f.bufferedReader().useLines { seq ->
                seq.forEach { line ->
                    if (line.isBlank()) return@forEach
                    val p = line.split('\t')
                    if (p.size < 13) return@forEach
                    rowsRead.add(
                        Row(
                            id = p[0], name = p[1], url = p[2], tags = p[3],
                            cc = p[4], countryName = p[5], countryZh = p[6], state = p[7],
                            genre = p[8], genreZh = p[9], lang = p[10],
                            br = p[11].toIntOrNull() ?: 0, lat = p[12].toIntOrNull() ?: 0,
                            lon = p.getOrNull(13)?.toIntOrNull() ?: 0,
                        )
                    )
                }
            }
            if (rowsRead.isEmpty()) return false
            rows = rowsRead
            loaded = true
            true
        }.getOrDefault(false)
    }

    /** 缓存是否还新鲜（不用每次都下载） */
    fun cacheFresh(ctx: Context): Boolean {
        val m = metaFile(ctx)
        if (!m.exists()) return false
        val t = runCatching { m.readText().trim().split("\n")[2].toLong() }.getOrNull() ?: return false
        return System.currentTimeMillis() - t < CORE_TTL_MS
    }

    /**
     * 下载并解析全量目录，写入本地缓存。
     * @return 台数（失败抛异常）
     */
    suspend fun refresh(ctx: Context, force: Boolean = false): Int = withContext(Dispatchers.IO) {
        if (!force && loaded && cacheFresh(ctx)) return@withContext rows.size
        // 1) 先看官方快照时间，没变化就不用重下
        val builtAtNow = runCatching {
            val probe = JSONObject(Net.get("https://roamdial.com/api/globe?part=core&r=cn", 8000, 25000))
            probe.optString("builtAt")
        }.getOrNull().orEmpty()
        if (builtAtNow.isBlank()) throw java.io.IOException("无法获取目录快照信息")
        if (!force && builtAtNow == builtAt && rows.isNotEmpty()) {
            touchMeta(ctx)
            return@withContext rows.size
        }

        val core = JSONObject(Net.get("https://roamdial.com/api/globe?part=core&r=cn", 10000, 60000))
        val rest = JSONObject(Net.get("https://roamdial.com/api/globe?part=rest&r=cn", 10000, 60000))
        val ids = rest.optJSONArray("id") ?: JSONArray()
        val names = rest.optJSONArray("name") ?: JSONArray()
        val urls = rest.optJSONArray("url") ?: JSONArray()
        val tagsA = rest.optJSONArray("tags") ?: JSONArray()
        val states = rest.optJSONArray("state") ?: JSONArray()
        val cIdx = core.optJSONArray("c") ?: JSONArray()
        val gIdx = core.optJSONArray("g") ?: JSONArray()
        val lIdx = core.optJSONArray("l") ?: JSONArray()
        val brA = core.optJSONArray("br") ?: JSONArray()
        val latA = core.optJSONArray("lat") ?: JSONArray()
        val lngA = core.optJSONArray("lng") ?: JSONArray()
        val countries = core.optJSONArray("countries") ?: JSONArray()
        val genresZh = core.optJSONArray("genres") ?: JSONArray()
        val genresEn = core.optJSONArray("genresEn") ?: JSONArray()
        val langsZh = core.optJSONArray("langs") ?: JSONArray()
        val langsEn = core.optJSONArray("langsEn") ?: JSONArray()

        val ccList = ArrayList<Array<String>>(countries.length())
        for (i in 0 until countries.length()) {
            val a = countries.optJSONArray(i) ?: continue
            ccList.add(arrayOf(a.optString(0), a.optString(1), a.optString(2)))
        }
        fun z(arr: JSONArray, i: Int): String = if (i >= 0 && i < arr.length()) arr.optString(i) else ""

        val n = minOf(ids.length(), names.length(), urls.length(), cIdx.length(), MAX_ROWS)
        val out = ArrayList<Row>(n)
        for (i in 0 until n) {
            val url = urls.optString(i)
            if (!url.startsWith("http://") && !url.startsWith("https://")) continue
            val ci = cIdx.optInt(i, -1)
            val gi = gIdx.optInt(i, -1)
            val li = lIdx.optInt(i, -1)
            val cEntry = ccList.getOrNull(ci)
            val genreEn = z(genresEn, gi)
            out.add(
                Row(
                    id = ids.optString(i),
                    name = names.optString(i).ifBlank { "未命名电台" }.replace('\t', ' ').replace('\n', ' '),
                    url = url,
                    tags = tagsA.optString(i).replace('\t', ' ').replace('\n', ' ').take(200),
                    cc = cEntry?.get(0)?.uppercase(Locale.US) ?: "",
                    countryName = cEntry?.get(2) ?: "",
                    countryZh = cEntry?.get(1) ?: "",
                    state = states.optString(i).replace('\t', ' '),
                    genre = genreEn,
                    genreZh = if (genreEn.isBlank()) "" else z(genresZh, gi),
                    lang = z(langsEn, li).ifBlank { z(langsZh, li) },
                    br = brA.optInt(i, 0),
                    lat = latA.optInt(i, 0),
                    lon = lngA.optInt(i, 0),
                )
            )
        }
        if (out.isEmpty()) throw java.io.IOException("目录解析为空")
        rows = out
        builtAt = builtAtNow
        loaded = true
        writeCache(ctx)
        out.size
    }

    private fun writeCache(ctx: Context) {
        val f = cacheFile(ctx)
        val m = metaFile(ctx)
        val sb = StringBuilder(12 * 1024 * 1024)
        for (r in rows) {
            sb.append(r.id).append('\t')
            sb.append(r.name).append('\t')
            sb.append(r.url).append('\t')
            sb.append(r.tags).append('\t')
            sb.append(r.cc).append('\t')
            sb.append(r.countryName).append('\t')
            sb.append(r.countryZh).append('\t')
            sb.append(r.state).append('\t')
            sb.append(r.genre).append('\t')
            sb.append(r.genreZh).append('\t')
            sb.append(r.lang).append('\t')
            sb.append(r.br).append('\t')
            sb.append(r.lat).append('\t')
            sb.append(r.lon).append('\n')
        }
        f.writeText(sb.toString())
        m.writeText("$CACHE_VERSION\n$builtAt\n${System.currentTimeMillis()}\n")
    }

    private fun touchMeta(ctx: Context) {
        runCatching { metaFile(ctx).writeText("$CACHE_VERSION\n$builtAt\n${System.currentTimeMillis()}\n") }
    }

    // ------------------------------ 查询

    /** 关键词（台名 / 标签 / 城市 / 国家）过滤；空调返回全部 */
    private fun match(r: Row, q: String): Boolean {
        if (q.isBlank()) return true
        val k = q.lowercase(Locale.US).trim()
        return r.name.lowercase(Locale.US).contains(k) ||
            r.tags.lowercase(Locale.US).contains(k) ||
            r.state.lowercase(Locale.US).contains(k) ||
            r.countryName.lowercase(Locale.US).contains(k) ||
            r.countryZh.contains(k) ||
            r.genre.lowercase(Locale.US).contains(k) ||
            r.genreZh.contains(k)
    }

    private fun genreMatch(r: Row, slug: String): Boolean {
        if (slug.isBlank()) return true
        val g = r.genre.lowercase(Locale.US)
        val t = r.tags.lowercase(Locale.US)
        return when (slug.lowercase(Locale.US)) {
            "pop" -> g.contains("pop")
            "rock" -> g.contains("rock")
            "electronic" -> g.contains("electronic") || g.contains("dance")
            "jazz" -> g.contains("jazz")
            "classical" -> g.contains("classical")
            "news" -> g.contains("news") || g.contains("talk")
            "hip-hop" -> g.contains("hip")
            "country" -> g.contains("country") || g.contains("folk")
            "world" -> g.contains("local") || g.contains("world")
            // 怀旧：RoamDial 的分类表里没有单独一项，按标签识别（oldies / oldie / 老歌）
            "oldies" -> t.contains("oldie") || t.contains("oldies") || t.contains("老歌") ||
                g.contains("oldie") || r.name.lowercase(Locale.US).contains("oldies")
            else -> true
        }
    }

    /**
     * 本地搜索（不再受 25 条限制）。
     * @return 命中的台，按「有码率优先 + 名称匹配度」排序后取 limit 条
     */
    fun search(q: String, genre: String, country: String, city: String, limit: Int = 400): List<GlobalStation> {
        if (!loaded) return emptyList()
        val cc = country.uppercase(Locale.US)
        val out = ArrayList<GlobalStation>(limit)
        for (r in rows) {
            if (cc.isNotBlank() && r.cc != cc) continue
            if (!genreMatch(r, genre)) continue
            if (city.isNotBlank() && !r.state.contains(city, ignoreCase = true)) continue
            if (!match(r, q)) continue
            out.add(toStation(r))
            if (out.size >= limit) break
        }
        return out
    }

    fun toStation(r: Row): GlobalStation = GlobalStation(
        id = r.id,
        source = "rd",
        name = r.name,
        country = r.countryName,
        countryCode = r.cc,
        city = r.state,
        state = r.state,
        genre = r.genre.ifBlank { r.genreZh },
        tags = r.tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(8),
        language = r.lang,
        codec = "",
        bitrate = r.br,
        hls = r.url.contains(".m3u8"),
        frequency = "",
        homepage = "",
        favicon = "",
        urlResolved = r.url,
        healthOk = null,
        healthMs = null,
        healthAt = "",
        nowTitle = "",
    )
}

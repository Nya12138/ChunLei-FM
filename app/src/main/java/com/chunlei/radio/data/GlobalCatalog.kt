package com.chunlei.radio.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * RoamDial 全球电台目录（**只有名称等元信息，不含流链接**）。
 *
 * 两步分离的设计：
 *   1. 「更新电台」（本类 refresh）—— 只取名称清单：
 *      `GET /api/globe?part=rest` → id / 台名 / 标签 / 州
 *      `GET /api/globe?part=core` → 国家 / 分类 / 语言 / 码率索引
 *      合并后存本地（约 4.4 万台）。**完全不碰流地址**。
 *   2. 「第一次播放」才去 `GET /api/stations/{id}` 取该台流链接，取到后存本地（StreamStore），
 *      之后播放直接用本地链接。
 *
 * 所以「更新电台」很轻：只刷新名称/分类/国家，已存在本地的流链接完全不受影响。
 */
object GlobalCatalog {

    data class Row(
        val id: String,
        val name: String,
        val tags: String,
        val cc: String,
        val countryName: String,
        val countryZh: String,
        val state: String,
        val genre: String,
        val genreZh: String,
        val lang: String,
        val br: Int,
        /** 纬度 ×100（RoamDial 原样存储），如 3987 = 39.87°N */
        val lat: Int,
        /** 经度 ×100，如 11638 = 116.38°E */
        val lon: Int,
    ) {
        val latDeg: Double get() = lat / 100.0
        val lonDeg: Double get() = lon / 100.0
        val hasGeo: Boolean get() = lat != 0 || lon != 0
    }

    private const val CACHE_VERSION = 5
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

    private fun cacheFile(ctx: Context) = File(ctx.filesDir, "rd_names.tsv")
    private fun metaFile(ctx: Context) = File(ctx.filesDir, "rd_names.meta")

    /** 读本地名称清单（存在就直接用，不联网） */
    fun loadCache(ctx: Context): Boolean {
        if (loaded) return true
        val f = cacheFile(ctx)
        val m = metaFile(ctx)
        if (!f.exists() || !m.exists()) return false
        return runCatching {
            val meta = m.readText().trim().split("\n")
            if (meta.size < 2 || meta[0].toIntOrNull() != CACHE_VERSION) return false
            builtAt = meta[1]
            val list = ArrayList<Row>(MAX_ROWS)
            val fld = arrayOfNulls<String>(13)
            f.bufferedReader().use { br ->
                var line = br.readLine()
                while (line != null) {
                    if (line.isNotEmpty()) {
                        // 手动按 \t 切列，避免逐行创建 List 与多余对象（5 万行明显提速）
                        var k = 0
                        var st = 0
                        while (k < 13) {
                            val idx = line.indexOf('\t', st)
                            if (idx < 0) {
                                fld[k] = line.substring(st)
                                k++
                                break
                            }
                            fld[k] = line.substring(st, idx)
                            k++
                            st = idx + 1
                        }
                        if (k >= 11) {
                            list.add(
                                Row(
                                    id = fld[0].orEmpty(), name = fld[1].orEmpty(), tags = fld[2].orEmpty(),
                                    cc = fld[3].orEmpty(), countryName = fld[4].orEmpty(), countryZh = fld[5].orEmpty(),
                                    state = fld[6].orEmpty(),
                                    genre = fld[7].orEmpty(), genreZh = fld[8].orEmpty(), lang = fld[9].orEmpty(),
                                    br = fld[10]?.toIntOrNull() ?: 0,
                                    lat = if (k > 11) fld[11]?.toIntOrNull() ?: 0 else 0,
                                    lon = if (k > 12) fld[12]?.toIntOrNull() ?: 0 else 0,
                                )
                            )
                        }
                    }
                    line = br.readLine()
                }
            }
            if (list.isEmpty()) return false
            rows = list
            loaded = true
            true
        }.getOrDefault(false)
    }

    /** 更新电台清单（只取名称，不取流链接）。返回台数。 */
    private val refreshMutex = Mutex()

    /** 全量目录刷新单飞：并发调用者只会有一个真正下载任务 */
    suspend fun refresh(ctx: Context): Int = refreshMutex.withLock { refreshLocked(ctx) }

    private suspend fun refreshLocked(ctx: Context): Int = withContext(Dispatchers.IO) {
        val core = JSONObject(Net.get("https://roamdial.com/api/globe?part=core&r=gl", 10000, 90000))
        val rest = JSONObject(Net.get("https://roamdial.com/api/globe?part=rest&r=gl", 10000, 90000))
        val ids = rest.optJSONArray("id") ?: JSONArray()
        val names = rest.optJSONArray("name") ?: JSONArray()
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

        val n = minOf(ids.length(), names.length(), MAX_ROWS)
        val out = ArrayList<Row>(n)
        for (i in 0 until n) {
            val nm = names.optString(i).trim()
            if (nm.isEmpty()) continue
            val ci = cIdx.optInt(i, -1)
            val gi = gIdx.optInt(i, -1)
            val li = lIdx.optInt(i, -1)
            val c = ccList.getOrNull(ci)
            val genreEn = z(genresEn, gi)
            out.add(
                Row(
                    id = ids.optString(i),
                    name = nm.replace('\t', ' ').replace('\n', ' '),
                    tags = tagsA.optString(i).replace('\t', ' ').replace('\n', ' ').take(200),
                    cc = c?.get(0)?.uppercase(Locale.US) ?: "",
                    countryName = c?.get(2) ?: "",
                    countryZh = c?.get(1) ?: "",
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
        if (out.isEmpty()) throw java.io.IOException("电台清单解析为空")
        rows = out
        builtAt = core.optString("builtAt").ifBlank { rest.optString("builtAt") }
        loaded = true
        writeCache(ctx)
        out.size
    }

    private fun writeCache(ctx: Context) {
        val sb = StringBuilder(8 * 1024 * 1024)
        for (r in rows) {
            sb.append(r.id).append('\t')
            sb.append(r.name).append('\t')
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
        val cf = cacheFile(ctx)
        val tmp = java.io.File(cf.path + "." + System.nanoTime() + ".tmp")
        tmp.writeText(sb.toString())
        if (!tmp.renameTo(cf)) {
            cf.writeText(sb.toString()); tmp.delete()
        }
        val mf = metaFile(ctx)
        val mtmp = java.io.File(mf.path + "." + System.nanoTime() + ".tmp")
        mtmp.writeText("$CACHE_VERSION\n$builtAt\n${System.currentTimeMillis()}\n")
        if (!mtmp.renameTo(mf)) {
            mf.writeText("$CACHE_VERSION\n$builtAt\n${System.currentTimeMillis()}\n"); mtmp.delete()
        }
    }

    // ------------------------------ 查询（纯本地，不联网）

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
            "oldies" -> t.contains("oldie") || t.contains("oldies") || t.contains("老歌") || g.contains("oldie") ||
                r.name.lowercase(Locale.US).contains("oldies")
            else -> true
        }
    }

    /** 本地检索（不受 25 条限制）；返回的 GlobalStation **不带流地址**，播放时再取 */
    fun search(q: String, genre: String, country: String, city: String, limit: Int = 5000): List<GlobalStation> {
        if (!loaded) return emptyList()
        val cc = country.uppercase(Locale.US)
        val out = ArrayList<GlobalStation>(minOf(limit, 512))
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

    fun byId(id: String): Row? {
        if (!loaded) return null
        return rows.firstOrNull { it.id == id }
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
        hls = false,
        frequency = "",
        homepage = "",
        favicon = "",
        // 名称清单不含流地址：留空，第一次播放时通过 /api/stations/{id} 取并存本地
        urlResolved = "",
        healthOk = null,
        healthMs = null,
        healthAt = "",
        nowTitle = "",
    )
}

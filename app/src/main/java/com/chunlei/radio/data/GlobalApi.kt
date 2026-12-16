package com.chunlei.radio.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.Locale

// ============================================================================
// 网络基础
// ============================================================================

internal object Net {
    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    fun get(url: String, connectMs: Int = 5000, readMs: Int = 12000): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = connectMs
            readTimeout = readMs
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", "ChunleiRadio/1.5 (Android)")
            setRequestProperty("Accept", "application/json,text/plain,*/*")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("Connection", "close")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    fun str(o: JSONObject?, key: String): String {
        val v = o?.opt(key) ?: return ""
        return if (v == JSONObject.NULL) "" else v.toString()
    }
}

// ============================================================================
// RoamDial：全球目录（Radio Browser 快照 + RoamDial 自身真实探测 / ICY 曲目 / 线路列表）
// ============================================================================

object RoamDialApi {
    private const val BASE = "https://roamdial.com"

    suspend fun search(
        q: String, country: String, genre: String, city: String, language: String, limit: Int = 25,
    ): List<GlobalStation> = withContext(Dispatchers.IO) {
        val p = ArrayList<String>()
        p.add("limit=${limit.coerceIn(1, 25)}")
        if (q.isNotBlank()) p.add("q=" + Net.enc(q.trim()))
        if (country.isNotBlank()) p.add("country=" + Net.enc(country.trim().uppercase(Locale.US)))
        if (genre.isNotBlank()) p.add("genre=" + Net.enc(genre.trim()))
        if (city.isNotBlank()) p.add("city=" + Net.enc(city.trim()))
        if (language.isNotBlank()) p.add("language=" + Net.enc(language.trim()))
        val text = Net.get("$BASE/api/public/stations?" + p.joinToString("&"))
        val root = JSONObject(text)
        val arr = root.optJSONArray("stations") ?: JSONArray()
        val out = ArrayList<GlobalStation>(arr.length())
        for (i in 0 until arr.length()) {
            runCatching { parseStation(arr.optJSONObject(i)!!) }.getOrNull()?.let { out.add(it) }
        }
        out
    }

    suspend fun random(country: String, genre: String): GlobalStation = withContext(Dispatchers.IO) {
        val p = ArrayList<String>()
        if (country.isNotBlank()) p.add("country=" + Net.enc(country.trim().uppercase(Locale.US)))
        if (genre.isNotBlank()) p.add("genre=" + Net.enc(genre.trim()))
        val url = "$BASE/api/public/random" + if (p.isEmpty()) "" else "?" + p.joinToString("&")
        val root = JSONObject(Net.get(url))
        val st = root.optJSONObject("station") ?: throw IOException("随机接口没有返回电台")
        parseStation(st)
    }

    /** 实际播放地址（RoamDial 前端 /api/stations/{id} 返回 streams[]：直连第三方电台公开流） */
    suspend fun streams(id: String): List<GlobalStream> = withContext(Dispatchers.IO) {
        val root = JSONObject(Net.get("$BASE/api/stations/" + Net.enc(id)))
        val arr = root.optJSONArray("streams") ?: JSONArray()
        val out = ArrayList<GlobalStream>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = Net.str(o, "url")
            if (!url.startsWith("http://") && !url.startsWith("https://")) continue
            out.add(
                GlobalStream(
                    url = url,
                    codec = Net.str(o, "codec"),
                    br = o.optInt("br", 0),
                    hls = o.optBoolean("hls", false),
                    https = o.optBoolean("https", url.startsWith("https")),
                    ok = o.optBoolean("ok", true),
                    ms = o.optInt("ms", 0),
                )
            )
        }
        out
    }

    /** 实时曲目（ICY） */
    suspend fun nowTitle(id: String): String = withContext(Dispatchers.IO) {
        val root = JSONObject(Net.get("$BASE/api/public/stations/" + Net.enc(id), 5000, 9000))
        val np = root.optJSONObject("nowPlaying")
        if (np != null && np.optString("status") == "available") Net.str(np, "title") else ""
    }

    private fun parseStation(o: JSONObject): GlobalStation {
        val tags = ArrayList<String>()
        o.optJSONArray("tags")?.let { a ->
            for (i in 0 until a.length()) {
                val t = a.optString(i).trim()
                if (t.isNotEmpty()) tags.add(t)
            }
        }
        val health = o.optJSONObject("health")
        val hStatus = if (health != null) Net.str(health, "status") else ""
        val hMs = health?.optInt("probeLatencyMs", 0)?.takeIf { it > 0 }
        val now = o.optJSONObject("nowPlaying")?.let { np ->
            if (Net.str(np, "status") == "available") Net.str(np, "title") else ""
        }.orEmpty()
        return GlobalStation(
            id = Net.str(o, "id"),
            source = "rd",
            name = Net.str(o, "name").ifBlank { "未命名电台" },
            country = Net.str(o, "country"),
            countryCode = Net.str(o, "countryCode").uppercase(Locale.US),
            city = Net.str(o, "city"),
            state = Net.str(o, "state"),
            genre = Net.str(o, "genre"),
            tags = tags,
            language = Net.str(o, "language"),
            codec = Net.str(o, "codec"),
            bitrate = o.optInt("bitrate", 0),
            hls = o.optBoolean("hls", false),
            frequency = Net.str(o, "frequency"),
            homepage = Net.str(o, "homepage"),
            favicon = Net.str(o, "favicon"),
            healthOk = if (hStatus.isBlank()) null else hStatus == "last_probe_passed",
            healthMs = hMs,
            healthAt = Net.str(health, "checkedAt"),
            nowTitle = now,
        )
    }
}

// ============================================================================
// Radio Browser：社区电台库（多镜像自动切换，当前网络下 fi1 镜像可用）
// ============================================================================

object RadioBrowserApi {
    private val BASES = listOf(
        "https://fi1.api.radio-browser.info",
        "https://all.api.radio-browser.info",
        "https://de1.api.radio-browser.info",
        "https://de2.api.radio-browser.info",
    )

    @Volatile
    private var base: String? = null

    private fun getWithMirrors(path: String, connectMs: Int = 4500, readMs: Int = 10000): String {
        val order = (listOfNotNull(base) + BASES.filter { it != base }).distinct()
        var last: Exception? = null
        for (b in order) {
            try {
                val txt = Net.get(b + path, connectMs, readMs)
                base = b
                return txt
            } catch (e: Exception) {
                last = e
                if (base == b) base = null
            }
        }
        throw IOException("Radio Browser 镜像均不可达", last)
    }

    suspend fun search(
        q: String, country: String, genre: String, limit: Int = 30,
    ): List<GlobalStation> = withContext(Dispatchers.IO) {
        val p = ArrayList<String>()
        p.add("limit=${limit.coerceIn(1, 50)}")
        p.add("hidebroken=true")
        p.add("order=clickcount")
        p.add("reverse=true")
        if (q.isNotBlank()) p.add("name=" + Net.enc(q.trim()))
        if (country.isNotBlank()) p.add("countrycode=" + Net.enc(country.trim().uppercase(Locale.US)))
        if (genre.isNotBlank()) p.add("tag=" + Net.enc(genre.trim().lowercase(Locale.US)))
        val text = getWithMirrors("/json/stations/search?" + p.joinToString("&"))
        val arr = JSONArray(text)
        val out = ArrayList<GlobalStation>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = Net.str(o, "url_resolved").ifBlank { Net.str(o, "url") }
            if (!url.startsWith("http://") && !url.startsWith("https://")) continue
            val tags = Net.str(o, "tags").split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val uuid = Net.str(o, "stationuuid")
            out.add(
                GlobalStation(
                    id = uuid,
                    source = "rb",
                    name = Net.str(o, "name").ifBlank { "未命名电台" },
                    country = Net.str(o, "country"),
                    countryCode = Net.str(o, "countrycode").uppercase(Locale.US),
                    city = Net.str(o, "city"),
                    state = Net.str(o, "state"),
                    genre = tags.firstOrNull().orEmpty(),
                    tags = tags,
                    language = Net.str(o, "language"),
                    codec = Net.str(o, "codec"),
                    bitrate = o.optInt("bitrate", 0),
                    hls = o.optInt("hls", 0) == 1,
                    frequency = "",
                    homepage = Net.str(o, "homepage"),
                    favicon = Net.str(o, "favicon"),
                    urlResolved = url,
                    healthOk = if (o.has("lastcheckok")) o.optInt("lastcheckok", 0) == 1 else null,
                    votes = o.optInt("votes", 0),
                    clickCount = o.optInt("clickcount", 0),
                    uuid = uuid,
                )
            )
        }
        out
    }
}

// ============================================================================
// 统一门面：并行检索 + 去重 + 转成可播放 Station
// ============================================================================

object GlobalApi {

    suspend fun search(
        query: String, country: String, genre: String, city: String, language: String = "",
    ): GlobalSearchResult = coroutineScope {
        val rdD = async { runCatching { RoamDialApi.search(query, country, genre, city, language, 25) } }
        val rbD = async { runCatching { RadioBrowserApi.search(query, country, genre, 30) } }
        val rdR = rdD.await()
        val rbR = rbD.await()
        val rdRaw = rdR.getOrNull().orEmpty()
        val rbAll = rbR.getOrNull().orEmpty()
        if (rdR.isFailure && rbR.isFailure) {
            throw IOException(describeError(rdR.exceptionOrNull() ?: rbR.exceptionOrNull() ?: IOException("网络不可用")))
        }
        // 两源之间、以及源内同名同国的重复项都要去掉：列表 key 必须唯一，否则 Compose 会崩
        val seen = HashSet<String>()
        val rd = ArrayList<GlobalStation>(rdRaw.size)
        rdRaw.forEach { if (seen.add(dedupeKey(it))) rd.add(it) }
        val rb = rbAll.filter { it.urlResolved.isNotBlank() && seen.add(dedupeKey(it)) }
        val note = when {
            rdR.isSuccess && rbR.isSuccess -> "RoamDial ${rd.size} 台 · Radio Browser 补充 ${rb.size} 台"
            rdR.isSuccess -> "RoamDial ${rd.size} 台 · Radio Browser 当前网络不可达，已仅用 RoamDial"
            else -> "RoamDial 暂时不可用，已切换 Radio Browser ${rb.size} 台"
        }
        GlobalSearchResult(rd + rb, note)
    }

    private fun dedupeKey(gs: GlobalStation): String =
        (gs.name + "|" + gs.countryCode).lowercase(Locale.US).replace(Regex("\\s+"), " ").trim()

    /** 解析出可播放线路并转成春雷通用的 Station */
    suspend fun toPlayable(gs: GlobalStation): Station {
        val streams: List<GlobalStream> = if (gs.source == "rb") {
            if (gs.urlResolved.isBlank()) throw IOException("该电台没有可用流地址")
            listOf(
                GlobalStream(
                    url = gs.urlResolved, codec = gs.codec, br = gs.bitrate, hls = gs.hls,
                    https = gs.urlResolved.startsWith("https://"), ok = true, ms = 0,
                )
            )
        } else {
            RoamDialApi.streams(gs.id)
        }
        val valid = streams.filter { it.url.startsWith("http://") || it.url.startsWith("https://") }
        if (valid.isEmpty()) throw IOException("该电台暂无可用线路（可能已失效）")
        val sorted = valid.sortedWith(
            compareBy<GlobalStream>(
                { if (it.ok) 0 else 1 },
                { if (it.https) 0 else 1 },
                { if (it.hls) 1 else 0 },
                { -it.br },
                { codecRank(it.codec) },
            )
        )
        val best = sorted.first()
        val freq = StationFmt.normalizeInput(gs.frequency).orEmpty()
        return Station(
            id = "g-" + gs.source + "-" + gs.id,
            name = gs.name,
            prov = gs.countryCode.lowercase(Locale.US),
            city = gs.city,
            cat = GlobalFmt.catOf(gs.genre, gs.tags),
            url = best.url,
            alts = sorted.drop(1).map { it.url }.distinct().take(3),
            src = if (gs.source == "rb") "radiobrowser" else "roamdial",
            freq = freq,
            builtin = false,
            custom = false,
            edited = false,
            verified = gs.healthOk == true,
        )
    }

    private fun codecRank(codec: String): Int {
        val c = codec.trim().uppercase(Locale.US)
        return when (c) {
            "MP3" -> 0
            "AAC", "AAC+" -> 1
            "OGG" -> 2
            "HLS" -> 3
            else -> 4
        }
    }

    suspend fun nowTitle(gs: GlobalStation): String =
        if (gs.source == "rd") runCatching { RoamDialApi.nowTitle(gs.id) }.getOrDefault("") else ""

    fun describeError(t: Throwable): String {
        val m = (t.message ?: "").lowercase(Locale.US)
        return when {
            t is SocketTimeoutException || m.contains("timed out") || m.contains("timeout") -> "连接超时，请检查网络后重试"
            t is UnknownHostException -> "网络不可用或域名无法解析"
            t.message.orEmpty().startsWith("RoamDial") || t.message.orEmpty().startsWith("Radio Browser") -> t.message.orEmpty()
            else -> "网络请求失败：" + (t.message?.take(50) ?: t.javaClass.simpleName)
        }
    }
}

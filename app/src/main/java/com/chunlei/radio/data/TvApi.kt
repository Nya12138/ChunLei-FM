package com.chunlei.radio.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 电视直播数据层：来源央视频（yangshipin.cn），全部运行时联网获取、**不内置任何频道表或播放地址**。
 *
 *  - 频道目录：`navigation/home_top_nav` → 找到「电视」导航（feed id）→ `page/{feed}`（protobuf）
 *    解析 `tvChannel` 模块的频道（pid / cnlid / 台名 / 台标 / 分组），过滤会员（VIP）频道；磁盘缓存 24h
 *  - 节目单（EPG）：`yspepg/program/{pid}/{yyyyMMdd}`（protobuf，无需签名）→ 每条节目 名称 / 起止时间；
 *    内存 + 按天磁盘缓存（当天可离线复用）
 *  - 播放地址：`bkliveinfo.ysp.cctv.cn` 按频道 cnlid + 时间戳实时签发 cKey（TEA CBC + XOR + 自定义
 *    URL-safe Base64，见 [TvCrypto]）换来 HLS m3u8 地址与备用线路；结果只在内存缓存 60 秒，
 *    每次播放/换台/出错重试都会重新联网获取（与云听电台「播放地址不长期缓存、每次实时取」一致）
 */
object TvApi {
    private const val UA_WEB =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val NAV_URL = "https://capi.yangshipin.cn/api/oms/pc/navigation/home_top_nav"
    private const val PAGE_URL = "https://capi.yangshipin.cn/api/oms/pc/page/"
    private const val EPG_URL = "https://capi.yangshipin.cn/api/yspepg/program/"
    private const val BK_URL = "https://bkliveinfo.ysp.cctv.cn/?"
    private const val REFERER = "https://www.yangshipin.cn/"

    private const val CATALOG_TTL = 24L * 3600 * 1000
    private const val EPG_DAY_TTL = 24L * 3600 * 1000
    private const val STREAM_TTL = 60L * 1000
    private const val MIN_CHANNELS = 10
    private const val MAX_BODY_BYTES = 2 * 1024 * 1024

    /** 频道目录结果：list 为空表示彻底失败；从磁盘/内存缓存返回时 fromCache=true；error 可能带失败原因（含回退缓存时的刷新失败） */
    data class ChannelsResult(val list: List<TvChannel>, val fromCache: Boolean, val error: String?)

    data class TvChannel(
        val pid: String,
        val cnlid: String,
        val name: String,
        val logo: String,
        val group: String,
        val vip: Boolean = false,
    ) {
        val displayName: String get() = TvNames.display(name)
        val groupLabel: String get() = TvNames.groupLabel(group)
    }

    data class TvProgram(
        val id: String,
        val name: String,
        val startSec: Long,
        val endSec: Long,
    ) {
        val startText: String get() = TvTime.hhmm(startSec)
        val endText: String get() = TvTime.hhmm(endSec)
    }

    private data class EpgCache(val date: String, val at: Long, val list: List<TvProgram>)
    private data class StreamCache(val at: Long, val urls: List<String>)

    private val epgMem = ConcurrentHashMap<String, EpgCache>()
    private val streamMem = ConcurrentHashMap<String, StreamCache>()
    private val streamLocks = ConcurrentHashMap<String, Mutex>()
    private val rng = SecureRandom()

    @Volatile
    private var cacheDir: File? = null

    private val cleaned = AtomicBoolean(false)

    @Volatile
    private var catalogMem: List<TvChannel> = emptyList()

    @Volatile
    private var catalogAt = 0L
    private val catalogLock = Mutex()

    fun init(ctx: Context) {
        if (cacheDir == null) {
            runCatching { cacheDir = File(ctx.applicationContext.cacheDir, "tv").apply { mkdirs() } }
        }
    }

    /** 首次 IO 时清一次缓存目录：删 3 天前的旧节目单文件与残留临时文件（避免磁盘缓存无限累积） */
    private fun cleanupOnce() {
        val dir = cacheDir ?: return
        if (!cleaned.compareAndSet(false, true)) return
        runCatching {
            val now = System.currentTimeMillis()
            val day = 3L * 24 * 3600 * 1000
            dir.listFiles()?.forEach { f ->
                when {
                    f.name.startsWith("epg_") && f.name.endsWith(".json") && now - f.lastModified() > day -> f.delete()
                    f.name.endsWith(".tmp") && now - f.lastModified() > 3600_000 -> f.delete()
                }
            }
        }
    }

    // ========================================================================
    // 频道目录
    // ========================================================================

    /**
     * 频道目录（过滤会员频道）；联网失败回退磁盘缓存；24h 内不重复联网（force 除外）。
     * 返回值区分「真联网刷新 / 缓存 / 失败原因」，供界面准确提示（刷新失败但不覆盖已有列表）。
     */
    suspend fun channels(force: Boolean = false): ChannelsResult = withContext(Dispatchers.IO) {
        cleanupOnce()
        val now = System.currentTimeMillis()
        val mem = catalogMem
        if (!force && mem.isNotEmpty() && now - catalogAt < CATALOG_TTL) {
            return@withContext ChannelsResult(mem, fromCache = true, error = null)
        }
        catalogLock.withLock {
            val mem2 = catalogMem
            val now2 = System.currentTimeMillis()
            if (!force && mem2.isNotEmpty() && now2 - catalogAt < CATALOG_TTL) {
                return@withLock ChannelsResult(mem2, fromCache = true, error = null)
            }
            val file = catalogFile()
            if (!force && file != null && file.exists() && now2 - file.lastModified() < CATALOG_TTL) {
                val cached = runCatching { parseChannelsJson(file.readText()) }.getOrDefault(emptyList())
                if (cached.isNotEmpty()) {
                    catalogMem = cached
                    catalogAt = now2
                    return@withLock ChannelsResult(cached, fromCache = true, error = null)
                }
            }
            val fetchedRes = runCatching { fetchChannels() }
            val fetched = fetchedRes.getOrNull().orEmpty()
            if (fetched.isNotEmpty()) {
                catalogMem = fetched
                catalogAt = System.currentTimeMillis()
                runCatching { writeAtomic(file, serializeChannels(fetched)) }
                return@withLock ChannelsResult(fetched, fromCache = false, error = null)
            }
            val why = fetchedRes.exceptionOrNull()?.message?.takeIf { it.isNotBlank() } ?: "无法获取频道列表，请检查网络后重试"
            // 联网失败：沿用磁盘缓存（离线可用），并把失败原因带回给界面提示
            val stale = runCatching { if (file != null && file.exists()) parseChannelsJson(file.readText()) else emptyList() }
                .getOrDefault(emptyList())
            if (stale.isNotEmpty()) {
                catalogMem = stale
                catalogAt = now2 - CATALOG_TTL / 2
                return@withLock ChannelsResult(stale, fromCache = true, error = why)
            }
            ChannelsResult(emptyList(), fromCache = false, error = why)
        }
    }

    private fun fetchChannels(): List<TvChannel> {
        val stamp = (System.currentTimeMillis() / 1000 / 5).toString()
        val nav = httpGet("$NAV_URL?$stamp", webHeaders())
        val feed = decodeNavigationFeed(nav) ?: error("未找到电视导航")
        val page = httpGet(PAGE_URL + URLEncoder.encode(feed, "UTF-8") + "?$stamp", webHeaders())
        val all = decodePageChannels(page)
        // 会员（VIP）频道不取（用户口径：不用取会员频道）
        val free = all.filter { !it.vip && it.pid.isNotBlank() && it.cnlid.isNotBlank() && it.name.isNotBlank() }
        if (free.size < MIN_CHANNELS) error("频道列表不完整（仅 ${free.size} 个）")
        return free
    }

    /** 解析导航 protobuf：取「电视」（或 tag=2）的 feed id */
    internal fun decodeNavigationFeed(raw: ByteArray): String? {
        val root = Pb.parse(raw).fields()
        val code = root.firstOrNull { it.number == 1 && it.wire == 0 }?.varint ?: 0L
        if (code != 200L) return null
        val data = root.firstOrNull { it.number == 2 && it.wire == 2 }?.bytes ?: return null
        val items = ArrayList<Triple<String, String, Long>>()
        for (f in Pb.parse(data).fields()) {
            if (f.number != 2 || f.wire != 2) continue
            val item = Pb.parse(f.bytes!!).fields()
            val name = item.firstOrNull { it.number == 1 && it.wire == 2 }?.bytes?.let { String(it, Charsets.UTF_8) } ?: ""
            val feed = item.firstOrNull { it.number == 4 && it.wire == 2 }?.bytes?.let { String(it, Charsets.UTF_8) } ?: ""
            val tag = item.firstOrNull { it.number == 10 && it.wire == 0 }?.varint ?: 0L
            if (feed.isNotEmpty()) items.add(Triple(name, feed, tag))
        }
        // 先精确匹配名称「电视/電視」，再用 tag=2 兜底（避免将来同名 tag 活动位排在前面时取错 feed）
        items.firstOrNull { it.first == "电视" || it.first == "電視" }?.let { return it.second }
        return items.firstOrNull { it.third == 2L }?.second
    }

    /** 解析 page protobuf 的 `tvChannel` 模块（保留会员标记，由调用方过滤） */
    internal fun decodePageChannels(raw: ByteArray): List<TvChannel> {
        val root = Pb.parse(raw).fields()
        val code = root.firstOrNull { it.number == 1 && it.wire == 0 }?.varint ?: 0L
        if (code != 200L) return emptyList()
        val data = root.firstOrNull { it.number == 2 && it.wire == 2 }?.bytes ?: return emptyList()
        val out = ArrayList<TvChannel>()
        val seen = HashSet<String>()
        for (f in Pb.parse(data).fields()) {
            if (f.number != 2 || f.wire != 2) continue
            val mod = Pb.parse(f.bytes!!).fields()
            val modName = mod.firstOrNull { it.number == 2 && it.wire == 2 }?.bytes?.let { String(it, Charsets.UTF_8) } ?: ""
            if (modName != "tvChannel") continue
            for (chField in mod) {
                if (chField.number != 15 || chField.wire != 2) continue
                val ch = Pb.parse(chField.bytes!!).fields()
                fun str(n: Int) = ch.firstOrNull { it.number == n && it.wire == 2 }?.bytes?.let { String(it, Charsets.UTF_8) }.orEmpty()
                fun num(n: Int) = ch.firstOrNull { it.number == n && it.wire == 0 }?.varint ?: 0L
                val pid = str(4).trim()
                val name = str(2).trim()
                if (pid.isEmpty() || name.isEmpty() || !seen.add(pid)) continue
                out.add(
                    TvChannel(
                        pid = pid,
                        cnlid = str(6).trim(),
                        name = name,
                        logo = str(5).trim(),
                        group = str(11).trim().ifEmpty { "other" },
                        vip = num(7) != 0L,
                    ),
                )
            }
        }
        return out
    }

    private fun serializeChannels(list: List<TvChannel>): String {
        val arr = JSONArray()
        for (c in list) {
            arr.put(
                JSONObject()
                    .put("pid", c.pid).put("cnlid", c.cnlid).put("name", c.name)
                    .put("logo", c.logo).put("group", c.group).put("vip", c.vip),
            )
        }
        return arr.toString()
    }

    internal fun parseChannelsJson(text: String): List<TvChannel> {
        val arr = JSONArray(text)
        val out = ArrayList<TvChannel>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val pid = o.optString("pid").trim()
            val name = o.optString("name").trim()
            if (pid.isEmpty() || name.isEmpty()) continue
            out.add(
                TvChannel(
                    pid = pid,
                    cnlid = o.optString("cnlid").trim(),
                    name = name,
                    logo = o.optString("logo").trim(),
                    group = o.optString("group").trim().ifEmpty { "other" },
                    vip = o.optBoolean("vip", false),
                ),
            )
        }
        return out
    }

    // ========================================================================
    // 电视节目单（EPG）
    // ========================================================================

    /** 某频道某天（北京时间 yyyyMMdd，默认今天）的节目单；内存 + 按天磁盘缓存 */
    suspend fun epg(pid: String, date: String = today(), force: Boolean = false): List<TvProgram> =
        withContext(Dispatchers.IO) {
            if (pid.isBlank()) return@withContext emptyList()
            cleanupOnce()
            val key = "$pid/$date"
            val now = System.currentTimeMillis()
            val mem = epgMem[key]
            if (!force && mem != null && mem.date == date && mem.list.isNotEmpty()) return@withContext mem.list
            val file = epgFile(pid, date)
            val isToday = date == today()
            if (!force && file != null && file.exists()) {
                val fresh = isToday && now - file.lastModified() < EPG_DAY_TTL
                if (fresh) {
                    val cached = runCatching { parseEpgJson(file.readText()) }.getOrDefault(emptyList())
                    if (cached.isNotEmpty()) {
                        epgMem[key] = EpgCache(date, now, cached)
                        return@withContext cached
                    }
                }
            }
            val fetched = try {
                val headers = webHeaders().toMutableMap()
                headers["Accept"] = "*/*"
                parseEpg(httpGet("$EPG_URL$pid/$date", headers))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            if (fetched.isNotEmpty()) {
                epgMem[key] = EpgCache(date, now, fetched)
                runCatching { writeAtomic(file, serializeEpg(fetched)) }
                return@withContext fetched
            }
            // 当天请求失败可回退当天旧缓存（非当天不猜）
            if (isToday && file != null && file.exists()) {
                val stale = runCatching { parseEpgJson(file.readText()) }.getOrDefault(emptyList())
                if (stale.isNotEmpty()) {
                    epgMem[key] = EpgCache(date, now, stale)
                    return@withContext stale
                }
            }
            emptyList()
        }

    internal fun parseEpg(raw: ByteArray): List<TvProgram> {
        val root = Pb.parse(raw).fields()
        val out = ArrayList<TvProgram>()
        for (f in root) {
            if (f.number != 2 || f.wire != 2) continue
            val m = Pb.parse(f.bytes!!).fields()
            fun str(n: Int) = m.firstOrNull { it.number == n && it.wire == 2 }?.bytes?.let { String(it, Charsets.UTF_8) }.orEmpty()
            fun num(n: Int) = m.firstOrNull { it.number == n && it.wire == 0 }?.varint ?: 0L
            val name = str(2).trim()
            val start = num(3)
            val end = num(4)
            if (name.isEmpty() || start <= 0L || end <= start) continue
            out.add(TvProgram(id = str(1), name = name, startSec = start, endSec = end))
        }
        out.sortBy { it.startSec }
        return out
    }

    private fun serializeEpg(list: List<TvProgram>): String {
        val arr = JSONArray()
        for (p in list) arr.put(JSONObject().put("id", p.id).put("name", p.name).put("start", p.startSec).put("end", p.endSec))
        return arr.toString()
    }

    internal fun parseEpgJson(text: String): List<TvProgram> {
        val arr = JSONArray(text)
        val out = ArrayList<TvProgram>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").trim()
            val start = o.optLong("start")
            val end = o.optLong("end")
            if (name.isEmpty() || end <= start) continue
            out.add(TvProgram(o.optString("id"), name, start, end))
        }
        out.sortBy { it.startSec }
        return out
    }

    // ========================================================================
    // 播放地址（bkliveinfo + 实时 cKey）
    // ========================================================================

    /**
     * 实时换取某频道的 HLS 播放地址（主线路在前、备用线路在后）。
     * 结果仅在内存缓存 [STREAM_TTL]（60 秒），过期/force 时重新联网签发。
     */
    suspend fun resolveStreams(channel: TvChannel, defn: String = "fhd", force: Boolean = false): List<String> =
        withContext(Dispatchers.IO) {
            val key = "${channel.pid}|${channel.cnlid}|$defn"
            val now = System.currentTimeMillis()
            if (force) {
                // 强制重取（重连/重试）不走锁：不被上一次卡住的旧请求拖住（旧请求可能阻塞到超时）
                val urls = fetchStreams(channel, defn)
                if (urls.isNotEmpty()) streamMem[key] = StreamCache(now, urls)
                return@withContext urls
            }
            val cached = streamMem[key]
            if (cached != null && now - cached.at < STREAM_TTL && cached.urls.isNotEmpty()) return@withContext cached.urls
            // 同一频道并发取流去重：按 key 分锁（不同频道互不阻塞）
            val lock = streamLocks.computeIfAbsent(key) { Mutex() }
            lock.withLock {
                val c2 = streamMem[key]
                val now2 = System.currentTimeMillis()
                if (c2 != null && now2 - c2.at < STREAM_TTL && c2.urls.isNotEmpty()) return@withLock c2.urls
                val urls = fetchStreams(channel, defn)
                if (urls.isNotEmpty()) streamMem[key] = StreamCache(now2, urls)
                urls
            }
        }

    private fun fetchStreams(channel: TvChannel, defn: String): List<String> {
        val ck = TvCrypto.buildCKey(channel.cnlid, rng)
        val raw = httpGet(buildStreamUrl(channel, defn, ck), mapOf("User-Agent" to "qqlive", "Accept" to "application/json"))
        return parseStreamResponse(String(raw, Charsets.UTF_8))
    }

    /** 完整取流 URL（内置 `?` 分隔：bkliveinfo 只认 query 里的 cmd 命令字，漏 `?` 会被返回「无效命令字(21)」） */
    internal fun buildStreamUrl(channel: TvChannel, defn: String, ck: TvCrypto.CKey): String =
        BK_URL + buildStreamQuery(channel, defn, ck)

    /** 组装 bkliveinfo 请求参数（纯函数：便于单测固定 cKey 后的 query 与线上抓包对齐） */
    internal fun buildStreamQuery(channel: TvChannel, defn: String, ck: TvCrypto.CKey): String {
        val q = LinkedHashMap<String, String>()
        q["atime"] = "120"
        q["livepid"] = channel.pid
        q["cnlid"] = channel.cnlid
        q["appVer"] = TvCrypto.APP_VER
        q["app_version"] = "300090"
        q["caplv"] = "1"
        q["cmd"] = "2"
        q["defn"] = if (defn == "shd") "shd" else "fhd"
        q["device"] = "iPhone"
        q["encryptVer"] = "4.2"
        q["getpreviewinfo"] = "0"
        q["hevclv"] = "0"
        q["lang"] = "zh-Hans_CN"
        q["livequeue"] = "0"
        q["logintype"] = "1"
        q["nettype"] = "1"
        q["newnettype"] = "1"
        q["newplatform"] = TvCrypto.PLATFORM.toString()
        q["platform"] = TvCrypto.PLATFORM.toString()
        q["sdtfrom"] = "v3021"
        q["spacode"] = "23"
        q["spaudio"] = "1"
        q["spdemuxer"] = "6"
        q["spdrm"] = "2"
        q["spdynamicrange"] = "1"
        q["spflv"] = "1"
        q["spflvaudio"] = "1"
        q["sphdrfps"] = "60"
        q["sphttps"] = "1"
        q["spvcode"] = TvCrypto.SPVCODE
        q["spvideo"] = "4"
        q["stream"] = "1"
        q["system"] = "1"
        q["sysver"] = "ios18.2.1"
        q["uhd_flag"] = "0"
        q["cKey"] = ck.cKey
        q["guid"] = ck.guid
        q["fntick"] = ck.ts.toString()
        q["flowid"] = ck.flowId
        q["playbacktime"] = "0"
        return q.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
    }

    /** 解析 bkliveinfo 响应（纯逻辑，可单测）：错误码/无地址抛 TvException；线路排序 bklive- > .cctv. > 其他 */
    internal fun parseStreamResponse(text: String): List<String> {
        val o = runCatching { JSONObject(text) }.getOrElse { throw TvException("取流失败：返回内容异常") }
        val iret = o.optInt("iretcode", -1)
        if (iret != 0) {
            val info = o.optString("errinfo").trim()
            throw TvException(
                when (iret) {
                    25 -> "该频道暂不可播放（需要登录或受地区限制，错误码 25）"
                    else -> "取流失败：" + (info.ifEmpty { "错误码 $iret" })
                },
            )
        }
        val urls = LinkedHashSet<String>()
        val play = o.optString("playurl").trim()
        if (play.startsWith("http")) urls.add(play)
        val back = o.opt("backurl_list") ?: o.opt("backurlList") ?: o.opt("backurl")
        when (back) {
            is JSONArray -> for (i in 0 until back.length()) {
                val v = back.opt(i)
                val u = when (v) {
                    is String -> v
                    is JSONObject -> v.optString("url").ifEmpty { v.optString("playurl") }
                    else -> ""
                }.trim()
                if (u.startsWith("http")) urls.add(u)
            }
            is String -> for (u in back.split(';', ',')) if (u.trim().startsWith("http")) urls.add(u.trim())
            is JSONObject -> {
                val u = back.optString("url").ifEmpty { back.optString("playurl") }.trim()
                if (u.startsWith("http")) urls.add(u)
            }
        }
        val list = urls.filter { it.startsWith("https://") || it.startsWith("http://") }
        if (list.isEmpty()) throw TvException("取流失败：没有可用播放地址")
        // 优先级：bklive- CDN > 其他 .cctv. 线路 > 其余
        return list.sortedWith(compareBy({ u ->
            when {
                u.contains("bklive-") -> 0
                u.contains(".cctv.") -> 1
                else -> 2
            }
        }, { it }))
    }

    // ========================================================================
    // 工具
    // ========================================================================

    fun today(): String = TvTime.today()

    private fun catalogFile(): File? = cacheDir?.let { File(it, "channels.json") }

    private fun epgFile(pid: String, date: String): File? = cacheDir?.let { File(it, "epg_${pid}_$date.json") }

    private fun writeAtomic(file: File?, text: String) {
        if (file == null) return
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + "." + System.nanoTime() + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.writeText(text)
                tmp.delete()
            }
        }
    }

    private fun webHeaders(): Map<String, String> = mapOf(
        "User-Agent" to UA_WEB,
        "Referer" to REFERER,
        "Accept" to "*/*",
    )

    private fun httpGet(url: String, headers: Map<String, String>): ByteArray {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 7000
                readTimeout = 12000
                instanceFollowRedirects = true
                for ((k, v) in headers) setRequestProperty(k, v)
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val msg = runCatching {
                    conn.errorStream?.use { String(readCapped(it, 1024), Charsets.UTF_8) }
                }.getOrNull()?.let { cleanErrorText(it) }
                throw TvException("请求失败（HTTP $code）" + if (msg.isNullOrBlank()) "" else "：$msg")
            }
            return conn.inputStream.use { readCapped(it, MAX_BODY_BYTES) }
        } catch (e: TvException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw TvException("网络请求超时，请稍后重试")
        } catch (e: IOException) {
            throw TvException("网络连接失败，请检查网络后重试")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun readCapped(input: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            if (out.size() + n > max) {
                out.write(buf, 0, (max - out.size()).coerceAtLeast(0))
                break
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun cleanErrorText(raw: String): String =
        raw.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim().take(80)

    // ========================================================================
    // protobuf 极简读取（只覆盖本接口用到的 wire type）
    // ========================================================================

    internal class Pb private constructor(private val b: ByteArray) {
        private var pos = 0

        companion object {
            fun parse(raw: ByteArray): Pb = Pb(raw)
        }

        fun fields(): List<PbField> {
            val out = ArrayList<PbField>()
            while (pos < b.size) {
                val key = readVarint()
                val field = (key ushr 3).toInt()
                val wire = (key and 7L).toInt()
                if (field == 0) throw TvException("数据格式异常（protobuf 字段非法）")
                when (wire) {
                    0 -> out.add(PbField(field, wire, varint = readVarint()))
                    1 -> {
                        if (pos + 8 > b.size) throw TvException("数据不完整（protobuf 截断）")
                        pos += 8
                        out.add(PbField(field, wire))
                    }
                    2 -> {
                        val len = readVarint()
                        if (len < 0 || len > (b.size - pos).toLong()) throw TvException("数据不完整（protobuf 截断）")
                        val end = pos + len.toInt()
                        out.add(PbField(field, wire, bytes = b.copyOfRange(pos, end)))
                        pos = end
                    }
                    5 -> {
                        if (pos + 4 > b.size) throw TvException("数据不完整（protobuf 截断）")
                        pos += 4
                        out.add(PbField(field, wire))
                    }
                    else -> throw TvException("数据格式异常（不支持的 protobuf 类型 $wire）")
                }
            }
            return out
        }

        private fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (pos < b.size && shift < 64) {
                val x = b[pos++].toInt() and 0xFF
                result = result or ((x and 0x7F).toLong() shl shift)
                if ((x and 0x80) == 0) return result
                shift += 7
            }
            throw TvException("数据不完整（protobuf 变长整数截断）")
        }
    }

    internal class PbField(val number: Int, val wire: Int, val bytes: ByteArray? = null, val varint: Long = 0L)
}

class TvException(message: String) : Exception(message)

/** 频道显示名与分组名（纯函数，可单测） */
object TvNames {
    private val cctvNum = Regex("^CCTV(\\d+)(\\+?)")

    fun display(raw: String): String {
        var s = raw.trim()
        if (!s.startsWith("CCTV")) return s
        s = s.replace(Regex("[(（]\\s*4K\\s*[)）]"), " 4K").replace(Regex("[(（]\\s*8K\\s*[)）]"), " 8K")
        val m = cctvNum.find(s)
        if (m != null) {
            val num = m.groupValues[1]
            val plus = m.groupValues[2]
            var rest = s.substring(m.range.last + 1)
            if (rest.startsWith("-HD")) rest = rest.removePrefix("-HD")
            else if (rest.startsWith("HD")) rest = rest.removePrefix("HD")
            return "CCTV-$num$plus$rest"
        }
        if (Regex("^CCTV(4K|8K)$").matches(s)) return "CCTV-" + s.removePrefix("CCTV")
        if (s.startsWith("CCTV") && !s.startsWith("CCTV-")) return "CCTV-" + s.removePrefix("CCTV")
        return s
    }

    fun groupLabel(group: String): String = when (group) {
        "yangshi" -> "央视"
        "weishi" -> "卫视"
        "other", "" -> "其他"
        else -> group
    }
}

object TvTime {
    private fun fmt(pattern: String, tz: String = "Asia/Shanghai"): SimpleDateFormat =
        SimpleDateFormat(pattern, Locale.CHINA).apply { timeZone = TimeZone.getTimeZone(tz) }

    fun today(nowMs: Long = System.currentTimeMillis()): String = fmt("yyyyMMdd").format(Date(nowMs))

    fun hhmm(epochSec: Long): String = fmt("HH:mm").format(Date(epochSec * 1000))

    /** 正在播的节目：严格落在 [start,end) 的那一条；空档（广告/换场）沿用刚结束（最近开播）的一条，便于展示 */
    fun current(list: List<TvApi.TvProgram>, nowSec: Long): TvApi.TvProgram? {
        var latest: TvApi.TvProgram? = null
        for (p in list) {
            if (nowSec >= p.startSec && nowSec < p.endSec) return p
            if (p.startSec <= nowSec && (latest == null || p.startSec > latest.startSec)) latest = p
        }
        return latest
    }

    /** 下一档节目：start > now 的第一条 */
    fun next(list: List<TvApi.TvProgram>, nowSec: Long): TvApi.TvProgram? {
        var best: TvApi.TvProgram? = null
        for (p in list) if (p.startSec > nowSec && (best == null || p.startSec < best.startSec)) best = p
        return best
    }
}

/**
 * 央视频 bkliveinfo cKey 生成（TEA CBC + XOR + 自定义 URL-safe Base64）。
 * 按公开的开源 ysp-lite 协议实现（bkliveinfo 低码率取流路径）逐字段移植，并用固定随机流向量在 TvApiTest 中逐字节校验。
 */
object TvCrypto {
    const val PLATFORM = 4330403
    const val APP_VER = "V8.22.1035.3031"
    private val TEA = hex("59b2f7cf725ef43c34fdd7c123411ed3")
    private val GTEA = hex("110DBEC10C23E7D2E56A1CAD6914EF1B")
    private val XOR = byteArrayOf(-124, 46, -19, 8, -16, 102, -26, -22, 72, -76, -54, -87, -111, -19, 111, -13)
    private val GXOR = byteArrayOf(-77, -55, 83, -96, 105, 19, -83, 77)
    val SPVCODE: String = Tb64.encode("H(30:1080,60:1080|30:1080,60:1080)".toByteArray(Charsets.UTF_8))

    data class CKey(val cKey: String, val guid: String, val ts: Long, val flowId: String)

    private fun hex(s: String): ByteArray {
        val out = ByteArray(s.length / 2)
        for (i in out.indices) out[i] = ((Character.digit(s[i * 2], 16) shl 4) or Character.digit(s[i * 2 + 1], 16)).toByte()
        return out
    }

    /** 大端 32 位 TEA 单块加密：返回 8 字节（写入 out 的 outOff 起） */
    internal fun teaEncryptBlock(input: ByteArray, inOff: Int, key: ByteArray, out: ByteArray, outOff: Int) {
        var y = be32(input, inOff)
        var z = be32(input, inOff + 4)
        val k0 = be32(key, 0)
        val k1 = be32(key, 4)
        val k2 = be32(key, 8)
        val k3 = be32(key, 12)
        var s = 0
        repeat(16) {
            s += -1640531527 // 0x9E3779B9
            y += ((z shl 4) + k0) xor (z + s) xor ((z ushr 5) + k1)
            z += ((y shl 4) + k2) xor (y + s) xor ((y ushr 5) + k3)
        }
        put32(out, outOff, y)
        put32(out, outOff + 4, z)
    }

    internal fun checksum(buf: ByteArray, len: Int = buf.size): Int {
        var v = 0L
        for (i in 0 until len) v = (131L * v + (buf[i].toInt() and 0xFF)) and 0x7FFFFFFFL
        return v.toInt()
    }

    /**
     * TEA-CBC 加密包（与参考实现逐字节一致的填充/链接方式）：
     * 首字节 = (随机 & 0xF8) | pad，随后 pad 个随机字节 + 2 随机字节，再 plain + 7 个 0。
     */
    internal fun teaPacket(data: ByteArray, len: Int, key: ByteArray, rng: Random): ByteArray {
        val pad = (8 - (len + 10) % 8) % 8
        val total = 1 + pad + 2 + len + 7
        val plain = ByteArray(total)
        plain[0] = ((rng.nextInt() and 0xF8) or pad).toByte()
        for (i in 1 until 1 + pad) plain[i] = rng.nextInt().toByte()
        plain[1 + pad] = rng.nextInt().toByte()
        plain[2 + pad] = rng.nextInt().toByte()
        System.arraycopy(data, 0, plain, 3 + pad, len)
        val out = ByteArray(total)
        val pp = ByteArray(8)
        val pc = ByteArray(8)
        var off = 0
        while (off < total) {
            val mixed = ByteArray(8)
            for (i in 0 until 8) mixed[i] = (plain[off + i].toInt() xor pc[i].toInt()).toByte()
            val enc = ByteArray(8)
            teaEncryptBlock(mixed, 0, key, enc, 0)
            val cipher = ByteArray(8)
            for (i in 0 until 8) cipher[i] = (enc[i].toInt() xor pp[i].toInt()).toByte()
            System.arraycopy(cipher, 0, out, off, 8)
            System.arraycopy(mixed, 0, pp, 0, 8)
            System.arraycopy(cipher, 0, pc, 0, 8)
            off += 8
        }
        return out
    }

    private fun lp(s: String): ByteArray {
        val d = s.toByteArray(Charsets.UTF_8)
        val out = ByteArray(2 + d.size)
        out[0] = ((d.size ushr 8) and 0xFF).toByte()
        out[1] = (d.size and 0xFF).toByte()
        System.arraycopy(d, 0, out, 2, d.size)
        return out
    }

    internal fun guard(ts: Long, guid: String, rng: Random): String {
        fun tail(v: String): String = if (v.length >= 5) v.substring(v.length - 5) else ""
        val body = ByteArrayOutputStream()
        body.write(u32(ts.toInt()))
        // 与参考实现逐字段一致：guid 取末 5 位；两个 "null" 经 tail（长度 <5 → 空串）后写入空串；"-1" 直接原样写入（不走 tail）
        body.write(lp(tail(guid)))
        body.write(lp(tail("null")))
        body.write(lp(tail("null")))
        body.write(lp("-1"))
        val bodyBytes = body.toByteArray()
        val plain = lpLen(bodyBytes)
        val encrypted = teaPacket(plain, plain.size, GTEA, rng) + u32(checksum(plain))
        val xored = ByteArray(encrypted.size)
        for (i in encrypted.indices) xored[i] = (encrypted[i].toInt() xor GXOR[i and 7].toInt()).toByte()
        return toHexUpper(xored)
    }

    internal fun buildCKey(
        cnlid: String,
        rng: Random,
        tsSec: Long = System.currentTimeMillis() / 1000,
        guid: String = randomHex(rng, 16, false),
        uid: String = randomHex(rng, 4, true),
        flowId: String = UUID.randomUUID().toString().replace("-", "").uppercase() + "_" + PLATFORM,
    ): CKey {
        val guard = guard(tsSec, guid, rng)
        val body = ByteArrayOutputStream()
        body.write(hex("0000004200000004000004d2"))
        body.write(u32(PLATFORM))
        body.write(u32(0))
        body.write(u32(tsSec.toInt()))
        body.write(lp("dcgh"))
        body.write(lp("_zj1A5Gh6QYcxWjIUGos2w=="))
        body.write(lp(APP_VER))
        body.write(lp(cnlid))
        body.write(lp(guid))
        body.write(u32(1))
        body.write(u32(1))
        body.write(lp(uid))
        body.write(lp("nil"))
        body.write(lp("57eab0c4-2c58-44c6-8ae9-dd2757525dc5"))
        body.write(lp("nil"))
        body.write(lp("v0.1.000"))
        body.write(lp("com.cctv.yangshipin.app.iphone"))
        body.write(lp(PLATFORM.toString()))
        body.write(lp("ex_json_bus"))
        body.write(lp("ex_json_vs"))
        body.write(lp(guard))
        val bodyBytes = body.toByteArray()
        val pkt = ByteArray(2 + bodyBytes.size)
        pkt[0] = ((bodyBytes.size ushr 8) and 0xFF).toByte()
        pkt[1] = (bodyBytes.size and 0xFF).toByte()
        System.arraycopy(bodyBytes, 0, pkt, 2, bodyBytes.size)
        // 位移 18..21 写入包体校验和（先对未回填的 pkt 计算）
        put32(pkt, 18, checksum(pkt))
        val encrypted = teaPacket(pkt, pkt.size, TEA, rng) + u32(checksum(pkt))
        val xored = ByteArray(encrypted.size)
        for (i in encrypted.indices) xored[i] = (encrypted[i].toInt() xor XOR[i and 15].toInt()).toByte()
        return CKey("--01" + Tb64.encodeUrlSafeNoPad(xored), guid, tsSec, flowId)
    }

    private fun lpLen(data: ByteArray): ByteArray {
        val out = ByteArray(2 + data.size)
        out[0] = ((data.size ushr 8) and 0xFF).toByte()
        out[1] = (data.size and 0xFF).toByte()
        System.arraycopy(data, 0, out, 2, data.size)
        return out
    }

    private fun randomHex(rng: Random, bytes: Int, upper: Boolean): String {
        val b = ByteArray(bytes)
        rng.nextBytes(b)
        val sb = StringBuilder(bytes * 2)
        for (x in b) {
            val v = x.toInt() and 0xFF
            val hex = "0123456789abcdef".let { if (upper) it.uppercase() else it }
            sb.append(hex[v ushr 4]).append(hex[v and 0xF])
        }
        return sb.toString()
    }

    private fun toHexUpper(b: ByteArray): String {
        val sb = StringBuilder(b.size * 2)
        for (x in b) {
            val v = x.toInt() and 0xFF
            sb.append("0123456789ABCDEF"[v ushr 4]).append("0123456789ABCDEF"[v and 0xF])
        }
        return sb.toString()
    }

    private fun be32(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)

    private fun put32(b: ByteArray, off: Int, v: Int) {
        b[off] = ((v ushr 24) and 0xFF).toByte()
        b[off + 1] = ((v ushr 16) and 0xFF).toByte()
        b[off + 2] = ((v ushr 8) and 0xFF).toByte()
        b[off + 3] = (v and 0xFF).toByte()
    }

    private fun u32(v: Int): ByteArray = ByteArray(4).also { put32(it, 0, v) }
}

/** 纯 Kotlin Base64（不依赖 android.util.Base64，可在 JVM 单测使用） */
object Tb64 {
    private const val STD = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    // 央视频 cKey 的「自定义」URL-safe Base64 把 + 换成 _、/ 换成 -（与标准 URL-safe 恰好相反）
    private const val URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-"

    fun encode(data: ByteArray): String = encode(data, STD, pad = true)

    fun encodeUrlSafeNoPad(data: ByteArray): String = encode(data, URL, pad = false)

    private fun encode(data: ByteArray, table: String, pad: Boolean): String {
        val sb = StringBuilder((data.size + 2) / 3 * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i++].toInt() and 0xFF
            val b1 = if (i < data.size) data[i++].toInt() and 0xFF else -1
            val b2 = if (i < data.size) data[i++].toInt() and 0xFF else -1
            sb.append(table[b0 ushr 2])
            val v1 = ((b0 and 3) shl 4) or (if (b1 >= 0) b1 ushr 4 else 0)
            sb.append(table[v1])
            if (b1 >= 0) {
                val v2 = ((b1 and 15) shl 2) or (if (b2 >= 0) b2 ushr 6 else 0)
                sb.append(table[v2])
                if (b2 >= 0) sb.append(table[b2 and 63]) else if (pad) sb.append('=')
            } else {
                if (pad) sb.append("==")
            }
        }
        return sb.toString()
    }
}

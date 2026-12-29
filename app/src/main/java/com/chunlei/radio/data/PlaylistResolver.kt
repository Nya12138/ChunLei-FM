package com.chunlei.radio.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 播单解析：把「专辑页 / 频道页 / 播客订阅」链接解析成可顺序播放的音频曲目列表。
 *
 * 支持的三类来源：
 *  1. 喜马拉雅专辑页 / 专辑 .xml 订阅（`ximalaya.com/album/{id}`）：走官方公开 RSS `www.ximalaya.com/album/{id}.xml`
 *     （2026-12 实测仅部分专辑开放：未开放的返回 204 空内容，此时给出明确提示）；专辑 RSS 按最新在前发布，这里反转为正序。
 *  2. 蜻蜓FM 频道页（`qtfm.cn` / `qingting.fm` 的 `/channels/{id}`）：官方频道接口取版本号 + 节目分页列表，
 *     每首曲目存内部描述符 `qtfm://{channelId}/{programId}`，播放时由 [playableUrl] 按网页播放器同款规则生成
 *     带 HMAC-MD5 签名的实时跳转地址（`audio.qtfm.cn/audiostream/redirect/...`，302 → m4a）。
 *  3. 通用 RSS 2.0 / Atom 播客订阅（`feed.xml`、`*.xml`、`*.rss`、`/feed` 等）：解析 `<enclosure>` / `<media:content>` /
 *     `<link rel="enclosure">` 里的音频地址。
 *
 * 解析结果内存 + 磁盘缓存（cacheDir/playlist，[CACHE_TTL_MS] 过期）；[looksLikePlaylist] 判断链接是否属于播单源。
 */
object PlaylistResolver {

    /** 蜻蜓曲目的内部描述符前缀（播放时再生成带签名的真实地址） */
    const val QT_SCHEME = "qtfm://"

    private const val CACHE_TTL_MS = 6L * 3600 * 1000
    private const val MAX_BODY_BYTES = 24 * 1024 * 1024
    private const val UA_DESKTOP =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
    private const val UA_MOBILE =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    private const val QT_API_HOST = "https://i.qtfm.cn"
    private const val QT_AUDIO_HOST = "https://audio.qtfm.cn"
    /** 蜻蜓网页播放器音频跳转签名密钥（取自网页播放器 JS，仅用于个人学习） */
    private const val QT_SIGN_KEY = "7l8CZ)SgZgM_bkrw"

    data class PlaylistTrack(val title: String, val url: String, val durationSec: Int = 0)

    data class PlaylistSource(
        val title: String = "",
        val tracks: List<PlaylistTrack> = emptyList(),
        val error: String = "",
    )

    private val mem = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, PlaylistSource>>()

    // ------------------------------------------------------------------ 识别与解析入口

    /** 该链接是否属于「播单类」来源（专辑页 / 蜻蜓频道页 / RSS·Atom 订阅），需要走播单解析而不是当直播流直接播 */
    fun looksLikePlaylist(raw: String): Boolean {
        // 容忍从文案/聊天里粘贴带入的句末标点与右括号（如「…album/12345。」）
        val url = raw.trim().trimEnd('.', '。', '、', '」', '〉', '>', '＞')
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        val host = hostOf(url)
        val path = pathOf(url).lowercase()
        return when {
            isXimalayaHost(host) -> Regex("(^|/)album/\\d+(\\.xml)?/?$").containsMatchIn(path)
            isQtfmHost(host) -> Regex("(^|/)v?channels/\\d+/?$").containsMatchIn(path)
            else ->
                path.endsWith(".xml") || path.endsWith(".rss") || path.endsWith(".atom") ||
                    path == "feed" || path.endsWith("/feed")
        }
    }

    /** 解析播单（IO 线程；命中缓存直接返回；失败时 tracks 为空且 error 给出原因） */
    suspend fun resolve(ctx: Context, rawUrl: String, force: Boolean = false): PlaylistSource =
        withContext(Dispatchers.IO) {
            val url = rawUrl.trim()
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                return@withContext PlaylistSource(error = "链接需要以 http:// 或 https:// 开头")
            }
            if (!force) {
                val cached = mem[url]
                if (cached != null && System.currentTimeMillis() - cached.first < CACHE_TTL_MS) {
                    return@withContext cached.second
                }
                readDisk(ctx, url)?.let {
                    mem[url] = System.currentTimeMillis() to it
                    return@withContext it
                }
            }
            val res = runCatching { resolveRemote(url) }.getOrElse { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                PlaylistSource(error = (e.message ?: "播单解析失败").ifBlank { "播单解析失败" }.take(120))
            }
            if (res.tracks.isNotEmpty()) {
                mem[url] = System.currentTimeMillis() to res
                runCatching { writeDisk(ctx, url, res) }
            }
            res
        }

    /** 曲目实际可播地址：普通曲目直接返回；蜻蜓曲目按当前时间重新生成带签名跳转地址 */
    fun playableUrl(track: PlaylistTrack): String {
        val u = track.url
        if (!u.startsWith(QT_SCHEME)) return u
        val rest = u.removePrefix(QT_SCHEME)
        val cid = rest.substringBefore('/')
        val pid = rest.substringAfter('/', "")
        if (cid.isBlank() || pid.isBlank()) return u
        return qtfmAudioUrl(cid, pid, System.currentTimeMillis())
    }

    private fun resolveRemote(url: String): PlaylistSource {
        val host = hostOf(url)
        val path = pathOf(url).lowercase()
        if (isXimalayaHost(host)) {
            Regex("(^|/)album/(\\d+)(\\.xml)?/?$").find(path)?.let { m ->
                return resolveXimalayaAlbum(m.groupValues[2], url)
            }
        }
        if (isQtfmHost(host)) {
            Regex("(^|/)v?channels/(\\d+)/?$").find(path)?.let { m ->
                return resolveQtfmChannel(m.groupValues[2], url)
            }
        }
        // 通用 RSS / Atom 订阅
        val got = httpGet(
            url, UA_DESKTOP, referer = null,
            accept = "application/rss+xml, application/atom+xml, application/xml, text/xml, */*",
        )
        if (got.code !in 200..299) return PlaylistSource(error = "订阅源返回 HTTP ${got.code}")
        if (!looksLikeXmlFeed(got.text)) return PlaylistSource(error = "该链接不是 RSS/Atom 订阅（不是可直接解析的音频源）")
        val tracks = parseFeed(got.text)
        if (tracks.isEmpty()) return PlaylistSource(error = "订阅源里没有音频条目")
        return PlaylistSource(title = feedTitle(got.text), tracks = tracks)
    }

    private fun resolveXimalayaAlbum(albumId: String, pageUrl: String): PlaylistSource {
        val feed = "https://www.ximalaya.com/album/$albumId.xml"
        val got = httpGet(feed, UA_DESKTOP, referer = if (pageUrl.endsWith(".xml")) "https://www.ximalaya.com/" else pageUrl)
        if (got.code !in 200..299 || got.text.isBlank() || !looksLikeXmlFeed(got.text)) {
            return PlaylistSource(
                error = "该喜马拉雅专辑未开放公开 RSS 音频源（官方仅对部分专辑开放，HTTP ${got.code}），无法解析为播单；可改用蜻蜓频道页或 RSS/播客订阅链接"
            )
        }
        val tracks = parseFeed(got.text)
        if (tracks.isEmpty()) return PlaylistSource(error = "喜马拉雅专辑 RSS 里没有音频条目")
        // 专辑 RSS 按「最新集在前」发布 → 播单按集数正序（旧→新）
        return PlaylistSource(title = feedTitle(got.text), tracks = tracks.reversed())
    }

    private fun resolveQtfmChannel(channelId: String, pageUrl: String): PlaylistSource {
        val ref = "https://www.qtfm.cn/channels/$channelId/"
        val info = httpGet("$QT_API_HOST/capi/v3/channel/$channelId", UA_DESKTOP, referer = ref)
        if (info.code !in 200..299) return PlaylistSource(error = "蜻蜓频道信息不可用（HTTP ${info.code}）")
        val ver = parseQtfmVersion(info.text)
        if (ver.isBlank()) return PlaylistSource(error = "蜻蜓频道解析失败（未找到版本号）")
        val title = parseQtfmTitle(info.text).ifBlank { "蜻蜓频道 $channelId" }
        val tracks = ArrayList<PlaylistTrack>()
        var total = -1
        var page = 1
        while (page <= 80) {
            val res = httpGet(
                "$QT_API_HOST/capi/channel/$channelId/programs/$ver?curpage=$page&pagesize=50&order=asc",
                UA_DESKTOP, referer = ref,
            )
            if (res.code !in 200..299) break
            if (total < 0) total = Regex("\"total\":(\\d+)").find(res.text)?.groupValues?.get(1)?.toIntOrNull() ?: -1
            val batch = parseQtfmPrograms(res.text, channelId)
            if (batch.isEmpty()) break
            tracks.addAll(batch)
            if (total in 1..tracks.size) break
            page++
        }
        if (tracks.isEmpty()) return PlaylistSource(error = "蜻蜓频道暂无节目")
        return PlaylistSource(title = title, tracks = tracks.distinctBy { it.url })
    }

    // ------------------------------------------------------------------ 纯解析（可单测）

    internal fun isXimalayaHost(host: String): Boolean {
        val h = host.lowercase()
        return h == "ximalaya.com" || h.endsWith(".ximalaya.com")
    }

    internal fun isQtfmHost(host: String): Boolean {
        val h = host.lowercase()
        return h == "qtfm.cn" || h.endsWith(".qtfm.cn") || h == "qingting.fm" || h.endsWith(".qingting.fm")
    }

    internal fun hostOf(url: String): String =
        url.substringAfter("://", "").substringBefore('/').substringBefore(':').lowercase()

    /** 取 URL 路径部分（无路径时返回空串，避免 substringAfter 在无 '/' 时回退整段主机名导致误判） */
    internal fun pathOf(url: String): String {
        val afterScheme = url.substringAfter("://", "")
        val slash = afterScheme.indexOf('/')
        if (slash < 0) return ""
        return afterScheme.substring(slash + 1).substringBefore('?').substringBefore('#')
    }

    internal fun looksLikeXmlFeed(text: String): Boolean {
        val head = text.trimStart().take(2048)
        if (head.isEmpty()) return false
        val lower = head.lowercase()
        return lower.startsWith("<?xml") || lower.startsWith("<rss") || lower.startsWith("<feed") ||
            lower.contains("<rss") || lower.contains("<feed") || lower.contains("<channel")
    }

    /** RSS / Atom 订阅标题 */
    internal fun feedTitle(xml: String): String {
        val head = xml.take(4096)
        val m = Regex("<title\\b[^>]*>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(head)
            ?: return ""
        return unescapeXml(stripCdata(m.groupValues[1])).trim().take(60)
    }

    /**
     * 解析 RSS 2.0（`<item>`）与 Atom（`<entry>`）播客订阅里的音频条目：
     * RSS 取 `<enclosure url>` → `<media:content url>` → `<link>` 指向音频文件；Atom 取 `rel="enclosure"` 或 type 为 audio 开头的 `<link href>`。
     */
    internal fun parseFeed(xml: String): List<PlaylistTrack> {
        val out = ArrayList<PlaylistTrack>()
        val opts = setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        val itemRe = Regex("<item\\b[^>]*>(.*?)</item>", opts)
        for (m in itemRe.findAll(xml)) {
            val it = m.groupValues[1]
            val rawUrl = Regex("<enclosure\\b[^>]*\\burl\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .find(it)?.groupValues?.get(1)
                ?: Regex("<media:content\\b[^>]*\\burl\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                    .find(it)?.groupValues?.get(1)
                ?: Regex(
                    "<link\\b[^>]*>\\s*(https?://[^<\\s]+?\\.(?:mp3|m4a|m4s|aac|ogg|opus|wav|flac|mp4)(?:\\?[^<\\s]*)?)\\s*</link>",
                    RegexOption.IGNORE_CASE,
                ).find(it)?.groupValues?.get(1)
                ?: continue
            val title = Regex("<title\\b[^>]*>(.*?)</title>", opts).find(it)?.groupValues?.get(1)
                ?.let { unescapeXml(stripCdata(it)).trim() }.orEmpty()
            out.add(
                PlaylistTrack(
                    title = title.ifEmpty { "音频 ${out.size + 1}" }.take(120),
                    url = unescapeXml(rawUrl.trim()),
                )
            )
        }
        if (out.isNotEmpty()) return out
        val entryRe = Regex("<entry\\b[^>]*>(.*?)</entry>", opts)
        for (m in entryRe.findAll(xml)) {
            val e = m.groupValues[1]
            val linkTags = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(e).map { it.value }.toList()
            val link = linkTags.firstOrNull {
                it.contains("rel=\"enclosure\"", ignoreCase = true) || it.contains("type=\"audio/", ignoreCase = true)
            } ?: linkTags.firstOrNull { Regex("\\bhref\\s*=", RegexOption.IGNORE_CASE).containsMatchIn(it) } ?: continue
            val rawUrl = Regex("\\bhref\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .find(link)?.groupValues?.get(1) ?: continue
            val title = Regex("<title\\b[^>]*>(.*?)</title>", opts).find(e)?.groupValues?.get(1)
                ?.let { unescapeXml(stripCdata(it)).trim() }.orEmpty()
            out.add(
                PlaylistTrack(
                    title = title.ifEmpty { "音频 ${out.size + 1}" }.take(120),
                    url = unescapeXml(rawUrl.trim()),
                )
            )
        }
        return out
    }

    internal fun parseQtfmVersion(json: String): String =
        Regex("\"v\":\"([^\"]+)\"").find(json)?.groupValues?.get(1).orEmpty()

    internal fun parseQtfmTitle(json: String): String =
        Regex("\"title\":\"((?:[^\"\\\\]|\\\\.)*)\"").find(json)?.groupValues?.get(1)
            ?.let { unescapeJson(it) }?.trim().orEmpty()

    /** 蜻蜓节目分页列表：节目对象字段顺序固定（id, title, duration, video_id） */
    internal fun parseQtfmPrograms(json: String, channelId: String): List<PlaylistTrack> {
        val start = json.indexOf("\"programs\":[")
        if (start < 0) return emptyList()
        val slice = json.substring(start)
        val out = ArrayList<PlaylistTrack>()
        val re = Regex(
            "\"id\":(\\d+),\"title\":\"((?:[^\"\\\\]|\\\\.)*)\",\"duration\":(-?\\d+),\"video_id\""
        )
        for (m in re.findAll(slice)) {
            val pid = m.groupValues[1]
            val title = unescapeJson(m.groupValues[2]).trim().ifEmpty { "节目 $pid" }
            val dur = m.groupValues[3].toIntOrNull()?.coerceAtLeast(0) ?: 0
            out.add(PlaylistTrack(title = title.take(120), url = "$QT_SCHEME$channelId/$pid", durationSec = dur))
        }
        return out
    }

    /** 蜻蜓点播音频跳转地址（与网页播放器 JS 同规则：HmacMD5(key, path+query) 十六进制签名） */
    internal fun qtfmAudioUrl(channelId: String, programId: String, nowMs: Long): String {
        val path = "/audiostream/redirect/$channelId/$programId" +
            "?access_token=&device_id=MOBILESITE&qingting_id=&t=$nowMs"
        return "$QT_AUDIO_HOST$path&sign=${hmacMd5Hex(QT_SIGN_KEY, path)}"
    }

    internal fun hmacMd5Hex(key: String, data: String): String {
        val mac = Mac.getInstance("HmacMD5")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacMD5"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    internal fun stripCdata(s: String): String {
        val t = s.trim()
        return if (t.startsWith("<![CDATA[") && t.endsWith("]]>")) t.substring(9, t.length - 3) else t
    }

    internal fun unescapeXml(s: String): String {
        if ('&' !in s) return s
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&apos;", "'").replace("&#39;", "'").replace("&#38;", "&").replace("&amp;", "&")
    }

    internal fun unescapeJson(s: String): String {
        if ('\\' !in s) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'n' -> sb.append(' ')
                    't' -> sb.append(' ')
                    'r' -> sb.append(' ')
                    'u' -> {
                        val hex = s.substring(minOf(i + 2, s.length), minOf(i + 6, s.length))
                        val code = hex.toIntOrNull(16)
                        if (code != null) { sb.append(code.toChar()); i += 6; continue } else sb.append(n)
                    }
                    else -> sb.append(n)
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------ HTTP 与磁盘缓存

    private data class HttpRes(val code: Int, val text: String)

    private fun httpGet(url: String, ua: String, referer: String?, accept: String? = null): HttpRes {
        // 手动跟随重定向（最多 4 跳）：HttpURLConnection 不跟随 http↔https 跨协议 302（RSS/频道页常见重定向）
        var current = url
        var hop = 0
        while (true) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(current).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 12000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", ua)
                    if (referer != null) setRequestProperty("Referer", referer)
                    if (accept != null) setRequestProperty("Accept", accept)
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                    if (!loc.isNullOrBlank() && hop < 4) {
                        current = runCatching { URL(URL(current), loc).toString() }.getOrDefault(current)
                        hop++
                        continue
                    }
                    return HttpRes(code, "")
                }
                if (code !in 200..299) return HttpRes(code, "")
                val buf = ByteArrayOutputStream()
                conn.inputStream.use { ins ->
                    val tmp = ByteArray(16 * 1024)
                    while (true) {
                        val n = ins.read(tmp)
                        if (n < 0) break
                        if (buf.size() + n > MAX_BODY_BYTES) break
                        buf.write(tmp, 0, n)
                    }
                }
                return HttpRes(code, buf.toString("UTF-8"))
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
    }

    private fun cacheFile(ctx: Context, url: String): File {
        val dir = File(ctx.cacheDir, "playlist").apply { runCatching { mkdirs() } }
        val md = MessageDigest.getInstance("MD5").digest(url.toByteArray(Charsets.UTF_8))
        return File(dir, md.joinToString("") { "%02x".format(it) } + ".txt")
    }

    private fun sanitize(s: String): String =
        s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    private fun writeDisk(ctx: Context, url: String, src: PlaylistSource) {
        val f = cacheFile(ctx, url)
        val sb = StringBuilder()
        sb.append(System.currentTimeMillis()).append('\t').append(sanitize(src.title)).append('\n')
        for (t in src.tracks) {
            sb.append(sanitize(t.title)).append('\t')
                .append(t.url.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')).append('\t')
                .append(t.durationSec).append('\n')
        }
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(sb.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(f)) runCatching { tmp.delete() }
    }

    private fun readDisk(ctx: Context, url: String): PlaylistSource? = runCatching {
        val f = cacheFile(ctx, url)
        if (!f.exists()) return null
        val lines = f.readLines(Charsets.UTF_8)
        if (lines.size < 2) return null
        val head = lines[0].split('\t')
        val at = head.getOrNull(0)?.toLongOrNull() ?: return null
        if (System.currentTimeMillis() - at >= CACHE_TTL_MS) return null
        val tracks = ArrayList<PlaylistTrack>()
        for (l in lines.drop(1)) {
            val p = l.split('\t')
            if (p.size < 2 || p[1].isBlank()) continue
            tracks.add(PlaylistTrack(p[0], p[1], p.getOrNull(2)?.toIntOrNull() ?: 0))
        }
        if (tracks.isEmpty()) return null
        PlaylistSource(title = head.getOrNull(1).orEmpty(), tracks = tracks)
    }.getOrNull()
}

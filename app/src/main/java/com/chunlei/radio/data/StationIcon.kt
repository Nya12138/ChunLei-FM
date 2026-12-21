package com.chunlei.radio.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * 电台台标统一入口（列表行 + 通知/原子岛封面都用它）：
 *  1) fanmingming/live 广播图标库（radio/ 467 个，走 gh-proxy.com → ghproxy.net 镜像），按台名做多形态匹配：
 *     原名 / 去括号 / 去“高清|标清|HLS|HD” / 去 CNR 前缀 / 去空格 / 去“广播|之声|频率|频道”后缀 等
 *  2) 未命中时用 Radio Browser 的 favicon 兜底
 * 缓存层级：内存 LruCache（位图，约 20MB）+ **磁盘缓存**（filesDir/station_icons/<md5>.jpg，320px JPEG，
 * 重启后直接读盘，不再联网）；未命中也有 7 天有效的磁盘 miss 标记避免重复请求。并发限制 6。
 */
object StationIcon {
    private val bitmaps = object : LruCache<String, Bitmap>(20 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val artworkBytesCache = ConcurrentHashMap<String, ByteArray>()
    private val missing = Collections.synchronizedSet(HashSet<String>())
    private val limit = Semaphore(6)

    @Volatile
    private var dir: File? = null

    private const val MISS_TTL = 7L * 24 * 3600 * 1000

    /** 应用启动时调一次（ViewModel init） */
    fun init(ctx: Context) {
        if (dir == null) {
            runCatching {
                dir = File(ctx.applicationContext.filesDir, "station_icons").apply { mkdirs() }
            }
        }
    }

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun iconFile(name: String): File? = dir?.let { File(it, md5(name) + ".jpg") }

    private fun missFile(name: String): File? = dir?.let { File(it, md5(name) + ".miss") }

    private fun candidateNames(name: String): List<String> {
        val out = LinkedHashSet<String>()
        fun add(s: String) {
            val v = s.trim()
            if (v.isNotEmpty()) out.add(v)
        }
        val raw = name.trim()
        add(raw)
        val noParen = raw.replace(Regex("[\\(（][^\\)）]*[\\)）]"), "").trim()
        add(noParen)
        val noParenNoSpace = noParen.replace(" ", "")
        add(noParenNoSpace)
        val noHd = noParen.replace(Regex("(高清|标清|超清|低清|HLS|HD)\\s*$", RegexOption.IGNORE_CASE), "").trim()
        add(noHd)
        add(noHd.replace(" ", ""))
        val noCnr = noHd.replace(Regex("^(CNR[- ]?\\d*|中央人民广播电台|中央广电总台)\\s*", RegexOption.IGNORE_CASE), "").trim()
        add(noCnr)
        add(noCnr.replace(" ", ""))
        val short = noCnr.replace(Regex("(综合广播|新闻广播|广播|之声|频率|频道)$"), "").trim()
        if (short.length >= 2) {
            add(short)
            add(short.replace(" ", ""))
        }
        return out.toList().take(10)
    }

    private fun fanmingUrls(n: String): List<String> {
        val enc = URLEncoder.encode(n, "UTF-8").replace("+", "%20")
        val raw = "https://raw.githubusercontent.com/fanmingming/live/main/radio/$enc.png"
        val fork = "https://raw.githubusercontent.com/saggadaddy/fanmingminglive/main/radio/$enc.png"
        return listOf(
            "https://gh-proxy.com/$raw",
            "https://ghproxy.net/$raw",
            "https://gh-proxy.com/$fork",
            "https://ghproxy.net/$fork",
        )
    }

    suspend fun load(name: String, prov: String = "cn"): Bitmap? {
        bitmaps.get(name)?.let { return it }
        if (name in missing) return null
        return withContext(Dispatchers.IO) {
            limit.withPermit {
                // 1) 磁盘缓存命中（重启后不再联网）
                val f = iconFile(name)
                if (f != null && f.exists() && f.length() > 0) {
                    val bytes = runCatching { f.readBytes() }.getOrNull()
                    if (bytes != null && bytes.isNotEmpty()) {
                        val bm = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (bm != null) {
                            artworkBytesCache[name] = bytes
                            bitmaps.put(name, bm)
                            return@withPermit bm
                        }
                    }
                }
                // 2) 7 天内的未命中标记
                val miss = missFile(name)
                if (miss != null && miss.exists() && System.currentTimeMillis() - miss.lastModified() < MISS_TTL) {
                    missing.add(name)
                    return@withPermit null
                }
                // 3) 联网：fanmingming 图标库
                for (n in candidateNames(name)) {
                    for (u in fanmingUrls(n)) {
                        val bm = runCatching { fetchBitmap(u) }.getOrNull()
                        if (bm != null) {
                            cache(name, bm)
                            return@withPermit bm
                        }
                    }
                }
                // 4) 联网：Radio Browser favicon 兜底
                val cc = when {
                    prov == "cn" -> "CN"
                    prov.length == 2 -> prov.uppercase()
                    else -> ""
                }
                val base = name.replace(Regex("[\\(（][^\\)）]*[\\)）]"), "").replace(Regex("\\s+"), "").lowercase()
                val rb = runCatching { RadioBrowserApi.search(name, cc, "", 5) }.getOrNull().orEmpty()
                val fav = rb.filter { it.favicon.isNotBlank() }
                    .sortedByDescending { g ->
                        val gn = g.name.replace(Regex("[\\(（][^\\)）]*[\\)）]"), "").replace(Regex("\\s+"), "").lowercase()
                        gn == base || gn.contains(base) || base.contains(gn)
                    }
                    .firstOrNull()
                    ?.favicon
                if (!fav.isNullOrBlank()) {
                    val bm = runCatching { fetchBitmap(fav) }.getOrNull()
                    if (bm != null) {
                        cache(name, bm)
                        return@withPermit bm
                    }
                }
                // 5) 记未命中（内存 + 磁盘 7 天）
                missing.add(name)
                runCatching { miss?.let { File(it.path).also { m -> if (m.exists()) m.setLastModified(System.currentTimeMillis()) else m.createNewFile() } } }
                null
            }
        }
    }

    private fun cache(name: String, bm: Bitmap) {
        bitmaps.put(name, bm)
        runCatching {
            val max = 320
            val w = bm.width
            val h = bm.height
            if (w <= 0 || h <= 0) return@runCatching
            val scale = max.toFloat() / maxOf(w, h)
            val outBmp = if (scale < 1f) Bitmap.createScaledBitmap(bm, (w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), true) else bm
            val bo = ByteArrayOutputStream()
            outBmp.compress(Bitmap.CompressFormat.JPEG, 88, bo)
            if (outBmp !== bm) outBmp.recycle()
            val jpg = bo.toByteArray()
            artworkBytesCache[name] = jpg
            // 写入磁盘缓存（原子替换）
            val f = iconFile(name)
            if (f != null) {
                val tmp = File(f.path + ".tmp")
                tmp.writeBytes(jpg)
                if (!tmp.renameTo(f)) {
                    runCatching { f.writeBytes(jpg); tmp.delete() }
                }
                runCatching { missFile(name)?.delete() }
            }
        }
    }

    fun cachedBitmap(name: String): Bitmap? = bitmaps.get(name)

    /** 已加载台标的 320px JPEG（给 MediaMetadata 封面 / 通知 / 原子岛用） */
    fun cachedArtworkBytes(name: String): ByteArray? = artworkBytesCache[name]

    private fun fetchBitmap(u: String): Bitmap? {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(u).openConnection() as HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 5000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "ChunleiRadio/1.0 (Android)")
            }
            if (conn.responseCode != 200) return null
            val ct = conn.contentType.orEmpty()
            if (!ct.startsWith("image")) return null
            return conn.inputStream.use { BitmapFactory.decodeStream(it) }
        } finally {
            runCatching { conn?.disconnect() }
        }
    }
}

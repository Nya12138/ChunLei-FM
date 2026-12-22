package com.chunlei.radio.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlin.coroutines.coroutineContext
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
 *  1) 官方台标优先（云听 yt- 按 ID 取目录预热直链 / 详情 broadcastLiveImg；喜马拉雅 xm- 取详情封面）——只需一次请求
 *  2) 未命中时走 fanmingming/live 广播图标库（radio/ 467 个，走 gh-proxy.com → ghproxy.net 镜像），按台名做多形态匹配：
 *     原名 / 去括号 / 去“高清|标清|HLS|HD” / 去 CNR 前缀 / 去空格 / 去“广播|之声|频率|频道”后缀 等
 *  3) 仍未命中时用云听按名兜底（仅非 yt-/xm- 台）与 Radio Browser 的 favicon 兜底
 * 缓存层级：内存 LruCache（位图，约 20MB）+ **磁盘缓存**（filesDir/station_icons/<md5>.jpg，320px JPEG，
 * 重启后直接读盘，不再联网）；无官方台标的台未命中也有 7 天有效的磁盘 miss 标记避免重复请求（yt-/xm- 不写，防一次网络抖动锁一周）。并发限制 6。
 */
object StationIcon {
    private val bitmaps = object : LruCache<String, Bitmap>(20 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val artworkBytesCache = ConcurrentHashMap<String, ByteArray>()
    private val missing = Collections.synchronizedSet(HashSet<String>())
    private val limit = Semaphore(6)
    private val inflight = ConcurrentHashMap<String, CompletableDeferred<Bitmap?>>()

    @Volatile
    private var dir: File? = null

    /** 图标版本号（Compose 读取它触发列表台标重组；用户设置/清除自定义图标时自增） */
    var version by mutableIntStateOf(0)
        private set

    private fun userKey(id: String) = "user:" + id

    private fun userFile(stationId: String): File? = dir?.let { File(it, "user_" + md5(stationId) + ".jpg") }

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

    /** 同一个台（名+台id）并发只下一次；其他请求共用结果。取消的调用方不影响其他等待者。 */
    suspend fun load(name: String, prov: String = "cn", stationId: String? = null): Bitmap? {
        if (stationId != null) bitmaps.get(userKey(stationId))?.let { return it } // 用户自定义优先
        bitmaps.get(name)?.let { return it }
        val key = (stationId ?: "") + "|" + name
        val def = CompletableDeferred<Bitmap?>()
        val prev = inflight.putIfAbsent(key, def)
        if (prev != null) return prev.await()
        var res: Bitmap? = null
        try {
            res = loadInternal(name, prov, stationId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            // 领头请求被取消（withTimeoutOrNull / produceState 离开屏幕）：先完成 deferred 释放所有等待者，再上抛
            def.complete(null)
            inflight.remove(key, def)
            throw e
        } catch (e: Throwable) {
            def.complete(null)
            inflight.remove(key, def)
            return null
        }
        // 先完成再移除：避免中间窗口被新请求当成"无人加载"再发一轮
        def.complete(res)
        inflight.remove(key, def)
        return res
    }

    private suspend fun loadInternal(name: String, prov: String, stationId: String?): Bitmap? {
        // 0) 用户自定义图标（最高优先：文件存在即用，不再走自动图标库）
        if (stationId != null) {
            bitmaps.get(userKey(stationId))?.let { return it }
            val uf = userFile(stationId)
            if (uf != null && uf.exists() && uf.length() > 0) {
                val bytes = withContext(Dispatchers.IO) { runCatching { uf.readBytes() }.getOrNull() }
                if (bytes != null && bytes.isNotEmpty()) {
                    val bm = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (bm != null) {
                        artworkBytesCache[userKey(stationId)] = bytes
                        bitmaps.put(userKey(stationId), bm)
                        return bm
                    }
                }
            }
        }
        bitmaps.get(name)?.let { return it }
        return withContext(Dispatchers.IO) {
            limit.withPermit {
                // 1) 磁盘缓存命中（重启后不再联网）——优先于内存 missing（防 LRU 淘汰后有图却被 missing 哒住）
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
                if (name in missing) return@withPermit null
                // 2) 7 天内的未命中标记
                val miss = missFile(name)
                if (miss != null && miss.exists() && System.currentTimeMillis() - miss.lastModified() < MISS_TTL) {
                    missing.add(name)
                    return@withPermit null
                }
                // 3) 官方台标优先（云听 yt- 按 ID / 喜马拉雅 xm- 按详情封面）：目录预热直链或详情图，通常一次请求即可。
                //    不能先跑 fanmingming 图标库：它按台名最多 10 形态 × 4 镜像 = 40 次请求，镜像不可达时每次要等
                //    2.5s 连接超时，1228 个云听台全走一遍要几分钟，还容易超时被记 7 天未命中 → 图标慢且缺
                val isXm = stationId?.startsWith("xm-") == true
                val ytId = stationId?.takeIf { it.startsWith("yt-") }?.removePrefix("yt-")
                val xmId = if (isXm) stationId?.removePrefix("xm-") else null
                if (ytId != null || xmId != null) {
                    runCatching {
                        val official = if (ytId != null) YunTingApi.logoForId(ytId)
                            else XimalayaApi.logoForId(xmId!!)
                        if (!official.isNullOrBlank()) {
                            val bm = fetchBitmap(official)
                            if (bm != null) {
                                cache(name, bm)
                                return@withPermit bm
                            }
                            // 预热直链（目录 image）可能已过期：清缓存并强制重取详情 broadcastLiveImg
                            val fresh = runCatching {
                                if (ytId != null) {
                                    YunTingApi.invalidateLogo(ytId)
                                    YunTingApi.logoForId(ytId, force = true)
                                } else XimalayaApi.logoForId(xmId!!)
                            }.getOrNull()
                            if (!fresh.isNullOrBlank() && fresh != official) {
                                val bm2 = fetchBitmap(fresh)
                                if (bm2 != null) {
                                    cache(name, bm2)
                                    return@withPermit bm2
                                }
                            }
                        }
                    }
                }
                // 4) 联网：fanmingming 图标库（按台名多形态匹配；官方台标未命中时才走）
                for (n in candidateNames(name)) {
                    coroutineContext.ensureActive()
                    for (u in fanmingUrls(n)) {
                        val bm = runCatching { fetchBitmap(u) }.getOrNull()
                        if (bm != null) {
                            cache(name, bm)
                            return@withPermit bm
                        }
                    }
                }
                // 5) 云听按名兜底（仅非 yt-/xm- 台：yt- 已按 ID 直取、xm- 已走详情封面，按台名匹配会误用同名台台标）
                if (ytId == null && xmId == null) {
                    runCatching {
                        val ytLogo = YunTingApi.logoFor(name)
                        if (!ytLogo.isNullOrBlank()) {
                            val bm = fetchBitmap(ytLogo)
                            if (bm != null) {
                                cache(name, bm)
                                return@withPermit bm
                            }
                        }
                    }
                }
                // 5.5) 联网：Radio Browser favicon 兜底（最后的自动兜底）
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
                // 6) 记未命中：内存避免本次会话重复请求；磁盘 7 天标记只给没有官方台标直链的台
                //    （yt-/xm- 图标可能只是当下网络抖动没拉到，不能一锁 7 天导致图标长期缺）
                if (missing.size > 3000) missing.clear()
                missing.add(name)
                if (ytId == null && xmId == null) {
                    runCatching { miss?.let { File(it.path).also { m -> if (m.exists()) m.setLastModified(System.currentTimeMillis()) else m.createNewFile() } } }
                }
                null
            }
        }
    }

    private fun jpegArtwork(bm: Bitmap): ByteArray? = runCatching {
        val max = 320
        val w = bm.width
        val h = bm.height
        if (w <= 0 || h <= 0) return@runCatching null
        val scale = max.toFloat() / maxOf(w, h)
        val outBmp = if (scale < 1f) Bitmap.createScaledBitmap(bm, (w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), true) else bm
        val bo = ByteArrayOutputStream()
        outBmp.compress(Bitmap.CompressFormat.JPEG, 88, bo)
        if (outBmp !== bm) outBmp.recycle()
        bo.toByteArray()
    }.getOrNull()

    private fun writeAtomically(f: File?, bytes: ByteArray) {
        if (f == null) return
        val tmp = File(f.path + "." + System.nanoTime() + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(f)) {
            runCatching { f.writeBytes(bytes); tmp.delete() }
        }
    }

    private fun cache(name: String, bm: Bitmap) {
        if (artworkBytesCache.size > 1500) artworkBytesCache.clear()
        missing.remove(name)
        bitmaps.put(name, bm)
        runCatching {
            val jpg = jpegArtwork(bm) ?: return@runCatching
            artworkBytesCache[name] = jpg
            writeAtomically(iconFile(name), jpg)
            runCatching { missFile(name)?.delete() }
        }
    }

    /** 用户手动设置电台图标（本地图片 / 网络图片均可）：320px JPEG 写入 user_<md5(id)>.jpg 并立即生效 */
    fun setCustom(stationId: String, name: String, bm: Bitmap) {
        runCatching {
            val jpg = jpegArtwork(bm) ?: return@runCatching
            artworkBytesCache[userKey(stationId)] = jpg
            bitmaps.put(userKey(stationId), bm)
            writeAtomically(userFile(stationId), jpg)
            version++
        }
    }

    /** 恢复自动台标：删除用户自定义图标，回到 fanmingming/live / RB favicon 自动匹配 */
    fun clearCustom(stationId: String, name: String) {
        runCatching {
            userFile(stationId)?.delete()
            bitmaps.remove(userKey(stationId))
            artworkBytesCache.remove(userKey(stationId))
            // 清掉自动图标的缓存，下次重新按台名匹配
            bitmaps.remove(name)
            artworkBytesCache.remove(name)
            iconFile(name)?.delete()
            missing.remove(name)
            missFile(name)?.delete()
            version++
        }
    }

    fun hasCustom(stationId: String): Boolean = userFile(stationId)?.exists() == true

    fun cachedBitmap(name: String, stationId: String? = null): Bitmap? {
        if (stationId != null) bitmaps.get(userKey(stationId))?.let { return it }
        return bitmaps.get(name)
    }

    /** 已加载台标的 320px JPEG（给 MediaMetadata 封面 / 通知 / 原子岛用）；自定义图标优先 */
    fun cachedArtworkBytes(name: String, stationId: String? = null): ByteArray? {
        if (stationId != null) artworkBytesCache[userKey(stationId)]?.let { return it }
        return artworkBytesCache[name]
    }

    private fun fetchBitmap(u: String): Bitmap? {
        // 连接 2.5s / 读 4s：尽量不长时间占住协程与并发名额
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(u).openConnection() as HttpURLConnection).apply {
                connectTimeout = 2500
                readTimeout = 4000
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

package com.chunlei.radio.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

/**
 * 电台台标统一入口（列表行 + 通知/原子岛封面都用它）：
 *  1) 官方台标优先（云听 yt- 按 ID 取目录预热直链 / 详情 broadcastLiveImg；喜马拉雅 xm- 取详情封面）——通常一次图片请求
 *  2) 未命中时走 fanmingming/live 广播图标库（radio/ 467 个，2 个镜像），按台名做多形态匹配（最多 4 种形态 × 2 镜像 = 8 次请求）
 *  3) 仍未命中时用云听按名兜底（仅非 yt-/xm- 台）与 Radio Browser 的 favicon 兜底
 *
 * 缓存与并发（参照 Coil / Glide 的分层设计）：
 *  - 内存：LruCache 约 48MB（只放 ≤320px 位图，约 120 张）；**正在显示的台标按引用计数保活**（类似 Glide ActiveResources），
 *    不被内存 LRU 淘汰，滚动回看不会闪白/重新解码；内存命中同步返回。
 *  - 磁盘：filesDir/station_icons/<md5(台名)>.jpg（320px JPEG），LRU 上限 64MB / 3000 个文件（每 32 次写入检查，按最近使用时间清理，用户自定义图标不参与）。
 *    **磁盘命中走独立 IO 并行，不经过网络并发闸门**（此前读盘和联网共用 Semaphore(6)，慢探测占满闸门时已缓存图标也要排队）。
 *  - 网络：只有每次图片下载才过 netLimit(Semaphore(4))（元数据请求、写盘、清理均在闸门外）；共享加载任务跑在应用级 scope
 *    （列表行滚出屏幕取消只是不再等待，不会使同 key 等待者失败或反复重来）；按目标尺寸降采样解码（inSampleSize + 归一到 ≤320px）。
 *  - 失败：无官方台标直链的台写 7 天磁盘 miss 标记；yt-/xm- 失败只在本会话记忆（一次网络抖动不锁一周）；fanmingming 镜像
 *    连续 2 次网络失败才熔断 10 分钟（5xx/429/超时算网络失败，404 视为镜像可达）。
 */
object StationIcon {
    /** 内存位图缓存：48MB（只放 ≤320px 位图，约 120 张；pinned 保活的位图不计入此容量） */
    private val bitmaps = object : LruCache<String, Bitmap>(48 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    /** 正在显示的台标（强引用保活，类似 Glide ActiveResources）；与 pins 一起由 [memLock] 保护 */
    private val active = ConcurrentHashMap<String, Bitmap>()
    /** 每个缓存键的保活计数（pin/unpin 成对，多行同名台共享） */
    private val pins = HashMap<String, Int>()
    private val memLock = Any()
    private val artworkBytesCache = ConcurrentHashMap<String, ByteArray>()
    private val missing = ConcurrentHashMap.newKeySet<String>()

    /** 仅图片下载的并发闸门（4 路）；元数据请求/磁盘 IO 不走这里 */
    private val netLimit = Semaphore(4)
    private val inflight = ConcurrentHashMap<String, CompletableDeferred<Bitmap?>>()

    /** 应用级共享加载作用域：调用方取消不影响共享任务与其他等待者 */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 图标库镜像熔断：连续网络失败 2 次后 10 分钟内不再尝试该镜像 */
    private val mirrorDownUntil = ConcurrentHashMap<String, Long>()
    private val mirrorFails = ConcurrentHashMap<String, Int>()
    private val diskWriteTick = AtomicInteger()

    @Volatile
    private var dir: File? = null

    /** 图标版本号（Compose 读取它触发列表台标重组；用户设置/清除自定义图标时自增） */
    var version by mutableIntStateOf(0)
        private set

    private fun userKey(id: String) = "user:" + id

    private fun userFile(stationId: String): File? = dir?.let { File(it, "user_" + md5(stationId) + ".jpg") }

    private const val MISS_TTL = 7L * 24 * 3600 * 1000
    private const val MAX_ICON_PX = 320
    private const val CONNECT_TIMEOUT_MS = 1500
    private const val READ_TIMEOUT_MS = 4000
    private const val MIRROR_COOLDOWN_MS = 10 * 60_000L
    private const val MAX_DISK_FILES = 3000
    private const val MAX_DISK_BYTES = 64L * 1024 * 1024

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

    private fun memoryGet(key: String): Bitmap? = synchronized(memLock) {
        active[key] ?: bitmaps.get(key)
    }

    /** 写入内存：若该键当前被列表行保活（pin 已登记、位图后到也生效），直接放 active，否则进 LRU */
    private fun memoryPut(key: String, bm: Bitmap) = synchronized(memLock) {
        if ((pins[key] ?: 0) > 0) active[key] = bm else bitmaps.put(key, bm)
    }

    /** 列表行进入屏幕时调用（可与位图加载并发/先于加载）；引用计数 +1 */
    fun pin(name: String, stationId: String?) {
        synchronized(memLock) {
            if (stationId != null) pinKey(userKey(stationId))
            pinKey(name)
        }
    }

    /** 列表行离开屏幕时调用；引用计数归零后位图交回内存 LRU */
    fun unpin(name: String, stationId: String?) {
        synchronized(memLock) {
            if (stationId != null) unpinKey(userKey(stationId))
            unpinKey(name)
        }
    }

    private fun pinKey(key: String) {
        pins[key] = (pins[key] ?: 0) + 1
        val bm = active[key] ?: bitmaps.get(key) ?: return
        if (active[key] == null) {
            active[key] = bm
            bitmaps.remove(key) // 移出 LRU（不计容量），改由 active 强引用持有
        }
    }

    private fun unpinKey(key: String) {
        val n = (pins[key] ?: 0) - 1
        if (n > 0) {
            pins[key] = n
            return
        }
        pins.remove(key)
        val bm = active.remove(key) ?: return
        bitmaps.put(key, bm)
    }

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
        // 最多 4 种形态（原先 10 种 × 4 镜像 = 40 次请求，慢探测会拖住整体）
        return out.toList().take(4)
    }

    private fun fanmingUrls(n: String): List<String> {
        val enc = URLEncoder.encode(n, "UTF-8").replace("+", "%20")
        val raw = "https://raw.githubusercontent.com/fanmingming/live/main/radio/$enc.png"
        return listOf(
            "https://gh-proxy.com/$raw",
            "https://ghproxy.net/$raw",
        )
    }

    private fun mirrorHost(u: String): String = runCatching { URL(u).host }.getOrDefault(u)

    private fun isMirrorDown(u: String): Boolean {
        val h = mirrorHost(u)
        val until = mirrorDownUntil[h] ?: return false
        if (System.currentTimeMillis() >= until) {
            mirrorDownUntil.remove(h, until)
            mirrorFails.remove(h)
            return false
        }
        return true
    }

    /** 镜像网络失败：连续 2 次才熔断 10 分钟（避免单次抖动误伤） */
    private fun onMirrorNetError(u: String) {
        val h = mirrorHost(u)
        val n = mirrorFails.merge(h, 1) { a, _ -> a + 1 } ?: 1
        if (n >= 2) {
            mirrorFails.remove(h)
            mirrorDownUntil[h] = System.currentTimeMillis() + MIRROR_COOLDOWN_MS
        }
    }

    private fun onMirrorReachable(u: String) {
        mirrorFails.remove(mirrorHost(u))
    }

    /** 同一个台（名+台 id）并发只下一次；任务在应用级 scope 执行，调用方取消不影响其他等待者 */
    suspend fun load(name: String, prov: String = "cn", stationId: String? = null): Bitmap? {
        if (stationId != null) memoryGet(userKey(stationId))?.let { return it } // 用户自定义优先
        memoryGet(name)?.let { return it }
        val key = (stationId ?: "") + "|" + name
        val def = CompletableDeferred<Bitmap?>()
        val prev = inflight.putIfAbsent(key, def)
        if (prev != null) return prev.await()
        try {
            appScope.launch {
                var res: Bitmap? = null
                try {
                    res = loadInternal(name, prov, stationId)
                } catch (_: Throwable) {
                    // 共享任务失败/取消：按无结果收尾，等待者不会被卡死
                } finally {
                    // 先完成再移除：避免中间窗口被新请求当成"无人加载"再发一轮
                    def.complete(res)
                    inflight.remove(key, def)
                }
            }
        } catch (_: Throwable) {
            def.complete(null)
            inflight.remove(key, def)
        }
        return def.await()
    }

    private suspend fun loadInternal(name: String, prov: String, stationId: String?): Bitmap? {
        // 0) 用户自定义图标（最高优先：文件存在即用，不再走自动图标库）
        if (stationId != null) {
            memoryGet(userKey(stationId))?.let { return it }
            val uf = userFile(stationId)
            if (uf != null && uf.exists() && uf.length() > 0) {
                val bm = withContext(Dispatchers.IO) {
                    runCatching {
                        val bytes = uf.readBytes()
                        if (bytes.isEmpty()) null
                        else decodeSampled(bytes, MAX_ICON_PX)?.let { normalizeIcon(it) }?.also { artworkBytesCache[userKey(stationId)] = bytes }
                    }.getOrNull()
                }
                if (bm != null) {
                    memoryPut(userKey(stationId), bm)
                    return bm
                }
            }
        }
        memoryGet(name)?.let { return it }

        // 1) 磁盘缓存命中（重启后不再联网）——独立 IO 并行，不经过网络并发闸门 → 已缓存台标直接秒出
        //    优先于内存 missing（防 LRU 淘汰后有图却被 missing 拦住）
        val diskHit: Bitmap? = withContext(Dispatchers.IO) {
            val f = iconFile(name)
            if (f != null && f.exists() && f.length() > 0) {
                val bytes = runCatching { f.readBytes() }.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    val bm = decodeSampled(bytes, MAX_ICON_PX)?.let { normalizeIcon(it) }
                    if (bm != null) {
                        artworkBytesCache[name] = bytes
                        runCatching { f.setLastModified(System.currentTimeMillis()) } // 最近使用时间（供磁盘 LRU 清理）
                        memoryPut(name, bm)
                        return@withContext bm
                    }
                }
            }
            null
        }
        if (diskHit != null) return diskHit
        if (name in missing) return null
        // 2) 7 天内的未命中标记
        val miss = missFile(name)
        if (miss != null && miss.exists() && System.currentTimeMillis() - miss.lastModified() < MISS_TTL) {
            missing.add(name)
            return null
        }

        // 3) 联网解析（仅每张图片下载走 netLimit(4)；元数据请求/写盘在闸门外）
        val fetched = resolveNetwork(name, prov, stationId)
        if (fetched != null) {
            cache(name, fetched)
            return fetched
        }
        // 4) 记未命中：内存避免本次会话重复请求；磁盘 7 天标记只给没有官方台标直链的台
        //    （yt-/xm- 图标可能只是当下网络抖动没拉到，不能一锁 7 天导致图标长期缺）
        if (missing.size > 3000) missing.clear()
        missing.add(name)
        val isXm = stationId?.startsWith("xm-") == true
        val ytId = stationId?.takeIf { it.startsWith("yt-") }?.removePrefix("yt-")
        if (ytId == null && !isXm) {
            runCatching { miss?.let { File(it.path).also { m -> if (m.exists()) m.setLastModified(System.currentTimeMillis()) else m.createNewFile() } } }
        }
        return null
    }

    /** 联网解析出台标位图（未命中返回 null）；运行在应用级 IO 作用域中 */
    private suspend fun resolveNetwork(name: String, prov: String, stationId: String?): Bitmap? {
        // 3.1) 官方台标优先（云听 yt- 按 ID / 喜马拉雅 xm- 按详情封面）：目录预热直链或详情图，通常一次图片请求即可。
        //      不能先跑 fanmingming 图标库：镜像不可达时每台要等数十次超时，还会被记 7 天未命中 → 图标慢且缺
        val isXm = stationId?.startsWith("xm-") == true
        val ytId = stationId?.takeIf { it.startsWith("yt-") }?.removePrefix("yt-")
        val xmId = if (isXm) stationId?.removePrefix("xm-") else null
        if (ytId != null || xmId != null) {
            runCatching {
                val official = if (ytId != null) YunTingApi.logoForId(ytId) else XimalayaApi.logoForId(xmId!!)
                if (!official.isNullOrBlank()) {
                    val r = fetchImage(official)
                    if (r is FetchResult.Ok) return r.bitmap
                    // 预热直链（目录 image）可能已过期：仅云听可按 ID 强制重取详情 broadcastLiveImg（喜马拉雅详情无 force 参数）
                    if (ytId != null) {
                        YunTingApi.invalidateLogo(ytId)
                        val fresh = runCatching { YunTingApi.logoForId(ytId, force = true) }.getOrNull()
                        if (!fresh.isNullOrBlank() && fresh != official) {
                            val r2 = fetchImage(fresh)
                            if (r2 is FetchResult.Ok) return r2.bitmap
                        }
                    }
                }
            }
        }
        // 3.2) fanmingming 图标库（按台名多形态匹配；官方台标未命中才走；镜像连续失败 2 次熔断 10 分钟）
        for (n in candidateNames(name)) {
            coroutineContext.ensureActive()
            for (u in fanmingUrls(n)) {
                if (isMirrorDown(u)) continue
                when (val r = fetchImage(u)) {
                    is FetchResult.Ok -> {
                        onMirrorReachable(u)
                        return r.bitmap
                    }
                    FetchResult.NotFound -> onMirrorReachable(u)
                    FetchResult.NetError -> onMirrorNetError(u)
                }
            }
        }
        // 3.3) 云听按名兜底（仅非 yt-/xm- 台：yt- 已按 ID 直取、xm- 已走详情封面，按台名匹配会误用同名台台标）
        if (ytId == null && xmId == null) {
            val ytLogo = runCatching { YunTingApi.logoFor(name) }.getOrNull()
            if (!ytLogo.isNullOrBlank()) {
                val r = fetchImage(ytLogo)
                if (r is FetchResult.Ok) return r.bitmap
            }
        }
        // 3.4) Radio Browser favicon 兜底（最后的自动兜底）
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
            val r = fetchImage(fav)
            if (r is FetchResult.Ok) return r.bitmap
        }
        return null
    }

    private fun jpegArtwork(bm: Bitmap): ByteArray? = runCatching {
        val max = MAX_ICON_PX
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

    /** 磁盘缓存 LRU 上限清理：每写入 32 次检查一次；只清理自动台标，用户自定义图标（user_*.jpg）不动 */
    private fun trimDiskIfNeeded() {
        if ((diskWriteTick.incrementAndGet() and 31) != 0) return
        runCatching {
            val d = dir ?: return@runCatching
            val files = d.listFiles()?.filter { it.isFile && it.name.endsWith(".jpg") && !it.name.startsWith("user_") } ?: return@runCatching
            var total = files.sumOf { it.length() }
            var count = files.size
            if (count <= MAX_DISK_FILES && total <= MAX_DISK_BYTES) return@runCatching
            for (f in files.sortedBy { it.lastModified() }) {
                if (count <= MAX_DISK_FILES && total <= MAX_DISK_BYTES) break
                val len = f.length()
                if (runCatching { f.delete() }.getOrDefault(false)) {
                    total -= len
                    count--
                }
            }
        }
    }

    private fun cache(name: String, bm: Bitmap) {
        if (artworkBytesCache.size > 1500) {
            // 只清自动台标的字节缓存，保留用户自定义图标（user:*）
            val itr = artworkBytesCache.keys.iterator()
            while (itr.hasNext()) {
                val k = itr.next()
                if (!k.startsWith("user:")) artworkBytesCache.remove(k)
            }
        }
        missing.remove(name)
        memoryPut(name, bm)
        runCatching {
            val jpg = jpegArtwork(bm) ?: return@runCatching
            artworkBytesCache[name] = jpg
            writeAtomically(iconFile(name), jpg)
            runCatching { missFile(name)?.delete() }
            trimDiskIfNeeded()
        }
    }

    /** 用户手动设置电台图标（本地图片 / 网络图片均可）：320px JPEG 写入 user_<md5(id)>.jpg 并立即生效；不改动/不回收传入的位图 */
    fun setCustom(stationId: String, name: String, bm: Bitmap) {
        runCatching {
            val small = downscaleCopy(bm)
            val jpg = jpegArtwork(small) ?: return@runCatching
            artworkBytesCache[userKey(stationId)] = jpg
            memoryPut(userKey(stationId), small)
            version++
            runCatching { writeAtomically(userFile(stationId), jpg) }
        }
    }

    /** 恢复自动台标：删除用户自定义图标，回到官方台标 / fanmingming 图标库 / RB favicon 自动匹配 */
    fun clearCustom(stationId: String, name: String) {
        runCatching {
            userFile(stationId)?.delete()
            synchronized(memLock) {
                active.remove(userKey(stationId))
                active.remove(name)
                bitmaps.remove(userKey(stationId))
                bitmaps.remove(name)
            }
            artworkBytesCache.remove(userKey(stationId))
            artworkBytesCache.remove(name)
            iconFile(name)?.delete()
            missing.remove(name)
            missFile(name)?.delete()
            version++
        }
    }

    fun hasCustom(stationId: String): Boolean = userFile(stationId)?.exists() == true

    fun cachedBitmap(name: String, stationId: String? = null): Bitmap? {
        if (stationId != null) memoryGet(userKey(stationId))?.let { return it }
        return memoryGet(name)
    }

    /** 已加载台标的 320px JPEG（给 MediaMetadata 封面 / 通知 / 原子岛用）；自定义图标优先 */
    fun cachedArtworkBytes(name: String, stationId: String? = null): ByteArray? {
        if (stationId != null) artworkBytesCache[userKey(stationId)]?.let { return it }
        return artworkBytesCache[name]
    }

    private sealed class FetchResult {
        class Ok(val bitmap: Bitmap) : FetchResult()
        object NotFound : FetchResult()
        object NetError : FetchResult()
    }

    /** 图片下载：仅这里占用网络并发闸门（4 路），其它步骤不占 */
    private suspend fun fetchImage(u: String): FetchResult = netLimit.withPermit { fetchImageRaw(u) }

    private fun fetchImageRaw(u: String): FetchResult {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(u).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "ChunleiRadio/1.0 (Android)")
            }
            val code = conn.responseCode
            if (code == 429 || code >= 500) {
                // 镜像/源站临时故障：算网络失败，参与镜像熔断
                FetchResult.NetError
            } else if (code != 200 || !conn.contentType.orEmpty().startsWith("image")) {
                FetchResult.NotFound
            } else {
                val bytes = conn.inputStream.use { it.readBytes() }
                val bm = decodeSampled(bytes, MAX_ICON_PX)?.let { normalizeIcon(it) }
                if (bm != null) FetchResult.Ok(bm) else FetchResult.NotFound
            }
        } catch (e: Exception) {
            FetchResult.NetError
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /** 复制一份并按 ≤ maxPx 缩小（不回收传入的位图，调用方可能还持有它） */
    private fun downscaleCopy(bm: Bitmap): Bitmap {
        val w = bm.width
        val h = bm.height
        val m = maxOf(w, h)
        if (m <= 0 || m <= MAX_ICON_PX) return bm
        return runCatching {
            val s = MAX_ICON_PX.toFloat() / m
            Bitmap.createScaledBitmap(bm, (w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1), true)
        }.getOrDefault(bm)
    }

    /** 降到 ≤ maxPx（内存里统一只放 320px 级位图，保证 48MB 容量估算稳定）；入参为刚解码的临时位图，缩小时回收它 */
    private fun normalizeIcon(bm: Bitmap): Bitmap {
        val out = downscaleCopy(bm)
        if (out !== bm) {
            runCatching { bm.recycle() }
        }
        return out
    }

    /** 按目标像素降采样解码（inSampleSize 取 2 的幂，解码结果对大于 maxPx 的图落在 [maxPx, 2*maxPx)，小图保持原尺寸），避免官方大图整张解码 */
    private fun decodeSampled(bytes: ByteArray, maxPx: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        var sample = 1
        while (maxOf(w, h) / (sample * 2) >= maxPx) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
    }
}

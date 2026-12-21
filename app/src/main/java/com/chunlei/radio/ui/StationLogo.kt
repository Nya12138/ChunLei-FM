package com.chunlei.radio.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * 电台台标美化：使用 fanmingming/live 的广播图标库（radio/ 目录 467 个台标）。
 * 图标地址：https://raw.githubusercontent.com/fanmingming/live/main/radio/{台名}.png
 * 国内 raw.githubusercontent 不通 → 走 gh-proxy.com / ghproxy.net 镜像；
 * 成功位图进 LruCache（上限约 20MB），失败名单缓存避免重复请求；并发限制 6。
 */
object StationLogo {
    private val bitmaps = object : android.util.LruCache<String, Bitmap>(20 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val missing = Collections.synchronizedSet(HashSet<String>())
    private val limit = Semaphore(6)

    private fun candidateNames(name: String): List<String> {
        val raw = name.trim()
        val stripped = raw.replace("（HLS）", "").replace("(HLS)", "").replace(" ", "").trim()
        return listOf(raw, stripped).filter { it.isNotEmpty() }.distinct()
    }

    private fun urls(n: String): List<String> {
        val enc = URLEncoder.encode(n, "UTF-8").replace("+", "%20")
        val raw = "https://raw.githubusercontent.com/fanmingming/live/main/radio/$enc.png"
        return listOf(
            "https://gh-proxy.com/$raw",
            "https://ghproxy.net/$raw",
        )
    }

    suspend fun load(name: String): Bitmap? {
        bitmaps.get(name)?.let { return it }
        if (name in missing) return null
        return withContext(Dispatchers.IO) {
            limit.withPermit {
                for (n in candidateNames(name)) {
                    for (u in urls(n)) {
                        val bm = runCatching { fetch(u) }.getOrNull()
                        if (bm != null) {
                            bitmaps.put(name, bm)
                            return@withPermit bm
                        }
                    }
                }
                missing.add(name)
                null
            }
        }
    }

    private fun fetch(u: String): Bitmap? {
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

/** Compose 里按台名异步取台标（取不到返回 null，调用方回退到原样式） */
@Composable
fun rememberStationLogo(name: String): Bitmap? {
    val bmp by produceState<Bitmap?>(initialValue = null, name) {
        value = StationLogo.load(name)
    }
    return bmp
}

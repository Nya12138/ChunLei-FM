package com.chunlei.radio.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * 云听官方签名网关目录（ytmsout.radio.cn）：补 fanmingming/live radio.m3u 的 699 台之不足。
 *
 * 实测 2026-12-22：32 省 × categoryId=0（全部）= 32 请求（并发 ~1-2s），按 contentId 去重 1228 台，
 * 与 m3u 699 台重合 584、网关独有 644（多为河北/山东/河南等地市台），其中 1227 台带直播流。
 *
 * 签名：GET 参数按 key 升序拼 "k=v&k=v"，再拼 "&timestamp=毫秒&key=<固定密钥>"，MD5 大写写入 header sign；
 * 无参数接口签名串为 "timestamp=...&key=..."（无前导 &）。header 另带 equipmentId=0000 / platformCode=WEB / Referer。
 */
object YunTingCatalog {
    private const val HOST = "https://ytmsout.radio.cn"
    private const val KEY = "f0fc4c668392f9f9a447e48584c214ee"
    private const val TTL = 24L * 3600 * 1000

    data class Entry(val id: String, val name: String, val province: String, val subtitle: String, val image: String)

    @Volatile
    private var cache: List<Entry> = emptyList()
    @Volatile
    private var cacheAt = 0L
    private val mutex = Mutex()
    private var cacheDir: File? = null

    fun init(ctx: Context) {
        if (cacheDir == null) {
            runCatching { cacheDir = File(ctx.applicationContext.cacheDir, "yunting").apply { mkdirs() } }
        }
    }

    private fun cacheFile(): File? = cacheDir?.let { File(it, "catalog.json") }

    /** 全量目录（去重，带磁盘缓存 24h；失败返回空，由调用方回退 m3u 699） */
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
            val provinces = jsonArray("/web/appProvince/list/all", emptyMap()) ?: return@withLock emptyList()
            val provs = ArrayList<Pair<String, Int>>()
            for (i in 0 until provinces.length()) {
                val o = provinces.optJSONObject(i) ?: continue
                provs.add(o.optString("provinceName") to o.optInt("provinceCode"))
            }
            // 实测：categoryId=0（全部）单请求即返回该省所有台，32 省共 32 请求即可覆盖全量 1228 台
            // （无需 ×11 分类的 352 请求），6 路并发约 1~2s，取消友好、失败面小。
            val rowsPerProvince = coroutineScope {
                provs.map { (pn, pc) ->
                    async(Dispatchers.IO) {
                        val arr = jsonArray("/web/appBroadcast/list", mapOf("provinceCode" to pc.toString(), "categoryId" to "0"))
                            ?: return@async emptyList()
                        val rows = ArrayList<Entry>()
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val id = o.optString("contentId").trim()
                            val name = o.optString("title").trim()
                            if (id.isEmpty() || name.isEmpty()) continue
                            rows.add(Entry(id, name, pn, o.optString("subtitle").trim(), o.optString("image").trim()))
                        }
                        rows
                    }
                }.awaitAll()
            }
            val byId = LinkedHashMap<String, Entry>()
            for (rows in rowsPerProvince) for (e in rows) byId.putIfAbsent(e.id, e)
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

    private fun jsonArray(path: String, params: Map<String, String>): org.json.JSONArray? {
        val ts = System.currentTimeMillis().toString()
        val ps = params.toSortedMap().entries.joinToString("&") { "${it.key}=${it.value}" }
        val signStr = (if (ps.isEmpty()) "" else "$ps&") + "timestamp=$ts&key=$KEY"
        val sign = MessageDigest.getInstance("MD5").digest(signStr.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02X".format(it.toInt() and 0xFF) }
        val url = HOST + path + if (params.isEmpty()) "" else "?" + params.toSortedMap().entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 15000
                instanceFollowRedirects = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("equipmentId", "0000")
                setRequestProperty("platformCode", "WEB")
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
                setRequestProperty("Referer", "https://www.radio.cn/")
                setRequestProperty("timestamp", ts)
                setRequestProperty("sign", sign)
            }
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.use { it.bufferedReader(Charsets.UTF_8).readText() }
            val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
            if (root.optInt("code", -1) != 0) return null
            return root.optJSONArray("data")
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun serialize(list: List<Entry>): String = buildString {
        for (e in list) {
            append(e.id).append('\u0001').append(e.name).append('\u0001').append(e.province)
                .append('\u0001').append(e.subtitle).append('\u0001').append(e.image).append('\n')
        }
    }

    private fun parse(text: String): List<Entry> = text.lineSequence().mapNotNull { line ->
        val p = line.split('\u0001')
        if (p.size >= 3 && p[0].isNotBlank()) Entry(p[0], p[1], p[2], p.getOrNull(3).orEmpty(), p.getOrNull(4).orEmpty()) else null
    }.toList()

}

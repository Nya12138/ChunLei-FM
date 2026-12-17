package com.chunlei.radio.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * 流链接本地库（「第一次播放才取链接，取到存本地」）。
 *
 * 目录里的 4 万多台只有名称，没有链接。按你的要求：
 *   1. 第一次播放某台 → 才去 RoamDial `/api/stations/{id}` 取该台的真实流地址；
 *   2. 取到后立刻写入本地（追加式 TSV，App 私有目录）；
 *   3. 之后播放直接用本地链接，不再联网；
 *   4. 「更新电台」只刷新名称清单，**不会动这里已存的链接**。
 *
 * 记录里同时保留取链接的时间，便于界面显示「链接已缓存」。
 */
object StreamStore {

    data class Entry(val url: String, val alts: List<String>, val at: Long, val codec: String = "", val br: Int = 0)

    private const val FILE_NAME = "rd_streams.tsv"

    private val map = HashMap<String, Entry>()

    @Volatile
    private var loaded = false

    private fun file(ctx: Context) = File(ctx.filesDir, FILE_NAME)

    fun load(ctx: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val f = file(ctx)
            if (f.exists()) {
                runCatching {
                    f.bufferedReader().useLines { seq ->
                        seq.forEach { line ->
                            if (line.isBlank()) return@forEach
                            val p = line.split('\t')
                            if (p.size < 4) return@forEach
                            val id = p[0]
                            val url = p[1]
                            if (url.startsWith("http")) {
                                map[id] = Entry(
                                    url = url,
                                    alts = p[2].split(' ').filter { it.startsWith("http") },
                                    at = p[3].toLongOrNull() ?: 0L,
                                    codec = p.getOrNull(4).orEmpty(),
                                    br = p.getOrNull(5)?.toIntOrNull() ?: 0,
                                )
                            }
                        }
                    }
                }
            }
            loaded = true
        }
    }

    fun get(ctx: Context, id: String): Entry? {
        load(ctx)
        return synchronized(map) { map[id] }
    }

    fun has(ctx: Context, id: String): Boolean = get(ctx, id) != null

    fun count(ctx: Context): Int {
        load(ctx)
        return synchronized(map) { map.size }
    }

    private fun append(ctx: Context, id: String, e: Entry) {
        runCatching {
            file(ctx).appendText(
                buildString {
                    append(id).append('\t')
                    append(e.url).append('\t')
                    append(e.alts.joinToString(" ")).append('\t')
                    append(e.at).append('\t')
                    append(e.codec).append('\t')
                    append(e.br).append('\n')
                }
            )
        }
    }

    /**
     * 取该台的流链接：**先看本地**，没有才去 RoamDial 取并写入本地。
     * @return 线路候选（主线路在前）；失败返回空
     */
    suspend fun resolve(ctx: Context, gs: GlobalStation): List<String> = withContext(Dispatchers.IO) {
        val key = gs.source + ":" + gs.id
        get(ctx, key)?.let { return@withContext (listOf(it.url) + it.alts).distinct() }

        // 名称清单 / 备用源结果已自带链接：直接入库
        if (gs.urlResolved.startsWith("http")) {
            val e = Entry(gs.urlResolved, emptyList(), System.currentTimeMillis(), gs.codec, gs.bitrate)
            synchronized(map) { map[key] = e }
            append(ctx, key, e)
            return@withContext listOf(gs.urlResolved)
        }

        if (gs.source != "rd") return@withContext emptyList()
        val streams = runCatching { RoamDialApi.streams(gs.id) }.getOrNull().orEmpty()
            .filter { it.url.startsWith("http://") || it.url.startsWith("https://") }
            .sortedWith(
                compareBy<GlobalStream>(
                    { if (it.ok) 0 else 1 },
                    { if (it.https) 0 else 1 },
                    { if (it.hls) 1 else 0 },
                    { -it.br },
                )
            )
        if (streams.isEmpty()) return@withContext emptyList()
        val first = streams.first()
        val e = Entry(
            url = first.url,
            alts = streams.drop(1).map { it.url }.distinct().take(3),
            at = System.currentTimeMillis(),
            codec = first.codec,
            br = first.br,
        )
        synchronized(map) { map[key] = e }
        append(ctx, key, e)
        (listOf(e.url) + e.alts).distinct()
    }

    /**
     * 国内台（内置库）取链接：按台名去 RoamDial 查一次，命中就存本地。
     * 未命中/失败返回 null（调用方继续用内置地址）。
     */
    suspend fun resolveLegacy(ctx: Context, key: String, st: Station): Entry? = withContext(Dispatchers.IO) {
        get(ctx, key)?.let { return@withContext it }
        val country = when {
            st.prov == "cn" -> "CN"
            st.prov.length == 2 -> st.prov.uppercase(Locale.US)
            else -> ""
        }
        val list = runCatching { RoamDialApi.search(st.name, country, "", "", "", 8) }.getOrNull()
            ?: runCatching { RoamDialApi.search(st.name, "", "", "", "", 8) }.getOrNull()
            ?: return@withContext null
        if (list.isEmpty()) return@withContext null
        val best = list.maxByOrNull { nameScore(st.name, it.name) } ?: return@withContext null
        if (nameScore(st.name, best.name) < 40) return@withContext null
        val streams = runCatching { RoamDialApi.streams(best.id) }.getOrNull().orEmpty()
            .filter { it.url.startsWith("http") }
            .sortedWith(compareBy<GlobalStream>({ if (it.ok) 0 else 1 }, { if (it.https) 0 else 1 }, { -it.br }))
        if (streams.isEmpty()) return@withContext null
        val e = Entry(
            url = streams.first().url,
            alts = streams.drop(1).map { it.url }.distinct().take(3),
            at = System.currentTimeMillis(),
            codec = streams.first().codec,
            br = streams.first().br,
        )
        synchronized(map) { map[key] = e }
        append(ctx, key, e)
        e
    }

    /** 台名相似度：去括号 / 去频率 / 去通用词后比较 */
    private fun nameScore(a: String, b: String): Int {
        fun n(raw: String): String {
            var s = raw.lowercase(Locale.US)
            s = s.replace(Regex("[\\(（\\[【][^\\)）\\]】]*[\\)）\\]】]"), "")
            s = s.replace(Regex("(fm|am)\\s*\\d+(\\.\\d+)?", RegexOption.IGNORE_CASE), "")
            s = s.replace(Regex("\\b(cnr|cnr-?\\d+|radio|fm|am|hls|hd|live|在线|广播|电台|频率)\\b"), "")
            return s.replace(Regex("[\\s\\-_·・,，.。:：/\\\\|]+"), "").trim()
        }
        val x = n(a)
        val y = n(b)
        if (x.isEmpty() || y.isEmpty()) return 0
        if (x == y) return 100
        if (y.contains(x) || x.contains(y)) return 70 - kotlin.math.abs(x.length - y.length).coerceAtMost(20)
        return 0
    }

    /** 清空本地流链接（管理页「清除已缓存链接」用） */
    fun clearAll(ctx: Context) {
        synchronized(map) { map.clear() }
        runCatching { file(ctx).delete() }
        loaded = true
    }

    fun fmtTime(ms: Long): String {
        if (ms <= 0) return "—"
        return java.text.SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(java.util.Date(ms))
    }
}

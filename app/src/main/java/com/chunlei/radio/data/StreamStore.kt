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

    fun isEmpty(): Boolean = map.isEmpty()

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
     *
     * 内置库的台名常带地名前缀，如「吉林长春·长春城市生活广播 (先锋1063)」，
     * 主源里只叫「长春城市生活广播」，所以先按全名查，查不到再用**核心名**多轮重试。
     */
    suspend fun resolveLegacy(ctx: Context, key: String, st: Station): Entry? = withContext(Dispatchers.IO) {
        get(ctx, key)?.let { return@withContext it }
        val country = when {
            st.prov == "cn" -> "CN"
            st.prov.length == 2 -> st.prov.uppercase(Locale.US)
            else -> ""
        }
        val tried = LinkedHashSet<String>()
        tried.add(st.name)
        coreName(st.name)?.let { tried.add(it) }
        // 去掉括号补充说明后再试一轮
        stripParen(st.name).let { if (it.isNotBlank() && it != st.name) tried.add(it) }

        for (candidate in tried) {
            val list = runCatching { RoamDialApi.search(candidate, country, "", "", "", 10) }.getOrNull()
                ?: runCatching { RoamDialApi.search(candidate, "", "", "", "", 10) }.getOrNull()
                ?: continue
            if (list.isEmpty()) continue
            val best = list.maxByOrNull { nameScore(st.name, it.name) } ?: continue
            if (nameScore(st.name, best.name) < 30) continue
            val streams = runCatching { RoamDialApi.streams(best.id) }.getOrNull().orEmpty()
                .filter { it.url.startsWith("http") }
                .sortedWith(compareBy<GlobalStream>({ if (it.ok) 0 else 1 }, { if (it.https) 0 else 1 }, { -it.br }))
            if (streams.isEmpty()) continue
            val e = Entry(
                url = streams.first().url,
                alts = streams.drop(1).map { it.url }.distinct().take(3),
                at = System.currentTimeMillis(),
                codec = streams.first().codec,
                br = streams.first().br,
            )
            synchronized(map) { map[key] = e }
            append(ctx, key, e)
            return@withContext e
        }
        null
    }

    /** 去掉地名前缀：「吉林长春·长春城市生活广播」→「长春城市生活广播」 */
    private fun coreName(raw: String): String? {
        val noParen = stripParen(raw)
        // 中文间隔号 · 前面通常是「省·市」级前缀
        val idx = noParen.indexOf('·')
        if (idx in 1 until noParen.length - 1) {
            val after = noParen.substring(idx + 1).trim()
            if (after.length >= 3) return after
        }
        // 「吉林长春」这类省+市连写：取后 2-6 个字作为市名再拼上剩余部分
        return null
    }

    /** 去掉括号补充说明 */
    private fun stripParen(raw: String): String =
        raw.replace(Regex("[\\(（\\[【][^\\)）\\]】]*[\\)）\\]】]"), "").trim()

    /** 台名相似度：去括号 / 去频率 / 去通用词后比较 */
    private fun nameScore(a: String, b: String): Int {
        fun n(raw: String): String {
            var s = stripParen(raw).lowercase(Locale.US)
            s = s.replace(Regex("(fm|am)\\s*\\d+(\\.\\d+)?", RegexOption.IGNORE_CASE), "")
            s = s.replace(Regex("\\b(cnr|cnr-?\\d+|radio|fm|am|hls|hd|live|在线|广播|电台|频率)\\b"), "")
            s = s.replace(Regex("[\\s\\-·・,，.。:：/\\\\|]+"), "").trim()
            return s
        }
        val x = n(a)
        val y = n(b)
        if (x.isEmpty() || y.isEmpty()) return 0
        if (x == y) return 100
        if (y.contains(x) || x.contains(y)) {
            return 70 - kotlin.math.abs(x.length - y.length).coerceAtMost(20)
        }
        // 去掉前缀后仍包含也算（「吉林长春长春城市生活广播」含「长春城市生活广播」）
        val cy = coreName(a)?.let { n(it) }.orEmpty()
        if (cy.isNotEmpty() && (n(b).contains(cy) || cy.contains(n(b)))) {
            return 75 - kotlin.math.abs(cy.length - n(b).length).coerceAtMost(20)
        }
        // 反向：本地名被主源名包含的部分够长也算
        if (x.length >= 3 && y.length >= 3) {
            val common = longestCommon(x, y)
            if (common >= 4) return 40 + common
        }
        return 0
    }

    /** 最长公共子串长度 */
    private fun longestCommon(a: String, b: String): Int {
        if (a.isEmpty() || b.isEmpty()) return 0
        val dp = IntArray(b.length + 1)
        var best = 0
        for (i in 1..a.length) {
            var prev = 0
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = if (a[i - 1] == b[j - 1]) prev + 1 else 0
                if (dp[j] > best) best = dp[j]
                prev = tmp
            }
        }
        return best
    }

    /** 直接写入一条链接（换源/手动配置后调用，之后播放直接用） */
    fun put(ctx: Context, key: String, url: String, alts: List<String> = emptyList()) {
        if (!url.startsWith("http")) return
        load(ctx)
        val e = Entry(
            url = url,
            alts = alts.filter { it.startsWith("http") && it != url }.distinct().take(3),
            at = System.currentTimeMillis(),
        )
        synchronized(map) { map[key] = e }
        append(ctx, key, e)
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

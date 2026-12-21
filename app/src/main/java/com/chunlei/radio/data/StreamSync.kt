package com.chunlei.radio.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * 线路同步（数据源：主源 RoamDial）—— **手动触发 + 本地保存**。
 *
 * 内置 719 台的流地址是采集时的快照，广播机构换 CDN / 换 m3u8 后就会失效。
 * 用户手动点「同步线路」时，按台名去 RoamDial 查它的最新 streams，把结果**写入本地存储**：
 *   - 之后播放只读本地（不联网、不拖慢起播）
 *   - 想要更新的地址时，再手动同步一次即可
 *
 * 写入方式（全部可通过「恢复初始」还原）：
 *   - 内置台 → 写进 RadioStore 的本地覆盖（Override），标记 synced = true，与手工「重新配置」分开记账
 *   - 自定义台 → 直接更新自定义项的主线路 / 备用线路
 *
 * 约束：用户手动「改源」过的台（edited && !synced）不覆盖；全球台（g- 前缀）本就走实时线路，不参与。
 */
object StreamSync {

    /** 单台同步的并发上限：RoamDial 对密集请求会限流 */
    private const val CONCURRENCY = 2

    data class Result(
        val total: Int = 0,
        val synced: Int = 0,
        val unchanged: Int = 0,
        val skipped: Int = 0,
        val failed: Int = 0,
        val updated: List<String> = emptyList(),
        val message: String = "",
    )

    private fun norm(raw: String): String {
        var s = raw.lowercase(Locale.US)
        // 去掉括号补充说明：（HLS）、(128k)、【…】
        s = s.replace(Regex("[\\(（\\[【][^\\)）\\]】]*[\\)）\\]】]"), "")
        s = s.replace(Regex("(fm|am)\\s*\\d+(\\.\\d+)?", RegexOption.IGNORE_CASE), "")
        s = s.replace(Regex("\\b(cnr|cnr-?\\d+|radio|fm|am|hls|hd|live|在线|广播|电台|频率)\\b"), "")
        s = s.replace(Regex("[\\s\\-_·・,，.。:：/\\\\|]+"), "")
        return s.trim()
    }

    /** 台名相似度：完全相同 100 > 互相包含 > 不匹配 0 */
    private fun score(localName: String, remoteName: String): Int {
        val a = norm(localName)
        val b = norm(remoteName)
        if (a.isEmpty() || b.isEmpty()) return 0
        if (a == b) return 100
        if (b.contains(a) || a.contains(b)) {
            return 70 - kotlin.math.abs(a.length - b.length).coerceAtMost(20)
        }
        return 0
    }

    /** 去 RoamDial 查这一台的最新线路；返回 (RoamDial 台名, 线路列表)，查不到返回 null */
    private suspend fun lookup(st: Station): Pair<String, List<String>>? {
        val country = when {
            st.prov == "cn" -> "CN"
            st.prov.length == 2 -> st.prov.uppercase(Locale.US)
            else -> ""
        }
        val list = runCatching { RoamDialApi.search(st.name, country, "", "", "", 8) }.getOrNull()
            ?: runCatching { RoamDialApi.search(st.name, "", "", "", "", 8) }.getOrNull()
            ?: return null
        if (list.isEmpty()) return null
        val best = list.maxByOrNull { score(st.name, it.name) } ?: return null
        if (score(st.name, best.name) < 40) return null
        val urls = runCatching { RoamDialApi.streams(best.id) }.getOrNull().orEmpty()
            .filter { it.url.startsWith("http://") || it.url.startsWith("https://") }
            .sortedWith(
                compareBy<GlobalStream>(
                    { if (it.ok) 0 else 1 },
                    { if (it.https) 0 else 1 },
                    { if (it.hls) 1 else 0 },
                    { -it.br },
                )
            )
            .map { it.url }
            .distinct()
            .take(16)
        if (urls.isEmpty()) return null
        return best.name to urls
    }

    /**
     * 同步一批电台并把结果写入本地（store）。
     * @param targets 要同步的台（一般是当前可见的电台）
     * @param onProgress 进度回调（已完成数 / 总数 / 当前台名 / 已更新数）
     */
    suspend fun syncAll(
        store: RadioStore,
        targets: List<Station>,
        onProgress: (done: Int, total: Int, current: String, updated: Int) -> Unit = { _, _, _, _ -> },
        cancelled: () -> Boolean = { false },
    ): Result = withContext(Dispatchers.IO) {
        val todo = targets.filter { !it.id.startsWith("g-") && (!it.edited || store.overrides[it.id]?.synced == true) }
        val skipped = targets.size - todo.size
        if (todo.isEmpty()) {
            return@withContext Result(total = targets.size, skipped = skipped, message = "没有可同步的电台（都是你手动配置过的）")
        }
        val sem = Semaphore(CONCURRENCY)
        var done = 0
        var updated = 0
        val names = ArrayList<String>()
        val now = System.currentTimeMillis()

        coroutineScope {
            todo.map { st ->
                async {
                    sem.withPermit {
                        if (cancelled()) return@withPermit
                        val r = runCatching { lookup(st) }.getOrNull()
                        if (r != null) {
                            val (rdName, urls) = r
                            val clean = urls.filter { it.isNotBlank() }.distinct()
                            val changed = writeBack(store, st, clean.first(), clean.drop(1), now, rdName)
                            if (changed) synchronized(names) {
                                updated++
                                names.add(st.name)
                            }
                        }
                        synchronized(names) {
                            done++
                            val d = done
                            val u = updated
                            onProgress(d, todo.size, st.name, u)
                        }
                    }
                }
            }.awaitAll()
        }
        store.save()
        val failed = todo.size - updated
        Result(
            total = targets.size,
            synced = updated,
            unchanged = 0,
            skipped = skipped,
            failed = failed,
            updated = names,
            message = (if (cancelled()) "已停止，本次" else "已") +
                "同步 ${updated} 台线路并保存到本地" +
                if (skipped > 0) "（${skipped} 台为你手动配置，已跳过）" else "",
        )
    }

    /** 同步单个电台并写入本地 */
    suspend fun syncOne(store: RadioStore, st: Station): String = withContext(Dispatchers.IO) {
        if (st.id.startsWith("g-")) return@withContext "全球电台实时取流，无需同步"
        val r = runCatching { lookup(st) }.getOrNull()
            ?: return@withContext "未能在 RoamDial 找到「${st.name}」的可用线路"
        val (rdName, urls) = r
        val clean = urls.distinct()
        val changed = writeBack(store, st, clean.first(), clean.drop(1), System.currentTimeMillis(), rdName)
        store.save()
        if (changed) "已获取 ${clean.size} 个源并保存（主源：${clean.first().take(48)}）"
        else "已获取 ${clean.size} 个源，与本地一致（已是最新）"
    }

    /**
     * 把同步到的线路写回本地存储。
     * @return 是否真的发生了变化（地址与现有不同）
     */
    private fun writeBack(
        store: RadioStore, st: Station, url: String, alts: List<String>, at: Long, rdName: String,
    ): Boolean {
        if (url.isBlank()) return false
        if (st.custom) {
            val i = store.custom.indexOfFirst { it.id == st.id }
            if (i < 0) return false
            val cur = store.custom[i]
            if (cur.url == url && cur.alts == alts) {
                store.custom[i] = cur.copy(syncAt = at, syncFrom = rdName)
                return false
            }
            store.custom[i] = cur.copy(url = url, alts = alts, syncAt = at, syncFrom = rdName)
            return true
        }
        val prev = store.overrides[st.id]
        if (prev?.synced == true && prev.url == url && prev.alts == alts) {
            store.overrides[st.id] = prev.copy(syncAt = at, syncFrom = rdName)
            return false
        }
        store.overrides[st.id] = Override(
            url = url,
            alts = alts,
            name = prev?.name,
            cat = prev?.cat,
            freq = prev?.freq,
            synced = true,
            syncAt = at,
            syncFrom = rdName,
        )
        return true
    }

    /** 上次同步时间（毫秒）；0 表示从未同步 */
    fun lastSyncAt(store: RadioStore, id: String): Long {
        store.overrides[id]?.let { if (it.synced) return it.syncAt ?: 0L }
        store.custom.firstOrNull { it.id == id }?.let { return it.syncAt }
        return 0L
    }

    fun fmtTime(ms: Long): String {
        if (ms <= 0) return "从未同步"
        val d = java.util.Date(ms)
        val f = java.text.SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
        return f.format(d)
    }
}

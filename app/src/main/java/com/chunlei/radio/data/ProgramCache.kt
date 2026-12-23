package com.chunlei.radio.data

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 电台当前节目缓存（与台标同思路：内存 + 磁盘持久化，按电台 id 缓存）：
 *  - 列表 / 方形卡片 / 车机列表进入可见时，若该台没有缓存则自动拉取一次并写缓存（懒加载，不随滚动重复请求）
 *  - 缓存存在后不再按时间自动刷新；**只有用户点击播放该台时**才强制刷新（VM.refreshNowProgram → [put]）
 *  - 文件 filesDir/program_cache.json；上限 3000 条（超限按 at 淘汰最旧）；写入后台合并落盘
 */
object ProgramCache {
    private const val MAX_ENTRIES = 3000
    private val map = ConcurrentHashMap<String, ProgInfo>()

    @Volatile
    private var file: File? = null

    @Volatile
    private var loaded = false

    @Volatile
    private var loading = false

    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "prog-cache").apply { isDaemon = true }
    }
    private val dirty = AtomicBoolean(false)
    private val pendingSave = AtomicBoolean(false)

    /** 应用启动时调一次（ViewModel init；建议在后台线程调用，避免主线程解析磁盘 JSON） */
    fun init(ctx: Context) {
        synchronized(this) {
            if (loaded || loading) return
            loading = true
        }
        try {
            runCatching {
                val f = File(ctx.applicationContext.filesDir, "program_cache.json")
                file = f
                if (f.exists() && f.length() > 0) {
                    val root = JSONObject(f.readText(Charsets.UTF_8))
                    val keys = root.keys()
                    while (keys.hasNext()) {
                        val id = keys.next()
                        val o = root.optJSONObject(id) ?: continue
                        // putIfAbsent：加载期间若已有新抓取结果，不覆盖新值
                        map.putIfAbsent(
                            id,
                            ProgInfo(
                                name = o.optString("n", ""),
                                time = o.optString("t", ""),
                                startMin = o.optInt("s", -1),
                                endMin = o.optInt("e", -1),
                                date = o.optString("d", ""),
                                at = o.optLong("at", 0L),
                            ),
                        )
                    }
                }
            }
        } finally {
            loaded = true
            loading = false
        }
        // init 之前若有新写入（file 尚未就绪被暂存），补一次落盘
        if (pendingSave.compareAndSet(true, false)) scheduleSave()
    }

    /** 全量快照（供 UiState 发布触发重组；返回副本，避免外部修改内部 map） */
    fun snapshot(): Map<String, ProgInfo> = HashMap(map)

    fun get(id: String): ProgInfo? = map[id]

    fun has(id: String): Boolean = map.containsKey(id)

    fun put(id: String, info: ProgInfo) {
        if (map[id] == info) return
        map[id] = info
        if (map.size > MAX_ENTRIES) {
            map.entries.sortedBy { it.value.at }.take(map.size - MAX_ENTRIES).forEach { map.remove(it.key) }
        }
        scheduleSave()
    }

    private fun scheduleSave() {
        if (file == null) {
            pendingSave.set(true)
            return
        }
        if (!dirty.compareAndSet(false, true)) return
        io.execute {
            do {
                dirty.set(false)
                runCatching { save() }
            } while (dirty.get())
        }
    }

    private fun save() {
        val f = file ?: return
        val root = JSONObject()
        for ((id, p) in map) {
            root.put(id, JSONObject().apply {
                put("n", p.name)
                put("t", p.time)
                put("s", p.startMin)
                put("e", p.endMin)
                put("d", p.date)
                put("at", p.at)
            })
        }
        val text = root.toString()
        val tmp = File(f.path + ".tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(f)) {
            runCatching {
                f.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}

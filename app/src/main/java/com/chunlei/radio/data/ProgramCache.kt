package com.chunlei.radio.data

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 电台节目表缓存（与台标同思路：内存 + 磁盘持久化，按「电台 + 日期」缓存当天全天表）：
 *  - 缓存粒度是**全天节目表**（StationSchedule.slots），按抓取日期 date 存（昨天表保留，供次日凌晨跨午夜回退）
 *  - 刷新规则（对应“按天算的节目表”，每天第一次打开刷新一次）：
 *      · dayType 0=工作日（周一~周五）/ 1=周六 / 2=周日：同一天同一节目表；不单独识别法定节假日/调休
 *      · 每天第一次冷启动（当天首次进入列表可见/被点击）时刷新一次，当天内复用
 *      · 点击/切换某个电台（play）时：强制刷新该台当天节目表一次；同台内部续播/重试沿用缓存
 *      · 正在播放台的既有 EPG 轮询会按节目边界更新其当天节目表
 *      · 仅云听有节目表的源参与（喜马拉雅 xm- 不缓存节目表）
 *  - 文件 filesDir/program_schedule_cache.json；上限 4500 条（电台×日期），超限按 at 淘汰最旧；写入后台合并落盘
 */
object ProgramCache {
    private const val MAX_ENTRIES = 4500
    private const val FILE_NAME = "program_schedule_cache.json"
    private val map = ConcurrentHashMap<String, StationSchedule>()

    @Volatile
    private var file: File? = null

    @Volatile
    private var loaded = false

    @Volatile
    private var loading = false

    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "prog-schedule-cache").apply { isDaemon = true }
    }
    private val dirty = AtomicBoolean(false)
    private val pendingSave = AtomicBoolean(false)
    /** 磁盘缓存加载完成信号（首屏可见行的 ensureStationProgram 会短暂等待，避免冷启动竞态漏命中） */
    private val ready = CompletableDeferred<Unit>()

    private fun key(id: String, date: String) = id + "|" + date

    /** 应用启动时调一次（ViewModel 后台线程；避免主线程解析磁盘 JSON） */
    fun init(ctx: Context) {
        synchronized(this) {
            if (loaded || loading) return
            loading = true
        }
        try {
            runCatching {
                // 旧版「当前节目快照缓存」文件已废弃（与新格式不兼容），顺手清理
                runCatching { File(ctx.applicationContext.filesDir, "program_cache.json").delete() }
                val f = File(ctx.applicationContext.filesDir, FILE_NAME)
                file = f
                if (f.exists() && f.length() > 0) {
                    val root = JSONObject(f.readText(Charsets.UTF_8))
                    val keys = root.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        // 旧缓存里若混入喜马拉雅（不参与本地节目表）直接跳过
                        if (k.startsWith("xm-")) continue
                        // 新 key 形如 "台id|yyyy-MM-dd"，旧版 "台id|0" 等格式不兼容直接跳过
                        val idPart = k.substringBeforeLast("|", "")
                        if (idPart.isBlank()) continue
                        val o = root.optJSONObject(k) ?: continue
                        val date = o.optString("d", "")
                        if (date.length != 10 || date[4] != '-' || date[7] != '-') continue
                        val arr = o.optJSONArray("s") ?: JSONArray()
                        val slots = ArrayList<ProgSlot>(arr.length())
                        for (i in 0 until arr.length()) {
                            val a = arr.optJSONArray(i) ?: continue
                            val name = a.optString(0, "")
                            if (name.isBlank()) continue
                            slots.add(
                                ProgSlot(
                                    name = name,
                                    startMin = a.optInt(1, -1),
                                    endMin = a.optInt(2, -1),
                                    startText = a.optString(3, ""),
                                    endText = a.optString(4, ""),
                                ),
                            )
                        }
                        val s = StationSchedule(
                            dayType = o.optInt("t", 0).coerceIn(0, 2),
                            date = o.optString("d", ""),
                            at = o.optLong("at", 0L),
                            slots = slots,
                        )
                        // putIfAbsent：加载期间若已有新抓取结果，不覆盖新值
                        map.putIfAbsent(key(idPart, date), s)
                    }
                }
            }
        } finally {
            loaded = true
            loading = false
            ready.complete(Unit)
        }
        // init 之前若有新写入（file 尚未就绪被暂存），补一次落盘
        if (pendingSave.compareAndSet(true, false)) scheduleSave()
    }

    /** 等待磁盘缓存加载完成（最多 timeoutMs，超时继续按当前内存状态走，调用方会正常回退网络） */
    suspend fun awaitReady(timeoutMs: Long = 1500) {
        runCatching { withTimeoutOrNull(timeoutMs) { ready.await() } }
    }

    /** 全量快照（供 UiState 发布触发重组；返回副本，避免外部修改内部 map） */
    fun snapshot(): Map<String, StationSchedule> = HashMap(map)

    fun get(id: String, date: String): StationSchedule? = map[key(id, date)]

    /** 从全天节目表里取 nowMin 正在播出的那一条（当天时刻直接比较；无命中返回 null） */
    fun slotAt(s: StationSchedule, nowMin: Int): ProgSlot? {
        if (nowMin < 0) return null
        return s.slots.firstOrNull { nowMin >= it.startMin && nowMin < it.endMin }
    }

    fun put(id: String, s: StationSchedule) {
        val k = key(id, s.date)
        val old = map[k]
        if (old != null && old.sameContent(s)) return
        map[k] = s
        if (map.size > MAX_ENTRIES) {
            map.entries.sortedBy { it.value.at }.take(map.size - MAX_ENTRIES).forEach { map.remove(it.key) }
        }
        scheduleSave()
    }

    /** 节目表是否仍可用于展示/复用：只在**当天**有效（每天首次打开刷新一次） */
    fun isFresh(s: StationSchedule, today: String, dayType: Int): Boolean {
        if (s.dayType != dayType) return false
        return s.date == today
    }

    /** 0=工作日（周一~周五），1=周六，2=周日（按日期判断型别，不单独识别法定调休） */
    fun dayTypeOf(date: String): Int {
        return runCatching {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val d = fmt.parse(date) ?: return 0
            val cal = Calendar.getInstance()
            cal.time = d
            when (cal.get(Calendar.DAY_OF_WEEK)) {
                Calendar.SATURDAY -> 1
                Calendar.SUNDAY -> 2
                else -> 0
            }
        }.getOrDefault(0)
    }

    fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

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
        for ((k, p) in map) {
            root.put(k, JSONObject().apply {
                put("t", p.dayType)
                put("d", p.date)
                put("at", p.at)
                put("s", JSONArray().apply {
                    for (slot in p.slots) {
                        put(JSONArray().apply {
                            put(slot.name)
                            put(slot.startMin)
                            put(slot.endMin)
                            put(slot.startText)
                            put(slot.endText)
                        })
                    }
                })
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

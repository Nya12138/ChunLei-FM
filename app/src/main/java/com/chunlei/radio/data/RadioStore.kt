package com.chunlei.radio.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 本地状态持久化（SharedPreferences 存一份 JSON）：
 * 收藏、预设、隐藏、删除、自定义电台、内置覆盖（重新配置）、失效记录、定位、音量等。
 */
class RadioStore(context: Context) {

    companion object {
        /** 播放队列持久化上限（RadioViewModel 环形窗口与 store 载入共用，防超大列表撑爆状态 JSON） */
        const val MAX_PLAY_QUEUE = 4000
    }

    private val prefs = context.applicationContext.getSharedPreferences("radio_state", Context.MODE_PRIVATE)

    val favs = ArrayList<String>()
    val recent = ArrayList<String>()
    /** 播放队列：最近一次点播时所在列表的电台 id（上一个/下一个在该队列内循环，与当前浏览页面无关） */
    val playQueue = ArrayList<String>()
    val presets = ArrayList<String?>(List(6) { null })
    val hidden = HashSet<String>()
    val deleted = HashSet<String>()
    /** 移入回收站的时间（毫秒）：回收站保留 7 天后自动彻底删除；旧数据缺时间戳时在 load 中按当前时间兜底 */
    val deletedAt = HashMap<String, Long>()
    /** 回收站彻底删除后的永久墓碑 id：目录（RoamDial 等）电台不在本地存清单，需要墓碑防止 refresh 后重新出现 */
    val purged = HashSet<String>()
    val custom = ArrayList<Station>()
    /** 自定义分组电台（首页分组芯片） */
    val groups = ArrayList<StationGroup>()
    val overrides = HashMap<String, Override>()
    val dead = HashMap<String, DeadInfo>()
    val deadIgnored = HashSet<String>()
    var last: String? = null
    var volume: Float = 0.8f
    var geo: GeoLoc? = null
    var lastScan: ScanSummary? = null
    var seq: Int = 1
    /** 当前界面主题：ink / glass / signal / halo */
    var theme: String = "ink"

    /** 灵动岛 / 胶囊兼容：用系统 MediaStyle 通知（默认用四套主题通知） */
    var island: Boolean = false

    /** 首页显示哪几个筛选芯片（用户可在首页自定义；空 = 用默认） */
    val homeChips = ArrayList<String>(HomeChips.defaultEnabled)

    /** 首页电台列表排序模式（StationSort：default / nameAsc / nameDesc / manual） */
    var homeSort: String = StationSort.DEFAULT

    /** 手动排序顺序（电台 id，越靠前越优先；切到其它排序模式也保留，切回手动排序恢复上次排列；随备份/同步保存） */
    val manualOrder = ArrayList<String>()

    // 上次界面位置（关闭重开恢复）
    var uiTab: String = "local"
    var uiChip: String = "all"
    var uiListIndex: Int = 0
    var uiListOffset: Int = 0
    var uiCardsIndex: Int = 0
    var uiCardsOffset: Int = 0

    init {
        load()
        // v1.7.1 曾把「本省」芯片移除（并入全部本地）；这里一次性补回并置顶，保留用户其它自定义顺序
        runCatching {
            if (!prefs.getBoolean("chips_prov_v2", false)) {
                if ("prov" !in homeChips) homeChips.add(0, "prov")
                prefs.edit().putBoolean("chips_prov_v2", true).apply()
                save()
            }
        }
    }

    // ------------------------------------------------------------------ 读写

    /** 从 prefs 加载；返回 false 表示 JSON 解析/字段读取中途失败（已尽量保留默认值，调用方决定是否回滚） */
    private fun load(): Boolean {
        val raw = prefs.getString("state", null) ?: return true
        try {
            val o = JSONObject(raw)
            val f = o.optJSONArray("favs")
            if (f != null) for (i in 0 until f.length()) favs.add(f.getString(i))

            val r = o.optJSONArray("recent")
            if (r != null) for (i in 0 until r.length()) recent.add(r.getString(i))

            val pq = o.optJSONArray("playQueue")
            if (pq != null) for (i in 0 until minOf(pq.length(), MAX_PLAY_QUEUE)) {
                val id = pq.optString(i)
                if (id.isNotBlank()) playQueue.add(id)
            }

            val p = o.optJSONArray("presets")
            if (p != null) for (i in 0 until minOf(6, p.length())) presets[i] = if (p.isNull(i)) null else p.getString(i)

            val h = o.optJSONArray("hidden")
            if (h != null) for (i in 0 until h.length()) hidden.add(h.getString(i))

            val d = o.optJSONArray("deleted")
            if (d != null) for (i in 0 until d.length()) deleted.add(d.getString(i))
            val dAt = o.optJSONObject("deletedAt")
            if (dAt != null) {
                val keys = dAt.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val ts = dAt.optLong(k, 0L)
                    if (ts > 0L) deletedAt[k] = ts
                }
            }
            // 旧版本/旧备份没有 deletedAt：所有在回收站里的电台按「现在」起算 7 天（避免升级即清空）；
            // 同时剔除已不在 deleted 集合里的陈旧时间戳
            val nowDeleted = System.currentTimeMillis()
            for (id in deleted) if (!deletedAt.containsKey(id)) deletedAt[id] = nowDeleted
            val itDel = deletedAt.entries.iterator()
            while (itDel.hasNext()) {
                if (itDel.next().key !in deleted) itDel.remove()
            }

            val pr = o.optJSONArray("purged")
            if (pr != null) for (i in 0 until pr.length()) pr.optString(i).takeIf { it.isNotBlank() }?.let { purged.add(it) }

            // 自定义分组电台（旧数据/旧备份没有该字段 → 空分组表）
            val gr = o.optJSONArray("groups")
            if (gr != null) {
                for (i in 0 until gr.length()) {
                    val g = gr.optJSONObject(i) ?: continue
                    val gid = g.optString("id").trim()
                    if (gid.isBlank()) continue
                    val ids = ArrayList<String>()
                    g.optJSONArray("ids")?.let { a ->
                        for (j in 0 until a.length()) a.optString(j).takeIf { it.isNotBlank() }?.let { ids.add(it) }
                    }
                    groups.add(StationGroup(gid, g.optString("name").ifBlank { "分组" }.take(16), ids.distinct()))
                }
            }

            val c = o.optJSONArray("custom")
            if (c != null) {
                for (i in 0 until c.length()) {
                    val s = c.getJSONObject(i)
                    val alts = ArrayList<String>()
                    val a = s.optJSONArray("alts")
                    if (a != null) for (j in 0 until a.length()) alts.add(a.getString(j))
                    custom.add(
                        Station(
                            id = s.getString("id"), name = s.getString("name"),
                            prov = s.optString("prov", "other"), city = s.optString("city", ""),
                            cat = s.optString("cat", "other"), url = s.getString("url"),
                            alts = alts, src = "custom", freq = s.optString("freq", ""),
                            builtin = false, custom = true, edited = false, verified = false,
                            syncAt = s.optLong("syncAt", 0L), syncFrom = s.optString("syncFrom", ""),
                        )
                    )
                }
            }

            val ov = o.optJSONObject("overrides")
            if (ov != null) {
                val keys = ov.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = ov.getJSONObject(k)
                    val alts = ArrayList<String>()
                    val a = v.optJSONArray("alts")
                    if (a != null) for (j in 0 until a.length()) alts.add(a.getString(j))
                    overrides[k] = Override(
                        url = if (v.has("url") && !v.isNull("url")) v.getString("url") else null,
                        alts = if (v.has("alts") && !v.isNull("alts")) alts else null,
                        name = if (v.has("name") && !v.isNull("name")) v.getString("name") else null,
                        cat = if (v.has("cat") && !v.isNull("cat")) v.getString("cat") else null,
                        freq = if (v.has("freq") && !v.isNull("freq")) v.getString("freq") else null,
                        synced = v.optBoolean("synced", false),
                        syncAt = if (v.has("syncAt")) v.optLong("syncAt", 0L) else null,
                        syncFrom = if (v.has("syncFrom") && !v.isNull("syncFrom")) v.getString("syncFrom") else null,
                        manual = v.optBoolean("manual", false),
                    )
                }
            }

            val dd = o.optJSONObject("dead")
            if (dd != null) {
                val keys = dd.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = dd.getJSONObject(k)
                    dead[k] = DeadInfo(v.optLong("at", 0L), v.optString("url", ""), v.optString("note", ""))
                }
            }

            val ig = o.optJSONArray("deadIgnored")
            if (ig != null) for (i in 0 until ig.length()) deadIgnored.add(ig.getString(i))

            val hc = o.optJSONArray("homeChips")
            if (hc != null && hc.length() > 0) {
                homeChips.clear()
                for (i in 0 until hc.length()) {
                    val k = hc.optString(i)
                    // 已移除的选项（如「本市」）直接跳过，老配置升级后不再显示
                    if (k.isNotBlank() && k !in HomeChips.removed) homeChips.add(k)
                }
            }
            // 无论数据/备份是否带 homeChips：都清理已不存在的分组芯片（防导入旧备份后残留点不动的「分组」芯片）并保证非空
            val keptChips = HomeChips.pruneGroupKeys(homeChips.toList(), groups)
            if (keptChips.size != homeChips.size) {
                homeChips.clear()
                homeChips.addAll(keptChips)
            }
            if (homeChips.isEmpty()) homeChips.addAll(HomeChips.defaultEnabled)

            // 首页电台排序模式 + 手动顺序（旧数据/旧备份没有 → 默认顺序、空手动顺序）
            homeSort = StationSort.normalize(o.optString("homeSort", StationSort.DEFAULT))
            manualOrder.clear()
            val mo = o.optJSONArray("manualOrder")
            if (mo != null) {
                val seenMo = HashSet<String>()
                for (i in 0 until minOf(mo.length(), StationSort.MAX_MANUAL_ORDER)) {
                    val id = mo.optString(i)
                    if (id.isNotBlank() && seenMo.add(id)) manualOrder.add(id)
                }
            }

            if (o.has("last") && !o.isNull("last")) last = o.getString("last")
            volume = o.optDouble("volume", 0.8).toFloat().coerceIn(0f, 1f)
            seq = o.optInt("seq", 1)
            theme = o.optString("theme", "ink").ifBlank { "ink" }
            island = o.optBoolean("island", false)

            val g = o.optJSONObject("geo")
            if (g != null) {
                geo = GeoLoc(
                    prov = g.getString("prov"), city = g.optString("city", ""),
                    lat = if (g.has("lat") && !g.isNull("lat")) g.getDouble("lat") else null,
                    lon = if (g.has("lon") && !g.isNull("lon")) g.getDouble("lon") else null,
                    src = g.optString("src", "manual"),
                    acc = if (g.has("acc") && !g.isNull("acc")) g.getDouble("acc").toFloat() else null,
                    at = g.optLong("at", 0L),
                )
            }
            val ls = o.optJSONObject("lastScan")
            if (ls != null) {
                lastScan = ScanSummary(ls.optLong("at", 0L), ls.optInt("total", 0), ls.optInt("dead", 0), ls.optInt("skipped", 0))
            }
            val ui = o.optJSONObject("ui")
            if (ui != null) {
                uiTab = ui.optString("tab", "local").ifBlank { "local" }
                uiChip = ui.optString("chip", "all").ifBlank { "all" }
                if (HomeChips.isGroupKey(uiChip) && groups.none { HomeChips.groupKey(it.id) == uiChip }) uiChip = "all"
                uiListIndex = ui.optInt("listIndex", 0).coerceAtLeast(0)
                uiListOffset = ui.optInt("listOffset", 0).coerceAtLeast(0)
                uiCardsIndex = ui.optInt("cardsIndex", 0).coerceAtLeast(0)
                uiCardsOffset = ui.optInt("cardsOffset", 0).coerceAtLeast(0)
            }
            return true
        } catch (_: Exception) {
            // 数据损坏：调用方（importJson）可回滚；启动时保留已读默认值/部分值，下次保存覆盖
            return false
        }
    }

    fun toJson(): JSONObject = JSONObject().also { o ->
        o.put("v", 1)
        o.put("favs", JSONArray(favs))
        o.put("recent", JSONArray(recent))
        o.put("playQueue", JSONArray(playQueue))
        o.put("presets", JSONArray().also { arr -> presets.forEach { arr.put(it ?: JSONObject.NULL) } })
        o.put("hidden", JSONArray(hidden.toList()))
        o.put("deleted", JSONArray(deleted.toList()))
        o.put("deletedAt", JSONObject().also { dt ->
            deleted.forEach { id -> deletedAt[id]?.let { dt.put(id, it) } }
        })
        o.put("purged", JSONArray(purged.toList()))
        o.put("custom", JSONArray().also { arr ->
            custom.forEach { s ->
                arr.put(JSONObject().apply {
                    put("id", s.id); put("name", s.name); put("prov", s.prov); put("city", s.city)
                    put("cat", s.cat); put("url", s.url); put("freq", s.freq)
                    put("alts", JSONArray(s.alts))
                    put("syncAt", s.syncAt); put("syncFrom", s.syncFrom)
                })
            }
        })
        o.put("overrides", JSONObject().also { ov ->
            overrides.forEach { (k, v) ->
                ov.put(k, JSONObject().apply {
                    if (v.url != null) put("url", v.url) else put("url", JSONObject.NULL)
                    if (v.alts != null) put("alts", JSONArray(v.alts)) else put("alts", JSONObject.NULL)
                    if (v.name != null) put("name", v.name) else put("name", JSONObject.NULL)
                    if (v.cat != null) put("cat", v.cat) else put("cat", JSONObject.NULL)
                    if (v.freq != null) put("freq", v.freq) else put("freq", JSONObject.NULL)
                    put("synced", v.synced)
                    if (v.syncAt != null) put("syncAt", v.syncAt) else put("syncAt", JSONObject.NULL)
                    if (v.syncFrom != null) put("syncFrom", v.syncFrom) else put("syncFrom", JSONObject.NULL)
                    put("manual", v.manual)
                })
            }
        })
        o.put("dead", JSONObject().also { d ->
            dead.forEach { (k, v) -> d.put(k, JSONObject().apply { put("at", v.at); put("url", v.url); put("note", v.note) }) }
        })
        o.put("deadIgnored", JSONArray(deadIgnored.toList()))
        o.put("homeChips", JSONArray(homeChips.toList()))
        o.put("homeSort", homeSort)
        o.put("manualOrder", JSONArray(manualOrder))
        o.put("groups", JSONArray().also { arr ->
            groups.forEach { g ->
                arr.put(JSONObject().apply {
                    put("id", g.id); put("name", g.name); put("ids", JSONArray(g.ids))
                })
            }
        })
        o.put("last", last ?: JSONObject.NULL)
        o.put("volume", volume.toDouble())
        o.put("seq", seq)
        o.put("theme", theme)
        o.put("island", island)
        geo?.let { g ->
            o.put("geo", JSONObject().apply {
                put("prov", g.prov); put("city", g.city); put("src", g.src)
                put("lat", g.lat ?: JSONObject.NULL); put("lon", g.lon ?: JSONObject.NULL)
                put("acc", g.acc ?: JSONObject.NULL); put("at", g.at)
            })
        }
        lastScan?.let { s ->
            o.put("lastScan", JSONObject().apply {
                put("at", s.at); put("total", s.total); put("dead", s.dead); put("skipped", s.skipped)
            })
        }
        o.put("ui", JSONObject().apply {
            put("tab", uiTab); put("chip", uiChip)
            put("listIndex", uiListIndex); put("listOffset", uiListOffset)
            put("cardsIndex", uiCardsIndex); put("cardsOffset", uiCardsOffset)
        })
    }

    fun save() {
        try {
            prefs.edit().putString("state", toJson().toString()).apply()
        } catch (_: Exception) {
        }
    }

    /** 同步落盘（切换图标等可能触发系统回收进程的操作前使用） */
    fun saveSync() {
        try {
            prefs.edit().putString("state", toJson().toString()).commit()
        } catch (_: Exception) {
        }
    }

    /** 清空所有本地状态（恢复出厂的电台库） */
    fun resetAll() {
        favs.clear()
        recent.clear()
        playQueue.clear()
        for (i in 0..5) presets[i] = null
        hidden.clear()
        deleted.clear()
        deletedAt.clear()
        purged.clear()
        custom.clear()
        groups.clear()
        homeChips.removeAll { HomeChips.isGroupKey(it) }
        if (homeChips.isEmpty()) homeChips.addAll(HomeChips.defaultEnabled)
        homeSort = StationSort.DEFAULT
        manualOrder.clear()
        overrides.clear()
        dead.clear()
        deadIgnored.clear()
        last = null
        lastScan = null
        geo = null
        uiTab = "local"; uiChip = "all"
        uiListIndex = 0; uiListOffset = 0; uiCardsIndex = 0; uiCardsOffset = 0
        // volume 保留
        save()
    }

    /** 合并式导入：只把备份里的自定义电台加进来（按 url / id 去重），不动其它任何数据 */
    fun mergeCustom(text: String): Int {
        return try {
            val o = JSONObject(text)
            val arr = o.optJSONArray("custom") ?: return 0
            var n = 0
            val existUrls = custom.map { it.url }.toHashSet()
            val existIds = custom.map { it.id }.toHashSet()
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                val url = j.optString("url")
                if (url.isBlank() || url in existUrls) continue
                val alts = ArrayList<String>()
                j.optJSONArray("alts")?.let { a ->
                    for (k in 0 until a.length()) a.optString(k).takeIf { it.isNotBlank() }?.let { alts.add(it) }
                }
                seq += 1
                var id = j.optString("id")
                if (id.isBlank() || id in existIds) id = "cus-${System.currentTimeMillis().toString(36)}-$seq"
                existIds.add(id)
                existUrls.add(url)
                custom.add(
                    Station(
                        id = id,
                        name = j.optString("name").ifBlank { "自定义电台" }.take(40),
                        prov = j.optString("prov", "other").ifBlank { "other" },
                        city = j.optString("city"),
                        cat = j.optString("cat", "other").ifBlank { "other" },
                        url = url,
                        alts = alts,
                        src = "bt",
                        freq = j.optString("freq"),
                        builtin = false, custom = true,
                    )
                )
                n++
            }
            if (n > 0) save()
            n
        } catch (_: Exception) {
            0
        }
    }

    /** 从导出的 JSON 文本导入（合并式覆盖） */
    fun importJson(text: String): Boolean {
        return try {
            val o = JSONObject(text)
            val backup = toJson()
            try {
                // 先清空再走 load 逻辑
                favs.clear(); recent.clear(); playQueue.clear(); for (i in 0..5) presets[i] = null; hidden.clear(); deleted.clear(); deletedAt.clear()
                uiTab = "local"; uiChip = "all"; uiListIndex = 0; uiListOffset = 0; uiCardsIndex = 0; uiCardsOffset = 0
                homeChips.clear(); homeSort = StationSort.DEFAULT; manualOrder.clear(); groups.clear(); purged.clear(); custom.clear(); overrides.clear(); dead.clear(); deadIgnored.clear(); last = null; lastScan = null
                prefs.edit().putString("state", o.toString()).apply()
                // load 内部吞掉解析异常：返回 false 时必须抛出让外层回滚，避免坏备份被半导入并覆盖落盘
                if (!load()) throw IllegalStateException("backup load failed")
                save()
                true
            } catch (e: Exception) {
                // 回滚：恢复 prefs 备份，并把内存中的集合也清空后从备份重新加载（此前只恢复 prefs 会留下半清空的内存状态）
                prefs.edit().putString("state", backup.toString()).apply()
                runCatching {
                    favs.clear(); recent.clear(); playQueue.clear(); for (i in 0..5) presets[i] = null; hidden.clear(); deleted.clear(); deletedAt.clear()
                    uiTab = "local"; uiChip = "all"; uiListIndex = 0; uiListOffset = 0; uiCardsIndex = 0; uiCardsOffset = 0
                    homeChips.clear(); homeSort = StationSort.DEFAULT; manualOrder.clear(); groups.clear(); purged.clear(); custom.clear(); overrides.clear(); dead.clear(); deadIgnored.clear(); last = null; lastScan = null
                    load()
                }
                false
            }
        } catch (_: Exception) {
            false
        }
    }
}

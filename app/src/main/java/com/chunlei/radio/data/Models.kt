package com.chunlei.radio.data

import androidx.compose.runtime.Immutable

/** 电台（内置或自定义） */
@Immutable
data class Station(
    val id: String,
    val name: String,
    val prov: String,
    val city: String,
    val cat: String,
    val url: String,
    val alts: List<String> = emptyList(),
    val src: String = "",
    val freq: String = "",
    val builtin: Boolean = true,
    val custom: Boolean = false,
    /** 本地覆盖（重新配置过线路/名称） */
    val edited: Boolean = false,
    /** 采集源标记为真机实测可播 */
    val verified: Boolean = false,
    /** 线路同步时间（毫秒，0 = 从未同步）；同步结果存本地，播放时直接用 */
    val syncAt: Long = 0L,
    /** 同步来源（RoamDial 返回的台名） */
    val syncFrom: String = "",
    /** 是否来自全球目录（RoamDial 全量快照 / Radio Browser）：参与搜索与收藏，但不进本地页、体检与通知队列 */
    val world: Boolean = false,
) {
    /** 全部候选线路：主线路在前，最多 16 条 */
    val candidates: List<String>
        get() = (listOf(url) + alts)
            .map { it.trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .distinct()
            .take(16)
}

data class CityCoord(val name: String, val lon: Double, val lat: Double)

/** 自定义分组电台：首页「分组」芯片显示该组内电台（成员可为任意目录台/自定义台，按加入顺序） */
data class StationGroup(
    val id: String,
    val name: String,
    /** 成员电台 id（按加入顺序；显示时只取当前可见电台） */
    val ids: List<String> = emptyList(),
)

/** 按分组内保存的顺序取当前可见电台（隐藏/回收站/已不存在的 id 自动跳过） */
fun StationGroup.visibleStations(visibleById: Map<String, Station>): List<Station> =
    ids.mapNotNull { visibleById[it] }

data class Province(
    val id: String,
    val name: String,
    val bbox: FloatArray?,
    val cities: List<CityCoord>,
)

/** 定位结果：src = gps / ip / manual；acc 为系统定位精度（米，可空）；at 为定位时间戳（毫秒，0=旧数据/未知） */
data class GeoLoc(
    val prov: String,
    val city: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val src: String = "gps",
    val acc: Float? = null,
    val at: Long = 0L,
)

/** 节目单里的单个节目（分钟自 00:00 起算；endMin 可为 1440 或跨午夜 >1440） */
data class ProgSlot(
    val name: String,
    val startMin: Int,
    val endMin: Int,
    val startText: String,
    val endText: String,
)

/**
 * 某电台某一类日子的全天节目表缓存（列表/方形卡片/车机显示用）：
 *  - dayType：0=工作日（周一~周五），1=周六，2=周日（不同日子类型节目表内容可能不同；按抓取日期 date 分别缓存）
 *  - 当天有效：每天第一次冷启动进入列表可见时刷新一次，当天内复用；点击/切换该台时强制刷新一次（昨天表保留供跨午夜回退）
 *  - date 为抓取当天日期；at 为抓取时间戳（仅云听有节目表的源使用，喜马拉雅不参与本缓存/列表显示）
 */
data class StationSchedule(
    val dayType: Int,
    val date: String,
    val at: Long,
    val slots: List<ProgSlot> = emptyList(),
) {
    /** 内容是否相同（忽略抓取时间 at，避免轮询重复写盘/发布） */
    fun sameContent(o: StationSchedule): Boolean =
        dayType == o.dayType && date == o.date && slots == o.slots
}

/** 失效记录 */
data class DeadInfo(val at: Long, val url: String = "", val note: String = "")

/** 对内置电台的本地重新配置（覆盖内置值） */
data class Override(
    val url: String? = null,
    val alts: List<String>? = null,
    val name: String? = null,
    val cat: String? = null,
    /** 频率：null=继承内置默认；""=用户显式清除频点；"FM100.4" / "AM846"=用户自设频点 */
    val freq: String? = null,
    /** 这条覆盖是否由「同步线路」写入（与用户手工重新配置区分，便于覆盖/跳过判断） */
    val synced: Boolean = false,
    /** 同步时间（毫秒） */
    val syncAt: Long? = null,
    /** 同步来源台名（RoamDial 返回的名称） */
    val syncFrom: String? = null,
    /** 用户手动输入过源地址 / 改过电台名称（只有这种情况在电台上标「已自定义」） */
    val manual: Boolean = false,
)

/** 上次界面位置（关闭重开恢复）：所在标签、首页快捷芯片、本地页纵向与卡片行横向滚动位置 */
data class SavedUi(
    val tab: String = "local",
    val chip: String = "all",
    val listIndex: Int = 0,
    val listOffset: Int = 0,
    val cardsIndex: Int = 0,
    val cardsOffset: Int = 0,
)

/** 首页电台上的一组筛选（用户可自定义显示哪些芯片） */
object HomeChips {
    /** 自定义分组芯片 key 前缀：grp:{groupId}（名称运行时取自分组本身，不在固定表里） */
    const val GROUP_PREFIX = "grp:"
    fun groupKey(groupId: String): String = GROUP_PREFIX + groupId
    fun isGroupKey(key: String): Boolean = key.startsWith(GROUP_PREFIX)
    /** 清理已不存在的分组芯片 key（分组被删除/旧备份里残留时过滤） */
    fun pruneGroupKeys(keys: List<String>, groups: List<StationGroup>): List<String> =
        keys.filter { k -> !isGroupKey(k) || groups.any { groupKey(it.id) == k } }

    /** 固定集合外的可选分类 */
    val optional: List<Pair<String, String>> = linkedMapOf(
        "prov" to "本省",
        "fav" to "收藏",
        "recent" to "历史",
        "cn" to "央广",
        "other" to "其他",
        "cat:news" to "新闻",
        "cat:traffic" to "交通",
        "cat:music" to "音乐",
        "cat:econ" to "经济",
        "cat:culture" to "文艺曲艺",
        "cat:life" to "生活都市",
        "cat:sports" to "体育",
        "cat:edu" to "教育少儿",
        "cat:rural" to "乡村",
        "cat:ethnic" to "民族语言",
        "cat:foreign" to "国际外语",
        "cat:misc" to "未分类",
    ).toList()

    /** 默认显示：「本省」（全省电台）后紧跟收藏、历史，然后央广与常用分类（不含「本市」） */
    val defaultEnabled: List<String> = listOf("prov", "fav", "recent", "cn", "cat:news", "cat:traffic", "cat:music")

    /** 是否已被移除的旧选项（「本市」不再提供，老配置里要被过滤掉） */
    val removed: Set<String> = setOf("city")

    fun label(key: String): String = when (key) {
        "all" -> "全部本地"
        "city" -> "本市"
        "prov" -> "本省"
        "cn" -> "央广"
        "other" -> "其他"
        "fav" -> "收藏"
        "recent" -> "历史"
        else -> if (key.startsWith("cat:")) Cats.label(key.removePrefix("cat:")) else key
    }
}

/** 一次体检的结果摘要 */
data class ScanSummary(val at: Long, val total: Int, val dead: Int, val skipped: Int)

object Cats {
    val labels: LinkedHashMap<String, String> = linkedMapOf(
        "news" to "新闻综合",
        "traffic" to "交通",
        "music" to "音乐",
        "econ" to "经济",
        "culture" to "文艺曲艺",
        "life" to "生活都市",
        "rural" to "乡村",
        "ethnic" to "民族语言",
        "sports" to "体育",
        "edu" to "教育少儿",
        "foreign" to "国际外语",
        "other" to "其他",
    )
    val order: List<String> = labels.keys.toList()
    fun label(code: String): String = labels[code] ?: "其他"
    /** 编辑表单里可选的分类（含“未分类”之外的常见项） */
    val formOptions: List<Pair<String, String>> = labels.map { it.key to it.value }
}

object GeoMath {
    fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
            Math.sin(dLon / 2) * Math.sin(dLon / 2)
        return 2 * r * Math.asin(Math.sqrt(a))
    }
}

/**
 * 解析一个电台的“刻度位置”（MHz）：
 * 优先取真实 FM 频率；没有的话用 id 哈希派生一个稳定的虚拟刻度（87.5–108.5），
 * 保证每个台在刻度盘上有固定的位置。
 */
fun Station.dialFreq(): Float {
    val m = Regex("FM\\s*(\\d{2,3}(?:\\.\\d)?)", RegexOption.IGNORE_CASE).find(freq)
    val f = m?.groupValues?.get(1)?.toFloatOrNull()
    if (f != null && f in 87.5f..108.5f) return f
    var h = 7
    for (ch in id) h = (h * 31 + ch.code) % 9973
    return 87.5f + (h % 2100) / 100f
}

fun Station.hasRealFreq(): Boolean {
    val f = Regex("FM\\s*(\\d{2,3}(?:\\.\\d)?)", RegexOption.IGNORE_CASE).find(freq)?.groupValues?.get(1)?.toFloatOrNull()
    return f != null && f in 87.5f..108.5f
}

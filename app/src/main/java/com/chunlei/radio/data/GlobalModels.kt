package com.chunlei.radio.data

import java.util.Locale

/** 全球定位（GeoNames 最近城市 + 国家；countryName 已本地化为中文） */
data class WorldLoc(
    val countryCode: String,
    val countryName: String,
    val city: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val distanceKm: Int? = null,
    val src: String = "gps",
)

/** 全球电台的一条线路（RoamDial /api/stations/{id}） */
data class GlobalStream(
    val url: String,
    val codec: String = "",
    val br: Int = 0,
    val hls: Boolean = false,
    val https: Boolean = true,
    val ok: Boolean = true,
    val ms: Int = 0,
)

/** 全球电台（source: "rd" = RoamDial，目录源自 Radio Browser 快照并带真实探测；"rb" = Radio Browser 直连） */
data class GlobalStation(
    val id: String,
    val source: String,
    val name: String,
    val country: String = "",
    val countryCode: String = "",
    val city: String = "",
    val state: String = "",
    val genre: String = "",
    val tags: List<String> = emptyList(),
    val language: String = "",
    val codec: String = "",
    val bitrate: Int = 0,
    val hls: Boolean = false,
    val frequency: String = "",
    val homepage: String = "",
    val favicon: String = "",
    /** Radio Browser 搜索结果直接带 url_resolved；RoamDial 在播放/保存时再解析 streams */
    val urlResolved: String = "",
    val healthOk: Boolean? = null,
    val healthMs: Int? = null,
    val healthAt: String = "",
    val nowTitle: String = "",
    val votes: Int = 0,
    val clickCount: Int = 0,
    val uuid: String = "",
)

data class GlobalState(
    val query: String = "",
    val genre: String = "",      // 分类 slug（""=全部）
    val country: String = "",    // ISO 两位（""=全部）
    val city: String = "",
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val stations: List<GlobalStation> = emptyList(),
    val sourceNote: String = "",
    val error: String = "",
    val resolvingId: String = "",
    val nowTitle: String = "",
    val nowStationId: String = "",
    /** 全量目录是否已就绪（44,020 台本地缓存） */
    val catalogReady: Boolean = false,
    /** 目录里的总台数 */
    val catalogSize: Int = 0,
    /** 正在下载/解析全量目录 */
    val catalogLoading: Boolean = false,
    /** 目录快照时间 */
    val catalogBuiltAt: String = "",
    /** 当前结果是否被截断（避免一次渲染几万行） */
    val truncated: Boolean = false,
    /** 播放时的链接来源提示（本地已存 / 首次获取中） */
    val playbackHint: String = "",
    /** 正在追加下一批（骨架屏） */
    val loadingMore: Boolean = false,
    /** 当前条件下命中的总台数（用于「已显示 x / 共 y」） */
    val hitTotal: Int = 0,
)

data class GlobalSearchResult(
    val stations: List<GlobalStation>,
    val note: String,
)

data class GlobalGenre(val slug: String, val label: String)

object GlobalGenres {
    /** RoamDial / Radio Browser 均支持的分类（实际验证过有结果的 10 类） */
    val all: List<GlobalGenre> = listOf(
        GlobalGenre("pop", "流行"),
        GlobalGenre("rock", "摇滚"),
        GlobalGenre("electronic", "电子"),
        GlobalGenre("jazz", "爵士蓝调"),
        GlobalGenre("classical", "古典"),
        GlobalGenre("news", "新闻谈话"),
        GlobalGenre("hip-hop", "嘻哈"),
        GlobalGenre("country", "乡村民谣"),
        GlobalGenre("world", "地方与世界"),
        GlobalGenre("oldies", "怀旧"),
    )

    fun labelOfSlug(slug: String): String = all.firstOrNull { it.slug == slug }?.label ?: slug
}

object GlobalFmt {

    fun genreLabel(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        val low = s.lowercase(Locale.US)
        return when {
            low == "pop" -> "流行"
            low == "rock" -> "摇滚"
            low == "electronic" || low == "dance" -> "电子"
            low.startsWith("jazz") -> "爵士蓝调"
            low == "classical" -> "古典"
            low.startsWith("news") || low == "talk" -> "新闻谈话"
            low.startsWith("hip") -> "嘻哈"
            low.startsWith("country") || low == "folk" -> "乡村民谣"
            low.startsWith("local") || low == "world" || low == "world music" -> "地方与世界"
            low == "oldies" -> "怀旧"
            low == "religious" -> "宗教"
            low == "mixed" -> "综合"
            low == "sports" -> "体育"
            else -> GlobalGenres.all.firstOrNull { it.slug == low }?.label ?: s
        }
    }

    /** 映射到春雷本地分类代码（用于收藏后进入分类筛选/着色） */
    fun catOf(genre: String, tags: List<String>): String {
        val s = (genre + " " + tags.joinToString(" ")).lowercase(Locale.US)
        return when {
            s.contains("news") || s.contains("talk") || s.contains("information") -> "news"
            s.contains("sport") -> "sports"
            s.contains("traffic") -> "traffic"
            s.contains("jazz") || s.contains("blues") || s.contains("rock") || s.contains("pop") ||
                s.contains("electronic") || s.contains("dance") || s.contains("classical") ||
                s.contains("country") || s.contains("folk") || s.contains("oldies") ||
                s.contains("world") || s.contains("hip") || s.contains("music") || s.contains("hits") -> "music"
            s.contains("relig") || s.contains("gospel") -> "culture"
            s.contains("educat") || s.contains("school") || s.contains("kids") -> "edu"
            else -> "other"
        }
    }

    /** "MP3 128k" / "HLS" / "流" */
    fun quality(codec: String, br: Int, hls: Boolean): String {
        val c = codec.trim().uppercase(Locale.US)
        return when {
            c.isBlank() || c == "UNKNOWN" -> if (hls) "HLS" else if (br in 1..512) "${br}k" else "流"
            br in 1..512 -> "$c ${br}k"
            else -> c
        }
    }

    fun countryDisplay(gs: GlobalStation): String {
        val code = gs.countryCode.uppercase(Locale.US)
        val zh = runCatching { WorldGeo.labelOf(code) }.getOrDefault(code)
        return when {
            zh.isNotBlank() && zh != code -> zh
            gs.country.isNotBlank() -> gs.country
            else -> "未知地区"
        }
    }

    fun regionText(gs: GlobalStation): String {
        val sb = StringBuilder(countryDisplay(gs))
        if (gs.city.isNotBlank()) sb.append(" · ").append(gs.city)
        val g = genreLabel(gs.genre)
        if (g.isNotBlank()) sb.append(" · ").append(g)
        return sb.toString()
    }

    /** ISO 两位国家码 → 国旗 emoji（无法识别返回 🌐） */
    fun flagOf(code: String): String {
        val c = code.trim().uppercase(Locale.US)
        if (c.length != 2 || c.any { it !in 'A'..'Z' }) return "\uD83C\uDF10"
        val sb = StringBuilder()
        for (ch in c) sb.appendCodePoint(0x1F1E6 + (ch - 'A'))
        return sb.toString()
    }

    fun sourceLabel(gs: GlobalStation): String = if (gs.source == "rb") "Radio Browser" else "RoamDial"

    fun healthText(gs: GlobalStation): String {
        val ok = gs.healthOk
        return when {
            ok == true && gs.healthMs != null -> "已探测 ${gs.healthMs}ms"
            ok == true -> "已探测可播"
            ok == false -> "探测失败"
            else -> ""
        }
    }
}

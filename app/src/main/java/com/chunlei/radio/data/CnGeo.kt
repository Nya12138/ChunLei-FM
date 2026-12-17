package com.chunlei.radio.data

import java.util.Locale

/**
 * RoamDial 的中国地域字段（英文拼音，如 `Jiangsu Sheng` / `Beijing Shi` / `Guangdong`）
 * 映射到本 App 的省份 id（`jiangsu` / `beijing` / `guangdong`）。
 *
 * 用途：不再内置电台后，国内台全部来自 RoamDial 目录，只有英文州名；
 * 要让它们能进「首页（本市/本省）」和「中国」页的省份筛选，必须先转成本地省份 id。
 */
object CnGeo {

    /** 拼音（去空格后缀）→ 省份 id */
    private val MAP: Map<String, String> = mapOf(
        "beijing" to "beijing", "tianjin" to "tianjin", "hebei" to "hebei",
        "shanxi" to "shanxi", "neimenggu" to "neimenggu", "innermongolia" to "neimenggu",
        "liaoning" to "liaoning", "jilin" to "jilin", "heilongjiang" to "heilongjiang",
        "shanghai" to "shanghai", "jiangsu" to "jiangsu", "zhejiang" to "zhejiang",
        "anhui" to "anhui", "fujian" to "fujian", "jiangxi" to "jiangxi",
        "shandong" to "shandong", "henan" to "henan", "hubei" to "hubei",
        "hunan" to "hunan", "guangdong" to "guangdong", "guangxi" to "guangxi",
        "hainan" to "hainan", "chongqing" to "chongqing", "sichuan" to "sichuan",
        "guizhou" to "guizhou", "yunnan" to "yunnan", "xizang" to "xizang",
        "tibet" to "xizang", "shaanxi" to "shaanxi", "gansu" to "gansu",
        "qinghai" to "qinghai", "ningxia" to "ningxia", "xinjiang" to "xinjiang",
    )

    /** 这些英文片段代表「全国性 / 央广」而非具体省份 */
    private val NATIONAL_HINTS = listOf("beijing", "national", "china")

    private fun norm(raw: String): String =
        raw.lowercase(Locale.US).replace(Regex("[\\s\\-_.]"), "").replace("sheng", "").replace("shi", "")
            .replace("zizhiqu", "").replace("province", "")

    /** 省份外包矩形（从 assets 的 provinces 表填，App 启动时调 [init]） */
    private var boxes: List<Triple<String, FloatArray, Float>> = emptyList()

    /** 用省份 bbox 初始化（RadioDb 加载后调用一次） */
    fun init(provinces: List<Province>) {
        boxes = provinces.mapNotNull { p ->
            val b = p.bbox ?: return@mapNotNull null
            if (p.id == "cn") return@mapNotNull null
            Triple(p.id, b, (b[2] - b[0]) * (b[3] - b[1]))
        }
    }

    /**
     * 用经纬度定位省份（**RoamDial 每台都自带坐标，比猜台名准确得多**）。
     * 多个省重叠时取面积最小的那个（直辖市/特别市边界更贴合）。
     */
    fun provByCoord(lat: Double, lon: Double): String {
        if (lat == 0.0 && lon == 0.0) return ""
        var best = ""
        var bestArea = Float.MAX_VALUE
        for ((id, b, area) in boxes) {
            if (lon >= b[0] && lon <= b[2] && lat >= b[1] && lat <= b[3] && area < bestArea) {
                bestArea = area
                best = id
            }
        }
        return best
    }

    /**
     * 中国台定位：**先用坐标**，坐标缺失才退回英文州名 / 台名猜测。
     * @return 省份 id；识别不出返回空串
     */
    fun provFor(lat: Double, lon: Double, state: String, name: String = ""): String {
        provByCoord(lat, lon).let { if (it.isNotEmpty()) return it }
        return provOf(state, name)
    }

    /**
     * 把目录里的州名转成省份 id。
     * @param state 目录的 state 字段（英文）
     * @param name  台名（用于州名为空时从台名里猜省份）
     * @return 省份 id；识别不出返回空串（视为全国性电台，归入「央广」）
     */
    fun provOf(state: String, name: String = ""): String {
        val s = norm(state)
        if (s.isNotEmpty()) {
            MAP[s]?.let { return it }
            // 兼容 "JiangsuSheng" 去掉后缀后的各种写法
            for ((k, v) in MAP) if (s.startsWith(k) || s.contains(k)) return v
        }
        // state 为空：从台名里找省份 / 城市关键字
        if (name.isNotBlank()) fromName(name)?.let { return it }
        return ""
    }

    /** 台名里的中文地名 → 省份 id */
    private fun fromName(name: String): String? {
        val hits = listOf(
            "北京" to "beijing", "上海" to "shanghai", "天津" to "tianjin", "重庆" to "chongqing",
            "河北" to "hebei", "山西" to "shanxi", "内蒙古" to "neimenggu", "辽宁" to "liaoning",
            "吉林" to "jilin", "黑龙江" to "heilongjiang", "江苏" to "jiangsu", "浙江" to "zhejiang",
            "安徽" to "anhui", "福建" to "fujian", "江西" to "jiangxi", "山东" to "shandong",
            "河南" to "henan", "湖北" to "hubei", "湖南" to "hunan", "广东" to "guangdong",
            "广西" to "guangxi", "海南" to "hainan", "四川" to "sichuan", "贵州" to "guizhou",
            "云南" to "yunnan", "西藏" to "xizang", "陕西" to "shaanxi", "甘肃" to "gansu",
            "青海" to "qinghai", "宁夏" to "ningxia", "新疆" to "xinjiang",
        )
        for ((k, v) in hits) if (name.contains(k)) return v
        // 台名含「中国 / CNR / 中央」→ 全国性
        if (name.contains("中国") || name.startsWith("CNR") || name.contains("中央")) return ""
        return null
    }

    /** 是否全国性电台（央广 / 全国覆盖），用于归到「央广」而非某省 */
    fun isNational(state: String, name: String): Boolean {
        val p = provOf(state, name)
        if (p.isNotEmpty()) return false
        if (name.contains("中国") || name.startsWith("CNR") || name.contains("中央")) return true
        val s = norm(state)
        return s.isEmpty() || NATIONAL_HINTS.any { s.contains(it) }
    }
}

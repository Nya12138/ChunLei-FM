package com.chunlei.radio.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 内置电台库（从 assets/stations.json 读取，只读） */
class RadioDb private constructor(
    val provinces: List<Province>,
    val stations: List<Station>,
) {
    private val provMap: Map<String, Province> = provinces.associateBy { it.id }
    val provOrder: Map<String, Int> = provinces.mapIndexed { i, p -> p.id to i }.toMap()

    fun province(id: String): Province? = provMap[id]
    fun provName(id: String): String = provMap[id]?.name ?: ""

    /** 经纬度 → 省/市（离线外包矩形 + 最近城市） */
    fun match(lat: Double, lon: Double): GeoLoc? {
        var best: Province? = null
        var bestArea = Double.MAX_VALUE
        for (p in provinces) {
            val b = p.bbox ?: continue
            if (lon >= b[0] && lon <= b[2] && lat >= b[1] && lat <= b[3]) {
                val area = (b[2] - b[0]).toDouble() * (b[3] - b[1]).toDouble()
                if (area < bestArea) {
                    bestArea = area
                    best = p
                }
            }
        }
        val p = best ?: return null
        var city = ""
        var bestD = Double.MAX_VALUE
        for (c in p.cities) {
            val d = GeoMath.haversine(lat, lon, c.lat, c.lon)
            if (d < bestD) {
                bestD = d
                city = c.name
            }
        }
        if (bestD > 170) city = ""
        return GeoLoc(prov = p.id, city = city, lat = lat, lon = lon, src = "gps")
    }

    /** "广东省" / "广东" / "广西壮族自治区" → 省 id */
    fun normProvName(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val s = raw.replace(Regex("\\s+"), "")
        for (p in provinces) {
            if (p.id == "cn") continue
            if (s.startsWith(p.name) || p.name.startsWith(s)) return p.id
        }
        val alias = mapOf(
            "广西壮族自治区" to "guangxi", "内蒙古自治区" to "neimenggu", "宁夏回族自治区" to "ningxia",
            "新疆维吾尔自治区" to "xinjiang", "西藏自治区" to "xizang",
        )
        alias.forEach { (k, v) -> if (s.startsWith(k)) return v }
        return null
    }

    /** "广州市" / "广州" → 该省内存在的标准城市名，否则空串 */
    fun normCityName(prov: String, raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val s = raw.replace(Regex("[市县区盟州地区\\s]+$"), "")
        if (s.isEmpty()) return ""
        val p = province(prov) ?: return ""
        for (c in p.cities) {
            if (s.startsWith(c.name) || c.name.startsWith(s)) return c.name
        }
        return ""
    }

    companion object {
        /** 读取 assets/stations.json */
        fun load(context: Context): RadioDb {
            val text = context.assets.open("stations.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONObject(text)

            val provs = ArrayList<Province>()
            val pArr = root.optJSONArray("provinces") ?: JSONArray()
            for (i in 0 until pArr.length()) {
                val o = pArr.getJSONObject(i)
                val bb = o.optJSONArray("bbox")
                val bbox = if (bb != null && bb.length() == 4) FloatArray(4) { bb.getDouble(it).toFloat() } else null
                val cities = ArrayList<CityCoord>()
                val cArr = o.optJSONArray("cities") ?: JSONArray()
                for (j in 0 until cArr.length()) {
                    val c = cArr.getJSONArray(j)
                    cities.add(CityCoord(c.getString(0), c.getDouble(1), c.getDouble(2)))
                }
                provs.add(Province(o.getString("id"), o.getString("name"), bbox, cities))
            }

            val stations = ArrayList<Station>()
            val sArr = root.optJSONArray("stations") ?: JSONArray()
            for (i in 0 until sArr.length()) {
                val o = sArr.getJSONObject(i)
                val alts = ArrayList<String>()
                val aArr = o.optJSONArray("alts")
                if (aArr != null) for (j in 0 until aArr.length()) alts.add(aArr.getString(j))
                stations.add(
                    Station(
                        id = o.getString("id"),
                        name = o.getString("name"),
                        prov = o.getString("prov"),
                        city = o.optString("city", ""),
                        cat = o.optString("cat", "other"),
                        url = o.getString("url"),
                        alts = alts,
                        src = o.optString("src", ""),
                        freq = o.optString("freq", ""),
                        builtin = true,
                        custom = false,
                        edited = false,
                        verified = o.optInt("vf", 0) == 1,
                    )
                )
            }
            return RadioDb(provs, stations)
        }
    }
}

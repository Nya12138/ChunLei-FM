package com.chunlei.radio.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * 离线世界地理库（tools/build_world_geo.py 由 GeoNames countryInfo.txt / cities15000 生成）：
 *  - 252 个国家/地区（ISO 码、英文名、中文名、首都、大洲）
 *  - 3,362 个主要城市（首都 + 人口大城，用于定位后的「附近城市」）
 * 电台目录来源中 GeoNames 提供地名与坐标；这里用于把经纬度换算成国家/城市。
 */
class WorldGeo private constructor(
    val countries: List<Country>,
    val cities: List<City>,
) {
    data class Country(
        val code: String,
        val name: String,
        val zh: String,
        val capital: String,
        val lat: Double?,
        val lon: Double?,
        val continent: String,
    )

    data class City(val name: String, val cc: String, val lat: Double, val lon: Double, val pop: Int)

    private val byCode: Map<String, Country> = countries.associateBy { it.code.uppercase(Locale.US) }

    fun country(code: String?): Country? = code?.let { byCode[it.uppercase(Locale.US)] }

    /** 国家中文名；缺失时退回英文名；再缺退回代码 */
    fun label(code: String): String {
        val c = country(code) ?: return code
        return c.zh.ifBlank { c.name }.ifBlank { c.code }
    }

    /** 经纬度 → 最近城市 + 国家（GeoNames 城市表），距离上限 1500km，超出视为无法判定 */
    fun locate(lat: Double, lon: Double): WorldLoc? {
        var best: City? = null
        var bestD = Double.MAX_VALUE
        for (c in cities) {
            val d = GeoMath.haversine(lat, lon, c.lat, c.lon)
            if (d < bestD) {
                bestD = d
                best = c
            }
        }
        val c = best ?: return null
        if (bestD > 1500.0) return null
        val country = country(c.cc)
        return WorldLoc(
            countryCode = c.cc.uppercase(Locale.US),
            countryName = country?.let { it.zh.ifBlank { it.name } } ?: c.cc,
            city = c.name,
            lat = lat,
            lon = lon,
            distanceKm = bestD.toInt(),
            src = "gps",
        )
    }

    /** 已有的定位（国内省/市，可能没有经纬度）→ 世界位置 */
    fun fromGeo(geo: GeoLoc?, cnProvIds: Set<String>): WorldLoc? {
        if (geo == null) return null
        val lat = geo.lat
        val lon = geo.lon
        if (lat != null && lon != null) {
            locate(lat, lon)?.let { return it.copy(src = geo.src) }
        }
        if (geo.prov in cnProvIds || geo.prov == "cn") {
            val country = byCode["CN"]
            return WorldLoc(
                countryCode = "CN",
                countryName = country?.zh ?: "中国",
                city = geo.city,
                src = geo.src,
            )
        }
        return null
    }

    companion object {
        @Volatile
        private var inst: WorldGeo? = null

        /** 尚未加载完成时的安全空库（不阻塞主线程） */
        internal val EMPTY: WorldGeo = WorldGeo(emptyList(), emptyList())

        fun init(context: Context) {
            if (inst != null) return
            synchronized(this) {
                if (inst == null) inst = load(context.applicationContext)
            }
        }

        /** 未初始化时安全返回空库，调用方用 labelOf 兜底 */
        fun get(): WorldGeo? = inst

        fun labelOf(code: String): String = inst?.label(code) ?: code

        private fun load(context: Context): WorldGeo {
            val text = context.assets.open("world_geo.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONObject(text)
            val countries = ArrayList<Country>()
            val carr: JSONArray = root.optJSONArray("countries") ?: JSONArray()
            for (i in 0 until carr.length()) {
                val o = carr.getJSONObject(i)
                countries.add(
                    Country(
                        code = o.optString("c"),
                        name = o.optString("name"),
                        zh = o.optString("zh"),
                        capital = o.optString("capital"),
                        lat = if (o.has("lat") && !o.isNull("lat")) o.getDouble("lat") else null,
                        lon = if (o.has("lon") && !o.isNull("lon")) o.getDouble("lon") else null,
                        continent = o.optString("continent"),
                    )
                )
            }
            val cities = ArrayList<City>()
            val arr: JSONArray = root.optJSONArray("cities") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val a = arr.getJSONArray(i)
                if (a.length() < 4) continue
                cities.add(
                    City(
                        name = a.optString(0),
                        cc = a.optString(1),
                        lat = a.optDouble(2, 0.0),
                        lon = a.optDouble(3, 0.0),
                        pop = if (a.length() > 4) a.optInt(4, 0) else 0,
                    )
                )
            }
            return WorldGeo(countries, cities)
        }
    }
}

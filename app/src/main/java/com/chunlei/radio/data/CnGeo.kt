package com.chunlei.radio.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 中国省份归属（**真实省界多边形，不是 bbox 近似**）。
 *
 * 为什么必须用多边形：
 *  - 省份 bbox 是矩形，边界互相重叠。九江同时落在皖/赣/鄂三个矩形里，
 *    按「面积最小」会判成安徽；按「最近省会」又会把苏州/无锡判给上海。
 *  - RoamDial 每台都带经纬度（44,006 台 100% 有），只要用真实省界做「点在多边形内」判定就准确。
 *
 * 数据：assets/cn_provinces.json（31 个省、4,860 个顶点、88KB，
 *       由阿里云 DataV 省界简化而来，Douglas-Peucker 0.05°，对 487 个城市 100% 一致）。
 * 城市：assets/cn_cities.json（GeoNames 487 个中国城市，省份标签已用同一套多边形校验）。
 */
object CnGeo {

    private data class Ring(val pts: FloatArray, val minX: Float, val minY: Float, val maxX: Float, val maxY: Float)

    private var provRings: Map<String, List<Ring>> = emptyMap()

    data class CityPoint(val name: String, val zh: String, val prov: String, val lat: Double, val lon: Double) {
        val display: String get() = zh.ifBlank { name }
    }

    private var cityPoints: List<CityPoint> = emptyList()

    private var inited = false

    fun init(context: Context, provinces: List<Province>) {
        if (inited) return
        inited = true
        // 1) 省界多边形
        provRings = runCatching {
            val text = context.assets.open("cn_provinces.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONObject(text).optJSONObject("provs") ?: JSONObject()
            val map = HashMap<String, List<Ring>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val pid = keys.next()
                val arr = root.optJSONArray(pid) ?: continue
                val rings = ArrayList<Ring>(arr.length())
                for (i in 0 until arr.length()) {
                    val ring = arr.optJSONArray(i) ?: continue
                    val flat = FloatArray(ring.length() * 2)
                    var minX = Float.MAX_VALUE
                    var minY = Float.MAX_VALUE
                    var maxX = -Float.MAX_VALUE
                    var maxY = -Float.MAX_VALUE
                    for (j in 0 until ring.length()) {
                        val pt = ring.optJSONArray(j) ?: continue
                        val x = pt.optDouble(0).toFloat()
                        val y = pt.optDouble(1).toFloat()
                        flat[j * 2] = x
                        flat[j * 2 + 1] = y
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                    rings.add(Ring(flat, minX, minY, maxX, maxY))
                }
                if (rings.isNotEmpty()) map[pid] = rings
            }
            map
        }.getOrDefault(emptyMap())

        // 2) 城市（GeoNames，带省份标签与中文名）
        cityPoints = runCatching {
            val text = context.assets.open("cn_cities.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val arr = JSONObject(text).optJSONArray("cities") ?: JSONArray()
            val list = ArrayList<CityPoint>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    CityPoint(
                        name = o.getString("n"),
                        zh = o.optString("zh", ""),
                        prov = o.getString("p"),
                        lat = o.getDouble("lat"),
                        lon = o.getDouble("lon"),
                    )
                )
            }
            list
        }.getOrDefault(emptyList())

        // 3) 地区表（区县名 → 地级市 + 省），用于「电台名 → 归属地」匹配
        areas = runCatching {
            val text = context.assets.open("cn_areas.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val arr = JSONObject(text).optJSONArray("areas") ?: JSONArray()
            val list = ArrayList<Area>(arr.length())
            for (i in 0 until arr.length()) {
                val a = arr.optJSONArray(i) ?: continue
                list.add(
                    Area(
                        key = a.optString(0),
                        city = a.optString(1),
                        prov = a.optString(2),
                        isCounty = a.optString(3) == "county",
                    )
                )
            }
            list
        }.getOrDefault(emptyList())

        // 4) 地级市中心坐标（用于 GPS 经纬度 → 地级市名；名称口径与 cn_areas 的 city 字段一致）
        cityCenters = runCatching {
            val text = context.assets.open("cn_city_centers.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val arr = JSONObject(text).optJSONArray("points") ?: JSONArray()
            val map = HashMap<String, MutableList<CityCenter>>()
            for (i in 0 until arr.length()) {
                val p = arr.optJSONArray(i) ?: continue
                map.getOrPut(p.optString(1)) { ArrayList() }.add(CityCenter(p.optString(0), p.optDouble(2), p.optDouble(3)))
            }
            map
        }.getOrDefault(emptyMap())

        // 5) 地级市边界多边形（GCJ-02；ECharts china-cities.json 简化后）：坐标点入判定 → 精确归属地级市
        //    文件约 2.8MB（17 万顶点），放到后台线程异步加载，不阻塞首屏；GeoLocator 判定前会 awaitCityPolys(≤1.5s)
        //    未就绪/加载失败时 cityByPoly 返回 null 自动退回中心点兜底
        val polyCtx = context.applicationContext
        runCatching {
            Thread {
                try {
                    cityPolys = parseCityPolys(polyCtx)
                } catch (_: Throwable) {
                } finally {
                    cityPolyReady.complete(Unit)
                }
            }.apply {
                isDaemon = true
                start()
            }
        }.onFailure { cityPolyReady.complete(Unit) }
    }

    private fun parseCityPolys(context: Context): Map<String, List<CityPoly>> {
        val text = context.assets.open("cn_city_polygons.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        val arr = JSONObject(text).optJSONArray("cities") ?: JSONArray()
        val map = HashMap<String, MutableList<CityPoly>>()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONArray(i) ?: continue
            val city = c.optString(0)
            val prov = c.optString(1)
            val rarr = c.optJSONArray(2) ?: continue
            val rings = ArrayList<Ring>(rarr.length())
            for (j in 0 until rarr.length()) {
                val fa = rarr.optJSONArray(j) ?: continue
                val n = fa.length()
                if (n < 8) continue
                val flat = FloatArray(n)
                var minX = Float.MAX_VALUE
                var minY = Float.MAX_VALUE
                var maxX = -Float.MAX_VALUE
                var maxY = -Float.MAX_VALUE
                for (k in 0 until n) {
                    val v = fa.optDouble(k, 0.0).toFloat()
                    flat[k] = v
                    if ((k and 1) == 0) {
                        if (v < minX) minX = v
                        if (v > maxX) maxX = v
                    } else {
                        if (v < minY) minY = v
                        if (v > maxY) maxY = v
                    }
                }
                rings.add(Ring(flat, minX, minY, maxX, maxY))
            }
            if (rings.isNotEmpty()) map.getOrPut(prov) { ArrayList() }.add(CityPoly(city, rings))
        }
        return map
    }

    private fun inRing(x: Float, y: Float, ring: Ring): Boolean {
        if (x < ring.minX || x > ring.maxX || y < ring.minY || y > ring.maxY) return false
        val p = ring.pts
        val n = p.size / 2
        var inside = false
        var j = n - 1
        var i = 0
        while (i < n) {
            val xi = p[i * 2]
            val yi = p[i * 2 + 1]
            val xj = p[j * 2]
            val yj = p[j * 2 + 1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi + 1e-12f) + xi) {
                inside = !inside
            }
            j = i
            i++
        }
        return inside
    }

    private fun haversine(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val r = 6371.0
        val p1 = Math.toRadians(la1)
        val p2 = Math.toRadians(la2)
        val dp = Math.toRadians(la2 - la1)
        val dl = Math.toRadians(lo2 - lo1)
        val a = Math.sin(dp / 2) * Math.sin(dp / 2) +
            Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2)
        return 2 * r * Math.asin(Math.sqrt(a))
    }

    /**
     * 经纬度 → 省份 id。
     * 先用真实省界多边形精确判定；落在边界外（海面/数据偏差）才退回最近城市所属省。
     */
    /** 只按真实省界多边形判定省份（不 fallback 最近城市；海外/境外返回空，避免把海外坐标误判为中国省） */
    fun provByRing(lat: Double, lon: Double): String {
        if (lat == 0.0 && lon == 0.0) return ""
        val x = lon.toFloat()
        val y = lat.toFloat()
        for ((pid, rings) in provRings) {
            for (r in rings) {
                if (inRing(x, y, r)) return pid
            }
        }
        return ""
    }

    fun provByCoord(lat: Double, lon: Double): String {
        if (lat == 0.0 && lon == 0.0) return ""
        val ring = provByRing(lat, lon)
        if (ring.isNotEmpty()) return ring
        // 兜底：最近城市所属省份（离线近海、边界简化误差时用）
        return nearestCity(lat, lon)?.prov.orEmpty()
    }

    /** 用坐标找最近的城市（中文名优先） */
    fun nearestCity(lat: Double, lon: Double): CityPoint? {
        if (lat == 0.0 && lon == 0.0 || cityPoints.isEmpty()) return null
        var best: CityPoint? = null
        var bestD = Double.MAX_VALUE
        for (c in cityPoints) {
            val d = haversine(lat, lon, c.lat, c.lon)
            if (d < bestD) {
                bestD = d
                best = c
            }
        }
        return best
    }

    fun nearestCityName(lat: Double, lon: Double): String = nearestCity(lat, lon)?.display.orEmpty()

    /** 省内最近地级市名（名称口径与 cn_areas 的 city 字段一致，与电台的 city 字段匹配） */
    fun nearestPrefectureCity(provId: String, lat: Double, lon: Double): String {
        val list = cityCenters[provId] ?: return ""
        var best = ""
        var bestD = Double.MAX_VALUE
        for (c in list) {
            val d = haversine(lat, lon, c.lat, c.lon)
            if (d < bestD) {
                bestD = d
                best = c.name
            }
        }
        return best
    }

    /** 该省全部地级市名（来自 cn_areas 的 city 字段，与电台归属口径一致；用于手动选择城市） */
    fun cityNamesOfProv(provId: String): List<String> {
        val set = LinkedHashSet<String>()
        for (a in areas) if (a.prov == provId && a.city.isNotBlank()) set.add(a.city)
        return set.toList().sorted()
    }

    /**
     * 地级市边界点入判定（入参坐标须与边界数据同为 GCJ-02）：
     * 命中返回该市名（直辖市为 ""），未命中（边界简化/海岛的极端情况）返回 null 交给中心点兜底。
     */
    fun cityByPoly(provId: String, lat: Double, lon: Double): String? {
        val list = cityPolys[provId] ?: return null
        val x = lon.toFloat()
        val y = lat.toFloat()
        for (cp in list) {
            for (r in cp.rings) {
                if (x < r.minX || x > r.maxX || y < r.minY || y > r.maxY) continue
                if (inRing(x, y, r)) return cp.city
            }
        }
        return null
    }

    /**
     * WGS-84（GPS/系统定位）→ GCJ-02（本项目边界/中心点数据坐标系，源自国内地图数据）。
     * 境外坐标原样返回。偏移约 300~600m，用于点入判定前先对齐。
     */
    fun wgs84ToGcj02(lat: Double, lon: Double): Pair<Double, Double> {
        if (lon < 72.004 || lon > 137.8347 || lat < 0.8293 || lat > 55.8271) return lat to lon
        val x = lon - 105.0
        val y = lat - 35.0
        val dLat = transformLat(x, y)
        val dLon = transformLon(x, y)
        val radLat = lat / 180.0 * PI
        var magic = sin(radLat)
        magic = 1 - 0.00669342162296594323 * magic * magic
        val sqrtMagic = sqrt(magic)
        val mgLat = (dLat * 180.0) / ((6378245.0 * (1 - 0.00669342162296594323)) / (magic * sqrtMagic) * PI)
        val mgLon = (dLon * 180.0) / (6378245.0 / sqrtMagic * cos(radLat) * PI)
        return (lat + mgLat) to (lon + mgLon)
    }

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLon(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return ret
    }

    /** 省份 id + 最近城市名（一次算完，避免重复遍历） */
    fun provAndCity(lat: Double, lon: Double): Pair<String, String> {
        val p = provByCoord(lat, lon)
        val c = nearestCity(lat, lon)?.display.orEmpty()
        return p to c
    }

    /**
     * state 字段（英文拼音，如 `Jiangsu Sheng` / `Beijing Shi` / `Guangdong`）→ 省份 id。
     * 这是**归属判定的唯一依据**（不按坐标：广播电台坐标极不可靠）。
     */
    fun provOf(state: String, name: String = ""): String {
        if (state.isBlank()) return ""
        // 规范化：去变音符号（Lüliang → Luliang）、去空格/连字符、去行政后缀
        val s = java.text.Normalizer.normalize(state, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.US)
            .replace(Regex("[\\s\\-_.'’]"), "")
            .replace("sheng", "").replace("shi", "")
            .replace("zizhiqu", "").replace("province", "").replace("autonomousregion", "")
        if (s.isBlank()) return ""
        // 1) 省名精确匹配
        EN_MAP[s]?.let { return it }
        // 2) state 里填的是城市名（Hefei / Nanjing / Guilin 等）
        CITY_TO_PROV[s]?.let { return it }
        // 3) 省名前缀/包含匹配（"jiangsu" / "guangdong" 等）
        for ((k, v) in EN_MAP) {
            if (s.startsWith(k) || s.contains(k)) return v
        }
        // 4) 城市名前缀匹配
        for ((k, v) in CITY_TO_PROV) {
            if (s.startsWith(k)) return v
        }
        return ""
    }

    /** 英文州名（去后缀、小写）→ 省份 id */
    private val EN_MAP: Map<String, String> = mapOf(
        "beijing" to "beijing", "tianjin" to "tianjin", "hebei" to "hebei",
        "shanxi" to "shanxi", "neimenggu" to "neimenggu", "innermongolia" to "neimenggu",
        "neimongol" to "neimenggu",
        "liaoning" to "liaoning", "jilin" to "jilin", "heilongjiang" to "heilongjiang",
        "shanghai" to "shanghai", "jiangsu" to "jiangsu", "zhejiang" to "zhejiang",
        "anhui" to "anhui", "fujian" to "fujian", "jiangxi" to "jiangxi",
        "shandong" to "shandong", "henan" to "henan", "hubei" to "hubei",
        "hunan" to "hunan", "guangdong" to "guangdong", "guangxi" to "guangxi",
        "guangxizhuang" to "guangxi", "hainan" to "hainan", "chongqing" to "chongqing",
        "sichuan" to "sichuan", "guizhou" to "guizhou", "yunnan" to "yunnan",
        "xizang" to "xizang", "tibet" to "xizang", "shaanxi" to "shaanxi",
        "gansu" to "gansu", "qinghai" to "qinghai", "ningxia" to "ningxia",
        "ningxiahui" to "ningxia", "xinjiang" to "xinjiang", "xinjianguygur" to "xinjiang",
    )

    /**
     * state 里偶尔填的是**城市名**（如 `Hefei` / `Nanjing` / `Guilin`）而不是省名，
     * 这里把常见城市名映射到省份，避免它们被误归到「央广与其它」。
     */
    private val CITY_TO_PROV: Map<String, String> = mapOf(
        "hefei" to "anhui", "wuhu" to "anhui", "bengbu" to "anhui", "anqing" to "anhui",
        "huainan" to "anhui", "maanshan" to "anhui", "huaibei" to "anhui", "tongling" to "anhui",
        "huangshan" to "anhui", "chuzhou" to "anhui", "fuyang" to "anhui", "suzhou" to "jiangsu",
        "nanjing" to "jiangsu", "wuxi" to "jiangsu", "changzhou" to "jiangsu", "nantong" to "jiangsu",
        "xuzhou" to "jiangsu", "yangzhou" to "jiangsu", "zhenjiang" to "jiangsu", "taizhou" to "jiangsu",
        "lianyungang" to "jiangsu", "huaian" to "jiangsu", "yancheng" to "jiangsu", "suqian" to "jiangsu",
        "hangzhou" to "zhejiang", "ningbo" to "zhejiang", "wenzhou" to "zhejiang", "jiaxing" to "zhejiang",
        "huzhou" to "zhejiang", "shaoxing" to "zhejiang", "jinhua" to "zhejiang", "quzhou" to "zhejiang",
        "zhoushan" to "zhejiang", "lishui" to "zhejiang", "shangyu" to "zhejiang",
        "jinan" to "shandong", "qingdao" to "shandong", "yantai" to "shandong", "weifang" to "shandong",
        "zibo" to "shandong", "jining" to "shandong", "linyi" to "shandong", "taian" to "shandong",
        "weihai" to "shandong", "zaozhuang" to "shandong", "dongying" to "shandong", "rizhao" to "shandong",
        "liaocheng" to "shandong", "dezhou" to "shandong", "binzhou" to "shandong", "heze" to "shandong",
        "zhengzhou" to "henan", "luoyang" to "henan", "kaifeng" to "henan", "nanyang" to "henan",
        "xinxiang" to "henan", "anyang" to "henan", "shangqiu" to "henan", "xuchang" to "henan",
        "pingdingshan" to "henan", "zhoukou" to "henan", "jiaozuo" to "henan", "xinyang" to "henan",
        "zhumadian" to "henan", "guangzhou" to "guangdong", "shenzhen" to "guangdong",
        "dongguan" to "guangdong", "foshan" to "guangdong", "zhuhai" to "guangdong",
        "zhongshan" to "guangdong", "huizhou" to "guangdong", "shantou" to "guangdong",
        "jiangmen" to "guangdong", "zhanjiang" to "guangdong", "shaoguan" to "guangdong",
        "wuhan" to "hubei", "yichang" to "hubei", "xiangyang" to "hubei", "jingzhou" to "hubei",
        "huangshi" to "hubei", "shiyan" to "hubei", "changsha" to "hunan", "zhuzhou" to "hunan",
        "xiangtan" to "hunan", "hengyang" to "hunan", "shaoyang" to "hunan", "yueyang" to "hunan",
        "changde" to "hunan", "chengdu" to "sichuan", "nanchang" to "jiangxi", "jiujiang" to "jiangxi",
        "ganzhou" to "jiangxi", "yichun" to "jiangxi", "shangrao" to "jiangxi",
        "fuzhou" to "fujian", "xiamen" to "fujian", "quanzhou" to "fujian", "zhangzhou" to "fujian",
        "shenyang" to "liaoning", "dalian" to "liaoning", "anshan" to "liaoning",
        "changchun" to "jilin", "harbin" to "heilongjiang", "shijiazhuang" to "hebei",
        "baoding" to "hebei", "tangshan" to "hebei", "handan" to "hebei", "taiyuan" to "shanxi",
        "xi'an" to "shaanxi", "xian" to "shaanxi", "lanzhou" to "gansu", "xining" to "qinghai",
        "yinchuan" to "ningxia", "urumqi" to "xinjiang", "guiyang" to "guizhou",
        "kunming" to "yunnan", "nanning" to "guangxi", "guilin" to "guangxi", "beihai" to "guangxi",
        "haikou" to "hainan", "sanya" to "hainan", "lhasa" to "xizang", "chuxiong" to "yunnan",
    )

    /**
     * 地区表：区县名 / 地级市名 → 地级市 + 省。
     * 由 assets/cn_areas.json（3356 条，覆盖全国县级及以上）加载。
     */
    private class Area(val key: String, val city: String, val prov: String, val isCounty: Boolean)

    private var areas: List<Area> = emptyList()

    private class CityCenter(val name: String, val lat: Double, val lon: Double)

    private var cityCenters: Map<String, List<CityCenter>> = emptyMap()

    private class CityPoly(val city: String, val rings: List<Ring>)

    @Volatile
    private var cityPolys: Map<String, List<CityPoly>> = emptyMap()

    /** 地级市边界多边形后台加载完成信号（定位判定前最多等 1.5s，失败/超时退回中心点兜底） */
    private val cityPolyReady = CompletableDeferred<Unit>()

    suspend fun awaitCityPolys(timeoutMs: Long = 1500) {
        runCatching { withTimeoutOrNull(timeoutMs) { cityPolyReady.await() } }
    }

    /**
     * 从电台名做关键字匹配，得到 (地级市, 省份 id)。
     *
     * 这是本地台归属的**主要依据**——本地台的名字几乎都带地名：
     *   「怀远人民广播电台」→ 怀远（县）→ 蚌埠市 / 安徽
     *   「合肥交通信息广播」→ 合肥（市）→ 合肥 / 安徽
     * 长名优先（「呼和浩特」优先于「呼和」）。
     */
    /** 中文省名/分组名（如云听 group-title「安徽」「福建」「央广」）→ 省份 id */
    fun provIdOfZhGroup(group: String): String {
        val t = group.trim()
        if (t.isBlank()) return ""
        for ((k, v) in PROV_ZH_ID) if (t == k) return v
        for ((k, v) in PROV_ZH_ID) if (t.startsWith(k) || t.contains(k)) return v
        return ""
    }

    fun areaOf(name: String): Pair<String, String>? {
        if (name.isBlank() || areas.isEmpty()) return null
        for (a in areas) {
            if (name.contains(a.key)) return a.city to a.prov
        }
        return null
    }

    /** 电台名里的地名（匹配到的最长关键字），用于「本市」筛选 */
    fun areaKeyOf(name: String): String {
        if (name.isBlank() || areas.isEmpty()) return ""
        for (a in areas) {
            if (name.contains(a.key)) return a.key
        }
        return ""
    }

    /**
     * 台名里的地名 → 所属**地级市**（「怀远」→「蚌埠」）。
     * 没有匹配返回空串。
     */
    fun cityFromName(name: String): String = areaOf(name)?.first.orEmpty()

    /** 台名里的地名 → 省份 id */
    fun provFromName(name: String): String {
        areaOf(name)?.let { return it.second }
        // 台名直接含省名（「安徽生活广播」）
        for ((k, v) in PROV_ZH_ID) if (name.startsWith(k)) return v
        return ""
    }

    private val PROV_ZH_ID: Map<String, String> = mapOf(
        "北京" to "beijing", "天津" to "tianjin", "上海" to "shanghai", "重庆" to "chongqing",
        "河北" to "hebei", "山西" to "shanxi", "内蒙古" to "neimenggu", "辽宁" to "liaoning",
        "吉林" to "jilin", "黑龙江" to "heilongjiang", "江苏" to "jiangsu", "浙江" to "zhejiang",
        "安徽" to "anhui", "福建" to "fujian", "江西" to "jiangxi", "山东" to "shandong",
        "河南" to "henan", "湖北" to "hubei", "湖南" to "hunan", "广东" to "guangdong",
        "广西" to "guangxi", "海南" to "hainan", "四川" to "sichuan", "贵州" to "guizhou",
        "云南" to "yunnan", "西藏" to "xizang", "陕西" to "shaanxi", "甘肃" to "gansu",
        "青海" to "qinghai", "宁夏" to "ningxia", "新疆" to "xinjiang",
    )

    /**
     * 是否全国性电台（央广 / CCTV / CRI / 中国之声…）。
     * 用于 `state` 为空时区分「央广」和「其他」两个分类。
     */
    fun isNational(name: String): Boolean {
        val n = name.uppercase(Locale.US)
        return n.startsWith("CNR") || n.startsWith("CCTV") || n.startsWith("CRI") ||
            n.startsWith("CGTN") || n.startsWith("CNTV") ||
            name.contains("中国") || name.contains("中央") ||
            name.contains("中国之声") || name.contains("经济之声") || name.contains("音乐之声") ||
            name.contains("中华") || name.contains("神州") ||
            name.contains("国际广播") || name.contains("环球资讯") ||
            n.contains("CHINA RADIO") || n.contains("CHINA NATIONAL")
    }

    /**
     * 从台名里提取**本地地名**（本地台通常带地名，如「怀远人民广播电台」→ 怀远）。
     *
     * 规则：取台名开头的 2~4 个汉字，排除省级名、排除通用词（中国/中央/国际/新闻/交通/音乐…）。
     * 这样「怀远人民广播电台」归到怀远、「合肥交通信息广播」归到合肥，
     * 而「安徽生活广播」会被识别为省级（返回空），交给省台规则处理。
     */
    fun localName(name: String): String {
        if (name.isBlank()) return ""
        // 去掉括号补充说明
        var n = name.replace(Regex("[\\(（\\[【][^\\)）\\]】]*[\\)）\\]】]"), "").trim()
        // 去掉末尾的台标/频率
        n = n.replace(Regex("\\s*(FM|AM)\\s*\\d+(\\.\\d+)?", RegexOption.IGNORE_CASE), "").trim()
        n = n.replace(Regex("\\s*(高清|HLS|AAC|伴音|在线|直播)\\s*", RegexOption.IGNORE_CASE), "").trim()

        // 省级名开头 → 不是城市台
        for (p in PROV_ZH) if (n.startsWith(p)) return ""

        val generic = listOf(
            "中国", "中央", "国际", "环球", "中华", "神州", "全国", "世界", "亚洲", "全球",
            "新闻", "交通", "音乐", "经济", "文艺", "生活", "都市", "体育", "教育", "少儿",
            "乡村", "农村", "民族", "外语", "故事", "评书", "相声", "戏曲", "广播", "电台",
            "电视", "综合", "资讯", "之声", "频率", "经典", "流行", "怀旧", "汽车", "私家",
            "城市", "公共", "应急", "旅游", "健康", "法律", "财经", "股市", "房产", "美食",
            "老年", "青春", "校园", "金曲", "民歌", "古典", "轻音乐", "有声", "听书",
        )
        for (g in generic) if (n.startsWith(g)) return ""

        // 已知城市名优先匹配（最可靠）：「合肥交通信息广播」→ 合肥
        for (c in KNOWN_CITIES) {
            if (n.startsWith(c)) return c
        }

        // 否则取开头连续汉字，但要**切掉紧跟的通用后缀**
        val m = Regex("^[\\u4e00-\\u9fa5]{2,6}").find(n) ?: return ""
        var token = m.value
        // 「怀远人民广播电台」→ 去掉尾部的「人民」
        for (suf in listOf("人民", "县", "市", "地区", "自治县", "自治州")) {
            if (token.endsWith(suf) && token.length > suf.length + 1) {
                token = token.removeSuffix(suf)
            }
        }
        // 剩下的部分要以台名类词语开头，才认为前面是地名
        val after = n.removePrefix(m.value)
        val isPlaceLike = listOf(
            "人民广播", "广播", "电台", "交通", "新闻", "综合", "音乐", "生活",
            "经济", "文艺", "都市", "故事", "之声", "城市", "人民", "县", "市",
        ).any { after.startsWith(it) }
        if (!isPlaceLike) return ""
        if (generic.any { token.contains(it) }) return ""
        if (token.length < 2) return ""
        return token
    }

    /**
     * 已知本地地名（市/县/区/镇），用于精确匹配台名开头。
     * 本地台命名习惯：「<地名><类型>广播」，如「合肥交通信息广播」「怀远人民广播电台」。
     */
    private val KNOWN_CITIES: List<String> = listOf(
        // 安徽
        "怀远", "合肥", "芜湖", "蚌埠", "安庆", "淮南", "马鞍山", "淮北", "铜陵", "黄山",
        "滁州", "阜阳", "宿州", "六安", "亳州", "池州", "宣城", "义安", "桐城", "天长",
        "明光", "界首", "宁国", "广德", "无为", "巢湖", "庐江", "肥东", "肥西", "长丰",
        // 江苏
        "南京", "苏州", "无锡", "常州", "南通", "徐州", "扬州", "镇江", "泰州", "盐城",
        "淮安", "连云港", "宿迁", "江阴", "宜兴", "昆山", "常熟", "张家港", "太仓",
        // 浙江
        "杭州", "宁波", "温州", "嘉兴", "湖州", "绍兴", "金华", "衢州", "舟山", "丽水",
        "义乌", "慈溪", "余姚", "诸暨", "上虞", "瑞安", "乐清", "温岭",
        // 山东
        "济南", "青岛", "烟台", "潍坊", "淄博", "济宁", "临沂", "泰安", "威海", "枣庄",
        "东营", "日照", "聊城", "德州", "滨州", "菏泽",
        // 河南
        "郑州", "洛阳", "开封", "南阳", "新乡", "安阳", "商丘", "许昌", "平顶山", "周口",
        "焦作", "信阳", "驻马店", "三门峡", "濮阳", "漯河", "鹤壁",
        // 广东
        "广州", "深圳", "东莞", "佛山", "珠海", "中山", "惠州", "汕头", "江门", "湛江",
        "韶关", "茂名", "肇庆", "梅州", "汕尾", "河源", "阳江", "清远", "潮州", "揭阳",
        // 湖北
        "武汉", "宜昌", "襄阳", "荆州", "黄石", "十堰", "孝感", "荆门", "鄂州", "黄冈",
        "咸宁", "随州", "恩施",
        // 湖南
        "长沙", "株洲", "湘潭", "衡阳", "邵阳", "岳阳", "常德", "张家界", "益阳", "郴州",
        "永州", "怀化", "娄底", "湘西",
        // 四川 / 重庆
        "成都", "重庆", "绵阳", "德阳", "自贡", "泸州", "南充", "宜宾", "乐山", "达州",
        "内江", "遂宁", "眉山", "广元", "雅安", "巴中", "资阳",
        // 福建
        "福州", "厦门", "泉州", "漳州", "莆田", "三明", "龙岩", "南平", "宁德",
        // 江西
        "南昌", "九江", "赣州", "宜春", "上饶", "萍乡", "新余", "景德镇", "吉安", "抚州", "鹰潭",
        // 河北
        "石家庄", "保定", "唐山", "邯郸", "邢台", "沧州", "廊坊", "衡水", "张家口", "承德",
        "秦皇岛",
        // 山西
        "太原", "大同", "阳泉", "长治", "晋城", "朔州", "晋中", "运城", "忻州", "临汾", "吕梁",
        // 辽宁 / 吉林 / 黑龙江
        "沈阳", "大连", "鞍山", "抚顺", "本溪", "丹东", "锦州", "营口", "阜新", "辽阳",
        "盘锦", "铁岭", "朝阳", "葫芦岛",
        "长春", "吉林", "四平", "通化", "白山", "松原", "白城",
        "哈尔滨", "齐齐哈尔", "牡丹江", "佳木斯", "大庆", "鸡西", "鹤岗", "双鸭山",
        "伊春", "七台河", "绥化", "黑河",
        // 西北 / 西南
        "西安", "咸阳", "宝鸡", "渭南", "汉中", "延安", "榆林", "安康", "商洛",
        "兰州", "天水", "白银", "酒泉", "张掖", "武威", "平凉", "庆阳",
        "西宁", "银川", "石嘴山", "吴忠", "固原", "中卫", "乌鲁木齐", "克拉玛依",
        "拉萨", "昆明", "曲靖", "玉溪", "丽江", "普洱", "临沧", "楚雄", "大理",
        "贵阳", "遵义", "安顺", "六盘水", "凯里", "都匀",
        "南宁", "柳州", "桂林", "北海", "梧州", "防城港", "钦州", "贵港", "玉林",
        "百色", "贺州", "河池", "来宾", "崇左", "海口", "三亚", "儋州",
        // 内蒙古
        "呼和浩特", "包头", "乌海", "赤峰", "通辽", "鄂尔多斯", "呼伦贝尔", "巴彦淖尔",
        "乌兰察布", "大港",
    )

    /** 省级名（中文），用于排除「安徽生活广播」这类省台 */
    private val PROV_ZH = listOf(
        "北京", "天津", "上海", "重庆", "河北", "山西", "内蒙古", "辽宁", "吉林", "黑龙江",
        "江苏", "浙江", "安徽", "福建", "江西", "山东", "河南", "湖北", "湖南", "广东",
        "广西", "海南", "四川", "贵州", "云南", "西藏", "陕西", "甘肃", "青海", "宁夏", "新疆",
    )

    /**
     * state 字段里如果是**城市名**（如 `Hefei` / `Nanjing`），返回其中文城市名；
     * 如果只到省级（`Anhui Sheng`）或为空，返回空串——**绝不用坐标推城市**。
     */
    fun cityOf(state: String): String {
        if (state.isBlank()) return ""
        val s = java.text.Normalizer.normalize(state, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.US)
            .replace(Regex("[\\s\\-_.'’]"), "")
            .replace("sheng", "").replace("shi", "")
            .replace("zizhiqu", "").replace("province", "").replace("autonomousregion", "")
        if (s.isBlank()) return ""
        // 省名 → 不是城市
        if (EN_MAP.containsKey(s)) return ""
        for (k in EN_MAP.keys) if (s.startsWith(k) || s.contains(k)) return ""
        // 城市名 → 返回中文名
        CITY_ZH[s]?.let { return it }
        for ((k, v) in CITY_ZH) if (s.startsWith(k)) return v
        return ""
    }

    /** 英/拼音城市名（规范化后）→ 中文城市名 */
    private val CITY_ZH: Map<String, String> = mapOf(
        "hefei" to "合肥", "wuhu" to "芜湖", "bengbu" to "蚌埠", "anqing" to "安庆",
        "huainan" to "淮南", "maanshan" to "马鞍山", "huaibei" to "淮北", "tongling" to "铜陵",
        "huangshan" to "黄山", "chuzhou" to "滁州", "fuyang" to "阜阳", "suzhou" to "苏州",
        "nanjing" to "南京", "wuxi" to "无锡", "changzhou" to "常州", "nantong" to "南通",
        "xuzhou" to "徐州", "yangzhou" to "扬州", "zhenjiang" to "镇江", "taizhou" to "泰州",
        "lianyungang" to "连云港", "huaian" to "淮安", "yancheng" to "盐城", "suqian" to "宿迁",
        "hangzhou" to "杭州", "ningbo" to "宁波", "wenzhou" to "温州", "jiaxing" to "嘉兴",
        "huzhou" to "湖州", "shaoxing" to "绍兴", "jinhua" to "金华", "quzhou" to "衢州",
        "zhoushan" to "舟山", "lishui" to "丽水", "shangyu" to "上虞",
        "jinan" to "济南", "qingdao" to "青岛", "yantai" to "烟台", "weifang" to "潍坊",
        "zibo" to "淄博", "jining" to "济宁", "linyi" to "临沂", "taian" to "泰安",
        "weihai" to "威海", "zaozhuang" to "枣庄", "dongying" to "东营", "rizhao" to "日照",
        "liaocheng" to "聊城", "dezhou" to "德州", "binzhou" to "滨州", "heze" to "菏泽",
        "zhengzhou" to "郑州", "luoyang" to "洛阳", "kaifeng" to "开封", "nanyang" to "南阳",
        "xinxiang" to "新乡", "anyang" to "安阳", "shangqiu" to "商丘", "xuchang" to "许昌",
        "pingdingshan" to "平顶山", "zhoukou" to "周口", "jiaozuo" to "焦作", "xinyang" to "信阳",
        "zhumadian" to "驻马店", "guangzhou" to "广州", "shenzhen" to "深圳",
        "dongguan" to "东莞", "foshan" to "佛山", "zhuhai" to "珠海", "zhongshan" to "中山",
        "huizhou" to "惠州", "shantou" to "汕头", "jiangmen" to "江门", "zhanjiang" to "湛江",
        "shaoguan" to "韶关", "wuhan" to "武汉", "yichang" to "宜昌", "xiangyang" to "襄阳",
        "jingzhou" to "荆州", "huangshi" to "黄石", "shiyan" to "十堰",
        "changsha" to "长沙", "zhuzhou" to "株洲", "xiangtan" to "湘潭", "hengyang" to "衡阳",
        "shaoyang" to "邵阳", "yueyang" to "岳阳", "changde" to "常德", "chengdu" to "成都",
        "nanchang" to "南昌", "jiujiang" to "九江", "ganzhou" to "赣州", "yichun" to "宜春",
        "shangrao" to "上饶", "fuzhou" to "福州", "xiamen" to "厦门", "quanzhou" to "泉州",
        "zhangzhou" to "漳州", "shenyang" to "沈阳", "dalian" to "大连", "anshan" to "鞍山",
        "changchun" to "长春", "harbin" to "哈尔滨", "shijiazhuang" to "石家庄",
        "baoding" to "保定", "tangshan" to "唐山", "handan" to "邯郸", "taiyuan" to "太原",
        "xian" to "西安", "lanzhou" to "兰州", "xining" to "西宁", "yinchuan" to "银川",
        "urumqi" to "乌鲁木齐", "guiyang" to "贵阳", "kunming" to "昆明",
        "nanning" to "南宁", "guilin" to "桂林", "beihai" to "北海",
        "haikou" to "海口", "sanya" to "三亚", "lhasa" to "拉萨", "chuxiong" to "楚雄",
        "baoji" to "宝鸡", "xianyang" to "咸阳", "weinan" to "渭南", "hanzhong" to "汉中",
        "yulin" to "榆林", "ankang" to "安康", "shangluo" to "商洛", "tianshui" to "天水",
        "baiyin" to "白银", "jiuquan" to "酒泉", "baoshan" to "保山", "zhaotong" to "昭通",
        "lijiang" to "丽江", "puer" to "普洱", "lincang" to "临沧", "qujing" to "曲靖",
        "yuxi" to "玉溪", "zunyi" to "遵义", "anshun" to "安顺", "lvliang" to "吕梁",
        "luliang" to "吕梁", "datong" to "大同", "yangquan" to "阳泉", "changzhi" to "长治",
        "jincheng" to "晋城", "shuozhou" to "朔州", "jinzhong" to "晋中",
        "yuncheng" to "运城", "xinzhou" to "忻州", "linfen" to "临汾",
        "hohhot" to "呼和浩特", "baotou" to "包头", "wuhai" to "乌海", "chifeng" to "赤峰",
        "tongliao" to "通辽", "ordos" to "鄂尔多斯", "hulunbuir" to "呼伦贝尔",
        "qiqihar" to "齐齐哈尔", "mudanjiang" to "牡丹江", "jiamusi" to "佳木斯", "daqing" to "大庆",
        "siping" to "四平", "tonghua" to "通化", "baishan" to "白山", "songyuan" to "松原",
        "fushun" to "抚顺", "benxi" to "本溪", "dandong" to "丹东", "jinzhou" to "锦州",
        "yingkou" to "营口", "fuxin" to "阜新", "liaoyang" to "辽阳",
        "xingtai" to "邢台", "cangzhou" to "沧州", "langfang" to "廊坊", "hengshui" to "衡水",
        "zhangjiakou" to "张家口", "chengde" to "承德", "qinhuangdao" to "秦皇岛",
        "nanping" to "南平", "putian" to "莆田", "sanming" to "三明", "longyan" to "龙岩",
        "ningde" to "宁德", "wuzhou" to "梧州", "fangchenggang" to "防城港", "qinzhou" to "钦州",
        "guigang" to "贵港", "yulin2" to "玉林", "baise" to "百色", "hezhou" to "贺州",
        "hechi" to "河池", "laibin" to "来宾", "chongzuo" to "崇左",
        "shizuishan" to "石嘴山", "wuzhong" to "吴忠", "guyuan" to "固原", "zhongwei" to "中卫",
        "karamay" to "克拉玛依", "turpan" to "吐鲁番", "hami" to "哈密",
        "kashgar" to "喀什", "aksu" to "阿克苏", "yining" to "伊宁",
    )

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
        return null
    }
}

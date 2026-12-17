package com.chunlei.radio.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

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
    fun provByCoord(lat: Double, lon: Double): String {
        if (lat == 0.0 && lon == 0.0) return ""
        val x = lon.toFloat()
        val y = lat.toFloat()
        for ((pid, rings) in provRings) {
            for (r in rings) {
                if (inRing(x, y, r)) return pid
            }
        }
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

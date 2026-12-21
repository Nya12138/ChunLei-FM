package com.chunlei.radio.data

/**
 * 央广卫星 CDN（satellitepull.cnr.cn）地方台直播渠道。
 * 150 个省市/类型电台的编码表（如 福建新闻广播 → wx32fjxwgb，安徽交通广播 → wxahjtgb），
 * 直播地址规律：https://satellitepull.cnr.cn/live/{code}/playlist.m3u8（HLS，约 230kbps）。
 * 匹配时对名称做归一化（去括号/高清等后缀，“新闻综合”→“新闻”）。
 */
object CnrSatellite {
    private val CODES: Map<String, String> = mapOf(
        "江西交通广播" to "wx32jiangxjtgb",
        "江西音乐广播" to "wx32jiangxyygb",
        "江西新闻广播" to "wx32jiangxxwgb",
        "安徽小说评书" to "wxahxspsgb",
        "安徽交通广播" to "wxahjtgb",
        "安徽经济广播" to "wxahjjgb",
        "安徽旅游广播" to "wxahlygb",
        "安徽农村广播" to "wxahncgb",
        "安徽生活广播" to "wxahshgb",
        "安徽戏曲广播" to "wxahxqgb",
        "安徽音乐广播" to "wxahyygb",
        "安徽之声" to "wxahxxgb",
        "北京城市广播" to "wxbjcsfwgl",
        "北京新闻广播" to "wxbjxwgb",
        "重庆都市广播" to "wxcqdsgb",
        "重庆经济广播" to "wxcqjjgb",
        "重庆文艺广播" to "wxcqwygb",
        "重庆新闻广播" to "wxcqxwgb",
        "重庆音乐广播" to "wxcqyygb",
        "福建东南广播" to "wx32fjdngb",
        "福建都市广播" to "wx32fjdndsgb",
        "福建交通广播" to "wx32fjdnjtgb",
        "福建财经961" to "wx32fjdnjjgb",
        "福建汽车音乐" to "wx32fjdnyygb",
        "福建新闻广播" to "wx32fjxwgb",
        "甘肃都市调频" to "wxgsdstb",
        "甘肃黄河之声" to "wxgshhzs",
        "甘肃交通广播" to "wxgsjtgb",
        "甘肃农村广播" to "wxgsncgb",
        "甘肃青春调频" to "wxgsqcgb",
        "甘肃新闻综合" to "wxgsxwzhgb",
        "广东城市之声" to "wxgdcszs",
        "广东股市广播" to "wxgdgsgb",
        "广东南粤之声" to "wxnyzs",
        "广东文体广播" to "wxgdwtgb",
        "广东新闻广播" to "wxgdxwgb",
        "广东音乐之声" to "wxgdyyzs",
        "南方生活广播" to "wxgdnfshgb",
        "深圳飞扬971" to "wxszfy971",
        "深圳交通频率" to "wxszjjpl",
        "深圳私家车" to "wxszsjcgb",
        "羊城交通广播" to "wxgdycjtt",
        "珠江经济台" to "wxgdzjjjt",
        "广西对外广播" to "wx32gxdwgb",
        "广西交通广播" to "wx32gxjtgb",
        "广西教育生活" to "wx32gbjyshgb",
        "广西经济广播" to "wx32gxjjgb",
        "广西人民广播" to "wx32gxrmgb",
        "广西文艺广播" to "wx32gxwygb",
        "贵州都市广播" to "wx32gzqcgb",
        "贵州故事广播" to "wx32gzgsgb",
        "贵州经济广播" to "wx32gzjjgb",
        "贵州旅游广播" to "wx32gzlygb",
        "贵州音乐广播" to "wx32gzyygb",
        "贵州综合广播" to "wx32gzwxwzhgb",
        "海南交通广播" to "wxhainjtgb",
        "海南新闻广播" to "wxhainxwgb",
        "海南音乐广播" to "wxhainyygb",
        "河北交通广播" to "wxhebjtgb",
        "河北经济广播" to "wxhebjjgb",
        "河北生活广播" to "wxhebshgb",
        "河北文艺广播" to "wxhebwygb",
        "河北音乐广播" to "wxhebyygb",
        "河北综合广播" to "wxhebzhgb",
        "河南经济广播" to "wxhnjjgb",
        "河南旅游广播" to "wxhnlygb",
        "河南农村广播" to "wxhnncgb",
        "河南戏曲广播" to "wxhnxqgb",
        "河南新闻广播" to "wxhnxwgb",
        "河南信息广播" to "wxhnxxgb",
        "黑龙江爱家调频" to "wx32hljajgb",
        "黑龙江朝鲜语" to "wx32hljcygb",
        "黑龙江高校广播" to "wx32hljgxgb",
        "黑龙江交通广播" to "wx32hljjtgb",
        "黑龙江女性广播" to "wx32hljnxgb",
        "黑龙江私家车" to "wx32hljsjcgb",
        "黑龙江乡村广播" to "wx32hljxcgb",
        "黑龙江新闻广播" to "wx32hljxwgb",
        "黑龙江音乐广播" to "wx32hljyygb",
        "楚天交通广播" to "wx32hubctjtgb",
        "楚天音乐广播" to "wx32hubctyygb",
        "湖北交通广播" to "wx32hubjtgb",
        "湖北经典音乐" to "wx32hubyygb",
        "湖北经济广播" to "wx32hubjjgb",
        "湖北农村广播" to "wx32hubncgb",
        "湖北之声" to "wx32hubzsgb",
        "湖南交通广播" to "wx32hunjtgb",
        "湖南金鹰之声" to "wx32955",
        "湖南经济广播" to "wx32hunjjgb",
        "湖南潇湘之声" to "wx32hunyygb",
        "湖南新闻广播" to "wx32hunxwgb",
        "吉林交通广播" to "wxjljtgb",
        "吉林经济广播" to "wxjljjgb",
        "吉林乡村广播" to "wxjlxcgb",
        "吉林新闻综合" to "wxjlxwzhgb",
        "延边文艺广播" to "wxybwyshgb",
        "延边新闻广播" to "wxybxwgb",
        "江苏财经广播" to "wx32jscjgb",
        "江苏故事广播" to "wx32jsgsgb",
        "江苏健康广播" to "wx32jsjkgb",
        "江苏交通广播" to "wx32jsjtgb",
        "江苏金陵之声" to "wx32jsqctp",
        "江苏经典流行音乐" to "wx32jsjdlxyy",
        "江苏文艺广播" to "wx32jswygb",
        "江苏新闻广播" to "wx32jsxwgb",
        "江苏新闻综合" to "wx32jsxwzhgb",
        "江苏音乐广播" to "wx32jsyygb",
        "辽宁交通广播" to "wxlnjtgb",
        "辽宁经济广播" to "wxlnjjtb",
        "辽宁文艺广播" to "wxlnwygb",
        "辽宁乡村广播" to "wxlnxcgb",
        "辽宁之声" to "wxlnzhgb",
        "内蒙古汉语广播" to "wx32nmghyzhxwgb",
        "内蒙古交通之声" to "wx32nmgjtgb",
        "内蒙古绿野之声" to "wx32nmglyzs",
        "内蒙古音乐之声" to "wx32nmgyygb",
        "宁夏都市广播" to "wxnxdsgb",
        "宁夏经济广播" to "wxnxjjgb",
        "宁夏新闻广播" to "wxnxxwgb",
        "宁夏音乐广播" to "wxnxyygb",
        "青海交通音乐" to "wx32qhjtyygb",
        "青海经济广播" to "wx32qhjjgb",
        "青海之声" to "wx32qhwxzhgb",
        "山东交通广播" to "wxsdjtgb",
        "山东经济广播" to "wxsdjjgb",
        "山东体育休闲" to "wxsdtyxxgb",
        "山东文艺广播" to "wxsdwyssgb",
        "山东乡村广播" to "wxsdxcgb",
        "山西综合广播" to "wxssxxwgb",
        "陕西交通广播" to "wxsxxjtgb",
        "陕西经济广播" to "wxsxxjjgb",
        "陕西农村广播" to "wxsxxncgb",
        "陕西青春广播" to "wxsxxqcgb",
        "陕西新闻广播" to "wxsxxxwgb",
        "陕西音乐广播" to "wxsxxyygb",
        "上海东方广播" to "wx32dfgbdt",
        "上海新闻广播" to "wx32shrmgb",
        "第一财经广播" to "wx32dycjgb",
        "四川交通广播" to "wxscjtgb",
        "四川民族频率" to "wxscmzgb",
        "四川私家车925" to "wxsc925",
        "西藏汉语广播" to "wxxzhygb",
        "兵团综合广播" to "wxbtzs",
        "新疆交通广播" to "wxxjjtgb",
        "新疆绿色广播" to "wxxjlsgb",
        "新疆私家车广播" to "wxxjsjcgb",
        "新疆新闻广播" to "wxxjxwgb",
        "浙江女主播电台" to "wxzj1045",
        "浙江悦动之音" to "wxzj968",
        "浙江之声" to "wxzjzs"
    )

    private fun norm(s: String): String = s
        .replace("（HLS）", "").replace("(HLS)", "")
        .replace("高清", "").replace("标清", "").replace("超清", "")
        .replace(" ", "").trim()

    private fun variants(name: String): List<String> {
        val out = LinkedHashSet<String>()
        val a = norm(name)
        out.add(a)
        out.add(a.replace("新闻综合广播", "新闻广播"))
        out.add(a.replace("新闻综合", "新闻"))
        out.add(a.replace("综合广播", "新闻广播"))
        out.add(a.replace("综合", ""))
        out.add(a.replace("广播", ""))
        return out.filter { it.isNotEmpty() }
    }

    /** 按台名查央广卫星 CDN 直播地址（精确优先，次选包含匹配） */
    fun urlsFor(name: String): List<String> {
        val keys = CODES.keys
        val vars = variants(name)
        val hit: List<String> = vars.firstNotNullOfOrNull { v -> CODES[v]?.let { c -> listOf(c) } }
            ?: keys.firstOrNull { k -> vars.any { v -> norm(k) == v } }?.let { listOf(CODES[it]!!) }
            ?: keys.filter { k ->
                val kn = norm(k)
                vars.any { v -> kn.contains(v) || (v.contains(kn) && kn.length >= 4) }
            }.sortedByDescending { it.length }.take(1).map { CODES[it]!! }
        return hit.distinct().map { "https://satellitepull.cnr.cn/live/$it/playlist.m3u8" }
    }
}

package com.chunlei.radio.data

import java.util.Locale

/**
 * 电台显示格式化（UI、通知、兜底队列共用）。
 * 原则：频率只展示数据源里**真实标注**的 FM / AM 频点；没有频点的电台不再生成任何虚拟数字。
 */
object StationFmt {

    private val re = Regex("(FM|AM)\\s*(\\d{2,4}(?:\\.\\d)?)", RegexOption.IGNORE_CASE)

    private data class Parsed(val band: String, val number: String)

    /** 解析并校验真实频点；无效/缺失/短波等一律返回 null */
    private fun parse(st: Station?): Parsed? {
        if (st == null) return null
        val m = re.find(st.freq) ?: return null
        val band = m.groupValues[1].uppercase(Locale.US)
        val num = m.groupValues[2]
        return if (band == "FM") {
            val v = num.toFloatOrNull() ?: return null
            if (v in 87.5f..108.5f) Parsed("FM", String.format(Locale.US, "%.1f", v)) else null
        } else {
            val n = num.substringBefore('.').toIntOrNull() ?: return null
            if (n in 500..1700) Parsed("AM", n.toString()) else null
        }
    }

    /** 是否有可信的真实频点 */
    fun hasFreq(st: Station?): Boolean = parse(st) != null

    /** 波段：FM / AM；无频点返回空串 */
    fun bandOf(st: Station): String = parse(st)?.band ?: ""

    /** 大字频率：FM 一位小数（105.2）、AM 整数（846）；无真实频点返回空串 */
    fun freqText(st: Station?): String = parse(st)?.number ?: ""

    /** 行/卡片标签：FM105.2、AM846；无频点返回空串 */
    fun tagOf(st: Station): String {
        val p = parse(st) ?: return ""
        return p.band + p.number
    }

    /**
     * 用户输入 → 规范频点：
     *   "" → ""（清除）
     *   "100.4" / "FM100.4" / "100.4FM" → "FM100.4"
     *   "846" / "AM846" → "AM846"
     *   非法 → null
     * 无前缀时：87.5–108.5 判 FM，500–1700 的整数判 AM。
     */
    fun normalizeInput(raw: String): String? {
        var s = raw.trim().uppercase(Locale.US).replace(" ", "")
        if (s.isEmpty()) return ""
        var band = ""
        if (s.startsWith("FM")) {
            band = "FM"; s = s.removePrefix("FM")
        } else if (s.startsWith("AM")) {
            band = "AM"; s = s.removePrefix("AM")
        }
        if (s.endsWith("FM")) {
            band = "FM"; s = s.removeSuffix("FM")
        } else if (s.endsWith("AM")) {
            band = "AM"; s = s.removeSuffix("AM")
        }
        val hasDot = s.contains('.')
        val v = s.toFloatOrNull() ?: return null
        return when (band) {
            "FM" -> if (v in 87.5f..108.5f) "FM" + String.format(Locale.US, "%.1f", v) else null
            "AM" -> if (!hasDot && v.toInt() in 500..1700) "AM" + (v.toInt().toString()) else null
            else -> when {
                v in 87.5f..108.5f -> "FM" + String.format(Locale.US, "%.1f", v)
                !hasDot && v.toInt() in 500..1700 -> "AM" + (v.toInt().toString())
                else -> null
            }
        }
    }

    /** "广州 · 广东 · 交通广播"（无城市则省略城市） */
    fun subtitle(st: Station, provName: String): String {
        val sb = StringBuilder()
        if (st.city.isNotBlank()) sb.append(st.city).append(" · ")
        sb.append(provName).append(" · ").append(Cats.label(st.cat))
        return sb.toString()
    }

    /** "广东 · 广州 · 交通广播"（副标题/通知用） */
    fun regionLine(st: Station, provName: String): String {
        val sb = StringBuilder(provName)
        if (st.city.isNotBlank()) sb.append(" · ").append(st.city)
        sb.append(" · ").append(Cats.label(st.cat))
        return sb.toString()
    }
}

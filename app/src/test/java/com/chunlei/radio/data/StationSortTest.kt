package com.chunlei.radio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 首页电台排序：模式校验、名称正倒序（拼音/字母）、手动顺序投影与 ↑↓ 调序、切模式保留手动顺序 */
class StationSortTest {

    private fun st(id: String, name: String, city: String = "") = Station(
        id = id, name = name, prov = "ah", city = city, cat = "music", url = "http://example.com/$id",
    )

    private fun ids(list: List<Station>) = list.map { it.id }

    @Test
    fun normalizeAndLabelsCoverAllModes() {
        assertEquals(listOf("default", "nameAsc", "nameDesc", "manual"), StationSort.MODES)
        for (m in StationSort.MODES) {
            assertEquals(m, StationSort.normalize(m))
            assertTrue(StationSort.label(m).isNotBlank())
            assertTrue(StationSort.desc(m).isNotBlank())
        }
        assertEquals("默认顺序", StationSort.label(""))
        assertEquals(StationSort.DEFAULT, StationSort.normalize("bogus"))
        assertEquals(StationSort.DEFAULT, StationSort.normalize("NAMES_ASC"))
    }

    @Test
    fun defaultKeepsOriginalOrder() {
        val list = listOf(st("c", "丙台"), st("a", "甲台"), st("b", "乙台"))
        val out = StationSort.apply(list, StationSort.DEFAULT, listOf("b", "c", "a"))
        assertSame(list, out)
        assertEquals(listOf("c", "a", "b"), ids(out))
    }

    @Test
    fun nameAscUsesChinesePinyinOrderNotCodepoint() {
        // 「安徽」拼音 an 排在「北京」bei 前面；按 Unicode 码点则北京(5317) 在安徽(5B89) 前面
        val list = listOf(
            st("zj", "浙江之声"), st("bj", "北京音乐广播"), st("ah", "安徽之声"),
            st("sh", "上海交通广播"), st("tj", "天津广播"),
        )
        assertEquals(listOf("ah", "bj", "sh", "tj", "zj"), ids(StationSort.apply(list, StationSort.NAME_ASC, emptyList())))
    }

    @Test
    fun nameAscSortsLatinCaseInsensitively() {
        val list = listOf(st("z", "Zebra FM"), st("a", "alpha FM"), st("b", "Beta FM"))
        assertEquals(listOf("a", "b", "z"), ids(StationSort.apply(list, StationSort.NAME_ASC, emptyList())))
    }

    @Test
    fun nameDescIsReverseOfAscForDistinctNames() {
        val list = listOf(st("zj", "浙江之声"), st("bj", "北京音乐广播"), st("ah", "安徽之声"), st("sh", "上海交通广播"))
        val asc = ids(StationSort.apply(list, StationSort.NAME_ASC, emptyList()))
        val desc = ids(StationSort.apply(list, StationSort.NAME_DESC, emptyList()))
        assertEquals(listOf("ah", "bj", "sh", "zj"), asc)
        assertEquals(asc.reversed(), desc)
    }

    @Test
    fun manualOrderAppliedAndUnknownStationsAppendedInOriginalOrder() {
        val list = listOf(st("a", "甲"), st("b", "乙"), st("c", "丙"), st("d", "丁"))
        // 手动顺序只收录了 c、a：其余 b、d 未收录，按传入原顺序排在其后
        assertEquals(listOf("c", "a", "b", "d"), ids(StationSort.apply(list, StationSort.MANUAL, listOf("c", "a"))))
        // 手动顺序含列表里不存在的 id 不影响结果
        assertEquals(listOf("b", "c", "a", "d"), ids(StationSort.apply(list, StationSort.MANUAL, listOf("zzz", "b", "c", "a"))))
        // 空手动顺序 → 保持原顺序
        assertEquals(listOf("a", "b", "c", "d"), ids(StationSort.apply(list, StationSort.MANUAL, emptyList())))
    }

    @Test
    fun manualOrderIgnoresDuplicatesBlanksAndCapsSize() {
        assertEquals(listOf("c", "a"), StationSort.sanitize(listOf("", "c", "c", "a", " ")))
        // 重复只按第一次出现计位
        val list = listOf(st("a", "甲"), st("b", "乙"), st("c", "丙"))
        assertEquals(listOf("c", "a", "b"), ids(StationSort.apply(list, StationSort.MANUAL, listOf("c", "c", "a"))))
        // 上限截断
        val big = (1..StationSort.MAX_MANUAL_ORDER + 50).map { "id$it" }
        assertEquals(StationSort.MAX_MANUAL_ORDER, StationSort.sanitize(big).size)
    }

    @Test
    fun switchingModesKeepsManualArrangement() {
        val list = listOf(st("a", "安徽"), st("b", "北京"), st("c", "上海"), st("d", "天津"))
        val manual = listOf("d", "b", "a", "c")
        val manualOut = ids(StationSort.apply(list, StationSort.MANUAL, manual))
        assertEquals(listOf("d", "b", "a", "c"), manualOut)
        // 切到默认 / 名称模式不会改写 manualOrder；切回手动排序仍是上次的手动排列
        StationSort.apply(list, StationSort.DEFAULT, manual)
        StationSort.apply(list, StationSort.NAME_ASC, manual)
        StationSort.apply(list, StationSort.NAME_DESC, manual)
        assertEquals(manual, manual)
        assertEquals(manualOut, ids(StationSort.apply(list, StationSort.MANUAL, manual)))
    }

    @Test
    fun moveSwapsVisibleItemAndKeepsNonVisibleSlots() {
        // 全局手动顺序含其它芯片的台（x/y/z），当前列表只可见 a/b/c
        val order = listOf("x", "a", "y", "b", "c", "z")
        val visible = listOf("a", "b", "c")
        // 当前可见顺序 a,b,c → b 上移 → b,a,c；x/y/z 槽位不变：x,b,y,a,c,z
        val up = StationSort.move(order, visible, "b", -1)
        assertEquals(listOf("x", "b", "y", "a", "c", "z"), up)
        // 再让 a 下移 #1：可见顺序 b,a,c → b,c,a → x,b,y,c,a,z
        assertEquals(listOf("x", "b", "y", "c", "a", "z"), StationSort.move(up, visible, "a", 1))
    }

    @Test
    fun moveBoundariesAndInvalidTargetsAreNoOps() {
        val order = listOf("x", "a", "b", "c")
        val visible = listOf("a", "b", "c")
        // 顶行上移 / 底行下移 / 非本列表电台 / delta=0 → 原样返回
        assertSame(order, StationSort.move(order, visible, "a", -1))
        assertSame(order, StationSort.move(order, visible, "c", 1))
        assertSame(order, StationSort.move(order, visible, "x", -1))
        assertSame(order, StationSort.move(order, visible, "nope", 1))
        assertSame(order, StationSort.move(order, visible, "b", 0))
    }

    @Test
    fun moveSeedsOrderWhenManualOrderIsEmpty() {
        val visible = listOf("a", "b", "c")
        // 手动顺序为空：可见列表按传入顺序参与调序，首次上/下移直接把可见列表（重排后）写成全局顺序
        assertEquals(listOf("a", "c", "b"), StationSort.move(emptyList(), visible, "c", -1))
        assertEquals(listOf("b", "a", "c"), StationSort.move(emptyList(), visible, "a", 1))
    }

    @Test
    fun moveAppendsVisibleItemsMissingFromManualOrder() {
        // 手动顺序只收录了 a；可见项 b、c 未收录（先按原顺序排在 a 之后）→ 对 c 上移：a,b,c → a,c,b
        val order = listOf("a", "x")
        val visible = listOf("a", "b", "c")
        assertEquals(listOf("a", "x", "c", "b"), StationSort.move(order, visible, "c", -1))
    }
}

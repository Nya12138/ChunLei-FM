package com.chunlei.radio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 首页自定义分组电台：分组芯片 key、分组成员解析顺序与失效芯片清理 */
class StationGroupTest {

    private fun st(id: String, name: String) = Station(
        id = id, name = name, prov = "cn", city = "", cat = "news", url = "http://example.com/$id",
    )

    @Test
    fun groupChipKeysUsePrefixAndAreRecognised() {
        assertEquals("grp:g1abc", HomeChips.groupKey("g1abc"))
        assertTrue(HomeChips.isGroupKey("grp:g1abc"))
        assertTrue(HomeChips.isGroupKey(HomeChips.groupKey("x")))
        assertFalse(HomeChips.isGroupKey("fav"))
        assertFalse(HomeChips.isGroupKey("cat:news"))
        assertFalse(HomeChips.isGroupKey("all"))
    }

    @Test
    fun visibleStationsFollowGroupOrderAndSkipMissingOrHidden() {
        val a = st("yt-1", "中央广播电视总台中国之声")
        val b = st("cus-x", "自定义儿童台")
        val c = st("xm-9", "喜马拉雅故事台")
        // 可见表里只有 a、b（c 被隐藏/删除，d 不存在）
        val visibleById = mapOf(a.id to a, b.id to b)
        val g = StationGroup("g1", "儿童故事", ids = listOf("cus-x", "hidden-1", "yt-1", "missing-2"))
        assertEquals(listOf(b, a), g.visibleStations(visibleById))
        // 空分组 / 无成员 → 空列表
        assertTrue(StationGroup("g2", "空分组").visibleStations(visibleById).isEmpty())
        // 跨目录台（云听/自定义/喜马拉雅）都能放进同一分组
        val all = mapOf(a.id to a, b.id to b, c.id to c)
        assertEquals(listOf(c, a, b), StationGroup("g3", "混合", listOf(c.id, a.id, b.id)).visibleStations(all))
    }

    @Test
    fun pruneGroupKeysDropsRemovedGroupsAndKeepsOtherChips() {
        val groups = listOf(StationGroup("g1", "儿童故事"), StationGroup("g2", "怀旧金曲"))
        val chips = listOf("prov", "fav", "grp:g1", "cat:music", "grp:g2", "grp:deleted", "grp:g1")
        assertEquals(
            listOf("prov", "fav", "grp:g1", "cat:music", "grp:g2", "grp:g1"),
            HomeChips.pruneGroupKeys(chips, groups),
        )
        // 没有任何分组时，所有分组芯片 key 都被清掉，固定芯片原样保留
        assertEquals(listOf("prov", "fav", "cat:music"), HomeChips.pruneGroupKeys(chips, emptyList()))
    }
}

package com.chunlei.radio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Random

class TvApiTest {

    // ------------------------------------------------------------------ 名称 / 分组

    @Test fun displayNamesAreFormattedForCctvSeries() {
        assertEquals("CCTV-1", TvNames.display("CCTV1"))
        assertEquals("CCTV-5+", TvNames.display("CCTV5+"))
        assertEquals("CCTV-16", TvNames.display("CCTV16-HD"))
        assertEquals("CCTV-16 4K", TvNames.display("CCTV16(4K）"))
        assertEquals("CCTV-4K", TvNames.display("CCTV4K"))
        assertEquals("CCTV-8K", TvNames.display("CCTV8K"))
        assertEquals("CCTV-风云剧场频道", TvNames.display("CCTV风云剧场频道"))
        assertEquals("CCTV-16 4K", TvNames.display("CCTV16（4K）"))
        assertEquals("CCTV-8K", TvNames.display("CCTV8K"))
        // 幂等与边界
        assertEquals("CCTV-1", TvNames.display("CCTV-1"))
        assertEquals("CCTV-5+", TvNames.display("CCTV-5+"))
        assertEquals("", TvNames.display(""))
        assertEquals("cctv1", TvNames.display("cctv1"))
        assertEquals("CGTN", TvNames.display("CGTN"))
        assertEquals("北京卫视", TvNames.display("北京卫视"))
    }

    @Test fun groupLabels() {
        assertEquals("央视", TvNames.groupLabel("yangshi"))
        assertEquals("卫视", TvNames.groupLabel("weishi"))
        assertEquals("其他", TvNames.groupLabel("other"))
        assertEquals("自定义", TvNames.groupLabel("自定义"))
    }

    // ------------------------------------------------------------------ 节目单选择

    private fun prog(id: String, name: String, s: Long, e: Long) = TvApi.TvProgram(id, name, s, e)

    @Test fun currentAndNextProgramSelection() {
        val list = listOf(prog("1", "A", 0, 100), prog("2", "B", 100, 200), prog("3", "C", 300, 400))
        assertEquals("A", TvTime.current(list, 50)!!.name)
        assertEquals("B", TvTime.current(list, 100)!!.name)
        assertEquals("B", TvTime.current(list, 199)!!.name)
        // 空档（200..300）沿用刚开播（最近开播）的一条
        assertEquals("B", TvTime.current(list, 250)!!.name)
        assertEquals("C", TvTime.current(list, 300)!!.name)
        assertEquals("C", TvTime.next(list, 250)!!.name)
        assertEquals("B", TvTime.next(list, 50)!!.name)
        assertNull(TvTime.next(list, 500))
        // 节目开始前：current 为 null（未开播），next 是第一档
        assertNull(TvTime.current(list, -5))
        assertEquals("A", TvTime.next(list, -5)!!.name)
        assertNull(TvTime.current(emptyList(), 123))
    }

    @Test fun hhmmUsesShanghaiTimezone() {
        // 2026-12-28 00:00:00 Asia/Shanghai = 1798387200
        assertEquals("00:00", TvTime.hhmm(1798387200))
        assertEquals("12:00", TvTime.hhmm(1798387200 + 12 * 3600))
    }

    // ------------------------------------------------------------------ protobuf 解析

    private class PbW {
        val out = ByteArrayOutputStream()
        fun varint(v: Long) {
            var x = v
            while (true) {
                if (x and 0x7FL.inv() == 0L) { out.write(x.toInt()); return }
                out.write(((x and 0x7F) or 0x80).toInt())
                x = x ushr 7
            }
        }
        fun field(f: Int, wire: Int) { varint(((f shl 3) or wire).toLong()) }
        fun bytes(f: Int, b: ByteArray) { field(f, 2); varint(b.size.toLong()); out.write(b) }
        fun str(f: Int, s: String) = bytes(f, s.toByteArray(Charsets.UTF_8))
        fun int(f: Int, v: Long) { field(f, 0); varint(v) }
        fun raw() = out.toByteArray()
        fun lenPrefix(): ByteArray = PbW().also { it.bytes(0, raw()) }.raw().copyOfRange(2, 2 + raw().size)
    }

    @Test fun decodeNavigationPicksTvFeed() {
        // nav item: name=电视, feed=PG00000004, tag=2
        fun item(name: String, feed: String, tag: Long) = PbW().apply {
            str(1, name); str(4, feed); int(10, tag)
        }.raw()
        val data = PbW().apply {
            bytes(2, item("推荐", "PG00000022", 1))
            bytes(2, item("电视", "PG00000004", 2))
        }.raw()
        val root = PbW().apply { int(1, 200); bytes(2, data) }.raw()
        assertEquals("PG00000004", TvApi.decodeNavigationFeed(root))
        // 非 200 状态码不解析
        val bad = PbW().apply { int(1, 500); bytes(2, data) }.raw()
        assertNull(TvApi.decodeNavigationFeed(bad))
    }

    @Test fun decodeNavigationPrefersNameOverTagFallback() {
        fun item(name: String, feed: String, tag: Long) = PbW().apply {
            str(1, name); str(4, feed); int(10, tag)
        }.raw()
        // 前排有 tag=2 的活动位，后面才是名为「电视」的导航：应优先按名称取「电视」
        val data = PbW().apply {
            bytes(2, item("活动位", "PG_ACTIVITY", 2))
            bytes(2, item("推荐", "PG00000022", 1))
            bytes(2, item("电视", "PG00000004", 2))
        }.raw()
        val root = PbW().apply { int(1, 200); bytes(2, data) }.raw()
        assertEquals("PG00000004", TvApi.decodeNavigationFeed(root))
        // 名称不匹配时再用 tag=2 兜底
        val data2 = PbW().apply {
            bytes(2, item("推荐", "PG00000022", 1))
            bytes(2, item("直播", "PG_TAG2", 2))
        }.raw()
        val root2 = PbW().apply { int(1, 200); bytes(2, data2) }.raw()
        assertEquals("PG_TAG2", TvApi.decodeNavigationFeed(root2))
    }

    @Test fun truncatedProtobufIsRejected() {
        // 截断的 varint（建议值还没结束就到末尾）
        assertThrows(TvException::class.java) { TvApi.parseEpg(byteArrayOf(0x08, 0x80.toByte())) }
        // 字段长度越界（len=10 但只剩 2 字节）
        assertThrows(TvException::class.java) { TvApi.parseEpg(byteArrayOf(0x12, 0x0A, 0x0A, 0x00)) }
        // 非法 wire type（6）
        assertThrows(TvException::class.java) { TvApi.decodePageChannels(byteArrayOf(0x0E, 0x00)) }
        // 字段号 0 非法
        assertThrows(TvException::class.java) { TvApi.decodeNavigationFeed(byteArrayOf(0x00, 0x01)) }
    }

    @Test fun decodePageExtractsTvChannelModuleAndSkipsOtherModules() {
        fun channel(name: String, pid: String, cnlid: String, type: String, vip: Boolean) = PbW().apply {
            str(2, name); str(4, pid); str(5, "https://logo/$pid.png"); str(6, cnlid)
            if (vip) int(7, 1)
            str(11, type)
        }.raw()
        val tvMod = PbW().apply {
            str(2, "tvChannel")
            bytes(15, channel("CCTV1", "600001859", "2024078201", "yangshi", false))
            bytes(15, channel("CCTV风云剧场频道", "600099658", "2025637103", "yangshi", true))
            bytes(15, channel("北京卫视", "600002309", "2024052703", "weishi", false))
            bytes(15, channel("CCTV1", "600001859", "dup", "yangshi", false))
        }.raw()
        val otherMod = PbW().apply {
            str(2, "banner")
            bytes(15, channel("不应出现", "1", "1", "yangshi", false))
        }.raw()
        val data = PbW().apply { bytes(2, tvMod); bytes(2, otherMod) }.raw()
        val root = PbW().apply { int(1, 200); bytes(2, data) }.raw()
        val list = TvApi.decodePageChannels(root)
        assertEquals(3, list.size)
        assertEquals("600001859", list[0].pid)
        assertEquals("2024078201", list[0].cnlid)
        assertEquals("CCTV1", list[0].name)
        assertEquals("yangshi", list[0].group)
        assertEquals(false, list[0].vip)
        assertEquals(true, list[1].vip)
        assertEquals("北京卫视", list[2].name)
        assertEquals("weishi", list[2].group)
    }

    @Test fun timeFormattingBoundaries() {
        // 2026-12-28 00:00:00 Asia/Shanghai = 1798387200 秒
        assertEquals("20261228", TvTime.today(1798387200000L))
        assertEquals("20261227", TvTime.today(1798387199000L))
    }

    @Test fun currentAndNextHandlesUnsortedAndOverlap() {
        val list = listOf(prog("3", "C", 200, 400), prog("2", "B", 100, 300), prog("1", "A", 0, 150))
        // 重叠节目：按输入顺序先命中先返回（区间内第一条）
        assertEquals("B", TvTime.current(list, 120)!!.name)
        assertEquals("C", TvTime.current(list, 350)!!.name)
        // nowSec == endSec 不算在播，按空档沿用最近开播
        assertEquals("C", TvTime.current(list, 400)!!.name)
        assertEquals("B", TvTime.next(list, 0)!!.name)
        assertEquals("A", TvTime.next(list, -1)!!.name)
    }

    @Test fun parseEpgSortsAndDropsInvalid() {
        fun program(id: String, name: String, start: Long, end: Long) = PbW().apply {
            str(1, id); str(2, name); int(3, start); int(4, end); str(5, "00:00"); str(6, "00:01"); int(7, end - start)
        }.raw()
        val root = PbW().apply {
            int(1, 200)
            bytes(2, program("2", "晚间新闻", 2000, 3000))
            bytes(2, program("1", "生活早参考", 1000, 2000))
            bytes(2, program("3", "坏数据", 5000, 4000))
            bytes(2, PbW().apply { str(1, "4") }.raw())
        }.raw()
        val list = TvApi.parseEpg(root)
        assertEquals(2, list.size)
        assertEquals("生活早参考", list[0].name)
        assertEquals(1000L, list[0].startSec)
        assertEquals("08:16", list[0].startText)
        assertEquals("晚间新闻", list[1].name)
    }

    // ------------------------------------------------------------------ cKey / TEA 加密

    private class FixedRandom : Random() {
        private var i = 0
        private var bi = 0
        override fun nextInt(): Int = INTS[i++ % INTS.size]
        override fun nextBytes(bytes: ByteArray) {
            for (k in bytes.indices) {
                bytes[k] = BYTES[bi % BYTES.size]
                bi++
            }
        }
    }

    companion object {
        private val INTS = intArrayOf(
            0x11223344, 0x22334455, -0x33445567, 0x44556677, 0x55667788, -0x66778899, 0x778899AA, 0x01234567,
            0x10203040, -0x10203041, 0x0F0E0D0C, 0x7F6E5D4C, -0x7F6E5D4B, 0x31323334, 0x41424344, 0x51525354.toInt(),
        )
        private val BYTES = intArrayOf(
            0x10, 0x21, 0x32, 0x43, 0x54, 0x65, 0x76, 0x87, 0x98, 0xA9, 0xBA, 0xCB,
            0xDC, 0xED, 0xFE, 0x0F,
            0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88, 0x99, 0xAA, 0xBB, 0xCC,
            0xDD, 0xEE, 0xFF, 0x00,
        ).map { it.toByte() }.toByteArray()
    }

    @Test fun teaPacketMatchesReferenceVector() {
        val key = hex("00112233445566778899aabbccddeeff")
        val out = TvCrypto.teaPacket("abc".toByteArray(), 3, key, FixedRandom())
        assertEquals("bcef1610f870243515ca0bd0bfc342b6", hexOf(out))
    }

    @Test fun teaBlockMatchesReferenceVector() {
        val key = hex("00112233445566778899aabbccddeeff")
        val input = hex("0123456789abcdef")
        val out = ByteArray(8)
        TvCrypto.teaEncryptBlock(input, 0, key, out, 0)
        assertEquals("7cf6c0032c4af316", hexOf(out))
    }

    @Test fun checksumMatchesReference() {
        assertEquals(1757508426, TvCrypto.checksum("abc|123|test".toByteArray(Charsets.UTF_8)))
    }

    @Test fun guardAndCKeyMatchReferenceVectors() {
        val guid = "102132435465768798a9bacbdcedfe0f"
        assertEquals(
            "8D57863359D78EEA686C0339A72BE3D790C6E1EA89485B3B01D85B3AC64B727FF3E05103",
            TvCrypto.guard(1798444800L, guid, FixedRandom()),
        )
        val ck = TvCrypto.buildCKey("2024078201", FixedRandom(), tsSec = 1798444800L)
        assertEquals(guid, ck.guid)
        assertEquals(1798444800L, ck.ts)
        assertEquals(
            "--01_Kbh-Oq2HoPu67c6HcCjh7Z_8PFYtEkNHqDpymxbXK916eZhHtPU-h0qpXa3Lwv1mX2jW68DZPMZv9ZEF1Yh-1cAh6yoXt7ZGA7pzbwjAFrPKPp1-U1eyGfGAydHi_3w8clNIIGdKYjlnJrg3YZ_0d6GGz4fUktpqHNekRjYP9lxNQdEo6KzimT-MAIody3lc0EziD-VkoywFMY5mC4hmeW0nB7NwtJVhrLZqItFx_HuO0eoa9OOFR-iOYm2M-dJxuDEr1cClUb1Zp-VX5S1QjBmf5ei89QOhtkv7xPxBYyR_OXAl6KwSuwkU-rY7qGGNWpAm01sEZUbAN70HEl43r3k6VCmccIoblh35C0RQtRM6nuit0gvgWlfXye9JlB77adkz310krge5fezWjvM7walWlBCeZAVQryiOfZZOyumAlUyWNB22PejvyiaOgs7efsalUVHxz1IbMfPGqpH-aLPx9o",
            ck.cKey,
        )
        assertTrue(ck.flowId.endsWith("_4330403"))
    }

    @Test fun base64EncodesLikeReference() {
        assertEquals("SCgzMDoxMDgwLDYwOjEwODB8MzA6MTA4MCw2MDoxMDgwKQ==", TvCrypto.SPVCODE)
        assertEquals("YQ==", Tb64.encode("a".toByteArray()))
        assertEquals("YWI=", Tb64.encode("ab".toByteArray()))
        assertEquals("YWJj", Tb64.encode("abc".toByteArray()))
        assertEquals("_-8", Tb64.encodeUrlSafeNoPad(byteArrayOf(0xFB.toByte(), 0xFF.toByte())))
        // 长度 %3==1 分支与全 0/全 FF
        assertEquals("AA==", Tb64.encode(byteArrayOf(0)))
        assertEquals("AA", Tb64.encodeUrlSafeNoPad(byteArrayOf(0)))
        assertEquals("AAAA", Tb64.encodeUrlSafeNoPad(ByteArray(3)))
        assertEquals("----", Tb64.encodeUrlSafeNoPad(byteArrayOf(-1, -1, -1)))
        assertEquals("", Tb64.encode(ByteArray(0)))
    }

    @Test fun teaPacketPadZeroBoundary() {
        val key = hex("00112233445566778899aabbccddeeff")
        // len=6 → (6+10)%8=0 → pad=0；长度 1+0+2+6+7=16
        val out = TvCrypto.teaPacket(ByteArray(6), 6, key, FixedRandom())
        assertEquals(16, out.size)
    }

    @Test fun buildCKeyWithExplicitParamsReusesVector() {
        val implicit = TvCrypto.buildCKey("2024078201", FixedRandom(), tsSec = 1798444800L)
        val explicit = TvCrypto.buildCKey(
            "2024078201", FixedRandom(), tsSec = 1798444800L,
            guid = "102132435465768798a9bacbdcedfe0f", uid = "11223344", flowId = "TESTFLOW",
        )
        assertEquals(implicit.cKey, explicit.cKey)
        assertEquals("TESTFLOW", explicit.flowId)
        assertEquals("102132435465768798a9bacbdcedfe0f", explicit.guid)
    }

    @Test fun streamUrlHasQuerySeparatorAndEncodedParams() {
        // 回归：bkliveinfo 请求 URL 必须在域名斜杠后紧跟 '?'（漏掉会被上游当成路径返回 iretcode=21「无效命令字(21)」）
        val ch = TvApi.TvChannel(pid = "600001859", cnlid = "2024078201", name = "CCTV1", logo = "", group = "yangshi")
        val ck = TvCrypto.CKey("--01TESTKEY", guid = "102132435465768798a9bacbdcedfe0f", ts = 1798444800L, flowId = "FLOW_4330403")
        val url = TvApi.buildStreamUrl(ch, "fhd", ck)
        assertTrue(url.startsWith("https://bkliveinfo.ysp.cctv.cn/?atime=120&livepid=600001859&cnlid=2024078201&"))
        assertEquals(1, url.count { it == '?' })
        assertTrue(url.contains("&cmd=2&defn=fhd&"))
        assertTrue(url.contains("&spvcode=SCgzMDoxMDgwLDYwOjEwODB8MzA6MTA4MCw2MDoxMDgwKQ%3D%3D&"))
        assertTrue(url.contains("&cKey=--01TESTKEY&guid=102132435465768798a9bacbdcedfe0f&fntick=1798444800&"))
        assertTrue(url.endsWith("&playbacktime=0"))
        // shd 画质参数
        assertTrue(TvApi.buildStreamUrl(ch, "shd", ck).contains("&defn=shd&"))
    }

    @Test fun streamResponseCollectsAndSortsUrls() {
        val json = """{"iretcode":0,"playurl":"https://other.example/live.m3u8","backurl_list":[
            "https://live.gd.example/x.m3u8",
            {"url":"https://some.cctv.com/backup.m3u8"},
            {"playurl":"https://bklive-a-cdn.ysp.cctv.cn/main.m3u8"},
            "https://live.gd.example/x.m3u8"
        ]}"""
        val urls = TvApi.parseStreamResponse(json)
        // 去重 + 排序：bklive- 优先 > .cctv. > 其余
        assertEquals(4, urls.size)
        assertTrue(urls[0].contains("bklive-"))
        assertTrue(urls[1].contains(".cctv."))
        val rest = urls.drop(2)
        assertTrue(rest.any { it.contains("other.example") })
        assertTrue(rest.any { it.contains("live.gd.example") })
    }

    @Test fun streamResponseSupportsStringAndObjectBackurl() {
        val strJson = """{"iretcode":0,"backurl":"https://bklive-1.example/a.m3u8;https://bklive-2.example/b.m3u8"}"""
        val strUrls = TvApi.parseStreamResponse(strJson)
        assertEquals(2, strUrls.size)
        assertTrue(strUrls.all { it.startsWith("https://bklive-") })
        val objJson = """{"iretcode":0,"playurl":"","backurl_list":{"playurl":"https://other.example/single.m3u8"}}"""
        val objUrls = TvApi.parseStreamResponse(objJson)
        assertEquals(listOf("https://other.example/single.m3u8"), objUrls)
    }

    @Test fun streamResponseThrowsFriendlyErrors() {
        // iretcode=25：不再误报「会员频道」，改为通用不可播放文案
        val e25 = assertThrows(TvException::class.java) {
            TvApi.parseStreamResponse("""{"iretcode":25,"errinfo":"无登录信息"}""")
        }
        assertTrue(e25.message!!.contains("暂不可播放"))
        // 其它错误码：带错误信息/错误码
        val eOther = assertThrows(TvException::class.java) {
            TvApi.parseStreamResponse("""{"iretcode":12,"errinfo":"应版权方要求"}""")
        }
        assertTrue(eOther.message!!.contains("取流失败"))
        assertTrue(eOther.message!!.contains("应版权方要求"))
        // 没有任何可用地址
        val eEmpty = assertThrows(TvException::class.java) { TvApi.parseStreamResponse("""{"iretcode":0}""") }
        assertTrue(eEmpty.message!!.contains("没有可用播放地址"))
        // 非 JSON
        val eBad = assertThrows(TvException::class.java) { TvApi.parseStreamResponse("not json") }
        assertTrue(eBad.message!!.contains("返回内容异常"))
    }

    @Test fun channelAndEpgJsonCacheParsingIsTolerant() {
        val channels = TvApi.parseChannelsJson(
            """[{"pid":"600001859","cnlid":"2024078201","name":"CCTV1","logo":"","group":"yangshi","vip":false},
                {"pid":"","name":"bad"},
                {"pid":"600002309","cnlid":"2024052703","name":"北京卫视","group":"weishi"}]""",
        )
        assertEquals(2, channels.size)
        assertEquals("CCTV-1", channels[0].displayName)
        assertEquals("weishi", channels[1].group)
        assertEquals(false, channels[1].vip)
        val epg = TvApi.parseEpgJson(
            """[{"id":"2","name":"B","start":200,"end":300},{"id":"1","name":"A","start":100,"end":200},
                {"id":"3","name":"bad","start":500,"end":400},{"id":"4","name":"","start":1,"end":2}]""",
        )
        assertEquals(2, epg.size)
        assertEquals("A", epg[0].name)
        assertEquals(100L, epg[0].startSec)
    }

    private fun hex(s: String): ByteArray {
        val out = ByteArray(s.length / 2)
        for (i in out.indices) out[i] = ((Character.digit(s[i * 2], 16) shl 4) or Character.digit(s[i * 2 + 1], 16)).toByte()
        return out
    }

    private fun hexOf(b: ByteArray): String = b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}

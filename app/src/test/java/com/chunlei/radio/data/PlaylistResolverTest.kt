package com.chunlei.radio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 播单解析单测：链接识别（喜马拉雅专辑 / 蜻蜓频道 / RSS·Atom）、RSS 与 Atom 条目解析、
 * 蜻蜓节目分页解析与带 HMAC-MD5 签名的音频跳转地址（2026-12-29 真实接口样本与实测签名向量）。
 */
class PlaylistResolverTest {

    @Test
    fun looksLikePlaylistDetectsAlbumChannelAndFeedLinks() {
        // 专辑页 / 专辑订阅
        assertTrue(PlaylistResolver.looksLikePlaylist("https://www.ximalaya.com/album/16479532"))
        assertTrue(PlaylistResolver.looksLikePlaylist("https://m.ximalaya.com/album/56368005"))
        assertTrue(PlaylistResolver.looksLikePlaylist("http://www.ximalaya.com/album/14812466.xml"))
        // 蜻蜓频道页（带不带 www / 结尾斜杠 / m 站 vchannels）
        assertTrue(PlaylistResolver.looksLikePlaylist("https://www.qtfm.cn/channels/271592"))
        assertTrue(PlaylistResolver.looksLikePlaylist("https://www.qtfm.cn/channels/271592/"))
        assertTrue(PlaylistResolver.looksLikePlaylist("https://m.qtfm.cn/vchannels/271592/"))
        assertTrue(PlaylistResolver.looksLikePlaylist("https://qingting.fm/channels/271592"))
        // 通用播客订阅
        assertTrue(PlaylistResolver.looksLikePlaylist("http://8.137.93.238/feed.xml"))
        assertTrue(PlaylistResolver.looksLikePlaylist("https://example.com/podcast.rss"))
        assertTrue(PlaylistResolver.looksLikePlaylist("https://example.com/atom.xml"))
        assertTrue(PlaylistResolver.looksLikePlaylist("https://example.com/feed"))
        assertTrue(PlaylistResolver.looksLikePlaylist("https://example.com/show.xml?token=1"))
        // 普通直播流 / 非播单链接
        assertFalse(PlaylistResolver.looksLikePlaylist("http://183.220.53.251:7999/01"))
        assertFalse(PlaylistResolver.looksLikePlaylist("https://example.com/live.m3u8"))
        assertFalse(PlaylistResolver.looksLikePlaylist("https://example.com/live.m3u"))
        assertFalse(PlaylistResolver.looksLikePlaylist("https://example.com/radio.mp3"))
        assertFalse(PlaylistResolver.looksLikePlaylist("https://www.ximalaya.com/sound/26305856"))
        assertFalse(PlaylistResolver.looksLikePlaylist("https://www.qtfm.cn/channels/271592/programs/10005785"))
        assertFalse(PlaylistResolver.looksLikePlaylist("radio, http://example.com/x"))
        // 无路径 URL 不能被 substringAfter 回退成整段主机名而误判（http://feed / http://radio.xml 是主机名不是路径）
        assertEquals("", PlaylistResolver.pathOf("https://example.com"))
        assertEquals("a/b.xml", PlaylistResolver.pathOf("https://example.com/a/b.xml?x=1#y"))
        assertEquals("album/16479532", PlaylistResolver.pathOf("https://www.ximalaya.com/album/16479532"))
        assertFalse(PlaylistResolver.looksLikePlaylist("http://feed"))
        assertFalse(PlaylistResolver.looksLikePlaylist("http://radio.xml"))
        // 粘贴带句末标点：容忍并识别为播单链接
        assertTrue(PlaylistResolver.looksLikePlaylist("https://www.ximalaya.com/album/16479532。"))
        assertTrue(PlaylistResolver.looksLikePlaylist("https://www.qtfm.cn/channels/271592/」"))
    }

    @Test
    fun rssFeedParsesCdataTitleEnclosureAndEntities() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
            <channel>
            <title><![CDATA[80/90 经典老歌 · 精选 200 首]]></title>
            <item>
              <title><![CDATA[高胜美 - 爱你在心口难开]]></title>
              <enclosure url="http://8.137.93.238/audio/001.mp3" type="audio/mpeg" length="1"/>
            </item>
            <item>
              <title>林志炫 - 单身情歌 &amp; 现场</title>
              <enclosure url="http://8.137.93.238/audio/002.mp3?"/>
            </item>
            </channel></rss>
        """.trimIndent()
        assertTrue(PlaylistResolver.looksLikeXmlFeed(xml))
        assertEquals("80/90 经典老歌 · 精选 200 首", PlaylistResolver.feedTitle(xml))
        val tracks = PlaylistResolver.parseFeed(xml)
        assertEquals(2, tracks.size)
        assertEquals("高胜美 - 爱你在心口难开", tracks[0].title)
        assertEquals("http://8.137.93.238/audio/001.mp3", tracks[0].url)
        assertEquals("林志炫 - 单身情歌 & 现场", tracks[1].title)
        assertEquals("http://8.137.93.238/audio/002.mp3?", tracks[1].url)
    }

    @Test
    fun ximalayaRssDecodesEncodedEnclosureUrl() {
        // 喜马拉雅专辑 RSS 真实字段形态（<enclosure> 里的 &amp; 需还原，否则播放器请求参数会被截断）
        val xml = """
            <rss version="2.0"><channel><title>似曾相识音乐</title>
            <item><title>燕鸣骊歌-魏小涵</title>
            <enclosure url="https://jt.ximalaya.com//GAqh6-4OavozACAAAATPxitJ.mp3.m4a?channel=rss&amp;album_id=55900192&amp;track_id=1010007220&amp;uid=119840084" type="audio/x-m4a"/>
            </item></channel></rss>
        """.trimIndent()
        val tracks = PlaylistResolver.parseFeed(xml)
        assertEquals(1, tracks.size)
        assertEquals("燕鸣骊歌-魏小涵", tracks[0].title)
        assertEquals(
            "https://jt.ximalaya.com//GAqh6-4OavozACAAAATPxitJ.mp3.m4a?channel=rss&album_id=55900192&track_id=1010007220&uid=119840084",
            tracks[0].url
        )
    }

    @Test
    fun atomFeedUsesEnclosureLinkBeforeAlternate() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>测试播客</title>
              <entry>
                <title>第一集</title>
                <link rel="alternate" href="https://example.com/ep1.html"/>
                <link rel="enclosure" type="audio/mpeg" href="https://cdn.example.com/ep1.mp3"/>
              </entry>
              <entry>
                <title>第二集</title>
                <link rel="enclosure" href="https://cdn.example.com/ep2.m4a"/>
              </entry>
            </feed>
        """.trimIndent()
        assertTrue(PlaylistResolver.looksLikeXmlFeed(xml))
        val tracks = PlaylistResolver.parseFeed(xml)
        assertEquals(2, tracks.size)
        assertEquals("https://cdn.example.com/ep1.mp3", tracks[0].url)
        assertEquals("https://cdn.example.com/ep2.m4a", tracks[1].url)
    }

    @Test
    fun qtfmChannelInfoAndProgramsParseFromApiShape() {
        val info = """
            {"data":{"id":271592,"v":"67e0f975d8b69a7d326428b8aa62957f","title":"《唐诗鉴赏》第一季","cover":"http://pic.qtfm.cn/x.jpg","sale_props":"","free_duration":-1,"program_count":23}}
        """.trimIndent()
        assertEquals("67e0f975d8b69a7d326428b8aa62957f", PlaylistResolver.parseQtfmVersion(info))
        assertEquals("《唐诗鉴赏》第一季", PlaylistResolver.parseQtfmTitle(info))

        val list = """
            {"data":{"version":"67e0f975d8b69a7d326428b8aa62957f","total":23,"curpage":1,"pagesize":2,"programs":[
              {"id":10005785,"title":"1.01 背诗为什么要从《唐诗三百首》开始？（主讲：大老振老师）","duration":2616,"video_id":0,"update_time":"2018-10-28 09:09:08","sequence":1,"file_size":[8036352,21430272],"video_cover":"","content_type":0,"cover":"http://pic.qtfm.cn/a.jpg","playcount":"9.9万"},
              {"id":10061572,"title":"1.02 唐诗与唐史的分期（主讲：嘉嘉老师）","duration":2628,"video_id":0,"sequence":2}
            ]}}
        """.trimIndent()
        val tracks = PlaylistResolver.parseQtfmPrograms(list, "271592")
        assertEquals(2, tracks.size)
        assertEquals("1.01 背诗为什么要从《唐诗三百首》开始？（主讲：大老振老师）", tracks[0].title)
        assertEquals("qtfm://271592/10005785", tracks[0].url)
        assertEquals(2616, tracks[0].durationSec)
        assertEquals("qtfm://271592/10061572", tracks[1].url)
    }

    @Test
    fun qtfmSignedAudioUrlMatchesWebPlayerAlgorithm() {
        // 2026-12-29 实测向量：path+query 与 HmacMD5(key) 签名逐字节对齐
        assertEquals(
            "https://audio.qtfm.cn/audiostream/redirect/271592/10005785" +
                "?access_token=&device_id=MOBILESITE&qingting_id=&t=1798523094593" +
                "&sign=a5a7da24547c30711decc678e216b0ff",
            PlaylistResolver.qtfmAudioUrl("271592", "10005785", 1798523094593L)
        )
        // 内部描述符在播放时展开成带当前时间戳签名的地址；普通曲目原样返回
        val desc = PlaylistResolver.playableUrl(PlaylistResolver.PlaylistTrack("p", "qtfm://271592/10005785"))
        assertTrue(desc.startsWith("https://audio.qtfm.cn/audiostream/redirect/271592/10005785?access_token=&device_id=MOBILESITE&qingting_id=&t="))
        assertTrue(desc.contains("&sign="))
        assertEquals(
            "http://8.137.93.238/audio/001.mp3",
            PlaylistResolver.playableUrl(PlaylistResolver.PlaylistTrack("t", "http://8.137.93.238/audio/001.mp3"))
        )
    }

    @Test
    fun textHelpersDecodeXmlCdataAndJsonEscapes() {
        assertEquals("a & b <c> 'x'", PlaylistResolver.unescapeXml("a &amp; b &lt;c&gt; &#39;x&#39;"))
        assertEquals("hi", PlaylistResolver.stripCdata("<![CDATA[hi]]>"))
        assertEquals("a\"b", PlaylistResolver.unescapeJson("a\\\"b"))
        assertFalse(PlaylistResolver.looksLikeXmlFeed("<html><body>not feed</body></html>"))
        assertFalse(PlaylistResolver.looksLikeXmlFeed(""))
    }
}

package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoUrlPolicyTest {
    @Test
    fun recognizesCommonVideoPlatforms() {
        val cases = mapOf(
            "https://www.bilibili.com/video/BV1xx411c7mD" to VideoPlatform.BILIBILI,
            "https://b23.tv/abc123" to VideoPlatform.BILIBILI,
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ" to VideoPlatform.YOUTUBE,
            "https://youtu.be/dQw4w9WgXcQ" to VideoPlatform.YOUTUBE,
            "https://channels.weixin.qq.com/web/pages/feed?eid=abc" to VideoPlatform.WECHAT_CHANNELS,
            "https://finder.video.qq.com/251/20302/stodownload?encfilekey=x" to VideoPlatform.WECHAT_CHANNELS,
            "https://v.douyin.com/iRNBho6u/" to VideoPlatform.DOUYIN,
            "https://www.douyin.com/video/7123456789" to VideoPlatform.DOUYIN,
            "https://www.ixigua.com/7123456789" to VideoPlatform.XIGUA,
            "https://v.qq.com/x/page/abc.html" to VideoPlatform.TENCENT_VIDEO,
            "https://vimeo.com/123456" to VideoPlatform.VIMEO,
            "https://www.kuaishou.com/short-video/abc" to VideoPlatform.KUAISHOU,
        )
        for ((url, expected) in cases) {
            assertEquals("platform for $url", expected, VideoUrlPolicy.detectPlatform(url))
            assertNotNull("normalize $url", VideoUrlPolicy.normalizeLink(url))
            assertEquals(expected.label, VideoUrlPolicy.normalizeLink(url)!!.let { VideoUrlPolicy.detectPlatform(it)!!.label })
        }
        assertEquals("哔哩哔哩", VideoUrlPolicy.detectPlatform("https://www.bilibili.com/video/BV1xx411c7mD")!!.label)
        assertEquals("YouTube", VideoUrlPolicy.detectPlatform("https://youtu.be/abc")!!.label)
    }

    @Test
    fun rejectsArticleUrlsNonVideoAndDangerousSchemes() {
        assertNull(VideoUrlPolicy.normalizeLink("https://mp.weixin.qq.com/s/abcdef"))
        assertNull(VideoUrlPolicy.normalizeLink("https://example.com/watch?v=1"))
        assertNull(VideoUrlPolicy.normalizeLink("javascript:alert(1)"))
        assertNull(VideoUrlPolicy.normalizeLink("ftp://www.bilibili.com/video/BV1"))
        assertNull(VideoUrlPolicy.normalizeLink(""))
        assertNull(VideoUrlPolicy.normalizeLink("just some text no link"))
        assertNull(VideoUrlPolicy.normalizeLink("http://"))
        assertNull(VideoUrlPolicy.detectPlatform("https://mp.weixin.qq.com/s/abc"))
        assertNull(VideoUrlPolicy.detectPlatform("not-a-url"))
    }

    @Test
    fun extractsNormalizesFromShareTextAndBareDomain() {
        val shared = "【锂硫电池讲座】 https://www.bilibili.com/video/BV1xx411c7mD，欢迎观看！"
        assertEquals(
            "https://www.bilibili.com/video/BV1xx411c7mD",
            VideoUrlPolicy.extractFromText(shared),
        )
        assertEquals(
            "https://www.bilibili.com/video/BV1xx411c7mD?p=2",
            VideoUrlPolicy.extractFromText("https://www.bilibili.com/video/BV1xx411c7mD?p=2。"),
        )
        // HTML 转义的 &amp; 还原
        assertEquals(
            "https://www.youtube.com/watch?v=abc&t=10",
            VideoUrlPolicy.normalizeLink("https://www.youtube.com/watch?v=abc&amp;t=10"),
        )
        // 裸域名粘贴
        assertEquals("https://b23.tv/xyz", VideoUrlPolicy.normalizeLink("b23.tv/xyz"))
        assertEquals("https://www.bilibili.com/video/BV1", VideoUrlPolicy.normalizeLink("www.bilibili.com/video/BV1"))
        assertNull(VideoUrlPolicy.extractFromText("https://mp.weixin.qq.com/s/abc"))
    }

    @Test
    fun formatsAndParsesVideoTimestamps() {
        assertEquals("00:00", VideoTimePolicy.format(0))
        assertEquals("00:05", VideoTimePolicy.format(5))
        assertEquals("01:05", VideoTimePolicy.format(65))
        assertEquals("05:30", VideoTimePolicy.format(330))
        assertEquals("59:59", VideoTimePolicy.format(3599))
        assertEquals("1:00:00", VideoTimePolicy.format(3600))
        assertEquals("1:01:01", VideoTimePolicy.format(3661))
        assertEquals("99:59:59", VideoTimePolicy.format(VideoTimePolicy.MAX_SECONDS))
        assertEquals("00:00", VideoTimePolicy.format(-10))
        assertEquals("99:59:59", VideoTimePolicy.format(Int.MAX_VALUE))

        assertEquals(330, VideoTimePolicy.parse("05:30"))
        assertEquals(330, VideoTimePolicy.parse("5:30"))
        assertEquals(330, VideoTimePolicy.parse(" 05：30 "))
        assertEquals(0, VideoTimePolicy.parse("00:00"))
        assertEquals(3930, VideoTimePolicy.parse("1:05:30"))
        assertEquals(3930, VideoTimePolicy.parse("01:05:30"))
        assertEquals(VideoTimePolicy.MAX_SECONDS, VideoTimePolicy.parse("99:59:59"))

        assertNull(VideoTimePolicy.parse(""))
        assertNull(VideoTimePolicy.parse("abc"))
        assertNull(VideoTimePolicy.parse("05"))
        assertNull(VideoTimePolicy.parse("05:75"))
        assertNull(VideoTimePolicy.parse("1:75:00"))
        assertNull(VideoTimePolicy.parse("1:05:75"))
        assertNull(VideoTimePolicy.parse("-1:00"))
        assertNull(VideoTimePolicy.parse("1:2:3:4"))
        assertNull(VideoTimePolicy.parse("100:00:00"))
        assertNull(VideoTimePolicy.parse("12a:30"))
    }

    @Test
    fun handlesQuickUpdateLabels() {
        assertEquals(630, VideoTimePolicy.addMinutes(330))
        assertEquals(300, VideoTimePolicy.addMinutes(0))
        assertEquals(VideoTimePolicy.MAX_SECONDS, VideoTimePolicy.addMinutes(VideoTimePolicy.MAX_SECONDS - 10))
        assertEquals(VideoTimePolicy.MAX_SECONDS, VideoTimePolicy.addMinutes(0, minutes = 100000))

        assertNull(VideoTimePolicy.progressLabel(0))
        assertNull(VideoTimePolicy.progressLabel(-5))
        assertEquals("续看 05:30", VideoTimePolicy.progressLabel(330))
        assertEquals("续看 1:01:01", VideoTimePolicy.progressLabel(3661))

        assertEquals("尚未记录观看进度", VideoTimePolicy.detailLabel(0))
        assertEquals("上次看到 05:30", VideoTimePolicy.detailLabel(330))
        assertNull(VideoTimePolicy.restoreBannerText(0))
        assertEquals("已恢复上次观看进度：05:30", VideoTimePolicy.restoreBannerText(330))
        assertEquals(330, VideoTimePolicy.normalize(330))
        assertEquals(0, VideoTimePolicy.normalize(-3))
    }

    @Test
    fun parsesOEmbedAndOpenGraphMetadataHonestly() {
        val json = """{"title":"锂硫电池科普","description":"讲解硫正极","thumbnail_url":"https://i0.hdslb.com/a.jpg","provider_name":"Bilibili","author_name":"UP主"}"""
        val oembed = VideoMetadataParser.parseOEmbed(json)
        assertNotNull(oembed)
        assertEquals("锂硫电池科普", oembed!!.title)
        assertEquals("讲解硫正极", oembed.description)
        assertEquals("https://i0.hdslb.com/a.jpg", oembed.thumbnailUrl)
        assertEquals("Bilibili", oembed.providerName)

        // 不安全缩略图地址被拒绝，其余字段保留
        val unsafeThumb = VideoMetadataParser.parseOEmbed("""{"title":"t","thumbnail_url":"javascript:alert(1)"}""")
        assertNotNull(unsafeThumb)
        assertEquals("t", unsafeThumb!!.title)
        assertNull(unsafeThumb.thumbnailUrl)

        // 空/非法 JSON 返回 null（不伪造元信息）
        assertNull(VideoMetadataParser.parseOEmbed("not json"))
        assertNull(VideoMetadataParser.parseOEmbed("{}"))
        assertNull(VideoMetadataParser.parseOEmbed("""{"foo":"bar"}"""))
        assertNull(VideoMetadataParser.parseOEmbed("[]"))

        val html = """
            <html><head>
            <meta property="og:title" content="视频 &amp; 标题">
            <meta property="og:description" content="简介 &quot;引号&quot;">
            <meta property="og:image" content="https://example.com/cover.jpg">
            </head></html>
        """.trimIndent()
        val og = VideoMetadataParser.parseOpenGraph(html)
        assertNotNull(og)
        assertEquals("视频 & 标题", og!!.title)
        assertEquals("简介 \"引号\"", og.description)
        assertEquals("https://example.com/cover.jpg", og.thumbnailUrl)

        val contentFirst = """<meta content="标题B" name="og:title">"""
        assertEquals("标题B", VideoMetadataParser.parseOpenGraph(contentFirst)?.title)
        assertNull(VideoMetadataParser.parseOpenGraph("<html><head></head></html>"))
        assertNull(VideoMetadataParser.parseOpenGraph(""))
        assertTrue(VideoMetadata().hasAny.not())
        assertFalse(VideoMetadata(title = "t").hasAny.not())
    }
}

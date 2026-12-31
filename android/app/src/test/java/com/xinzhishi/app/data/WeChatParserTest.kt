package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeChatParserTest {
    private val sampleHtml = """
        <!doctype html>
        <html><head>
        <title>默认标题</title>
        <meta property="og:title" content="锂硫电池最新进展：从材料到器件" />
        <meta name="description" content="本文综述了锂硫电池正极材料与电解液的最新研究进展。" />
        <meta property="og:image" content="https://mmbiz.qpic.cn/mmbiz_jpg/abc/0?wx_fmt=jpeg" />
        <meta property="article:published_time" content="2026-12-15T08:30:00+08:00" />
        </head><body>
        <a id="js_name">电化学能源前沿</a>
        <h1 id="activity-name">公众号原标题</h1>
        <div id="js_content"><p>锂硫电池具有很高的理论能量密度。</p><p>本文总结了近期进展。</p></div>
        <script>
          var ct = "1797352200";
          var msg_cdn_url = "https://mmbiz.qpic.cn/mmbiz_jpg/xyz/0?wx_fmt=jpeg";
        </script>
        </body></html>
    """.trimIndent()

    @Test
    fun parsesTitleAccountCoverAndBody() {
        val parsed = WeChatParser.parseHtml("https://mp.weixin.qq.com/s/test", sampleHtml)
        assertEquals("锂硫电池最新进展：从材料到器件", parsed.title)
        assertEquals("电化学能源前沿", parsed.account)
        assertEquals("https://mmbiz.qpic.cn/mmbiz_jpg/abc/0?wx_fmt=jpeg", parsed.coverUrl)
        assertTrue(parsed.bodyText.contains("锂硫电池"))
        assertEquals("本文综述了锂硫电池正极材料与电解液的最新研究进展。", parsed.metaDescription)
    }

    @Test
    fun fallbackSummaryUsesMetaDescriptionAndTruncates() {
        val parsed = WeChatParser.parseHtml(
            "https://mp.weixin.qq.com/s/test",
            "<html><head><meta name=\"description\" content=\"这是摘要。\"></head><body></body></html>"
        )
        assertEquals("这是摘要。", WeChatParser.fallbackSummary(parsed))
        val longParsed = ParsedArticle(
            url = "https://mp.weixin.qq.com/s/test",
            title = "标题",
            account = "",
            publishTime = null,
            coverUrl = null,
            bodyText = "一".repeat(150),
            metaDescription = "",
        )
        val s = WeChatParser.fallbackSummary(longParsed)
        assertEquals(101, s.length)
        assertTrue(s.endsWith("…"))
    }

    @Test
    fun normalizeCoverUrlHandlesProtocolRelative() {
        assertEquals("https://mmbiz.qpic.cn/a.jpg", WeChatParser.normalizeCoverUrl("//mmbiz.qpic.cn/a.jpg"))
        assertNull(WeChatParser.normalizeCoverUrl(""))
    }
}

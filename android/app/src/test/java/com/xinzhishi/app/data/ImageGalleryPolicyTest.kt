package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageGalleryPolicyTest {
    @Test
    fun originalUrlRewritesWeChatSizeSegmentToZero() {
        assertEquals(
            "https://mmbiz.qpic.cn/sz_mmbiz_png/abc/0?wx_fmt=png&from=appmsg",
            ImageGalleryPolicy.originalUrl("https://mmbiz.qpic.cn/sz_mmbiz_png/abc/640?wx_fmt=png&from=appmsg"),
        )
        assertEquals(
            "https://mmbiz.qpic.cn/mmbiz_jpg/xyz/0?wx_fmt=jpeg",
            ImageGalleryPolicy.originalUrl("http://mmbiz.qpic.cn/mmbiz_jpg/xyz/1080?wx_fmt=jpeg#imgIndex=2"),
        )
        assertEquals(
            "https://mmbiz.qpic.cn/mmbiz_jpg/xyz/0?wx_fmt=jpeg&from=appmsg",
            ImageGalleryPolicy.originalUrl("https://mmbiz.qpic.cn/mmbiz_jpg/xyz/640?wx_fmt=jpeg&amp;from=appmsg"),
        )
        // 已经是原图 /0 或非尺寸段：只保持 https 与原路径，不误改
        assertEquals(
            "https://mmbiz.qpic.cn/mmbiz_png/abc/0?wx_fmt=png",
            ImageGalleryPolicy.originalUrl("http://mmbiz.qpic.cn/mmbiz_png/abc/0?wx_fmt=png#imgIndex=0"),
        )
        assertEquals(
            "https://mmbiz.qpic.cn/mmbiz_png/abc/raw?wx_fmt=png",
            ImageGalleryPolicy.originalUrl("https://mmbiz.qpic.cn/mmbiz_png/abc/raw?wx_fmt=png"),
        )
        assertEquals(
            "https://mmbiz.qpic.cn/mmbiz_png/abc/12345?wx_fmt=png",
            ImageGalleryPolicy.originalUrl("https://mmbiz.qpic.cn/mmbiz_png/abc/12345?wx_fmt=png"),
        )
    }

    @Test
    fun originalUrlLeavesOtherHostsUntouched() {
        assertEquals(
            "https://example.org/img/640?x=1",
            ImageGalleryPolicy.originalUrl("https://example.org/img/640?x=1"),
        )
        assertEquals(
            "http://10.0.2.2:18935/full1.png",
            ImageGalleryPolicy.originalUrl("http://10.0.2.2:18935/full1.png"),
        )
        assertEquals(
            "https://mmbiz.qpic.cn.evil.example/abc/640",
            ImageGalleryPolicy.originalUrl("https://mmbiz.qpic.cn.evil.example/abc/640"),
        )
        assertEquals("not-a-url", ImageGalleryPolicy.originalUrl("not-a-url"))
    }

    @Test
    fun sanitizeWebUrlOnlyAllowsHttpAndHttps() {
        assertEquals("https://example.org/a.png", ImageGalleryPolicy.sanitizeWebUrl(" https://example.org/a.png "))
        assertEquals("http://10.0.2.2:18935/a.png", ImageGalleryPolicy.sanitizeWebUrl("http://10.0.2.2:18935/a.png"))
        assertEquals(
            "https://mmbiz.qpic.cn/x/640?wx_fmt=png&from=appmsg",
            ImageGalleryPolicy.sanitizeWebUrl("https://mmbiz.qpic.cn/x/640?wx_fmt=png&amp;from=appmsg"),
        )
        assertNull(ImageGalleryPolicy.sanitizeWebUrl("javascript:alert(1)"))
        assertNull(ImageGalleryPolicy.sanitizeWebUrl("data:image/png;base64,AAAA"))
        assertNull(ImageGalleryPolicy.sanitizeWebUrl("blob:https://example.org/123"))
        assertNull(ImageGalleryPolicy.sanitizeWebUrl("file:///data/local/tmp/a.png"))
        assertNull(ImageGalleryPolicy.sanitizeWebUrl("content://media/external/images/1"))
        assertNull(ImageGalleryPolicy.sanitizeWebUrl(""))
        assertNull(ImageGalleryPolicy.sanitizeWebUrl(null))
        assertNull(ImageGalleryPolicy.sanitizeWebUrl("https://example.org/a b.png"))
        assertNull(ImageGalleryPolicy.sanitizeWebUrl("https://example.org/" + "a".repeat(5000)))
    }

    @Test
    fun parseBridgePayloadBuildsOriginalAndPreviewAndMapsIndex() {
        val json = """["https://example.org/img/thumb1.png","https://mmbiz.qpic.cn/mmbiz_png/abc/640?wx_fmt=png&from=appmsg","https://example.org/img/thumb3.png"]"""
        val payload = ImageGalleryPolicy.parseBridgePayload(json, 1)
        assertNotNull(payload)
        payload!!
        assertEquals(3, payload.images.size)
        assertEquals(1, payload.index)
        assertEquals("https://mmbiz.qpic.cn/mmbiz_png/abc/0?wx_fmt=png&from=appmsg", payload.images[1].originalUrl)
        assertEquals("https://mmbiz.qpic.cn/mmbiz_png/abc/640?wx_fmt=png&from=appmsg", payload.images[1].previewUrl)
        assertEquals("https://example.org/img/thumb1.png", payload.images[0].originalUrl)
        assertEquals("https://example.org/img/thumb1.png", payload.images[0].previewUrl)
    }

    @Test
    fun parseBridgePayloadDropsInvalidEntriesButKeepsClickedIndex() {
        val json = """["https://example.org/a.png","javascript:alert(1)","data:image/png;base64,AAAA","https://example.org/c.png","file:///tmp/x.png"]"""
        val payload = ImageGalleryPolicy.parseBridgePayload(json, 3)
        assertNotNull(payload)
        payload!!
        assertEquals(2, payload.images.size)
        assertEquals(1, payload.index)
        assertEquals("https://example.org/c.png", payload.images[payload.index].originalUrl)

        // 被点击的那张本身非法：拒绝打开，避免查看器展示错图
        assertNull(ImageGalleryPolicy.parseBridgePayload(json, 1))
        assertNull(ImageGalleryPolicy.parseBridgePayload(json, 4))
    }

    @Test
    fun parseBridgePayloadRejectsMalformedInput() {
        assertNull(ImageGalleryPolicy.parseBridgePayload(null, 0))
        assertNull(ImageGalleryPolicy.parseBridgePayload("", 0))
        assertNull(ImageGalleryPolicy.parseBridgePayload("[]", 0))
        assertNull(ImageGalleryPolicy.parseBridgePayload("{}", 0))
        assertNull(ImageGalleryPolicy.parseBridgePayload("""["https://example.org/a.png"""", 0))
        assertNull(ImageGalleryPolicy.parseBridgePayload("""["https://example.org/a.png",]""", 0))
        assertNull(ImageGalleryPolicy.parseBridgePayload("""["https://example.org/a.png"] trailing""", 0))
        assertNull(ImageGalleryPolicy.parseBridgePayload("""[123]""", 0))
        assertNull(ImageGalleryPolicy.parseBridgePayload("""["https://example.org/a.png"]""", -1))
        assertNull(ImageGalleryPolicy.parseBridgePayload("""["https://example.org/a.png"]""", 1))
        assertNull(ImageGalleryPolicy.parseBridgePayload("[" + "\"https://example.org/a.png\",".repeat(5000) + "\"x\"]", 0))
        assertNull(ImageGalleryPolicy.parseBridgePayload("\"" + "a".repeat(300 * 1024) + "\"", 0))
    }

    @Test
    fun parseBridgePayloadHandlesJsonEscapes() {
        val json = """["https:\/\/example.org\/a.png","\u0068ttps://example.org/b.png","https://example.org/c.png?q=a\u0026b=c"]"""
        val payload = ImageGalleryPolicy.parseBridgePayload(json, 2)
        assertNotNull(payload)
        payload!!
        assertEquals(3, payload.images.size)
        assertEquals("https://example.org/a.png", payload.images[0].originalUrl)
        assertEquals("https://example.org/b.png", payload.images[1].originalUrl)
        assertEquals("https://example.org/c.png?q=a&b=c", payload.images[2].originalUrl)

        assertEquals(listOf("a\"b\\c/d\ne中"), ImageGalleryPolicy.parseJsonStringArray("""["a\"b\\c\/d\ne\u4e2d"]"""))
        assertNull(ImageGalleryPolicy.parseJsonStringArray("""["bad\u12"]"""))
        assertNull(ImageGalleryPolicy.parseJsonStringArray("""["bad\q"]"""))
    }

    @Test
    fun parseBridgePayloadCapsImageCount() {
        val many = (0 until ImageGalleryPolicy.MAX_IMAGES + 10).joinToString(",", "[", "]") { "\"https://example.org/$it.png\"" }
        val payload = ImageGalleryPolicy.parseBridgePayload(many, ImageGalleryPolicy.MAX_IMAGES - 1)
        assertNotNull(payload)
        assertEquals(ImageGalleryPolicy.MAX_IMAGES, payload!!.images.size)
        assertEquals(ImageGalleryPolicy.MAX_IMAGES - 1, payload.index)
        // 超出上限的点击索引不越界展示错误图片
        assertNull(ImageGalleryPolicy.parseBridgePayload(many, ImageGalleryPolicy.MAX_IMAGES))
    }

    @Test
    fun doubleTapAndClampZoomStayWithinLimits() {
        assertEquals(2.5f, ImageGalleryPolicy.doubleTapTarget(1f), 0f)
        assertEquals(1f, ImageGalleryPolicy.doubleTapTarget(1.5f), 0f)
        assertEquals(1f, ImageGalleryPolicy.doubleTapTarget(2.5f), 0f)
        assertEquals(2.5f, ImageGalleryPolicy.doubleTapTarget(1.05f), 0f)
        assertEquals(1f, ImageGalleryPolicy.clampZoom(0.2f), 0f)
        assertEquals(1f, ImageGalleryPolicy.clampZoom(-3f), 0f)
        assertEquals(4f, ImageGalleryPolicy.clampZoom(9f), 0f)
        assertEquals(1.8f, ImageGalleryPolicy.clampZoom(1.8f), 0f)
        assertEquals(1f, ImageGalleryPolicy.clampZoom(Float.NaN), 0f)
        assertEquals(1f, ImageGalleryPolicy.clampZoom(Float.POSITIVE_INFINITY), 0f)
    }

    @Test
    fun fittedSizeMatchesContentScaleFit() {
        fun assertFit(expectedW: Float, expectedH: Float, w: Float, h: Float, vw: Float, vh: Float) {
            val fit = ImageGalleryPolicy.fittedSize(w, h, vw, vh)
            assertNotNull(fit)
            assertEquals(expectedW, fit!!.first, 0.001f)
            assertEquals(expectedH, fit.second, 0.001f)
        }
        assertFit(1080f, 540f, 1080f, 540f, 1080f, 2340f)
        assertFit(1080f, 810f, 4000f, 3000f, 1080f, 2340f)
        assertFit(540f, 2340f, 540f, 2340f, 1080f, 2340f)
        assertFit(1080f, 900f, 300f, 250f, 1080f, 2340f)
        assertNull(ImageGalleryPolicy.fittedSize(0f, 100f, 1080f, 2340f))
        assertNull(ImageGalleryPolicy.fittedSize(100f, 100f, 0f, 2340f))
    }

    @Test
    fun clampOffsetPreventsShowingBlankSpace() {
        // 横向放大 2× 可左右拖 540px；纵向内容未超出视口不能拖
        assertEquals(540f, ImageGalleryPolicy.clampOffset(1000f, 1080f, 1080f, 2f), 0f)
        assertEquals(-540f, ImageGalleryPolicy.clampOffset(-1000f, 1080f, 1080f, 2f), 0f)
        assertEquals(0f, ImageGalleryPolicy.clampOffset(300f, 600f, 2340f, 2f), 0f)
        // 纵向长图放大后按实际内容高度限制
        assertEquals(1500f, ImageGalleryPolicy.clampOffset(5000f, 2000f, 1000f, 2f), 0f)
        assertEquals(0f, ImageGalleryPolicy.clampOffset(500f, 1080f, 1080f, 1f), 0f)
        assertEquals(0f, ImageGalleryPolicy.clampOffset(Float.NaN, 1080f, 1080f, 2f), 0f)
        assertEquals(0f, ImageGalleryPolicy.clampOffset(100f, 0f, 1080f, 2f), 0f)
    }

    @Test
    fun clampIndexKeepsPagerRange() {
        assertEquals(0, ImageGalleryPolicy.clampIndex(-5, 3))
        assertEquals(2, ImageGalleryPolicy.clampIndex(9, 3))
        assertEquals(1, ImageGalleryPolicy.clampIndex(1, 3))
        assertEquals(0, ImageGalleryPolicy.clampIndex(4, 0))
        assertTrue(ImageGalleryPolicy.clampIndex(0, 1) == 0)
    }
}

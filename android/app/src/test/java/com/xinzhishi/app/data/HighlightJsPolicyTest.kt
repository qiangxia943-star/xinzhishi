package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HighlightJsPolicyTest {
    @Test
    fun engineJsIsEs5CompatibleAndIdempotentWithAllNineCommands() {
        val js = HighlightJsPolicy.ENGINE_JS
        for (forbidden in listOf("?.", "??", "replaceAll", ".at(", "structuredClone", "=>", "`", "const ", "let ")) {
            assertFalse("ES5 forbidden token '$forbidden' found in engine JS", js.contains(forbidden))
        }
        assertTrue(js.contains("window.__xzsHLVersion === 1"))
        assertEquals(1, Regex("innerHTML").findAll(js).count())
        assertFalse(Regex("innerHTML\\s*=").containsMatchIn(js))
        assertFalse(js.contains("insertAdjacentHTML"))
        assertFalse(js.contains("outerHTML"))
        assertTrue(js.contains("document.createElement('mark')"))
        assertTrue(js.contains("splitText"))
        assertTrue(js.contains("normalize()"))
        val methodNames = listOf(
            "extractDoc", "captureSelection", "applySegments", "clearMarks", "consumeLastTap",
            "scrollToKey", "clearSelection", "setWatchMutations", "captureSnapshotHtml",
        )
        for (name in methodNames) {
            assertTrue("missing JS method $name", js.contains("$name: $name"))
        }
        for (signal in listOf("sel_changed", "sel_cleared", "mark_tap", "dom_mutated")) {
            assertTrue("missing signal $signal", js.contains("'$signal'"))
        }
        assertTrue(js.contains("window.XinZhiShiHL"))
        assertTrue(js.contains("window.XinZhiShiHLSignal"))
        assertTrue(js.contains("3000"))
        assertTrue(js.contains("1200"))
        assertTrue(js.contains("xzs-flash"))
        assertTrue(js.contains("_lastTap"))
        assertTrue(js.contains("ev.isTrusted !== true"))
        assertTrue(js.contains("rootFound"))
        assertTrue(js.contains("data-xzs-k"))
        assertTrue(js.contains("data-xzs-c"))
        assertTrue(js.contains("data-xzs-n"))
    }

    @Test
    fun highlightCssHasFourColorsLightDarkDashedNoteAndLinkSpecificity() {
        val css = HighlightJsPolicy.HIGHLIGHT_CSS
        assertTrue(css.contains("#js_content"))
        assertTrue(css.contains("user-select: text !important"))
        assertTrue(css.contains("rgba(250, 204, 21, 0.34)"))
        assertTrue(css.contains("rgba(240, 180, 41, 0.26)"))
        assertTrue(css.contains("rgba(11, 150, 130, 0.22)"))
        assertTrue(css.contains("rgba(63, 217, 198, 0.22)"))
        assertTrue(css.contains("rgba(31, 115, 208, 0.20)"))
        assertTrue(css.contains("rgba(124, 196, 255, 0.22)"))
        assertTrue(css.contains("rgba(225, 75, 100, 0.20)"))
        assertTrue(css.contains("rgba(255, 123, 138, 0.24)"))
        for (key in listOf("green", "blue", "pink")) {
            assertTrue(css.contains("mark.xzs-hl[data-xzs-c=\"$key\"]"))
            assertTrue(css.contains("html.xzs-dark mark.xzs-hl[data-xzs-c=\"$key\"]"))
        }
        assertTrue(css.contains("mark.xzs-hl[data-xzs-n=\"1\"]"))
        assertTrue(css.contains("text-decoration: underline dashed"))
        assertTrue(css.contains("text-decoration-thickness: 1.5px"))
        assertTrue(css.contains("html.xzs-dark mark.xzs-hl[data-xzs-n=\"1\"]"))
        assertTrue(css.contains("html.xzs-dark mark.xzs-hl a, html.xzs-dark mark.xzs-hl a *"))
        assertTrue(css.contains("#3FD9C6"))
        assertTrue(css.contains(".xzs-hl.xzs-flash"))
        assertTrue(css.contains("@keyframes xzs-flash"))
        assertTrue(css.contains("prefers-reduced-motion: reduce"))
        assertFalse(css.contains("linear-gradient"))
        assertFalse(css.toLowerCase().contains("violet"))
        assertFalse(css.toLowerCase().contains("purple"))
    }

    @Test
    fun readerDarkCssExcludesHighlightsFromGlobalTransparentOverride() {
        val css = ReaderThemePolicy.DARK_CSS
        val matches = Regex(":not\\(\\.xzs-hl\\)").findAll(css).count()
        assertEquals(2, matches)
        assertTrue(css.contains(":not(svg *):not(.xzs-hl)"))
        assertTrue(css.contains(":not(td):not(th):not(.xzs-hl)"))
    }

    @Test
    fun jsStringLiteralEscapesSentinelsQuotesBackslashesAndLineSeparators() {
        val sentinel = "<b>样本</b></script>\n\"\\'\u2028\u2029"
        val literal = HighlightJsPolicy.jsStringLiteral(sentinel)
        assertTrue(literal.startsWith("\"") && literal.endsWith("\""))
        assertFalse(literal.contains("<"))
        assertFalse(literal.contains("</script>"))
        assertFalse(literal.contains("\n"))
        assertFalse(literal.contains("\u2028"))
        assertFalse(literal.contains("\u2029"))
        assertTrue(literal.contains("\\u003c"))
        assertTrue(literal.contains("\\\""))
        assertTrue(literal.contains("\\\\"))
        assertTrue(literal.contains("\\n"))
        assertTrue(literal.contains("\\u2028"))
        assertTrue(literal.contains("\\u2029"))
        val script = HighlightJsPolicy.scriptApplySegments(
            """[{"s":0,"e":3,"c":"yellow","n":0,"k":"h1"}]""",
        )
        assertTrue(script.startsWith("window.__xzsHL.applySegments("))
        assertFalse(script.contains("</script>"))
        val keyScript = HighlightJsPolicy.scriptScrollToKey("h1\");alert(1);//")
        assertFalse(keyScript.contains("h1\");alert"))
        assertTrue(keyScript.contains("\\\""))
        // CSS 注入脚本使用 textContent（非 innerHTML 拼接）
        val cssScript = HighlightJsPolicy.ensureCssScript()
        assertTrue(cssScript.contains("textContent="))
        assertFalse(cssScript.contains("innerHTML"))
        assertFalse(cssScript.contains("linear-gradient"))
    }

    @Test
    fun signalValidationEnforcesWhitelistAndLength() {
        for (valid in listOf("sel_changed", "sel_cleared", "mark_tap", "dom_mutated")) {
            assertEquals(valid, HighlightJsPolicy.validateSignal(valid))
            assertEquals(valid, HighlightJsPolicy.validateSignal(valid, fallbackBridge = true))
        }
        assertNull(HighlightJsPolicy.validateSignal(null))
        assertNull(HighlightJsPolicy.validateSignal(""))
        assertNull(HighlightJsPolicy.validateSignal("saveAnnotation"))
        assertNull(HighlightJsPolicy.validateSignal("sel_changed "))
        assertNull(HighlightJsPolicy.validateSignal("x".repeat(33), fallbackBridge = true))
        assertNull(HighlightJsPolicy.validateSignal("x".repeat(2049)))
        assertNull(HighlightJsPolicy.validateSignal("javascript:alert(1)"))
        assertEquals(4, HighlightJsPolicy.VALID_SIGNALS.size)
    }

    @Test
    fun segmentPayloadValidationRejectsMalformedOutOfRangeAndUnknownColors() {
        val valid = """[{"s":1,"e":3,"c":"yellow","n":0,"k":"h1"},{"s":3,"e":5,"c":"blue","n":1,"k":"h2,h3"}]"""
        assertTrue(HighlightJsPolicy.validateSegmentsJson(valid, 10))
        assertTrue(HighlightJsPolicy.validateSegmentsJson("[]", 0))
        assertFalse(HighlightJsPolicy.validateSegmentsJson(null, 10))
        assertFalse(HighlightJsPolicy.validateSegmentsJson("not json", 10))
        assertFalse(HighlightJsPolicy.validateSegmentsJson("""[{"s":0,"e":1,"c":"yellow","n":0,"k":"h1"}]""", 0))
        assertFalse(HighlightJsPolicy.validateSegmentsJson("""[{"s":-1,"e":1,"c":"yellow","n":0,"k":"h1"}]""", 10))
        assertFalse(HighlightJsPolicy.validateSegmentsJson("""[{"s":4,"e":4,"c":"yellow","n":0,"k":"h1"}]""", 10))
        assertFalse(HighlightJsPolicy.validateSegmentsJson("""[{"s":0,"e":11,"c":"yellow","n":0,"k":"h1"}]""", 10))
        assertFalse(HighlightJsPolicy.validateSegmentsJson("""[{"s":0,"e":2,"c":"purple","n":0,"k":"h1"}]""", 10))
        assertFalse(HighlightJsPolicy.validateSegmentsJson("""[{"s":0,"e":2,"c":"yellow","n":2,"k":"h1"}]""", 10))
        assertFalse(HighlightJsPolicy.validateSegmentsJson("""[{"s":0,"e":2,"c":"yellow","n":0,"k":"bad key"}]""", 10))
        assertFalse(HighlightJsPolicy.validateSegmentsJson("""[{"s":0,"e":2,"c":"yellow","n":0,"k":"h1","extra":1}]""", 10))
        assertFalse(HighlightJsPolicy.validateSegmentsJson("""[{"s":0.5,"e":2,"c":"yellow","n":0,"k":"h1"}]""", 10))
        assertFalse(HighlightJsPolicy.validateSegmentsJson("""[{"s":0,"e":2,"c":"yellow","n":0,"k":"h1,"}]""", 10))
        assertFalse(
            HighlightJsPolicy.validateSegmentsJson(
                """[{"s":0,"e":2,"c":"yellow","n":0,"k":"${"a".repeat(25)}"}]""",
                10,
            ),
        )
    }

    @Test
    fun originRuleIsExactSchemeHostPortAndRejectsNonHttp() {
        assertEquals(
            "https://mp.weixin.qq.com",
            HighlightJsPolicy.originRuleForUrl("https://MP.Weixin.QQ.com/s/abc?x=1#f"),
        )
        assertEquals(
            "http://10.0.2.2:18936",
            HighlightJsPolicy.originRuleForUrl("http://10.0.2.2:18936/wechat_clean.html"),
        )
        assertEquals(
            "https://offline.xinzhishi.local",
            HighlightJsPolicy.originRuleForUrl(ArticleSnapshotStore.virtualUrl(9).replace("/article/9", "")),
        )
        assertNull(HighlightJsPolicy.originRuleForUrl(""))
        assertNull(HighlightJsPolicy.originRuleForUrl("javascript:alert(1)"))
        assertNull(HighlightJsPolicy.originRuleForUrl("file:///tmp/a.html"))
        assertNull(HighlightJsPolicy.originRuleForUrl("not a url"))
        assertEquals("https://offline.xinzhishi.local", HighlightJsPolicy.OFFLINE_ORIGIN)
    }
}

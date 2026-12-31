package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocxReaderTest {
    private fun fixture(name: String): java.io.File {
        val url = checkNotNull(javaClass.classLoader?.getResource("fixtures/v31/$name")) { "Missing test fixture: $name" }
        return java.io.File(url.toURI())
    }

    @Test fun structuredAndAdversarialDocuments() {
        for (name in listOf("structured_fixture")) {
            val file = fixture("$name.docx")
            assertTrue(file.isFile)
            DocxReader.validateZipAndXmlSafely(file)
            assertFalse(DocxReader.parseFile(file).isEmpty)
            assertNotNull(DocxReader.extractFirstValidImage(file))
            println("Accepted $name")
        }
        for (name in listOf("corrupt_badzip", "truncated_zip", "xxe_payload", "zipbomb_ratio")) {
            val file = fixture("$name.docx")
            assertTrue(file.isFile)
            try {
                DocxReader.validateZipAndXmlSafely(file)
                fail("Unexpected acceptance: $name")
            } catch (e: DocxParseException) {
                println("Rejected $name: " + e.message)
                if (name == "zipbomb_ratio") assertTrue(e.message!!.contains("Zip Bomb"))
            }
        }
    }

    @Test fun rejectsOversizedOrDeepXmlBeforeRendering() {
        val main = "word/document.xml" to documentXml(para("OK"))
        val secondary = "x".repeat(5 * 1024 * 1024).toByteArray()
        val inputs = listOf(
            buildZip(listOf(main, "word/styles.xml" to ByteArray(DocxReader.MAX_XML_ENTRY_BYTES + 1))),
            buildZip(listOf(main, "a.xml" to secondary, "b.xml" to secondary, "c.xml" to secondary)),
            docx("<w:r>".repeat(120) + "</w:r>".repeat(120)),
        )
        for (input in inputs) {
            try {
                DocxReader.parse(input.inputStream())
                fail("invalid XML budget")
            } catch (e: DocxParseException) {
                assertNotNull(e.message)
            }
        }
    }

    @Test fun rejectsUnsafeSecondaryXml() {
        val data = buildZip(listOf("word/document.xml" to documentXml(para("OK")),
            "word/_rels/document.xml.rels" to "<!DOCTYPE x><x/>".toByteArray()))
        try {
            DocxReader.parse(data.inputStream())
            fail("unsafe relationships")
        } catch (e: DocxParseException) {
            assertTrue(e.message!!.contains("不安全"))
        }
    }

    private fun buildZip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun documentXml(bodyXml: String, header: String = ""): ByteArray {
        val xml = header + """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">""" +
            "<w:body>$bodyXml</w:body></w:document>"
        return xml.toByteArray(Charsets.UTF_8)
    }

    private fun docx(bodyXml: String, header: String = ""): ByteArray =
        buildZip(listOf("word/document.xml" to documentXml(bodyXml, header)))

    private fun para(text: String, style: String? = null): String {
        val pPr = if (style != null) """<w:pPr><w:pStyle w:val="$style"/></w:pPr>""" else ""
        return "<w:p>$pPr<w:r><w:t>$text</w:t></w:r></w:p>"
    }

    private fun xmlText(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    @Test
    fun parsesTitleHeadingsAndParagraphs() {
        val body = buildString {
            append(para("锂硫电池研究进展", "Title"))
            append(para("一、研究背景", "Heading1"))
            append(para("硫正极具有高理论比容量。", null))
            append(para("二、实验方法", "Heading2"))
            append(
                "<w:p><w:pPr><w:pStyle w:val=\"Heading3\"/></w:pPr>" +
                    "<w:r><w:t>电化学测试</w:t></w:r><w:r><w:tab/><w:t>EIS</w:t></w:r><w:r><w:br/><w:t>第二行</w:t></w:r></w:p>",
            )
            append("<w:p><w:r><w:t></w:t></w:r></w:p>")
        }
        val doc = DocxReader.parse(ByteArrayInputStream(docx(body)))
        assertEquals(5, doc.blocks.size)
        assertEquals(DocxBlockType.TITLE, doc.blocks[0].type)
        assertEquals("锂硫电池研究进展", doc.blocks[0].text)
        assertEquals(DocxBlockType.HEADING1, doc.blocks[1].type)
        assertEquals("一、研究背景", doc.blocks[1].text)
        assertEquals(DocxBlockType.PARAGRAPH, doc.blocks[2].type)
        assertEquals("硫正极具有高理论比容量。", doc.blocks[2].text)
        assertEquals(DocxBlockType.HEADING2, doc.blocks[3].type)
        assertEquals(DocxBlockType.HEADING3, doc.blocks[4].type)
        assertEquals("电化学测试 EIS\n第二行", doc.blocks[4].text)
        assertEquals("锂硫电池研究进展", doc.title)
        assertTrue(doc.plainText.contains("硫正极具有高理论比容量。"))
        val summary = DocxReader.makeSummary(doc)
        assertTrue(summary.startsWith("硫正极具有高理论比容量。"))
        assertFalse(doc.isEmpty)
    }

    @Test
    fun ChineseBuiltInHeadingStyleIdsAreRecognized() {
        val body = para("标题") + para("第一章", "1") + para("小节", "2") + para("细节", "3")
        val doc = DocxReader.parse(ByteArrayInputStream(docx(body)))
        assertEquals(DocxBlockType.HEADING1, doc.blocks[1].type)
        assertEquals(DocxBlockType.HEADING2, doc.blocks[2].type)
        assertEquals(DocxBlockType.HEADING3, doc.blocks[3].type)
    }

    @Test
    fun emptyDocumentIsParsedHonestlyWithoutText() {
        val bytes = docx("")
        val doc = DocxReader.parse(ByteArrayInputStream(bytes))
        assertTrue(doc.blocks.isEmpty())
        assertTrue(doc.isEmpty)
        assertEquals("Word 文档 · 未检测到可提取的正文", DocxReader.makeSummary(doc))
        val html = DocxHtmlRenderer.render(doc, "空文档")
        assertTrue(html.contains("未检测到可提取的正文"))
        assertTrue(html.contains("空文档"))
    }

    @Test
    fun rendersCleanSelfContainedHtmlAndEscapesXss() {
        val body = para(xmlText("安全标题 <script>alert('x')</script>"), "Heading1") +
            para(xmlText("正文含 <img src=x onerror=alert(1)> & \"引号\""), null)
        val doc = DocxReader.parse(ByteArrayInputStream(docx(body)))
        val html = DocxHtmlRenderer.render(doc, "测试.docx")
        assertTrue(html.contains("<!DOCTYPE html>"))
        assertTrue(html.contains("<meta charset=\"UTF-8\">"))
        assertTrue(html.contains("<style>"))
        assertTrue(html.contains("&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt;"))
        assertTrue(html.contains("&lt;img src=x onerror=alert(1)&gt; &amp; &quot;引号&quot;"))
        assertFalse(html.contains("<script>"))
        assertFalse(html.contains("<img"))
        assertFalse(html.contains("<link"))
        assertFalse(html.contains("http://"))
        assertFalse(html.contains("https://"))
    }

    @Test
    fun rejectsZipBombByUncompressedSize() {
        val hugeText = "A".repeat(5 * 1024 * 1024)
        val bytes = docx(para(hugeText))
        assertTrue("compressed size should be small for zip bomb test", bytes.size < 200 * 1024)
        try {
            DocxReader.parse(ByteArrayInputStream(bytes))
            fail("expected DocxParseException for oversized document.xml")
        } catch (e: DocxParseException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("过大") || e.message.orEmpty().contains("Zip Bomb"))
        }
    }

    @Test
    fun rejectsZipBombByEntryCount() {
        val entries = ArrayList<Pair<String, ByteArray>>()
        for (i in 0 until DocxReader.MAX_ENTRIES + 20) {
            entries.add("word/media/img_$i.bin" to byteArrayOf(1, 2, 3))
        }
        entries.add("word/document.xml" to documentXml(para("正文")))
        try {
            DocxReader.parse(ByteArrayInputStream(buildZip(entries)))
            fail("expected DocxParseException for too many entries")
        } catch (e: DocxParseException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("条目过多"))
        }
    }

    @Test
    fun rejectsXxeAndDoctypeDeclarations() {
        val header = """<!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>"""
        val body = "<w:p><w:r><w:t>&xxe;</w:t></w:r></w:p>"
        val xml = header + """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$body</w:body></w:document>"""
        val bytes = buildZip(listOf("word/document.xml" to xml.toByteArray(Charsets.UTF_8)))
        try {
            DocxReader.parse(ByteArrayInputStream(bytes))
            fail("expected DocxParseException for XXE doctype")
        } catch (e: DocxParseException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("不安全"))
            assertFalse(e.message.orEmpty().contains("root:"))
        }
    }

    @Test
    fun rejectsEntityDeclarationEvenWithoutDoctype() {
        val body = "<w:p><w:r><w:t>&lt;!ENTITY xxe SYSTEM \"file:///etc/passwd\"&gt;</w:t></w:r></w:p>"
        // raw entity declaration inside XML text is escaped, so this is plain text and should parse safely
        val doc = DocxReader.parse(ByteArrayInputStream(docx(body)))
        assertTrue(doc.plainText.contains("<!ENTITY"))

        // but raw <!ENTITY in XML payload must be rejected before parsing
        val raw = """<?xml version="1.0"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><!ENTITY xxe SYSTEM "file:///etc/passwd">${para("x")}</w:body></w:document>"""
        val bytes = buildZip(listOf("word/document.xml" to raw.toByteArray(Charsets.UTF_8)))
        try {
            DocxReader.parse(ByteArrayInputStream(bytes))
            fail("expected rejection for raw ENTITY declaration")
        } catch (e: DocxParseException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("不安全"))
        }
    }

    @Test
    fun rejectsCorruptFilesSafely() {
        // 非 ZIP
        try {
            DocxReader.parse(ByteArrayInputStream("not a docx".toByteArray()))
            fail("expected rejection for non-zip bytes")
        } catch (e: DocxParseException) {
            assertNotNull(e.message)
        }
        // ZIP 缺少 word/document.xml
        try {
            DocxReader.parse(ByteArrayInputStream(buildZip(listOf("word/styles.xml" to "<x/>".toByteArray()))))
            fail("expected rejection for missing document.xml")
        } catch (e: DocxParseException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("缺少 word/document.xml"))
        }
        // 非法 XML
        val malformed = buildZip(listOf("word/document.xml" to "<w:document><w:body><w:p>".toByteArray()))
        try {
            DocxReader.parse(ByteArrayInputStream(malformed))
            fail("expected rejection for malformed xml")
        } catch (e: DocxParseException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("XML"))
        }
        // 空文件
        try {
            DocxReader.parse(ByteArrayInputStream(ByteArray(0)))
            fail("expected rejection for empty input")
        } catch (_: DocxParseException) {
        }
        // 空 document.xml
        try {
            DocxReader.parse(ByteArrayInputStream(buildZip(listOf("word/document.xml" to ByteArray(0)))))
            fail("expected rejection for empty document.xml")
        } catch (_: DocxParseException) {
        }
    }

    private fun findEocd(bytes: ByteArray): Int {
        for (i in bytes.size - 22 downTo 0) {
            if (bytes[i] == 0x50.toByte() && bytes[i + 1] == 0x4b.toByte() &&
                bytes[i + 2] == 0x05.toByte() && bytes[i + 3] == 0x06.toByte()
            ) return i
        }
        return -1
    }

    private fun assertTruncatedRejected(bytes: ByteArray, label: String) {
        try {
            DocxReader.parse(ByteArrayInputStream(bytes))
            fail("expected DocxParseException for $label")
        } catch (e: DocxParseException) {
            val msg = e.message.orEmpty()
            assertTrue("$label -> $msg", msg.contains("ZIP") || msg.contains("中央目录") || msg.contains("截断") || msg.contains("损坏"))
        }
    }

    @Test
    fun rejectsTruncatedZipMissingCentralDirectoryOrDamagedTail() {
        val valid = docx(para("正文内容"))
        val eocd = findEocd(valid)
        assertTrue("valid docx must have EOCD", eocd > 0)

        // 1) 删除中央目录与 EOCD（仅保留本地文件头 + 数据）：即使 document.xml 可读也必须拒绝
        assertTruncatedRejected(valid.copyOfRange(0, eocd), "missing central directory")
        // 2) 尾部截断（EOCD/中央目录不完整）
        assertTruncatedRejected(valid.copyOfRange(0, valid.size - 5), "truncated tail")
        // 3) 损坏 EOCD 签名
        val damaged = valid.copyOf()
        damaged[eocd + 2] = 0x00
        damaged[eocd + 3] = 0x00
        assertTruncatedRejected(damaged, "damaged EOCD")
        // 4) 中央目录偏移越界
        val badOffset = valid.copyOf()
        badOffset[eocd + 16] = 0xFF.toByte()
        badOffset[eocd + 17] = 0xFF.toByte()
        badOffset[eocd + 18] = 0xFF.toByte()
        badOffset[eocd + 19] = 0x7F.toByte()
        assertTruncatedRejected(badOffset, "central directory offset out of range")
    }

    @Test
    fun continuesReadingEntriesAfterDocumentXmlAndStillParses() {
        val bytes = buildZip(
            listOf(
                "word/document.xml" to documentXml(para("正文在第一个条目")),
                "word/styles.xml" to "<w:styles/>".toByteArray(),
                "docProps/core.xml" to "<core/>".toByteArray(),
            ),
        )
        val doc = DocxReader.parse(ByteArrayInputStream(bytes))
        assertEquals("正文在第一个条目", doc.plainText)
    }

    @Test
    fun rejectsDoubleEntryZipWithSingleByteRemovedImmediatelyBeforeEocd() {
        val valid = buildZip(
            listOf(
                "word/document.xml" to documentXml(para("正文")),
                "word/styles.xml" to "<w:styles/>".toByteArray(),
            ),
        )
        val eocd = findEocd(valid)
        assertTrue("valid double-entry zip must have EOCD", eocd > 0)
        // 精确删除 EOCD 紧前 1 字节（中央目录最后 1 字节）：本地文件条目仍完整，旧实现会误放行
        val truncated = ByteArray(valid.size - 1)
        System.arraycopy(valid, 0, truncated, 0, eocd - 1)
        System.arraycopy(valid, eocd, truncated, eocd - 1, valid.size - eocd)
        assertEquals(valid.size - 1, truncated.size)
        assertTruncatedRejected(truncated, "one byte removed immediately before EOCD")
        // 原始双条目 ZIP 必须继续正常解析（保留正常 .docx 通过）
        assertEquals("正文", DocxReader.parse(ByteArrayInputStream(valid)).plainText)

        // EOCD 声明条目数（2）与实际不一致（改为 3）时拒绝
        val badCount = valid.copyOf()
        badCount[eocd + 10] = 3
        badCount[eocd + 11] = 0
        assertTruncatedRejected(badCount, "declared central directory entry count mismatch")
    }

    @Test
    fun rejectsCentralDirectoryRecordWithVariableFieldOverflow() {
        val valid = buildZip(
            listOf(
                "word/document.xml" to documentXml(para("正文")),
                "word/styles.xml" to "<w:styles/>".toByteArray(),
            ),
        )
        val eocd = findEocd(valid)
        assertTrue(eocd > 0)
        val cdOffset = (valid[eocd + 16].toInt() and 0xFF) or
            ((valid[eocd + 17].toInt() and 0xFF) shl 8) or
            ((valid[eocd + 18].toInt() and 0xFF) shl 16) or
            ((valid[eocd + 19].toInt() and 0xFF) shl 24)
        // 把第一条中央目录项的 filename 长度改为 0xFFFF，变长字段越过 cdOffset + cdSize → 必须拒绝
        val bad = valid.copyOf()
        bad[cdOffset + 28] = 0xFF.toByte()
        bad[cdOffset + 29] = 0xFF.toByte()
        assertTruncatedRejected(bad, "central directory filename length overflow")
        // 第二条中央目录项签名损坏也必须被逐条目遍历发现
        val firstRecordLen = 46 +
            ((valid[cdOffset + 28].toInt() and 0xFF) or ((valid[cdOffset + 29].toInt() and 0xFF) shl 8)) +
            ((valid[cdOffset + 30].toInt() and 0xFF) or ((valid[cdOffset + 31].toInt() and 0xFF) shl 8)) +
            ((valid[cdOffset + 32].toInt() and 0xFF) or ((valid[cdOffset + 33].toInt() and 0xFF) shl 8))
        val badSig = valid.copyOf()
        badSig[cdOffset + firstRecordLen + 2] = 0x00
        assertTruncatedRejected(badSig, "second central directory entry signature damaged")
        assertEquals("正文", DocxReader.parse(ByteArrayInputStream(valid)).plainText)
    }
}

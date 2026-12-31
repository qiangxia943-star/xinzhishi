package com.xinzhishi.app.data

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.ErrorHandler
import org.xml.sax.SAXParseException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** .docx 正文块类型（轻量解析只提取标题与段落，不渲染图片/表格样式） */
enum class DocxBlockType {
    TITLE, HEADING1, HEADING2, HEADING3, PARAGRAPH
}

data class DocxBlock(
    val type: DocxBlockType,
    val text: String,
)

data class DocxDocument(
    val blocks: List<DocxBlock>,
    val plainText: String,
    val title: String,
) {
    val isEmpty: Boolean get() = blocks.isEmpty()
}

class DocxParseException(message: String) : Exception(message)

/**
 * 轻量 .docx 解析器（纯标准库 ZipInputStream + XML，无第三方依赖，可 JVM 单测）：
 * - 只读取 word/document.xml，提取 w:p 段落与 Heading/Title 样式，读取 w:t 文本、w:tab、w:br；
 * - 安全上限：条目数 MAX_ENTRIES、单条目/总解压字节 MAX_XML_ENTRY_BYTES / MAX_TOTAL_UNCOMPRESSED_BYTES，
 *   超限直接拒绝（防 Zip Bomb）；
 * - XXE / Billion Laughs 防护：拒绝任何 <!DOCTYPE / <!ENTITY 声明，并按安全配置 XML 工厂
 *   （禁用 DTD、外部实体、XInclude 与实体展开）；
 * - 损坏 ZIP / 缺少 document.xml / 非法 XML 统一抛出 DocxParseException（安全拒绝，不崩溃）。
 */
object DocxReader {
    const val MAX_ENTRIES = 512
    const val MAX_ZIP_BYTES = 32 * 1024 * 1024
    const val MAX_XML_ENTRY_BYTES = 6 * 1024 * 1024
    const val MAX_XML_TOTAL_BYTES = 12 * 1024 * 1024
    const val MAX_TOTAL_UNCOMPRESSED_BYTES = 64 * 1024 * 1024
    const val MAX_IMAGE_BYTES = 8 * 1024 * 1024
    const val MAX_BLOCKS = 5000
    const val MAX_TEXT_CHARS = 300_000
    const val SUMMARY_MAX_CHARS = 140

    private const val W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

    fun parseFile(file: File): DocxDocument = extractDocument(checkedRoot(file))

    fun validateZipAndXmlSafely(file: File) {
        checkedRoot(file)
    }

    internal fun checkedRoot(file: File): Element {
        if (!file.isFile) throw DocxParseException("文档不存在")
        if (file.length() !in 1..MAX_ZIP_BYTES.toLong()) throw DocxParseException("文档为空或过大")
        return try {
            // Allocate once for a private, immutable local copy. Do not buffer all media again.
            val data = ByteArray(file.length().toInt())
            java.io.DataInputStream(file.inputStream()).use { it.readFully(data) }
            validate(data)
        } catch (e: DocxParseException) {
            throw e
        } catch (_: Exception) {
            throw DocxParseException("无法读取文档文件")
        }
    }

    fun parse(input: InputStream): DocxDocument {
        val data = try {
            readAllBounded(input, MAX_ZIP_BYTES)
        } catch (e: DocxParseException) {
            throw e
        } catch (_: Exception) {
            throw DocxParseException("无法读取文档文件")
        }
        return extractDocument(validate(data))
    }

    private fun validate(data: ByteArray): Element {
        val directory = validateZipCentralDirectory(data)
        val budget = minOf(MAX_TOTAL_UNCOMPRESSED_BYTES.toLong(), maxOf(8L * 1024 * 1024, data.size * 80L))
        var consumed = 0L
        var xmlTotal = 0L
        var document: ByteArray? = null
        try {
            ZipInputStream(ByteArrayInputStream(data)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    val expected = directory.remove(name) ?: throw DocxParseException("ZIP 中央目录条目不一致")
                    val remaining = budget - consumed
                    if (expected > remaining) throw DocxParseException("文档解压体积或压缩比过大（Zip Bomb）")
                    val size = if (name.endsWith(".xml", true) || name.endsWith(".rels", true)) {
                        val xml = readBounded(zip, minOf(remaining, MAX_XML_TOTAL_BYTES - xmlTotal))
                        if (containsForbiddenXmlDeclaration(xml)) throw DocxParseException("文档包含不安全的 XML 声明")
                        if (name == "word/document.xml") document = xml
                        xmlTotal += xml.size
                        xml.size.toLong()
                    } else {
                        drainBounded(zip, remaining)
                    }
                    if (size != expected) throw DocxParseException("ZIP 中央目录大小不一致")
                    consumed += size
                    zip.closeEntry()
                }
            }
        } catch (e: DocxParseException) {
            throw e
        } catch (_: Exception) {
            throw DocxParseException("不是有效的 .docx 文件（ZIP 结构损坏）")
        }
        if (directory.isNotEmpty()) throw DocxParseException("ZIP 中央目录条目数不一致")
        val xml = document ?: throw DocxParseException("不是有效的 .docx 文件（缺少 word/document.xml）")
        if (xml.isEmpty()) throw DocxParseException("文档正文为空")
        val root = parseXmlSafely(xml)
        if (root.localName != "document" || root.getElementsByTagNameNS("*", "body").length == 0) throw DocxParseException("文档 XML 根节点错误")
        return root
    }

    internal fun optionalXml(zip: ZipFile, name: String): Element? {
        val entry = zip.getEntry(name) ?: return null
        val data = zip.getInputStream(entry).use { readAllBounded(it, MAX_XML_ENTRY_BYTES) }
        if (containsForbiddenXmlDeclaration(data)) throw DocxParseException("不安全的 XML 声明")
        return parseXmlSafely(data)
    }

    fun extractFirstValidImage(file: File): ByteArray? = runCatching {
        if (file.length() !in 1..MAX_ZIP_BYTES.toLong()) return null
        ZipFile(file).use { zip ->
            zip.entries().asSequence().take(MAX_ENTRIES).filter { it.name.startsWith("word/media/") }
                .firstNotNullOfOrNull { image(zip, it.name)?.second }
        }
    }.getOrNull()

    internal fun image(zip: ZipFile, path: String): Pair<String, ByteArray>? {
        if (!path.startsWith("word/media/") || ".." in path) return null
        val entry = zip.getEntry(path) ?: return null
        if (entry.size !in 24..MAX_IMAGE_BYTES.toLong()) return null
        val bytes = zip.getInputStream(entry).use { SafeNetworkPolicy.readBounded(it, MAX_IMAGE_BYTES.toLong()) } ?: return null
        val mime = imageType(bytes) ?: return null
        return mime to bytes
    }

    /** Validate dimensions before allocating decoded pixels or embedding any data URL. */
    internal fun imageType(bytes: ByteArray): String? {
        if (bytes.size !in 24..MAX_IMAGE_BYTES) return null
        fun byte(i: Int) = bytes[i].toInt() and 255
        fun be16(i: Int) = byte(i) * 256 + byte(i + 1)
        fun be32(i: Int) = be16(i) * 65536 + be16(i + 2)
        fun ascii(i: Int) = String(bytes, i, 4, Charsets.ISO_8859_1)
        fun checked(type: String, w: Int, h: Int): String? =
            type.takeIf { w in 1..16384 && h in 1..16384 && w.toLong() * h <= 48_000_000L }
        if (ascii(0) == "\u0089PNG" && be32(4) == 0x0d0a1a0a && ascii(12) == "IHDR") {
            return checked("image/png", be32(16), be32(20))
        }
        if (bytes.size >= 30 && ascii(0) == "RIFF" && ascii(8) == "WEBP") {
            return when (ascii(12)) {
                "VP8X" -> checked("image/webp", 1 + le16(bytes, 24) + byte(26) * 65536, 1 + le16(bytes, 27) + byte(29) * 65536)
                "VP8 " -> checked("image/webp", le16(bytes, 26) and 16383, le16(bytes, 28) and 16383)
                "VP8L" -> {
                    val packed = le32(bytes, 21).toInt()
                    checked("image/webp", (packed and 16383) + 1, ((packed ushr 14) and 16383) + 1)
                }
                else -> null
            }
        }
        if (be16(0) != 0xffd8) return null
        var offset = 2
        while (offset + 9 <= bytes.size && byte(offset) == 255) {
            val marker = byte(offset + 1)
            if (marker == 255) {
                offset++
                continue
            }
            val length = be16(offset + 2)
            if (length < 2 || offset + 2 + length > bytes.size) return null
            if (marker in 0xc0..0xc3) return checked("image/jpeg", be16(offset + 7), be16(offset + 5))
            offset += 2 + length
        }
        return null
    }

    private fun readAllBounded(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw DocxParseException("文档文件过大，已拒绝解析")
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    /**
     * ZIP 完整性校验：必须存在有效 EOCD，中央目录必须严格位于 EOCD 之前（cdOffset + cdSize <= eocdOffset），
     * 且逐条遍历中央目录内全部条目：校验 PK\\x01\\x02 签名、固定头 46 字节、filename/extra/comment 边界
     * 不越过 cdOffset + cdSize、总长度精确落在 cdOffset + cdSize；并返回条目名称、解压尺寸供实际遍历核对。
     * 缺失中央目录、EOCD 紧前截断 1 字节、损坏尾或条目数不一致的 ZIP 一律拒绝。
     */
    private fun validateZipCentralDirectory(data: ByteArray): MutableMap<String, Long> {
        if (data.size < 22) {
            throw DocxParseException("不是有效的 .docx 文件（ZIP 结构损坏）")
        }
        val minPos = maxOf(0, data.size - 65557)
        var eocd = -1
        for (i in data.size - 22 downTo minPos) {
            if (data[i] == 0x50.toByte() && data[i + 1] == 0x4b.toByte() &&
                data[i + 2] == 0x05.toByte() && data[i + 3] == 0x06.toByte()
            ) {
                eocd = i
                break
            }
        }
        if (eocd < 0) {
            throw DocxParseException("不是有效的 .docx 文件（ZIP 结构不完整，缺少中央目录）")
        }
        val commentLen = le16(data, eocd + 20)
        if (eocd + 22 + commentLen > data.size) {
            throw DocxParseException("不是有效的 .docx 文件（ZIP 中央目录注释损坏）")
        }
        val cdSize = le32(data, eocd + 12)
        val cdOffset = le32(data, eocd + 16)
        if (cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) {
            throw DocxParseException("不是有效的 .docx 文件（不支持 ZIP64 或 ZIP 结构损坏）")
        }
        val eocdOffset = eocd.toLong()
        if (cdOffset < 0L || cdSize < 0L || cdOffset + cdSize > eocdOffset) {
            throw DocxParseException("不是有效的 .docx 文件（ZIP 中央目录越界或截断）")
        }
        val declaredEntries = le16(data, eocd + 10)
        if (declaredEntries > MAX_ENTRIES) throw DocxParseException("文档条目过多（Zip Bomb）")
        val directory = mutableMapOf<String, Long>()
        val cdEnd = cdOffset + cdSize
        var ptr = cdOffset
        var parsed = 0
        while (ptr < cdEnd) {
            if (ptr + 46L > cdEnd) {
                throw DocxParseException("不是有效的 .docx 文件（ZIP 中央目录条目头截断）")
            }
            val p = ptr.toInt()
            if (data[p] != 0x50.toByte() || data[p + 1] != 0x4b.toByte() ||
                data[p + 2] != 0x01.toByte() || data[p + 3] != 0x02.toByte()
            ) {
                throw DocxParseException("不是有效的 .docx 文件（ZIP 中央目录签名损坏）")
            }
            val nameLen = le16(data, p + 28)
            val extraLen = le16(data, p + 30)
            val commentLen = le16(data, p + 32)
            val recordLen = 46L + nameLen.toLong() + extraLen.toLong() + commentLen.toLong()
            if (ptr + recordLen > cdEnd) {
                throw DocxParseException("不是有效的 .docx 文件（ZIP 中央目录变长字段越界或截断）")
            }
            val name = String(data, p + 46, nameLen, Charsets.UTF_8)
            val local = le32(data, p + 42)
            if (local + 30 + nameLen > cdOffset || le32(data, local.toInt()) != 0x04034b50L ||
                le16(data, local.toInt() + 26) != nameLen ||
                String(data, local.toInt() + 30, nameLen, Charsets.UTF_8) != name ||
                name.startsWith('/') || '\\' in name || name.split('/').any { it == ".." || it == "." } ||
                directory.put(name, le32(data, p + 24)) != null
            ) throw DocxParseException("ZIP 中央目录路径或本地条目异常")
            ptr += recordLen
            parsed++
            if (parsed > declaredEntries) {
                throw DocxParseException("不是有效的 .docx 文件（ZIP 中央目录条目数不一致）")
            }
        }
        if (ptr != cdEnd) {
            throw DocxParseException("不是有效的 .docx 文件（ZIP 中央目录长度不匹配）")
        }
        if (parsed != declaredEntries) {
            throw DocxParseException("不是有效的 .docx 文件（ZIP 中央目录条目数不一致）")
        }
        return directory
    }

    private fun le16(data: ByteArray, pos: Int): Int {
        if (pos < 0 || pos + 2 > data.size) throw DocxParseException("不是有效的 .docx 文件（ZIP 结构损坏）")
        return (data[pos].toInt() and 0xFF) or ((data[pos + 1].toInt() and 0xFF) shl 8)
    }

    private fun le32(data: ByteArray, pos: Int): Long {
        if (pos < 0 || pos + 4 > data.size) throw DocxParseException("不是有效的 .docx 文件（ZIP 结构损坏）")
        return (data[pos].toLong() and 0xFF) or
            ((data[pos + 1].toLong() and 0xFF) shl 8) or
            ((data[pos + 2].toLong() and 0xFF) shl 16) or
            ((data[pos + 3].toLong() and 0xFF) shl 24)
    }

    /** 有界读取 word/document.xml（限制单条目与总解压字节，防 Zip Bomb） */
    private fun readBounded(zip: ZipInputStream, remainingBudget: Long): ByteArray {
        if (remainingBudget <= 0L) {
            throw DocxParseException("文档解压后体积过大，已拒绝解析（防止 Zip Bomb）")
        }
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        val limit = minOf(MAX_XML_ENTRY_BYTES.toLong(), remainingBudget)
        while (true) {
            val read = zip.read(buf)
            if (read <= 0) break
            total += read
            if (total > limit) {
                throw DocxParseException("文档解压后体积过大，已拒绝解析（防止 Zip Bomb）")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun drainBounded(zip: ZipInputStream, remainingBudget: Long): Long {
        if (remainingBudget <= 0L) {
            throw DocxParseException("文档解压后体积过大，已拒绝解析（防止 Zip Bomb）")
        }
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = zip.read(buf)
            if (read <= 0) break
            total += read
            if (total > remainingBudget) {
                throw DocxParseException("文档解压后体积过大，已拒绝解析（防止 Zip Bomb）")
            }
        }
        return total
    }

    /** 以 ASCII 字节视角检测 DOCTYPE/ENTITY（不依赖 XML 解析器特性，Android/JVM 行为一致） */
    private fun containsForbiddenXmlDeclaration(bytes: ByteArray): Boolean {
        val text = String(bytes, Charsets.ISO_8859_1).replace("\u0000", "")
        return text.contains("<!doctype", true) || text.contains("<!entity", true)
    }

    private fun parseXmlSafely(bytes: ByteArray): Element {
        try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            factory.isValidating = false
            factory.isExpandEntityReferences = false
            runCatching { factory.isXIncludeAware = false }
            runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            runCatching { factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
            val builder = factory.newDocumentBuilder()
            builder.setEntityResolver { _, _ -> throw DocxParseException("文档包含不安全的外部实体") }
            builder.setErrorHandler(object : ErrorHandler {
                override fun warning(exception: SAXParseException?) = Unit
                override fun error(exception: SAXParseException?) {
                    if (exception != null) throw exception
                }

                override fun fatalError(exception: SAXParseException?) {
                    if (exception != null) throw exception
                }
            })
            val doc = builder.parse(ByteArrayInputStream(bytes))
            val root = doc.documentElement ?: throw DocxParseException("文档 XML 缺少根节点")
            checkDepth(root, 0)
            return root
        } catch (e: DocxParseException) {
            throw e
        } catch (_: Exception) {
            throw DocxParseException("文档 XML 损坏或格式不受支持")
        }
    }

    private fun checkDepth(element: Element, depth: Int) {
        if (depth > 100) throw DocxParseException("文档 XML 嵌套过深")
        var child = element.firstChild
        while (child != null) {
            if (child is Element) checkDepth(child, depth + 1)
            child = child.nextSibling
        }
    }

    private fun extractDocument(root: Element): DocxDocument {
        val body = root.getElementsByTagNameNS(W_NS, "body").item(0) as? Element ?: root
        val paragraphs = body.getElementsByTagNameNS(W_NS, "p")
        val blocks = ArrayList<DocxBlock>()
        var textChars = 0
        for (i in 0 until paragraphs.length) {
            val p = paragraphs.item(i) as? Element ?: continue
            if (isInsideParagraphProperties(p)) continue
            val style = paragraphStyle(p)
            val text = collectParagraphText(p)
            if (text.isBlank()) continue
            if (blocks.size >= MAX_BLOCKS) {
                throw DocxParseException("文档段落过多，已拒绝解析")
            }
            textChars += text.length
            if (textChars > MAX_TEXT_CHARS) {
                throw DocxParseException("文档文字内容过大，已拒绝解析")
            }
            blocks.add(DocxBlock(blockType(style), text))
        }
        val title = blocks.firstOrNull { it.type == DocxBlockType.TITLE }?.text
            ?: blocks.firstOrNull()?.text
            ?: ""
        val plain = blocks.joinToString("\n") { it.text }
        return DocxDocument(blocks = blocks, plainText = plain, title = title)
    }

    private fun isInsideParagraphProperties(p: Element): Boolean {
        val parent = p.parentNode
        if (parent is Element) {
            val name = localName(parent)
            if (name == "pPr" || name == "rPr") return true
        }
        return false
    }

    private fun paragraphStyle(p: Element): String? {
        val pPr = firstChildElement(p, "pPr") ?: return null
        val pStyle = firstChildElement(pPr, "pStyle") ?: return null
        return attrVal(pStyle)
    }

    internal fun blockType(style: String?): DocxBlockType {
        val s = style?.trim()?.lowercase().orEmpty()
        return when {
            s == "title" || s == "titlechar" || s == "标题" -> DocxBlockType.TITLE
            s.startsWith("heading1") || s.startsWith("heading 1") || s == "1" || s == "标题1" -> DocxBlockType.HEADING1
            s.startsWith("heading2") || s.startsWith("heading 2") || s == "2" || s == "标题2" ||
                s == "subtitle" -> DocxBlockType.HEADING2
            s.startsWith("heading3") || s.startsWith("heading 3") || s == "3" || s == "标题3" -> DocxBlockType.HEADING3
            else -> DocxBlockType.PARAGRAPH
        }
    }

    private fun collectParagraphText(p: Element): String {
        val sb = StringBuilder()
        fun walk(node: Node) {
            when (node) {
                is Element -> {
                    when (localName(node)) {
                        "t" -> sb.append(node.textContent ?: "")
                        "tab" -> sb.append(' ')
                        "br", "cr" -> sb.append('\n')
                        "pPr", "rPr", "instrText", "delText" -> Unit
                        else -> {
                            val children = node.childNodes
                            for (i in 0 until children.length) walk(children.item(i))
                        }
                    }
                }
                else -> Unit
            }
        }
        walk(p)
        return sb.toString()
            .replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), "")
            .lines()
            .joinToString("\n") { it.trim().replace(Regex("[ \\t]{2,}"), " ") }
            .trim()
    }

    private fun firstChildElement(parent: Element, local: String): Element? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element && localName(child) == local) return child
        }
        return null
    }

    private fun attrVal(el: Element): String? {
        val nsVal = el.getAttributeNS(W_NS, "val")
        if (!nsVal.isNullOrBlank()) return nsVal
        val prefixed = el.getAttribute("w:val")
        if (!prefixed.isNullOrBlank()) return prefixed
        val plain = el.getAttribute("val")
        return plain.takeIf { it.isNotBlank() }
    }

    private fun localName(node: Node): String {
        val local = node.localName
        if (!local.isNullOrBlank()) return local
        val name = node.nodeName ?: ""
        val idx = name.indexOf(':')
        return if (idx >= 0) name.substring(idx + 1) else name
    }

    /** 由正文提取首段摘要（用于卡片摘要、速览抽屉与 AI 帮读输入；最多 140 字） */
    fun makeSummary(doc: DocxDocument): String {
        // 优先取正文段落（跳过标题样式，避免标题/章节名重复占满摘要）；没有段落时退回非标题块
        val paragraphs = doc.blocks.filter { it.type == DocxBlockType.PARAGRAPH && it.text.isNotBlank() }
        val source = paragraphs.ifEmpty {
            doc.blocks.filter { it.type != DocxBlockType.TITLE && it.text.isNotBlank() }
                .ifEmpty { doc.blocks.filter { it.text.isNotBlank() } }
        }
        val joined = source.take(4).joinToString(" ") { it.text }.replace(Regex("\\s+"), " ").trim()
        if (joined.isEmpty()) return "Word 文档 · 未检测到可提取的正文"
        return if (joined.length <= SUMMARY_MAX_CHARS) joined else joined.take(SUMMARY_MAX_CHARS).trimEnd() + "…"
    }
}

/**
 * 将 DocxDocument 渲染为自包含、干净的本地 HTML（仅内联 CSS，无外网依赖、无脚本）：
 * 所有段落/标题文本均经 HtmlSafety.escape 转义，防止文档内嵌 HTML/JS 执行（XSS）。
 */
object DocxHtmlRenderer {
    fun render(doc: DocxDocument, fallbackTitle: String = "", isDark: Boolean = false): String {
        val sb = StringBuilder()
        sb.append("<!DOCTYPE html>\n<html lang=\"zh-CN\" data-theme=\"${if (isDark) "dark" else "light"}\">\n<head>\n")
        sb.append("<meta charset=\"UTF-8\">\n")
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
        sb.append("<title>").append(HtmlSafety.escape(doc.title.ifBlank { fallbackTitle.ifBlank { "Word 文档" } })).append("</title>\n")
        sb.append("<style>\n")
        sb.append(":root{color-scheme:light dark;--bg:#f6f7fb;--fg:#1a202c;--sub:#5a6577;--card:#ffffff;--line:#e2e8f0;--accent:#0f766e;--accent-soft:#0f766e14;}\n")
        sb.append("html[data-theme=dark]{--bg:#0a0e1a;--fg:#e8edf5;--sub:#98a4b8;--card:#131a2b;--line:#26314a;--accent:#5eead4;--accent-soft:#5eead414;}\n")
        sb.append("*{box-sizing:border-box;}\n")
        sb.append("html,body{margin:0;padding:0;background:var(--bg);color:var(--fg);}\n")
        sb.append("body{font-family:-apple-system,BlinkMacSystemFont,'Segoe UI','PingFang SC','Noto Sans CJK SC','Microsoft YaHei',sans-serif;padding:18px 16px 40px;line-height:1.85;}\n")
        sb.append(".page{max-width:760px;margin:0 auto;background:var(--card);border:1px solid var(--line);border-radius:18px;padding:26px 24px 32px;box-shadow:0 8px 28px #0000000d;}\n")
        sb.append(".doc-title{font-size:15px;color:var(--sub);margin:0 0 14px;padding-bottom:10px;border-bottom:1px solid var(--line);font-weight:600;letter-spacing:.3px;}\n")
        sb.append("h1,h2,h3{margin:1.15em 0 .5em;line-height:1.45;font-weight:700;}\n")
        sb.append("h1{font-size:21px;color:var(--fg);border-left:4px solid var(--accent);padding-left:10px;}\n")
        sb.append("h2{font-size:18px;color:var(--accent);}\n")
        sb.append("h3{font-size:16px;color:var(--fg);}\n")
        sb.append("p{margin:.55em 0;font-size:16px;white-space:pre-wrap;word-break:break-word;}\n")
        sb.append(".empty{padding:28px 0;text-align:center;color:var(--sub);}\n")
        sb.append(".foot{margin-top:26px;padding-top:12px;border-top:1px solid var(--line);font-size:11px;color:var(--sub);text-align:center;}\n")
        sb.append("</style>\n</head>\n<body>\n<main class=\"page\">\n")
        val label = doc.title.ifBlank { fallbackTitle }.trim()
        if (label.isNotEmpty()) {
            sb.append("<div class=\"doc-title\">").append(HtmlSafety.escape(label)).append("</div>\n")
        }
        if (doc.blocks.isEmpty()) {
            sb.append("<p class=\"empty\">（未检测到可提取的正文内容）</p>\n")
        } else {
            for (block in doc.blocks) {
                val tag = when (block.type) {
                    DocxBlockType.TITLE -> "h1"
                    DocxBlockType.HEADING1 -> "h1"
                    DocxBlockType.HEADING2 -> "h2"
                    DocxBlockType.HEADING3 -> "h3"
                    DocxBlockType.PARAGRAPH -> "p"
                }
                val escaped = HtmlSafety.escape(block.text).replace("\n", "<br>")
                sb.append("<").append(tag).append(">").append(escaped).append("</").append(tag).append(">\n")
            }
        }
        sb.append("<div class=\"foot\">微信公众号科研 · Word 本地解析</div>\n")
        sb.append("</main>\n</body>\n</html>\n")
        return sb.toString()
    }
}

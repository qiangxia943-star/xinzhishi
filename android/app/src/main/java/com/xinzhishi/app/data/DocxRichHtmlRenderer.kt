package com.xinzhishi.app.data

import org.w3c.dom.Element
import java.io.File
import java.util.Base64
import java.util.zip.ZipFile

/** Read-only, script-free fallback. Only whitelisted markup and validated raster images leave this renderer. */
object DocxRichHtmlRenderer {
    private const val MAX_IMAGES_BYTES = 18 * 1024 * 1024
    private const val MAX_HTML_CHARS = 28 * 1024 * 1024

    fun render(file: File, isDark: Boolean): String {
        val body = DocxReader.checkedRoot(file).child("body") ?: throw DocxParseException("文档缺少正文")
        return ZipFile(file).use { zip -> Renderer(zip).render(body, isDark) }
    }

    private fun Element.children(name: String? = null) = sequence {
        var current = firstChild
        while (current != null) {
            if (current is Element && (name == null || current.localName == name)) yield(current)
            current = current.nextSibling
        }
    }

    private fun Element.child(name: String) = children(name).firstOrNull()
    private fun Element.attr(name: String) = getAttribute("w:$name").orEmpty().ifBlank { getAttribute(name).orEmpty() }
    private fun Element.value(name: String) = child(name)?.attr("val").orEmpty()
    private fun Element.enabled(name: String) = child(name)?.attr("val")?.let { it !in setOf("false", "0", "off", "none") } == true

    private class Renderer(val zip: ZipFile) {
        private val output = StringBuilder()
        private val numbering = DocxReader.optionalXml(zip, "word/numbering.xml")
        private val definitions = numbering?.children("abstractNum")?.associateBy { it.attr("abstractNumId") }.orEmpty()
        private val listIds = numbering?.children("num")?.associate { it.attr("numId") to it.value("abstractNumId") }.orEmpty()
        private val counters = mutableMapOf<String, IntArray>()
        private val relationships = DocxReader.optionalXml(zip, "word/_rels/document.xml.rels")
            ?.children("Relationship")?.associateBy { it.getAttribute("Id") }.orEmpty()
        private var remaining = MAX_IMAGES_BYTES

        fun render(body: Element, isDark: Boolean): String {
            val theme = if (isDark) "dark" else "light"
            output.append("""<!DOCTYPE html><html data-theme="$theme" lang="zh-CN"><head>
                <meta charset="UTF-8"><meta name="viewport" content="width=device-width, initial-scale=1">
                <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; img-src data:">
                <style>
                html{background:#edf0f4;color-scheme:light}html[data-theme=dark]{background:#101625}
                body{margin:10px auto;max-width:780px;padding:20px 14px;background:white;color:#111;font:16px/1.65 sans-serif;overflow-wrap:anywhere}
                p,h1,h2,h3{margin:.55em 0;white-space:pre-wrap}h1{font-size:1.35em}h2{font-size:1.2em}h3{font-size:1.1em}
                table{width:100%;border-collapse:collapse;table-layout:fixed}td{border:1px solid #6b7280;padding:4px}td p{margin:0}
                img{max-width:100%;height:auto}.page-break{display:block;border-top:2px dashed #aaa;margin:18px 0;break-after:page}
                @media print{body{margin:0;padding:0}.page-break{border:none}}
                </style></head><body>""")
            blocks(body, 0)
            output.append("</body></html>")
            return output.toString()
        }

        private fun blocks(parent: Element, depth: Int) {
            if (depth > 20) throw DocxParseException("表格嵌套过深")
            for (node in parent.children()) {
                when (node.localName) {
                    "p" -> paragraph(node)
                    "tbl" -> table(node, depth)
                    "sdt", "sdtContent", "customXml" -> blocks(node, depth + 1)
                }
                if (output.length > MAX_HTML_CHARS) throw DocxParseException("文档版式过大")
            }
        }

        private fun paragraph(node: Element) {
            val props = node.child("pPr")
            val tag = when (DocxReader.blockType(props?.value("pStyle"))) {
                DocxBlockType.TITLE, DocxBlockType.HEADING1 -> "h1"
                DocxBlockType.HEADING2 -> "h2"
                DocxBlockType.HEADING3 -> "h3"
                else -> "p"
            }
            val align = when (props?.value("jc")) {
                "center" -> "center"
                "right", "end" -> "right"
                "both" -> "justify"
                else -> "left"
            }
            val num = props?.child("numPr")
            val level = num?.value("ilvl")?.toIntOrNull()?.coerceIn(0, 8) ?: 0
            val indent = if (num == null) 0 else (level + 1) * 14
            if (props?.enabled("pageBreakBefore") == true) pageBreak()
            output.append("""<$tag style="text-align:$align;margin-left:${indent}px">""")
            if (num != null) marker(num.value("numId"), level)
            inline(node)
            output.append("</$tag>")
        }

        private fun marker(id: String, level: Int) {
            if (id == "0") return
            val definition = definitions[listIds[id]]
            val levels = definition?.children("lvl")?.associateBy { it.attr("ilvl").toIntOrNull() }.orEmpty()
            val current = levels[level]
            val counts = counters.getOrPut(id) { IntArray(9) }
            counts.fill(0, level + 1)
            counts[level] = if (counts[level] == 0) current?.value("start")?.toIntOrNull() ?: 1 else counts[level] + 1
            val fmt = current?.value("numFmt")
            if (fmt == "none") return
            val label = if (fmt == "bullet") "•" else {
                val pattern = current?.value("lvlText").orEmpty().take(80).ifBlank { "%${level + 1}." }
                Regex("%([1-9])").replace(pattern) { match ->
                    val index = match.groupValues[1].toInt() - 1
                    val number = counts[index].coerceAtLeast(1)
                    when (levels[index]?.value("numFmt")) {
                        "lowerLetter" -> ('a' + (number - 1) % 26).toString()
                        "upperLetter" -> ('A' + (number - 1) % 26).toString()
                        else -> number.toString()
                    }
                }
            }
            output.append(HtmlSafety.escape(label)).append(" ")
        }

        private fun inline(parent: Element) {
            for (node in parent.children()) when (node.localName) {
                "r" -> {
                    val props = node.child("rPr")
                    val tags = buildList {
                        for (tag in listOf("b", "i", "u")) if (props?.enabled(tag) == true) add(tag)
                        when (props?.value("vertAlign")) {
                            "subscript" -> add("sub")
                            "superscript" -> add("sup")
                        }
                    }
                    tags.forEach { output.append("<$it>") }
                    inline(node)
                    tags.asReversed().forEach { output.append("</$it>") }
                }
                "t" -> output.append(HtmlSafety.escape(node.textContent))
                "tab" -> output.append("&#9;")
                "br", "cr" -> if (node.attr("type") == "page") pageBreak() else output.append("<br>")
                "hyperlink" -> {
                    val target = relationships[node.getAttribute("r:id")]?.getAttribute("Target")
                    val href = SafeNetworkPolicy.validateUrl(target)?.let(HtmlSafety::safeHref)
                    if (href != null) output.append("""<a href="$href">""")
                    inline(node)
                    if (href != null) output.append("</a>")
                }
                "ins", "smartTag", "sdt", "sdtContent", "fldSimple" -> inline(node)
                "drawing", "pict" -> {
                    val image = (node.getElementsByTagNameNS("*", "blip").item(0)
                        ?: node.getElementsByTagNameNS("*", "imagedata").item(0)) as? Element ?: continue
                    embed(image.getAttribute("r:embed").orEmpty().ifBlank { image.getAttribute("r:id").orEmpty() })
                }
            }
        }

        private fun pageBreak() {
            output.append("""<span class="page-break"></span>""")
        }

        private fun embed(id: String) {
            val rel = relationships[id] ?: return
            if (rel.getAttribute("TargetMode") == "External" || !rel.getAttribute("Type").orEmpty().endsWith("/image")) return
            val target = rel.getAttribute("Target").orEmpty()
            val path = if (target.startsWith('/')) target.drop(1) else "word/$target"
            val image = if ((zip.getEntry(path)?.size ?: Long.MAX_VALUE) <= remaining) DocxReader.image(zip, path) else null
            if (image == null) {
                output.append("（图片已省略）")
                return
            }
            val (mime, data) = image
            remaining -= data.size
            output.append("<img alt=\"内嵌图片\" src=\"data:$mime;base64,")
            output.append(Base64.getEncoder().encodeToString(data)).append("\">")
        }

        private data class Cell(val element: Element, val span: Int, var rows: Int = 1)

        private fun table(table: Element, depth: Int) {
            var active = mapOf<Int, Cell>()
            val rows = table.children("tr").map { row ->
                val next = mutableMapOf<Int, Cell>()
                var column = 0
                val cells = mutableListOf<Cell>()
                for (node in row.children("tc")) {
                    val props = node.child("tcPr")
                    val span = props?.value("gridSpan")?.toIntOrNull()?.coerceIn(1, 256) ?: 1
                    val merge = props?.child("vMerge")
                    val previous = active[column]
                    if (merge != null && merge.attr("val") != "restart" && previous?.span == span) {
                        previous.rows++
                        next[column] = previous
                    } else {
                        val cell = Cell(node, span)
                        cells.add(cell)
                        if (merge != null) next[column] = cell
                    }
                    column += span
                }
                active = next
                cells
            }.toList()
            output.append("<table>")
            for (row in rows) {
                output.append("<tr>")
                for (cell in row) {
                    output.append("<td")
                    if (cell.span > 1) output.append(" colspan=\"${cell.span}\"")
                    if (cell.rows > 1) output.append(" rowspan=\"${cell.rows}\"")
                    output.append('>')
                    blocks(cell.element, depth + 1)
                    output.append("</td>")
                }
                output.append("</tr>")
            }
            output.append("</table>")
        }
    }
}

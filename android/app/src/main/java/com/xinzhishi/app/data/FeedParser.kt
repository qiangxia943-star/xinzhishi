package com.xinzhishi.app.data

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.ErrorHandler
import org.xml.sax.SAXParseException
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale
import java.util.TimeZone
import javax.xml.parsers.DocumentBuilderFactory

/** 解析后的推荐条目（尚未入库） */
data class FeedItem(
    val externalId: String,
    val title: String,
    val description: String,
    val url: String,
    val publishedAt: Long?,
)

class FeedParseException(message: String) : Exception(message)

/**
 * 公开合法科研推荐源的纯 Kotlin 安全解析器（无 Android / org.json 依赖，可 JVM 单测）：
 * - arXiv Atom XML、OpenAlex JSON（display_name + 还原 abstract_inverted_index 前 200 字）、
 *   Crossref JSON（标题 / 摘要 / DOI URL / 发表时间）、自定义 RSS 2.0 / Atom 1.0 XML；
 * - XML 安全解析复用 DocxReader 级别防护：拒绝任何 <!DOCTYPE / <!ENTITY 声明（防 XXE / Billion Laughs），
 *   并配置禁用 DTD、外部实体、XInclude 与实体展开的安全解析工厂；
 * - 外部链接只接受 http/https 公网地址（SafeNetworkPolicy.validateUrl），
 *   拒绝 javascript: / file: / content: / data: 等协议与内网地址；非法链接条目直接丢弃；
 * - 所有解析均为有界、容错：格式损坏/畸形 JSON/XML 抛 FeedParseException，由上层如实提示失败。
 */
object FeedParser {
    const val MAX_ITEMS_PER_FEED = 30
    const val MAX_TITLE_CHARS = 300
    const val MAX_DESCRIPTION_CHARS = 2000
    const val OPENALEX_ABSTRACT_CHARS = 1500
    const val OPENALEX_RECONSTRUCT_CHARS = 1800
    const val DAY_MS = 86_400_000L
    const val MAX_JSON_DEPTH = 32

    val DEFAULT_QUERY_KEYWORDS = listOf("battery", "electrochemistry", "materials")

    /** 用户收藏标签 → 公开 API 英文检索词（中文标签无法直接被英文源检索） */
    val KEYWORD_TRANSLATIONS: Map<String, List<String>> = mapOf(
        "锂硫电池" to listOf("lithium sulfur battery", "lithium-sulfur battery"),
        "电化学" to listOf("electrochemistry", "electrochemical"),
        "电池" to listOf("battery"),
        "材料" to listOf("materials"),
        "储能" to listOf("energy storage"),
        "锂离子电池" to listOf("lithium ion battery"),
        "锂金属" to listOf("lithium metal"),
        "固态电解质" to listOf("solid electrolyte"),
        "电解液" to listOf("electrolyte"),
        "正极" to listOf("cathode"),
        "负极" to listOf("anode"),
        "催化" to listOf("catalysis"),
        "表征" to listOf("characterization"),
        "电极" to listOf("electrode"),
        "石墨烯" to listOf("graphene"),
        "二维材料" to listOf("2D materials"),
        "纳米" to listOf("nanomaterials"),
        "钙钛矿" to listOf("perovskite"),
        "钠离子电池" to listOf("sodium ion battery"),
        "锌离子电池" to listOf("zinc ion battery"),
        "超级电容器" to listOf("supercapacitor"),
        "密度泛函" to listOf("density functional theory"),
        "dft" to listOf("density functional theory"),
        "xrd" to listOf("X-ray diffraction"),
        "xps" to listOf("X-ray photoelectron spectroscopy"),
        "md" to listOf("molecular dynamics"),
        "gromacs" to listOf("molecular dynamics"),
        "vasp" to listOf("density functional theory"),
        "mof" to listOf("metal-organic framework"),
        "mxene" to listOf("MXene"),
        "聚合物" to listOf("polymer"),
        "界面" to listOf("interface"),
        "锰氧化物" to listOf("manganese oxide"),
        "mno2" to listOf("manganese dioxide"),
        "多硫化物" to listOf("polysulfide"),
        "水系电池" to listOf("aqueous battery"),
    )

    private val TAG_REGEX = Regex("<\\s*/?\\s*[a-zA-Z][^>]{0,400}>")
    private val NUMERIC_ENTITY = Regex("&#(x?[0-9a-fA-F]{1,6});")

    /** 按推荐源类型解析响应；未知类型/畸形/恶意内容抛 FeedParseException */
    fun parse(
        sourceType: String,
        input: ByteArray,
        maxItems: Int = MAX_ITEMS_PER_FEED,
        nowMs: Long = System.currentTimeMillis(),
    ): List<FeedItem> {
        return when (sourceType.trim().lowercase()) {
            "arxiv" -> parseArxivAtom(input, maxItems, nowMs)
            "openalex" -> parseOpenAlex(input, maxItems, nowMs)
            "crossref" -> parseCrossref(input, maxItems, nowMs)
            "rss", "atom" -> parseRssOrAtom(input, maxItems, nowMs)
            else -> throw FeedParseException("不支持的推荐源类型：$sourceType")
        }
    }

    // ---------------------------------------------------------------------
    // arXiv Atom XML
    // ---------------------------------------------------------------------
    fun parseArxivAtom(
        input: ByteArray,
        maxItems: Int = MAX_ITEMS_PER_FEED,
        nowMs: Long = System.currentTimeMillis(),
    ): List<FeedItem> {
        val root = parseXmlSafely(input)
        if (!localName(root).equals("feed", ignoreCase = true)) {
            throw FeedParseException("不是有效的 arXiv Atom 响应")
        }
        val out = ArrayList<FeedItem>()
        for (entry in childElements(root, "entry")) {
            val rawId = childText(entry, "id").trim()
            val title = cleanTitle(childText(entry, "title"))
            if (title.isEmpty()) continue
            val summary = cleanText(childText(entry, "summary").ifBlank { childText(entry, "content") })
            var href = ""
            var fallbackHref = ""
            for (link in childElements(entry, "link")) {
                val rel = link.getAttribute("rel").trim().lowercase()
                val h = link.getAttribute("href").trim()
                if (h.isEmpty()) continue
                if (rel.isEmpty() || rel == "alternate") {
                    href = h
                    break
                }
                if (fallbackHref.isEmpty() && rel != "related" && rel != "enclosure") fallbackHref = h
            }
            val candidateUrl = preferHttpsForArxiv(href.ifBlank { fallbackHref }.ifBlank { rawId })
            val url = sanitizeUrl(candidateUrl) ?: continue
            val externalId = rawId.ifBlank { url }
            val published = parseIsoInstant(
                childText(entry, "published").ifBlank { childText(entry, "updated") },
            )
            val normalized = normalizeFeedDate(published, nowMs) ?: continue
            out.add(
                FeedItem(
                    externalId = externalId,
                    title = truncate(title, MAX_TITLE_CHARS),
                    description = truncate(summary, MAX_DESCRIPTION_CHARS),
                    url = url,
                    publishedAt = normalized,
                ),
            )
            if (out.size >= maxItems) break
        }
        return out
    }

    private fun preferHttpsForArxiv(url: String): String {
        val trimmed = url.trim()
        return when {
            trimmed.startsWith("http://arxiv.org/", ignoreCase = true) ->
                "https://" + trimmed.substring("http://".length)
            trimmed.startsWith("http://export.arxiv.org/", ignoreCase = true) ->
                "https://" + trimmed.substring("http://".length)
            else -> trimmed
        }
    }

    // ---------------------------------------------------------------------
    // OpenAlex JSON
    // ---------------------------------------------------------------------
    fun parseOpenAlex(
        input: ByteArray,
        maxItems: Int = MAX_ITEMS_PER_FEED,
        nowMs: Long = System.currentTimeMillis(),
    ): List<FeedItem> {
        val root = parseJson(input)
        val json = root as? Map<*, *>
            ?: throw FeedParseException("OpenAlex 返回内容不是 JSON 对象")
        val resultsAny = json["results"]
        if (resultsAny == null) {
            val detail = listOfNotNull(
                (json["error"] as? String)?.trim()?.takeIf { it.isNotEmpty() },
                (json["message"] as? String)?.trim()?.takeIf { it.isNotEmpty() },
            ).joinToString("：")
            throw FeedParseException(
                if (detail.isNotBlank()) "OpenAlex 返回错误：${truncate(cleanText(detail), 160)}"
                else "OpenAlex 返回缺少 results",
            )
        }
        val results = resultsAny as? List<*>
            ?: throw FeedParseException("OpenAlex 返回 results 格式异常")
        val out = ArrayList<FeedItem>()
        val futureLimit = nowMs + DAY_MS
        for (raw in results) {
            val item = raw as? Map<*, *> ?: continue
            val title = cleanTitle((item["display_name"] as? String) ?: (item["title"] as? String).orEmpty())
            if (title.isEmpty()) continue
            val openAlexId = (item["id"] as? String).orEmpty().trim()
            val doi = (item["doi"] as? String).orEmpty().trim()
            val primary = item["primary_location"] as? Map<*, *>
            val landing = (primary?.get("landing_page_url") as? String).orEmpty().trim()
            val candidateUrl = landing.ifBlank { doi }.ifBlank { openAlexId }
            val url = sanitizeUrl(candidateUrl) ?: continue
            val externalId = openAlexId.ifBlank { doi.ifBlank { url } }
            val abstractText = reconstructInvertedAbstract(item["abstract_inverted_index"])
            val description = if (abstractText.isEmpty()) {
                ""
            } else {
                truncate(abstractText, OPENALEX_ABSTRACT_CHARS)
            }
            val published = parseOpenAlexDate(item)
            // 丢弃晚于 now+1 天的未来脏日期条目（如 OpenAlex 2027 记录）
            if (published != null && published > futureLimit) continue
            out.add(
                FeedItem(
                    externalId = externalId,
                    title = truncate(title, MAX_TITLE_CHARS),
                    description = description,
                    url = url,
                    publishedAt = published,
                ),
            )
        }
        return out.sortedWith(compareByDescending<FeedItem> { it.publishedAt ?: Long.MIN_VALUE }).take(maxItems)
    }

    /** 还原 OpenAlex abstract_inverted_index（word -> [positions]）并按位置拼接 */
    fun reconstructInvertedAbstract(raw: Any?): String {
        val map = raw as? Map<*, *> ?: return ""
        val pairs = ArrayList<Pair<Int, String>>()
        for ((key, value) in map) {
            val word = key as? String ?: continue
            val positions = value as? List<*> ?: continue
            for (position in positions) {
                val index = (position as? Number)?.toInt() ?: continue
                if (index >= 0 && pairs.size < 20_000) pairs.add(index to word)
            }
        }
        if (pairs.isEmpty()) return ""
        pairs.sortBy { it.first }
        val sb = StringBuilder()
        for ((_, word) in pairs) {
            if (sb.length >= OPENALEX_RECONSTRUCT_CHARS) break
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(word)
        }
        return sb.toString().trim()
    }

    private fun parseOpenAlexDate(item: Map<*, *>): Long? {
        val date = (item["publication_date"] as? String).orEmpty().trim()
        if (date.isNotEmpty()) {
            try {
                return LocalDate.parse(date.take(10)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            } catch (_: Exception) {
            }
        }
        val year = (item["publication_year"] as? Number)?.toInt() ?: return null
        if (year !in 1..9999) return null
        return try {
            LocalDate.of(year, 1, 1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        } catch (_: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------------
    // Crossref JSON
    // ---------------------------------------------------------------------
    fun parseCrossref(
        input: ByteArray,
        maxItems: Int = MAX_ITEMS_PER_FEED,
        nowMs: Long = System.currentTimeMillis(),
    ): List<FeedItem> {
        val root = parseJson(input) as? Map<*, *>
            ?: throw FeedParseException("Crossref 返回内容不是 JSON 对象")
        val message = root["message"] as? Map<*, *>
            ?: throw FeedParseException("Crossref 返回缺少 message")
        val items = message["items"] as? List<*>
            ?: throw FeedParseException("Crossref 返回缺少 items")
        val out = ArrayList<FeedItem>()
        val futureLimit = nowMs + DAY_MS
        for (raw in items) {
            val item = raw as? Map<*, *> ?: continue
            val title = cleanTitle(firstTitle(item["title"]))
            if (title.isEmpty()) continue
            val doi = (item["DOI"] as? String).orEmpty().trim()
            val rawUrl = (item["URL"] as? String).orEmpty().trim()
                .ifBlank { if (doi.isNotEmpty()) "https://doi.org/$doi" else "" }
            val url = sanitizeUrl(rawUrl) ?: continue
            val abstractRaw = (item["abstract"] as? String).orEmpty()
            val cleanedAbstract = cleanText(abstractRaw)
            val abstract = cleanedAbstract
                .replace(Regex("^(?:Abstract|摘要)\\s*[:：]\\s*", RegexOption.IGNORE_CASE), "")
                .ifBlank { cleanedAbstract }
            val externalId = doi.ifBlank { url }
            val published = parseCrossrefDate(item)
            if (published != null && published > futureLimit) continue
            out.add(
                FeedItem(
                    externalId = externalId,
                    title = truncate(title, MAX_TITLE_CHARS),
                    description = truncate(abstract, MAX_DESCRIPTION_CHARS),
                    url = url,
                    publishedAt = published,
                ),
            )
        }
        return out.sortedWith(compareByDescending<FeedItem> { it.publishedAt ?: Long.MIN_VALUE }).take(maxItems)
    }

    private fun firstTitle(raw: Any?): String = when (raw) {
        is String -> raw
        is List<*> -> raw.firstOrNull { it is String } as? String ?: ""
        else -> ""
    }

    private fun parseCrossrefDate(item: Map<*, *>): Long? {
        for (key in listOf("published", "issued", "published-online", "published-print", "created")) {
            val obj = item[key] as? Map<*, *> ?: continue
            val dateTime = (obj["date-time"] as? String).orEmpty().trim()
            if (dateTime.isNotEmpty()) {
                parseIsoInstant(dateTime)?.let { return it }
            }
            val parts = obj["date-parts"] as? List<*> ?: continue
            val first = parts.firstOrNull() as? List<*> ?: continue
            val year = (first.getOrNull(0) as? Number)?.toInt() ?: continue
            if (year !in 1..9999) continue
            val month = (first.getOrNull(1) as? Number)?.toInt()?.coerceIn(1, 12) ?: 1
            val day = (first.getOrNull(2) as? Number)?.toInt()?.coerceIn(1, 31) ?: 1
            try {
                return LocalDate.of(year, month, day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            } catch (_: Exception) {
                try {
                    return LocalDate.of(year, month, 1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                } catch (_: Exception) {
                }
            }
        }
        return null
    }

    // ---------------------------------------------------------------------
    // 自定义 RSS 2.0 / Atom 1.0
    // ---------------------------------------------------------------------
    fun parseRssOrAtom(
        input: ByteArray,
        maxItems: Int = MAX_ITEMS_PER_FEED,
        nowMs: Long = System.currentTimeMillis(),
    ): List<FeedItem> {
        val root = parseXmlSafely(input)
        return when (localName(root).lowercase()) {
            "rss" -> {
                val channel = firstChildElement(root, "channel")
                    ?: throw FeedParseException("RSS 缺少 channel 节点")
                parseRssItems(channel, maxItems, nowMs)
            }
            "feed" -> parseAtomEntries(root, maxItems, nowMs)
            else -> throw FeedParseException("不是有效的 RSS 2.0 / Atom 1.0 源")
        }
    }

    private fun parseRssItems(channel: Element, maxItems: Int, nowMs: Long): List<FeedItem> {
        val out = ArrayList<FeedItem>()
        for (item in childElements(channel, "item")) {
            if (out.size >= maxItems) break
            val title = cleanTitle(childText(item, "title"))
            if (title.isEmpty()) continue
            val guid = childText(item, "guid").trim()
            val rawLink = childText(item, "link").trim()
            val candidateUrl = rawLink.ifBlank {
                if (guid.startsWith("http://", true) || guid.startsWith("https://", true)) guid else ""
            }
            val url = sanitizeUrl(candidateUrl) ?: continue
            val descRaw = childText(item, "description").ifBlank { childText(item, "encoded") }
            val description = truncate(cleanRssDescription(descRaw, title), MAX_DESCRIPTION_CHARS)
            val externalId = guid.ifBlank { rawLink }.ifBlank { url }
            val published = parseRfc822(childText(item, "pubDate")).let { parsed ->
                parsed ?: parseIsoInstant(childText(item, "published"))
            }
            val normalized = normalizeFeedDate(published, nowMs) ?: continue
            out.add(
                FeedItem(
                    externalId = "rss:$externalId",
                    title = truncate(title, MAX_TITLE_CHARS),
                    description = description,
                    url = url,
                    publishedAt = normalized,
                ),
            )
        }
        return out
    }

    private fun parseAtomEntries(root: Element, maxItems: Int, nowMs: Long): List<FeedItem> {
        val out = ArrayList<FeedItem>()
        for (entry in childElements(root, "entry")) {
            if (out.size >= maxItems) break
            val rawId = childText(entry, "id").trim()
            val title = cleanTitle(childText(entry, "title"))
            if (title.isEmpty()) continue
            var href = ""
            var fallbackHref = ""
            for (link in childElements(entry, "link")) {
                val rel = link.getAttribute("rel").trim().lowercase()
                val h = link.getAttribute("href").trim()
                if (h.isEmpty()) continue
                if (rel.isEmpty() || rel == "alternate") {
                    href = h
                    break
                }
                if (fallbackHref.isEmpty() && rel != "related" && rel != "enclosure" && rel != "self") {
                    fallbackHref = h
                }
            }
            val url = sanitizeUrl(href.ifBlank { fallbackHref }.ifBlank { rawId }) ?: continue
            val summaryRaw = childText(entry, "summary").ifBlank { childText(entry, "content") }
            val summary = truncate(cleanRssDescription(summaryRaw, title), MAX_DESCRIPTION_CHARS)
            val externalId = rawId.ifBlank { "atom:$url" }
            val published = parseIsoInstant(
                childText(entry, "published").ifBlank { childText(entry, "updated") },
            )
            val normalized = normalizeFeedDate(published, nowMs) ?: continue
            out.add(
                FeedItem(
                    externalId = externalId,
                    title = truncate(title, MAX_TITLE_CHARS),
                    description = summary,
                    url = url,
                    publishedAt = normalized,
                ),
            )
        }
        return out
    }

    /**
     * RSS / Atom 日期钳制：
     * - > now+1 天：丢弃；
     * - now < t <= now+1 天（源端时区错标，如 InfoQ/科学网）：钳制为 now；
     * - 缺失日期：填 now。
     */
    private fun normalizeFeedDate(published: Long?, nowMs: Long): Long? {
        if (published == null) return nowMs
        if (published > nowMs + DAY_MS) return null
        if (published > nowMs) return nowMs
        return published
    }

    private val RSS_LEADING_META = Regex(
        "^(?:" +
            "(?:量子位|机器之心|少数派|IT之家|爱范儿|科学网|Solidot|InfoQ|澎湃|36氪)\\s*[|｜·•\\-]\\s*(?:公众号\\s*)?[A-Za-z0-9\\u4e00-\\u9fff _.-]{1,24}\\s*" +
            "|发自\\s*[^\\s，。;；]{1,24}\\s*" +
            "|(?:作者|编辑|责编|审校|校对|排版|出品|题图|来源)\\s*[:：]\\s*[^\\s。]{1,32}\\s*" +
            "|编者按\\s*[:：]\\s*" +
            ")+",
    )
    private val RSS_TAIL_NOISE = Regex(
        "(?:\\s*(?:" +
            "阅读全文|查看原文|阅读原文|查看全文|点击阅读全文|点击查看原文|点击查看|阅读更多" +
            "|The post .{1,200}? appeared first on .{1,120}?\\.?" +
            "|(?:来源|原文链接|文章链接)\\s*[:：]\\s*\\S+" +
            "))\\s*$",
        RegexOption.IGNORE_CASE,
    )
    private val RSS_TAIL_POST = Regex(
        "\\s*The post .{1,200}? appeared first on .{1,120}?\\.?\\s*$",
        RegexOption.IGNORE_CASE,
    )

    /**
     * RSS / Atom 摘要噪音清洗：去掉头部媒体署名与尾部套话、重复标题前缀；
     * 若清洗后为空/几乎为空则回退清洗前文本，绝不误删正文。
     */
    fun cleanRssDescription(raw: String, title: String): String {
        val base = cleanText(raw)
        if (base.isEmpty()) return ""
        var text = base
        val normalizedTitle = cleanText(title)
        if (normalizedTitle.length >= 4 && text.startsWith(normalizedTitle)) {
            val rest = text.substring(normalizedTitle.length)
                .dropWhile { it.isWhitespace() || it in ":：-—–|·,，。;；" }
            if (rest.length >= 12) text = rest
        }
        val strippedHead = text.replaceFirst(RSS_LEADING_META, "").trim()
        if (strippedHead.length >= 8) text = strippedHead
        var tail = text
        while (true) {
            val next = tail.replaceFirst(RSS_TAIL_NOISE, "").trim()
            if (next == tail) break
            if (next.length < 6) break
            tail = next
        }
        text = tail
        val postCleaned = text.replaceFirst(RSS_TAIL_POST, "").trim()
        if (postCleaned.length >= 6) text = postCleaned
        return text.ifBlank { base }
    }

    // ---------------------------------------------------------------------
    // 安全 XML 解析（与 DocxReader 同级别 XXE 防护）
    // ---------------------------------------------------------------------
    private fun parseXmlSafely(bytes: ByteArray): Element {
        if (bytes.isEmpty()) throw FeedParseException("响应内容为空")
        if (containsForbiddenXmlDeclaration(bytes)) {
            throw FeedParseException("XML 包含不安全的 DOCTYPE/ENTITY 声明，已拒绝解析")
        }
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
            return doc.documentElement ?: throw FeedParseException("XML 缺少根节点")
        } catch (e: FeedParseException) {
            throw e
        } catch (_: Exception) {
            throw FeedParseException("XML 解析失败或格式不受支持")
        }
    }

    /** 以 ASCII 字节视角检测 DOCTYPE/ENTITY（不依赖解析器特性，Android/JVM 行为一致） */
    private fun containsForbiddenXmlDeclaration(bytes: ByteArray): Boolean {
        val variants = listOf(
            String(bytes, Charsets.ISO_8859_1),
            String(bytes, Charsets.UTF_16LE),
            String(bytes, Charsets.UTF_16BE),
        )
        for (text in variants) {
            val lower = text.lowercase()
            if (lower.contains("<!doctype") || lower.contains("<!entity")) return true
        }
        return false
    }

    private fun localName(node: Node): String {
        val local = node.localName
        if (!local.isNullOrBlank()) return local
        val name = node.nodeName ?: ""
        val idx = name.indexOf(':')
        return if (idx >= 0) name.substring(idx + 1) else name
    }

    private fun childElements(parent: Element, local: String): List<Element> {
        val out = ArrayList<Element>()
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n is Element && localName(n).equals(local, ignoreCase = true)) out.add(n)
        }
        return out
    }

    private fun firstChildElement(parent: Element, local: String): Element? =
        childElements(parent, local).firstOrNull()

    private fun childText(parent: Element, local: String): String {
        for (child in childElements(parent, local)) return child.textContent ?: ""
        return ""
    }

    // ---------------------------------------------------------------------
    // 安全 URL 与文本清洗
    // ---------------------------------------------------------------------
    /** 只允许 http/https 公网地址；拒绝 javascript: / file: / content: / data: 与内网/本地地址 */
    fun sanitizeUrl(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val lower = text.lowercase()
        for (bad in listOf("javascript:", "file:", "content:", "data:", "vbscript:")) {
            if (lower.startsWith(bad)) return null
        }
        return SafeNetworkPolicy.validateUrl(text)
    }

    private fun cleanTitle(raw: String): String = cleanText(raw)

    private fun cleanText(raw: String): String {
        if (raw.isBlank()) return ""
        val withoutTags = raw.replace(TAG_REGEX, " ")
        val decoded = decodeEntities(withoutTags)
        return decoded.replace(Regex("\\s+"), " ").trim()
    }

    private fun decodeEntities(text: String): String {
        if (!text.contains('&')) return text
        var out = text
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
        out = NUMERIC_ENTITY.replace(out) { match ->
            val raw = match.groupValues[1]
            val code = try {
                if (raw.startsWith("x", ignoreCase = true)) raw.substring(1).toInt(16) else raw.toInt()
            } catch (_: Exception) {
                return@replace match.value
            }
            if (code in 1..0x10FFFF) {
                try {
                    String(Character.toChars(code))
                } catch (_: Exception) {
                    match.value
                }
            } else {
                match.value
            }
        }
        return out
    }

    private fun truncate(text: String, max: Int): String {
        val clean = text.trim()
        if (clean.length <= max) return clean
        return clean.take(max).trimEnd() + "…"
    }

    private fun parseIsoInstant(raw: String): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        try {
            return Instant.parse(text).toEpochMilli()
        } catch (_: Exception) {
        }
        try {
            return OffsetDateTime.parse(text).toInstant().toEpochMilli()
        } catch (_: Exception) {
        }
        try {
            return LocalDate.parse(text.take(10)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        } catch (_: Exception) {
        }
        return null
    }

    private fun parseRfc822(raw: String): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, d MMM yyyy HH:mm:ss zzz",
            "dd MMM yyyy HH:mm:ss Z",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
        )
        for (pattern in patterns) {
            try {
                val fmt = SimpleDateFormat(pattern, Locale.US)
                fmt.timeZone = TimeZone.getTimeZone("UTC")
                fmt.isLenient = true
                val date = fmt.parse(text) ?: continue
                return date.time
            } catch (_: Exception) {
            }
        }
        return parseIsoInstant(text)
    }

    // ---------------------------------------------------------------------
    // 查询词 / 匹配标签 / 请求 URL 构建
    // ---------------------------------------------------------------------
    fun normalizeKeywordList(raw: String): List<String> {
        return raw.split(Regex("[\\s,，;；、]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .take(12)
    }

    fun normalizeQueryTerms(rawList: List<String>): List<String> {
        val out = ArrayList<String>()
        for (raw in rawList) {
            val term = raw.trim().replace(Regex("\\s+"), " ")
            if (term.isEmpty()) continue
            if (out.none { it.equals(term, ignoreCase = true) }) out.add(term)
        }
        return out
    }

    /** 把用户关注标签转换为公开英文源可用的检索词；无可用英文词时回退温和默认科研词 */
    fun apiQueryTerms(tags: List<String>): List<String> {
        val out = ArrayList<String>()
        for (raw in tags) {
            val tag = raw.trim()
            if (tag.isEmpty()) continue
            val mapped = KEYWORD_TRANSLATIONS[tag.lowercase()] ?: ZhGlossary.lookup(tag)?.english?.take(1)
            if (mapped != null) {
                out.addAll(mapped)
            } else if (tag.all { it.code < 128 }) {
                out.add(tag)
            }
        }
        val cleaned = normalizeQueryTerms(out)
        return if (cleaned.isEmpty()) DEFAULT_QUERY_KEYWORDS else cleaned
    }

    /** 在文本中匹配关注标签（含中文标签的英文译名；容忍连字符与常见英文复数），返回命中的原始标签 */
    fun matchTags(text: String, interestTags: List<String>): List<String> {
        if (text.isBlank()) return emptyList()
        val hay = normalizeForMatch(text)
        val out = ArrayList<String>()
        for (rawTag in interestTags) {
            val tag = rawTag.trim()
            if (tag.isEmpty()) continue
            val candidates = ArrayList<String>()
            candidates.add(tag)
            KEYWORD_TRANSLATIONS[tag.lowercase()]?.let { candidates.addAll(it) }
            ZhGlossary.lookup(tag)?.let {
                candidates.add(it.zh)
                candidates.addAll(it.english)
            }
            val matched = candidates.any { candidate -> matchesCandidate(hay, normalizeForMatch(candidate)) }
            if (matched && out.none { it.equals(tag, ignoreCase = true) }) out.add(tag)
        }
        return out
    }

    private fun normalizeForMatch(text: String): String =
        text.lowercase()
            .replace(Regex("[-‐‑‒–—]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun matchesCandidate(hay: String, candidate: String): Boolean {
        if (candidate.isEmpty()) return false
        if (candidate.any { it in '一'..'龥' }) return hay.contains(candidate)
        val singular = Regex.escape(candidate)
        val plural = if (candidate.endsWith('y')) Regex.escape(candidate.dropLast(1) + "ies") else singular + "s"
        return Regex("(?<![a-z0-9])(?:$singular|$plural)(?![a-z0-9])").containsMatchIn(hay)
    }

    fun buildRequestUrl(
        source: FeedSource,
        keywords: List<String>,
        maxItems: Int = MAX_ITEMS_PER_FEED,
        today: LocalDate = LocalDate.now(ZoneOffset.UTC),
    ): String {
        return when (source.type.trim().lowercase()) {
            "arxiv" -> buildArxivUrl(source.url, keywords, maxItems)
            "openalex" -> buildOpenAlexUrl(source.url, keywords, maxItems, today)
            "crossref" -> buildCrossrefUrl(source.url, keywords, maxItems, today)
            else -> source.url.trim()
        }
    }

    fun buildArxivUrl(base: String, keywords: List<String>, maxResults: Int = MAX_ITEMS_PER_FEED): String {
        val terms = normalizeQueryTerms(keywords).ifEmpty { DEFAULT_QUERY_KEYWORDS }.take(3)
        val query = terms.joinToString("+OR+") { term ->
            val expr = if (term.contains(' ')) "all:\"$term\"" else "all:$term"
            encodeComponent(expr)
        }
        val sep = if (base.contains('?')) "&" else "?"
        return "${base.trim()}$sep" +
            "search_query=$query&start=0&max_results=${maxResults.coerceIn(1, 50)}" +
            "&sortBy=submittedDate&sortOrder=descending"
    }

    fun buildOpenAlexUrl(
        base: String,
        keywords: List<String>,
        perPage: Int = MAX_ITEMS_PER_FEED,
        today: LocalDate = LocalDate.now(ZoneOffset.UTC),
    ): String {
        val terms = normalizeQueryTerms(keywords).ifEmpty { DEFAULT_QUERY_KEYWORDS }.take(3)
        val from = today.minusDays(30)
        val to = today.plusDays(1)
        val search = terms.joinToString("%7C") { encodeComponent(it) }
        val filter = "title_and_abstract.search:$search" +
            ",from_publication_date:$from,to_publication_date:$to"
        val select = "id,doi,title,publication_date,created_date,abstract_inverted_index,primary_location"
        val sep = if (base.contains('?')) "&" else "?"
        return "${base.trim()}$sep" +
            "filter=$filter&sort=publication_date:desc" +
            "&per-page=${perPage.coerceIn(1, 50)}&select=$select"
    }

    fun buildCrossrefUrl(
        base: String,
        keywords: List<String>,
        rows: Int = MAX_ITEMS_PER_FEED,
        today: LocalDate = LocalDate.now(ZoneOffset.UTC),
    ): String {
        val terms = normalizeQueryTerms(keywords).ifEmpty { DEFAULT_QUERY_KEYWORDS }.take(4)
        val query = encodeComponent(terms.joinToString(" "))
        val from = today.minusDays(30)
        val to = today.plusDays(1)
        val filter = "from-pub-date:$from,until-pub-date:$to,type:journal-article,has-abstract:true"
        val select = "DOI,title,abstract,URL,issued,created,published,container-title"
        val sep = if (base.contains('?')) "&" else "?"
        return "${base.trim()}$sep" +
            "query=$query&filter=$filter&sort=published&order=desc" +
            "&rows=${rows.coerceIn(1, 50)}&select=$select"
    }

    private fun encodeComponent(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

    // ---------------------------------------------------------------------
    // 极简安全 JSON 解析器（纯 Kotlin，无 org.json 依赖，便于 JVM 单测）
    // ---------------------------------------------------------------------
    internal fun parseJson(input: ByteArray): Any? {
        if (input.isEmpty()) throw FeedParseException("响应内容为空")
        val text = String(input, Charsets.UTF_8).removePrefix("\uFEFF")
        if (text.isBlank()) throw FeedParseException("响应内容为空")
        try {
            return JsonCursor(text).parseRoot()
        } catch (e: FeedParseException) {
            throw e
        } catch (_: Exception) {
            throw FeedParseException("JSON 解析失败或格式不受支持")
        }
    }

    private class JsonCursor(private val text: String) {
        private var pos = 0

        fun parseRoot(): Any? {
            skipWs()
            val value = parseValue(0)
            skipWs()
            if (pos != text.length) throw FeedParseException("JSON 末尾存在多余内容")
            return value
        }

        private fun skipWs() {
            while (pos < text.length) {
                val c = text[pos]
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++ else break
            }
        }

        private fun parseValue(depth: Int): Any? {
            if (depth > MAX_JSON_DEPTH) throw FeedParseException("JSON 嵌套过深")
            skipWs()
            if (pos >= text.length) throw FeedParseException("JSON 内容不完整")
            return when (val c = text[pos]) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> parseString()
                't' -> {
                    expect("true")
                    true
                }
                'f' -> {
                    expect("false")
                    false
                }
                'n' -> {
                    expect("null")
                    null
                }
                else -> if (c == '-' || c in '0'..'9') parseNumber() else throw FeedParseException("JSON 内容非法")
            }
        }

        private fun parseObject(depth: Int): Map<String, Any?> {
            pos++ // {
            skipWs()
            val map = LinkedHashMap<String, Any?>()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                if (peek() != '"') throw FeedParseException("JSON 对象的键格式异常")
                val key = parseString()
                skipWs()
                if (peek() != ':') throw FeedParseException("JSON 对象缺少冒号")
                pos++
                map[key] = parseValue(depth)
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw FeedParseException("JSON 对象格式异常")
                }
            }
        }

        private fun parseArray(depth: Int): List<Any?> {
            pos++ // [
            skipWs()
            val list = ArrayList<Any?>()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue(depth))
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw FeedParseException("JSON 数组格式异常")
                }
            }
        }

        private fun parseString(): String {
            pos++ // opening quote
            val sb = StringBuilder()
            while (pos < text.length) {
                val c = text[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (pos >= text.length) throw FeedParseException("JSON 字符串转义不完整")
                        when (val e = text[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) throw FeedParseException("JSON Unicode 转义不完整")
                                val hex = text.substring(pos, pos + 4)
                                pos += 4
                                val code = hex.toIntOrNull(16) ?: throw FeedParseException("JSON Unicode 转义非法")
                                sb.append(code.toChar())
                            }
                            else -> throw FeedParseException("JSON 转义字符非法")
                        }
                    }
                    c.code < 0x20 -> throw FeedParseException("JSON 字符串包含控制字符")
                    else -> sb.append(c)
                }
            }
            throw FeedParseException("JSON 字符串未闭合")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek() == '-') pos++
            while (pos < text.length && text[pos] in '0'..'9') pos++
            var isFloat = false
            if (peek() == '.') {
                isFloat = true
                pos++
                while (pos < text.length && text[pos] in '0'..'9') pos++
            }
            if (peek() == 'e' || peek() == 'E') {
                isFloat = true
                pos++
                if (peek() == '+' || peek() == '-') pos++
                while (pos < text.length && text[pos] in '0'..'9') pos++
            }
            val raw = text.substring(start, pos)
            if (raw.isEmpty() || raw == "-") throw FeedParseException("JSON 数字格式非法")
            return if (isFloat) {
                raw.toDoubleOrNull() ?: throw FeedParseException("JSON 数字格式非法")
            } else {
                raw.toLongOrNull() ?: raw.toDoubleOrNull() ?: throw FeedParseException("JSON 数字格式非法")
            }
        }

        private fun expect(word: String) {
            if (!text.startsWith(word, pos)) throw FeedParseException("JSON 字面量非法")
            pos += word.length
        }

        private fun peek(): Char = if (pos < text.length) text[pos] else '\u0000'
    }
}

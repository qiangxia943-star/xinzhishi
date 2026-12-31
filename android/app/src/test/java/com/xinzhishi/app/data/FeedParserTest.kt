package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class FeedParserTest {
    @Test fun glossaryMatchesAcrossLanguagesAndRespectsAcronymBoundaries() {
        assertTrue("oxygen vacancy" in FeedParser.apiQueryTerms(listOf("氧空位")))
        assertEquals(listOf("氧空位"), FeedParser.matchTags("oxygen vacancies", listOf("氧空位")))
        assertEquals(listOf("cathode"), FeedParser.matchTags("正极", listOf("cathode")))
        assertTrue(FeedParser.matchTags("mainland amid", listOf("AI", "MD")).isEmpty())
    }

    private fun utf8(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)

    private val arxivAtom = """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom" xmlns:arxiv="http://arxiv.org/schemas/atom">
          <id>https://arxiv.org/api/test</id>
          <title>arXiv Query</title>
          <entry>
            <id>http://arxiv.org/abs/2612.02177v1</id>
            <title>Interfacial   water solvates electrons
              in narrow-band 2D materials</title>
            <published>2026-12-01T16:35:28Z</published>
            <updated>2026-12-02T00:00:00Z</updated>
            <link href="https://arxiv.org/abs/2612.02177v1" rel="alternate" type="text/html"/>
            <link href="https://arxiv.org/pdf/2612.02177v1" rel="related" type="application/pdf" title="pdf"/>
            <summary>
              Interfaces between liquids and 2D materials are central to energy storage,
              electrochemistry and lithium sulfur battery research.
            </summary>
          </entry>
          <entry>
            <id>http://arxiv.org/abs/2612.99999v1</id>
            <title>Malicious link entry</title>
            <published>2026-12-03T00:00:00Z</published>
            <link href="javascript:alert(1)" rel="alternate"/>
            <summary>should be dropped because the alternate link is unsafe</summary>
          </entry>
          <entry>
            <id>http://arxiv.org/abs/2612.88888v1</id>
            <title>   </title>
            <published>2026-12-03T00:00:00Z</published>
            <link href="https://arxiv.org/abs/2612.88888v1" rel="alternate"/>
            <summary>blank title must be skipped</summary>
          </entry>
        </feed>
    """.trimIndent()

    @Test
    fun parsesArxivAtomEntriesAndRejectsUnsafeLinks() {
        val items = FeedParser.parseArxivAtom(utf8(arxivAtom))
        assertEquals(1, items.size)
        val item = items[0]
        assertEquals("http://arxiv.org/abs/2612.02177v1", item.externalId)
        assertEquals("Interfacial water solvates electrons in narrow-band 2D materials", item.title)
        assertTrue(item.description.contains("lithium sulfur battery"))
        assertFalse(item.description.contains("  "))
        assertEquals("https://arxiv.org/abs/2612.02177v1", item.url)
        assertEquals(Instant.parse("2026-12-01T16:35:28Z").toEpochMilli(), item.publishedAt)
        // 通用入口与直接调用一致
        val viaDispatch = FeedParser.parse("arxiv", utf8(arxivAtom))
        assertEquals(items, viaDispatch)
    }

    @Test
    fun parsesOpenAlexDisplayNameAndReconstructsInvertedAbstractFirst200Chars() {
        val words = (
            "lithium sulfur battery electrochemistry materials cathode anode electrolyte polysulfide " +
                "density functional theory characterization spectroscopy interface electrode energy storage " +
                "cycle capacity degradation mechanism kinetics transport coating separator " +
                "electrocatalyst redox conversion shuttle inhibition composite framework "
            ).trim().split(" ").flatMap { it.split(" ") } + listOf("additional", "words", "to", "exceed", "the", "limit")
        // 确保摘要超过 OPENALEX_ABSTRACT_CHARS（1500 字）且不超过还原上限 1800 字
        val longWords = ArrayList<String>()
        var idx = 0
        while (longWords.joinToString(" ").length <= FeedParser.OPENALEX_ABSTRACT_CHARS + 80) {
            longWords.add(words[idx % words.size])
            idx++
        }
        val positions = LinkedHashMap<String, MutableList<Int>>()
        longWords.forEachIndexed { index, word ->
            positions.getOrPut(word) { mutableListOf() }.add(index)
        }
        val inverted = positions.entries.joinToString(",") { (word, pos) ->
            "\"" + word + "\":[" + pos.joinToString(",") + "]"
        }
        val fullAbstract = longWords.joinToString(" ")
        assertTrue(fullAbstract.length > FeedParser.OPENALEX_ABSTRACT_CHARS)
        val expectedDescription = fullAbstract.take(FeedParser.OPENALEX_ABSTRACT_CHARS).trimEnd() + "…"

        val json = """
            {
              "meta": {"count": 2},
              "results": [
                {
                  "id": "https://openalex.org/W2741809807",
                  "display_name": "  Lithium–sulfur batteries:  reaction mechanisms ",
                  "doi": "https://doi.org/10.1000/openalex-example",
                  "publication_date": "2024-05-06",
                  "primary_location": {"landing_page_url": "https://publisher.example.com/article/42"},
                  "abstract_inverted_index": {$inverted}
                },
                {
                  "id": "https://openalex.org/W42",
                  "display_name": "Short abstract work",
                  "publication_year": 2023,
                  "abstract_inverted_index": {"This": [0], "is": [1], "a": [2], "test": [3]}
                }
              ]
            }
        """.trimIndent()

        val items = FeedParser.parseOpenAlex(utf8(json))
        assertEquals(2, items.size)
        val first = items[0]
        assertEquals("https://openalex.org/W2741809807", first.externalId)
        assertEquals("Lithium–sulfur batteries: reaction mechanisms", first.title)
        assertEquals(expectedDescription, first.description)
        assertTrue(first.description.endsWith("…"))
        assertTrue(first.description.length > 1500)
        assertTrue(first.description.startsWith("lithium sulfur battery electrochemistry"))
        assertEquals("https://publisher.example.com/article/42", first.url)
        assertEquals(
            LocalDate.parse("2024-05-06").atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            first.publishedAt,
        )

        val second = items[1]
        assertEquals("This is a test", second.description)
        // 无 primary_location / doi 时回退 OpenAlex id 作为可打开链接，年份回退 1 月 1 日
        assertEquals("https://openalex.org/W42", second.url)
        assertEquals(
            LocalDate.of(2023, 1, 1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            second.publishedAt,
        )
    }

    @Test
    fun openAlexRateLimitErrorIsReportedHonestly() {
        val json = """
            {"error":"Rate limit exceeded","message":"Insufficient budget. This request has no API key"}
        """.trimIndent()
        try {
            FeedParser.parseOpenAlex(utf8(json))
            fail("expected FeedParseException")
        } catch (e: FeedParseException) {
            assertTrue(e.message.orEmpty().contains("OpenAlex 返回错误"))
            assertTrue(e.message.orEmpty().contains("Rate limit exceeded"))
        }
    }

    @Test
    fun parsesCrossrefTitleAbstractDoiUrlAndPublicationDate() {
        val json = """
            {
              "status": "ok",
              "message-type": "work-list",
              "message": {
                "total-results": 2,
                "items": [
                  {
                    "DOI": "10.61558/2993-074x.1996",
                    "title": ["Synthesis &amp; Characterization of Sulfur\u2013Carbon Nanotubes as Cathode"],
                    "abstract": "<jats:p>A carbon composite was synthesized &amp; tested. It showed 680 mAh/g capacity.</jats:p>",
                    "URL": "https://doi.org/10.61558/2993-074x.1996",
                    "issued": {"date-parts": [[2024, 3, 15]]},
                    "created": {"date-time": "2024-03-16T07:22:51Z"}
                  },
                  {
                    "DOI": "10.1000/second",
                    "title": ["Second Work"],
                    "issued": {"date-parts": [[2022, 11]]},
                    "URL": "javascript:alert(1)"
                  }
                ]
              }
            }
        """.trimIndent()
        val items = FeedParser.parseCrossref(utf8(json))
        // 第二条 URL 为 javascript: 必须被丢弃
        assertEquals(1, items.size)
        val item = items[0]
        assertEquals("10.61558/2993-074x.1996", item.externalId)
        assertEquals("Synthesis & Characterization of Sulfur\u2013Carbon Nanotubes as Cathode", item.title)
        assertEquals(
            "A carbon composite was synthesized & tested. It showed 680 mAh/g capacity.",
            item.description,
        )
        assertEquals("https://doi.org/10.61558/2993-074x.1996", item.url)
        assertEquals(
            LocalDate.of(2024, 3, 15).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            item.publishedAt,
        )
    }

    @Test
    fun parsesRss20FeedWithHtmlDescriptionAndPubDate() {
        val rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/">
              <channel>
                <title>Research Feed</title>
                <link>https://feed.example.com/</link>
                <description>Example</description>
                <item>
                  <title>Lithium sulfur battery breakthrough</title>
                  <link>https://feed.example.com/posts/1</link>
                  <guid isPermaLink="false">post-1</guid>
                  <pubDate>Sat, 20 Dec 2025 08:30:00 GMT</pubDate>
                  <description><![CDATA[<p>New <b>electrochemistry</b> result &amp; high capacity.</p>]]></description>
                </item>
                <item>
                  <title>Malicious item</title>
                  <link>javascript:alert(1)</link>
                  <guid>post-bad</guid>
                  <description>should be dropped</description>
                </item>
                <item>
                  <title>Content encoded item</title>
                  <link>https://feed.example.com/posts/3</link>
                  <guid>post-3</guid>
                  <content:encoded><![CDATA[<div>Encoded <i>summary</i> text</div>]]></content:encoded>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val items = FeedParser.parseRssOrAtom(utf8(rss))
        assertEquals(2, items.size)
        val first = items[0]
        assertEquals("rss:post-1", first.externalId)
        assertEquals("Lithium sulfur battery breakthrough", first.title)
        assertEquals("New electrochemistry result & high capacity.", first.description)
        assertEquals("https://feed.example.com/posts/1", first.url)
        assertEquals(Instant.parse("2025-12-20T08:30:00Z").toEpochMilli(), first.publishedAt)

        val third = items[1]
        assertEquals("rss:post-3", third.externalId)
        assertEquals("Encoded summary text", third.description)
        // 缺失日期按规格填 nowMs
        val fixedNow = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
        val itemsWithNow = FeedParser.parseRssOrAtom(utf8(rss), nowMs = fixedNow)
        assertEquals(fixedNow, itemsWithNow[1].publishedAt)
        assertNotNull(third.publishedAt) // 默认 nowMs=当前时间，缺失日期填 nowMs 而非 null
        // 类型入口 rss 自动识别 RSS 2.0
        assertEquals(items.size, FeedParser.parse("rss", utf8(rss)).size)
    }

    @Test
    fun parsesCustomAtom10Feed() {
        val atom = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Custom Atom</title>
              <id>https://atom.example.com/</id>
              <entry>
                <id>tag:atom.example.com,2026:1</id>
                <title>Atom entry title</title>
                <link rel="alternate" type="text/html" href="https://atom.example.com/entry/1"/>
                <link rel="self" href="https://atom.example.com/feed/1"/>
                <updated>2026-01-02T03:04:05Z</updated>
                <summary type="html">&lt;p&gt;Atom &lt;b&gt;summary&lt;/b&gt; text&lt;/p&gt;</summary>
              </entry>
              <entry>
                <id>tag:atom.example.com,2026:2</id>
                <title>Unsafe scheme entry</title>
                <link rel="alternate" href="file:///etc/passwd"/>
                <updated>2026-01-03T00:00:00Z</updated>
                <summary>dropped</summary>
              </entry>
            </feed>
        """.trimIndent()
        val items = FeedParser.parseRssOrAtom(utf8(atom))
        assertEquals(1, items.size)
        val item = items[0]
        assertEquals("tag:atom.example.com,2026:1", item.externalId)
        assertEquals("Atom entry title", item.title)
        assertEquals("https://atom.example.com/entry/1", item.url)
        assertEquals("Atom summary text", item.description)
        assertEquals(Instant.parse("2026-01-02T03:04:05Z").toEpochMilli(), item.publishedAt)
    }

    @Test
    fun rejectsXxeDoctypeAndEntityDeclarations() {
        val xxeRss = """
            <?xml version="1.0"?>
            <!DOCTYPE rss [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <rss version="2.0"><channel><title>X</title><item>
              <title>&xxe;</title><link>https://example.com/1</link>
            </item></channel></rss>
        """.trimIndent()
        val billionLaughsAtom = """
            <?xml version="1.0"?>
            <!DOCTYPE feed [
              <!ENTITY a "aaaaaaaaaa">
              <!ENTITY b "&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;">
            ]>
            <feed xmlns="http://www.w3.org/2005/Atom"><entry>
              <id>urn:1</id><title>&b;</title><link href="https://example.com/2"/>
            </entry></feed>
        """.trimIndent()
        val cases = listOf(
            "rss" to xxeRss,
            "atom" to xxeRss,
            "rss" to billionLaughsAtom,
            "atom" to billionLaughsAtom,
            "arxiv" to billionLaughsAtom,
        )
        for ((type, payload) in cases) {
            try {
                FeedParser.parse(type, utf8(payload))
                fail("应拒绝含 DOCTYPE/ENTITY 的 $type 响应")
            } catch (e: FeedParseException) {
                val msg = e.message.orEmpty()
                assertTrue(
                    "错误信息应说明不安全声明: $msg",
                    msg.contains("DOCTYPE") || msg.contains("ENTITY") || msg.contains("不安全"),
                )
                assertFalse("不得展开外部实体内容: $msg", msg.contains("root:"))
            }
        }
        try {
            FeedParser.parseRssOrAtom(utf8(xxeRss))
            fail("expected XXE rejection")
        } catch (_: FeedParseException) {
        }
    }

    @Test
    fun rejectsMaliciousSchemesAndUnsafeHosts() {
        val rejected = listOf(
            "javascript:alert(1)",
            "JavaScript:alert(1)",
            "file:///etc/passwd",
            "content://com.example.provider/article/1",
            "data:text/html,<script>alert(1)</script>",
            "vbscript:msgbox(1)",
            "http://127.0.0.1/feed.xml",
            "http://10.0.0.8/feed.xml",
            "http://localhost:8080/feed.xml",
            "http://[2001:db8::1]/feed.xml",
            "https://user:" + "pass" + "@example.com/feed.xml",
            "ftp://example.com/feed.xml",
            "",
            null,
        )
        for (raw in rejected) {
            assertNull("应拒绝 $raw", FeedParser.sanitizeUrl(raw))
        }
        val allowed = listOf(
            "https://export.arxiv.org/api/query",
            "https://api.openalex.org/works",
            "https://api.crossref.org/works",
            "https://example.com/feed.xml",
            "http://example.com/feed.xml",
        )
        for (raw in allowed) {
            assertNotNull("应允许 $raw", FeedParser.sanitizeUrl(raw))
        }
        // Crossref 返回 javascript: URL 的条目在解析阶段即被丢弃
        val json = """
            {"message":{"items":[
              {"DOI":"10.1/x","title":["Bad"],"URL":"javascript:alert(1)"},
              {"DOI":"10.1/y","title":["File"],"URL":"file:///data/data/x"},
              {"DOI":"10.1/z","title":["Content"],"URL":"content://x/y"},
              {"DOI":"10.1/ok","title":["Good"],"URL":"https://doi.org/10.1/ok"}
            ]}}
        """.trimIndent()
        val items = FeedParser.parseCrossref(utf8(json))
        assertEquals(1, items.size)
        assertEquals("10.1/ok", items[0].externalId)
    }

    @Test
    fun buildsSafeSearchUrlsAndKeywordMatching() {
        val arxivSource = FeedSource(1, "arXiv", "arxiv", "https://export.arxiv.org/api/query", true, null, 0)
        val openAlexSource = FeedSource(2, "OpenAlex", "openalex", "https://api.openalex.org/works", true, null, 0)
        val crossrefSource = FeedSource(3, "Crossref", "crossref", "https://api.crossref.org/works", true, null, 0)
        val rssSource = FeedSource(4, "My RSS", "rss", "https://example.com/feed.xml", true, null, 0)
        val terms = FeedParser.apiQueryTerms(listOf("锂硫电池", "DFT", "电化学", "未知中文标签"))
        assertTrue(terms.contains("lithium sulfur battery"))
        assertTrue(terms.contains("density functional theory"))
        assertTrue(terms.contains("electrochemistry"))
        assertFalse(terms.contains("未知中文标签"))
        assertFalse(terms.contains("battery")) // 有可用标签时不应混入默认科研词

        val arxivUrl = FeedParser.buildRequestUrl(arxivSource, terms, 20)
        assertTrue(arxivUrl.startsWith("https://export.arxiv.org/api/query?"))
        assertTrue(arxivUrl.contains("search_query="))
        assertTrue(arxivUrl.contains("max_results=20"))
        assertTrue(arxivUrl.contains("sortBy=submittedDate"))
        assertFalse(arxivUrl.contains(" "))

        val openAlexUrl = FeedParser.buildRequestUrl(openAlexSource, terms, 20)
        assertTrue(openAlexUrl.startsWith("https://api.openalex.org/works?"))
        assertTrue(openAlexUrl.contains("filter=title_and_abstract.search"))
        assertTrue(openAlexUrl.contains("per-page=20"))

        val crossrefUrl = FeedParser.buildRequestUrl(crossrefSource, terms, 20)
        assertTrue(crossrefUrl.startsWith("https://api.crossref.org/works?"))
        assertTrue(crossrefUrl.contains("query="))
        assertTrue(crossrefUrl.contains("rows=20"))
        assertTrue(crossrefUrl.contains("select=DOI"))

        assertEquals("https://example.com/feed.xml", FeedParser.buildRequestUrl(rssSource, terms, 20))

        // 无可用英文关键词时回退温和默认科研词
        val fallback = FeedParser.apiQueryTerms(listOf("纯中文未知标签"))
        assertEquals(listOf("battery", "electrochemistry", "materials"), fallback)
        // 关键词覆盖解析
        assertEquals(
            listOf("锂硫电池", "electrochemistry", "battery"),
            FeedParser.normalizeKeywordList("锂硫电池, electrochemistry、 battery  electrochemistry"),
        )
        // 标签匹配：连字符/复数容忍 + 中文标签命中英文摘要
        val matched = FeedParser.matchTags(
            "Lithium–sulfur batteries show promising electrochemistry for energy storage.",
            listOf("锂硫电池", "电化学", "催化"),
        )
        assertEquals(listOf("锂硫电池", "电化学"), matched)
        // 畸形内容诚实抛错
        try {
            FeedParser.parseOpenAlex(utf8("{not valid json"))
            fail("expected FeedParseException")
        } catch (_: FeedParseException) {
        }
        try {
            FeedParser.parse("unknown", utf8("x"))
            fail("expected FeedParseException")
        } catch (_: FeedParseException) {
        }
    }

    @Test
    fun futureDatesAreFilteredOrClampedAndAcademicResultsSortedDescending() {
        val fixedNow = Instant.parse("2026-12-29T12:00:00Z").toEpochMilli()
        // OpenAlex：未来 > now+1d 丢弃；now+1d 内保留；按日期倒序
        val oaJson = """
            {
              "results": [
                {
                  "id": "https://openalex.org/W1",
                  "display_name": "Old work",
                  "publication_date": "2026-12-28",
                  "primary_location": {"landing_page_url": "https://example.org/old"}
                },
                {
                  "id": "https://openalex.org/W2",
                  "display_name": "Today work",
                  "publication_date": "2026-12-30",
                  "primary_location": {"landing_page_url": "https://example.org/today"}
                },
                {
                  "id": "https://openalex.org/W3",
                  "display_name": "Future dirty record",
                  "publication_date": "2027-12-28",
                  "primary_location": {"landing_page_url": "https://example.org/future"}
                }
              ]
            }
        """.trimIndent()
        val oa = FeedParser.parseOpenAlex(utf8(oaJson), nowMs = fixedNow)
        assertEquals(listOf("https://openalex.org/W2", "https://openalex.org/W1"), oa.map { it.externalId })

        // Crossref：未来 > now+1d 丢弃并倒序
        val crJson = """
            {
              "message": {
                "items": [
                  {"DOI": "10.1/old", "title": ["Old"], "URL": "https://doi.org/10.1/old", "issued": {"date-parts": [[2026, 12, 20]]}},
                  {"DOI": "10.1/future", "title": ["Future"], "URL": "https://doi.org/10.1/future", "issued": {"date-parts": [[2027, 2, 1]]}},
                  {"DOI": "10.1/new", "title": ["New"], "URL": "https://doi.org/10.1/new", "issued": {"date-parts": [[2026, 12, 29]]}}
                ]
              }
            }
        """.trimIndent()
        val cr = FeedParser.parseCrossref(utf8(crJson), nowMs = fixedNow)
        assertEquals(listOf("10.1/new", "10.1/old"), cr.map { it.externalId })

        // RSS：now+3h 钳制为 now；now+2d 丢弃；缺失日期填 now
        val tz = java.util.TimeZone.getTimeZone("UTC")
        fun rfc822(ms: Long): String {
            val fmt = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", java.util.Locale.US)
            fmt.timeZone = tz
            return fmt.format(java.util.Date(ms))
        }
        val rss = """
            <?xml version="1.0"?>
            <rss version="2.0"><channel><title>X</title>
              <item><title>Clamp me</title><link>https://example.org/clamp</link><guid>c</guid>
                <pubDate>${rfc822(fixedNow + 3 * 3_600_000L)}</pubDate><description>future within one day</description></item>
              <item><title>Drop me</title><link>https://example.org/drop</link><guid>d</guid>
                <pubDate>${rfc822(fixedNow + 2 * 86_400_000L)}</pubDate><description>too far future</description></item>
              <item><title>No date</title><link>https://example.org/nodate</link><guid>n</guid>
                <description>missing date</description></item>
            </channel></rss>
        """.trimIndent()
        val rssItems = FeedParser.parseRssOrAtom(utf8(rss), nowMs = fixedNow)
        assertEquals(listOf("rss:c", "rss:n"), rssItems.map { it.externalId })
        assertEquals(fixedNow, rssItems[0].publishedAt)
        assertEquals(fixedNow, rssItems[1].publishedAt)

        // arXiv Atom：now+3h 钳制；now+3d 丢弃
        val atom = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry><id>http://arxiv.org/abs/2612.00010v1</id><title>Clamp atom</title>
                <published>${java.time.format.DateTimeFormatter.ISO_INSTANT.format(java.time.Instant.ofEpochMilli(fixedNow + 3 * 3_600_000L))}</published>
                <link href="https://arxiv.org/abs/2612.00010v1" rel="alternate"/><summary>x</summary></entry>
              <entry><id>http://arxiv.org/abs/2612.00011v1</id><title>Drop atom</title>
                <published>${java.time.format.DateTimeFormatter.ISO_INSTANT.format(java.time.Instant.ofEpochMilli(fixedNow + 3 * 86_400_000L))}</published>
                <link href="https://arxiv.org/abs/2612.00011v1" rel="alternate"/><summary>y</summary></entry>
            </feed>
        """.trimIndent()
        val atomItems = FeedParser.parseArxivAtom(utf8(atom), nowMs = fixedNow)
        assertEquals(1, atomItems.size)
        assertEquals(fixedNow, atomItems[0].publishedAt)
    }

    @Test
    fun buildsFreshnessAwareCrossrefAndOpenAlexUrlsWithSelectAndDateWindow() {
        val today = LocalDate.of(2026, 12, 29)
        val terms = listOf("lithium sulfur battery", "electrochemistry")
        val cr = FeedParser.buildCrossrefUrl("https://api.crossref.org/works", terms, 20, today)
        assertTrue(cr.contains("query=lithium%20sulfur%20battery%20electrochemistry"))
        assertTrue(cr.contains("filter=from-pub-date:2026-11-29,until-pub-date:2026-12-30,type:journal-article,has-abstract:true"))
        assertTrue(cr.contains("sort=published&order=desc"))
        assertTrue(cr.contains("select=DOI,title,abstract,URL,issued,created,published,container-title"))
        assertFalse(cr.contains("mailto="))
        assertFalse(cr.contains("api_key="))
        assertNotNull(FeedParser.sanitizeUrl(cr))

        val oa = FeedParser.buildOpenAlexUrl("https://api.openalex.org/works", terms, 20, today)
        assertTrue(oa.contains("filter=title_and_abstract.search:lithium%20sulfur%20battery%7Celectrochemistry"))
        assertTrue(oa.contains("from_publication_date:2026-11-29"))
        assertTrue(oa.contains("to_publication_date:2026-12-30"))
        assertTrue(oa.contains("sort=publication_date:desc"))
        assertTrue(oa.contains("select=id,doi,title,publication_date,created_date,abstract_inverted_index,primary_location"))
        assertTrue(oa.contains("per-page=20"))
        assertFalse(oa.contains("mailto="))
        assertFalse(oa.contains("api_key="))
        assertNotNull(FeedParser.sanitizeUrl(oa))

        val arxiv = FeedParser.buildArxivUrl("https://export.arxiv.org/api/query", terms, 20)
        assertTrue(arxiv.contains("sortBy=submittedDate&sortOrder=descending"))
        assertTrue(arxiv.contains("max_results=20"))
    }

    @Test
    fun keepsLongAbstractsAndCleansNoiseWithoutDroppingBody() {
        val fixedNow = Instant.parse("2026-12-29T12:00:00Z").toEpochMilli()
        // Crossref 摘要去 Abstract: 前缀；长摘要截到 2000 不腰斩到 500
        val longBody = "A carbon composite was synthesized and tested for lithium sulfur batteries. ".repeat(40)
        val crJson = """
            {"message":{"items":[{
              "DOI":"10.1/long","title":["Long work"],
              "abstract":"<jats:p>Abstract: $longBody</jats:p>",
              "URL":"https://doi.org/10.1/long","issued":{"date-parts":[[2026,12,28]]}
            }]}}
        """.trimIndent()
        val cr = FeedParser.parseCrossref(utf8(crJson), nowMs = fixedNow)
        assertEquals(1, cr.size)
        assertFalse(cr[0].description.startsWith("Abstract:"))
        assertTrue(cr[0].description.startsWith("A carbon composite"))
        assertTrue(cr[0].description.length > 1500)
        assertTrue(cr[0].description.endsWith("…"))

        // arXiv Atom 摘要保留 1600 字（原 500 上限已放宽）
        val longSummary = "This study investigates lithium sulfur battery chemistry and interfacial mechanisms. ".repeat(25)
        val atom = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry><id>http://arxiv.org/abs/2612.12345v1</id><title>Long atom</title>
                <published>2026-12-28T00:00:00Z</published>
                <link href="https://arxiv.org/abs/2612.12345v1" rel="alternate"/>
                <summary>${longSummary.trim()}</summary></entry>
            </feed>
        """.trimIndent()
        val atomItems = FeedParser.parseArxivAtom(utf8(atom), nowMs = fixedNow)
        assertEquals(1, atomItems.size)
        assertTrue(atomItems[0].description.length > 1500)

        // 中文 RSS 噪音清洗：重复标题前缀、媒体署名、尾部套话、The post ... appeared first on ...
        val rss = """
            <?xml version="1.0"?>
            <rss version="2.0"><channel><title>X</title>
              <item><title>锂硫电池突破</title><link>https://example.org/1</link><guid>1</guid>
                <pubDate>Mon, 28 Dec 2026 08:00:00 GMT</pubDate>
                <description><![CDATA[<p>锂硫电池突破 — 量子位 | 公众号 QbitAI 作者：张三 编辑：李四 研究人员发现新的单原子催化剂可以抑制多硫化物穿梭，在 0.5 C 下实现 1280 mAh g-1 容量。阅读全文</p>]]></description></item>
              <item><title>Post noise</title><link>https://example.org/2</link><guid>2</guid>
                <pubDate>Mon, 28 Dec 2026 09:00:00 GMT</pubDate>
                <description><![CDATA[Real body about electrochemistry and batteries. The post Post noise appeared first on Example.]]></description></item>
              <item><title>Only noise</title><link>https://example.org/3</link><guid>3</guid>
                <pubDate>Mon, 28 Dec 2026 10:00:00 GMT</pubDate>
                <description>阅读全文</description></item>
            </channel></rss>
        """.trimIndent()
        val rssItems = FeedParser.parseRssOrAtom(utf8(rss), nowMs = fixedNow)
        assertEquals(3, rssItems.size)
        val cleaned = rssItems[0].description
        assertFalse(cleaned.startsWith("锂硫电池突破"))
        assertFalse(cleaned.contains("公众号 QbitAI"))
        assertFalse(cleaned.contains("作者：张三"))
        assertTrue(cleaned.contains("研究人员发现新的单原子催化剂"))
        assertTrue(cleaned.contains("1280 mAh g-1"))
        assertFalse(cleaned.contains("阅读全文"))
        val postClean = rssItems[1].description
        assertFalse(postClean.contains("appeared first on"))
        assertTrue(postClean.contains("Real body about electrochemistry"))
        // 仅噪音时回退清洗前文本，避免洗空
        assertEquals("阅读全文", rssItems[2].description)
        // RSS 去头部媒体署名不影响正文
        val direct = FeedParser.cleanRssDescription(
            "发自北京 研究团队在锂硫电池正极材料上取得进展，循环稳定性显著提升。", "标题",
        )
        assertFalse(direct.contains("发自"))
        assertTrue(direct.contains("研究团队在锂硫电池正极材料上取得进展"))
    }
}

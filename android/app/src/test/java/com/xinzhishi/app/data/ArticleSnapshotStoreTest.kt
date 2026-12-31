package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ArticleSnapshotStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private class FakeLedger : SnapshotLedger {
        val rows = LinkedHashMap<Long, ArticleSnapshot>()
        var failNextUpsert = false
        var upsertCalls = 0
        var upsertEntered: CountDownLatch? = null
        var upsertRelease: CountDownLatch? = null

        override fun findByArticle(articleId: Long): ArticleSnapshot? = rows[articleId]
        override fun all(): List<ArticleSnapshot> = rows.values.toList()
        override fun upsert(snapshot: ArticleSnapshot) {
            upsertCalls++
            if (failNextUpsert) {
                failNextUpsert = false
                throw IllegalStateException("simulated ledger failure")
            }
            upsertEntered?.countDown()
            upsertRelease?.await(5, TimeUnit.SECONDS)
            rows[snapshot.articleId] = snapshot
        }
        override fun deleteByArticle(articleId: Long) {
            rows.remove(articleId)
        }
    }

    private val dangerousFragment = """
        <p onclick="evil()">安全文字 <script>alert(1)</script>
        <a href="javascript:alert(2)">链接文字</a>
        <img src="https://evil.example/x.png" alt="远程图">
        <iframe src="https://evil.example/frame"></iframe>
        <svg><script>alert(3)</script></svg>
        <span style="display:none">隐藏文字</span>
        <span data-xzs-ui="1">UI注入</span>
        <mark class="xzs-hl">原有高亮</mark></p>
        <table><tr><td colspan="2" onclick="cell()">单元格</td></tr></table>
        <style>.x{background:url(https://evil.example/a.png)}</style>
        <a href="https://example.com/page">普通链接</a>
    """.trimIndent()

    /** 与 JS 规范正文 v1 相同的测试镜像：排除危险/隐藏子树，块级与 br 产生换行，mark 透明。 */
    private fun canonicalFromJsoup(root: Element): String {
        val excluded = setOf(
            "script", "style", "noscript", "template", "svg", "math", "iframe", "object", "embed",
            "textarea", "input", "select", "button", "canvas", "video", "audio",
        )
        val blocks = setOf(
            "p", "h1", "h2", "h3", "h4", "h5", "h6", "li", "blockquote",
            "div", "section", "tr", "pre", "figcaption",
        )
        val sb = StringBuilder()
        fun visit(node: Node) {
            when (node) {
                is TextNode -> sb.append(
                    node.wholeText
                        .replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ').replace('\t', ' ')
                        .replace('\u00A0', ' ').replace('\u3000', ' '),
                )
                is Element -> {
                    val tag = node.tagName().lowercase()
                    if (tag in excluded) return
                    if (node.hasAttr("hidden") || node.attr("aria-hidden").equals("true", true) || node.hasAttr("data-xzs-ui")) return
                    if (Regex("(?i)display\\s*:\\s*none").containsMatchIn(node.attr("style"))) return
                    if (tag == "br") {
                        sb.append('\n')
                        return
                    }
                    val block = tag in blocks
                    if (block) sb.append('\n')
                    for (child in node.childNodes()) visit(child)
                    if (block) sb.append('\n')
                }
                else -> Unit
            }
        }
        visit(root)
        return HighlightAnchorEngine.canonicalText(sb.toString())
    }

    @Test
    fun sanitizerRemovesDangerousMarkupPreservesCanonicalTextAndKeepsTitleOutsideContent() {
        val title = "请阅读 <标题> & \"引用\""
        val source = "来源 <b>号</b> & \"引号\""
        val html = ArticleSnapshotSanitizer.sanitize(dangerousFragment, title, source)
        assertNotNull("valid article snapshot should be produced", html)
        html!!
        val doc = Jsoup.parse(html)
        // 标题在 #js_content 之外，且在 #js_content 之前
        val titleEl = doc.selectFirst("#xzs-snap-title")
        assertNotNull(titleEl)
        assertEquals(title, titleEl!!.text())
        val content = doc.selectFirst("#js_content")
        assertNotNull(content)
        assertTrue(titleEl.parents().none { it.id() == "js_content" })
        assertEquals("rich_media_content", content!!.className())
        assertFalse(content.text().contains("请阅读"))
        assertEquals(source, doc.selectFirst(".xzs-snap-meta")!!.text())
        assertTrue(doc.selectFirst("meta[http-equiv=Content-Security-Policy]")!!.attr("content").contains("default-src 'none'"))
        assertTrue(doc.selectFirst("meta[name=viewport]") != null)

        // 危险标签/属性/协议彻底移除
        for (tag in listOf("script", "iframe", "svg", "img", "a", "form", "object", "embed")) {
            assertEquals("tag $tag should be removed", 0, doc.select(tag).size)
        }
        assertEquals("raw style tag must not survive inside content", 0, content.select("style").size)
        assertEquals(1, doc.select("style").size) // 仅壳内固定纸面样式
        val all = doc.select("*")
        for (el in all) {
            for (attr in el.attributes()) {
                val key = attr.key.lowercase()
                assertFalse("event handler attr survived: $key", key.startsWith("on"))
                assertFalse("style attr survived", key == "style")
                assertFalse("id attr survived except title/content", key == "id" && el !== titleEl && el !== content)
                assertFalse("class attr survived except placeholders", key == "class" && !el.hasClass("xzs-offline-img") &&
                    !el.hasClass("xzs-snap-header") && !el.hasClass("xzs-snap-meta") &&
                    !el.hasClass("rich_media_content"))
                assertFalse("javascript protocol survived", attr.value.contains("javascript:", true))
            }
        }
        // 图片替换为无文本空占位 span（0 文本，不扰动规范正文坐标）
        val placeholders = doc.select("span.xzs-offline-img")
        assertEquals(1, placeholders.size)
        assertEquals("", placeholders.first()!!.text())
        assertEquals("img", placeholders.first()!!.attr("role"))
        assertEquals("图片（离线不可见）", placeholders.first()!!.attr("aria-label"))
        // 链接标签移除但文字保留；mark 透明拆壳；colspan 保留、onclick 去除
        assertTrue(content.text().contains("链接文字"))
        assertTrue(content.text().contains("普通链接"))
        assertEquals(0, content.select("mark").size)
        val td = doc.selectFirst("td")!!
        assertEquals("2", td.attr("colspan"))
        assertEquals(0, td.attributes().asList().size - 1)
        // 规范正文与在线原片段（按同一规则提取）逐字一致
        val originalBody = Jsoup.parseBodyFragment(dangerousFragment).body()
        val expectedCanonical = canonicalFromJsoup(originalBody)
        val actualCanonical = canonicalFromJsoup(content)
        assertEquals(expectedCanonical, actualCanonical)
        assertTrue(actualCanonical.contains("安全文字"))
        assertTrue(actualCanonical.contains("单元格"))
        assertFalse(actualCanonical.contains("隐藏文字"))
        assertFalse(actualCanonical.contains("UI注入"))
        assertFalse(actualCanonical.contains("alert("))
        assertTrue(actualCanonical.contains("原有高亮"))
    }

    @Test
    fun sanitizerSecondScanRejectsForbiddenTextAndOversizedOutput() {
        assertTrue(ArticleSnapshotSanitizer.scanForbidden("""<script>alert(1)</script>"""))
        assertTrue(ArticleSnapshotSanitizer.scanForbidden("""<div onclick="x()">t</div>"""))
        assertTrue(ArticleSnapshotSanitizer.scanForbidden("javascript:alert(1)"))
        assertTrue(ArticleSnapshotSanitizer.scanForbidden("<iframe src=x>"))
        assertTrue(ArticleSnapshotSanitizer.scanForbidden("<object>"))
        assertTrue(ArticleSnapshotSanitizer.scanForbidden("<embed>"))
        assertTrue(ArticleSnapshotSanitizer.scanForbidden("@import"))
        assertTrue(ArticleSnapshotSanitizer.scanForbidden("background:url(x)"))
        assertFalse(ArticleSnapshotSanitizer.scanForbidden("<p>正常安全正文</p>"))

        // 文本命中二次扫描哨兵：净化中止丢弃，不输出可疑快照
        assertNull(ArticleSnapshotSanitizer.sanitize("<p>不要保留 javascript:alert(1)</p>", "标题", "来源"))
        assertNull(ArticleSnapshotSanitizer.sanitize("<p>foo onclick=bar</p>", "标题", "来源"))
        assertNull(ArticleSnapshotSanitizer.sanitize("<p>background url(x)</p>", "标题", "来源"))
        // 超过 2 MB 拒绝
        val huge = "<p>" + "长".repeat(800_000) + "</p>"
        assertTrue(huge.toByteArray(Charsets.UTF_8).size > ArticleSnapshotSanitizer.MAX_SNAPSHOT_BYTES)
        assertNull(ArticleSnapshotSanitizer.sanitize(huge, "标题", "来源"))
    }

    private fun newFiles(
        dir: java.io.File,
        ledger: SnapshotLedger,
        usable: () -> Long = { 100L * 1024 * 1024 },
        protected: () -> Set<String> = { emptySet() },
    ): ArticleSnapshotFiles {
        var counter = 1
        return ArticleSnapshotFiles(
            dir = dir,
            ledger = ledger,
            usableSpace = usable,
            protectedPaths = protected,
            tokenGenerator = { "tok%05d".format(counter++) },
        )
    }

    private fun hashOf(rawInnerHtml: String): String {
        val html = ArticleSnapshotSanitizer.sanitize(rawInnerHtml, "标题", "来源")
            ?: error("test fixture must sanitize: $rawInnerHtml")
        val norm = ArticleSnapshotSanitizer.canonicalTextFromSnapshotHtml(html)
            ?: error("test fixture must have canonical text")
        return HighlightAnchorEngine.contentHash(norm)
    }

    @Test
    fun fileStoreSavesAtomicallyReplacesOldAndPreservesOldSnapshotOnFailure() {
        val dir = temp.newFolder("snapshots")
        val ledger = FakeLedger()
        val files = newFiles(dir, ledger)
        val h1 = hashOf("<p>第一版 有效正文内容</p>")
        val h2 = hashOf("<p>第二版 新正文</p>")
        val h3 = hashOf("<p>第三版 不应生效</p>")
        val first = files.save(1L, "<p>第一版 有效正文内容</p>", "标题一", "来源", h1, 100L)
        assertTrue(first.saved)
        assertNotNull(first.snapshot)
        val firstFile = java.io.File(first.snapshot!!.filePath)
        assertTrue(firstFile.isFile)
        assertTrue(firstFile.name.startsWith("art_1_"))
        assertEquals(100L, ledger.findByArticle(1L)!!.savedAt)
        assertEquals(h1, ledger.findByArticle(1L)!!.contentHash)
        assertEquals(firstFile.length(), ledger.findByArticle(1L)!!.byteSize)
        assertFalse(java.io.File(dir, firstFile.name + ".tmp").exists())
        assertTrue(firstFile.readText().contains("id=\"js_content\""))

        // 原子更新：新文件落盘 + DB 切换后才清理旧文件
        val second = files.save(1L, "<p>第二版 新正文</p>", "标题二", "来源", h2, 200L)
        assertTrue(second.saved)
        val secondFile = java.io.File(second.snapshot!!.filePath)
        assertTrue(secondFile.isFile)
        assertTrue(secondFile.readText().contains("第二版 新正文"))
        assertFalse(secondFile.readText().contains("第一版"))
        assertFalse("旧文件应在 DB 切换后被清理", firstFile.exists())
        assertEquals(secondFile.absolutePath, ledger.findByArticle(1L)!!.filePath)

        // 写 DB 失败：删除新文件，上一版有效快照/行不变
        ledger.failNextUpsert = true
        val failed = files.save(1L, "<p>第三版 不应生效</p>", "标题三", "来源", h3, 300L)
        assertFalse(failed.saved)
        assertTrue(secondFile.isFile)
        assertEquals(secondFile.absolutePath, ledger.findByArticle(1L)!!.filePath)
        assertEquals(h2, ledger.findByArticle(1L)!!.contentHash)
        assertEquals(1, dir.listFiles()!!.count { it.name.startsWith("art_1_") && !it.name.endsWith(".tmp") })
    }

    @Test
    fun fileStoreRejectsLowSpaceOversizeAndDangerousContentKeepingOldSnapshot() {
        val dir = temp.newFolder("snapshots2")
        val ledger = FakeLedger()
        var usable = 100L * 1024 * 1024
        val files = newFiles(dir, ledger, usable = { usable })
        val oldHash = hashOf("<p>安全旧版本</p>")
        val newHash = hashOf("<p>新内容</p>")
        val old = files.save(7L, "<p>安全旧版本</p>", "旧标题", "来源", oldHash, 10L)
        assertTrue(old.saved)
        val oldFile = java.io.File(old.snapshot!!.filePath)

        usable = ArticleSnapshotFiles.MIN_FREE_BYTES - 1
        val noSpace = files.save(7L, "<p>新内容</p>", "新标题", "来源", newHash, 20L)
        assertFalse(noSpace.saved)
        assertTrue(noSpace.reason!!.contains("空间"))
        assertTrue(oldFile.isFile)
        assertEquals(oldHash, ledger.findByArticle(7L)!!.contentHash)

        usable = 100L * 1024 * 1024
        val huge = "<p>" + "A".repeat(2_100_000) + "</p>"
        val tooBig = files.save(7L, huge, "太大", "来源", "huge-hash", 30L)
        assertFalse(tooBig.saved)
        assertTrue(oldFile.isFile)
        assertEquals(oldHash, ledger.findByArticle(7L)!!.contentHash)

        val unsafe = files.save(7L, "<p>不要 javascript:alert(1)</p>", "危险", "来源", "bad-hash", 40L)
        assertFalse(unsafe.saved)
        assertTrue(oldFile.isFile)
        assertEquals(oldHash, ledger.findByArticle(7L)!!.contentHash)
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test
    fun findValidRejectsCorruptOrMissingFileAndHealRemovesOrphanFilesAndMissingRows() {
        val dir = temp.newFolder("snapshots3")
        val ledger = FakeLedger()
        var protected = emptySet<String>()
        val files = newFiles(dir, ledger, protected = { protected })
        val a = files.save(1L, "<p>文章一正文</p>", "标题一", "来源", hashOf("<p>文章一正文</p>"), 1L)
        val b = files.save(2L, "<p>文章二正文</p>", "标题二", "来源", hashOf("<p>文章二正文</p>"), 2L)
        assertTrue(a.saved && b.saved)
        val fileA = java.io.File(a.snapshot!!.filePath)
        val fileB = java.io.File(b.snapshot!!.filePath)
        assertNotNull(files.findValid(1L))
        assertNotNull(files.findValid(2L))
        // 损坏快照（无 #js_content 壳）不可离线回放
        fileA.writeText("garbage not a snapshot")
        assertNull(files.findValid(1L))
        // 物理文件丢失
        assertTrue(fileB.delete())
        assertNull(files.findValid(2L))

        // 孤儿文件 + 受撤销保护文件 + 缺失文件表行
        val orphan = java.io.File(dir, "art_99_orphan.html")
        orphan.writeText("<html>orphan</html>")
        val protectedOrphan = java.io.File(dir, "art_88_protected.html")
        protectedOrphan.writeText("<html>protected</html>")
        protected = setOf(protectedOrphan.absolutePath)
        ledger.upsert(ArticleSnapshot(articleId = 3L, filePath = java.io.File(dir, "missing.html").absolutePath, contentHash = "h3", savedAt = 3L, byteSize = 10L))
        val valid = files.save(4L, "<p>文章四完好正文</p>", "标题四", "来源", hashOf("<p>文章四完好正文</p>"), 4L)
        assertTrue("valid snapshot must save: ${valid.reason}", valid.saved)

        val healed = files.heal()
        assertEquals("unprotected orphan file removed", 1, healed.removedFiles)
        assertEquals("corrupt row + two missing rows removed", 3, healed.removedRows)
        assertFalse(orphan.exists())
        assertTrue("undo-protected file must survive heal", protectedOrphan.exists())
        assertNull("corrupt snapshot row removed", ledger.findByArticle(1L))
        assertNull("row with missing file removed", ledger.findByArticle(2L))
        assertNull("row with missing file removed (third)", ledger.findByArticle(3L))
        assertTrue("row with valid content survives", ledger.findByArticle(4L) != null)
        assertEquals("only rows with existing files remain", 1, ledger.all().size)
        // 清理保护池后，未引用文件可被删除
        protected = emptySet()
        assertTrue(files.deleteFileIfUnreferenced(protectedOrphan.absolutePath))
        assertFalse(protectedOrphan.exists())
    }

    @Test
    fun deleteFileIfUnreferencedHonorsReferencesProtectionAndDirectoryBoundary() {
        val dir = temp.newFolder("snapshots4")
        val ledger = FakeLedger()
        var protected = emptySet<String>()
        val files = newFiles(dir, ledger, protected = { protected })
        val saved = files.save(5L, "<p>正文</p>", "标题", "来源", hashOf("<p>正文</p>"), 5L)
        assertTrue(saved.saved)
        val path = saved.snapshot!!.filePath
        assertFalse("DB referenced file must not be deleted", files.deleteFileIfUnreferenced(path))
        assertTrue(java.io.File(path).isFile)
        ledger.deleteByArticle(5L)
        protected = setOf(path)
        assertFalse("protected file must not be deleted", files.deleteFileIfUnreferenced(path))
        assertTrue(java.io.File(path).isFile)
        protected = emptySet()
        val outside = temp.newFile("outside.html")
        outside.writeText("x")
        assertFalse(files.deleteFileIfUnreferenced(outside.absolutePath))
        assertTrue(outside.isFile)
        assertTrue(files.deleteFileIfUnreferenced(path))
        assertFalse(java.io.File(path).exists())
    }

    @Test
    fun virtualUrlIsExactOfflineDomainAndHttps() {
        assertEquals("https://offline.xinzhishi.local/article/42", ArticleSnapshotStore.virtualUrl(42))
        assertEquals("offline.xinzhishi.local", ArticleSnapshotStore.OFFLINE_HOST)
    }

    @Test
    fun p1_5SanitizerPreservesTableAndInlineTextExactlyLikeJsCanonical() {
        // 在线 JS 实测：连续两格 <td>甲</td><td>乙</td> 规范正文为 "甲乙"（不是 "甲 乙"）
        val tableHtml = ArticleSnapshotSanitizer.sanitize(
            "<table><tr><td>甲</td><td>乙</td></tr></table>", "标题", "来源",
        )!!
        assertEquals("甲乙", ArticleSnapshotSanitizer.canonicalTextFromSnapshotHtml(tableHtml))
        assertFalse(tableHtml.contains("甲</td>\n"))
        // 块级标签之间仍按规则产生换行，但不额外插入格式化空白
        val paragraphs = ArticleSnapshotSanitizer.sanitize("<p>甲乙</p><p>丙丁</p>", "标题", "来源")!!
        assertEquals("甲乙\n丙丁", ArticleSnapshotSanitizer.canonicalTextFromSnapshotHtml(paragraphs))
        // 行内 a/mark/span 透明且不产生空格
        val inline = ArticleSnapshotSanitizer.sanitize(
            "<p>甲<a href='https://x.test'>乙</a><mark class='xzs-hl'>丙</mark><span>丁</span></p>", "标题", "来源",
        )!!
        assertEquals("甲乙丙丁", ArticleSnapshotSanitizer.canonicalTextFromSnapshotHtml(inline))
    }

    @Test
    fun p1_5SaveRejectsTextMismatchAndKeepsOldSnapshot() {
        val dir = temp.newFolder("snapshots5")
        val ledger = FakeLedger()
        val files = newFiles(dir, ledger)
        val oldRaw = "<p>旧版安全正文</p>"
        val oldHash = hashOf(oldRaw)
        val old = files.save(1L, oldRaw, "旧标题", "来源", oldHash, 10L)
        assertTrue(old.saved)
        val oldFile = java.io.File(old.snapshot!!.filePath)
        val newRaw = "<p>新版正文内容不同</p>"
        // 传入旧正文哈希（模拟净化改变了文本）：必须拒绝且不落盘、旧快照/旧行保持不变
        val mismatch = files.save(1L, newRaw, "新标题", "来源", oldHash, 20L)
        assertFalse(mismatch.saved)
        assertTrue(mismatch.reason!!.contains("不一致"))
        assertTrue(oldFile.isFile)
        assertEquals(oldHash, files.findValid(1L)!!.contentHash)
        assertEquals(1, dir.listFiles()!!.count { it.name.startsWith("art_1_") && !it.name.endsWith(".tmp") })
        // 错误字节大小导致 contents 截断也拒绝
        val noHash = files.save(1L, newRaw, "新标题", "来源", "", 30L)
        assertFalse(noHash.saved)
        assertTrue(oldFile.isFile)
    }

    @Test
    fun p1_5FindValidRejectsTruncatedOversizeMismatchAndWrongByteSize() {
        val dir = temp.newFolder("snapshots6")
        val ledger = FakeLedger()
        val files = newFiles(dir, ledger)
        val raw = "<p>" + "甲".repeat(1000) + "</p>"
        val saved = files.save(3L, raw, "长文标题", "来源", hashOf(raw), 10L)
        assertTrue(saved.saved)
        val file = java.io.File(saved.snapshot!!.filePath)
        val originalBytes = file.readBytes()
        assertNotNull(files.findValid(3L))
        // 截断到仍保留两个 id、但正文不完整（2596B → 2559B 场景）：字节数不匹配且 HTML 不完整 → 拒绝
        val originalText = String(originalBytes, Charsets.UTF_8)
        val truncatedText = originalText.substring(
            0,
            (originalText.indexOf("id=\"js_content\"") + 80).coerceAtMost(originalText.length - 20),
        )
        val truncated = truncatedText.toByteArray(Charsets.UTF_8)
        assertTrue(truncatedText.contains("id=\"js_content\""))
        assertTrue(truncatedText.contains("id=\"xzs-snap-title\""))
        file.writeBytes(truncated)
        assertNull("truncated snapshot must be rejected", files.findValid(3L))
        // 恢复原文件后再次有效
        file.writeBytes(originalBytes)
        assertNotNull(files.findValid(3L))
        // 同字节长度但内容对应不上（正文被替换）：哈希不匹配 → 拒绝
        val replaced = String(originalBytes, Charsets.UTF_8).replace("甲甲甲甲甲", "乙乙乙乙乙")
        file.writeText(replaced, Charsets.UTF_8)
        assertEquals(originalBytes.size.toLong(), file.length())
        assertNull("content hash mismatch must be rejected", files.findValid(3L))
        // 登记行 byte_size 被改错：即使文件本身合法也拒绝
        file.writeBytes(originalBytes)
        val row = ledger.findByArticle(3L)!!
        ledger.rows[3L] = row.copy(byteSize = row.byteSize + 1)
        assertNull("byte_size mismatch must be rejected", files.findValid(3L))
    }

    @Test
    fun p1_4SaveAndHealShareMutexSoNewFileCannotBeDeletedBeforeRegistration() {
        val dir = temp.newFolder("snapshots7")
        val ledger = FakeLedger()
        val files = newFiles(dir, ledger)
        val v1Raw = "<p>并发旧版正文</p>"
        val v1 = files.save(1L, v1Raw, "标题一", "来源", hashOf(v1Raw), 10L)
        assertTrue(v1.saved)
        val oldFile = java.io.File(v1.snapshot!!.filePath)

        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        ledger.upsertEntered = entered
        ledger.upsertRelease = release
        val v2Raw = "<p>并发新版正文</p>"
        val v2Hash = hashOf(v2Raw)
        var saveOutcome: SnapshotSaveOutcome? = null
        val saveThread = Thread {
            saveOutcome = files.save(1L, v2Raw, "标题二", "来源", v2Hash, 20L)
        }
        saveThread.start()
        assertTrue("save should pause inside upsert", entered.await(3, TimeUnit.SECONDS))
        var healOutcome: SnapshotHealOutcome? = null
        val healThread = Thread { healOutcome = files.heal() }
        healThread.start()
        // 若清理不共用互斥边界，此时会在新文件已 rename、尚未登记时把它删掉
        Thread.sleep(150)
        assertTrue("heal must block until save finishes registration", healThread.isAlive)
        release.countDown()
        saveThread.join(5000)
        healThread.join(5000)
        assertTrue("save must succeed", saveOutcome?.saved == true)
        assertNotNull("heal must complete", healOutcome)
        val valid = files.findValid(1L)
        assertNotNull("both new file and registration must exist after race", valid)
        assertEquals(v2Hash, valid!!.contentHash)
        assertTrue(java.io.File(valid.filePath).isFile)
        assertFalse("old version cleaned after DB switch", oldFile.exists())
        assertEquals(0, healOutcome!!.removedRows)
        assertEquals(0, healOutcome!!.removedFiles)
    }
}

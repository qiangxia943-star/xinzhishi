package com.xinzhishi.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.jsoup.Jsoup
import org.jsoup.nodes.Comment
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.nodes.Entities
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/** 未定位时保留任一现有锚点的对照版本，供后续重试及重开比对。 */
object SnapshotRetentionPolicy {
    fun preserve(
        snapshotHash: String?, currentHash: String, annotations: List<ArticleAnnotation>, unresolvedCount: Int,
    ): Boolean = unresolvedCount > 0 && !snapshotHash.isNullOrBlank() && snapshotHash != currentHash &&
        annotations.any { it.contentHash == snapshotHash }
}

data class SnapshotSaveOutcome(
    val saved: Boolean,
    val reason: String? = null,
    val snapshot: ArticleSnapshot? = null,
)

data class SnapshotHealOutcome(
    val removedFiles: Int = 0,
    val removedRows: Int = 0,
)

/** 离线快照元数据持久化抽象（Android SQLite 与 JVM 测试内存/数据库实现共用）。 */
interface SnapshotLedger {
    fun findByArticle(articleId: Long): ArticleSnapshot?
    fun all(): List<ArticleSnapshot>
    fun upsert(snapshot: ArticleSnapshot)
    fun deleteByArticle(articleId: Long)
}

/**
 * 离线正文净化器（Jsoup 1.18.1 白名单）：
 * - 只保留语义排版标签；彻底移除脚本/iframe/表单/媒体/样式/事件/危险协议；
 * - 原 `<img>` 替换为无文本空占位 `<span class="xzs-offline-img" ...>`（不扰动规范正文坐标）；
 * - `<a>` 去标签仅保留文字（无 href）；标题与元信息位于 `#js_content` 外；
 * - 二次安全扫描命中直接拒绝；结果 UTF-8 字节超过 2 MB 拒绝。
 */
object ArticleSnapshotSanitizer {
    const val MAX_SNAPSHOT_BYTES = 2 * 1024 * 1024

    val ALLOWED_TAGS: Set<String> = setOf(
        "article", "section", "div", "p", "br", "hr",
        "h1", "h2", "h3", "h4", "h5", "h6",
        "span", "strong", "b", "em", "i", "u", "s", "del", "sub", "sup",
        "blockquote", "pre", "code", "ul", "ol", "li",
        "table", "thead", "tbody", "tfoot", "tr", "th", "td",
        "figure", "figcaption",
    )

    val REMOVE_TAGS: Set<String> = setOf(
        "script", "noscript", "iframe", "object", "embed", "form", "input",
        "meta", "link", "style", "svg", "video", "audio", "canvas",
        "template", "math", "textarea", "select", "button",
        "mp-common-profile", "mp-common-videosnap", "mp-style-type",
    )

    private val FORBIDDEN_PATTERNS = listOf(
        Regex("(?i)<\\s*script"),
        Regex("(?i)<\\s*iframe"),
        Regex("(?i)<\\s*object"),
        Regex("(?i)<\\s*embed"),
        Regex("(?i)\\son[a-z]+\\s*="),
        Regex("(?i)javascript:"),
        Regex("(?i)@import"),
        Regex("(?i)url\\("),
    )

    private val HIDDEN_STYLE = Regex("(?i)(display\\s*:\\s*none|visibility\\s*:\\s*hidden)")

    private val SNAPSHOT_CSS = """
html, body { margin: 0; padding: 0; }
body {
  background: #F5F6F8;
  color: #10151C;
  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Noto Sans CJK SC", "Microsoft YaHei", sans-serif;
  line-height: 1.85;
  font-size: 16px;
  word-break: break-word;
}
.xzs-snap-header { padding: 20px 16px 12px; border-bottom: 1px solid rgba(16, 21, 28, 0.12); }
#xzs-snap-title { margin: 0 0 8px; font-size: 22px; line-height: 1.4; font-weight: 700; }
.xzs-snap-meta { font-size: 12px; color: #576270; }
#js_content { padding: 16px 16px 40px; font-size: 16px; line-height: 1.85; }
#js_content p { margin: 0 0 14px; }
#js_content h1, #js_content h2, #js_content h3, #js_content h4, #js_content h5, #js_content h6 {
  margin: 20px 0 10px; line-height: 1.4;
}
#js_content blockquote {
  margin: 12px 0; padding: 8px 12px; border-left: 3px solid #0B5F57;
  background: #EDF0F4; color: #3A434F;
}
#js_content pre {
  margin: 12px 0; padding: 12px; overflow-x: auto; border-radius: 4px;
  background: #EDF0F4; font-size: 13px; line-height: 1.6;
}
#js_content code { font-family: monospace; }
#js_content table { width: 100%; border-collapse: collapse; margin: 12px 0; font-size: 14px; }
#js_content th, #js_content td { border: 1px solid #C7CED8; padding: 6px 8px; text-align: left; }
#js_content img { max-width: 100%; height: auto; }
.xzs-offline-img {
  display: inline-block; width: 100%; min-height: 72px; box-sizing: border-box;
  border: 1px dashed #AAB4C0; border-radius: 4px; background: #EDF0F4;
  vertical-align: middle;
}
html.xzs-dark body { background: #0C0D10; color: #E6E9EE; }
html.xzs-dark .xzs-snap-header { border-bottom-color: rgba(242, 244, 247, 0.12); }
html.xzs-dark .xzs-snap-meta { color: #8D97A6; }
html.xzs-dark #js_content blockquote { background: #16181D; color: #B9C2CE; border-left-color: #3FD9C6; }
html.xzs-dark #js_content pre { background: #16181D; color: #E6E9EE; }
html.xzs-dark #js_content th, html.xzs-dark #js_content td { border-color: #3A434F; }
html.xzs-dark .xzs-offline-img { border-color: #3A434F; background: #16181D; }
    """.trimIndent()

    private const val CSP =
        "default-src 'none'; style-src 'unsafe-inline'; img-src data:; connect-src 'none'; frame-src 'none';"

    /** 生成净化后的完整离线 HTML；不合法/超 2MB 返回 null（绝不覆盖旧快照）。 */
    fun sanitize(rawInnerHtml: String, title: String, source: String): String? {
        val clean = cleanContent(rawInnerHtml)
        if (scanForbidden(clean)) return null
        val safeTitle = HtmlSafety.escape(title.trim().ifBlank { "微信公众号文章" })
        val safeSource = HtmlSafety.escape(source.trim().ifBlank { "mp.weixin.qq.com" })
        val html = buildString(clean.length + 4096) {
            append("<!doctype html><html lang=\"zh-CN\"><head>\n")
            append("<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">\n")
            append("<meta http-equiv=\"Content-Security-Policy\" content=\"").append(CSP).append("\">\n")
            append("<style>\n").append(SNAPSHOT_CSS).append("\n</style>\n")
            append("</head><body>\n")
            append("<header class=\"xzs-snap-header\"><h1 id=\"xzs-snap-title\">")
                .append(safeTitle).append("</h1><div class=\"xzs-snap-meta\">")
                .append(safeSource).append("</div></header>\n")
            append("<div id=\"js_content\" class=\"rich_media_content\">")
                .append(clean).append("</div>\n</body></html>")
        }
        if (scanForbidden(html)) return null
        if (html.toByteArray(Charsets.UTF_8).size > MAX_SNAPSHOT_BYTES) return null
        return html
    }

    fun cleanContent(rawInnerHtml: String): String {
        val doc = Jsoup.parseBodyFragment(rawInnerHtml)
        // 关闭美化缩进：Jsoup 默认 prettyPrint 会在 <td>/<p> 等标签间插入换行与空格，
        // 而浏览器 DOM 文本节点中并不存在这些空白，回放时会把“甲乙”变成“甲 乙”。
        doc.outputSettings()
            .prettyPrint(false)
            .escapeMode(Entities.EscapeMode.base)
            .charset(Charsets.UTF_8)
        val body = doc.body()
        val children = body.childNodes().toList()
        for (node in children) cleanNode(node)
        return body.html()
    }

    private val EXCLUDED_FOR_TEXT = setOf(
        "script", "style", "noscript", "template", "svg", "math", "iframe", "object", "embed",
        "textarea", "input", "select", "button", "canvas", "video", "audio",
        "mp-common-profile", "mp-common-videosnap", "mp-style-type",
    )

    private val BLOCK_FOR_TEXT = setOf(
        "p", "h1", "h2", "h3", "h4", "h5", "h6", "li", "blockquote",
        "div", "section", "tr", "pre", "figcaption",
    )

    /**
     * 以与 JS `buildDoc()` 完全一致的规则提取规范正文：块级/BR 产生 `\n`，排除隐藏子树，
     * 文本逐字保留后统一走 `HighlightAnchorEngine.canonicalText`。用于离线快照落盘/读取时
     * 校验“净化没有改变文本”，以及导出时对离线正文重新定位批注。
     */
    fun canonicalTextFromSnapshotHtml(html: String): String? {
        val doc = try {
            Jsoup.parse(html)
        } catch (_: Exception) {
            return null
        }
        val root = doc.selectFirst("#js_content") ?: return null
        return canonicalTextFromContentElement(root)
    }

    fun canonicalTextFromContentElement(root: Element): String {
        val sb = StringBuilder()
        fun visit(node: Node) {
            when (node) {
                is TextNode -> sb.append(node.wholeText)
                is Element -> {
                    val tag = node.tagName().lowercase()
                    if (tag in EXCLUDED_FOR_TEXT) return
                    if (node.hasAttr("hidden") ||
                        node.attr("aria-hidden").equals("true", ignoreCase = true) ||
                        node.hasAttr("data-xzs-ui") ||
                        HIDDEN_STYLE.containsMatchIn(node.attr("style"))
                    ) {
                        return
                    }
                    if (tag == "br") {
                        sb.append('\n')
                        return
                    }
                    val block = tag in BLOCK_FOR_TEXT
                    if (block) sb.append('\n')
                    for (child in node.childNodes()) visit(child)
                    if (block) sb.append('\n')
                }
                else -> Unit
            }
        }
        for (child in root.childNodes()) visit(child)
        return HighlightAnchorEngine.canonicalText(sb.toString())
    }

    private fun cleanNode(node: Node) {
        when (node) {
            is Comment -> node.remove()
            is TextNode -> Unit
            is Element -> {
                val tag = node.tagName().lowercase()
                if (tag in REMOVE_TAGS ||
                    node.hasAttr("hidden") ||
                    node.attr("aria-hidden").equals("true", ignoreCase = true) ||
                    node.hasAttr("data-xzs-ui") ||
                    HIDDEN_STYLE.containsMatchIn(node.attr("style"))
                ) {
                    node.remove()
                    return
                }
                if (tag == "img") {
                    val placeholder = Element("span")
                        .attr("class", "xzs-offline-img")
                        .attr("role", "img")
                        .attr("aria-label", "图片（离线不可见）")
                    node.replaceWith(placeholder)
                    return
                }
                if (tag == "a" || (tag == "mark" && node.hasClass("xzs-hl"))) {
                    val kids = node.childNodes().toList()
                    for (child in kids) cleanNode(child)
                    node.unwrap()
                    return
                }
                if (tag in ALLOWED_TAGS) {
                    val colspan = if (tag == "td" || tag == "th") sanitizeSpan(node.attr("colspan")) else null
                    val rowspan = if (tag == "td" || tag == "th") sanitizeSpan(node.attr("rowspan")) else null
                    node.clearAttributes()
                    if (colspan != null) node.attr("colspan", colspan.toString())
                    if (rowspan != null) node.attr("rowspan", rowspan.toString())
                    val kids = node.childNodes().toList()
                    for (child in kids) cleanNode(child)
                } else {
                    val kids = node.childNodes().toList()
                    for (child in kids) cleanNode(child)
                    node.unwrap()
                }
            }
            else -> node.remove()
        }
    }

    private fun sanitizeSpan(raw: String): Int? {
        val n = raw.trim().toIntOrNull() ?: return null
        return if (n in 1..1000) n else null
    }

    /** 二次安全扫描：命中任一禁用模式即返回 true（调用方直接拒绝，不落盘）。 */
    fun scanForbidden(html: String): Boolean = FORBIDDEN_PATTERNS.any { it.containsMatchIn(html) }
}

/**
 * 安全离线快照文件存储（纯 JVM 可测）：
 * - 清理后字节 ≤ 2 MB 且可用空间 ≥ 8 MB 才写；
 * - 先写 `.tmp` → fd.sync() → 原子 rename → DB upsert → 删除旧文件；中断不破坏上一版；
 * - 撤销保护池内的文件、DB 仍引用的文件绝不删除；`heal()` 清理孤儿文件与缺失文件的表行。
 */
class ArticleSnapshotFiles(
    private val dir: File,
    private val ledger: SnapshotLedger,
    private val usableSpace: () -> Long = { dir.usableSpace },
    private val protectedPaths: () -> Set<String> = { emptySet() },
    private val tokenGenerator: () -> String = { UUID.randomUUID().toString().replace("-", "").take(8) },
) {
    /**
     * 保存、读取、清理、自愈、撤销恢复共用的互斥边界：
     * 保存的 `rename → DB 登记 → 清旧` 与 heal 的 `扫描 → 删除` 不得交错，
     * 避免新文件在登记前被自愈删除而出现“新旧文件都不存在”。
     */
    private val lock = Any()

    fun save(
        articleId: Long,
        rawInnerHtml: String,
        title: String,
        source: String,
        contentHash: String,
        savedAt: Long,
        textRuleVersion: Int = HighlightAnchorEngine.TEXT_RULE_VERSION,
    ): SnapshotSaveOutcome = synchronized(lock) {
        if (articleId <= 0L) return SnapshotSaveOutcome(false, "无效文章")
        if (usableSpace() < MIN_FREE_BYTES) {
            return SnapshotSaveOutcome(false, "存储空间不足，未保存离线正文")
        }
        val html = ArticleSnapshotSanitizer.sanitize(rawInnerHtml, title, source)
            ?: return SnapshotSaveOutcome(false, "离线正文过大或包含不安全内容")
        val bytes = html.toByteArray(Charsets.UTF_8)
        if (bytes.size > ArticleSnapshotSanitizer.MAX_SNAPSHOT_BYTES) {
            return SnapshotSaveOutcome(false, "离线正文超过 2 MB，未保存")
        }
        // 落盘前按与在线 JS 完全相同的规范正文规则复核：净化绝不允许改变任何可见字符/空白语义。
        val snapshotNorm = ArticleSnapshotSanitizer.canonicalTextFromSnapshotHtml(html)
            ?: return SnapshotSaveOutcome(false, "离线正文结构不完整，未保存")
        if (contentHash.isBlank() ||
            HighlightAnchorEngine.contentHash(snapshotNorm) != contentHash
        ) {
            return SnapshotSaveOutcome(false, "离线正文与在线正文不一致，未保存")
        }
        if (!dir.exists() && !dir.mkdirs()) return SnapshotSaveOutcome(false, "无法创建离线正文目录")
        val token = tokenGenerator().filter { it.isLetterOrDigit() }.take(8).ifBlank { "snap0001" }
        val target = File(dir, "art_${articleId}_$token.html")
        val tmp = File(dir, "${target.name}.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            // 用 Files.move(REPLACE_EXISTING) 取代 File.renameTo：后者在 Windows 上会因
            // 目标已存在/句柄未完全释放而偶发失败，导致单测 flaky；Files.move 在无法原子改名时回退 copy+delete。
            try {
                java.nio.file.Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: Exception) {
                if (!tmp.renameTo(target)) {
                    tmp.delete()
                    return SnapshotSaveOutcome(false, "离线正文写入失败")
                }
            }
        } catch (_: Exception) {
            runCatching { tmp.delete() }
            return SnapshotSaveOutcome(false, "离线正文写入失败")
        }
        val previous = ledger.findByArticle(articleId)
        val snapshot = ArticleSnapshot(
            articleId = articleId,
            filePath = target.absolutePath,
            contentHash = contentHash,
            textRuleVersion = textRuleVersion,
            savedAt = savedAt,
            byteSize = bytes.size.toLong(),
        )
        try {
            ledger.upsert(snapshot)
        } catch (_: Exception) {
            runCatching { target.delete() }
            return SnapshotSaveOutcome(false, "离线正文登记失败")
        }
        if (previous != null && previous.filePath != snapshot.filePath) {
            deleteFileIfUnreferenced(previous.filePath)
        }
        return SnapshotSaveOutcome(true, null, snapshot)
    }

    fun findValid(articleId: Long): ArticleSnapshot? = synchronized(lock) {
        val row = ledger.findByArticle(articleId) ?: return null
        if (isValidRow(row)) row else null
    }

    fun metadata(articleId: Long): ArticleSnapshot? = synchronized(lock) {
        ledger.findByArticle(articleId)
    }

    /** 读取校验：字节数一致、完整 UTF-8、HTML 闭合、结构存在且规范正文哈希与登记一致。 */
    private fun isValidRow(row: ArticleSnapshot): Boolean {
        val file = File(row.filePath)
        if (!file.isFile) return false
        val len = file.length()
        if (len <= 0L || len > ArticleSnapshotSanitizer.MAX_SNAPSHOT_BYTES) return false
        if (row.byteSize > 0L && len != row.byteSize) return false
        if (row.contentHash.isBlank()) return false
        return try {
            val bytes = file.readBytes()
            if (row.byteSize > 0L && bytes.size.toLong() != row.byteSize) return false
            val text = BackupValidator.decodeUtf8Strict(bytes)
            if (!text.contains("id=\"js_content\"") || !text.contains("id=\"xzs-snap-title\"")) return false
            if (!text.trimEnd().endsWith("</html>")) return false
            val norm = ArticleSnapshotSanitizer.canonicalTextFromSnapshotHtml(text) ?: return false
            HighlightAnchorEngine.contentHash(norm) == row.contentHash
        } catch (_: Exception) {
            false
        }
    }

    fun restoreRow(snapshot: ArticleSnapshot): Unit = synchronized(lock) {
        ledger.upsert(snapshot)
    }

    /** 删除不再被 DB 行、撤销保护池引用的快照文件（仅限本存储目录内）。 */
    fun deleteFileIfUnreferenced(filePath: String?, pendingPaths: Set<String> = protectedPaths()): Boolean =
        synchronized(lock) {
        if (filePath.isNullOrBlank()) return false
        if (pendingPaths.contains(filePath)) return false
        if (ledger.all().any { it.filePath == filePath }) return false
        val root = canonicalOrNull(dir) ?: return false
        val target = canonicalOrNull(File(filePath)) ?: return false
        if (target.parentFile != root) return false
        if (!target.exists()) return true
        return runCatching { target.delete() }.getOrDefault(false)
        }

    fun deleteAllFiles(): Int = synchronized(lock) {
        if (!dir.exists()) return 0
        var failures = 0
        dir.listFiles()?.forEach { file ->
            if (file.isFile) {
                runCatching { if (file.exists() && !file.delete()) failures++ }.onFailure { failures++ }
            }
        }
        return failures
    }

    /** IO 自愈：清理无 DB 行且不受撤销保护的孤儿文件；清理物理文件已丢失/损坏的表行（不动批注）。 */
    fun heal(): SnapshotHealOutcome = synchronized(lock) {
        var removedFiles = 0
        var removedRows = 0
        val rows = ledger.all()
        val referenced = rows
            .map { canonicalOrNull(File(it.filePath))?.absolutePath ?: it.filePath }
            .toSet()
        val protectedCanonical = protectedPaths().map { canonicalOrNull(File(it))?.absolutePath ?: it }.toSet()
        if (dir.exists()) {
            dir.listFiles()?.forEach { file ->
                if (!file.isFile) return@forEach
                val canonical = canonicalOrNull(file)?.absolutePath ?: file.absolutePath
                // 删除前在锁内复查最新 DB 引用与撤销保护池。
                val stillReferenced = ledger.all().any {
                    (canonicalOrNull(File(it.filePath))?.absolutePath ?: it.filePath) == canonical
                }
                val stillProtected = protectedPaths().any {
                    (canonicalOrNull(File(it))?.absolutePath ?: it) == canonical
                }
                if (!stillReferenced && !stillProtected && canonical !in referenced && canonical !in protectedCanonical) {
                    if (runCatching { file.delete() }.getOrDefault(false)) removedFiles++
                }
            }
        }
        for (row in rows) {
            if (!isValidRow(row)) {
                ledger.deleteByArticle(row.articleId)
                removedRows++
            }
        }
        return SnapshotHealOutcome(removedFiles, removedRows)
    }

    private fun canonicalOrNull(file: File): File? = try {
        file.canonicalFile
    } catch (_: Exception) {
        null
    }

    companion object {
        const val MIN_FREE_BYTES = 8L * 1024 * 1024
    }
}

/** Android SQLite 账本实现（article_snapshots 表）。 */
private class SqliteSnapshotLedger(private val helper: AppDatabase) : SnapshotLedger {
    private val db: SQLiteDatabase get() = helper.writableDatabase

    override fun findByArticle(articleId: Long): ArticleSnapshot? {
        db.rawQuery(
            "SELECT article_id, file_path, content_hash, text_rule_version, saved_at, byte_size " +
                "FROM article_snapshots WHERE article_id = ? LIMIT 1",
            arrayOf(articleId.toString()),
        ).use { c ->
            if (c.moveToFirst()) return c.toSnapshot()
        }
        return null
    }

    override fun all(): List<ArticleSnapshot> {
        val out = ArrayList<ArticleSnapshot>()
        db.rawQuery(
            "SELECT article_id, file_path, content_hash, text_rule_version, saved_at, byte_size FROM article_snapshots",
            null,
        ).use { c ->
            while (c.moveToNext()) out.add(c.toSnapshot())
        }
        return out
    }

    override fun upsert(snapshot: ArticleSnapshot) {
        val values = ContentValues().apply {
            put("article_id", snapshot.articleId)
            put("file_path", snapshot.filePath)
            put("content_hash", snapshot.contentHash)
            put("text_rule_version", snapshot.textRuleVersion)
            put("saved_at", snapshot.savedAt)
            put("byte_size", snapshot.byteSize)
        }
        db.insertWithOnConflict("article_snapshots", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun deleteByArticle(articleId: Long) {
        db.delete("article_snapshots", "article_id = ?", arrayOf(articleId.toString()))
    }

    private fun android.database.Cursor.toSnapshot(): ArticleSnapshot = ArticleSnapshot(
        articleId = getLong(0),
        filePath = getString(1),
        contentHash = getString(2),
        textRuleVersion = getInt(3),
        savedAt = getLong(4),
        byteSize = getLong(5),
    )
}

/** 仓储统一入口：Android Context/DB 与纯文件存储组合。 */
class ArticleSnapshotStore(
    context: Context,
    private val helper: AppDatabase = AppDatabase(context),
    protectedPaths: () -> Set<String> = { emptySet() },
) {
    private val filesDir = File(context.applicationContext.filesDir, DIR_NAME)
    private val files = ArticleSnapshotFiles(
        dir = filesDir,
        ledger = SqliteSnapshotLedger(helper),
        usableSpace = { context.applicationContext.filesDir.usableSpace },
        protectedPaths = protectedPaths,
    )

    fun save(
        articleId: Long,
        rawInnerHtml: String,
        title: String,
        source: String,
        contentHash: String,
        savedAt: Long = System.currentTimeMillis(),
        textRuleVersion: Int = HighlightAnchorEngine.TEXT_RULE_VERSION,
    ): SnapshotSaveOutcome = files.save(
        articleId, rawInnerHtml, title, source, contentHash, savedAt, textRuleVersion,
    )

    fun findValid(articleId: Long): ArticleSnapshot? = files.findValid(articleId)

    fun metadata(articleId: Long): ArticleSnapshot? = files.metadata(articleId)

    fun fileFor(snapshot: ArticleSnapshot): File = File(snapshot.filePath)

    /** 撤销恢复：在文章行恢复后重插 article_snapshots 元数据行。 */
    fun restoreRow(snapshot: ArticleSnapshot) {
        files.restoreRow(snapshot)
    }

    fun cleanupOrphanSnapshot(filePath: String?): Boolean = files.deleteFileIfUnreferenced(filePath)

    fun deleteAllFiles(): Int = files.deleteAllFiles()

    fun heal(): SnapshotHealOutcome = files.heal()

    companion object {
        const val DIR_NAME = "article_snapshots"
        const val OFFLINE_HOST = "offline.xinzhishi.local"

        fun virtualUrl(articleId: Long): String = "https://offline.xinzhishi.local/article/$articleId"
    }
}

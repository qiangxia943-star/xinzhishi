package com.xinzhishi.app.data

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** 导出 JSON 内容校验结果 */
data class BackupValidation(
    val valid: Boolean,
    val error: String? = null,
    val version: Int = 0,
    val articleCount: Int = 0,
    val folderCount: Int = 0,
    val annotationCount: Int = 0,
)

/**
 * 备份导出内容校验（纯 Kotlin 实现，JVM 单元测试可直接运行）：
 * - 内容非空且为严格合法的 JSON（拒绝重复键、截断、尾随字符）；
 * - 顶层为对象，version == 3，exported_at 为数字；
 * - folders/articles/annotations 为数组，字段类型、枚举、偏移、长度严格合法；
 * - 批注 article_url 必须存在于同包 articles[].url（拒绝孤儿），uuid 不得重复。
 */
object BackupValidator {
    const val CURRENT_VERSION = 3
    const val MAX_BACKUP_BYTES = 32 * 1024 * 1024
    const val MAX_QUOTE_LENGTH = 4000
    const val MAX_NOTE_LENGTH = 4000
    const val MAX_CONTEXT_LENGTH = 64
    const val MAX_UUID_LENGTH = 128

    fun validateExport(raw: String?): BackupValidation {
        if (raw.isNullOrBlank()) return BackupValidation(false, "导出内容为空")
        // 导出与导入使用同一边界：32 MiB UTF-8 字节上限（不是字符数），超过明确拒绝。
        if (raw.length > MAX_BACKUP_BYTES || raw.toByteArray(Charsets.UTF_8).size > MAX_BACKUP_BYTES) {
            return BackupValidation(false, "备份文件过大（超过 32 MB）")
        }
        val root = parseRoot(raw) ?: return BackupValidation(false, "不是合法 JSON：格式错误")
        val version = integerNumber(root["version"])
            ?: return BackupValidation(false, if (root["version"] == null) "缺少 version 字段" else "version 字段必须为整数")
        if (version != CURRENT_VERSION) {
            return BackupValidation(false, "备份版本不符合预期（期望 $CURRENT_VERSION，实际 ${root["version"]}）")
        }
        if (root["exported_at"] !is Number) return BackupValidation(false, "缺少 exported_at 数字字段")

        val folders = root["folders"] as? List<*> ?: return BackupValidation(false, "缺少 folders 数组")
        val articles = root["articles"] as? List<*> ?: return BackupValidation(false, "缺少 articles 数组")
        val annotations = root["annotations"] as? List<*>
            ?: return BackupValidation(false, "缺少 annotations 数组")

        validateFolders(folders)?.let { return BackupValidation(false, it) }
        val urls = LinkedHashSet<String>()
        validateArticles(articles, urls, exportStrict = true)?.let { return BackupValidation(false, it) }
        validateAnnotations(annotations, urls, articleTypes(articles))?.let { return BackupValidation(false, it) }

        return BackupValidation(
            valid = true,
            version = version,
            articleCount = articles.size,
            folderCount = folders.size,
            annotationCount = annotations.size,
        )
    }

    /**
     * 导入前校验（兼容无 version = v1 / v1 / v2 / v3）：必须在写入任何数据或变更清空代次之前调用。
     * - 拒绝未来版 >3、非正整数版本、错型、截断、重复键、无效 UTF-8、非法颜色、孤儿与越界；
     * - v1/v2 可缺 annotations（视为空）；v3 必须提供 annotations 数组。
     */
    fun validateImport(raw: String?): BackupValidation {
        if (raw.isNullOrBlank()) return BackupValidation(false, "备份内容为空")
        if (raw.length > MAX_BACKUP_BYTES) return BackupValidation(false, "备份文件过大（超过 32 MB）")
        if (raw.toByteArray(Charsets.UTF_8).size > MAX_BACKUP_BYTES) {
            return BackupValidation(false, "备份文件过大（超过 32 MB）")
        }
        val rootAny = try {
            MiniJson.parse(raw)
        } catch (e: Exception) {
            return BackupValidation(false, "备份文件不是有效的 JSON：${e.message ?: "格式错误"}")
        }
        val root = rootAny as? Map<*, *> ?: return BackupValidation(false, "备份文件顶层不是对象")
        @Suppress("UNCHECKED_CAST")
        val rootMap = root as Map<String, Any?>

        val versionVal = rootMap["version"]
        val version: Int = when (versionVal) {
            null -> 1
            is Number -> integerNumber(versionVal)
                ?: return BackupValidation(false, "version 字段必须为整数")
            else -> return BackupValidation(false, "version 字段必须为数字")
        }
        if (version <= 0) return BackupValidation(false, "version 字段必须为正整数（实际 $version）")
        if (version > CURRENT_VERSION) return BackupValidation(false, "备份版本较新，请先升级 App")

        val foldersAny = rootMap["folders"]
        val folders: List<*> = when (foldersAny) {
            null -> emptyList<Any>()
            is List<*> -> foldersAny
            else -> return BackupValidation(false, "folders 字段必须为数组")
        }
        validateFolders(folders)?.let { return BackupValidation(false, it) }

        val articlesAny = rootMap["articles"] ?: return BackupValidation(false, "备份文件缺少 articles 数据")
        val articles = articlesAny as? List<*> ?: return BackupValidation(false, "articles 字段必须为数组")
        val urls = LinkedHashSet<String>()
        validateArticles(articles, urls, exportStrict = false)?.let { return BackupValidation(false, it) }
        val types = articleTypes(articles)

        val annotationsAny = rootMap["annotations"]
        val annotations: List<*> = when {
            annotationsAny == null -> {
                if (version >= 3) return BackupValidation(false, "备份文件缺少 annotations 数组")
                emptyList<Any>()
            }
            annotationsAny is List<*> -> annotationsAny
            else -> return BackupValidation(false, "annotations 字段必须为数组")
        }
        validateAnnotations(annotations, urls, types)?.let { return BackupValidation(false, it) }

        return BackupValidation(
            valid = true,
            version = version,
            articleCount = articles.size,
            folderCount = folders.size,
            annotationCount = annotations.size,
        )
    }

    private fun parseRoot(raw: String): Map<*, *>? = try {
        MiniJson.parse(raw) as? Map<*, *>
    } catch (_: Exception) {
        null
    }

    private fun validateFolders(folders: List<*>): String? {
        for ((idx, item) in folders.withIndex()) {
            val folder = item as? Map<*, *> ?: return "folders[$idx] 不是对象"
            val name = folder["name"] as? String
            if (name.isNullOrBlank()) return "folders[$idx] 缺少 name 字符串"
        }
        return null
    }

    private fun validateArticles(articles: List<*>, urls: MutableSet<String>, exportStrict: Boolean): String? {
        for ((idx, item) in articles.withIndex()) {
            val a = item as? Map<*, *> ?: return "articles[$idx] 不是对象"
            val url = a["url"] as? String
            if (url.isNullOrBlank()) return "articles[$idx] 缺少 url 字符串"
            urls.add(url)
            if (exportStrict) {
                if (a["title"] !is String) return "articles[$idx] 缺少 title 字符串"
                if (a["summary"] !is String) return "articles[$idx] 缺少 summary 字符串"
                val tags = a["tags"] as? List<*> ?: return "articles[$idx] 缺少 tags 数组"
                if (tags.any { it !is String }) return "articles[$idx] tags 必须为字符串数组"
                if (a["folder_id"] !is Number) return "articles[$idx] 缺少 folder_id 数字字段"
                if (a["created_at"] !is Number) return "articles[$idx] 缺少 created_at 数字字段"
                if (a["is_read"] !is Boolean) return "articles[$idx] 缺少 is_read 布尔字段"
                if (a["is_starred"] !is Boolean) return "articles[$idx] 缺少 is_starred 布尔字段"
            } else {
                for (key in listOf("title", "summary", "account")) {
                    val v = a[key]
                    if (v != null && v !is String) return "articles[$idx] $key 必须为字符串"
                }
                when (val tags = a["tags"]) {
                    null -> Unit
                    is String -> Unit
                    is List<*> -> if (tags.any { it !is String }) {
                        return "articles[$idx] tags 必须为字符串数组"
                    }
                    else -> return "articles[$idx] tags 格式不正确"
                }
                if (a["folder_id"] != null && a["folder_id"] !is Number) {
                    return "articles[$idx] folder_id 必须为数字"
                }
                if (a["created_at"] != null && a["created_at"] !is Number) {
                    return "articles[$idx] created_at 必须为数字"
                }
                if (a["publish_time"] != null && a["publish_time"] !is Number) {
                    return "articles[$idx] publish_time 必须为数字或 null"
                }
                for (key in listOf("is_read", "is_starred")) {
                    val v = a[key]
                    if (v != null && v !is Boolean) return "articles[$idx] $key 必须为布尔值"
                }
                for (key in listOf("item_type", "local_file_path")) {
                    val v = a[key]
                    if (v != null && v !is String) return "articles[$idx] $key 必须为字符串"
                }
                for (key in listOf("progress_percent", "progress_page", "progress_seconds", "last_read_at", "pdf_page_count")) {
                    val v = a[key]
                    if (v != null && v !is Number) return "articles[$idx] $key 必须为数字"
                }
            }
        }
        return null
    }

    /** 备份内每篇文章的声明类型（缺省视为 article，兼容 v1/v2 旧包）。 */
    private fun articleTypes(articles: List<*>): Map<String, String> {
        val out = HashMap<String, String>()
        for (item in articles) {
            val a = item as? Map<*, *> ?: continue
            val url = (a["url"] as? String)?.trim().orEmpty()
            if (url.isEmpty()) continue
            val rawType = (a["item_type"] as? String)?.trim()?.lowercase().orEmpty()
            out[url] = rawType.ifEmpty { ItemType.ARTICLE.key }
        }
        return out
    }

    private fun validateAnnotations(
        annotations: List<*>,
        articleUrls: Set<String>,
        articleTypes: Map<String, String>,
    ): String? {
        val seenUuids = HashSet<String>()
        val countsByArticle = HashMap<String, Int>()
        for ((idx, item) in annotations.withIndex()) {
            val a = item as? Map<*, *> ?: return "annotations[$idx] 不是对象"
            val uuid = a["uuid"] as? String
            if (uuid.isNullOrBlank() || uuid.length > MAX_UUID_LENGTH) {
                return "annotations[$idx] 缺少合法 uuid 字符串"
            }
            if (!seenUuids.add(uuid)) return "annotations[$idx] uuid 重复：$uuid"
            val articleUrl = a["article_url"] as? String
            if (articleUrl.isNullOrBlank()) return "annotations[$idx] 缺少 article_url 字符串"
            if (articleUrl !in articleUrls) return "annotations[$idx] 引用了不存在的文章（孤儿 article_url）"
            val targetType = articleTypes[articleUrl] ?: ItemType.ARTICLE.key
            if (ItemType.fromKey(targetType) != ItemType.ARTICLE) {
                return "annotations[$idx] 引用的不是图文文章（${ItemType.fromKey(targetType).label}不支持划线批注）"
            }
            val count = (countsByArticle[articleUrl] ?: 0) + 1
            if (count > HighlightAnchorEngine.MAX_ANNOTATIONS_PER_ARTICLE) {
                return "annotations[$idx] 所在文章批注超过单篇上限（${HighlightAnchorEngine.MAX_ANNOTATIONS_PER_ARTICLE} 条）"
            }
            countsByArticle[articleUrl] = count
            val quote = a["quote"] as? String
            if (quote.isNullOrBlank() || quote.length > MAX_QUOTE_LENGTH) {
                return "annotations[$idx] quote 长度必须为 1..$MAX_QUOTE_LENGTH"
            }
            val prefix = a["prefix"] as? String
                ?: return "annotations[$idx] 缺少 prefix 字符串"
            val suffix = a["suffix"] as? String
                ?: return "annotations[$idx] 缺少 suffix 字符串"
            if (prefix.length > MAX_CONTEXT_LENGTH) return "annotations[$idx] prefix 超过 $MAX_CONTEXT_LENGTH 字符"
            if (suffix.length > MAX_CONTEXT_LENGTH) return "annotations[$idx] suffix 超过 $MAX_CONTEXT_LENGTH 字符"
            val start = integerNumber(a["start_offset"])
                ?: return "annotations[$idx] start_offset 必须为整数"
            val end = integerNumber(a["end_offset"])
                ?: return "annotations[$idx] end_offset 必须为整数"
            if (!(start == -1 && end == -1) && !(start >= 0 && end > start)) {
                return "annotations[$idx] 偏移非法（必须 start_offset < end_offset 或双 -1）"
            }
            val blockIndex = integerNumber(a["block_index"])
                ?: return "annotations[$idx] block_index 必须为整数"
            if (blockIndex < -1) return "annotations[$idx] block_index 越界"
            val contentHash = a["content_hash"] as? String
                ?: return "annotations[$idx] 缺少 content_hash 字符串"
            if (contentHash.isBlank() || contentHash.length > 128) {
                return "annotations[$idx] content_hash 非法"
            }
            val ruleVersion = integerNumber(a["text_rule_version"])
                ?: return "annotations[$idx] text_rule_version 必须为整数"
            if (ruleVersion < 1) return "annotations[$idx] text_rule_version 必须 ≥ 1"
            val color = a["color"] as? String
                ?: return "annotations[$idx] 缺少 color 字符串"
            if (color !in HighlightColor.KEYS) return "annotations[$idx] 非法颜色：$color"
            val note = a["note"] as? String
                ?: return "annotations[$idx] 缺少 note 字符串"
            if (note.length > MAX_NOTE_LENGTH) return "annotations[$idx] note 超过 $MAX_NOTE_LENGTH 字符"
            val revision = integerNumber(a["revision"])
                ?: return "annotations[$idx] revision 必须为整数"
            if (revision < 1) return "annotations[$idx] revision 必须 ≥ 1"
            val createdAt = longNumber(a["created_at"])
                ?: return "annotations[$idx] created_at 必须为整数"
            val updatedAt = longNumber(a["updated_at"])
                ?: return "annotations[$idx] updated_at 必须为整数"
            if (createdAt < 0 || updatedAt < 0) return "annotations[$idx] 时间戳不得为负"
        }
        return null
    }

    private fun integerNumber(value: Any?): Int? {
        val n = value as? Number ?: return null
        val d = n.toDouble()
        val i = n.toInt()
        return if (d == i.toDouble()) i else null
    }

    private fun longNumber(value: Any?): Long? {
        val n = value as? Number ?: return null
        val d = n.toDouble()
        val l = n.toLong()
        return if (d == l.toDouble()) l else null
    }

    /** 严格 UTF-8 解码（无效字节序列直接拒绝，不做替换字符兜底）。 */
    fun decodeUtf8Strict(bytes: ByteArray): String {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            throw IllegalArgumentException("备份文件编码无效（需 UTF-8）")
        }
    }
}

/** 备份批注输入（已通过校验，保留逻辑身份与锚点字段）。 */
data class BackupAnnotationInput(
    val uuid: String,
    val articleUrl: String,
    val quote: String,
    val prefix: String,
    val suffix: String,
    val startOffset: Int,
    val endOffset: Int,
    val blockIndex: Int,
    val contentHash: String,
    val textRuleVersion: Int,
    val color: String,
    val note: String,
    val revision: Int,
    val createdAt: Long,
    val updatedAt: Long,
) {
    fun toArticleAnnotation(id: Long, articleId: Long): ArticleAnnotation = ArticleAnnotation(
        id = id,
        uuid = uuid,
        articleId = articleId,
        quote = quote,
        prefix = prefix,
        suffix = suffix,
        startOffset = startOffset,
        endOffset = endOffset,
        blockIndex = blockIndex,
        contentHash = contentHash,
        textRuleVersion = textRuleVersion,
        color = color,
        note = note,
        revision = revision,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )
}

data class BackupMergeOutcome(
    val importedArticles: Int,
    val importedFolders: Int,
    val skippedArticles: Int,
    val importedAnnotations: Int,
    val skippedAnnotations: Int,
    val conflictedAnnotations: Int,
)

/**
 * 全库备份合并算法（与 Android 仓储解耦，JVM 真 SQLite/内存网关均可验证）：
 * - 文章按 URL 映射真实 ID（已存在也记录映射，绝不跳过子批注）；
 * - 批注按 article_url + uuid 合并：不存在新增、全字段一致跳过、冲突保留本地并计数；
 * - 由调用方包裹单事务，任何异常回滚整个导入。
 */
interface BackupMergeGateway {
    fun defaultFolderId(): Long
    fun listFolderNames(): Map<String, Long>
    fun insertFolder(name: String, createdAt: Long, sortOrder: Int): Long
    fun findArticleIdByUrl(url: String): Long?
    fun insertArticle(raw: Map<String, Any?>, mappedFolderId: Long, defaultFolderId: Long): Long
    fun findAnnotationByUuid(uuid: String): ArticleAnnotation?
    fun insertAnnotation(articleId: Long, annotation: BackupAnnotationInput): Long
    /** 目标文章当前实际类型（写入前按目标库复核，不信任备份声明）。 */
    fun articleItemType(articleId: Long): String = ItemType.ARTICLE.key
    /** 目标文章当前已存在的批注数量（合并事务内按去重后总量复核 500 上限）。 */
    fun countAnnotations(articleId: Long): Int = 0
}

object BackupMergeEngine {
    fun parseAnnotation(m: Map<*, *>): BackupAnnotationInput = BackupAnnotationInput(
        uuid = m["uuid"] as String,
        articleUrl = m["article_url"] as String,
        quote = m["quote"] as String,
        prefix = m["prefix"] as String,
        suffix = m["suffix"] as String,
        startOffset = (m["start_offset"] as Number).toInt(),
        endOffset = (m["end_offset"] as Number).toInt(),
        blockIndex = (m["block_index"] as Number).toInt(),
        contentHash = m["content_hash"] as String,
        textRuleVersion = (m["text_rule_version"] as Number).toInt(),
        color = m["color"] as String,
        note = m["note"] as String,
        revision = (m["revision"] as Number).toInt(),
        createdAt = (m["created_at"] as Number).toLong(),
        updatedAt = (m["updated_at"] as Number).toLong(),
    )

    fun annotationContentEquals(existing: ArticleAnnotation, incoming: BackupAnnotationInput): Boolean =
        existing.uuid == incoming.uuid &&
            existing.quote == incoming.quote &&
            existing.prefix == incoming.prefix &&
            existing.suffix == incoming.suffix &&
            existing.startOffset == incoming.startOffset &&
            existing.endOffset == incoming.endOffset &&
            existing.contentHash == incoming.contentHash &&
            existing.textRuleVersion == incoming.textRuleVersion &&
            existing.color == incoming.color &&
            existing.note == incoming.note &&
            existing.revision == incoming.revision

    @Suppress("UNCHECKED_CAST")
    fun merge(
        root: Map<String, Any?>,
        gateway: BackupMergeGateway,
        now: Long = System.currentTimeMillis(),
    ): BackupMergeOutcome {
        val foldersArr = root["folders"] as? List<*> ?: emptyList<Any>()
        val articlesArr = root["articles"] as? List<*> ?: error("缺少 articles 数据")
        val annotationsArr = root["annotations"] as? List<*> ?: emptyList<Any>()

        var importedArticles = 0
        var importedFolders = 0
        var skippedArticles = 0
        var importedAnnotations = 0
        var skippedAnnotations = 0
        var conflictedAnnotations = 0

        val defaultId = gateway.defaultFolderId()
        val folderIdByName = gateway.listFolderNames().toMutableMap()
        folderIdByName[DatabaseSchema.DEFAULT_FOLDER_NAME] = defaultId
        val folderMap = mutableMapOf<Long, Long>()

        for (i in foldersArr.indices) {
            val fo = foldersArr[i] as? Map<*, *> ?: continue
            val name = (fo["name"] as? String).orEmpty().trim()
            val oldId = (fo["id"] as? Number)?.toLong() ?: -1L
            if (name.isEmpty()) continue
            if (name == DatabaseSchema.DEFAULT_FOLDER_NAME) {
                if (oldId > 0) folderMap[oldId] = defaultId
                continue
            }
            val existing = folderIdByName[name]
            if (existing != null) {
                if (oldId > 0) folderMap[oldId] = existing
                continue
            }
            val nextOrder = folderIdByName.size + 1
            val createdAt = (fo["created_at"] as? Number)?.toLong() ?: now
            val sortOrder = (fo["sort_order"] as? Number)?.toInt() ?: nextOrder
            val newId = gateway.insertFolder(name, createdAt, sortOrder)
            if (newId > 0) {
                folderIdByName[name] = newId
                if (oldId > 0) folderMap[oldId] = newId
                importedFolders++
            } else {
                val retry = gateway.listFolderNames()[name]
                if (retry != null) {
                    folderIdByName[name] = retry
                    if (oldId > 0) folderMap[oldId] = retry
                }
            }
        }

        val urlToId = LinkedHashMap<String, Long>()
        for (i in articlesArr.indices) {
            val rawAny = articlesArr[i] as? Map<*, *> ?: continue
            val raw = rawAny as? Map<String, Any?> ?: continue
            val url = (raw["url"] as? String).orEmpty().trim()
            if (url.isEmpty()) continue
            val existingId = gateway.findArticleIdByUrl(url)
            if (existingId != null) {
                skippedArticles++
                urlToId[url] = existingId
                continue
            }
            val oldFolder = (raw["folder_id"] as? Number)?.toLong() ?: defaultId
            val folderId = folderMap[oldFolder] ?: defaultId
            val newId = gateway.insertArticle(raw, folderId, defaultId)
            if (newId > 0) {
                importedArticles++
                urlToId[url] = newId
            } else {
                skippedArticles++
                gateway.findArticleIdByUrl(url)?.let { urlToId[url] = it }
            }
        }

        val importedByArticle = HashMap<Long, Int>()
        val baseCountByArticle = HashMap<Long, Int>()
        for (i in annotationsArr.indices) {
            val m = annotationsArr[i] as? Map<*, *> ?: error("annotations[$i] 不是对象")
            val incoming = parseAnnotation(m)
            val targetArticleId = urlToId[incoming.articleUrl]
                ?: throw IllegalArgumentException("批注引用了不存在的文章：${incoming.articleUrl}")
            val existing = gateway.findAnnotationByUuid(incoming.uuid)
            if (existing == null) {
                if (ItemType.fromKey(gateway.articleItemType(targetArticleId)) != ItemType.ARTICLE) {
                    throw IllegalArgumentException("仅图文文章支持划线批注，导入已取消")
                }
                val base = baseCountByArticle.getOrPut(targetArticleId) { gateway.countAnnotations(targetArticleId) }
                val added = importedByArticle[targetArticleId] ?: 0
                if (base + added >= HighlightAnchorEngine.MAX_ANNOTATIONS_PER_ARTICLE) {
                    throw IllegalArgumentException(
                        "单篇划线批注超过上限（${HighlightAnchorEngine.MAX_ANNOTATIONS_PER_ARTICLE} 条），导入已取消",
                    )
                }
                gateway.insertAnnotation(targetArticleId, incoming)
                importedAnnotations++
                importedByArticle[targetArticleId] = added + 1
            } else if (existing.articleId == targetArticleId && annotationContentEquals(existing, incoming)) {
                skippedAnnotations++
            } else {
                // 同一逻辑 UUID 内容冲突或归属文章不同：保留本地，绝不静默覆盖。
                conflictedAnnotations++
            }
        }

        return BackupMergeOutcome(
            importedArticles = importedArticles,
            importedFolders = importedFolders,
            skippedArticles = skippedArticles,
            importedAnnotations = importedAnnotations,
            skippedAnnotations = skippedAnnotations,
            conflictedAnnotations = conflictedAnnotations,
        )
    }
}

/** 严格 JSON 解析器（用于备份校验与合并预检；拒绝重复键、截断、非法转义与控制字符） */
internal object MiniJson {
    fun parse(raw: String): Any? = Parser(raw).parse()

    private class Parser(private val s: String) {
        private var i = 0

        fun parse(): Any? {
            skipWs()
            val v = readValue()
            skipWs()
            if (i != s.length) fail("末尾有多余字符")
            return v
        }

        private fun fail(msg: String): Nothing = throw IllegalArgumentException("$msg（位置 $i）")

        private fun skipWs() {
            while (i < s.length) {
                val c = s[i]
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') i++ else break
            }
        }

        private fun peek(): Char = if (i < s.length) s[i] else fail("意外结束")

        private fun expect(c: Char) {
            if (peek() != c) fail("期望 '$c'")
            i++
        }

        private fun readValue(): Any? {
            if (i >= s.length) fail("意外结束")
            return when (val c = s[i]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                else -> if (c == '-' || c in '0'..'9') readNumber() else fail("非法字符 '$c'")
            }
        }

        private fun readLiteral(word: String, value: Any?): Any? {
            if (!s.startsWith(word, i)) fail("非法字面量")
            i += word.length
            return value
        }

        private fun readObject(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            expect('{')
            skipWs()
            if (peek() == '}') {
                i++
                return map
            }
            while (true) {
                skipWs()
                if (peek() != '"') fail("对象键必须是字符串")
                val key = readString()
                if (map.containsKey(key)) fail("对象存在重复键：$key")
                skipWs()
                expect(':')
                skipWs()
                map[key] = readValue()
                skipWs()
                when (peek()) {
                    ',' -> i++
                    '}' -> {
                        i++
                        return map
                    }
                    else -> fail("对象缺少 ',' 或 '}'")
                }
            }
        }

        private fun readArray(): List<Any?> {
            val list = ArrayList<Any?>()
            expect('[')
            skipWs()
            if (peek() == ']') {
                i++
                return list
            }
            while (true) {
                skipWs()
                list.add(readValue())
                skipWs()
                when (peek()) {
                    ',' -> i++
                    ']' -> {
                        i++
                        return list
                    }
                    else -> fail("数组缺少 ',' 或 ']'")
                }
            }
        }

        private fun readString(): String {
            expect('"')
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) fail("字符串未闭合")
                val c = s[i++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (i >= s.length) fail("转义不完整")
                        when (val e = s[i++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) fail("\\u 转义不完整")
                                val hex = s.substring(i, i + 4)
                                val code = hex.toIntOrNull(16) ?: fail("非法 \\u 转义")
                                sb.append(code.toChar())
                                i += 4
                            }
                            else -> fail("非法转义 '\\$e'")
                        }
                    }
                    c.code < 0x20 -> fail("字符串含未转义控制字符")
                    else -> sb.append(c)
                }
            }
        }

        private fun readNumber(): Any {
            val start = i
            if (peek() == '-') i++
            if (i >= s.length) fail("数字不完整")
            if (s[i] == '0') {
                i++
            } else if (s[i] in '1'..'9') {
                while (i < s.length && s[i] in '0'..'9') i++
            } else {
                fail("非法数字")
            }
            var isFloat = false
            if (i < s.length && s[i] == '.') {
                isFloat = true
                i++
                if (i >= s.length || s[i] !in '0'..'9') fail("小数点后缺少数字")
                while (i < s.length && s[i] in '0'..'9') i++
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                isFloat = true
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                if (i >= s.length || s[i] !in '0'..'9') fail("指数缺少数字")
                while (i < s.length && s[i] in '0'..'9') i++
            }
            val token = s.substring(start, i)
            return if (!isFloat) {
                token.toLongOrNull() ?: token.toDoubleOrNull() ?: fail("非法数字")
            } else {
                token.toDoubleOrNull() ?: fail("非法数字")
            }
        }
    }
}

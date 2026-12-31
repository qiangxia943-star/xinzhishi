package com.xinzhishi.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Log
import com.xinzhishi.app.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class ArticleRepository(context: Context) : RecommendStore {
    companion object {
        private val mutationLock = Any()
        private val writeLock = GuardedMutationLock(mutationLock)

        private data class UndoRecord(val backup: DeletedArticle)

        /** 全局共享的待撤销快照与清空代次（跨 Activity 的 Repository 实例共享） */
        private val undoManager = UndoManager<UndoRecord>()
        private val clearGeneration = ClearGenerationCounter()
        /** P0-3：撤销登记与恢复统一经代次门读写，写入与读取都使用锁内同一份当前代次。 */
        private val undoGate = UndoGenerationGate(undoManager, clearGeneration)
        /** Repository 级应用作用域：清空/导入等 IO 不随页面销毁而取消 */
        private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        /** 每篇文章的阅读进度写入仲裁器：只接受 seq 更大的写入，迟到旧任务回退覆盖被忽略 */
        private val progressArbiters = HashMap<Long, ReadingProgressWriteArbiter>()
        /**
         * 全局单调递增进度写入序号：跨 Activity 实例/多次打开文章持续递增，
         * 避免新阅读页从 1001 重新计数而被上次打开文章的仲裁器误判为过期写入。
         * 起点 1000 高于 Debug E2E 迟到旧任务使用的编号（如 seq=5）。
         */
        private val progressSeqCounter = java.util.concurrent.atomic.AtomicLong(1000L)
        /**
         * 推荐数据代次（进程内单调递增）：每次清空数据时递增；
         * RecommendManager 在发起网络请求前记录该代次，写库时在 mutationLock 锁内校验，
         * 确保清空/删源前发起的旧响应不会写回推荐表或触发外键崩溃。
         */
        private val recommendDataGenerationCounter = AtomicLong(0L)
        internal const val CURRENT_RECOMMENDATION_SQL =
            "SELECT r.*, s.name AS source_name, s.type AS source_type " +
                "FROM recommendations r JOIN feed_sources s ON s.id = r.source_id " +
                "WHERE r.id = ? AND r.url = ? AND r.source_id = ? LIMIT 1"

        fun nextProgressSeq(): Long = progressSeqCounter.incrementAndGet()

        /** 清空代次：仅在清空事务成功后递增，用于取消旧代次在途收藏与旧撤销 */
        fun currentDataVersion(): Long = clearGeneration.current()

        private fun <T> locked(block: () -> T): T = writeLock.locked(block)

        /** P1-9：取仓库锁后、DB 写入前复核调用方传入的动作/导航代次闸门。 */
        private fun <T> lockedGuarded(
            guard: (() -> String?)?,
            denied: (String) -> T,
            block: () -> T,
        ): T = writeLock.locked(guard, denied, block)

        @Volatile
        private var sharedHelper: AppDatabase? = null
        private val healStarted = java.util.concurrent.atomic.AtomicBoolean(false)

        private fun helperFor(context: Context): AppDatabase {
            sharedHelper?.let { return it }
            synchronized(ArticleRepository::class.java) {
                sharedHelper?.let { return it }
                val created = AppDatabase(context.applicationContext)
                sharedHelper = created
                return created
            }
        }

        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }

        /** articles 统一查询列（含 DB v5 新增字段；顺序与 toArticle 对应） */
        private const val ARTICLE_COLUMNS =
            "id, url, title, account, publish_time, cover_path, summary, tags, folder_id, created_at, " +
                "is_read, is_starred, item_type, local_file_path, progress_percent, progress_page, progress_seconds, last_read_at"
        private const val ANNOTATION_COLUMNS =
            "id, uuid, article_id, quote, prefix, suffix, start_offset, end_offset, block_index, " +
                "content_hash, text_rule_version, color, note, revision, created_at, updated_at"
    }

    private val appContext = context.applicationContext
    // PSS 修复：SQLiteOpenHelper 进程内共享单例，避免每次进入阅读页新建连接池导致退出后内存持续增长。
    private val helper = helperFor(context)
    private val snapshotStore = ArticleSnapshotStore(appContext, helper) {
        undoGate.pending().mapNotNull { it.backup.snapshot?.filePath }.toSet()
    }
    private val settingsStore = SettingsStore(appContext)
    private val db get() = helper.writableDatabase

    init {
        // 启动自愈：清理无 DB 引用的孤儿快照文件与物理文件已失踪的表行（不动批注）
        // 必须与保存/替换/删除共用同一 mutex（locked），避免在 rename 与 DB 登记之间误删新文件。
        // 每进程只执行一次：避免每次打开阅读页都触发 IO 扫描与锁竞争（冷/暖开首屏延迟根因之一）。
        if (healStarted.compareAndSet(false, true)) {
            appScope.launch { locked { runCatching { snapshotStore.heal() } } }
        }
    }

    private val client: OkHttpClient get() = sharedClient
    private val summarizer = AiSummarizer(client)
    private val recommendPrefs = RecommendSettingsStore(appContext)
    private val coversDir: File
        get() = File(appContext.filesDir, "covers").apply { if (!exists()) mkdirs() }
    private val documentsDir: File
        get() = File(appContext.filesDir, "documents").apply { if (!exists()) mkdirs() }
    private val metaDir: File
        get() = File(appContext.filesDir, "document_meta")

    fun loadAiConfig(): AiConfig = settingsStore.loadAiConfig()
    fun saveAiConfig(config: AiConfig) = settingsStore.saveAiConfig(config)
    fun aiStorageError(): String? = settingsStore.lastError()
    fun newReadingAidManager(): ReadingAidManager = ReadingAidManager(this, client)

    suspend fun fetchAvailableModels(baseUrl: String, apiKey: String): ModelListResult = withContext(Dispatchers.IO) {
        val base = baseUrl.trim()
        if (base.isEmpty()) return@withContext ModelListResult(error = "请先填写 Base URL")
        val urlCheck = AiEndpointPolicy.validateBaseUrl(base, debugBuild = BuildConfig.DEBUG)
        AiEndpointPolicy.errorMessage(urlCheck)?.let { return@withContext ModelListResult(error = it) }
        if (!base.startsWith("http://", true) && !base.startsWith("https://", true)) {
            return@withContext ModelListResult(error = "Base URL 需以 https:// 开头（仅受控本地调试允许 http://）")
        }
        val candidates = AiApi.modelEndpointCandidates(base)
        if (candidates.isEmpty()) return@withContext ModelListResult(error = "Base URL 无效")
        val fetcher = client.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()
        var lastError: String? = null
        for (url in candidates) {
            var tryNext = false
            try {
                val builder = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("User-Agent", "XinZhiShi/1.0")
                if (apiKey.isNotBlank()) {
                    builder.header("Authorization", "Bearer ${apiKey.trim()}")
                }
                fetcher.newCall(builder.get().build()).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        val ids = AiApi.parseModelIds(text)
                        if (ids.isNotEmpty()) return@withContext ModelListResult(models = ids)
                        lastError = "上游返回成功，但没有解析到模型列表"
                    } else {
                        when (resp.code) {
                            404 -> {
                                if (url != candidates.last()) {
                                    tryNext = true
                                }
                                lastError = "上游未提供 /models 接口（HTTP 404），可手动输入模型名"
                            }
                            401, 403 -> lastError = "API Key 无效或无权限（HTTP ${resp.code}）"
                            429 -> lastError = "请求过于频繁，请稍后再试（HTTP 429）"
                            else -> lastError = "获取模型列表失败：${AiErrorMapper.httpMessage(resp.code)}"
                        }
                    }
                }
            } catch (e: Exception) {
                lastError = "获取模型列表失败：${AiErrorMapper.networkMessage(e)}"
            }
            if (!tryNext) break
        }
        ModelListResult(error = lastError ?: "获取模型列表失败")
    }

    fun listFolders(): List<Folder> {
        val out = mutableListOf<Folder>()
        db.rawQuery(
            "SELECT id, name, created_at, sort_order FROM folders " +
                "ORDER BY CASE WHEN name = ? THEN 0 ELSE 1 END, sort_order ASC, id ASC",
            arrayOf(AppDatabase.DEFAULT_FOLDER_NAME)
        ).use { c ->
            while (c.moveToNext()) {
                out.add(Folder(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3)))
            }
        }
        return out
    }

    fun listArticles(
        folderId: Long?,
        query: String = "",
        filter: ArticleFilter = ArticleFilter.ALL,
    ): List<Article> {
        val out = mutableListOf<Article>()
        val where = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (folderId != null) {
            where.add("folder_id = ?")
            args.add(folderId.toString())
        }
        when (filter) {
            ArticleFilter.UNREAD -> where.add("is_read = 0")
            ArticleFilter.STARRED -> where.add("is_starred = 1")
            ArticleFilter.ALL -> Unit
        }
        val q = query.trim()
        if (q.isNotEmpty()) {
            val escaped = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            val like = "%$escaped%"
            where.add(
                "(title LIKE ? ESCAPE '\\' OR account LIKE ? ESCAPE '\\' OR summary LIKE ? ESCAPE '\\' OR tags LIKE ? ESCAPE '\\' " +
                    "OR EXISTS (SELECT 1 FROM annotations a WHERE a.article_id = articles.id " +
                    "AND (a.quote LIKE ? ESCAPE '\\' OR a.note LIKE ? ESCAPE '\\')))"
            )
            repeat(6) { args.add(like) }
        }
        val sql = "SELECT $ARTICLE_COLUMNS " +
            "FROM articles" +
            (if (where.isEmpty()) "" else " WHERE " + where.joinToString(" AND ")) +
            " ORDER BY created_at DESC, id DESC"
        db.rawQuery(sql, if (args.isEmpty()) null else args.toTypedArray()).use { c ->
            while (c.moveToNext()) out.add(c.toArticle())
        }
        return out
    }

    fun findByUrl(url: String): Article? {
        db.rawQuery(
            "SELECT $ARTICLE_COLUMNS " +
                "FROM articles WHERE url = ? LIMIT 1",
            arrayOf(url)
        ).use { c ->
            if (c.moveToFirst()) return c.toArticle()
        }
        return null
    }

    fun getCounts(): LibraryCounts {
        var total = 0
        var unread = 0
        var starred = 0
        val folderCounts = mutableMapOf<Long, Int>()
        db.rawQuery(
            "SELECT folder_id, COUNT(*), " +
                "COALESCE(SUM(CASE WHEN is_read = 0 THEN 1 ELSE 0 END), 0), " +
                "COALESCE(SUM(CASE WHEN is_starred = 1 THEN 1 ELSE 0 END), 0) " +
                "FROM articles GROUP BY folder_id",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val folderId = c.getLong(0)
                val count = c.getInt(1)
                folderCounts[folderId] = count
                total += count
                unread += c.getInt(2)
                starred += c.getInt(3)
            }
        }
        return LibraryCounts(total = total, unread = unread, starred = starred, folderCounts = folderCounts)
    }

    fun getStats(): LibraryStats {
        val counts = getCounts()
        val folderCount = listFolders().size
        val covers = coversDir.listFiles()?.filter { it.isFile } ?: emptyList()
        val dbFile = appContext.getDatabasePath(AppDatabase.DB_NAME)
        val dbBytes = listOf(dbFile, File(dbFile.path + "-wal"), File(dbFile.path + "-shm"))
            .sumOf { if (it.exists()) it.length() else 0L }
        val readingAidCount = countRows(DatabaseSchema.TABLE_READING_AIDS)
        val summaryCount = countRows(DatabaseSchema.TABLE_SUMMARIES)
        val annotationCount = countRows(DatabaseSchema.TABLE_ANNOTATIONS)
        return LibraryStats(
            totalArticles = counts.total,
            unreadArticles = counts.unread,
            readArticles = counts.total - counts.unread,
            starredArticles = counts.starred,
            folders = folderCount,
            coverFiles = covers.size,
            coverBytes = covers.sumOf { it.length() },
            databaseBytes = dbBytes,
            readingAids = readingAidCount,
            summaries = summaryCount,
            annotations = annotationCount,
        )
    }

    private fun countRows(table: String): Int {
        return try {
            db.rawQuery("SELECT COUNT(*) FROM $table", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        } catch (_: Exception) {
            0
        }
    }

    fun findById(id: Long): Article? {
        db.rawQuery(
            "SELECT $ARTICLE_COLUMNS " +
                "FROM articles WHERE id = ? LIMIT 1",
            arrayOf(id.toString())
        ).use { c ->
            if (c.moveToFirst()) return c.toArticle()
        }
        return null
    }

    // ---------------------------------------------------------------------
    // DB v9：划线高亮与批注（全部写操作在 mutationLock 内校验清空代次）
    // ---------------------------------------------------------------------

    private fun Cursor.toAnnotation(): ArticleAnnotation = ArticleAnnotation(
        id = getLong(0),
        uuid = getString(1),
        articleId = getLong(2),
        quote = getString(3),
        prefix = getString(4).orEmpty(),
        suffix = getString(5).orEmpty(),
        startOffset = getInt(6),
        endOffset = getInt(7),
        blockIndex = getInt(8),
        contentHash = getString(9).orEmpty(),
        textRuleVersion = getInt(10),
        color = getString(11).orEmpty(),
        note = getString(12).orEmpty(),
        revision = getInt(13),
        createdAt = getLong(14),
        updatedAt = getLong(15),
    )

    private fun queryAnnotationsLocked(articleId: Long): List<ArticleAnnotation> {
        val out = ArrayList<ArticleAnnotation>()
        db.rawQuery(
            "SELECT $ANNOTATION_COLUMNS FROM annotations WHERE article_id = ? " +
                "ORDER BY created_at ASC, id ASC",
            arrayOf(articleId.toString()),
        ).use { c ->
            while (c.moveToNext()) out.add(c.toAnnotation())
        }
        return out
    }

    private fun queryAnnotationByIdLocked(id: Long): ArticleAnnotation? {
        db.rawQuery(
            "SELECT $ANNOTATION_COLUMNS FROM annotations WHERE id = ? LIMIT 1",
            arrayOf(id.toString()),
        ).use { c ->
            if (c.moveToFirst()) return c.toAnnotation()
        }
        return null
    }

    private fun queryAnnotationByUuidLocked(uuid: String): ArticleAnnotation? {
        db.rawQuery(
            "SELECT $ANNOTATION_COLUMNS FROM annotations WHERE uuid = ? LIMIT 1",
            arrayOf(uuid),
        ).use { c ->
            if (c.moveToFirst()) return c.toAnnotation()
        }
        return null
    }

    fun listAnnotations(articleId: Long): List<ArticleAnnotation> = locked {
        queryAnnotationsLocked(articleId)
    }

    fun listAnnotationsForArticles(articleIds: Collection<Long>): Map<Long, List<ArticleAnnotation>> {
        val ids = articleIds.distinct()
        if (ids.isEmpty()) return emptyMap()
        return locked {
            val grouped = LinkedHashMap<Long, MutableList<ArticleAnnotation>>()
            for (id in ids) grouped[id] = ArrayList()
            for (chunk in ids.chunked(400)) {
                val placeholders = chunk.joinToString(",") { "?" }
                db.rawQuery(
                    "SELECT $ANNOTATION_COLUMNS FROM annotations WHERE article_id IN ($placeholders) " +
                        "ORDER BY article_id ASC, created_at ASC, id ASC",
                    chunk.map { it.toString() }.toTypedArray(),
                ).use { c ->
                    while (c.moveToNext()) {
                        val row = c.toAnnotation()
                        grouped.getOrPut(row.articleId) { ArrayList() }.add(row)
                    }
                }
            }
            grouped.mapValues { it.value.toList() }
        }
    }

    fun countAnnotations(articleId: Long): Int = locked {
        db.rawQuery(
            "SELECT COUNT(*) FROM annotations WHERE article_id = ?",
            arrayOf(articleId.toString()),
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
    }

    fun countAnnotationsByArticle(): Map<Long, Int> = locked {
        val out = LinkedHashMap<Long, Int>()
        db.rawQuery("SELECT article_id, COUNT(*) FROM annotations GROUP BY article_id", null).use { c ->
            while (c.moveToNext()) out[c.getLong(0)] = c.getInt(1)
        }
        out
    }

    private fun validateAnnotationFields(anchor: AnnotationAnchor, note: String) {
        val quote = anchor.quote
        if (quote.isBlank() || quote.length > HighlightAnchorEngine.MAX_QUOTE_LENGTH) {
            throw IllegalArgumentException("摘录长度必须为 1..${HighlightAnchorEngine.MAX_QUOTE_LENGTH}")
        }
        if (anchor.prefix.length > 64 || anchor.suffix.length > 64) {
            throw IllegalArgumentException("上下文超长")
        }
        val validRange = (anchor.startOffset == -1 && anchor.endOffset == -1) ||
            (anchor.startOffset >= 0 && anchor.endOffset > anchor.startOffset)
        if (!validRange) throw IllegalArgumentException("选区偏移非法")
        if (anchor.blockIndex < -1) throw IllegalArgumentException("块序号非法")
        if (anchor.contentHash.isBlank() || anchor.contentHash.length > 128) {
            throw IllegalArgumentException("正文哈希非法")
        }
        if (anchor.textRuleVersion < 1) throw IllegalArgumentException("正文规则版本非法")
        if (note.length > HighlightAnchorEngine.MAX_NOTE_LENGTH) {
            throw IllegalArgumentException("批注最多 ${HighlightAnchorEngine.MAX_NOTE_LENGTH} 字符")
        }
    }

    /**
     * 创建批注（draftUuid 幂等）：
     * - 同一 uuid 已存在时直接返回既有行（连点/重复回调只生效一次）；
     * - 仅已入库图文文章（item_type == article）允许；单篇 ≤ 500 条；
     * - expectedVersion 与当前清空代次不一致时抛 IllegalStateException，禁止清空后复活。
     */
    fun createAnnotation(
        draftUuid: String,
        articleId: Long,
        anchor: AnnotationAnchor,
        color: HighlightColor,
        note: String = "",
        expectedVersion: Long? = null,
        guard: (() -> String?)? = null,
        now: Long = System.currentTimeMillis(),
    ): ArticleAnnotation = lockedGuarded(
        guard = guard,
        denied = { reason -> throw IllegalStateException(reason) },
    ) {
        if (expectedVersion != null && !clearGeneration.isCurrent(expectedVersion)) {
            throw IllegalStateException("数据已清空，本次高亮未保存")
        }
        if (draftUuid.isBlank() || draftUuid.length > BackupValidator.MAX_UUID_LENGTH) {
            throw IllegalArgumentException("批注标识非法")
        }
        val cleanNote = note.trim()
        validateAnnotationFields(anchor, cleanNote)
        val existing = queryAnnotationByUuidLocked(draftUuid)
        if (existing != null) {
            if (existing.articleId == articleId) return@lockedGuarded existing
            throw IllegalArgumentException("批注标识冲突")
        }
        var itemType = ""
        db.rawQuery("SELECT item_type FROM articles WHERE id = ? LIMIT 1", arrayOf(articleId.toString())).use { c ->
            if (c.moveToFirst()) itemType = c.getString(0).orEmpty()
        }
        if (itemType.isBlank()) throw IllegalArgumentException("文章不存在")
        if (ItemType.fromKey(itemType) != ItemType.ARTICLE) {
            throw IllegalArgumentException("仅图文文章支持划线高亮")
        }
        val count = db.rawQuery(
            "SELECT COUNT(*) FROM annotations WHERE article_id = ?",
            arrayOf(articleId.toString()),
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        if (count >= HighlightAnchorEngine.MAX_ANNOTATIONS_PER_ARTICLE) {
            throw IllegalArgumentException("单篇高亮数量已达上限（${HighlightAnchorEngine.MAX_ANNOTATIONS_PER_ARTICLE} 条）")
        }
        val values = ContentValues().apply {
            put("uuid", draftUuid)
            put("article_id", articleId)
            put("quote", anchor.quote)
            put("prefix", anchor.prefix)
            put("suffix", anchor.suffix)
            put("start_offset", anchor.startOffset)
            put("end_offset", anchor.endOffset)
            put("block_index", anchor.blockIndex)
            put("content_hash", anchor.contentHash)
            put("text_rule_version", anchor.textRuleVersion)
            put("color", color.key)
            put("note", cleanNote)
            put("revision", 1)
            put("created_at", now)
            put("updated_at", now)
        }
        val id = db.insertOrThrow(DatabaseSchema.TABLE_ANNOTATIONS, null, values)
        queryAnnotationByIdLocked(id) ?: throw IllegalStateException("批注保存失败")
    }

    /** 乐观锁更新：仅当 revision 与 expectedRevision 一致时更新并 revision+1。 */
    fun updateAnnotation(
        id: Long,
        expectedRevision: Int,
        color: HighlightColor,
        note: String,
        expectedVersion: Long? = null,
        guard: (() -> String?)? = null,
        now: Long = System.currentTimeMillis(),
    ): AnnotationUpdateResult = lockedGuarded(
        guard = guard,
        denied = { reason -> AnnotationUpdateResult.Rejected(reason) },
    ) {
        if (expectedVersion != null && !clearGeneration.isCurrent(expectedVersion)) {
            return@lockedGuarded AnnotationUpdateResult.Stale
        }
        val cleanNote = note.trim()
        if (cleanNote.length > HighlightAnchorEngine.MAX_NOTE_LENGTH) return@lockedGuarded AnnotationUpdateResult.Conflict
        val values = ContentValues().apply {
            put("color", color.key)
            put("note", cleanNote)
            put("revision", expectedRevision + 1)
            put("updated_at", now)
        }
        val rows = db.update(
            DatabaseSchema.TABLE_ANNOTATIONS,
            values,
            "id = ? AND revision = ?",
            arrayOf(id.toString(), expectedRevision.toString()),
        )
        if (rows == 1) {
            val updated = queryAnnotationByIdLocked(id)
            return@lockedGuarded if (updated != null) AnnotationUpdateResult.Updated(updated)
            else AnnotationUpdateResult.Missing
        }
        val current = queryAnnotationByIdLocked(id)
        if (current == null) AnnotationUpdateResult.Missing else AnnotationUpdateResult.Conflict
    }

    /** 删除批注；expectedRevision 非空时附带乐观锁校验（迟到/旧修订删除失败）。 */
    fun deleteAnnotation(
        id: Long,
        expectedRevision: Int? = null,
        expectedVersion: Long? = null,
        guard: (() -> String?)? = null,
    ): Boolean = lockedGuarded(
        guard = guard,
        denied = { false },
    ) {
        if (expectedVersion != null && !clearGeneration.isCurrent(expectedVersion)) return@lockedGuarded false
        val where = if (expectedRevision != null) "id = ? AND revision = ?" else "id = ?"
        val args = if (expectedRevision != null) arrayOf(id.toString(), expectedRevision.toString()) else arrayOf(id.toString())
        db.delete(DatabaseSchema.TABLE_ANNOTATIONS, where, args) > 0
    }

    // ---- 离线正文快照统一入口（ArticleSnapshotStore） ----

    fun getSnapshot(articleId: Long): ArticleSnapshot? = snapshotStore.metadata(articleId)

    fun getValidSnapshot(articleId: Long): ArticleSnapshot? = snapshotStore.findValid(articleId)

    fun snapshotFile(snapshot: ArticleSnapshot): File = snapshotStore.fileFor(snapshot)

    fun saveSnapshot(
        articleId: Long,
        rawInnerHtml: String,
        title: String,
        source: String,
        contentHash: String,
        savedAt: Long = System.currentTimeMillis(),
        expectedVersion: Long? = null,
        guard: (() -> String?)? = null,
    ): SnapshotSaveOutcome = lockedGuarded(
        guard = guard,
        denied = { reason -> SnapshotSaveOutcome(false, reason) },
    ) {
        if (expectedVersion != null && !clearGeneration.isCurrent(expectedVersion)) {
            return@lockedGuarded SnapshotSaveOutcome(false, "数据已清空，未保存离线正文")
        }
        // 仅允许为仍存在的文章落快照，避免清空/删除后留下孤儿文件
        val exists = db.rawQuery(
            "SELECT 1 FROM articles WHERE id = ? LIMIT 1",
            arrayOf(articleId.toString()),
        ).use { it.moveToFirst() }
        if (!exists) return@lockedGuarded SnapshotSaveOutcome(false, "文章不存在")
        snapshotStore.save(articleId, rawInnerHtml, title, source, contentHash, savedAt)
    }

    fun healSnapshots(): SnapshotHealOutcome = locked { snapshotStore.heal() }

    /**
     * 导出前按“与离线正文版本绑定”的真实定位结果计算每条批注状态：
     * 有有效快照则以快照规范正文重新走锚点引擎；无快照/快照无效则明确记为 UNKNOWN。
     * 绝不改写数据库中的原始锚点/偏移/哈希。
     */
    fun resolveExportStatuses(
        articleIds: Collection<Long>,
        annotationsByArticle: Map<Long, List<ArticleAnnotation>>,
    ): Map<String, ExportAnnotationStatus> = locked {
        val out = LinkedHashMap<String, ExportAnnotationStatus>()
        for (id in articleIds.distinct()) {
            val anns = annotationsByArticle[id].orEmpty()
            if (anns.isEmpty()) continue
            val snap = snapshotStore.findValid(id)
            val html = snap?.let {
                runCatching { File(it.filePath).readText(Charsets.UTF_8) }.getOrNull()
            }
            out.putAll(ExportResolutionPolicy.resolveForArticle(anns, html))
        }
        out
    }

    suspend fun addArticle(rawUrl: String, expectedVersion: Long? = null): AddResult = withContext(Dispatchers.IO) {
        val url = WeChatParser.normalizeLink(rawUrl)
            ?: return@withContext AddResult.Error("请输入 mp.weixin.qq.com 的公众号文章链接")
        if (expectedVersion != null && !clearGeneration.isCurrent(expectedVersion)) {
            return@withContext AddResult.Error("数据已清空，本次收藏已取消")
        }
        locked { findByUrl(url) }?.let { return@withContext AddResult.Exists(it) }

        val fetched = try {
            WeChatParser.fetchAndParse(client, url)
        } catch (_: Exception) {
            null
        }
        val fetchFailed = fetched == null
        val parsed = fetched ?: ParsedArticle(
            url = url,
            title = "微信公众号文章",
            account = "",
            publishTime = null,
            coverUrl = null,
            bodyText = "",
            metaDescription = "",
        )
        val coverPath = parsed.coverUrl?.let { downloadCover(it) }
        val aiConfig = settingsStore.loadAiConfig()
        val ai = summarizer.summarize(parsed, aiConfig)
        val now = System.currentTimeMillis()

        // 写入阶段与清空/导入共用互斥锁，并校验数据代次：清空发生后不把旧任务结果写回
        val result: AddResult = locked {
            if (expectedVersion != null && !clearGeneration.isCurrent(expectedVersion)) {
                AddResult.Error("数据已清空，本次收藏已取消")
            } else {
                val existing = findByUrl(url)
                if (existing != null) {
                    AddResult.Exists(existing)
                } else {
                    val folderId = helper.ensureDefaultFolder(db)
                    val values = ContentValues().apply {
                        put("url", url)
                        put("title", parsed.title.ifBlank { "微信公众号文章" })
                        put("account", parsed.account)
                        if (parsed.publishTime != null) put("publish_time", parsed.publishTime) else putNull("publish_time")
                        if (coverPath != null) put("cover_path", coverPath) else putNull("cover_path")
                        put("summary", ai.summary)
                        put("tags", JSONArray().apply { ai.tags.forEach { put(it) } }.toString())
                        put("folder_id", folderId)
                        put("created_at", now)
                        put("is_read", 0)
                        put("is_starred", 0)
                        put("item_type", ItemType.ARTICLE.key)
                    }
                    try {
                        val id = db.insertOrThrow("articles", null, values)
                        val article = findById(id)
                        if (article == null) {
                            AddResult.Error("保存失败，请重试")
                        } else {
                            AddResult.Added(
                                article = article,
                                fetchFailed = fetchFailed,
                                aiWarning = if (aiConfig.isReady && !ai.usedAi && ai.error != null) ai.error else null,
                            )
                        }
                    } catch (_: SQLiteConstraintException) {
                        findByUrl(url)?.let { AddResult.Exists(it) } ?: AddResult.Error("保存失败，请重试")
                    }
                }
            }
        }
        if (result is AddResult.Error && coverPath != null) {
            try {
                cleanupOrphanCover(coverPath)
            } catch (_: Exception) {
            }
        }
        result
    }

    private fun downloadCover(url: String, referer: String = "https://mp.weixin.qq.com/"): String? {
        val safeUrl = SafeNetworkPolicy.validateUrl(url) ?: return null
        val dir = coversDir
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(url.trim().toByteArray())
            .joinToString("") { "%02x".format(it) }
        val outFile = File(dir, "$hash.jpg")
        if (outFile.exists() && outFile.length() > 0L) return outFile.absolutePath
        return try {
            // 封面下载：关闭自动重定向，经 SafeHttpClient 逐跳安全校验 + 短超时 + 流式上限 5MB
            val shortClient = client.newBuilder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .callTimeout(12, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
            val bytes = SafeHttpClient.getBytes(
                baseClient = shortClient,
                url = safeUrl,
                maxBytes = SafeNetworkPolicy.MAX_COVER_BYTES,
                accept = "image/*,*/*;q=0.8",
                headers = mapOf("Referer" to referer),
            ) ?: return null
            if (bytes.isEmpty() || bytes.size.toLong() > SafeNetworkPolicy.MAX_COVER_BYTES) return null
            val tmp = File(dir, "$hash.jpg.${UUID.randomUUID().toString().take(6)}.tmp")
            tmp.outputStream().use { it.write(bytes) }
            if (!tmp.renameTo(outFile)) {
                outFile.outputStream().use { it.write(bytes) }
                tmp.delete()
            }
            outFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    private fun readPdfPageCount(path: String): Int {
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        return try {
            val f = File(path)
            if (!f.isFile || f.length() <= 0L) return 0
            pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)
            val count = renderer.pageCount
            if (count > 0) count else 0
        } catch (_: Exception) {
            0
        } finally {
            runCatching { renderer?.close() }
            runCatching { pfd?.close() }
        }
    }

    private fun Article.toStoredDocument(): StoredDocument = StoredDocument(
        id = id,
        url = url,
        kindKey = itemType,
        localPath = localFilePath,
        coverPath = coverPath,
        title = title,
        summary = summary,
        progressPercent = progressPercent,
        progressPage = progressPage,
        progressSeconds = progressSeconds,
        lastReadAt = lastReadAt,
    )

    private fun resolveRestorableLocalPath(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        return try {
            val docsRoot = documentsDir.canonicalFile
            val f = File(text).canonicalFile
            if (!f.path.startsWith(docsRoot.path + File.separator)) return null
            if (!f.isFile || f.length() <= 0L) return null
            f.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    // ------------------------------------------------------------------
    private fun docxCover(document: File, token: String): File? {
        val target = File(coversDir, ".tmp_cover_$token.jpg")
        return runCatching {
            val data = DocxReader.extractFirstValidImage(document) ?: return null
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, options)
            val edge = maxOf(options.outWidth, options.outHeight)
            if (minOf(options.outWidth, options.outHeight) <= 0 || edge > 16384) return null
            options.inJustDecodeBounds = false
            options.inSampleSize = 1
            while (edge / options.inSampleSize > 840) options.inSampleSize *= 2
            val image = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: return null
            try {
                target.outputStream().use { check(image.compress(Bitmap.CompressFormat.JPEG, 86, it)) }
                target
            } finally {
                image.recycle()
            }
        }.onFailure { target.delete() }.getOrNull()
    }

    // 多类型资料：PDF / Word 本地导入、视频链接收藏
    // ------------------------------------------------------------------

    private fun queryDisplayName(uri: Uri, fallback: String?): String {
        if (!fallback.isNullOrBlank()) return fallback
        try {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = c.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "document"
    }

    /**
     * 从系统文件选择器 / 系统分享（ACTION_VIEW / ACTION_SEND）导入 PDF 或 Word 文件：
     * - 复制到应用私有目录 files/documents/<type>/<sha256>/<原文件名>（保留原文件名）；
     * - 校验大小上限（PDF 50MB / Word 32MB）、PDF 文件头与 PdfRenderer 可打开页数、.docx 轻量解析安全性；
     * - PDF 生成首页缩略图作为卡片封面，并在 summary 写入页数（「PDF 文档 · 共 N 页 · 文件名」）；
     * - .doc 旧格式诚实保存文件、不解析正文，阅读页用其他应用打开；
     * - 同内容（SHA-256）重复导入返回 Exists，不重复占用空间。
     */
    suspend fun importDocument(
        uri: Uri,
        displayName: String? = null,
        expectedVersion: Long? = null,
    ): AddResult = importDocumentInternal(uri, displayName, expectedVersion, relinkTargetId = null)

    /**
     * 缺失原件阅读页「重新导入关联」：发布前核对新文件 SHA-256/类型与目标记录 URL 完全一致；
     * 不匹配时明确返回「所选文件与当前记录不匹配，未覆盖原记录」，绝不插入新记录或误报已关联；
     * 匹配时由协调器复用目标占位条目（保留 id/进度/笔记）并回填原件路径，类型按实际校验通过的类型纠正。
     */
    suspend fun relinkDocument(
        articleId: Long,
        uri: Uri,
        displayName: String? = null,
        expectedVersion: Long? = null,
    ): AddResult = importDocumentInternal(uri, displayName, expectedVersion, relinkTargetId = articleId)

    private suspend fun importDocumentInternal(
        uri: Uri,
        displayName: String?,
        expectedVersion: Long?,
        relinkTargetId: Long?,
    ): AddResult = withContext(Dispatchers.IO) {
        if (expectedVersion != null && !clearGeneration.isCurrent(expectedVersion)) {
            return@withContext AddResult.Error("数据已清空，本次导入已取消")
        }
        val relinkTarget: Article? = if (relinkTargetId != null) {
            locked { findById(relinkTargetId) }
                ?: return@withContext AddResult.Error(DocumentRelinkPolicy.TARGET_MISSING_MESSAGE)
        } else {
            null
        }
        val rawName = queryDisplayName(uri, displayName)
        val mime = try {
            appContext.contentResolver.getType(uri).orEmpty().lowercase()
        } catch (_: Exception) {
            ""
        }
        val extRaw = rawName.substringAfterLast('.', "").lowercase()
        val kind: ItemType
        var ext = extRaw
        when {
            extRaw == "pdf" || mime == "application/pdf" -> {
                kind = ItemType.PDF
                if (ext.isEmpty()) ext = "pdf"
            }
            extRaw == "docx" || mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> {
                kind = ItemType.WORD
                if (ext.isEmpty()) ext = "docx"
            }
            extRaw == "doc" || mime == "application/msword" -> {
                kind = ItemType.WORD
                if (ext.isEmpty()) ext = "doc"
            }
            else -> return@withContext AddResult.Error("仅支持导入 PDF（.pdf）与 Word（.docx / .doc）文档")
        }
        val baseName = rawName.substringAfterLast('/').substringAfterLast('\\')
        val fallbackBase = if (kind == ItemType.PDF) "未命名.pdf" else "未命名.$ext"
        var safeName = ExportManager.sanitizeFileName(baseName, fallbackBase)
        if (safeName.substringAfterLast('.', "").isEmpty()) safeName = "$safeName.$ext"
        val maxBytes = if (kind == ItemType.PDF) 50L * 1024 * 1024 else DocxReader.MAX_ZIP_BYTES.toLong()
        documentsDir.mkdirs()
        coversDir.mkdirs()
        val token = SafeNetworkPolicy.uniqueToken()
        val tmp = File(documentsDir, ".tmp_$token")
        var tempCover: File? = null
        fun cleanupTempFiles() {
            runCatching { if (tmp.exists()) tmp.delete() }
            runCatching { tempCover?.let { if (it.exists()) it.delete() } }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            val input = appContext.contentResolver.openInputStream(uri)
                ?: return@withContext AddResult.Error("无法读取所选文件")
            input.use { ins ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = ins.read(buf)
                        if (read < 0) break
                        total += read
                        if (total > maxBytes) {
                            throw IllegalArgumentException("文件过大（上限 ${maxBytes / 1024 / 1024}MB）")
                        }
                        digest.update(buf, 0, read)
                        out.write(buf, 0, read)
                    }
                }
            }
        } catch (e: IllegalArgumentException) {
            cleanupTempFiles()
            return@withContext AddResult.Error(e.message ?: "文件过大")
        } catch (_: Exception) {
            cleanupTempFiles()
            return@withContext AddResult.Error("读取文件失败，请重试")
        }
        if (total <= 0L) {
            cleanupTempFiles()
            return@withContext AddResult.Error("文件为空，无法导入")
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        val localUrl = "local://${kind.key}/$hash"
        if (relinkTarget != null) {
            // 发布前先核对目标记录 URL（类型前缀 + SHA-256）与实际所选原件一致，选错原件立即拒绝
            if (!DocumentRelinkPolicy.matchesTarget(relinkTarget.url, localUrl)) {
                cleanupTempFiles()
                return@withContext AddResult.Error(DocumentRelinkPolicy.MISMATCH_MESSAGE)
            }
        }
        // 快速路径：锁内命中且原件完好才直接返回已存在；缺失原件的占位条目继续走校验与锁内重新关联
        // 同时核对 item_type 与实际导入类型一致；旧记录类型错误时不短路，走锁内发布/类型纠正
        if (relinkTargetId == null) {
            locked { findByUrl(localUrl) }?.let { existing ->
                val missing = existing.localFilePath.isNullOrBlank() ||
                    !File(existing.localFilePath).isFile ||
                    File(existing.localFilePath).length() <= 0L
                val kindMatches = DocumentImportCoordinator.kindsCompatible(existing.itemType, kind.key)
                if (!missing && kindMatches) {
                    cleanupTempFiles()
                    return@withContext AddResult.Exists(existing)
                }
            }
        }

        var pageCount = 0
        val summary: String
        when (kind) {
            ItemType.PDF -> {
                try {
                    val header = ByteArray(5)
                    val headerRead = FileInputStream(tmp).use { it.read(header) }
                    if (headerRead != 5 || String(header, Charsets.ISO_8859_1) != "%PDF-") {
                        throw IllegalArgumentException("不是有效的 PDF 文件（缺少 %PDF- 文件头）")
                    }
                    val pfd = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
                    try {
                        val renderer = PdfRenderer(pfd)
                        try {
                            pageCount = renderer.pageCount
                            if (pageCount <= 0) throw IllegalArgumentException("PDF 文件没有可显示的页面")
                            val page = renderer.openPage(0)
                            try {
                                val targetW = 420
                                val targetH = (targetW.toFloat() * page.height / page.width.coerceAtLeast(1))
                                    .toInt().coerceIn(120, 900)
                                val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                                try {
                                    bitmap.eraseColor(Color.WHITE)
                                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    val coverTempFile = File(coversDir, ".tmp_cover_$token.jpg")
                                    FileOutputStream(coverTempFile).use { out ->
                                        bitmap.compress(Bitmap.CompressFormat.JPEG, 86, out)
                                    }
                                    tempCover = coverTempFile
                                } finally {
                                    bitmap.recycle()
                                }
                            } finally {
                                page.close()
                            }
                        } finally {
                            renderer.close()
                        }
                    } finally {
                        try {
                            pfd.close()
                        } catch (_: Exception) {
                        }
                    }
                } catch (e: Exception) {
                    cleanupTempFiles()
                    val msg = e.message?.takeIf { it.contains("PDF") || it.contains("页面") }
                    return@withContext AddResult.Error(msg ?: "PDF 文件损坏、加密或无法打开")
                }
                summary = PdfProgressPolicy.pdfSummary(pageCount, safeName)
                // 独立持久化真实总页数（与可编辑摘要解耦）
                PdfPageCountStore.remember(metaDir, localUrl, pageCount)
            }
            ItemType.WORD -> {
                if (ext == "docx") {
                    try {
                        val doc = DocxReader.parseFile(tmp)
                        summary = DocxReader.makeSummary(doc)
                        tempCover = docxCover(tmp, token)
                    } catch (e: DocxParseException) {
                        cleanupTempFiles()
                        return@withContext AddResult.Error("Word 文档无法解析：${e.message ?: "文件损坏"}")
                    }
                } else {
                    summary = "旧版 .doc 文档（$safeName）· 应用内暂不支持解析正文，请用其他应用打开"
                }
            }
            else -> {
                cleanupTempFiles()
                return@withContext AddResult.Error("仅支持导入 PDF 与 Word 文档")
            }
        }

        val title = safeName.substringBeforeLast('.', safeName).trim().ifBlank { kind.label }
        val now = System.currentTimeMillis()
        val candidate = DocumentImportCandidate(
            url = localUrl,
            kindKey = kind.key,
            hash = hash,
            safeName = safeName,
            title = title,
            account = "本地文件",
            summary = summary,
            createdAt = now,
            tempFile = tmp,
            tempCover = tempCover,
        )
        val coordinator = DocumentImportCoordinator(
            documentsDir = documentsDir,
            coversDir = coversDir,
            lock = mutationLock,
            findExisting = { url -> findByUrl(url)?.toStoredDocument() },
            insertNew = { cand, localPath, coverPath ->
                if (expectedVersion != null && !clearGeneration.isCurrent(expectedVersion)) {
                    null
                } else {
                    val folderId = helper.ensureDefaultFolder(db)
                    val values = ContentValues().apply {
                        put("url", cand.url)
                        put("title", cand.title)
                        put("account", cand.account)
                        putNull("publish_time")
                        if (coverPath != null) put("cover_path", coverPath) else putNull("cover_path")
                        put("summary", cand.summary)
                        put("tags", "[]")
                        put("folder_id", folderId)
                        put("created_at", cand.createdAt)
                        put("is_read", 0)
                        put("is_starred", 0)
                        put("item_type", cand.kindKey)
                        put("local_file_path", localPath)
                        put("progress_percent", 0)
                        put("progress_page", 0)
                        put("progress_seconds", 0)
                        put("last_read_at", 0L)
                    }
                    try {
                        val id = db.insertOrThrow("articles", null, values)
                        findById(id)?.toStoredDocument()
                    } catch (_: SQLiteConstraintException) {
                        findByUrl(cand.url)?.toStoredDocument()
                    }
                }
            },
            updateRelinked = { existing, localPath, coverPath ->
                // 缺失原件占位条目重新关联 / 旧记录类型纠正：保留原 id/标题/笔记/进度，补回原件/封面，
                // item_type 以本次实际校验通过的导入文件类型为准（pdf / word），不再沿用旧错误类型
                val values = ContentValues().apply {
                    put("local_file_path", localPath)
                    put("item_type", candidate.kindKey)
                    if (!coverPath.isNullOrBlank()) put("cover_path", coverPath)
                    if (existing.summary.isBlank()) put("summary", summary)
                    if (existing.title.isBlank()) put("title", title)
                }
                val rows = db.update("articles", values, "id = ?", arrayOf(existing.id.toString()))
                if (rows > 0) findById(existing.id)?.toStoredDocument() else null
            },
            precheckLocked = {
                if (expectedVersion != null && !clearGeneration.isCurrent(expectedVersion)) {
                    "数据已清空，本次导入已取消"
                } else if (relinkTarget != null) {
                    // 锁内再次核对目标记录 ID 与 URL，防止并发删除/替换后误插新记录
                    val currentTarget = findById(relinkTarget.id)?.toStoredDocument()
                    DocumentRelinkPolicy.precheckMessage(currentTarget, relinkTarget.id, localUrl)
                } else {
                    null
                }
            },
        )
        val outcome = coordinator.publish(candidate)
        cleanupTempFiles()
        when (outcome) {
            is DocumentPublishOutcome.Added -> {
                if (relinkTarget != null && !DocumentRelinkPolicy.matchesPublishedRecord(relinkTarget.id, relinkTarget.url, outcome.record)) {
                    // 发布结果串到其它记录：明确拒绝误报已关联（不修改 UI 记录）
                    AddResult.Error(DocumentRelinkPolicy.MISMATCH_MESSAGE)
                } else {
                    val article = findById(outcome.record.id)
                    if (article == null) AddResult.Error("保存失败，请重试") else AddResult.Added(article = article, fetchFailed = false)
                }
            }
            is DocumentPublishOutcome.Exists -> {
                if (relinkTarget != null && !DocumentRelinkPolicy.matchesPublishedRecord(relinkTarget.id, relinkTarget.url, outcome.record)) {
                    AddResult.Error(DocumentRelinkPolicy.MISMATCH_MESSAGE)
                } else {
                    val existing = findById(outcome.record.id) ?: findByUrl(localUrl)
                    if (existing == null) AddResult.Error("保存失败，请重试") else AddResult.Exists(existing)
                }
            }
            is DocumentPublishOutcome.Error -> AddResult.Error(outcome.message)
        }
    }

    /**
     * 收藏视频链接（B 站 / YouTube / 微信视频 / 抖音等）：
     * 抓取可用元信息（标题/封面/简介）；无网或失败时优雅降级为诚实占位（不伪造内容），仍保存链接。
     */
    suspend fun addVideo(rawUrl: String, expectedVersion: Long? = null): AddResult = withContext(Dispatchers.IO) {
        val url = VideoUrlPolicy.normalizeLink(rawUrl)
            ?: return@withContext AddResult.Error("请输入支持的视频链接（B 站 / YouTube / 微信视频 / 抖音等）")
        if (expectedVersion != null && !clearGeneration.isCurrent(expectedVersion)) {
            return@withContext AddResult.Error("数据已清空，本次收藏已取消")
        }
        locked { findByUrl(url) }?.let { return@withContext AddResult.Exists(it) }
        val platform = VideoUrlPolicy.detectPlatform(url)
            ?: return@withContext AddResult.Error("暂不支持该视频平台链接")
        val metadata = try {
            VideoMetadataFetcher(client).fetch(url, platform)
        } catch (_: Exception) {
            null
        }
        val fetchedTitle = metadata?.title?.trim()?.takeIf { it.isNotEmpty() }
        val fetchedDesc = metadata?.description?.trim()?.takeIf { it.isNotEmpty() }?.let {
            if (it.length <= 240) it else it.take(240).trimEnd() + "…"
        }
        val referer = when (platform) {
            VideoPlatform.BILIBILI -> "https://www.bilibili.com/"
            VideoPlatform.YOUTUBE -> "https://www.youtube.com/"
            VideoPlatform.VIMEO -> "https://vimeo.com/"
            else -> "https://www.bilibili.com/"
        }
        val coverPath = metadata?.thumbnailUrl?.takeIf { HtmlSafety.safeHttpUrl(it) != null }?.let {
            downloadCover(it, referer)
        }
        val title = fetchedTitle ?: "${platform.label}视频 · 未获取到标题"
        val summary = fetchedDesc
            ?: "未能获取视频简介（可能无网络或平台未提供）；打开播放页可跳转${platform.label}观看。"
        val fetchFailed = fetchedTitle == null && fetchedDesc == null && coverPath == null
        val now = System.currentTimeMillis()
        val result: AddResult = locked {
            if (expectedVersion != null && !clearGeneration.isCurrent(expectedVersion)) {
                AddResult.Error("数据已清空，本次收藏已取消")
            } else {
                val existing = findByUrl(url)
                if (existing != null) {
                    AddResult.Exists(existing)
                } else {
                    val folderId = helper.ensureDefaultFolder(db)
                    val values = ContentValues().apply {
                        put("url", url)
                        put("title", title)
                        put("account", platform.label)
                        putNull("publish_time")
                        if (coverPath != null) put("cover_path", coverPath) else putNull("cover_path")
                        put("summary", summary)
                        put("tags", "[]")
                        put("folder_id", folderId)
                        put("created_at", now)
                        put("is_read", 0)
                        put("is_starred", 0)
                        put("item_type", ItemType.VIDEO.key)
                        putNull("local_file_path")
                        put("progress_percent", 0)
                        put("progress_page", 0)
                        put("progress_seconds", 0)
                        put("last_read_at", 0L)
                    }
                    try {
                        val id = db.insertOrThrow("articles", null, values)
                        val article = findById(id)
                        if (article == null) AddResult.Error("保存失败，请重试")
                        else AddResult.Added(article = article, fetchFailed = fetchFailed)
                    } catch (_: SQLiteConstraintException) {
                        findByUrl(url)?.let { AddResult.Exists(it) } ?: AddResult.Error("保存失败，请重试")
                    }
                }
            }
        }
        if (result !is AddResult.Added && coverPath != null) {
            runCatching { cleanupOrphanCover(coverPath) }
        }
        result
    }

    fun moveArticle(articleId: Long, folderId: Long) {
        val values = ContentValues().apply { put("folder_id", folderId) }
        locked { db.update("articles", values, "id = ?", arrayOf(articleId.toString())) }
    }

    /** 更新文章编辑字段，返回实际更新行数（0 表示文章不存在或未写入） */
    fun updateArticle(articleId: Long, folderId: Long, summary: String, tags: List<String>): Int {
        val values = ContentValues().apply {
            put("folder_id", folderId)
            put("summary", summary.trim())
            put("tags", JSONArray().apply { tags.forEach { put(it) } }.toString())
        }
        return locked {
            val rows = db.update("articles", values, "id = ?", arrayOf(articleId.toString()))
            if (rows > 0) {
                // 摘要/标签/文件夹变化后旧 AI 帮读生成内容失准：使其失效以便按需重新生成，
                // 但必须保留已有问答历史（qa_history）。
                invalidateGeneratedReadingAidLocked(articleId)
            }
            rows
        }
    }

    /** 使 AI 帮读生成列失效，同时保留 qa_history */
    private fun invalidateGeneratedReadingAidLocked(articleId: Long) {
        val state = readReadingAidLocked(articleId)
        if (!ReadingAidRowGuard.mayWrite(integrityOf(state))) return
        val existing = (state as? ReadingAidReadState.Found)?.aid ?: return
        val invalidated = ReadingAidHistoryPolicy.invalidateGenerated(existing)
        updateReadingAidColumnsLocked(invalidated, includeGenerated = true)
    }

    /**
     * 删除文章并登记撤销快照（保留封面文件，绑定当前清空代次）。
     * 连续删除各自获得独立 token，互不覆盖。
     */
    fun deleteArticleWithUndo(articleId: Long): UndoDeleteResult? = locked {
        val article = findById(articleId) ?: return@locked null
        var readAt: Long? = null
        db.rawQuery("SELECT read_at FROM articles WHERE id = ?", arrayOf(articleId.toString())).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) readAt = c.getLong(0)
        }
        val annotations = queryAnnotationsLocked(articleId)
        val snapshot = snapshotStore.metadata(articleId)
        // 批注/快照行/文章/阅读辅助/推荐已收藏标记在同一事务内删除；失败则什么都不提交，也不登记撤销 token。
        UndoTransactionOps.deleteRows(AndroidSqlTransaction(db), articleId, article.url)
        // P0-3：锁内由代次门读取一次当前 clearGeneration，显式传给 UndoManager.register；
        // 恢复时同样从 UndoManager 条目读取该代次，读写来源唯一。
        val token = undoGate.registerLocked(
            UndoRecord(
                DeletedArticle(
                    article = article,
                    readAt = readAt,
                    annotations = annotations,
                    snapshot = snapshot,
                ),
            ),
        )
        UndoDeleteResult(token = token, article = article)
    }

    /**
     * 恢复删除快照（锁内校验清空代次）：
     * - 旧代次（清空之后）一律返回 STALE 并移除快照，不写回数据库；
     * - 同链接文章已存在返回 EXISTS；
     * - 整组恢复（文章+批注+快照行+推荐同步）在同一事务内提交，成功后才移除 token；
     *   任一步失败回滚并返回 FAILED，token 与快照文件保留，可原样重试；
     * - 成功写回返回 RESTORED。
     */
    fun restoreDeleted(token: Long): RestoreOutcome = locked {
        val record = undoGate.peekWithGeneration(token) ?: return@locked RestoreOutcome.MISSING
        val deleted = record.first.backup
        val decision = UndoRestorePolicy.decide(
            recordGeneration = record.second,
            currentGeneration = undoGate.currentGeneration(),
            urlExists = findByUrl(deleted.article.url) != null,
        )
        when (decision) {
            UndoRestoreDecision.STALE -> {
                undoGate.remove(token)
                cleanupOrphanCoverLocked(deleted.article.coverPath)
                cleanupOrphanDocumentLocked(deleted.article.localFilePath)
                snapshotStore.cleanupOrphanSnapshot(deleted.snapshot?.filePath)
                RestoreOutcome.STALE
            }
            UndoRestoreDecision.EXISTS -> {
                // 同 URL 文章已存在：同步恢复推荐条目的「已收藏」标记
                val synced = runCatching {
                    AndroidSqlTransaction(db).transaction {
                        UndoTransactionOps.syncRecommendation(AndroidSqlTransaction(db), deleted.article.url)
                    }
                }.isSuccess
                if (!synced) return@locked RestoreOutcome.FAILED
                undoGate.remove(token)
                runCatching { cleanupOrphanCoverLocked(deleted.article.coverPath) }
                runCatching { cleanupOrphanDocumentLocked(deleted.article.localFilePath) }
                runCatching { snapshotStore.cleanupOrphanSnapshot(deleted.snapshot?.filePath) }
                RestoreOutcome.EXISTS
            }
            UndoRestoreDecision.RESTORE -> {
                try {
                    UndoTransactionOps.restore(AndroidSqlTransaction(db), deleted)
                } catch (e: Exception) {
                    // 事务已整体回滚：文章/批注/快照行均保持删除前状态，token 与文件保留供重试。
                    Log.w("XinZhiShiUndo", "restore rollback token=$token err=${e.javaClass.simpleName}")
                    return@locked RestoreOutcome.FAILED
                }
                undoGate.remove(token)
                // 提交后才清理孤儿资源（不再被 DB 或撤销池引用）
                runCatching { cleanupOrphanCoverLocked(deleted.article.coverPath) }
                runCatching { cleanupOrphanDocumentLocked(deleted.article.localFilePath) }
                runCatching { snapshotStore.cleanupOrphanSnapshot(deleted.snapshot?.filePath) }
                RestoreOutcome.RESTORED
            }
        }
    }

    /** 撤销窗口过期：移除快照，并在 DB 无引用且无其他待撤销快照引用时清理封面。 */
    fun expireUndo(token: Long): Boolean = locked {
        val record = undoGate.expire(token) ?: return@locked false
        cleanupOrphanCoverLocked(record.backup.article.coverPath)
        cleanupOrphanDocumentLocked(record.backup.article.localFilePath)
        snapshotStore.cleanupOrphanSnapshot(record.backup.snapshot?.filePath)
    }

    /**
     * 清理孤立封面文件（须持有 mutationLock）：
     * 仅当 DB 没有任何文章引用、所有待撤销快照也均未引用该封面、且文件位于应用 covers 目录内时才删除。
     */
    private fun cleanupOrphanCoverLocked(coverPath: String?): Boolean {
        if (coverPath.isNullOrBlank()) return false
        val stillUsed = db.rawQuery(
            "SELECT COUNT(*) FROM articles WHERE cover_path = ?",
            arrayOf(coverPath),
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        val pendingCovers = undoGate.pending().mapNotNull { it.backup.article.coverPath }
        if (!CoverRetentionPolicy.shouldDeleteOrphan(stillUsed, pendingCovers, coverPath)) return false
        val covers = try {
            coversDir.canonicalFile
        } catch (_: Exception) {
            return false
        }
        val target = try {
            File(coverPath).canonicalFile
        } catch (_: Exception) {
            return false
        }
        if (target.parentFile != covers) return false
        if (!target.exists()) return true
        if (!target.delete()) throw IllegalStateException("无法删除孤立封面文件")
        return true
    }

    fun cleanupOrphanCover(coverPath: String?): Boolean = locked {
        cleanupOrphanCoverLocked(coverPath)
    }

    /**
     * 清理孤立本地文档（PDF / Word，须持有 mutationLock）：
     * 仅当 DB 无任何文章引用、所有待撤销快照也均未引用、且文件位于应用 files/documents 内时才删除；
     * 同时清理空的分组目录（不删除 documents 根目录）。
     */
    private fun cleanupOrphanDocumentLocked(localFilePath: String?): Boolean {
        if (localFilePath.isNullOrBlank()) return false
        val stillUsed = db.rawQuery(
            "SELECT COUNT(*) FROM articles WHERE local_file_path = ?",
            arrayOf(localFilePath),
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        val pendingDocs = undoGate.pending().mapNotNull { it.backup.article.localFilePath }
        if (stillUsed > 0 || pendingDocs.contains(localFilePath)) return false
        val docsRoot = try {
            documentsDir.canonicalFile
        } catch (_: Exception) {
            return false
        }
        val target = try {
            File(localFilePath).canonicalFile
        } catch (_: Exception) {
            return false
        }
        if (!target.path.startsWith(docsRoot.path + File.separator)) return false
        if (target.exists() && target.isFile) {
            if (!target.delete()) return false
        }
        var parent = target.parentFile
        while (parent != null && parent.path.startsWith(docsRoot.path + File.separator)) {
            val children = parent.listFiles()
            if (children != null && children.isEmpty()) {
                if (!parent.delete()) break
            } else {
                break
            }
            parent = parent.parentFile
        }
        return true
    }

    fun deleteArticle(articleId: Long) {
        var snapshotPath: String? = null
        val paths: Pair<String?, String?> = locked {
            var cover: String? = null
            var doc: String? = null
            var url: String? = null
            snapshotPath = snapshotStore.metadata(articleId)?.filePath
            db.rawQuery("SELECT cover_path, local_file_path, url FROM articles WHERE id = ?", arrayOf(articleId.toString())).use { c ->
                if (c.moveToFirst()) {
                    cover = if (c.isNull(0)) null else c.getString(0)
                    doc = if (c.isNull(1)) null else c.getString(1)
                    url = if (c.isNull(2)) null else c.getString(2)
                }
            }
            UndoTransactionOps.deleteRows(AndroidSqlTransaction(db), articleId, url)
            cover to doc
        }
        cleanupOrphanCover(paths.first)
        locked {
            cleanupOrphanDocumentLocked(paths.second)
            snapshotStore.cleanupOrphanSnapshot(snapshotPath)
        }
    }

    /**
     * 按同 URL 收藏文章是否真实存在，同步推荐条目的「已收藏」标记；须持有 mutationLock。
     * url 为空时同步全表（列表/单条读取入口自愈 rc1 升级残留标记），否则只同步该 URL：
     * - 删除文章后（文章已不存在）→ 复位为 0，允许重新转入收藏；
     * - 撤销删除恢复文章后（文章存在）→ 恢复为 1。
     */
    private fun syncRecommendationImportedLocked(url: String? = null) {
        if (url != null && url.isBlank()) return
        try {
            if (url == null) {
                db.execSQL(RecommendImportedSync.SYNC_ALL_SQL)
            } else {
                db.execSQL(RecommendImportedSync.SYNC_BY_URL_SQL, arrayOf<Any?>(url))
            }
        } catch (_: Exception) {
            // 推荐表异常不应阻断文章读取/删除主流程
        }
    }

    fun markRead(articleId: Long, read: Boolean) {
        val values = ContentValues().apply {
            put("is_read", if (read) 1 else 0)
            if (read) put("read_at", System.currentTimeMillis()) else putNull("read_at")
        }
        locked { db.update("articles", values, "id = ?", arrayOf(articleId.toString())) }
    }

    fun setStarred(articleId: Long, starred: Boolean) {
        val values = ContentValues().apply { put("is_starred", if (starred) 1 else 0) }
        locked { db.update("articles", values, "id = ?", arrayOf(articleId.toString())) }
    }

    /**
     * 原子翻转星标（单条 UPDATE `is_starred = 1 - is_starred`，与其它写操作共用串行锁）：
     * 快速双击/并发切换不会读到同一旧值而丢失翻转。返回最终是否星标；文章不存在返回 null。
     */
    fun flipStarred(articleId: Long): Boolean? = locked {
        db.execSQL(ArticleTogglePolicy.SQL_FLIP_STAR, arrayOf<Any>(articleId))
        db.rawQuery(
            "SELECT is_starred FROM articles WHERE id = ? LIMIT 1",
            arrayOf(articleId.toString()),
        ).use { c ->
            if (c.moveToFirst()) c.getInt(0) != 0 else null
        }
    }

    /**
     * 原子翻转已读状态（单条 UPDATE `is_read = 1 - is_read` 并按旧值同步 read_at）：
     * 返回最终已读状态与 readAt；文章不存在返回 null。
     */
    fun flipRead(articleId: Long, now: Long = System.currentTimeMillis()): ReadToggleState? = locked {
        db.execSQL(ArticleTogglePolicy.SQL_FLIP_READ, arrayOf<Any>(now, articleId))
        db.rawQuery(
            "SELECT is_read, read_at FROM articles WHERE id = ? LIMIT 1",
            arrayOf(articleId.toString()),
        ).use { c ->
            if (c.moveToFirst()) {
                ReadToggleState(
                    isRead = c.getInt(0) != 0,
                    readAt = if (c.isNull(1)) null else c.getLong(1),
                )
            } else {
                null
            }
        }
    }

    /**
     * 阅读进度按列局部更新：只写 progress_percent 与 last_read_at 两列，
     * 绝不覆盖并发的摘要/标签/文件夹/已读/星标等编辑列；
     * seq 必须单调递增，过期/迟到旧任务的写入直接忽略（返回 0），杜绝 55% 迟到覆盖新 60%。
     */
    fun updateReadingProgress(articleId: Long, percent: Int, lastReadAt: Long, seq: Long): Int {
        if (articleId <= 0L || seq <= 0L) return 0
        return locked {
            val arbiter = progressArbiters.getOrPut(articleId) { ReadingProgressWriteArbiter() }
            if (!arbiter.shouldAccept(seq)) return@locked 0
            val accepted = ReadingProgressPolicy.normalize(percent)
            val values = ContentValues()
            ReadingProgressPolicy.progressValues(accepted, lastReadAt).forEach { (column, value) ->
                when (value) {
                    is Int -> values.put(column, value)
                    is Long -> values.put(column, value)
                    else -> values.put(column, value.toString())
                }
            }
            val rows = db.update("articles", values, "id = ?", arrayOf(articleId.toString()))
            if (rows > 0) arbiter.commit(seq, accepted)
            rows
        }
    }

        /** 应用级作用域异步落库阅读进度（带全局单调 seq，迟到旧写入被忽略）：即使阅读页销毁也能完成写入 */
    fun updateReadingProgressAsync(articleId: Long, percent: Int, lastReadAt: Long, seq: Long) {
        if (articleId <= 0L || seq <= 0L) return
        appScope.launch { runCatching { updateReadingProgress(articleId, percent, lastReadAt, seq) } }
    }

    /**
     * PDF 页码进度按列局部更新：只写 progress_page / progress_percent / last_read_at 三列，
     * seq 与阅读进度共用单调仲裁器，迟到旧任务（更小 seq）直接忽略；页码越界夹到 1..pageCount。
     */
    fun updatePdfProgress(articleId: Long, page: Int, pageCount: Int, lastReadAt: Long, seq: Long): Int {
        if (articleId <= 0L || seq <= 0L) return 0
        return locked {
            val arbiter = progressArbiters.getOrPut(articleId) { ReadingProgressWriteArbiter() }
            if (!arbiter.shouldAccept(seq)) return@locked 0
            val total = pageCount.coerceAtLeast(0)
            val safePage = if (total > 0) PdfProgressPolicy.clampPage(page, total) else page.coerceAtLeast(0)
            val percent = PdfProgressPolicy.percentFromPage(safePage, total)
            val values = ContentValues().apply {
                put("progress_page", safePage)
                put("progress_percent", percent)
                put("last_read_at", lastReadAt.coerceAtLeast(0L))
            }
            val rows = db.update("articles", values, "id = ?", arrayOf(articleId.toString()))
            if (rows > 0) arbiter.commit(seq, percent)
            rows
        }
    }

    fun updatePdfProgressAsync(articleId: Long, page: Int, pageCount: Int, lastReadAt: Long, seq: Long) {
        if (articleId <= 0L || seq <= 0L) return
        appScope.launch { runCatching { updatePdfProgress(articleId, page, pageCount, lastReadAt, seq) } }
    }

    /** 视频观看进度按列局部更新：只写 progress_seconds / last_read_at 两列，seq 单调仲裁防迟到覆盖 */
    fun updateVideoProgress(articleId: Long, seconds: Int, lastReadAt: Long, seq: Long): Int {
        if (articleId <= 0L || seq <= 0L) return 0
        return locked {
            val arbiter = progressArbiters.getOrPut(articleId) { ReadingProgressWriteArbiter() }
            if (!arbiter.shouldAccept(seq)) return@locked 0
            val safeSeconds = VideoTimePolicy.normalize(seconds)
            val values = ContentValues().apply {
                put("progress_seconds", safeSeconds)
                put("last_read_at", lastReadAt.coerceAtLeast(0L))
            }
            val rows = db.update("articles", values, "id = ?", arrayOf(articleId.toString()))
            if (rows > 0) arbiter.commit(seq, 0)
            rows
        }
    }

    fun updateVideoProgressAsync(articleId: Long, seconds: Int, lastReadAt: Long, seq: Long) {
        if (articleId <= 0L || seq <= 0L) return
        appScope.launch { runCatching { updateVideoProgress(articleId, seconds, lastReadAt, seq) } }
    }

    fun createFolder(name: String): Long = locked {
        val n = name.trim()
        if (n.isEmpty()) throw IllegalArgumentException("文件夹名称不能为空")
        if (n.length > 30) throw IllegalArgumentException("文件夹名称太长（最多 30 字）")
        if (folderNameExists(n, null)) throw IllegalArgumentException("文件夹已存在")
        val nextOrder = db.rawQuery("SELECT COALESCE(MAX(sort_order), 0) + 1 FROM folders", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 1
        }
        val values = ContentValues().apply {
            put("name", n)
            put("created_at", System.currentTimeMillis())
            put("sort_order", nextOrder)
        }
        db.insertOrThrow("folders", null, values)
    }

    fun renameFolder(folderId: Long, newName: String) = locked {
        val n = newName.trim()
        if (n.isEmpty()) throw IllegalArgumentException("文件夹名称不能为空")
        if (n.length > 30) throw IllegalArgumentException("文件夹名称太长（最多 30 字）")
        val old = listFolders().firstOrNull { it.id == folderId }
            ?: throw IllegalArgumentException("文件夹不存在")
        if (old.name == AppDatabase.DEFAULT_FOLDER_NAME) throw IllegalArgumentException("默认文件夹不能重命名")
        if (folderNameExists(n, folderId)) throw IllegalArgumentException("文件夹已存在")
        val values = ContentValues().apply { put("name", n) }
        db.update("folders", values, "id = ?", arrayOf(folderId.toString()))
    }

    fun deleteFolder(folderId: Long) = locked {
        val folder = listFolders().firstOrNull { it.id == folderId } ?: return@locked
        if (folder.name == AppDatabase.DEFAULT_FOLDER_NAME) {
            throw IllegalArgumentException("默认文件夹不能删除")
        }
        db.beginTransaction()
        try {
            val defaultId = helper.ensureDefaultFolder(db)
            val move = ContentValues().apply { put("folder_id", defaultId) }
            db.update("articles", move, "folder_id = ?", arrayOf(folderId.toString()))
            db.delete("folders", "id = ?", arrayOf(folderId.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun folderNameExists(name: String, excludeId: Long?): Boolean {
        val sql: String
        val args: Array<String>
        if (excludeId == null) {
            sql = "SELECT COUNT(*) FROM folders WHERE name = ?"
            args = arrayOf(name)
        } else {
            sql = "SELECT COUNT(*) FROM folders WHERE name = ? AND id != ?"
            args = arrayOf(name, excludeId.toString())
        }
        return db.rawQuery(sql, args).use { c -> c.moveToFirst() && c.getInt(0) > 0 }
    }

    /**
     * 清空全部文章/文件夹与本地封面（保留 AI 设置）。
     * 与收藏、导入共用互斥锁；DB 清空在事务内完成后才递增清空代次，
     * 使旧代次在途收藏与待撤销快照立即失效；封面删除失败会通过 ClearOutcome 上报。
     */
    fun clearAllData(): ClearOutcome = locked {
        db.beginTransaction()
        try {
            db.delete(DatabaseSchema.TABLE_ANNOTATIONS, null, null)
            db.delete(DatabaseSchema.TABLE_ARTICLE_SNAPSHOTS, null, null)
            db.delete("articles", null, null)
            db.delete("folders", null, null)
            db.delete(DatabaseSchema.TABLE_READING_AIDS, null, null)
            db.delete(DatabaseSchema.TABLE_SUMMARIES, null, null)
            db.delete(DatabaseSchema.TABLE_STAR_GRAPH_CACHE, null, null)
            db.delete(DatabaseSchema.TABLE_TIMELINE_CACHE, null, null)
            db.delete(DatabaseSchema.TABLE_RECOMMENDATIONS, null, null)
            db.delete(DatabaseSchema.TABLE_TAG_WEIGHTS, null, null)
            helper.ensureDefaultFolder(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        // 仅清空事务成功后递增清空代次：旧代次的在途收藏与撤销快照均立即失效
        clearGeneration.onEvent(DataMutationEvent.CLEAR_SUCCEEDED)
        recommendDataGenerationCounter.incrementAndGet()
        progressArbiters.clear()
        var failures = 0
        var documentFailures = 0
        var coverError: String? = null
        val files: List<File>? = try {
            coversDir.listFiles()?.toList()
        } catch (e: Exception) {
            coverError = e.message ?: e.javaClass.simpleName
            null
        }
        if (files != null) {
            for (file in files) {
                try {
                    if (file.exists() && !file.delete()) failures += 1
                } catch (_: Exception) {
                    failures += 1
                }
            }
        }
        // 清空本地导入的 PDF / Word 文档（files/documents/ 下全部文件与空目录）
        val docRoot = try {
            documentsDir.canonicalFile
        } catch (_: Exception) {
            null
        }
        if (docRoot != null && docRoot.exists()) {
            try {
                docRoot.walkBottomUp().forEach { item ->
                    if (item != docRoot) {
                        try {
                            if (item.exists() && !item.delete()) documentFailures += 1
                        } catch (_: Exception) {
                            documentFailures += 1
                        }
                    }
                }
            } catch (_: Exception) {
                documentFailures += 1
            }
        }
        // 同步清理 PDF 独立页数元数据（备份导出会携带 pdf_page_count，空库还原时自动写回）
        try {
            val metaRoot = metaDir
            if (metaRoot.exists()) {
                metaRoot.listFiles()?.forEach { item ->
                    try {
                        if (item.exists() && !item.delete()) documentFailures += 1
                    } catch (_: Exception) {
                        documentFailures += 1
                    }
                }
            }
        } catch (_: Exception) {
            documentFailures += 1
        }
        PdfPageCountStore.clearCacheForTests()
        // 清空全部离线正文快照物理文件（事务已提交，任何旧阅读页回调因代次失效而禁止写回）
        runCatching { snapshotStore.deleteAllFiles() }.onFailure { documentFailures += 1 }
        val outcome = ClearOutcome(
            coverFailures = failures,
            coverError = coverError,
            documentFailures = documentFailures,
        )
        // 数据提交成功后发布全局刷新事件（不依赖会随切页销毁的 Composable 回调）
        DataRefreshBus.notifyChanged()
        outcome
    }

    fun exportJson(): String = locked {
        val root = JSONObject()
        root.put("version", 3)
        root.put("exported_at", System.currentTimeMillis())
        val foldersArr = JSONArray()
        for (f in listFolders()) {
            foldersArr.put(JSONObject().apply {
                put("id", f.id)
                put("name", f.name)
                put("created_at", f.createdAt)
                put("sort_order", f.sortOrder)
            })
        }
        root.put("folders", foldersArr)
        val articlesArr = JSONArray()
        for (a in listArticles(null)) {
            articlesArr.put(JSONObject().apply {
                put("id", a.id)
                put("url", a.url)
                put("title", a.title)
                put("account", a.account)
                if (a.publishTime != null) put("publish_time", a.publishTime) else put("publish_time", JSONObject.NULL)
                put("cover_path", a.coverPath ?: JSONObject.NULL)
                put("summary", a.summary)
                put("tags", JSONArray().apply { a.tags.forEach { put(it) } })
                put("folder_id", a.folderId)
                put("created_at", a.createdAt)
                put("is_read", a.isRead)
                put("is_starred", a.isStarred)
                val state = BackupArticleStatePolicy.fromArticle(a)
                put("item_type", state.itemType)
                if (state.localFilePath != null) put("local_file_path", state.localFilePath) else put("local_file_path", JSONObject.NULL)
                put("progress_percent", state.progressPercent)
                put("progress_page", state.progressPage)
                put("progress_seconds", state.progressSeconds)
                put("last_read_at", state.lastReadAt)
                if (state.pdfPageCount > 0) put("pdf_page_count", state.pdfPageCount)
            })
        }
        root.put("articles", articlesArr)
        val annotationsArr = JSONArray()
        for ((ann, url) in allAnnotationsWithUrlLocked()) {
            annotationsArr.put(JSONObject().apply {
                put("uuid", ann.uuid)
                put("article_url", url)
                put("quote", ann.quote)
                put("prefix", ann.prefix)
                put("suffix", ann.suffix)
                put("start_offset", ann.startOffset)
                put("end_offset", ann.endOffset)
                put("block_index", ann.blockIndex)
                put("content_hash", ann.contentHash)
                put("text_rule_version", ann.textRuleVersion)
                put("color", ann.color)
                put("note", ann.note)
                put("revision", ann.revision)
                put("created_at", ann.createdAt)
                put("updated_at", ann.updatedAt)
            })
        }
        root.put("annotations", annotationsArr)
        root.toString(2)
    }

    private fun allAnnotationsWithUrlLocked(): List<Pair<ArticleAnnotation, String>> {
        val out = ArrayList<Pair<ArticleAnnotation, String>>()
        db.rawQuery(
            "SELECT a.id, a.uuid, a.article_id, a.quote, a.prefix, a.suffix, a.start_offset, a.end_offset, " +
                "a.block_index, a.content_hash, a.text_rule_version, a.color, a.note, a.revision, " +
                "a.created_at, a.updated_at, ar.url " +
                "FROM annotations a JOIN articles ar ON ar.id = a.article_id " +
                "ORDER BY a.article_id ASC, a.created_at ASC, a.id ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val ann = c.toAnnotation()
                out.add(ann to c.getString(16).orEmpty())
            }
        }
        return out
    }

    fun importJson(raw: String): ImportResult {
        // 先完成严格解析与结构校验：无效/损坏/超大备份直接失败，不写库、不递增清空代次、不取消在途收藏
        val precheck = BackupValidator.validateImport(raw)
        if (!precheck.valid) {
            throw IllegalArgumentException(precheck.error ?: "备份文件不是有效的 JSON")
        }
        val rootMap: Map<String, Any?> = try {
            @Suppress("UNCHECKED_CAST")
            MiniJson.parse(raw) as Map<String, Any?>
        } catch (_: Exception) {
            throw IllegalArgumentException("备份文件不是有效的 JSON")
        }
        return locked {
            // 合并导入不改变清空代次，也不取消无关的在途收藏
            clearGeneration.onEvent(DataMutationEvent.IMPORT_SUCCEEDED)
            var outcome: BackupMergeOutcome
            db.beginTransaction()
            try {
                val defaultId = helper.ensureDefaultFolder(db)
                val gateway = AndroidBackupGateway(defaultId)
                outcome = BackupMergeEngine.merge(rootMap, gateway)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            // 导入后 IO 自愈：清理无引用孤儿快照（不动批注，不删除受撤销保护文件）
            runCatching { snapshotStore.heal() }
            val result = ImportResult(
                importedArticles = outcome.importedArticles,
                importedFolders = outcome.importedFolders,
                skippedArticles = outcome.skippedArticles,
                importedAnnotations = outcome.importedAnnotations,
                skippedAnnotations = outcome.skippedAnnotations,
                conflictedAnnotations = outcome.conflictedAnnotations,
            )
            // 导入提交成功后发布全局刷新事件（切页销毁设置页也不会中断/漏刷新）
            DataRefreshBus.notifyChanged()
            result
        }
    }

    /** Android SQLite 网关：把备份文章 JSON 映射为 ContentValues；批注按 UUID 查询/插入。 */
    private inner class AndroidBackupGateway(private val defaultFolderId: Long) : BackupMergeGateway {
        override fun defaultFolderId(): Long = defaultFolderId

        override fun listFolderNames(): Map<String, Long> =
            listFolders().associate { it.name to it.id }

        override fun insertFolder(name: String, createdAt: Long, sortOrder: Int): Long {
            val values = ContentValues().apply {
                put("name", name)
                put("created_at", createdAt)
                put("sort_order", sortOrder)
            }
            return db.insertWithOnConflict("folders", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        }

        override fun findArticleIdByUrl(url: String): Long? = findByUrl(url)?.id

        override fun insertArticle(raw: Map<String, Any?>, mappedFolderId: Long, defaultFolderId: Long): Long {
            val url = (raw["url"] as? String).orEmpty().trim()
            if (url.isEmpty()) return -1L
            val tagsJson = when (val t = raw["tags"]) {
                is List<*> -> JSONArray().apply { t.forEach { if (it is String) put(it) } }.toString()
                is String -> t
                else -> "[]"
            }
            val rawCover = (raw["cover_path"] as? String).orEmpty().trim()
            val coverPath = rawCover.takeIf { it.isNotEmpty() && File(it).exists() }
            val stateMap = HashMap<String, Any?>()
            stateMap["url"] = url
            for (key in listOf("item_type", "local_file_path", "progress_percent", "progress_page", "progress_seconds", "last_read_at", "pdf_page_count")) {
                val v = raw[key]
                if (v != null) stateMap[key] = v
            }
            val state = BackupArticleStatePolicy.decode(stateMap) { path -> resolveRestorableLocalPath(path ?: "") }
            val localFilePath = state.localFilePath
            val itemType = BackupArticleStatePolicy.canonicalDbItemType(state.itemType)
            val progressPercent = state.progressPercent
            val progressPage = state.progressPage
            val progressSeconds = state.progressSeconds
            val lastReadAt = state.lastReadAt
            val pdfPageCount = if (itemType == ItemType.PDF.key) state.pdfPageCount else 0
            if (itemType == ItemType.PDF.key && pdfPageCount > 0) {
                PdfPageCountStore.remember(metaDir, url, pdfPageCount)
            }
            val createdAt = (raw["created_at"] as? Number)?.toLong() ?: System.currentTimeMillis()
            val title = (raw["title"] as? String).orEmpty().ifBlank {
                if (itemType == ItemType.ARTICLE.key) "微信公众号文章" else ItemType.fromKey(itemType).label
            }
            val values = ContentValues().apply {
                put("url", url)
                put("title", title)
                put("account", (raw["account"] as? String).orEmpty())
                val publishTime = (raw["publish_time"] as? Number)?.toLong()
                if (publishTime != null) put("publish_time", publishTime) else putNull("publish_time")
                if (coverPath != null) put("cover_path", coverPath) else putNull("cover_path")
                put("summary", (raw["summary"] as? String).orEmpty())
                put("tags", tagsJson)
                put("folder_id", mappedFolderId)
                put("created_at", createdAt)
                put("is_read", if ((raw["is_read"] as? Boolean) == true) 1 else 0)
                put("is_starred", if ((raw["is_starred"] as? Boolean) == true) 1 else 0)
                put("item_type", itemType)
                if (localFilePath != null) put("local_file_path", localFilePath) else putNull("local_file_path")
                put("progress_percent", progressPercent)
                put("progress_page", progressPage)
                put("progress_seconds", progressSeconds)
                put("last_read_at", lastReadAt)
            }
            return db.insertWithOnConflict("articles", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        }

        override fun findAnnotationByUuid(uuid: String): ArticleAnnotation? =
            queryAnnotationByUuidLocked(uuid)

        override fun articleItemType(articleId: Long): String {
            db.rawQuery("SELECT item_type FROM articles WHERE id = ? LIMIT 1", arrayOf(articleId.toString())).use { c ->
                if (c.moveToFirst()) return c.getString(0).orEmpty().ifBlank { ItemType.ARTICLE.key }
            }
            return ItemType.ARTICLE.key
        }

        override fun countAnnotations(articleId: Long): Int {
            db.rawQuery(
                "SELECT COUNT(*) FROM annotations WHERE article_id = ?",
                arrayOf(articleId.toString()),
            ).use { c -> if (c.moveToFirst()) return c.getInt(0) }
            return 0
        }

        override fun insertAnnotation(articleId: Long, annotation: BackupAnnotationInput): Long {
            val values = ContentValues().apply {
                put("uuid", annotation.uuid)
                put("article_id", articleId)
                put("quote", annotation.quote)
                put("prefix", annotation.prefix)
                put("suffix", annotation.suffix)
                put("start_offset", annotation.startOffset)
                put("end_offset", annotation.endOffset)
                put("block_index", annotation.blockIndex)
                put("content_hash", annotation.contentHash)
                put("text_rule_version", annotation.textRuleVersion)
                put("color", annotation.color)
                put("note", annotation.note)
                put("revision", annotation.revision)
                put("created_at", annotation.createdAt)
                put("updated_at", annotation.updatedAt)
            }
            return db.insertOrThrow(DatabaseSchema.TABLE_ANNOTATIONS, null, values)
        }
    }

    /**
     * 应用级作用域异步清空：即便调用页面（嵌入设置）立即被切页销毁，IO 仍会执行完，
     * 成功后经 DataRefreshBus 通知 MainViewModel 刷新全部 Tab。
     */
    fun clearAllDataAsync(onResult: (Result<ClearOutcome>) -> Unit) {
        appScope.launch {
            val result = runCatching { clearAllData() }
            withContext(Dispatchers.Main.immediate) { onResult(result) }
        }
    }

    /**
     * 应用级作用域异步读取备份文件并导入：切页不取消 IO；
     * 成功后 importJson 内部发布 DataRefreshBus 刷新事件。
     */
    fun importJsonFromUriAsync(uri: Uri, onResult: (Result<ImportResult>) -> Unit) {
        appScope.launch {
            val result = runCatching {
                val input = appContext.contentResolver.openInputStream(uri)
                    ?: throw IllegalArgumentException("无法读取所选文件")
                val text = input.use { readUtf8Limited(it, BackupValidator.MAX_BACKUP_BYTES) }
                importJson(text)
            }
            withContext(Dispatchers.Main.immediate) { onResult(result) }
        }
    }

    /** 流式读取备份 URI：超过 32 MB 立即中止（防 OOM），并严格拒绝无效 UTF-8。 */
    private fun readUtf8Limited(input: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (n == 0) continue
            total += n
            if (total > maxBytes) throw IllegalArgumentException("备份文件过大（超过 32 MB）")
            out.write(buffer, 0, n)
        }
        return BackupValidator.decodeUtf8Strict(out.toByteArray())
    }

    // ---------------------------------------------------------------------
    // DB v3：AI 帮读缓存 / 定期汇总缓存（保留所有 v1.2 数据与事务语义）
    // ---------------------------------------------------------------------

    private sealed interface ReadingAidReadState {
        data object Missing : ReadingAidReadState
        data object Error : ReadingAidReadState
        /** qa_history 等 JSON 损坏：保留原行、禁止删除/覆盖 */
        data object Corrupted : ReadingAidReadState
        data class Found(val aid: ReadingAid) : ReadingAidReadState
    }

    /** 读取缓存行：区分「行不存在」与「读取异常」，读异常绝不当作缺行删除/覆盖 */
    private fun readReadingAidLocked(articleId: Long): ReadingAidReadState {
        try {
            db.rawQuery(
                "SELECT article_id, summary, key_points, quoted_insights, suggested_questions, qa_history, generated_at, expires_at " +
                    "FROM reading_aids WHERE article_id = ? LIMIT 1",
                arrayOf(articleId.toString()),
            ).use { c ->
                if (c.moveToFirst()) {
                    val qaResult = ReadingAidCodec.decodeQaStrict(c.getString(5))
                    if (qaResult is QaDecodeResult.Corrupted) {
                        return ReadingAidReadState.Corrupted
                    }
                    val qaHistory = (qaResult as QaDecodeResult.Ok).entries
                    return ReadingAidReadState.Found(
                        ReadingAid(
                            articleId = c.getLong(0),
                            summary = c.getString(1).orEmpty(),
                            keyPoints = ReadingAidCodec.decodeStrings(c.getString(2)),
                            quotedInsights = ReadingAidCodec.decodeQuotes(c.getString(3)),
                            suggestedQuestions = ReadingAidCodec.decodeStrings(c.getString(4)),
                            qaHistory = qaHistory,
                            generatedAt = c.getLong(6),
                            expiresAt = c.getLong(7),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            return ReadingAidReadState.Error
        }
        return ReadingAidReadState.Missing
    }

    private fun integrityOf(state: ReadingAidReadState): ReadingAidRowIntegrity = when (state) {
        is ReadingAidReadState.Found -> ReadingAidRowIntegrity.OK
        ReadingAidReadState.Missing -> ReadingAidRowIntegrity.MISSING
        ReadingAidReadState.Corrupted -> ReadingAidRowIntegrity.CORRUPTED
        ReadingAidReadState.Error -> ReadingAidRowIntegrity.READ_ERROR
    }

    /**
     * 帮读缓存异常状态上报：qa_history 损坏或读取失败时返回非空说明（行保持原样，绝不删除/覆盖）。
     */
    fun readingAidReadIssue(articleId: Long): String? = locked {
        ReadingAidRowGuard.issueMessage(integrityOf(readReadingAidLocked(articleId)))
    }

    private fun upsertReadingAidLocked(aid: ReadingAid) {
        val values = ContentValues().apply {
            put("article_id", aid.articleId)
            put("summary", aid.summary)
            put("key_points", ReadingAidCodec.encodeStrings(aid.keyPoints))
            put("quoted_insights", ReadingAidCodec.encodeQuotes(aid.quotedInsights))
            put("suggested_questions", ReadingAidCodec.encodeStrings(aid.suggestedQuestions))
            put("qa_history", ReadingAidCodec.encodeQa(aid.qaHistory))
            put("generated_at", aid.generatedAt)
            put("expires_at", aid.expiresAt)
        }
        db.insertWithOnConflict(
            DatabaseSchema.TABLE_READING_AIDS,
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    private fun updateReadingAidColumnsLocked(aid: ReadingAid, includeGenerated: Boolean) {
        val values = ContentValues().apply {
            if (includeGenerated) {
                put("summary", aid.summary)
                put("key_points", ReadingAidCodec.encodeStrings(aid.keyPoints))
                put("quoted_insights", ReadingAidCodec.encodeQuotes(aid.quotedInsights))
                put("suggested_questions", ReadingAidCodec.encodeStrings(aid.suggestedQuestions))
                put("generated_at", aid.generatedAt)
                put("expires_at", aid.expiresAt)
            }
            put("qa_history", ReadingAidCodec.encodeQa(aid.qaHistory))
        }
        db.update(
            DatabaseSchema.TABLE_READING_AIDS,
            values,
            "article_id = ?",
            arrayOf(aid.articleId.toString()),
        )
    }

    /**
     * 读取 AI 帮读缓存：
     * - 可用的生成缓存（7 天内）直接返回；
     * - 已过期/已失效时清理生成列；若保留有问答历史则只清生成列、保留 qa_history，返回 null 触发按需重建；
     * - 无问答历史时才删除整行。
     */
    fun getReadingAid(articleId: Long, now: Long = System.currentTimeMillis()): ReadingAid? = locked {
        val state = readReadingAidLocked(articleId)
        val found = (state as? ReadingAidReadState.Found)?.aid
        val action = ReadingAidReadPolicy.decide(
            readFailed = state is ReadingAidReadState.Error,
            found = found != null,
            usable = found != null && ReadingAidCachePolicy.isUsable(found, now),
            hasQaHistory = found != null && found.qaHistory.isNotEmpty(),
            corrupted = state is ReadingAidReadState.Corrupted,
        )
        return@locked when (action) {
            ReadingAidReadAction.USE_CACHED -> found
            // 读取异常 / 数据损坏：保留整行（含问答历史），不删除、不覆盖
            ReadingAidReadAction.KEEP_ROW_ON_ERROR -> null
            ReadingAidReadAction.PURGE_GENERATED_KEEP_HISTORY -> {
                if (found != null) {
                    val purged = ReadingAidHistoryPolicy.invalidateGenerated(found)
                    updateReadingAidColumnsLocked(purged, includeGenerated = true)
                }
                null
            }
            ReadingAidReadAction.DELETE_ROW -> {
                db.delete(DatabaseSchema.TABLE_READING_AIDS, "article_id = ?", arrayOf(articleId.toString()))
                null
            }
        }
    }

    /** 读取某篇文章保留的问答历史（即使生成缓存已过期/被元数据编辑失效） */
    fun getReadingAidHistory(articleId: Long): List<QaEntry> = locked {
        (readReadingAidLocked(articleId) as? ReadingAidReadState.Found)?.aid?.qaHistory ?: emptyList()
    }

    /**
     * 速览抽屉只读缓存预览：只读取生成列（summary / key_points），不读取也不触碰 qa_history，
     * 不写库、不触网；过期/无生成内容返回 null。
     */
    fun getCachedReadingAidPreview(articleId: Long, now: Long = System.currentTimeMillis()): ReadingAidPreview? {
        if (articleId <= 0L) return null
        return try {
            db.rawQuery(
                "SELECT summary, key_points, generated_at, expires_at FROM reading_aids WHERE article_id = ? LIMIT 1",
                arrayOf(articleId.toString()),
            ).use { c ->
                if (!c.moveToFirst()) return null
                val generatedAt = c.getLong(2)
                val expiresAt = c.getLong(3)
                if (generatedAt <= 0L || expiresAt <= generatedAt || now >= expiresAt) return null
                val summary = c.getString(0).orEmpty().trim()
                val keyPoints = ReadingAidCodec.decodeStrings(c.getString(1))
                if (summary.isEmpty() && keyPoints.isEmpty()) null else ReadingAidPreview(summary, keyPoints)
            }
        } catch (_: Exception) {
            null
        }
    }

    sealed class ReadingAidWriteResult {
        data class Saved(val aid: ReadingAid) : ReadingAidWriteResult()
        data object Stale : ReadingAidWriteResult()
        data object ArticleMissing : ReadingAidWriteResult()
        /** 读取现有缓存异常：拒绝覆盖写入，保护已有问答历史 */
        data object StorageError : ReadingAidWriteResult()
    }

    private fun decideReadingAidWriteLocked(articleId: Long, expectedDataVersion: Long): ReadingAidWriteDecision =
        ReadingAidHistoryPolicy.decideWrite(
            articleExists = findById(articleId) != null,
            expectedVersion = expectedDataVersion,
            currentVersion = clearGeneration.current(),
        )

    private fun rejectedWrite(decision: ReadingAidWriteDecision): ReadingAidWriteResult? = when (decision) {
        ReadingAidWriteDecision.WRITE -> null
        ReadingAidWriteDecision.REJECT_STALE -> ReadingAidWriteResult.Stale
        ReadingAidWriteDecision.REJECT_ARTICLE_MISSING -> ReadingAidWriteResult.ArticleMissing
    }

    /**
     * 保存新生成的 AI 帮读内容（与其它写操作共用互斥锁串行化）：
     * 写入前校验文章仍存在且清空代次未变；按列合并保留已有 qa_history（重新生成不丢历史）。
     */
    fun saveGeneratedReadingAid(aid: ReadingAid, expectedDataVersion: Long): ReadingAidWriteResult = locked {
        rejectedWrite(decideReadingAidWriteLocked(aid.articleId, expectedDataVersion))?.let { return@locked it }
        val state = readReadingAidLocked(aid.articleId)
        if (!ReadingAidRowGuard.mayWrite(integrityOf(state))) return@locked ReadingAidWriteResult.StorageError
        val existing = (state as? ReadingAidReadState.Found)?.aid
        val merged = ReadingAidHistoryPolicy.mergeGenerated(existing, aid)
        upsertReadingAidLocked(merged)
        ReadingAidWriteResult.Saved(merged)
    }

    /**
     * 追加一条问答历史（锁内串行，仅更新 qa_history 列，不覆盖并发生成的帮读内容）：
     * 写入前校验文章仍存在且清空代次未变。
     */
    fun appendReadingAidQa(
        articleId: Long,
        question: String,
        answer: String,
        now: Long,
        expectedDataVersion: Long,
    ): ReadingAidWriteResult = locked {
        rejectedWrite(decideReadingAidWriteLocked(articleId, expectedDataVersion))?.let { return@locked it }
        val q = question.trim()
        val a = answer.trim()
        val state = readReadingAidLocked(articleId)
        if (!ReadingAidRowGuard.mayWrite(integrityOf(state))) return@locked ReadingAidWriteResult.StorageError
        val existing = (state as? ReadingAidReadState.Found)?.aid
        if (q.isEmpty() || a.isEmpty()) {
            return@locked ReadingAidWriteResult.Saved(
                existing ?: ReadingAid(
                    articleId = articleId,
                    summary = "",
                    keyPoints = emptyList(),
                    quotedInsights = emptyList(),
                    suggestedQuestions = emptyList(),
                    generatedAt = 0L,
                    expiresAt = 0L,
                ),
            )
        }
        val entry = QaEntry(q, a, now)
        if (existing != null) {
            val updated = existing.copy(qaHistory = ReadingAidHistoryPolicy.appendQa(existing.qaHistory, entry))
            updateReadingAidColumnsLocked(updated, includeGenerated = false)
            ReadingAidWriteResult.Saved(updated)
        } else {
            val article = findById(articleId)
            val created = ReadingAid(
                articleId = articleId,
                summary = article?.summary.orEmpty(),
                keyPoints = emptyList(),
                quotedInsights = emptyList(),
                suggestedQuestions = emptyList(),
                qaHistory = listOf(entry),
                generatedAt = 0L,
                expiresAt = 0L,
            )
            upsertReadingAidLocked(created)
            ReadingAidWriteResult.Saved(created)
        }
    }

    /** 兼容入口：保存并合并历史（Manager 已改用带代次校验的 saveGeneratedReadingAid） */
    fun saveReadingAid(aid: ReadingAid) {
        locked {
            val state = readReadingAidLocked(aid.articleId)
            if (!ReadingAidRowGuard.mayWrite(integrityOf(state))) return@locked
            val existing = (state as? ReadingAidReadState.Found)?.aid
            upsertReadingAidLocked(ReadingAidHistoryPolicy.mergeGenerated(existing, aid))
        }
    }

    fun deleteReadingAid(articleId: Long) {
        locked { db.delete(DatabaseSchema.TABLE_READING_AIDS, "article_id = ?", arrayOf(articleId.toString())) }
    }

    fun getDigestRecord(summaryType: String, year: Int, weekOfYear: Int, month: Int): DigestRecord? = locked {
        try {
            db.rawQuery(
                "SELECT summary_type, year, week_of_year, month, article_count, read_count, starred_count, " +
                    "hot_tags, generated_summary, generated_at, content_fingerprint FROM summaries " +
                    "WHERE summary_type = ? AND year = ? AND week_of_year = ? AND month = ? LIMIT 1",
                arrayOf(summaryType, year.toString(), weekOfYear.toString(), month.toString()),
            ).use { c ->
                if (c.moveToFirst()) {
                    return@locked DigestRecord(
                        summaryType = c.getString(0),
                        year = c.getInt(1),
                        weekOfYear = c.getInt(2),
                        month = c.getInt(3),
                        articleCount = c.getInt(4),
                        readCount = c.getInt(5),
                        starredCount = c.getInt(6),
                        hotTagsJson = c.getString(7).orEmpty(),
                        generatedSummary = c.getString(8).orEmpty(),
                        generatedAt = c.getLong(9),
                        contentFingerprint = c.getString(10).orEmpty(),
                    )
                }
            }
        } catch (_: Exception) {
        }
        null
    }

    fun saveDigestRecord(record: DigestRecord) {
        locked {
            val values = ContentValues().apply {
                put("summary_type", record.summaryType)
                put("year", record.year)
                put("week_of_year", record.weekOfYear)
                put("month", record.month)
                put("article_count", record.articleCount)
                put("read_count", record.readCount)
                put("starred_count", record.starredCount)
                put("hot_tags", record.hotTagsJson)
                put("generated_summary", record.generatedSummary)
                put("generated_at", record.generatedAt)
                put("content_fingerprint", record.contentFingerprint)
            }
            db.insertWithOnConflict(
                DatabaseSchema.TABLE_SUMMARIES,
                null,
                values,
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }

    fun deleteDigestRecord(summaryType: String, year: Int, weekOfYear: Int, month: Int) {
        locked {
            db.delete(
                DatabaseSchema.TABLE_SUMMARIES,
                "summary_type = ? AND year = ? AND week_of_year = ? AND month = ?",
                arrayOf(summaryType, year.toString(), weekOfYear.toString(), month.toString()),
            )
        }
    }

    // ------------------------------------------------------------------
    // 每日推荐（DB v6：feed_sources / recommendations / tag_weights）
    // ------------------------------------------------------------------

    fun recommendationsEnabled(): Boolean = recommendPrefs.isEnabled()

    fun setRecommendationsEnabled(enabled: Boolean) {
        recommendPrefs.setEnabled(enabled)
        DataRefreshBus.notifyChanged()
    }

    fun keywordsOverride(): String = recommendPrefs.keywordsOverride()

    fun saveKeywordsOverride(raw: String) {
        recommendPrefs.setKeywordsOverride(raw)
    }

    fun newRecommendManager(): RecommendManager = RecommendManager(
        store = this,
        fetcher = SafeFeedFetcher(client, isOnline = ::isNetworkOnline),
        keywordsOverride = { recommendPrefs.keywordsOverride() },
        aiProvider = { rec -> summarizeRecommendationWithAi(rec) },
        briefProvider = ::requestBriefAi,
        briefReady = { settingsStore.loadAiConfig().isReady },
        autoBriefEnabled = { ViewModeStore(appContext).loadAutoBrief() },
        briefModel = { settingsStore.loadAiConfig().model },
        briefConfigVersion = {
            val cfg = settingsStore.loadAiConfig()
            if (!cfg.isReady) "none"
            else "${cfg.baseUrl.trim()}|${cfg.model.trim()}|${cfg.apiKey.hashCode()}"
        },
    )

    private fun isNetworkOnline(): Boolean = try {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val network = cm?.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Exception) {
        true
    }

    /** AI 中文要点请求（OpenAI 兼容，temperature=0.1，30s 超时；仅发送公开标题+摘要） */
    private fun requestBriefAi(system: String, user: String, timeoutSeconds: Long): String? {
        val config = settingsStore.loadAiConfig()
        if (!config.isReady) return null
        return try {
            AiChatClient(client).chat(
                config, system = system, user = user, temperature = 0.1, timeoutSeconds = timeoutSeconds,
            )
        } catch (e: AiCallException) {
            val msg = e.message ?: "AI 请求失败"
            val fatal = msg.contains("HTTP 401") || msg.contains("HTTP 403") || msg.contains("HTTP 429") ||
                msg.contains("API Key 无效") || msg.contains("请求过于频繁")
            throw BriefAiCallException(msg, fatal)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw BriefAiCallException(e.message ?: "AI 请求失败", false)
        }
    }

    private fun summarizeRecommendationWithAi(rec: Recommendation): RecommendAiResult {
        val config = settingsStore.loadAiConfig()
        if (!config.isReady) return RecommendAiResult.NotConfigured
        return try {
            val chat = AiChatClient(client)
            val system = "你是一个严谨的中文科研文献助手。请根据用户提供的论文标题和摘要，用 30 到 60 字中文概括其核心内容；" +
                "只能依据给定内容，不得编造原文没有的数据或结论；只输出简介正文，不要输出标签、标题或任何解释。"
            val user = buildString {
                append("标题：").append(rec.title.trim()).append('\n')
                val desc = rec.description.trim()
                if (desc.isNotEmpty()) {
                    append("摘要：").append(desc.take(1500))
                } else {
                    append("摘要：（原文未提供摘要，请仅根据标题谨慎概括，不要补充未给出的信息）")
                }
            }
            val text = chat.chat(config, system = system, user = user, temperature = 0.2, timeoutSeconds = 25L)
            val clean = text.replace(Regex("\\s+"), " ").trim().take(240)
            if (clean.isEmpty()) RecommendAiResult.Failure("AI 返回为空") else RecommendAiResult.Success(clean)
        } catch (e: Exception) {
            RecommendAiResult.Failure(e.message ?: "AI 请求失败")
        }
    }

    private fun Cursor.toFeedSource(): FeedSource {
        val fetchedIdx = getColumnIndexOrThrow("last_fetched_at")
        val attemptIdx = getColumnIndexOrThrow("last_attempt_at")
        val errorIdx = getColumnIndexOrThrow("last_error")
        return FeedSource(
            id = getLong(getColumnIndexOrThrow("id")),
            name = getString(getColumnIndexOrThrow("name")).orEmpty(),
            type = getString(getColumnIndexOrThrow("type")).orEmpty(),
            url = getString(getColumnIndexOrThrow("url")).orEmpty(),
            enabled = getInt(getColumnIndexOrThrow("enabled")) != 0,
            lastFetchedAt = if (isNull(fetchedIdx)) null else getLong(fetchedIdx),
            createdAt = getLong(getColumnIndexOrThrow("created_at")),
            lastAttemptAt = if (isNull(attemptIdx)) null else getLong(attemptIdx),
            lastError = if (isNull(errorIdx)) null else getString(errorIdx),
        )
    }

    private fun queryFeedSource(where: String, args: Array<String>): FeedSource? {
        db.rawQuery(
            "SELECT id, name, type, url, enabled, last_fetched_at, created_at, last_attempt_at, last_error " +
                "FROM feed_sources WHERE $where LIMIT 1",
            args,
        ).use { c ->
            if (c.moveToFirst()) return c.toFeedSource()
        }
        return null
    }

    override fun listFeedSources(): List<FeedSource> {
        val out = ArrayList<FeedSource>()
        db.rawQuery(
            "SELECT id, name, type, url, enabled, last_fetched_at, created_at, last_attempt_at, last_error " +
                "FROM feed_sources ORDER BY id ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) out.add(c.toFeedSource())
        }
        return out
    }

    override fun addFeedSource(name: String, type: String, url: String, nowMs: Long): FeedSource = locked {
        val values = ContentValues().apply {
            put("name", name)
            put("type", type)
            put("url", url)
            put("enabled", 1)
            putNull("last_fetched_at")
            putNull("last_attempt_at")
            putNull("last_error")
            put("created_at", nowMs)
        }
        val id = try {
            db.insertOrThrow("feed_sources", null, values)
        } catch (_: SQLiteConstraintException) {
            -1L
        }
        if (id >= 0L) {
            queryFeedSource("id = ?", arrayOf(id.toString())) ?: throw IllegalStateException("保存推荐源失败")
        } else {
            queryFeedSource("url = ?", arrayOf(url)) ?: throw IllegalStateException("推荐源已存在或保存失败")
        }
    }

    /**
     * 与批量刷新写入共用 mutationLock：避免「刷新已在锁内校验来源启用 → 停用源提交」
     * 之间的窄窗口，确保停用后旧刷新批次不会继续写入或更新 last_fetched_at。
     */
    override fun updateFeedSourceEnabled(id: Long, enabled: Boolean): Boolean = locked {
        val values = ContentValues().apply { put("enabled", if (enabled) 1 else 0) }
        db.update("feed_sources", values, "id = ?", arrayOf(id.toString())) > 0
    }

    override fun updateFeedSourceLastFetched(id: Long, fetchedAt: Long): Boolean = locked {
        val values = ContentValues().apply { put("last_fetched_at", fetchedAt) }
        db.update("feed_sources", values, "id = ?", arrayOf(id.toString())) > 0
    }

    override fun recordSourceAttempt(
        expectedGeneration: Long,
        sourceId: Long,
        attemptAt: Long,
        errorEncoded: String?,
    ): Boolean = locked {
        if (recommendDataGenerationCounter.get() != expectedGeneration) return@locked false
        val exists = db.rawQuery(
            "SELECT 1 FROM feed_sources WHERE id = ? LIMIT 1",
            arrayOf(sourceId.toString()),
        ).use { c -> c.moveToFirst() }
        if (!exists) return@locked false
        val values = ContentValues().apply {
            put("last_attempt_at", attemptAt)
            if (errorEncoded == null) {
                put("last_fetched_at", attemptAt)
                putNull("last_error")
            } else {
                put("last_error", errorEncoded)
            }
        }
        db.update("feed_sources", values, "id = ?", arrayOf(sourceId.toString())) > 0
    }

    override fun latestItemAtBySource(): Map<Long, Long> {
        val out = HashMap<Long, Long>()
        // P1-2：过滤/回退旧库未来脏日期（> now），避免设置页「最近条目」显示 2027 等未来日期；不改旧数据。
        val now = System.currentTimeMillis()
        val args = arrayOf(now.toString(), now.toString(), now.toString())
        db.rawQuery(RecommendRefreshPolicy.LATEST_ITEM_SQL, args).use { c ->
            while (c.moveToNext()) {
                if (!c.isNull(1)) out[c.getLong(0)] = c.getLong(1)
            }
        }
        return out
    }

    override fun deleteCustomFeedSource(id: Long): Boolean = locked {
        db.beginTransaction()
        try {
            val type = db.rawQuery(
                "SELECT type, url FROM feed_sources WHERE id = ? LIMIT 1",
                arrayOf(id.toString()),
            ).use { c ->
                if (c.moveToFirst()) c.getString(0).orEmpty().lowercase() to c.getString(1).orEmpty() else null
            }
            if (type == null || (type.first != "rss" && type.first != "atom") ||
                RecommendRefreshPolicy.isBuiltInSource(type.second)
            ) {
                db.setTransactionSuccessful()
                return@locked false
            }
            db.delete(DatabaseSchema.TABLE_RECOMMENDATIONS, "source_id = ?", arrayOf(id.toString()))
            val rows = db.delete("feed_sources", "id = ?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
            rows > 0
        } finally {
            db.endTransaction()
        }
    }

    private fun Cursor.toRecommendation(): Recommendation {
        val publishedIdx = getColumnIndexOrThrow("published_at")
        val aiIdx = getColumnIndexOrThrow("ai_summary")
        val briefAtIdx = getColumnIndexOrThrow("brief_at")
        val briefModelIdx = getColumnIndexOrThrow("brief_model")
        val dedupeIdx = getColumnIndexOrThrow("dedupe_key")
        return Recommendation(
            id = getLong(getColumnIndexOrThrow("id")),
            sourceId = getLong(getColumnIndexOrThrow("source_id")),
            externalId = getString(getColumnIndexOrThrow("external_id")).orEmpty(),
            title = getString(getColumnIndexOrThrow("title")).orEmpty(),
            description = getString(getColumnIndexOrThrow("description")).orEmpty(),
            url = getString(getColumnIndexOrThrow("url")).orEmpty(),
            publishedAt = if (isNull(publishedIdx)) null else getLong(publishedIdx),
            matchTags = parseTags(getString(getColumnIndexOrThrow("match_tags"))),
            aiSummary = if (isNull(aiIdx)) null else getString(aiIdx),
            isRead = getInt(getColumnIndexOrThrow("is_read")) != 0,
            isStarred = getInt(getColumnIndexOrThrow("is_starred")) != 0,
            importedToLibrary = getInt(getColumnIndexOrThrow("imported_to_library")) != 0,
            createdAt = getLong(getColumnIndexOrThrow("created_at")),
            sourceName = getString(getColumnIndexOrThrow("source_name")).orEmpty(),
            sourceType = getString(getColumnIndexOrThrow("source_type")).orEmpty(),
            titleZh = getString(getColumnIndexOrThrow("title_zh")),
            summaryZh = getString(getColumnIndexOrThrow("summary_zh")),
            zhKind = getString(getColumnIndexOrThrow("zh_kind")),
            lang = getString(getColumnIndexOrThrow("lang")),
            briefContent = getString(getColumnIndexOrThrow("brief_content")),
            briefPurpose = getString(getColumnIndexOrThrow("brief_purpose")),
            briefKind = getString(getColumnIndexOrThrow("brief_kind")).orEmpty().ifBlank { RecommendBriefKind.NONE },
            briefVersion = getInt(getColumnIndexOrThrow("brief_version")),
            briefAt = if (isNull(briefAtIdx)) null else getLong(briefAtIdx),
            briefModel = if (isNull(briefModelIdx)) null else getString(briefModelIdx),
            briefAttempts = getInt(getColumnIndexOrThrow("brief_attempts")),
            dedupeKey = if (isNull(dedupeIdx)) null else getString(dedupeIdx),
        )
    }

    override fun recommendationExists(externalId: String): Boolean {
        if (externalId.isBlank()) return false
        db.rawQuery(
            "SELECT 1 FROM recommendations WHERE external_id = ? LIMIT 1",
            arrayOf(externalId),
        ).use { c ->
            return c.moveToFirst()
        }
    }

    private val recommendationSelect =
        "SELECT r.*, s.name AS source_name, s.type AS source_type " +
            "FROM recommendations r LEFT JOIN feed_sources s ON s.id = r.source_id"

    override fun getRecommendation(id: Long): Recommendation? = locked {
        syncRecommendationImportedLocked()
        db.rawQuery("$recommendationSelect WHERE r.id = ? LIMIT 1", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) c.toRecommendation() else null
        }
    }

    private fun localizedValues(rec: Recommendation) = ContentValues().apply {
        put("title_zh", rec.titleZh)
        put("summary_zh", rec.summaryZh)
        put("zh_kind", rec.zhKind)
        put("lang", rec.lang)
    }

    private fun briefValues(rec: Recommendation) = ContentValues().apply {
        if (rec.briefContent != null) put("brief_content", rec.briefContent) else putNull("brief_content")
        if (rec.briefPurpose != null) put("brief_purpose", rec.briefPurpose) else putNull("brief_purpose")
        put("brief_kind", rec.briefKind)
        put("brief_version", rec.briefVersion)
        if (rec.briefAt != null) put("brief_at", rec.briefAt) else putNull("brief_at")
        if (rec.briefModel != null) put("brief_model", rec.briefModel) else putNull("brief_model")
        put("brief_attempts", rec.briefAttempts)
        if (rec.dedupeKey != null) put("dedupe_key", rec.dedupeKey) else putNull("dedupe_key")
    }

    private fun backfillRecommendationsLocked() {
        // 运行时懒回填（不在迁移 SQL 里 UPDATE）：按批 ≤200 条，永不覆盖 brief_kind='ai' 行。
        var guard = 0
        while (guard++ < 100) {
            val batch = db.rawQuery(
                "$recommendationSelect WHERE r.brief_kind <> 'ai' AND (r.zh_kind = 'none' OR r.brief_version < ?) LIMIT 200",
                arrayOf(RecommendBrief.VERSION.toString()),
            ).use { c ->
                buildList { while (c.moveToNext()) add(c.toRecommendation()) }
            }
            if (batch.isEmpty()) return
            db.beginTransaction()
            var changed = 0
            try {
                for (old in batch) {
                    val localized = RecommendZh.enrich(old)
                    val preservedTitle = if (old.zhKind == RecommendZhKind.AI && !old.titleZh.isNullOrBlank()) {
                        localized.copy(titleZh = old.titleZh, zhKind = RecommendZhKind.AI)
                    } else {
                        localized
                    }
                    val aiSummary = old.aiSummary?.trim()?.takeIf { it.isNotEmpty() }
                    val rec = if (aiSummary != null) {
                        preservedTitle.copy(
                            briefContent = aiSummary,
                            briefPurpose = null,
                            briefKind = RecommendBriefKind.AI,
                            briefVersion = RecommendBrief.VERSION,
                            briefAttempts = 0,
                        )
                    } else {
                        val keepAttempts = if (localized.briefKind == old.briefKind) old.briefAttempts else 0
                        preservedTitle.copy(
                            briefKind = preservedTitle.briefKind,
                            briefVersion = RecommendBrief.VERSION,
                            briefAttempts = keepAttempts,
                        )
                    }
                    val values = localizedValues(rec).apply {
                        val bv = briefValues(rec)
                        putAll(bv)
                    }
                    changed += db.update(
                        "recommendations", values, "id = ? AND brief_kind <> 'ai'",
                        arrayOf(rec.id.toString()),
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            if (changed == 0 || batch.size < 200) return
        }
    }

    override fun listRecommendations(sourceType: String?): List<Recommendation> = locked {
        syncRecommendationImportedLocked()
        backfillRecommendationsLocked()
        val out = ArrayList<Recommendation>()
        val type = sourceType?.trim()?.lowercase().orEmpty()
        val where = when (type) {
            "", "all" -> ""
            "rss" -> " WHERE s.type IN ('rss', 'atom')"
            else -> " WHERE s.type = ?"
        }
        val sql = "$recommendationSelect$where ORDER BY COALESCE(r.published_at, r.created_at) DESC, r.id DESC"
        val args = if (where.contains('?')) arrayOf(type) else null
        db.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) out.add(c.toRecommendation())
        }
        RecommendZh.rank(out, listTagWeights().associate { it.tagName to it.weight }, System.currentTimeMillis())
    }

    private fun recommendationValues(rec: Recommendation): ContentValues =
        localizedValues(rec).apply {
            put("source_id", rec.sourceId)
            put("external_id", rec.externalId)
            put("title", rec.title)
            put("description", rec.description)
            put("url", rec.url)
            if (rec.publishedAt != null) put("published_at", rec.publishedAt) else putNull("published_at")
            put("match_tags", JSONArray().apply { rec.matchTags.forEach { put(it) } }.toString())
            if (rec.aiSummary != null) put("ai_summary", rec.aiSummary) else putNull("ai_summary")
            put("is_read", if (rec.isRead) 1 else 0)
            put("is_starred", if (rec.isStarred) 1 else 0)
            put("imported_to_library", if (rec.importedToLibrary) 1 else 0)
            put("created_at", rec.createdAt)
            putAll(briefValues(rec))
        }

    override fun insertRecommendation(rec: Recommendation): Long = locked {
        val values = recommendationValues(rec)
        try {
            db.insertWithOnConflict("recommendations", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        } catch (_: SQLiteConstraintException) {
            -1L
        }
    }

    override fun recommendDataGeneration(): Long = recommendDataGenerationCounter.get()

    /**
     * 在 mutationLock 锁内原子校验：当前代次 == expectedGeneration 且目标源仍存在并启用；
     * 任一不满足即静默返回 skipped=true（不写库、不抛异常）；否则批量写入（逐条捕获
     * SQLiteConstraintException 防止并发删源/重复 external_id 触发崩溃）并更新 last_fetched_at。
     */
    override fun writeRecommendationsForSource(
        expectedGeneration: Long,
        sourceId: Long,
        nowMs: Long,
        items: List<Recommendation>,
    ): RecommendWriteOutcome = locked {
        if (recommendDataGenerationCounter.get() != expectedGeneration) {
            return@locked RecommendWriteOutcome(added = 0, skipped = true)
        }
        val source = queryFeedSource("id = ? AND enabled = 1", arrayOf(sourceId.toString()))
            ?: return@locked RecommendWriteOutcome(added = 0, skipped = true)
        db.beginTransaction()
        try {
            var added = 0
            for (rec in items) {
                val safeUrl = FeedParser.sanitizeUrl(rec.url) ?: continue
                val externalId = rec.externalId.trim().ifBlank { safeUrl }
                if (externalId.isBlank()) continue
                try {
                    if (recommendationExists(externalId)) continue
                    val dedupeKey = rec.dedupeKey
                        ?: RecommendBrief.computeDedupeKey(rec.title, externalId, safeUrl)
                    if (dedupeKey != null && dedupeKeyExistsLocked(dedupeKey)) continue
                    val values = recommendationValues(
                        rec.copy(
                            sourceId = source.id, externalId = externalId, url = safeUrl,
                            dedupeKey = dedupeKey,
                        ),
                    )
                    val newId = db.insertWithOnConflict("recommendations", null, values, SQLiteDatabase.CONFLICT_IGNORE)
                    if (newId >= 0L) added++
                } catch (_: SQLiteConstraintException) {
                    // 并发删源/重复 external_id 等约束冲突：按条跳过，绝不闪退
                }
            }
            val mark = ContentValues().apply {
                put("last_fetched_at", nowMs)
                put("last_attempt_at", nowMs)
                putNull("last_error")
            }
            db.update("feed_sources", mark, "id = ?", arrayOf(source.id.toString()))
            db.setTransactionSuccessful()
            RecommendWriteOutcome(added = added, skipped = false)
        } finally {
            db.endTransaction()
        }
    }

    private fun dedupeKeyExistsLocked(dedupeKey: String): Boolean {
        if (dedupeKey.isBlank()) return false
        db.rawQuery(
            "SELECT 1 FROM recommendations WHERE dedupe_key = ? LIMIT 1",
            arrayOf(dedupeKey),
        ).use { c ->
            return c.moveToFirst()
        }
    }

    override fun listPendingBriefs(limit: Int): List<Recommendation> {
        val out = ArrayList<Recommendation>()
        db.rawQuery(
            "$recommendationSelect WHERE r.brief_kind IN ('extract', 'native') " +
                "AND r.brief_attempts < ? AND r.brief_content IS NOT NULL " +
                "ORDER BY COALESCE(r.published_at, r.created_at) DESC, r.id DESC LIMIT ?",
            arrayOf(RecommendBrief.MAX_AUTO_ATTEMPTS.toString(), limit.coerceIn(1, 500).toString()),
        ).use { c ->
            while (c.moveToNext()) out.add(c.toRecommendation())
        }
        return out
    }

    override fun updateRecommendationBriefIfCurrent(
        expectedGeneration: Long,
        id: Long,
        externalId: String,
        content: String,
        purpose: String?,
        titleZh: String?,
        model: String?,
        atMs: Long,
    ): Boolean = locked {
        if (recommendDataGenerationCounter.get() != expectedGeneration) return@locked false
        val current = db.rawQuery(
            "$recommendationSelect WHERE r.id = ? AND r.external_id = ? " +
                "AND s.id IS NOT NULL AND s.enabled = 1 LIMIT 1",
            arrayOf(id.toString(), externalId),
        ).use { c -> if (c.moveToFirst()) c.toRecommendation() else null }
            ?: return@locked false
        val values = ContentValues().apply {
            put("brief_content", content.trim().take(RecommendBrief.MAX_CONTENT_STORAGE))
            if (purpose != null && purpose.isNotBlank()) {
                put("brief_purpose", purpose.trim().take(RecommendBrief.MAX_PURPOSE_STORAGE))
            } else {
                putNull("brief_purpose")
            }
            put("brief_kind", RecommendBriefKind.AI)
            put("brief_version", RecommendBrief.VERSION)
            put("brief_at", atMs)
            if (model != null && model.isNotBlank()) put("brief_model", model) else putNull("brief_model")
            put("brief_attempts", 0)
            if (!titleZh.isNullOrBlank()) {
                put("title_zh", titleZh.trim())
                if (current.zhKind != RecommendZhKind.NATIVE && current.lang?.trim()?.lowercase() != "zh") {
                    put("zh_kind", RecommendZhKind.AI)
                }
            }
        }
        db.update(
            "recommendations", values, "id = ? AND external_id = ?",
            arrayOf(id.toString(), externalId),
        ) == 1
    }

    override fun markBriefAttemptIfCurrent(
        expectedGeneration: Long,
        id: Long,
        externalId: String,
    ): Boolean = locked {
        if (recommendDataGenerationCounter.get() != expectedGeneration) return@locked false
        val attempts = db.rawQuery(
            "SELECT brief_attempts FROM recommendations WHERE id = ? AND external_id = ? AND brief_kind <> 'ai'",
            arrayOf(id.toString(), externalId),
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else null } ?: return@locked false
        val values = ContentValues().apply { put("brief_attempts", attempts + 1) }
        db.update(
            "recommendations", values, "id = ? AND external_id = ? AND brief_kind <> 'ai'",
            arrayOf(id.toString(), externalId),
        ) > 0
    }

    override fun resetRecommendationBriefAttempts(expectedGeneration: Long, id: Long, externalId: String): Boolean = locked {
        if (recommendDataGenerationCounter.get() != expectedGeneration) return@locked false
        val values = ContentValues().apply { put("brief_attempts", 0) }
        db.update(
            "recommendations", values, "id = ? AND external_id = ?",
            arrayOf(id.toString(), externalId),
        ) > 0
    }

    override fun setRecommendationRead(id: Long, read: Boolean): Boolean = locked {
        val values = ContentValues().apply { put("is_read", if (read) 1 else 0) }
        db.update("recommendations", values, "id = ?", arrayOf(id.toString())) > 0
    }

    override fun setRecommendationStarred(id: Long, starred: Boolean): Boolean = locked {
        val values = ContentValues().apply { put("is_starred", if (starred) 1 else 0) }
        db.update("recommendations", values, "id = ?", arrayOf(id.toString())) > 0
    }

    override fun setRecommendationAiSummary(id: Long, summary: String): Boolean = locked {
        val values = ContentValues().apply { put("ai_summary", summary) }
        db.update("recommendations", values, "id = ?", arrayOf(id.toString())) > 0
    }

    override fun listArticleTagStats(): List<ArticleTagStat> {
        val out = ArrayList<ArticleTagStat>()
        db.rawQuery("SELECT tags, is_read, is_starred FROM articles", null).use { c ->
            while (c.moveToNext()) {
                out.add(
                    ArticleTagStat(
                        tags = parseTags(c.getString(0)),
                        isRead = c.getInt(1) != 0,
                        isStarred = c.getInt(2) != 0,
                    ),
                )
            }
        }
        return out
    }

    override fun replaceTagWeightsIfCurrent(expectedGeneration: Long, weights: List<TagWeight>): Boolean = locked {
        if (recommendDataGeneration() != expectedGeneration) return@locked false
        db.beginTransaction()
        try {
            db.delete(DatabaseSchema.TABLE_TAG_WEIGHTS, null, null)
            for (w in weights) {
                val values = ContentValues().apply {
                    put("tag_name", w.tagName)
                    put("weight", w.weight)
                    if (w.lastUsedAt != null) put("last_used_at", w.lastUsedAt) else putNull("last_used_at")
                }
                db.insertWithOnConflict("tag_weights", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
            true
        } finally {
            db.endTransaction()
        }
    }

    override fun listTagWeights(): List<TagWeight> {
        val out = ArrayList<TagWeight>()
        db.rawQuery(
            "SELECT tag_name, weight, last_used_at FROM tag_weights ORDER BY weight DESC, tag_name ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val lastIdx = c.getColumnIndexOrThrow("last_used_at")
                out.add(TagWeight(c.getString(0), c.getDouble(1), if (c.isNull(lastIdx)) null else c.getLong(lastIdx)))
            }
        }
        return out
    }

    override fun importRecommendationToLibrary(
        expectedGeneration: Long,
        rec: Recommendation,
        sourceLabel: String,
        nowMs: Long,
    ): RecommendationImportOutcome = locked {
        val rejected = RecommendationImportOutcome(null, alreadyInLibrary = false, alreadyImported = false)
        if (recommendDataGeneration() != expectedGeneration) return@locked rejected
        db.beginTransaction()
        try {
            // 用实时行构建收藏。内连接同时拒绝已删源留下的孤立推荐。
            val current = db.rawQuery(
                CURRENT_RECOMMENDATION_SQL,
                arrayOf(rec.id.toString(), rec.url, rec.sourceId.toString()),
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.toRecommendation() else null
            } ?: return@locked rejected
            val existing = findByUrl(current.url)
            val article = existing ?: run {
                val folderId = helper.ensureDefaultFolder(db)
                val summary = when (current.briefKind) {
                    RecommendBriefKind.AI -> {
                        val content = current.briefContent?.takeIf { it.isNotBlank() }
                        val purpose = current.briefPurpose?.takeIf { it.isNotBlank() }
                        if (content != null && purpose != null) "$content\n目的：$purpose" else content
                    }
                    RecommendBriefKind.NATIVE -> current.briefContent?.takeIf { it.isNotBlank() }
                    else -> null
                } ?: current.description
                val values = ContentValues().apply {
                    put("url", current.url)
                    put("title", current.title.ifBlank { "推荐文章" })
                    put("account", sourceLabel)
                    put("publish_time", current.publishedAt)
                    putNull("cover_path")
                    put("summary", summary)
                    put("tags", JSONArray().apply { current.matchTags.forEach { put(it) } }.toString())
                    put("folder_id", folderId)
                    put("created_at", nowMs)
                    put("is_read", 0)
                    put("is_starred", 0)
                    put("item_type", ItemType.ARTICLE.key)
                }
                val id = db.insertOrThrow("articles", null, values)
                findById(id) ?: return@locked rejected
            }
            if (!current.importedToLibrary) {
                val mark = ContentValues().apply { put("imported_to_library", 1) }
                if (db.update("recommendations", mark, "id = ?", arrayOf(current.id.toString())) != 1) {
                    return@locked rejected
                }
            }
            db.setTransactionSuccessful()
            RecommendationImportOutcome(article, alreadyInLibrary = existing != null, alreadyImported = current.importedToLibrary)
        } catch (_: SQLiteConstraintException) {
            rejected
        } finally {
            db.endTransaction()
        }
    }

    private fun Cursor.toArticle(): Article {
        val publishIdx = getColumnIndexOrThrow("publish_time")
        val publishTime = if (isNull(publishIdx)) null else getLong(publishIdx)
        val coverIdx = getColumnIndexOrThrow("cover_path")
        val coverPath = if (isNull(coverIdx)) null else getString(coverIdx)
        val article = Article(
            id = getLong(getColumnIndexOrThrow("id")),
            url = getString(getColumnIndexOrThrow("url")),
            title = getString(getColumnIndexOrThrow("title")),
            account = getString(getColumnIndexOrThrow("account")).orEmpty(),
            publishTime = publishTime,
            coverPath = coverPath,
            summary = getString(getColumnIndexOrThrow("summary")).orEmpty(),
            tags = parseTags(getString(getColumnIndexOrThrow("tags"))),
            folderId = getLong(getColumnIndexOrThrow("folder_id")),
            createdAt = getLong(getColumnIndexOrThrow("created_at")),
            isRead = getInt(getColumnIndexOrThrow("is_read")) != 0,
            isStarred = getInt(getColumnIndexOrThrow("is_starred")) != 0,
            itemType = getString(getColumnIndexOrThrow("item_type")).orEmpty().ifBlank { ItemType.ARTICLE.key },
            localFilePath = getColumnIndexOrThrow("local_file_path").let { if (isNull(it)) null else getString(it) },
            progressPercent = getInt(getColumnIndexOrThrow("progress_percent")).coerceIn(0, 100),
            progressPage = getInt(getColumnIndexOrThrow("progress_page")).coerceAtLeast(0),
            progressSeconds = getInt(getColumnIndexOrThrow("progress_seconds")).coerceAtLeast(0),
            lastReadAt = getLong(getColumnIndexOrThrow("last_read_at")).coerceAtLeast(0L),
        )
        return if (article.itemTypeEnum == ItemType.PDF) {
            article.copy(
                pdfPageCount = PdfPageCountStore.resolve(
                    baseDir = metaDir,
                    url = article.url,
                    localFilePath = article.localFilePath,
                    fallbackSummary = article.summary,
                    pageCountReader = { path -> readPdfPageCount(path) },
                ),
            )
        } else {
            article
        }
    }

    private fun parseTags(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val t = arr.optString(i).trim()
                if (t.isNotEmpty()) out.add(t)
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }
}

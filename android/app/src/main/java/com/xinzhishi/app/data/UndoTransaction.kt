package com.xinzhishi.app.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * 撤销恢复/删除的事务执行抽象：
 * - Android 侧由 SQLiteDatabase 实现（真实 beginTransaction/setTransactionSuccessful/endTransaction）；
 * - JVM 单测由 JDBC 实现，以便对首条批注、中间批注、快照行、推荐同步逐点注入失败并验证回滚/重试。
 */
internal interface SqlTransaction {
    fun queryLong(sql: String, args: List<Any?> = emptyList()): Long?
    fun execute(sql: String, args: List<Any?> = emptyList())
    fun insert(table: String, values: List<Pair<String, Any?>>): Long
    fun <T> transaction(block: () -> T): T
}

internal class AndroidSqlTransaction(private val db: SQLiteDatabase) : SqlTransaction {
    override fun queryLong(sql: String, args: List<Any?>): Long? {
        val selectionArgs = args.map { it?.toString() ?: "null" }.toTypedArray()
        db.rawQuery(sql, selectionArgs).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) return c.getLong(0)
        }
        return null
    }

    override fun execute(sql: String, args: List<Any?>) {
        if (args.isEmpty()) db.execSQL(sql) else db.execSQL(sql, args.toTypedArray())
    }

    override fun insert(table: String, values: List<Pair<String, Any?>>): Long {
        val cv = ContentValues()
        for ((k, v) in values) {
            when (v) {
                null -> cv.putNull(k)
                is String -> cv.put(k, v)
                is Long -> cv.put(k, v)
                is Int -> cv.put(k, v)
                is Double -> cv.put(k, v)
                is Boolean -> cv.put(k, if (v) 1 else 0)
                else -> cv.put(k, v.toString())
            }
        }
        return db.insertOrThrow(table, null, cv)
    }

    override fun <T> transaction(block: () -> T): T {
        db.beginTransaction()
        try {
            val result = block()
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }
}

internal object UndoTransactionOps {
    private val ARTICLE_QUERY = "SELECT id FROM articles WHERE id = ? LIMIT 1"
    private val ANNOTATION_QUERY = "SELECT id FROM annotations WHERE id = ? LIMIT 1"

    private fun ensureDefaultFolder(tx: SqlTransaction): Long {
        tx.queryLong("SELECT id FROM folders WHERE name = ? LIMIT 1", listOf(DatabaseSchema.DEFAULT_FOLDER_NAME))
            ?.let { return it }
        return tx.insert(
            "folders",
            listOf(
                "name" to DatabaseSchema.DEFAULT_FOLDER_NAME,
                "created_at" to System.currentTimeMillis(),
                "sort_order" to 0,
            ),
        )
    }

    private fun articleValues(a: Article, readAt: Long?, folderId: Long): List<Pair<String, Any?>> = buildList {
        add("url" to a.url)
        add("title" to a.title)
        add("account" to a.account)
        add("publish_time" to a.publishTime)
        add("cover_path" to a.coverPath)
        add("summary" to a.summary)
        add("tags" to tagsJson(a.tags))
        add("folder_id" to folderId)
        add("created_at" to a.createdAt)
        add("is_read" to if (a.isRead) 1 else 0)
        add("is_starred" to if (a.isStarred) 1 else 0)
        add("read_at" to readAt)
        add("item_type" to a.itemType)
        add("local_file_path" to a.localFilePath)
        add("progress_percent" to ReadingProgressPolicy.normalize(a.progressPercent))
        add("progress_page" to a.progressPage.coerceAtLeast(0))
        add("progress_seconds" to a.progressSeconds.coerceAtLeast(0))
        add("last_read_at" to a.lastReadAt.coerceAtLeast(0L))
    }

    private fun tagsJson(tags: List<String>): String {
        val sb = StringBuilder("[")
        for ((i, tag) in tags.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('"')
            for (ch in tag) {
                when (ch) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> if (ch.code < 0x20) sb.append(String.format("\\u%04x", ch.code)) else sb.append(ch)
                }
            }
            sb.append('"')
        }
        return sb.append(']').toString()
    }

    private fun insertArticle(tx: SqlTransaction, deleted: DeletedArticle): Long {
        val a = deleted.article
        val folderId = if (tx.queryLong("SELECT id FROM folders WHERE id = ? LIMIT 1", listOf(a.folderId)) != null) {
            a.folderId
        } else {
            ensureDefaultFolder(tx)
        }
        val values = articleValues(a, deleted.readAt, folderId)
        val idFree = tx.queryLong(ARTICLE_QUERY, listOf(a.id)) == null
        return if (idFree) {
            tx.insert("articles", listOf("id" to a.id) + values)
        } else {
            tx.insert("articles", values)
        }
    }

    private fun insertAnnotation(tx: SqlTransaction, articleId: Long, ann: ArticleAnnotation) {
        val values = listOf(
            "uuid" to ann.uuid,
            "article_id" to articleId,
            "quote" to ann.quote,
            "prefix" to ann.prefix,
            "suffix" to ann.suffix,
            "start_offset" to ann.startOffset,
            "end_offset" to ann.endOffset,
            "block_index" to ann.blockIndex,
            "content_hash" to ann.contentHash,
            "text_rule_version" to ann.textRuleVersion,
            "color" to ann.color,
            "note" to ann.note,
            "revision" to ann.revision,
            "created_at" to ann.createdAt,
            "updated_at" to ann.updatedAt,
        )
        if (tx.queryLong(ANNOTATION_QUERY, listOf(ann.id)) == null) {
            tx.insert("annotations", listOf("id" to ann.id) + values)
        } else {
            tx.insert("annotations", values)
        }
    }

    private fun upsertSnapshot(tx: SqlTransaction, snap: ArticleSnapshot) {
        tx.execute(
            "INSERT OR REPLACE INTO article_snapshots " +
                "(article_id, file_path, content_hash, text_rule_version, saved_at, byte_size) " +
                "VALUES (?, ?, ?, ?, ?, ?)",
            listOf(
                snap.articleId, snap.filePath, snap.contentHash,
                snap.textRuleVersion, snap.savedAt, snap.byteSize,
            ),
        )
    }

    fun syncRecommendation(tx: SqlTransaction, url: String?) {
        if (url != null && url.isBlank()) return
        if (url == null) {
            tx.execute(RecommendImportedSync.SYNC_ALL_SQL)
        } else {
            tx.execute(RecommendImportedSync.SYNC_BY_URL_SQL, listOf(url))
        }
    }

    /**
     * 整组恢复：文章、逐条批注（原 id/uuid/revision/顺序）、快照元数据、推荐「已收藏」同步
     * 全部在同一个事务内提交；任一步失败整体回滚，调用方据此保留 token 与文件以便重试。
     */
    fun restore(tx: SqlTransaction, deleted: DeletedArticle): Long = tx.transaction {
        val restoredId = insertArticle(tx, deleted)
        for (ann in deleted.annotations) insertAnnotation(tx, restoredId, ann)
        val snap = deleted.snapshot
        if (snap != null && File(snap.filePath).isFile) {
            upsertSnapshot(tx, snap)
        }
        syncRecommendation(tx, deleted.article.url)
        restoredId
    }

    /** 删除路径多步 DB 操作：批注/快照行/文章/阅读辅助/推荐标记同一事务。 */
    fun deleteRows(tx: SqlTransaction, articleId: Long, url: String?) {
        tx.transaction {
            tx.execute("DELETE FROM annotations WHERE article_id = ?", listOf(articleId))
            tx.execute("DELETE FROM article_snapshots WHERE article_id = ?", listOf(articleId))
            tx.execute("DELETE FROM articles WHERE id = ?", listOf(articleId))
            tx.execute("DELETE FROM reading_aids WHERE article_id = ?", listOf(articleId))
            if (url != null && url.isNotBlank()) syncRecommendation(tx, url)
        }
    }
}

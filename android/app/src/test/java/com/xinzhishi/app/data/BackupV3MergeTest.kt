package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/**
 * 备份 JSON v3 校验、旧版兼容、同 URL 合并子批注、跨 URL 数字 ID 隔离、冲突保本地、
 * 二次导入幂等、32MB 上限、重复键/孤儿/非法色拒绝与事务失败全回滚。
 */
class BackupV3MergeTest {
    private val sameUrl = "https://mp.weixin.qq.com/s/same"
    private val newUrl = "https://mp.weixin.qq.com/s/new"

    private fun annotationJson(
        uuid: String,
        url: String = sameUrl,
        quote: String = "共同引文",
        prefix: String = "前缀",
        suffix: String = "后缀",
        start: Int = 5,
        end: Int = 9,
        block: Int = 1,
        hash: String = "hash-1",
        rule: Int = 1,
        color: String = "yellow",
        note: String = "",
        revision: Int = 1,
        createdAt: Long = 100L,
        updatedAt: Long = 100L,
    ): String = """
        {"uuid":"$uuid","article_url":"$url","quote":"$quote","prefix":"$prefix","suffix":"$suffix",
         "start_offset":$start,"end_offset":$end,"block_index":$block,"content_hash":"$hash",
         "text_rule_version":$rule,"color":"$color","note":"$note","revision":$revision,
         "created_at":$createdAt,"updated_at":$updatedAt}
    """.trimIndent().replace("\n", " ")

    private fun articleJson(
        id: Long,
        url: String,
        title: String,
        folderId: Long = 1,
    ): String = """{"id":$id,"url":"$url","title":"$title","account":"号","publish_time":null,"cover_path":null,"summary":"摘要","tags":["tt"],"folder_id":$folderId,"created_at":10,"is_read":false,"is_starred":true}"""

    private fun folderJson(id: Long, name: String): String =
        """{"id":$id,"name":"$name","created_at":1,"sort_order":$id}"""

    private fun backupJson(
        folders: List<String> = listOf(folderJson(1, "未分类"), folderJson(2, "旧文件夹"), folderJson(3, "备份新文件夹")),
        articles: List<String> = listOf(articleJson(1, sameUrl, "备份已有文章"), articleJson(10, newUrl, "备份新文章", 3)),
        annotations: List<String> = emptyList(),
        version: Int = 3,
    ): String = buildString {
        append("""{"version":$version,"exported_at":1790000000000,"folders":[""")
        append(folders.joinToString(","))
        append("""],"articles":[""")
        append(articles.joinToString(","))
        append("""],"annotations":[""")
        append(annotations.joinToString(","))
        append("]}")
    }

    @Test
    fun validateExportAndImportAcceptV3CompleteFieldsAndOldVersions() {
        val ann = annotationJson("u-1")
        val realistic = annotationJson("u-real-ts", createdAt = 1798614000000L, updatedAt = 1798614000123L)
        assertTrue(BackupValidator.validateExport(backupJson(annotations = listOf(ann, realistic))).error ?: "",
            BackupValidator.validateExport(backupJson(annotations = listOf(ann, realistic))).valid)
        val v3 = backupJson(annotations = listOf(ann))
        val exportCheck = BackupValidator.validateExport(v3)
        assertTrue(exportCheck.error ?: "", exportCheck.valid)
        assertEquals(3, exportCheck.version)
        assertEquals(2, exportCheck.articleCount)
        assertEquals(3, exportCheck.folderCount)
        assertEquals(1, exportCheck.annotationCount)
        val importCheck = BackupValidator.validateImport(v3)
        assertTrue(importCheck.error ?: "", importCheck.valid)
        assertEquals(1, importCheck.annotationCount)

        // 无 version（=1）、v1、v2 缺少 annotations 视为空，全部兼容
        val noVersion = backupJson(version = 1).replace("\"version\":1,", "")
        assertTrue(BackupValidator.validateImport(noVersion).valid)
        assertEquals(1, BackupValidator.validateImport(noVersion).version)
        val v1 = backupJson(version = 1)
        assertTrue(BackupValidator.validateImport(v1).valid)
        val v2 = backupJson(version = 2)
        assertTrue(BackupValidator.validateImport(v2).valid)
        assertEquals(2, BackupValidator.validateImport(v2).version)

        // validateExport 只接受 v3
        assertFalse(BackupValidator.validateExport(v2).valid)
        assertFalse(BackupValidator.validateExport(noVersion).valid)
        // v3 导入必须携带 annotations 数组
        val v3NoAnnotations = """{"version":3,"exported_at":1,"folders":[],"articles":[]}"""
        assertFalse(BackupValidator.validateImport(v3NoAnnotations).valid)
    }

    @Test
    fun validatorRejectsFutureVersionMalformedTruncatedDuplicateKeysOrphansAndInvalidFields() {
        val base = backupJson(annotations = listOf(annotationJson("u-1")))
        assertTrue(BackupValidator.validateImport(base).valid)

        // 未来版与非法版本
        assertFalse(BackupValidator.validateImport(base.replace("\"version\":3", "\"version\":4")).valid)
        assertFalse(BackupValidator.validateImport(base.replace("\"version\":3", "\"version\":0")).valid)
        assertFalse(BackupValidator.validateImport(base.replace("\"version\":3", "\"version\":-1")).valid)
        assertFalse(BackupValidator.validateImport(base.replace("\"version\":3", "\"version\":2.5")).valid)
        // 截断 / 尾随 / 错型
        assertFalse(BackupValidator.validateImport(base.dropLast(10)).valid)
        assertFalse(BackupValidator.validateImport(base + " trailing").valid)
        assertFalse(BackupValidator.validateImport(base.replace("\"folders\":[", "\"folders\":{")).valid)
        assertFalse(BackupValidator.validateImport(base.replace("\"annotations\":[", "\"annotations\":{")).valid)
        assertFalse(BackupValidator.validateImport(base.replace("\"start_offset\":5", "\"start_offset\":\"5\"")).valid)
        assertFalse(BackupValidator.validateImport(base.replace("\"revision\":1", "\"revision\":0")).valid)
        assertFalse(BackupValidator.validateImport(base.replace("\"text_rule_version\":1", "\"text_rule_version\":0")).valid)
        assertFalse(BackupValidator.validateImport(base.replace("\"created_at\":100", "\"created_at\":-1")).valid)
        // 重复键歧义（MiniJson 严格拒绝）
        val dupKey = """{"version":3,"version":3,"exported_at":1,"folders":[],"articles":[],"annotations":[]}"""
        assertFalse(BackupValidator.validateImport(dupKey).valid)
        val dupNested = """{"version":3,"exported_at":1,"folders":[],"articles":[{"url":"${sameUrl}","url":"${newUrl}"}],"annotations":[]}"""
        assertFalse(BackupValidator.validateImport(dupNested).valid)
        // 孤儿 article_url
        assertFalse(
            BackupValidator.validateImport(
                backupJson(annotations = listOf(annotationJson("u-orphan", url = "https://mp.weixin.qq.com/s/missing"))),
            ).valid,
        )
        // 非法颜色、重复 uuid、越界偏移
        assertFalse(
            BackupValidator.validateImport(backupJson(annotations = listOf(annotationJson("u-c", color = "purple")))).valid,
        )
        assertFalse(
            BackupValidator.validateImport(
                backupJson(annotations = listOf(annotationJson("u-dup"), annotationJson("u-dup"))),
            ).valid,
        )
        assertFalse(
            BackupValidator.validateImport(
                backupJson(annotations = listOf(annotationJson("u-order", start = 9, end = 5))),
            ).valid,
        )
        assertFalse(
            BackupValidator.validateImport(
                backupJson(annotations = listOf(annotationJson("u-half", start = -1, end = 5))),
            ).valid,
        )
        assertTrue(
            BackupValidator.validateImport(
                backupJson(annotations = listOf(annotationJson("u-unlocated", start = -1, end = -1))),
            ).valid,
        )
        assertFalse(
            BackupValidator.validateImport(
                backupJson(annotations = listOf(annotationJson("u-quote", quote = "x".repeat(4001)))),
            ).valid,
        )
        assertFalse(
            BackupValidator.validateImport(
                backupJson(annotations = listOf(annotationJson("u-note", note = "n".repeat(4001)))),
            ).valid,
        )
        assertFalse(
            BackupValidator.validateImport(
                backupJson(annotations = listOf(annotationJson("u-prefix", prefix = "p".repeat(65)))),
            ).valid,
        )
        // 空 quote / 空 uuid / 缺 content_hash
        assertFalse(
            BackupValidator.validateImport(
                backupJson(annotations = listOf(annotationJson("u-empty", quote = ""))),
            ).valid,
        )
        assertFalse(
            BackupValidator.validateImport(
                backupJson(annotations = listOf(annotationJson(""))),
            ).valid,
        )
        assertFalse(
            BackupValidator.validateImport(base.replace("\"content_hash\":\"hash-1\",", "")).valid,
        )
    }

    @Test
    fun importRejectsOver32MbAndInvalidUtf8() {
        val huge = "x".repeat(BackupValidator.MAX_BACKUP_BYTES + 1)
        val tooBig = BackupValidator.validateImport(huge)
        assertFalse(tooBig.valid)
        assertTrue(tooBig.error!!.contains("32 MB"))
        // 多字节字符按 UTF-8 字节数计算（11M 中文字符 ≈ 33MB > 32MB）
        val multibyte = "\"".repeat(1) + "中".repeat(11 * 1024 * 1024)
        val multiBytes = multibyte.toByteArray(Charsets.UTF_8).size
        assertTrue(multiBytes > BackupValidator.MAX_BACKUP_BYTES)
        val bigBytes = BackupValidator.validateImport(multibyte)
        assertFalse(bigBytes.valid)
        assertTrue(bigBytes.error!!.contains("32 MB"))

        // 无效 UTF-8 字节序列必须显式拒绝（不替换为 ）
        try {
            BackupValidator.decodeUtf8Strict(byteArrayOf(0xC3.toByte(), 0x28))
            fail("invalid UTF-8 must be rejected")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("UTF-8"))
        }
        assertEquals("中文abc", BackupValidator.decodeUtf8Strict("中文abc".toByteArray(Charsets.UTF_8)))
    }

    private fun Connection.exec(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.rows(sql: String): List<Map<String, Any?>> =
        createStatement().use { st ->
            st.executeQuery(sql).use { rs ->
                val cols = (1..rs.metaData.columnCount).map { rs.metaData.getColumnName(it) }
                buildList {
                    while (rs.next()) add(cols.associateWith { rs.getObject(it) })
                }
            }
        }

    private fun Connection.lastId(): Long =
        (rows("SELECT last_insert_rowid() AS id").single().getValue("id") as Number).toLong()

    private fun Connection.snapshotTables(): Map<String, List<Map<String, Any?>>> =
        listOf("folders", "articles", "annotations").associateWith { rows("SELECT * FROM $it ORDER BY rowid") }

    private inner class JdbcGateway(
        private val conn: Connection,
        private val defaultFolderId: Long,
    ) : BackupMergeGateway {
        var failOnUuid: String? = null

        override fun defaultFolderId(): Long = defaultFolderId

        override fun listFolderNames(): Map<String, Long> =
            conn.rows("SELECT name, id FROM folders ORDER BY id").associate { it.getValue("name") as String to (it.getValue("id") as Number).toLong() }

        override fun insertFolder(name: String, createdAt: Long, sortOrder: Int): Long {
            conn.prepareStatement("INSERT OR IGNORE INTO folders(name, created_at, sort_order) VALUES (?,?,?)").use { ps ->
                ps.setString(1, name)
                ps.setLong(2, createdAt)
                ps.setInt(3, sortOrder)
                ps.executeUpdate()
            }
            return conn.rows("SELECT id FROM folders WHERE name = '${name.replace("'", "''")}'").firstOrNull()
                ?.get("id")?.let { (it as Number).toLong() } ?: -1L
        }

        override fun findArticleIdByUrl(url: String): Long? =
            conn.rows("SELECT id FROM articles WHERE url = '${url.replace("'", "''")}' LIMIT 1")
                .firstOrNull()?.get("id")?.let { (it as Number).toLong() }

        override fun articleItemType(articleId: Long): String =
            conn.rows("SELECT item_type FROM articles WHERE id = $articleId LIMIT 1")
                .firstOrNull()?.get("item_type") as? String ?: ItemType.ARTICLE.key

        override fun countAnnotations(articleId: Long): Int =
            (conn.rows("SELECT COUNT(*) AS c FROM annotations WHERE article_id = $articleId").single()["c"] as Number).toInt()

        override fun insertArticle(raw: Map<String, Any?>, mappedFolderId: Long, defaultFolderId: Long): Long {
            val url = raw["url"] as String
            val title = (raw["title"] as? String).orEmpty()
            val account = (raw["account"] as? String).orEmpty()
            val summary = (raw["summary"] as? String).orEmpty()
            val createdAt = (raw["created_at"] as? Number)?.toLong() ?: 0L
            val isRead = if (raw["is_read"] == true) 1 else 0
            val isStarred = if (raw["is_starred"] == true) 1 else 0
            val itemType = (raw["item_type"] as? String)?.lowercase()?.ifBlank { ItemType.ARTICLE.key }
                ?: ItemType.ARTICLE.key
            conn.prepareStatement(
                "INSERT OR IGNORE INTO articles(url,title,account,summary,tags,folder_id,created_at,is_read,is_starred,item_type) VALUES (?,?,?,?,?,?,?,?,?,?)",
            ).use { ps ->
                ps.setString(1, url)
                ps.setString(2, title)
                ps.setString(3, account)
                ps.setString(4, summary)
                ps.setString(5, "[]")
                ps.setLong(6, mappedFolderId)
                ps.setLong(7, createdAt)
                ps.setInt(8, isRead)
                ps.setInt(9, isStarred)
                ps.setString(10, itemType)
                ps.executeUpdate()
            }
            return findArticleIdByUrl(url) ?: -1L
        }

        private fun mapAnnotation(row: Map<String, Any?>): ArticleAnnotation = ArticleAnnotation(
            id = (row.getValue("id") as Number).toLong(),
            uuid = row.getValue("uuid") as String,
            articleId = (row.getValue("article_id") as Number).toLong(),
            quote = row.getValue("quote") as String,
            prefix = row.getValue("prefix") as String,
            suffix = row.getValue("suffix") as String,
            startOffset = (row.getValue("start_offset") as Number).toInt(),
            endOffset = (row.getValue("end_offset") as Number).toInt(),
            blockIndex = (row.getValue("block_index") as Number).toInt(),
            contentHash = row.getValue("content_hash") as String,
            textRuleVersion = (row.getValue("text_rule_version") as Number).toInt(),
            color = row.getValue("color") as String,
            note = row.getValue("note") as String,
            revision = (row.getValue("revision") as Number).toInt(),
            createdAt = (row.getValue("created_at") as Number).toLong(),
            updatedAt = (row.getValue("updated_at") as Number).toLong(),
        )

        override fun findAnnotationByUuid(uuid: String): ArticleAnnotation? =
            conn.rows("SELECT * FROM annotations WHERE uuid = '${uuid.replace("'", "''")}' LIMIT 1")
                .firstOrNull()?.let { mapAnnotation(it) }

        override fun insertAnnotation(articleId: Long, annotation: BackupAnnotationInput): Long {
            if (annotation.uuid == failOnUuid) throw IllegalStateException("injected merge failure")
            conn.prepareStatement(
                "INSERT INTO annotations(uuid,article_id,quote,prefix,suffix,start_offset,end_offset,block_index," +
                    "content_hash,text_rule_version,color,note,revision,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            ).use { ps ->
                ps.setString(1, annotation.uuid)
                ps.setLong(2, articleId)
                ps.setString(3, annotation.quote)
                ps.setString(4, annotation.prefix)
                ps.setString(5, annotation.suffix)
                ps.setInt(6, annotation.startOffset)
                ps.setInt(7, annotation.endOffset)
                ps.setInt(8, annotation.blockIndex)
                ps.setString(9, annotation.contentHash)
                ps.setInt(10, annotation.textRuleVersion)
                ps.setString(11, annotation.color)
                ps.setString(12, annotation.note)
                ps.setInt(13, annotation.revision)
                ps.setLong(14, annotation.createdAt)
                ps.setLong(15, annotation.updatedAt)
                ps.executeUpdate()
            }
            return conn.lastId()
        }
    }

    private fun Connection.setupV9WithSeed() {
        exec("PRAGMA foreign_keys = ON")
        for (sql in DatabaseSchema.createStatements()) exec(sql)
        exec("PRAGMA user_version = 9")
        exec("INSERT INTO folders(id,name,created_at,sort_order) VALUES (1,'未分类',1,0),(2,'旧文件夹',2,1)")
        // 目标库已有同 URL 文章（数字 ID 10）与两条本地批注；备份里新文章也写 id=10，必须按 URL 隔离
        exec(
            """INSERT INTO articles(id,url,title,account,publish_time,cover_path,summary,tags,folder_id,created_at,is_read,is_starred,item_type,local_file_path,progress_percent,progress_page,progress_seconds,last_read_at)
               VALUES (10,'$sameUrl','本地已有文章','本地号',NULL,NULL,'本地摘要','[]',2,5,1,0,'article',NULL,30,0,0,6)""",
        )
        exec(
            """INSERT INTO annotations(id,uuid,article_id,quote,prefix,suffix,start_offset,end_offset,block_index,content_hash,text_rule_version,color,note,revision,created_at,updated_at)
               VALUES (1,'u-conflict-same-url',10,'本地摘录','','',0,4,0,'local-hash',1,'green','本地批注',2,50,60)""",
        )
        exec(
            """INSERT INTO annotations(id,uuid,article_id,quote,prefix,suffix,start_offset,end_offset,block_index,content_hash,text_rule_version,color,note,revision,created_at,updated_at)
               VALUES (2,'u-identical',10,'一致摘录','前','后',3,7,1,'same-hash',1,'blue','一致批注',1,70,70)""",
        )
    }

    private fun mergeInTransaction(conn: Connection, root: Map<String, Any?>, gateway: JdbcGateway): BackupMergeOutcome {
        conn.autoCommit = false
        try {
            val outcome = BackupMergeEngine.merge(root, gateway)
            conn.commit()
            return outcome
        } catch (failure: Throwable) {
            conn.rollback()
            throw failure
        } finally {
            conn.autoCommit = true
        }
    }

    @Test
    fun sameUrlExistingArticleMergesMissingAnnotationsConflictKeepsLocalAndSecondImportIsIdempotent() {
        val annotations = listOf(
            annotationJson("u-missing-same-url", quote = "缺失摘录", note = "应补录", hash = "h-missing"),
            annotationJson(
                "u-conflict-same-url", quote = "本地摘录", prefix = "", suffix = "", start = 0, end = 4,
                block = 0, hash = "local-hash", color = "green", note = "备份里的不同批注", revision = 1,
                createdAt = 50, updatedAt = 80,
            ),
            annotationJson(
                "u-identical", quote = "一致摘录", prefix = "前", suffix = "后", start = 3, end = 7,
                block = 1, hash = "same-hash", color = "blue", note = "一致批注", revision = 1,
                createdAt = 70, updatedAt = 70,
            ),
            annotationJson(
                "u-new-article", url = newUrl, quote = "新文章摘录", hash = "h-new", note = "新文章批注",
                createdAt = 200, updatedAt = 200,
            ),
        )
        val json = backupJson(annotations = annotations)
        assertTrue(BackupValidator.validateExport(json).valid)
        val root = MiniJson.parse(json) as Map<String, Any?>

        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.setupV9WithSeed()
            val gateway = JdbcGateway(conn, 1L)
            val first = mergeInTransaction(conn, root, gateway)
            assertEquals(1, first.importedArticles)
            assertEquals(1, first.importedFolders)
            assertEquals(1, first.skippedArticles)
            assertEquals(2, first.importedAnnotations)
            assertEquals(1, first.skippedAnnotations)
            assertEquals(1, first.conflictedAnnotations)

            val sameId = gateway.findArticleIdByUrl(sameUrl)!!
            assertEquals(10L, sameId)
            val newId = gateway.findArticleIdByUrl(newUrl)!!
            assertTrue("异 URL 同数字 ID 必须隔离，新文章不能复用已有 ID 10", newId != 10L)
            val sameArticle = conn.rows("SELECT * FROM articles WHERE id = 10").single()
            assertEquals("本地已有文章", sameArticle["title"])
            assertEquals("本地号", sameArticle["account"])
            val newArticle = conn.rows("SELECT * FROM articles WHERE id = $newId").single()
            assertEquals("备份新文章", newArticle["title"])
            assertEquals(3L, (newArticle["folder_id"] as Number).toLong())

            val insertedMissing = gateway.findAnnotationByUuid("u-missing-same-url")!!
            assertEquals("同 URL 已存在文章仍继续合并缺失子批注", 10L, insertedMissing.articleId)
            val insertedNew = gateway.findAnnotationByUuid("u-new-article")!!
            assertEquals("新 URL 批注绑定到新建文章真实 ID", newId, insertedNew.articleId)
            val conflict = gateway.findAnnotationByUuid("u-conflict-same-url")!!
            assertEquals("冲突保本地不覆盖", "本地批注", conflict.note)
            assertEquals(2, conflict.revision)
            assertEquals(1, conn.rows("SELECT COUNT(*) AS c FROM folders WHERE name = '备份新文件夹'").single()["c"])
            assertEquals(4, conn.rows("SELECT COUNT(*) AS c FROM annotations").single()["c"])

            // 二次导入：0 新增；全部命中相同/冲突
            val second = mergeInTransaction(conn, root, gateway)
            assertEquals(0, second.importedArticles)
            assertEquals(0, second.importedFolders)
            assertEquals(2, second.skippedArticles)
            assertEquals(0, second.importedAnnotations)
            assertEquals(3, second.skippedAnnotations)
            assertEquals(1, second.conflictedAnnotations)
            assertEquals(4, conn.rows("SELECT COUNT(*) AS c FROM annotations").single()["c"])
            // 文章/文件夹数字 ID 不被备份覆盖，旧数据原样
            assertEquals(2, conn.rows("SELECT COUNT(*) AS c FROM articles").single()["c"])
        }
    }

    @Test
    fun transactionalMergeFailureRollsBackArticlesAnnotationsAndFolders() {
        val annotations = listOf(
            annotationJson("u-new-1", url = newUrl, quote = "第一段", hash = "h1"),
            annotationJson("u-new-2", url = newUrl, quote = "第二段", hash = "h2"),
        )
        val root = MiniJson.parse(backupJson(annotations = annotations)) as Map<String, Any?>
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.setupV9WithSeed()
            val before = conn.snapshotTables()
            val gateway = JdbcGateway(conn, 1L)
            gateway.failOnUuid = "u-new-2"
            conn.autoCommit = false
            try {
                BackupMergeEngine.merge(root, gateway)
                conn.commit()
                fail("merge should have failed on second annotation")
            } catch (e: IllegalStateException) {
                conn.rollback()
                assertTrue(e.message!!.contains("injected"))
            } finally {
                conn.autoCommit = true
            }
            val after = conn.snapshotTables()
            assertEquals("失败事务回滚后 folders/articles/annotations 必须与导入前完全一致", before, after)
        }
    }

    @Test
    fun annotationContentEqualityComparesLogicalFieldsOnly() {
        val existing = ArticleAnnotation(
            id = 9, uuid = "u-eq", articleId = 1, quote = "quoted", prefix = "p", suffix = "s",
            startOffset = 2, endOffset = 8, blockIndex = 4, contentHash = "hash", textRuleVersion = 1,
            color = "yellow", note = "note", revision = 3, createdAt = 11, updatedAt = 22,
        )
        val incoming = BackupAnnotationInput(
            uuid = "u-eq", articleUrl = "https://x", quote = "quoted", prefix = "p", suffix = "s",
            startOffset = 2, endOffset = 8, blockIndex = 5, contentHash = "hash", textRuleVersion = 1,
            color = "yellow", note = "note", revision = 3, createdAt = 999, updatedAt = 999,
        )
        assertTrue(BackupMergeEngine.annotationContentEquals(existing, incoming))
        assertFalse(BackupMergeEngine.annotationContentEquals(existing, incoming.copy(note = "diff")))
        assertFalse(BackupMergeEngine.annotationContentEquals(existing, incoming.copy(color = "blue")))
        assertFalse(BackupMergeEngine.annotationContentEquals(existing, incoming.copy(revision = 4)))
        assertFalse(BackupMergeEngine.annotationContentEquals(existing, incoming.copy(startOffset = 3)))
        val restored = incoming.toArticleAnnotation(77, 88)
        assertEquals(77L, restored.id)
        assertEquals(88L, restored.articleId)
        assertEquals(5, restored.blockIndex)
        assertNull(null)
    }

    // ---------- v3.3.1 P1-7：导出/导入同一边界、单篇 500 上限、目标类型复核 ----------

    @Test
    fun p1_7ExportAndImportShareSame32MiBAndPerArticle500Boundaries() {
        val huge = "x".repeat(BackupValidator.MAX_BACKUP_BYTES + 1)
        val exportHuge = BackupValidator.validateExport(huge)
        val importHuge = BackupValidator.validateImport(huge)
        assertFalse(exportHuge.valid)
        assertFalse(importHuge.valid)
        assertTrue(exportHuge.error!!.contains("32 MB"))
        assertTrue(importHuge.error!!.contains("32 MB"))

        // 恰好 32 MiB（尾随空白的合法 JSON）两侧均接受，证明边界一致而非一边松一边紧
        val small = backupJson(annotations = listOf(annotationJson("u-small")))
        val padded = small + " ".repeat(BackupValidator.MAX_BACKUP_BYTES - small.toByteArray(Charsets.UTF_8).size)
        assertEquals(BackupValidator.MAX_BACKUP_BYTES, padded.toByteArray(Charsets.UTF_8).size)
        assertTrue("32MiB exact export", BackupValidator.validateExport(padded).valid)
        assertTrue("32MiB exact import", BackupValidator.validateImport(padded).valid)

        // 单篇 500 条通过、501 条导出/导入都拒绝（明确提示上限）
        fun anns(n: Int, url: String = sameUrl) = (1..n).map { i ->
            annotationJson("u-cap-$i", url = url, quote = "摘录$i", hash = "h$i")
        }
        val at500 = backupJson(annotations = anns(500))
        assertTrue("500 annotations export", BackupValidator.validateExport(at500).valid)
        assertTrue("500 annotations import", BackupValidator.validateImport(at500).valid)
        val at501 = backupJson(annotations = anns(501))
        val ex501 = BackupValidator.validateExport(at501)
        val im501 = BackupValidator.validateImport(at501)
        assertFalse(ex501.valid)
        assertFalse(im501.valid)
        assertTrue("501 export message: ${ex501.error}", ex501.error!!.contains("500"))
        assertTrue("501 import message: ${im501.error}", im501.error!!.contains("500"))

        // PDF 父项下挂批注：导出与导入都拒绝
        val pdfUrl = "https://mp.weixin.qq.com/s/pdf-parent"
        val pdfArticle =
            """{"id":1,"url":"$pdfUrl","title":"PDF 父项","account":"号","publish_time":null,"cover_path":null,"summary":"","tags":[],"folder_id":1,"created_at":10,"is_read":false,"is_starred":false,"item_type":"pdf"}"""
        val pdfAnns = listOf(annotationJson("u-pdf", url = pdfUrl, quote = "PDF 上不能有划线"))
        val pdfJson = backupJson(articles = listOf(pdfArticle), annotations = pdfAnns)
        val pdfEx = BackupValidator.validateExport(pdfJson)
        val pdfIm = BackupValidator.validateImport(pdfJson)
        assertFalse(pdfEx.valid)
        assertFalse(pdfIm.valid)
        assertTrue(pdfEx.error!!.contains("不支持划线批注"))
        assertTrue(pdfIm.error!!.contains("不支持划线批注"))
    }

    @Test
    fun p1_7MergeRechecksLocalCountAfterDedupeAndActualTargetType() {
        fun insertAnnotation(conn: Connection, i: Int, articleId: Long = 10L, url: String = sameUrl) {
            conn.prepareStatement(
                "INSERT INTO annotations(uuid,article_id,quote,prefix,suffix,start_offset,end_offset,block_index," +
                    "content_hash,text_rule_version,color,note,revision,created_at,updated_at) " +
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            ).use { ps ->
                ps.setString(1, "local-$i")
                ps.setLong(2, articleId)
                ps.setString(3, "本地摘录$i")
                ps.setString(4, "")
                ps.setString(5, "")
                ps.setInt(6, -1)
                ps.setInt(7, -1)
                ps.setInt(8, -1)
                ps.setString(9, "local-hash-$i")
                ps.setInt(10, 1)
                ps.setString(11, "yellow")
                ps.setString(12, "")
                ps.setInt(13, 1)
                ps.setLong(14, 1000L + i)
                ps.setLong(15, 1000L + i)
                ps.executeUpdate()
            }
        }

        // 场景 A：本地已有 499 条，备份补 2 条新批注 → 第二条触发上限并整体回滚
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.setupV9WithSeed()
            // seed 已有 2 条，补 497 条达到 499
            for (i in 1..497) insertAnnotation(conn, i)
            assertEquals(499, conn.rows("SELECT COUNT(*) AS c FROM annotations WHERE article_id = 10").single()["c"])
            val twoNew = backupJson(
                annotations = listOf(
                    annotationJson("u-add-1", url = sameUrl, quote = "补录一", hash = "h-add-1"),
                    annotationJson("u-add-2", url = sameUrl, quote = "补录二", hash = "h-add-2"),
                ),
            )
            val root2 = MiniJson.parse(twoNew) as Map<String, Any?>
            try {
                mergeInTransaction(conn, root2, JdbcGateway(conn, 1L))
                fail("merge must reject exceeding 500 annotations after dedupe")
            } catch (e: IllegalArgumentException) {
                assertTrue("error=${e.message}", e.message!!.contains("上限"))
            }
            assertEquals("rollback keeps 499", 499, conn.rows("SELECT COUNT(*) AS c FROM annotations WHERE article_id = 10").single()["c"])

            // 本地 499 + 本地已存在 uuid 重复（跳过）+ 1 条新 → 500，成功
            val dupAndOne = backupJson(
                annotations = listOf(
                    annotationJson("u-conflict-same-url", quote = "本地摘录", prefix = "", suffix = "", start = 0, end = 4, block = 0, hash = "local-hash", color = "green", note = "本地批注", revision = 2, createdAt = 50, updatedAt = 60),
                    annotationJson("u-add-1", url = sameUrl, quote = "补录一", hash = "h-add-1"),
                ),
            )
            val outcome = mergeInTransaction(conn, MiniJson.parse(dupAndOne) as Map<String, Any?>, JdbcGateway(conn, 1L))
            assertEquals(1, outcome.importedAnnotations)
            assertEquals(1, outcome.skippedAnnotations)
            assertEquals(500, conn.rows("SELECT COUNT(*) AS c FROM annotations WHERE article_id = 10").single()["c"])

            // 本地已满 500，再补 1 条新 → 拒绝并回滚
            val oneMore = backupJson(annotations = listOf(annotationJson("u-add-3", url = sameUrl, quote = "补录三", hash = "h-add-3")))
            try {
                mergeInTransaction(conn, MiniJson.parse(oneMore) as Map<String, Any?>, JdbcGateway(conn, 1L))
                fail("must reject 500 + 1")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message!!.contains("上限"))
            }
            assertEquals(500, conn.rows("SELECT COUNT(*) AS c FROM annotations WHERE article_id = 10").single()["c"])
        }

        // 场景 B：目标库同 URL 实际类型是 PDF（备份声明为 article）→ 按目标实际类型拒绝
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.setupV9WithSeed()
            conn.exec("UPDATE articles SET item_type = 'pdf' WHERE id = 10")
            val json = backupJson(annotations = listOf(annotationJson("u-pdf-merge", url = sameUrl, quote = "不能并入 PDF", hash = "h-pdf")))
            assertTrue(BackupValidator.validateImport(json).valid)
            val before = conn.rows("SELECT COUNT(*) AS c FROM annotations").single()["c"]
            try {
                mergeInTransaction(conn, MiniJson.parse(json) as Map<String, Any?>, JdbcGateway(conn, 1L))
                fail("merge must reject PDF target")
            } catch (e: IllegalArgumentException) {
                assertTrue("error=${e.message}", e.message!!.contains("仅图文"))
            }
            assertEquals(before, conn.rows("SELECT COUNT(*) AS c FROM annotations").single()["c"])
            assertEquals("pdf", conn.rows("SELECT item_type FROM articles WHERE id = 10").single()["item_type"])
        }
    }
}

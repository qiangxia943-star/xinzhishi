package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupValidatorTest {
    private val validExport = """
        {
          "version": 3,
          "exported_at": 1797664910224,
          "folders": [
            {"id": 1, "name": "未分类", "created_at": 1797651564153, "sort_order": 0},
            {"id": 2, "name": "科研", "created_at": 1797580250224, "sort_order": 1}
          ],
          "articles": [
            {
              "id": 1,
              "url": "https://mp.weixin.qq.com/s/demo-lis-001",
              "title": "锂硫电池 \"最新\" 进展\n第二行",
              "account": "电化学能源前沿",
              "publish_time": 1797664910224,
              "cover_path": null,
              "summary": "摘要 \\ 含反斜杠",
              "tags": ["电化学原位阻抗分析测试方法甲标签", "电化学原位阻抗分析测试方法乙标签"],
              "folder_id": 2,
              "created_at": 1797664910224,
              "is_read": false,
              "is_starred": true
            }
          ],
          "annotations": []
        }
    """.trimIndent()

    @Test
    fun validExportPassesStructureValidation() {
        val result = BackupValidator.validateExport(validExport)
        assertTrue(result.error, result.valid)
        assertEquals(3, result.version)
        assertEquals(1, result.articleCount)
        assertEquals(2, result.folderCount)
        assertEquals(0, result.annotationCount)
    }

    @Test
    fun emptyOrMalformedContentFails() {
        assertFalse(BackupValidator.validateExport(null).valid)
        assertFalse(BackupValidator.validateExport("").valid)
        assertFalse(BackupValidator.validateExport("   ").valid)
        assertFalse(BackupValidator.validateExport("{}").valid)
        assertFalse(BackupValidator.validateExport("not json").valid)
        assertFalse(BackupValidator.validateExport(validExport.dropLast(10)).valid)
        assertFalse(BackupValidator.validateExport(validExport + " trailing").valid)
        assertFalse(BackupValidator.validateExport("[]").valid)
    }

    @Test
    fun wrongStructureOrVersionFails() {
        val wrongVersion = validExport.replace("\"version\": 3", "\"version\": 4")
        val v = BackupValidator.validateExport(wrongVersion)
        assertFalse(v.valid)
        assertNotNull(v.error)
        assertFalse(BackupValidator.validateExport(validExport.replace("\"version\": 3", "\"version\": 2")).valid)

        val missingArticles = """{"version":3,"exported_at":1,"folders":[],"annotations":[]}"""
        assertFalse(BackupValidator.validateExport(missingArticles).valid)

        val missingUrl = validExport.replace("\"url\": \"https://mp.weixin.qq.com/s/demo-lis-001\",", "")
        assertFalse(BackupValidator.validateExport(missingUrl).valid)

        val badTags = validExport.replace(
            "[\"电化学原位阻抗分析测试方法甲标签\", \"电化学原位阻抗分析测试方法乙标签\"]",
            "[123]",
        )
        assertFalse(BackupValidator.validateExport(badTags).valid)

        val badBool = validExport.replace("\"is_starred\": true", "\"is_starred\": \"yes\"")
        assertFalse(BackupValidator.validateExport(badBool).valid)

        val badFolder = validExport.replace("\"name\": \"科研\"", "\"name\": \"\"")
        assertFalse(BackupValidator.validateExport(badFolder).valid)
    }

    @Test
    fun emptyLibraryExportIsValid() {
        val empty = """{"version":3,"exported_at":1,"folders":[{"id":1,"name":"未分类"}],"articles":[],"annotations":[]}"""
        val r = BackupValidator.validateExport(empty)
        assertTrue(r.error, r.valid)
        assertEquals(0, r.articleCount)
        assertEquals(1, r.folderCount)
    }

    @Test
    fun validateImportAcceptsV2ExportAndLegacyV1Backup() {
        val v3 = BackupValidator.validateImport(validExport)
        assertTrue(v3.error, v3.valid)
        assertEquals(3, v3.version)
        assertEquals(1, v3.articleCount)
        assertEquals(2, v3.folderCount)

        val v2Raw = """
            {"version":2,"folders":[{"id":1,"name":"未分类"}],
             "articles":[{"url":"https://mp.weixin.qq.com/s/v2","title":"v2文章","tags":["x"]}]}
        """.trimIndent()
        val v2 = BackupValidator.validateImport(v2Raw)
        assertTrue(v2.error, v2.valid)
        assertEquals(2, v2.version)
        assertEquals(1, v2.articleCount)
        assertEquals(1, v2.folderCount)

        val v1Legacy = """
            {"version":1,"folders":[{"id":1,"name":"未分类"}],
             "articles":[{"url":"https://mp.weixin.qq.com/s/old-1","title":"旧备份文章","tags":"[\"旧\"]"}]}
        """.trimIndent()
        val legacy = BackupValidator.validateImport(v1Legacy)
        assertTrue(legacy.error, legacy.valid)
        assertEquals(1, legacy.version)
        assertEquals(1, legacy.articleCount)
    }

    @Test
    fun validateImportRejectsEmptyMalformedAndDamagedBackups() {
        assertFalse(BackupValidator.validateImport(null).valid)
        assertFalse(BackupValidator.validateImport("").valid)
        assertFalse(BackupValidator.validateImport("   ").valid)
        assertFalse(BackupValidator.validateImport("not json").valid)
        assertFalse(BackupValidator.validateImport("{broken").valid)
        assertFalse(BackupValidator.validateImport("[]").valid)
        assertFalse(BackupValidator.validateImport("""{"version":2,"folders":[]}""").valid) // 缺 articles
        assertFalse(BackupValidator.validateImport("""{"version":2,"articles":"oops"}""").valid)
        assertFalse(BackupValidator.validateImport("""{"version":2,"articles":[123]}""").valid)
        assertFalse(BackupValidator.validateImport("""{"version":2,"articles":[{"title":"无链接"}]}""").valid)
        assertFalse(BackupValidator.validateImport("""{"version":2,"articles":[{"url":"  "}]}""").valid)
        assertFalse(BackupValidator.validateImport("""{"version":2,"folders":[{"id":1}],"articles":[]}""").valid)
        assertFalse(BackupValidator.validateImport("""{"version":4,"folders":[],"articles":[],"annotations":[]}""").valid)
        assertFalse(BackupValidator.validateImport("""{"version":3,"folders":[],"articles":[]}""").valid)
    }

    @Test
    fun validateImportRejectsInvalidKnownFieldTypes() {
        val base = """{"version":2,"folders":[{"id":1,"name":"未分类"}],"articles":[{"url":"https://mp.weixin.qq.com/s/a","title":"T","summary":"S","tags":["x"],"folder_id":1,"created_at":1,"is_read":false,"is_starred":false}]}"""
        assertTrue(BackupValidator.validateImport(base).valid)

        assertFalse(BackupValidator.validateImport(base.replace("\"is_read\":false", "\"is_read\":\"no\"")).valid)
        assertFalse(BackupValidator.validateImport(base.replace("\"tags\":[\"x\"]", "\"tags\":[1]")).valid)
        assertFalse(BackupValidator.validateImport(base.replace("\"folder_id\":1", "\"folder_id\":\"1\"")).valid)
        assertFalse(BackupValidator.validateImport(base.replace("\"title\":\"T\"", "\"title\":123")).valid)
        assertFalse(BackupValidator.validateImport(base.replace("\"version\":2", "\"version\":2.5")).valid)
    }

    @Test
    fun validateImportRejectsNonPositiveVersionNumbers() {
        val base = """{"version":2,"folders":[{"id":1,"name":"未分类"}],"articles":[{"url":"https://mp.weixin.qq.com/s/a","title":"T"}]}"""
        assertTrue(BackupValidator.validateImport(base).valid)
        val zero = BackupValidator.validateImport(base.replace("\"version\":2", "\"version\":0"))
        assertFalse(zero.valid)
        val negative = BackupValidator.validateImport(base.replace("\"version\":2", "\"version\":-1"))
        assertFalse(negative.valid)
        val zeroFloat = BackupValidator.validateImport(base.replace("\"version\":2", "\"version\":0.0"))
        assertFalse(zeroFloat.valid)
        val negativeString = BackupValidator.validateImport(base.replace("\"version\":2", "\"version\":\"-2\""))
        assertFalse(negativeString.valid)
        assertNotNull(zero.error)
        assertNotNull(negative.error)
        // 缺省 version 仍按 v1 兼容处理
        val noVersion = """{"folders":[{"id":1,"name":"未分类"}],"articles":[{"url":"https://mp.weixin.qq.com/s/a"}]}"""
        assertEquals(1, BackupValidator.validateImport(noVersion).version)
    }
}

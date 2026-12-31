package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingAidCorruptionTest {
    private val qa = listOf(
        QaEntry("为什么选择 K-MnO₂？", "因为隧道结构稳定", 1000L),
        QaEntry("下一步怎么验证？", "原位 XAS / XPS", 2000L),
    )

    @Test
    fun strictDecodeAcceptsValidHistoryAndEmptyArray() {
        val encoded = ReadingAidCodec.encodeQa(qa)
        val ok = ReadingAidCodec.decodeQaStrict(encoded)
        assertTrue(ok is QaDecodeResult.Ok)
        assertEquals(qa, (ok as QaDecodeResult.Ok).entries)
        // 空数组 / 空串 / null 视为空历史（不是损坏）
        assertEquals(QaDecodeResult.Ok(emptyList()), ReadingAidCodec.decodeQaStrict("[]"))
        assertEquals(QaDecodeResult.Ok(emptyList()), ReadingAidCodec.decodeQaStrict("  "))
        assertEquals(QaDecodeResult.Ok(emptyList()), ReadingAidCodec.decodeQaStrict(null))
        // 缺省 createdAt 兼容为 0
        val legacy = ReadingAidCodec.decodeQaStrict("""[{"question":"q","answer":"a"}]""")
        assertEquals(QaDecodeResult.Ok(listOf(QaEntry("q", "a", 0L))), legacy)
    }

    @Test
    fun strictDecodeReportsCorruptedInsteadOfSilentlyReturningEmptyList() {
        val corruptCases = listOf(
            "not json",
            "{",
            "{\"question\":\"q\"}",
            "null",
            "123",
            "\"text\"",
            "[1,2,3]",
            "[null]",
            "[{\"question\":\"q\"}]",
            "[{\"answer\":\"a\"}]",
            "[{\"question\":\"\",\"answer\":\"a\"}]",
            "[{\"question\":\"q\",\"answer\":\"   \"}]",
            "[{\"question\":123,\"answer\":\"a\"}]",
            "[{\"question\":\"q\",\"answer\":\"a\",\"createdAt\":\"bad\"}]",
            "[{\"question\":\"q\",\"answer\":\"a\"}, {\"question\":\"broken\"}]",
            "[] trailing garbage",
        )
        for (raw in corruptCases) {
            val result = ReadingAidCodec.decodeQaStrict(raw)
            assertTrue("expected Corrupted for: $raw", result is QaDecodeResult.Corrupted)
            assertEquals(raw, (result as QaDecodeResult.Corrupted).raw)
        }
        // 旧的宽松解码仍可用于非生产兼容调用，但生产读写必须走 strict
        assertTrue(ReadingAidCodec.decodeQa("not json").isEmpty())
        assertTrue(ReadingAidCodec.decodeQa("{").isEmpty())
    }

    @Test
    fun corruptedRowIsPreservedAndNeverOverwrittenByReadOrWritePolicies() {
        // 读策略：即使缓存本身“可用”且带历史，只要 qa_history 损坏就必须保留原行（不删除、不清生成列）
        assertEquals(
            ReadingAidReadAction.KEEP_ROW_ON_ERROR,
            ReadingAidReadPolicy.decide(
                readFailed = false,
                found = true,
                usable = true,
                hasQaHistory = true,
                corrupted = true,
            ),
        )
        assertEquals(
            ReadingAidReadAction.KEEP_ROW_ON_ERROR,
            ReadingAidReadPolicy.decide(
                readFailed = false,
                found = false,
                usable = false,
                hasQaHistory = false,
                corrupted = true,
            ),
        )
        // 未损坏时行为保持不变
        assertEquals(
            ReadingAidReadAction.USE_CACHED,
            ReadingAidReadPolicy.decide(false, true, true, true, corrupted = false),
        )
        assertEquals(
            ReadingAidReadAction.PURGE_GENERATED_KEEP_HISTORY,
            ReadingAidReadPolicy.decide(false, true, false, true, corrupted = false),
        )

        // 写守卫：损坏/读异常行必须保留原行并阻止任何覆盖写回；仅 OK / MISSING 允许写
        assertFalse(ReadingAidRowGuard.mayWrite(ReadingAidRowIntegrity.CORRUPTED))
        assertFalse(ReadingAidRowGuard.mayWrite(ReadingAidRowIntegrity.READ_ERROR))
        assertTrue(ReadingAidRowGuard.mayWrite(ReadingAidRowIntegrity.OK))
        assertTrue(ReadingAidRowGuard.mayWrite(ReadingAidRowIntegrity.MISSING))

        assertTrue(ReadingAidRowGuard.mustPreserveRow(ReadingAidRowIntegrity.CORRUPTED))
        assertTrue(ReadingAidRowGuard.mustPreserveRow(ReadingAidRowIntegrity.READ_ERROR))
        assertFalse(ReadingAidRowGuard.mustPreserveRow(ReadingAidRowIntegrity.OK))
        assertFalse(ReadingAidRowGuard.mustPreserveRow(ReadingAidRowIntegrity.MISSING))

        // 异常状态上报文案非空且说明保留/暂停写回
        val corruptMsg = ReadingAidRowGuard.issueMessage(ReadingAidRowIntegrity.CORRUPTED)
        val readErrMsg = ReadingAidRowGuard.issueMessage(ReadingAidRowIntegrity.READ_ERROR)
        assertNotNull(corruptMsg)
        assertNotNull(readErrMsg)
        assertTrue(corruptMsg!!.contains("数据损坏"))
        assertTrue(corruptMsg.contains("保留"))
        assertTrue(corruptMsg.contains("暂停写回"))
        // 诚实提示：导出备份当前仅含文章与文件夹，不含 qa_history/阅读进度；损坏数据仅存本机 SQLite，勿清库
        assertTrue(corruptMsg.contains("仅包含文章与文件夹"))
        assertTrue(corruptMsg.contains("不包含问答历史或阅读进度"))
        assertTrue(corruptMsg.contains("仅保留在本机 SQLite"))
        assertTrue(corruptMsg.contains("请勿清空数据库"))
        assertFalse(corruptMsg.contains("保存原始数据后再处理"))
        assertTrue(readErrMsg!!.contains("读取"))
        assertTrue(readErrMsg.contains("保留"))
        assertTrue(readErrMsg.contains("暂停写回"))
        assertNull(ReadingAidRowGuard.issueMessage(ReadingAidRowIntegrity.OK))
        assertNull(ReadingAidRowGuard.issueMessage(ReadingAidRowIntegrity.MISSING))
    }
}

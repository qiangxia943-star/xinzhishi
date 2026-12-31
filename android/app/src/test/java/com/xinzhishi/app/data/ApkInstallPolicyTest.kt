package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkInstallPolicyTest {
    private val signA = "a".repeat(64)
    private val signB = "b".repeat(64)
    private val signC = "c".repeat(64)

    @Test
    fun sameSignatureSetPasses() {
        assertEquals(SignatureVerdict.MATCH, ApkInstallPolicy.signatureVerdict(setOf(signA), setOf(signA)))
        // 大小写/空白规范化后一致也通过
        assertEquals(SignatureVerdict.MATCH, ApkInstallPolicy.signatureVerdict(setOf(signA.uppercase()), setOf(" $signA ")))
        // 多签名集合完全一致才通过
        assertEquals(SignatureVerdict.MATCH, ApkInstallPolicy.signatureVerdict(setOf(signA, signB), setOf(signB, signA)))
        assertNull(ApkInstallPolicy.signatureErrorMessage(SignatureVerdict.MATCH))
    }

    @Test
    fun differentSignatureIsRejected() {
        assertEquals(SignatureVerdict.MISMATCH, ApkInstallPolicy.signatureVerdict(setOf(signA), setOf(signB)))
        // 子集/超集也不允许（防止替换或追加签名者）
        assertEquals(SignatureVerdict.MISMATCH, ApkInstallPolicy.signatureVerdict(setOf(signA, signB), setOf(signA)))
        val msg = ApkInstallPolicy.signatureErrorMessage(SignatureVerdict.MISMATCH)
        assertNotNull(msg)
        assertTrue(msg!!.contains("签名") && msg.contains("不一致"))
    }

    @Test
    fun missingOrUnreadableSignatureIsRejected() {
        // 候选 APK 无签名
        assertEquals(SignatureVerdict.MISSING, ApkInstallPolicy.signatureVerdict(setOf(signA), emptySet()))
        // 当前应用无签名
        assertEquals(SignatureVerdict.MISSING, ApkInstallPolicy.signatureVerdict(emptySet(), setOf(signA)))
        // 规范化后为空（空白字符串）也视为无签
        assertEquals(SignatureVerdict.MISSING, ApkInstallPolicy.signatureVerdict(setOf("  "), setOf(signA)))
        // 读取失败（null）
        assertEquals(SignatureVerdict.READ_FAILED, ApkInstallPolicy.signatureVerdict(null, setOf(signA)))
        assertEquals(SignatureVerdict.READ_FAILED, ApkInstallPolicy.signatureVerdict(setOf(signA), null))
        assertEquals(SignatureVerdict.READ_FAILED, ApkInstallPolicy.signatureVerdict(null, null))
        assertTrue(ApkInstallPolicy.signatureErrorMessage(SignatureVerdict.MISSING)!!.contains("缺少有效签名"))
        assertTrue(ApkInstallPolicy.signatureErrorMessage(SignatureVerdict.READ_FAILED)!!.contains("读取"))
    }

    @Test
    fun apkSizeLimitRejectsEmptyNegativeAndOversized() {
        assertEquals(100L * 1024 * 1024, ApkInstallPolicy.MAX_APK_BYTES)
        assertTrue(ApkInstallPolicy.isWithinSizeLimit(1L))
        assertTrue(ApkInstallPolicy.isWithinSizeLimit(12_311_471L))
        assertTrue(ApkInstallPolicy.isWithinSizeLimit(ApkInstallPolicy.MAX_APK_BYTES))
        assertNull(ApkInstallPolicy.sizeErrorMessage(12_311_471L))

        assertFalse(ApkInstallPolicy.isWithinSizeLimit(0L))
        assertFalse(ApkInstallPolicy.isWithinSizeLimit(-5L))
        assertFalse(ApkInstallPolicy.isWithinSizeLimit(ApkInstallPolicy.MAX_APK_BYTES + 1))
        assertTrue(ApkInstallPolicy.sizeErrorMessage(0L)!!.contains("大小无效"))
        assertTrue(ApkInstallPolicy.sizeErrorMessage(ApkInstallPolicy.MAX_APK_BYTES + 1)!!.contains("100 MB"))
        // 同签名但超过 100MB 上限也必须拒绝（按签名+尺寸双重策略）
        assertEquals(SignatureVerdict.MATCH, ApkInstallPolicy.signatureVerdict(setOf(signA), setOf(signA)))
        assertNotNull(ApkInstallPolicy.sizeErrorMessage(ApkInstallPolicy.MAX_APK_BYTES + 1))
    }
}

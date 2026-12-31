package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatePolicyTest {
    private val validSha = "a".repeat(64)
    private val validManifest = """
        {
          "versionCode": 6,
          "versionName": "2.1-test",
          "apkUrl": "app.apk",
          "apkSize": 12155088,
          "apkSha256": "$validSha",
          "changelog": "新增功能\n修复问题",
          "minSdk": 26
        }
    """.trimIndent()

    @Test
    fun sha256MatchesKnownVectorAndComparisonRules() {
        // SHA-256("abc") 标准测试向量
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            UpdatePolicy.sha256Hex("abc".toByteArray(Charsets.UTF_8)),
        )
        val hash = UpdatePolicy.sha256Hex(ByteArray(0))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", hash)
        assertTrue(UpdatePolicy.isValidSha256(validSha.uppercase()))
        assertFalse(UpdatePolicy.isValidSha256("abc"))
        assertFalse(UpdatePolicy.isValidSha256("g".repeat(64)))
        assertTrue(UpdatePolicy.matchesSha256(validSha.uppercase(), validSha))
        assertFalse(UpdatePolicy.matchesSha256(validSha, "b".repeat(64)))
        assertFalse(UpdatePolicy.matchesSha256("short", "short"))
    }

    @Test
    fun parsesValidManifestAndResolvesApkUrl() {
        val parsed = UpdatePolicy.parseManifest(validManifest)
        assertTrue(parsed is UpdateManifestResult.Success)
        val m = (parsed as UpdateManifestResult.Success).manifest
        assertEquals(6, m.versionCode)
        assertEquals("2.1-test", m.versionName)
        assertEquals("app.apk", m.apkUrl)
        assertEquals(12155088L, m.apkSize)
        assertEquals(validSha, m.apkSha256)
        assertEquals("新增功能\n修复问题", m.changelog)
        assertEquals(26, m.minSdk)

        assertNull(UpdatePolicy.resolveApkUrl("http://x", "ftp://bad"))
        // 相对地址解析
        assertEquals(
            "http://192.168.1.10:8765/app.apk",
            UpdatePolicy.resolveApkUrl("http://192.168.1.10:8765", "app.apk"),
        )
        assertEquals(
            "http://192.168.1.10:8765/app.apk",
            UpdatePolicy.resolveApkUrl("http://192.168.1.10:8765/", "/app.apk"),
        )
        // 跨源绝对地址必须拒绝（禁止从清单地址跨源下载 APK）
        assertNull(UpdatePolicy.resolveApkUrl("http://ignored", "https://cdn.example.com/x/新知识.apk"))
        assertNull(UpdatePolicy.resolveApkUrl("http://192.168.1.10:8765", "http://cdns.example.com/app.apk"))
        // 同源绝对地址允许，但其他源（scheme/host/port 任一不同）拒绝
        assertEquals(
            "http://192.168.1.10:8765/app.apk",
            UpdatePolicy.resolveApkUrl("http://192.168.1.10:8765", "http://192.168.1.10:8765/app.apk"),
        )
        assertNull(UpdatePolicy.resolveApkUrl("http://192.168.1.10:8765", "http://192.168.1.10:8766/app.apk"))
        assertNull(UpdatePolicy.resolveApkUrl("http://192.168.1.10:8765", "https://192.168.1.10:8765/app.apk"))
        assertNull(UpdatePolicy.resolveApkUrl("http://192.168.1.10:8765", "//evil.example/app.apk"))

        // 地址规范化：缺省协议自动补 http://
        assertEquals("http://192.168.1.5:8765", UpdatePolicy.normalizeBaseUrl(" 192.168.1.5:8765/ "))
        assertEquals("https://example.com", UpdatePolicy.normalizeBaseUrl("https://example.com/"))
        assertNull(UpdatePolicy.normalizeBaseUrl("  "))
        assertNull(UpdatePolicy.normalizeBaseUrl("http://"))
    }

    @Test
    fun enforcesStrictSameOriginForApkAndRedirects() {
        // 严格同源：scheme + host + effective port 完全一致
        assertTrue(UpdatePolicy.isSameOrigin("http://10.0.2.2:8765/a", "http://10.0.2.2:8765/b"))
        assertTrue(UpdatePolicy.isSameOrigin("http://example.com/a", "http://example.com:80/b"))
        assertTrue(UpdatePolicy.isSameOrigin("https://example.com/a", "https://example.com:443/b"))
        assertTrue(UpdatePolicy.isSameOrigin("HTTPS://Example.COM/a", "https://example.com/b"))
        assertFalse(UpdatePolicy.isSameOrigin("http://example.com/a", "http://example.com:8080/b"))
        assertFalse(UpdatePolicy.isSameOrigin("http://example.com/a", "https://example.com/b"))
        assertFalse(UpdatePolicy.isSameOrigin("http://a.example.com/a", "http://b.example.com/b"))
        assertFalse(UpdatePolicy.isSameOrigin("ftp://example.com/a", "ftp://example.com/b"))
        assertFalse(UpdatePolicy.isSameOrigin("http://user@example.com/a", "http://example.com/b"))
        // 带 userInfo 的清单地址也拒绝
        assertNull(UpdatePolicy.normalizeBaseUrl("http://user:pw@example.com:8765"))
        assertNull(UpdatePolicy.normalizeBaseUrl("http://example.com:8765/?x=1"))

        val manifest = "http://10.0.2.2:8765/version.json"
        // 同源重定向：相对路径、绝对同源地址均允许
        assertEquals(
            "http://10.0.2.2:8765/app.apk",
            UpdatePolicy.resolveSameOriginRedirect("http://10.0.2.2:8765/redir.apk", manifest, "/app.apk"),
        )
        assertEquals(
            "http://10.0.2.2:8765/app.apk",
            UpdatePolicy.resolveSameOriginRedirect("http://10.0.2.2:8765/redir.apk", manifest, "http://10.0.2.2:8765/app.apk"),
        )
        assertEquals(
            "http://10.0.2.2:8765/v2/app.apk",
            UpdatePolicy.resolveSameOriginRedirect("http://10.0.2.2:8765/v1/redir.apk", manifest, "../v2/app.apk"),
        )
        // 跨源重定向：不同端口/主机/scheme/protocol-relative 一律拒绝
        assertNull(UpdatePolicy.resolveSameOriginRedirect("http://10.0.2.2:8765/redir.apk", manifest, "http://10.0.2.2:8766/app.apk"))
        assertNull(UpdatePolicy.resolveSameOriginRedirect("http://10.0.2.2:8765/redir.apk", manifest, "http://evil.example/app.apk"))
        assertNull(UpdatePolicy.resolveSameOriginRedirect("http://10.0.2.2:8765/redir.apk", manifest, "https://10.0.2.2:8765/app.apk"))
        assertNull(UpdatePolicy.resolveSameOriginRedirect("http://10.0.2.2:8765/redir.apk", manifest, "//evil.example/app.apk"))
        assertNull(UpdatePolicy.resolveSameOriginRedirect("http://10.0.2.2:8765/redir.apk", manifest, "ftp://10.0.2.2:8765/app.apk"))
        assertNull(UpdatePolicy.resolveSameOriginRedirect("http://10.0.2.2:8765/redir.apk", manifest, ""))
    }

    @Test
    fun rejectsInvalidManifests() {
        val badCases = listOf(
            null,
            "",
            "not json",
            "[]",
            validManifest.replace("\"versionCode\": 6", "\"versionCode\": 0"),
            validManifest.replace("\"versionCode\": 6", "\"versionCode\": -3"),
            validManifest.replace("\"versionCode\": 6", "\"versionCode\": 1.5"),
            validManifest.replace("\"versionCode\": 6,", ""),
            validManifest.replace("\"versionName\": \"2.1-test\",", ""),
            validManifest.replace("\"apkUrl\": \"app.apk\",", ""),
            validManifest.replace(validSha, "abc"),
            validManifest.replace(validSha, "z".repeat(64)),
            validManifest.replace("\"apkSize\": 12155088", "\"apkSize\": -1"),
            validManifest.replace("\"changelog\": \"新增功能\\n修复问题\"", "\"changelog\": 123"),
        )
        for (bad in badCases) {
            val r = UpdatePolicy.parseManifest(bad)
            assertTrue("expected rejection for: $bad", r is UpdateManifestResult.Error)
            assertNotNull((r as UpdateManifestResult.Error).message)
        }
        // apkSize/changelog 缺省可接受
        val minimal = """{"versionCode":1,"versionName":"1.0","apkUrl":"a.apk","apkSha256":"$validSha"}"""
        val ok = UpdatePolicy.parseManifest(minimal)
        assertTrue(ok is UpdateManifestResult.Success)
        assertEquals(0L, (ok as UpdateManifestResult.Success).manifest.apkSize)
        assertEquals("", ok.manifest.changelog)
    }

    @Test
    fun comparesVersionCodesForUpgradeSameAndDowngrade() {
        assertEquals(UpdateDecision.UPDATE_AVAILABLE, UpdatePolicy.compareVersions(5, 6))
        assertEquals(UpdateDecision.UP_TO_DATE, UpdatePolicy.compareVersions(5, 5))
        assertEquals(UpdateDecision.OLDER, UpdatePolicy.compareVersions(5, 4))
    }

    @Test
    fun formatsSizesReadably() {
        assertEquals("0 B", UpdatePolicy.formatSize(0))
        assertEquals("512 B", UpdatePolicy.formatSize(512))
        assertEquals("2.0 KB", UpdatePolicy.formatSize(2048))
        assertEquals("11.59 MB", UpdatePolicy.formatSize(12_155_088))
    }
}

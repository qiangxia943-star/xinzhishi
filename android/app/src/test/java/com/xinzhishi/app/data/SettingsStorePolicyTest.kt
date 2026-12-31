package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsStorePolicyTest {
    private val legacy = LegacyAiConfig(
        baseUrl = "http://old-host:18080/v1",
        apiKey = "sk-old-legacy",
        model = "qwen3.8-flash",
    )
    private val current = LegacyAiConfig(
        baseUrl = "https://api.example.com/v1",
        apiKey = "sk-current",
        model = "deepseek-chat",
    )

    @Test
    fun encryptedEmptyWithoutLegacyResolvesEmpty() {
        val res = AiSettingsPolicy.resolveLoad(
            encryptedAvailable = true,
            encryptedReadFailed = false,
            encryptedConfig = LegacyAiConfig("", "", ""),
            encryptedDisabled = false,
            legacy = null,
        )
        assertEquals(AiConfigLoadSource.EMPTY, res.source)
        assertNull(res.config)
        assertNull(res.error)
    }

    @Test
    fun legacyFallbackUsedOnlyWhenEncryptedReadableAndEmpty() {
        val fromLegacy = AiSettingsPolicy.resolveLoad(
            encryptedAvailable = true,
            encryptedReadFailed = false,
            encryptedConfig = LegacyAiConfig("", "", ""),
            encryptedDisabled = false,
            legacy = legacy,
        )
        assertEquals(AiConfigLoadSource.LEGACY_FALLBACK, fromLegacy.source)
        assertEquals(legacy, fromLegacy.config)

        // 加密存储有值：优先加密配置
        val fromEncrypted = AiSettingsPolicy.resolveLoad(
            encryptedAvailable = true,
            encryptedReadFailed = false,
            encryptedConfig = current,
            encryptedDisabled = false,
            legacy = legacy,
        )
        assertEquals(AiConfigLoadSource.ENCRYPTED, fromEncrypted.source)
        assertEquals(current, fromEncrypted.config)
    }

    @Test
    fun encryptedReadErrorNeverFallsBackOrOverwrites() {
        // 读密文异常：即便旧明文存在，也不得回退旧明文，更不能当空值覆盖/清空
        val res = AiSettingsPolicy.resolveLoad(
            encryptedAvailable = true,
            encryptedReadFailed = true,
            encryptedConfig = current,
            encryptedDisabled = false,
            legacy = legacy,
        )
        assertEquals(AiConfigLoadSource.READ_ERROR, res.source)
        assertNull(res.config)
        assertNotNull(res.error)
        assertTrue(res.error!!.contains("读取加密 AI 配置失败"))

        // 对应迁移决策：读异常保留一切
        assertEquals(
            LegacyMigrationDecision.READ_ERROR_KEEP,
            LegacySettingsMigration.decide(
                legacy = legacy,
                encryptedAvailable = true,
                written = true,
                readBack = legacy,
                encryptedExisting = current,
                encryptedReadError = true,
            ),
        )
    }

    @Test
    fun disabledFlagNeverResurrectsLegacyPlaintext() {
        // 用户主动禁用后：即使旧明文 fallback 还在，也必须返回空配置而不是复活旧明文
        val res = AiSettingsPolicy.resolveLoad(
            encryptedAvailable = true,
            encryptedReadFailed = false,
            encryptedConfig = LegacyAiConfig("", "", ""),
            encryptedDisabled = true,
            legacy = legacy,
        )
        assertEquals(AiConfigLoadSource.EMPTY, res.source)
        assertNull(res.config)
        assertNull(res.error)

        // 对应迁移决策：主动禁用时跳过迁移并触发废弃旧明文
        assertEquals(
            LegacyMigrationDecision.SKIPPED_DISABLED,
            LegacySettingsMigration.decide(
                legacy = legacy,
                encryptedAvailable = true,
                written = false,
                readBack = null,
                encryptedExisting = LegacyAiConfig("", "", ""),
                encryptedDisabled = true,
            ),
        )
        // 全部留空保存即主动禁用
        assertTrue(AiSettingsPolicy.isDisableRequest(AiConfig("", "", "")))
        assertTrue(AiSettingsPolicy.isDisableRequest(AiConfig("  ", "\t", "\n")))
        assertFalse(AiSettingsPolicy.isDisableRequest(AiConfig("https://api.example.com", "sk", "m")))
    }

    @Test
    fun encryptedUnavailableNeverFallsBackToLegacy() {
        // 加密存储初始化失败/不可用：禁止自动回退读取或使用旧明文配置，只上报错误状态
        val res = AiSettingsPolicy.resolveLoad(
            encryptedAvailable = false,
            encryptedReadFailed = false,
            encryptedConfig = null,
            encryptedDisabled = false,
            legacy = legacy,
        )
        assertEquals(AiConfigLoadSource.EMPTY, res.source)
        assertNull(res.config)
        assertNotNull(res.error)
        assertTrue(res.error!!.contains("禁止回退"))

        val empty = AiSettingsPolicy.resolveLoad(false, false, null, false, null)
        assertEquals(AiConfigLoadSource.EMPTY, empty.source)
        assertNull(empty.config)
        assertNotNull(empty.error)
        // 迁移决策仍保留 KEEP_LEGACY_ENCRYPTION_UNAVAILABLE（不清旧明文），但读取绝不使用旧明文
        assertEquals(
            LegacyMigrationDecision.KEEP_LEGACY_ENCRYPTION_UNAVAILABLE,
            LegacySettingsMigration.decide(
                legacy = legacy,
                encryptedAvailable = false,
                written = true,
                readBack = legacy,
            ),
        )
    }

    @Test
    fun legacyMigrationStillSkipsWhenEncryptedPresent() {
        assertEquals(
            LegacyMigrationDecision.SKIPPED_ENCRYPTED_PRESENT,
            LegacySettingsMigration.decide(
                legacy = legacy,
                encryptedAvailable = true,
                written = true,
                readBack = legacy,
                encryptedExisting = current,
            ),
        )
    }
}

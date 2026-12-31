package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LegacySettingsMigrationTest {
    private val legacy = LegacyAiConfig(
        baseUrl = "http://10.0.2.2:18080/v1",
        apiKey = "sk-legacy-key",
        model = "qwen3.8-flash",
    )

    @Test
    fun legacyConfigClearedOnlyAfterVerifiedEncryptedWriteAndReadBack() {
        assertEquals(
            LegacyMigrationDecision.MIGRATED_CLEAR_LEGACY,
            LegacySettingsMigration.decide(
                legacy = legacy,
                encryptedAvailable = true,
                written = true,
                readBack = legacy,
            ),
        )
        // 回读内容有首尾空白但规范化后一致，同样视为迁移成功
        assertEquals(
            LegacyMigrationDecision.MIGRATED_CLEAR_LEGACY,
            LegacySettingsMigration.decide(
                legacy = LegacyAiConfig("  ${legacy.baseUrl} ", " ${legacy.apiKey}", "${legacy.model}  "),
                encryptedAvailable = true,
                written = true,
                readBack = legacy,
            ),
        )
    }

    @Test
    fun migrationFailureKeepsLegacyData() {
        // 写入失败：保留旧明文数据
        assertEquals(
            LegacyMigrationDecision.MIGRATED_KEEP_LEGACY,
            LegacySettingsMigration.decide(legacy, encryptedAvailable = true, written = false, readBack = null),
        )
        // 回读不一致：保留旧明文数据
        assertEquals(
            LegacyMigrationDecision.MIGRATED_KEEP_LEGACY,
            LegacySettingsMigration.decide(
                legacy,
                encryptedAvailable = true,
                written = true,
                readBack = legacy.copy(apiKey = "sk-other-key"),
            ),
        )
        // 回读为空：保留旧明文数据
        assertEquals(
            LegacyMigrationDecision.MIGRATED_KEEP_LEGACY,
            LegacySettingsMigration.decide(legacy, encryptedAvailable = true, written = true, readBack = null),
        )
        // 加密存储不可用：保留旧数据并记录异常，不得清理
        assertEquals(
            LegacyMigrationDecision.KEEP_LEGACY_ENCRYPTION_UNAVAILABLE,
            LegacySettingsMigration.decide(legacy, encryptedAvailable = false, written = false, readBack = null),
        )
    }

    @Test
    fun noLegacyConfigIsNoop() {
        assertEquals(
            LegacyMigrationDecision.NO_LEGACY,
            LegacySettingsMigration.decide(null, encryptedAvailable = true, written = false, readBack = null),
        )
        assertEquals(
            LegacyMigrationDecision.NO_LEGACY,
            LegacySettingsMigration.decide(
                LegacyAiConfig("  ", "", ""),
                encryptedAvailable = true,
                written = false,
                readBack = null,
            ),
        )
    }

    @Test
    fun existingEncryptedConfigIsNeverOverwrittenByStaleLegacyValues() {
        val currentEncrypted = LegacyAiConfig(
            baseUrl = "https://api.example.com/v1",
            apiKey = "sk-current-key",
            model = "deepseek-chat",
        )
        // 加密存储已有完整现用配置：即使旧明文 fallback 同时存在（完整或残缺），一律跳过迁移
        assertEquals(
            LegacyMigrationDecision.SKIPPED_ENCRYPTED_PRESENT,
            LegacySettingsMigration.decide(
                legacy = legacy,
                encryptedAvailable = true,
                written = true,
                readBack = legacy,
                encryptedExisting = currentEncrypted,
            ),
        )
        // 旧明文只有残缺字段（如只剩旧 URL）也不得覆盖现用配置
        assertEquals(
            LegacyMigrationDecision.SKIPPED_ENCRYPTED_PRESENT,
            LegacySettingsMigration.decide(
                legacy = LegacyAiConfig("http://old-host:18080/v1", "", ""),
                encryptedAvailable = true,
                written = false,
                readBack = null,
                encryptedExisting = currentEncrypted,
            ),
        )
        // 即使加密存储当前只有部分字段（hasAny=true），也视为已有现用配置不覆盖
        assertEquals(
            LegacyMigrationDecision.SKIPPED_ENCRYPTED_PRESENT,
            LegacySettingsMigration.decide(
                legacy = legacy,
                encryptedAvailable = true,
                written = true,
                readBack = legacy,
                encryptedExisting = LegacyAiConfig("https://api.example.com/v1", "", ""),
            ),
        )
        // 加密存储为空（全空白 / null）时才允许迁移旧明文
        assertEquals(
            LegacyMigrationDecision.MIGRATED_CLEAR_LEGACY,
            LegacySettingsMigration.decide(
                legacy = legacy,
                encryptedAvailable = true,
                written = true,
                readBack = legacy,
                encryptedExisting = LegacyAiConfig("  ", "", ""),
            ),
        )
        assertEquals(
            LegacyMigrationDecision.MIGRATED_CLEAR_LEGACY,
            LegacySettingsMigration.decide(
                legacy = legacy,
                encryptedAvailable = true,
                written = true,
                readBack = legacy,
                encryptedExisting = null,
            ),
        )
    }
}

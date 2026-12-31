package com.xinzhishi.app.data

/** 旧版仅存于明文 fallback SharedPreferences 的 AI 配置 */
data class LegacyAiConfig(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
) {
    fun normalized(): LegacyAiConfig = LegacyAiConfig(baseUrl.trim(), apiKey.trim(), model.trim())

    val hasAny: Boolean
        get() = baseUrl.isNotBlank() || apiKey.isNotBlank() || model.isNotBlank()

    val isComplete: Boolean
        get() = baseUrl.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank()
}

enum class LegacyMigrationDecision {
    NO_LEGACY,
    MIGRATED_CLEAR_LEGACY,
    MIGRATED_KEEP_LEGACY,
    KEEP_LEGACY_ENCRYPTION_UNAVAILABLE,

    /** 加密存储已有现用配置：跳过旧明文迁移，绝不用陈旧/残缺旧值覆盖现有 URL/Key/Model */
    SKIPPED_ENCRYPTED_PRESENT,

    /** 用户已主动禁用 AI（加密存储存在明确禁用标记）：禁止迁移/复活旧明文配置 */
    SKIPPED_DISABLED,

    /** 读取加密配置异常：保留现有密文与旧明文，不覆盖、不改写、不清理 */
    READ_ERROR_KEEP,
}

/**
 * 旧版明文配置迁移决策（纯逻辑，便于单元测试）：
 * - 加密配置读取异常时一律 READ_ERROR_KEEP：不清空、不覆盖、不迁移；
 * - 用户主动禁用 AI 时 SKIPPED_DISABLED：不迁移，且调用方应废弃旧明文 fallback；
 * - 现有加密配置非空时 SKIPPED_ENCRYPTED_PRESENT（不写入、不覆盖、不清理旧数据）；
 * - 只有加密存储为空、可读、写入成功且回读内容与旧配置一致时，才允许清理旧明文 fallback。
 */
object LegacySettingsMigration {
    fun decide(
        legacy: LegacyAiConfig?,
        encryptedAvailable: Boolean,
        written: Boolean,
        readBack: LegacyAiConfig?,
        encryptedExisting: LegacyAiConfig? = null,
        encryptedReadError: Boolean = false,
        encryptedDisabled: Boolean = false,
    ): LegacyMigrationDecision {
        val src = legacy?.normalized()
        if (src == null || !src.hasAny) return LegacyMigrationDecision.NO_LEGACY
        if (encryptedReadError) return LegacyMigrationDecision.READ_ERROR_KEEP
        if (encryptedDisabled) return LegacyMigrationDecision.SKIPPED_DISABLED
        if (encryptedExisting?.normalized()?.hasAny == true) {
            return LegacyMigrationDecision.SKIPPED_ENCRYPTED_PRESENT
        }
        if (!encryptedAvailable) return LegacyMigrationDecision.KEEP_LEGACY_ENCRYPTION_UNAVAILABLE
        if (!written || readBack?.normalized() != src) {
            return LegacyMigrationDecision.MIGRATED_KEEP_LEGACY
        }
        return LegacyMigrationDecision.MIGRATED_CLEAR_LEGACY
    }
}

/** 加密 AI 配置存储的三态（空 / 读取失败 / 已主动禁用）与加载来源 */
enum class AiConfigLoadSource {
    ENCRYPTED,
    LEGACY_FALLBACK,
    EMPTY,
    READ_ERROR,
}

data class AiConfigResolution(
    val source: AiConfigLoadSource,
    val config: LegacyAiConfig?,
    val error: String? = null,
)

/**
 * SettingsStore 三态安全策略（纯逻辑，可单测）：
 * - 读密文异常时返回 READ_ERROR，不回退旧明文、不清空/覆盖密文；
 * - 用户主动禁用（标记 ai_disabled）时返回 EMPTY，绝不复活旧明文 fallback；
 * - 只有加密存储可读、非禁用、为空时才允许只读回退旧明文；
 * - 加密存储初始化失败/不可用时直接 EMPTY + 错误状态，禁止自动回退/使用旧明文配置；
 * - 主动禁用时调用方必须清理旧明文 fallback。
 */
object AiSettingsPolicy {
    const val MSG_READ_ERROR = "读取加密 AI 配置失败，已保留原有数据；请检查后重新保存 AI 配置"
    const val MSG_ENCRYPTION_UNAVAILABLE = "加密存储不可用，已禁止回退到旧明文配置；AI 配置无法读取或安全保存"
    const val MSG_DISABLE_CLEAR_LEGACY_FAILED = "AI 已禁用，但清理旧版明文配置失败"

    fun isDisableRequest(baseUrl: String, apiKey: String, model: String): Boolean =
        baseUrl.isBlank() && apiKey.isBlank() && model.isBlank()

    fun isDisableRequest(config: AiConfig): Boolean =
        isDisableRequest(config.baseUrl, config.apiKey, config.model)

    fun resolveLoad(
        encryptedAvailable: Boolean,
        encryptedReadFailed: Boolean,
        encryptedConfig: LegacyAiConfig?,
        encryptedDisabled: Boolean,
        legacy: LegacyAiConfig?,
    ): AiConfigResolution {
        val legacyClean = legacy?.normalized()?.takeIf { it.hasAny }
        if (!encryptedAvailable) {
            // 加密存储初始化失败/不可用：禁止读取或使用旧明文配置，并上报错误状态
            return AiConfigResolution(AiConfigLoadSource.EMPTY, null, MSG_ENCRYPTION_UNAVAILABLE)
        }
        if (encryptedReadFailed) {
            return AiConfigResolution(AiConfigLoadSource.READ_ERROR, null, MSG_READ_ERROR)
        }
        if (encryptedDisabled) {
            return AiConfigResolution(AiConfigLoadSource.EMPTY, null, null)
        }
        val encClean = encryptedConfig?.normalized()?.takeIf { it.hasAny }
        if (encClean != null) return AiConfigResolution(AiConfigLoadSource.ENCRYPTED, encClean, null)
        if (legacyClean != null) return AiConfigResolution(AiConfigLoadSource.LEGACY_FALLBACK, legacyClean, null)
        return AiConfigResolution(AiConfigLoadSource.EMPTY, null, null)
    }
}

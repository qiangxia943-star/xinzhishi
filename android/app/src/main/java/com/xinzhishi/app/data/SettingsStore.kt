package com.xinzhishi.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * AI 配置加密存储（三态安全：加密为空 / 读取失败 / 用户主动禁用）。
 * 安全约束：
 * - 加密存储不可用时绝不回退到明文 SharedPreferences 保存 API Key，保存失败抛出异常由界面提示；
 * - 读取密文异常时禁止当作空值覆盖或清空：保留现有密文并记录 lastError 上报，绝不自动回退明文；
 * - 用户全部留空保存 = 主动禁用：在加密存储写入明确 ai_disabled 标记并废弃/清理旧明文 fallback，
 *   重启/回读时绝不复活旧明文配置；
 * - 旧版仅存于明文 fallback 的配置只有在「加密存储为空且可读、成功加密写入并回读一致」后才清理；
 *   若加密存储已有现用配置或已禁用（或读取异常），一律跳过迁移，禁止用陈旧/残缺旧值覆盖现用配置。
 */
class SettingsStore(context: Context) {
    private val appContext = context.applicationContext

    @Volatile
    private var initError: String? = null

    private val prefs: SharedPreferences? by lazy { initEncryptedAndMigrate() }

    private fun initEncryptedAndMigrate(): SharedPreferences? {
        val encrypted: SharedPreferences = try {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        } catch (e: Exception) {
            val detail = e.message ?: e.javaClass.simpleName
            // 加密存储初始化失败：严格禁止自动回退读取/使用旧明文配置，也不读取旧明文内容
            initError = "加密存储初始化失败：$detail；已禁止回退到旧明文配置"
            return null
        }
        val legacy = readLegacyConfig()

        // 先读取现有加密状态：读取异常时保留原密文，不覆盖、不迁移、不清理
        var existingEncrypted = LegacyAiConfig("", "", "")
        var encryptedDisabled = false
        var encryptedReadError: String? = null
        try {
            existingEncrypted = readEncryptedConfig(encrypted)
            encryptedDisabled = encrypted.getBoolean(KEY_DISABLED, false)
        } catch (e: Exception) {
            val detail = e.message ?: e.javaClass.simpleName
            encryptedReadError = detail
            initError = "${AiSettingsPolicy.MSG_READ_ERROR}（$detail）"
        }

        if (legacy != null) {
            val preDecision = LegacySettingsMigration.decide(
                legacy = legacy,
                encryptedAvailable = true,
                written = false,
                readBack = null,
                encryptedExisting = existingEncrypted,
                encryptedReadError = encryptedReadError != null,
                encryptedDisabled = encryptedDisabled,
            )
            when (preDecision) {
                LegacyMigrationDecision.READ_ERROR_KEEP -> {
                    // 读取密文失败：保留密文与旧明文，不做任何写入/清理
                    return encrypted
                }
                LegacyMigrationDecision.SKIPPED_DISABLED -> {
                    // 用户已主动禁用 AI：废弃旧明文 fallback，防止任何路径复活旧配置
                    if (!clearLegacyConfig()) {
                        initError = AiSettingsPolicy.MSG_DISABLE_CLEAR_LEGACY_FAILED
                    }
                    return encrypted
                }
                LegacyMigrationDecision.SKIPPED_ENCRYPTED_PRESENT -> {
                    // 加密存储已有现用配置：不改写、不清理旧明文残留（也不会被读取/覆盖现用配置）
                    return encrypted
                }
                else -> Unit
            }
            var written = false
            var readBack: LegacyAiConfig? = null
            var writeError: String? = null
            try {
                written = encrypted.edit()
                    .putString(KEY_BASE_URL, legacy.baseUrl)
                    .putString(KEY_API_KEY, legacy.apiKey)
                    .putString(KEY_MODEL, legacy.model)
                    .putBoolean(KEY_DISABLED, false)
                    .commit()
                if (written) readBack = readEncryptedConfig(encrypted)
            } catch (e: Exception) {
                writeError = e.message ?: e.javaClass.simpleName
            }
            val decision = LegacySettingsMigration.decide(
                legacy = legacy,
                encryptedAvailable = true,
                written = written && writeError == null,
                readBack = readBack,
                encryptedExisting = existingEncrypted,
                encryptedReadError = encryptedReadError != null,
                encryptedDisabled = encryptedDisabled,
            )
            when (decision) {
                LegacyMigrationDecision.MIGRATED_CLEAR_LEGACY -> {
                    if (!clearLegacyConfig()) {
                        initError = "旧版 AI 配置已加密迁移，但清理旧明文配置失败"
                    }
                }
                LegacyMigrationDecision.MIGRATED_KEEP_LEGACY -> {
                    initError = "旧版明文 AI 配置迁移校验失败，已保留旧配置" +
                        (writeError?.let { "（$it）" } ?: "")
                }
                LegacyMigrationDecision.KEEP_LEGACY_ENCRYPTION_UNAVAILABLE -> {
                    initError = "旧版明文 AI 配置未能迁移，已保留旧配置"
                }
                LegacyMigrationDecision.SKIPPED_ENCRYPTED_PRESENT,
                LegacyMigrationDecision.SKIPPED_DISABLED,
                LegacyMigrationDecision.READ_ERROR_KEEP,
                LegacyMigrationDecision.NO_LEGACY,
                -> Unit
            }
        }
        return encrypted
    }

    private fun readLegacyConfig(): LegacyAiConfig? {
        return try {
            val p = appContext.getSharedPreferences(FALLBACK_PREFS, Context.MODE_PRIVATE)
            val cfg = LegacyAiConfig(
                baseUrl = p.getString(KEY_BASE_URL, "").orEmpty(),
                apiKey = p.getString(KEY_API_KEY, "").orEmpty(),
                model = p.getString(KEY_MODEL, "").orEmpty(),
            ).normalized()
            if (cfg.hasAny) cfg else null
        } catch (e: Exception) {
            initError = "读取旧版明文配置失败：${e.message ?: e.javaClass.simpleName}"
            null
        }
    }

    private fun clearLegacyConfig(): Boolean {
        return try {
            appContext.getSharedPreferences(FALLBACK_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        } catch (_: Exception) {
            false
        }
    }

    private fun readEncryptedConfig(p: SharedPreferences): LegacyAiConfig = LegacyAiConfig(
        baseUrl = p.getString(KEY_BASE_URL, "").orEmpty(),
        apiKey = p.getString(KEY_API_KEY, "").orEmpty(),
        model = p.getString(KEY_MODEL, "").orEmpty(),
    ).normalized()

    /**
     * 读取配置：
     * - 加密读取异常：返回空配置并上报 lastError（不清空密文、不回退旧明文）；
     * - 主动禁用：返回空配置（不复活旧明文）；
     * - 加密有值：返回加密配置；
     * - 加密可读且为空：才允许只读回退旧明文（不写入明文）；
     * - 加密存储初始化失败/不可用：返回空配置并上报错误，禁止回退读取旧明文。
     */
    fun loadAiConfig(): AiConfig {
        val p = prefs
        if (p == null) {
            if (initError == null) initError = AiSettingsPolicy.MSG_ENCRYPTION_UNAVAILABLE
            return AiConfig("", "", "")
        }
        var encryptedConfig: LegacyAiConfig? = null
        var encryptedDisabled = false
        var readFailed = false
        try {
            encryptedConfig = readEncryptedConfig(p)
            encryptedDisabled = p.getBoolean(KEY_DISABLED, false)
        } catch (e: Exception) {
            readFailed = true
            initError = "${AiSettingsPolicy.MSG_READ_ERROR}（${e.message ?: e.javaClass.simpleName}）"
        }
        // 仅在需要判断回退时才读取旧明文；读取异常/已禁用时绝不使用它
        val legacy = if (!readFailed && !encryptedDisabled) readLegacyConfig() else null
        val res = AiSettingsPolicy.resolveLoad(
            encryptedAvailable = true,
            encryptedReadFailed = readFailed,
            encryptedConfig = encryptedConfig,
            encryptedDisabled = encryptedDisabled,
            legacy = legacy,
        )
        if (res.error != null) initError = res.error
        return res.config?.let { AiConfig(it.baseUrl, it.apiKey, it.model) } ?: AiConfig("", "", "")
    }

    /**
     * 保存配置到加密存储；任何失败都会抛出异常（不再静默回退明文）。
     * 全部留空 = 主动禁用：写入 ai_disabled=true 并清理旧明文 fallback；
     * 非空保存 = 启用：写入配置并移除禁用标记，同时清理旧明文 fallback。
     * 使用 commit() 确认写入结果。
     */
    @Throws(IllegalStateException::class)
    fun saveAiConfig(config: AiConfig) {
        val p = prefs ?: throw IllegalStateException(
            "加密存储不可用，无法安全保存 API Key" + (initError?.let { "（$it）" } ?: ""),
        )
        val base = config.baseUrl.trim()
        val key = config.apiKey.trim()
        val model = config.model.trim()
        val disable = AiSettingsPolicy.isDisableRequest(base, key, model)
        val ok = try {
            p.edit()
                .putString(KEY_BASE_URL, base)
                .putString(KEY_API_KEY, key)
                .putString(KEY_MODEL, model)
                .putBoolean(KEY_DISABLED, disable)
                .commit()
        } catch (e: Exception) {
            throw IllegalStateException("保存 AI 配置失败：${e.message ?: e.javaClass.simpleName}")
        }
        if (!ok) throw IllegalStateException("保存 AI 配置失败：本地加密存储写入未成功")
        // 写入成功后再清理旧版明文 fallback（禁用时尤其必须废弃，防止回读复活旧配置）
        val cleared = clearLegacyConfig()
        initError = when {
            disable && !cleared -> AiSettingsPolicy.MSG_DISABLE_CLEAR_LEGACY_FAILED
            !disable && !cleared -> "AI 配置已保存，但清理旧版明文残留失败"
            else -> null
        }
    }

    /** 最近一次存储错误（初始化/迁移/读取失败时非空），供界面提示 */
    fun lastError(): String? = initError

    private companion object {
        const val PREFS_NAME = "xinzhishi_ai_settings"
        const val FALLBACK_PREFS = "xinzhishi_ai_settings_fallback"
        const val KEY_BASE_URL = "base_url"
        const val KEY_API_KEY = "api_key"
        const val KEY_MODEL = "model"
        const val KEY_DISABLED = "ai_disabled"
    }
}

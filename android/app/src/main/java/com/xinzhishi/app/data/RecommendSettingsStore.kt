package com.xinzhishi.app.data

import android.content.Context

/**
 * 每日推荐设置（非敏感明文 SharedPreferences）：
 * - recommendations_enabled：控制 Dock 是否显示「推荐」栏目（默认开启）；
 * - recommend_keywords：用户自定义关注关键词覆盖（逗号/空格分隔，留空则按收藏标签权重）。
 * - auto_refresh / background_refresh / wifi_only_background：刷新调度开关（默认 开/开/关）；
 * - no_key_hint_dismissed：推荐页无 Key 引导条关闭状态。
 */
class RecommendSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(): Boolean = try {
        prefs.getBoolean(KEY_ENABLED, true)
    } catch (_: Exception) {
        true
    }

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).commit()
    }

    fun keywordsOverride(): String = try {
        prefs.getString(KEY_KEYWORDS, "").orEmpty()
    } catch (_: Exception) {
        ""
    }

    fun setKeywordsOverride(raw: String) {
        prefs.edit().putString(KEY_KEYWORDS, raw.trim()).commit()
    }

    fun isAutoRefreshEnabled(): Boolean = try {
        prefs.getBoolean(KEY_AUTO_REFRESH, true)
    } catch (_: Exception) {
        true
    }

    fun setAutoRefreshEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_REFRESH, enabled).commit()
    }

    fun isBackgroundRefreshEnabled(): Boolean = try {
        prefs.getBoolean(KEY_BACKGROUND_REFRESH, true)
    } catch (_: Exception) {
        true
    }

    fun setBackgroundRefreshEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BACKGROUND_REFRESH, enabled).commit()
    }

    fun isWifiOnlyBackground(): Boolean = try {
        prefs.getBoolean(KEY_WIFI_ONLY_BACKGROUND, false)
    } catch (_: Exception) {
        false
    }

    fun setWifiOnlyBackground(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY_BACKGROUND, enabled).commit()
    }

    fun isNoKeyHintDismissed(): Boolean = try {
        prefs.getBoolean(KEY_NO_KEY_HINT_DISMISSED, false)
    } catch (_: Exception) {
        false
    }

    fun setNoKeyHintDismissed(dismissed: Boolean) {
        prefs.edit().putBoolean(KEY_NO_KEY_HINT_DISMISSED, dismissed).commit()
    }

    companion object {
        const val PREFS_NAME = "xinzhishi_recommend"
        const val KEY_ENABLED = "recommendations_enabled"
        const val KEY_KEYWORDS = "recommend_keywords"
        const val KEY_AUTO_REFRESH = "recommend_auto_refresh"
        const val KEY_BACKGROUND_REFRESH = "recommend_background_refresh"
        const val KEY_WIFI_ONLY_BACKGROUND = "recommend_wifi_only_background"
        const val KEY_NO_KEY_HINT_DISMISSED = "recommend_no_key_hint_dismissed"
    }
}

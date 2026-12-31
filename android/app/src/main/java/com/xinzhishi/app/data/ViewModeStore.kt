package com.xinzhishi.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 首页资料列表视图模式：默认紧凑横条（一屏可扫 6~8 条），可一键切换卡片 */
enum class LibraryViewMode(val key: String, val label: String) {
    LIST("list", "横条"),
    CARD("card", "卡片"),
    ;

    companion object {
        val DEFAULT_MODE: LibraryViewMode = LIST

        fun fromKey(raw: String?): LibraryViewMode =
            entries.firstOrNull { it.key == raw?.trim()?.lowercase() } ?: LIST
    }
}

enum class ThemeMode(val key: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色");

    companion object {
        val DEFAULT_MODE = SYSTEM

        fun fromKey(raw: String?): ThemeMode =
            entries.firstOrNull { it.key == raw?.trim()?.lowercase() } ?: DEFAULT_MODE
    }
}

enum class TimelineViewMode(val key: String, val label: String) {
    LIST("list", "列表"),
    ALBUM("album", "相册");

    companion object {
        val DEFAULT_MODE = LIST

        fun fromKey(raw: String?): TimelineViewMode =
            entries.firstOrNull { it.key == raw?.trim()?.lowercase() } ?: DEFAULT_MODE
    }
}

/** 同一进程的 Activity 共用两条模式流，首次订阅直接读取持久化值。 */
class ViewModeStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val modes = sharedModes(prefs)
    val themeMode: StateFlow<ThemeMode> = modes.theme
    val timelineViewMode: StateFlow<TimelineViewMode> = modes.timeline

    fun load(): LibraryViewMode = LibraryViewMode.fromKey(prefs.getString(KEY_MODE, null))

    fun save(mode: LibraryViewMode) {
        prefs.edit().putString(KEY_MODE, mode.key).apply()
    }

    fun loadThemeMode(): ThemeMode = themeMode.value

    fun saveThemeMode(mode: ThemeMode) = synchronized(modes) {
        prefs.edit().putString(KEY_THEME_MODE, mode.key).apply()
        modes.mutableTheme.value = mode
    }

    fun loadTimelineViewMode(): TimelineViewMode = timelineViewMode.value

    fun saveTimelineViewMode(mode: TimelineViewMode) = synchronized(modes) {
        prefs.edit().putString(KEY_TIMELINE_MODE, mode.key).apply()
        modes.mutableTimeline.value = mode
    }

    fun loadAutoTranslateTitles(): Boolean = prefs.getBoolean(KEY_AUTO_TRANSLATE_REC, true)

    fun saveAutoTranslateTitles(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_TRANSLATE_REC, enabled).apply()
    }

    /** 自动生成中文要点（含英文译题）：默认开启；未配置 AI Key 时由调用方置灰说明 */
    fun loadAutoBrief(): Boolean = prefs.getBoolean(KEY_AUTO_BRIEF_REC, true)

    fun saveAutoBrief(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_BRIEF_REC, enabled).apply()
    }

    /** 上次使用的高亮颜色（默认暖黄；非法/损坏值回退 YELLOW）。 */
    fun loadLastHighlightColor(): HighlightColor =
        HighlightColor.fromKeyOrYellow(prefs.getString(KEY_LAST_HIGHLIGHT_COLOR, null))

    fun saveLastHighlightColor(color: HighlightColor) {
        prefs.edit().putString(KEY_LAST_HIGHLIGHT_COLOR, color.key).apply()
    }

    private class Modes(prefs: SharedPreferences) {
        val mutableTheme = MutableStateFlow(ThemeMode.fromKey(prefs.getString(KEY_THEME_MODE, null)))
        val mutableTimeline = MutableStateFlow(TimelineViewMode.fromKey(prefs.getString(KEY_TIMELINE_MODE, null)))
        val theme = mutableTheme.asStateFlow()
        val timeline = mutableTimeline.asStateFlow()
    }

    companion object {
        const val PREFS_NAME = "xinzhishi_ui_prefs"
        const val KEY_MODE = "library_view_mode"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_TIMELINE_MODE = "timeline_view_mode"
        const val KEY_AUTO_TRANSLATE_REC = "recommend_auto_translate_titles"
        const val KEY_AUTO_BRIEF_REC = "recommend_auto_brief"
        const val KEY_LAST_HIGHLIGHT_COLOR = "last_highlight_color"
        val DEFAULT_MODE: LibraryViewMode = LibraryViewMode.DEFAULT_MODE

        private var shared: Modes? = null

        @Synchronized
        private fun sharedModes(prefs: SharedPreferences): Modes =
            shared ?: Modes(prefs).also { shared = it }

        fun themeModeFlow(context: Context): StateFlow<ThemeMode> = ViewModeStore(context).themeMode

        fun timelineViewModeFlow(context: Context): StateFlow<TimelineViewMode> = ViewModeStore(context).timelineViewMode
    }
}

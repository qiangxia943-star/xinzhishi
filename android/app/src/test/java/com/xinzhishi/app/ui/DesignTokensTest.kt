package com.xinzhishi.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import com.xinzhishi.app.data.ThemeMode
import com.xinzhishi.app.data.TimelineViewMode
import com.xinzhishi.app.data.HighlightColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** v3.2.0 设计 token / 5 级字阶 / WCAG 对比度契约测试。 */
class DesignTokensTest {
    @Test
    fun v320ColorTokensMatchSpec() {
        with(LightAppPalette) {
            assertEquals(Color(0xFFF5F6F8), background)
            assertEquals(Color(0xFFFFFFFF), surface1)
            assertEquals(Color(0xFFEDF0F4), surface2)
            assertEquals(Color(0xFFE3E7ED), surface3)
            assertEquals(Color(0xFFF2F4F7), cardRead)
            assertEquals(Color(0xFFE2F1EE), highlight)
            assertEquals(Color(0x1410151C), hairline)
            assertEquals(Color(0x1410151C), border)
            assertEquals(Color(0x1410151C), divider)
            assertEquals(Color(0xFF7E8A99), controlBorder)
            assertEquals(Color(0xFF10151C), textPrimary)
            assertEquals(Color(0xFF3A434F), textSecondary)
            assertEquals(Color(0xFF576270), textMuted)
            assertEquals(Color(0xFF0B5F57), accent)
            assertEquals(Color(0xFF084B44), accentPressed)
            assertEquals(Color(0xFFFFFFFF), onAccent)
            assertEquals(Color(0xFF0C6B49), success)
            assertEquals(Color(0xFF925200), warning)
            assertEquals(Color(0xFFB3261E), error)
            assertEquals(Color(0xFF1F5FA8), info)
            assertEquals(Color(0xFF5B4A8A), violet)
            assertEquals(Color(0xFF1B222C), snackbarContainer)
            assertEquals(Color(0xFFF2F4F7), snackbarContent)
            assertEquals(Color(0xFF3FD9C6), snackbarAction)
            assertEquals(Color(0xFFFFFFFF), surfaceElevated)
            assertEquals(Color(0xFF0F141A), scrim)
            assertEquals(Color(0xFFE6E9EF), pdfCanvasBg)
            assertEquals(Color(0xFFEDF2F7), starMapCanvasTop)
            assertEquals(Color(0xFFF5F6F8), starMapCanvasBottom)
            // 旧别名收敛
            assertEquals(accent, primaryLight)
            assertEquals(accent, primaryDim)
            assertEquals(accent, primaryGlow)
            assertEquals(hairline, glassOverlay)
            assertEquals(hairline, glassBorderTop)
            assertEquals(accent, glassBorderMid)
            assertEquals(hairline, glassBorderEnd)
            assertEquals(articleBlue, info)
            assertFalse(isDark)
        }
        with(DarkAppPalette) {
            assertEquals(Color(0xFF0C0D10), background)
            assertEquals(Color(0xFF16181D), surface1)
            assertEquals(Color(0xFF1F2229), surface2)
            assertEquals(Color(0xFF2A2E36), surface3)
            assertEquals(Color(0xFF121419), cardRead)
            assertEquals(Color(0xFF162B29), highlight)
            assertEquals(Color(0x14F2F4F7), hairline)
            assertEquals(Color(0x14F2F4F7), border)
            assertEquals(Color(0x14F2F4F7), divider)
            assertEquals(Color(0xFF687385), controlBorder)
            assertEquals(Color(0xFFF2F4F7), textPrimary)
            assertEquals(Color(0xFFB9C2CE), textSecondary)
            assertEquals(Color(0xFF8D97A6), textMuted)
            assertEquals(Color(0xFF3FD9C6), accent)
            assertEquals(Color(0xFF2CC2B0), accentPressed)
            assertEquals(Color(0xFF06231F), onAccent)
            assertEquals(Color(0xFF4ADE9E), success)
            assertEquals(Color(0xFFF0B429), warning)
            assertEquals(Color(0xFFFF7B72), error)
            assertEquals(Color(0xFF7CC4FF), info)
            assertEquals(Color(0xFFB7A6E8), violet)
            assertEquals(Color(0xFF232832), snackbarContainer)
            assertEquals(Color(0xFFF2F4F7), snackbarContent)
            assertEquals(Color(0xFF3FD9C6), snackbarAction)
            assertEquals(Color(0xFF1F2229), surfaceElevated)
            assertEquals(Color(0xFF000000), scrim)
            assertEquals(Color(0xFF121419), pdfCanvasBg)
            assertEquals(Color(0xFF131720), starMapCanvasTop)
            assertEquals(Color(0xFF0C0D10), starMapCanvasBottom)
            assertEquals(accent, primaryLight)
            assertEquals(accent, primaryDim)
            assertEquals(accent, primaryGlow)
            assertEquals(hairline, glassOverlay)
            assertEquals(hairline, glassBorderTop)
            assertEquals(accent, glassBorderMid)
            assertEquals(hairline, glassBorderEnd)
            assertTrue(isDark)
        }
    }

    @Test
    fun v320TypographyAndGridCompliance() {
        val allStyles = listOf(
            AppText.Title, AppText.Section, AppText.Body, AppText.BodyStrong,
            AppText.ReadingBody, AppText.Meta, AppText.MetaStrong, AppText.MetaTabular,
            AppText.Badge, AppText.BadgeTabular,
            AppText.Heading1, AppText.Heading2, AppText.Heading3, AppText.Subtitle,
            AppText.DialogTitle, AppText.BodyLarge, AppText.BodyMedium, AppText.CardTitle,
            AppText.CardSummary, AppText.LabelSmall, AppText.ChipLabel, AppText.SectionLabel,
            AppText.Caption, AppText.CardMeta,
        )
        val allowedSizes = setOf(22f, 16f, 15f, 14f, 12f, 11f)
        for (style in allStyles) {
            assertTrue("size ${style.fontSize.value} not in 5-level scale", style.fontSize.value in allowedSizes)
            assertEquals("letterSpacing must be 0", 0f, style.letterSpacing.value, 0.001f)
            assertTrue("W800 is forbidden", style.fontWeight != FontWeight.W800)
        }
        assertEquals(22f, AppText.Title.fontSize.value, 0.01f)
        assertEquals(FontWeight.W700, AppText.Title.fontWeight)
        assertEquals(16f, AppText.Section.fontSize.value, 0.01f)
        assertEquals(FontWeight.W600, AppText.Section.fontWeight)
        assertEquals(14f, AppText.Body.fontSize.value, 0.01f)
        assertEquals(FontWeight.W600, AppText.BodyStrong.fontWeight)
        assertEquals(15f, AppText.ReadingBody.fontSize.value, 0.01f)
        assertEquals(24f, AppText.ReadingBody.lineHeight.value, 0.01f)
        assertEquals(12f, AppText.Meta.fontSize.value, 0.01f)
        assertEquals(11f, AppText.Badge.fontSize.value, 0.01f)
        assertEquals("tnum", AppText.MetaTabular.fontFeatureSettings)
        assertEquals("tnum", AppText.BadgeTabular.fontFeatureSettings)
        assertTrue(AppText.MetaTabular.fontWeight == FontWeight.W400)
        assertTrue(AppText.BadgeTabular.fontWeight == FontWeight.W500)

        // 4dp 网格间距（xxs=2dp 仅控件内微调）
        val spacing = listOf(
            Spacing.xs, Spacing.sm, Spacing.md, Spacing.lg, Spacing.lg2, Spacing.xl, Spacing.xxl,
        )
        for (dp in spacing) assertEquals(0f, dp.value % 4f, 0.001f)
        assertEquals(2f, Spacing.xxs.value, 0.001f)
        assertEquals(16f, Spacing.lg.value, 0.001f)

        // 尺寸与圆角
        assertEquals(48f, Sizes.minTouch.value, 0.001f)
        assertEquals(48f, Sizes.primaryButton.value, 0.001f)
        assertEquals(48f, Sizes.secondaryButton.value, 0.001f)
        assertEquals(68f, Sizes.listRowHeight.value, 0.001f)
        assertEquals(52f, Sizes.readerTopBar.value, 0.001f)
        assertEquals(80f, Sizes.bottomNavHeight.value, 0.001f)
        assertEquals(4f, Radius.xs.value, 0.001f)
        assertEquals(8f, Radius.sm.value, 0.001f)
        assertEquals(10f, Radius.md.value, 0.001f)
        assertEquals(12f, Radius.lg.value, 0.001f)
        assertEquals(16f, Radius.xl.value, 0.001f)
        assertEquals(28f, Radius.sheet.value, 0.001f)
        assertEquals(12f, Radius.card.value, 0.001f)
        assertEquals(16f, Radius.dialog.value, 0.001f)

        // 动效分级与统一曲线
        assertTrue(Motion.EXIT < Motion.STANDARD)
        assertEquals(120, Motion.QUICK)
        assertEquals(150, Motion.FAST)
        assertEquals(180, Motion.EXIT)
        assertEquals(250, Motion.STANDARD)
        assertEquals(320, Motion.LARGE)
        assertEquals(Motion.Easing, Motion.EasingFast)
    }

    private fun luminance(c: Color): Double {
        fun linearChannel(value: Float): Double {
            val d = value.toDouble()
            return if (d <= 0.04045) d / 12.92 else Math.pow((d + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * linearChannel(c.red) + 0.7152 * linearChannel(c.green) + 0.0722 * linearChannel(c.blue)
    }

    private fun contrast(a: Color, b: Color): Double {
        val l1 = luminance(a)
        val l2 = luminance(b)
        return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
    }

    /** source-over 合成：overlay（含 alpha）叠在 opaque base 上 */
    private fun blend(overlay: Color, base: Color): Color {
        val a = overlay.alpha
        val inv = 1f - a
        return Color(
            red = overlay.red * a + base.red * inv,
            green = overlay.green * a + base.green * inv,
            blue = overlay.blue * a + base.blue * inv,
            alpha = 1f,
        )
    }

    private fun assertContrast(palette: AppColorPalette, label: String) {
        val surfaces = listOf(
            "background" to palette.background,
            "surface1" to palette.surface1,
            "surface2" to palette.surface2,
            "cardRead" to palette.cardRead,
            "highlight" to palette.highlight,
        )
        val foregrounds = listOf(
            "textPrimary" to palette.textPrimary,
            "textSecondary" to palette.textSecondary,
            "textMuted" to palette.textMuted,
            "accent" to palette.accent,
            "accentPressed" to palette.accentPressed,
            "success" to palette.success,
            "warning" to palette.warning,
            "error" to palette.error,
            "info" to palette.info,
            "violet" to palette.violet,
        )
        for ((bgName, bg) in surfaces) {
            for ((fgName, fg) in foregrounds) {
                val ratio = contrast(fg, bg)
                assertTrue("$label $fgName on $bgName = $ratio < 4.5", ratio >= 4.5)
            }
        }
    }

    @Test
    fun lightAndDarkTextContrastExceedsWcagAA() {
        assertContrast(LightAppPalette, "light")
        assertContrast(DarkAppPalette, "dark")
    }

    @Test
    fun compositedBadgesAndNavIndicatorMeetWcagAA() {
        fun checkPalette(p: AppColorPalette, badgeAlpha: Float, navAlpha: Float, label: String) {
            val surfaces = listOf(p.surface1, p.surface2)
            val tokens = listOf(
                "accent" to p.accent,
                "warning" to p.warning,
                "info" to p.info,
                "violet" to p.violet,
                "error" to p.error,
                "success" to p.success,
            )
            for (base in surfaces) {
                for ((name, fg) in tokens) {
                    val bg = blend(fg.copy(alpha = badgeAlpha), base)
                    val ratio = contrast(fg, bg)
                    assertTrue("$label badge $name contrast $ratio < 4.5", ratio >= 4.5)
                }
                val navBg = blend(p.accent.copy(alpha = navAlpha), base)
                assertTrue("$label nav indicator contrast ${contrast(p.accent, navBg)} < 4.5",
                    contrast(p.accent, navBg) >= 4.5)
                assertTrue("$label controlBorder on surface $base", contrast(p.controlBorder, base) >= 3.0)
            }
            // 强调底上的文字
            assertTrue("$label onAccent/accent", contrast(p.onAccent, p.accent) >= 4.5)
            assertTrue("$label onAccent/accentPressed", contrast(p.onAccent, p.accentPressed) >= 4.5)
            // Snackbar 容器
            assertTrue("$label snackbar content", contrast(p.snackbarContent, p.snackbarContainer) >= 4.5)
            assertTrue("$label snackbar action", contrast(p.snackbarAction, p.snackbarContainer) >= 4.5)
            assertTrue("$label snackbar error icon", contrast(Color(0xFFFF7B72), p.snackbarContainer) >= 4.5)
        }
        checkPalette(LightAppPalette, badgeAlpha = 0.12f, navAlpha = 0.14f, label = "light")
        checkPalette(DarkAppPalette, badgeAlpha = 0.14f, navAlpha = 0.16f, label = "dark")
    }

    @Test
    fun controlBordersAndFocusRingMeetWcagNonText() {
        for ((name, p) in listOf("light" to LightAppPalette, "dark" to DarkAppPalette)) {
            for ((surfaceName, bg) in listOf("surface1" to p.surface1, "surface2" to p.surface2)) {
                val borderRatio = contrast(p.controlBorder, bg)
                val focusRatio = contrast(p.accent, bg)
                assertTrue("$name controlBorder on $surfaceName = $borderRatio < 3.0", borderRatio >= 3.0)
                assertTrue("$name focus ring on $surfaceName = $focusRatio < 3.0", focusRatio >= 3.0)
            }
        }
    }

    @Test
    fun v320MainTabLabelsAreUnifiedAndSingleLine() {
        val tabs = com.xinzhishi.app.data.MainTab.entries
        assertEquals(5, tabs.size)
        assertEquals("收藏", com.xinzhishi.app.data.MainTab.LIBRARY.label)
        assertEquals("时间", com.xinzhishi.app.data.MainTab.TIMELINE.label)
        assertEquals("推荐", com.xinzhishi.app.data.MainTab.RECOMMEND.label)
        assertEquals("星图", com.xinzhishi.app.data.MainTab.STARMAP.label)
        assertEquals("设置", com.xinzhishi.app.data.MainTab.PROFILE.label)
        for (tab in tabs) {
            assertEquals(tab.label, tab.compactLabel)
            assertTrue(tab.label.length <= 2)
        }
    }

    @Test
    fun v320MotionDurationsAndRadiiMatchSpec() {
        assertEquals(120, Motion.QUICK)
        assertEquals(150, Motion.FAST)
        assertEquals(180, Motion.EXIT)
        assertEquals(250, Motion.STANDARD)
        assertEquals(320, Motion.LARGE)
        assertEquals(120, Motion.PRESS)
        assertEquals(180, Motion.STAR)
        assertTrue(Motion.EXIT < Motion.STANDARD)
        assertTrue(Motion.STANDARD < Motion.LARGE)
        assertEquals(4f, Radius.xs.value, 0.001f)
        assertEquals(8f, Radius.sm.value, 0.001f)
        assertEquals(10f, Radius.md.value, 0.001f)
        assertEquals(12f, Radius.lg.value, 0.001f)
        assertEquals(16f, Radius.xl.value, 0.001f)
        assertEquals(28f, Radius.sheet.value, 0.001f)
        assertEquals(100f, Radius.full.value, 0.001f)
        // 嵌套圆角公式：外层 12dp - 内边距 4dp = 内层 8dp
        assertEquals(Radius.sm, Radius.lg - Spacing.xs)
    }

    @Test
    fun v320SnackbarTokensMeetWcagAA() {
        for ((name, p) in listOf("light" to LightAppPalette, "dark" to DarkAppPalette)) {
            assertTrue("$name snackbar content", contrast(p.snackbarContent, p.snackbarContainer) >= 4.5)
            assertTrue("$name snackbar action", contrast(p.snackbarAction, p.snackbarContainer) >= 4.5)
            assertTrue("$name snackbar error", contrast(Color(0xFFFF7B72), p.snackbarContainer) >= 4.5)
        }
    }

    @Test
    fun legacyAliasesFollowPaletteChanges() {
        try {
            AppColors.applyPalette(LightAppPalette)
            assertEquals(LightAppPalette.background, AppBg)
            assertEquals(LightAppPalette.cardRead, CardBgRead)
            assertEquals(LightAppPalette.gray100, TextMain)
            assertEquals(LightAppPalette.primaryLight, AccentLight)
            assertEquals(LightAppPalette.hairline, Border)
            assertEquals(LightAppPalette.controlBorder, AppColors.ControlBorder)
        } finally {
            AppColors.applyPalette(DarkAppPalette)
        }
        assertEquals(DarkAppPalette.background, AppBg)
        assertEquals(DarkAppPalette.gray400, TextDim)
    }

    @Test
    fun themeAndTimelineModesParseStoredKeysAndDefaultSafely() {
        assertEquals(listOf("system", "light", "dark"), ThemeMode.entries.map { it.key })
        assertEquals(listOf("list", "album"), TimelineViewMode.entries.map { it.key })
        for (mode in ThemeMode.entries) assertEquals(mode, ThemeMode.fromKey(mode.key))
        for (mode in TimelineViewMode.entries) assertEquals(mode, TimelineViewMode.fromKey(mode.key))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromKey(" LIGHT "))
        assertEquals(TimelineViewMode.ALBUM, TimelineViewMode.fromKey(" Album "))
        for (badKey in listOf(null, "", "unknown")) {
            assertEquals(ThemeMode.SYSTEM, ThemeMode.fromKey(badKey))
            assertEquals(TimelineViewMode.LIST, TimelineViewMode.fromKey(badKey))
        }
    }

    @Test
    fun defaultDatesMatchShanghaiDayBoundary() {
        val beforeMidnight = java.time.Instant.parse("2026-12-19T15:59:59Z").toEpochMilli()
        val midnight = beforeMidnight + 1000L
        assertEquals("2026-12-19", DateFormats.formatDate(beforeMidnight))
        assertEquals("2026-12-20 00:00", DateFormats.formatDateTime(midnight))
        assertEquals("12-20 00:00", DateFormats.formatMonthDayTime(midnight))
        assertEquals("20261220-0000", DateFormats.formatBackupStamp(midnight))
    }

    @Test
    fun sharedFormattersRespectZoneAcrossMidnight() {
        val west = ZoneOffset.ofHours(-1)
        assertEquals("1969-12-31", DateFormats.formatDate(0L, west))
        assertEquals("1969-12-31 23:00", DateFormats.formatDateTime(0L, west))
        assertEquals("01-01 08:00", DateFormats.formatMonthDayTime(0L, ZoneOffset.ofHours(8)))
        assertEquals("19700101-0000", DateFormats.formatBackupStamp(0L, ZoneOffset.UTC))
    }

    private fun rgbaOf(css: String): FloatArray {
        val m = Regex("""rgba\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*([0-9.]+)\s*\)""").matchEntire(css.trim())
        assertTrue("invalid rgba: $css", m != null)
        val g = m!!.groupValues
        return floatArrayOf(
            g[1].toFloat() / 255f,
            g[2].toFloat() / 255f,
            g[3].toFloat() / 255f,
            g[4].toFloat(),
        )
    }

    private fun composite(base: Color, overlay: FloatArray): Color {
        val a = overlay[3]
        // 按复算表的 8-bit 通道截断口径合成后计算 WCAG 对比度（与规格表 #473816 等一致）
        fun q(v: Float): Float = ((v * 255f + 0.0001f).toInt().coerceIn(0, 255)) / 255f
        return Color(
            red = q(overlay[0] * a + base.red * (1f - a)),
            green = q(overlay[1] * a + base.green * (1f - a)),
            blue = q(overlay[2] * a + base.blue * (1f - a)),
            alpha = 1f,
        )
    }

    @Test
    fun v330HighlightFourColorsMeetWcagContrastAndAvoidPurple() {
        assertEquals(listOf("yellow", "green", "blue", "pink"), HighlightColor.entries.map { it.key })
        assertEquals(listOf("暖黄", "青绿", "天蓝", "柔粉"), HighlightColor.entries.map { it.label })
        assertEquals(HighlightColor.YELLOW, HighlightColor.fromKeyOrYellow("bad-value"))
        assertEquals(HighlightColor.PINK, HighlightColor.fromKey(" PINK "))
        val lightText = Color(0xFF10151C)
        val wechatText = Color(0xFF222222)
        val darkText = Color(0xFFE6E9EE)
        val white = Color(0xFFFFFFFF)
        val paper = Color(0xFFF5F6F8)
        val darkPaper = Color(0xFF0C0D10)
        val darkSurface = Color(0xFF16181D)
        for (color in HighlightColor.entries) {
            assertTrue(color.lightCss.startsWith("rgba("))
            assertTrue(color.darkCss.startsWith("rgba("))
            val lightOnWhite = composite(white, rgbaOf(color.lightCss))
            val lightOnPaper = composite(paper, rgbaOf(color.lightCss))
            val darkOnPaper = composite(darkPaper, rgbaOf(color.darkCss))
            assertTrue("$color light #10151C on white", contrast(lightText, lightOnWhite) >= 9.35)
            assertTrue("$color light #10151C on paper", contrast(lightText, lightOnPaper) >= 9.35)
            assertTrue("$color light #222 on white", contrast(wechatText, lightOnWhite) >= 9.35)
            assertTrue("$color dark text on paper", contrast(darkText, darkOnPaper) >= 9.35)
            val lightDot = Color(color.lightDotArgb)
            val darkDot = Color(color.darkDotArgb)
            assertTrue("$color light dot >= 6.1", contrast(lightDot, white) >= 6.1)
            assertTrue("$color dark dot >= 6.1", contrast(darkDot, darkSurface) >= 6.1)
        }
        // 明确不引入淡紫高亮（violet 仅限视频徽标/星图节点）
        assertFalse(HighlightColor.entries.any { it.key == "purple" || it.key == "violet" })
    }
}

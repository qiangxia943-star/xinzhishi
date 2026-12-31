package com.xinzhishi.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.xinzhishi.app.data.ThemeMode
import com.xinzhishi.app.data.ViewModeStore

/** 固定品牌色（仅保留兼容，v3.2.0 界面不再引用）。 */
@Deprecated("v3.2.0 已废弃，统一使用 AppColorPalette.accent")
object BrandColors {
    val Primary = Color(0xFF0B5F57)
    val PrimaryAlt = Color(0xFF084B44)
    val PrimaryDim = Color(0xFF0B5F57)
}

/**
 * v3.2.0 安静纸面 + 单一青绿强调色板。
 * 新字段：hairline / controlBorder / snackbarContent / snackbarAction / surfaceElevated。
 * 旧字段全部保留并指向新语义色，保证旧调用点平滑迁移。
 */
@Immutable
data class AppColorPalette(
    val background: Color,
    val surface1: Color,
    val surface2: Color,
    val surface3: Color,
    val cardRead: Color,
    val highlight: Color,
    val border: Color,
    val divider: Color,
    val hairline: Color,
    val controlBorder: Color,
    val scrim: Color,
    val snackbarContainer: Color,
    val snackbarContent: Color,
    val snackbarAction: Color,
    val surfaceElevated: Color,
    val primary: Color,
    val primaryAlt: Color,
    val primaryGlow: Color,
    val primaryDim: Color,
    val primaryLight: Color,
    val onPrimary: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val info: Color,
    val purple: Color,
    val articleBlue: Color,
    val gray950: Color,
    val gray900: Color,
    val gray800: Color,
    val gray700: Color,
    val gray600: Color,
    val gray500: Color,
    val gray400: Color,
    val gray300: Color,
    val gray200: Color,
    val gray100: Color,
    val gray50: Color,
    val glassOverlay: Color,
    val elevatedShadow: Color,
    val glassBorderTop: Color,
    val glassBorderMid: Color,
    val glassBorderEnd: Color,
    val starMapCanvasTop: Color,
    val starMapCanvasBottom: Color,
    val starMapOverlay: Color,
    val pdfCanvasBg: Color,
    val isDark: Boolean,
) {
    val surface: Color get() = surface1
    val surfaceVariant: Color get() = surface2
    val surfaceContainerHigh: Color get() = surface3
    val textPrimary: Color get() = gray100
    val textSecondary: Color get() = gray300
    val textMuted: Color get() = gray400
    val accent: Color get() = primary
    val accentPressed: Color get() = primaryAlt
    val onAccent: Color get() = onPrimary
    val violet: Color get() = purple
}

val DarkAppPalette = AppColorPalette(
    background = Color(0xFF0C0D10),
    surface1 = Color(0xFF16181D),
    surface2 = Color(0xFF1F2229),
    surface3 = Color(0xFF2A2E36),
    cardRead = Color(0xFF121419),
    highlight = Color(0xFF162B29),
    border = Color(0x14F2F4F7),
    divider = Color(0x14F2F4F7),
    hairline = Color(0x14F2F4F7),
    controlBorder = Color(0xFF687385),
    scrim = Color(0xFF000000),
    snackbarContainer = Color(0xFF232832),
    snackbarContent = Color(0xFFF2F4F7),
    snackbarAction = Color(0xFF3FD9C6),
    surfaceElevated = Color(0xFF1F2229),
    primary = Color(0xFF3FD9C6),
    primaryAlt = Color(0xFF2CC2B0),
    primaryGlow = Color(0xFF3FD9C6),
    primaryDim = Color(0xFF3FD9C6),
    primaryLight = Color(0xFF3FD9C6),
    onPrimary = Color(0xFF06231F),
    success = Color(0xFF4ADE9E),
    warning = Color(0xFFF0B429),
    error = Color(0xFFFF7B72),
    info = Color(0xFF7CC4FF),
    purple = Color(0xFFB7A6E8),
    articleBlue = Color(0xFF7CC4FF),
    gray950 = Color(0xFF16181D),
    gray900 = Color(0xFF1F2229),
    gray800 = Color(0xFF2A2E36),
    gray700 = Color(0xFF687385),
    gray600 = Color(0xFF687385),
    gray500 = Color(0xFF8D97A6),
    gray400 = Color(0xFF8D97A6),
    gray300 = Color(0xFFB9C2CE),
    gray200 = Color(0xFFB9C2CE),
    gray100 = Color(0xFFF2F4F7),
    gray50 = Color(0xFFF2F4F7),
    glassOverlay = Color(0x14F2F4F7),
    elevatedShadow = Color(0x00000000),
    glassBorderTop = Color(0x14F2F4F7),
    glassBorderMid = Color(0xFF3FD9C6),
    glassBorderEnd = Color(0x14F2F4F7),
    starMapCanvasTop = Color(0xFF131720),
    starMapCanvasBottom = Color(0xFF0C0D10),
    starMapOverlay = Color(0xFF16181D),
    pdfCanvasBg = Color(0xFF121419),
    isDark = true,
)

val LightAppPalette = AppColorPalette(
    background = Color(0xFFF5F6F8),
    surface1 = Color(0xFFFFFFFF),
    surface2 = Color(0xFFEDF0F4),
    surface3 = Color(0xFFE3E7ED),
    cardRead = Color(0xFFF2F4F7),
    highlight = Color(0xFFE2F1EE),
    border = Color(0x1410151C),
    divider = Color(0x1410151C),
    hairline = Color(0x1410151C),
    controlBorder = Color(0xFF7E8A99),
    scrim = Color(0xFF0F141A),
    snackbarContainer = Color(0xFF1B222C),
    snackbarContent = Color(0xFFF2F4F7),
    snackbarAction = Color(0xFF3FD9C6),
    surfaceElevated = Color(0xFFFFFFFF),
    primary = Color(0xFF0B5F57),
    primaryAlt = Color(0xFF084B44),
    primaryGlow = Color(0xFF0B5F57),
    primaryDim = Color(0xFF0B5F57),
    primaryLight = Color(0xFF0B5F57),
    onPrimary = Color(0xFFFFFFFF),
    success = Color(0xFF0C6B49),
    warning = Color(0xFF925200),
    error = Color(0xFFB3261E),
    info = Color(0xFF1F5FA8),
    purple = Color(0xFF5B4A8A),
    articleBlue = Color(0xFF1F5FA8),
    gray950 = Color(0xFFF5F6F8),
    gray900 = Color(0xFFEDF0F4),
    gray800 = Color(0xFFE3E7ED),
    gray700 = Color(0xFF7E8A99),
    gray600 = Color(0xFF7E8A99),
    gray500 = Color(0xFF576270),
    gray400 = Color(0xFF576270),
    gray300 = Color(0xFF3A434F),
    gray200 = Color(0xFF3A434F),
    gray100 = Color(0xFF10151C),
    gray50 = Color(0xFF10151C),
    glassOverlay = Color(0x1410151C),
    elevatedShadow = Color(0x14000000),
    glassBorderTop = Color(0x1410151C),
    glassBorderMid = Color(0xFF0B5F57),
    glassBorderEnd = Color(0x1410151C),
    starMapCanvasTop = Color(0xFFEDF2F7),
    starMapCanvasBottom = Color(0xFFF5F6F8),
    starMapOverlay = Color(0xFFFFFFFF),
    pdfCanvasBg = Color(0xFFE6E9EF),
    isDark = false,
)

val LocalAppColors = staticCompositionLocalOf { DarkAppPalette }
val LocalIsDarkTheme = staticCompositionLocalOf { true }

object AppTheme {
    val colors: AppColorPalette
        @Composable @ReadOnlyComposable get() = LocalAppColors.current
    val isDark: Boolean
        @Composable @ReadOnlyComposable get() = LocalIsDarkTheme.current
}

/** 兼容旧的绘制回调及普通函数，读取快照时也能订阅主题变更。 */
object AppColors {
    internal var currentPaletteState by mutableStateOf(DarkAppPalette)
        private set

    internal fun applyPalette(palette: AppColorPalette) {
        currentPaletteState = palette
    }

    val Background: Color get() = currentPaletteState.background
    val Surface: Color get() = currentPaletteState.surface1
    val SurfaceVariant: Color get() = currentPaletteState.surface2
    val Surface1: Color get() = currentPaletteState.surface1
    val Surface2: Color get() = currentPaletteState.surface2
    val Surface3: Color get() = currentPaletteState.surface3
    val SurfaceContainerHigh: Color get() = currentPaletteState.surface3
    val SurfaceElevated: Color get() = currentPaletteState.surfaceElevated
    val CardRead: Color get() = currentPaletteState.cardRead
    val Highlight: Color get() = currentPaletteState.highlight
    val Border: Color get() = currentPaletteState.border
    val Divider: Color get() = currentPaletteState.divider
    val Hairline: Color get() = currentPaletteState.hairline
    val ControlBorder: Color get() = currentPaletteState.controlBorder
    val Scrim: Color get() = currentPaletteState.scrim
    val SnackbarContainer: Color get() = currentPaletteState.snackbarContainer
    val SnackbarContent: Color get() = currentPaletteState.snackbarContent
    val SnackbarAction: Color get() = currentPaletteState.snackbarAction
    val Primary: Color get() = currentPaletteState.primary
    val PrimaryAlt: Color get() = currentPaletteState.primaryAlt
    val PrimaryDim: Color get() = currentPaletteState.primaryDim
    val PrimaryLight: Color get() = currentPaletteState.primaryLight
    val Accent: Color get() = currentPaletteState.primary
    val AccentPressed: Color get() = currentPaletteState.primaryAlt
    val OnAccent: Color get() = currentPaletteState.onPrimary
    val OnPrimary: Color get() = currentPaletteState.onPrimary
    val TextPrimary: Color get() = currentPaletteState.gray100
    val TextSecondary: Color get() = currentPaletteState.gray300
    val TextMuted: Color get() = currentPaletteState.gray400
    val Success: Color get() = currentPaletteState.success
    val Warning: Color get() = currentPaletteState.warning
    val Error: Color get() = currentPaletteState.error
    val Info: Color get() = currentPaletteState.info
    val Purple: Color get() = currentPaletteState.purple
    val Violet: Color get() = currentPaletteState.purple
    val ArticleBlue: Color get() = currentPaletteState.articleBlue
    val Gray950: Color get() = currentPaletteState.gray950
    val Gray900: Color get() = currentPaletteState.gray900
    val Gray800: Color get() = currentPaletteState.gray800
    val Gray700: Color get() = currentPaletteState.gray700
    val Gray600: Color get() = currentPaletteState.gray600
    val Gray500: Color get() = currentPaletteState.gray500
    val Gray400: Color get() = currentPaletteState.gray400
    val Gray300: Color get() = currentPaletteState.gray300
    val Gray200: Color get() = currentPaletteState.gray200
    val Gray100: Color get() = currentPaletteState.gray100
    val Gray50: Color get() = currentPaletteState.gray50
    val GlassOverlay: Color get() = currentPaletteState.glassOverlay
    val ElevatedShadow: Color get() = currentPaletteState.elevatedShadow
    val GlassBorderTop: Color get() = currentPaletteState.glassBorderTop
    val GlassBorderMid: Color get() = currentPaletteState.glassBorderMid
    val GlassBorderEnd: Color get() = currentPaletteState.glassBorderEnd
    val StarMapCanvasTop: Color get() = currentPaletteState.starMapCanvasTop
    val StarMapCanvasBottom: Color get() = currentPaletteState.starMapCanvasBottom
    val StarMapOverlay: Color get() = currentPaletteState.starMapOverlay
    val PdfCanvasBg: Color get() = currentPaletteState.pdfCanvasBg

    val Bg: Color get() = Background
    val Card: Color get() = Surface1
    val PrimaryPressed: Color get() = PrimaryAlt
    val Background_Light: Color get() = Background
    val Surface1_Light: Color get() = Surface1
    val Surface2_Light: Color get() = Surface2
    val Primary_Light: Color get() = Primary
    val Gray100_Light: Color get() = Gray100
}

val AppBg: Color get() = AppColors.Bg
val CardBg: Color get() = AppColors.Card
val CardBgRead: Color get() = AppColors.CardRead
val CardBgPressed: Color get() = AppColors.Highlight
val Highlight: Color get() = AppColors.Highlight
val Surface2: Color get() = AppColors.Surface2
val Border: Color get() = AppColors.Border
val Hairline: Color get() = AppColors.Hairline
val TextMain: Color get() = AppColors.Gray100
val TextSub: Color get() = AppColors.Gray300
val TextDim: Color get() = AppColors.Gray400
val Accent: Color get() = AppColors.Primary
val AccentPressed: Color get() = AppColors.PrimaryPressed
val AccentLight: Color get() = AppColors.PrimaryLight
val AccentDark: Color get() = AppColors.OnPrimary
val Success: Color get() = AppColors.Success
val Warning: Color get() = AppColors.Warning
val Danger: Color get() = AppColors.Error
val Gold: Color get() = AppColors.Warning

/** 间距：4dp 网格（xxs 仅控件内微调） */
object Spacing {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val lg2 = 20.dp
    val xl = 24.dp
    val xxl = 32.dp
}

/** 圆角系统（含嵌套圆角公式 inner = outer - padding） */
object Radius {
    val xs = 4.dp
    val sm = 8.dp
    val md = 10.dp
    val lg = 12.dp
    val xl = 16.dp
    val sheet = 28.dp
    val full = 100.dp

    // 语义别名
    val card = 12.dp
    val control = 10.dp
    val chip = 100.dp
    val dialog = 16.dp
    val cover = 10.dp
}

/** 控件尺寸与触控热区（所有可点击元素 >= 48dp） */
object Sizes {
    val minTouch = 48.dp
    val primaryButton = 48.dp
    val secondaryButton = 48.dp
    val searchBar = 44.dp
    val row = 48.dp
    val listRowHeight = 68.dp
    val topBar = 56.dp
    val readerTopBar = 52.dp
    val bottomNavHeight = 80.dp
    val iconVisual = 20.dp
    val iconVisualLarge = 24.dp
    val iconButton = 48.dp
    val bottomNavWidth = 380.dp
}

/** 动效时长（毫秒）与统一缓动曲线 */
object Motion {
    const val QUICK = 120
    const val FAST = 150
    const val EXIT = 180
    const val STANDARD = 250
    const val LARGE = 320
    const val PRESS = 120
    const val STAR = 180

    val Easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val EasingFast = Easing
    val EasingLinear = LinearEasing
}

/** 系统"移除动画"（Animator duration scale = 0）时降级为直接跳变。 */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        val scale = try {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        } catch (_: Exception) {
            1f
        }
        scale == 0f
    }
}

/** 5 级字阶（22/16/15/14/12/11sp），全站禁用 W800 与负 letterSpacing。 */
object AppText {
    val Title = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.W700, lineHeight = 28.sp, letterSpacing = 0.sp)
    val Section = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.W600, lineHeight = 22.sp, letterSpacing = 0.sp)
    val Body = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.W400, lineHeight = 20.sp, letterSpacing = 0.sp)
    val BodyStrong = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.W600, lineHeight = 20.sp, letterSpacing = 0.sp)
    val ReadingBody = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.W400, lineHeight = 24.sp, letterSpacing = 0.sp)
    val Meta = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.W400, lineHeight = 16.sp, letterSpacing = 0.sp)
    val MetaStrong = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.W500, lineHeight = 16.sp, letterSpacing = 0.sp)
    val MetaTabular = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.W400,
        lineHeight = 16.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = "tnum",
    )
    val Badge = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.W500, lineHeight = 14.sp, letterSpacing = 0.sp)
    val BadgeTabular = TextStyle(
        fontSize = 11.sp,
        fontWeight = FontWeight.W500,
        lineHeight = 14.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = "tnum",
    )

    @Deprecated("v3.2.0 别名，请改用 Title")
    val Heading1 = Title
    @Deprecated("v3.2.0 别名，请改用 Section")
    val Heading2 = Section
    @Deprecated("v3.2.0 别名，请改用 Section")
    val Heading3 = Section
    @Deprecated("v3.2.0 别名，请改用 Section")
    val Subtitle = Section
    @Deprecated("v3.2.0 别名，请改用 Section")
    val DialogTitle = Section
    @Deprecated("v3.2.0 别名，请改用 ReadingBody")
    val BodyLarge = ReadingBody
    @Deprecated("v3.2.0 别名，请改用 Body")
    val BodyMedium = Body
    @Deprecated("v3.2.0 别名，请改用 BodyStrong")
    val CardTitle = BodyStrong
    @Deprecated("v3.2.0 别名，请改用 Body")
    val CardSummary = Body
    @Deprecated("v3.2.0 别名，请改用 Meta")
    val LabelSmall = Meta
    @Deprecated("v3.2.0 别名，请改用 Meta")
    val ChipLabel = Meta
    @Deprecated("v3.2.0 别名，请改用 Meta")
    val SectionLabel = Meta
    @Deprecated("v3.2.0 别名，请改用 Badge")
    val Caption = Badge
    @Deprecated("v3.2.0 别名，请改用 Badge")
    val CardMeta = Badge
}

private fun blendTint(foreground: Color, background: Color, alpha: Float): Color {
    val inv = 1f - alpha
    return Color(
        red = foreground.red * alpha + background.red * inv,
        green = foreground.green * alpha + background.green * inv,
        blue = foreground.blue * alpha + background.blue * inv,
        alpha = 1f,
    )
}

private val DarkColors = with(DarkAppPalette) {
    darkColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        secondary = primary,
        onSecondary = onPrimary,
        secondaryContainer = blendTint(primary, surface1, 0.16f),
        onSecondaryContainer = primary,
        tertiary = primaryLight,
        background = background,
        onBackground = gray100,
        surface = surface1,
        onSurface = gray100,
        surfaceVariant = surface2,
        onSurfaceVariant = gray400,
        surfaceContainer = surface1,
        surfaceContainerLow = background,
        surfaceContainerHigh = surface2,
        outline = controlBorder,
        outlineVariant = hairline,
        inverseSurface = snackbarContainer,
        inverseOnSurface = snackbarContent,
        error = error,
        onError = onPrimary,
        scrim = scrim,
    )
}

private val LightColors = with(LightAppPalette) {
    lightColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        secondary = primary,
        onSecondary = onPrimary,
        secondaryContainer = blendTint(primary, surface1, 0.14f),
        onSecondaryContainer = primary,
        tertiary = primaryLight,
        background = background,
        onBackground = gray100,
        surface = surface1,
        onSurface = gray100,
        surfaceVariant = surface2,
        onSurfaceVariant = gray400,
        surfaceContainer = surface1,
        surfaceContainerLow = background,
        surfaceContainerHigh = surface2,
        outline = controlBorder,
        outlineVariant = hairline,
        inverseSurface = snackbarContainer,
        inverseOnSurface = snackbarContent,
        error = error,
        onError = Color.White,
        scrim = scrim,
    )
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(Radius.xs),
    small = RoundedCornerShape(Radius.sm),
    medium = RoundedCornerShape(Radius.lg),
    large = RoundedCornerShape(Radius.xl),
    extraLarge = RoundedCornerShape(Radius.sheet),
)

@Suppress("DEPRECATION")
private val AppTypography = Typography(
    headlineSmall = AppText.Section,
    titleLarge = AppText.Title,
    titleMedium = AppText.Section,
    bodyLarge = AppText.ReadingBody,
    bodyMedium = AppText.Body,
    bodySmall = AppText.Meta,
    labelLarge = AppText.BodyStrong,
    labelMedium = AppText.Meta,
    labelSmall = AppText.Badge,
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
@Suppress("DEPRECATION")
fun XinZhiShiTheme(themeMode: ThemeMode? = null, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val resolvedMode = themeMode ?: remember(context) { ViewModeStore.themeModeFlow(context) }.collectAsState().value
    val isDark = when (resolvedMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val palette = if (isDark) DarkAppPalette else LightAppPalette
    AppColors.applyPalette(palette)
    val view = LocalView.current
    val window = remember(context) { context.findActivity()?.window }
    SideEffect {
        if (window != null && !view.isInEditMode) {
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !isDark
                isAppearanceLightNavigationBars = !isDark
            }
            window.statusBarColor = palette.background.toArgb()
            window.navigationBarColor = palette.surface1.toArgb()
        }
    }
    CompositionLocalProvider(LocalAppColors provides palette, LocalIsDarkTheme provides isDark) {
        MaterialTheme(
            colorScheme = if (isDark) DarkColors else LightColors,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}

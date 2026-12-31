package com.xinzhishi.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Rect
import android.view.ViewTreeObserver
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.xinzhishi.app.data.MessageKind
import kotlinx.coroutines.delay

// ---------------------------------------------------------------------------
// v3.2.0 安静纸面：纯色背景 / 实色卡片 / 发丝线
// ---------------------------------------------------------------------------

/** 全屏背景：退化为纯色纸面（保留函数名防外部漏改）。 */
@Composable
fun AmbientBackground(modifier: Modifier = Modifier) {
    val palette = AppTheme.colors
    Box(modifier = modifier.fillMaxSize().background(palette.background))
}

/**
 * 实色表面 + 1dp 发丝线（0 阴影）。
 * 用于列表行、卡片、弹窗内信息块等所有内容容器。
 */
fun Modifier.cardSurface(
    shape: Shape = RoundedCornerShape(Radius.card),
    fill: Color = AppColors.Card,
    borderColor: Color = AppColors.Hairline,
    borderWidth: Dp = 1.dp,
): Modifier = this
    .clip(shape)
    .background(fill)
    .border(borderWidth, borderColor, shape)

/** 统一内容卡片：实色 surface1 + 1dp hairline + 12dp 圆角，0 阴影。 */
@Composable
fun SurfaceCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Radius.card),
    fill: Color = AppColors.Surface1,
    contentPadding: PaddingValues = PaddingValues(Spacing.lg),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .cardSurface(shape = shape, fill = fill, borderColor = AppColors.Hairline),
        content = {
            Column(Modifier.padding(contentPadding), content = content)
        },
    )
}

/** 发丝分割线 0.5dp。 */
@Composable
fun HairlineDivider(
    modifier: Modifier = Modifier,
    thickness: Dp = 0.5.dp,
    color: Color = AppColors.Hairline,
) {
    HorizontalDivider(modifier = modifier, thickness = thickness, color = color)
}

/** 按压缩放动效（仅按钮/图标按钮：0.98） */
@Composable
fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.98f,
    enabled: Boolean = true,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = tween(Motion.PRESS, easing = Motion.Easing),
        label = "pressScale",
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** 统一按钮：48dp；实色 accent / surface2+controlBorder / error 12% 底。 */
@Composable
fun AppButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    danger: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    loading: Boolean = false,
    tint: Color? = null,
    height: Dp = Sizes.primaryButton,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(Radius.control)
    val disabled = !enabled || loading
    val fg = when {
        !enabled -> AppColors.TextMuted
        danger -> AppColors.Error
        primary -> AppColors.OnAccent
        tint != null -> tint
        else -> AppColors.TextPrimary
    }
    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> AppColors.Surface2
            danger -> AppColors.Error.copy(alpha = if (pressed) 0.20f else 0.12f)
            primary -> if (pressed) AppColors.AccentPressed else AppColors.Accent
            else -> if (pressed) AppColors.Highlight else AppColors.Surface2
        },
        animationSpec = tween(Motion.FAST, easing = Motion.Easing),
        label = "buttonBg",
    )
    val borderModifier = when {
        focused -> Modifier.border(2.dp, AppColors.Primary, shape)
        danger -> Modifier.border(1.dp, AppColors.Error.copy(alpha = 0.35f), shape)
        primary -> Modifier
        else -> Modifier.border(1.dp, AppColors.ControlBorder, shape)
    }
    Box(
        modifier = modifier
            .height(height)
            .pressScale(interaction, 0.98f, !disabled)
            .clip(shape)
            .background(bg)
            .then(borderModifier)
            .onFocusChanged { focused = it.isFocused }
            .focusable(enabled = enabled, interactionSource = interaction)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = fg),
                enabled = !disabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = Spacing.lg),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = fg,
                )
                Spacer(Modifier.width(Spacing.sm))
            } else if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(Spacing.sm))
            }
            Text(
                text = label,
                color = fg,
                style = AppText.BodyStrong,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 圆形图标按钮：外层 48dp 热区 + 内部视觉圆，0 渐变 0 彩影。 */
@Composable
fun RoundIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    containerColor: Color = AppColors.Surface2,
    tint: Color = AppColors.Gray300,
    borderColor: Color = AppColors.Hairline,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(Sizes.minTouch)
            .pressScale(interaction, 0.98f)
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = tint),
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(containerColor)
                .border(1.dp, borderColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(size * 0.56f),
            )
        }
    }
}

/** 二级页统一顶栏：56dp + 48dp 返回热区 + 标题（Title）。 */
@Composable
fun SecondaryTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(Sizes.topBar)
            .padding(start = 4.dp, end = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(Sizes.minTouch)
                .clip(CircleShape)
                .clickable(
                    interactionSource = interaction,
                    indication = ripple(color = AppColors.Gray100),
                    role = Role.Button,
                    onClick = onBack,
                )
                .semantics { contentDescription = "返回" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.ArrowBack,
                contentDescription = null,
                tint = AppColors.Gray100,
                modifier = Modifier.size(Sizes.iconVisualLarge),
            )
        }
        Spacer(Modifier.width(Spacing.xs))
        Text(
            text = title,
            style = AppText.Title,
            color = AppColors.Gray50,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        actions()
    }
}

// ---------------------------------------------------------------------------
// Snackbar
// ---------------------------------------------------------------------------

data class AppSnackbarVisuals(
    override val message: String,
    val kind: MessageKind = MessageKind.INFO,
    override val actionLabel: String? = null,
    override val withDismissAction: Boolean = false,
    override val duration: SnackbarDuration = SnackbarDuration.Indefinite,
) : SnackbarVisuals

/** 统一 Snackbar：实色 snackbarContainer + 中性阴影（深色 0 阴影）+ 双编码语义图标。 */
@Composable
fun AppSnackbarHost(hostState: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(hostState = hostState, modifier = modifier) { data ->
        val visuals = data.visuals as? AppSnackbarVisuals
        val kind = visuals?.kind ?: MessageKind.INFO
        val hasAction = visuals?.actionLabel != null
        LaunchedEffect(data) {
            delay(if (hasAction) 4000L else 2500L)
            data.dismiss()
        }
        val iconColor = when (kind) {
            MessageKind.SUCCESS -> AppColors.Success
            MessageKind.WARNING -> AppColors.Warning
            MessageKind.ERROR -> Color(0xFFFF7B72)
            MessageKind.INFO -> AppColors.SnackbarAction
        }
        val icon = when (kind) {
            MessageKind.SUCCESS -> Icons.Filled.CheckCircle
            MessageKind.WARNING -> Icons.Filled.Warning
            MessageKind.ERROR -> Icons.Filled.Warning
            MessageKind.INFO -> Icons.Filled.Info
        }
        val shape = RoundedCornerShape(Radius.md)
        val dark = AppTheme.isDark
        Row(
            modifier = Modifier
                .padding(horizontal = Spacing.lg, vertical = Spacing.sm)
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .then(
                    if (dark) Modifier
                    else Modifier.shadow(
                        elevation = 6.dp,
                        shape = shape,
                        clip = false,
                        ambientColor = Color(0x14000000),
                        spotColor = Color(0x14000000),
                    ),
                )
                .clip(shape)
                .background(AppColors.SnackbarContainer)
                .then(if (dark) Modifier.border(1.dp, Color(0x1AF2F4F7), shape) else Modifier)
                .padding(start = Spacing.md, end = if (hasAction) Spacing.xs else Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(Spacing.sm))
            Text(
                text = data.visuals.message,
                color = AppColors.SnackbarContent,
                style = AppText.Body,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(vertical = Spacing.sm),
            )
            if (hasAction) {
                Spacer(Modifier.width(Spacing.xs))
                val actionInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .heightIn(min = Sizes.minTouch)
                        .clip(RoundedCornerShape(Radius.sm))
                        .clickable(
                            interactionSource = actionInteraction,
                            indication = ripple(color = AppColors.SnackbarAction),
                            role = Role.Button,
                            onClick = { data.performAction() },
                        )
                        .padding(horizontal = Spacing.md),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = visuals?.actionLabel ?: "撤销",
                        color = AppColors.SnackbarAction,
                        style = AppText.BodyStrong,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun Context.findHostActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

/**
 * Dialog 窗口默认不会随宿主 Activity 的 adjustResize 缩放；显式读取宿主窗口的 IME 高度，
 * 用于把底部面板/弹窗整体让到软键盘上方（编辑器按钮始终可达）。
 */
@Composable
private fun rememberHostImeBottomDp(): Dp {
    val hostContext = LocalContext.current
    val hostActivity = remember(hostContext) { hostContext.findHostActivity() }
    var imeBottomPx by remember { mutableStateOf(0) }
    DisposableEffect(hostActivity) {
        val decor = hostActivity?.window?.decorView
        if (decor == null) {
            onDispose { }
        } else {
            val update = {
                try {
                    val insets = ViewCompat.getRootWindowInsets(decor)
                    val imeInset = insets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
                    val navInset = insets?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
                    val visible = Rect()
                    decor.getWindowVisibleDisplayFrame(visible)
                    val visibleDiff = (decor.rootView.height - visible.bottom).coerceAtLeast(0)
                    val next = (maxOf(imeInset, visibleDiff) - navInset).coerceAtLeast(0)
                    imeBottomPx = next
                } catch (_: Exception) {
                }
            }
            update()
            val listener = ViewTreeObserver.OnGlobalLayoutListener { update() }
            decor.viewTreeObserver.addOnGlobalLayoutListener(listener)
            onDispose { decor.viewTreeObserver.removeOnGlobalLayoutListener(listener) }
        }
    }
    return with(LocalDensity.current) { imeBottomPx.toDp() }
}

// ---------------------------------------------------------------------------
// Dialog
// ---------------------------------------------------------------------------

/** 统一弹窗：实色 surface1 + 16dp 圆角 + 中性阴影（深色 0 阴影 + hairline）；alpha + scale 0.96→1。 */
@Composable
fun AppDialog(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
    footer: @Composable RowScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val imeBottom = rememberHostImeBottomDp()
        val reduced = rememberReducedMotion()
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }
        val progress by animateFloatAsState(
            targetValue = if (shown) 1f else 0f,
            animationSpec = tween(if (reduced) 0 else Motion.STANDARD, easing = Motion.Easing),
            label = "dialogProgress",
        )
        val alpha = if (reduced) 1f else progress
        val scale = if (reduced) 1f else 0.96f + 0.04f * progress
        val dark = AppTheme.isDark
        val scrimInteraction = remember { MutableInteractionSource() }
        val surfaceInteraction = remember { MutableInteractionSource() }
        val shape = RoundedCornerShape(Radius.xl)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = imeBottom)
                .background(AppColors.Scrim.copy(alpha = (if (dark) 0.56f else 0.45f) * alpha))
                .clickable(
                    interactionSource = scrimInteraction,
                    indication = null,
                    onClick = onDismissRequest,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.lg2)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        this.alpha = alpha
                    }
                    .then(
                        if (dark) Modifier
                        else Modifier.shadow(
                            elevation = 8.dp,
                            shape = shape,
                            clip = false,
                            ambientColor = Color(0x14000000),
                            spotColor = Color(0x14000000),
                        ),
                    )
                    .clip(shape)
                    .background(AppColors.Surface1)
                    .border(1.dp, AppColors.Hairline, shape)
                    .clickable(
                        interactionSource = surfaceInteraction,
                        indication = null,
                        onClick = {},
                    ),
            ) {
                Text(
                    text = title,
                    style = AppText.Section,
                    color = AppColors.Gray50,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = Spacing.lg2, end = Spacing.lg2, top = Spacing.lg2, bottom = Spacing.md),
                )
                HairlineDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.lg2, vertical = Spacing.lg),
                    content = content,
                )
                HairlineDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                    content = footer,
                )
            }
        }
    }
}

/** 弹窗主按钮（48dp） */
@Composable
fun DialogPrimaryButton(
    label: String,
    onClick: () -> Unit,
    danger: Boolean = false,
    enabled: Boolean = true,
) {
    AppButton(
        label = label,
        onClick = onClick,
        primary = true,
        danger = danger,
        enabled = enabled,
        height = Sizes.primaryButton,
        modifier = Modifier.widthIn(min = 88.dp),
    )
}

/** 弹窗次按钮（文本按钮，48dp 高） */
@Composable
fun DialogTextButton(
    label: String,
    onClick: () -> Unit,
    color: Color = AppColors.Gray300,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .heightIn(min = Sizes.minTouch)
            .clip(RoundedCornerShape(Radius.control))
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = color),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = Spacing.lg),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (enabled) color else AppColors.TextMuted,
            style = AppText.BodyStrong,
        )
    }
}

// ---------------------------------------------------------------------------
// BottomSheet
// ---------------------------------------------------------------------------

/** 底部菜单/面板：实色 surface1 + 28dp 顶部圆角 + translationY 16dp→0。 */
@Composable
fun AppBottomSheet(
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val imeBottom = rememberHostImeBottomDp()
        val reduced = rememberReducedMotion()
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }
        val progress by animateFloatAsState(
            targetValue = if (shown) 1f else 0f,
            animationSpec = tween(if (reduced) 0 else Motion.STANDARD, easing = Motion.Easing),
            label = "sheet",
        )
        val shape = RoundedCornerShape(topStart = Radius.sheet, topEnd = Radius.sheet)
        val dark = AppTheme.isDark
        val scrimInteraction = remember { MutableInteractionSource() }
        val surfaceInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = imeBottom)
                .background(AppColors.Scrim.copy(alpha = (if (dark) 0.56f else 0.45f) * progress))
                .clickable(
                    interactionSource = scrimInteraction,
                    indication = null,
                    onClick = onDismissRequest,
                ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        translationY = (if (reduced) 0f else (1f - progress) * 16.dp.toPx())
                        alpha = if (reduced) 1f else progress
                    }
                    .then(
                        if (dark) Modifier
                        else Modifier.shadow(
                            elevation = 8.dp,
                            shape = shape,
                            clip = false,
                            ambientColor = Color(0x14000000),
                            spotColor = Color(0x14000000),
                        ),
                    )
                    .clip(shape)
                    .background(AppColors.Surface1)
                    .border(1.dp, AppColors.Hairline, shape)
                    .clickable(
                        interactionSource = surfaceInteraction,
                        indication = null,
                        onClick = {},
                    )
                    .navigationBarsPadding(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = Spacing.md, bottom = Spacing.xs),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(AppColors.TextMuted.copy(alpha = 0.35f)),
                    )
                }
                content()
            }
        }
    }
}

/** 统一输入框配色 */
@Composable
fun appTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = AppColors.Gray100,
    unfocusedTextColor = AppColors.Gray100,
    focusedContainerColor = AppColors.Surface1,
    unfocusedContainerColor = AppColors.Surface2,
    cursorColor = AppColors.Primary,
    focusedBorderColor = AppColors.Primary,
    unfocusedBorderColor = AppColors.ControlBorder,
    focusedLabelColor = AppColors.Primary,
    unfocusedLabelColor = AppColors.Gray300,
    focusedPlaceholderColor = AppColors.Gray400,
    unfocusedPlaceholderColor = AppColors.Gray400,
    errorBorderColor = AppColors.Error,
    errorLabelColor = AppColors.Error,
    errorCursorColor = AppColors.Error,
)

// ---------------------------------------------------------------------------
// 空态 / 加载态
// ---------------------------------------------------------------------------

/** 全站唯一空态：48dp 线性图标 + Section 标题 + Meta 说明 + 48dp 主 CTA。 */
@Composable
fun AppEmptyState(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    descriptionMaxLines: Int = 2,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = Spacing.xxl, vertical = Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = AppColors.TextMuted,
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.height(Spacing.lg))
        Text(
            text = title,
            style = AppText.Section,
            color = AppColors.TextPrimary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(Spacing.sm))
        Text(
            text = description,
            style = AppText.Meta,
            color = AppColors.TextMuted,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            maxLines = descriptionMaxLines,
            overflow = TextOverflow.Ellipsis,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(Spacing.lg2))
            AppButton(
                label = actionLabel,
                onClick = onAction,
                primary = true,
                modifier = Modifier.widthIn(min = 160.dp),
            )
        }
    }
}

/** 统一加载态：24dp accent 进度圈 + 12sp 文案。 */
@Composable
fun AppLoadingState(text: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = Spacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(24.dp),
            strokeWidth = 2.dp,
            color = AppColors.Accent,
        )
        Spacer(Modifier.height(Spacing.md))
        Text(text = text, style = AppText.Meta, color = AppColors.TextMuted)
    }
}

/** 星标图标：切换时旋转 180° + 填充色过渡（~180ms） */
@Composable
fun AnimatedStarIcon(
    starred: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
    offTint: Color = AppColors.Gray400,
    contentDescription: String? = if (starred) "已加星标" else null,
) {
    val rotation by animateFloatAsState(
        targetValue = if (starred) 180f else 0f,
        animationSpec = tween(Motion.STAR, easing = Motion.Easing),
        label = "starRotation",
    )
    val tint by animateColorAsState(
        targetValue = if (starred) AppColors.Primary else offTint,
        animationSpec = tween(Motion.STAR),
        label = "starTint",
    )
    Icon(
        imageVector = if (starred) Icons.Filled.Star else AppIcons.StarOutline,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier
            .size(size)
            .graphicsLayer { rotationZ = rotation },
    )
}

data class ReaderMenuItem(
    val label: String,
    val onClick: () -> Unit,
)

/**
 * 阅读页唯一共享顶栏（52dp + statusBarsPadding）：
 * - 左：48dp 返回热区（24dp 线性图标，无圆形描边胶囊）；
 * - 中：标题（仅兜底/本地文档）或 2-3dp 细进度条 + 等宽进度文字；
 * - 右：可选 48dp 导出分享、48dp 高亮+数量徽标、48dp「AI 帮读」、48dp 更多菜单。
 */
@Composable
fun SharedReaderTopBar(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    progressPercent: Int? = null,
    progressText: String? = null,
    onShare: (() -> Unit)? = null,
    onHighlight: (() -> Unit)? = null,
    highlightCount: Int = 0,
    highlightDescription: String? = null,
    onAi: (() -> Unit)? = null,
    menuItems: List<ReaderMenuItem> = emptyList(),
    showDivider: Boolean = false,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .background(AppColors.Background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = Sizes.readerTopBar)
                .padding(horizontal = Spacing.xs, vertical = Spacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val backInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .size(Sizes.minTouch)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = backInteraction,
                        indication = ripple(color = AppColors.Gray100),
                        role = Role.Button,
                        onClick = onBack,
                    )
                    .semantics { contentDescription = "返回" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.ArrowBack,
                    contentDescription = null,
                    tint = AppColors.TextPrimary,
                    modifier = Modifier.size(Sizes.iconVisualLarge),
                )
            }
            if (title != null) {
                Column(Modifier.weight(1f).padding(horizontal = Spacing.sm)) {
                    Text(
                        text = title,
                        style = AppText.BodyStrong,
                        color = AppColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = AppText.Badge,
                            color = AppColors.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier.weight(1f).padding(horizontal = Spacing.sm),
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (progressText != null) {
                        Text(
                            text = progressText,
                            style = AppText.MetaTabular,
                            color = AppColors.TextSecondary,
                            maxLines = 1,
                        )
                    }
                    if (progressPercent != null) {
                        if (progressText != null) Spacer(Modifier.height(Spacing.xs))
                        ReadingProgressBar(
                            percent = progressPercent,
                            modifier = Modifier.fillMaxWidth(),
                            height = 3.dp,
                            tint = AppColors.Accent,
                        )
                    }
                }
            }
            if (onShare != null) {
                val shareInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(Sizes.minTouch)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = shareInteraction,
                            indication = ripple(color = AppColors.TextSecondary),
                            role = Role.Button,
                            onClick = onShare,
                        )
                        .semantics { contentDescription = "导出分享" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = AppIcons.Share,
                        contentDescription = null,
                        tint = AppColors.TextSecondary,
                        modifier = Modifier.size(Sizes.iconVisual),
                    )
                }
            }
            if (onHighlight != null) {
                val highlightInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(Sizes.minTouch)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = highlightInteraction,
                            indication = ripple(color = AppColors.TextSecondary),
                            role = Role.Button,
                            onClick = onHighlight,
                        )
                        .semantics {
                            contentDescription = highlightDescription
                                ?: "高亮与批注，共 $highlightCount 条"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = AppIcons.Highlight,
                        contentDescription = null,
                        tint = AppColors.TextSecondary,
                        modifier = Modifier.size(Sizes.iconVisual),
                    )
                    if (highlightCount >= 1) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 4.dp, end = 2.dp)
                                .heightIn(min = 16.dp)
                                .widthIn(min = 16.dp)
                                .clip(RoundedCornerShape(Radius.full))
                                .background(AppColors.Accent)
                                .padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (highlightCount > 99) "99+" else highlightCount.toString(),
                                style = AppText.BadgeTabular,
                                color = AppColors.OnAccent,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
            if (onAi != null) {
                val aiInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .height(Sizes.minTouch)
                        .widthIn(min = Sizes.minTouch)
                        .padding(horizontal = Spacing.xs)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = aiInteraction,
                            indication = ripple(color = AppColors.Accent),
                            role = Role.Button,
                            onClick = onAi,
                        )
                        .semantics { contentDescription = "AI 帮读" },
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(Radius.md))
                            .background(AppColors.Accent.copy(alpha = 0.12f))
                            .padding(horizontal = Spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = AppIcons.Article,
                            contentDescription = null,
                            tint = AppColors.Accent,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(Spacing.xs))
                        Text(
                            text = "AI 帮读",
                            color = AppColors.Accent,
                            style = AppText.Meta,
                            fontWeight = FontWeight.W600,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
            if (menuItems.isNotEmpty()) {
                var menuExpanded by remember { mutableStateOf(false) }
                Box {
                    val moreInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(Sizes.minTouch)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = moreInteraction,
                                indication = ripple(color = AppColors.TextSecondary),
                                role = Role.Button,
                                onClick = { menuExpanded = true },
                            )
                            .semantics { contentDescription = "更多" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = AppIcons.MoreHoriz,
                            contentDescription = null,
                            tint = AppColors.TextSecondary,
                            modifier = Modifier.size(Sizes.iconVisualLarge),
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = AppColors.Surface1,
                        shape = RoundedCornerShape(Radius.lg),
                        shadowElevation = 8.dp,
                    ) {
                        menuItems.forEach { item ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = item.label,
                                        style = AppText.Body,
                                        color = AppColors.TextPrimary,
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    item.onClick()
                                },
                                modifier = Modifier.heightIn(min = Sizes.row),
                                contentPadding = PaddingValues(horizontal = Spacing.lg),
                            )
                        }
                    }
                }
            }
        }
        if (showDivider) HairlineDivider()
    }
}

package com.xinzhishi.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xinzhishi.app.data.MainTab

private fun tabFilledIcon(tab: MainTab): ImageVector = when (tab) {
    MainTab.LIBRARY -> AppIcons.Bookmark
    MainTab.TIMELINE -> AppIcons.Timeline
    MainTab.RECOMMEND -> AppIcons.Compass
    MainTab.STARMAP -> AppIcons.GraphNodes
    MainTab.PROFILE -> AppIcons.Settings
}

private fun tabOutlinedIcon(tab: MainTab): ImageVector = when (tab) {
    MainTab.LIBRARY -> AppIcons.BookmarkOutline
    MainTab.TIMELINE -> AppIcons.TimelineOutline
    MainTab.RECOMMEND -> AppIcons.CompassOutline
    MainTab.STARMAP -> AppIcons.GraphNodesOutline
    MainTab.PROFILE -> AppIcons.SettingsOutline
}

private val FOUR_TAB_ORDER = listOf(MainTab.LIBRARY, MainTab.TIMELINE, MainTab.STARMAP, MainTab.PROFILE)
private val FIVE_TAB_ORDER = listOf(MainTab.LIBRARY, MainTab.TIMELINE, MainTab.RECOMMEND, MainTab.STARMAP, MainTab.PROFILE)

/**
 * v3.2.0 底部导航：Material 3 贴底 NavigationBar。
 * - 80dp 高度 + navigationBarsPadding，全宽贴底，无悬浮/无留缝/0 阴影/0 渐变；
 * - 纯色 surface1 + 顶部 0.5dp hairline；
 * - 64x32 指示胶囊 secondaryContainer（浅 14% / 深 16% accent 合成）；
 * - 选中实心图标 / 未选描边图标，无缩放动画；固定文案 收藏/时间/(推荐)/星图/设置，11sp 单行。
 */
@Composable
fun AppBottomNavBar(
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    showRecommendations: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val tabs = if (showRecommendations) FIVE_TAB_ORDER else FOUR_TAB_ORDER
    val barColor = AppTheme.colors.surface1
    val colors = NavigationBarItemDefaults.colors(
        selectedIconColor = AppColors.Accent,
        selectedTextColor = AppColors.Accent,
        indicatorColor = androidx.compose.material3.MaterialTheme.colorScheme.secondaryContainer,
        unselectedIconColor = AppColors.TextMuted,
        unselectedTextColor = AppColors.TextMuted,
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .backgroundSurface(barColor)
            .navigationBarsPadding(),
    ) {
        HairlineDivider()
        NavigationBar(
            modifier = Modifier.fillMaxWidth().height(Sizes.bottomNavHeight),
            containerColor = barColor,
            contentColor = AppColors.TextMuted,
            tonalElevation = 0.dp,
            windowInsets = WindowInsets(0, 0, 0, 0),
        ) {
            tabs.forEach { tab ->
                val active = tab == selected
                val label = tab.label
                NavigationBarItem(
                    selected = active,
                    onClick = { if (!active) onSelect(tab) },
                    modifier = Modifier.semantics {
                        contentDescription = label
                        this.selected = active
                        role = Role.Tab
                    },
                    icon = {
                        Icon(
                            imageVector = if (active) tabFilledIcon(tab) else tabOutlinedIcon(tab),
                            contentDescription = null,
                            modifier = Modifier.height(Sizes.iconVisualLarge),
                        )
                    },
                    label = {
                        Text(
                            text = label,
                            style = AppText.Badge,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip,
                        )
                    },
                    alwaysShowLabel = true,
                    colors = colors,
                )
            }
        }
    }
}

private fun Modifier.backgroundSurface(color: Color): Modifier = this.background(color)

/** 兼容旧调用点的转发别名（v3.2.0 起内部为实色 M3 贴底导航，不再有玻璃/悬浮）。 */
@Composable
@Suppress("DEPRECATION")
fun LiquidGlassNavBar(
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    showRecommendations: Boolean = true,
    modifier: Modifier = Modifier,
) {
    AppBottomNavBar(
        selected = selected,
        onSelect = onSelect,
        showRecommendations = showRecommendations,
        modifier = modifier,
    )
}

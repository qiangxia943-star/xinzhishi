package com.xinzhishi.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.xinzhishi.app.data.Article
import com.xinzhishi.app.data.ItemProgressPolicy
import com.xinzhishi.app.data.ItemType
import com.xinzhishi.app.data.TimelineBuilder
import com.xinzhishi.app.data.TimelineDisplayPolicy
import com.xinzhishi.app.data.TimelineRange
import com.xinzhishi.app.data.TimelineRow
import com.xinzhishi.app.data.TimelineViewMode
import com.xinzhishi.app.data.ViewModeStore
import com.xinzhishi.app.data.YearGroup
import kotlinx.coroutines.launch
import java.io.File

private data class MonthIndexEntry(
    val key: String,
    val year: Int,
    val month: Int,
    val itemIndex: Int,
    val count: Int,
)

private fun importTimestamp(article: Article): Long =
    if (article.createdAt > 0L) article.createdAt else article.publishTime ?: 0L

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TimelineTab(
    allArticles: List<Article>,
    onOpenArticle: (Article) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var selectedRangeName by rememberSaveable { mutableStateOf(TimelineRange.ALL.name) }
    val selectedRange = TimelineRange.entries.firstOrNull { it.name == selectedRangeName } ?: TimelineRange.ALL
    val viewModeStore = remember(context) { ViewModeStore(context) }
    val viewMode by viewModeStore.timelineViewMode.collectAsState()

    // 「今日 / 本周 / 本月」依赖当前时间：随数据变更与回到前台（ON_RESUME）刷新，跨午夜后筛选保持准确
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(allArticles) { now = System.currentTimeMillis() }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) now = System.currentTimeMillis()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val years: List<YearGroup> = remember(allArticles, selectedRangeName, now) {
        TimelineBuilder.groupByRange(allArticles, selectedRange, now)
    }
    // 合并重复的「年份头」：仅保留月份吸顶头（含年份），层级降为「月 → 日 → 条目」三级
    val rows: List<TimelineRow> = remember(years, viewMode) {
        TimelineBuilder.buildRows(years, viewMode).filterNot { it is TimelineRow.YearHeader }
    }
    val monthIndex = remember(rows) {
        val out = ArrayList<MonthIndexEntry>()
        rows.forEachIndexed { idx, row ->
            if (row is TimelineRow.MonthHeader) {
                out.add(MonthIndexEntry("${row.year}-${row.month}", row.year, row.month, idx, row.count))
            }
        }
        out
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val totalShown = remember(years) { TimelineDisplayPolicy.totalCount(years) }
    var monthMenuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(selectedRangeName) {
        listState.scrollToItem(0)
    }
    LaunchedEffect(viewMode) {
        listState.scrollToItem(0)
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 顶部标题 + 计数 + 月份索引入口 + 列表/相册切换
        Column(Modifier.fillMaxWidth().statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Sizes.topBar)
                    .padding(start = Spacing.lg, end = Spacing.lg),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "时间",
                        style = AppText.Title,
                        color = AppColors.TextPrimary,
                    )
                    Spacer(Modifier.width(Spacing.sm))
                    Text(
                        text = "${totalShown} 篇",
                        style = AppText.MetaTabular,
                        color = AppColors.TextMuted,
                        modifier = Modifier.padding(bottom = Spacing.xs),
                    )
                }
                if (monthIndex.size > 1) {
                    Box {
                        RoundIconButton(
                            icon = AppIcons.Timeline,
                            contentDescription = "月份索引",
                            onClick = { monthMenuExpanded = true },
                            size = 32.dp,
                            containerColor = AppColors.Surface2,
                            tint = AppColors.TextSecondary,
                            borderColor = AppColors.Hairline,
                        )
                        DropdownMenu(
                            expanded = monthMenuExpanded,
                            onDismissRequest = { monthMenuExpanded = false },
                            containerColor = AppColors.Surface1,
                            shape = RoundedCornerShape(Radius.lg),
                            shadowElevation = 8.dp,
                        ) {
                            monthIndex.forEach { entry ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = TimelineDisplayPolicy.monthIndexLabel(entry.year, entry.month, entry.count),
                                            color = AppColors.TextPrimary,
                                            style = AppText.Body,
                                        )
                                    },
                                    onClick = {
                                        monthMenuExpanded = false
                                        scope.launch { listState.animateScrollToItem(entry.itemIndex) }
                                    },
                                    modifier = Modifier
                                        .heightIn(min = Sizes.row)
                                        .semantics { contentDescription = "跳转到 ${entry.year}年${entry.month}月" },
                                    contentPadding = PaddingValues(horizontal = Spacing.lg),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(Spacing.xs))
                } else {
                    Spacer(Modifier.width(Spacing.xs))
                }
                TimelineViewModeSwitch(
                    mode = viewMode,
                    onModeChange = { next -> if (next != viewMode) viewModeStore.saveTimelineViewMode(next) },
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Sizes.minTouch)
                    .padding(horizontal = Spacing.lg)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TimelineRange.entries.forEach { range ->
                    val active = range == selectedRange
                    val interaction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .heightIn(min = Sizes.minTouch)
                            .clip(RoundedCornerShape(Radius.full))
                            .clickable(
                                interactionSource = interaction,
                                indication = ripple(color = if (active) AppColors.OnAccent else AppColors.TextSecondary),
                                role = Role.Button,
                                onClick = { selectedRangeName = range.name },
                            )
                            .semantics {
                                contentDescription = "时间线筛选 ${range.label}"
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .height(32.dp)
                                .clip(RoundedCornerShape(Radius.full))
                                .background(if (active) AppColors.Accent else AppColors.Surface1)
                                .then(
                                    if (active) Modifier
                                    else Modifier.border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.full)),
                                )
                                .padding(horizontal = Spacing.md),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = range.label,
                                color = if (active) AppColors.OnAccent else AppColors.TextSecondary,
                                style = AppText.Meta,
                                fontWeight = if (active) FontWeight.W600 else FontWeight.W500,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        if (rows.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                AppEmptyState(
                    icon = if (selectedRange == TimelineRange.ALL) AppIcons.Timeline else Icons.Filled.Search,
                    title = if (allArticles.isEmpty()) "还没有收藏" else "这个时间范围还没有文章",
                    description = if (allArticles.isEmpty()) {
                        "收藏文章后，时间线会按导入日期自动整理成列表与相册"
                    } else {
                        "切换到「全部」查看所有收藏"
                    },
                    actionLabel = if (allArticles.isNotEmpty() && selectedRange != TimelineRange.ALL) "查看全部" else null,
                    onAction = if (allArticles.isNotEmpty() && selectedRange != TimelineRange.ALL) {
                        { selectedRangeName = TimelineRange.ALL.name }
                    } else {
                        null
                    },
                )
            }
        } else {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = Spacing.xs, bottom = Spacing.xl),
                ) {
                    rows.forEachIndexed { index, row ->
                        when (row) {
                            is TimelineRow.YearHeader -> Unit
                            is TimelineRow.MonthHeader -> stickyHeader(key = "sticky-m-${row.year}-${row.month}") {
                                MonthStickyHeader(row.year, row.month, row.count)
                            }
                            is TimelineRow.DayHeader -> item(
                                key = "d-${row.year}-${row.month}-${row.day}-$index",
                                contentType = "day",
                            ) {
                                DayHeaderRow(row.month, row.day, row.weekday, row.count)
                            }
                            is TimelineRow.ArticleRow -> item(
                                key = "a-${row.article.id}",
                                contentType = "article",
                            ) {
                                TimelineArticleCard(
                                    article = row.article,
                                    onClick = { onOpenArticle(row.article) },
                                )
                            }
                            is TimelineRow.AlbumRow -> item(
                                key = "alb-${row.dayKey}-${row.rowIndex}",
                                contentType = "album",
                            ) {
                                AlbumRowView(
                                    row = row,
                                    context = context,
                                    onOpenArticle = onOpenArticle,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineViewModeSwitch(
    mode: TimelineViewMode,
    onModeChange: (TimelineViewMode) -> Unit,
) {
    Box(
        modifier = Modifier
            .height(Sizes.minTouch)
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .padding(vertical = Spacing.xxs)
                .clip(RoundedCornerShape(Radius.lg))
                .background(AppColors.Surface2),
        )
        Row(Modifier.height(Sizes.minTouch), verticalAlignment = Alignment.CenterVertically) {
            TimelineViewMode.entries.forEach { item ->
                val active = item == mode
                val interaction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .widthIn(min = Sizes.minTouch)
                        .clickable(
                            interactionSource = interaction,
                            indication = ripple(color = if (active) AppColors.OnAccent else AppColors.TextSecondary),
                            role = Role.Tab,
                            onClick = { onModeChange(item) },
                        )
                        .semantics {
                            contentDescription = if (item == TimelineViewMode.LIST) "时间线列表视图" else "时间线相册视图"
                            this.selected = active
                        }
                        .padding(horizontal = Spacing.xs, vertical = 6.dp)
                        .clip(RoundedCornerShape(Radius.sm))
                        .background(if (active) AppColors.Accent else Color.Transparent)
                        .padding(horizontal = Spacing.sm),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = item.label,
                        color = if (active) AppColors.OnAccent else AppColors.TextSecondary,
                        style = AppText.Meta,
                        fontWeight = if (active) FontWeight.W600 else FontWeight.W500,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun MonthStickyHeader(year: Int, month: Int, count: Int) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.Background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .padding(horizontal = Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = TimelineDisplayPolicy.monthHeaderLabel(year, month, count),
                color = AppColors.TextPrimary,
                style = AppText.Section,
                fontSize = 16.sp,
                lineHeight = 22.sp,
            )
        }
        HairlineDivider()
    }
}

@Composable
private fun DayHeaderRow(month: Int, day: Int, weekday: String, count: Int) {
    Text(
        text = TimelineDisplayPolicy.dayHeaderLabel(month, day, weekday, count),
        color = AppColors.TextMuted,
        style = AppText.Meta,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.lg, end = Spacing.lg, top = Spacing.sm, bottom = Spacing.xs),
    )
}

/** LIST 模式：3 行紧凑条目（未读 W600 + 圆点，已读 W400 次色；已读不再用重描边）。 */
@Composable
private fun TimelineArticleCard(
    article: Article,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(Radius.lg)
    val interaction = remember { MutableInteractionSource() }
    val metaTime = DateFormats.formatMonthDayTime(importTimestamp(article))
    val borderModifier = if (article.isRead) {
        Modifier
    } else {
        Modifier.border(1.dp, AppColors.Hairline, shape)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.lg, vertical = Spacing.xs)
            .clip(shape)
            .background(if (article.isRead) AppColors.CardRead else AppColors.Surface1)
            .then(borderModifier)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = AppColors.Accent),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = Spacing.md, vertical = Spacing.md),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            if (!article.isRead) {
                Box(
                    modifier = Modifier
                        .padding(top = Spacing.sm)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(AppColors.Accent),
                )
                Spacer(Modifier.width(Spacing.sm))
            }
            TypeBadge(article.itemType)
            Spacer(Modifier.width(Spacing.sm))
            Text(
                text = article.title.ifBlank { ItemProgressPolicy.titleFallback(article) },
                color = if (article.isRead) AppColors.TextSecondary else AppColors.TextPrimary,
                style = AppText.BodyStrong,
                fontWeight = if (article.isRead) FontWeight.W400 else FontWeight.W600,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (article.isStarred) {
                Spacer(Modifier.width(Spacing.xs))
                Icon(
                    imageVector = Icons.Filled.Star,
                    contentDescription = "已加星标",
                    tint = AppColors.TextMuted,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        if (article.summary.isNotBlank()) {
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = article.summary,
                color = if (article.isRead) AppColors.TextMuted else AppColors.TextSecondary,
                style = AppText.Meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(Spacing.sm))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${ItemProgressPolicy.sourceLabel(article)} · $metaTime",
                color = AppColors.TextMuted,
                style = AppText.Meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (ItemProgressPolicy.compactLabel(article) != null) {
                Spacer(Modifier.width(Spacing.sm))
                ItemProgressTag(article)
            }
        }
    }
}

/** ALBUM 模式：每日两列等宽封面瓦片；无封面时渲染紧凑文字卡（不再出现大片灰色占位）。 */
@Composable
private fun AlbumRowView(
    row: TimelineRow.AlbumRow,
    context: android.content.Context,
    onOpenArticle: (Article) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.lg, vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.Top,
    ) {
        row.items.forEach { article ->
            AlbumTile(
                article = article,
                context = context,
                onClick = { onOpenArticle(article) },
                modifier = Modifier.weight(1f),
            )
        }
        if (row.items.size < 2) {
            Spacer(Modifier.weight(1f))
        }
    }
}

private fun albumTypeTint(type: ItemType): Color = when (type) {
    ItemType.ARTICLE -> AppColors.Accent
    ItemType.PDF -> AppColors.Warning
    ItemType.WORD -> AppColors.Info
    ItemType.VIDEO -> AppColors.Violet
}

@Composable
private fun AlbumTile(
    article: Article,
    context: android.content.Context,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(Radius.lg)
    val interaction = remember { MutableInteractionSource() }
    val itemType = article.itemTypeEnum
    val coverPath = article.coverPath?.takeIf { it.isNotBlank() }
    var coverFailed by remember(article.id, coverPath) { mutableStateOf(false) }
    val hasCover = coverPath != null && !coverFailed
    val borderModifier = if (article.isRead) Modifier else Modifier.border(1.dp, AppColors.Hairline, shape)
    Column(
        modifier = modifier
            .clip(shape)
            .background(if (article.isRead) AppColors.CardRead else AppColors.Surface1)
            .then(borderModifier)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = AppColors.Accent),
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        if (hasCover) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 3f)
                    .background(AppColors.Surface2),
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = remember(coverPath) {
                        ImageRequest.Builder(context)
                            .data(File(coverPath!!))
                            .size(360, 270)
                            .crossfade(false)
                            .build()
                    },
                    contentDescription = "封面",
                    contentScale = ContentScale.Crop,
                    onError = { coverFailed = true },
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(Spacing.sm),
                ) {
                    TypeBadge(article.itemType)
                }
                if (!article.isRead) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(Spacing.sm)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(AppColors.Accent),
                    )
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.sm, vertical = Spacing.sm)) {
            if (!hasCover) {
                Row(verticalAlignment = Alignment.Top) {
                    val tint = albumTypeTint(itemType)
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(Radius.md))
                            .background(tint.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = (article.title.ifBlank { ItemProgressPolicy.titleFallback(article) })
                                .trim().take(1).ifBlank { "文" },
                            color = tint,
                            style = AppText.Section,
                            fontWeight = FontWeight.W600,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.width(Spacing.sm))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TypeBadge(article.itemType)
                            if (!article.isRead) {
                                Spacer(Modifier.width(Spacing.xs))
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(AppColors.Accent),
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            if (article.isStarred) {
                                Icon(
                                    imageVector = Icons.Filled.Star,
                                    contentDescription = "已加星标",
                                    tint = AppColors.TextMuted,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(Spacing.xs))
                        Text(
                            text = article.title.ifBlank { ItemProgressPolicy.titleFallback(article) },
                            color = if (article.isRead) AppColors.TextSecondary else AppColors.TextPrimary,
                            style = AppText.Body.copy(
                                fontWeight = if (article.isRead) FontWeight.W400 else FontWeight.W500,
                            ),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (article.summary.isNotBlank()) {
                    Spacer(Modifier.height(Spacing.sm))
                    Text(
                        text = article.summary,
                        color = if (article.isRead) AppColors.TextMuted else AppColors.TextSecondary,
                        style = AppText.Meta,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        text = article.title.ifBlank { ItemProgressPolicy.titleFallback(article) },
                        color = if (article.isRead) AppColors.TextSecondary else AppColors.TextPrimary,
                        style = AppText.Body.copy(
                            fontWeight = if (article.isRead) FontWeight.W400 else FontWeight.W500,
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (article.isStarred) {
                        Spacer(Modifier.width(Spacing.xs))
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = "已加星标",
                            tint = AppColors.TextMuted,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(Spacing.sm))
            ReadingProgressBar(
                percent = article.progressPercent,
                modifier = Modifier.fillMaxWidth(),
                height = 3.dp,
                tint = AppColors.Accent,
            )
        }
    }
}

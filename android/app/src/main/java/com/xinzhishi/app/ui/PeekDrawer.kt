package com.xinzhishi.app.ui

import android.content.Context
import android.content.Intent
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.xinzhishi.app.data.Article
import com.xinzhishi.app.data.ArticleRepository
import com.xinzhishi.app.data.ItemProgressPolicy
import com.xinzhishi.app.data.ItemType
import com.xinzhishi.app.data.PeekDrawerPolicy
import com.xinzhishi.app.data.PdfProgressPolicy
import com.xinzhishi.app.data.PdfThumbnailRenderer
import com.xinzhishi.app.data.ReadingAidPreview
import com.xinzhishi.app.data.ReadingProgressPolicy
import com.xinzhishi.app.data.ShareCopy
import com.xinzhishi.app.data.VideoTimePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/**
 * 抽屉式模糊速览（Quick Look / Peek Drawer）：
 * - 背景由外层 MainScreen 在 API 31+ 实时高斯模糊（Modifier.blur），API 26–30 降级深色半透明磨砂遮罩；
 * - 弹性弹出的毛玻璃悬浮抽屉，顶部显示位置指示（如 2 / 14）；
 * - 抽屉内 HorizontalPager 左右滑动连续预览上一条/下一条，带阻尼缩放/透明度动画与触感反馈；
 * - 预览内容：类型徽标、标题、来源/时间、封面、摘要、已缓存 AI 提炼要点（只读缓存，不触网）、标签、阅读进度；
 * - 底部快捷动作条：继续阅读 / 标星 / 分享 / 移到文件夹 / 标记已读；
 * - 下滑或点击模糊空白处丝滑收起。
 */
@Composable
fun PeekDrawerOverlay(
    items: List<Article>,
    initialArticleId: Long,
    repo: ArticleRepository,
    realBlurEnabled: Boolean,
    onCurrentArticleChange: (Long) -> Unit,
    onDismiss: () -> Unit,
    onContinueReading: (Article) -> Unit,
    onToggleStar: (Article) -> Unit,
    onShare: (Article) -> Unit,
    onMove: (Article) -> Unit,
    onToggleRead: (Article) -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val latestItems by rememberUpdatedState(items)

    val ids = items.map { it.id }
    val initialIndex = remember {
        val idx = PeekDrawerPolicy.indexOf(ids, initialArticleId)
        PeekDrawerPolicy.clampIndex(if (idx >= 0) idx else 0, ids.size).coerceAtLeast(0)
    }
    val pagerState = rememberPagerState(
        initialPage = initialIndex,
        pageCount = { PeekDrawerPolicy.pageCount(latestItems.size) },
    )

    val progress = remember { Animatable(0f) }
    var dismissing by remember { mutableStateOf(false) }
    var dragOffset by remember { mutableStateOf(0f) }
    var currentId by remember { mutableStateOf(initialArticleId) }
    var previousIds by remember { mutableStateOf(ids) }
    var flash by remember { mutableStateOf<String?>(null) }
    val previewCache = remember { mutableStateMapOf<Long, ReadingAidPreview?>() }
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 88.dp.toPx() }
    val enterOffsetPx = with(density) { 16.dp.toPx() }

    fun requestDismiss() {
        if (dismissing) return
        dismissing = true
        scope.launch {
            progress.animateTo(0f, tween(Motion.EXIT, easing = Motion.Easing))
            latestOnDismiss()
        }
    }

    BackHandler { requestDismiss() }

    LaunchedEffect(Unit) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(Motion.STANDARD, easing = Motion.Easing),
        )
    }

    // 列表变化（标星/标已读/移动/删除/筛选）后保持当前预览项并夹取边界；列表清空自动收起
    LaunchedEffect(ids) {
        if (ids.isEmpty()) {
            requestDismiss()
            return@LaunchedEffect
        }
        val oldPage = pagerState.currentPage
        val target = PeekDrawerPolicy.resolveIndex(previousIds, currentId, oldPage, ids)
        if (target in ids.indices && target != oldPage) {
            pagerState.scrollToPage(target)
        }
        previousIds = ids
        val nextId = ids.getOrNull(target.coerceAtLeast(0)) ?: ids.last()
        if (nextId != currentId) {
            currentId = nextId
            onCurrentArticleChange(nextId)
        }
    }

    // 左右滑动切换后更新当前位置、触感与状态提示
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            val list = latestItems
            val id = list.getOrNull(page)?.id ?: return@collect
            if (id != currentId) {
                currentId = id
                flash = null
                onCurrentArticleChange(id)
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }
    }

    LaunchedEffect(flash) {
        if (flash != null) {
            delay(1900)
            flash = null
        }
    }

    val pageIndex = if (items.isEmpty()) 0 else pagerState.currentPage.coerceIn(0, items.lastIndex)
    val currentArticle = items.getOrNull(pageIndex)
    val scrimAlpha = if (realBlurEnabled) 0.34f else 0.80f

    Box(Modifier.fillMaxSize().zIndex(4f)) {
        // 遮罩：点击模糊空白处收起；API 26–30 使用更深半透明磨砂遮罩替代真实模糊
        Box(
            modifier = Modifier
                .fillMaxSize()
                // 进度值读取放进 graphicsLayer，进出动画只更新图层 alpha，不触发重组
                .graphicsLayer { alpha = (scrimAlpha * progress.value).coerceIn(0f, 1f) }
                .background(AppColors.Scrim)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { requestDismiss() },
                ),
        )

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            val panelShape = RoundedCornerShape(topStart = Radius.sheet, topEnd = Radius.sheet)
            val panelInteraction = remember { MutableInteractionSource() }
            val panelDark = AppTheme.isDark
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.86f)
                    .graphicsLayer {
                        translationY = dragOffset + (1f - progress.value) * enterOffsetPx
                        alpha = progress.value.coerceIn(0f, 1f)
                    }
                    .then(
                        if (panelDark) Modifier
                        else Modifier.shadow(
                            elevation = 8.dp,
                            shape = panelShape,
                            clip = false,
                            ambientColor = Color(0x14000000),
                            spotColor = Color(0x14000000),
                        ),
                    )
                    .clip(panelShape)
                    .background(AppColors.Surface1)
                    .border(
                        1.dp,
                        if (panelDark) Color(0x1AF2F4F7) else AppColors.Hairline,
                        shape = panelShape,
                    )
                    .pointerInput(dismissThresholdPx) {
                        detectVerticalDragGestures(
                            onDragStart = { /* 仅在向下拖动时跟随 */ },
                            onVerticalDrag = { change, dragAmount ->
                                if (dragAmount > 0f || dragOffset > 0f) {
                                    change.consume()
                                    dragOffset = (dragOffset + dragAmount).coerceAtLeast(0f)
                                }
                            },
                            onDragEnd = {
                                if (dragOffset > dismissThresholdPx) {
                                    requestDismiss()
                                } else {
                                    scope.launch {
                                        animate(
                                            initialValue = dragOffset,
                                            targetValue = 0f,
                                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                        ) { value, _ -> dragOffset = value }
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    animate(
                                        initialValue = dragOffset,
                                        targetValue = 0f,
                                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                    ) { value, _ -> dragOffset = value }
                                }
                            },
                        )
                    }
                    .clickable(interactionSource = panelInteraction, indication = null, onClick = {}),
            ) {
                // 拖拽手柄
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = Spacing.md, bottom = Spacing.xs),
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

                // 顶部：标题 + 位置指示（如 2 / 14）/ 状态轻提示 + 关闭
                Box(
                    modifier = Modifier.fillMaxWidth().height(52.dp).padding(start = Spacing.lg, end = Spacing.xs),
                ) {
                    Row(
                        modifier = Modifier.align(Alignment.CenterStart),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "速览",
                            color = AppColors.TextSecondary,
                            style = AppText.Meta,
                        )
                    }
                    val indicator = flash ?: PeekDrawerPolicy.pageIndicator(pageIndex, items.size)
                    val isFlash = flash != null
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .then(
                                if (isFlash) {
                                    Modifier
                                        .clip(RoundedCornerShape(Radius.xs))
                                        .background(AppColors.Success.copy(alpha = 0.12f))
                                } else {
                                    Modifier
                                },
                            )
                            .semantics {
                                contentDescription = if (isFlash) "速览状态 $indicator" else "速览位置 $indicator"
                            }
                            .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                    ) {
                        Text(
                            text = indicator,
                            color = if (isFlash) AppColors.Success else AppColors.TextSecondary,
                            style = AppText.MetaTabular,
                            maxLines = 1,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .size(Sizes.minTouch)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(color = AppColors.TextSecondary),
                                role = Role.Button,
                                onClick = { requestDismiss() },
                            )
                            .semantics { contentDescription = "关闭速览" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = null,
                            tint = AppColors.TextSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                // 左右滑动连续预览
                if (items.isNotEmpty()) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        pageSpacing = 14.dp,
                        beyondViewportPageCount = 1,
                        key = { index -> items.getOrNull(index)?.id ?: index },
                    ) { page ->
                        val article = items.getOrNull(page)
                        if (article != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        // 翻页阻尼缩放/透明度：在 graphicsLayer 内读取 Pager 状态，避免每帧重组
                                        val pageOffset = ((pagerState.currentPage - page) +
                                            pagerState.currentPageOffsetFraction).coerceIn(-1f, 1f)
                                        val k = abs(pageOffset)
                                        val s = 1f - 0.06f * k
                                        scaleX = s
                                        scaleY = s
                                        alpha = 1f - 0.38f * k
                                    },
                            ) {
                                PeekPageContent(
                                    article = article,
                                    repo = repo,
                                    previewCache = previewCache,
                                )
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }

                // 底部快捷动作条
                HairlineDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = Spacing.lg, end = Spacing.sm, top = Spacing.sm, bottom = Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    val ctaInteraction = remember { MutableInteractionSource() }
                    val ctaShape = RoundedCornerShape(Radius.md)
                    Row(
                        modifier = Modifier
                            .width(108.dp)
                            .height(Sizes.minTouch)
                            .pressScale(ctaInteraction, 0.98f)
                            .clip(ctaShape)
                            .background(AppColors.Accent)
                            .clickable(
                                interactionSource = ctaInteraction,
                                indication = ripple(color = AppColors.OnPrimary),
                                role = Role.Button,
                                onClick = { currentArticle?.let(onContinueReading) },
                            )
                            .semantics { contentDescription = "继续阅读" },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = "继续阅读",
                            color = AppColors.OnPrimary,
                            style = AppText.BodyStrong,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(Spacing.xs))
                        Icon(
                            imageVector = AppIcons.ChevronRight,
                            contentDescription = null,
                            tint = AppColors.OnPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    PeekActionItem(
                        icon = if (currentArticle?.isStarred == true) Icons.Filled.Star else AppIcons.StarOutline,
                        label = if (currentArticle?.isStarred == true) "已星标" else "标星",
                        active = currentArticle?.isStarred == true,
                        activeColor = AppColors.Primary,
                        description = "速览标星",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val a = currentArticle ?: return@PeekActionItem
                            flash = if (a.isStarred) "已取消星标" else "已加星标"
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onToggleStar(a)
                        },
                    )
                    PeekActionItem(
                        icon = AppIcons.Share,
                        label = "分享",
                        active = false,
                        activeColor = AppColors.PrimaryLight,
                        description = "速览分享",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val a = currentArticle ?: return@PeekActionItem
                            flash = "已打开系统分享"
                            onShare(a)
                        },
                    )
                    PeekActionItem(
                        icon = AppIcons.Folder,
                        label = "文件夹",
                        active = false,
                        activeColor = AppColors.PrimaryLight,
                        description = "速览移到文件夹",
                        modifier = Modifier.weight(1f),
                        onClick = { currentArticle?.let(onMove) },
                    )
                    val isRead = currentArticle?.isRead == true
                    PeekActionItem(
                        icon = if (isRead) AppIcons.Unread else Icons.Filled.Check,
                        label = if (isRead) "未读" else "已读",
                        active = false,
                        activeColor = AppColors.TextSecondary,
                        description = "速览标记已读",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val a = currentArticle ?: return@PeekActionItem
                            flash = if (a.isRead) "已标为未读" else "已标为已读"
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onToggleRead(a)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PeekActionItem(
    icon: ImageVector,
    label: String,
    active: Boolean,
    activeColor: Color,
    description: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val tint = if (active) activeColor else AppColors.Gray300
    Column(
        modifier = modifier
            .height(Sizes.minTouch)
            .pressScale(interaction, 0.98f)
            .clip(RoundedCornerShape(Radius.sm))
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = tint),
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.height(Spacing.xxs))
        Text(
            text = label,
            color = tint,
            style = AppText.Badge,
            fontWeight = if (active) FontWeight.W600 else FontWeight.W500,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}

@Composable
private fun PeekPageContent(
    article: Article,
    repo: ArticleRepository,
    previewCache: MutableMap<Long, ReadingAidPreview?>,
) {
    val context = LocalContext.current
    var preview by remember(article.id) { mutableStateOf(previewCache[article.id]) }
    var previewLoaded by remember(article.id) { mutableStateOf(previewCache.containsKey(article.id)) }

    LaunchedEffect(article.id) {
        if (!previewCache.containsKey(article.id)) {
            // 只读取已缓存 AI 提炼要点，不触发任何网络请求、不写库
            val loaded = withContext(Dispatchers.IO) { repo.getCachedReadingAidPreview(article.id) }
            previewCache[article.id] = loaded
        }
        preview = previewCache[article.id]
        previewLoaded = true
    }

    val percent = ReadingProgressPolicy.normalize(article.progressPercent)
    val finished = ReadingProgressPolicy.isFinished(percent)
    val itemType = article.itemTypeEnum
    val coverPath = article.coverPath?.takeIf { it.isNotBlank() }
    var coverFailed by remember(article.id, coverPath) { mutableStateOf(false) }
    // PDF 首页缩略图：优先使用导入时生成的封面；缺失时用原生 PdfRenderer 现场渲染首页
    var pdfThumb by remember(article.id) { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(article.id, coverPath, coverFailed) {
        if (itemType == ItemType.PDF && (coverPath == null || coverFailed)) {
            val path = article.localFilePath
            if (!path.isNullOrBlank()) {
                pdfThumb = withContext(Dispatchers.IO) {
                    runCatching { PdfThumbnailRenderer.renderFirstPage(path, 360) }.getOrNull()
                }
            }
        }
    }
    // 无实际封面/PDF 首页缩略图时不渲染右上占位块，标题通栏
    val showCoverBox = (coverPath != null && !coverFailed) || (itemType == ItemType.PDF && pdfThumb != null)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = Spacing.lg)
            .padding(top = Spacing.xs, bottom = Spacing.sm),
    ) {
        // 头部：左侧类型徽标 / 标题 / 来源时间，右侧方形封面（如有，完整展示不裁切）
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TypeBadge(article.itemType)
                    if (article.isStarred) {
                        Spacer(Modifier.width(Spacing.sm))
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = "已加星标",
                            tint = AppColors.Accent,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                Spacer(Modifier.height(Spacing.sm))
                Text(
                    text = article.title.ifBlank { ItemProgressPolicy.titleFallback(article) },
                    color = AppColors.TextPrimary,
                    style = AppText.Title,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(Spacing.xs))
                Text(
                    text = ItemProgressPolicy.sourceLabel(article) +
                        " · " + DateFormats.formatDateTime(article.publishTime ?: article.createdAt),
                    color = AppColors.TextMuted,
                    style = AppText.Meta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showCoverBox) {
                Spacer(Modifier.width(Spacing.md))
                val coverShape = RoundedCornerShape(Radius.md)
                Box(
                    modifier = Modifier
                        .size(104.dp)
                        .clip(coverShape)
                        .background(AppColors.Surface2)
                        .border(1.dp, AppColors.Hairline, coverShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (coverPath != null && !coverFailed) {
                        AsyncImage(
                            model = remember(coverPath) {
                                ImageRequest.Builder(context).data(File(coverPath)).size(320, 320).crossfade(false).build()
                            },
                            contentDescription = "封面",
                            contentScale = ContentScale.Crop,
                            onError = { coverFailed = true },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (itemType == ItemType.PDF && pdfThumb != null) {
                        Image(
                            bitmap = pdfThumb!!.asImageBitmap(),
                            contentDescription = "PDF 首页缩略图",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        // 摘要
        if (article.summary.isNotBlank()) {
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = article.summary,
                color = AppColors.TextSecondary,
                style = AppText.ReadingBody,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // 已缓存 AI 提炼要点（只读缓存，不触发网络请求）
        val cached = preview
        if (previewLoaded && cached != null && cached.keyPoints.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.sm))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.sm))
                    .background(AppColors.Surface2)
                    .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.sm))
                    .padding(horizontal = Spacing.md, vertical = Spacing.md),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = AppIcons.Article,
                        contentDescription = null,
                        tint = AppColors.TextSecondary,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(Spacing.xs))
                    Text(
                        text = "AI 提炼要点 · 已缓存",
                        color = AppColors.TextSecondary,
                        style = AppText.Badge,
                        fontWeight = FontWeight.W600,
                    )
                }
                cached.keyPoints.take(3).forEachIndexed { index, point ->
                    Spacer(Modifier.height(if (index == 0) Spacing.sm else Spacing.xs))
                    Row(verticalAlignment = Alignment.Top) {
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .clip(CircleShape)
                                .background(AppColors.Accent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "${index + 1}",
                                color = AppColors.Accent,
                                style = AppText.Badge,
                                fontWeight = FontWeight.W600,
                            )
                        }
                        Spacer(Modifier.width(Spacing.sm))
                        Text(
                            text = point,
                            color = AppColors.TextPrimary,
                            style = AppText.Meta,
                            lineHeight = 18.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        // 标签
        if (article.tags.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.sm))
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                article.tags.take(3).forEach { tag ->
                    val label = if (tag.length <= 8) "#$tag" else "#${tag.take(4)}…${tag.takeLast(3)}"
                    Text(
                        text = label,
                        color = AppColors.Accent,
                        style = AppText.Badge,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(Radius.xs))
                            .background(AppColors.Accent.copy(alpha = 0.12f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (article.tags.size > 3) {
                    Text(
                        text = "+${article.tags.size - 3}",
                        color = AppColors.TextMuted,
                        style = AppText.Badge,
                    )
                }
            }
        }

        Spacer(Modifier.weight(1f))

        // 进度（按资料类型：文章/Word 百分比条、PDF 页码+百分比条、视频时间戳）
        if (itemType == ItemType.VIDEO) {
            val videoLabel = VideoTimePolicy.detailLabel(article.progressSeconds)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "观看进度",
                    color = AppColors.TextMuted,
                    style = AppText.Meta,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = videoLabel,
                    color = if (article.progressSeconds > 0) AppColors.Violet else AppColors.TextMuted,
                    style = AppText.MetaTabular,
                    fontWeight = FontWeight.W600,
                    modifier = Modifier.semantics {
                        contentDescription = "速览视频观看进度 $videoLabel"
                    },
                )
            }
            Spacer(Modifier.height(Spacing.sm))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.sm))
                    .background(AppColors.Surface2)
                    .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.sm))
                    .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = AppIcons.Quote,
                    contentDescription = null,
                    tint = AppColors.TextSecondary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(Spacing.sm))
                Text(
                    text = if (article.progressSeconds > 0) {
                        "下次可从 ${VideoTimePolicy.format(article.progressSeconds)} 继续观看（跨 App 续看）"
                    } else {
                        "打开播放页后可手动记录观看时间戳"
                    },
                    color = AppColors.TextSecondary,
                    style = AppText.Meta,
                )
            }
        } else {
            val pdfPercent = if (itemType == ItemType.PDF) {
                val total = ItemProgressPolicy.pdfPageCount(article)
                if (article.progressPage <= 0) 0 else PdfProgressPolicy.percentFromPage(article.progressPage, total)
            } else percent
            val detail = ItemProgressPolicy.detailLabel(article)
            val tint = if (itemType == ItemType.PDF) AppColors.Warning else AppColors.Primary
            val detailColor = when {
                itemType == ItemType.PDF -> if (article.progressPage <= 0) AppColors.Gray400 else AppColors.Warning
                pdfPercent <= 0 -> AppColors.Gray400
                finished -> AppColors.Success
                else -> AppColors.PrimaryLight
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = when {
                        itemType == ItemType.PDF -> "PDF 阅读进度"
                        pdfPercent <= 0 -> "阅读进度"
                        else -> "上次阅读进度"
                    },
                    color = AppColors.TextMuted,
                    style = AppText.Meta,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = detail,
                    color = detailColor,
                    style = AppText.MetaTabular,
                    fontWeight = FontWeight.W600,
                    modifier = Modifier.semantics {
                        contentDescription = "速览阅读进度 $detail"
                    },
                )
            }
            Spacer(Modifier.height(Spacing.sm))
            ReadingProgressBar(
                percent = pdfPercent,
                modifier = Modifier.fillMaxWidth(),
                height = 5.dp,
                tint = tint,
            )
        }
    }
}

/** 默认分享文案（复用系统分享面板，文本 + 链接，带「微信公众号科研」品牌） */
fun shareArticleViaSystem(context: Context, article: Article) {
    try {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, article.title.ifBlank { "微信公众号文章" })
            putExtra(Intent.EXTRA_TEXT, ShareCopy.articleShareText(article.title, article.url))
        }
        context.startActivity(Intent.createChooser(intent, "分享文章"))
    } catch (_: Exception) {
    }
}

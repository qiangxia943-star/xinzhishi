package com.xinzhishi.app.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xinzhishi.app.data.Article
import com.xinzhishi.app.data.DigestCalculator
import com.xinzhishi.app.data.DigestData
import com.xinzhishi.app.data.DigestRecord
import com.xinzhishi.app.data.DigestType
import com.xinzhishi.app.data.ArticleRepository
import com.xinzhishi.app.data.DigestAiResult
import com.xinzhishi.app.data.ForceDirectedLayout
import com.xinzhishi.app.data.Folder
import com.xinzhishi.app.data.MessageKind
import com.xinzhishi.app.data.StarEdgeType
import com.xinzhishi.app.data.StarGraph
import com.xinzhishi.app.data.StarGraphBuilder
import com.xinzhishi.app.data.LabelBox
import com.xinzhishi.app.data.StarLabelLayout
import com.xinzhishi.app.data.StarMapMath
import com.xinzhishi.app.data.StarNode
import com.xinzhishi.app.data.StarNodeType
import com.xinzhishi.app.data.StarViewport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

private fun nodeColor(type: StarNodeType): Color = when (type) {
    // 降饱和：语义色向纸面色轻微混合，保留三类形状+颜色双编码辨识度
    StarNodeType.ARTICLE -> lerp(AppColors.Accent, AppColors.Surface1, 0.18f)
    StarNodeType.TAG -> lerp(AppColors.Info, AppColors.Surface1, 0.18f)
    StarNodeType.FOLDER -> lerp(AppColors.Warning, AppColors.Surface1, 0.18f)
}

private fun nodeTypeLabel(type: StarNodeType): String = when (type) {
    StarNodeType.ARTICLE -> "文章"
    StarNodeType.TAG -> "标签"
    StarNodeType.FOLDER -> "主题文件夹"
}

private data class Dust(val fx: Float, val fy: Float, val radius: Float, val phase: Float)

/**
 * 知识星图 + 定期汇总页：
 * - Compose Canvas 绘制发光星点/连线，力导向布局（后台 Dispatchers.Default 计算，节点上限 80）；
 * - 手势：双指捏合缩放 1.0x~3.0x、拖拽平移；点击节点高亮 1 度关联簇并弹出详情卡；
 * - 控制：右上角重置/放大/缩小；底部定期阅读汇总卡（周报/月报 + 可选 AI 总结）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StarMapTab(
    allArticles: List<Article>,
    folders: List<Folder>,
    repo: ArticleRepository,
    onOpenArticle: (Article) -> Unit,
    onNotify: (String, MessageKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val graphState by produceState<StarGraph?>(initialValue = null, key1 = allArticles, key2 = folders) {
        value = withContext(Dispatchers.Default) {
            if (allArticles.isEmpty()) {
                StarGraph(emptyList(), emptyList(), System.currentTimeMillis())
            } else {
                val g = StarGraphBuilder.build(allArticles, folders, System.currentTimeMillis())
                ForceDirectedLayout.layout(g.nodes, g.edges)
                g
            }
        }
    }
    val graph = graphState
    var selectedId by remember { mutableStateOf<String?>(null) }
    var viewport by remember { mutableStateOf(StarViewport()) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current.density
    val palette = AppTheme.colors

    LaunchedEffect(graph) {
        val current = graph
        val sel = selectedId
        if (sel != null && (current == null || current.nodeById(sel) == null)) selectedId = null
        viewport = StarViewport()
    }

    val selectedNode = graph?.let { g -> selectedId?.let { g.nodeById(it) } }
    val neighborIds: Set<String> = remember(graph, selectedId) {
        if (graph != null && selectedId != null) graph.neighborsOf(selectedId!!) else emptySet()
    }
    val focusIds: Set<String> = remember(selectedId, neighborIds) {
        if (selectedId == null) emptySet() else neighborIds + selectedId!!
    }
    val nodeMap: Map<String, StarNode> = remember(graph) { graph?.nodes?.associateBy { it.id } ?: emptyMap() }
    val dust = remember {
        val rnd = Random(2026)
        List(46) {
            Dust(
                fx = rnd.nextFloat(),
                fy = rnd.nextFloat(),
                radius = 0.0009f + rnd.nextFloat() * 0.0018f,
                phase = rnd.nextFloat() * 6.28f,
            )
        }
    }
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            isSubpixelText = true
        }
    }

    Column(modifier = modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
        // 顶部标题
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(Sizes.topBar)
                .padding(horizontal = Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "星图",
                style = AppText.Title,
                color = AppColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${graph?.nodes?.size ?: 0} 节点 · ${graph?.edges?.size ?: 0} 关联",
                style = AppText.MetaTabular,
                color = AppColors.TextMuted,
            )
        }

        // 星图画布容器
        val mapShape = RoundedCornerShape(Radius.xl)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.lg)
                .height(440.dp)
                .clip(mapShape)
                .background(AppColors.Surface1)
                .border(1.dp, AppColors.Hairline, mapShape)
                .onSizeChanged { canvasSize = it },
        ) {
            if (graph == null) {
                AppLoadingState(
                    text = "正在生成知识星图…",
                    modifier = Modifier.align(Alignment.Center),
                )
            } else if (graph.nodes.isEmpty()) {
                AppEmptyState(
                    icon = AppIcons.GraphNodes,
                    title = "星图还没有点亮",
                    description = "收藏文章并添加标签后，这里会用节点与连线展示知识之间的关联",
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics { contentDescription = "知识星图画布" }
                        .pointerInput(Unit) {
                            detectTransformGestures { centroid, pan, zoom, _ ->
                                if (canvasSize.width == 0 || canvasSize.height == 0) return@detectTransformGestures
                                val baseR = min(canvasSize.width, canvasSize.height) * 0.41f
                                val cx = canvasSize.width / 2f
                                val cy = canvasSize.height / 2f
                                viewport = viewport.applyGesture(
                                    zoomChange = zoom,
                                    centroidRelX = centroid.x - cx,
                                    centroidRelY = centroid.y - cy,
                                    panDeltaX = pan.x,
                                    panDeltaY = pan.y,
                                    baseRadiusPx = baseR,
                                )
                            }
                        }
                        .pointerInput(graph, canvasSize) {
                            detectTapGestures { pos ->
                                if (canvasSize.width == 0 || canvasSize.height == 0) return@detectTapGestures
                                val baseR = min(canvasSize.width, canvasSize.height) * 0.41f
                                val cx = canvasSize.width / 2f
                                val cy = canvasSize.height / 2f
                                val hit = StarMapMath.hitTest(
                                    nodes = graph.nodes,
                                    tapX = pos.x,
                                    tapY = pos.y,
                                    centerX = cx,
                                    centerY = cy,
                                    baseRadiusPx = baseR,
                                    viewport = viewport,
                                    density = density,
                                    minTouchPx = 28f * density,
                                )
                                selectedId = hit?.id
                            }
                        },
                ) {
                    val w = size.width
                    val h = size.height
                    val cx = w / 2f
                    val cy = h / 2f
                    val baseR = min(w, h) * 0.41f
                    val sel = selectedId

                    // 画布底色：实色纸面（去渐变 / 去玻璃框）
                    drawRect(color = palette.surface1)
                    // 星尘微光（静态亮度，不再逐帧呼吸）
                    val dustBase = if (palette.isDark) Color.White else palette.gray500
                    for (d in dust) {
                        val tw = (0.5f + 0.5f * sin(d.phase)).coerceIn(0f, 1f)
                        drawCircle(
                            color = dustBase.copy(alpha = 0.12f + 0.24f * tw),
                            radius = w * d.radius,
                            center = Offset(d.fx * w, d.fy * h),
                        )
                    }

                    // 连线
                    for (edge in graph.edges) {
                        val from = nodeMap[edge.from] ?: continue
                        val to = nodeMap[edge.to] ?: continue
                        val x1 = StarMapMath.toScreenX(from.x, cx, baseR, viewport)
                        val y1 = StarMapMath.toScreenY(from.y, cy, baseR, viewport)
                        val x2 = StarMapMath.toScreenX(to.x, cx, baseR, viewport)
                        val y2 = StarMapMath.toScreenY(to.y, cy, baseR, viewport)
                        val highlighted = sel == null || edge.from == sel || edge.to == sel ||
                            (edge.from in focusIds && edge.to in focusIds)
                        val baseAlpha = when (edge.type) {
                            StarEdgeType.TAG_RELATION -> 0.24f
                            StarEdgeType.CO_OCCURRENCE -> 0.42f
                            StarEdgeType.FOLDER_RELATION -> 0.26f
                            StarEdgeType.SIMILARITY -> 0.34f
                        }
                        val alpha = when {
                            sel == null -> baseAlpha
                            highlighted -> 0.86f
                            else -> 0.055f
                        }
                        val color = when (edge.type) {
                            StarEdgeType.TAG_RELATION -> AppColors.Accent
                            StarEdgeType.CO_OCCURRENCE -> AppColors.Accent
                            StarEdgeType.FOLDER_RELATION -> AppColors.Violet
                            StarEdgeType.SIMILARITY -> AppColors.Info
                        }.copy(alpha = alpha)
                        val stroke = (edge.weight * 2.1f + 0.55f) * density *
                            when {
                                sel == null -> 1f
                                highlighted -> 1.3f
                                else -> 0.75f
                            }
                        drawLine(
                            color = color,
                            start = Offset(x1, y1),
                            end = Offset(x2, y2),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round,
                        )
                    }

                    // 星点：形状 + 颜色双编码（圆=文章 / 菱形=标签 / 方形=文件夹），无光晕
                    for (node in graph.nodes) {
                        val nx = StarMapMath.toScreenX(node.x, cx, baseR, viewport)
                        val ny = StarMapMath.toScreenY(node.y, cy, baseR, viewport)
                        val r = StarMapMath.nodeRadiusPx(node, density, viewport.zoom)
                        val dimmed = sel != null && node.id != sel && node.id !in neighborIds
                        val a = if (dimmed) 0.24f else 1f
                        val color = nodeColor(node.type)
                        val center = Offset(nx, ny)
                        val fillColor = color.copy(alpha = a)
                        when (node.type) {
                            StarNodeType.ARTICLE -> drawCircle(fillColor, radius = r, center = center)
                            StarNodeType.TAG -> {
                                val path = Path().apply {
                                    moveTo(nx, ny - r * 1.15f)
                                    lineTo(nx + r * 1.15f, ny)
                                    lineTo(nx, ny + r * 1.15f)
                                    lineTo(nx - r * 1.15f, ny)
                                    close()
                                }
                                drawPath(path, fillColor)
                            }
                            StarNodeType.FOLDER -> drawRoundRect(
                                color = fillColor,
                                topLeft = Offset(nx - r, ny - r),
                                size = Size(r * 2f, r * 2f),
                                cornerRadius = CornerRadius(r * 0.32f, r * 0.32f),
                            )
                        }
                        if (node.id == sel) {
                            drawCircle(
                                color = palette.gray100,
                                radius = r + 4f * density,
                                center = center,
                                style = Stroke(width = 2f * density),
                            )
                        } else if (node.id in neighborIds) {
                            drawCircle(
                                color = color.copy(alpha = 0.85f),
                                radius = r + 3f * density,
                                center = center,
                                style = Stroke(width = 1.5f * density),
                            )
                        }
                    }

                    // 节点文字标签（带阴影；按选中/邻居/半径优先级并做简单碰撞避让，避免糊成一团）
                    val labelCandidates = graph.nodes.filter { node ->
                        when {
                            node.id == sel || node.id in neighborIds -> true
                            node.type != StarNodeType.ARTICLE -> true
                            viewport.zoom >= 1.35f -> true
                            graph.nodes.size <= 16 -> true
                            else -> false
                        }
                    }.sortedWith(
                        compareByDescending<StarNode> { it.id == sel }
                            .thenByDescending { it.id in neighborIds }
                            .thenByDescending { it.radius },
                    )
                    val placedLabelRects = ArrayList<LabelBox>(labelCandidates.size)
                    // 预留图例与右上角控制条区域：标签避让会跳过这些区域，避免被悬浮控件遮挡
                    placedLabelRects.add(LabelBox(0f, 0f, 176f * density, 54f * density))
                    placedLabelRects.add(LabelBox(w - 66f * density, 0f, w, 146f * density))
                    for (node in labelCandidates) {
                        val nx = StarMapMath.toScreenX(node.x, cx, baseR, viewport)
                        val ny = StarMapMath.toScreenY(node.y, cy, baseR, viewport)
                        val r = StarMapMath.nodeRadiusPx(node, density, viewport.zoom)
                        if (nx < -40f || nx > w + 40f || ny < -30f || ny > h + 30f) continue
                        val dimmed = sel != null && node.id != sel && node.id !in neighborIds
                        val text = if (node.type == StarNodeType.ARTICLE) node.label.take(7) else node.label.take(6)
                        val alpha = when {
                            node.id == sel -> 1f
                            dimmed -> 0.22f
                            node.id in neighborIds -> 0.96f
                            else -> 0.78f
                        }
                        labelPaint.textSize = (if (node.type == StarNodeType.ARTICLE) 9f else 10.2f) * density
                        val textWidth = labelPaint.measureText(text)
                        val baseline = ny + r + labelPaint.textSize * 1.05f
                        val rect = LabelBox(
                            left = nx - textWidth / 2f - 1.5f * density,
                            top = baseline - labelPaint.textSize * 0.95f,
                            right = nx + textWidth / 2f + 1.5f * density,
                            bottom = baseline + labelPaint.textSize * 0.25f,
                        )
                        val collides = StarLabelLayout.overlapsAny(placedLabelRects, rect)
                        if (collides && node.id != sel) continue
                        placedLabelRects.add(rect)
                        val labelColor = if (node.id == sel) {
                            if (palette.isDark) Color.White else palette.gray50
                        } else {
                            palette.gray100.copy(alpha = alpha)
                        }
                        labelPaint.color = labelColor.toArgb()
                        labelPaint.setShadowLayer(
                            4.5f * density,
                            0f,
                            1.5f * density,
                            if (palette.isDark) 0xE6000000.toInt() else 0xE6FFFFFF.toInt(),
                        )
                        drawContext.canvas.nativeCanvas.drawText(
                            text,
                            nx,
                            baseline,
                            labelPaint,
                        )
                    }
                }

                // 图例
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    LegendItem(StarNodeType.ARTICLE, "文章")
                    LegendItem(StarNodeType.TAG, "标签")
                    LegendItem(StarNodeType.FOLDER, "文件夹")
                }
                if (viewport.zoom > 1.05f) {
                    Text(
                        text = String.format(java.util.Locale.CHINA, "缩放 %.1f×", viewport.zoom),
                        color = AppColors.TextSecondary,
                        style = AppText.BadgeTabular,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = Spacing.sm, top = 40.dp),
                    )
                }

                // 右上角控制按钮
                Column(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(Spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    val baseR = min(canvasSize.width, canvasSize.height) * 0.41f
                    RoundIconButton(
                        icon = Icons.Filled.Refresh,
                        contentDescription = "重置视图",
                        onClick = { viewport = StarViewport() },
                        size = 32.dp,
                        containerColor = AppColors.Surface1,
                        tint = AppColors.TextSecondary,
                        borderColor = AppColors.Hairline,
                    )
                    RoundIconButton(
                        icon = Icons.Filled.Add,
                        contentDescription = "放大星图",
                        onClick = { viewport = viewport.zoomBy(1.35f, baseR) },
                        size = 32.dp,
                        containerColor = AppColors.Surface1,
                        tint = AppColors.Accent,
                        borderColor = AppColors.Hairline,
                    )
                    RoundIconButton(
                        icon = AppIcons.Minus,
                        contentDescription = "缩小星图",
                        onClick = { viewport = viewport.zoomBy(1f / 1.35f, baseR) },
                        size = 32.dp,
                        containerColor = AppColors.Surface1,
                        tint = AppColors.Accent,
                        borderColor = AppColors.Hairline,
                    )
                }

                // 底部右提示（未选中时）
                if (selectedNode == null) {
                    Text(
                        text = "点击星点查看详情 · 双指缩放 · 拖拽平移",
                        color = AppColors.TextMuted,
                        style = AppText.Meta,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = Spacing.sm),
                    )
                }

                // 选中节点详情卡（单独 composable，避免嵌套作用域歧义）
                SelectedNodeOverlay(
                    visible = selectedNode != null,
                    node = selectedNode,
                    graph = graph,
                    allArticles = allArticles,
                    neighborIds = neighborIds,
                    onClose = { selectedId = null },
                    onOpenArticle = onOpenArticle,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        DigestCard(allArticles = allArticles, repo = repo, onNotify = onNotify)
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun SelectedNodeOverlay(
    visible: Boolean,
    node: StarNode?,
    graph: StarGraph?,
    allArticles: List<Article>,
    neighborIds: Set<String>,
    onClose: () -> Unit,
    onOpenArticle: (Article) -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(150)) + slideInVertically(tween(200)) { it / 2 },
        exit = fadeOut(tween(120)) + slideOutVertically(tween(150)) { it / 2 },
        modifier = modifier,
    ) {
        if (node != null) {
            val article = node.articleId?.let { id -> allArticles.firstOrNull { it.id == id } }
            val relatedTitles = if (graph == null) emptyList() else {
                graph.neighborsOf(node.id)
                    .mapNotNull { nid -> graph.nodeById(nid)?.takeIf { it.type == StarNodeType.ARTICLE }?.label }
                    .take(3)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .cardSurface(
                        shape = RoundedCornerShape(Radius.lg),
                        fill = AppColors.Surface1,
                        borderColor = AppColors.Hairline,
                    )
                    .padding(horizontal = Spacing.md, vertical = Spacing.md),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(Radius.xs))
                            .background(nodeColor(node.type).copy(alpha = 0.12f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = nodeTypeLabel(node.type),
                            color = nodeColor(node.type),
                            style = AppText.Badge,
                            fontWeight = FontWeight.W600,
                        )
                    }
                    Spacer(Modifier.width(Spacing.sm))
                    Text(
                        text = when (node.type) {
                            StarNodeType.ARTICLE -> article?.title ?: node.label
                            StarNodeType.TAG -> "#${node.tag ?: node.label}"
                            StarNodeType.FOLDER -> "文件夹 · ${node.folderName ?: node.label}"
                        },
                        color = AppColors.TextPrimary,
                        style = AppText.BodyStrong,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .size(Sizes.minTouch)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(color = AppColors.TextSecondary),
                                role = Role.Button,
                                onClick = onClose,
                            )
                            .semantics { contentDescription = "关闭节点详情" },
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
                Spacer(Modifier.height(Spacing.xs))
                val meta = when (node.type) {
                    StarNodeType.ARTICLE -> buildString {
                        append(article?.account?.ifBlank { "mp.weixin.qq.com" } ?: "公众号文章")
                        val tags = article?.tags ?: emptyList()
                        if (tags.isNotEmpty()) append(" · ").append(tags.take(3).joinToString(" ") { "#$it" })
                    }
                    StarNodeType.TAG -> "关联 ${node.frequency} 篇文章 · 连接 ${neighborIds.size} 个星点"
                    StarNodeType.FOLDER -> "包含 ${node.frequency} 篇文章 · 主题节点"
                }
                Text(
                    text = meta,
                    color = AppColors.TextSecondary,
                    style = AppText.Meta,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (node.type != StarNodeType.ARTICLE && relatedTitles.isNotEmpty()) {
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        text = "相关：${relatedTitles.joinToString("、")}",
                        color = AppColors.TextMuted,
                        style = AppText.Meta,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (article != null) {
                    Spacer(Modifier.height(Spacing.sm))
                    AppButton(
                        label = "打开文章",
                        onClick = { onOpenArticle(article) },
                        primary = true,
                        icon = AppIcons.Article,
                        height = Sizes.minTouch,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun LegendItem(type: StarNodeType, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Canvas(modifier = Modifier.size(10.dp)) {
            val color = nodeColor(type)
            val r = size.minDimension / 2f
            val c = Offset(size.width / 2f, size.height / 2f)
            when (type) {
                StarNodeType.ARTICLE -> drawCircle(color, radius = r, center = c)
                StarNodeType.TAG -> {
                    val path = Path().apply {
                        moveTo(c.x, c.y - r)
                        lineTo(c.x + r, c.y)
                        lineTo(c.x, c.y + r)
                        lineTo(c.x - r, c.y)
                        close()
                    }
                    drawPath(path, color)
                }
                StarNodeType.FOLDER -> drawRoundRect(
                    color = color,
                    topLeft = Offset(0f, 0f),
                    size = Size(size.width, size.height),
                    cornerRadius = CornerRadius(r * 0.35f, r * 0.35f),
                )
            }
        }
        Text(label, color = AppColors.TextSecondary, style = AppText.Badge)
    }
}

/** 定期阅读汇总卡片：周报 / 月报切换 + 统计 + 热门标签 + 精选 + 本地摘要 + 可选 AI 总结 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DigestCard(
    allArticles: List<Article>,
    repo: ArticleRepository,
    onNotify: (String, MessageKind) -> Unit,
) {
    var typeName by rememberSaveable { mutableStateOf(DigestType.WEEKLY.name) }
    val type = DigestType.entries.firstOrNull { it.name == typeName } ?: DigestType.WEEKLY
    val now = remember { System.currentTimeMillis() }
    val digest: DigestData = remember(allArticles, typeName, now) {
        DigestCalculator.compute(allArticles, type, now)
    }
    val recordKey = "${digest.type.key}-${digest.year}-${digest.weekKey}-${digest.monthKey}"
    val digestFingerprint = remember(digest) { digest.contentFingerprint }
    var aiRecord by remember(recordKey, digestFingerprint) { mutableStateOf<DigestRecord?>(null) }
    LaunchedEffect(recordKey, digestFingerprint) {
        aiRecord = withContext(Dispatchers.IO) {
            val stored = repo.getDigestRecord(digest.type.key, digest.year, digest.weekKey, digest.monthKey)
            if (DigestCalculator.isRecordValid(stored, digest)) {
                stored
            } else {
                // 文章集合/状态已变化：旧 AI 总结自动失效并清理缓存，等待按需重建
                if (stored != null) {
                    repo.deleteDigestRecord(digest.type.key, digest.year, digest.weekKey, digest.monthKey)
                }
                null
            }
        }
    }
    val config = remember { repo.loadAiConfig() }
    val manager = remember { repo.newReadingAidManager() }
    val scope = rememberCoroutineScope()
    var aiLoading by remember { mutableStateOf(false) }
    var showExport by remember(digest.type, digest.label) { mutableStateOf(false) }

    SurfaceCard(
        modifier = Modifier.padding(horizontal = Spacing.lg),
        contentPadding = PaddingValues(Spacing.lg),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("阅读${digest.type.label}", style = AppText.Section, color = AppColors.TextPrimary)
                Spacer(Modifier.height(Spacing.xxs))
                Text(digest.label, color = AppColors.TextMuted, style = AppText.Meta)
            }
            Row(
                modifier = Modifier
                    .height(Sizes.minTouch)
                    .clip(RoundedCornerShape(Radius.lg))
                    .background(AppColors.Surface2)
                    .padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DigestType.entries.forEach { t ->
                    val active = t == type
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .widthIn(min = Sizes.minTouch)
                            .clip(RoundedCornerShape(Radius.sm))
                            .background(if (active) AppColors.Accent else Color.Transparent)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(color = if (active) AppColors.OnAccent else AppColors.TextSecondary),
                                role = Role.Tab,
                                onClick = { typeName = t.name },
                            )
                            .semantics { contentDescription = "汇总切换 ${t.label}" }
                            .padding(horizontal = Spacing.sm),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = t.label,
                            color = if (active) AppColors.OnAccent else AppColors.TextSecondary,
                            style = AppText.Meta,
                            fontWeight = if (active) FontWeight.W600 else FontWeight.W500,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(Spacing.md))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            DigestStat("收藏", digest.totalCount, Modifier.weight(1f))
            Box(Modifier.width(1.dp).height(32.dp).background(AppColors.Hairline))
            DigestStat("已读", digest.readCount, Modifier.weight(1f))
            Box(Modifier.width(1.dp).height(32.dp).background(AppColors.Hairline))
            DigestStat("星标", digest.starredCount, Modifier.weight(1f))
        }
        Spacer(Modifier.height(Spacing.md))
        Text("热门话题", color = AppColors.TextMuted, style = AppText.MetaStrong)
        Spacer(Modifier.height(Spacing.xs))
        if (digest.hotTags.isEmpty()) {
            Text("暂无标签，可在快速编辑里给文章加标签", color = AppColors.TextMuted, style = AppText.Meta)
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                digest.hotTags.forEach { tag ->
                    Text(
                        text = "#${tag.tag} · ${tag.count}",
                        color = AppColors.Accent,
                        style = AppText.Badge,
                        modifier = Modifier
                            .clip(RoundedCornerShape(Radius.xs))
                            .background(AppColors.Accent.copy(alpha = 0.12f))
                            .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                    )
                }
            }
        }
        if (digest.highlights.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.md))
            Text("精选", color = AppColors.TextMuted, style = AppText.MetaStrong)
            Spacer(Modifier.height(Spacing.xs))
            digest.highlights.take(2).forEach { a ->
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = Spacing.xxs)) {
                    Box(
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(AppColors.Accent),
                    )
                    Spacer(Modifier.width(Spacing.sm))
                    Text(
                        text = a.title.ifBlank { "微信公众号文章" },
                        color = AppColors.TextSecondary,
                        style = AppText.Meta,
                        lineHeight = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(Spacing.sm))
        Text(
            text = digest.localSummary,
            color = AppColors.TextSecondary,
            style = AppText.Meta,
            lineHeight = 18.sp,
        )
        if (aiRecord != null) {
            Spacer(Modifier.height(Spacing.sm))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.sm))
                    .background(AppColors.Surface2)
                    .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.sm))
                    .padding(Spacing.md),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = AppIcons.Article,
                        contentDescription = null,
                        tint = AppColors.TextSecondary,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(Spacing.xs))
                    Text("AI 总结", color = AppColors.TextSecondary, style = AppText.Badge, fontWeight = FontWeight.W600)
                }
                Spacer(Modifier.height(Spacing.xs))
                Text(
                    text = aiRecord?.generatedSummary.orEmpty(),
                    color = AppColors.TextPrimary,
                    style = AppText.Meta,
                    lineHeight = 18.sp,
                )
            }
        }
        Spacer(Modifier.height(Spacing.md))
        AppButton(
            label = when {
                aiLoading -> "AI 正在总结…"
                aiRecord != null -> "重新生成 AI 总结"
                else -> "AI 总结"
            },
            onClick = {
                if (aiLoading) return@AppButton
                if (!config.isReady) {
                    onNotify("请先在「设置」配置 AI 服务，再生成 AI 总结", MessageKind.INFO)
                    return@AppButton
                }
                aiLoading = true
                scope.launch {
                    when (val res = manager.generateDigest(digest, config)) {
                        is DigestAiResult.Success -> {
                            if (DigestCalculator.isRecordValid(res.record, digest)) {
                                aiRecord = res.record
                                onNotify("AI 总结已生成", MessageKind.SUCCESS)
                            } else {
                                onNotify("文章数据已变化，本次 AI 总结未采用，请重新生成", MessageKind.WARNING)
                            }
                        }
                        is DigestAiResult.Failure -> onNotify("AI 总结失败：${res.message}", MessageKind.ERROR)
                        DigestAiResult.NoConfig -> onNotify("请先在「设置」配置 AI 服务", MessageKind.INFO)
                    }
                    aiLoading = false
                }
            },
            primary = false,
            icon = AppIcons.Article,
            tint = AppColors.Accent,
            loading = aiLoading,
            enabled = !aiLoading,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(Spacing.sm))
        AppButton(
            label = "导出 / 分享${digest.type.label}",
            onClick = { showExport = true },
            primary = false,
            icon = AppIcons.Share,
            tint = AppColors.Accent,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!config.isReady) {
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = "当前未配置 AI：以上为本地统计与摘要；在「设置」配置后可生成智能周报 / 月报总结",
                color = AppColors.TextMuted,
                style = AppText.Meta,
                lineHeight = 16.sp,
            )
        }
    }
    if (showExport) {
        ExportSheet(
            article = null,
            digest = digest,
            digestAiSummary = aiRecord?.generatedSummary,
            repo = repo,
            onDismiss = { showExport = false },
            onNotify = onNotify,
        )
    }
}

@Composable
private fun DigestStat(label: String, value: Int, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .semantics { contentDescription = "$label $value" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value.toString(),
            color = AppColors.TextPrimary,
            style = AppText.Title.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
        )
        Text(text = label, color = AppColors.TextMuted, style = AppText.Badge)
    }
}

package com.xinzhishi.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.xinzhishi.app.data.Article
import com.xinzhishi.app.data.ArticleRepository
import com.xinzhishi.app.data.AddResult
import com.xinzhishi.app.data.DocumentRelinkPolicy
import com.xinzhishi.app.data.ExportManager
import com.xinzhishi.app.data.ItemType
import com.xinzhishi.app.data.ItemProgressPolicy
import com.xinzhishi.app.data.PdfProgressPolicy
import com.xinzhishi.app.data.ProgressSaveDecision
import com.xinzhishi.app.data.ReadingProgressPolicy
import com.xinzhishi.app.data.ReadingProgressThrottle
import com.xinzhishi.app.data.VideoPlatform
import com.xinzhishi.app.data.VideoTimePolicy
import com.xinzhishi.app.data.VideoUrlPolicy
import com.xinzhishi.app.ui.AmbientBackground
import com.xinzhishi.app.ui.AppButton
import com.xinzhishi.app.ui.AppColors
import com.xinzhishi.app.ui.AppIcons
import com.xinzhishi.app.ui.AppLoadingState
import com.xinzhishi.app.ui.AppText
import com.xinzhishi.app.ui.AppTheme
import com.xinzhishi.app.ui.DateFormats
import com.xinzhishi.app.ui.DocxPreviewView
import com.xinzhishi.app.ui.HairlineDivider
import com.xinzhishi.app.ui.ReaderMenuItem
import com.xinzhishi.app.ui.Radius
import com.xinzhishi.app.ui.SharedReaderTopBar
import com.xinzhishi.app.ui.Sizes
import com.xinzhishi.app.ui.Spacing
import com.xinzhishi.app.ui.SurfaceCard
import com.xinzhishi.app.ui.TypeBadge
import com.xinzhishi.app.ui.appTextFieldColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

private const val VIDEO_WATCH_PREFS = "video_watch"

@Composable
internal fun MediaReaderContent(
    article: Article,
    repo: ArticleRepository,
    onBack: () -> Unit,
    onOpenShare: (Article) -> Unit,
    onOpenAi: () -> Unit,
    onRelinked: (Article) -> Unit,
) {
    val type = article.itemTypeEnum
    // 原件是否缺失在 IO 线程检查，避免 Composable 体内做文件 IO
    val missingOriginal by produceState<Boolean?>(
        initialValue = null,
        key1 = article.id,
        key2 = article.localFilePath,
    ) {
        value = withContext(Dispatchers.IO) {
            val isDocument = type == ItemType.PDF || type == ItemType.WORD
            val path = article.localFilePath
            isDocument && (path.isNullOrBlank() || File(path).let { !it.isFile || it.length() <= 0L })
        }
    }
    val missing = missingOriginal
    if (missing == null) {
        Box(Modifier.fillMaxSize()) {
            AmbientBackground()
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AppLoadingState(text = "正在打开资料…")
            }
        }
        return
    }
    if (missing) {
        MissingOriginalContent(article, repo, onBack, onOpenShare, onOpenAi, onRelinked)
        return
    }
    when (type) {
        ItemType.PDF -> PdfReaderContent(article, repo, onBack, onOpenShare, onOpenAi)
        ItemType.WORD -> WordReaderContent(article, repo, onBack, onOpenShare, onOpenAi)
        ItemType.VIDEO -> VideoDetailContent(article, repo, onBack, onOpenShare, onOpenAi)
        ItemType.ARTICLE -> Unit
    }
}

private fun lookupDocDisplayName(context: Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() } else null
            } else {
                null
            }
        }
    } catch (_: Exception) {
        null
    }
}

/**
 * 缺失本地原件占位页（备份还原后原件不在本机）：
 * 诚实展示已保留的标题/进度，并提供「原件未在本机，点击重新导入」按钮从系统文件选择器重新导入同一原件；
 * 导入由 DocumentImportCoordinator 在锁内识别占位条目并复用当前条目（保留进度/笔记）回填原件路径。
 */
@Composable
private fun MissingOriginalContent(
    article: Article,
    repo: ArticleRepository,
    onBack: () -> Unit,
    onOpenShare: (Article) -> Unit,
    onOpenAi: () -> Unit,
    onRelinked: (Article) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var importing by remember(article.id) { mutableStateOf(false) }
    var message by remember(article.id) { mutableStateOf<String?>(null) }
    val isPdf = article.itemTypeEnum == ItemType.PDF
    val mimes = if (isPdf) {
        arrayOf("application/pdf")
    } else {
        arrayOf(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/msword",
            "application/zip",
            "application/octet-stream",
        )
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !importing) {
            importing = true
            message = "正在重新导入并关联原件…"
            scope.launch {
                val name = lookupDocDisplayName(context, uri)
                val res = withContext(Dispatchers.IO) {
                    runCatching { repo.relinkDocument(article.id, uri, name) }.getOrNull()
                }
                importing = false
                when (res) {
                    is AddResult.Added -> {
                        if (res.article.id == article.id) {
                            message = "已重新关联原件"
                            onRelinked(res.article)
                        } else {
                            message = DocumentRelinkPolicy.MISMATCH_MESSAGE
                        }
                    }
                    is AddResult.Exists -> {
                        if (res.article.id == article.id) {
                            val refreshed = withContext(Dispatchers.IO) { repo.findById(article.id) } ?: res.article
                            message = "已重新关联原件"
                            onRelinked(refreshed)
                        } else {
                            message = DocumentRelinkPolicy.MISMATCH_MESSAGE
                        }
                    }
                    is AddResult.Error -> message = res.message
                    null -> message = "重新导入失败，请重试"
                }
            }
        }
    }
    BackHandler { onBack() }
    Box(Modifier.fillMaxSize()) {
        AmbientBackground()
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            ReaderTopBar(
                title = if (isPdf) "PDF 阅读" else "Word 阅读",
                subtitle = article.title.ifBlank { if (isPdf) "PDF 文档" else "Word 文档" },
                onBack = onBack,
                onOpenShare = { onOpenShare(article) },
                onOpenAi = onOpenAi,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Spacing.lg, vertical = Spacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                SurfaceCard(contentPadding = PaddingValues(Spacing.lg2)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Icon(
                            imageVector = AppIcons.Article,
                            contentDescription = null,
                            tint = AppColors.TextMuted,
                            modifier = Modifier.size(48.dp),
                        )
                        Spacer(Modifier.height(Spacing.lg))
                        Text("原件未在本机", color = AppColors.TextPrimary, style = AppText.Section)
                        Spacer(Modifier.height(Spacing.xs))
                        Text(
                            text = article.title.ifBlank { if (isPdf) "PDF 文档" else "Word 文档" },
                            color = AppColors.TextSecondary,
                            style = AppText.BodyStrong,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(Spacing.md))
                        val progress = ItemProgressPolicy.detailLabel(article)
                        if (progress.isNotBlank() && progress != "尚未开始阅读" && progress != "尚未记录观看进度") {
                            Text(
                                text = "已保存进度：$progress",
                                color = AppColors.Accent,
                                style = AppText.MetaTabular,
                                fontWeight = FontWeight.W600,
                            )
                            Spacer(Modifier.height(Spacing.sm))
                        }
                        Text(
                            text = "该条目来自备份恢复，或本机原件已被清理。应用保留了标题、标签、摘要 / AI 要点与阅读进度；重新导入同一原件后会自动关联回当前条目并恢复进度。",
                            color = AppColors.TextMuted,
                            style = AppText.Meta,
                            lineHeight = 18.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(Spacing.lg))
                        AppButton(
                            label = "原件未在本机，点击重新导入",
                            onClick = { if (!importing) picker.launch(mimes) },
                            primary = true,
                            loading = importing,
                            enabled = !importing,
                            height = Sizes.minTouch,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        message?.let { msg ->
                            Spacer(Modifier.height(Spacing.sm))
                            Text(
                                text = msg,
                                color = if (msg.contains("失败") || msg.contains("无法") || msg.contains("不支持") || msg.contains("仅支持") || msg.contains("不匹配") || msg.contains("不存在")) AppColors.Error else AppColors.Success,
                                style = AppText.Meta,
                                modifier = Modifier.semantics { contentDescription = "重新导入状态 $msg" },
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 通用阅读页顶栏（返回 + 标题 + 导出分享 + AI 帮读）
// ---------------------------------------------------------------------------

@Composable
private fun ReaderTopBar(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    onOpenShare: () -> Unit,
    onOpenAi: () -> Unit,
    progressPercent: Int? = null,
    progressText: String? = null,
    menuItems: List<ReaderMenuItem> = emptyList(),
    modifier: Modifier = Modifier,
) {
    SharedReaderTopBar(
        onBack = onBack,
        modifier = modifier,
        title = title,
        subtitle = subtitle,
        progressPercent = progressPercent,
        progressText = progressText,
        onShare = onOpenShare,
        onAi = onOpenAi,
        menuItems = menuItems,
        showDivider = true,
    )
}
// ---------------------------------------------------------------------------
// PDF 阅读页（原生 PdfRenderer：翻页 / 缩放 / 页码进度恢复 / 回到第一页）
// ---------------------------------------------------------------------------

private class PdfSession(val path: String) {
    private var pfd: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    var pageCount: Int = 0
        private set

    @Synchronized
    fun open(): Int {
        close()
        val p = ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
        var r: PdfRenderer? = null
        return try {
            r = PdfRenderer(p)
            pfd = p
            renderer = r
            pageCount = r.pageCount
            pageCount
        } catch (e: Exception) {
            // 构造失败（如损坏/加密 PDF）必须关闭刚打开的 ParcelFileDescriptor，避免 fd 泄漏
            runCatching { r?.close() }
            runCatching { p.close() }
            pfd = null
            renderer = null
            pageCount = 0
            throw e
        }
    }

    @Synchronized
    fun renderPage(index: Int, targetWidthPx: Int): Bitmap? {
        val r = renderer ?: return null
        if (index < 0 || index >= r.pageCount) return null
        var page: PdfRenderer.Page? = null
        return try {
            page = r.openPage(index)
            val w = targetWidthPx.coerceIn(240, 1800)
            val h = (w.toFloat() * page.height / page.width.coerceAtLeast(1)).toInt().coerceIn(120, 2600)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(AndroidColor.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bmp
        } catch (_: Exception) {
            null
        } finally {
            runCatching { page?.close() }
        }
    }

    @Synchronized
    fun close() {
        runCatching { renderer?.close() }
        renderer = null
        runCatching { pfd?.close() }
        pfd = null
        pageCount = 0
    }
}

@Composable
private fun PdfReaderContent(
    article: Article,
    repo: ArticleRepository,
    onBack: () -> Unit,
    onOpenShare: (Article) -> Unit,
    onOpenAi: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val session = remember(article.id) { PdfSession(article.localFilePath.orEmpty()) }
    var loading by remember(article.id) { mutableStateOf(true) }
    var error by remember(article.id) { mutableStateOf<String?>(null) }
    var pageCount by remember(article.id) { mutableIntStateOf(0) }
    var restoredPage by remember(article.id) { mutableIntStateOf(0) }
    var currentPage by remember(article.id) { mutableIntStateOf(0) }
    var restoredBanner by remember(article.id) { mutableStateOf<String?>(null) }
    var zoom by remember(article.id) { mutableFloatStateOf(1f) }
    var pan by remember(article.id) { mutableStateOf(Offset.Zero) }
    var wantFirstPage by remember(article.id) { mutableStateOf(false) }
    var latestPersistPage by remember(article.id) { mutableIntStateOf(0) }
    var latestPersistCount by remember(article.id) { mutableIntStateOf(0) }
    val maxPanPx = with(density) { 230.dp.toPx() }

    fun clampPan(value: Offset, z: Float): Offset {
        val limit = ((z - 1f).coerceAtLeast(0f)) * maxPanPx
        return Offset(value.x.coerceIn(-limit, limit), value.y.coerceIn(-limit, limit))
    }

    fun persistPage(page: Int, total: Int) {
        if (article.id > 0L && page >= 1 && total > 0) {
            repo.updatePdfProgressAsync(article.id, page, total, System.currentTimeMillis(), ArticleRepository.nextProgressSeq())
        }
    }

    LaunchedEffect(article.id, article.localFilePath) {
        loading = true
        error = null
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val path = article.localFilePath
                if (path.isNullOrBlank() || !File(path).let { it.isFile && it.length() > 0L }) {
                    throw IllegalStateException("PDF 文件不存在或已被移动")
                }
                session.open()
            }
        }
        result.onSuccess { count ->
            if (count <= 0) {
                error = "PDF 文件没有可显示的页面"
                pageCount = 0
            } else {
                pageCount = count
                val restored = PdfProgressPolicy.restorePage(article.progressPage, count)
                restoredPage = restored
                currentPage = restored
                restoredBanner = PdfProgressPolicy.restoreBannerText(restored, count)
                latestPersistPage = restored
                latestPersistCount = count
            }
        }.onFailure { e ->
            error = e.message ?: "PDF 文件损坏、加密或无法打开"
            pageCount = 0
        }
        loading = false
    }

    DisposableEffect(session) {
        onDispose { session.close() }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                persistPage(latestPersistPage, latestPersistCount)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(Unit) {
        onDispose { persistPage(latestPersistPage, latestPersistCount) }
    }
    BackHandler { onBack() }

    Box(Modifier.fillMaxSize()) {
        AmbientBackground()
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            ReaderTopBar(
                title = article.title.ifBlank { "PDF 文档" },
                subtitle = buildString {
                    append(PdfProgressPolicy.pageLabel(currentPage, pageCount))
                    append(" · ")
                    append(if (zoom > 1.01f) "缩放 ${"%.1f".format(Locale.US, zoom)}×" else "适宽")
                },
                onBack = onBack,
                onOpenShare = {
                    if (pageCount > 0) {
                        val p = currentPage.coerceIn(1, pageCount)
                        onOpenShare(
                            article.copy(
                                progressPage = p,
                                progressPercent = PdfProgressPolicy.percentFromPage(p, pageCount),
                                pdfPageCount = pageCount,
                                lastReadAt = System.currentTimeMillis(),
                            ),
                        )
                    } else {
                        onOpenShare(article)
                    }
                },
                onOpenAi = onOpenAi,
                menuItems = buildList {
                    add(ReaderMenuItem("适宽") {
                        zoom = 1f
                        pan = Offset.Zero
                    })
                    add(ReaderMenuItem("回到第一页") {
                        wantFirstPage = true
                        zoom = 1f
                        pan = Offset.Zero
                    })
                    add(ReaderMenuItem("放大") {
                        val next = if (zoom >= 2.4f) 1f else (zoom + 0.5f).coerceAtMost(2.5f)
                        zoom = next
                        if (next <= 1.01f) pan = Offset.Zero else pan = clampPan(pan, next)
                    })
                },
                modifier = Modifier.semantics {
                    contentDescription = "PDF 页码 ${PdfProgressPolicy.pageLabel(currentPage, pageCount)}"
                },
            )
            if (loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    AppLoadingState(text = "正在打开 PDF…")
                }
            } else if (error != null) {
                Box(Modifier.fillMaxSize().padding(horizontal = Spacing.lg2), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("PDF 暂时无法打开", color = AppColors.TextPrimary, style = AppText.Section)
                        Spacer(Modifier.height(Spacing.sm))
                        Text(
                            text = error.orEmpty(),
                            color = AppColors.TextSecondary,
                            style = AppText.Meta,
                            lineHeight = 18.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(Spacing.lg))
                        AppButton(
                            label = "返回",
                            onClick = onBack,
                            primary = false,
                            icon = Icons.Filled.ArrowBack,
                            height = Sizes.minTouch,
                        )
                    }
                }
            } else if (pageCount > 0) {
                val initialIndex = (restoredPage.coerceAtLeast(1) - 1).coerceIn(0, pageCount - 1)
                val pagerState = rememberPagerState(initialPage = initialIndex, pageCount = { pageCount })
                LaunchedEffect(wantFirstPage) {
                    if (wantFirstPage) {
                        pagerState.scrollToPage(0)
                        wantFirstPage = false
                    }
                }
                LaunchedEffect(pagerState, pageCount) {
                    snapshotFlow { pagerState.settledPage }.collect { page ->
                        val p = (page + 1).coerceIn(1, pageCount)
                        currentPage = p
                        latestPersistPage = p
                        latestPersistCount = pageCount
                        pan = Offset.Zero
                        if (p != restoredPage) restoredBanner = null
                        persistPage(p, pageCount)
                    }
                }
                restoredBanner?.let { banner ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = Sizes.minTouch)
                            .background(AppColors.Surface2)
                            .semantics { contentDescription = banner },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(Sizes.minTouch)
                                .padding(horizontal = Spacing.lg),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null, tint = AppColors.Accent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(Spacing.sm))
                            Text(banner, color = AppColors.TextSecondary, style = AppText.Meta)
                        }
                        HairlineDivider()
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(AppColors.PdfCanvasBg)
                ) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        pageSpacing = 10.dp,
                        beyondViewportPageCount = 1,
                        userScrollEnabled = zoom <= 1.01f,
                        key = { it },
                    ) { pageIndex ->
                        PdfPageView(
                            session = session,
                            pageIndex = pageIndex,
                            zoom = zoom,
                            pan = pan,
                            onZoomChange = { zoomChange, panChange ->
                                val next = (zoom * zoomChange).coerceIn(1f, 3f)
                                zoom = next
                                pan = if (next <= 1.01f) Offset.Zero else clampPan(pan + panChange, next)
                            },
                            onPanDelta = { delta ->
                                if (zoom > 1.01f) pan = clampPan(pan + delta, zoom)
                            },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    AppButton(
                        label = "上一页",
                        onClick = {
                            if (pagerState.currentPage > 0) {
                                scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                            }
                        },
                        primary = false,
                        enabled = pagerState.currentPage > 0,
                        height = Sizes.minTouch,
                        modifier = Modifier.weight(1f),
                    )
                    AppButton(
                        label = "下一页",
                        onClick = {
                            if (pagerState.currentPage < pageCount - 1) {
                                scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                            }
                        },
                        primary = false,
                        enabled = pagerState.currentPage < pageCount - 1,
                        height = Sizes.minTouch,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun PdfPageView(
    session: PdfSession,
    pageIndex: Int,
    zoom: Float,
    pan: Offset,
    onZoomChange: (Float, Offset) -> Unit,
    onPanDelta: (Offset) -> Unit,
) {
    var bitmap by remember(session.path, pageIndex) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(session.path, pageIndex) { mutableStateOf(false) }
    // 缩放/平移回调用 Latest 引用，手势协程只以 pageIndex 为键，不再随缩放每帧取消重建
    val latestZoom by rememberUpdatedState(zoom)
    val latestOnZoomChange by rememberUpdatedState(onZoomChange)
    val latestOnPanDelta by rememberUpdatedState(onPanDelta)
    LaunchedEffect(session.path, pageIndex) {
        val rendered = withContext(Dispatchers.IO) { session.renderPage(pageIndex, 1240) }
        bitmap = rendered
        failed = rendered == null
    }
    Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        val bmp = bitmap
        when {
            bmp != null -> {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "PDF 第 ${pageIndex + 1} 页",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = zoom
                            scaleY = zoom
                            translationX = pan.x
                            translationY = pan.y
                        }
                        .pointerInput(pageIndex) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                var z = latestZoom
                                var sawMultiTouch = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) break
                                    if (pressed.size >= 2) {
                                        sawMultiTouch = true
                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        if (zoomChange != 1f || panChange != Offset.Zero) {
                                            latestOnZoomChange(zoomChange, panChange)
                                            z = (z * zoomChange).coerceIn(1f, 3f)
                                        }
                                        event.changes.forEach { it.consume() }
                                    } else {
                                        val change = pressed.first()
                                        val drag = change.positionChange()
                                        if (drag == Offset.Zero) continue
                                        // 放大后单指拖动先平移（消费事件，Pager 已禁用）；
                                        // 未放大时不消费，交给外层 HorizontalPager 跟手左右滑动翻页。
                                        if (z > 1.01f || sawMultiTouch) {
                                            change.consume()
                                            latestOnPanDelta(drag)
                                        }
                                    }
                                }
                            }
                        },
                )
            }
            failed -> Text("第 ${pageIndex + 1} 页渲染失败", color = AppColors.Gray400, fontSize = 12.sp)
            else -> CircularProgressIndicator(color = AppColors.Primary, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// Word 阅读页：.docx 轻量解析 → 本地 HTML 展示 + 阅读进度记忆 + AI 帮读；.doc 诚实降级
// ---------------------------------------------------------------------------

@Composable
private fun WordReaderContent(
    article: Article,
    repo: ArticleRepository,
    onBack: () -> Unit,
    onOpenShare: (Article) -> Unit,
    onOpenAi: () -> Unit,
) {
    val path = article.localFilePath
    val isLegacyDoc = remember(path) { path?.substringAfterLast('.', "")?.lowercase() == "doc" }
    BackHandler { onBack() }
    if (isLegacyDoc) {
        LegacyDocContent(article, onBack, onOpenShare, onOpenAi)
        return
    }
    val scope = rememberCoroutineScope()
    val throttle = remember(article.id) { ReadingProgressThrottle(ReadingProgressPolicy.THROTTLE_MS) }
    var throttleReady by remember(article.id) { mutableStateOf(false) }
    var latestPercent by remember(article.id) { mutableIntStateOf(ReadingProgressPolicy.normalize(article.progressPercent)) }
    var fallbackReason by remember(article.id) { mutableStateOf<String?>(null) }
    var statusBanner by remember(article.id) { mutableStateOf<String?>(null) }
    var scrollToTopTick by remember(article.id) { mutableIntStateOf(0) }
    var printTick by remember(article.id) { mutableIntStateOf(0) }
    var pendingJob by remember(article.id) { mutableStateOf<Job?>(null) }
    // 预览引擎载入并恢复初始位置前，忽略 0% 回调，避免覆盖已保存进度；
    // 已保存进度为 0 时直接生效，否则等首个非 0 进度或超时兜底后启用。
    var progressArmed by remember(article.id) {
        mutableStateOf(ReadingProgressPolicy.normalize(article.progressPercent) <= 0)
    }

    fun persist(percent: Int, seq: Long) {
        if (article.id > 0L && seq > 0L) {
            repo.updateReadingProgressAsync(article.id, percent, System.currentTimeMillis(), seq)
        }
    }

    fun scheduleTrailingSave(now: Long) {
        pendingJob?.cancel()
        pendingJob = null
        val seq = ArticleRepository.nextProgressSeq()
        val wait = throttle.remainingDelayMs(now).coerceAtLeast(1L)
        pendingJob = scope.launch {
            delay(wait)
            val due = throttle.takePendingIfDue(SystemClock.elapsedRealtime())
            if (due != null) {
                latestPercent = due
                persist(due, seq)
            }
        }
    }

    fun recordScroll(rawPercent: Int) {
        val percent = ReadingProgressPolicy.normalize(rawPercent)
        if (percent > 0) progressArmed = true
        if (!progressArmed) return
        val now = SystemClock.elapsedRealtime()
        when (throttle.onProgress(percent, now)) {
            ProgressSaveDecision.SAVE_NOW -> {
                pendingJob?.cancel()
                pendingJob = null
                val p = throttle.savedPercent ?: return
                latestPercent = p
                persist(p, ArticleRepository.nextProgressSeq())
            }
            ProgressSaveDecision.SAVE_LATER -> {
                latestPercent = throttle.pending ?: latestPercent
                scheduleTrailingSave(now)
            }
            ProgressSaveDecision.NONE -> Unit
        }
    }

    fun flushProgress() {
        pendingJob?.cancel()
        pendingJob = null
        val value = throttle.flushValue(latestPercent)
        if (value != null) {
            throttle.markSaved(value, SystemClock.elapsedRealtime())
            latestPercent = value
            persist(value, ArticleRepository.nextProgressSeq())
        }
    }

    fun resetProgressToTop() {
        progressArmed = true
        scrollToTopTick += 1
        pendingJob?.cancel()
        pendingJob = null
        throttle.markSaved(0, SystemClock.elapsedRealtime())
        latestPercent = 0
        persist(0, ArticleRepository.nextProgressSeq())
    }

    LaunchedEffect(article.id, path) {
        if (!throttleReady) {
            val initial = ReadingProgressPolicy.normalize(article.progressPercent)
            throttle.reset(initial)
            latestPercent = initial
            throttleReady = true
        }
        delay(1500)
        progressArmed = true
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                flushProgress()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(Unit) {
        onDispose { flushProgress() }
    }

    Box(Modifier.fillMaxSize()) {
        AmbientBackground()
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            ReaderTopBar(
                title = article.title.ifBlank { "Word 文档" },
                subtitle = "Word 文档 · ${latestPercent}%",
                onBack = onBack,
                onOpenShare = {
                    onOpenShare(
                        article.copy(
                            progressPercent = latestPercent,
                            lastReadAt = System.currentTimeMillis(),
                        ),
                    )
                },
                onOpenAi = onOpenAi,
                menuItems = listOf(
                    ReaderMenuItem("回到顶部") { resetProgressToTop() },
                    ReaderMenuItem("打印 / 另存为 PDF") { printTick += 1 },
                ),
            )
            // 降级提示条（诚实展示，不伪装原版排版）
            val reason = fallbackReason
            // 「文件损坏：…」是预检直接拒绝（组件内部已展示错误态），不显示「已切换为简化版式」
            if (reason != null && !reason.startsWith("文件损坏：")) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.lg, vertical = Spacing.xs)
                        .clip(RoundedCornerShape(Radius.sm))
                        .background(AppColors.Warning.copy(alpha = 0.12f))
                        .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.sm))
                        .padding(horizontal = Spacing.md, vertical = Spacing.sm)
                        .semantics { contentDescription = "已切换为简化版式：$reason" },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = AppColors.Warning,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(Spacing.sm))
                    Text(
                        text = "已切换为简化版式",
                        color = AppColors.Warning,
                        style = AppText.Meta,
                        fontWeight = FontWeight.W600,
                        maxLines = 1,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(AppColors.Background),
            ) {
                val wordFile = remember(path) { path?.let { File(it) } }
                if (wordFile == null) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(horizontal = Spacing.lg2),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("Word 文档暂时无法显示", color = AppColors.TextPrimary, style = AppText.Section)
                        Spacer(Modifier.height(Spacing.sm))
                        Text(
                            text = "未找到本地原件路径",
                            color = AppColors.TextSecondary,
                            style = AppText.Meta,
                            lineHeight = 18.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    DocxPreviewView(
                        file = wordFile,
                        isDark = AppTheme.isDark,
                        onProgress = { p -> recordScroll(p) },
                        onFallback = { reason -> fallbackReason = reason },
                        modifier = Modifier.fillMaxSize(),
                        initialPercent = ReadingProgressPolicy.normalize(article.progressPercent),
                        scrollToTopTick = scrollToTopTick,
                        printTick = printTick,
                        fallbackTitle = article.title,
                        onStatusChange = { status -> statusBanner = status },
                    )
                }
            }
        }
    }
}

@Composable
private fun LegacyDocContent(
    article: Article,
    onBack: () -> Unit,
    onOpenShare: (Article) -> Unit,
    onOpenAi: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var externalFailed by remember(article.id) { mutableStateOf(false) }
    var opening by remember(article.id) { mutableStateOf(false) }
    var sharing by remember(article.id) { mutableStateOf(false) }
    var shareMessage by remember(article.id) { mutableStateOf<String?>(null) }
    // 文件大小在 IO 线程读取，避免 Composable 体内做文件 IO
    val sizeText by produceState(initialValue = "", article.id, article.localFilePath) {
        value = withContext(Dispatchers.IO) {
            val bytes = article.localFilePath?.takeIf { it.isNotBlank() }?.let { File(it).length() } ?: 0L
            if (bytes >= 1024) String.format(Locale.US, "%.1f KB", bytes / 1024.0) else "$bytes B"
        }
    }

    fun openWithOtherApp() {
        if (opening) return
        opening = true
        externalFailed = false
        shareMessage = null
        scope.launch {
            // 文件复制准备放到 IO 线程；随后回主线程仅做 FileProvider 授权与启动系统选择器
            val prepared = withContext(Dispatchers.IO) { prepareOriginalShareFile(context, article) }
            val ok = if (prepared == null) {
                false
            } else {
                ExportManager.openDocumentWithOtherApp(context, article)
            }
            opening = false
            externalFailed = !ok
        }
    }

    fun shareOriginal() {
        if (sharing) return
        sharing = true
        shareMessage = null
        scope.launch {
            val target = withContext(Dispatchers.IO) { prepareOriginalShareFile(context, article) }
            val shared = if (target != null) {
                ExportManager.shareFile(
                    context = context,
                    file = target,
                    mimeType = ExportManager.mimeForFileName(target.name),
                    title = article.title.ifBlank { "Word 文档" },
                )
            } else {
                false
            }
            sharing = false
            shareMessage = if (shared) "已打开系统分享面板" else "分享失败：原件缺失或无法读取"
        }
    }

    Box(Modifier.fillMaxSize()) {
        AmbientBackground()
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            ReaderTopBar(
                title = article.title.ifBlank { "Word 文档" },
                subtitle = "旧版 .doc · $sizeText",
                onBack = onBack,
                onOpenShare = { onOpenShare(article) },
                onOpenAi = onOpenAi,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Spacing.lg, vertical = Spacing.md),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SurfaceCard(contentPadding = PaddingValues(Spacing.lg2)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Icon(
                            imageVector = AppIcons.Article,
                            contentDescription = null,
                            tint = AppColors.TextMuted,
                            modifier = Modifier.size(48.dp),
                        )
                        Spacer(Modifier.height(Spacing.lg))
                        Text(
                            text = article.title.ifBlank { "Word 文档" },
                            color = AppColors.TextPrimary,
                            style = AppText.Section,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(Spacing.sm))
                        Text(
                            text = "旧版 .doc 二进制格式 · $sizeText",
                            color = AppColors.TextMuted,
                            style = AppText.Meta,
                        )
                        Spacer(Modifier.height(Spacing.md))
                        Text(
                            text = "这是旧版 .doc 二进制文档，应用内暂不解析正文（避免乱码与误导）。\n文件已原样保存在应用私有目录，可用其他应用打开查看，或分享原件。",
                            color = AppColors.TextSecondary,
                            style = AppText.Meta,
                            lineHeight = 18.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(Spacing.lg))
                        AppButton(
                            label = if (opening) "正在准备打开…" else "用其他应用打开",
                            onClick = { openWithOtherApp() },
                            primary = true,
                            loading = opening,
                            enabled = !opening,
                            height = Sizes.minTouch,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(Spacing.sm))
                        AppButton(
                            label = if (sharing) "正在准备分享…" else "分享原件",
                            onClick = { shareOriginal() },
                            primary = false,
                            tint = AppColors.Accent,
                            icon = AppIcons.Share,
                            loading = sharing,
                            enabled = !sharing,
                            height = Sizes.minTouch,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (!externalFailed) {
                            Spacer(Modifier.height(Spacing.sm))
                            Text(
                                text = "若系统提示没有可用的文档应用：请安装 WPS / Microsoft Office，或在电脑上另存为 .docx 后重新导入；也可点「分享原件」发送到其他设备。",
                                color = AppColors.TextMuted,
                                style = AppText.Meta,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.semantics { contentDescription = "旧版 .doc 打开方式提示" },
                            )
                        }
                        if (externalFailed) {
                            Spacer(Modifier.height(Spacing.md))
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(Radius.sm))
                                    .background(AppColors.Warning.copy(alpha = 0.12f))
                                    .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.sm))
                                    .padding(Spacing.md)
                                    .semantics { contentDescription = "未检测到可打开 .doc 的应用" },
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Filled.Warning,
                                        contentDescription = null,
                                        tint = AppColors.Warning,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(Spacing.sm))
                                    Text(
                                        text = "暂无可用应用",
                                        color = AppColors.Warning,
                                        style = AppText.Meta,
                                        fontWeight = FontWeight.W600,
                                    )
                                }
                                Spacer(Modifier.height(Spacing.xs))
                                Text(
                                    text = "未检测到可打开 .doc 的应用，请安装 WPS / Microsoft Office，或在电脑上另存为 .docx 后重新导入",
                                    color = AppColors.TextSecondary,
                                    style = AppText.Meta,
                                    lineHeight = 18.sp,
                                )
                            }
                        }
                        shareMessage?.let { msg ->
                            Spacer(Modifier.height(Spacing.sm))
                            Text(
                                text = msg,
                                color = if (msg.startsWith("分享失败")) AppColors.Error else AppColors.Success,
                                style = AppText.Meta,
                                modifier = Modifier.semantics { contentDescription = "分享原件状态 $msg" },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 将私有原件复制到 cache/shares/open_<id>/ 供 FileProvider 只读分享（需在 IO 线程调用） */
private fun prepareOriginalShareFile(context: Context, article: Article): File? {
    return try {
        val source = article.localFilePath?.takeIf { it.isNotBlank() }?.let { File(it) }
        if (source == null || !source.isFile || source.length() <= 0L) return null
        val dir = File(File(context.cacheDir, ExportManager.SHARES_DIR), "open_${article.id}").apply { mkdirs() }
        val target = File(dir, ExportManager.sanitizeFileName(source.name, "document"))
        if (!target.isFile || target.length() != source.length()) {
            source.inputStream().use { input -> target.outputStream().use { out -> input.copyTo(out) } }
        }
        target
    } catch (_: Exception) {
        null
    }
}

// ---------------------------------------------------------------------------
// 视频详情 / 观看进度页：跳转原平台播放 + 手动/自动记录观看时间戳
// ---------------------------------------------------------------------------

@Composable
private fun VideoDetailContent(
    article: Article,
    repo: ArticleRepository,
    onBack: () -> Unit,
    onOpenShare: (Article) -> Unit,
    onOpenAi: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val platform = remember(article.url) { VideoUrlPolicy.platformOf(article.url) }
    val prefs = remember { context.getSharedPreferences(VIDEO_WATCH_PREFS, Context.MODE_PRIVATE) }
    val keyBase = "base_${article.id}"
    val keyLaunch = "launch_${article.id}"
    val keyTarget = "target_${article.id}"
    var savedSeconds by remember(article.id) { mutableIntStateOf(VideoTimePolicy.normalize(article.progressSeconds)) }
    var input by remember(article.id) {
        mutableStateOf(if (article.progressSeconds > 0) VideoTimePolicy.format(article.progressSeconds) else "")
    }
    var error by remember(article.id) { mutableStateOf<String?>(null) }
    var statusMessage by remember(article.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun persistVideo(seconds: Int, note: String) {
        val norm = VideoTimePolicy.normalize(seconds)
        savedSeconds = norm
        input = VideoTimePolicy.format(norm)
        statusMessage = note
        repo.updateVideoProgressAsync(article.id, norm, System.currentTimeMillis(), ArticleRepository.nextProgressSeq())
        Log.d("XinZhiShiDebug", "video progress id=${article.id} seconds=$norm")
    }

    fun clearSession() {
        prefs.edit().remove(keyBase).remove(keyLaunch).remove(keyTarget).apply()
    }

    fun saveManual() {
        val parsed = VideoTimePolicy.parse(input)
        if (parsed == null) {
            error = "时间格式无效，请输入 MM:SS 或 HH:MM:SS（如 05:30）"
            return
        }
        error = null
        clearSession()
        persistVideo(parsed, "已保存观看进度：${VideoTimePolicy.format(parsed)}")
    }

    fun addFiveMinutes() {
        error = null
        clearSession()
        val target = VideoTimePolicy.addMinutes(savedSeconds, 5)
        persistVideo(target, "已 +5 分钟：${VideoTimePolicy.format(target)}")
    }

    fun fillCurrentTime() {
        error = null
        val launch = prefs.getLong(keyLaunch, -1L)
        val storedTarget = prefs.getInt(keyTarget, -1)
        val target = when {
            launch > 0L -> {
                val elapsed = (SystemClock.elapsedRealtime() - launch).coerceIn(0L, 4L * 3600L * 1000L) / 1000L
                val base = prefs.getInt(keyBase, savedSeconds)
                VideoTimePolicy.normalize(base + elapsed.toInt())
            }
            storedTarget >= 0 -> storedTarget
            else -> savedSeconds
        }
        input = VideoTimePolicy.format(target)
        persistVideo(target, "已填入当前时间：${VideoTimePolicy.format(target)}")
    }

    fun applyAutoWatch() {
        val launch = prefs.getLong(keyLaunch, -1L)
        if (launch <= 0L) return
        val elapsedMs = SystemClock.elapsedRealtime() - launch
        prefs.edit().putLong(keyLaunch, -1L).apply()
        if (elapsedMs < 3000L) return
        if (elapsedMs > 4L * 3600L * 1000L) return
        val add = (elapsedMs / 1000L).toInt()
        val base = prefs.getInt(keyBase, savedSeconds)
        val target = VideoTimePolicy.normalize(base + add)
        prefs.edit().putInt(keyTarget, target).apply()
        if (target != savedSeconds) {
            val note = if (add >= 60) "已自动记录观看 +${add / 60}分${add % 60}秒（按跳转原平台用时估算）"
            else "已自动记录观看 +${add}秒（按跳转原平台用时估算）"
            persistVideo(target, note)
        }
    }

    fun openExternalPlayer() {
        error = null
        prefs.edit()
            .putInt(keyBase, savedSeconds)
            .putLong(keyLaunch, SystemClock.elapsedRealtime())
            .remove(keyTarget)
            .apply()
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(article.url))
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            statusMessage = "已跳转原平台；返回应用后将自动累计观看时长"
        } catch (_: Exception) {
            prefs.edit().putLong(keyLaunch, -1L).apply()
            error = "未找到可打开视频链接的浏览器或应用"
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                applyAutoWatch()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    BackHandler { onBack() }

    val coverPath = article.coverPath?.takeIf { it.isNotBlank() }
    var coverFailed by remember(article.id, coverPath) { mutableStateOf(false) }
    val platformLabel = platform?.label ?: "视频平台"

    Box(Modifier.fillMaxSize()) {
        AmbientBackground()
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            ReaderTopBar(
                title = article.title.ifBlank { "视频" },
                subtitle = platformLabel,
                onBack = onBack,
                onOpenShare = {
                    onOpenShare(
                        article.copy(
                            progressSeconds = savedSeconds,
                            lastReadAt = System.currentTimeMillis(),
                        ),
                    )
                },
                onOpenAi = onOpenAi,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Spacing.lg, vertical = Spacing.md),
            ) {
                // 视频封面（有抓取到的封面则展示，否则诚实占位）
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(176.dp)
                        .clip(RoundedCornerShape(Radius.lg))
                        .background(AppColors.Surface2)
                        .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.lg))
                        .semantics { contentDescription = "视频封面" },
                    contentAlignment = Alignment.Center,
                ) {
                    if (coverPath != null && !coverFailed) {
                        AsyncImage(
                            model = remember(coverPath) {
                                ImageRequest.Builder(context)
                                    .data(File(coverPath))
                                    .size(720, 400)
                                    .crossfade(true)
                                    .build()
                            },
                            contentDescription = "视频封面图",
                            contentScale = ContentScale.Crop,
                            onError = { coverFailed = true },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = AppIcons.Play,
                                contentDescription = null,
                                tint = AppColors.TextSecondary,
                                modifier = Modifier.size(48.dp),
                            )
                            Spacer(Modifier.height(Spacing.sm))
                            Text(platformLabel, color = AppColors.TextSecondary, style = AppText.Meta, fontWeight = FontWeight.W600)
                        }
                    }
                }
                Spacer(Modifier.height(Spacing.md))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TypeBadge(article.itemType)
                    Spacer(Modifier.width(Spacing.sm))
                    Text(
                        text = platformLabel,
                        color = AppColors.Accent,
                        style = AppText.Badge,
                        fontWeight = FontWeight.W500,
                    )
                    Text(
                        text = " · " + DateFormats.formatDateTime(article.createdAt),
                        color = AppColors.TextMuted,
                        style = AppText.Badge,
                    )
                }
                Spacer(Modifier.height(Spacing.sm))
                Text(
                    text = article.title.ifBlank { "视频" },
                    color = AppColors.TextPrimary,
                    style = AppText.Title,
                )
                Spacer(Modifier.height(Spacing.sm))
                Text(
                    text = article.summary.ifBlank { "暂无视频简介（未抓取到元信息，未伪造内容）。" },
                    color = AppColors.TextSecondary,
                    style = AppText.ReadingBody,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(Spacing.md))
                SurfaceCard(contentPadding = PaddingValues(Spacing.lg)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "观看进度",
                            color = AppColors.TextSecondary,
                            style = AppText.MetaStrong,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = VideoTimePolicy.detailLabel(savedSeconds),
                            color = if (savedSeconds > 0) AppColors.Accent else AppColors.TextMuted,
                            style = AppText.MetaTabular,
                            fontWeight = FontWeight.W600,
                            modifier = Modifier.semantics {
                                contentDescription = "视频观看进度 ${VideoTimePolicy.detailLabel(savedSeconds)}"
                            },
                        )
                    }
                    Spacer(Modifier.height(Spacing.md))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = input,
                            onValueChange = {
                                input = it
                                error = null
                            },
                            label = { Text("看到 MM:SS", style = AppText.Meta) },
                            placeholder = { Text("05:30", style = AppText.Body) },
                            singleLine = true,
                            isError = error != null,
                            shape = RoundedCornerShape(Radius.md),
                            colors = appTextFieldColors(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { saveManual() }),
                            modifier = Modifier
                                .weight(1f)
                                .semantics { contentDescription = "视频进度输入框" },
                        )
                        Spacer(Modifier.width(Spacing.sm))
                        AppButton(
                            label = "保存进度",
                            onClick = { saveManual() },
                            primary = true,
                            height = Sizes.minTouch,
                            modifier = Modifier.widthIn(min = 96.dp),
                        )
                    }
                    if (error != null) {
                        Spacer(Modifier.height(Spacing.sm))
                        Text(error.orEmpty(), color = AppColors.Error, style = AppText.Meta)
                    }
                    Spacer(Modifier.height(Spacing.sm))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        AppButton(
                            label = "+5m",
                            onClick = { addFiveMinutes() },
                            primary = false,
                            tint = AppColors.Accent,
                            height = Sizes.minTouch,
                            modifier = Modifier.weight(1f),
                        )
                        AppButton(
                            label = "填入当前时间",
                            onClick = { fillCurrentTime() },
                            primary = false,
                            tint = AppColors.TextSecondary,
                            height = Sizes.minTouch,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    statusMessage?.let { msg ->
                        Spacer(Modifier.height(Spacing.sm))
                        Text(
                            text = msg,
                            color = if (msg.contains("无效") || msg.contains("未找到")) AppColors.Warning else AppColors.Success,
                            style = AppText.Meta,
                            modifier = Modifier.semantics { contentDescription = "视频状态 $msg" },
                        )
                    }
                    Spacer(Modifier.height(Spacing.sm))
                    Text(
                        text = "「填入当前时间」按跳转到原平台播放后经过的时长估算当前观看位置；也可手动输入 MM:SS 或点 +5m 快进。观看进度保存在本机，跨 App 续看。",
                        color = AppColors.TextMuted,
                        style = AppText.Meta,
                    )
                }
                Spacer(Modifier.height(Spacing.md))
                AppButton(
                    label = "打开原平台播放",
                    onClick = { openExternalPlayer() },
                    primary = true,
                    icon = AppIcons.ChevronRight,
                    height = Sizes.minTouch,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(Spacing.sm))
                Text(
                    text = "将在${platformLabel} App 或浏览器中打开；返回后自动累计观看时长",
                    color = AppColors.TextMuted,
                    style = AppText.Meta,
                )
                Spacer(Modifier.height(Spacing.sm))
                Text(
                    text = "说明：应用仅保存视频链接与公开元信息，不缓存视频文件、不伪造字幕或简介。",
                    color = AppColors.TextMuted,
                    style = AppText.Meta,
                )
            }
        }
    }
}

package com.xinzhishi.app

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.OpenableColumns
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.xinzhishi.app.data.AppDatabase
import com.xinzhishi.app.data.Article
import com.xinzhishi.app.data.ArticleRepository
import com.xinzhishi.app.data.ArticleFilter
import com.xinzhishi.app.data.Folder
import com.xinzhishi.app.data.ItemProgressPolicy
import com.xinzhishi.app.data.LibraryCounts
import com.xinzhishi.app.data.LibraryViewMode
import com.xinzhishi.app.data.MainTab
import com.xinzhishi.app.data.MessageKind
import com.xinzhishi.app.data.ReadingProgressPolicy
import com.xinzhishi.app.data.SwipeActionLayout
import com.xinzhishi.app.data.SwipeRowExpandPolicy
import com.xinzhishi.app.data.SwipeSettlePolicy
import com.xinzhishi.app.data.TagUtils
import com.xinzhishi.app.data.VideoUrlPolicy
import com.xinzhishi.app.data.WeChatParser
import com.xinzhishi.app.ui.Accent
import com.xinzhishi.app.ui.AccentDark
import com.xinzhishi.app.ui.AccentLight
import com.xinzhishi.app.ui.AmbientBackground
import com.xinzhishi.app.ui.AppBottomNavBar
import com.xinzhishi.app.ui.AppBg
import com.xinzhishi.app.ui.AppBottomSheet
import com.xinzhishi.app.ui.AppButton
import com.xinzhishi.app.ui.AppColors
import com.xinzhishi.app.ui.AppDialog
import com.xinzhishi.app.ui.AppEmptyState
import com.xinzhishi.app.ui.AppIcons
import com.xinzhishi.app.ui.AppSnackbarHost
import com.xinzhishi.app.ui.AppSnackbarVisuals
import com.xinzhishi.app.ui.AppText
import com.xinzhishi.app.ui.Border
import com.xinzhishi.app.ui.CardBg
import com.xinzhishi.app.ui.CardBgRead
import com.xinzhishi.app.ui.DateFormats
import com.xinzhishi.app.ui.Danger
import com.xinzhishi.app.ui.DialogPrimaryButton
import com.xinzhishi.app.ui.DialogTextButton
import com.xinzhishi.app.ui.ExportSheet
import com.xinzhishi.app.ui.HairlineDivider
import com.xinzhishi.app.ui.ItemProgressTag
import com.xinzhishi.app.ui.Motion
import com.xinzhishi.app.ui.PeekDrawerOverlay
import com.xinzhishi.app.ui.Radius
import com.xinzhishi.app.ui.ReadingProgressBar
import com.xinzhishi.app.ui.ReadingProgressTag
import com.xinzhishi.app.ui.RecommendTab
import com.xinzhishi.app.ui.RoundIconButton
import com.xinzhishi.app.ui.Sizes
import com.xinzhishi.app.ui.Spacing
import com.xinzhishi.app.ui.StarMapTab
import com.xinzhishi.app.ui.Surface2
import com.xinzhishi.app.ui.TextDim
import com.xinzhishi.app.ui.TextMain
import com.xinzhishi.app.ui.TextSub
import com.xinzhishi.app.ui.TimelineTab
import com.xinzhishi.app.ui.TypeBadge
import com.xinzhishi.app.ui.XinZhiShiTheme
import com.xinzhishi.app.ui.appTextFieldColors
import com.xinzhishi.app.ui.cardSurface
import com.xinzhishi.app.ui.pressScale
import com.xinzhishi.app.ui.shareArticleViaSystem
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    /** 仅 Debug 构建 E2E 调试透传：模拟迟到旧任务（格式 delayMs:seq:percent） */
    private var debugStaleWriteExtra by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        captureDebugExtras(intent)
        setContent {
            XinZhiShiTheme {
                MainScreen(viewModel, debugStaleWriteExtra)
            }
        }
        if (savedInstanceState == null) {
            handleSharedIntent(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureDebugExtras(intent)
        handleSharedIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        com.xinzhishi.app.data.RecommendRefreshCoordinator.onAppStart(applicationContext)
    }

    private fun captureDebugExtras(intent: Intent?) {
        debugStaleWriteExtra = if (BuildConfig.DEBUG) {
            intent?.getStringExtra(ArticleViewActivity.EXTRA_DEBUG_STALE_WRITE)
        } else {
            null
        }
    }

    private fun handleSharedIntent(intent: Intent?) {
        val streamUri = extractSharedStreamUri(intent)
        if (streamUri != null) {
            val name = queryDocumentDisplayName(streamUri)
            if (intent?.action == Intent.ACTION_SEND) {
                intent.removeExtra(Intent.EXTRA_STREAM)
                intent.clipData = null
            }
            viewModel.importDocument(streamUri, name)
            return
        }
        val text = extractSharedText(intent) ?: return
        val referrer = try {
            referrer?.toString().orEmpty()
        } catch (_: Exception) {
            ""
        }
        val fromWeChat = referrer.contains("weixin") || referrer.contains("tencent.mm")
        if (intent?.action == Intent.ACTION_SEND) {
            intent.removeExtra(Intent.EXTRA_TEXT)
            intent.clipData = null
        }
        viewModel.handleSharedText(text, fromWeChat)
    }

    private fun queryDocumentDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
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

    /** 系统分享/打开传入的 PDF / Word 文件 URI（ACTION_SEND EXTRA_STREAM 或 ACTION_VIEW data） */
    private fun extractSharedStreamUri(intent: Intent?): Uri? {
        if (intent == null) return null
        val type = intent.type.orEmpty().lowercase()
        val docMime = type == "application/pdf" ||
            type == "application/msword" ||
            type == "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                if (!docMime) return null
                @Suppress("DEPRECATION")
                val stream = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                stream ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }
            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return null
                val scheme = uri.scheme?.lowercase().orEmpty()
                if (scheme != "content" && scheme != "file") return null
                val name = uri.lastPathSegment.orEmpty().lowercase()
                val looksDoc = docMime || name.endsWith(".pdf") || name.endsWith(".docx") || name.endsWith(".doc")
                if (looksDoc) uri else null
            }
            else -> null
        }
    }

    private fun extractSharedText(intent: Intent?): String? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                val type = intent.type
                if (type == null || type.startsWith("text/")) {
                    val cs = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
                    cs?.toString()
                        ?: intent.getStringExtra(Intent.EXTRA_TEXT)
                        ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
                } else {
                    null
                }
            }
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
        val (text, timestamp) = readClipboardWithTimestamp()
        viewModel.handleClipboardText(text, timestamp)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            val (text, timestamp) = readClipboardWithTimestamp()
            viewModel.handleClipboardText(text, timestamp)
        }
    }

    private fun readClipboardWithTimestamp(): Pair<String?, Long> {
        return try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip ?: return null to 0L
            if (clip.itemCount == 0) return null to 0L
            val text = clip.getItemAt(0).coerceToText(this)?.toString()
            val timestamp = clip.description?.timestamp ?: 0L
            text to timestamp
        } catch (_: Exception) {
            null to 0L
        }
    }
}

private fun getClipboardText(context: Context): String? {
    return try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        clip.getItemAt(0).coerceToText(context)?.toString()
    } catch (_: Exception) {
        null
    }
}

private fun lookupDisplayName(context: Context, uri: Uri): String? {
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

private sealed class FolderAction {
    data object Create : FolderAction()
    data class Rename(val folder: Folder) : FolderAction()
    data class Delete(val folder: Folder) : FolderAction()
}

@Composable
private fun MainScreen(viewModel: MainViewModel, debugStaleWriteExtra: String? = null) {
    val state by viewModel.ui.collectAsState()
    val context = LocalContext.current
    val repo = remember { ArticleRepository(context) }
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()

    var showAddSheet by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showVideoDialog by remember { mutableStateOf(false) }
    var videoUrl by remember { mutableStateOf("") }
    var exportArticle by remember { mutableStateOf<Article?>(null) }
    var exportMulti by remember { mutableStateOf<List<Article>?>(null) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var addUrl by remember { mutableStateOf("") }
    var cardMenu by remember { mutableStateOf<Article?>(null) }
    var quickEditArticle by remember { mutableStateOf<Article?>(null) }
    var moveArticle by remember { mutableStateOf<Article?>(null) }
    var showFolderManager by remember { mutableStateOf(false) }
    var folderAction by remember { mutableStateOf<FolderAction?>(null) }
    var revealedId by remember { mutableStateOf<Long?>(null) }
    var peekArticleId by remember { mutableStateOf<Long?>(null) }
    val supportsRealBlur = remember { Build.VERSION.SDK_INT >= Build.VERSION_CODES.S }

    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importDocument(uri, lookupDisplayName(context, uri))
    }
    val wordPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importDocument(uri, lookupDisplayName(context, uri))
    }

    val message = state.message
    LaunchedEffect(message?.id) {
        val m = message ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            AppSnackbarVisuals(
                message = m.text,
                kind = m.kind,
                actionLabel = m.actionLabel,
            ),
        )
        viewModel.onMessageFinished(m.id, actionPerformed = result == SnackbarResult.ActionPerformed)
    }

    val openAddDialog = {
        val clip = getClipboardText(context)
        addUrl = WeChatParser.normalizeLink(clip ?: "") ?: ""
        showAddDialog = true
    }

    fun openArticle(article: Article) {
        revealedId = null
        viewModel.markRead(article.id)
        val latest = viewModel.ui.value.allArticles.firstOrNull { it.id == article.id }
            ?: viewModel.ui.value.articles.firstOrNull { it.id == article.id }
            ?: article
        val intent = Intent(context, ArticleViewActivity::class.java)
            .putExtra(ArticleViewActivity.EXTRA_ARTICLE_ID, latest.id)
            .putExtra(ArticleViewActivity.EXTRA_URL, latest.url)
            .putExtra(ArticleViewActivity.EXTRA_TITLE, latest.title)
            .putExtra(ArticleViewActivity.EXTRA_ITEM_TYPE, latest.itemType)
        if (BuildConfig.DEBUG && !debugStaleWriteExtra.isNullOrBlank()) {
            intent.putExtra(ArticleViewActivity.EXTRA_DEBUG_STALE_WRITE, debugStaleWriteExtra)
        }
        context.startActivity(intent)
    }

    LaunchedEffect(state.scrollToTopTick) {
        if (state.scrollToTopTick > 0L && state.tab == MainTab.LIBRARY) {
            listState.scrollToItem(0)
        }
    }

    // 搜索/筛选/文件夹切换后收起左滑项并回到列表顶部，避免陈旧展开状态误操作与首条被顶出视野
    LaunchedEffect(state.query, state.selectedFolderId, state.filter, state.tab) {
        revealedId = null
        if (selectionMode) {
            selectionMode = false
            selectedIds = emptySet()
        }
        if (state.tab == MainTab.LIBRARY) listState.scrollToItem(0)
    }

    // 列表内容变化时剔除已不存在的选中项；列表清空则退出多选。
    // id 集合由 ViewModel 维护，key 比较为 Set<Long>，避免每次重组都 map 整个列表。
    LaunchedEffect(selectionMode, state.articleIds) {
        if (!selectionMode) return@LaunchedEffect
        val valid = state.articleIds
        val kept = selectedIds.filter { it in valid }.toSet()
        if (kept != selectedIds) selectedIds = kept
        if (valid.isEmpty()) selectionMode = false
    }

    // 列表首条变化（清空后导入/恢复/删除首条）时复位左滑并回到顶部，避免旧滚动位置隐藏新数据
    LaunchedEffect(state.articles.firstOrNull()?.id) {
        revealedId = null
        if (state.tab == MainTab.LIBRARY) listState.scrollToItem(0)
    }

    // 离开收藏页时收起速览抽屉
    LaunchedEffect(state.tab) {
        if (state.tab != MainTab.LIBRARY) peekArticleId = null
    }

    // 关闭「每日推荐」时若正停留在推荐页，立即回到收藏页，Dock 同步回归 4-tab
    LaunchedEffect(state.recommendationsEnabled, state.tab) {
        if (!state.recommendationsEnabled && state.tab == MainTab.RECOMMEND) {
            viewModel.setTab(MainTab.LIBRARY)
        }
    }

    // 视图模式切换（横条↔卡片）时自动收起已展开的左滑动作区
    LaunchedEffect(state.viewMode) {
        revealedId = null
    }

    val peekOpen = peekArticleId != null
    val blurRadiusPx = with(LocalDensity.current) { 18.dp.toPx() }
    val blurRenderEffect = remember(supportsRealBlur, blurRadiusPx) {
        if (supportsRealBlur) BlurEffect(blurRadiusPx, blurRadiusPx) else null
    }
    Box(Modifier.fillMaxSize()) {
        // 背景层：抽屉打开时 API 31+ 通过 graphicsLayer renderEffect 复用高斯模糊合成层（减少重组/层重建），
        // API 26–30 由抽屉深色半透明磨砂遮罩降级
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    renderEffect = if (peekOpen && supportsRealBlur) blurRenderEffect else null
                },
        ) {
        AmbientBackground()
        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { AppSnackbarHost(snackbarHostState) },
            bottomBar = {
                AppBottomNavBar(
                    selected = state.tab,
                    onSelect = { viewModel.setTab(it) },
                    showRecommendations = state.recommendationsEnabled,
                )
            },
        ) { padding ->
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()),
            ) {
                when (state.tab) {
                    MainTab.LIBRARY -> Column(Modifier.fillMaxSize()) {
                        Header(
                            total = state.counts.total,
                            viewMode = state.viewMode,
                            onToggleView = {
                                revealedId = null
                                viewModel.setViewMode(
                                    if (state.viewMode == LibraryViewMode.LIST) LibraryViewMode.CARD else LibraryViewMode.LIST,
                                )
                            },
                            onPlus = { showAddSheet = true },
                        )
                        SearchBar(
                            query = state.query,
                            onQueryChange = { viewModel.setSearchQuery(it) },
                        )
                        if (state.busyMessage != null) {
                            BusyStrip(text = state.busyMessage.orEmpty())
                        }
                        FilterBar(
                            folders = state.folders,
                            selectedFolderId = state.selectedFolderId,
                            filter = state.filter,
                            counts = state.counts,
                            onSelectView = { folderId, newFilter -> viewModel.setView(folderId, newFilter) },
                           onManageFolders = { showFolderManager = true },
                        )
                        if (selectionMode) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = Spacing.lg, end = Spacing.lg),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "已选 ${selectedIds.size} 篇",
                                    color = AppColors.Accent,
                                    style = AppText.BodyStrong,
                                    modifier = Modifier.semantics { contentDescription = "已选 ${selectedIds.size} 篇" },
                                )
                                Spacer(Modifier.weight(1f))
                                val allSelected = state.articles.isNotEmpty() && state.articles.all { it.id in selectedIds }
                                val allInteraction = remember { MutableInteractionSource() }
                                Box(
                                    modifier = Modifier
                                        .heightIn(min = Sizes.minTouch)
                                        .clip(RoundedCornerShape(Radius.sm))
                                        .clickable(
                                            interactionSource = allInteraction,
                                            indication = ripple(color = AppColors.Primary),
                                            role = Role.Button,
                                            onClick = {
                                                selectedIds = if (allSelected) emptySet() else state.articles.map { it.id }.toSet()
                                            },
                                        )
                                        .padding(horizontal = Spacing.sm),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (allSelected) "取消全选" else "全选当前列表",
                                        color = AppColors.TextSecondary,
                                        style = AppText.Meta,
                                        fontWeight = FontWeight.W500,
                                    )
                                }
                            }
                        }
                        HairlineDivider()
                        Box(Modifier.fillMaxWidth().weight(1f)) {
                            if (state.articles.isEmpty()) {
                                EmptyState(
                                    query = state.query,
                                    filter = state.filter,
                                    onAdd = { showAddSheet = true },
                                    onClearSearch = { viewModel.setSearchQuery("") },
                                    onShowAll = { viewModel.setView(null, ArticleFilter.ALL) },
                                )
                            } else {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(top = 0.dp, bottom = Spacing.lg),
                                ) {
                                    items(state.articles, key = { it.id }) { article ->
                                        SwipeableArticleCard(
                                            article = article,
                                            revealed = revealedId == article.id,
                                            viewMode = state.viewMode,
                                            selectionMode = selectionMode,
                                            selected = article.id in selectedIds,
                                            onToggleSelect = {
                                                selectedIds = if (article.id in selectedIds) selectedIds - article.id else selectedIds + article.id
                                            },
                                            onRevealChange = { open ->
                                                if (open) {
                                                    revealedId = if (selectionMode) null else article.id
                                                } else if (revealedId == article.id) {
                                                    revealedId = null
                                                }
                                            },
                                            onClick = {
                                                if (!selectionMode) {
                                                    val latest = viewModel.ui.value.articles.firstOrNull { it.id == article.id } ?: article
                                                    revealedId = null
                                                    peekArticleId = latest.id
                                                }
                                            },
                                            onLongClick = {
                                                if (!selectionMode) {
                                                    revealedId = null
                                                    cardMenu = viewModel.ui.value.articles.firstOrNull { it.id == article.id } ?: article
                                                }
                                            },
                                            onTagClick = { tag -> viewModel.setSearchQuery(tag) },
                                            onToggleStar = { viewModel.toggleStar(article.id) },
                                            onMove = { moveArticle = viewModel.ui.value.articles.firstOrNull { it.id == article.id } ?: article },
                                            onDelete = { viewModel.deleteArticle(article.id) },
                                        )
                                    }
                                }
                            }
                        }
                        if (selectionMode) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                            ) {
                                AppButton(
                                    label = "导出所选（${selectedIds.size}）",
                                    onClick = {
                                        val targets = state.articles.filter { it.id in selectedIds }
                                        if (targets.isNotEmpty()) {
                                            selectionMode = false
                                            selectedIds = emptySet()
                                            revealedId = null
                                            exportMulti = targets
                                        }
                                    },
                                    primary = true,
                                    enabled = selectedIds.isNotEmpty(),
                                    height = Sizes.minTouch,
                                    modifier = Modifier.weight(1f),
                                )
                                AppButton(
                                    label = "取消",
                                    onClick = {
                                        selectionMode = false
                                        selectedIds = emptySet()
                                        revealedId = null
                                    },
                                    primary = false,
                                    height = Sizes.minTouch,
                                    modifier = Modifier.width(96.dp),
                                )
                            }
                        }
                    }
                    MainTab.TIMELINE -> TimelineTab(
                        allArticles = state.allArticles,
                        onOpenArticle = { openArticle(it) },
                    )
                    MainTab.RECOMMEND -> RecommendTab(
                        repo = repo,
                        onNotify = { text, kind -> viewModel.notify(text, kind) },
                    )
                    MainTab.STARMAP -> StarMapTab(
                        allArticles = state.allArticles,
                        folders = state.folders,
                        repo = repo,
                        onOpenArticle = { openArticle(it) },
                        onNotify = { text, kind -> viewModel.notify(text, kind) },
                    )
                    MainTab.PROFILE -> SettingsContent(onBack = null)
                }
            }
        }
        }
        peekArticleId?.let { peekId ->
            PeekDrawerOverlay(
                items = state.articles,
                initialArticleId = peekId,
                repo = repo,
                realBlurEnabled = supportsRealBlur,
                onCurrentArticleChange = { peekArticleId = it },
                onDismiss = { peekArticleId = null },
                onContinueReading = { article ->
                    val latest = viewModel.ui.value.articles.firstOrNull { it.id == article.id } ?: article
                    peekArticleId = null
                    openArticle(latest)
                },
                onToggleStar = { article -> viewModel.toggleStar(article.id, notify = false) },
                onShare = { article ->
                    peekArticleId = null
                    exportArticle = viewModel.ui.value.articles.firstOrNull { it.id == article.id } ?: article
                },
                onMove = { article ->
                    peekArticleId = null
                    moveArticle = viewModel.ui.value.articles.firstOrNull { it.id == article.id } ?: article
                },
                onToggleRead = { article -> viewModel.toggleRead(article.id, notify = false) },
            )
        }
    }

    if (showAddSheet) {
        AddItemSheet(
            onDismiss = { showAddSheet = false },
            onAddArticle = {
                showAddSheet = false
                openAddDialog()
            },
            onAddVideo = {
                showAddSheet = false
                val clip = getClipboardText(context)
                videoUrl = VideoUrlPolicy.extractFromText(clip) ?: ""
                showVideoDialog = true
            },
            onImportPdf = {
                showAddSheet = false
                try {
                    pdfPicker.launch(arrayOf("application/pdf"))
                } catch (_: Exception) {
                    viewModel.notify("无法打开系统文件选择器", MessageKind.ERROR)
                }
            },
            onImportWord = {
                showAddSheet = false
                try {
                    wordPicker.launch(
                        arrayOf(
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                            "application/msword",
                            "application/zip",
                            "application/octet-stream",
                        ),
                    )
                } catch (_: Exception) {
                    viewModel.notify("无法打开系统文件选择器", MessageKind.ERROR)
                }
            },
        )
    }

    if (showVideoDialog) {
        AddVideoDialog(
            url = videoUrl,
            onUrlChange = { videoUrl = it },
            onPaste = {
                val clip = getClipboardText(context)
                if (!clip.isNullOrBlank()) {
                    videoUrl = VideoUrlPolicy.extractFromText(clip) ?: clip
                }
            },
            onDismiss = { showVideoDialog = false },
            onConfirm = { normalized ->
                showVideoDialog = false
                videoUrl = ""
                viewModel.addVideo(normalized)
            },
        )
    }

    if (showAddDialog) {
        AddArticleDialog(
            url = addUrl,
            onUrlChange = { addUrl = it },
            onPaste = {
                val clip = getClipboardText(context)
                if (!clip.isNullOrBlank()) {
                    addUrl = WeChatParser.normalizeLink(clip) ?: clip
                }
            },
            onDismiss = { showAddDialog = false },
            onConfirm = { normalized ->
                showAddDialog = false
                addUrl = ""
                viewModel.addArticle(normalized)
            },
        )
    }

    cardMenu?.let { menuTarget ->
        val article = state.articles.firstOrNull { it.id == menuTarget.id } ?: menuTarget
        LongPressMenuSheet(
            article = article,
            onDismiss = { cardMenu = null },
            onEdit = {
                cardMenu = null
                quickEditArticle = viewModel.ui.value.articles.firstOrNull { it.id == article.id } ?: article
            },
            onExport = {
                cardMenu = null
                exportArticle = viewModel.ui.value.articles.firstOrNull { it.id == article.id } ?: article
            },
            onMultiSelect = {
                cardMenu = null
                revealedId = null
                peekArticleId = null
                selectedIds = setOf(article.id)
                selectionMode = true
            },
            onToggleStar = {
                cardMenu = null
                viewModel.toggleStar(article.id)
            },
            onToggleRead = {
                cardMenu = null
                viewModel.toggleRead(article.id)
            },
            onMove = {
                cardMenu = null
                moveArticle = viewModel.ui.value.articles.firstOrNull { it.id == article.id } ?: article
            },
            onDelete = {
                cardMenu = null
                viewModel.deleteArticle(article.id)
            },
        )
    }

    exportArticle?.let { target ->
        ExportSheet(
            article = target,
            digest = null,
            repo = repo,
            onDismiss = { exportArticle = null },
            onNotify = { text, kind -> viewModel.notify(text, kind) },
        )
    }

    exportMulti?.let { targets ->
        ExportSheet(
            article = null,
            articles = targets,
            digest = null,
            repo = repo,
            onDismiss = { exportMulti = null },
            onNotify = { text, kind -> viewModel.notify(text, kind) },
        )
    }

    quickEditArticle?.let { article ->
        QuickEditSheet(
            article = article,
            folders = state.folders,
            onDismiss = { quickEditArticle = null },
            onSave = { folderId, summary, tags, onResult ->
                viewModel.updateArticle(article.id, folderId, summary, tags) { ok, err ->
                    if (ok) quickEditArticle = null
                    onResult(ok, err)
                }
            },
        )
    }

    moveArticle?.let { moveTarget ->
        val article = state.articles.firstOrNull { it.id == moveTarget.id } ?: moveTarget
        MoveFolderSheet(
            article = article,
            folders = state.folders,
            onDismiss = { moveArticle = null },
            onMove = { folder ->
                moveArticle = null
                val latestFolder = viewModel.ui.value.folders.firstOrNull { it.id == folder.id } ?: folder
                viewModel.moveArticle(article.id, latestFolder.id, latestFolder.name)
            },
        )
    }

    if (showFolderManager) {
        FolderManagerDialog(
            folders = state.folders,
            onDismiss = { showFolderManager = false },
            onCreate = {
                showFolderManager = false
                folderAction = FolderAction.Create
            },
            onRename = {
                showFolderManager = false
                folderAction = FolderAction.Rename(it)
            },
            onDelete = {
                showFolderManager = false
                folderAction = FolderAction.Delete(it)
            },
        )
    }

    when (val action = folderAction) {
        is FolderAction.Create -> FolderNameDialog(
            title = "新建文件夹",
            initial = "",
            confirmLabel = "创建",
            onDismiss = { folderAction = null },
            onConfirm = {
                folderAction = null
                viewModel.createFolder(it)
            },
        )
        is FolderAction.Rename -> FolderNameDialog(
            title = "重命名文件夹",
            initial = action.folder.name,
            confirmLabel = "保存",
            onDismiss = { folderAction = null },
            onConfirm = {
                folderAction = null
                viewModel.renameFolder(action.folder.id, it)
            },
        )
        is FolderAction.Delete -> AppDialog(
            onDismissRequest = { folderAction = null },
            title = "删除文件夹",
            content = {
                Text(
                    text = "删除文件夹「${action.folder.name}」后，里面的文章会移到「${AppDatabase.DEFAULT_FOLDER_NAME}」。",
                    color = TextSub,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                )
            },
            footer = {
                DialogTextButton("取消", onClick = { folderAction = null })
                Spacer(Modifier.width(Spacing.sm))
                DialogPrimaryButton(
                    label = "删除",
                    danger = true,
                    onClick = {
                        folderAction = null
                        viewModel.deleteFolder(action.folder.id)
                    },
                )
            },
        )
        null -> Unit
    }
}

// ---------------------------------------------------------------------------
// 顶栏 / 搜索 / 筛选
// ---------------------------------------------------------------------------

@Composable
private fun Header(
    total: Int,
    viewMode: LibraryViewMode,
    onToggleView: () -> Unit,
    onPlus: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(Sizes.topBar)
            .padding(start = Spacing.lg, end = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = "收藏",
                style = AppText.Title,
                color = AppColors.TextPrimary,
            )
            Spacer(Modifier.width(Spacing.sm))
            Text(
                text = total.toString(),
                style = AppText.MetaTabular,
                color = AppColors.TextMuted,
                modifier = Modifier.padding(bottom = Spacing.xs),
            )
        }
        RoundIconButton(
            icon = if (viewMode == LibraryViewMode.LIST) AppIcons.CardSquare else AppIcons.RowList,
            contentDescription = if (viewMode == LibraryViewMode.LIST) "切换到卡片视图" else "切换到横条视图",
            onClick = onToggleView,
            containerColor = AppColors.Surface2,
            tint = AppColors.TextSecondary,
            borderColor = AppColors.Hairline,
        )
        Spacer(Modifier.width(Spacing.sm))
        RoundIconButton(
            icon = Icons.Filled.Add,
            contentDescription = "添加",
            onClick = onPlus,
            containerColor = AppColors.Accent,
            tint = AppColors.OnAccent,
            borderColor = AppColors.Accent,
        )
    }
}

@Composable
private fun SearchBar(query: String, onQueryChange: (String) -> Unit) {
    val shape = RoundedCornerShape(Radius.md)
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.lg)
            .height(52.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(Sizes.searchBar)
                .clip(shape)
                .background(AppColors.Surface2)
                .then(if (focused) Modifier.border(1.5.dp, AppColors.Accent, shape) else Modifier)
                .padding(start = Spacing.md, end = if (query.isNotEmpty()) Sizes.minTouch else Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                tint = AppColors.TextMuted,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(Spacing.sm))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(
                        text = "搜索标题、公众号、摘要、标签",
                        color = AppColors.TextMuted,
                        style = AppText.Body,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(color = AppColors.TextPrimary, fontSize = 14.sp, lineHeight = 20.sp),
                    cursorBrush = SolidColor(AppColors.Accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused },
                    decorationBox = { innerTextField -> innerTextField() },
                )
            }
        }
        AnimatedVisibility(
            visible = query.isNotEmpty(),
            enter = fadeIn(tween(Motion.FAST)),
            exit = fadeOut(tween(Motion.FAST)),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            val interaction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .size(Sizes.minTouch)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = interaction,
                        indication = ripple(color = AppColors.TextSecondary),
                        role = Role.Button,
                        onClick = { onQueryChange("") },
                    )
                    .semantics { contentDescription = "清除搜索" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = null,
                    tint = AppColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun BusyStrip(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.lg, vertical = Spacing.xs)
            .clip(RoundedCornerShape(Radius.sm))
            .background(AppColors.Surface2)
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = AppColors.Accent,
        )
        Spacer(Modifier.width(Spacing.sm))
        Text(
            text = text,
            color = AppColors.TextSecondary,
            style = AppText.Meta,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FilterBar(
    folders: List<Folder>,
    selectedFolderId: Long?,
    filter: ArticleFilter,
    counts: LibraryCounts,
    onSelectView: (Long?, ArticleFilter) -> Unit,
    onManageFolders: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val selectedFolder = folders.firstOrNull { it.id == selectedFolderId }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(Sizes.minTouch)
            .padding(horizontal = Spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CountChip(
                label = "全部",
                selected = selectedFolderId == null && filter == ArticleFilter.ALL,
                count = counts.total,
                onClick = { onSelectView(null, ArticleFilter.ALL) },
            )
            CountChip(
                label = "未读",
                selected = selectedFolderId == null && filter == ArticleFilter.UNREAD,
                count = counts.unread,
                onClick = {
                    val next = if (selectedFolderId == null && filter == ArticleFilter.UNREAD) {
                        ArticleFilter.ALL
                    } else {
                        ArticleFilter.UNREAD
                    }
                    onSelectView(null, next)
                },
            )
            CountChip(
                label = "星标",
                selected = selectedFolderId == null && filter == ArticleFilter.STARRED,
                count = counts.starred,
                onClick = {
                    val next = if (selectedFolderId == null && filter == ArticleFilter.STARRED) {
                        ArticleFilter.ALL
                    } else {
                        ArticleFilter.STARRED
                    }
                    onSelectView(null, next)
                },
            )
            Box {
                val folderSelected = selectedFolder != null
                val chipShape = RoundedCornerShape(Radius.full)
                val interaction = remember { MutableInteractionSource() }
                val fg = if (folderSelected) AppColors.OnAccent else AppColors.TextSecondary
                val arrowRotation by animateFloatAsState(
                    targetValue = if (menuExpanded) 180f else 0f,
                    animationSpec = tween(Motion.FAST, easing = Motion.Easing),
                    label = "folderArrow",
                )
                Box(
                    modifier = Modifier
                        .heightIn(min = Sizes.minTouch)
                        .clip(chipShape)
                        .clickable(
                            interactionSource = interaction,
                            indication = ripple(color = fg),
                            role = Role.Button,
                            onClick = { menuExpanded = true },
                        )
                        .semantics { contentDescription = if (folderSelected) "当前文件夹 ${selectedFolder?.name}" else "更多" },
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = Modifier
                            .height(32.dp)
                            .clip(chipShape)
                            .background(if (folderSelected) AppColors.Accent else AppColors.Surface1)
                            .then(if (folderSelected) Modifier else Modifier.border(1.dp, AppColors.Hairline, chipShape))
                            .padding(start = Spacing.md, end = Spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (folderSelected) {
                            Text(
                                text = selectedFolder?.name.orEmpty(),
                                color = fg,
                                style = AppText.MetaStrong,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 88.dp),
                            )
                        } else {
                            Icon(
                                imageVector = AppIcons.Folder,
                                contentDescription = null,
                                tint = fg,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(Spacing.xs))
                            Text(
                                text = "文件夹",
                                color = fg,
                                style = AppText.MetaStrong,
                            )
                        }
                        Spacer(Modifier.width(Spacing.xs))
                        Icon(
                            imageVector = Icons.Filled.KeyboardArrowDown,
                            contentDescription = null,
                            tint = fg,
                            modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = arrowRotation },
                        )
                    }
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    modifier = Modifier.width(224.dp),
                    containerColor = AppColors.Surface1,
                    shape = RoundedCornerShape(Radius.lg),
                    shadowElevation = 8.dp,
                ) {
                    Text(
                        text = "文件夹",
                        color = AppColors.TextMuted,
                        style = AppText.Meta,
                        modifier = Modifier.padding(start = Spacing.lg, top = Spacing.sm, bottom = Spacing.xs),
                    )
                    folders.forEach { folder ->
                        val selected = selectedFolderId == folder.id
                        val count = counts.folderCounts[folder.id] ?: 0
                        DropdownMenuItem(
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = AppIcons.Folder,
                                        contentDescription = null,
                                        tint = if (selected) AppColors.Accent else AppColors.TextSecondary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Spacer(Modifier.width(Spacing.md))
                                    Text(
                                        text = folder.name,
                                        color = if (selected) AppColors.Accent else AppColors.TextPrimary,
                                        style = AppText.Body,
                                        fontWeight = if (selected) FontWeight.W600 else FontWeight.W400,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (count > 0) {
                                        Text(
                                            text = count.toString(),
                                            color = AppColors.TextMuted,
                                            style = AppText.MetaTabular,
                                        )
                                    }
                                    if (selected) {
                                        Spacer(Modifier.width(Spacing.sm))
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = "已选中",
                                            tint = AppColors.Accent,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            },
                            onClick = {
                                menuExpanded = false
                                onSelectView(folder.id, ArticleFilter.ALL)
                            },
                            modifier = Modifier
                                .heightIn(min = Sizes.row)
                                .semantics { contentDescription = "文件夹 ${folder.name}" },
                            contentPadding = PaddingValues(horizontal = Spacing.lg),
                        )
                    }
                    HairlineDivider()
                    DropdownMenuItem(
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = AppIcons.FolderOpen,
                                    contentDescription = null,
                                    tint = AppColors.Accent,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(Spacing.md))
                                Text(
                                    text = "管理文件夹",
                                    color = AppColors.Accent,
                                    style = AppText.Body,
                                    fontWeight = FontWeight.W500,
                                )
                            }
                        },
                        onClick = {
                            menuExpanded = false
                            onManageFolders()
                        },
                        modifier = Modifier
                            .heightIn(min = Sizes.row)
                            .semantics { contentDescription = "管理文件夹" },
                        contentPadding = PaddingValues(horizontal = Spacing.lg),
                    )
                }
            }
        }
    }
}

@Composable
private fun CountChip(
    label: String,
    selected: Boolean,
    count: Int,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(Radius.full)
    val fg by animateColorAsState(
        targetValue = if (selected) AppColors.OnAccent else AppColors.TextSecondary,
        animationSpec = tween(Motion.FAST, easing = Motion.Easing),
        label = "chipFg",
    )
    val countColor by animateColorAsState(
        targetValue = if (selected) AppColors.OnAccent else AppColors.TextMuted,
        animationSpec = tween(Motion.FAST, easing = Motion.Easing),
        label = "chipCount",
    )
    Box(
        modifier = Modifier
            .heightIn(min = Sizes.minTouch)
            .pressScale(interaction, 0.98f)
            .clip(shape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = fg),
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = "$label $count" },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .height(32.dp)
                .clip(shape)
                .background(if (selected) AppColors.Accent else AppColors.Surface1)
                .then(if (selected) Modifier else Modifier.border(1.dp, AppColors.Hairline, shape))
                .padding(horizontal = Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = fg,
                style = AppText.MetaStrong,
                fontWeight = if (selected) FontWeight.W600 else FontWeight.W500,
                maxLines = 1,
            )
            Spacer(Modifier.width(Spacing.xs))
            Text(
                text = count.toString(),
                color = countColor,
                style = AppText.MetaTabular,
                maxLines = 1,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 空状态
// ---------------------------------------------------------------------------

@Composable
private fun EmptyState(
    query: String,
    filter: ArticleFilter,
    onAdd: () -> Unit,
    onClearSearch: () -> Unit,
    onShowAll: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        when {
            query.isNotBlank() -> AppEmptyState(
                icon = Icons.Filled.Search,
                title = "没有找到匹配的文章",
                description = "换个关键词试试，或清空搜索查看全部收藏",
                actionLabel = "清空搜索",
                onAction = onClearSearch,
            )
            filter == ArticleFilter.UNREAD -> AppEmptyState(
                icon = Icons.Filled.CheckCircle,
                title = "没有未读文章",
                description = "所有收藏都读过了，去「全部」看看别的吧",
                actionLabel = "查看全部",
                onAction = onShowAll,
            )
            filter == ArticleFilter.STARRED -> AppEmptyState(
                icon = Icons.Filled.Star,
                title = "还没有星标文章",
                description = "左滑卡片点「星标」，重要文章就不会丢",
                actionLabel = "查看全部",
                onAction = onShowAll,
            )
            else -> AppEmptyState(
                icon = AppIcons.Link,
                title = "还没有收藏",
                description = "从微信复制公众号链接，粘贴这里就能自动收藏；也可以在微信里直接分享链接",
                actionLabel = "粘贴链接收藏",
                onAction = onAdd,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 卡片 + 左滑快捷操作（v3.2.0：固定 68dp 行高 + 统一横向 3 按钮动作区）
// ---------------------------------------------------------------------------

@Composable
private fun SwipeableArticleCard(
    article: Article,
    revealed: Boolean,
    viewMode: LibraryViewMode,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onRevealChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onTagClick: (String) -> Unit,
    onToggleStar: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    val density = LocalDensity.current
    val densityValue = density.density.coerceAtLeast(0.01f)
    val latestDensityValue by rememberUpdatedState(densityValue)
    val actionWidthDp = SwipeActionLayout.widthDp(viewMode)
    val revealWidth = actionWidthDp.dp
    val revealPx = with(density) { revealWidth.toPx() }
    val view = LocalView.current
    var offset by remember(article.id) { mutableFloatStateOf(0f) }
    var dragging by remember(article.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var animJob by remember(article.id) { mutableStateOf<Job?>(null) }
    var settleTarget by remember(article.id) { mutableFloatStateOf(Float.NaN) }
    val actionsVisible by remember(article.id) { derivedStateOf { offset < -2f } }

    val latestRevealed by rememberUpdatedState(revealed)
    val latestRevealPx by rememberUpdatedState(revealPx)
    val latestActionWidthDp by rememberUpdatedState(actionWidthDp)
    val latestOnRevealChange by rememberUpdatedState(onRevealChange)

    fun settle(target: Float, velocityPxPerSec: Float = 0f) {
        val clampedTarget = target.coerceIn(-latestRevealPx.coerceAtLeast(1f), 0f)
        if (animJob?.isActive == true && !settleTarget.isNaN() &&
            abs(settleTarget - clampedTarget) < 0.5f && abs(offset - clampedTarget) > 0.5f
        ) {
            return
        }
        animJob?.cancel()
        settleTarget = clampedTarget
        if (abs(offset - clampedTarget) < 0.5f) {
            offset = clampedTarget
            animJob = null
            settleTarget = Float.NaN
            return
        }
        val opening = clampedTarget < 0f
        val speedDpPerSec = abs(velocityPxPerSec) / latestDensityValue
        val spec: AnimationSpec<Float> = when {
            speedDpPerSec > 800f -> spring(dampingRatio = 0.64f, stiffness = Spring.StiffnessMedium)
            speedDpPerSec > SwipeSettlePolicy.VELOCITY_THRESHOLD_DP_PER_SEC ->
                spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessLow)
            opening -> tween(durationMillis = 220, easing = Motion.Easing)
            else -> tween(durationMillis = Motion.EXIT, easing = Motion.Easing)
        }
        val job = scope.launch {
            animate(
                initialValue = offset,
                targetValue = clampedTarget,
                animationSpec = spec,
            ) { value, _ ->
                offset = value.coerceIn(-latestRevealPx.coerceAtLeast(1f), 0f)
            }
            if (!settleTarget.isNaN() && abs(settleTarget - clampedTarget) < 0.5f) {
                offset = clampedTarget
                animJob = null
                settleTarget = Float.NaN
            }
        }
        animJob = job
    }

    // 父状态变化（点击空白收起/其他行展开/外部复位）时平滑吸附；手势拖动中不打断
    LaunchedEffect(revealed, revealPx, selectionMode) {
        if (selectionMode) {
            animJob?.cancel()
            animJob = null
            settleTarget = Float.NaN
            dragging = false
            offset = 0f
        } else if (!dragging) {
            settle(if (revealed) -revealPx else 0f, 0f)
        }
    }

    LaunchedEffect(viewMode) {
        if (!dragging) {
            animJob?.cancel()
            animJob = null
            settleTarget = Float.NaN
            offset = 0f
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (viewMode == LibraryViewMode.LIST) Modifier
                else Modifier.padding(horizontal = Spacing.lg).padding(bottom = Spacing.sm),
            )
            .height(IntrinsicSize.Min),
    ) {
        if (actionsVisible) {
            val closeThenAction: (() -> Unit) -> Unit = { action ->
                onRevealChange(false)
                settle(0f, 0f)
                action()
            }
            Row(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(revealWidth)
                    .graphicsLayer {
                        alpha = (abs(offset) / revealPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    }
                    .padding(horizontal = SwipeRowExpandPolicy.ACTION_HORIZONTAL_PADDING_DP.dp),
                horizontalArrangement = Arrangement.spacedBy(SwipeRowExpandPolicy.ACTION_GAP_DP.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SwipeActionButton(
                    label = if (article.isStarred) "已星标" else "星标",
                    icon = if (article.isStarred) Icons.Filled.Star else AppIcons.StarOutline,
                    tint = AppColors.Accent,
                    container = AppColors.Accent.copy(alpha = 0.12f),
                    description = "快捷星标",
                    onClick = { closeThenAction(onToggleStar) },
                    modifier = Modifier
                        .weight(1f)
                        .height(SwipeRowExpandPolicy.ACTION_BUTTON_HEIGHT_DP.dp),
                )
                SwipeActionButton(
                    label = "移动",
                    icon = AppIcons.Folder,
                    tint = AppColors.TextSecondary,
                    container = AppColors.Surface2,
                    description = "快捷移动",
                    onClick = { closeThenAction(onMove) },
                    modifier = Modifier
                        .weight(1f)
                        .height(SwipeRowExpandPolicy.ACTION_BUTTON_HEIGHT_DP.dp),
                )
                SwipeActionButton(
                    label = "删除",
                    icon = Icons.Filled.Delete,
                    tint = AppColors.Error,
                    container = AppColors.Error.copy(alpha = 0.12f),
                    description = "快捷删除",
                    onClick = { closeThenAction(onDelete) },
                    modifier = Modifier
                        .weight(1f)
                        .height(SwipeRowExpandPolicy.ACTION_BUTTON_HEIGHT_DP.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (viewMode == LibraryViewMode.LIST) Modifier.fillMaxHeight() else Modifier)
                .offset { IntOffset(offset.toInt(), 0) }
                .pointerInput(article.id, selectionMode) {
                    if (selectionMode) return@pointerInput
                    val samples = ArrayDeque<Pair<Long, Float>>()

                    fun finishDrag(velocityPxPerSec: Float, cancelled: Boolean) {
                        dragging = false
                        val widthPx = latestRevealPx.coerceAtLeast(0f)
                        val currentDensity = latestDensityValue
                        val offsetDp = offset / currentDensity
                        val velocityDp = velocityPxPerSec / currentDensity
                        val decision = SwipeSettlePolicy.decide(
                            offsetDp = offsetDp,
                            actionWidthDp = latestActionWidthDp,
                            velocityDpPerSec = velocityDp,
                            cancelled = cancelled,
                        )
                        latestOnRevealChange(decision.open)
                        settle(if (decision.open) -widthPx else 0f, velocityPxPerSec)
                    }

                    try {
                        detectHorizontalDragGestures(
                            onDragStart = {
                                dragging = true
                                animJob?.cancel()
                                animJob = null
                                settleTarget = Float.NaN
                                samples.clear()
                                samples.addLast(SystemClock.uptimeMillis() to offset)
                            },
                            onDragCancel = { finishDrag(0f, cancelled = true) },
                            onDragEnd = {
                                val endTime = SystemClock.uptimeMillis()
                                var reference: Pair<Long, Float>? = null
                                for (sample in samples) {
                                    if (endTime - sample.first <= 120L) {
                                        reference = sample
                                        break
                                    }
                                }
                                val velocityPx = if (reference != null) {
                                    val dtMs = (endTime - reference.first).coerceAtLeast(1L)
                                    (offset - reference.second) / (dtMs / 1000f)
                                } else {
                                    0f
                                }
                                finishDrag(velocityPx, cancelled = false)
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                offset = (offset + dragAmount).coerceIn(-latestRevealPx, 0f)
                                samples.addLast(change.uptimeMillis to offset)
                                while (samples.size > 8) samples.removeFirst()
                            },
                        )
                    } finally {
                        if (dragging) {
                            dragging = false
                            val open = latestRevealed
                            val target = if (open) -latestRevealPx.coerceAtLeast(0f) else 0f
                            latestOnRevealChange(open)
                            offset = target
                            settle(target, 0f)
                        }
                    }
                },
        ) {
            val handleClick = {
                if (selectionMode) {
                    onToggleSelect()
                } else if (offset < -2f || dragging) {
                    onRevealChange(false)
                    settle(0f, 0f)
                } else {
                    onClick()
                }
            }
            val handleLongClick = {
                if (selectionMode) {
                    onToggleSelect()
                } else if (offset < -2f || dragging) {
                    onRevealChange(false)
                    settle(0f, 0f)
                } else {
                    onLongClick()
                }
            }
            if (viewMode == LibraryViewMode.LIST) {
                ArticleRow(
                    article = article,
                    onClick = handleClick,
                    onLongClick = handleLongClick,
                    selectionMode = selectionMode,
                    selected = selected,
                )
            } else {
                ArticleCard(
                    article = article,
                    onClick = handleClick,
                    onLongClick = handleLongClick,
                    onTagClick = onTagClick,
                    selectionMode = selectionMode,
                    selected = selected,
                )
            }
        }
    }
}

/** 左滑动作按钮：60x60dp（>= 48dp 触控），实色语义底 + 11sp 文案。 */
@Composable
private fun SwipeActionButton(
    label: String,
    icon: ImageVector,
    tint: Color,
    container: Color,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(Radius.sm)
    Column(
        modifier = modifier
            .pressScale(interaction, 0.98f)
            .clip(shape)
            .background(container)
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
        Spacer(Modifier.height(Spacing.xs))
        Text(
            text = label,
            color = tint,
            style = AppText.Badge,
            fontWeight = FontWeight.W500,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArticleCard(
    article: Article,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onTagClick: (String) -> Unit,
    selectionMode: Boolean = false,
    selected: Boolean = false,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(Radius.lg)
    val cardFill = when {
        selected -> AppColors.Highlight
        article.isRead -> AppColors.CardRead
        else -> AppColors.Surface1
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .cardSurface(shape = shape, fill = cardFill, borderColor = AppColors.Hairline)
            .then(if (selected) Modifier.border(1.5.dp, AppColors.Accent, shape) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = Spacing.md),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f)) {
                val sourceText = ItemProgressPolicy.sourceLabel(article)
                val firstTag = article.tags.firstOrNull()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (selectionMode) {
                        SelectionCheckCircle(selected = selected)
                        Spacer(Modifier.width(Spacing.sm))
                    }
                    if (!article.isRead) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(AppColors.Accent),
                        )
                        Spacer(Modifier.width(Spacing.xs))
                    }
                    TypeBadge(article.itemType)
                    if (article.isStarred) {
                        Spacer(Modifier.width(Spacing.xs))
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = "已加星标",
                            tint = AppColors.Accent,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                Spacer(Modifier.height(Spacing.xs))
                Text(
                    text = article.title.ifBlank { ItemProgressPolicy.titleFallback(article) },
                    color = if (article.isRead) AppColors.TextSecondary else AppColors.TextPrimary,
                    style = AppText.BodyStrong,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = if (article.isRead) FontWeight.W400 else FontWeight.W600,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(Spacing.xs))
                Text(
                    text = article.summary.ifBlank {
                        if (article.itemTypeEnum == com.xinzhishi.app.data.ItemType.ARTICLE) "打开原文查看全文" else "点击查看详情"
                    },
                    color = if (article.isRead) AppColors.TextMuted else AppColors.TextSecondary,
                    style = AppText.Body,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(Spacing.sm))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val metaText = buildString {
                        append(sourceText)
                        if (!firstTag.isNullOrBlank()) {
                            val tagLabel = if (firstTag.length <= 8) firstTag else "${firstTag.take(4)}…${firstTag.takeLast(3)}"
                            append(" · #")
                            append(tagLabel)
                        }
                    }
                    Text(
                        text = metaText,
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
            val coverPath = article.coverPath?.takeIf { it.isNotBlank() }
            var coverFailed by remember(article.id, coverPath) { mutableStateOf(false) }
            // 无封面不占位（纯文本卡）；有封面时保持 96×72 缩略图布局
            if (coverPath != null && !coverFailed) {
                Spacer(Modifier.width(Spacing.md))
                val coverShape = RoundedCornerShape(Radius.md)
                Box(
                    modifier = Modifier
                        .width(96.dp)
                        .height(72.dp)
                        .clip(coverShape)
                        .background(AppColors.Surface2)
                        .border(1.dp, AppColors.Hairline, coverShape),
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = remember(coverPath) {
                            ImageRequest.Builder(context)
                                .data(File(coverPath))
                                .size(288, 216)
                                .crossfade(true)
                                .build()
                        },
                        contentDescription = "封面",
                        contentScale = ContentScale.Crop,
                        onError = { coverFailed = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

/**
 * 阅读器式扁平行（v3.2.1）：
 * - 最小 68dp（1.5× 字号时弹性增高、标题可 2 行），无圆角描边卡片墙；
 * - 未读 = accent 圆点 + W600 主色标题；已读 = W400 次色标题 + 极浅底色 + 0.5dp 分隔线；
 * - 保留 48dp+ 行点击热区与左滑三操作。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArticleRow(
    article: Article,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    selectionMode: Boolean = false,
    selected: Boolean = false,
) {
    val largeFont = LocalDensity.current.fontScale > 1.15f
    val source = ItemProgressPolicy.sourceLabel(article)
    val firstTag = article.tags.firstOrNull()
    val metaText = buildString {
        append(source)
        if (!firstTag.isNullOrBlank()) {
            val tagLabel = if (firstTag.length <= 8) firstTag else "${firstTag.take(4)}…${firstTag.takeLast(3)}"
            append(" · #")
            append(tagLabel)
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .heightIn(min = Sizes.listRowHeight)
            .background(
                when {
                    selected -> AppColors.Highlight
                    article.isRead -> AppColors.CardRead
                    else -> AppColors.Background
                },
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .heightIn(min = Sizes.listRowHeight)
                .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selectionMode) {
                SelectionCheckCircle(selected = selected)
                Spacer(Modifier.width(Spacing.sm))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!article.isRead) {
                        Box(
                            modifier = Modifier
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
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        fontWeight = if (article.isRead) FontWeight.W400 else FontWeight.W600,
                        maxLines = if (largeFont) 2 else 1,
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
                Spacer(Modifier.height(Spacing.xs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = metaText,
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
        HairlineDivider(
            modifier = Modifier.align(Alignment.BottomStart),
        )
    }
}

@Composable
private fun SelectionCheckCircle(
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(if (selected) AppColors.Accent else Color.Transparent)
            .border(1.5.dp, if (selected) AppColors.Accent else AppColors.ControlBorder, CircleShape)
            .semantics { contentDescription = if (selected) "已选中" else "未选中" },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = AppColors.OnAccent,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 长按菜单 / 底部选择 / 快速编辑
// ---------------------------------------------------------------------------

@Composable
private fun SheetActionRow(
    label: String,
    icon: ImageVector? = null,
    tint: Color = TextMain,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(Sizes.row)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = tint),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (danger) Danger else tint,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(Spacing.md))
        } else {
            Spacer(Modifier.width(Spacing.xxl))
        }
        Text(
            text = label,
            color = if (danger) Danger else tint,
            fontSize = 14.sp,
            fontWeight = FontWeight.W500,
        )
    }
}

@Composable
private fun LongPressMenuSheet(
    article: Article,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onExport: () -> Unit,
    onMultiSelect: () -> Unit,
    onToggleStar: () -> Unit,
    onToggleRead: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text(
                text = article.title.ifBlank { "微信公众号文章" },
                style = AppText.Section,
                color = TextMain,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = "${article.account.ifBlank { "mp.weixin.qq.com" }} · ${relativeTime(article.publishTime ?: article.createdAt)}",
                color = TextDim,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(Spacing.sm))
        }
        HorizontalDivider(thickness = 1.dp, color = Border.copy(alpha = 0.6f))
        SheetActionRow(label = "快速编辑", icon = AppIcons.Edit, tint = AppColors.PrimaryLight, onClick = onEdit)
        SheetActionRow(label = "导出 / 分享", icon = AppIcons.Share, tint = AppColors.PrimaryLight, onClick = onExport)
        SheetActionRow(label = "多选导出", icon = Icons.Filled.CheckCircle, tint = Accent, onClick = onMultiSelect)
        SheetActionRow(
            label = if (article.isStarred) "取消星标" else "设为星标",
            icon = Icons.Filled.Star,
            tint = Accent,
            onClick = onToggleStar,
        )
        SheetActionRow(
            label = if (article.isRead) "标为未读" else "标为已读",
            icon = Icons.Filled.CheckCircle,
            tint = TextSub,
            onClick = onToggleRead,
        )
        SheetActionRow(label = "移动到文件夹", icon = AppIcons.Folder, tint = TextSub, onClick = onMove)
        SheetActionRow(label = "删除文章", icon = Icons.Filled.Delete, danger = true, onClick = onDelete)
        HorizontalDivider(thickness = 1.dp, color = Border.copy(alpha = 0.6f))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Text("取消", color = TextSub, fontSize = 14.sp, fontWeight = FontWeight.W500)
        }
    }
}

@Composable
private fun MoveFolderSheet(
    article: Article,
    folders: List<Folder>,
    onDismiss: () -> Unit,
    onMove: (Folder) -> Unit,
) {
    AppBottomSheet(onDismissRequest = onDismiss) {
        Text(
            text = "移动到文件夹",
            style = AppText.Title,
            color = TextMain,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = Spacing.sm),
        )
        HorizontalDivider(thickness = 1.dp, color = Border.copy(alpha = 0.6f))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            folders.forEach { folder ->
                val current = folder.id == article.folderId
                val interaction = remember(folder.id) { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Sizes.row)
                        .clickable(
                            interactionSource = interaction,
                            indication = ripple(color = if (current) Accent else TextMain),
                            enabled = !current,
                            role = Role.Button,
                            onClick = { onMove(folder) },
                        )
                        .semantics { contentDescription = "移到 ${folder.name}" }
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = AppIcons.Folder,
                        contentDescription = null,
                        tint = if (current) Accent else TextSub,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(Spacing.md))
                    Text(
                        text = folder.name,
                        color = if (current) Accent else TextMain,
                        fontSize = 14.sp,
                        fontWeight = if (current) FontWeight.W600 else FontWeight.W400,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (current) {
                        Text("当前", color = TextDim, fontSize = 12.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(Spacing.sm))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickEditSheet(
    article: Article,
    folders: List<Folder>,
    onDismiss: () -> Unit,
    onSave: (folderId: Long, summary: String, tags: List<String>, onResult: (Boolean, String?) -> Unit) -> Unit,
) {
    var folderId by remember(article.id) { mutableStateOf(article.folderId) }
    var tags by remember(article.id) { mutableStateOf(article.tags) }
    var summary by remember(article.id) { mutableStateOf(article.summary) }
    var tagInput by remember(article.id) { mutableStateOf("") }
    var tagError by remember(article.id) { mutableStateOf<String?>(null) }
    var saveError by remember(article.id) { mutableStateOf<String?>(null) }
    var saving by remember(article.id) { mutableStateOf(false) }

    fun addTag() {
        if (saving) return
        val result = TagUtils.addTag(tags, tagInput)
        if (result.error != null) {
            tagError = result.error
            return
        }
        if (result.added) {
            tags = result.tags
            tagInput = ""
        } else if (tagInput.isNotEmpty()) {
            // 空输入/只有 # 的输入直接忽略
            tagInput = ""
        }
        tagError = null
        saveError = null
    }

    fun submit() {
        if (saving) return
        // 保存时一并处理输入框里尚未点「添加」的待输入标签，避免静默丢失
        val prepared = TagUtils.prepareSave(tags, tagInput)
        if (prepared.error != null) {
            tagError = prepared.error
            return
        }
        tagError = null
        saveError = null
        if (prepared.added) tags = prepared.tags
        tagInput = ""
        saving = true
        onSave(folderId, summary.trim(), prepared.tags) { ok, err ->
            saving = false
            if (!ok) saveError = err ?: "保存失败，请重试"
        }
    }

    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text("编辑卡片", style = AppText.Title, color = TextMain)
            Spacer(Modifier.height(2.dp))
            Text(
                text = article.title.ifBlank { "微信公众号文章" },
                color = TextSub,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(Spacing.sm))
        }
        HorizontalDivider(thickness = 1.dp, color = Border.copy(alpha = 0.6f))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = Spacing.md),
        ) {
            SectionLabel("所属文件夹")
            Spacer(Modifier.height(Spacing.sm))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                folders.forEach { folder ->
                    val selected = folder.id == folderId
                    val bg by animateColorAsState(
                        targetValue = if (selected) AppColors.Primary else AppColors.Surface2,
                        animationSpec = tween(Motion.FAST),
                        label = "editFolderBg",
                    )
                    val fg by animateColorAsState(
                        targetValue = if (selected) AppColors.OnPrimary else AppColors.Gray400,
                        animationSpec = tween(Motion.FAST),
                        label = "editFolderFg",
                    )
                    Row(
                        modifier = Modifier
                            .height(32.dp)
                            .clip(RoundedCornerShape(Radius.chip))
                            .background(bg)
                            .clickable { folderId = folder.id }
                            .semantics { contentDescription = "编辑文件夹 ${folder.name}" }
                            .padding(horizontal = Spacing.md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (selected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                tint = fg,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(Spacing.xs))
                        }
                        Text(
                            text = folder.name,
                            color = fg,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.W600 else FontWeight.W400,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.height(Spacing.lg))
            SectionLabel("标签")
            Spacer(Modifier.height(Spacing.sm))
            if (tags.isEmpty()) {
                Text("还没有标签，添加一个更容易检索", color = TextDim, fontSize = 12.sp)
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    tags.forEach { tag ->
                        Row(
                            modifier = Modifier
                                .height(32.dp)
                                .clip(RoundedCornerShape(Radius.chip))
                                .background(Accent.copy(alpha = 0.12f))
                                .padding(start = Spacing.md, end = Spacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "#$tag",
                                color = Accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.W500,
                            )
                            Spacer(Modifier.width(Spacing.xs))
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        tags = TagUtils.removeTag(tags, tag)
                                        tagError = null
                                        saveError = null
                                    }
                                    .semantics { contentDescription = "删除标签 $tag" },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = null,
                                    tint = Accent,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(Spacing.sm))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = tagInput,
                    onValueChange = {
                        tagInput = it
                        tagError = null
                        saveError = null
                    },
                    placeholder = { Text("输入标签，如 锂硫电池", style = AppText.Body) },
                    singleLine = true,
                    shape = RoundedCornerShape(Radius.control),
                    colors = appTextFieldColors(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { addTag() }),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(Spacing.sm))
                AppButton(
                    label = "添加",
                    onClick = { addTag() },
                    primary = false,
                    tint = Accent,
                    modifier = Modifier.widthIn(min = 64.dp),
                )
            }
            if (tagError != null) {
                Spacer(Modifier.height(Spacing.xs))
                Text(tagError.orEmpty(), color = Danger, fontSize = 12.sp)
            }
            Spacer(Modifier.height(Spacing.lg))
            SectionLabel("摘要")
            Spacer(Modifier.height(Spacing.sm))
            OutlinedTextField(
                value = summary,
                onValueChange = { summary = it },
                placeholder = { Text("写一句摘要…", style = AppText.Body) },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(Radius.control),
                colors = appTextFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        HorizontalDivider(thickness = 1.dp, color = Border.copy(alpha = 0.6f))
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = Spacing.md)) {
            if (saveError != null) {
                Text(saveError.orEmpty(), color = Danger, fontSize = 12.sp, lineHeight = 17.sp)
                Spacer(Modifier.height(Spacing.sm))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppButton(
                    label = "取消",
                    onClick = onDismiss,
                    primary = false,
                    enabled = !saving,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(Spacing.md))
                AppButton(
                    label = "保存修改",
                    onClick = { submit() },
                    primary = true,
                    icon = Icons.Filled.Check,
                    loading = saving,
                    enabled = !saving,
                    modifier = Modifier.weight(1.6f),
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        color = TextSub,
        style = AppText.Meta,
    )
}

// ---------------------------------------------------------------------------
// 对话框
// ---------------------------------------------------------------------------

@Composable
private fun AddItemSheet(
    onDismiss: () -> Unit,
    onAddArticle: () -> Unit,
    onAddVideo: () -> Unit,
    onImportPdf: () -> Unit,
    onImportWord: () -> Unit,
) {
    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg2).padding(bottom = Spacing.md)) {
            Text("添加资料", style = AppText.Title, color = TextMain)
            Spacer(Modifier.height(2.dp))
            Text(
                "收藏链接或导入本地文档：公众号文章 / 视频链接 / PDF / Word 统一管理",
                color = TextSub,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(Spacing.sm))
            HorizontalDivider(thickness = 1.dp, color = Border.copy(alpha = 0.6f))
            Spacer(Modifier.height(4.dp))
            AddItemRow(
                title = "收藏公众号文章",
                subtitle = "粘贴或分享 mp.weixin.qq.com 链接",
                icon = AppIcons.Article,
                tint = AppColors.PrimaryLight,
                onClick = onAddArticle,
            )
            AddItemRow(
                title = "收藏视频链接",
                subtitle = "B 站 / YouTube / 微信视频 / 抖音等，记录观看进度",
                icon = AppIcons.Share,
                tint = AppColors.Purple,
                onClick = onAddVideo,
            )
            AddItemRow(
                title = "导入 PDF 文档",
                subtitle = "从系统文件选择器选择 .pdf，原生轻量阅读",
                icon = AppIcons.Article,
                tint = AppColors.Warning,
                onClick = onImportPdf,
            )
            AddItemRow(
                title = "导入 Word 文档",
                subtitle = ".docx 本地解析排版；.doc 可用其他应用打开",
                icon = AppIcons.Article,
                tint = AppColors.ArticleBlue,
                onClick = onImportWord,
            )
            Spacer(Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Text("取消", color = TextSub, fontSize = 14.sp, fontWeight = FontWeight.W500)
            }
        }
    }
}

@Composable
private fun AddItemRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(62.dp)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = tint),
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = title }
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = AppColors.Gray50, fontSize = 14.sp, fontWeight = FontWeight.W600)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = AppColors.Gray400, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(AppIcons.ChevronRight, contentDescription = null, tint = AppColors.Gray500, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun AddVideoDialog(
    url: String,
    onUrlChange: (String) -> Unit,
    onPaste: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var error by remember { mutableStateOf<String?>(null) }
    AppDialog(
        onDismissRequest = onDismiss,
        title = "收藏视频链接",
        content = {
            OutlinedTextField(
                value = url,
                onValueChange = {
                    onUrlChange(it)
                    error = null
                },
                label = { Text("视频链接") },
                placeholder = { Text("https://www.bilibili.com/video/...", style = AppText.Body) },
                maxLines = 4,
                isError = error != null,
                shape = RoundedCornerShape(Radius.control),
                colors = appTextFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
            if (error != null) {
                Spacer(Modifier.height(Spacing.sm))
                Text(error.orEmpty(), color = Danger, fontSize = 12.sp, lineHeight = 17.sp)
            }
            Spacer(Modifier.height(Spacing.sm))
            val pasteInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(Radius.control))
                    .heightIn(min = Sizes.minTouch)
                    .clickable(
                        interactionSource = pasteInteraction,
                        indication = ripple(color = Accent),
                        role = Role.Button,
                        onClick = {
                            onPaste()
                            error = null
                        },
                    )
                    .padding(horizontal = Spacing.sm, vertical = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AppIcons.Link, contentDescription = null, tint = Accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(Spacing.xs))
                Text("粘贴剪贴板", color = Accent, style = AppText.Body, fontWeight = FontWeight.W500)
            }
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = "支持 B 站 / YouTube / 微信视频 / 抖音 / 西瓜视频 / 腾讯视频 / 快手 / Vimeo 等常见视频平台。抓不到元信息时会如实降级保存链接，不伪造标题或简介。",
                color = AppColors.Gray400,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
        },
        footer = {
            DialogTextButton("取消", onClick = onDismiss)
            Spacer(Modifier.width(Spacing.sm))
            DialogPrimaryButton(
                label = "收藏",
                onClick = {
                    val normalized = VideoUrlPolicy.normalizeLink(url)
                    if (normalized == null) {
                        error = "请输入受支持的视频平台链接（B 站 / YouTube / 微信视频 / 抖音等）"
                    } else {
                        error = null
                        onConfirm(normalized)
                    }
                },
            )
        },
    )
}

@Composable
private fun AddArticleDialog(
    url: String,
    onUrlChange: (String) -> Unit,
    onPaste: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var error by remember { mutableStateOf<String?>(null) }
    AppDialog(
        onDismissRequest = onDismiss,
        title = "收藏公众号文章",
        content = {
            OutlinedTextField(
                value = url,
                onValueChange = {
                    onUrlChange(it)
                    error = null
                },
                label = { Text("文章链接") },
                placeholder = { Text("https://mp.weixin.qq.com/s/...", style = AppText.Body) },
                maxLines = 4,
                isError = error != null,
                shape = RoundedCornerShape(Radius.control),
                colors = appTextFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
            if (error != null) {
                Spacer(Modifier.height(Spacing.sm))
                Text(error.orEmpty(), color = Danger, fontSize = 12.sp, lineHeight = 17.sp)
            }
            Spacer(Modifier.height(Spacing.sm))
            val pasteInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(Radius.control))
                    .heightIn(min = Sizes.minTouch)
                    .clickable(
                        interactionSource = pasteInteraction,
                        indication = ripple(color = Accent),
                        role = Role.Button,
                        onClick = {
                            onPaste()
                            error = null
                        },
                    )
                    .padding(horizontal = Spacing.sm, vertical = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = AppIcons.Link,
                    contentDescription = null,
                    tint = Accent,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(Spacing.xs))
                Text("粘贴剪贴板", color = Accent, style = AppText.Body, fontWeight = FontWeight.W500)
            }
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = "微信文章右上角「…」→ 复制链接后回到这里会自动识别；也可以在系统分享面板选择「微信公众号科研・收藏」直接收藏。",
                color = AppColors.Gray400,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
        },
        footer = {
            DialogTextButton("取消", onClick = onDismiss)
            Spacer(Modifier.width(Spacing.sm))
            DialogPrimaryButton(
                label = "收藏",
                onClick = {
                    val normalized = WeChatParser.normalizeLink(url)
                    if (normalized == null) {
                        error = "请输入 mp.weixin.qq.com 的公众号文章链接"
                    } else {
                        error = null
                        onConfirm(normalized)
                    }
                },
            )
        },
    )
}

@Composable
private fun FolderManagerDialog(
    folders: List<Folder>,
    onDismiss: () -> Unit,
    onCreate: () -> Unit,
    onRename: (Folder) -> Unit,
    onDelete: (Folder) -> Unit,
) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = "文件夹管理",
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                folders.forEach { folder ->
                    Row(
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = AppIcons.Folder,
                            contentDescription = null,
                            tint = if (folder.name == AppDatabase.DEFAULT_FOLDER_NAME) Accent else TextSub,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(Spacing.sm))
                        Text(
                            text = folder.name,
                            color = TextMain,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (folder.name == AppDatabase.DEFAULT_FOLDER_NAME) {
                            Text("默认", color = TextDim, fontSize = 12.sp)
                        } else {
                            FolderRowAction("重命名", Accent) { onRename(folder) }
                            FolderRowAction("删除", Danger) { onDelete(folder) }
                        }
                    }
                }
            }
        },
        footer = {
            DialogTextButton("关闭", onClick = onDismiss)
            Spacer(Modifier.weight(1f))
            DialogTextButton("新建文件夹", onClick = onCreate, color = Accent)
        },
    )
}

@Composable
private fun FolderRowAction(label: String, color: Color, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .heightIn(min = Sizes.minTouch)
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = color),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = Spacing.sm),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = color, fontSize = 12.sp, fontWeight = FontWeight.W500)
    }
}

@Composable
private fun FolderNameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(initial) { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    AppDialog(
        onDismissRequest = onDismiss,
        title = title,
        content = {
            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    error = null
                },
                label = { Text("文件夹名称") },
                singleLine = true,
                isError = error != null,
                shape = RoundedCornerShape(Radius.control),
                colors = appTextFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
            if (error != null) {
                Spacer(Modifier.height(Spacing.sm))
                Text(error.orEmpty(), color = Danger, fontSize = 12.sp)
            }
        },
        footer = {
            DialogTextButton("取消", onClick = onDismiss)
            Spacer(Modifier.width(Spacing.sm))
            DialogPrimaryButton(
                label = confirmLabel,
                onClick = {
                    val trimmed = name.trim()
                    if (trimmed.isEmpty()) {
                        error = "文件夹名称不能为空"
                    } else {
                        onConfirm(trimmed)
                    }
                },
            )
        },
    )
}

private fun relativeTime(timestamp: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - timestamp
    if (diff <= 0) return "刚刚"
    val minutes = diff / 60_000
    if (minutes < 1) return "刚刚"
    if (minutes < 60) return "${minutes}分钟前"
    val hours = minutes / 60
    if (hours < 24) return "${hours}小时前"
    val days = hours / 24
    if (days == 1L) return "昨天"
    if (days < 7) return "${days}天前"
    return DateFormats.formatDate(timestamp)
}

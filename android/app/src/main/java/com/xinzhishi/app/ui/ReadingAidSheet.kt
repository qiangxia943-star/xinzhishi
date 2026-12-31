package com.xinzhishi.app.ui

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xinzhishi.app.data.Article
import com.xinzhishi.app.data.ArticleRepository
import com.xinzhishi.app.data.QaEntry
import com.xinzhishi.app.data.QaResult
import com.xinzhishi.app.data.QuoteInsight
import com.xinzhishi.app.data.ReadingAid
import com.xinzhishi.app.data.ReadingAidLabelPolicy
import com.xinzhishi.app.data.ReadingAidResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAB_POINTS = 0
private const val TAB_QUOTES = 1
private const val TAB_QA = 2

/**
 * AI 帮读底部抽屉：
 * - 仅点击「AI 帮读」后才加载/生成（按需触发，不拖慢离线打开阅读页）；
 * - 3 个标签页：核心观点 / 要点拆解（AI 提炼要点）/ 上下文问答；
 * - 结果缓存到 SQLite reading_aids（7 天）；无 Key / 请求失败优雅降级并显示本地摘要，不崩溃、不泄露 Key。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReadingAidSheet(
    article: Article,
    repo: ArticleRepository,
    onDismiss: () -> Unit,
    onGoSettings: () -> Unit,
) {
    val context = LocalContext.current
    val manager = remember { repo.newReadingAidManager() }
    val config = remember { repo.loadAiConfig() }
    val scope = rememberCoroutineScope()

    var aid by remember(article.id) { mutableStateOf<ReadingAid?>(null) }
    var loading by remember(article.id) { mutableStateOf(false) }
    var error by remember(article.id) { mutableStateOf<String?>(null) }
    // qa_history 损坏 / 缓存读取异常：保留原 DB 行、禁止自动生成与写回覆盖，并上报异常状态
    var readIssue by remember(article.id) { mutableStateOf<String?>(null) }
    var noConfig by remember(article.id) { mutableStateOf(!config.isReady) }
    var initialized by remember(article.id) { mutableStateOf(false) }
    var preservedHistory by remember(article.id) { mutableStateOf<List<QaEntry>>(emptyList()) }
    var tab by rememberSaveable(article.id) { mutableStateOf(TAB_POINTS) }
    var qaInput by remember(article.id) { mutableStateOf("") }
    var asking by remember(article.id) { mutableStateOf(false) }
    var qaError by remember(article.id) { mutableStateOf<String?>(null) }
    var pendingQuestion by remember(article.id) { mutableStateOf<String?>(null) }

    fun startGenerate() {
        if (loading) return
        if (readIssue != null) {
            error = readIssue
            return
        }
        if (!config.isReady) {
            noConfig = true
            return
        }
        noConfig = false
        loading = true
        error = null
        scope.launch {
            when (val res = manager.generate(article, config)) {
                is ReadingAidResult.Success -> {
                    aid = res.aid
                    preservedHistory = res.aid.qaHistory
                    error = null
                    loading = false
                }
                is ReadingAidResult.Failure -> {
                    error = res.message
                    loading = false
                }
                ReadingAidResult.NoConfig -> {
                    noConfig = true
                    loading = false
                }
            }
        }
    }

    fun ask(question: String) {
        val q = question.trim()
        if (q.isEmpty() || asking) return
        if (readIssue != null) {
            qaError = readIssue
            return
        }
        if (!config.isReady) {
            noConfig = true
            return
        }
        asking = true
        qaError = null
        pendingQuestion = q
        scope.launch {
            when (val res = manager.ask(article, q, config, aid)) {
                is QaResult.Success -> {
                    aid = res.aid
                    preservedHistory = res.aid.qaHistory
                    qaInput = ""
                    tab = TAB_QA
                }
                is QaResult.Failure -> qaError = res.message
                QaResult.NoConfig -> noConfig = true
            }
            asking = false
        }
    }

    LaunchedEffect(article.id) {
        val issue = withContext(Dispatchers.IO) { repo.readingAidReadIssue(article.id) }
        readIssue = issue
        val cached = withContext(Dispatchers.IO) { repo.getReadingAid(article.id) }
        // 失效/离线/生成失败时也读取保留的历史问答用于展示（读异常不会被当缺行删除）
        val history = if (cached != null) {
            cached.qaHistory
        } else if (issue != null) {
            emptyList()
        } else {
            withContext(Dispatchers.IO) { repo.getReadingAidHistory(article.id) }
        }
        preservedHistory = history
        if (issue != null) {
            // 损坏/读异常：不自动生成（避免浪费 AI 调用或写回），直接上报异常状态
            error = issue
            loading = false
            initialized = true
            return@LaunchedEffect
        }
        if (cached != null) {
            aid = cached
            initialized = true
        } else if (!config.isReady) {
            noConfig = true
            initialized = true
        } else {
            initialized = true
            startGenerate()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val scrimInteraction = remember { MutableInteractionSource() }
        val sheetInteraction = remember { MutableInteractionSource() }
        // 键盘弹出时按「屏幕高度 - IME 高度」动态收缩抽屉，避免顶部标题/标签栏被顶出屏幕
        val density = LocalDensity.current
        val screenHeightDp = LocalConfiguration.current.screenHeightDp.dp
        val imeHeightDp = with(density) { WindowInsets.ime.getBottom(this).toDp() }
        val availableHeight = (screenHeightDp - imeHeightDp).coerceAtLeast(320.dp)
        val sheetHeight = (availableHeight * 0.88f).coerceAtLeast(300.dp)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .background(AppColors.Scrim.copy(alpha = 0.58f))
                .clickable(interactionSource = scrimInteraction, indication = null, onClick = onDismiss),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(sheetHeight)
                    .clip(RoundedCornerShape(topStart = Radius.sheet, topEnd = Radius.sheet))
                    .background(AppColors.Surface1)
                    .border(
                        1.dp,
                        if (AppTheme.isDark) Color(0x1AF2F4F7) else AppColors.Hairline,
                        RoundedCornerShape(topStart = Radius.sheet, topEnd = Radius.sheet),
                    )
                    .clickable(interactionSource = sheetInteraction, indication = null, onClick = {})
                    .navigationBarsPadding(),
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = Spacing.md, bottom = Spacing.xs),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 36.dp, height = 4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(AppColors.TextMuted.copy(alpha = 0.35f)),
                    )
                }
                // 标题栏
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Sizes.readerTopBar)
                        .padding(start = Spacing.lg, end = Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("AI 帮读", style = AppText.Section, color = AppColors.TextPrimary)
                            Spacer(Modifier.width(Spacing.sm))
                            val badge = when {
                                readIssue != null -> "缓存异常"
                                noConfig -> "离线降级"
                                aid != null -> "已缓存 · 7 天"
                                loading -> "分析中"
                                error != null -> "生成失败"
                                else -> "按需生成"
                            }
                            val badgeDanger = noConfig || readIssue != null
                            Text(
                                text = badge,
                                color = if (badgeDanger) AppColors.Warning else AppColors.Accent,
                                style = AppText.Badge,
                                fontWeight = FontWeight.W500,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(Radius.xs))
                                    .background(
                                        (if (badgeDanger) AppColors.Warning else AppColors.Accent).copy(alpha = 0.12f),
                                    )
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Spacer(Modifier.height(Spacing.xxs))
                        Text(
                            text = article.title.ifBlank { "微信公众号文章" },
                            color = AppColors.TextMuted,
                            style = AppText.Meta,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(Sizes.minTouch)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(color = AppColors.TextSecondary),
                                role = Role.Button,
                                onClick = onDismiss,
                            )
                            .semantics { contentDescription = "关闭 AI 帮读" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = null, tint = AppColors.TextSecondary, modifier = Modifier.size(20.dp))
                    }
                }

                // 3 个标签页
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.lg),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(Sizes.minTouch)
                            .clip(RoundedCornerShape(Radius.lg))
                            .background(AppColors.Surface2)
                            .padding(Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        listOf("核心观点", "要点拆解", "问答").forEachIndexed { index, label ->
                            val active = tab == index
                            val fg = if (active) AppColors.OnAccent else AppColors.TextSecondary
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(Radius.sm))
                                    .background(if (active) AppColors.Accent else Color.Transparent)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = ripple(color = fg),
                                        role = Role.Tab,
                                        onClick = { tab = index },
                                    )
                                    .semantics {
                                        contentDescription = "AI 帮读标签 $label"
                                        selected = active
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    color = fg,
                                    style = AppText.Meta,
                                    fontWeight = if (active) FontWeight.W600 else FontWeight.W500,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(Spacing.sm))
                HairlineDivider()

                // 内容区
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    val currentAid = aid
                    when {
                        currentAid == null && readIssue != null -> ErrorPanel(
                            message = readIssue.orEmpty(),
                            article = article,
                            history = preservedHistory,
                            onRetry = { startGenerate() },
                            onGoSettings = { onDismiss(); onGoSettings() },
                            title = "AI 帮读缓存异常（已保护原数据）",
                            allowRetry = false,
                            downgradeHint = "原始记录已完整保留在本地数据库，未做任何删除或覆盖；本地摘要与阅读不受影响。",
                        )
                        currentAid == null && noConfig -> NoConfigPanel(
                            article = article,
                            history = preservedHistory,
                            onGoSettings = { onDismiss(); onGoSettings() },
                        )
                        currentAid == null && error != null -> ErrorPanel(
                            message = error.orEmpty(),
                            article = article,
                            history = preservedHistory,
                            onRetry = { startGenerate() },
                            onGoSettings = { onDismiss(); onGoSettings() },
                        )
                        currentAid == null && loading -> LoadingPanel()
                        currentAid == null -> LoadingPanel()
                        tab == TAB_POINTS -> KeyPointsPanel(
                            aid = currentAid,
                            onRegenerate = { startGenerate() },
                            regenerating = loading,
                        )
                        tab == TAB_QUOTES -> QuotesPanel(aid = currentAid)
                        else -> QaPanel(
                            article = article,
                            aid = currentAid,
                            input = qaInput,
                            onInputChange = { qaInput = it },
                            asking = asking,
                            pendingQuestion = pendingQuestion,
                            qaError = qaError,
                            onAsk = { q -> ask(q) },
                            onRetry = { pendingQuestion?.let { ask(it) } },
                        )
                    }
                    if (loading && currentAid != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = Spacing.sm)
                                .clip(RoundedCornerShape(Radius.sm))
                                .background(AppColors.Surface2)
                                .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.sm))
                                .padding(horizontal = Spacing.md, vertical = Spacing.xs),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = AppColors.Accent)
                                Spacer(Modifier.width(Spacing.sm))
                                Text("正在重新生成…", color = AppColors.TextSecondary, style = AppText.Meta)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingPanel() {
    // 静态骨架屏：去掉常驻无限动画，降低静止时的无谓帧绘制
    val alpha = 0.48f
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg, vertical = Spacing.md)
            .semantics { contentDescription = "AI 正在分析" },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = AppColors.Primary)
            Spacer(Modifier.width(8.dp))
                        Text("正在分析文章 · 生成核心观点与 AI 提炼要点…", color = AppColors.PrimaryLight, fontSize = 12.sp, fontWeight = FontWeight.W600)
        }
        Spacer(Modifier.height(Spacing.md))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(78.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(AppColors.Primary.copy(alpha = 0.10f * alpha + 0.04f)),
        )
        Spacer(Modifier.height(Spacing.md))
        Text("核心观点", color = AppColors.Gray400, fontSize = 11.sp, fontWeight = FontWeight.W600)
        Spacer(Modifier.height(8.dp))
        listOf(0.92f, 0.82f, 0.88f, 0.70f).forEachIndexed { i, frac ->
            Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 6.dp)) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(AppColors.Primary.copy(alpha = 0.18f * alpha + 0.05f)),
                )
                Spacer(Modifier.width(Spacing.sm))
                Column(Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(frac)
                            .height(12.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(AppColors.Gray400.copy(alpha = 0.28f * alpha + 0.06f)),
                    )
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(frac * 0.72f)
                            .height(12.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(AppColors.Gray400.copy(alpha = 0.20f * alpha + 0.05f)),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("结果会缓存到本机 SQLite，7 天内再次打开无需重新生成", color = AppColors.Gray400, fontSize = 11.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoConfigPanel(
    article: Article,
    history: List<QaEntry>,
    onGoSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg, vertical = Spacing.md),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .cardSurface(
                    shape = RoundedCornerShape(Radius.sm),
                    fill = AppColors.Surface2,
                    borderColor = AppColors.Hairline,
                ),
        ) {
            Column(Modifier.padding(Spacing.lg)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Warning, contentDescription = null, tint = AppColors.Warning, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(Spacing.md))
                    Column {
                        Text("未配置 AI 服务 · 已降级为离线帮读", color = AppColors.TextPrimary, style = AppText.BodyStrong)
                        Text("不会影响正常阅读与离线使用", color = AppColors.TextMuted, style = AppText.Meta)
                    }
                }
                Spacer(Modifier.height(Spacing.sm))
                Text(
                    text = "核心观点、要点拆解与上下文追问需要 AI 服务。配置 Base URL、API Key 与模型后即可使用；" +
                        "AI 帮读仅在你打开本面板时按需请求，只发送文章标题、摘要、标签与你的提问；" +
                        "API Key 仅通过 HTTPS 的 Authorization 请求头发送给你自己配置的 AI 服务商，不会上传到第三方或写入日志。",
                    color = AppColors.TextSecondary,
                    style = AppText.Meta,
                    lineHeight = 18.sp,
                )
            }
        }
        Spacer(Modifier.height(Spacing.lg))
        Text("本地摘要（离线可用）", color = AppColors.Accent, style = AppText.MetaStrong, fontWeight = FontWeight.W600)
        Spacer(Modifier.height(Spacing.sm))
        SurfaceCard(contentPadding = PaddingValues(Spacing.lg)) {
            Text(
                text = article.summary.ifBlank { "暂无本地摘要，可回到列表长按卡片使用快速编辑补充摘要。" },
                color = AppColors.TextPrimary,
                style = AppText.ReadingBody,
            )
            if (article.tags.isNotEmpty()) {
                Spacer(Modifier.height(Spacing.md))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    article.tags.forEach { tag ->
                        Text(
                            text = "#$tag",
                            color = AppColors.Accent,
                            style = AppText.Badge,
                            modifier = Modifier
                                .clip(RoundedCornerShape(Radius.xs))
                                .background(AppColors.Accent.copy(alpha = 0.12f))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
        if (history.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.lg))
            Text("历史问答（已保留 ${history.size} 条）", color = AppColors.Accent, style = AppText.MetaStrong, fontWeight = FontWeight.W600)
            Spacer(Modifier.height(Spacing.sm))
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                history.forEach { entry -> QaBubble(entry = entry) }
            }
        }
        Spacer(Modifier.height(Spacing.lg))
        AppButton(
            label = "去「设置」配置 AI",
            onClick = onGoSettings,
            primary = true,
            icon = AppIcons.Settings,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(Spacing.md))
        Text(
            text = "提示：AI 帮读结果仅缓存在本机 SQLite（7 天自动过期），无 Key 或请求失败时始终显示本地摘要并保留历史问答，不会崩溃。",
            color = AppColors.TextMuted,
            style = AppText.Meta,
        )
    }
}

@Composable
private fun ErrorPanel(
    message: String,
    article: Article,
    history: List<QaEntry>,
    onRetry: () -> Unit,
    onGoSettings: () -> Unit,
    title: String = "AI 帮读生成失败",
    allowRetry: Boolean = true,
    downgradeHint: String = "已自动降级显示本地摘要，阅读不受影响。",
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg, vertical = Spacing.md),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .cardSurface(
                    shape = RoundedCornerShape(Radius.sm),
                    fill = AppColors.Surface2,
                    borderColor = AppColors.Hairline,
                )
                .padding(Spacing.lg),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = AppColors.Error, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Spacing.sm))
                Text(title, color = AppColors.TextPrimary, style = AppText.BodyStrong)
            }
            Spacer(Modifier.height(Spacing.sm))
            Text(message, color = AppColors.TextSecondary, style = AppText.Meta, lineHeight = 18.sp)
            Spacer(Modifier.height(Spacing.sm))
            Text(downgradeHint, color = AppColors.TextMuted, style = AppText.Meta)
        }
        Spacer(Modifier.height(Spacing.md))
        Text("本地摘要（离线兜底）", color = AppColors.Accent, style = AppText.MetaStrong, fontWeight = FontWeight.W600)
        Spacer(Modifier.height(Spacing.sm))
        SurfaceCard(contentPadding = PaddingValues(Spacing.lg)) {
            Text(
                text = article.summary.ifBlank { "暂无本地摘要" },
                color = AppColors.TextPrimary,
                style = AppText.ReadingBody,
            )
        }
        if (history.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.lg))
            Text("历史问答（已保留 ${history.size} 条）", color = AppColors.Accent, style = AppText.MetaStrong, fontWeight = FontWeight.W600)
            Spacer(Modifier.height(Spacing.sm))
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                history.forEach { entry -> QaBubble(entry = entry) }
            }
        }
        Spacer(Modifier.height(Spacing.lg))
        if (allowRetry) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                AppButton(
                    label = "重试",
                    onClick = onRetry,
                    primary = true,
                    icon = Icons.Filled.Refresh,
                    modifier = Modifier.weight(1f),
                )
                AppButton(
                    label = "检查 AI 配置",
                    onClick = onGoSettings,
                    primary = false,
                    tint = AppColors.Accent,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            AppButton(
                label = "检查 AI 配置",
                onClick = onGoSettings,
                primary = false,
                tint = AppColors.Accent,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun KeyPointsPanel(
    aid: ReadingAid,
    onRegenerate: () -> Unit,
    regenerating: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg, vertical = Spacing.md),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .cardSurface(
                    shape = RoundedCornerShape(Radius.sm),
                    fill = AppColors.Surface2,
                    borderColor = AppColors.Hairline,
                )
                .padding(Spacing.lg),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Article, contentDescription = null, tint = AppColors.TextSecondary, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(Spacing.xs))
                Text("AI 摘要", color = AppColors.TextSecondary, style = AppText.Badge, fontWeight = FontWeight.W600)
            }
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = aid.summary,
                color = AppColors.TextPrimary,
                style = AppText.ReadingBody,
            )
        }
        Spacer(Modifier.height(Spacing.lg))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("核心观点", color = AppColors.TextPrimary, style = AppText.Section)
            Spacer(Modifier.width(Spacing.sm))
            Text("${aid.keyPoints.size} 条", color = AppColors.TextMuted, style = AppText.MetaTabular)
        }
        Spacer(Modifier.height(Spacing.sm))
        aid.keyPoints.forEachIndexed { index, point ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = Spacing.xs)
                    .cardSurface(
                        shape = RoundedCornerShape(Radius.sm),
                        fill = AppColors.Surface1,
                        borderColor = AppColors.Hairline,
                    )
                    .padding(horizontal = Spacing.md, vertical = Spacing.md),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(AppColors.Accent.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "%02d".format(index + 1),
                        color = AppColors.Accent,
                        style = AppText.BadgeTabular,
                        fontWeight = FontWeight.W600,
                    )
                }
                Spacer(Modifier.width(Spacing.md))
                Text(
                    text = point,
                    color = AppColors.TextPrimary,
                    style = AppText.Body,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(Spacing.md))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "生成于 ${formatAidTime(aid.generatedAt)} · 缓存 7 天",
                color = AppColors.TextMuted,
                style = AppText.Meta,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .heightIn(min = Sizes.minTouch)
                    .clip(RoundedCornerShape(Radius.sm))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = AppColors.Accent),
                        role = Role.Button,
                        enabled = !regenerating,
                        onClick = onRegenerate,
                    )
                    .semantics { contentDescription = "重新生成 AI 帮读" },
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, tint = AppColors.Accent, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(Spacing.xs))
                    Text("重新生成", color = AppColors.Accent, style = AppText.Meta, fontWeight = FontWeight.W600)
                }
            }
        }
        Spacer(Modifier.height(Spacing.md))
    }
}

@Composable
private fun QuotesPanel(aid: ReadingAid) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg, vertical = Spacing.md),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("要点拆解", color = AppColors.TextPrimary, style = AppText.Section)
            Spacer(Modifier.width(Spacing.sm))
            Text("${aid.quotedInsights.size} 条 · AI 提炼要点 + 解读", color = AppColors.TextMuted, style = AppText.Meta)
        }
        Spacer(Modifier.height(Spacing.sm))
        if (aid.quotedInsights.isEmpty()) {
            SurfaceCard(contentPadding = PaddingValues(Spacing.lg)) {
                Text(
                    "本次 AI 回答没有返回要点拆解，可切到「核心观点」点击重新生成。",
                    color = AppColors.TextSecondary,
                    style = AppText.Meta,
                    lineHeight = 18.sp,
                )
            }
        } else {
            aid.quotedInsights.forEachIndexed { index, quote ->
                QuoteCard(index = index, item = quote)
                Spacer(Modifier.height(Spacing.md))
            }
        }
        Spacer(Modifier.height(Spacing.xs))
        Text(
            text = "以上要点由 AI 根据文章标题与摘要提炼，未经逐字核验，仅供阅读参考。",
            color = AppColors.TextMuted,
            style = AppText.Meta,
        )
        Spacer(Modifier.height(Spacing.md))
    }
}

@Composable
private fun QuoteCard(index: Int, item: QuoteInsight) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .cardSurface(
                shape = RoundedCornerShape(Radius.sm),
                fill = AppColors.Surface1,
                borderColor = AppColors.Hairline,
            )
            .padding(Spacing.lg),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(AppIcons.Quote, contentDescription = null, tint = AppColors.Accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(Spacing.xs))
            Text(
                text = "${ReadingAidLabelPolicy.labelFor(item.quote, null)} 0${index + 1}",
                color = AppColors.Accent,
                style = AppText.Badge,
                fontWeight = FontWeight.W500,
            )
        }
        Spacer(Modifier.height(Spacing.sm))
        Text(
            text = item.quote,
            color = AppColors.TextPrimary,
            style = AppText.ReadingBody,
            fontWeight = FontWeight.W500,
        )
        Spacer(Modifier.height(Spacing.md))
        Row(verticalAlignment = Alignment.Top) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(40.dp)
                    .clip(RoundedCornerShape(Radius.xs))
                    .background(AppColors.Accent),
            )
            Spacer(Modifier.width(Spacing.md))
            Column {
                Text("AI 解读", color = AppColors.TextMuted, style = AppText.Badge)
                Spacer(Modifier.height(Spacing.xxs))
                Text(
                    text = item.explanation,
                    color = AppColors.TextSecondary,
                    style = AppText.Meta,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QaPanel(
    article: Article,
    aid: ReadingAid,
    input: String,
    onInputChange: (String) -> Unit,
    asking: Boolean,
    pendingQuestion: String?,
    qaError: String?,
    onAsk: (String) -> Unit,
    onRetry: () -> Unit,
) {
    val scrollState = rememberScrollState()
    val focusManager = LocalFocusManager.current
    LaunchedEffect(aid.qaHistory.size, asking) {
        delay(120)
        scrollState.animateScrollTo(scrollState.maxValue)
    }
    Column(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(scrollState)
                .padding(horizontal = Spacing.lg, vertical = Spacing.md),
        ) {
            if (aid.suggestedQuestions.isNotEmpty()) {
                Text("猜你想问", color = AppColors.TextMuted, style = AppText.MetaStrong)
                Spacer(Modifier.height(Spacing.sm))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    aid.suggestedQuestions.forEachIndexed { index, q ->
                        val interaction = remember { MutableInteractionSource() }
                        Box(
                            modifier = Modifier
                                .heightIn(min = Sizes.minTouch)
                                .clip(RoundedCornerShape(Radius.sm))
                                .background(AppColors.Accent.copy(alpha = 0.12f))
                                .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.sm))
                                .clickable(
                                    interactionSource = interaction,
                                    indication = ripple(color = AppColors.Accent),
                                    role = Role.Button,
                                    enabled = !asking,
                                    onClick = {
                                        focusManager.clearFocus()
                                        onAsk(q)
                                    },
                                )
                                .semantics { contentDescription = "推荐问题 ${index + 1}" }
                                .padding(horizontal = Spacing.md),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = q,
                                color = AppColors.Accent,
                                style = AppText.Meta,
                                lineHeight = 16.sp,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(Spacing.md))
            }
            if (aid.qaHistory.isEmpty() && !asking) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .cardSurface(
                            shape = RoundedCornerShape(Radius.sm),
                            fill = AppColors.Surface2,
                            borderColor = AppColors.Hairline,
                        )
                        .padding(Spacing.lg),
                ) {
                    Text("基于文章的上下文问答", color = AppColors.TextPrimary, style = AppText.BodyStrong)
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        "点击上方推荐问题，或在下方输入你的问题；AI 只使用这篇文章的标题、摘要与标签作答，问答记录会随帮读缓存一起保存。",
                        color = AppColors.TextSecondary,
                        style = AppText.Meta,
                        lineHeight = 18.sp,
                    )
                }
            }
            aid.qaHistory.forEach { entry ->
                QaBubble(entry = entry)
                Spacer(Modifier.height(Spacing.md))
            }
            if (asking && pendingQuestion != null) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    Text(
                        text = pendingQuestion,
                        color = AppColors.TextPrimary,
                        style = AppText.Body,
                        modifier = Modifier
                            .clip(RoundedCornerShape(Radius.md))
                            .background(AppColors.Accent.copy(alpha = 0.12f))
                            .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.md))
                            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                    )
                }
                Spacer(Modifier.height(Spacing.sm))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = Spacing.xs)) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = AppColors.Accent)
                    Spacer(Modifier.width(Spacing.sm))
                    Text("AI 正在结合文章思考…", color = AppColors.Accent, style = AppText.Meta)
                }
            }
            if (qaError != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.sm))
                        .background(AppColors.Error.copy(alpha = 0.12f))
                        .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.sm))
                        .padding(Spacing.md),
                ) {
                    Text("提问失败：$qaError", color = AppColors.Error, style = AppText.Meta)
                    Spacer(Modifier.height(Spacing.xs))
                    Box(
                        modifier = Modifier
                            .heightIn(min = Sizes.minTouch)
                            .clip(RoundedCornerShape(Radius.sm))
                            .clickable(enabled = !asking, onClick = onRetry)
                            .padding(horizontal = Spacing.sm)
                            .semantics { contentDescription = "重试提问" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "重试",
                            color = AppColors.Accent,
                            style = AppText.MetaStrong,
                            fontWeight = FontWeight.W600,
                        )
                    }
                }
            }
            Spacer(Modifier.height(Spacing.sm))
        }
        HairlineDivider()
        // 输入栏
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                placeholder = { Text("追问这篇文章…", style = AppText.Body) },
                singleLine = true,
                shape = RoundedCornerShape(Radius.md),
                colors = appTextFieldColors(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    focusManager.clearFocus()
                    onAsk(input)
                }),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Spacing.sm))
            val canSend = input.trim().isNotEmpty() && !asking
            Box(
                modifier = Modifier
                    .size(Sizes.minTouch)
                    .clip(CircleShape)
                    .background(
                        if (canSend) AppColors.Accent else AppColors.Surface2,
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = if (canSend) AppColors.OnAccent else AppColors.TextMuted),
                        enabled = canSend,
                        role = Role.Button,
                        onClick = {
                            focusManager.clearFocus()
                            onAsk(input)
                        },
                    )
                    .semantics { contentDescription = "发送问题" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.Send,
                    contentDescription = null,
                    tint = if (canSend) AppColors.OnAccent else AppColors.TextMuted,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun QaBubble(entry: QaEntry) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Text(
                text = entry.question,
                color = AppColors.TextPrimary,
                style = AppText.Body,
                modifier = Modifier
                    .clip(RoundedCornerShape(Radius.md))
                    .background(AppColors.Accent.copy(alpha = 0.12f))
                    .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.md))
                    .padding(horizontal = Spacing.md, vertical = Spacing.sm),
            )
        }
        Spacer(Modifier.height(Spacing.sm))
        Row(verticalAlignment = Alignment.Top) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(AppColors.Surface2),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Article, contentDescription = null, tint = AppColors.TextSecondary, modifier = Modifier.size(14.dp))
            }
            Spacer(Modifier.width(Spacing.sm))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .cardSurface(
                        shape = RoundedCornerShape(Radius.md),
                        fill = AppColors.Surface2,
                        borderColor = AppColors.Hairline,
                    )
                    .padding(horizontal = Spacing.md, vertical = Spacing.sm),
            ) {
                Text(
                    text = entry.answer,
                    color = AppColors.TextSecondary,
                    style = AppText.Body,
                )
            }
        }
    }
}

private fun formatAidTime(timestamp: Long): String =
    DateFormats.formatMonthDayTime(timestamp)

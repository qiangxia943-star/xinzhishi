package com.xinzhishi.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xinzhishi.app.SettingsActivity
import com.xinzhishi.app.data.AddFeedSourceResult
import com.xinzhishi.app.data.ArticleRepository
import com.xinzhishi.app.data.DataRefreshBus
import com.xinzhishi.app.data.DatabaseSchema
import com.xinzhishi.app.data.FeedParser
import com.xinzhishi.app.data.FeedSource
import com.xinzhishi.app.data.MessageKind
import com.xinzhishi.app.data.RecommendBrief
import com.xinzhishi.app.data.RecommendBriefKind
import com.xinzhishi.app.data.RecommendRefreshCoordinator
import com.xinzhishi.app.data.RecommendRefreshPolicy
import com.xinzhishi.app.data.RecommendSettingsStore
import com.xinzhishi.app.data.RecommendSourceSummaryPolicy
import com.xinzhishi.app.data.Recommendation
import com.xinzhishi.app.data.SourceHealth
import com.xinzhishi.app.data.ViewModeStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class RecFilter(val key: String, val label: String) {
    ALL("all", "全部"),
    ZH("zh", "中文"),
    ACADEMIC("academic", "学术"),
    NEWS("news", "资讯"),
}

private val ACADEMIC_SOURCE_TYPES = setOf("arxiv", "openalex", "crossref")

/** 「中文」筛选严格限定：中文源（lang == zh）或 AI 中文要点（briefKind == ai）；英文摘录不算中文 */
private fun filterRecommendations(items: List<Recommendation>, filter: String): List<Recommendation> = when (filter) {
    RecFilter.ZH.key -> items.filter {
        it.lang?.trim()?.lowercase() == "zh" || it.briefKind == RecommendBriefKind.AI
    }
    RecFilter.ACADEMIC.key -> items.filter { it.sourceType.lowercase() in ACADEMIC_SOURCE_TYPES }
    RecFilter.NEWS.key -> items.filter {
        it.sourceType.equals("rss", ignoreCase = true) || it.sourceType.equals("atom", ignoreCase = true)
    }
    else -> items
}

private fun relativeTime(now: Long, at: Long): String {
    val diff = (now - at).coerceAtLeast(0L)
    return when {
        diff < 60_000L -> "刚刚"
        diff < 3_600_000L -> "${diff / 60_000L} 分钟前"
        diff < 86_400_000L -> "${diff / 3_600_000L} 小时前"
        else -> "${diff / 86_400_000L} 天前"
    }
}

private fun sourceSummary(sources: List<FeedSource>, now: Long): String {
    val enabled = sources.filter { it.enabled }
    if (enabled.isEmpty()) return "尚未启用推荐源 ›"
    val updated = enabled.count { it.lastFetchedAt != null }
    val healthy = enabled.count { RecommendRefreshPolicy.healthOf(it, now) == SourceHealth.OK }
    val failed = enabled.count { RecommendRefreshPolicy.healthOf(it, now) == SourceHealth.ERROR }
    val never = enabled.count { RecommendRefreshPolicy.healthOf(it, now) == SourceHealth.NEVER }
    val latest = enabled.mapNotNull { it.lastFetchedAt }.maxOrNull()
    val updatedCount = if (failed > 0) healthy else updated
    val sb = StringBuilder("${updatedCount}/${enabled.size} 个源已更新")
    if (latest != null) sb.append(" · 最近 ${relativeTime(now, latest)}")
    if (failed > 0) sb.append(" · $failed 个失败")
    if (never > 0) sb.append(" · $never 个尚未尝试")
    sb.append(" ›")
    return sb.toString()
}

@Composable
private fun errorTextColor(): Color = if (AppTheme.isDark) AppColors.Warning else AppColors.Error

@Composable
private fun healthDotColor(health: SourceHealth): Color = when (health) {
    SourceHealth.NEVER -> AppColors.Gray400
    SourceHealth.OK -> AppColors.Success
    SourceHealth.STALE_WARN -> AppColors.Warning
    SourceHealth.STALE_EXPIRED -> AppColors.Error
    SourceHealth.ERROR -> AppColors.Error
}

private fun domainOf(url: String): String = try {
    Uri.parse(url).host?.takeIf { it.isNotBlank() } ?: url
} catch (_: Exception) {
    url
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecommendTab(
    repo: ArticleRepository,
    onNotify: (String, MessageKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val coordinator = remember(context) { RecommendRefreshCoordinator.get(context) }
    val settingsStore = remember(context) { RecommendSettingsStore(context) }
    val manager = remember(repo) { repo.newRecommendManager() }
    val scope = rememberCoroutineScope()
    val progress by coordinator.progress.collectAsState()
    val listState = rememberLazyListState()

    var items by remember { mutableStateOf<List<Recommendation>>(emptyList()) }
    var sources by remember { mutableStateOf<List<FeedSource>>(emptyList()) }
    var filter by rememberSaveable { mutableStateOf(RecFilter.ALL.key) }
    var loading by remember { mutableStateOf(true) }
    var aiReady by remember { mutableStateOf(false) }
    var autoBrief by remember { mutableStateOf(true) }
    var fromKeywordOverride by remember { mutableStateOf(false) }
    var hintDismissed by remember { mutableStateOf(false) }
    var statusExpanded by rememberSaveable { mutableStateOf(false) }
    var pendingNewCount by remember { mutableStateOf(0) }
    var busyBriefIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    suspend fun reloadAll() {
        val loaded = withContext(Dispatchers.IO) {
            LoadedState(
                items = repo.listRecommendations(),
                sources = repo.listFeedSources(),
                aiReady = repo.loadAiConfig().isReady,
                autoBrief = ViewModeStore(context).loadAutoBrief(),
            )
        }
        items = loaded.items
        sources = loaded.sources
        aiReady = loaded.aiReady
        autoBrief = loaded.autoBrief
    }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            LoadedState(
                items = repo.listRecommendations(),
                sources = repo.listFeedSources(),
                aiReady = repo.loadAiConfig().isReady,
                autoBrief = ViewModeStore(context).loadAutoBrief(),
                fromKeywordOverride = repo.keywordsOverride().isNotBlank(),
                hintDismissed = settingsStore.isNoKeyHintDismissed(),
            )
        }
        items = loaded.items
        sources = loaded.sources
        aiReady = loaded.aiReady
        autoBrief = loaded.autoBrief
        fromKeywordOverride = loaded.fromKeywordOverride
        hintDismissed = loaded.hintDismissed
        loading = false
        if (aiReady && autoBrief) coordinator.generatePendingBriefsAsync()
        coordinator.maybeAutoRefresh(0L)
    }

    LaunchedEffect(progress.finishedAt) {
        if (progress.finishedAt > 0L) {
            reloadAll()
            if (progress.added > 0) {
                if (listState.firstVisibleItemIndex == 0 && !listState.isScrollInProgress) {
                    // 用户仍在首屏：直接更新列表
                } else {
                    pendingNewCount = progress.added
                }
            }
        }
    }

    LaunchedEffect(progress.aiFinishedAt) {
        if (progress.aiFinishedAt > 0L) reloadAll()
    }

    fun doManualRefresh() {
        if (progress.running) return
        scope.launch {
            val result = coordinator.refreshAsync(allowAi = aiReady && autoBrief).await()
            if (result != null) onNotify(result.message, result.kind)
        }
    }

    fun openOriginal(rec: Recommendation) {
        val safeUrl = FeedParser.sanitizeUrl(rec.url)
        if (safeUrl == null) {
            onNotify("链接不安全，已拒绝打开", MessageKind.ERROR)
            return
        }
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)))
        } catch (_: Exception) {
            onNotify("未找到可用的浏览器", MessageKind.ERROR)
        }
    }

    fun toggleRead(rec: Recommendation) {
        scope.launch {
            withContext(Dispatchers.IO) { repo.setRecommendationRead(rec.id, !rec.isRead) }
            items = withContext(Dispatchers.IO) { repo.listRecommendations() }
        }
    }

    fun toggleStar(rec: Recommendation) {
        scope.launch {
            withContext(Dispatchers.IO) { repo.setRecommendationStarred(rec.id, !rec.isStarred) }
            items = withContext(Dispatchers.IO) { repo.listRecommendations() }
        }
    }

    fun importToLibrary(rec: Recommendation) {
        if (rec.importedToLibrary) return
        scope.launch {
            val result = manager.importToLibrary(rec.id)
            items = withContext(Dispatchers.IO) { repo.listRecommendations() }
            onNotify(result.message, result.kind)
            if (result.inserted || result.alreadyInLibrary) DataRefreshBus.notifyChanged()
        }
    }

    fun requestBrief(rec: Recommendation) {
        if (rec.id in busyBriefIds) return
        busyBriefIds = busyBriefIds + rec.id
        scope.launch {
            val outcome = coordinator.generateBriefAsync(rec.id).await()
            busyBriefIds = busyBriefIds - rec.id
            items = withContext(Dispatchers.IO) { repo.listRecommendations() }
            onNotify(outcome.message, outcome.kind)
        }
    }

    val enabledSources = remember(sources) { sources.filter { it.enabled } }
    val nowForStatus = remember(sources, progress.finishedAt) { System.currentTimeMillis() }
    val statusSummary = remember(
        sources, progress.running, progress.aiRunning, progress.done, progress.total,
        progress.currentSource, progress.aiDone, progress.aiTotal, progress.finishedAt,
    ) {
        when {
            progress.running && progress.aiRunning ->
                "正在刷新 ${progress.done}/${progress.total}… · 要点生成 ${progress.aiDone}/${progress.aiTotal.takeIf { it > 0 } ?: "…"}"
            progress.aiRunning ->
                "要点生成 ${progress.aiDone}/${progress.aiTotal.takeIf { it > 0 } ?: "…"}…"
            progress.running ->
                if (progress.total > 0) {
                    "正在刷新 ${progress.done}/${progress.total}…" +
                        (progress.currentSource?.let { "（$it）" } ?: "")
                } else {
                    "正在刷新…"
                }
            else -> sourceSummary(sources, nowForStatus)
        }
    }

    Column(modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(Sizes.topBar)
                .padding(horizontal = Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "推荐",
                style = AppText.Title,
                color = AppColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            val refreshInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .size(Sizes.minTouch)
                    .clip(CircleShape)
                    .background(AppColors.Surface2)
                    .clickable(
                        interactionSource = refreshInteraction,
                        indication = ripple(color = AppColors.Accent),
                        enabled = !progress.running,
                        role = Role.Button,
                        onClick = { doManualRefresh() },
                    )
                    .semantics { contentDescription = "刷新" },
                contentAlignment = Alignment.Center,
            ) {
                if (progress.running) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = AppColors.Accent,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = null,
                        tint = AppColors.Accent,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }

        // 持久状态条：4/5 个源已更新 · 最近 52 分钟前 · 1 个失败 ›（刷新中示进度；点击展开单源精简状态）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.lg, vertical = Spacing.xs)
                .heightIn(min = Sizes.minTouch)
                .clip(RoundedCornerShape(Radius.sm))
                .background(AppColors.Surface2)
                .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.sm))
                .clickable(role = Role.Button) { statusExpanded = !statusExpanded }
                .padding(horizontal = Spacing.md, vertical = Spacing.sm)
                .semantics { contentDescription = "推荐刷新状态 $statusSummary" },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val aiInProgress = progress.aiMessage?.let {
                    it.contains("…") || it.contains("正在") || it.contains("生成中")
                } == true
                val generating = progress.aiRunning || aiInProgress ||
                    statusSummary.startsWith("要点生成") || statusSummary.startsWith("正在刷新")
                if (progress.running || generating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = AppColors.Accent,
                    )
                } else {
                    val aiIssue = progress.aiMessage?.let {
                        it.contains("失败") || it.contains("无法") || it.contains("不可用")
                    } == true
                    val statusIssue = progress.errors.isNotEmpty() || aiIssue || statusSummary.contains("尚未启用")
                    val issueColor = if (progress.errors.isNotEmpty() || aiIssue) errorTextColor() else AppColors.Warning
                    Icon(
                        imageVector = if (statusIssue) Icons.Filled.Warning else Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = if (statusIssue) issueColor else AppColors.Success,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Spacer(Modifier.width(Spacing.sm))
                Text(
                    text = statusSummary,
                    color = AppColors.TextSecondary,
                    style = AppText.Meta,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (!progress.running && progress.errors.isNotEmpty()) {
                Text(
                    text = progress.errors.joinToString("；"),
                    color = errorTextColor(),
                    style = AppText.Meta,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 24.dp, top = Spacing.xs),
                )
            }
            if (!progress.running && !progress.aiMessage.isNullOrBlank()) {
                Text(
                    text = progress.aiMessage.orEmpty(),
                    color = if (progress.aiMessage.orEmpty().let {
                            it.contains("失败") || it.contains("无法") || it.contains("不可用")
                        }
                    ) {
                        errorTextColor()
                    } else {
                        AppColors.TextMuted
                    },
                    style = AppText.Meta,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 24.dp, top = Spacing.xs),
                )
            }
        }
        if (statusExpanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.xl, vertical = Spacing.xs),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                if (enabledSources.isEmpty()) {
                    Text("尚未启用推荐源", color = AppColors.TextMuted, style = AppText.Meta)
                }
                enabledSources.forEach { source ->
                    val health = RecommendRefreshPolicy.healthOf(source, nowForStatus)
                    val errorText = if (health == SourceHealth.ERROR) RecommendRefreshPolicy.errorTextOf(source) else null
                    val line = buildString {
                        append(source.name).append(" · ").append(RecommendRefreshPolicy.healthLabel(health))
                        if (errorText != null) {
                            append(" · ").append(errorText)
                        } else if (source.lastFetchedAt != null) {
                            val safeAt = RecommendRefreshPolicy.clampDisplayTimestamp(source.lastFetchedAt, nowForStatus)
                            append(" · 上次成功 ").append(safeAt?.let { DateFormats.formatDateTime(it) } ?: "—")
                        } else {
                            append(" · 尚未尝试刷新")
                        }
                    }
                    Text(
                        text = line,
                        color = if (health == SourceHealth.ERROR) errorTextColor() else TextSub,
                        style = AppText.Meta,
                    )
                }
            }
        }

        // 无 Key 可关闭提示条
        if (!aiReady && !hintDismissed) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.lg, vertical = Spacing.xs)
                    .clip(RoundedCornerShape(Radius.sm))
                    .background(AppColors.Surface2)
                    .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.sm))
                    .padding(start = Spacing.md, end = Spacing.xs, top = Spacing.sm, bottom = Spacing.xxs),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = AppColors.TextMuted,
                        modifier = Modifier.padding(top = Spacing.xxs).size(16.dp),
                    )
                    Spacer(Modifier.width(Spacing.sm))
                    Text(
                        text = "未配置 AI：英文论文显示原文摘要摘录（未翻译）；在设置中配置 AI 后可自动生成中文要点。",
                        color = AppColors.TextSecondary,
                        style = AppText.Meta,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = Sizes.minTouch)
                            .clip(RoundedCornerShape(Radius.sm))
                            .clickable(role = Role.Button) {
                                context.startActivity(Intent(context, SettingsActivity::class.java))
                            }
                            .semantics { contentDescription = "去设置 AI" }
                            .padding(horizontal = Spacing.md),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "去设置",
                            color = AppColors.Accent,
                            style = AppText.MetaStrong,
                            fontWeight = FontWeight.W600,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .heightIn(min = Sizes.minTouch)
                            .clip(RoundedCornerShape(Radius.sm))
                            .clickable(role = Role.Button) {
                                hintDismissed = true
                                settingsStore.setNoKeyHintDismissed(true)
                            }
                            .semantics { contentDescription = "关闭无 Key 提示" }
                            .padding(horizontal = Spacing.md),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "关闭",
                            color = AppColors.TextSecondary,
                            style = AppText.MetaStrong,
                        )
                    }
                }
            }
        }

        if (pendingNewCount > 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.lg, vertical = Spacing.xs)
                    .heightIn(min = Sizes.minTouch)
                    .clip(RoundedCornerShape(Radius.sm))
                    .background(AppColors.Accent.copy(alpha = 0.12f))
                    .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.sm))
                    .clickable(role = Role.Button) {
                        scope.launch {
                            items = withContext(Dispatchers.IO) { repo.listRecommendations() }
                            pendingNewCount = 0
                            try {
                                listState.animateScrollToItem(0)
                            } catch (_: Exception) {
                            }
                        }
                    }
                    .padding(horizontal = Spacing.md)
                    .semantics { contentDescription = "有 $pendingNewCount 条新推荐 点击查看" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "有 $pendingNewCount 条新推荐 · 点击查看",
                    color = AppColors.Accent,
                    style = AppText.MetaStrong,
                )
            }
        }

        // 顶部筛选：全部 / 中文 / 学术 / 资讯（默认「全部」；4 枚紧凑胶囊，360dp 窄屏不换行不挤压）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(Sizes.minTouch)
                .padding(horizontal = Spacing.lg)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RecFilter.entries.forEach { item ->
                FilterChip(
                    label = item.label,
                    selected = filter == item.key,
                    onClick = { filter = item.key },
                )
            }
        }
        HairlineDivider()

        PullToRefreshBox(
            isRefreshing = progress.running,
            onRefresh = { doManualRefresh() },
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) {
            if (loading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    AppLoadingState(text = "正在加载推荐…")
                }
            } else {
                val filtered = filterRecommendations(items, filter)
                if (filtered.isEmpty()) {
                    RecommendEmptyState(
                        filter = filter,
                        hasItems = items.isNotEmpty(),
                        hasEnabledSource = sources.any { it.enabled },
                        refreshing = progress.running,
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(filtered, key = { it.id }) { rec ->
                            RecommendCard(
                                rec = rec,
                                aiReady = aiReady,
                                aiBusy = rec.id in busyBriefIds,
                                fromKeywordOverride = fromKeywordOverride,
                                onOpen = { openOriginal(rec) },
                                onToggleRead = { toggleRead(rec) },
                                onToggleStar = { toggleStar(rec) },
                                onImport = { importToLibrary(rec) },
                                onAiBrief = { requestBrief(rec) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class LoadedState(
    val items: List<Recommendation>,
    val sources: List<FeedSource>,
    val aiReady: Boolean,
    val autoBrief: Boolean,
    val fromKeywordOverride: Boolean = false,
    val hintDismissed: Boolean = false,
)

@Composable
private fun RecommendEmptyState(
    filter: String,
    hasItems: Boolean,
    hasEnabledSource: Boolean,
    refreshing: Boolean,
) {
    val title = when {
        refreshing -> "正在首次刷新推荐…"
        filter == RecFilter.ZH.key && hasItems -> "暂无中文推荐"
        filter != RecFilter.ALL.key && hasItems -> "当前筛选暂无匹配内容"
        !hasEnabledSource -> "尚未启用推荐源"
        else -> "还没有推荐 · 正在首次刷新…"
    }
    val hint = when {
        refreshing -> "正在从已启用的推荐源抓取，完成后将自动显示。"
        filter == RecFilter.ZH.key && hasItems ->
            "中文筛选只显示中文源原文与 AI 中文要点；英文摘要摘录（未翻译）请在「全部」查看，或到设置配置 AI。"
        filter != RecFilter.ALL.key && hasItems -> "该筛选下还没有推荐，试试切换筛选或点击右上角刷新。"
        !hasEnabledSource -> "请到「设置 → 每日推荐」中勾选启用推荐源。"
        else -> "推荐来自公开合法科研源（arXiv / OpenAlex / Crossref / RSS），将每 6 小时自动静默刷新；也可点击右上角立即刷新。"
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.Center,
    ) {
        AppEmptyState(
            icon = if (refreshing) AppIcons.Compass else AppIcons.GraphNodes,
            title = title,
            description = hint,
        )
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Radius.full)
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .heightIn(min = Sizes.minTouch)
            .clip(shape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = if (selected) AppColors.OnAccent else AppColors.TextSecondary),
                role = Role.Tab,
                onClick = onClick,
            )
            .semantics {
                contentDescription = "来源筛选 $label"
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(32.dp)
                .clip(shape)
                .background(if (selected) AppColors.Accent else AppColors.Surface1)
                .then(if (selected) Modifier else Modifier.border(1.dp, AppColors.Hairline, shape))
                .padding(horizontal = Spacing.md),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = if (selected) AppColors.OnAccent else AppColors.TextSecondary,
                style = AppText.Meta,
                fontWeight = if (selected) FontWeight.W600 else FontWeight.W500,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecommendCard(
    rec: Recommendation,
    aiReady: Boolean,
    aiBusy: Boolean,
    fromKeywordOverride: Boolean,
    onOpen: () -> Unit,
    onToggleRead: () -> Unit,
    onToggleStar: () -> Unit,
    onImport: () -> Unit,
    onAiBrief: () -> Unit,
) {
    var expanded by rememberSaveable(rec.id) { mutableStateOf(false) }
    val title = rec.displayZhTitle
    val showOriginalTitle = rec.zhKind == com.xinzhishi.app.data.RecommendZhKind.AI &&
        !rec.titleZh.isNullOrBlank() && rec.titleZh != rec.title

    // 本地规则兜底（理论上写库/回填后自带 brief；旧行首次渲染也不空白）
    val localFallback = remember(rec.id, rec.title, rec.description, rec.lang, rec.briefKind, rec.briefContent) {
        if (rec.briefContent.isNullOrBlank() || rec.briefKind == RecommendBriefKind.NONE) {
            RecommendBrief.local(rec)
        } else {
            null
        }
    }
    val briefKind = if (rec.briefKind == RecommendBriefKind.NONE) {
        localFallback?.kind ?: RecommendBriefKind.NO_ABSTRACT
    } else {
        rec.briefKind
    }
    val briefContent = rec.briefContent?.takeIf { it.isNotBlank() }
        ?: localFallback?.content
        ?: RecommendBrief.NO_ABSTRACT_CONTENT
    val briefPurpose = if (rec.briefKind == RecommendBriefKind.NONE) localFallback?.purpose else rec.briefPurpose
    val badge = when (briefKind) {
        RecommendBriefKind.AI -> "AI 中文要点"
        RecommendBriefKind.EXTRACT -> "摘要原文摘录（未翻译）"
        RecommendBriefKind.NATIVE -> "中文原文"
        RecommendBriefKind.NO_ABSTRACT -> "摘要缺失"
        else -> ""
    }
    val badgeTintAlpha = if (AppTheme.isDark) 0.14f else 0.12f
    val badgeColors = when (briefKind) {
        RecommendBriefKind.AI -> Triple(
            AppColors.Accent,
            AppColors.Accent.copy(alpha = badgeTintAlpha),
            Color.Transparent,
        )
        RecommendBriefKind.EXTRACT -> Triple(
            AppColors.TextSecondary,
            AppColors.Surface2,
            AppColors.Hairline,
        )
        RecommendBriefKind.NATIVE -> Triple(
            AppColors.TextSecondary,
            AppColors.Surface2,
            AppColors.Hairline,
        )
        else -> Triple(
            AppColors.Warning,
            AppColors.Warning.copy(alpha = badgeTintAlpha),
            Color.Transparent,
        )
    }
    val keywords = remember(rec.id, rec.title, rec.description, briefKind) {
        if (briefKind == RecommendBriefKind.EXTRACT || briefKind == RecommendBriefKind.NO_ABSTRACT) {
            RecommendBrief.keywordsLine(rec.title, rec.description)
        } else {
            null
        }
    }
    val reason = remember(rec.id, rec.matchTags, rec.title, rec.description, fromKeywordOverride) {
        RecommendBrief.reasonText(rec, fromKeywordOverride)
    }
    val displayDate = remember(rec.publishedAt, rec.createdAt) {
        val now = System.currentTimeMillis()
        val ms = RecommendRefreshPolicy.effectiveDisplayTime(rec.publishedAt, rec.createdAt, now)
        ms?.let { DateFormats.formatDate(it) } ?: "—"
    }
    val rawAbstractDisplay = remember(rec.id, rec.description) {
        if (rec.description.isBlank()) "来源未提供摘要" else RecommendBrief.cleanLatexForDisplay(rec.description)
    }
    val metaLine = remember(rec.sourceName, rec.badge, rec.url, displayDate) {
        val src = rec.sourceName.ifBlank { rec.badge }
        "来源：$src · 链接：${domainOf(rec.url)} · 日期：$displayDate"
    }
    val aiModel = rec.briefModel?.takeIf { it.isNotBlank() } ?: "AI"
    val aiDate = remember(rec.briefAt, rec.createdAt) {
        val now = System.currentTimeMillis()
        val safeAt = RecommendRefreshPolicy.clampDisplayTimestamp(rec.briefAt, now)
        safeAt?.let { DateFormats.formatDate(it) } ?: "升级前"
    }
    val aiDisclaimer = "由 $aiModel 于 $aiDate 基于标题与摘要生成，未读全文，可能有误"
    val showPurpose = !(briefKind == RecommendBriefKind.NATIVE &&
        (rec.sourceType.equals("rss", true) || rec.sourceType.equals("atom", true)) &&
        briefPurpose.isNullOrBlank())
    val purposeText = when {
        !briefPurpose.isNullOrBlank() -> briefPurpose!!
        briefKind == RecommendBriefKind.NO_ABSTRACT -> RecommendBrief.PURPOSE_NO_ABSTRACT
        else -> RecommendBrief.PURPOSE_NOT_MENTIONED
    }
    val canManualAi = aiReady && briefKind != RecommendBriefKind.NO_ABSTRACT && RecommendBrief.eligibleForManual(rec)

    SurfaceCard(
        modifier = Modifier.clickable(
            onClickLabel = if (expanded) "收起详情" else "展开详情",
            role = Role.Button,
            onClick = { expanded = !expanded },
        ),
        contentPadding = PaddingValues(Spacing.md),
    ) {
        // 顶栏：来源徽标 + 日期 + 已读/星标（解读来源徽标唯一放在「主要内容」右侧）
        Row(verticalAlignment = Alignment.CenterVertically) {
            BadgeChip(
                text = rec.badge,
                fg = AppColors.TextSecondary,
                bg = AppColors.Surface2,
                border = AppColors.Hairline,
            )
            Spacer(Modifier.width(Spacing.sm))
            Text(
                text = displayDate,
                color = AppColors.TextMuted,
                style = AppText.Meta,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            if (rec.isRead) {
                Text("已读", color = AppColors.Success, style = AppText.Badge, fontWeight = FontWeight.W500)
                Spacer(Modifier.width(Spacing.sm))
            }
            if (rec.isStarred) {
                Icon(
                    imageVector = Icons.Filled.Star,
                    contentDescription = "已星标",
                    tint = AppColors.Accent,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        Spacer(Modifier.height(Spacing.sm))
        Text(
            text = title,
            style = AppText.Section,
            color = AppColors.TextPrimary,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { contentDescription = "推荐标题 $title" },
        )
        if (showOriginalTitle) {
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = "原标题：" + rec.title,
                color = AppColors.TextMuted,
                style = AppText.Meta,
                maxLines = if (expanded) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(Spacing.sm))
        // 主要内容（右侧唯一解读来源徽标）+ 目的：去卡中卡灰框，改纯分隔线分层
        Column(
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("主要内容", color = AppColors.TextMuted, style = AppText.MetaStrong)
                if (badge.isNotBlank()) {
                    Spacer(Modifier.weight(1f))
                    BadgeChip(
                        text = badge,
                        fg = badgeColors.first,
                        bg = badgeColors.second,
                        border = badgeColors.third,
                        contentDescription = "解读来源 $badge",
                    )
                }
            }
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = briefContent,
                color = AppColors.TextPrimary,
                style = AppText.Body,
                maxLines = if (expanded) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
            )
            if (!keywords.isNullOrBlank()) {
                Spacer(Modifier.height(Spacing.xs))
                Text(
                    text = keywords,
                    color = AppColors.TextMuted,
                    style = AppText.Meta,
                )
            }
            if (showPurpose) {
                Spacer(Modifier.height(Spacing.sm))
                HairlineDivider()
                Spacer(Modifier.height(Spacing.sm))
                Text("目的", color = AppColors.TextMuted, style = AppText.MetaStrong)
                Spacer(Modifier.height(Spacing.xs))
                Text(
                    text = purposeText,
                    color = if (!briefPurpose.isNullOrBlank()) AppColors.TextPrimary else AppColors.TextSecondary,
                    style = AppText.Body,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 推荐理由 + 行内标签纯文本（无紫色胶囊）
        Spacer(Modifier.height(Spacing.sm))
        Text("推荐理由", color = AppColors.TextMuted, style = AppText.MetaStrong)
        Spacer(Modifier.height(Spacing.xs))
        Text(
            text = reason,
            color = AppColors.TextSecondary,
            style = AppText.Meta,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (rec.matchTags.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = rec.matchTags.take(3).joinToString("  ") { "#$it" },
                color = AppColors.TextMuted,
                style = AppText.Meta,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // 展开态 = 详情：完整原摘要 + 元信息 + AI 免责声明 + 手动 AI 按钮
        if (expanded) {
            Spacer(Modifier.height(Spacing.md))
            HairlineDivider()
            Spacer(Modifier.height(Spacing.sm))
            Text("原文摘要（可核对）", color = AppColors.TextMuted, style = AppText.MetaStrong)
            Spacer(Modifier.height(Spacing.xs))
            SelectionContainer {
                Text(
                    text = rawAbstractDisplay,
                    color = AppColors.TextSecondary,
                    style = AppText.Meta,
                    lineHeight = 18.sp,
                )
            }
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = metaLine,
                color = AppColors.TextMuted,
                style = AppText.Meta,
                lineHeight = 16.sp,
            )
            if (briefKind == RecommendBriefKind.AI) {
                Spacer(Modifier.height(Spacing.xs))
                Text(
                    text = aiDisclaimer,
                    color = AppColors.TextMuted,
                    style = AppText.Meta,
                    lineHeight = 16.sp,
                    modifier = Modifier.semantics { contentDescription = "AI 免责声明 $aiDisclaimer" },
                )
            }
            if (canManualAi) {
                Spacer(Modifier.height(Spacing.sm))
                AppButton(
                    label = when {
                        aiBusy -> "生成中…"
                        briefKind == RecommendBriefKind.AI -> "重新生成中文要点"
                        else -> "生成中文要点"
                    },
                    onClick = onAiBrief,
                    primary = false,
                    icon = AppIcons.Article,
                    tint = AppColors.Accent,
                    loading = aiBusy,
                    enabled = !aiBusy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Spacer(Modifier.height(Spacing.md))
        // 一卡一主操作：左侧 3 个 48dp 图标按钮 + 右侧唯一主按钮
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RecommendIconAction(
                icon = AppIcons.Link,
                label = "原文",
                description = "查看原文",
                onClick = onOpen,
            )
            RecommendIconAction(
                icon = if (rec.isRead) Icons.Filled.CheckCircle else AppIcons.Clock,
                label = if (rec.isRead) "已读" else "未读",
                description = if (rec.isRead) "已读" else "标记已读",
                active = rec.isRead,
                activeColor = AppColors.Success,
                onClick = onToggleRead,
            )
            RecommendIconAction(
                icon = if (rec.isStarred) Icons.Filled.Star else AppIcons.StarOutline,
                label = if (rec.isStarred) "已星标" else "星标",
                description = if (rec.isStarred) "已星标" else "标星",
                active = rec.isStarred,
                activeColor = AppColors.Accent,
                onClick = onToggleStar,
            )
            Spacer(Modifier.weight(1f))
            AppButton(
                label = if (rec.importedToLibrary) "已收藏" else "转入收藏",
                onClick = onImport,
                primary = !rec.importedToLibrary,
                enabled = !rec.importedToLibrary,
                height = Sizes.minTouch,
                modifier = Modifier.widthIn(min = 112.dp),
            )
        }
    }
}

@Composable
private fun RecommendIconAction(
    icon: ImageVector,
    label: String,
    description: String,
    onClick: () -> Unit,
    active: Boolean = false,
    activeColor: Color = AppColors.Accent,
) {
    val interaction = remember { MutableInteractionSource() }
    val tint = if (active) activeColor else AppColors.TextSecondary
    Column(
        modifier = Modifier
            .width(56.dp)
            .height(Sizes.minTouch)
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
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}

@Composable
private fun BadgeChip(
    text: String,
    fg: Color,
    bg: Color,
    border: Color,
    contentDescription: String? = null,
) {
    val shape = RoundedCornerShape(Radius.xs)
    Box(
        modifier = Modifier
            .heightIn(min = 18.dp)
            .clip(shape)
            .background(bg)
            .then(if (border != Color.Transparent) Modifier.border(1.dp, border, shape) else Modifier)
            .then(
                if (contentDescription != null) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = fg,
            style = AppText.Badge,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 设置页「每日推荐」分组（位于 RecommendScreen.kt，不触碰 SettingsActivity.kt）：
 * - 总开关 + 自动刷新 / 后台定期刷新 / 仅 Wi-Fi 后台刷新 / 单一 AI 开关（自动生成中文要点，含英文译题）；
 * - 每源状态：健康灯（灰/绿/黄/红）、上次成功、上次尝试与中文失败原因、最近条目日期、更新节奏、
 *   Crossref「实验性」徽标、科学网 HTTP 原文提示、失败「重试」/从未尝试「立即刷新」；
 * - 中文/英文目录一键添加后立即单源刷新；自定义 RSS/Atom 源；关注关键词；手动立即刷新。
 */
@Composable
fun RecommendSettingsCard(
    repo: ArticleRepository,
    onNotify: (String, MessageKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val coordinator = remember(context) { RecommendRefreshCoordinator.get(context) }
    val manager = remember(repo) { repo.newRecommendManager() }
    val viewModeStore = remember(context) { ViewModeStore(context) }
    val settingsStore = remember(context) { RecommendSettingsStore(context) }
    val scope = rememberCoroutineScope()
    val progress by coordinator.progress.collectAsState()

    var enabled by remember { mutableStateOf(repo.recommendationsEnabled()) }
    var autoRefresh by remember { mutableStateOf(settingsStore.isAutoRefreshEnabled()) }
    var backgroundRefresh by remember { mutableStateOf(settingsStore.isBackgroundRefreshEnabled()) }
    var wifiOnly by remember { mutableStateOf(settingsStore.isWifiOnlyBackground()) }
    var autoBrief by remember { mutableStateOf(viewModeStore.loadAutoBrief()) }
    var aiReady by remember { mutableStateOf(repo.loadAiConfig().isReady) }
    var sources by remember { mutableStateOf<List<FeedSource>>(emptyList()) }
    var latestBySource by remember { mutableStateOf<Map<Long, Long>>(emptyMap()) }
    var keywords by remember { mutableStateOf(repo.keywordsOverride()) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var catalogAdding by remember { mutableStateOf<String?>(null) }
    var sourceBusyId by remember { mutableStateOf<Long?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newUrl by remember { mutableStateOf("") }
    var addError by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    val now = remember(sources, progress.finishedAt) { System.currentTimeMillis() }

    suspend fun reloadSources() {
        val loaded = withContext(Dispatchers.IO) {
            Triple(repo.listFeedSources(), repo.latestItemAtBySource(), repo.loadAiConfig().isReady)
        }
        sources = loaded.first
        latestBySource = loaded.second
        aiReady = loaded.third
    }

    LaunchedEffect(Unit) { reloadSources() }
    LaunchedEffect(progress.finishedAt) {
        if (progress.finishedAt > 0L) {
            reloadSources()
            progress.lastResult?.let {
                statusText = it.message
                statusError = it.kind == MessageKind.ERROR
            }
        }
    }
    LaunchedEffect(progress.aiFinishedAt) {
        if (progress.aiFinishedAt > 0L) reloadSources()
    }

    fun refreshSingle(source: FeedSource) {
        if (sourceBusyId != null) return
        sourceBusyId = source.id
        scope.launch {
            val result = coordinator.refreshSourceAsync(source.id).await()
            sourceBusyId = null
            reloadSources()
            if (result != null) {
                statusText = result.message
                statusError = result.kind == MessageKind.ERROR
                onNotify(result.message, result.kind)
            }
        }
    }

    fun addCatalogSource(src: DatabaseSchema.DefaultFeedSource, label: String) {
        if (catalogAdding != null) return
        catalogAdding = src.url
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { manager.addCustomSource(src.name, src.url, System.currentTimeMillis()) }.getOrNull()
            }
            catalogAdding = null
            when (result) {
                is AddFeedSourceResult.Success -> {
                    reloadSources()
                    onNotify("已添加$label：${result.source.name}，正在立即刷新…", MessageKind.SUCCESS)
                    val refreshed = coordinator.refreshSourceAsync(result.source.id).await()
                    reloadSources()
                    if (refreshed != null) {
                        statusText = refreshed.message
                        statusError = refreshed.kind == MessageKind.ERROR
                        onNotify(refreshed.message, refreshed.kind)
                    }
                }
                is AddFeedSourceResult.Invalid -> onNotify(result.message, MessageKind.WARNING)
                null -> onNotify("添加${label}失败，请重试", MessageKind.ERROR)
            }
        }
    }

    SurfaceCard(modifier = modifier, contentPadding = PaddingValues(Spacing.lg)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = AppIcons.Compass,
                contentDescription = null,
                tint = AppColors.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f)) {
                Text("每日推荐", style = AppText.Section, color = TextMain)
                Spacer(Modifier.height(2.dp))
                Text("arXiv / OpenAlex / 中文源 / 自定义 RSS · 每 6 小时自动刷新", color = TextSub, style = AppText.Meta)
            }
            Switch(
                checked = enabled,
                onCheckedChange = { checked ->
                    enabled = checked
                    repo.setRecommendationsEnabled(checked)
                    coordinator.syncBackgroundSchedule()
                    onNotify(
                        if (checked) "已开启每日推荐，底部导航显示「推荐」" else "已关闭每日推荐，底部导航已恢复 4 栏",
                        MessageKind.SUCCESS,
                    )
                },
                modifier = Modifier
                    .heightIn(min = Sizes.minTouch)
                    .semantics { contentDescription = "启用每日推荐" },
                colors = switchColors(),
            )
        }

        Spacer(Modifier.height(Spacing.md))
        HairlineDivider()
        Spacer(Modifier.height(Spacing.md))

        // ----- 总开关区：刷新策略 + 单一 AI 开关 -----
        SettingsSwitchRow(
            title = "自动刷新（约每 6 小时）",
            subtitle = "冷启动 / 回前台 / 进入推荐页时，距上次成功 ≥6 小时且失败已满 30 分钟的源自动静默刷新；" +
                "硬失败（4xx/非订阅源/超大等）24 小时后再试",
            checked = autoRefresh,
            enabled = enabled,
            desc = "自动刷新",
            onChange = { checked ->
                autoRefresh = checked
                settingsStore.setAutoRefreshEnabled(checked)
                coordinator.syncBackgroundSchedule()
                onNotify(if (checked) "已开启自动刷新" else "已关闭自动刷新", MessageKind.SUCCESS)
            },
        )
        SettingsSwitchRow(
            title = "后台定期刷新（由系统调度，可能延后）",
            subtitle = "JobScheduler 每 6 小时周期，联网且电量不低时执行；后台绝不调用 AI",
            checked = backgroundRefresh,
            enabled = enabled && autoRefresh,
            desc = "后台定期刷新",
            onChange = { checked ->
                backgroundRefresh = checked
                settingsStore.setBackgroundRefreshEnabled(checked)
                coordinator.syncBackgroundSchedule()
                onNotify(if (checked) "已开启后台定期刷新" else "已关闭后台定期刷新", MessageKind.SUCCESS)
            },
        )
        SettingsSwitchRow(
            title = "仅 Wi-Fi 时后台刷新",
            subtitle = "关闭时允许移动网络后台刷新（单次流量通常 <600KB）",
            checked = wifiOnly,
            enabled = enabled && autoRefresh && backgroundRefresh,
            desc = "仅 Wi-Fi 后台刷新",
            onChange = { checked ->
                wifiOnly = checked
                settingsStore.setWifiOnlyBackground(checked)
                coordinator.syncBackgroundSchedule()
                onNotify(if (checked) "后台刷新仅在 Wi-Fi 下执行" else "后台刷新允许移动网络", MessageKind.SUCCESS)
            },
        )
        SettingsSwitchRow(
            title = "自动生成中文要点（含英文译题）",
            subtitle = if (aiReady) {
                "每次刷新最多 8 条、每批 4 条，消耗 AI 额度；关闭后仍可手动生成；失败保留本地摘要"
            } else {
                "未配置 AI：英文论文显示原文摘要摘录（未翻译）；在设置中配置 AI 后可自动生成中文要点"
            },
            checked = autoBrief && aiReady,
            enabled = aiReady,
            desc = "自动生成中文要点",
            onChange = { checked ->
                autoBrief = checked
                viewModeStore.saveAutoBrief(checked)
                onNotify(if (checked) "已开启自动生成中文要点" else "已关闭自动生成中文要点", MessageKind.SUCCESS)
            },
        )

        Spacer(Modifier.height(Spacing.sm))
        HairlineDivider()
        Spacer(Modifier.height(Spacing.md))
        Text(
            text = if (progress.running && progress.trigger == com.xinzhishi.app.data.RefreshTrigger.MANUAL) {
                "正在刷新推荐（${progress.done}/${progress.total}）…"
            } else {
                "推荐源（按标签匹配，勾选启停；共 ${sources.count { it.enabled }}/${sources.size} 个启用）"
            },
            color = TextSub, style = AppText.MetaStrong, fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(Spacing.xs))

        if (sources.isEmpty()) {
            Text("正在加载推荐源…", color = TextDim, style = AppText.Meta, modifier = Modifier.padding(vertical = Spacing.sm))
        } else {
            sources.forEach { source ->
                RecommendSourceRow(
                    source = source,
                    latestItemAt = latestBySource[source.id],
                    now = now,
                    busy = sourceBusyId == source.id,
                    onToggle = { checked ->
                        scope.launch {
                            withContext(Dispatchers.IO) { repo.updateFeedSourceEnabled(source.id, checked) }
                            reloadSources()
                            if (checked) refreshSingle(source.copy(enabled = true))
                        }
                    },
                    onDelete = {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { manager.deleteCustomSource(source.id) }
                            reloadSources()
                            onNotify(
                                if (ok) "已删除推荐源：${source.name}" else "删除失败",
                                if (ok) MessageKind.SUCCESS else MessageKind.ERROR,
                            )
                        }
                    },
                    onRefresh = { refreshSingle(source) },
                )
                HairlineDivider(modifier = Modifier.padding(vertical = Spacing.xs))
            }
        }

        Spacer(Modifier.height(Spacing.sm))
        AppButton(
            label = "添加自定义 RSS / Atom 源",
            onClick = {
                newName = ""
                newUrl = ""
                addError = null
                showAddDialog = true
            },
            primary = false,
            icon = Icons.Filled.Add,
            tint = Accent,
            modifier = Modifier.fillMaxWidth(),
        )

        // ----- 中文源目录（一键添加） -----
        val zhCatalog = DatabaseSchema.ZH_CATALOG_FEED_SOURCES
        if (zhCatalog.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.md))
            HairlineDivider()
            Spacer(Modifier.height(Spacing.md))
            Text("中文源目录（一键添加）", color = TextSub, style = AppText.MetaStrong, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(Spacing.xs))
            Text(
                "中文科研 / 科技 RSS · Atom 源，添加后立即单源刷新；科学网新闻条目原文为 HTTP，点击将交外部浏览器打开。",
                color = TextSub, style = AppText.Meta,
            )
            Spacer(Modifier.height(Spacing.xs))
            zhCatalog.forEach { src ->
                CatalogSourceRow(
                    src = src,
                    subscribed = sources.any { it.url.equals(src.url, ignoreCase = true) },
                    adding = catalogAdding == src.url,
                    anyAdding = catalogAdding != null,
                    onAdd = { addCatalogSource(src, "中文源") },
                )
            }
        }

        // ----- 英文科研源目录（一键添加） -----
        val enCatalog = DatabaseSchema.EN_CATALOG_FEED_SOURCES
        if (enCatalog.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.md))
            HairlineDivider()
            Spacer(Modifier.height(Spacing.md))
            Text("英文科研源目录（一键添加）", color = TextSub, style = AppText.MetaStrong, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(Spacing.xs))
            Text(
                "英文科普 RSS（Phys.org 化学 / 纳米），添加后立即单源刷新；未配置 AI 时英文摘要按原文摘录展示。",
                color = TextSub, style = AppText.Meta,
            )
            Spacer(Modifier.height(Spacing.xs))
            enCatalog.forEach { src ->
                CatalogSourceRow(
                    src = src,
                    subscribed = sources.any { it.url.equals(src.url, ignoreCase = true) },
                    adding = catalogAdding == src.url,
                    anyAdding = catalogAdding != null,
                    onAdd = { addCatalogSource(src, "英文源") },
                )
            }
        }

        Spacer(Modifier.height(Spacing.md))
        HairlineDivider()
        Spacer(Modifier.height(Spacing.md))
        Text("关注关键词覆盖（可选）", color = TextSub, style = AppText.MetaStrong, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(Spacing.xs))
        Text(
            "逗号或空格分隔；留空则按收藏标签权重自动匹配（如 battery, electrochemistry）",
            color = TextSub,
            style = AppText.Meta,
        )
        Spacer(Modifier.height(Spacing.sm))
        OutlinedTextField(
            value = keywords,
            onValueChange = { keywords = it },
            placeholder = { Text("例如：锂硫电池, 电化学, battery", style = AppText.Meta) },
            singleLine = true,
            shape = RoundedCornerShape(Radius.control),
            colors = appTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = "关注关键词" },
        )
        Spacer(Modifier.height(Spacing.sm))
        AppButton(
            label = "保存关键词",
            onClick = {
                repo.saveKeywordsOverride(keywords)
                onNotify("关注关键词已保存", MessageKind.SUCCESS)
            },
            primary = false,
            tint = Accent,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(Spacing.md))
        AppButton(
            label = if (progress.running) "正在刷新推荐…" else "立即刷新推荐",
            onClick = {
                if (!progress.running) {
                    statusText = "正在刷新推荐…"
                    statusError = false
                    scope.launch {
                        val result = coordinator.refreshAsync().await()
                        if (result != null) {
                            statusText = result.message
                            statusError = result.kind == MessageKind.ERROR
                            reloadSources()
                            onNotify(result.message, result.kind)
                        }
                    }
                }
            },
            primary = true,
            loading = progress.running,
            enabled = !progress.running,
            modifier = Modifier.fillMaxWidth(),
        )
        statusText?.let { message ->
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = message,
                color = if (statusError) errorTextColor() else TextSub,
                style = AppText.Meta,
            )
        }
        Spacer(Modifier.height(Spacing.xs))
        Text(
            "公开合法免登录源，不抓取微信封闭内容；未配置 AI Key 时不生成 AI 要点，英文论文诚实显示摘要原文摘录（未翻译）。" +
                "后台刷新由系统调度，可能因省电策略延后；打开 App 会自动补刷。",
            color = TextSub,
            style = AppText.Meta,
        )
    }

    if (showAddDialog) {
        AppDialog(
            onDismissRequest = { if (!adding) showAddDialog = false },
            title = "添加 RSS / Atom 源",
            content = {
                Column {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = {
                            newName = it
                            addError = null
                        },
                        label = { Text("名称") },
                        placeholder = { Text("例如：ScienceDaily 能源", style = AppText.Body) },
                        singleLine = true,
                        shape = RoundedCornerShape(Radius.control),
                        colors = appTextFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "推荐源名称" },
                    )
                    Spacer(Modifier.height(Spacing.sm))
                    OutlinedTextField(
                        value = newUrl,
                        onValueChange = {
                            newUrl = it
                            addError = null
                        },
                        label = { Text("RSS / Atom 地址") },
                        placeholder = { Text("https://example.com/feed.xml", style = AppText.Body) },
                        singleLine = true,
                        shape = RoundedCornerShape(Radius.control),
                        colors = appTextFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "RSS / Atom 地址" },
                    )
                    if (addError != null) {
                        Spacer(Modifier.height(Spacing.sm))
                        Text(addError.orEmpty(), color = errorTextColor(), style = AppText.Meta)
                    }
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        "仅支持 https:// 公网地址；本应用禁用明文 HTTP，内网、本机地址或 javascript:/file:/content: 等协议会被拒绝。",
                        color = TextDim,
                        style = AppText.Meta,
                    )
                }
            },
            footer = {
                DialogTextButton("取消", onClick = { if (!adding) showAddDialog = false })
                Spacer(Modifier.width(Spacing.sm))
                DialogPrimaryButton(
                    label = if (adding) "添加中…" else "添加",
                    enabled = !adding,
                    onClick = {
                        if (adding) return@DialogPrimaryButton
                        adding = true
                        addError = null
                        scope.launch {
                            when (val result = withContext(Dispatchers.IO) { manager.addCustomSource(newName, newUrl) }) {
                                is AddFeedSourceResult.Success -> {
                                    adding = false
                                    showAddDialog = false
                                    reloadSources()
                                    onNotify("已添加推荐源：${result.source.name}，正在立即刷新…", MessageKind.SUCCESS)
                                    val refreshed = coordinator.refreshSourceAsync(result.source.id).await()
                                    reloadSources()
                                    if (refreshed != null) {
                                        statusText = refreshed.message
                                        statusError = refreshed.kind == MessageKind.ERROR
                                        onNotify(refreshed.message, refreshed.kind)
                                    }
                                }
                                is AddFeedSourceResult.Invalid -> {
                                    adding = false
                                    addError = result.message
                                }
                            }
                        }
                    },
                )
            },
        )
    }
}

@Composable
private fun switchColors() = SwitchDefaults.colors(
    checkedThumbColor = AppColors.OnAccent,
    checkedTrackColor = AppColors.Accent,
    checkedBorderColor = AppColors.Accent,
    uncheckedThumbColor = AppColors.TextSecondary,
    uncheckedTrackColor = AppColors.Surface3,
    uncheckedBorderColor = AppColors.ControlBorder,
    // 禁用态接近启用未选态（仅轻微降低存在感），避免同一卡片里开关「长得不一样」
    disabledCheckedThumbColor = AppColors.OnAccent.copy(alpha = 0.88f),
    disabledCheckedTrackColor = AppColors.Accent.copy(alpha = 0.78f),
    disabledCheckedBorderColor = AppColors.Accent.copy(alpha = 0.78f),
    disabledUncheckedThumbColor = AppColors.TextSecondary.copy(alpha = 0.85f),
    disabledUncheckedTrackColor = AppColors.Surface3,
    disabledUncheckedBorderColor = AppColors.ControlBorder.copy(alpha = 0.88f),
)

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    desc: String,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.minTouch)
            .padding(vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = if (enabled) AppColors.TextPrimary else AppColors.TextMuted,
                style = AppText.BodyStrong,
                fontWeight = FontWeight.W500,
            )
            Spacer(Modifier.height(Spacing.xs))
            Text(
                subtitle,
                color = AppColors.TextMuted,
                style = AppText.Meta,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(Spacing.md))
        Switch(
            checked = checked,
            onCheckedChange = if (enabled) onChange else null,
            enabled = enabled,
            modifier = Modifier
                .heightIn(min = Sizes.minTouch)
                .semantics { contentDescription = desc },
            colors = switchColors(),
        )
    }
}

@Composable
private fun RecommendSourceRow(
    source: FeedSource,
    latestItemAt: Long?,
    now: Long,
    busy: Boolean,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onRefresh: () -> Unit,
) {
    val health = RecommendRefreshPolicy.healthOf(source, now)
    val healthLabel = RecommendRefreshPolicy.healthLabel(health)
    val errorText = if (health == SourceHealth.ERROR) RecommendRefreshPolicy.errorTextOf(source) else null
    val errColor = errorTextColor()
    var expanded by rememberSaveable(source.id) { mutableStateOf(false) }
    val safeFetchedAt = remember(source.lastFetchedAt, now) {
        RecommendRefreshPolicy.clampDisplayTimestamp(source.lastFetchedAt, now)
    }
    val safeAttempt = remember(source.lastAttemptAt, now) {
        RecommendRefreshPolicy.clampDisplayTimestamp(source.lastAttemptAt, now)
    }
    val safeLatestItemAt = remember(latestItemAt, now) {
        RecommendRefreshPolicy.clampDisplayTimestamp(latestItemAt, now)
    }
    val rhythm = RecommendRefreshPolicy.rhythmFor(source)
    val latestDate = safeLatestItemAt?.let { DateFormats.formatDate(it) }
    val collapsed = RecommendSourceSummaryPolicy.collapsedLine(
        healthLabel = healthLabel,
        errorText = errorText,
        latestItemDate = latestDate,
        rhythm = rhythm,
    )
    val details = remember(expanded, safeFetchedAt, safeAttempt, errorText, latestDate, rhythm, source.id) {
        RecommendSourceSummaryPolicy.detailLines(
            lastSuccess = safeFetchedAt?.let { DateFormats.formatDateTime(it) },
            lastAttempt = safeAttempt?.let { DateFormats.formatDateTime(it) },
            errorText = errorText,
            latestItemDate = latestDate,
            rhythm = rhythm,
            note = RecommendRefreshPolicy.noteFor(source),
        )
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.sm)
            .semantics {
                contentDescription = "推荐源 ${source.name} ${healthLabel}"
            },
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Box(
                modifier = Modifier.size(Sizes.minTouch),
                contentAlignment = Alignment.Center,
            ) {
                Checkbox(
                    checked = source.enabled,
                    onCheckedChange = onToggle,
                    colors = CheckboxDefaults.colors(
                        checkedColor = AppColors.Accent,
                        checkmarkColor = AppColors.OnAccent,
                        uncheckedColor = AppColors.ControlBorder,
                    ),
                    modifier = Modifier
                        .heightIn(min = Sizes.minTouch)
                        .semantics { contentDescription = "启用 ${source.name}" },
                )
            }
            Spacer(Modifier.width(Spacing.xs))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = Sizes.minTouch)
                    .clip(RoundedCornerShape(Radius.sm))
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .semantics {
                        contentDescription = "推荐源 ${source.name} ${healthLabel} " +
                            if (expanded) "点击收起详情" else "点击展开详情"
                        role = Role.Button
                    }
                    .padding(vertical = Spacing.xs),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(healthDotColor(health)),
                    )
                    Spacer(Modifier.width(Spacing.sm))
                    Text(
                        text = source.name,
                        color = AppColors.TextPrimary,
                        style = AppText.BodyStrong,
                        fontWeight = FontWeight.W600,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    // 源名与类型名相同（arXiv/OpenAlex/Crossref）时不重复展示，给 1.5× 字号留出空间
                    if (!source.typeLabel.equals(source.name, ignoreCase = true)) {
                        Spacer(Modifier.width(Spacing.sm))
                        Text(source.typeLabel, color = AppColors.Accent, style = AppText.Badge, fontWeight = FontWeight.W500)
                    }
                    if (source.isExperimental) {
                        Spacer(Modifier.width(Spacing.xs))
                        BadgeChip(
                            text = "实验性",
                            fg = AppColors.TextSecondary,
                            bg = AppColors.Surface2,
                            border = AppColors.Hairline,
                            contentDescription = "${source.name} 实验性",
                        )
                    }
                    Spacer(Modifier.width(Spacing.xs))
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = AppColors.TextMuted,
                        modifier = Modifier
                            .size(16.dp)
                            .graphicsLayer { rotationZ = if (expanded) 180f else 0f },
                    )
                }
                Spacer(Modifier.height(Spacing.xs))
                Text(
                    text = collapsed,
                    color = if (health == SourceHealth.ERROR) errColor else AppColors.TextSecondary,
                    style = AppText.Meta,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (expanded) {
                    Spacer(Modifier.height(Spacing.xs))
                    details.forEach { line ->
                        Text(
                            text = line,
                            color = if (line.contains(errorText.orEmpty()) && errorText != null) errColor else AppColors.TextMuted,
                            style = AppText.Meta,
                        )
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                if (source.enabled && (health == SourceHealth.ERROR || health == SourceHealth.NEVER || health == SourceHealth.STALE_WARN || health == SourceHealth.STALE_EXPIRED)) {
                    val label = if (health == SourceHealth.NEVER) "立即刷新" else "重试"
                    val retryShape = RoundedCornerShape(Radius.sm)
                    Box(
                        modifier = Modifier
                            .heightIn(min = Sizes.minTouch)
                            .widthIn(min = Sizes.minTouch)
                            .clip(retryShape)
                            .background(AppColors.Accent.copy(alpha = 0.12f))
                            .clickable(enabled = !busy, role = Role.Button, onClick = onRefresh)
                            .padding(horizontal = Spacing.md)
                            .semantics { contentDescription = "$label ${source.name}" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (busy) "刷新中…" else label,
                            color = if (busy) AppColors.TextMuted else AppColors.Accent,
                            style = AppText.Badge,
                            fontWeight = FontWeight.W600,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.height(Spacing.xs))
                }
                if (RecommendRefreshPolicy.isDeletableCustom(source)) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = Sizes.minTouch)
                            .widthIn(min = Sizes.minTouch)
                            .clip(RoundedCornerShape(Radius.sm))
                            .clickable(role = Role.Button, onClick = onDelete)
                            .padding(horizontal = Spacing.sm)
                            .semantics { contentDescription = "删除 ${source.name}" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "删除",
                            color = errColor,
                            style = AppText.Meta,
                            fontWeight = FontWeight.W500,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogSourceRow(
    src: DatabaseSchema.DefaultFeedSource,
    subscribed: Boolean,
    adding: Boolean,
    anyAdding: Boolean,
    onAdd: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = Sizes.minTouch).padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = src.name,
                    color = AppColors.TextPrimary,
                    style = AppText.BodyStrong,
                    fontWeight = FontWeight.W600,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(Spacing.sm))
                Text(
                    text = src.type.uppercase(),
                    color = AppColors.Accent,
                    style = AppText.Badge,
                    fontWeight = FontWeight.W500,
                )
            }
            Text(
                text = src.url,
                color = AppColors.TextMuted,
                style = AppText.Meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (src.note.isNotBlank()) {
                Text(
                    text = src.note,
                    color = AppColors.TextMuted,
                    style = AppText.Meta,
                )
            } else if (src.rhythm.isNotBlank()) {
                Text(
                    text = "节奏：${src.rhythm}",
                    color = AppColors.TextMuted,
                    style = AppText.Meta,
                )
            }
        }
        Spacer(Modifier.width(Spacing.sm))
        if (subscribed) {
            Box(
                modifier = Modifier
                    .heightIn(min = Sizes.minTouch)
                    .widthIn(min = Sizes.minTouch)
                    .clip(RoundedCornerShape(Radius.sm))
                    .semantics { contentDescription = "${src.name} 已添加" },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "已添加",
                    color = AppColors.Success,
                    style = AppText.Meta,
                    fontWeight = FontWeight.W500,
                    modifier = Modifier
                        .clip(RoundedCornerShape(Radius.sm))
                        .background(AppColors.Success.copy(alpha = 0.12f))
                        .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                )
            }
        } else {
            val interaction = remember(src.url) { MutableInteractionSource() }
            val buttonShape = RoundedCornerShape(Radius.sm)
            Box(
                modifier = Modifier
                    .heightIn(min = Sizes.minTouch)
                    .widthIn(min = Sizes.minTouch)
                    .clip(buttonShape)
                    .background(AppColors.Accent.copy(alpha = 0.12f))
                    .border(1.dp, AppColors.Hairline, buttonShape)
                    .clickable(
                        interactionSource = interaction,
                        indication = ripple(color = AppColors.Accent),
                        enabled = !anyAdding,
                        role = Role.Button,
                        onClick = onAdd,
                    )
                    .padding(horizontal = Spacing.md)
                    .semantics { contentDescription = "一键添加 ${src.name}" },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (adding) "添加中…" else "一键添加",
                    color = AppColors.Accent,
                    style = AppText.Badge,
                    fontWeight = FontWeight.W600,
                    maxLines = 1,
                )
            }
        }
    }
}

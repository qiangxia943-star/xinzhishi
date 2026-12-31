package com.xinzhishi.app

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xinzhishi.app.data.AiConfig
import com.xinzhishi.app.data.AppDatabase
import com.xinzhishi.app.data.ArticleRepository
import com.xinzhishi.app.data.BackupValidator
import com.xinzhishi.app.data.LibraryStats
import com.xinzhishi.app.data.MessageKind
import com.xinzhishi.app.data.ThemeMode
import com.xinzhishi.app.data.ViewModeStore
import com.xinzhishi.app.ui.Accent
import com.xinzhishi.app.ui.AccentDark
import com.xinzhishi.app.ui.AmbientBackground
import com.xinzhishi.app.ui.AppBg
import com.xinzhishi.app.ui.AppButton
import com.xinzhishi.app.ui.AppColors
import com.xinzhishi.app.ui.AppDialog
import com.xinzhishi.app.ui.AppIcons
import com.xinzhishi.app.ui.AppLoadingState
import com.xinzhishi.app.ui.AppSnackbarHost
import com.xinzhishi.app.ui.AppSnackbarVisuals
import com.xinzhishi.app.ui.AppText
import com.xinzhishi.app.ui.Border
import com.xinzhishi.app.ui.CardBg
import com.xinzhishi.app.ui.DateFormats
import com.xinzhishi.app.ui.Danger
import com.xinzhishi.app.ui.DialogPrimaryButton
import com.xinzhishi.app.ui.DialogTextButton
import com.xinzhishi.app.ui.HairlineDivider
import com.xinzhishi.app.ui.Motion
import com.xinzhishi.app.ui.Radius
import com.xinzhishi.app.ui.RecommendSettingsCard
import com.xinzhishi.app.ui.SecondaryTopBar
import com.xinzhishi.app.ui.Sizes
import com.xinzhishi.app.ui.Spacing
import com.xinzhishi.app.ui.SurfaceCard
import com.xinzhishi.app.ui.Success
import com.xinzhishi.app.ui.TextDim
import com.xinzhishi.app.ui.TextMain
import com.xinzhishi.app.ui.TextSub
import com.xinzhishi.app.ui.UpdateDialog
import com.xinzhishi.app.ui.Warning
import com.xinzhishi.app.ui.XinZhiShiTheme
import com.xinzhishi.app.ui.appTextFieldColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            XinZhiShiTheme {
                Box(Modifier.fillMaxSize()) {
                    AmbientBackground()
                    SettingsContent(onBack = { finish() })
                }
            }
        }
    }
}

private data class SettingsMessage(
    val id: Long,
    val text: String,
    val kind: MessageKind = MessageKind.INFO,
)

/** 设置页 AI 配置显示状态：未配置 / 已配置（未联网验证）/ 已连接（本次会话验证成功）/ 验证失败 */
private enum class AiConnState { UNCONFIGURED, CONFIGURED, CONNECTED, FAILED }

private enum class AiVerifyState { NONE, CONNECTED, FAILED }

/**
 * 设置内容：既用于独立 SettingsActivity，也嵌入主界面底部「我的」页签。
 * 清空/导入由 Repository 应用级作用域执行，成功后经 DataRefreshBus 通知 MainViewModel 刷新全部 Tab，
 * 不依赖会随切页销毁的 Composable 回调/协程作用域。
 */
@Composable
fun SettingsContent(
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val repo = remember { ArticleRepository(context) }
    val initial = remember { repo.loadAiConfig() }
    var tab by remember { mutableStateOf(0) }
    var showUpdateDialog by remember { mutableStateOf(false) }

    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var model by remember { mutableStateOf(initial.model) }
    var savedTriple by remember { mutableStateOf(Triple(initial.baseUrl, initial.apiKey, initial.model)) }
    var aiExpanded by remember { mutableStateOf(false) }
    var manualMode by remember { mutableStateOf(false) }
    var showApiKey by remember { mutableStateOf(false) }
    var fetchingModels by remember { mutableStateOf(false) }
    var modelError by remember { mutableStateOf<String?>(repo.aiStorageError()) }
    var availableModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var showModelPicker by remember { mutableStateOf(false) }
    var modelSearch by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<SettingsMessage?>(null) }
    var messageSeq by remember { mutableStateOf(0L) }
    var verifyState by remember { mutableStateOf(AiVerifyState.NONE) }
    var verifyPair by remember { mutableStateOf<Pair<String, String>?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val savedConfigured = savedTriple.first.isNotBlank() && savedTriple.second.isNotBlank() && savedTriple.third.isNotBlank()
    val savedPair = savedTriple.first to savedTriple.second
    // 状态头始终反映「已保存」的配置，不把未保存/被校验拒绝的表单内容误显示为已配置
    val displayPair = savedPair
    val displayConfigured = savedConfigured
    val displayState = when {
        !displayConfigured -> AiConnState.UNCONFIGURED
        verifyPair == displayPair && verifyState == AiVerifyState.CONNECTED -> AiConnState.CONNECTED
        verifyPair == displayPair && verifyState == AiVerifyState.FAILED -> AiConnState.FAILED
        else -> AiConnState.CONFIGURED
    }
    val displayModel = savedTriple.third

    fun resetVerify() {
        verifyState = AiVerifyState.NONE
        verifyPair = null
        modelError = null
    }

    fun setAiExpanded(expanded: Boolean) {
        aiExpanded = expanded
        // 收起 AI 配置面板时自动重新遮蔽 API Key（切回密码掩码）
        if (!expanded) showApiKey = false
    }

    fun notify(text: String, kind: MessageKind = MessageKind.INFO) {
        messageSeq += 1
        message = SettingsMessage(messageSeq, text, kind)
    }

    LaunchedEffect(message?.id) {
        val m = message ?: return@LaunchedEffect
        snackbarHostState.currentSnackbarData?.dismiss()
        snackbarHostState.showSnackbar(
            AppSnackbarVisuals(message = m.text, kind = m.kind),
        )
        if (message?.id == m.id) message = null
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            exporting = true
            scope.launch {
                try {
                    // 不依赖 remember 的临时内容：拿到 URI 后重新从仓库生成并校验，
                    // 打开文件选择器期间即使 Activity 重建也不会写出 0 字节内容。
                    val check = withContext(Dispatchers.IO) {
                        val json = repo.exportJson()
                        val validation = BackupValidator.validateExport(json)
                        if (!validation.valid) {
                            throw IllegalStateException("导出内容校验失败：${validation.error ?: "结构异常"}")
                        }
                        val bytes = json.toByteArray(Charsets.UTF_8)
                        if (bytes.isEmpty()) throw IllegalStateException("导出内容为空")
                        val resolver = context.contentResolver
                        val out = resolver.openOutputStream(uri, "wt")
                            ?: throw IllegalStateException("无法打开保存位置")
                        out.use { stream ->
                            stream.write(bytes)
                            stream.flush()
                        }
                        // 回读校验：写入文件必须非空且是结构完整的备份 JSON
                        val written = resolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: throw IllegalStateException("无法回读导出文件")
                        if (written.isEmpty()) throw IllegalStateException("写入的文件为空（0 字节）")
                        val writtenCheck = BackupValidator.validateExport(String(written, Charsets.UTF_8))
                        if (!writtenCheck.valid) {
                            throw IllegalStateException("写入文件校验失败：${writtenCheck.error ?: "内容不完整"}")
                        }
                        writtenCheck
                    }
                    notify(
                        "备份已导出（${check.articleCount} 篇文章 / ${check.folderCount} 个文件夹 / ${check.annotationCount} 条划线批注）",
                        MessageKind.SUCCESS,
                    )
                } catch (e: Exception) {
                    notify("导出失败：${e.message ?: "请换一个保存位置重试"}", MessageKind.ERROR)
                } finally {
                    exporting = false
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null && !importing && !clearing) {
            importing = true
            repo.importJsonFromUriAsync(uri) { outcome ->
                importing = false
                outcome.onSuccess { result ->
                    notify(
                        "已导入 ${result.importedArticles} 篇文章、${result.importedAnnotations} 条划线批注；" +
                            "跳过 ${result.skippedArticles} 篇、跳过 ${result.skippedAnnotations} 条；" +
                            "冲突 ${result.conflictedAnnotations} 条（保留本地）",
                        MessageKind.SUCCESS,
                    )
                }.onFailure { e ->
                    notify("导入失败：${e.message ?: "文件格式不正确"}", MessageKind.ERROR)
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (onBack != null) {
                SecondaryTopBar(title = "设置", onBack = onBack)
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .height(Sizes.topBar)
                        .padding(horizontal = Spacing.lg),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("设置", style = AppText.Title, color = AppColors.Gray50)
                }
            }
            SettingsTabs(selected = tab, onSelect = { tab = it })
            Crossfade(targetState = tab, animationSpec = tween(180), label = "settingsTab") { page ->
                if (page == 0) {
                    BasicSettingsPage(
                        repo = repo,
                        baseUrl = baseUrl,
                        onBaseUrlChange = { baseUrl = it; resetVerify() },
                        apiKey = apiKey,
                        onApiKeyChange = { apiKey = it; resetVerify() },
                        model = model,
                        onModelChange = { model = it; resetVerify() },
                        showApiKey = showApiKey,
                        onToggleShowApiKey = { showApiKey = !showApiKey },
                        statusModel = displayModel,
                        statusState = displayState,
                        aiExpanded = aiExpanded,
                        onToggleAiExpanded = { setAiExpanded(!aiExpanded) },
                        manualMode = manualMode,
                        onManualMode = { manualMode = !manualMode; modelError = null },
                        fetchingModels = fetchingModels,
                        modelError = modelError,
                        onFetchModels = {
                            if (baseUrl.isBlank()) {
                                modelError = "请先填写 Base URL"
                                notify("请先填写 Base URL", MessageKind.ERROR)
                                return@BasicSettingsPage
                            }
                            val urlCheck = com.xinzhishi.app.data.AiEndpointPolicy.validateBaseUrl(
                                baseUrl,
                                debugBuild = BuildConfig.DEBUG,
                            )
                            com.xinzhishi.app.data.AiEndpointPolicy.errorMessage(urlCheck)?.let { err ->
                                modelError = err
                                notify(err, MessageKind.ERROR)
                                return@BasicSettingsPage
                            }
                            val attemptPair = baseUrl.trim() to apiKey.trim()
                            fetchingModels = true
                            modelError = null
                            scope.launch {
                                val result = repo.fetchAvailableModels(baseUrl, apiKey)
                                fetchingModels = false
                                if (result.models.isNotEmpty()) {
                                    verifyPair = attemptPair
                                    verifyState = AiVerifyState.CONNECTED
                                    availableModels = result.models
                                    modelSearch = ""
                                    showModelPicker = true
                                    notify("已获取 ${result.models.size} 个模型", MessageKind.SUCCESS)
                                } else {
                                    val err = result.error ?: "获取模型列表失败"
                                    verifyPair = attemptPair
                                    verifyState = AiVerifyState.FAILED
                                    modelError = err
                                    notify(err, MessageKind.ERROR)
                                }
                            }
                        },
                        onSave = {
                            val b = baseUrl.trim()
                            val k = apiKey.trim()
                            val m = model.trim()
                            val anyFilled = b.isNotEmpty() || k.isNotEmpty() || m.isNotEmpty()
                            if (anyFilled && (b.isEmpty() || k.isEmpty() || m.isEmpty())) {
                                val err = "Base URL、API Key、模型名称需同时填写，或全部留空关闭 AI"
                                modelError = err
                                notify(err, MessageKind.ERROR)
                            } else {
                                val urlCheck = if (b.isNotEmpty()) {
                                    com.xinzhishi.app.data.AiEndpointPolicy.validateBaseUrl(b, debugBuild = BuildConfig.DEBUG)
                                } else {
                                    com.xinzhishi.app.data.AiUrlCheck.Allowed
                                }
                                val urlErr = com.xinzhishi.app.data.AiEndpointPolicy.errorMessage(urlCheck)
                                if (urlErr != null) {
                                    modelError = urlErr
                                    notify(urlErr, MessageKind.ERROR)
                                } else {
                                try {
                                    repo.saveAiConfig(AiConfig(b, k, m))
                                    modelError = null
                                    baseUrl = b
                                    apiKey = k
                                    model = m
                                    savedTriple = Triple(b, k, m)
                                    manualMode = false
                                    setAiExpanded(false)
                                    notify("AI 设置已保存", MessageKind.SUCCESS)
                                } catch (e: Exception) {
                                    val err = e.message ?: "保存 AI 设置失败"
                                    modelError = err
                                    notify(err, MessageKind.ERROR)
                                }
                                }
                            }
                        },
                        importing = importing,
                        exporting = exporting,
                        clearing = clearing,
                        onExport = {
                            if (!importing && !clearing && !exporting) {
                                val stamp = DateFormats.formatBackupStamp(System.currentTimeMillis())
                                exportLauncher.launch("微信公众号科研备份-$stamp.json")
                            }
                        },
                        onImport = {
                            if (!importing && !clearing && !exporting) {
                                importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                            }
                        },
                        onClearClick = {
                            if (!importing && !clearing && !exporting) showClearConfirm = true
                        },
                        onOpenUpdate = { showUpdateDialog = true },
                        onNotify = { text, kind -> notify(text, kind) },
                    )
                } else {
                    AdvancedSettingsPage(repo = repo)
                }
            }
        }
        AppSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (onBack != null) Spacing.md else Spacing.sm),
        )
    }

    if (showUpdateDialog) {
        UpdateDialog(
            onDismiss = { showUpdateDialog = false },
            onNotify = { text, kind -> notify(text, kind) },
        )
    }

    if (showModelPicker) {
        val keyword = modelSearch.trim()
        val filtered = if (keyword.isEmpty()) availableModels else availableModels.filter { it.contains(keyword, ignoreCase = true) }
        AppDialog(
            onDismissRequest = { showModelPicker = false },
            title = "选择模型",
            content = {
                OutlinedTextField(
                    value = modelSearch,
                    onValueChange = { modelSearch = it },
                    placeholder = { Text("搜索模型", style = AppText.Body) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = null,
                            tint = TextDim,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    trailingIcon = {
                        if (modelSearch.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(Sizes.minTouch)
                                    .clip(CircleShape)
                                    .clickable { modelSearch = "" }
                                    .semantics { contentDescription = "清除模型搜索" },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = null,
                                    tint = TextSub,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(Radius.control),
                    colors = appTextFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (model.isNotBlank() && model !in availableModels) {
                    Spacer(Modifier.height(Spacing.sm))
                    Text(
                        text = "当前手填模型：$model（不在上游列表）",
                        color = Warning,
                        fontSize = 12.sp,
                    )
                }
                Spacer(Modifier.height(Spacing.sm))
                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("没有匹配的模型", color = TextSub, style = AppText.Body)
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        items(filtered, key = { it }) { item ->
                            val selected = item == model
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .padding(vertical = 2.dp)
                                    .clip(RoundedCornerShape(Radius.control))
                                    .background(if (selected) Accent.copy(alpha = 0.12f) else Color.Transparent)
                                    .clickable(
                                        role = Role.Button,
                                        onClick = {
                                            model = item
                                            manualMode = false
                                            modelError = null
                                            showModelPicker = false
                                            notify("已选择模型：$item", MessageKind.SUCCESS)
                                        },
                                    )
                                    .semantics { contentDescription = "模型 $item" }
                                    .padding(horizontal = Spacing.md),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = item,
                                    color = if (selected) Accent else TextMain,
                                    fontSize = 14.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = "当前模型",
                                        tint = Accent,
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            },
            footer = {
                DialogTextButton("关闭", onClick = { showModelPicker = false })
            },
        )
    }

    if (showClearConfirm) {
        AppDialog(
            onDismissRequest = { showClearConfirm = false },
            title = "清空所有数据",
            content = {
                Text(
                    text = "将删除所有收藏文章、文件夹、本地封面以及 AI 帮读/汇总缓存，且无法恢复（AI 设置保留）。确定清空吗？",
                    color = TextSub,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                )
            },
            footer = {
                DialogTextButton("取消", onClick = { showClearConfirm = false })
                Spacer(Modifier.width(Spacing.sm))
                DialogPrimaryButton(
                    label = "确认清空",
                    danger = true,
                    onClick = {
                        showClearConfirm = false
                        if (!clearing && !importing) {
                            clearing = true
                            repo.clearAllDataAsync { result ->
                                clearing = false
                                result.onSuccess { outcome ->
                                    when {
                                        outcome.coverError != null -> notify(
                                            "收藏已清空，但本地封面清理失败：${outcome.coverError}",
                                            MessageKind.WARNING,
                                        )
                                        outcome.coverFailures + outcome.documentFailures > 0 -> notify(
                                            "收藏已清空，但有 ${outcome.coverFailures + outcome.documentFailures} 个本地文件未能删除",
                                            MessageKind.WARNING,
                                        )
                                        else -> notify("数据已清空", MessageKind.SUCCESS)
                                    }
                                }.onFailure { e ->
                                    notify("清空失败：${e.message ?: "未知错误"}", MessageKind.ERROR)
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
private fun SettingsTabs(selected: Int, onSelect: (Int) -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(Sizes.minTouch)
            .padding(horizontal = Spacing.lg),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = Spacing.xxs)
                .clip(RoundedCornerShape(Radius.lg))
                .background(AppColors.Surface2),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf("基本", "高级").forEachIndexed { index, label ->
                val active = selected == index
                val fg = if (active) AppColors.OnAccent else AppColors.TextSecondary
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(color = fg),
                            role = Role.Tab,
                            onClick = { onSelect(index) },
                        )
                        .semantics {
                            contentDescription = "标签 $label"
                            this.selected = active
                        }
                        .padding(horizontal = Spacing.xs, vertical = 6.dp)
                        .clip(RoundedCornerShape(Radius.sm))
                        .background(if (active) AppColors.Accent else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = fg,
                        style = AppText.BodyStrong,
                        fontWeight = if (active) FontWeight.W600 else FontWeight.W500,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppearanceSettingsCard() {
    val context = LocalContext.current
    val store = remember(context) { ViewModeStore(context) }
    val themeMode by store.themeMode.collectAsState()
    SurfaceCard(contentPadding = PaddingValues(Spacing.lg)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = AppIcons.Settings,
                contentDescription = null,
                tint = AppColors.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f)) {
                Text("主题模式", style = AppText.Section, color = TextMain)
                Spacer(Modifier.height(2.dp))
                Text(
                    "跟随系统 / 浅色 / 深色 · 切换后立即生效，无需重启",
                    color = AppColors.TextMuted,
                    style = AppText.Meta,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(Spacing.md))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(Sizes.minTouch),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = Spacing.xxs)
                    .clip(RoundedCornerShape(Radius.md))
                    .background(AppColors.Surface2),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemeMode.entries.forEach { mode ->
                    val active = mode == themeMode
                    val interaction = remember(mode) { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(
                                interactionSource = interaction,
                                indication = ripple(color = if (active) AppColors.OnAccent else AppColors.TextSecondary),
                                role = Role.Tab,
                                onClick = { if (!active) store.saveThemeMode(mode) },
                            )
                            .semantics {
                                contentDescription = "外观主题 ${mode.label}"
                                selected = active
                            }
                            .padding(horizontal = Spacing.xs, vertical = 6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (active) AppColors.Accent else Color.Transparent)
                            .padding(horizontal = Spacing.xs),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = mode.label,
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
}

@Composable
private fun BasicSettingsPage(
    repo: ArticleRepository,
    baseUrl: String,
    onBaseUrlChange: (String) -> Unit,
    apiKey: String,
    onApiKeyChange: (String) -> Unit,
    model: String,
    onModelChange: (String) -> Unit,
    showApiKey: Boolean,
    onToggleShowApiKey: () -> Unit,
    statusModel: String,
    statusState: AiConnState,
    aiExpanded: Boolean,
    onToggleAiExpanded: () -> Unit,
    manualMode: Boolean,
    onManualMode: () -> Unit,
    fetchingModels: Boolean,
    modelError: String?,
    onFetchModels: () -> Unit,
    onSave: () -> Unit,
    importing: Boolean,
    exporting: Boolean,
    clearing: Boolean,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onClearClick: () -> Unit,
    onOpenUpdate: () -> Unit,
    onNotify: (String, MessageKind) -> Unit,
) {
    val context = LocalContext.current
    val versionName = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: BuildConfig.VERSION_NAME
        } catch (_: Exception) {
            BuildConfig.VERSION_NAME
        }
    }
    val versionCode = remember {
        try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
        } catch (_: Exception) {
            0L
        }
    }
    var guideExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg)
            .padding(top = Spacing.sm, bottom = Spacing.xxl),
    ) {
        // ----- 外观（跟随系统 / 浅色 / 深色） -----
        SettingsSectionLabel("外观")
        AppearanceSettingsCard()

        Spacer(Modifier.height(Spacing.md))

        // ----- AI 摘要 / AI 帮读 状态卡 -----
        SettingsSectionLabel("AI 服务")
        SurfaceCard(contentPadding = PaddingValues(Spacing.lg)) {
            val headerInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(Radius.control))
                    .clickable(
                        interactionSource = headerInteraction,
                        indication = ripple(color = Accent),
                        role = Role.Button,
                        onClick = onToggleAiExpanded,
                    )
                    .semantics { contentDescription = "AI 摘要状态卡" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = AppIcons.Article,
                    contentDescription = null,
                    tint = AppColors.TextSecondary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(Spacing.md))
                Column(Modifier.weight(1f)) {
                    Text("AI 摘要与帮读", style = AppText.Section, color = TextMain)
                    Spacer(Modifier.height(2.dp))
                    if (statusState == AiConnState.UNCONFIGURED) {
                        Text("未配置 · 摘要与帮读将降级为本地摘要", color = TextDim, style = AppText.Meta)
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (statusModel.isNotBlank()) {
                                Text(
                                    text = statusModel,
                                    color = if (statusState == AiConnState.FAILED) TextSub else Accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.W500,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            when (statusState) {
                                AiConnState.CONNECTED -> {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = Success,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Spacer(Modifier.width(2.dp))
                                    Text("已连接", color = Success, fontSize = 12.sp, fontWeight = FontWeight.W500)
                                }
                                AiConnState.FAILED -> {
                                    Icon(
                                        imageVector = Icons.Filled.Warning,
                                        contentDescription = null,
                                        tint = Danger,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Spacer(Modifier.width(2.dp))
                                    Text("验证失败", color = Danger, fontSize = 12.sp, fontWeight = FontWeight.W500)
                                }
                                else -> {
                                    // 未实际联网验证：只显示「已配置」，不夸大为「已连接」
                                    Text("已配置", color = AppColors.PrimaryLight, fontSize = 12.sp, fontWeight = FontWeight.W500)
                                }
                            }
                        }
                    }
                }
                val arrowRotation by animateFloatAsState(
                    targetValue = if (aiExpanded) 180f else 0f,
                    animationSpec = tween(Motion.FAST),
                    label = "aiArrow",
                )
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (aiExpanded) "收起 AI 配置" else "展开 AI 配置",
                    tint = TextSub,
                    modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = arrowRotation },
                )
            }
            AnimatedVisibility(
                visible = aiExpanded,
                enter = expandVertically(tween(200)) + fadeIn(tween(200)),
                exit = shrinkVertically(tween(150)) + fadeOut(tween(120)),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(Spacing.md))
                    HairlineDivider()
                    Spacer(Modifier.height(Spacing.md))
                    Text(
                        "用于新文章摘要/标签、文章页 AI 帮读（核心观点/金句/问答）与定期汇总 AI 总结。",
                        color = TextDim,
                        style = AppText.Meta,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(Spacing.sm))
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = onBaseUrlChange,
                        label = { Text("Base URL") },
                        placeholder = { Text("https://api.deepseek.com/v1", style = AppText.Body) },
                        singleLine = true,
                        shape = RoundedCornerShape(Radius.control),
                        colors = appTextFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (baseUrl.trim().startsWith("http://", ignoreCase = true)) {
                        Spacer(Modifier.height(Spacing.xs))
                        Text(
                            text = "AI 接口强制 HTTPS；仅本机 127.0.0.1 / 模拟器 10.0.2.2 或 Debug 构建的受控局域网调试例外允许 http://，公网 http:// 会被拒绝。",
                            color = Warning,
                            style = AppText.Meta,
                        )
                    }
                    Spacer(Modifier.height(Spacing.sm))
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = onApiKeyChange,
                        label = { Text("API Key") },
                        placeholder = { Text("sk-...", style = AppText.Body) },
                        singleLine = true,
                        shape = RoundedCornerShape(Radius.control),
                        colors = appTextFieldColors(),
                        visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = Sizes.minTouch)
                                    .widthIn(min = Sizes.minTouch)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onToggleShowApiKey)
                                    .padding(horizontal = Spacing.sm),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (showApiKey) "隐藏" else "显示",
                                    color = Accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.W500,
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(Spacing.md))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("当前模型", color = TextSub, style = AppText.Meta)
                        Spacer(Modifier.width(Spacing.sm))
                        Text(
                            text = model.ifBlank { "未选择" },
                            color = if (model.isBlank()) TextDim else Accent,
                            style = AppText.Body,
                            fontWeight = FontWeight.W500,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(Spacing.md))
                    AppButton(
                        label = if (fetchingModels) "正在获取…" else "获取上游模型",
                        onClick = onFetchModels,
                        primary = false,
                        icon = Icons.Filled.Refresh,
                        loading = fetchingModels,
                        tint = Accent,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(Spacing.sm))
                    AppButton(
                        label = "手动输入",
                        onClick = onManualMode,
                        primary = false,
                        icon = AppIcons.Edit,
                        tint = if (manualMode) Accent else TextMain,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    AnimatedVisibility(visible = manualMode) {
                        Column {
                            Spacer(Modifier.height(Spacing.sm))
                            OutlinedTextField(
                                value = model,
                                onValueChange = onModelChange,
                                label = { Text("模型名称") },
                                placeholder = { Text("deepseek-chat", style = AppText.Body) },
                                singleLine = true,
                                shape = RoundedCornerShape(Radius.control),
                                colors = appTextFieldColors(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    if (modelError != null) {
                        Spacer(Modifier.height(Spacing.sm))
                        Text(
                            text = modelError,
                            color = Danger,
                            style = AppText.Meta,
                        )
                    }
                    Spacer(Modifier.height(Spacing.md))
                    AppButton(
                        label = "保存设置",
                        onClick = onSave,
                        primary = true,
                        icon = Icons.Filled.Check,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        Spacer(Modifier.height(Spacing.md))

        // ----- 每日推荐 -----
        SettingsSectionLabel("推荐")
        RecommendSettingsCard(
            repo = repo,
            onNotify = onNotify,
        )

        Spacer(Modifier.height(Spacing.md))

        // ----- 本地升级 -----
        SettingsSectionLabel("升级与数据")
        SurfaceCard(contentPadding = PaddingValues(Spacing.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Download, contentDescription = null, tint = AppColors.TextSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(Spacing.md))
                Column(Modifier.weight(1f)) {
                    Text("本地升级", style = AppText.Section, color = TextMain)
                    Spacer(Modifier.height(2.dp))
                    Text("当前 v$versionName（$versionCode）· 局域网投送 / 本地 APK", color = AppColors.TextMuted, style = AppText.Meta)
                }
            }
            Spacer(Modifier.height(Spacing.md))
            AppButton(
                label = "检查更新 / 本地升级",
                onClick = onOpenUpdate,
                primary = false,
                icon = AppIcons.Download,
                tint = AppColors.PrimaryLight,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = "无需公网服务器：模拟器填 http://10.0.2.2:8765；USB 真机先 adb reverse tcp:8765 tcp:8765 再填 http://127.0.0.1:8765；无线传包请直接选择手机本地 APK；安装前校验版本、SHA-256、包名与签名。",
                color = AppColors.Gray400,
                style = AppText.Meta,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(Spacing.md))

        // ----- 微信收藏指南 -----
        SurfaceCard(contentPadding = PaddingValues(Spacing.lg)) {
            val guideInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Sizes.minTouch)
                    .clip(RoundedCornerShape(Radius.control))
                    .clickable(
                        interactionSource = guideInteraction,
                        indication = ripple(color = AppColors.Primary),
                        role = Role.Button,
                        onClick = { guideExpanded = !guideExpanded },
                    )
                    .semantics { contentDescription = "微信收藏指南" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AppIcons.Share, contentDescription = null, tint = AppColors.TextSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(Spacing.md))
                Column(Modifier.weight(1f)) {
                    Text("微信收藏指南", style = AppText.Section, color = TextMain)
                    Spacer(Modifier.height(2.dp))
                    Text("系统分享面板 + 剪贴板一键识别（零风控）", color = AppColors.TextMuted, style = AppText.Meta)
                }
                val arrow by animateFloatAsState(if (guideExpanded) 180f else 0f, tween(Motion.FAST), label = "guideArrow")
                Icon(
                    Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = TextSub,
                    modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = arrow },
                )
            }
            AnimatedVisibility(visible = guideExpanded) {
                Column(Modifier.fillMaxWidth().padding(top = Spacing.md)) {
                    HairlineDivider()
                    Spacer(Modifier.height(Spacing.md))
                    GuideStep("1", "复制链接（最顺手）", "微信文章右上角「…」→ 复制链接，回到「微信公众号科研」自动识别剪贴板并收藏。")
                    GuideStep("2", "系统分享面板 / 更多", "微信文章右上角「…」→ 在浏览器打开或更多；在 Android 系统分享面板选择「微信公众号科研・收藏」，直接跳转解析并收藏。")
                    GuideStep("3", "诚实说明微信限制", "微信聊天「转发给朋友」菜单里的应用图标由微信控制，第三方应用无法注入；本应用不读取微信内部数据，仅使用 Android 标准分享与剪贴板能力，零风控。")
                    Spacer(Modifier.height(2.dp))
                    Text("也可以点首页右上角「+」粘贴公众号链接手动收藏。", color = AppColors.Gray400, style = AppText.Meta)
                }
            }
        }

        Spacer(Modifier.height(Spacing.md))

        // ----- 备份 -----
        SurfaceCard(contentPadding = PaddingValues(Spacing.lg)) {
            Text("备份", style = AppText.Section, color = TextMain)
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = "备份含收藏元数据、文件夹、阅读进度、划线与批注；不含离线正文快照与 PDF/Word 本地原件（恢复后缺失的本地原件可重新导入关联）",
                color = AppColors.Gray400,
                style = AppText.Meta,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(Spacing.md))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AppButton(
                    label = "导出备份",
                    onClick = onExport,
                    primary = false,
                    tint = Accent,
                    loading = exporting,
                    enabled = !exporting && !importing && !clearing,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(Spacing.sm))
                AppButton(
                    label = if (importing) "正在导入…" else "导入备份",
                    onClick = onImport,
                    primary = false,
                    loading = importing,
                    enabled = !importing && !exporting && !clearing,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Spacer(Modifier.height(Spacing.md))

        // ----- 清空 -----
        SurfaceCard(contentPadding = PaddingValues(Spacing.lg)) {
            Text("清空数据", style = AppText.Section, color = TextMain)
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = "删除全部收藏、文件夹、本地封面、划线批注、离线正文与帮读/汇总缓存，AI 设置保留",
                color = AppColors.Gray400,
                style = AppText.Meta,
            )
            Spacer(Modifier.height(Spacing.md))
            AppButton(
                label = "清空所有数据",
                onClick = onClearClick,
                primary = false,
                danger = true,
                loading = clearing,
                enabled = !clearing && !importing && !exporting,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun GuideStep(index: String, title: String, body: String) {
    Row(Modifier.fillMaxWidth().padding(bottom = Spacing.md), verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(AppColors.Accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(index, color = AppColors.Accent, style = AppText.Badge, fontWeight = FontWeight.W600)
        }
        Spacer(Modifier.width(Spacing.sm))
        Column(Modifier.weight(1f)) {
            Text(title, color = AppColors.TextPrimary, style = AppText.BodyStrong)
            Spacer(Modifier.height(Spacing.xxs))
            Text(body, color = AppColors.TextSecondary, style = AppText.Meta, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun SettingsSectionLabel(text: String) {
    Text(
        text = text,
        color = AppColors.TextMuted,
        style = AppText.MetaStrong,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.xs, top = Spacing.sm, bottom = Spacing.xs),
    )
}

@Composable
private fun AdvancedSettingsPage(repo: ArticleRepository) {
    val context = LocalContext.current
    val packageInfo = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0)
        } catch (_: Exception) {
            null
        }
    }
    val versionName = packageInfo?.versionName ?: BuildConfig.VERSION_NAME
    val versionCode = if (packageInfo != null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            packageInfo.versionCode.toLong()
        }
    } else {
        0L
    }
    val aiConfig = remember { repo.loadAiConfig() }
    val aiError = remember { repo.aiStorageError() }
    var stats by remember { mutableStateOf<LibraryStats?>(null) }
    LaunchedEffect(Unit) {
        stats = withContext(Dispatchers.IO) { repo.getStats() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg)
            .padding(top = Spacing.sm, bottom = Spacing.xxl),
    ) {
        SurfaceCard(contentPadding = PaddingValues(Spacing.lg)) {
            Text("版本信息", style = AppText.Section, color = TextMain)
            Spacer(Modifier.height(Spacing.sm))
            InfoRow("应用名称", "微信公众号科研")
            InfoRow("版本", "v$versionName（$versionCode）")
            InfoRow("包名", "com.xinzhishi.app")
            InfoRow(
                "AI 摘要与帮读",
                when {
                    aiError != null -> "存储异常"
                    aiConfig.isReady -> "已配置 · ${aiConfig.model}"
                    else -> "未配置（降级本地摘要）"
                },
            )
            if (aiError != null) {
                Spacer(Modifier.height(Spacing.xs))
                Text(aiError, color = Danger, style = AppText.Meta)
            }
        }

        Spacer(Modifier.height(Spacing.md))

        SurfaceCard(contentPadding = PaddingValues(Spacing.lg)) {
            Text("数据库统计", style = AppText.Section, color = TextMain)
            Spacer(Modifier.height(Spacing.sm))
            val s = stats
            if (s == null) {
                AppLoadingState(text = "正在统计…")
            } else {
                InfoRow("文章总数", "${s.totalArticles} 篇")
                InfoRow("已读 / 未读", "${s.readArticles} / ${s.unreadArticles}")
                InfoRow("星标文章", "${s.starredArticles} 篇")
                InfoRow("文件夹", "${s.folders} 个")
                InfoRow("本地封面", "${s.coverFiles} 张 · ${formatBytes(s.coverBytes)}")
                InfoRow("划线批注", "${s.annotations} 条")
                InfoRow("数据库", "SQLite v${AppDatabase.DB_VERSION} · ${formatBytes(s.databaseBytes)}")
                InfoRow("AI 帮读缓存", "${s.readingAids} 篇 · 汇总 ${s.summaries} 条")
            }
        }

        Spacer(Modifier.height(Spacing.md))

        SurfaceCard(contentPadding = PaddingValues(Spacing.lg)) {
            Text("数据与隐私", style = AppText.Section, color = TextMain)
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = "所有收藏、AI 帮读与汇总缓存都保存在手机本地 SQLite，电脑关机也能独立使用。API Key 仅通过 HTTPS 的 Authorization 请求头发送给你自己配置的 AI 服务商，不会上传到第三方或写入日志；新收藏摘要最多发送前 6000 字正文，AI 帮读只发送文章标题、摘要、标签与提问。AI 接口强制 HTTPS（仅受控本地调试地址允许 http://）。",
                color = AppColors.Gray300,
                style = AppText.Meta,
                lineHeight = 18.sp,
            )
        }

        Spacer(Modifier.height(Spacing.md))

        Text(
            text = "数据保存在手机本地，电脑关机也能独立使用",
            color = TextDim,
            style = AppText.Meta,
            modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm),
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = TextSub,
            style = AppText.Body,
            modifier = Modifier.weight(0.9f),
        )
        Text(
            text = value,
            color = TextMain,
            style = AppText.Body,
            fontWeight = FontWeight.W500,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1.6f),
        )
    }
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes <= 0L -> "0 B"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.CHINA, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.CHINA, "%.2f MB", bytes / (1024.0 * 1024.0))
    }
}

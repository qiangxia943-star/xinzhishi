package com.xinzhishi.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xinzhishi.app.data.Article
import com.xinzhishi.app.data.ArticleRepository
import com.xinzhishi.app.data.DigestData
import com.xinzhishi.app.data.ExportAnnotationStatus
import com.xinzhishi.app.data.ExportFormat
import com.xinzhishi.app.data.ExportManager
import com.xinzhishi.app.data.ExportOptions
import com.xinzhishi.app.data.ExportResolutionPolicy
import com.xinzhishi.app.data.MessageKind
import com.xinzhishi.app.data.ReadingAidPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 对外分享 / 导出底部面板（单篇资料 或 周报/月报汇总）：
 * - 4 种格式：Markdown / 自包含 HTML / 原生 PdfDocument PDF / 分享卡片长图 PNG；
 * - 3 个隐私脱敏开关：个人笔记 / 摘要、划线高亮与批注（默认关、随个人笔记联动）、隐藏原始链接；
 * - 生成文件写入应用私有 cache/shares/，经 FileProvider 调起系统分享面板。
 */
@Composable
fun ExportSheet(
    article: Article? = null,
    articles: List<Article>? = null,
    digest: DigestData? = null,
    digestAiSummary: String? = null,
    repo: ArticleRepository,
    annotationResolution: Map<String, ExportAnnotationStatus>? = null,
    resolveAnnotations: (suspend () -> Map<String, ExportAnnotationStatus>?)? = null,
    onDismiss: () -> Unit,
    onNotify: (String, MessageKind) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var includeNotes by remember { mutableStateOf(true) }
    var includeAnnotations by remember { mutableStateOf(false) }
    var hideLink by remember { mutableStateOf(false) }
    var busyFormat by remember { mutableStateOf<ExportFormat?>(null) }
    var status by remember { mutableStateOf<String?>(null) }

    val heading = when {
        article != null -> article.title.ifBlank { "微信公众号文章" }
        !articles.isNullOrEmpty() -> "已选 ${articles.size} 篇资料：" + articles.take(3).joinToString("、") { it.title.ifBlank { "未命名" } }.take(36)
        digest != null -> "阅读${digest.type.label} · ${digest.label}"
        else -> "导出 / 分享"
    }

    fun formatSize(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format(java.util.Locale.US, "%.2f MB", bytes / 1024.0 / 1024.0)
        bytes >= 1024 -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    AppBottomSheet(onDismissRequest = { if (busyFormat == null) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.lg2)
                .padding(bottom = Spacing.lg)
                .verticalScroll(rememberScrollState()),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("导出 / 分享", style = AppText.Title, color = TextMain)
                    Spacer(Modifier.height(Spacing.xxs))
                    Text(
                        text = heading,
                        color = TextSub,
                        style = AppText.Meta,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val closeInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .heightIn(min = Sizes.minTouch)
                        .widthIn(min = Sizes.minTouch)
                        .clip(RoundedCornerShape(Radius.sm))
                        .clickable(
                            interactionSource = closeInteraction,
                            indication = ripple(color = AppColors.TextSecondary),
                            role = Role.Button,
                            onClick = { if (busyFormat == null) onDismiss() },
                        )
                        .padding(horizontal = Spacing.sm),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "关闭",
                        color = TextSub,
                        style = AppText.BodyStrong,
                    )
                }
            }
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = "对外分享导出（区别于全库 JSON 备份）：全部在本地生成，通过系统分享面板发送，不上传网络。",
                color = AppColors.Gray400,
                style = AppText.Meta,
            )
            Spacer(Modifier.height(Spacing.sm))
            HairlineDivider()
            Spacer(Modifier.height(Spacing.sm))

            Text("隐私脱敏", color = AppColors.Accent, style = AppText.MetaStrong, fontWeight = FontWeight.W600)
            Spacer(Modifier.height(Spacing.xs))
            PrivacySwitchRow(
                title = "包含个人笔记 / 摘要",
                subtitle = "关闭后所有导出格式都不包含个人笔记、摘要、划线与批注",
                checked = includeNotes,
                description = "包含个人笔记开关",
                onCheckedChange = { includeNotes = it },
            )
            if (article != null || !articles.isNullOrEmpty()) {
                PrivacySwitchRow(
                    title = "包含划线高亮与批注",
                    subtitle = if (!includeNotes) {
                        "已关闭「个人笔记 / 摘要」，划线与批注一并排除"
                    } else {
                        "关闭时导出的 Markdown / HTML / PDF 不含你的划线与批注；多选导出同样遵循"
                    },
                    checked = includeNotes && includeAnnotations,
                    description = "包含划线高亮与批注开关",
                    enabled = includeNotes,
                    onCheckedChange = { if (includeNotes) includeAnnotations = it },
                )
            }
            PrivacySwitchRow(
                title = "隐藏原始链接",
                subtitle = "开启后 Markdown / HTML / PDF / 长图都不输出原始网址",
                checked = hideLink,
                description = "隐藏原始链接开关",
                onCheckedChange = { hideLink = it },
            )

            Spacer(Modifier.height(Spacing.sm))
            HairlineDivider()
            Spacer(Modifier.height(Spacing.sm))
            Text("选择导出格式", color = AppColors.Accent, style = AppText.MetaStrong, fontWeight = FontWeight.W600)
            Spacer(Modifier.height(Spacing.sm))

            ExportFormat.entries.forEach { format ->
                val busy = busyFormat == format
                AppButton(
                    label = format.label,
                    onClick = {
                        if (busyFormat != null) return@AppButton
                        busyFormat = format
                        status = "正在生成 ${format.label}…"
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    val manager = ExportManager(context)
                                    val options = ExportOptions(
                                        includeNotes = includeNotes,
                                        hideOriginalLink = hideLink,
                                        includeAnnotations = includeAnnotations,
                                    )
                                    val effectiveAnnotations = options.effectiveIncludeAnnotations
                                    val file = when {
                                        article != null -> {
                                            // 点击导出时于 IO 协程一次性取齐一致快照，消除立即点击的异步竞态
                                            val fresh = repo.findById(article.id)
                                                ?: throw IllegalStateException("文章已不存在")
                                            val freshPreview = runCatching { repo.getCachedReadingAidPreview(fresh.id) }.getOrNull()
                                            val anns = if (effectiveAnnotations) {
                                                try {
                                                    repo.listAnnotations(fresh.id)
                                                } catch (e: Exception) {
                                                    throw IllegalStateException("读取批注失败，请重试", e)
                                                }
                                            } else {
                                                emptyList()
                                            }
                                            val resolution = if (effectiveAnnotations) {
                                                when {
                                                    // P1-8：阅读页在“实际点击格式、生成文件前”用实时 DOM 版本重验；
                                                    // 回调失败返回 null 时显式标 UNKNOWN，绝不回退旧快照误标 LOCATED。
                                                    resolveAnnotations != null -> {
                                                        val live = withContext(Dispatchers.Main) {
                                                            runCatching { resolveAnnotations.invoke() }.getOrNull()
                                                        }
                                                        live ?: ExportResolutionPolicy.unknownFor(anns)
                                                    }
                                                    annotationResolution != null -> annotationResolution
                                                    else -> repo.resolveExportStatuses(listOf(fresh.id), mapOf(fresh.id to anns))
                                                }
                                            } else null
                                            manager.exportArticle(
                                                fresh, freshPreview, format, options, annotations = anns,
                                                annotationResolution = resolution,
                                            )
                                        }
                                        !articles.isNullOrEmpty() -> {
                                            val freshArticles = articles.map { item -> repo.findById(item.id) ?: item }
                                            val freshPreviews = freshArticles.associate { item ->
                                                item.id to runCatching { repo.getCachedReadingAidPreview(item.id) }.getOrNull()
                                            }
                                            val anns = if (effectiveAnnotations) {
                                                try {
                                                    repo.listAnnotationsForArticles(freshArticles.map { it.id })
                                                } catch (e: Exception) {
                                                    throw IllegalStateException("读取批注失败，请重试", e)
                                                }
                                            } else {
                                                emptyMap()
                                            }
                                            val resolution = if (effectiveAnnotations) {
                                                if (annotationResolution != null) annotationResolution
                                                else repo.resolveExportStatuses(
                                                    freshArticles.map { it.id }, anns,
                                                )
                                            } else null
                                            manager.exportMulti(
                                                freshArticles, freshPreviews, format, options,
                                                annotationsByArticle = anns,
                                                annotationResolution = resolution,
                                            )
                                        }
                                        digest != null -> manager.exportDigest(digest, digestAiSummary, format, options)
                                        else -> error("没有可导出的内容")
                                    }
                                    file
                                }
                            }
                            result.onSuccess { file ->
                                status = "已生成 ${file.name}（${formatSize(file.length())}）"
                                val shared = ExportManager.shareFile(
                                    context = context,
                                    file = file,
                                    mimeType = format.mimeType,
                                    title = article?.title ?: if (!articles.isNullOrEmpty()) "多选导出（${articles.size} 篇）" else heading,
                                )
                                if (shared) {
                                    onNotify("已生成 ${file.name}", MessageKind.SUCCESS)
                                } else {
                                    onNotify("已生成 ${file.name}，但无法打开系统分享面板", MessageKind.WARNING)
                                }
                            }.onFailure { e ->
                                status = "导出失败：${e.message ?: "请重试"}"
                                onNotify("导出失败", MessageKind.ERROR)
                            }
                            busyFormat = null
                        }
                    },
                    primary = format == ExportFormat.CARD_PNG,
                    loading = busy,
                    enabled = busyFormat == null || busy,
                    icon = when (format) {
                        ExportFormat.MARKDOWN, ExportFormat.HTML, ExportFormat.PDF -> AppIcons.Article
                        ExportFormat.CARD_PNG -> AppIcons.Share
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(Spacing.sm))
            }

            status?.let { text ->
                Spacer(Modifier.height(2.dp))
                Text(
                    text = text,
                    color = if (text.startsWith("导出失败")) AppColors.Error else AppColors.Success,
                    style = AppText.Meta,
                    modifier = Modifier.semantics { contentDescription = "导出状态 $text" },
                )
                Spacer(Modifier.height(Spacing.xs))
            }
            Text(
                text = "文件保存在应用私有 cache/shares/（仅 FileProvider 临时只读授权），可一键发给微信好友、同门或导师。",
                color = AppColors.Gray400,
                style = AppText.Meta,
            )
            Spacer(Modifier.height(Spacing.sm))
        }
    }
}

@Composable
private fun PrivacySwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    description: String,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.minTouch)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Switch,
                onClick = { onCheckedChange(!checked) },
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "$description ${when {
                    !enabled -> "已禁用"
                    checked -> "已开启"
                    else -> "已关闭"
                }}"
            }
            .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) AppColors.TextPrimary else AppColors.TextMuted, style = AppText.BodyStrong)
            Spacer(Modifier.height(Spacing.xxs))
            Text(subtitle, color = if (enabled) AppColors.Gray400 else AppColors.TextMuted, style = AppText.Meta)
        }
        Spacer(Modifier.width(Spacing.md))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = { onCheckedChange(it) },
            modifier = Modifier.heightIn(min = Sizes.minTouch),
            colors = SwitchDefaults.colors(
                checkedThumbColor = AppColors.OnAccent,
                checkedTrackColor = AppColors.Accent,
                uncheckedThumbColor = AppColors.TextSecondary,
                uncheckedTrackColor = AppColors.Surface3,
                uncheckedBorderColor = AppColors.ControlBorder,
            ),
        )
    }
}

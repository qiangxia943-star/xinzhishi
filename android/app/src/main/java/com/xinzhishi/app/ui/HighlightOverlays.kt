package com.xinzhishi.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.xinzhishi.app.data.ArticleAnnotation
import com.xinzhishi.app.data.HighlightAnchorEngine
import com.xinzhishi.app.data.HighlightAnchorEngine.AnchorResult
import com.xinzhishi.app.data.HighlightColor

/** 原生色点颜色（浅色用深色色点 / 深色用亮色色点；对比度 ≥ 6.1:1）。 */
fun HighlightColor.dotColor(dark: Boolean): Color =
    Color(if (dark) darkDotArgb else lightDotArgb)

/** 四色点选择行：每色 48×48dp 热区 + 28dp 视觉圆点；选中态 2dp 外环 + 居中勾选 + 读屏已选中。 */
@Composable
fun HighlightColorsRow(
    selected: HighlightColor,
    onSelect: (HighlightColor) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = AppTheme.isDark
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HighlightColor.entries.forEach { color ->
            val isSelected = color == selected
            val interaction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .size(Sizes.minTouch)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = interaction,
                        indication = ripple(color = color.dotColor(dark)),
                        role = Role.Button,
                        onClick = { onSelect(color) },
                    )
                    .semantics {
                        this.selected = isSelected
                        contentDescription = "${color.label}${if (isSelected) "（已选中）" else ""}"
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(if (isSelected) 34.dp else 28.dp)
                        .then(
                            if (isSelected) Modifier.border(2.dp, AppColors.TextPrimary, CircleShape)
                            else Modifier,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(color.dotColor(dark)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                tint = if (dark) Color(0xFF10151C) else Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Modifier.floatingBarSurface(shape: RoundedCornerShape): Modifier {
    val dark = AppTheme.isDark
    return this
        .then(
            if (dark) Modifier
            else Modifier.shadow(
                elevation = 8.dp,
                shape = shape,
                clip = false,
                ambientColor = Color(0x14000000),
                spotColor = Color(0x14000000),
            ),
        )
        .clip(shape)
        .background(AppColors.Surface1)
        .border(1.dp, AppColors.Hairline, shape)
}

/** 选区底部双行浮条（非 Dialog，不抢 WebView 选区焦点）。 */
@Composable
fun HighlightSelectionBar(
    selectedColor: HighlightColor,
    onSelectColor: (HighlightColor) -> Unit,
    onWriteNote: () -> Unit,
    onCopy: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(Radius.xl)
    val absorb = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.md)
            .floatingBarSurface(shape)
            .clickable(interactionSource = absorb, indication = null, onClick = {})
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
    ) {
        HighlightColorsRow(selected = selectedColor, onSelect = onSelectColor)
        Spacer(Modifier.height(Spacing.sm))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BarTextAction(
                label = "写批注",
                onClick = onWriteNote,
                highlighted = true,
                modifier = Modifier.weight(1f),
            )
            BarTextAction(label = "复制", onClick = onCopy, modifier = Modifier.weight(1f))
            BarTextAction(label = "取消", onClick = onCancel, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun BarTextAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .heightIn(min = Sizes.minTouch)
            .clip(RoundedCornerShape(Radius.sm))
            .then(
                if (highlighted) Modifier.background(AppColors.Accent.copy(alpha = 0.12f))
                else Modifier,
            )
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = if (highlighted) AppColors.Accent else AppColors.TextSecondary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = Spacing.sm),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (highlighted) AppColors.Accent else AppColors.TextPrimary,
            style = AppText.BodyStrong,
            fontWeight = if (highlighted) FontWeight.W600 else FontWeight.W500,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 新建成功后 3 秒内联条：「已高亮 · 写批注 · 撤销」。 */
@Composable
fun HighlightCreatedBar(
    onWriteNote: () -> Unit,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(Radius.xl)
    val absorb = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.md)
            .floatingBarSurface(shape)
            .clickable(interactionSource = absorb, indication = null, onClick = {})
            .semantics { contentDescription = "已高亮，可写批注或撤销" }
            .padding(horizontal = Spacing.lg, vertical = Spacing.xs)
            .heightIn(min = Sizes.minTouch),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text(
            text = "已高亮",
            style = AppText.BodyStrong,
            color = AppColors.TextPrimary,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        BarTextAction(label = "写批注", onClick = onWriteNote, highlighted = true)
        BarTextAction(label = "撤销", onClick = onUndo)
    }
}

@Composable
private fun QuoteCard(
    quote: String,
    color: HighlightColor,
    maxHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val barColor = color.dotColor(AppTheme.isDark)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.lg))
            .background(AppColors.Surface2)
            .drawBehind {
                drawRect(
                    color = barColor,
                    topLeft = androidx.compose.ui.geometry.Offset.Zero,
                    size = Size(3.dp.toPx(), size.height),
                )
            }
            .padding(start = Spacing.md, end = Spacing.md, top = Spacing.sm, bottom = Spacing.sm),
    ) {
        Text(
            text = quote,
            style = AppText.Body,
            color = AppColors.TextPrimary,
            modifier = Modifier
                .heightIn(max = maxHeight)
                .verticalScroll(rememberScrollState()),
        )
    }
}

/** 批注编辑器 Sheet：顶部批注原标题、4 色切换、摘录引用、多行输入（上限 4000 字符）与草稿保护。 */
@Composable
fun AnnotationEditorSheet(
    title: String,
    quote: String,
    initialColor: HighlightColor,
    initialNote: String,
    saving: Boolean,
    errorText: String?,
    isNew: Boolean = true,
    onCopyQuote: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onSave: (HighlightColor, String) -> Unit,
) {
    var draftColor by remember(initialColor, initialNote) { mutableStateOf(initialColor) }
    var draftNote by remember(initialColor, initialNote) { mutableStateOf(initialNote) }
    var showDiscard by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf(false) }
    val dirty = draftColor != initialColor || draftNote != initialNote
    val tooLong = draftNote.length > HighlightAnchorEngine.MAX_NOTE_LENGTH

    fun requestDismiss() {
        if (saving) return
        if (dirty) showDiscard = true else onDismiss()
    }

    AppBottomSheet(onDismissRequest = { requestDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.lg2)
                .padding(bottom = Spacing.lg),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = AppText.Section,
                    color = AppColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .heightIn(min = Sizes.minTouch)
                        .widthIn(min = Sizes.minTouch)
                        .clip(RoundedCornerShape(Radius.sm))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(color = AppColors.TextSecondary),
                            enabled = !saving,
                            role = Role.Button,
                            onClick = { requestDismiss() },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("关闭", color = AppColors.TextSecondary, style = AppText.BodyStrong)
                }
            }
            // 中部可滚，底部取消/保存固定在 IME 上方，软键盘弹出后仍可直接保存
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                Spacer(Modifier.height(Spacing.sm))
                HighlightColorsRow(
                    selected = draftColor,
                    onSelect = { draftColor = it },
                )
                Spacer(Modifier.height(Spacing.sm))
                QuoteCard(
                    quote = quote,
                    color = draftColor,
                    maxHeight = 104.dp,
                )
                if (!isNew && (onCopyQuote != null || onDelete != null)) {
                    Spacer(Modifier.height(Spacing.xs))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        if (onCopyQuote != null) {
                            AppButton(
                                label = "复制摘录",
                                onClick = onCopyQuote,
                                primary = false,
                                height = Sizes.minTouch,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (onDelete != null) {
                            AppButton(
                                label = "删除",
                                onClick = { pendingDelete = true },
                                danger = true,
                                height = Sizes.minTouch,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(Spacing.md))
                OutlinedTextField(
                    value = draftNote,
                    onValueChange = { draftNote = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 132.dp),
                    placeholder = {
                        Text(
                            text = "写下你的想法…",
                            style = AppText.Body,
                            color = AppColors.TextMuted,
                        )
                    },
                    textStyle = AppText.Body,
                    colors = appTextFieldColors(),
                    isError = tooLong || errorText != null,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    enabled = !saving,
                )
                Spacer(Modifier.height(Spacing.xs))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = when {
                            tooLong -> "批注最多 ${HighlightAnchorEngine.MAX_NOTE_LENGTH} 字符"
                            !errorText.isNullOrBlank() -> errorText
                            else -> ""
                        },
                        style = AppText.Meta,
                        color = AppColors.Error,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${draftNote.length}/${HighlightAnchorEngine.MAX_NOTE_LENGTH}",
                        style = AppText.MetaTabular,
                        color = if (tooLong) AppColors.Error else AppColors.TextMuted,
                    )
                }
            }
            Spacer(Modifier.height(Spacing.md))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                AppButton(
                    label = "取消",
                    onClick = { requestDismiss() },
                    primary = false,
                    enabled = !saving,
                    height = Sizes.minTouch,
                    modifier = Modifier.weight(1f),
                )
                AppButton(
                    label = "保存",
                    onClick = { onSave(draftColor, draftNote) },
                    primary = true,
                    loading = saving,
                    enabled = !saving && !tooLong,
                    height = Sizes.minTouch,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    if (showDiscard) {
        AppDialog(
            onDismissRequest = { showDiscard = false },
            title = "放弃未保存的批注修改？",
            content = {
                Text(
                    text = "当前修改尚未保存，放弃后不会保留。",
                    style = AppText.Body,
                    color = AppColors.TextSecondary,
                )
            },
            footer = {
                DialogTextButton(label = "继续编辑", onClick = { showDiscard = false })
                DialogPrimaryButton(
                    label = "放弃",
                    danger = true,
                    onClick = {
                        showDiscard = false
                        onDismiss()
                    },
                )
            },
        )
    }

    if (pendingDelete && onDelete != null) {
        AppDialog(
            onDismissRequest = { pendingDelete = false },
            title = "删除这条高亮与批注？",
            content = {
                Text(
                    text = "删除后无法恢复。",
                    style = AppText.Body,
                    color = AppColors.TextSecondary,
                )
            },
            footer = {
                DialogTextButton(label = "取消", onClick = { pendingDelete = false })
                DialogPrimaryButton(
                    label = "删除",
                    danger = true,
                    onClick = {
                        pendingDelete = false
                        onDelete()
                    },
                )
            },
        )
    }
}

/** 高亮详情浮卡：交叠多条切换、4 色即时改色、摘录/批注全文、编辑/复制/打开链接/统一轻确认删除。 */
@Composable
fun HighlightDetailSheet(
    annotations: List<ArticleAnnotation>,
    initialSelectedId: Long?,
    linkHref: String?,
    onDismiss: () -> Unit,
    onSelectColor: (ArticleAnnotation, HighlightColor) -> Unit,
    onEdit: (ArticleAnnotation) -> Unit,
    onCopyQuote: (ArticleAnnotation) -> Unit,
    onOpenLink: (String) -> Unit,
    onDelete: (ArticleAnnotation) -> Unit,
) {
    var selectedId by remember(initialSelectedId) { mutableStateOf(initialSelectedId ?: annotations.lastOrNull()?.id) }
    LaunchedEffect(annotations.map { it.id }) {
        if (annotations.none { it.id == selectedId }) {
            selectedId = annotations.lastOrNull()?.id
        }
    }
    val current = annotations.firstOrNull { it.id == selectedId } ?: annotations.lastOrNull() ?: return
    var pendingDelete by remember { mutableStateOf<ArticleAnnotation?>(null) }

    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.lg2)
                .padding(bottom = Spacing.lg)
                .verticalScroll(rememberScrollState()),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "高亮详情",
                    style = AppText.Section,
                    color = AppColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .heightIn(min = Sizes.minTouch)
                        .widthIn(min = Sizes.minTouch)
                        .clip(RoundedCornerShape(Radius.sm))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(color = AppColors.TextSecondary),
                            role = Role.Button,
                            onClick = onDismiss,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("关闭", color = AppColors.TextSecondary, style = AppText.BodyStrong)
                }
            }
            if (annotations.size > 1) {
                Spacer(Modifier.height(Spacing.sm))
                Text(
                    text = "此处有 ${annotations.size} 条高亮",
                    style = AppText.MetaStrong,
                    color = AppColors.TextSecondary,
                )
                Spacer(Modifier.height(Spacing.xs))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 168.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    annotations.forEach { ann ->
                        val isSel = ann.id == current.id
                        val shape = RoundedCornerShape(Radius.md)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = Sizes.minTouch)
                                .clip(shape)
                                .background(
                                    if (isSel) AppColors.Accent.copy(alpha = 0.12f) else AppColors.Surface2,
                                )
                                .border(
                                    1.dp,
                                    if (isSel) AppColors.Accent else AppColors.Hairline,
                                    shape,
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = ripple(color = AppColors.Accent),
                                    role = Role.Button,
                                    onClick = { selectedId = ann.id },
                                )
                                .semantics {
                                    selected = isSel
                                    contentDescription = "${ann.colorEnum.label}，${ann.quote.take(12)}${if (isSel) "，当前查看" else ""}"
                                }
                                .padding(horizontal = Spacing.md, vertical = Spacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(ann.colorEnum.dotColor(AppTheme.isDark)),
                            )
                            Spacer(Modifier.width(Spacing.sm))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = ann.quote.replace('\n', ' '),
                                    style = AppText.BodyStrong,
                                    color = AppColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (ann.note.isNotBlank()) {
                                    Text(
                                        text = ann.note.replace('\n', ' '),
                                        style = AppText.Meta,
                                        color = AppColors.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(Spacing.sm))
            }
            Spacer(Modifier.height(Spacing.sm))
            HighlightColorsRow(
                selected = current.colorEnum,
                onSelect = { color ->
                    if (color != current.colorEnum) onSelectColor(current, color)
                },
            )
            Spacer(Modifier.height(Spacing.sm))
            QuoteCard(
                quote = current.quote,
                color = current.colorEnum,
                maxHeight = 172.dp,
            )
            Spacer(Modifier.height(Spacing.md))
            Text(
                text = "批注",
                style = AppText.MetaStrong,
                color = AppColors.TextSecondary,
            )
            Spacer(Modifier.height(Spacing.xs))
            if (current.note.isBlank()) {
                Text(
                    text = "暂无批注",
                    style = AppText.Body,
                    color = AppColors.TextMuted,
                )
            } else {
                Text(
                    text = current.note,
                    style = AppText.Body,
                    color = AppColors.TextPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.md))
                        .background(AppColors.Surface2)
                        .heightIn(max = 172.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(Spacing.md),
                )
            }
            Spacer(Modifier.height(Spacing.md))
            if (linkHref.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    AppButton(
                        label = "编辑批注",
                        onClick = { onEdit(current) },
                        primary = true,
                        height = Sizes.minTouch,
                        modifier = Modifier.weight(1f),
                    )
                    AppButton(
                        label = "复制摘录",
                        onClick = { onCopyQuote(current) },
                        primary = false,
                        height = Sizes.minTouch,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(Spacing.sm))
                Row(modifier = Modifier.fillMaxWidth()) {
                    AppButton(
                        label = "删除",
                        onClick = { pendingDelete = current },
                        danger = true,
                        height = Sizes.minTouch,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    AppButton(
                        label = "编辑批注",
                        onClick = { onEdit(current) },
                        primary = true,
                        height = Sizes.minTouch,
                        modifier = Modifier.weight(1f),
                    )
                    AppButton(
                        label = "复制摘录",
                        onClick = { onCopyQuote(current) },
                        primary = false,
                        height = Sizes.minTouch,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(Spacing.sm))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    AppButton(
                        label = "打开链接",
                        onClick = { onOpenLink(linkHref) },
                        primary = false,
                        icon = AppIcons.Link,
                        height = Sizes.minTouch,
                        modifier = Modifier.weight(1f),
                    )
                    AppButton(
                        label = "删除",
                        onClick = { pendingDelete = current },
                        danger = true,
                        height = Sizes.minTouch,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    pendingDelete?.let { target ->
        AppDialog(
            onDismissRequest = { pendingDelete = null },
            title = "删除这条高亮与批注？",
            content = {
                Text(
                    text = "删除后无法恢复。",
                    style = AppText.Body,
                    color = AppColors.TextSecondary,
                )
            },
            footer = {
                DialogTextButton(label = "取消", onClick = { pendingDelete = null })
                DialogPrimaryButton(
                    label = "删除",
                    danger = true,
                    onClick = {
                        pendingDelete = null
                        onDelete(target)
                    },
                )
            },
        )
    }
}

/** 高亮与批注列表面板（最大高 82%）：位置排序、未定位横幅、离线横幅、空态、点击跳转/编辑。 */
@Composable
fun HighlightListSheet(
    annotations: List<ArticleAnnotation>,
    anchorResults: Map<String, AnchorResult>,
    offlineMode: Boolean,
    offlineSavedAt: Long?,
    onDismiss: () -> Unit,
    onJump: (ArticleAnnotation) -> Unit,
    onUnresolvedClick: (ArticleAnnotation) -> Unit,
    onEdit: (ArticleAnnotation) -> Unit,
) {
    val sorted = remember(annotations, anchorResults) {
        HighlightAnchorEngine.sortForDisplay(annotations, anchorResults)
    }
    val unresolved = sorted.count { anchorResults[it.uuid] !is AnchorResult.Resolved }
    val noteCount = sorted.count { it.hasNote }
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.82f).dp

    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .padding(horizontal = Spacing.lg2)
                .padding(bottom = Spacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "高亮与批注",
                        style = AppText.Section,
                        color = AppColors.TextPrimary,
                    )
                    Spacer(Modifier.height(Spacing.xxs))
                    Text(
                        text = "共 ${sorted.size} 条 · $noteCount 条批注",
                        style = AppText.Meta,
                        color = AppColors.TextMuted,
                    )
                }
                Box(
                    modifier = Modifier
                        .heightIn(min = Sizes.minTouch)
                        .widthIn(min = Sizes.minTouch)
                        .clip(RoundedCornerShape(Radius.sm))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(color = AppColors.TextSecondary),
                            role = Role.Button,
                            onClick = onDismiss,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("关闭", color = AppColors.TextSecondary, style = AppText.BodyStrong)
                }
            }
            if (unresolved > 0) {
                Spacer(Modifier.height(Spacing.sm))
                Text(
                    text = "$unresolved 条因原文变化暂无法定位，内容已保留",
                    style = AppText.Meta,
                    color = AppColors.TextSecondary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.md))
                        .background(AppColors.Surface2)
                        .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                )
            }
            if (offlineMode && offlineSavedAt != null) {
                Spacer(Modifier.height(Spacing.sm))
                Text(
                    text = "当前为离线正文（保存于 ${DateFormats.formatMonthDayTime(offlineSavedAt)}）",
                    style = AppText.Meta,
                    color = AppColors.TextSecondary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.md))
                        .background(AppColors.Surface2)
                        .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                )
            }
            Spacer(Modifier.height(Spacing.sm))
            if (sorted.isEmpty()) {
                AppEmptyState(
                    icon = AppIcons.Highlight,
                    title = "还没有高亮",
                    description = "在正文长按选词，拖动两端选择文字，点颜色即可高亮；也可以顺手写批注。",
                    actionLabel = "关闭",
                    onAction = onDismiss,
                    descriptionMaxLines = 4,
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                    contentPadding = PaddingValues(bottom = Spacing.sm),
                ) {
                    items(sorted, key = { it.id }) { ann ->
                        val resolved = anchorResults[ann.uuid] as? AnchorResult.Resolved
                        val located = resolved != null
                        val shape = RoundedCornerShape(Radius.md)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                                .clip(shape)
                                .background(AppColors.Surface1)
                                .border(1.dp, AppColors.Hairline, shape)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = ripple(color = AppColors.Accent),
                                    role = Role.Button,
                                    onClick = {
                                        if (located) onJump(ann) else onUnresolvedClick(ann)
                                    },
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .fillMaxHeight()
                                    .background(ann.colorEnum.dotColor(AppTheme.isDark)),
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = Spacing.md, top = Spacing.sm, bottom = Spacing.sm)
                                    .semantics {
                                        val stateText = if (located) "已定位" else
                                            (anchorResults[ann.uuid] as? AnchorResult.Unresolved)?.reason?.label
                                                ?: "原文已变化，暂无法定位"
                                        contentDescription = "${ann.colorEnum.label}，${ann.quote.take(24)}，" +
                                            (if (ann.hasNote) "含批注，" else "无批注，") + stateText
                                    },
                            ) {
                                Text(
                                    text = ann.quote,
                                    style = AppText.Body,
                                    color = AppColors.TextPrimary,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (ann.hasNote) {
                                    Spacer(Modifier.height(Spacing.xxs))
                                    Text(
                                        text = "批注：${ann.note}",
                                        style = AppText.Meta,
                                        color = AppColors.TextSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.height(Spacing.xs))
                                val stateLabel = when (val r = anchorResults[ann.uuid]) {
                                    is AnchorResult.Resolved -> "${ann.colorEnum.label} · 已定位"
                                    is AnchorResult.Unresolved -> "${ann.colorEnum.label} · ${r.reason.label}"
                                    null -> ann.colorEnum.label
                                }
                                Text(
                                    text = stateLabel,
                                    style = AppText.Badge,
                                    color = if (located) AppColors.TextMuted else AppColors.Warning,
                                    maxLines = 2,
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
                                        onClick = { onEdit(ann) },
                                    )
                                    .semantics { contentDescription = "编辑这条高亮" },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = AppIcons.Edit,
                                    contentDescription = null,
                                    tint = AppColors.TextSecondary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

package com.xinzhishi.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xinzhishi.app.data.Article
import com.xinzhishi.app.data.ItemProgressPolicy
import com.xinzhishi.app.data.ItemType
import com.xinzhishi.app.data.PdfProgressPolicy
import com.xinzhishi.app.data.ReadingProgressPolicy
import com.xinzhishi.app.data.VideoTimePolicy

/** 阅读进度条（0..100%）：纯色 accent，>=95% 用 success 表示已读完；轨道 surface3。 */
@Composable
fun ReadingProgressBar(
    percent: Int,
    modifier: Modifier = Modifier,
    height: Dp = 4.dp,
    trackColor: Color = AppColors.Surface3,
    tint: Color = AppColors.Accent,
) {
    val p = ReadingProgressPolicy.normalize(percent)
    val finished = ReadingProgressPolicy.isFinished(p)
    val fillColor = if (finished) AppColors.Success else tint
    val shape = RoundedCornerShape(height / 2)
    Box(
        modifier = modifier
            .height(height)
            .clip(shape)
            .background(trackColor),
    ) {
        if (p > 0) {
            Box(
                modifier = Modifier
                    .height(height)
                    .fillMaxWidth((p / 100f).coerceIn(0f, 1f))
                    .clip(shape)
                    .background(fillColor),
            )
        }
    }
}

/**
 * 紧凑阅读进度标签：0% 不渲染；1..94% 显示 3dp 实色进度线 + 11sp 等宽百分比；
 * >=95% 显示对勾图标 + 已读完。
 */
@Composable
fun ReadingProgressTag(
    percent: Int,
    modifier: Modifier = Modifier,
    barWidth: Dp = 36.dp,
) {
    val label = ReadingProgressPolicy.compactLabel(percent) ?: return
    val p = ReadingProgressPolicy.normalize(percent)
    val finished = ReadingProgressPolicy.isFinished(p)
    val color = if (finished) AppColors.Success else AppColors.Accent
    Row(
        modifier = modifier.semantics { contentDescription = "阅读进度 $label" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (finished) {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(12.dp),
            )
            Spacer(Modifier.width(Spacing.xs))
        } else {
            ReadingProgressBar(
                percent = p,
                modifier = Modifier.width(barWidth),
                height = 3.dp,
                tint = AppColors.Accent,
            )
            Spacer(Modifier.width(Spacing.xs))
        }
        Text(
            text = label,
            color = color,
            style = AppText.BadgeTabular,
            maxLines = 1,
        )
    }
}

/** 资料类型徽标（图文 / PDF / Word / 视频）：18-20dp 高、4dp 圆角、11sp W500。 */
@Composable
fun TypeBadge(
    itemType: String,
    modifier: Modifier = Modifier,
) {
    val type = ItemType.fromKey(itemType)
    val tint = when (type) {
        ItemType.ARTICLE -> AppColors.Accent
        ItemType.PDF -> AppColors.Warning
        ItemType.WORD -> AppColors.Info
        ItemType.VIDEO -> AppColors.Violet
    }
    val bgAlpha = if (AppTheme.isDark) 0.14f else 0.12f
    val shape = RoundedCornerShape(Radius.xs)
    Box(
        modifier = modifier
            .heightIn(min = 18.dp)
            .clip(shape)
            .background(tint.copy(alpha = bgAlpha))
            .semantics { contentDescription = type.label },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = type.badge,
            color = tint,
            style = AppText.Badge,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/**
 * 统一进度标签（按资料类型）：
 * - 文章 / Word：3dp 实色进度线 + 11sp 等宽百分比，>=95% 显示已读完；
 * - PDF / 视频：中性 surface2 底 + 安静等宽文本；
 * - 无进度时不渲染。
 */
@Composable
fun ItemProgressTag(
    article: Article,
    modifier: Modifier = Modifier,
) {
    val type = article.itemTypeEnum
    if (type == ItemType.PDF) {
        val total = ItemProgressPolicy.pdfPageCount(article)
        val label = PdfProgressPolicy.compactLabel(article.progressPage, total) ?: return
        ProgressPill(
            label = label,
            description = "PDF 阅读进度 $label",
            modifier = modifier,
        )
        return
    }
    if (type == ItemType.VIDEO) {
        val label = VideoTimePolicy.progressLabel(article.progressSeconds) ?: return
        ProgressPill(
            label = label,
            description = "视频观看进度 $label",
            modifier = modifier,
        )
        return
    }
    if (ReadingProgressPolicy.compactLabel(article.progressPercent) != null) {
        ReadingProgressTag(percent = article.progressPercent, modifier = modifier)
    }
}

@Composable
private fun ProgressPill(
    label: String,
    description: String,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(Radius.xs)
    Box(
        modifier = modifier
            .heightIn(min = 18.dp)
            .clip(shape)
            .background(AppColors.Surface2)
            .border(1.dp, AppColors.Hairline, shape)
            .semantics { contentDescription = description }
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = AppColors.TextSecondary,
            style = AppText.BadgeTabular,
            maxLines = 1,
        )
    }
}

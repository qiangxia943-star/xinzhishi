package com.xinzhishi.app.data

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * 对外分享 / 导出管理器（Android 侧文件与图形渲染）：
 * - Markdown / 自包含 HTML：纯文本写入 cache/shares/；
 * - PDF：Android 原生 android.graphics.pdf.PdfDocument（零第三方库）分页排版；
 * - 分享长图 PNG：Canvas 原生绘制现代科研分享卡片（标题、来源、AI 提炼要点、标签、时间、品牌角标）；
 * - 分享：FileProvider 仅暴露 cache/shares/ 下文件 → 系统分享面板；
 * - .doc 旧格式 / 其他文件可用其他应用打开：先复制到 cache/shares/open_<id>/ 再经 FileProvider 只读授权。
 */
class ExportManager(private val context: Context) {
    companion object {
        const val TAG = "XinZhiShiDebug"
        const val SHARES_DIR = "shares"
        const val AUTHORITY_SUFFIX = ".fileprovider"

        fun authority(context: Context): String = context.packageName + AUTHORITY_SUFFIX

        fun mimeForFileName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
            "pdf" -> "application/pdf"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "md" -> "text/markdown"
            "html", "htm" -> "text/html"
            "png" -> "image/png"
            else -> "application/octet-stream"
        }

        /** 调起 Android 系统分享面板发送私有 cache/shares/ 文件（只读 URI 授权） */
        fun shareFile(context: Context, file: File, mimeType: String, title: String): Boolean {
            return try {
                val uri = FileProvider.getUriForFile(context, authority(context), file)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, title)
                    clipData = ClipData.newUri(context.contentResolver, file.name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                if (context !is android.app.Activity) send.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val chooser = Intent.createChooser(send, "分享导出文件").apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(chooser)
                true
            } catch (e: Exception) {
                Log.e(TAG, "shareFile failed: ${e.javaClass.simpleName}: ${e.message}")
                false
            }
        }

        internal fun canOpenExternally(
            ownPackage: String,
            targetPackage: String,
            exported: Boolean,
            enabled: Boolean,
            hasPermission: Boolean,
        ) = targetPackage != ownPackage && exported && enabled && hasPermission

        /** 只向可接收该 Intent 的外部应用授权。查询和选择器都排除本包的全部入口。 */
        internal fun externalViewer(context: Context, intent: Intent, title: String): Intent? {
            val matches = context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                .mapNotNull { it.activityInfo }
            val external = matches.filter { info ->
                canOpenExternally(
                    context.packageName, info.packageName, info.exported, info.enabled,
                    info.permission.isNullOrBlank() || context.checkSelfPermission(info.permission) == PackageManager.PERMISSION_GRANTED,
                )
            }
            if (external.isEmpty()) return null
            val launch = if (external.size == 1) {
                val info = external.single()
                intent.setClassName(info.packageName, info.name)
            } else {
                val excluded = matches.filter { it.packageName == context.packageName }
                    .map { ComponentName(it.packageName, it.name) }.toTypedArray()
                Intent.createChooser(intent, title).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, excluded)
            }
            if (context !is android.app.Activity) launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return launch
        }

        /** 旧版 .doc 等本地文档：复制到 cache/shares/open_<id>/ 后用其他应用打开（FileProvider 只读授权） */
        fun openDocumentWithOtherApp(context: Context, article: Article): Boolean {
            return try {
                val source = article.localFilePath?.takeIf { it.isNotBlank() }?.let { File(it) }
                if (source == null || !source.isFile || source.length() <= 0L) return false
                val dir = File(File(context.cacheDir, SHARES_DIR), "open_${article.id}")
                val target = File(dir, sanitizeFileName(source.name, "document"))
                val uri = FileProvider.getUriForFile(context, authority(context), target)
                val view = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mimeForFileName(source.name))
                    clipData = ClipData.newRawUri(target.name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val launch = externalViewer(context, view, "用其他应用打开") ?: return false
                // 阅读页已在 IO 线程预复制。独立调用时先完整写入临时文件，再原子发布副本。
                if (!target.isFile || target.length() != source.length()) {
                    dir.mkdirs()
                    val temp = File.createTempFile("open_", ".tmp", dir)
                    try {
                        val bytes = source.inputStream().use { input -> temp.outputStream().use { input.copyTo(it) } }
                        if (bytes <= 0L || bytes != source.length() || !temp.renameTo(target)) return false
                    } finally {
                        temp.delete()
                    }
                }
                context.startActivity(launch)
                true
            } catch (e: Exception) {
                Log.e(TAG, "openDocumentWithOtherApp failed: ${e.javaClass.simpleName}: ${e.message}")
                false
            }
        }

        fun sanitizeFileName(raw: String, fallback: String): String {
            val base = raw.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[\\u0000-\\u001F<>:\"|?*]"), "_")
                .trim().trimEnd('.')
            val safe = base.ifBlank { fallback }.take(120)
            return safe.ifBlank { fallback }
        }
    }

    private val sharesDir: File
        get() = File(context.cacheDir, SHARES_DIR).apply { if (!exists()) mkdirs() }

    fun sharesDirectory(): File = sharesDir

    /**
     * 每次导出生成独立唯一快照文件（<prefix>_<epochMs>_<shortRandom>.<ext>）：
     * 不覆盖旧文件/旧 URI，避免旧接收方延迟读取时把脱敏版本读成后续全量版本；
     * 写入后顺手清理 cache/shares 中超过 24 小时且非本次的旧快照。
     */
    private fun newSnapshotFile(prefix: String, format: ExportFormat, now: Long): File {
        val cardSuffix = if (format == ExportFormat.CARD_PNG) "_card" else ""
        for (attempt in 0 until 5) {
            val token = SafeNetworkPolicy.uniqueSnapshotToken()
            val name = ExportSnapshotPolicy.uniqueFileName(prefix + cardSuffix, format.extension, now, token)
            val f = File(sharesDir, name)
            if (!f.exists()) return f
        }
        val fallback = File(sharesDir, ExportSnapshotPolicy.uniqueFileName(prefix + cardSuffix, format.extension, now, System.nanoTime().toString()))
        return fallback
    }

    private fun cleanupOldSnapshots(now: Long, keep: File) {
        runCatching { ExportSnapshotPolicy.cleanupExpired(sharesDir, now, keep) }
    }

    fun exportArticle(
        article: Article,
        preview: ReadingAidPreview?,
        format: ExportFormat,
        options: ExportOptions,
        now: Long = System.currentTimeMillis(),
        annotations: List<ArticleAnnotation> = emptyList(),
        annotationResolution: Map<String, ExportAnnotationStatus>? = null,
    ): File {
        val content = ExportContentBuilder.article(
            article, preview, options, now, annotations = annotations,
            annotationResolution = annotationResolution,
        )
        val file = newSnapshotFile("article_${article.id}", format, now)
        writeArticleContent(content, format, file)
        cleanupOldSnapshots(now, file)
        Log.d(TAG, "export article id=${article.id} format=${format.extension} bytes=${file.length()} file=${file.name}")
        return file
    }

    /** 多选导出：统一内容模型脱敏，支持 MD / HTML / PDF / 分享长图 PNG */
    fun exportMulti(
        articles: List<Article>,
        previews: Map<Long, ReadingAidPreview?>,
        format: ExportFormat,
        options: ExportOptions,
        now: Long = System.currentTimeMillis(),
        annotationsByArticle: Map<Long, List<ArticleAnnotation>> = emptyMap(),
        annotationResolution: Map<String, ExportAnnotationStatus>? = null,
    ): File {
        val content = ExportContentBuilder.multi(
            articles, previews, options, now, annotationsByArticle = annotationsByArticle,
            annotationResolution = annotationResolution,
        )
        val file = newSnapshotFile("multi_${articles.size}", format, now)
        writeMultiContent(content, format, file)
        cleanupOldSnapshots(now, file)
        Log.d(TAG, "export multi count=${articles.size} format=${format.extension} bytes=${file.length()} file=${file.name}")
        return file
    }

    fun exportDigest(
        digest: DigestData,
        aiSummary: String?,
        format: ExportFormat,
        options: ExportOptions,
        now: Long = System.currentTimeMillis(),
    ): File {
        val content = ExportContentBuilder.digest(digest, aiSummary, options, now)
        val period = if (digest.type == DigestType.WEEKLY) "w${digest.weekOfYear}" else "m${digest.month}"
        val file = newSnapshotFile("digest_${digest.type.key}_${digest.year}_$period", format, now)
        writeDigestContent(content, format, file)
        cleanupOldSnapshots(now, file)
        Log.d(TAG, "export digest type=${digest.type.key} format=${format.extension} bytes=${file.length()} file=${file.name}")
        return file
    }

    private fun writeArticleContent(content: ExportArticleContent, format: ExportFormat, file: File) {
        when (format) {
            ExportFormat.MARKDOWN -> file.writeText(ExportMarkdownRenderer.article(content), Charsets.UTF_8)
            ExportFormat.HTML -> file.writeText(ExportHtmlRenderer.article(content), Charsets.UTF_8)
            ExportFormat.PDF -> PdfExporter.writeArticle(content, file)
            ExportFormat.CARD_PNG -> writePng(renderArticleCard(content), file)
        }
    }

    private fun writeDigestContent(content: ExportDigestContent, format: ExportFormat, file: File) {
        when (format) {
            ExportFormat.MARKDOWN -> file.writeText(ExportMarkdownRenderer.digest(content), Charsets.UTF_8)
            ExportFormat.HTML -> file.writeText(ExportHtmlRenderer.digest(content), Charsets.UTF_8)
            ExportFormat.PDF -> PdfExporter.writeDigest(content, file)
            ExportFormat.CARD_PNG -> writePng(renderDigestCard(content), file)
        }
    }

    private fun writeMultiContent(content: ExportMultiContent, format: ExportFormat, file: File) {
        when (format) {
            ExportFormat.MARKDOWN -> file.writeText(ExportMarkdownRenderer.multi(content), Charsets.UTF_8)
            ExportFormat.HTML -> file.writeText(ExportHtmlRenderer.multi(content), Charsets.UTF_8)
            ExportFormat.PDF -> PdfExporter.writeMulti(content, file)
            ExportFormat.CARD_PNG -> writePng(renderMultiCard(content), file)
        }
    }

    private fun writePng(bitmap: Bitmap, file: File) {
        try {
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally {
            bitmap.recycle()
        }
    }

    // ------------------------------------------------------------------
    // 分享卡片长图（PNG）原生 Canvas 绘制
    // ------------------------------------------------------------------

    private fun paintOf(sizePx: Float, color: Int, bold: Boolean = false): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sizePx
        this.color = color
        typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun wrap(text: String, paint: Paint, maxWidth: Float, maxLines: Int): List<String> {
        val paras = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val lines = ArrayList<String>()
        var truncated = false
        for (paraRaw in paras) {
            if (truncated) break
            val para = paraRaw.trimEnd()
            if (para.isEmpty()) {
                if (lines.size < maxLines) lines.add("") else {
                    truncated = true
                    break
                }
                continue
            }
            var start = 0
            while (start < para.length) {
                if (lines.size >= maxLines) {
                    truncated = true
                    break
                }
                val rem = para.substring(start)
                var count = paint.breakText(rem, true, maxWidth, null)
                if (count <= 0) count = 1
                if (count >= rem.length) {
                    lines.add(rem)
                    start = para.length
                } else {
                    lines.add(rem.substring(0, count))
                    start += count
                }
            }
        }
        if (truncated && lines.isNotEmpty()) {
            val idx = lines.lastIndex
            var last = lines[idx].trimEnd()
            if (last.isEmpty()) last = "…"
            else if (last.length > 1) last = last.dropLast(1) + "…" else last = "…"
            lines[idx] = last
        }
        return lines
    }

    private fun drawLines(canvas: Canvas, lines: List<String>, paint: Paint, x: Float, yTop: Float, lineHeight: Float): Float {
        var y = yTop
        for (line in lines) {
            canvas.drawText(line, x, y - paint.ascent(), paint)
            y += lineHeight
        }
        return y
    }

    private fun drawBackground(canvas: Canvas, w: Int, h: Int) {
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(0xFF07111F.toInt(), 0xFF0D2236.toInt(), 0xFF0A1628.toInt()),
                null, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.86f, h * 0.08f, w * 0.62f,
                intArrayOf(0x3300D9C4, 0x1400D9C4, 0x0000D9C4),
                null, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(w * 0.86f, h * 0.08f, w * 0.62f, glowPaint)
        val glow2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.08f, h * 0.92f, w * 0.50f,
                intArrayOf(0x22A78BFA, 0x0FA78BFA, 0x00A78BFA),
                null, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(w * 0.08f, h * 0.92f, w * 0.50f, glow2)
        // 细网格装饰（右下角，低透明度）
        val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x10FFFFFF
            strokeWidth = 1.5f
            style = Paint.Style.STROKE
        }
        val step = 54f
        for (i in 0..8) {
            val x = w - 40f - i * step
            canvas.drawLine(x, h * 0.55f, x, h.toFloat(), grid)
        }
        for (i in 0..10) {
            val y = h - 30f - i * step
            canvas.drawLine(w * 0.35f, y, w.toFloat(), y, grid)
        }
    }

    private fun accentForType(typeLabel: String): Int = when {
        typeLabel.contains("PDF") -> 0xFFFF8A65.toInt()
        typeLabel.contains("Word") -> 0xFF64B5F6.toInt()
        typeLabel.contains("视频") -> 0xFFA78BFA.toInt()
        else -> 0xFF2DD4BF.toInt()
    }

    private fun drawBrandHeader(canvas: Canvas, w: Int, y: Float, typeLabel: String): Float {
        val pad = 72f
        // 品牌角标：渐变圆角方块 + 文字「研」
        val markRect = RectF(pad, y, pad + 46f, y + 46f)
        val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                pad, y, pad + 46f, y + 46f,
                intArrayOf(0xFF00D9C4.toInt(), 0xFF22D3EE.toInt()),
                null, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(markRect, 13f, 13f, markPaint)
        val markText = paintOf(26f, 0xFF04201E.toInt(), bold = true).apply { textAlign = Paint.Align.CENTER }
        canvas.drawText("研", pad + 23f, y + 33f, markText)
        val brandPaint = paintOf(31f, 0xFFE6F1F7.toInt(), bold = true)
        canvas.drawText("微信公众号科研", pad + 62f, y + 34f, brandPaint)
        // 右上类型徽标
        val accent = accentForType(typeLabel)
        val badgePaint = paintOf(26f, accent, bold = true)
        val badgeText = typeLabel
        val tw = badgePaint.measureText(badgeText)
        val pillW = tw + 44f
        val pillRect = RectF(w - pad - pillW, y + 2f, w - pad, y + 48f)
        val pillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (accent and 0x00FFFFFF) or 0x26000000 }
        canvas.drawRoundRect(pillRect, 23f, 23f, pillBg)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = (accent and 0x00FFFFFF) or 0x66000000
        }
        canvas.drawRoundRect(pillRect, 23f, 23f, border)
        canvas.drawText(badgeText, pillRect.left + 22f, y + 34f, badgePaint)
        return y + 46f
    }

    private fun drawDivider(canvas: Canvas, w: Int, y: Float) {
        val pad = 72f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                pad, y, w - pad, y,
                intArrayOf(0xCC2DD4BF.toInt(), 0x552DD4BF.toInt(), 0x002DD4BF),
                null, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(pad, y, w - pad, y + 2.4f, p)
    }

    private fun drawTagsFlow(canvas: Canvas, tags: List<String>, x0: Float, y0: Float, maxWidth: Float): Float {
        if (tags.isEmpty()) return y0
        val textPaint = paintOf(27f, 0xFF8CF5EA.toInt(), bold = true)
        val chipH = 52f
        val padH = 20f
        val gap = 12f
        var x = x0
        var y = y0
        for (tag in tags.take(8)) {
            val label = if (tag.length > 14) tag.take(13) + "…" else tag
            val text = "#$label"
            val tw = textPaint.measureText(text)
            val chipW = tw + padH * 2
            if (x > x0 && x + chipW > x0 + maxWidth) {
                x = x0
                y += chipH + gap
            }
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1F2DD4BF }
            val rect = RectF(x, y, x + chipW, y + chipH)
            canvas.drawRoundRect(rect, 26f, 26f, bg)
            canvas.drawText(text, x + padH, y + chipH / 2f - (textPaint.ascent() + textPaint.descent()) / 2f, textPaint)
            x += chipW + gap
        }
        return y + chipH
    }

    private fun drawCardBox(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, accent: Int, fillAlpha: Int = 0x14) {
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (0x00FFFFFF or (fillAlpha shl 24)) }
        val radius = 30f
        canvas.drawRoundRect(RectF(left, top, right, bottom), radius, radius, bg)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = 0x2EFFFFFF
        }
        canvas.drawRoundRect(RectF(left, top, right, bottom), radius, radius, border)
        val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        canvas.drawRoundRect(RectF(left + 2f, top + 24f, left + 9f, bottom - 24f), 4f, 4f, bar)
    }

    private fun renderArticleCard(c: ExportArticleContent): Bitmap {
        val w = 1080
        val maxH = 2800
        val bmp = Bitmap.createBitmap(w, maxH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val pad = 72f
        val contentW = w - pad * 2
        drawBackground(canvas, w, maxH)
        var y = 68f
        y = drawBrandHeader(canvas, w, y, c.typeLabel) + 38f

        // 标题
        val titlePaint = paintOf(56f, 0xFFF8FAFC.toInt(), bold = true)
        val titleLines = wrap(c.title, titlePaint, contentW, 4)
        y = drawLines(canvas, titleLines, titlePaint, pad, y, 74f) + 18f

        // 来源 · 时间
        val metaPaint = paintOf(30f, 0xFF9FB3C8.toInt())
        val metaLines = wrap("${c.source} · ${c.timeText}", metaPaint, contentW, 2)
        y = drawLines(canvas, metaLines, metaPaint, pad, y, 44f) + 8f

        // 进度标签
        c.progressText?.let { progress ->
            val pt = paintOf(25f, 0xFF8CF5EA.toInt(), bold = true)
            val text = progress.removePrefix("阅读进度：")
            val lines = wrap(text, pt, contentW - 28f, 1)
            val line = lines.firstOrNull().orEmpty()
            val tw = pt.measureText(line)
            val rect = RectF(pad, y, pad + tw + 32f, y + 46f)
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1F2DD4BF }
            canvas.drawRoundRect(rect, 23f, 23f, bg)
            canvas.drawText(line, pad + 16f, y + 31f, pt)
            y += 60f
        }

        // 原始链接（隐私开关隐藏时不输出；仅 http/https）
        c.link?.let { link ->
            val linkPaint = paintOf(25f, 0xFF67E8F9.toInt())
            val lines = wrap(link, linkPaint, contentW, 2)
            y = drawLines(canvas, lines, linkPaint, pad, y, 38f) + 6f
        }

        y += 16f
        drawDivider(canvas, w, y)
        y += 34f

        // AI 提炼要点卡片
        if (!c.aiSummary.isNullOrBlank() || c.aiKeyPoints.isNotEmpty()) {
            val headPaint = paintOf(30f, 0xFF5EEAD4.toInt(), bold = true)
            val bodyPaint = paintOf(31f, 0xFFE2E8F0.toInt())
            val pointPaint = paintOf(30f, 0xFFD7E2F0.toInt())
            val innerW = contentW - 2 * 34f - 14f
            val summaryLines = c.aiSummary?.let { wrap(it, bodyPaint, innerW, 3) }.orEmpty()
            val pointBlocks = c.aiKeyPoints.take(4).mapIndexed { i, p ->
                wrap("${i + 1}. $p", pointPaint, innerW, 2)
            }
            var contentH = 0f
            if (summaryLines.isNotEmpty()) contentH += summaryLines.size * 46f + 10f
            for (block in pointBlocks) contentH += block.size * 45f + 8f
            val cardH = 30f + 44f + contentH + 26f
            drawCardBox(canvas, pad, y, w - pad, y + cardH, 0xFF2DD4BF.toInt())
            var cy = y + 30f
            canvas.drawText("AI 提炼要点", pad + 34f, cy + 32f, headPaint)
            cy += 44f
            if (summaryLines.isNotEmpty()) {
                cy = drawLines(canvas, summaryLines, bodyPaint, pad + 34f, cy, 46f) + 10f
            }
            for (block in pointBlocks) {
                cy = drawLines(canvas, block, pointPaint, pad + 34f, cy, 45f) + 8f
            }
            y += cardH + 26f
        }

        // 摘要 / 个人笔记卡片
        if (!c.notes.isNullOrBlank()) {
            val headPaint = paintOf(30f, 0xFFF5C77E.toInt(), bold = true)
            val notePaint = paintOf(33f, 0xFFDCE6F2.toInt())
            val innerW = contentW - 2 * 34f - 14f
            val lines = wrap(c.notes.orEmpty(), notePaint, innerW, 8)
            val cardH = 30f + 44f + lines.size * 52f + 24f
            drawCardBox(canvas, pad, y, w - pad, y + cardH, 0xFFF5C77E.toInt(), 0x10)
            var cy = y + 30f
            canvas.drawText("摘要 / 个人笔记", pad + 34f, cy + 32f, headPaint)
            cy += 44f
            drawLines(canvas, lines, notePaint, pad + 34f, cy, 52f)
            y += cardH + 26f
        }

        // 标签
        if (c.tags.isNotEmpty()) {
            y = drawTagsFlow(canvas, c.tags, pad, y, contentW) + 26f
        }

        // 底部品牌角标
        y += 6f
        drawDivider(canvas, w, y)
        y += 26f
        val footPaint = paintOf(26f, 0xFF8EA3B8.toInt(), bold = true)
        canvas.drawText("微信公众号科研 · 科研资料分享卡", pad, y + 28f, footPaint)
        val timePaint = paintOf(23f, 0xFF64748B.toInt()).apply { textAlign = Paint.Align.RIGHT }
        canvas.drawText("导出于 ${c.exportedAtText}", w - pad, y + 28f, timePaint)
        y += 48f

        val finalH = min(maxH, (y + pad - 16f).toInt())
        val out = Bitmap.createBitmap(bmp, 0, 0, w, finalH)
        bmp.recycle()
        return out
    }

    private fun renderDigestCard(c: ExportDigestContent): Bitmap {
        val w = 1080
        val maxH = 3000
        val bmp = Bitmap.createBitmap(w, maxH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val pad = 72f
        val contentW = w - pad * 2
        drawBackground(canvas, w, maxH)
        var y = 68f
        y = drawBrandHeader(canvas, w, y, c.typeLabel) + 34f

        val titlePaint = paintOf(62f, 0xFFF8FAFC.toInt(), bold = true)
        val cardTitle = "阅读${c.typeLabel}"
        canvas.drawText(cardTitle, pad, y + 58f, titlePaint)
        y += 82f
        val labelPaint = paintOf(34f, 0xFF5EEAD4.toInt(), bold = true)
        val labelLines = wrap(c.label, labelPaint, contentW, 2)
        y = drawLines(canvas, labelLines, labelPaint, pad, y, 46f) + 26f

        // 统计三格
        val gap = 18f
        val boxW = (contentW - gap * 2) / 3f
        val boxH = 150f
        val statColors = intArrayOf(0xFF5EEAD4.toInt(), 0xFF34D399.toInt(), 0xFFFBBF24.toInt())
        c.stats.take(3).forEachIndexed { i, (label, value) ->
            val left = pad + i * (boxW + gap)
            val rect = RectF(left, y, left + boxW, y + boxH)
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x14FFFFFF }
            canvas.drawRoundRect(rect, 26f, 26f, bg)
            val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 2f; color = 0x22FFFFFF
            }
            canvas.drawRoundRect(rect, 26f, 26f, border)
            val numPaint = paintOf(58f, statColors[i], bold = true).apply { textAlign = Paint.Align.CENTER }
            val labPaint = paintOf(26f, 0xFF9FB3C8.toInt()).apply { textAlign = Paint.Align.CENTER }
            canvas.drawText(value, left + boxW / 2f, y + 78f, numPaint)
            canvas.drawText(label, left + boxW / 2f, y + 122f, labPaint)
        }
        y += boxH + 32f

        // 热门话题
        if (c.hotTags.isNotEmpty()) {
            val hp = paintOf(27f, 0xFF9FB3C8.toInt(), bold = true)
            canvas.drawText("热门话题", pad, y + 26f, hp)
            y += 44f
            y = drawTagsFlow(canvas, c.hotTags, pad, y, contentW) + 28f
        }

        // 本期总结卡片
        run {
            val headPaint = paintOf(30f, 0xFF5EEAD4.toInt(), bold = true)
            val bodyPaint = paintOf(31f, 0xFFE2E8F0.toInt())
            val innerW = contentW - 2 * 34f - 14f
            val lines = wrap(c.localSummary, bodyPaint, innerW, 7)
            val cardH = 30f + 44f + lines.size * 46f + 24f
            drawCardBox(canvas, pad, y, w - pad, y + cardH, 0xFF2DD4BF.toInt())
            var cy = y + 30f
            canvas.drawText("本期总结", pad + 34f, cy + 32f, headPaint)
            cy += 44f
            drawLines(canvas, lines, bodyPaint, pad + 34f, cy, 46f)
            y += cardH + 26f
        }

        if (!c.aiSummary.isNullOrBlank()) {
            val headPaint = paintOf(30f, 0xFFA78BFA.toInt(), bold = true)
            val bodyPaint = paintOf(31f, 0xFFE2E8F0.toInt())
            val innerW = contentW - 2 * 34f - 14f
            val lines = wrap(c.aiSummary, bodyPaint, innerW, 6)
            val cardH = 30f + 44f + lines.size * 46f + 24f
            drawCardBox(canvas, pad, y, w - pad, y + cardH, 0xFFA78BFA.toInt(), 0x12)
            var cy = y + 30f
            canvas.drawText("AI 总结", pad + 34f, cy + 32f, headPaint)
            cy += 44f
            drawLines(canvas, lines, bodyPaint, pad + 34f, cy, 46f)
            y += cardH + 26f
        }

        // 收藏文章列表（最多 6 条，隐私开关已作用于 note/link）
        val itemHead = paintOf(28f, 0xFF9FB3C8.toInt(), bold = true)
        canvas.drawText("收藏文章（${c.items.size} 篇）", pad, y + 26f, itemHead)
        y += 44f
        c.items.take(6).forEachIndexed { idx, item ->
            val tPaint = paintOf(32f, 0xFFF1F5F9.toInt(), bold = true)
            val mPaint = paintOf(24f, 0xFF8EA3B8.toInt())
            val nPaint = paintOf(26f, 0xFFB6C4D6.toInt())
            val lPaint = paintOf(22f, 0xFF5EEAD4.toInt())
            val lines = wrap("${idx + 1}. ${item.title}", tPaint, contentW, 2)
            y = drawLines(canvas, lines, tPaint, pad, y, 44f) + 2f
            y = drawLines(canvas, wrap(item.meta, mPaint, contentW, 1), mPaint, pad, y, 34f) + 2f
            item.note?.let { note ->
                y = drawLines(canvas, wrap(note, nPaint, contentW, 2), nPaint, pad, y, 38f) + 2f
            }
            item.link?.let { link ->
                y = drawLines(canvas, wrap(link, lPaint, contentW, 1), lPaint, pad, y, 32f) + 2f
            }
            y += 18f
        }
        if (c.items.size > 6) {
            val morePaint = paintOf(25f, 0xFF7F93AA.toInt())
            canvas.drawText("… 仅展示前 6 条（完整列表请改用 Markdown / HTML / PDF 导出）", pad, y + 26f, morePaint)
            y += 46f
        }

        y += 6f
        drawDivider(canvas, w, y)
        y += 26f
        val footPaint = paintOf(26f, 0xFF8EA3B8.toInt(), bold = true)
        canvas.drawText("微信公众号科研 · 科研阅读${c.typeLabel}", pad, y + 28f, footPaint)
        val timePaint = paintOf(23f, 0xFF64748B.toInt()).apply { textAlign = Paint.Align.RIGHT }
        canvas.drawText("导出于 ${c.exportedAtText}", w - pad, y + 28f, timePaint)
        y += 48f

        val finalH = min(maxH, (y + pad - 16f).toInt())
        val out = Bitmap.createBitmap(bmp, 0, 0, w, finalH)
        bmp.recycle()
        return out
    }

    /** 多选导出分享长图：现代科研卡片（标题/统计/选中条目 + 脱敏后的笔记与链接），逐条不覆盖 */
    private fun renderMultiCard(c: ExportMultiContent): Bitmap {
        val w = 1080
        val maxH = 3800
        val bmp = Bitmap.createBitmap(w, maxH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val pad = 72f
        val contentW = w - pad * 2
        drawBackground(canvas, w, maxH)
        var y = 68f
        y = drawBrandHeader(canvas, w, y, c.typeLabel) + 36f

        val titlePaint = paintOf(54f, 0xFFF8FAFC.toInt(), bold = true)
        val titleLines = wrap(c.title, titlePaint, contentW, 2)
        y = drawLines(canvas, titleLines, titlePaint, pad, y, 70f) + 10f

        val statPaint = paintOf(28f, 0xFF8CF5EA.toInt(), bold = true)
        val statText = c.stats.joinToString("  ·  ") { "${it.first} ${it.second}" }
        y = drawLines(canvas, wrap(statText, statPaint, contentW, 2), statPaint, pad, y, 42f) + 12f
        drawDivider(canvas, w, y)
        y += 30f

        val shown = c.items.take(8)
        shown.forEachIndexed { idx, item ->
            val tPaint = paintOf(32f, 0xFFF1F5F9.toInt(), bold = true)
            val mPaint = paintOf(24f, 0xFF8EA3B8.toInt())
            val nPaint = paintOf(26f, 0xFFD7E2F0.toInt())
            val lPaint = paintOf(22f, 0xFF5EEAD4.toInt())
            val metaParts = mutableListOf("${idx + 1}. ${item.typeLabel}", item.source, item.timeText)
            item.progressText?.let { metaParts.add(it.removePrefix("阅读进度：").removePrefix("观看进度：")) }
            y = drawLines(canvas, wrap(item.title, tPaint, contentW, 2), tPaint, pad, y, 44f) + 2f
            y = drawLines(canvas, wrap(metaParts.joinToString(" · "), mPaint, contentW, 2), mPaint, pad, y, 34f) + 3f
            item.aiKeyPoints.firstOrNull()?.let { point ->
                val aiPaint = paintOf(25f, 0xFF9FF5EA.toInt())
                y = drawLines(canvas, wrap("AI 要点：$point", aiPaint, contentW, 2), aiPaint, pad, y, 36f) + 2f
            }
            item.notes?.let { note ->
                y = drawLines(canvas, wrap("笔记：$note", nPaint, contentW, 2), nPaint, pad, y, 38f) + 2f
            }
            item.link?.let { link ->
                y = drawLines(canvas, wrap(link, lPaint, contentW, 1), lPaint, pad, y, 32f) + 2f
            }
            y += 20f
            if (idx < shown.lastIndex) {
                val sep = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x18FFFFFF }
                canvas.drawRect(pad, y - 8f, w - pad, y - 7f, sep)
            }
        }
        if (c.items.size > shown.size) {
            val morePaint = paintOf(25f, 0xFF7F93AA.toInt())
            canvas.drawText("… 仅展示前 8 条（完整列表请改用 Markdown / HTML / PDF 导出）", pad, y + 26f, morePaint)
            y += 46f
        }
        val noticePaint = paintOf(21f, 0xFF7F93AA.toInt())
        y = drawLines(canvas, wrap(c.notice, noticePaint, contentW, 2), noticePaint, pad, y + 4f, 30f) + 14f

        drawDivider(canvas, w, y)
        y += 26f
        val footPaint = paintOf(26f, 0xFF8EA3B8.toInt(), bold = true)
        canvas.drawText("${c.footerBrand} · 多选资料分享卡", pad, y + 28f, footPaint)
        val timePaint = paintOf(23f, 0xFF64748B.toInt()).apply { textAlign = Paint.Align.RIGHT }
        canvas.drawText("导出于 ${c.exportedAtText}", w - pad, y + 28f, timePaint)
        y += 48f

        val finalH = min(maxH, (y + pad - 16f).toInt())
        val out = Bitmap.createBitmap(bmp, 0, 0, w, finalH)
        bmp.recycle()
        return out
    }

    // ------------------------------------------------------------------
    // PDF（Android 原生 PdfDocument 分页排版，A4 595x842pt）
    // ------------------------------------------------------------------

    private object PdfExporter {
        private const val PAGE_W = 595
        private const val PAGE_H = 842
        private const val MARGIN = 46f
        private const val BOTTOM = PAGE_H - 58f

        private class Writer(private val file: File, private val brand: String, private val exportedAt: String) {
            private val doc = PdfDocument()
            private var pageNo = 0
            private var page: PdfDocument.Page? = null
            private var canvas: Canvas? = null
            var y = MARGIN

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF111827.toInt(); textSize = 19f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF1F2937.toInt(); textSize = 10.5f
            }
            val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF5B6779.toInt(); textSize = 9.4f
            }
            val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF7A8699.toInt(); textSize = 8f
            }
            private val h2Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF0F766E.toInt(); textSize = 12.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF0F766E.toInt()
            }
            private val rulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFE2E8F0.toInt(); strokeWidth = 0.8f
            }

            private fun currentWidth(): Float = PAGE_W - 2 * MARGIN

            private fun startPage() {
                pageNo += 1
                val p = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create())
                page = p
                canvas = p.canvas
                canvas?.drawRect(0f, 0f, PAGE_W.toFloat(), PAGE_H.toFloat(), Paint().apply { color = 0xFFFFFFFF.toInt() })
                // 页眉品牌小字
                canvas?.drawText(brand, MARGIN, 30f, smallPaint)
                canvas?.drawRect(MARGIN, 36f, MARGIN + 34f, 38.4f, accentPaint)
                y = MARGIN + 10f
            }

            private fun finishPage() {
                val p = page ?: return
                val c = canvas
                if (c != null) {
                    c.drawLine(MARGIN, PAGE_H - 44f, PAGE_W - MARGIN, PAGE_H - 44f, rulePaint)
                    c.drawText("$brand · 导出于 $exportedAt", MARGIN, PAGE_H - 30f, smallPaint)
                    val pageText = "第 $pageNo 页"
                    val tw = smallPaint.measureText(pageText)
                    c.drawText(pageText, PAGE_W - MARGIN - tw, PAGE_H - 30f, smallPaint)
                }
                doc.finishPage(p)
                page = null
                canvas = null
            }

            private fun ensure(h: Float) {
                if (page == null) startPage()
                if (y + h > BOTTOM) {
                    finishPage()
                    startPage()
                }
            }

            fun space(h: Float) {
                if (page == null) startPage()
                if (y + h <= BOTTOM) y += h
            }

            fun paragraph(text: String, paint: Paint, lineHeight: Float, xOffset: Float = 0f, spacingAfter: Float = 4f) {
                val maxWidth = currentWidth() - xOffset
                val lines = wrap(text, paint, maxWidth, maxLines = 2000)
                if (lines.isEmpty()) return
                for (line in lines) {
                    if (line.isEmpty()) {
                        space(lineHeight * 0.55f)
                        continue
                    }
                    ensure(lineHeight)
                    val c = canvas ?: continue
                    c.drawText(line, MARGIN + xOffset, y - paint.ascent(), paint)
                    y += lineHeight
                }
                y += spacingAfter
            }

            fun heading(text: String) {
                if (page != null) y += 6f
                ensure(22f)
                val c = canvas ?: return
                c.drawRect(MARGIN, y + 1f, MARGIN + 3f, y + 13f, accentPaint)
                paragraph(text, h2Paint, 17f, xOffset = 9f, spacingAfter = 5f)
            }

            fun rule() {
                ensure(12f)
                val c = canvas ?: return
                c.drawLine(MARGIN, y + 4f, PAGE_W - MARGIN, y + 4f, rulePaint)
                y += 12f
            }

            fun write() {
                try {
                    if (page == null) startPage()
                    finishPage()
                    FileOutputStream(file).use { out -> doc.writeTo(out) }
                } finally {
                    try {
                        doc.close()
                    } catch (_: Exception) {
                    }
                }
            }

            private fun wrap(text: String, paint: Paint, maxWidth: Float, maxLines: Int): List<String> {
                val paras = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
                val lines = ArrayList<String>()
                var truncated = false
                for (paraRaw in paras) {
                    if (truncated) break
                    val para = paraRaw.trimEnd()
                    if (para.isEmpty()) {
                        if (lines.size < maxLines) lines.add("") else {
                            truncated = true
                            break
                        }
                        continue
                    }
                    var start = 0
                    while (start < para.length) {
                        if (lines.size >= maxLines) {
                            truncated = true
                            break
                        }
                        val rem = para.substring(start)
                        var count = paint.breakText(rem, true, maxWidth, null)
                        if (count <= 0) count = 1
                        if (count >= rem.length) {
                            lines.add(rem)
                            start = para.length
                        } else {
                            lines.add(rem.substring(0, count))
                            start += count
                        }
                    }
                }
                if (truncated && lines.isNotEmpty()) {
                    val idx = lines.lastIndex
                    val last = lines[idx].trimEnd()
                    lines[idx] = if (last.length > 1) last.dropLast(1) + "…" else "…"
                }
                return lines
            }
        }

        private fun writeAnnotations(w: Writer, item: ExportArticleContent) {
            if (item.annotations.isEmpty()) return
            w.heading("划线高亮与批注（${item.annotations.size}）")
            for (a in item.annotations) {
                w.paragraph(a.quote, w.bodyPaint, 16f, xOffset = 6f, spacingAfter = 2f)
                val meta = buildString {
                    append("颜色：").append(a.colorName)
                    a.note?.let { append("    批注：").append(it) }
                    when (a.status) {
                        ExportAnnotationStatus.LOCATED -> Unit
                        ExportAnnotationStatus.UNRESOLVED -> append("    位置：原文已变化，暂无法定位")
                        ExportAnnotationStatus.UNKNOWN -> append("    位置：未核验（缺少可用离线正文）")
                    }
                }
                w.paragraph(meta, w.metaPaint, 13.2f, xOffset = 6f, spacingAfter = 6f)
            }
        }

        fun writeArticle(c: ExportArticleContent, file: File) {
            val w = Writer(file, c.footerBrand, c.exportedAtText)
            try {
                // 类型标签
                w.paragraph(c.typeLabel, w.metaPaint, 12f, spacingAfter = 3f)
                w.paragraph(c.title, w.titlePaint, 25f, spacingAfter = 7f)
                w.paragraph("来源：${c.source}    时间：${c.timeText}", w.metaPaint, 13.5f, spacingAfter = 1f)
                if (c.tags.isNotEmpty()) {
                    w.paragraph("标签：${c.tags.joinToString(" ") { "#$it" }}", w.metaPaint, 13.5f, spacingAfter = 1f)
                }
                c.link?.let { w.paragraph("链接：$it", w.metaPaint, 13.5f, spacingAfter = 1f) }
                c.progressText?.let { w.paragraph(it, w.metaPaint, 13.5f, spacingAfter = 1f) }
                w.space(4f)
                w.rule()
                if (!c.aiSummary.isNullOrBlank()) {
                    w.heading("AI 摘要")
                    w.paragraph(c.aiSummary, w.bodyPaint, 16f, spacingAfter = 6f)
                }
                if (c.aiKeyPoints.isNotEmpty()) {
                    w.heading("AI 提炼要点")
                    c.aiKeyPoints.forEachIndexed { i, p ->
                        w.paragraph("${i + 1}. $p", w.bodyPaint, 16f, xOffset = 4f, spacingAfter = 4f)
                    }
                }
                if (!c.notes.isNullOrBlank()) {
                    w.heading("摘要 / 个人笔记")
                    w.paragraph(c.notes, w.bodyPaint, 16.5f, spacingAfter = 6f)
                }
                writeAnnotations(w, c)
                c.notice?.let {
                    w.space(6f)
                    w.paragraph(it, w.metaPaint, 13.5f, spacingAfter = 4f)
                }
            } finally {
                w.write()
            }
        }

        fun writeDigest(c: ExportDigestContent, file: File) {
            val w = Writer(file, c.footerBrand, c.exportedAtText)
            try {
                w.paragraph(c.typeLabel, w.metaPaint, 12f, spacingAfter = 3f)
                w.paragraph(c.title, w.titlePaint, 25f, spacingAfter = 7f)
                w.paragraph(c.stats.joinToString("    ") { "${it.first} ${it.second}" }, w.metaPaint, 14f, spacingAfter = 5f)
                if (c.hotTags.isNotEmpty()) {
                    w.paragraph("热门话题：${c.hotTags.joinToString("  ")}", w.metaPaint, 13.5f, spacingAfter = 3f)
                }
                w.rule()
                w.heading("本期总结")
                w.paragraph(c.localSummary, w.bodyPaint, 16.5f, spacingAfter = 6f)
                if (!c.aiSummary.isNullOrBlank()) {
                    w.heading("AI 总结")
                    w.paragraph(c.aiSummary, w.bodyPaint, 16f, spacingAfter = 6f)
                }
                w.heading("收藏文章（${c.items.size} 篇）")
                if (c.items.isEmpty()) {
                    w.paragraph("本周期内没有收藏。", w.bodyPaint, 16f)
                } else {
                    c.items.forEachIndexed { idx, item ->
                        w.paragraph("${idx + 1}. ${item.title}", w.bodyPaint, 16f, spacingAfter = 2f)
                        w.paragraph(item.meta, w.metaPaint, 13f, xOffset = 8f, spacingAfter = 1f)
                        if (item.tags.isNotEmpty()) {
                            w.paragraph("标签：${item.tags.joinToString(" ") { "#$it" }}", w.metaPaint, 13f, xOffset = 8f, spacingAfter = 1f)
                        }
                        item.link?.let { w.paragraph("链接：$it", w.metaPaint, 13f, xOffset = 8f, spacingAfter = 1f) }
                        item.note?.let { w.paragraph(it, w.bodyPaint, 14.5f, xOffset = 8f, spacingAfter = 4f) }
                        w.space(4f)
                    }
                }
            } finally {
                w.write()
            }
        }

        fun writeMulti(c: ExportMultiContent, file: File) {
            val w = Writer(file, c.footerBrand, c.exportedAtText)
            try {
                w.paragraph(c.typeLabel, w.metaPaint, 12f, spacingAfter = 3f)
                w.paragraph(c.title, w.titlePaint, 25f, spacingAfter = 7f)
                w.paragraph(c.stats.joinToString("    ") { "${it.first} ${it.second}" }, w.metaPaint, 14f, spacingAfter = 5f)
                w.rule()
                c.items.forEachIndexed { idx, item ->
                    w.heading("${idx + 1}. ${item.title}")
                    w.paragraph("类型：${item.typeLabel}    来源：${item.source}    时间：${item.timeText}", w.metaPaint, 13.5f, spacingAfter = 1f)
                    if (item.tags.isNotEmpty()) {
                        w.paragraph("标签：${item.tags.joinToString(" ") { "#$it" }}", w.metaPaint, 13.5f, spacingAfter = 1f)
                    }
                    item.link?.let { w.paragraph("链接：$it", w.metaPaint, 13.5f, spacingAfter = 1f) }
                    item.progressText?.let { w.paragraph(it, w.metaPaint, 13.5f, spacingAfter = 2f) }
                    if (!item.aiSummary.isNullOrBlank()) {
                        w.paragraph("AI 摘要：${item.aiSummary}", w.bodyPaint, 15f, spacingAfter = 3f)
                    }
                    if (item.aiKeyPoints.isNotEmpty()) {
                        w.paragraph("AI 提炼要点：", w.metaPaint, 13.5f, spacingAfter = 1f)
                        item.aiKeyPoints.forEachIndexed { i, p ->
                            w.paragraph("${i + 1}. $p", w.bodyPaint, 15f, xOffset = 8f, spacingAfter = 2f)
                        }
                    }
                    if (!item.notes.isNullOrBlank()) {
                        w.paragraph("摘要 / 个人笔记：${item.notes}", w.bodyPaint, 15f, spacingAfter = 4f)
                    }
                    writeAnnotations(w, item)
                    w.space(8f)
                }
                w.rule()
                w.paragraph(c.notice, w.metaPaint, 13.5f, spacingAfter = 4f)
            } finally {
                w.write()
            }
        }
    }
}

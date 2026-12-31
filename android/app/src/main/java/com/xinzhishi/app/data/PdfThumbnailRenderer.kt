package com.xinzhishi.app.data

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import kotlin.math.roundToInt

/** 轻量 PDF 首页缩略图渲染（原生 PdfRenderer，失败返回 null，不抛异常） */
object PdfThumbnailRenderer {
    fun renderFirstPage(path: String, targetWidthPx: Int = 420): Bitmap? {
        val file = try {
            File(path).takeIf { it.exists() && it.isFile }
        } catch (_: Exception) {
            null
        } ?: return null
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        var page: PdfRenderer.Page? = null
        try {
            pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)
            if (renderer.pageCount <= 0) return null
            page = renderer.openPage(0)
            val w = targetWidthPx.coerceIn(120, 1400)
            val h = (w.toFloat() * page.height / page.width.coerceAtLeast(1)).roundToInt().coerceIn(80, 1800)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bitmap
        } catch (_: Exception) {
            return null
        } finally {
            try {
                page?.close()
            } catch (_: Exception) {
            }
            try {
                renderer?.close()
            } catch (_: Exception) {
            }
            try {
                pfd?.close()
            } catch (_: Exception) {
            }
        }
    }
}

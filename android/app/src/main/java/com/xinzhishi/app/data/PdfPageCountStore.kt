package com.xinzhishi.app.data

import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * PDF 真实总页数独立元数据存储（纯 Kotlin 文件/内存缓存，可 JVM 单测）：
 * - 不依赖可编辑的 summary 字段：优先内存缓存 → 独立元数据文件（files/document_meta/<sha256(url)>.pages）
 *   → 本地 PDF 原件（PdfRenderer 读取，回调注入）→ 最后才回退旧版 summary 正则；
 * - 编辑摘要、AI 帮读、标签修改都不会改变真实页数，`P.3/5 60%` 显示与导出保持正确；
 * - 备份 JSON 可携带 pdf_page_count，空库还原后重新写入元数据（缺失原件占位条目仍保留真实页数）。
 */
object PdfPageCountStore {
    private val cache = ConcurrentHashMap<String, Int>()

    private fun key(baseDir: File, url: String): String = baseDir.absolutePath + "|" + url

    fun metaFileName(url: String): String =
        UpdatePolicy.sha256Hex(url.toByteArray(Charsets.UTF_8)) + ".pages"

    fun metaFile(baseDir: File, url: String): File = File(baseDir, metaFileName(url))

    fun readMeta(baseDir: File, url: String): Int? {
        if (url.isBlank()) return null
        return try {
            val f = metaFile(baseDir, url)
            if (!f.isFile) return null
            f.readText(Charsets.UTF_8).trim().toIntOrNull()?.takeIf { it > 0 }
        } catch (_: Exception) {
            null
        }
    }

    fun writeMeta(baseDir: File, url: String, count: Int): Boolean {
        if (url.isBlank() || count <= 0) return false
        return try {
            if (!baseDir.exists()) baseDir.mkdirs()
            val target = metaFile(baseDir, url)
            val tmp = File(baseDir, target.name + ".tmp")
            FileOutputStream(tmp).use { it.write(count.toString().toByteArray(Charsets.UTF_8)) }
            if (!tmp.renameTo(target)) {
                target.writeText(count.toString(), Charsets.UTF_8)
                tmp.delete()
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun remember(baseDir: File, url: String, count: Int) {
        if (url.isBlank() || count <= 0) return
        cache[key(baseDir, url)] = count
        writeMeta(baseDir, url, count)
    }

    /**
     * 解析 PDF 总页数：缓存 → 独立元数据 → 本地原件读取回调 → legacy summary 正则兜底。
     * `pageCountReader` 仅在本地原件存在且没有缓存/元数据时调用；结果会写回缓存与独立元数据。
     */
    fun resolve(
        baseDir: File,
        url: String,
        localFilePath: String?,
        fallbackSummary: String?,
        pageCountReader: (String) -> Int,
    ): Int {
        if (url.isBlank()) return PdfProgressPolicy.pageCountFromSummary(fallbackSummary)
        val k = key(baseDir, url)
        cache[k]?.takeIf { it > 0 }?.let { return it }
        readMeta(baseDir, url)?.let {
            cache[k] = it
            return it
        }
        if (!localFilePath.isNullOrBlank()) {
            val f = File(localFilePath)
            if (f.isFile && f.length() > 0L) {
                val c = runCatching { pageCountReader(f.absolutePath) }.getOrNull() ?: 0
                if (c > 0) {
                    remember(baseDir, url, c)
                    return c
                }
            }
        }
        // 仅兼容旧条目/缺失原件且无元数据时的摘要解析兜底
        return PdfProgressPolicy.pageCountFromSummary(fallbackSummary)
    }

    /** 清空指定元数据目录的缓存与磁盘文件（清空全部数据/测试用） */
    fun clearBaseDir(baseDir: File) {
        val prefix = baseDir.absolutePath + "|"
        cache.keys.removeIf { it.startsWith(prefix) }
        runCatching { if (baseDir.exists()) baseDir.listFiles()?.forEach { it.delete() } }
    }

    fun clearCacheForTests() {
        cache.clear()
    }
}

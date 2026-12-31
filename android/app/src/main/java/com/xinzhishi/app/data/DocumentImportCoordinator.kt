package com.xinzhishi.app.data

import java.io.File

/** 已入库本地文档记录（纯数据，测试可模拟数据库行） */
data class StoredDocument(
    val id: Long,
    val url: String,
    val kindKey: String,
    val localPath: String?,
    val coverPath: String?,
    val title: String = "",
    val summary: String = "",
    val progressPercent: Int = 0,
    val progressPage: Int = 0,
    val progressSeconds: Int = 0,
    val lastReadAt: Long = 0L,
)

/** 待发布的文档导入候选（tempFile/tempCover 为本次任务独占临时文件，正式路径由协调器在锁内生成） */
data class DocumentImportCandidate(
    val url: String,
    val kindKey: String,
    val hash: String,
    val safeName: String,
    val title: String,
    val account: String,
    val summary: String,
    val createdAt: Long,
    val tempFile: File,
    val tempCover: File? = null,
)

sealed class DocumentPublishOutcome {
    data class Added(val record: StoredDocument, val relinked: Boolean) : DocumentPublishOutcome()
    data class Exists(val record: StoredDocument) : DocumentPublishOutcome()
    data class Error(val message: String) : DocumentPublishOutcome()
}

/**
 * 文档导入发布协调器（纯 Kotlin + 文件 IO，可 JVM 单测）：
 * - 每次导入使用独立唯一 temp 文件；**写入/发布到正式路径与二次查重均在锁内完成**；
 * - 锁内若已有同 URL 且原件完好的条目 → 仅清理本次自有 temp/tempCover，绝不触碰已入库正式原件或封面；
 * - 锁内若命中「缺失本地原件的占位条目」（备份还原后原件缺失）→ 复用同一 DB 记录（保留 id/标题/笔记/进度），
 *   把本次 temp 发布到正式路径并回填 local_file_path / cover_path（relinked=true），避免判重拒绝；
 * - 并发两个任务导入同内容时：第一个发布并入库，第二个在锁内看到已存在，仅删除自己的 temp，正式原件完好。
 */
class DocumentImportCoordinator(
    private val documentsDir: File,
    private val coversDir: File,
    private val lock: Any,
    private val findExisting: (String) -> StoredDocument?,
    private val insertNew: (candidate: DocumentImportCandidate, localFilePath: String, coverPath: String?) -> StoredDocument?,
    private val updateRelinked: (existing: StoredDocument, localFilePath: String, coverPath: String?) -> StoredDocument?,
    /** 锁内前置条件检查（例如数据清空代次）：返回非 null 错误消息时取消发布并清理自有临时文件 */
    private val precheckLocked: () -> String? = { null },
) {
    companion object {
        /** DB v5 规范资料类型（article / pdf / word / video）；docx/doc 细分归一到 word */
        fun canonicalKindKey(key: String?): String = when (key?.trim()?.lowercase()) {
            "pdf" -> ItemType.PDF.key
            "docx", "doc", "word" -> ItemType.WORD.key
            "video" -> ItemType.VIDEO.key
            else -> ItemType.ARTICLE.key
        }

        fun kindsCompatible(existingKey: String?, actualKey: String): Boolean =
            canonicalKindKey(existingKey) == canonicalKindKey(actualKey)
    }

    fun isPlaceholder(record: StoredDocument): Boolean {
        val path = record.localPath
        if (path.isNullOrBlank()) return true
        val f = File(path)
        return !f.isFile || f.length() <= 0L
    }

    fun publish(candidate: DocumentImportCandidate): DocumentPublishOutcome {
        synchronized(lock) {
            var tempCoverMovedOrDeleted = false
            try {
                precheckLocked()?.let { message ->
                    cleanupOwnTemp(candidate)
                    return DocumentPublishOutcome.Error(message)
                }
                val existing = findExisting(candidate.url)
                val existingKindMatches = existing != null && kindsCompatible(existing.kindKey, candidate.kindKey)
                if (existing != null && !isPlaceholder(existing) && existingKindMatches) {
                    // 二次查重命中真实已入库条目：只清理本次自有临时文件，绝不删除已存在的正式原件/封面
                    cleanupOwnTemp(candidate)
                    return DocumentPublishOutcome.Exists(existing)
                }
                // 命中缺失原件占位条目，或旧记录 item_type 与本次实际校验类型不一致 → 走复用发布/类型纠正

                val targetDir = File(documentsDir, "${candidate.kindKey}/${candidate.hash}")
                if (!targetDir.isDirectory && !targetDir.mkdirs() && !targetDir.isDirectory) {
                    cleanupOwnTemp(candidate)
                    return DocumentPublishOutcome.Error("保存文件失败，请重试")
                }
                val target = File(targetDir, candidate.safeName)
                val reuseTarget = target.isFile && target.length() > 0L && target.length() == candidate.tempFile.length()
                if (reuseTarget) {
                    candidate.tempFile.delete()
                } else {
                    if (target.exists()) target.delete()
                    if (!candidate.tempFile.renameTo(target)) {
                        try {
                            candidate.tempFile.copyTo(target, overwrite = true)
                            candidate.tempFile.delete()
                        } catch (_: Exception) {
                            cleanupOwnTemp(candidate)
                            return DocumentPublishOutcome.Error("保存文件失败，请重试")
                        }
                    }
                }

                // 发布封面（仅本次 tempCover，不存在/已存在均不触碰其它封面文件）
                var finalCover: String? = existing?.coverPath
                val tempCover = candidate.tempCover
                if (tempCover != null && tempCover.isFile && tempCover.length() > 0L) {
                    coversDir.mkdirs()
                    val coverTarget = File(coversDir, "pdf_${candidate.hash}.jpg")
                    val coverExists = coverTarget.isFile && coverTarget.length() > 0L
                    if (coverExists) {
                        tempCover.delete()
                        tempCoverMovedOrDeleted = true
                        if (finalCover.isNullOrBlank() || !File(finalCover).isFile) finalCover = coverTarget.absolutePath
                    } else {
                        if (!tempCover.renameTo(coverTarget)) {
                            try {
                                tempCover.copyTo(coverTarget, overwrite = true)
                                tempCover.delete()
                            } catch (_: Exception) {
                                tempCover.delete()
                            }
                        }
                        tempCoverMovedOrDeleted = true
                        if (coverTarget.isFile && coverTarget.length() > 0L) finalCover = coverTarget.absolutePath
                    }
                }

                val outcome: DocumentPublishOutcome
                if (existing != null) {
                    val updated = updateRelinked(existing, target.absolutePath, finalCover)
                    outcome = if (updated == null) {
                        DocumentPublishOutcome.Error("保存失败，请重试")
                    } else {
                        DocumentPublishOutcome.Added(updated, relinked = true)
                    }
                } else {
                    val inserted = insertNew(candidate, target.absolutePath, finalCover)
                    outcome = if (inserted == null) {
                        DocumentPublishOutcome.Error("保存失败，请重试")
                    } else {
                        DocumentPublishOutcome.Added(inserted, relinked = false)
                    }
                }
                if (outcome is DocumentPublishOutcome.Error && !reuseTarget) {
                    // 本次刚发布但数据库写入失败：仅清理本次新建的孤立文件（不触碰既有条目）
                    runCatching { if (target.exists()) target.delete() }
                    runCatching {
                        var p = target.parentFile
                        while (p != null && p.path.startsWith(documentsDir.absolutePath) && p != documentsDir) {
                            val children = p.listFiles()
                            if (children != null && children.isEmpty()) {
                                p.delete()
                            } else break
                            p = p.parentFile
                        }
                    }
                }
                if (!tempCoverMovedOrDeleted) cleanupOwnTemp(candidate)
                return outcome
            } catch (_: Exception) {
                cleanupOwnTemp(candidate)
                return DocumentPublishOutcome.Error("保存文件失败，请重试")
            }
        }
    }

    fun cleanupOwnTemp(candidate: DocumentImportCandidate) {
        runCatching { if (candidate.tempFile.exists()) candidate.tempFile.delete() }
        runCatching { candidate.tempCover?.let { if (it.exists()) it.delete() } }
    }
}

/**
 * 缺失原件阅读页「重新导入关联」校验策略（纯 Kotlin，可 JVM 单测）：
 * 新文件 SHA-256 对应的 local:// 地址必须与目标记录 URL 完全匹配，发布结果 ID/URL 必须仍是目标记录；
 * 选错原件（不同内容/不同类型）明确拒绝并提示，绝不插入新记录或误报「已关联」。
 */
object DocumentRelinkPolicy {
    const val MISMATCH_MESSAGE = "所选文件与当前记录不匹配，未覆盖原记录"
    const val TARGET_MISSING_MESSAGE = "目标记录不存在"

    fun matchesTarget(targetUrl: String?, actualLocalUrl: String): Boolean =
        !targetUrl.isNullOrBlank() && targetUrl == actualLocalUrl

    /** 锁内发布前核对目标记录存在且 URL（即实际文件类型+SHA-256）匹配 */
    fun precheckMessage(target: StoredDocument?, expectedId: Long, actualLocalUrl: String): String? = when {
        target == null || target.id != expectedId -> TARGET_MISSING_MESSAGE
        !matchesTarget(target.url, actualLocalUrl) -> MISMATCH_MESSAGE
        else -> null
    }

    /** 发布后核对结果记录仍是目标 ID 且 URL 匹配，防止串到其它记录 */
    fun matchesPublishedRecord(expectedId: Long, expectedUrl: String, published: StoredDocument): Boolean =
        published.id == expectedId && published.url == expectedUrl
}

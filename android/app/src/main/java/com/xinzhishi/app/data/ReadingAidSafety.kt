package com.xinzhishi.app.data

/** 帮读写库判定 */
enum class ReadingAidWriteDecision {
    WRITE,
    REJECT_STALE,
    REJECT_ARTICLE_MISSING,
}

/**
 * AI 帮读问答历史保留 / 并发合并 / 过期代次拒写（纯逻辑，可单测）：
 * - 重新生成帮读或编辑文章元数据时，绝不丢失已有 qaHistory；
 * - 生成与追问并发写入时按列合并，不会互相覆盖；
 * - 写入前校验文章仍存在且清空代次未变。
 */
object ReadingAidHistoryPolicy {
    const val MAX_QA_ENTRIES = 20

    private fun qaKey(e: QaEntry): String = "${e.createdAt}\u0000${e.question}\u0000${e.answer}"

    fun mergeQaHistory(vararg lists: List<QaEntry>): List<QaEntry> {
        val out = ArrayList<QaEntry>()
        val seen = HashSet<String>()
        for (list in lists) {
            for (e in list) {
                if (e.question.isBlank() || e.answer.isBlank()) continue
                if (seen.add(qaKey(e))) out.add(e)
            }
        }
        return out.takeLast(MAX_QA_ENTRIES)
    }

    fun appendQa(current: List<QaEntry>, entry: QaEntry): List<QaEntry> =
        mergeQaHistory(current, listOf(entry))

    /** 用新生成的帮读内容覆盖生成列，同时保留并合并所有已有问答历史 */
    fun mergeGenerated(existing: ReadingAid?, incoming: ReadingAid): ReadingAid =
        incoming.copy(qaHistory = mergeQaHistory(existing?.qaHistory ?: emptyList(), incoming.qaHistory))

    /** 文章元数据变化后使生成内容失效，但保留问答历史 */
    fun invalidateGenerated(aid: ReadingAid): ReadingAid = aid.copy(
        summary = "",
        keyPoints = emptyList(),
        quotedInsights = emptyList(),
        suggestedQuestions = emptyList(),
        generatedAt = 0L,
        expiresAt = 0L,
    )

    fun invalidateGenerated(existing: ReadingAid?, holder: ReadingAid): ReadingAid =
        invalidateGenerated(existing ?: holder)

    fun decideWrite(articleExists: Boolean, expectedVersion: Long, currentVersion: Long): ReadingAidWriteDecision = when {
        !articleExists -> ReadingAidWriteDecision.REJECT_ARTICLE_MISSING
        expectedVersion != currentVersion -> ReadingAidWriteDecision.REJECT_STALE
        else -> ReadingAidWriteDecision.WRITE
    }

    fun writeRejectionMessage(decision: ReadingAidWriteDecision): String? = when (decision) {
        ReadingAidWriteDecision.WRITE -> null
        ReadingAidWriteDecision.REJECT_STALE -> "数据已清空，本次 AI 结果未保存"
        ReadingAidWriteDecision.REJECT_ARTICLE_MISSING -> "文章已不存在，本次 AI 结果未保存"
    }

    fun hasGeneratedContent(aid: ReadingAid?): Boolean {
        if (aid == null) return false
        return aid.generatedAt > 0L && aid.expiresAt > aid.generatedAt &&
            (aid.summary.isNotBlank() || aid.keyPoints.isNotEmpty() || aid.quotedInsights.isNotEmpty())
    }
}

/** AI 帮读输出标注：无完整正文逐字核验时只能标「AI 提炼要点」 */
object ReadingAidLabelPolicy {
    const val AI_EXTRACTED_LABEL = "AI 提炼要点"
    const val VERIFIED_QUOTE_LABEL = "原文引用"

    fun labelFor(point: String, bodyText: String?): String {
        val p = point.trim()
        val body = bodyText?.trim().orEmpty()
        return if (p.isNotEmpty() && body.isNotEmpty() && body.contains(p)) {
            VERIFIED_QUOTE_LABEL
        } else {
            AI_EXTRACTED_LABEL
        }
    }
}

/** 读取 AI 帮读缓存时的维护动作（纯逻辑，可单测） */
enum class ReadingAidReadAction {
    /** 缓存有效：直接使用 */
    USE_CACHED,

    /** 读取异常：保留整行（含 qa_history），既不删除也不覆盖 */
    KEEP_ROW_ON_ERROR,

    /** 缓存失效/过期但有问答历史：仅清生成列，保留 qa_history 行，待按需重建 */
    PURGE_GENERATED_KEEP_HISTORY,

    /** 无缓存行或失效且无问答历史：可安全删除行 */
    DELETE_ROW,
}

/**
 * 读取缓存异常时禁止当成缺行删除/覆盖：读失败必须保留原行（含问答历史）。
 */
object ReadingAidReadPolicy {
    fun decide(
        readFailed: Boolean,
        found: Boolean,
        usable: Boolean,
        hasQaHistory: Boolean,
        corrupted: Boolean = false,
    ): ReadingAidReadAction = when {
        // 数据损坏（如 qa_history JSON 无法解析）与读取异常同样失败安全：保留原行、禁止删除/覆盖
        corrupted -> ReadingAidReadAction.KEEP_ROW_ON_ERROR
        readFailed -> ReadingAidReadAction.KEEP_ROW_ON_ERROR
        !found -> ReadingAidReadAction.DELETE_ROW
        usable -> ReadingAidReadAction.USE_CACHED
        hasQaHistory -> ReadingAidReadAction.PURGE_GENERATED_KEEP_HISTORY
        else -> ReadingAidReadAction.DELETE_ROW
    }
}

/** DB 行完整性状态（用于写入守卫，纯逻辑可单测） */
enum class ReadingAidRowIntegrity {
    /** 行存在且所有列解析正常 */
    OK,

    /** 行存在但 qa_history 等列 JSON 损坏：必须保留原行并禁止覆盖写回 */
    CORRUPTED,

    /** 读取该行异常：必须保留原行并禁止覆盖写回 */
    READ_ERROR,

    /** 行不存在（允许首次创建写入） */
    MISSING,
}

/**
 * 帮读缓存写入守卫：
 * 仅当行完整（OK）或不存在（MISSING，可新建）时才允许写入；
 * CORRUPTED / READ_ERROR 一律拒绝覆盖写回，保留原 DB 行并上报异常状态。
 */
object ReadingAidRowGuard {
    fun mayWrite(integrity: ReadingAidRowIntegrity): Boolean =
        integrity == ReadingAidRowIntegrity.OK || integrity == ReadingAidRowIntegrity.MISSING

    fun mustPreserveRow(integrity: ReadingAidRowIntegrity): Boolean =
        integrity == ReadingAidRowIntegrity.CORRUPTED || integrity == ReadingAidRowIntegrity.READ_ERROR

    fun issueMessage(integrity: ReadingAidRowIntegrity): String? = when (integrity) {
        ReadingAidRowIntegrity.CORRUPTED ->
            "问答历史数据损坏：已保留原始记录并暂停写回，避免覆盖丢失；当前「导出备份」仅包含文章与文件夹，" +
                "不包含问答历史或阅读进度，损坏的 qa_history 仅保留在本机 SQLite 中且已锁定防覆盖，请勿清空数据库以免丢失"
        ReadingAidRowIntegrity.READ_ERROR ->
            "读取 AI 帮读缓存失败：已保留原始记录并暂停写回，避免覆盖原有问答历史"
        else -> null
    }
}

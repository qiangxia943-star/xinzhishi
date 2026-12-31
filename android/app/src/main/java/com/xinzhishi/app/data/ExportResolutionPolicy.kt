package com.xinzhishi.app.data

/** 导出时批注的真实定位状态：与当前正文版本绑定，未知时明确提示而不是谎称已定位。 */
enum class ExportAnnotationStatus {
    LOCATED,
    UNRESOLVED,
    UNKNOWN,
}

object ExportResolutionPolicy {
    /**
     * 以离线快照正文（与快照 content_hash 绑定的版本）重新定位批注：
     * - 能解析 → LOCATED；
     * - 解析失败（正文变化/歧义/根缺失）→ UNRESOLVED；
     * - 没有可用快照或快照无效 → UNKNOWN（明确提示未核验，而不把旧偏移当已定位）。
     */
    fun resolveForArticle(
        annotations: List<ArticleAnnotation>,
        snapshotHtml: String?,
    ): Map<String, ExportAnnotationStatus> {
        if (annotations.isEmpty()) return emptyMap()
        val norm = snapshotHtml?.let {
            runCatching { ArticleSnapshotSanitizer.canonicalTextFromSnapshotHtml(it) }.getOrNull()
        }
        if (norm == null) {
            return annotations.associate { it.uuid to ExportAnnotationStatus.UNKNOWN }
        }
        val doc = HighlightAnchorEngine.docOf(norm)
        val out = LinkedHashMap<String, ExportAnnotationStatus>()
        for (ann in annotations) {
            out[ann.uuid] = when (HighlightAnchorEngine.resolve(ann, doc)) {
                is HighlightAnchorEngine.AnchorResult.Resolved -> ExportAnnotationStatus.LOCATED
                is HighlightAnchorEngine.AnchorResult.Unresolved -> ExportAnnotationStatus.UNRESOLVED
            }
        }
        return out
    }

    /** 阅读页当前会话已有真实解析结果时直接映射；未加载/未知的 uuid 记为 UNKNOWN。 */
    fun fromAnchorResults(
        annotations: List<ArticleAnnotation>,
        anchorResults: Map<String, HighlightAnchorEngine.AnchorResult>?,
    ): Map<String, ExportAnnotationStatus> {
        if (anchorResults == null) {
            return unknownFor(annotations)
        }
        return annotations.associate { ann ->
            ann.uuid to when (anchorResults[ann.uuid]) {
                is HighlightAnchorEngine.AnchorResult.Resolved -> ExportAnnotationStatus.LOCATED
                is HighlightAnchorEngine.AnchorResult.Unresolved -> ExportAnnotationStatus.UNRESOLVED
                null -> ExportAnnotationStatus.UNKNOWN
            }
        }
    }

    /**
     * P1-8：阅读页实时版本核验失败（返回 null）时的显式 UNKNOWN 映射。
     * 严禁回退旧快照重定位误标为 LOCATED；批量/非阅读页入口才允许走快照规则。
     */
    fun unknownFor(annotations: List<ArticleAnnotation>): Map<String, ExportAnnotationStatus> =
        annotations.associate { it.uuid to ExportAnnotationStatus.UNKNOWN }
}

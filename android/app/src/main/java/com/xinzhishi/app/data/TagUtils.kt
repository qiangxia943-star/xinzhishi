package com.xinzhishi.app.data

/**
 * 标签编辑规则（纯函数，便于单元测试）。
 *
 * 关键约束：
 * - 已有旧标签原样保留：不截断、不做大小写归并、不破坏性重写（AI 摘要允许最多 16 字标签）。
 * - 新增标签统一规则：去掉首尾空白与开头 #，最长 16 字，忽略大小写去重，总数最多 8 个。
 * - 保存时合并输入框里尚未点「添加」的待输入标签；非法（超长/超上限）时报错并阻止静默丢失。
 */
object TagUtils {
    const val MAX_TAGS = 8
    const val MAX_TAG_LENGTH = 16

    data class Result(
        val tags: List<String>,
        val error: String? = null,
        val added: Boolean = false,
    )

    fun cleanInput(raw: String): String = raw.trim().trimStart('#').trim()

    /** 点击「添加」：新增一个合法标签；旧标签列表保持原值不动 */
    fun addTag(existing: List<String>, raw: String): Result {
        val t = cleanInput(raw)
        if (t.isEmpty()) return Result(existing)
        if (t.length > MAX_TAG_LENGTH) return Result(existing, "标签最长 $MAX_TAG_LENGTH 个字")
        if (existing.any { it.equals(t, ignoreCase = true) }) {
            return Result(existing, "标签「$t」已存在")
        }
        if (existing.size >= MAX_TAGS) return Result(existing, "最多添加 $MAX_TAGS 个标签")
        return Result(existing + t, null, added = true)
    }

    /**
     * 保存前处理输入框里尚未提交的待输入标签：
     * - 空：原样返回；
     * - 已在列表中（忽略大小写）：视为已存在，原样返回；
     * - 超长/超过数量上限：返回错误，调用方应阻止保存并提示；
     * - 合法新标签：并入列表。
     * 旧标签始终原样保留（不截断、不重写）。
     */
    fun prepareSave(current: List<String>, pendingInput: String): Result {
        val t = cleanInput(pendingInput)
        if (t.isEmpty()) return Result(current)
        if (current.any { it.equals(t, ignoreCase = true) }) return Result(current)
        if (t.length > MAX_TAG_LENGTH) return Result(current, "标签最长 $MAX_TAG_LENGTH 个字")
        if (current.size >= MAX_TAGS) return Result(current, "最多添加 $MAX_TAGS 个标签")
        return Result(current + t, null, added = true)
    }

    fun removeTag(existing: List<String>, tag: String): List<String> = existing.filterNot { it == tag }
}

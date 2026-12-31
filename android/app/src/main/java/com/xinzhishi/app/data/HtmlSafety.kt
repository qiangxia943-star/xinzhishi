package com.xinzhishi.app.data

/**
 * HTML / URL 安全工具（纯 Kotlin，可 JVM 单测）：
 * - 所有用户可控文本（标题、摘要、标签、AI 要点、来源等）写入 HTML 前必须经 escape；
 * - 只有 http/https 链接才允许成为 href，杜绝 javascript: / data: / file: 等危险协议。
 */
object HtmlSafety {
    fun escape(raw: String?): String {
        val text = raw.orEmpty()
        val sb = StringBuilder(text.length + 16)
        for (c in text) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /** 返回安全的 http/https 原始 URL；其它协议、空白/控制字符或含引号尖括号的输入一律拒绝 */
    fun safeHttpUrl(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        if (text.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) return null
        if (text.any { it == '<' || it == '>' || it == '"' || it == '\'' || it == '`' }) return null
        val lower = text.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        val schemeEnd = text.indexOf("://")
        val afterScheme = text.substring(schemeEnd + 3)
        if (afterScheme.isEmpty() || afterScheme.startsWith("/")) return null
        return text
    }

    /** 转义后的安全 href；不合法返回 null */
    fun safeHref(raw: String?): String? = safeHttpUrl(raw)?.let { escape(it) }
}

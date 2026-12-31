package com.xinzhishi.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/**
 * OpenAI 兼容接口的地址规范化与模型列表解析。
 */
object AiApi {
    fun normalizedBase(raw: String): String = raw.trim().trimEnd('/')

    fun chatEndpoint(raw: String): String {
        val b = normalizedBase(raw)
        if (b.isEmpty()) return b
        if (b.endsWith("/chat/completions")) return b
        val path = try {
            URI(b).path.orEmpty()
        } catch (_: Exception) {
            ""
        }
        return if (path.isBlank() || path == "/") "$b/v1/chat/completions" else "$b/chat/completions"
    }

    /**
     * 上游 /models 可能挂在 base 或 base/v1 下，按顺序尝试。
     */
    fun modelEndpointCandidates(raw: String): List<String> {
        var b = normalizedBase(raw)
        if (b.isEmpty()) return emptyList()
        if (b.endsWith("/chat/completions")) {
            b = b.removeSuffix("/chat/completions").trimEnd('/')
        }
        if (b.endsWith("/models")) return listOf(b)
        val out = mutableListOf<String>()
        out.add("$b/models")
        val path = try {
            URI(b).path.orEmpty()
        } catch (_: Exception) {
            ""
        }
        if (!b.endsWith("/v1") && !path.contains("/v1")) {
            out.add("$b/v1/models")
        }
        return out.distinct()
    }

    fun parseModelIds(body: String): List<String> {
        val text = body.trim()
        if (text.isEmpty()) return emptyList()
        val ids = LinkedHashSet<String>()
        try {
            if (text.startsWith("[")) {
                collectModels(JSONArray(text), ids)
            } else {
                val root = JSONObject(text)
                val arr = root.optJSONArray("data") ?: root.optJSONArray("models")
                if (arr != null) collectModels(arr, ids)
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return ids.sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    private fun collectModels(arr: JSONArray, out: MutableSet<String>) {
        for (i in 0 until arr.length()) {
            val item = arr.opt(i)
            val id = when (item) {
                is String -> item
                is JSONObject -> item.optString("id").ifBlank { item.optString("name") }
                else -> ""
            }.trim()
            if (id.isNotEmpty()) out.add(id)
        }
    }
}

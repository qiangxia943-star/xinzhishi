package com.xinzhishi.app.data

import com.xinzhishi.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

data class AiSummaryResult(
    val summary: String,
    val tags: List<String>,
    val usedAi: Boolean,
    val error: String? = null,
)

class AiSummarizer(private val client: OkHttpClient) {

    suspend fun summarize(parsed: ParsedArticle, config: AiConfig): AiSummaryResult {
        val fallback = WeChatParser.fallbackSummary(parsed)
        if (!config.isReady || parsed.bodyText.isBlank()) {
            return AiSummaryResult(fallback, emptyList(), usedAi = false)
        }
        return try {
            val (summary, tags) = withContext(Dispatchers.IO) { requestSummary(parsed, config, fallback) }
            AiSummaryResult(summary, tags, usedAi = true)
        } catch (e: Exception) {
            val msg = if (e is AiCallException) e.message else AiErrorMapper.networkMessage(e)
            AiSummaryResult(fallback, emptyList(), usedAi = false, error = msg ?: "AI 请求失败")
        }
    }

    private fun requestSummary(parsed: ParsedArticle, config: AiConfig, fallback: String): Pair<String, List<String>> {
        val endpoint = AiApi.chatEndpoint(config.baseUrl)
        AiEndpointPolicy.errorMessage(
            AiEndpointPolicy.validateBaseUrl(config.baseUrl, debugBuild = BuildConfig.DEBUG),
        )?.let { throw AiCallException(it) }
        AiEndpointPolicy.errorMessage(
            AiEndpointPolicy.validateEndpointUrl(endpoint, debugBuild = BuildConfig.DEBUG),
        )?.let { throw AiCallException(it) }
        // 只发送提取后的正文文本，不发送链接、HTML 或 Cookie。
        val userText = parsed.bodyText.take(6000)
        val payload = JSONObject().apply {
            put("model", config.model)
            put("temperature", 0.3)
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put(
                        "content",
                        "你是一个中文文章摘要助手。请只输出一个 JSON 对象，不要输出代码块或任何解释。" +
                            "JSON 格式：{\"summary\":\"1到2句中文摘要\",\"tags\":[\"标签1\",\"标签2\"]}，tags 为 0 到 3 个短标签。"
                    )
                })
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", userText)
                })
            })
        }.toString()

        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw AiCallException(AiErrorMapper.httpMessage(resp.code))
            val root = JSONObject(body)
            val content = root.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                .orEmpty()
            val json = extractJsonObject(content) ?: throw AiCallException("AI 返回内容格式异常，请稍后重试")
            val summary = json.optString("summary").trim().ifBlank { fallback }
            val tags = mutableListOf<String>()
            val arr = json.optJSONArray("tags")
            if (arr != null) {
                for (i in 0 until minOf(arr.length(), 3)) {
                    val t = arr.optString(i).trim().take(16)
                    if (t.isNotEmpty() && !tags.contains(t)) tags.add(t)
                }
            }
            return summary to tags
        }
    }

    private fun extractJsonObject(content: String): JSONObject? {
        var text = content.trim()
        if (text.startsWith("```")) {
            text = text.removePrefix("```json").removePrefix("```JSON").removePrefix("```").trim()
            if (text.endsWith("```")) text = text.dropLast(3).trim()
        }
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start >= 0 && end > start) {
            try {
                return JSONObject(text.substring(start, end + 1))
            } catch (_: Exception) {
            }
        }
        return try {
            JSONObject(text)
        } catch (_: Exception) {
            null
        }
    }
}

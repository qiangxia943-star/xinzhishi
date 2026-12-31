package com.xinzhishi.app.data

/**
 * 要点拆解：AI 提炼要点 + AI 解读。
 * 注意：本地不保存完整正文，无法逐字核验时只能标注「AI 提炼要点」（见 ReadingAidLabelPolicy），
 * 不得对外声称为原文引用/原文关键句；仅当逐字命中正文时才可标为「原文引用」。
 */
data class QuoteInsight(
    val quote: String,
    val explanation: String,
)

/** AI 帮读问答历史 */
data class QaEntry(
    val question: String,
    val answer: String,
    val createdAt: Long,
)

/** AI 帮读缓存（SQLite reading_aids 表，7 天过期） */
data class ReadingAid(
    val articleId: Long,
    val summary: String,
    val keyPoints: List<String>,
    val quotedInsights: List<QuoteInsight>,
    val suggestedQuestions: List<String>,
    val qaHistory: List<QaEntry> = emptyList(),
    val generatedAt: Long,
    val expiresAt: Long = generatedAt + CACHE_TTL_MS,
) {
    fun isExpired(now: Long): Boolean = now >= expiresAt

    fun withQa(question: String, answer: String, now: Long, maxEntries: Int = 20): ReadingAid {
        val next = (qaHistory + QaEntry(question.trim(), answer.trim(), now)).takeLast(maxEntries.coerceAtLeast(1))
        return copy(qaHistory = next)
    }

    companion object {
        const val CACHE_TTL_MS: Long = 7L * 24 * 60 * 60 * 1000
    }
}

/** 只读预览（速览抽屉展示已缓存 AI 提炼要点；不读取/不触碰 qa_history，不触发网络请求） */
data class ReadingAidPreview(
    val summary: String,
    val keyPoints: List<String>,
)

/** 蓝图命名兼容 */
typealias ArticleReadingAid = ReadingAid

/** 本地缓存策略（纯逻辑，便于单元测试） */
object ReadingAidCachePolicy {
    fun expiresAt(generatedAt: Long): Long = generatedAt + ReadingAid.CACHE_TTL_MS

    fun isUsable(aid: ReadingAid?, now: Long): Boolean {
        if (aid == null) return false
        if (aid.generatedAt <= 0L) return false
        return now < aid.expiresAt && aid.expiresAt > aid.generatedAt
    }

    fun shouldRegenerate(aid: ReadingAid?, now: Long): Boolean = !isUsable(aid, now)
}

/** 解析后的结构化结果 */
data class ParsedReadingAid(
    val summary: String,
    val keyPoints: List<String>,
    val quotedInsights: List<QuoteInsight>,
    val suggestedQuestions: List<String>,
)

sealed class ReadingAidParseResult {
    data class Success(val aid: ParsedReadingAid) : ReadingAidParseResult()
    data class Error(val message: String) : ReadingAidParseResult()
}

/** AI 帮读 Prompt：只发送标题、摘要、标签，不发送链接/API Key/完整正文；无正文时不要求原文引用 */
object ReadingAidPrompts {
    const val SYSTEM =
        "你是一个学术论文与科技文章的智能阅读助手，专注于为用户生成高质量的阅读辅助。" +
            "注意：你只能看到文章标题、摘要与标签，没有完整正文，不得假装逐字引用原文。" +
            "请只输出一个 JSON 对象，不要输出代码块或任何解释。"

    fun buildUser(title: String, summary: String, tags: List<String>): String {
        val tagText = tags.joinToString("、").ifBlank { "无" }
        return buildString {
            append("请为以下公众号文章生成阅读辅助，返回 JSON：\n")
            append("{\n")
            append("  \"summary\": \"1-2 句核心摘要\",\n")
            append("  \"core_insights\": [\"观点1\", \"观点2\", \"观点3\"],\n")
            append("  \"highlight_points\": [{\"point\": \"AI 根据标题与摘要提炼的要点（非原文逐字引用）\", \"explanation\": \"AI 解读\"}],\n")
            append("  \"suggested_questions\": [\"启发式问题1\", \"启发式问题2\"]\n")
            append("}\n")
            append("要求：核心观点 3-5 条、AI 提炼要点 2-4 条（不得伪造原文引用）、启发式问题 3-5 个；语言简洁专业。\n")
            append("---\n")
            append("标题：").append(title.trim().take(200)).append('\n')
            append("摘要：").append(summary.trim().take(1200)).append('\n')
            append("标签：").append(tagText.take(300)).append('\n')
        }
    }

    fun buildQaSystem(): String =
        "你是一个文章阅读助手。请基于给定的文章标题、摘要与标签，用简洁中文回答用户问题。" +
            "如果文章信息不足以回答，请明确说明并给出合理推测。不要输出任何 Markdown 标题。"

    fun buildQaUser(title: String, summary: String, tags: List<String>, question: String): String {
        val tagText = tags.joinToString("、").ifBlank { "无" }
        return "文章标题：${title.trim().take(200)}\n" +
            "文章摘要：${summary.trim().take(1200)}\n" +
            "文章标签：${tagText.take(300)}\n\n" +
            "用户问题：${question.trim().take(500)}"
    }
}

/** 解析 AI 返回的帮读 JSON（使用纯 Kotlin MiniJson，可在 JVM 单元测试直接运行） */
object ReadingAidParser {
    private const val MAX_INSIGHTS = 8
    private const val MAX_QUOTES = 6
    private const val MAX_QUESTIONS = 8

    fun extractJsonObject(raw: String): String? {
        var text = raw.trim()
        if (text.startsWith("```")) {
            text = text.removePrefix("```json").removePrefix("```JSON").removePrefix("```").trim()
            if (text.endsWith("```")) text = text.dropLast(3).trim()
        }
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return text.substring(start, end + 1)
    }

    fun parse(raw: String, fallbackSummary: String = ""): ReadingAidParseResult {
        val jsonText = extractJsonObject(raw)
            ?: return ReadingAidParseResult.Error("AI 返回不是 JSON")
        val rootAny = try {
            MiniJson.parse(jsonText)
        } catch (e: Exception) {
            return ReadingAidParseResult.Error("AI 返回 JSON 解析失败：${e.message ?: "格式错误"}")
        }
        val root = rootAny as? Map<*, *> ?: return ReadingAidParseResult.Error("AI 返回顶层不是对象")

        val core = stringList(root["core_insights"]).take(MAX_INSIGHTS)
        if (core.isEmpty()) return ReadingAidParseResult.Error("AI 返回缺少 core_insights 核心观点")

        val quotes = mutableListOf<QuoteInsight>()
        // 新格式优先使用 highlight_points（point/explanation）；兼容旧缓存/AI 返回的 quoted_insights（quote/explanation）
        val rawQuotes = (root["highlight_points"] as? List<*>)
            ?: (root["quoted_insights"] as? List<*>)
            ?: emptyList<Any?>()
        for (item in rawQuotes) {
            val map = item as? Map<*, *> ?: continue
            val quote = ((map["point"] as? String) ?: (map["quote"] as? String)).orEmpty().trim()
            val explanation = (map["explanation"] as? String).orEmpty().trim()
            if (quote.isNotEmpty() && explanation.isNotEmpty()) {
                quotes.add(QuoteInsight(quote, explanation))
            }
            if (quotes.size >= MAX_QUOTES) break
        }
        val questions = stringList(root["suggested_questions"]).take(MAX_QUESTIONS)
        val summaryFromAi = (root["summary"] as? String).orEmpty().trim()
        val summary = summaryFromAi.ifBlank { fallbackSummary.trim() }.ifBlank { core.first() }

        return ReadingAidParseResult.Success(
            ParsedReadingAid(
                summary = summary,
                keyPoints = core,
                quotedInsights = quotes,
                suggestedQuestions = questions,
            ),
        )
    }

    private fun stringList(value: Any?): List<String> {
        val list = value as? List<*> ?: return emptyList()
        val out = mutableListOf<String>()
        val seen = HashSet<String>()
        for (item in list) {
            val s = (item as? String)?.trim() ?: continue
            if (s.isEmpty()) continue
            if (seen.add(s)) out.add(s)
        }
        return out
    }
}

/** 将 AI 返回内容还原为纯文本（纯 Kotlin，可在 JVM 单元测试） */
object AiChatResponse {
    fun extractContent(body: String): String {
        val rootAny = try {
            MiniJson.parse(body)
        } catch (e: Exception) {
            throw IllegalArgumentException("AI 响应不是合法 JSON")
        }
        val root = rootAny as? Map<*, *> ?: throw IllegalArgumentException("AI 响应顶层不是对象")
        val choices = root["choices"] as? List<*> ?: throw IllegalArgumentException("AI 响应缺少 choices")
        val first = choices.firstOrNull() as? Map<*, *> ?: throw IllegalArgumentException("AI 响应 choices 为空")
        val message = first["message"] as? Map<*, *> ?: throw IllegalArgumentException("AI 响应缺少 message")
        val content = message["content"] as? String ?: throw IllegalArgumentException("AI 响应缺少 content")
        if (content.isBlank()) throw IllegalArgumentException("AI 返回内容为空")
        return content
    }
}

/** SQLite 列 JSON 编解码（纯 Kotlin，保证缓存写入/读出可单测） */
object ReadingAidCodec {
    fun jsonString(s: String): String {
        val sb = StringBuilder(s.length + 2)
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c.code < 0x20) sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    fun encodeStrings(list: List<String>): String = list.joinToString(prefix = "[", postfix = "]", separator = ",") { jsonString(it) }

    fun decodeStrings(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = MiniJson.parse(raw) as? List<*> ?: return emptyList()
            arr.mapNotNull { (it as? String)?.takeIf { s -> s.isNotBlank() } }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun encodeQuotes(list: List<QuoteInsight>): String =
        list.joinToString(prefix = "[", postfix = "]", separator = ",") {
            "{\"quote\":${jsonString(it.quote)},\"explanation\":${jsonString(it.explanation)}}"
        }

    fun decodeQuotes(raw: String?): List<QuoteInsight> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = MiniJson.parse(raw) as? List<*> ?: return emptyList()
            arr.mapNotNull { item ->
                val map = item as? Map<*, *> ?: return@mapNotNull null
                val quote = (map["quote"] as? String).orEmpty().trim()
                val explanation = (map["explanation"] as? String).orEmpty().trim()
                if (quote.isEmpty() || explanation.isEmpty()) null else QuoteInsight(quote, explanation)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun encodeQa(list: List<QaEntry>): String =
        list.joinToString(prefix = "[", postfix = "]", separator = ",") {
            "{\"question\":${jsonString(it.question)},\"answer\":${jsonString(it.answer)},\"createdAt\":${it.createdAt}}"
        }

    /**
     * 严格解析 qa_history：
     * - 空串/null 视为空历史（兼容历史缺省行）；
     * - JSON 损坏、顶层不是数组、元素缺 question/answer 或类型异常 → Corrupted，
     *   调用方必须保留原 DB 行并阻止覆盖写回（绝不静默当作空列表后覆盖丢失）。
     */
    fun decodeQaStrict(raw: String?): QaDecodeResult {
        if (raw.isNullOrBlank()) return QaDecodeResult.Ok(emptyList())
        val parsed = try {
            MiniJson.parse(raw)
        } catch (_: Exception) {
            return QaDecodeResult.Corrupted(raw)
        }
        val arr = parsed as? List<*> ?: return QaDecodeResult.Corrupted(raw)
        val out = ArrayList<QaEntry>(arr.size)
        for (item in arr) {
            val map = item as? Map<*, *> ?: return QaDecodeResult.Corrupted(raw)
            val q = (map["question"] as? String)?.trim().orEmpty()
            val a = (map["answer"] as? String)?.trim().orEmpty()
            if (q.isEmpty() || a.isEmpty()) return QaDecodeResult.Corrupted(raw)
            val createdAt = when (val c = map["createdAt"]) {
                null -> 0L
                is Number -> c.toLong()
                else -> return QaDecodeResult.Corrupted(raw)
            }
            out.add(QaEntry(q, a, createdAt))
        }
        return QaDecodeResult.Ok(out)
    }

    /**
     * 兼容旧调用：损坏时返回空列表。生产代码读写 qa_history 必须使用 [decodeQaStrict]，
     * 以便上报异常并阻止覆盖损坏的行。
     */
    fun decodeQa(raw: String?): List<QaEntry> {
        return when (val result = decodeQaStrict(raw)) {
            is QaDecodeResult.Ok -> result.entries
            is QaDecodeResult.Corrupted -> emptyList()
        }
    }
}

/** qa_history 严格解析结果 */
sealed class QaDecodeResult {
    data class Ok(val entries: List<QaEntry>) : QaDecodeResult()
    data class Corrupted(val raw: String) : QaDecodeResult()
}

package com.xinzhishi.app.data

import java.net.URI
import java.util.Locale

/** 常见视频平台（仅识别域名，不做任何伪造内容） */
enum class VideoPlatform(val key: String, val label: String, val hosts: List<String>) {
    BILIBILI("bilibili", "哔哩哔哩", listOf("bilibili.com", "b23.tv", "bilibili.tv")),
    YOUTUBE("youtube", "YouTube", listOf("youtube.com", "youtu.be", "youtube-nocookie.com")),
    WECHAT_CHANNELS("wechat_channels", "微信视频", listOf("channels.weixin.qq.com", "finder.video.qq.com", "video.weixin.qq.com")),
    DOUYIN("douyin", "抖音", listOf("douyin.com", "iesdouyin.com")),
    XIGUA("xigua", "西瓜视频", listOf("ixigua.com")),
    TENCENT_VIDEO("tencent_video", "腾讯视频", listOf("v.qq.com")),
    KUAISHOU("kuaishou", "快手", listOf("kuaishou.com")),
    VIMEO("vimeo", "Vimeo", listOf("vimeo.com")),
    ;

    companion object {
        fun fromKey(raw: String?): VideoPlatform? =
            entries.firstOrNull { it.key == raw?.trim()?.lowercase() }
    }
}

/**
 * 视频链接识别与规范化（纯 Kotlin，可 JVM 单测）：
 * - 支持 B 站（bilibili.com / b23.tv）、YouTube（youtube.com / youtu.be）、微信视频（channels.weixin.qq.com 等）、
 *   抖音、西瓜视频、腾讯视频、快手、Vimeo；
 * - 拒绝公众号文章域名 mp.weixin.qq.com 与非 http/https 链接；
 * - 可从分享文本（可能带标题/文案）里提取首个受支持的视频 URL。
 */
object VideoUrlPolicy {
    private val URL_REGEX = Regex("""https?://[^\s"'<>，。；、）)\]]+""", RegexOption.IGNORE_CASE)
    private val BARE_URL_REGEX = Regex("""^[A-Za-z0-9.-]+\.[A-Za-z]{2,}(?::\d+)?(?:/\S*)?$""")
    private val TRAILING = charArrayOf('.', ',', ';', ':', '!', '?', '，', '。', '；', '、', '）', ')', ']', '}', '」', '』', '\'', '"')

    fun normalizeLink(raw: String): String? {
        var text = raw.trim()
        if (text.isEmpty()) return null
        text = text.replace("&amp;", "&")
        var candidate = URL_REGEX.find(text)?.value?.trim()
            ?: run {
                val trimmed = text
                if (!BARE_URL_REGEX.matches(trimmed)) return null
                "https://$trimmed"
            }
        candidate = candidate.trimEnd(*TRAILING)
        val lower = candidate.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        val host = hostOf(candidate) ?: return null
        if (host == "mp.weixin.qq.com") return null
        if (platformForHost(host) == null) return null
        return candidate
    }

    /** 从任意文本（分享文案、粘贴内容）中识别受支持的视频链接 */
    fun extractFromText(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val masked = text.replace("&amp;", "&")
        val match = URL_REGEX.find(masked)?.value ?: return normalizeLink(text)
        return normalizeLink(match)
    }

    fun detectPlatform(rawUrl: String?): VideoPlatform? {
        val host = hostOf(rawUrl?.trim().orEmpty()) ?: return null
        if (host == "mp.weixin.qq.com") return null
        return platformForHost(host)
    }

    fun platformOf(rawUrl: String?): VideoPlatform? = detectPlatform(rawUrl)

    internal fun hostOf(url: String): String? {
        if (url.isBlank()) return null
        return try {
            val uri = URI(url)
            val host = uri.host?.lowercase()?.trimEnd('.') ?: return null
            host.removePrefix("www.")
        } catch (_: Exception) {
            null
        }
    }

    private fun platformForHost(host: String): VideoPlatform? {
        for (platform in VideoPlatform.entries) {
            for (h in platform.hosts) {
                if (host == h || host.endsWith(".$h")) return platform
            }
        }
        return null
    }
}

/**
 * 视频观看进度时间戳（秒）格式化/解析/快捷更新（纯 Kotlin，可 JVM 单测）：
 * - 330 → "05:30"；3661 → "1:01:01"；
 * - "05:30" → 330；"1:05:30" → 3930；非法输入返回 null；
 * - "+5m" 增加 300 秒，上限 99:59:59。
 */
object VideoTimePolicy {
    const val MAX_SECONDS = 99 * 3600 + 59 * 60 + 59
    const val FIVE_MINUTES = 300

    fun normalize(seconds: Int): Int = seconds.coerceIn(0, MAX_SECONDS)

    fun format(seconds: Int): String {
        val s = normalize(seconds)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
        } else {
            String.format(Locale.US, "%02d:%02d", m, sec)
        }
    }

    fun parse(raw: String): Int? {
        val t = raw.trim().replace('：', ':').replace(" ", "")
        if (t.isEmpty()) return null
        val parts = t.split(':')
        if (parts.size !in 2..3) return null
        if (parts.any { it.isEmpty() || it.any { c -> c !in '0'..'9' } }) return null
        val nums = parts.map { it.toIntOrNull() ?: return null }
        val total = when (nums.size) {
            2 -> {
                val m = nums[0]
                val s = nums[1]
                if (s !in 0..59) return null
                m * 60 + s
            }
            3 -> {
                val h = nums[0]
                val m = nums[1]
                val s = nums[2]
                if (m !in 0..59 || s !in 0..59) return null
                h * 3600 + m * 60 + s
            }
            else -> return null
        }
        if (total < 0 || total > MAX_SECONDS) return null
        return total
    }

    fun addMinutes(seconds: Int, minutes: Int = 5): Int =
        normalize(normalize(seconds) + minutes * 60)

    /** 列表/卡片紧凑标签：0 秒不显示；>0 显示「续看 MM:SS」 */
    fun progressLabel(seconds: Int): String? {
        val s = normalize(seconds)
        return if (s <= 0) null else "续看 ${format(s)}"
    }

    /** 详情页标签：上次看到 MM:SS / 尚未记录观看进度 */
    fun detailLabel(seconds: Int): String {
        val s = normalize(seconds)
        return if (s <= 0) "尚未记录观看进度" else "上次看到 ${format(s)}"
    }

    fun restoreBannerText(seconds: Int): String? {
        val s = normalize(seconds)
        return if (s <= 0) null else "已恢复上次观看进度：${format(s)}"
    }
}

/** 视频元信息（全部字段可空；抓取失败时保持 null，绝不伪造字幕/简介/标题） */
data class VideoMetadata(
    val title: String? = null,
    val description: String? = null,
    val thumbnailUrl: String? = null,
    val providerName: String? = null,
    val authorName: String? = null,
) {
    val hasAny: Boolean get() = !title.isNullOrBlank() || !description.isNullOrBlank() || !thumbnailUrl.isNullOrBlank()
}

/** oEmbed / OpenGraph 元信息解析（纯 Kotlin MiniJson + 正则，可 JVM 单测） */
object VideoMetadataParser {
    fun parseOEmbed(json: String): VideoMetadata? {
        val root = try {
            MiniJson.parse(json) as? Map<*, *> ?: return null
        } catch (_: Exception) {
            return null
        }
        fun str(key: String, max: Int): String? =
            (root[key] as? String)?.trim()?.takeIf { it.isNotEmpty() }?.take(max)
        val meta = VideoMetadata(
            title = str("title", 160),
            description = str("description", 500),
            thumbnailUrl = HtmlSafety.safeHttpUrl(root["thumbnail_url"] as? String)?.take(500),
            providerName = str("provider_name", 40),
            authorName = str("author_name", 80),
        )
        return meta.takeIf { it.hasAny }
    }

    /** 从页面 HTML 的 og:title / og:description / og:image 提取元信息（无 oEmbed 平台的可选兜底） */
    fun parseOpenGraph(html: String): VideoMetadata? {
        if (html.isBlank()) return null
        val title = metaContent(html, "og:title") ?: metaContent(html, "twitter:title")
        val description = metaContent(html, "og:description") ?: metaContent(html, "description")
        val image = metaContent(html, "og:image")?.let { HtmlSafety.safeHttpUrl(it) }
        val meta = VideoMetadata(
            title = title?.take(160),
            description = description?.take(500),
            thumbnailUrl = image?.take(500),
        )
        return meta.takeIf { it.hasAny }
    }

    private fun metaContent(html: String, property: String): String? {
        val escaped = Regex.escape(property)
        val patterns = listOf(
            Regex("""<meta[^>]+(?:property|name)\s*=\s*["']$escaped["'][^>]*>""", RegexOption.IGNORE_CASE),
            Regex("""<meta[^>]+content\s*=\s*["'][^"']*["'][^>]*(?:property|name)\s*=\s*["']$escaped["'][^>]*>""", RegexOption.IGNORE_CASE),
        )
        for (p in patterns) {
            val tag = p.find(html)?.value ?: continue
            val content = Regex("""content\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.getOrNull(1)
                ?: continue
            val decoded = content
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .trim()
            if (decoded.isNotEmpty()) return decoded
        }
        return null
    }
}

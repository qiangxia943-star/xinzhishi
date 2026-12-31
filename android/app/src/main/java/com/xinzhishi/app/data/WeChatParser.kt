package com.xinzhishi.app.data

import android.net.Uri
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

object WeChatParser {
    const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    private val URL_REGEX = Regex("""https?://mp\.weixin\.qq\.com/[^\s"'<>，。；、）)\]]+""", RegexOption.IGNORE_CASE)

    fun normalizeLink(raw: String): String? {
        var text = raw.trim()
        if (text.isEmpty()) return null
        if (!text.startsWith("http://", true) && !text.startsWith("https://", true)) {
            if (text.startsWith("mp.weixin.qq.com", true)) text = "https://$text"
        }
        val match = URL_REGEX.find(text)?.value ?: return null
        var url = match.trim().trimEnd('.', ',', ';', '，', '。', '；', '、')
        url = url.replace("&amp;", "&")
        return if (isWeChatUrl(url)) url else null
    }

    fun isWeChatUrl(url: String): Boolean {
        return try {
            val uri = Uri.parse(url)
            uri.scheme?.lowercase() in listOf("http", "https") &&
                uri.host?.lowercase() == "mp.weixin.qq.com"
        } catch (_: Exception) {
            false
        }
    }

    fun normalizeCoverUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        var s = Parser.unescapeEntities(raw.trim(), false)
        s = s.replace("\\u0026", "&").replace("\\x26", "&")
        if (s.startsWith("//")) s = "https:$s"
        if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) return null
        return s
    }

    fun fetchHtml(client: OkHttpClient, url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", MOBILE_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .build()
        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("响应为空")
            return body.string()
        }
    }

    fun fetchAndParse(client: OkHttpClient, url: String): ParsedArticle {
        val html = fetchHtml(client, url)
        val parsed = parseHtml(url, html)
        val errorKeywords = listOf(
            "参数错误", "环境异常", "访问过于频繁", "请在微信客户端打开",
            "该内容已被发布者删除", "此内容因违规无法查看",
        )
        val noContentNode = !Regex("""id\s*=\s*["']js_content["']""").containsMatchIn(html)
        val defaultMeta = parsed.title == "微信公众号文章" &&
            parsed.account.isBlank() &&
            parsed.publishTime == null &&
            parsed.coverUrl == null
        val hasErrorKeyword = errorKeywords.any { parsed.bodyText.contains(it) }
        val looksLikeErrorPage = parsed.bodyText.isBlank() ||
            (noContentNode && (defaultMeta || hasErrorKeyword)) ||
            (defaultMeta && hasErrorKeyword)
        if (looksLikeErrorPage) {
            throw IOException("无法提取公众号文章内容")
        }
        return parsed
    }

    fun parseHtml(url: String, html: String): ParsedArticle {
        val doc = Jsoup.parse(html, url)
        val title = firstNonBlank(
            meta(doc, "meta[property=og:title]"),
            doc.selectFirst("h1#activity-name, #activity-name, h1.rich_media_title")?.text(),
            doc.title(),
            "微信公众号文章",
        ).trim()

        val account = firstNonBlank(
            doc.selectFirst("#js_name, .wx_follow_nickname, .rich_media_meta_nickname")?.text(),
            meta(doc, "meta[name=author]"),
            meta(doc, "meta[property=article:author]"),
            extractScriptString(html, """var\s+nickname\s*=\s*htmlDecode\(\s*["']([^"']+)["']\s*\)"""),
            extractScriptString(html, """var\s+nickname\s*=\s*["']([^"']+)["']"""),
        ).trim()

        val publishTime = parsePublishTime(doc, html)

        val coverUrl = firstNonBlank(
            meta(doc, "meta[property=og:image]"),
            meta(doc, "meta[property=og:image:url]"),
            doc.selectFirst("#js_content img")?.attr("data-src")?.takeIf { it.isNotBlank() },
            doc.selectFirst("#js_content img")?.attr("src")?.takeIf { it.isNotBlank() },
            extractScriptString(html, """var\s+msg_cdn_url\s*=\s*htmlDecode\(\s*["']([^"']+)["']\s*\)"""),
            extractScriptString(html, """var\s+msg_cdn_url\s*=\s*["']([^"']+)["']"""),
            meta(doc, "meta[name=twitter:image]"),
        ).trim().ifBlank { null }

        val bodyText = (doc.selectFirst("#js_content, .rich_media_content")?.text()
            ?: doc.body()?.text().orEmpty())
            .replace(Regex("\\s+"), " ")
            .trim()

        val metaDescription = firstNonBlank(
            meta(doc, "meta[name=description]"),
            meta(doc, "meta[property=og:description]"),
        ).replace(Regex("\\s+"), " ").trim()

        return ParsedArticle(
            url = url,
            title = title,
            account = account,
            publishTime = publishTime,
            coverUrl = normalizeCoverUrl(coverUrl),
            bodyText = bodyText,
            metaDescription = metaDescription,
        )
    }

    private fun meta(doc: Document, selector: String): String =
        doc.selectFirst(selector)?.attr("content")?.trim().orEmpty()

    private fun firstNonBlank(vararg values: String?): String {
        for (v in values) {
            if (!v.isNullOrBlank()) return v
        }
        return ""
    }

    private fun extractScriptString(html: String, pattern: String): String {
        val m = Regex(pattern, RegexOption.DOT_MATCHES_ALL).find(html) ?: return ""
        return Parser.unescapeEntities(m.groupValues[1], false)
    }

    private fun parsePublishTime(doc: Document, html: String): Long? {
        // 公众号网页通常带有 var ct = "秒级时间戳"
        val ct = Regex("""var\s+ct\s*=\s*["'](\d{9,13})["']""").find(html)?.groupValues?.get(1)?.toLongOrNull()
        if (ct != null) return normalizeEpoch(ct)
        val createTime = Regex("""create_time\s*[:=]\s*["']?(\d{9,13})""").find(html)?.groupValues?.get(1)?.toLongOrNull()
        if (createTime != null) return normalizeEpoch(createTime)
        val metaTime = meta(doc, "meta[property=article:published_time]")
        parseIsoDate(metaTime)?.let { return it }
        val text = doc.selectFirst("#publish_time")?.text()?.trim().orEmpty()
        return parseDateText(text)
    }

    private fun normalizeEpoch(v: Long): Long = if (v > 10_000_000_000L) v else v * 1000L

    private fun parseIsoDate(text: String): Long? {
        if (text.isBlank()) return null
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
        )
        for (p in patterns) {
            try {
                val fmt = SimpleDateFormat(p, Locale.US)
                fmt.timeZone = TimeZone.getTimeZone("Asia/Shanghai")
                val d = fmt.parse(text) ?: continue
                return d.time
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun parseDateText(text: String): Long? {
        if (text.isBlank()) return null
        val cleaned = text.replace("年", "-").replace("月", "-").replace("日", " ").trim()
        val patterns = listOf("yyyy-MM-dd HH:mm", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd")
        for (p in patterns) {
            try {
                val fmt = SimpleDateFormat(p, Locale.US)
                fmt.timeZone = TimeZone.getTimeZone("Asia/Shanghai")
                val d = fmt.parse(cleaned) ?: continue
                return d.time
            } catch (_: Exception) {
            }
        }
        return null
    }

    fun fallbackSummary(parsed: ParsedArticle): String {
        val base = parsed.metaDescription.ifBlank { parsed.bodyText }.replace(Regex("\\s+"), " ").trim()
        if (base.isBlank()) return "打开原文查看全文"
        return if (base.length <= 100) base else base.take(100).trimEnd() + "…"
    }
}

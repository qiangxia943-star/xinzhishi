package com.xinzhishi.app.data

import okhttp3.OkHttpClient
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 视频元信息抓取（OkHttp，仅抓取平台公开元信息；失败/无网优雅返回 null，绝不伪造标题、简介或字幕）：
 * - 关闭自动重定向，统一经 SafeHttpClient 手动逐跳校验（最多 3 跳，每跳拒绝内网/回环/保留 IP 与 file 等协议）；
 * - 流式有界读取（JSON 256KB / HTML 1MB），绝不整包读入；
 * - 短超时（连接 5s / 读取 8s / 总 12s）；任何异常只返回 null。
 */
class VideoMetadataFetcher(private val baseClient: OkHttpClient) {
    private val client: OkHttpClient by lazy {
        baseClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    fun fetch(url: String, platform: VideoPlatform): VideoMetadata? {
        val oembedUrl = oEmbedEndpoint(platform, url)
        if (oembedUrl != null) {
            val json = SafeHttpClient.getText(
                baseClient = client,
                url = oembedUrl,
                maxBytes = MAX_JSON_BYTES,
                accept = "application/json,text/plain,*/*",
            )
            if (json != null && json.trimStart().startsWith("{")) {
                VideoMetadataParser.parseOEmbed(json)?.let { return fillProvider(it, platform) }
            }
        }
        val html = SafeHttpClient.getText(
            baseClient = client,
            url = url,
            maxBytes = MAX_HTML_BYTES,
            accept = "text/html,application/xhtml+xml,*/*;q=0.8",
            headers = mapOf("Accept-Language" to "zh-CN,zh;q=0.9,en;q=0.8"),
        )
        if (html != null) {
            VideoMetadataParser.parseOpenGraph(html)?.let { return fillProvider(it, platform) }
        }
        return null
    }

    private fun fillProvider(meta: VideoMetadata, platform: VideoPlatform): VideoMetadata =
        if (meta.providerName.isNullOrBlank()) meta.copy(providerName = platform.label) else meta

    private fun oEmbedEndpoint(platform: VideoPlatform, url: String): String? {
        val encoded = try {
            URLEncoder.encode(url, "UTF-8")
        } catch (_: Exception) {
            return null
        }
        return when (platform) {
            VideoPlatform.BILIBILI -> "https://www.bilibili.com/services/oembed?url=$encoded&maxwidth=640"
            VideoPlatform.YOUTUBE -> "https://www.youtube.com/oembed?url=$encoded&format=json"
            VideoPlatform.VIMEO -> "https://vimeo.com/api/oembed.json?url=$encoded"
            else -> null
        }
    }

    companion object {
        private const val MAX_JSON_BYTES = 256L * 1024L
        private const val MAX_HTML_BYTES = 1024L * 1024L
    }
}

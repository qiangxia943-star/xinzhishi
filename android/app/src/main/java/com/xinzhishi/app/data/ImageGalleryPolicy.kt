package com.xinzhishi.app.data

import kotlin.math.min

/**
 * 文章图片全屏查看器纯逻辑（可 JVM 单测）：
 * - JS 桥载荷解析与 URL 安全校验（仅 http/https，限长限量；非法项丢弃但保持当前索引指向原点击图片）；
 * - 微信 mmbiz 图片原图 URL 归一：仅对微信图床把路径末尾尺寸段（如 /640）换成 /0，其余 URL 原样保留；
 * - 缩放 / 平移 / 双击还原的边界策略。
 */
object ImageGalleryPolicy {
    const val MAX_IMAGES = 200
    const val MAX_RAW_ITEMS = 400
    const val MAX_URL_LENGTH = 4096
    const val MAX_PAYLOAD_CHARS = 256 * 1024
    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 4f
    const val DOUBLE_TAP_ZOOM = 2.5f
    const val ZOOMED_THRESHOLD = 1.01f

    /** 查看器单页：优先加载 [originalUrl]，失败时回退 [previewUrl]（点击时页面上的图片地址） */
    data class GalleryImage(val originalUrl: String, val previewUrl: String)

    data class GalleryPayload(val images: List<GalleryImage>, val index: Int)

    fun unescapeAmp(raw: String): String = raw.replace("&amp;", "&")

    /** 仅接受 http/https URL；拒绝 data/blob/javascript/file 等协议、控制字符与超长 URL */
    fun sanitizeWebUrl(raw: String?): String? {
        val text = unescapeAmp(raw?.trim().orEmpty())
        if (text.isEmpty() || text.length > MAX_URL_LENGTH) return null
        return HtmlSafety.safeHttpUrl(text)
    }

    /**
     * 微信图床 mmbiz.qpic.cn / mmbiz.qlogo.cn 的图片：路径末尾若为数字尺寸段（如 /640、/1080），
     * 替换为 /0 取原图；强制 https；去掉无意义的 #fragment；其它域名/路径原样保留。
     */
    fun originalUrl(raw: String): String {
        val cleaned = unescapeAmp(raw.trim())
        val lower = cleaned.lowercase()
        val prefixLen = when {
            lower.startsWith("https://") -> 8
            lower.startsWith("http://") -> 7
            else -> return cleaned
        }
        val afterScheme = cleaned.substring(prefixLen)
        val slash = afterScheme.indexOf('/')
        val hostPort = if (slash < 0) afterScheme else afterScheme.substring(0, slash)
        val host = hostPort.substringBefore(':').lowercase()
        if (host != "mmbiz.qpic.cn" && host != "mmbiz.qlogo.cn") return cleaned
        val rest = if (slash < 0) "" else afterScheme.substring(slash)
        val noHash = rest.substringBefore('#')
        val path = noHash.substringBefore('?')
        val query = if (noHash.contains('?')) "?" + noHash.substringAfter('?') else ""
        val lastSlash = path.lastIndexOf('/')
        val newPath = if (lastSlash >= 0) {
            val seg = path.substring(lastSlash + 1)
            if (seg.length in 1..4 && seg.all { it.isDigit() } && seg != "0") {
                path.substring(0, lastSlash + 1) + "0"
            } else {
                path
            }
        } else {
            path
        }
        return "https://" + hostPort + newPath + query
    }

    /** 解析 JS 桥传入的 JSON 字符串数组并做安全校验；当前索引始终映射到原点击的那张图 */
    fun parseBridgePayload(json: String?, rawIndex: Int): GalleryPayload? {
        val text = json?.trim().orEmpty()
        if (text.isEmpty() || text.length > MAX_PAYLOAD_CHARS || rawIndex < 0) return null
        val raw = parseJsonStringArray(text) ?: return null
        if (raw.isEmpty() || rawIndex >= raw.size) return null
        val images = ArrayList<GalleryImage>()
        var mappedIndex = -1
        for (i in raw.indices) {
            if (i >= MAX_RAW_ITEMS) break
            val safe = sanitizeWebUrl(raw[i]) ?: continue
            val preferred = sanitizeWebUrl(originalUrl(safe)) ?: safe
            if (i == rawIndex) mappedIndex = images.size
            images.add(GalleryImage(preferred, safe))
            if (images.size >= MAX_IMAGES) break
        }
        if (images.isEmpty() || mappedIndex < 0) return null
        return GalleryPayload(images, mappedIndex)
    }

    /** 纯 Kotlin JSON 字符串数组解析（本地 JVM 单测不依赖 android.jar 的 org.json 桩） */
    internal fun parseJsonStringArray(text: String): List<String>? {
        var i = 0
        val n = text.length

        fun skipWs() {
            while (i < n && text[i].isWhitespace()) i++
        }

        fun parseString(): String? {
            if (i >= n || text[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < n) {
                val c = text[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= n) return null
                        when (val e = text[i++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > n) return null
                                val code = text.substring(i, i + 4).toIntOrNull(16) ?: return null
                                sb.append(code.toChar())
                                i += 4
                            }
                            else -> return null
                        }
                    }
                    else -> {
                        if (c < ' ') return null
                        sb.append(c)
                    }
                }
            }
            return null
        }

        skipWs()
        if (i >= n || text[i] != '[') return null
        i++
        skipWs()
        val out = ArrayList<String>()
        if (i < n && text[i] == ']') {
            i++
            skipWs()
            return if (i == n) out else null
        }
        while (true) {
            skipWs()
            val item = parseString() ?: return null
            out.add(item)
            if (out.size > MAX_RAW_ITEMS) return null
            skipWs()
            if (i >= n) return null
            when (text[i]) {
                ',' -> i++
                ']' -> {
                    i++
                    break
                }
                else -> return null
            }
        }
        skipWs()
        return if (i == n) out else null
    }

    fun clampZoom(value: Float): Float = if (value.isFinite()) value.coerceIn(MIN_ZOOM, MAX_ZOOM) else MIN_ZOOM

    /** 双击行为：未放大时放大到 2.5×，已放大时还原为 1× */
    fun doubleTapTarget(currentZoom: Float): Float =
        if (currentZoom > 1.05f) MIN_ZOOM else DOUBLE_TAP_ZOOM.coerceAtMost(MAX_ZOOM)

    /** 已按 ContentScale.Fit 适配后的内容显示尺寸（px）；尺寸未知返回 null */
    fun fittedSize(
        intrinsicWidth: Float,
        intrinsicHeight: Float,
        viewportWidth: Float,
        viewportHeight: Float,
    ): Pair<Float, Float>? {
        if (intrinsicWidth <= 0f || intrinsicHeight <= 0f || viewportWidth <= 0f || viewportHeight <= 0f) return null
        val scale = min(viewportWidth / intrinsicWidth, viewportHeight / intrinsicHeight)
        if (!scale.isFinite() || scale <= 0f) return null
        return Pair(intrinsicWidth * scale, intrinsicHeight * scale)
    }

    /** 将缩放后的内容平移限制在视口内（可拖到边缘但不露白） */
    fun clampOffset(offset: Float, contentSize: Float, viewportSize: Float, zoom: Float): Float {
        if (!offset.isFinite()) return 0f
        if (contentSize <= 0f || viewportSize <= 0f) return 0f
        val limit = ((contentSize * clampZoom(zoom) - viewportSize) / 2f).coerceAtLeast(0f)
        return offset.coerceIn(-limit, limit)
    }

    fun clampIndex(index: Int, size: Int): Int = if (size <= 0) 0 else index.coerceIn(0, size - 1)
}

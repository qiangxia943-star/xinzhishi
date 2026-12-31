package com.xinzhishi.app.data

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException

/** 细分抓取结果（供推荐源落库 last_error 使用；旧 getBytes 保留原签名） */
sealed class FetchResult {
    data class Ok(val bytes: ByteArray, val httpCode: Int) : FetchResult()
    data class Err(
        val kind: String,
        val httpCode: Int? = null,
        val detail: String = "",
        val retryAfterSeconds: Long? = null,
    ) : FetchResult()
}

/**
 * 安全 HTTP 抓取（元信息与封面共用）：
 * - 关闭 OkHttp 自动重定向，按 [SafeNetworkPolicy] 手动逐跳校验（最多 3 跳，每跳重新验证协议与公网地址）；
 * - 注入自定义 OkHttp Dns：DNS 解析后对每一个 InetAddress 再校验（拒绝内网/回环/保留/IPv4-mapped），防 DNS Rebinding；
 * - 响应体统一用 [SafeNetworkPolicy.readBounded] 流式有界读取，超限立即中止返回 null（绝不 body.bytes()/string()）。
 */
object SafeHttpClient {
    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

    private fun defaultResolver(hostname: String): List<InetAddress> =
        InetAddress.getAllByName(hostname).toList()

    /**
     * 可注入 resolver 的安全 Dns（便于单测受控验证）：
     * 解析结果为空或其中任意一个地址非公网（[SafeNetworkPolicy.isPublicResolvedAddress] 为 false）
     * 立即抛 UnknownHostException 拒绝连接（含重定向后的每一跳）。
     */
    fun safeDns(resolver: (String) -> List<InetAddress> = ::defaultResolver): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val host = hostname.trim().removePrefix("[").removeSuffix("]").lowercase()
            if (host.isEmpty()) throw UnknownHostException("主机名为空")
            if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") ||
                host.endsWith(".internal") || host == "metadata.google.internal"
            ) {
                throw UnknownHostException("拒绝解析本地/内部主机: $hostname")
            }
            val addresses = try {
                resolver(host)
            } catch (e: UnknownHostException) {
                throw e
            } catch (e: Exception) {
                throw UnknownHostException("无法解析主机: $hostname").also { it.initCause(e) }
            }
            if (addresses.isEmpty()) throw UnknownHostException("无法解析主机: $hostname")
            val forbidden = addresses.firstOrNull { !SafeNetworkPolicy.isPublicResolvedAddress(it) }
            if (forbidden != null) {
                throw UnknownHostException("拒绝连接内网/保留地址: $hostname -> ${forbidden.hostAddress}")
            }
            return addresses
        }
    }

    /** 构造关闭自动重定向并共享安全 Dns 的客户端（元信息、重定向、封面下载全部走这里） */
    fun buildSafeClient(
        baseClient: OkHttpClient,
        resolver: (String) -> List<InetAddress> = ::defaultResolver,
    ): OkHttpClient = baseClient.newBuilder()
        .dns(safeDns(resolver))
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    fun getText(
        baseClient: OkHttpClient,
        url: String,
        maxBytes: Long,
        accept: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): String? {
        val bytes = getBytes(baseClient, url, maxBytes, accept, headers) ?: return null
        return try {
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun getBytes(
        baseClient: OkHttpClient,
        url: String,
        maxBytes: Long,
        accept: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): ByteArray? {
        val result = getBytesDetailed(baseClient, url, maxBytes, accept, headers)
        return (result as? FetchResult.Ok)?.bytes
    }

    /**
     * 与 getBytes 完全相同的安全校验/重定向/有界读取流程，但返回细粒度错误：
     * kind ∈ offline / dns / timeout / tls / http_429 / http_5xx / http_4xx /
     *        too_large / not_feed / parse / policy
     */
    fun getBytesDetailed(
        baseClient: OkHttpClient,
        url: String,
        maxBytes: Long,
        accept: String? = null,
        headers: Map<String, String> = emptyMap(),
        isOnline: () -> Boolean = { true },
    ): FetchResult {
        var current = SafeNetworkPolicy.validateUrl(url)
            ?: return FetchResult.Err("policy", null, "地址被安全策略拒绝")
        val client = buildSafeClient(baseClient)
        var redirects = 0
        while (true) {
            val builder = Request.Builder()
                .url(current)
                .header("User-Agent", WeChatParser.MOBILE_UA)
            if (!accept.isNullOrBlank()) builder.header("Accept", accept)
            for ((k, v) in headers) builder.header(k, v)
            val resp: Response = try {
                client.newCall(builder.build()).execute()
            } catch (e: Exception) {
                return classifyException(e, isOnline)
            }
            resp.use { r ->
                if (r.code in REDIRECT_CODES || r.isRedirect) {
                    val next = SafeNetworkPolicy.resolveRedirect(current, r.header("Location"), redirects)
                        ?: return FetchResult.Err("policy", r.code, "重定向地址被安全策略拒绝")
                    current = next
                    redirects++
                } else {
                    if (r.code == 429) {
                        return FetchResult.Err(
                            "http_429", 429, "被限流（429），稍后自动重试",
                            retryAfterSeconds = parseRetryAfter(r.header("Retry-After")),
                        )
                    }
                    if (r.code in 500..599) {
                        return FetchResult.Err("http_5xx", r.code, "源站故障（HTTP ${r.code}）")
                    }
                    if (!r.isSuccessful) {
                        return FetchResult.Err("http_4xx", r.code, "源地址无效或被拒绝（HTTP ${r.code}）")
                    }
                    val body = r.body ?: return FetchResult.Err("parse", r.code, "响应内容为空")
                    val contentType = r.header("Content-Type").orEmpty().lowercase()
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0L
                    var tooLarge = false
                    var bodyError: Exception? = null
                    try {
                        body.byteStream().use { input ->
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > maxBytes) {
                                    tooLarge = true
                                    break
                                }
                                out.write(buf, 0, n)
                            }
                        }
                    } catch (e: Exception) {
                        bodyError = e
                    }
                    if (tooLarge) {
                        return FetchResult.Err("too_large", r.code, "响应过大已拒绝（>2 MB）")
                    }
                    if (bodyError != null) {
                        return classifyException(bodyError, isOnline)
                    }
                    val bytes = out.toByteArray()
                    if (bytes.isEmpty()) {
                        return FetchResult.Err("parse", r.code, "响应内容为空")
                    }
                    if (looksLikeHtml(bytes, contentType)) {
                        return FetchResult.Err("not_feed", r.code, "返回的不是 RSS/Atom（可能被网关拦截）")
                    }
                    return FetchResult.Ok(bytes, r.code)
                }
            }
        }
    }

    private fun classifyException(e: Exception, isOnline: () -> Boolean): FetchResult.Err {
        val online = try {
            isOnline()
        } catch (_: Exception) {
            true
        }
        return when {
            e is SocketTimeoutException || e is InterruptedIOException ->
                FetchResult.Err("timeout", null, "请求超时（>25 秒）")
            e is SSLException -> FetchResult.Err("tls", null, "证书/TLS 握手失败")
            e is UnknownHostException && !online -> FetchResult.Err("offline", null, "无网络")
            e is UnknownHostException -> FetchResult.Err("dns", null, "域名解析失败")
            !online -> FetchResult.Err("offline", null, "无网络")
            else -> FetchResult.Err("offline", null, "网络连接失败")
        }
    }

    private fun parseRetryAfter(raw: String?): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        return text.toLongOrNull()?.takeIf { it >= 0L }
    }

    private fun looksLikeHtml(bytes: ByteArray, contentType: String): Boolean {
        val head = String(bytes, 0, minOf(bytes.size, 512), Charsets.ISO_8859_1)
            .trimStart('\uFEFF', '\u0000', ' ', '\n', '\r', '\t')
            .lowercase()
        if (head.startsWith("<!doctype html") || head.startsWith("<html")) return true
        if (contentType.contains("text/html") &&
            !head.startsWith("<rss") && !head.startsWith("<feed") && !head.startsWith("<?xml")
        ) return true
        return false
    }
}

package com.xinzhishi.app.data

import java.io.EOFException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** AI Base URL 安全校验结果 */
sealed class AiUrlCheck {
    data object Allowed : AiUrlCheck()
    data class Rejected(val message: String) : AiUrlCheck()
}

/**
 * AI 接口地址安全策略（纯 Kotlin，可单测）：
 * - 默认强制 https://；
 * - 仅受控本地调试地址（localhost / 127.0.0.1 / ::1 / 10.0.2.2）可用 http://；
 * - 仅当明确开启 debugBuild 例外时，才允许 RFC1918 私有局域网 IPv4 的 http://（用于本地调试 Mock AI）；
 * - 公网 http:// 一律拒绝，禁止明文发送 Bearer Token 与文章内容。
 */
object AiEndpointPolicy {
    private val LOCAL_DEBUG_HOSTS = setOf("localhost", "127.0.0.1", "::1", "10.0.2.2")

    fun isPrivateIpv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        val nums = parts.map { it.toIntOrNull() ?: return false }
        if (nums.any { it < 0 || it > 255 }) return false
        if (parts.any { it.length > 1 && it.startsWith("0") }) return false
        val a = nums[0]
        val b = nums[1]
        return a == 10 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 169 && b == 254)
    }

    fun isLocalDebugHost(host: String): Boolean =
        host.trim().lowercase().removeSurrounding("[", "]") in LOCAL_DEBUG_HOSTS

    /**
     * @param debugBuild 仅 Debug 构建可传 true，启用「明确标注的局域网 debug 例外」
     */
    fun validateBaseUrl(raw: String, debugBuild: Boolean = false): AiUrlCheck {
        val text = raw.trim()
        if (text.isEmpty()) return AiUrlCheck.Rejected("请先填写 AI Base URL")
        val uri = try {
            URI(text)
        } catch (_: Exception) {
            return AiUrlCheck.Rejected("AI Base URL 格式不正确")
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.trim()?.lowercase()?.removeSurrounding("[", "]").orEmpty()
        if (host.isBlank()) return AiUrlCheck.Rejected("AI Base URL 缺少主机名")
        if (!uri.userInfo.isNullOrBlank()) return AiUrlCheck.Rejected("AI Base URL 不能包含用户名或密码")
        return when (scheme) {
            "https" -> AiUrlCheck.Allowed
            "http" -> when {
                isLocalDebugHost(host) -> AiUrlCheck.Allowed
                debugBuild && isPrivateIpv4(host) -> AiUrlCheck.Allowed
                else -> AiUrlCheck.Rejected(
                    "AI 接口必须使用 https://（仅本机 127.0.0.1 / 10.0.2.2 或 Debug 构建的局域网调试例外允许 http://）",
                )
            }
            else -> AiUrlCheck.Rejected("AI Base URL 必须使用 https://（或受控本地调试 http://）")
        }
    }

    fun validateEndpointUrl(url: String, debugBuild: Boolean = false): AiUrlCheck = validateBaseUrl(url, debugBuild)

    fun errorMessage(check: AiUrlCheck): String? = (check as? AiUrlCheck.Rejected)?.message
}

/** AI 友好错误文案（纯逻辑，可单测；不向用户暴露原始网络堆栈/URL 细节） */
object AiErrorMapper {
    fun httpMessage(code: Int): String = when (code) {
        401, 403 -> "API Key 无效或无权限（HTTP $code）"
        404 -> "AI 接口不存在（HTTP 404），请检查 Base URL"
        429 -> "请求过于频繁，请稍后再试（HTTP 429）"
        in 500..599 -> "AI 服务暂时不可用（HTTP $code），请稍后重试"
        else -> "AI 请求失败（HTTP $code）"
    }

    fun networkMessage(e: Throwable?): String = when (e) {
        is SocketTimeoutException, is InterruptedIOException -> "AI 请求超时，请稍后重试"
        is SSLException -> "无法安全连接 AI 服务（HTTPS 证书校验失败），请检查 Base URL 或网络环境"
        is UnknownHostException -> "无法解析 AI 服务地址，请检查网络或 Base URL"
        is ConnectException -> "无法连接 AI 服务，请检查网络或 Base URL"
        is EOFException -> "AI 服务连接中断，请稍后重试"
        else -> "无法连接 AI 服务，请检查网络或 Base URL"
    }
}

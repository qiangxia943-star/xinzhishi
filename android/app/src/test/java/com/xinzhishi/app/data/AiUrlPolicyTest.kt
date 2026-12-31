package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class AiUrlPolicyTest {
    @Test
    fun httpsIsAllowedForAnyHost() {
        listOf(
            "https://api.deepseek.com/v1",
            "https://api.openai.com/v1/chat/completions",
            "https://example.com",
        ).forEach { url ->
            assertEquals(url, AiUrlCheck.Allowed, AiEndpointPolicy.validateBaseUrl(url, debugBuild = false))
            assertNull(AiEndpointPolicy.errorMessage(AiEndpointPolicy.validateBaseUrl(url)))
        }
    }

    @Test
    fun publicHttpIsAlwaysRejectedEvenInDebug() {
        listOf(
            "http://api.deepseek.com/v1",
            "http://example.com/v1",
            "http://8.8.8.8/v1",
            "http://172.15.0.1/v1", // 非私有范围
            "http://172.32.0.1/v1",
            "http://192.169.0.1/v1",
            "http://api.openai.com/v1/chat/completions",
        ).forEach { url ->
            val check = AiEndpointPolicy.validateBaseUrl(url, debugBuild = true)
            assertTrue("expected rejected: $url", check is AiUrlCheck.Rejected)
            assertNotNull(AiEndpointPolicy.errorMessage(check))
            assertTrue(AiEndpointPolicy.errorMessage(check)!!.contains("https://"))
        }
    }

    @Test
    fun controlledLocalDebugHostsAllowHttp() {
        listOf(
            "http://127.0.0.1:18080/v1",
            "http://localhost:18080/v1",
            "http://10.0.2.2:18080/v1",
            "http://[::1]:18080/v1",
        ).forEach { url ->
            assertEquals(url, AiUrlCheck.Allowed, AiEndpointPolicy.validateBaseUrl(url, debugBuild = false))
        }
    }

    @Test
    fun privateLanHttpRequiresExplicitDebugException() {
        listOf(
            "http://192.168.1.10:18080/v1",
            "http://10.0.0.5:8000/v1",
            "http://172.16.0.2:8000/v1",
            "http://172.31.255.1:8000/v1",
        ).forEach { url ->
            // 非 debug 构建（或未开启例外）拒绝
            assertTrue(AiEndpointPolicy.validateBaseUrl(url, debugBuild = false) is AiUrlCheck.Rejected)
            // 明确开启 debugBuild 例外时允许私有局域网 HTTP
            assertEquals(url, AiUrlCheck.Allowed, AiEndpointPolicy.validateBaseUrl(url, debugBuild = true))
        }
    }

    @Test
    fun invalidUrlsAndSchemesRejected() {
        listOf("", "  ", "ftp://example.com/v1", "file:///etc/passwd", "https://", "http://", "not a url", "https://user:pw@example.com/v1")
            .forEach { url ->
                val check = AiEndpointPolicy.validateBaseUrl(url, debugBuild = true)
                assertTrue("expected rejected: '$url'", check is AiUrlCheck.Rejected)
            }
    }

    @Test
    fun friendlyErrorMessagesForHttpAndNetwork() {
        assertEquals("API Key 无效或无权限（HTTP 401）", AiErrorMapper.httpMessage(401))
        assertEquals("API Key 无效或无权限（HTTP 403）", AiErrorMapper.httpMessage(403))
        assertEquals("AI 接口不存在（HTTP 404），请检查 Base URL", AiErrorMapper.httpMessage(404))
        assertEquals("请求过于频繁，请稍后再试（HTTP 429）", AiErrorMapper.httpMessage(429))
        assertEquals("AI 服务暂时不可用（HTTP 500），请稍后重试", AiErrorMapper.httpMessage(500))
        assertEquals("AI 服务暂时不可用（HTTP 503），请稍后重试", AiErrorMapper.httpMessage(503))
        assertEquals("AI 请求失败（HTTP 418）", AiErrorMapper.httpMessage(418))

        assertTrue(AiErrorMapper.networkMessage(SocketTimeoutException()).contains("超时"))
        assertTrue(AiErrorMapper.networkMessage(EOFException("unexpected end of stream")) == "AI 服务连接中断，请稍后重试")
        assertTrue(AiErrorMapper.networkMessage(UnknownHostException("x")) == "无法解析 AI 服务地址，请检查网络或 Base URL")
        assertTrue(AiErrorMapper.networkMessage(ConnectException()) == "无法连接 AI 服务，请检查网络或 Base URL")
        val generic = AiErrorMapper.networkMessage(RuntimeException("unexpected end of stream on http://10.0.2.2:18080/secret-path"))
        assertEquals("无法连接 AI 服务，请检查网络或 Base URL", generic)
        assertTrue(!generic.contains("10.0.2.2") && !generic.contains("secret-path"))
    }
}

package com.xinzhishi.app.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.net.UnknownHostException

class SafeNetworkPolicyTest {
    @Test
    fun allowsOnlyPublicHttpOrHttpsUrls() {
        assertNotNull(SafeNetworkPolicy.validateUrl("https://www.bilibili.com/video/BV1xx411c7mD"))
        assertNotNull(SafeNetworkPolicy.validateUrl("http://example.com/path?q=1"))
        assertNotNull(SafeNetworkPolicy.validateUrl("https://172.32.0.1/public"))
        assertNotNull(SafeNetworkPolicy.validateUrl("https://8.8.8.8/dns"))

        val rejected = listOf(
            "file:///etc/passwd",
            "file:///sdcard/a.pdf",
            "data:text/html,<script>alert(1)</script>",
            "javascript:alert(1)",
            "ftp://example.com/a",
            "http://localhost/x",
            "http://localhost:8080/x",
            "http://foo.localhost/x",
            "https://printer.local/x",
            "http://metadata.google.internal/x",
            "http://127.0.0.1/x",
            "http://127.1.2.3:8080/x",
            "http://10.0.0.1/x",
            "http://10.255.255.255/x",
            "http://192.168.0.1/x",
            "http://192.168.255.254/x",
            "http://172.16.0.1/x",
            "http://172.31.255.255/x",
            "http://169.254.169.254/latest/meta-data",
            "http://100.64.0.1/x",
            "http://0.0.0.0/x",
            "http://224.0.0.1/x",
            "http://255.255.255.255/x",
            "http://[::1]/x",
            "http://[fe80::1]/x",
            "http://[fc00::1]/x",
            "http://[fd12::1]/x",
            "http://[ff02::1]/x",
            "http://[::ffff:127.0.0.1]/x",
            "http://2130706433/x",
            "http://0x7f000001/x",
            "http://intranet/x",
            "https://user@example.com/x",
            "https://example.com/a b",
            "https://",
            "",
        )
        for (url in rejected) {
            assertNull("should reject $url", SafeNetworkPolicy.validateUrl(url))
        }
        assertFalse(SafeNetworkPolicy.isAllowedUrl("http://10.0.0.1/"))
        assertTrue(SafeNetworkPolicy.isAllowedUrl("https://www.youtube.com/watch?v=abc"))
    }

    @Test
    fun followsAtMostThreeSafeRedirectHopsAndRejectsUnsafeTargets() {
        // 相对 Location 解析 + 逐跳校验
        assertEquals(
            "https://example.com/a/next/page",
            SafeNetworkPolicy.resolveRedirect("https://example.com/a/b", "next/page", 0),
        )
        assertEquals(
            "https://example.com/root",
            SafeNetworkPolicy.resolveRedirect("https://example.com/a/b", "/root", 1),
        )
        // 不安全重定向目标
        val unsafeLocations = listOf(
            "file:///etc/passwd",
            "http://127.0.0.1/admin",
            "http://10.1.2.3/internal",
            "http://192.168.1.10/router",
            "http://169.254.169.254/latest/meta-data",
            "http://localhost:8080/",
            "javascript:alert(1)",
            "",
            null,
        )
        for (loc in unsafeLocations) {
            assertNull("location=$loc", SafeNetworkPolicy.resolveRedirect("https://example.com/start", loc, 0))
        }
        // 最多 3 跳：第 1/2/3 跳允许，第 4 跳（redirectsSoFar=3）拒绝
        var current = "https://example.com/start"
        for (i in 0 until 3) {
            val next = SafeNetworkPolicy.resolveRedirect(current, "https://example.com/hop$i", i)
            assertNotNull("hop $i should be allowed", next)
            current = next!!
        }
        assertNull(SafeNetworkPolicy.resolveRedirect(current, "https://example.com/hop4", 3))
        assertNull(SafeNetworkPolicy.resolveRedirect(current, "https://example.com/hop4", 99))
    }

    @Test
    fun readBoundedAcceptsSmallPayloadAndAbortsOversizeCover() {
        val small = ByteArray(1024) { (it % 251).toByte() }
        assertArrayEquals(small, SafeNetworkPolicy.readBounded(ByteArrayInputStream(small), 1024L))
        assertArrayEquals(small, SafeNetworkPolicy.readBounded(ByteArrayInputStream(small), 4096L))

        val exact = ByteArray(512) { 1 }
        assertNotNull(SafeNetworkPolicy.readBounded(ByteArrayInputStream(exact), 512L))

        // 超过上限（模拟封面 >5MB 或任意 maxBytes）立即中止返回 null，绝不返回截断数据
        val over = ByteArray(4096) { 7 }
        assertNull(SafeNetworkPolicy.readBounded(ByteArrayInputStream(over), 4095L))
        assertNull(SafeNetworkPolicy.readBounded(ByteArrayInputStream(over), 1024L))
        assertNull(SafeNetworkPolicy.readBounded(ByteArrayInputStream(ByteArray(0)), 0L))
        assertEquals(5L * 1024 * 1024, SafeNetworkPolicy.MAX_COVER_BYTES)
        assertEquals(3, SafeNetworkPolicy.MAX_REDIRECTS)
    }

    @Test
    fun coverStreamOverFiveMegabytesIsAbortedWithoutReadingWholeBody() {
        // 模拟超过 5MB 的封面响应流：达到上限即中止返回 null（不分配 5MB 以上数组，证明流式有界）
        val oversized = object : java.io.InputStream() {
            var remaining = SafeNetworkPolicy.MAX_COVER_BYTES + 1
            override fun read(): Int = if (remaining-- > 0) 0 else -1
        }
        assertNull(SafeNetworkPolicy.readBounded(oversized, SafeNetworkPolicy.MAX_COVER_BYTES))
        val exact = object : java.io.InputStream() {
            var remaining = SafeNetworkPolicy.MAX_COVER_BYTES
            override fun read(): Int = if (remaining-- > 0) 0 else -1
        }
        val bytes = SafeNetworkPolicy.readBounded(exact, SafeNetworkPolicy.MAX_COVER_BYTES)
        assertNotNull(bytes)
        assertEquals(SafeNetworkPolicy.MAX_COVER_BYTES.toInt(), bytes!!.size)
    }

    private fun mappedIpv4(a: Int, b: Int, c: Int, d: Int): InetAddress = InetAddress.getByAddress(
        byteArrayOf(
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0xFF.toByte(), 0xFF.toByte(),
            a.toByte(), b.toByte(), c.toByte(), d.toByte(),
        ),
    )

    @Test
    fun rejectsIpv6ReservedAndDocumentationPrefixesInUrlsAndResolvedAddresses() {
        // IANA 保留/不可公网路由前缀：URL 字面量一律拒绝（含 GPT 实测漏网的 2001:db8::/32）
        val reservedLiterals = listOf(
            "::", "::1",
            "::ffff:127.0.0.1", "::ffff:8.8.8.8",
            "64:ff9b::7f00:1", "64:ff9b::808:808", "64:ff9b:1::1",
            "100::", "100::1",
            "2001::1", "2001:0::1", "2001:2::1", "2001:10::1", "2001:20::1",
            "2001:db8::1", "2001:db8:85a3::8a2e:370:7334",
            "2002:c000:204::1", "2002::1",
            "fc00::1", "fd12:3456::1", "fe80::1", "fec0::1", "ff02::1",
        )
        for (host in reservedLiterals) {
            assertNull("should reject IPv6 URL literal [$host]", SafeNetworkPolicy.validateUrl("https://[$host]/x"))
        }

        // DNS 解析返回的 InetAddress 同样拒绝保留段
        val blockedResolved = listOf(
            "::", "::1",
            "64:ff9b::7f00:1", "64:ff9b:1::1", "100::1",
            "2001::1", "2001:2::1", "2001:10::1", "2001:20::1", "2001:db8::1",
            "2002:c000:204::1", "fc00::1", "fd12:3456::1", "fe80::1", "fec0::1", "ff02::1",
        )
        for (address in blockedResolved) {
            assertFalse("应拒绝解析地址 $address", SafeNetworkPolicy.isPublicResolvedAddress(InetAddress.getByName(address)))
        }

        // 合法公网 IPv6 通过（URL 字面量与 DNS 解析两条路径）
        val publicV6 = listOf(
            "2606:2800:220:1:248:1893:25c8:1946",
            "2606:4700:4700::1111",
            "2001:4860:4860::8888",
        )
        for (address in publicV6) {
            assertNotNull("应允许公网 IPv6 https://[$address]/x", SafeNetworkPolicy.validateUrl("https://[$address]/x"))
            assertTrue("应允许公网 IPv6 $address", SafeNetworkPolicy.isPublicResolvedAddress(InetAddress.getByName(address)))
        }
    }

    @Test
    fun dnsResolutionRejectsEveryPrivateOrReservedResolvedAddress() {
        val blocked = listOf(
            "127.0.0.1" to InetAddress.getByName("127.0.0.1"),
            "10.0.0.1" to InetAddress.getByName("10.0.0.1"),
            "172.16.0.5" to InetAddress.getByName("172.16.0.5"),
            "172.31.255.254" to InetAddress.getByName("172.31.255.254"),
            "192.168.1.1" to InetAddress.getByName("192.168.1.1"),
            "169.254.169.254" to InetAddress.getByName("169.254.169.254"),
            "100.64.0.1" to InetAddress.getByName("100.64.0.1"),
            "0.0.0.0" to InetAddress.getByName("0.0.0.0"),
            "224.0.0.1" to InetAddress.getByName("224.0.0.1"),
            "::1" to InetAddress.getByName("::1"),
            "fc00::1" to InetAddress.getByName("fc00::1"),
            "fd12:3456::1" to InetAddress.getByName("fd12:3456::1"),
            "fe80::1" to InetAddress.getByName("fe80::1"),
            "fec0::1" to InetAddress.getByName("fec0::1"),
            "ff02::1" to InetAddress.getByName("ff02::1"),
            "::ffff:127.0.0.1 map" to mappedIpv4(127, 0, 0, 1),
            "::ffff:10.0.0.1 map" to mappedIpv4(10, 0, 0, 1),
            "::ffff:192.168.1.1 map" to mappedIpv4(192, 168, 1, 1),
        )
        for ((label, addr) in blocked) {
            assertFalse("应拒绝 $label", SafeNetworkPolicy.isPublicResolvedAddress(addr))
            val dns = SafeHttpClient.safeDns { listOf(addr) }
            try {
                dns.lookup("evil.example.com")
                fail("resolver 返回 $label 时必须抛 UnknownHostException")
            } catch (e: UnknownHostException) {
                assertTrue("错误信息应说明原因: ${e.message}", !e.message.isNullOrBlank())
            }
        }
        // 解析结果为空 / 解析器异常同样拒绝为 UnknownHostException
        for (dns in listOf(
            SafeHttpClient.safeDns { emptyList() },
            SafeHttpClient.safeDns { throw IllegalStateException("resolver boom") },
        )) {
            try {
                dns.lookup("empty.example.com")
                fail("expected UnknownHostException")
            } catch (_: UnknownHostException) {
            }
        }
        // 本地/内部主机名即使 resolver 返回公网地址也直接拒绝
        try {
            SafeHttpClient.safeDns { listOf(InetAddress.getByName("8.8.8.8")) }.lookup("metadata.google.internal")
            fail("expected UnknownHostException")
        } catch (_: UnknownHostException) {
        }
    }

    @Test
    fun dnsResolutionAllowsPublicAddressesAndRejectsMixedPrivateList() {
        val publicAddrs = listOf(
            InetAddress.getByName("93.184.216.34"),
            InetAddress.getByName("8.8.8.8"),
            InetAddress.getByName("172.32.0.1"),
            InetAddress.getByName("100.128.0.1"),
            InetAddress.getByName("2606:4700:4700::1111"),
        )
        for (addr in publicAddrs) assertTrue("应允许公网地址 ${addr.hostAddress}", SafeNetworkPolicy.isPublicResolvedAddress(addr))
        val safeDns = SafeHttpClient.safeDns { publicAddrs }
        val lookedUp = safeDns.lookup("cdn.example.com")
        assertEquals(publicAddrs, lookedUp)

        // 返回列表中混入任意一个内网地址也必须整体拒绝（检查每一个 InetAddress）
        val mixed = SafeHttpClient.safeDns {
            listOf(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("192.168.1.1"))
        }
        try {
            mixed.lookup("mixed.example.com")
            fail("混合内网地址必须拒绝")
        } catch (_: UnknownHostException) {
        }

        // buildSafeClient 共享安全 Dns 且关闭自动重定向（元信息、重定向、封面下载共用）
        val client = SafeHttpClient.buildSafeClient(okhttp3.OkHttpClient()) { host ->
            if (host == "cdn.example.com") publicAddrs else listOf(InetAddress.getByName("10.0.0.1"))
        }
        assertEquals(publicAddrs, client.dns.lookup("cdn.example.com"))
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        try {
            client.dns.lookup("internal.example.com")
            fail("buildSafeClient 的 Dns 必须拒绝内网解析")
        } catch (_: UnknownHostException) {
        }
    }
}

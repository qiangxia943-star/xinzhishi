package com.xinzhishi.app.data

import java.io.File
import java.net.InetAddress
import java.net.URI
import java.util.UUID

/**
 * 网络访问安全策略（纯 Kotlin，可 JVM 单测）：
 * - 仅允许 http/https 公网地址；拒绝 file/data/javascript 等协议、拒绝 URL 内嵌账号密码；
 * - 拒绝 localhost / *.localhost / *.local / *.internal 与单标签主机名；
 * - 拒绝内网/回环/链路本地/保留/组播 IPv4 与 IPv6 字面量（含十进制/十六进制纯数字主机绕过）；
 * - 重定向手动逐跳校验：最多 3 跳，每跳重新执行 validateUrl（相对 Location 按当前 URL 解析）；
 * - 流式有界读取 readBounded：超过上限立即中止并返回 null（封面下载上限 5MB）。
 */
object SafeNetworkPolicy {
    const val MAX_REDIRECTS = 3
    const val MAX_COVER_BYTES = 5L * 1024 * 1024

    fun validateUrl(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        if (text.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) return null
        val uri = try {
            URI(text)
        } catch (_: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.userInfo != null) return null
        if (uri.port != -1 && (uri.port < 1 || uri.port > 65535)) return null
        val rawHost = uri.host?.trim()?.trimEnd('.')?.lowercase() ?: return null
        if (rawHost.isEmpty()) return null
        if (rawHost == "localhost" || rawHost.endsWith(".localhost") || rawHost.endsWith(".local") ||
            rawHost.endsWith(".internal") || rawHost == "metadata.google.internal"
        ) return null
        if (rawHost.startsWith("[") || rawHost.contains(':')) {
            val v6 = rawHost.removePrefix("[").removeSuffix("]")
            if (!isAllowedIpv6(v6)) return null
            return text
        }
        if (rawHost.all { it.isDigit() } || rawHost.startsWith("0x")) return null
        if (isIpv4Literal(rawHost)) {
            if (isForbiddenIpv4(rawHost)) return null
            return text
        }
        // 普通主机名：必须有至少一个点（禁止内网单标签主机），且每段以字母数字开头结尾
        if (!rawHost.contains('.')) return null
        val labels = rawHost.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 || it.startsWith('-') || it.endsWith('-') }) return null
        if (labels.last().all { it.isDigit() }) return null
        return text
    }

    fun isAllowedUrl(raw: String?): Boolean = validateUrl(raw) != null

    /**
     * DNS 解析结果校验（Phase B.3，防 DNS Rebinding / 域名指向内网）：
     * 对解析返回的**每一个** InetAddress 校验，非公网地址返回 false；
     * 覆盖 IPv4/IPv6 loopback、site-local、link-local、CGNAT、multicast、unspecified/anyLocal、
     * IPv6 ULA fc00::/7、fe80::/10、fec0::/10 及 IPv4-mapped IPv6 内网地址。
     */
    fun isPublicResolvedAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        ) return false
        val bytes = address.address
        return when (bytes.size) {
            4 -> !isForbiddenIpv4Bytes(bytes)
            16 -> !isForbiddenIpv6Bytes(bytes)
            else -> false
        }
    }

    private fun isForbiddenIpv4Bytes(bytes: ByteArray): Boolean {
        if (bytes.size != 4) return true
        val a = bytes[0].toInt() and 0xFF
        val b = bytes[1].toInt() and 0xFF
        val c = bytes[2].toInt() and 0xFF
        return when {
            a == 0 -> true                          // 0.0.0.0/8 unspecified/this-network
            a == 10 -> true                         // 10.0.0.0/8 private
            a == 100 && b in 64..127 -> true        // 100.64.0.0/10 CGNAT
            a == 127 -> true                        // 127.0.0.0/8 loopback
            a == 169 && b == 254 -> true            // 169.254.0.0/16 link-local
            a == 172 && b in 16..31 -> true         // 172.16.0.0/12 private
            a == 192 && b == 0 && c == 0 -> true    // 192.0.0.0/24 IETF protocol assignments
            a == 192 && b == 0 && c == 2 -> true    // 192.0.2.0/24 TEST-NET-1
            a == 192 && b == 168 -> true            // 192.168.0.0/16 private
            a == 198 && b in 18..19 -> true         // 198.18.0.0/15 benchmarking
            a == 198 && b == 51 && c == 100 -> true // 198.51.100.0/24 TEST-NET-2
            a == 203 && b == 0 && c == 113 -> true  // 203.0.113.0/24 TEST-NET-3
            a >= 224 -> true                        // multicast + reserved (incl. 255.255.255.255)
            else -> false
        }
    }

    private fun isForbiddenIpv6Bytes(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return true
        val b = IntArray(16) { bytes[it].toInt() and 0xFF }
        // ::/128 unspecified 与 ::1/128 loopback
        if (b.all { it == 0 }) return true
        if ((0..14).all { b[it] == 0 } && b[15] == 1) return true
        // ::ffff:0:0/96 IPv4-mapped（解出内嵌 IPv4 再走全量 IPv4 校验）
        if ((0..9).all { b[it] == 0 } && b[10] == 0xFF && b[11] == 0xFF) {
            return isForbiddenIpv4Bytes(byteArrayOf(bytes[12], bytes[13], bytes[14], bytes[15]))
        }
        // IPv4-compatible ::a.b.c.d（已废弃；按内嵌 IPv4 校验）
        if ((0..11).all { b[it] == 0 }) {
            return isForbiddenIpv4Bytes(byteArrayOf(bytes[12], bytes[13], bytes[14], bytes[15]))
        }
        // 64:ff9b::/96 NAT64 与 64:ff9b:1::/48 local-use
        if (b[0] == 0x00 && b[1] == 0x64 && b[2] == 0xFF && b[3] == 0x9B) {
            if ((4..11).all { b[it] == 0 }) return true
            if (b[4] == 0x00 && b[5] == 0x01) return true
        }
        // 100::/64 discard-only
        if (b[0] == 0x01 && b[1] == 0x00 && (2..7).all { b[it] == 0 }) return true
        // 2001::/23 IETF 协议保留（含 2001:0::/32 Teredo、2001:2::/48 benchmarking、
        // 2001:10::/28 ORCHID、2001:20::/28 ORCHIDv2 等）
        if (b[0] == 0x20 && b[1] == 0x01 && (b[2] and 0xFE) == 0) return true
        // 2001:db8::/32 文档保留地址
        if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x0D && b[3] == 0xB8) return true
        // 2002::/16 6to4（安全策略按非纯公网直连拦截）
        if (b[0] == 0x20 && b[1] == 0x02) return true
        // fc00::/7 unique local
        if ((b[0] and 0xFE) == 0xFC) return true
        // fe80::/10 link-local
        if (b[0] == 0xFE && (b[1] and 0xC0) == 0x80) return true
        // fec0::/10 site-local（deprecated 但属保留内网）
        if (b[0] == 0xFE && (b[1] and 0xC0) == 0xC0) return true
        // ff00::/8 multicast
        if (b[0] == 0xFF) return true
        return false
    }

    /** 解析 IPv6 字面量（不含 zone id / 内嵌 IPv4 点分形式），失败返回 null */
    private fun parseIpv6Literal(host: String): ByteArray? {
        val h = host.trim().lowercase()
        if (h.isEmpty() || h.contains('.') || h.contains('%')) return null
        val halves = h.split("::")
        if (halves.size > 2) return null
        val head = if (halves[0].isEmpty()) emptyList() else halves[0].split(':')
        val tail = if (halves.size == 2 && halves[1].isNotEmpty()) halves[1].split(':') else emptyList()
        val total = head.size + tail.size
        if (halves.size == 1 && total != 8) return null
        if (halves.size == 2 && total > 7) return null
        val groups = ArrayList<Int>(8)
        for (part in head) {
            val v = parseHextet(part) ?: return null
            groups.add(v)
        }
        if (halves.size == 2) {
            repeat(8 - total) { groups.add(0) }
        }
        for (part in tail) {
            val v = parseHextet(part) ?: return null
            groups.add(v)
        }
        if (groups.size != 8) return null
        val out = ByteArray(16)
        for (i in 0 until 8) {
            out[i * 2] = ((groups[i] shr 8) and 0xFF).toByte()
            out[i * 2 + 1] = (groups[i] and 0xFF).toByte()
        }
        return out
    }

    private fun parseHextet(part: String): Int? {
        if (part.isEmpty() || part.length > 4) return null
        if (!part.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return part.toIntOrNull(16)
    }

    /**
     * 解析下一跳重定向：redirectsSoFar 为已跟随的重定向次数；
     * 超过 3 跳、Location 缺失、相对解析后仍非法/内网/file 协议一律返回 null。
     */
    fun resolveRedirect(currentUrl: String, location: String?, redirectsSoFar: Int): String? {
        if (redirectsSoFar >= MAX_REDIRECTS) return null
        if (location.isNullOrBlank()) return null
        val resolved = try {
            URI(currentUrl.trim()).resolve(location.trim()).toString()
        } catch (_: Exception) {
            return null
        }
        return validateUrl(resolved)
    }

    /** 流式有界读取：超过 maxBytes 立即中止返回 null，绝不整包读入内存系统崩溃 */
    fun readBounded(input: java.io.InputStream, maxBytes: Long): ByteArray? {
        if (maxBytes <= 0L) return null
        return try {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0L
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                total += read
                if (total > maxBytes) return null
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    private fun isIpv4Literal(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all { it.isDigit() } && (p.toIntOrNull() ?: -1) in 0..255 }
    }

    private fun isForbiddenIpv4(host: String): Boolean {
        val parts = host.split('.').map { it.toInt() }
        val a = parts[0]
        val b = parts[1]
        val c = parts[2]
        return when {
            a == 0 -> true                          // 0.0.0.0/8
            a == 10 -> true                         // 10.0.0.0/8
            a == 100 && b in 64..127 -> true        // 100.64.0.0/10 CGNAT
            a == 127 -> true                        // 127.0.0.0/8 loopback
            a == 169 && b == 254 -> true            // 169.254.0.0/16 link-local
            a == 172 && b in 16..31 -> true         // 172.16.0.0/12
            a == 192 && b == 0 && c == 0 -> true    // 192.0.0.0/24
            a == 192 && b == 0 && c == 2 -> true    // 192.0.2.0/24 TEST-NET-1
            a == 192 && b == 168 -> true            // 192.168.0.0/16
            a == 198 && b in 18..19 -> true         // 198.18.0.0/15 benchmarking
            a == 198 && b == 51 && c == 100 -> true // TEST-NET-2
            a == 203 && b == 0 && c == 113 -> true  // TEST-NET-3
            a >= 224 -> true                        // multicast + reserved (incl. 255.255.255.255)
            else -> false
        }
    }

    private fun isAllowedIpv6(host: String): Boolean {
        val bytes = parseIpv6Literal(host) ?: return false
        // URL 字面量中的 IPv4-mapped / IPv4-compatible 形式（::ffff:127.0.0.1 等）一律拒绝；
        // DNS 解析返回的 InetAddress 仍由 isForbiddenIpv6Bytes 解出内嵌 IPv4 走全量 IPv4 校验。
        if ((0..9).all { bytes[it].toInt() == 0 } &&
            (bytes[10].toInt() and 0xFF) == 0xFF && (bytes[11].toInt() and 0xFF) == 0xFF
        ) return false
        if ((0..11).all { bytes[it].toInt() == 0 }) return false
        return !isForbiddenIpv6Bytes(bytes)
    }

    /** 生成每次独立的临时文件名 token */
    fun uniqueToken(): String = UUID.randomUUID().toString().replace("-", "").take(12)

    /** 生成本次导出唯一快照文件名（同毫秒多次调用也互不相同） */
    fun uniqueSnapshotToken(): String = UUID.randomUUID().toString().replace("-", "").take(6)
}

/**
 * 导出快照命名与过期清理策略（纯 Kotlin，可 JVM 单测）：
 * - 每次导出生成 `<prefix>_<epochMs>_<shortRandom>.<ext>`，不同导出互不覆盖，杜绝旧 URI 被延迟读取成新内容；
 * - 清理 cache/shares 中超过 24 小时且非本次导出的旧快照文件（目录/本次文件保留）。
 */
object ExportSnapshotPolicy {
    const val MAX_AGE_MS = 24L * 60 * 60 * 1000L

    fun uniqueFileName(prefix: String, extension: String, nowMs: Long, token: String): String {
        val safePrefix = prefix.trim().ifBlank { "export" }
        val safeExt = extension.trim().removePrefix(".").ifBlank { "dat" }
        val safeToken = token.trim().ifBlank { SafeNetworkPolicy.uniqueSnapshotToken() }
        return "${safePrefix}_${nowMs}_${safeToken}.${safeExt}"
    }

    fun cleanupExpired(dir: File, nowMs: Long, keepFile: File?, maxAgeMs: Long = MAX_AGE_MS): Int {
        val files = try {
            dir.listFiles()
        } catch (_: Exception) {
            null
        } ?: return 0
        var deleted = 0
        for (f in files) {
            if (!f.isFile) continue
            if (keepFile != null && f.absolutePath == keepFile.absolutePath) continue
            try {
                if (nowMs - f.lastModified() > maxAgeMs) {
                    if (f.delete()) deleted++
                }
            } catch (_: Exception) {
            }
        }
        return deleted
    }
}

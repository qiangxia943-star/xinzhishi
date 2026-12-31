package com.xinzhishi.app.data

import java.security.MessageDigest

/** version.json 清单（局域网本地升级） */
data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val apkSize: Long,
    val apkSha256: String,
    val changelog: String,
    val minSdk: Int = 26,
)

/** URL 来源（scheme + host + effective port）；用于本地升级同源校验 */
data class UrlOrigin(
    val scheme: String,
    val host: String,
    val port: Int,
)

sealed class UpdateManifestResult {
    data class Success(val manifest: UpdateManifest) : UpdateManifestResult()
    data class Error(val message: String) : UpdateManifestResult()
}

enum class UpdateDecision {
    /** 服务器/本地 APK 版本高于当前：可升级 */
    UPDATE_AVAILABLE,

    /** 版本相同：可重装（本地 APK）/ 已是最新（局域网） */
    UP_TO_DATE,

    /** 版本低于当前：拒绝降级 */
    OLDER,
}

/**
 * 检查更新成功后绑定到「检查时的投送地址」的清单：
 * - checkedBaseUrl：规范化后的清单来源 baseUrl，下载/校验必须只用它，绝不跟随输入框后续编辑；
 * - checkedInput：检查时用户输入框的原文，用于用户手动编辑地址后立即作废旧清单与已下载状态。
 */
data class BoundUpdateManifest(
    val manifest: UpdateManifest,
    val checkedBaseUrl: String,
    val checkedInput: String,
    val decision: UpdateDecision,
)

/** 更新清单与投送地址绑定策略（纯逻辑，可 JVM 单测） */
object UpdateManifestBindingPolicy {
    fun bindAfterCheck(inputUrl: String, manifest: UpdateManifest, currentVersionCode: Int): BoundUpdateManifest? {
        val trimmed = inputUrl.trim()
        val base = UpdatePolicy.normalizeBaseUrl(trimmed) ?: return null
        return BoundUpdateManifest(
            manifest = manifest,
            checkedBaseUrl = base,
            checkedInput = trimmed,
            decision = UpdatePolicy.compareVersions(currentVersionCode, manifest.versionCode),
        )
    }

    /** 用户手动编辑投送地址后，原绑定是否仍有效：任何文本改动均立即失效 */
    fun remainsValid(bound: BoundUpdateManifest?, editedInput: String): Boolean {
        if (bound == null) return false
        return editedInput.trim() == bound.checkedInput
    }

    /** 下载与校验必须使用检查更新时绑定的 baseUrl（而非输入框当前值） */
    fun downloadBaseUrl(bound: BoundUpdateManifest): String = bound.checkedBaseUrl
}

/**
 * 本地升级纯逻辑（JVM 单测可直接运行）：
 * - version.json 解析与字段校验；
 * - 版本号比较；
 * - 相对/绝对 apkUrl 解析；
 * - SHA-256 计算与校验。
 */
object UpdatePolicy {
    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")

    fun isValidSha256(value: String): Boolean = SHA256_REGEX.matches(value.trim())

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append("%02x".format(b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    fun matchesSha256(expected: String, actual: String): Boolean {
        val e = expected.trim().lowercase()
        val a = actual.trim().lowercase()
        return isValidSha256(e) && isValidSha256(a) && e == a
    }

    fun normalizeBaseUrl(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val withScheme = if (text.startsWith("http://", true) || text.startsWith("https://", true)) {
            text
        } else {
            "http://$text"
        }
        return try {
            val uri = java.net.URI(withScheme)
            if (uri.host.isNullOrBlank()) return null
            if (!uri.userInfo.isNullOrBlank() || uri.query != null || uri.fragment != null) return null
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            withScheme.trimEnd('/')
        } catch (_: Exception) {
            null
        }
    }

    private fun effectivePort(scheme: String, explicitPort: Int): Int = when {
        explicitPort > 0 -> explicitPort
        scheme == "https" -> 443
        else -> 80
    }

    fun originOf(rawUrl: String): UrlOrigin? {
        val text = rawUrl.trim()
        if (text.isEmpty()) return null
        return try {
            val uri = java.net.URI(text)
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
            if (!uri.userInfo.isNullOrBlank()) return null
            UrlOrigin(scheme, host, effectivePort(scheme, uri.port))
        } catch (_: Exception) {
            null
        }
    }

    fun isSameOrigin(urlA: String, urlB: String): Boolean {
        val a = originOf(urlA) ?: return false
        val b = originOf(urlB) ?: return false
        return a == b
    }

    /**
     * 将 location/target 相对 originUrl 解析为绝对 URL，并要求与 originUrl 严格同源
     * （scheme + host + effective port 完全一致，且不允许 userInfo）。
     */
    fun resolveSameOriginUrl(originUrl: String, target: String): String? {
        val trimmed = target.trim()
        if (trimmed.isEmpty()) return null
        val base = try {
            java.net.URI(originUrl.trim())
        } catch (_: Exception) {
            return null
        }
        val resolved = try {
            base.resolve(trimmed)
        } catch (_: Exception) {
            return null
        }
        val resolvedText = resolved.toString()
        if (resolved.userInfo != null) return null
        val origin = originOf(originUrl) ?: return null
        val candidate = originOf(resolvedText) ?: return null
        return if (origin == candidate) resolvedText else null
    }

    /** 清单地址：规范化 baseUrl + /version.json（同源锚点） */
    fun manifestUrl(baseUrl: String): String? {
        val base = normalizeBaseUrl(baseUrl) ?: return null
        return "$base/version.json"
    }

    /** 将清单中的 apkUrl 解析为绝对地址，并要求与清单（baseUrl/version.json）严格同源 */
    fun resolveApkUrl(baseUrl: String, apkUrl: String): String? {
        val apk = apkUrl.trim()
        if (apk.isEmpty()) return null
        // 明确带其他协议（如 ftp://、file://）的地址一律拒绝
        if (apk.contains("://") && !apk.startsWith("http://", true) && !apk.startsWith("https://", true)) {
            return null
        }
        val manifest = manifestUrl(baseUrl) ?: return null
        return resolveSameOriginUrl(manifest, apk)
    }

    /**
     * 校验一次重定向：Location 相对 currentUrl 解析后必须与清单/初始来源 originUrl 严格同源。
     * 返回解析后的绝对 URL；跨源、非法 URL 或带 userInfo 均返回 null。
     */
    fun resolveSameOriginRedirect(currentUrl: String, originUrl: String, location: String): String? {
        val next = resolveSameOriginUrl(currentUrl, location) ?: return null
        return if (isSameOrigin(originUrl, next)) next else null
    }

    fun compareVersions(currentCode: Int, candidateCode: Int): UpdateDecision = when {
        candidateCode > currentCode -> UpdateDecision.UPDATE_AVAILABLE
        candidateCode == currentCode -> UpdateDecision.UP_TO_DATE
        else -> UpdateDecision.OLDER
    }

    fun formatSize(bytes: Long): String = when {
        bytes <= 0L -> "0 B"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(java.util.Locale.CHINA, "%.1f KB", bytes / 1024.0)
        else -> String.format(java.util.Locale.CHINA, "%.2f MB", bytes / (1024.0 * 1024.0))
    }

    fun parseManifest(raw: String?): UpdateManifestResult {
        if (raw.isNullOrBlank()) return UpdateManifestResult.Error("version.json 内容为空")
        val rootAny = try {
            MiniJson.parse(raw)
        } catch (e: Exception) {
            return UpdateManifestResult.Error("version.json 不是合法 JSON：${e.message ?: "格式错误"}")
        }
        val root = rootAny as? Map<*, *> ?: return UpdateManifestResult.Error("version.json 顶层不是对象")

        val versionCodeVal = root["versionCode"] as? Number
            ?: return UpdateManifestResult.Error("version.json 缺少 versionCode")
        val versionCode = versionCodeVal.toInt()
        if (versionCodeVal.toDouble() != versionCode.toDouble() || versionCode <= 0) {
            return UpdateManifestResult.Error("version.json 的 versionCode 必须为正整数")
        }
        val versionName = (root["versionName"] as? String)?.trim().orEmpty()
        if (versionName.isEmpty()) return UpdateManifestResult.Error("version.json 缺少 versionName")
        val apkUrl = (root["apkUrl"] as? String)?.trim().orEmpty()
        if (apkUrl.isEmpty()) return UpdateManifestResult.Error("version.json 缺少 apkUrl")
        val sha = (root["apkSha256"] as? String)?.trim().orEmpty()
        if (!isValidSha256(sha)) {
            return UpdateManifestResult.Error("version.json 的 apkSha256 格式不正确（需 64 位十六进制）")
        }
        val sizeVal = root["apkSize"]
        val apkSize = when (sizeVal) {
            null -> 0L
            is Number -> {
                val v = sizeVal.toLong()
                if (v < 0 || sizeVal.toDouble() != v.toDouble()) {
                    return UpdateManifestResult.Error("version.json 的 apkSize 必须为非负整数")
                }
                v
            }
            else -> return UpdateManifestResult.Error("version.json 的 apkSize 必须为数字")
        }
        val changelog = when (val c = root["changelog"]) {
            null -> ""
            is String -> c
            else -> return UpdateManifestResult.Error("version.json 的 changelog 必须为字符串")
        }
        val minSdk = when (val m = root["minSdk"]) {
            null -> 26
            is Number -> m.toInt()
            else -> return UpdateManifestResult.Error("version.json 的 minSdk 必须为数字")
        }
        return UpdateManifestResult.Success(
            UpdateManifest(
                versionCode = versionCode,
                versionName = versionName,
                apkUrl = apkUrl,
                apkSize = apkSize,
                apkSha256 = sha.lowercase(),
                changelog = changelog.trim(),
                minSdk = minSdk,
            ),
        )
    }
}

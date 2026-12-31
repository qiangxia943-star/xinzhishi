package com.xinzhishi.app.data

/** 安装包签名比对结论 */
enum class SignatureVerdict {
    MATCH,
    MISMATCH,
    MISSING,
    READ_FAILED,
}

/**
 * 本地升级安装包安全策略（纯 Kotlin，可单测）：
 * - APK 大小上限 100 MB；
 * - 安装前必须比对当前应用与目标 APK 的签名证书 SHA-256 指纹集合；
 *   无签名、读取失败、异签一律拒绝。
 */
object ApkInstallPolicy {
    const val MAX_APK_BYTES: Long = 100L * 1024 * 1024

    fun isWithinSizeLimit(sizeBytes: Long): Boolean = sizeBytes > 0L && sizeBytes <= MAX_APK_BYTES

    fun sizeErrorMessage(sizeBytes: Long): String? = when {
        sizeBytes <= 0L -> "安装包大小无效，已拒绝"
        sizeBytes > MAX_APK_BYTES -> "安装包超过 100 MB 上限，已拒绝"
        else -> null
    }

    /**
     * @param current 当前已安装应用的签名证书 SHA-256（小写 hex）集合；null 表示读取失败
     * @param candidate 目标 APK 的签名证书 SHA-256 集合；null 表示读取失败
     */
    fun signatureVerdict(current: Set<String>?, candidate: Set<String>?): SignatureVerdict {
        if (current == null || candidate == null) return SignatureVerdict.READ_FAILED
        val cur = current.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val cand = candidate.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        if (cur.isEmpty() || cand.isEmpty()) return SignatureVerdict.MISSING
        return if (cur == cand) SignatureVerdict.MATCH else SignatureVerdict.MISMATCH
    }

    fun signatureErrorMessage(verdict: SignatureVerdict): String? = when (verdict) {
        SignatureVerdict.MATCH -> null
        SignatureVerdict.MISMATCH -> "安装包签名与当前应用不一致，已拒绝安装"
        SignatureVerdict.MISSING -> "安装包缺少有效签名，已拒绝安装"
        SignatureVerdict.READ_FAILED -> "读取安装包或当前应用签名失败，已拒绝安装"
    }
}

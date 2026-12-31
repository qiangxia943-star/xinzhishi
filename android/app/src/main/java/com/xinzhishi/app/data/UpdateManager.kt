package com.xinzhishi.app.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class UpdateException(message: String) : Exception(message)
class InstallPermissionRequired : Exception("需要允许「微信公众号科研」安装未知应用")

data class LocalApkInfo(
    val fileName: String,
    val cachedFile: File,
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val sizeBytes: Long,
    val sha256: String,
    val decision: UpdateDecision,
)

/** 已通过 SHA-256 / 大小 / 包名 / 版本号 / 签名证书校验的安装包（SHA 复用下载时流式结果） */
data class VerifiedApk(
    val file: File,
    val sha256: String,
    val sizeBytes: Long,
)

/**
 * 本地升级管理器（不依赖公网服务器）：
 * 1) 局域网：从 http://<PC>:端口/version.json 检查更新 → 下载 APK → 大小上限/SHA-256/包名/版本号/签名证书校验 → 调起系统安装；
 * 2) 本地文件：选择手机里的 APK → 复制到应用缓存并计算 SHA-256 → 大小/包名/签名证书/版本校验 → 调起系统安装；
 * 安装统一通过 FileProvider + ACTION_VIEW，需声明 REQUEST_INSTALL_PACKAGES。
 * 安全约束：APK 上限 100 MB；安装前必须比对当前应用与目标 APK 的签名证书 SHA-256 指纹，
 * 异签 / 无签名 / 读取失败一律拒绝。
 */
class UpdateManager(context: Context) {
    private val appContext = context.applicationContext
    private val updatesDir: File
        get() = File(appContext.cacheDir, "updates").apply { if (!exists()) mkdirs() }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            // 禁止自动跟随重定向：改为逐跳校验必须与清单严格同源
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    fun currentVersionName(): String {
        return try {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "3.1.2"
        } catch (_: Exception) {
            "3.1.2"
        }
    }

    fun currentVersionCode(): Long {
        return try {
            val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
        } catch (_: Exception) {
            0L
        }
    }

    fun canRequestInstall(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appContext.packageManager.canRequestPackageInstalls()
            } else {
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    fun openInstallPermissionSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    suspend fun fetchManifest(rawBaseUrl: String): UpdateManifest = withContext(Dispatchers.IO) {
        val base = UpdatePolicy.normalizeBaseUrl(rawBaseUrl)
            ?: throw UpdateException("服务器地址无效，例如模拟器 http://10.0.2.2:8765 或 USB 真机 http://127.0.0.1:8765")
        val url = UpdatePolicy.manifestUrl(base) ?: throw UpdateException("服务器地址无效")
        val callClient = client.newBuilder().callTimeout(15, TimeUnit.SECONDS).build()
        val body = try {
            openSameOrigin(
                callClient = callClient,
                startUrl = url,
                originUrl = url,
                headers = mapOf(
                    "Accept" to "application/json",
                    "User-Agent" to "XinZhiShi/${currentVersionName()}",
                ),
            ).use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw UpdateException("检查更新失败：HTTP ${resp.code}")
                }
                text
            }
        } catch (e: UpdateException) {
            throw e
        } catch (e: Exception) {
            throw UpdateException("连接更新服务器失败，请检查地址与网络")
        }
        when (val parsed = UpdatePolicy.parseManifest(body)) {
            is UpdateManifestResult.Success -> parsed.manifest
            is UpdateManifestResult.Error -> throw UpdateException(parsed.message)
        }
    }

    /**
     * 下载 APK 并做多重校验：
     * 清单/响应大小上限（100MB）→ 下载流式计数上限 → 大小 → SHA-256 → 包名 → versionCode 与清单一致 → 签名证书比对；
     * 任一校验失败立即删除临时文件并抛出 UpdateException。返回文件与已流式计算的 SHA-256（不要求主线程重算）。
     */
    suspend fun downloadAndVerify(
        bound: BoundUpdateManifest,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): VerifiedApk = withContext(Dispatchers.IO) {
        val manifest = bound.manifest
        // 清单绑定到检查更新时的 URL：即便调用方仍持有旧清单，也绝不使用被编辑后的新地址
        val rawBaseUrl = UpdateManifestBindingPolicy.downloadBaseUrl(bound)
        if (manifest.apkSize > ApkInstallPolicy.MAX_APK_BYTES) {
            throw UpdateException("更新清单中的安装包超过 100 MB 上限，已拒绝")
        }
        val manifestUrl = UpdatePolicy.manifestUrl(rawBaseUrl)
            ?: throw UpdateException("更新服务器地址无效")
        val apkUrl = UpdatePolicy.resolveApkUrl(rawBaseUrl, manifest.apkUrl)
            ?: throw UpdateException("安装包地址与更新清单不同源或无效，已拒绝下载")
        val dir = updatesDir
        val target = File(dir, "update_${manifest.versionCode}.apk")
        val part = File(dir, "update_${manifest.versionCode}.apk.part")
        if (part.exists()) part.delete()
        if (target.exists()) target.delete()

        val digest = MessageDigest.getInstance("SHA-256")
        var downloaded = 0L
        try {
            val downloadClient = client.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
            openSameOrigin(
                callClient = downloadClient,
                startUrl = apkUrl,
                originUrl = manifestUrl,
                headers = mapOf("User-Agent" to "XinZhiShi/${currentVersionName()}"),
            ).use { resp ->
                if (!resp.isSuccessful) throw UpdateException("下载安装包失败：HTTP ${resp.code}")
                val body = resp.body ?: throw UpdateException("下载内容为空")
                val contentLength = body.contentLength()
                if (contentLength > ApkInstallPolicy.MAX_APK_BYTES) {
                    throw UpdateException("安装包超过 100 MB 上限，已拒绝下载")
                }
                val total = contentLength.takeIf { it > 0L } ?: manifest.apkSize
                body.byteStream().use { input ->
                    FileOutputStream(part).use { out ->
                        val buf = ByteArray(16 * 1024)
                        var lastReport = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            downloaded += n
                            if (downloaded > ApkInstallPolicy.MAX_APK_BYTES) {
                                throw UpdateException("安装包超过 100 MB 上限，已拒绝下载")
                            }
                            if (downloaded - lastReport >= 64 * 1024 || downloaded == total) {
                                lastReport = downloaded
                                onProgress(downloaded, total)
                            }
                        }
                        out.flush()
                    }
                }
            }
            onProgress(downloaded, downloaded)
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            ApkInstallPolicy.sizeErrorMessage(downloaded)?.let { throw UpdateException(it) }
            if (manifest.apkSize > 0L && downloaded != manifest.apkSize) {
                throw UpdateException("安装包大小校验失败（期望 ${manifest.apkSize} 字节，实际 $downloaded 字节）")
            }
            if (!UpdatePolicy.matchesSha256(manifest.apkSha256, actualSha)) {
                throw UpdateException("SHA-256 校验失败，已删除下载文件")
            }
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            val info = verifyArchiveOrThrow(target)
            if (info.versionCode != manifest.versionCode.toLong()) {
                throw UpdateException(
                    "安装包版本号与清单不一致（清单 ${manifest.versionCode}，实际 ${info.versionCode}）",
                )
            }
            VerifiedApk(target, actualSha, downloaded)
        } catch (e: Exception) {
            if (part.exists()) part.delete()
            if (target.exists()) target.delete()
            if (e is UpdateException) throw e
            throw UpdateException("下载安装包失败，请检查网络后重试")
        }
    }

    /**
     * 手动执行 GET 并逐跳校验重定向：每一跳的 Location 解析后必须与 originUrl 严格同源
     * （scheme + host + effective port 完全一致）；跨源重定向立即拒绝。
     */
    private fun openSameOrigin(
        callClient: OkHttpClient,
        startUrl: String,
        originUrl: String,
        headers: Map<String, String>,
        maxRedirects: Int = 3,
    ): Response {
        var current = startUrl
        var redirects = 0
        while (true) {
            val builder = Request.Builder().url(current).get()
            headers.forEach { (k, v) -> builder.header(k, v) }
            val resp = callClient.newCall(builder.build()).execute()
            if (resp.code in 300..399) {
                val location = resp.header("Location")
                resp.close()
                if (location.isNullOrBlank()) throw UpdateException("服务器返回重定向但缺少 Location")
                if (redirects >= maxRedirects) throw UpdateException("重定向次数过多，已拒绝")
                val next = UpdatePolicy.resolveSameOriginRedirect(current, originUrl, location)
                    ?: throw UpdateException("更新地址发生跨源重定向，已拒绝")
                current = next
                redirects += 1
                continue
            }
            return resp
        }
    }

    /**
     * 读取并复制用户选择的本地 APK 到应用缓存，计算 SHA-256 并解析版本信息。
     * 限制 100MB；仅接受包名为 com.xinzhishi.app 且签名证书与当前应用一致的 APK；
     * 其他文件直接拒绝并删除临时文件。
     */
    suspend fun inspectLocalApk(uri: Uri, displayName: String?): LocalApkInfo = withContext(Dispatchers.IO) {
        val dir = updatesDir
        // 清理之前的本地选择缓存
        dir.listFiles()?.filter { it.name.startsWith("local_") }?.forEach { runCatching { it.delete() } }
        val safeName = (displayName ?: "local.apk").substringAfterLast('/').take(64)
        val temp = File(dir, "local_${System.currentTimeMillis()}.apk")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            val input = appContext.contentResolver.openInputStream(uri)
                ?: throw UpdateException("无法读取所选文件")
            input.use { ins ->
                FileOutputStream(temp).use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > ApkInstallPolicy.MAX_APK_BYTES) {
                            throw UpdateException("安装包超过 100 MB 上限，已拒绝")
                        }
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                    }
                    out.flush()
                }
            }
            if (total <= 0L) throw UpdateException("所选文件为空")
            ApkInstallPolicy.sizeErrorMessage(total)?.let { throw UpdateException(it) }
            val info = verifyArchiveOrThrow(temp)
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            val decision = UpdatePolicy.compareVersions(currentVersionCode().toInt(), info.versionCode.toInt())
            LocalApkInfo(
                fileName = safeName,
                cachedFile = temp,
                packageName = info.packageName,
                versionCode = info.versionCode,
                versionName = info.versionName,
                sizeBytes = total,
                sha256 = sha,
                decision = decision,
            )
        } catch (e: Exception) {
            runCatching { temp.delete() }
            if (e is UpdateException) throw e
            throw UpdateException("读取本地安装包失败，请重试")
        }
    }

    /** 调起系统安装器（FileProvider + ACTION_VIEW + FLAG_GRANT_READ_URI_PERMISSION）；安装前再次强制验签 */
    fun installApk(file: File) {
        if (!file.exists() || file.length() <= 0L) throw UpdateException("安装包文件不存在")
        ApkInstallPolicy.sizeErrorMessage(file.length())?.let { throw UpdateException(it) }
        verifyArchiveOrThrow(file)
        if (!canRequestInstall()) throw InstallPermissionRequired()
        val uri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            appContext.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            throw UpdateException("未找到系统安装器")
        }
    }

    private data class ApkArchiveInfo(
        val packageName: String,
        val versionCode: Long,
        val versionName: String,
        val fingerprints: Set<String>?,
    )

    private fun signingFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

    /** 读取目标 APK 的包信息与签名证书 SHA-256 指纹；文件无效或读取失败返回 null */
    private fun readApkInfo(file: File): ApkArchiveInfo? {
        return try {
            val pm = appContext.packageManager
            val info = pm.getPackageArchiveInfo(file.absolutePath, signingFlags()) ?: return null
            val pkg = info.packageName ?: return null
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            ApkArchiveInfo(pkg, code, info.versionName ?: "", extractFingerprints(info))
        } catch (_: Exception) {
            null
        }
    }

    /** 读取当前已安装应用的签名证书 SHA-256 指纹；读取失败返回 null */
    private fun readInstalledFingerprints(): Set<String>? {
        return try {
            val info = appContext.packageManager.getPackageInfo(appContext.packageName, signingFlags())
            extractFingerprints(info)
        } catch (_: Exception) {
            null
        }
    }

    private fun extractFingerprints(info: PackageInfo): Set<String>? {
        return try {
            val sigs: List<Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signingInfo = info.signingInfo ?: return null
                val contents = signingInfo.apkContentsSigners
                if (contents != null && contents.isNotEmpty()) contents.toList() else signingInfo.signingCertificateHistory?.toList()
            } else {
                @Suppress("DEPRECATION")
                info.signatures?.toList()
            }
            if (sigs.isNullOrEmpty()) return emptySet()
            sigs.mapNotNull { sig ->
                sig?.toByteArray()?.let { UpdatePolicy.sha256Hex(it) }
            }.toSet()
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 安装前强制校验：大小上限 → 有效 APK → 包名一致 → 签名证书指纹与当前应用完全一致。
     * 任一不通过均抛出中文 UpdateException。
     */
    private fun verifyArchiveOrThrow(file: File): ApkArchiveInfo {
        val size = file.length()
        ApkInstallPolicy.sizeErrorMessage(size)?.let { throw UpdateException(it) }
        val archive = readApkInfo(file) ?: throw UpdateException("文件不是有效的 APK 安装包")
        if (archive.packageName != appContext.packageName) {
            throw UpdateException("不是「微信公众号科研」的安装包（包名 ${archive.packageName}）")
        }
        val currentFingerprints = readInstalledFingerprints()
        val verdict = ApkInstallPolicy.signatureVerdict(currentFingerprints, archive.fingerprints)
        ApkInstallPolicy.signatureErrorMessage(verdict)?.let { throw UpdateException(it) }
        return archive
    }
}

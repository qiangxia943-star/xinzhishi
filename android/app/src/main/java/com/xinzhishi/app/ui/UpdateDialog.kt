package com.xinzhishi.app.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xinzhishi.app.data.InstallPermissionRequired
import com.xinzhishi.app.data.BoundUpdateManifest
import com.xinzhishi.app.data.LocalApkInfo
import com.xinzhishi.app.data.MessageKind
import com.xinzhishi.app.data.UpdateDecision
import com.xinzhishi.app.data.UpdateManager
import com.xinzhishi.app.data.UpdateManifestBindingPolicy
import com.xinzhishi.app.data.UpdatePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 本地升级弹窗（无需公网服务器）：
 * 方式一：局域网 HTTP 投送 —— 输入 PC 脚本地址 → version.json 版本对比 → 下载 APK → SHA-256/大小/包名/版本校验 → 调起系统安装；
 * 方式二：选择手机本地 APK -> 复制到缓存 → 包名/版本/SHA-256 校验 → 调起系统安装。
 * 安装前如未授予「安装未知应用」权限，会给出明确提示并可跳转系统设置，回来自动刷新状态。
 */
@Composable
fun UpdateDialog(
    onDismiss: () -> Unit,
    onNotify: (String, MessageKind) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val manager = remember { UpdateManager(context) }
    val scope = rememberCoroutineScope()
    val currentName = remember { manager.currentVersionName() }
    val currentCode = remember { manager.currentVersionCode() }
    var canInstall by remember { mutableStateOf(manager.canRequestInstall()) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canInstall = manager.canRequestInstall()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // ---- 局域网更新状态 ----
    var serverUrl by rememberSaveable { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var updateError by remember { mutableStateOf<String?>(null) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    // 检查更新成功后的清单与检查时投送地址强绑定；编辑地址立即作废（含已下载/校验状态）
    var bound by remember { mutableStateOf<BoundUpdateManifest?>(null) }
    var progressText by remember { mutableStateOf("") }
    var downloadedFile by remember { mutableStateOf<File?>(null) }
    var verifiedSha by remember { mutableStateOf<String?>(null) }

    // ---- 本地 APK 状态 ----
    var localBusy by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    var localInfo by remember { mutableStateOf<LocalApkInfo?>(null) }
    var installMessage by remember { mutableStateOf<String?>(null) }
    var installError by remember { mutableStateOf<String?>(null) }

    fun tryInstall(file: File) {
        installError = null
        try {
            manager.installApk(file)
            installMessage = "已调起系统安装器，请按系统提示确认安装"
            canInstall = manager.canRequestInstall()
        } catch (_: InstallPermissionRequired) {
            canInstall = false
            installMessage = null
            installError = "请先允许「微信公众号科研」安装未知应用，再点击安装"
        } catch (e: Exception) {
            installMessage = null
            installError = e.message ?: "调起系统安装器失败"
        }
    }

    fun checkUpdate() {
        if (checking || downloading) return
        updateError = null
        updateStatus = null
        installError = null
        installMessage = null
        bound = null
        downloadedFile = null
        verifiedSha = null
        val base = UpdatePolicy.normalizeBaseUrl(serverUrl)
        if (base == null) {
            updateError = "服务器地址无效，例如模拟器 http://10.0.2.2:8765 或 USB 真机 http://127.0.0.1:8765"
            return
        }
        checking = true
        scope.launch {
            try {
                val m = manager.fetchManifest(base)
                serverUrl = base
                val b = UpdateManifestBindingPolicy.bindAfterCheck(base, m, currentCode.toInt())
                bound = b
                if (b == null) {
                    updateError = "服务器地址无效"
                    return@launch
                }
                val d = b.decision
                when (d) {
                    UpdateDecision.UPDATE_AVAILABLE ->
                        onNotify("发现新版本 v${m.versionName}（${m.versionCode}）", MessageKind.SUCCESS)
                    UpdateDecision.UP_TO_DATE ->
                        onNotify("当前已是最新版本", MessageKind.INFO)
                    UpdateDecision.OLDER ->
                        onNotify("服务器版本低于当前版本，不提供降级", MessageKind.WARNING)
                }
            } catch (e: Exception) {
                updateError = e.message ?: "检查更新失败"
            } finally {
                checking = false
            }
        }
    }

    fun downloadAndInstall() {
        val b = bound ?: return
        if (downloading) return
        downloading = true
        updateError = null
        updateStatus = null
        installError = null
        installMessage = null
        downloadedFile = null
        verifiedSha = null
        progressText = "正在连接服务器…"
        scope.launch {
            try {
                // 使用检查时绑定的地址与清单，绝不使用输入框当前值
                val verified = manager.downloadAndVerify(b) { downloaded, total ->
                    val text = if (total > 0L) {
                        val pct = (downloaded * 100 / total).coerceIn(0, 100)
                        "正在下载并校验：${UpdatePolicy.formatSize(downloaded)} / ${UpdatePolicy.formatSize(total)}（$pct%）"
                    } else {
                        "正在下载并校验：${UpdatePolicy.formatSize(downloaded)}"
                    }
                    scope.launch(Dispatchers.Main.immediate) { progressText = text }
                }
                progressText = ""
                downloadedFile = verified.file
                // 复用下载阶段在 IO 线程流式计算的 SHA-256，避免主线程 readBytes 重算整包
                verifiedSha = verified.sha256
                updateStatus = "SHA-256 校验通过 · ${UpdatePolicy.formatSize(verified.sizeBytes)} · 包名、版本号与签名一致"
                onNotify("安装包校验通过", MessageKind.SUCCESS)
                canInstall = manager.canRequestInstall()
                if (canInstall) {
                    tryInstall(verified.file)
                } else {
                    installMessage = "安装包已校验通过，请先允许安装未知应用后再点击安装"
                }
            } catch (e: Exception) {
                progressText = ""
                updateError = e.message ?: "下载或校验失败"
            } finally {
                downloading = false
            }
        }
    }

    val localLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            localBusy = true
            localError = null
            localInfo = null
            installError = null
            installMessage = null
            scope.launch {
                try {
                    val name = queryDisplayName(context, uri)
                    val info = withContext(Dispatchers.IO) { manager.inspectLocalApk(uri, name) }
                    localInfo = info
                    if (info.decision == UpdateDecision.OLDER) {
                        onNotify("所选 APK 版本低于当前版本，已拒绝降级", MessageKind.WARNING)
                    }
                } catch (e: Exception) {
                    localError = e.message ?: "读取本地安装包失败"
                } finally {
                    localBusy = false
                }
            }
        }
    }

    AppDialog(
        onDismissRequest = onDismiss,
        title = "本地升级",
        content = {
            val dialogScroll = rememberScrollState()
            // 错误/校验结果出现时自动滚动到可见位置，避免提示被弹窗视口截断
            LaunchedEffect(updateError, updateStatus, localError, installError, verifiedSha, localInfo?.fileName) {
                val shouldReveal = !updateError.isNullOrBlank() || !updateStatus.isNullOrBlank() ||
                    !localError.isNullOrBlank() || !installError.isNullOrBlank() || verifiedSha != null
                if (shouldReveal) {
                    delay(120)
                    dialogScroll.animateScrollTo(dialogScroll.maxValue)
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(dialogScroll),
            ) {
                // 当前版本
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.sm))
                        .background(AppColors.Surface2)
                        .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.sm))
                        .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("当前版本", color = AppColors.TextSecondary, style = AppText.Meta, modifier = Modifier.weight(1f))
                    Text("v$currentName（$currentCode）", color = AppColors.Accent, style = AppText.MetaTabular, fontWeight = FontWeight.W600)
                }
                Spacer(Modifier.height(12.dp))

                // 权限状态
                if (!canInstall) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Radius.sm))
                            .background(AppColors.Warning.copy(alpha = 0.12f))
                            .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.sm))
                            .padding(Spacing.md),
                    ) {
                        Text(
                            text = "尚未允许「微信公众号科研」安装未知应用。校验通过后系统需要此权限才能调起安装器。",
                            color = AppColors.TextSecondary,
                            style = AppText.Meta,
                        )
                        Spacer(Modifier.height(Spacing.sm))
                        AppButton(
                            label = "去允许安装未知应用",
                            onClick = { manager.openInstallPermissionSettings() },
                            primary = false,
                            tint = AppColors.Warning,
                            height = Sizes.minTouch,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }

                // ---- 方式一：局域网 ----
                Text("方式一 · 局域网投送", color = AppColors.TextPrimary, style = AppText.BodyStrong)
                Spacer(Modifier.height(Spacing.xs))
                Text(
                    text = "模拟器：电脑运行 scripts\\serve_update.ps1（默认仅监听 127.0.0.1），地址填 http://10.0.2.2:8765；USB 真机：先 adb reverse tcp:8765 tcp:8765，再填 http://127.0.0.1:8765；无线传包请用下方「方式二」选择本地 APK。",
                    color = AppColors.Gray400,
                    style = AppText.Meta,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { newValue ->
                        serverUrl = newValue
                        updateError = null
                        // 手动编辑投送地址：旧清单立即作废，清空已下载与校验状态，避免旧清单绑定到新地址
                        if (bound != null && !UpdateManifestBindingPolicy.remainsValid(bound, newValue)) {
                            bound = null
                            downloadedFile = null
                            verifiedSha = null
                            updateStatus = null
                            progressText = ""
                            installMessage = null
                            installError = null
                        }
                    },
                    enabled = !checking && !downloading,
                    label = { Text("PC 投送地址") },
                    placeholder = { Text("http://10.0.2.2:8765", style = AppText.Body) },
                    singleLine = true,
                    isError = updateError != null && bound == null,
                    shape = RoundedCornerShape(Radius.control),
                    colors = appTextFieldColors(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                AppButton(
                    label = if (checking) "正在检查更新…" else "检查更新",
                    onClick = { checkUpdate() },
                    primary = false,
                    tint = AppColors.PrimaryLight,
                    icon = AppIcons.Cloud,
                    loading = checking,
                    enabled = !checking && !downloading,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (updateError != null && bound == null) {
                    Spacer(Modifier.height(6.dp))
                    Text(updateError.orEmpty(), color = AppColors.Error, style = AppText.Meta)
                }

                bound?.let { b ->
                    val m = b.manifest
                    Spacer(Modifier.height(Spacing.sm))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Radius.sm))
                            .background(AppColors.Surface2)
                            .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.sm))
                            .padding(Spacing.md),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "v${m.versionName}（${m.versionCode}）",
                                color = AppColors.TextPrimary,
                                style = AppText.BodyStrong,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val (badgeText, badgeColor) = when (b.decision) {
                                UpdateDecision.UPDATE_AVAILABLE -> "发现新版本" to AppColors.Accent
                                UpdateDecision.UP_TO_DATE -> "已是最新" to AppColors.Success
                                UpdateDecision.OLDER -> "版本较旧" to AppColors.Warning
                            }
                            Text(
                                text = badgeText,
                                color = badgeColor,
                                style = AppText.Badge,
                                fontWeight = FontWeight.W500,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(Radius.xs))
                                    .background(badgeColor.copy(alpha = 0.12f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "大小 ${UpdatePolicy.formatSize(m.apkSize)} · 文件 ${m.apkUrl}",
                            color = AppColors.TextSecondary,
                            style = AppText.Meta,
                        )
                        Spacer(Modifier.height(Spacing.xs))
                        Text(
                            text = "SHA-256：${m.apkSha256}",
                            color = AppColors.TextMuted,
                            style = AppText.MetaTabular,
                            lineHeight = 16.sp,
                        )
                        if (m.changelog.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "更新内容：${m.changelog}",
                                color = AppColors.TextSecondary,
                                style = AppText.Meta,
                            )
                        }
                        Spacer(Modifier.height(Spacing.sm))
                        when (b.decision) {
                            UpdateDecision.UPDATE_AVAILABLE -> {
                                AppButton(
                                    label = if (downloading) "下载并校验中…" else "下载并安装（SHA-256 校验）",
                                    onClick = { downloadAndInstall() },
                                    primary = true,
                                    icon = AppIcons.Download,
                                    loading = downloading,
                                    enabled = !downloading && !checking,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            UpdateDecision.UP_TO_DATE -> {
                                Text(
                                    text = "当前已是最新版本，无需升级。",
                                    color = AppColors.Success,
                                    style = AppText.Meta,
                                )
                                Spacer(Modifier.height(6.dp))
                                AppButton(
                                    label = if (downloading) "下载并校验中…" else "重新下载并校验安装",
                                    onClick = { downloadAndInstall() },
                                    primary = false,
                                    tint = AppColors.PrimaryLight,
                                    icon = AppIcons.Download,
                                    loading = downloading,
                                    enabled = !downloading && !checking,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            UpdateDecision.OLDER -> {
                                Text(
                                    text = "服务器版本低于当前版本，已拒绝降级。",
                                    color = AppColors.Warning,
                                    style = AppText.Meta,
                                )
                            }
                        }
                        if (downloading && progressText.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(progressText, color = AppColors.Accent, style = AppText.Meta)
                        }
                        if (updateError != null) {
                            Spacer(Modifier.height(6.dp))
                            Text(updateError.orEmpty(), color = AppColors.Error, style = AppText.Meta)
                        }
                        if (updateStatus != null) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = updateStatus.orEmpty(),
                                color = AppColors.Success,
                                style = AppText.Meta,
                                fontWeight = FontWeight.W600,
                            )
                        }
                        if (verifiedSha != null && downloadedFile != null) {
                            Spacer(Modifier.height(Spacing.xs))
                            Text(
                                text = "实际 SHA-256：$verifiedSha",
                                color = AppColors.TextMuted,
                                style = AppText.MetaTabular,
                                lineHeight = 16.sp,
                            )
                            Spacer(Modifier.height(8.dp))
                            AppButton(
                                label = "安装已校验的 APK",
                                onClick = { downloadedFile?.let { tryInstall(it) } },
                                primary = true,
                                icon = AppIcons.Download,
                                enabled = canInstall && !downloading,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (!canInstall) {
                                Spacer(Modifier.height(Spacing.xs))
                                Text(
                                    "请先点击上方「去允许安装未知应用」后再安装",
                                    color = AppColors.Warning,
                                    style = AppText.Meta,
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(Spacing.md))
                HairlineDivider()
                Spacer(Modifier.height(12.dp))

                // ---- 方式二：本地 APK ----
                Text("方式二 · 选择手机本地 APK", color = AppColors.TextPrimary, style = AppText.BodyStrong)
                Spacer(Modifier.height(Spacing.xs))
                Text(
                    text = "从下载目录或文件管理器选择微信公众号科研 APK，自动校验包名、版本号并计算 SHA-256。",
                    color = AppColors.Gray400,
                    style = AppText.Meta,
                )
                Spacer(Modifier.height(8.dp))
                AppButton(
                    label = if (localBusy) "正在校验安装包…" else "选择本地 APK",
                    onClick = {
                        localError = null
                        localLauncher.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
                    },
                    primary = false,
                    icon = AppIcons.FolderOpen,
                    tint = AppColors.PrimaryLight,
                    loading = localBusy,
                    enabled = !localBusy && !downloading,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (localError != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(localError.orEmpty(), color = AppColors.Error, style = AppText.Meta)
                }
                localInfo?.let { info ->
                    Spacer(Modifier.height(Spacing.sm))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Radius.sm))
                            .background(AppColors.Surface2)
                            .border(1.dp, AppColors.Hairline, RoundedCornerShape(Radius.sm))
                            .padding(Spacing.md),
                    ) {
                        Text(
                            text = info.fileName,
                            color = AppColors.TextPrimary,
                            style = AppText.BodyStrong,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(Spacing.xs))
                        Text(
                            text = "版本 v${info.versionName}（${info.versionCode}） · ${UpdatePolicy.formatSize(info.sizeBytes)} · ${info.packageName} · 签名与当前应用一致",
                            color = AppColors.TextSecondary,
                            style = AppText.Meta,
                        )
                        Spacer(Modifier.height(4.dp))
                        when (info.decision) {
                            UpdateDecision.UPDATE_AVAILABLE -> Text(
                                "高于当前版本，可升级",
                                color = AppColors.Accent,
                                style = AppText.Meta,
                                fontWeight = FontWeight.W600,
                            )
                            UpdateDecision.UP_TO_DATE -> Text(
                                "与当前版本相同，可重新安装",
                                color = AppColors.Success,
                                style = AppText.Meta,
                                fontWeight = FontWeight.W600,
                            )
                            UpdateDecision.OLDER -> Text(
                                "版本低于当前版本，已拒绝降级安装",
                                color = AppColors.Warning,
                                style = AppText.Meta,
                                fontWeight = FontWeight.W600,
                            )
                        }
                        Spacer(Modifier.height(Spacing.xs))
                        Text(
                            text = "SHA-256：${info.sha256}",
                            color = AppColors.TextMuted,
                            style = AppText.MetaTabular,
                            lineHeight = 16.sp,
                        )
                        if (info.decision != UpdateDecision.OLDER) {
                            Spacer(Modifier.height(9.dp))
                            AppButton(
                                label = "安装此 APK",
                                onClick = { tryInstall(info.cachedFile) },
                                primary = true,
                                icon = AppIcons.Download,
                                enabled = canInstall && !localBusy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (!canInstall) {
                                Spacer(Modifier.height(Spacing.xs))
                                Text(
                                    "请先点击上方「去允许安装未知应用」后再安装",
                                    color = AppColors.Warning,
                                    style = AppText.Meta,
                                )
                            }
                        }
                    }
                }

                if (installError != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(installError.orEmpty(), color = AppColors.Error, style = AppText.Meta)
                }
                if (installMessage != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = installMessage.orEmpty(),
                        color = AppColors.Accent,
                        style = AppText.Meta,
                        fontWeight = FontWeight.W600,
                    )
                }
                Spacer(Modifier.height(6.dp))
            }
        },
        footer = {
            DialogTextButton("关闭", onClick = onDismiss)
        },
    )
}

private fun queryDisplayName(context: Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Exception) {
        null
    } ?: uri.lastPathSegment
}

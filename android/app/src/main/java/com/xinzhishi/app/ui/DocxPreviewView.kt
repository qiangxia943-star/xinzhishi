package com.xinzhishi.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.print.PrintManager
import android.util.Log
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.xinzhishi.app.ProgressWebView
import com.xinzhishi.app.data.DocxHtmlRenderer
import com.xinzhishi.app.data.DocxReader
import com.xinzhishi.app.data.DocxRichHtmlRenderer
import com.xinzhishi.app.data.ExportManager
import com.xinzhishi.app.data.SafeNetworkPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File

private const val ORIGIN = "https://appassets.xinzhishi.local"
private const val TAG = "DocxPreview"
private const val SIMPLE = "已切换为简化版式"
private enum class Engine { PAGED, RICH, TEXT }

private class ViewerClient(
    private val context: Context,
    private val file: File,
    private val html: ByteArray?,
    private val onLink: (Uri) -> Unit,
    private val ready: () -> Unit,
    private val fail: (String) -> Unit,
) : WebViewClient() {
    private fun blocked(): WebResourceResponse {
        Log.i(TAG, "Blocked non-viewer request (403)")
        return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
        val uri = request.url
        if (request.method != "GET" || uri.scheme != "https" || uri.encodedAuthority != "appassets.xinzhishi.local") {
            return blocked()
        }
        val path = uri.encodedPath ?: return blocked()
        val headers = mapOf("Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff")
        return try {
            when {
                path == "/assets/viewer.html" && html != null ->
                    WebResourceResponse("text/html", "utf-8", 200, "OK", headers, html.inputStream())
                html != null -> blocked()
                path == "/doc/current.docx" -> {
                    Log.i(TAG, "Offline GET /doc/current.docx")
                    WebResourceResponse("application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        null, 200, "OK", headers, file.inputStream())
                }
                path in setOf("/assets/viewer.html", "/assets/jszip.min.js", "/assets/docx-preview.min.js", "/assets/viewer.js") -> {
                    val mime = if (path.endsWith(".js")) "application/javascript" else "text/html"
                    val stream = context.assets.open("docx_viewer/" + path.substringAfterLast('/'))
                    WebResourceResponse(mime, "utf-8", 200, "OK", headers, stream)
                }
                else -> blocked()
            }
        } catch (_: Exception) {
            blocked()
        }
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val uri = request.url
        if (request.isForMainFrame && uri.host != "appassets.xinzhishi.local" && SafeNetworkPolicy.isAllowedUrl(uri.toString())) {
            onLink(uri)
        }
        return true
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (html != null && url.startsWith("$ORIGIN/assets/viewer.html")) ready()
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        (view.parent as? ViewGroup)?.removeView(view)
        fail("版式进程已退出")
        return true
    }
}

@Composable
@SuppressLint("SetJavaScriptEnabled")
@Suppress("DEPRECATION")
fun DocxPreviewView(
    file: File,
    isDark: Boolean,
    onProgress: (Int) -> Unit,
    onFallback: (reason: String) -> Unit,
    modifier: Modifier = Modifier,
    initialPercent: Int = 0,
    scrollToTopTick: Int = 0,
    printTick: Int = 0,
    fallbackTitle: String = "",
    onStatusChange: (statusText: String?) -> Unit = {},
) {
    val context = LocalContext.current
    val report by rememberUpdatedState(onProgress)
    val fallback by rememberUpdatedState(onFallback)
    val status by rememberUpdatedState(onStatusChange)
    var percent by remember(file) { mutableIntStateOf(initialPercent.coerceIn(0, 100)) }
    var lastTop by remember(file) { mutableIntStateOf(scrollToTopTick) }
    var lastPrint by remember(file) { mutableIntStateOf(printTick) }
    var link by remember(file) { mutableStateOf<Uri?>(null) }
    var engine by remember(file) { mutableStateOf(Engine.PAGED) }
    var error by remember(file) { mutableStateOf<String?>(null) }
    key(file, engine, isDark) {
        val current = engine
        var prepared by remember { mutableStateOf(false) }
        var html by remember { mutableStateOf<ByteArray?>(null) }
        var web by remember { mutableStateOf<ProgressWebView?>(null) }
        var ready by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }

        fun fail(reason: String) {
            if (failed || current != engine) return
            failed = true
            when (current) {
                Engine.PAGED -> {
                    engine = Engine.RICH
                    fallback(reason)
                    status(SIMPLE)
                }
                Engine.RICH -> {
                    engine = Engine.TEXT
                    status("已切换为纯文本")
                }
                Engine.TEXT -> {
                    error = "无法显示该文档"
                    status(null)
                }
            }
        }

        LaunchedEffect(Unit) {
            if (current == Engine.PAGED) status(null)
            try {
                html = withContext(Dispatchers.IO) {
                    when (current) {
                        Engine.PAGED -> {
                            DocxReader.validateZipAndXmlSafely(file)
                            null
                        }
                        Engine.RICH -> DocxRichHtmlRenderer.render(file, isDark).toByteArray()
                        Engine.TEXT -> DocxHtmlRenderer.render(DocxReader.parseFile(file), fallbackTitle, isDark).toByteArray()
                    }
                }
                prepared = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: OutOfMemoryError) {
                fail("文档占用内存过大")
            } catch (e: Exception) {
                if (current == Engine.PAGED) {
                    val message = "文件损坏：" + (e.message ?: "无法读取 Word 文档")
                    error = message
                    fallback(message)
                } else fail("简化版式加载失败")
            }
        }
        LaunchedEffect(web, ready) {
            val view = web ?: return@LaunchedEffect
            if (!ready) {
                delay(8_000)
                if (!ready) fail("版式加载超时")
                return@LaunchedEffect
            }
            // Wait for Chromium's layout to reach the native scroll APIs before arming callbacks.
            for (attempt in 1..60) {
                if (view.height > 0 && view.verticalScrollRange() > view.verticalScrollExtent()) break
                delay(16)
            }
            val range = (view.verticalScrollRange() - view.verticalScrollExtent()).coerceAtLeast(0)
            view.scrollTo(0, (range * percent.toLong() / 100).toInt())
            view.onScrollProgress = { value ->
                percent = value.coerceIn(0, 100)
                report(percent)
            }
            if (range > 0) view.reportProgress(view.scrollY)
        }
        LaunchedEffect(scrollToTopTick) {
            if (lastTop != scrollToTopTick) {
                lastTop = scrollToTopTick
                percent = 0
                web?.scrollTo(0, 0)
                report(0)
            }
        }
        LaunchedEffect(printTick, ready) {
            val view = web ?: return@LaunchedEffect
            if (ready && lastPrint != printTick) {
                lastPrint = printTick
                val name = fallbackTitle.ifBlank { file.nameWithoutExtension }
                runCatching {
                    val manager = context.getSystemService(PrintManager::class.java)
                    manager.print(name, view.createPrintDocumentAdapter(name), null)
                }.onFailure { status("系统打印暂不可用") }
            }
        }
        when {
            error != null -> Box(modifier, contentAlignment = Alignment.Center) { Text(error.orEmpty()) }
            !prepared -> Box(modifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> AndroidView(
                modifier = modifier,
                factory = { ctx ->
                    ProgressWebView(ctx).apply {
                        web = this
                        setBackgroundColor(if (isDark) 0xff101625.toInt() else 0xffedf0f4.toInt())
                        settings.apply {
                            allowFileAccess = false
                            allowContentAccess = false
                            allowFileAccessFromFileURLs = false
                            allowUniversalAccessFromFileURLs = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            javaScriptEnabled = current == Engine.PAGED
                            javaScriptCanOpenWindowsAutomatically = false
                            cacheMode = WebSettings.LOAD_NO_CACHE
                            builtInZoomControls = true
                            displayZoomControls = false
                            setSupportZoom(true)
                            if (android.os.Build.VERSION.SDK_INT >= 33) isAlgorithmicDarkeningAllowed = false
                        }
                        webViewClient = ViewerClient(ctx, file, html, { link = it }, { ready = true }, ::fail)
                        webChromeClient = object : WebChromeClient() {
                            override fun onReceivedTitle(view: WebView, title: String?) {
                                if (current != Engine.PAGED || view !== web || failed) return
                                when {
                                    title?.startsWith("DOCX_READY:") == true -> {
                                        val pages = title.substringAfter(':').toIntOrNull() ?: return
                                        Log.i(TAG, "DOCX_READY:$pages (offline)")
                                        status("$pages 页")
                                        ready = true
                                    }
                                    title?.startsWith("DOCX_ERROR:") == true -> fail("原版式加载失败")
                                }
                            }
                        }
                        val theme = if (isDark) "dark" else "light"
                        loadUrl("$ORIGIN/assets/viewer.html?theme=$theme")
                    }
                },
                onRelease = { view ->
                    web = null
                    view.onScrollProgress = null
                    view.destroy()
                },
            )
        }
    }
    link?.let { uri ->
        AlertDialog(
            onDismissRequest = { link = null },
            title = { Text("在浏览器中打开外部链接？") },
            text = { Text(uri.toString().take(360)) },
            confirmButton = {
                TextButton(onClick = {
                    link = null
                    runCatching {
                        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
                        val launch = ExportManager.externalViewer(context, intent, "选择外部浏览器")
                        if (launch == null) status("没有可用的外部浏览器") else context.startActivity(launch)
                    }.onFailure { status("没有可用的外部浏览器") }
                }) { Text("打开") }
            },
            dismissButton = { TextButton(onClick = { link = null }) { Text("取消") } },
        )
    }
}

package com.xinzhishi.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.xinzhishi.app.data.AnnotationAnchor
import com.xinzhishi.app.data.AnnotationUpdateResult
import com.xinzhishi.app.data.ActionModeTakeoverPolicy
import com.xinzhishi.app.data.Article
import com.xinzhishi.app.data.ArticleAnnotation
import com.xinzhishi.app.data.ArticleRepository
import com.xinzhishi.app.data.ArticleSnapshot
import com.xinzhishi.app.data.ArticleSnapshotSanitizer
import com.xinzhishi.app.data.ArticleSnapshotStore
import com.xinzhishi.app.data.SnapshotRetentionPolicy
import com.xinzhishi.app.data.ExportAnnotationStatus
import com.xinzhishi.app.data.ExportResolutionPolicy
import com.xinzhishi.app.data.HighlightAnchorEngine
import com.xinzhishi.app.data.HighlightAnchorEngine.AnchorResult
import com.xinzhishi.app.data.HighlightColor
import com.xinzhishi.app.data.HighlightJsPolicy
import com.xinzhishi.app.data.HighlightWriteGate
import com.xinzhishi.app.data.HtmlSafety
import com.xinzhishi.app.data.ImageGalleryPolicy
import com.xinzhishi.app.data.ItemType
import com.xinzhishi.app.data.ProgressSaveDecision
import com.xinzhishi.app.data.ReaderChromeCollapsePolicy
import com.xinzhishi.app.data.ReadingProgressPolicy
import com.xinzhishi.app.data.ReadingProgressThrottle
import com.xinzhishi.app.data.ReadingProgressUrlPolicy
import com.xinzhishi.app.data.ReaderThemePolicy
import com.xinzhishi.app.data.ViewModeStore
import com.xinzhishi.app.ui.AnnotationEditorSheet
import com.xinzhishi.app.ui.AmbientBackground
import com.xinzhishi.app.ui.AppButton
import com.xinzhishi.app.ui.AppColors
import com.xinzhishi.app.ui.AppIcons
import com.xinzhishi.app.ui.AppLoadingState
import com.xinzhishi.app.ui.AppText
import com.xinzhishi.app.ui.AppTheme
import com.xinzhishi.app.ui.DateFormats
import com.xinzhishi.app.ui.ExportSheet
import com.xinzhishi.app.ui.HairlineDivider
import com.xinzhishi.app.ui.HighlightCreatedBar
import com.xinzhishi.app.ui.HighlightDetailSheet
import com.xinzhishi.app.ui.HighlightListSheet
import com.xinzhishi.app.ui.HighlightSelectionBar
import com.xinzhishi.app.ui.Motion
import com.xinzhishi.app.ui.Radius
import com.xinzhishi.app.ui.ReaderMenuItem
import com.xinzhishi.app.ui.ReadingAidSheet
import com.xinzhishi.app.ui.ReadingProgressBar
import com.xinzhishi.app.ui.SharedReaderTopBar
import com.xinzhishi.app.ui.Sizes
import com.xinzhishi.app.ui.Spacing
import com.xinzhishi.app.ui.XinZhiShiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

/**
 * 带滚动进度上报的 WebView：通过 onScrollChanged 把 0..100% 阅读进度回调给阅读页，
 * 不需要注入 JS 桥（不向远程页面暴露任何原生接口）。
 */
internal class ProgressWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : WebView(context, attrs) {
    var onScrollProgress: ((Int) -> Unit)? = null
    /** 顶部应用栏/标题卡折叠判定用（scrollY, oldScrollY） */
    var onScrollChangedForChrome: ((Int, Int) -> Unit)? = null
    var beforeConfigurationChange: (() -> Unit)? = null
    /** OEM 降级：系统 ActionMode 保留「高亮 / 批注 / 复制」三项时回调原生动作 */
    var onFallbackAction: ((String) -> Unit)? = null
    /** 仅当当前页面确实由本应用接管选区（已入库图文正文就绪）时才清空系统菜单；否则保留系统复制/取消 */
    var canHostSelectionMenu: (() -> Boolean)? = null
    var activeActionMode: ActionMode? = null
    private var hostedCreatedAt = 0L
    private var hostedFinishing = false
    private var fallbackMenuMode = false
    /** 每个导航页只注入一次基础脚本，避免 onPageCommitVisible/onPageFinished 重复注入占用首屏。 */
    var zoomInjectedNav: Int = -1
    var themeInjectedNav: Int = -1
    var themeInjectedDark: Boolean? = null
    var hlEngineNav: Int = -1

    private inner class HostedActionModeCallback(
        private val delegate: ActionMode.Callback?,
    ) : ActionMode.Callback2() {
        private fun populateFallback(menu: Menu) {
            menu.clear()
            menu.add(Menu.NONE, FALLBACK_MENU_HIGHLIGHT, 0, "高亮")
            menu.add(Menu.NONE, FALLBACK_MENU_NOTE, 1, "批注")
            menu.add(Menu.NONE, FALLBACK_MENU_COPY, 2, "复制")
        }

        private fun takeover(): Boolean = canHostSelectionMenu?.invoke() == true

        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            activeActionMode = mode
            hostedCreatedAt = SystemClock.elapsedRealtime()
            hostedFinishing = false
            delegate?.onCreateActionMode(mode, menu)
            if (ActionModeTakeoverPolicy.shouldClearSystemMenu(takeover())) {
                if (ActionModeTakeoverPolicy.shouldShowFallbackOnCreate(fallbackMenuMode, takeover())) {
                    populateFallback(menu)
                } else {
                    menu.clear()
                }
            }
            return true
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            delegate?.onPrepareActionMode(mode, menu)
            if (ActionModeTakeoverPolicy.shouldClearSystemMenu(takeover())) {
                if (ActionModeTakeoverPolicy.shouldShowFallbackOnCreate(fallbackMenuMode, takeover())) {
                    populateFallback(menu)
                } else {
                    menu.clear()
                }
            }
            return true
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            if (fallbackMenuMode) {
                val action = when (item.itemId) {
                    FALLBACK_MENU_HIGHLIGHT -> "highlight"
                    FALLBACK_MENU_NOTE -> "note"
                    FALLBACK_MENU_COPY -> "copy"
                    else -> null
                }
                if (action != null) {
                    onFallbackAction?.invoke(action)
                    hostedFinishing = true
                    mode.finish()
                    return true
                }
            }
            return delegate?.onActionItemClicked(mode, item) ?: false
        }

        override fun onDestroyActionMode(mode: ActionMode) {
            if (activeActionMode === mode) activeActionMode = null
            val elapsed = SystemClock.elapsedRealtime() - hostedCreatedAt
            fallbackMenuMode = ActionModeTakeoverPolicy.shouldArmFallbackAfterDestroy(
                hostedFinishing = hostedFinishing,
                canHostSelection = takeover(),
                elapsedMs = elapsed,
            )
            hostedFinishing = false
            try {
                delegate?.onDestroyActionMode(mode)
            } catch (_: Exception) {
            }
        }

        override fun onGetContentRect(mode: ActionMode?, view: View?, outRect: Rect?) {
            val d = delegate
            if (d is ActionMode.Callback2) d.onGetContentRect(mode, view, outRect)
            else super.onGetContentRect(mode, view, outRect)
        }
    }

    override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? {
        val wrapped = if (callback is HostedActionModeCallback) callback else HostedActionModeCallback(callback)
        return super.startActionMode(wrapped, type)
    }

    @Deprecated("Deprecated in Java")
    override fun startActionMode(callback: ActionMode.Callback?): ActionMode? {
        val wrapped = if (callback is HostedActionModeCallback) callback else HostedActionModeCallback(callback)
        return super.startActionMode(wrapped)
    }

    fun finishHostedActionMode() {
        val mode = activeActionMode ?: return
        hostedFinishing = true
        try {
            mode.finish()
        } catch (_: Exception) {
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        beforeConfigurationChange?.invoke()
        super.onConfigurationChanged(newConfig)
    }

    /** 供本地 HTML 阅读页（Word）在不启用 JavaScript 的情况下读取滚动范围 */
    fun verticalScrollRange(): Int = computeVerticalScrollRange()

    fun verticalScrollExtent(): Int = computeVerticalScrollExtent()

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        onScrollChangedForChrome?.invoke(t, oldt)
        reportProgress(t)
    }

    fun reportProgress(scrollY: Int) {
        val range = computeVerticalScrollRange()
        val extent = computeVerticalScrollExtent()
        var percent = ReadingProgressPolicy.percentFromScroll(scrollY, range, extent)
        if (percent <= 0 && scrollY > 0 && contentHeight > 0) {
            // 个别机型/缩放级别下 computeVerticalScrollRange 与内容高度有偏差，用 contentHeight 兜底
            @Suppress("DEPRECATION")
            val contentPx = (contentHeight * scale).toInt()
            percent = ReadingProgressPolicy.percentFromScroll(scrollY, contentPx, height)
        }
        onScrollProgress?.invoke(percent)
    }
}

private const val FALLBACK_MENU_HIGHLIGHT = 0x6801
private const val FALLBACK_MENU_NOTE = 0x6802
private const val FALLBACK_MENU_COPY = 0x6803

// WebView 根据宿主的 isLightTheme 向网站报告 prefers-color-scheme，网站自行决定配色。
private fun webTheme(dark: Boolean) = if (dark) {
    android.R.style.Theme_Material_NoActionBar
} else {
    android.R.style.Theme_Material_Light_NoActionBar
}

private class ReaderWebContext(context: Context, private var dark: Boolean) :
    ContextThemeWrapper(context, webTheme(dark)) {
    fun updateTheme(view: WebView, isDark: Boolean) {
        if (dark == isDark) return
        dark = isDark
        setTheme(webTheme(isDark))
        view.dispatchConfigurationChanged(Configuration(resources.configuration))
    }
}

private const val IMAGE_ZOOM_LOG_TAG = "XinZhiShiImageZoom"

/**
 * 注入文章的图片点击拦截脚本（仅向页面暴露一个只接收图片 URL 列表的 JS 接口）：
 * - 在 window 捕获阶段监听 click，先于公众号页面自身处理器；命中正文 <img> 时阻止默认跳转/预览并交给原生；
 * - 优先取 data-src / data-original 等懒加载属性（公众号真实图片地址），其次 currentSrc / src；
 * - 只收集正文内容容器（#js_content / .rich_media_content / article / body）内、可见且尺寸 ≥60px 的图片，
 *   排除表情、头像、PC 二维码等 UI 小图；点击时实时收集，兼容懒加载与动态追加内容。
 */
private const val IMAGE_ZOOM_JS = """
(function () {
  if (window.__xzsImageZoomReady) return 'ready';
  window.__xzsImageZoomReady = true;
  function resolveUrl(raw) {
    if (!raw) return '';
    var u = String(raw).trim();
    if (!u) return '';
    if (/^(data|blob|javascript|about|file):/i.test(u)) return '';
    try { u = new URL(u, document.baseURI || location.href).href; } catch (e) { return ''; }
    if (!/^https?:\/\//i.test(u)) return '';
    return u;
  }
  function pickUrl(img) {
    var attrs = ['data-src', 'data-original', 'data-lazy-src', 'data-actualsrc'];
    for (var i = 0; i < attrs.length; i++) {
      var a = resolveUrl(img.getAttribute(attrs[i]));
      if (a) return a;
    }
    var c = resolveUrl(img.currentSrc);
    if (c) return c;
    return resolveUrl(img.getAttribute('src'));
  }
  function contentRoot() {
    return document.querySelector('#js_content') ||
      document.querySelector('.rich_media_content') ||
      document.querySelector('article') ||
      document.body;
  }
  function classText(img) {
    var cls = img.className;
    if (cls && typeof cls === 'object' && cls.baseVal) cls = cls.baseVal;
    return ' ' + String(cls || '') + ' ';
  }
  function isGalleryImage(img) {
    if (!img || img.tagName !== 'IMG') return false;
    var cls = classText(img);
    if (/(^|[\s_-])(emoji|emotion|avatar|icon_emotion|qrcode_pc|jump_author|jump_wx)/i.test(cls)) return false;
    if (!pickUrl(img)) return false;
    var rect = null;
    try { rect = img.getBoundingClientRect(); } catch (e) { rect = null; }
    if (!rect || rect.width < 2 || rect.height < 2) return false;
    var big = Math.max(img.naturalWidth || 0, img.naturalHeight || 0, rect.width, rect.height);
    return big >= 60;
  }
  function collect() {
    var root = contentRoot();
    if (!root) return [];
    var all = root.querySelectorAll('img');
    var out = [];
    for (var i = 0; i < all.length; i++) {
      if (isGalleryImage(all[i])) out.push(all[i]);
    }
    return out;
  }
  function onImageClick(ev) {
    try {
      var activeSel = window.getSelection ? window.getSelection() : null;
      if (activeSel && activeSel.rangeCount > 0 && !activeSel.isCollapsed && /\S/.test(String(activeSel))) return;
    } catch (e) {}
    var t = ev.target;
    if (!t || t.nodeType !== 1) return;
    var img = null;
    if (t.tagName === 'IMG') img = t;
    else if (t.closest) img = t.closest('img');
    if (!img || !isGalleryImage(img)) return;
    var root = contentRoot();
    if (root && root !== document.body && !root.contains(img)) return;
    var imgs = collect();
    var idx = imgs.indexOf(img);
    if (idx < 0) { imgs = [img]; idx = 0; }
    var urls = [];
    for (var i = 0; i < imgs.length; i++) {
      var u = pickUrl(imgs[i]);
      if (u) urls.push(u);
    }
    if (idx < 0 || idx >= urls.length) return;
    var called = false;
    try {
      if (window.XinZhiShiImage && typeof window.XinZhiShiImage.open === 'function') {
        window.XinZhiShiImage.open(JSON.stringify(urls), idx);
        called = true;
      }
    } catch (e) {}
    if (called) {
      ev.preventDefault();
      ev.stopPropagation();
      if (ev.stopImmediatePropagation) ev.stopImmediatePropagation();
    }
  }
  window.addEventListener('click', onImageClick, true);
  return 'installed';
})()
"""

/** 受控 JS 桥：只暴露 open(json, index) 一个方法；载荷在原生侧重新校验（仅 http/https、限长限量）后才打开查看器 */
private class ImageZoomBridge(private val onOpen: (ImageGalleryPolicy.GalleryPayload) -> Unit) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun open(json: String?, index: Int) {
        val payload = ImageGalleryPolicy.parseBridgePayload(json, index)
        if (payload == null) {
            Log.w(IMAGE_ZOOM_LOG_TAG, "bridge rejected payload index=$index")
            return
        }
        Log.d(
            IMAGE_ZOOM_LOG_TAG,
            "bridge open count=${payload.images.size} index=${payload.index} url=${payload.images[payload.index].originalUrl}",
        )
        mainHandler.post { onOpen(payload) }
    }
}

private fun installImageZoomJs(view: WebView?) {
    if (view == null) return
    view.evaluateJavascript(IMAGE_ZOOM_JS) { result ->
        Log.d(IMAGE_ZOOM_LOG_TAG, "inject result=$result url=${view.url}")
    }
}

/** 注入/切换阅读页深色正文 CSS（不依赖网页自身适配），并同步 WebView 底色避免白闪。 */
private fun installReaderThemeJs(view: WebView?, dark: Boolean) {
    if (view == null) return
    view.setBackgroundColor(ReaderThemePolicy.webViewBackgroundArgb(dark))
    view.evaluateJavascript(ReaderThemePolicy.applyScript(dark)) { result ->
        Log.d(IMAGE_ZOOM_LOG_TAG, "readerTheme dark=$dark result=$result")
    }
}

private const val HL_LOG_TAG = "XinZhiShiHL"

private data class SelectionDraft(
    val anchor: AnnotationAnchor,
    val nav: Int,
    val capturedUrl: String,
    val articleId: Long = 0L,
)

private data class CreatedHighlightInfo(
    val annotationId: Long,
    val revision: Int,
    val uuid: String,
)

private data class EditorTarget(
    val isNew: Boolean,
    val annotation: ArticleAnnotation?,
    val quote: String,
    val color: HighlightColor,
    val note: String,
    val draftUuid: String,
    val anchor: AnnotationAnchor?,
    val nav: Int,
    val capturedUrl: String,
    val articleId: Long = 0L,
)

/**
 * API 26 旧 WebView 降级桥：仅暴露唯一 signal(type) 方法（长度 ≤32、白名单、无数据参数、无返回值）。
 * 原生收到后仍用主框架 evaluateJavascript 主动回拉；iframe 伪造只会触发一次无有效状态的主框架检查。
 */
private class SignalOnlyBridge(private val onSignal: (String) -> Unit) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun signal(type: String?) {
        val valid = HighlightJsPolicy.validateSignal(type, fallbackBridge = true) ?: return
        mainHandler.post { onSignal(valid) }
    }
}

private fun parseJsonObject(raw: String?): JSONObject? {
    if (raw.isNullOrBlank() || raw == "null") return null
    return try {
        JSONObject(raw)
    } catch (_: Exception) {
        null
    }
}

private suspend fun evaluateJsAwait(view: WebView, script: String, timeoutMs: Long = 4000L): String? =
    withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            try {
                view.evaluateJavascript(script) { value ->
                    if (cont.isActive) cont.resume(value)
                }
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

private fun normalizeOrigin(raw: String?): String {
    val text = raw?.trim()?.trimEnd('/').orEmpty()
    if (text.isEmpty()) return ""
    return try {
        val uri = Uri.parse(text)
        val scheme = uri.scheme?.lowercase() ?: return text.lowercase()
        val host = uri.host?.lowercase() ?: return text.lowercase()
        val port = uri.port
        val defaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443) || port <= 0
        if (defaultPort) "$scheme://$host" else "$scheme://$host:$port"
    } catch (_: Exception) {
        text.lowercase()
    }
}

private fun hasNetworkConnection(context: Context): Boolean {
    return try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Exception) {
        true
    }
}

private fun installHighlightCss(view: WebView?) {
    if (view == null) return
    view.evaluateJavascript(HighlightJsPolicy.ensureCssScript()) { result ->
        Log.d(HL_LOG_TAG, "css inject result=$result")
    }
}

private fun installHighlightEngine(view: WebView?) {
    if (view == null) return
    view.evaluateJavascript(HighlightJsPolicy.ENGINE_JS) { result ->
        Log.d(HL_LOG_TAG, "engine inject result=$result")
    }
}

class ArticleViewActivity : ComponentActivity() {
    companion object {
        const val EXTRA_URL = "extra_url"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_ARTICLE_ID = "extra_article_id"
        const val EXTRA_ITEM_TYPE = "extra_item_type"
        /** 仅 Debug 构建 E2E 使用的迟到旧任务模拟钩子（格式 delayMs:seq:percent）；Release 不读取 */
        const val EXTRA_DEBUG_STALE_WRITE = "extra_debug_stale_progress_write"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val articleId = intent.getLongExtra(EXTRA_ARTICLE_ID, -1L)
        val initialItemType = intent.getStringExtra(EXTRA_ITEM_TYPE).orEmpty()
        val debugStaleWrite = if (BuildConfig.DEBUG) intent.getStringExtra(EXTRA_DEBUG_STALE_WRITE) else null
        setContent {
            XinZhiShiTheme {
                ArticleReaderScreen(
                    articleId = articleId,
                    fallbackUrl = url,
                    fallbackTitle = title,
                    initialItemType = initialItemType,
                    debugStaleWrite = debugStaleWrite,
                    onBack = { finish() },
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ArticleReaderScreen(
    articleId: Long,
    fallbackUrl: String,
    fallbackTitle: String,
    initialItemType: String = "",
    debugStaleWrite: String? = null,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val repo = remember { ArticleRepository(context) }
    var article by remember { mutableStateOf<Article?>(null) }
    var webViewRef by remember { mutableStateOf<ProgressWebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var webError by remember { mutableStateOf(fallbackUrl.isBlank()) }
    var showAidSheet by remember { mutableStateOf(false) }
    var exportSnapshot by remember { mutableStateOf<Article?>(null) }
    var articleLoaded by remember { mutableStateOf(false) }
    // 顶部应用栏 + 文章信息区随正文上滑平滑收起，下滑/回顶恢复（判定逻辑见 ReaderChromeCollapsePolicy）
    var headerCollapsed by remember { mutableStateOf(false) }
    val collapsePolicy = remember { ReaderChromeCollapsePolicy() }
    fun expandReaderChrome() {
        collapsePolicy.reset()
        if (headerCollapsed) headerCollapsed = false
    }
    // 文章图片点击 → 原生全屏查看器（JS 桥只传递校验后的图片地址列表与索引）
    val imageBridge = remember(context) {
        ImageZoomBridge { payload ->
            val host = context as? Activity
            if (host == null || (!host.isFinishing && !host.isDestroyed)) {
                ImageViewerActivity.launch(context, payload.images, payload.index)
            }
        }
    }

    // ---- 阅读进度记忆：约 300ms 节流 + seq 单调仲裁 + URL 守卫 + onPause/onDestroy 兜底落库 ----
    val scope = rememberCoroutineScope()
    val throttle = remember(articleId) { ReadingProgressThrottle(ReadingProgressPolicy.THROTTLE_MS) }
    var latestPercent by remember { mutableStateOf<Int?>(null) }
    var throttleReady by remember { mutableStateOf(false) }
    var pageLoaded by remember { mutableStateOf(false) }
    var pageLoadFailed by remember { mutableStateOf(false) }
    var navigation by remember { mutableStateOf(0) }
    var userInteracted by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(false) }
    var savedScrollY by remember { mutableStateOf<Int?>(null) }
    var restoredBannerPercent by remember { mutableStateOf<Int?>(null) }
    var pendingJob by remember { mutableStateOf<Job?>(null) }
    var originalUrl by remember(articleId, fallbackUrl) { mutableStateOf(fallbackUrl) }
    var currentPageUrl by remember(articleId) { mutableStateOf<String?>(null) }

    // ---- v3.3.0 划线高亮 / 批注 / 离线正文状态 ----
    val viewModeStore = remember { ViewModeStore(context) }
    val dataVersion = remember { ArticleRepository.currentDataVersion() }
    var annotations by remember { mutableStateOf<List<ArticleAnnotation>>(emptyList()) }
    var anchorResults by remember { mutableStateOf<Map<String, AnchorResult>>(emptyMap()) }
    // P1-8：anchorResults 所依据的正文指纹；导出前与实时 DOM 指纹核对，失配重算或标未知。
    var anchorResultsFp by remember { mutableStateOf<String?>(null) }
    var offlineSnapshot by remember { mutableStateOf<ArticleSnapshot?>(null) }
    var offlineMode by remember { mutableStateOf(false) }
    var highlightDataLoaded by remember { mutableStateOf(false) }
    var currentDocHash by remember { mutableStateOf<String?>(null) }
    var currentDocLen by remember { mutableStateOf(0) }
    var currentDocFp by remember { mutableStateOf<String?>(null) }
    var keyToId by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var lastHighlightColor by remember { mutableStateOf(viewModeStore.loadLastHighlightColor()) }
    var selectionSnapshot by remember { mutableStateOf<SelectionDraft?>(null) }
    var selectionBarVisible by remember { mutableStateOf(false) }
    var selectionDraftUuid by remember { mutableStateOf<String?>(null) }
    var submittingSelection by remember { mutableStateOf(false) }
    var createdBarInfo by remember { mutableStateOf<CreatedHighlightInfo?>(null) }
    var editorTarget by remember { mutableStateOf<EditorTarget?>(null) }
    var editorSaving by remember { mutableStateOf(false) }
    var editorError by remember { mutableStateOf<String?>(null) }
    var detailIds by remember { mutableStateOf<List<Long>?>(null) }
    var detailLink by remember { mutableStateOf<String?>(null) }
    var showHighlightList by remember { mutableStateOf(false) }
    var suppressProgress by remember { mutableStateOf(false) }
    var initialLoadTriggered by remember { mutableStateOf(false) }
    var highlightRetryJob by remember { mutableStateOf<Job?>(null) }
    var snapshotJob by remember { mutableStateOf<Job?>(null) }
    var loadTimeoutJob by remember { mutableStateOf<Job?>(null) }
    var mutationResolveJob by remember { mutableStateOf<Job?>(null) }
    var pendingResolvePage by remember { mutableStateOf(-1) }
    val navAtomic = remember { AtomicLong(0L) }
    val activeArticleAtomic = remember { AtomicLong(0L) }
    val selectionReqSeq = remember { AtomicLong(0L) }
    val pageCheckSeq = remember { AtomicLong(0L) }
    val restoreReqSeq = remember { AtomicLong(0L) }
    val docGen = remember { AtomicLong(0L) }
    val writeEpoch = remember { AtomicLong(0L) }
    val retryCount = remember { AtomicLong(0L) }
    val freezeChromeUntil = remember { AtomicLong(0L) }
    val pageLoadStartedAt = remember { AtomicLong(0L) }
    val signalTimes = remember { ArrayDeque<Long>() }
    var hlChannelReady by remember { mutableStateOf(false) }
    var fallbackBridgeInstalled by remember { mutableStateOf(false) }

    fun nextProgressSeq(): Long = ArticleRepository.nextProgressSeq()

    fun persistProgress(percent: Int, seq: Long) {
        if (articleId > 0L && seq > 0L) {
            repo.updateReadingProgressAsync(articleId, percent, System.currentTimeMillis(), seq)
        }
    }

    fun scheduleTrailingSave(now: Long) {
        pendingJob?.cancel()
        pendingJob = null
        val seq = nextProgressSeq()
        val wait = throttle.remainingDelayMs(now).coerceAtLeast(1L)
        val job = scope.launch {
            delay(wait)
            val due = throttle.takePendingIfDue(SystemClock.elapsedRealtime())
            if (due != null && ReadingProgressUrlPolicy.shouldTrackProgress(currentPageUrl, originalUrl)) {
                latestPercent = due
                persistProgress(due, seq)
            }
        }
        pendingJob = job
    }

    fun recordScroll(rawPercent: Int) {
        if (!pageLoaded || !throttleReady || restoring || savedScrollY != null || webError || suppressProgress) return
        // 跟随站内链接跳转到不同 URL 后，绝不把子页面滚动进度串写回原文章
        if (!ReadingProgressUrlPolicy.shouldTrackProgress(webViewRef?.url, originalUrl)) return
        val now = SystemClock.elapsedRealtime()
        when (throttle.onProgress(rawPercent, now)) {
            ProgressSaveDecision.SAVE_NOW -> {
                pendingJob?.cancel()
                pendingJob = null
                val p = throttle.savedPercent ?: return
                latestPercent = p
                persistProgress(p, nextProgressSeq())
            }
            ProgressSaveDecision.SAVE_LATER -> {
                latestPercent = throttle.pending
                scheduleTrailingSave(now)
            }
            ProgressSaveDecision.NONE -> Unit
        }
    }

    fun flushProgress() {
        pendingJob?.cancel()
        pendingJob = null
        val value = throttle.flushValue(latestPercent)
        if (value != null) {
            throttle.markSaved(value, SystemClock.elapsedRealtime())
            latestPercent = value
            persistProgress(value, nextProgressSeq())
        }
    }

    fun jumpToTop() {
        restoredBannerPercent = null
        savedScrollY = null
        userInteracted = true
        restoring = false
        expandReaderChrome()
        webViewRef?.scrollTo(0, 0)
        if (!ReadingProgressUrlPolicy.shouldTrackProgress(currentPageUrl, originalUrl)) return
        pendingJob?.cancel()
        pendingJob = null
        val now = SystemClock.elapsedRealtime()
        throttle.markSaved(0, now)
        latestPercent = 0
        persistProgress(0, nextProgressSeq())
    }

    // E2E 调试钩子（仅 Debug 构建）：模拟一个迟到的旧延迟任务，用更小的 seq 写入旧百分比
    LaunchedEffect(articleId, debugStaleWrite) {
        if (!BuildConfig.DEBUG || debugStaleWrite.isNullOrBlank() || articleId <= 0L) return@LaunchedEffect
        val parts = debugStaleWrite.split(":")
        if (parts.size != 3) return@LaunchedEffect
        val delayMs = parts[0].toLongOrNull() ?: return@LaunchedEffect
        val seq = parts[1].toLongOrNull() ?: return@LaunchedEffect
        val percent = parts[2].toIntOrNull() ?: return@LaunchedEffect
        delay(delayMs.coerceAtLeast(0L))
        val rows = withContext(Dispatchers.IO) {
            repo.updateReadingProgress(articleId, percent, System.currentTimeMillis(), seq)
        }
        Log.d("XinZhiShiDebug", "stale progress write seq=$seq percent=$percent rows=$rows")
    }

    LaunchedEffect(articleId, fallbackUrl) {
        val loaded = withContext(Dispatchers.IO) {
            if (articleId > 0L) repo.findById(articleId) ?: repo.findByUrl(fallbackUrl)
            else repo.findByUrl(fallbackUrl)
        }
        article = loaded
        activeArticleAtomic.set(loaded?.id ?: 0L)
        if (loaded != null) {
            val loadedUrl = loaded.url.ifBlank { fallbackUrl }
            if (loadedUrl.isNotBlank()) originalUrl = loadedUrl
        }
        if (loaded != null && !throttleReady) {
            val initial = ReadingProgressPolicy.normalize(loaded.progressPercent)
            throttle.reset(initial)
            latestPercent = initial
            throttleReady = true
        }
        articleLoaded = true
        // 首屏优化：URL 加载不再等待批注/快照查询；它们在后台并行加载，页面就绪后再触发高亮解析。
        scope.launch {
            if (loaded != null && loaded.itemTypeEnum == ItemType.ARTICLE) {
                val loadedId = loaded.id
                val (anns, snap) = withContext(Dispatchers.IO) {
                    val a = runCatching { repo.listAnnotations(loadedId) }.getOrDefault(emptyList())
                    val s = runCatching { repo.getValidSnapshot(loadedId) }.getOrNull()
                    a to s
                }
                if (activeArticleAtomic.get() == loadedId) {
                    annotations = anns
                    offlineSnapshot = snap
                }
            }
            highlightDataLoaded = true
        }
    }
    val display: Article = article ?: Article(
        id = articleId,
        url = fallbackUrl,
        title = fallbackTitle.ifBlank { "微信公众号文章" },
        account = "",
        publishTime = null,
        coverPath = null,
        summary = "",
        tags = emptyList(),
        folderId = 0L,
        createdAt = System.currentTimeMillis(),
    )

    // ---------------------------------------------------------------------
    // v3.3.0 划线高亮 / 批注 / 离线快照业务编排
    // ---------------------------------------------------------------------
    val supportsWebMessageListener = remember {
        runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) }.getOrDefault(false)
    }

    fun showToast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun effectiveArticleId(): Long =
        article?.takeIf { it.itemTypeEnum == ItemType.ARTICLE }?.id ?: 0L

    fun isTargetPageUrl(url: String?): Boolean {
        val targetId = effectiveArticleId()
        if (targetId <= 0L) return false
        val current = ReadingProgressUrlPolicy.normalizeForCompare(url)
        if (current.isEmpty()) return false
        if (offlineMode) {
            return current == ArticleSnapshotStore.virtualUrl(targetId)
        }
        val original = ReadingProgressUrlPolicy.normalizeForCompare(originalUrl)
        return original.isNotEmpty() && current == original
    }

    fun canInteractPage(): Boolean =
        pageLoaded && !webError && isTargetPageUrl(webViewRef?.url ?: currentPageUrl)

    fun freezeChromeFor(ms: Long = 500L) {
        freezeChromeUntil.set(SystemClock.elapsedRealtime() + ms)
    }

    fun takeReaderControl() {
        savedScrollY = null
        userInteracted = true
        restoring = false
    }

    fun copyPlainText(label: String, text: String) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
        } catch (_: Exception) {
        }
    }

    fun finishSelectionActionMode() {
        webViewRef?.finishHostedActionMode()
    }

    fun clearWebSelection() {
        webViewRef?.evaluateJavascript(HighlightJsPolicy.scriptClearSelection()) {}
    }

    fun finishSelectionUi() {
        finishSelectionActionMode()
        clearWebSelection()
        selectionReqSeq.incrementAndGet()
        selectionBarVisible = false
        selectionSnapshot = null
        selectionDraftUuid = null
        submittingSelection = false
    }

    fun resetHighlightPageState() {
        selectionReqSeq.incrementAndGet()
        restoreReqSeq.incrementAndGet()
        docGen.incrementAndGet()
        writeEpoch.incrementAndGet()
        retryCount.set(0L)
        highlightRetryJob?.cancel()
        highlightRetryJob = null
        mutationResolveJob?.cancel()
        mutationResolveJob = null
        snapshotJob?.cancel()
        snapshotJob = null
        pendingResolvePage = -1
        finishSelectionActionMode()
        selectionBarVisible = false
        selectionSnapshot = null
        selectionDraftUuid = null
        submittingSelection = false
        detailIds = null
        detailLink = null
        createdBarInfo = null
        anchorResults = emptyMap()
        anchorResultsFp = null
        keyToId = emptyMap()
        currentDocHash = null
        currentDocLen = 0
        currentDocFp = null
        // 正在编辑的草稿不随切页丢弃：保存时会被写入闸门拒绝并保留输入供用户返回原文重试。
    }

    fun allowedSignal(): Boolean {
        val now = SystemClock.elapsedRealtime()
        while (signalTimes.isNotEmpty() && now - signalTimes.first() > 60_000L) {
            signalTimes.removeFirst()
        }
        if (signalTimes.size >= 60) return false
        signalTimes.addLast(now)
        return true
    }

    fun markAllUnresolved(reason: HighlightAnchorEngine.UnresolvedReason) {
        anchorResults = annotations.associate { it.uuid to AnchorResult.Unresolved(reason) }
        anchorResultsFp = null
        keyToId = emptyMap()
    }

    suspend fun applyResolutionSnapshotAwait(
        snapshot: HighlightAnchorEngine.ResolutionSnapshot,
        docLen: Int,
        docFp: String,
        expectedGen: Long,
        requestSeq: Long,
    ): Boolean {
        val wv = webViewRef ?: return false
        if (!pageLoaded || webError) return false
        if (expectedGen != docGen.get() || docFp != currentDocFp) return false
        if (requestSeq != restoreReqSeq.get()) return false
        val keys = HighlightAnchorEngine.generateEphemeralKeys(snapshot.located.map { it.id })
        val render = HighlightAnchorEngine.toRenderSegments(snapshot.segments, keys)
        val arr = JSONArray()
        for (seg in render) {
            arr.put(
                JSONObject().apply {
                    put("s", seg.s)
                    put("e", seg.e)
                    put("c", seg.c)
                    put("n", seg.n)
                    put("k", seg.k)
                },
            )
        }
        val json = arr.toString()
        if (!HighlightJsPolicy.validateSegmentsJson(json, docLen)) {
            Log.w(HL_LOG_TAG, "reject segment payload count=${render.size} docLen=$docLen")
            return false
        }
        suppressProgress = true
        try {
            val raw = evaluateJsAwait(
                wv,
                HighlightJsPolicy.scriptApplySegments(json, docLen, docFp),
                3000,
            )
            val obj = parseJsonObject(raw)
            val ok = obj?.optBoolean("ok", false) == true
            val painted = obj?.optInt("painted", -1) ?: -1
            val skipped = obj?.optInt("skipped", 0) ?: 0
            val segCount = obj?.optInt("segCount", -1) ?: -1
            val failed = obj?.optInt("failed", -1) ?: -1
            val reason = obj?.optString("reason", "").orEmpty()
            val returnedFp = obj?.optString("fp", "").orEmpty()
            Log.d(
                HL_LOG_TAG,
                "apply segments count=${render.size} painted=$painted skipped=$skipped segCount=$segCount failed=$failed " +
                    "ok=$ok reason=$reason fpMatch=${returnedFp == docFp}",
            )
            if (!ok || failed != 0 || painted + skipped != render.size || segCount != render.size ||
                (returnedFp.isNotEmpty() && returnedFp != docFp)
            ) {
                // 拒绝过期/部分失败结果：绝不切换键表，清旧映射并转未定位；调用方随后按当前 DOM 重算定位。
                if (expectedGen == docGen.get() && requestSeq == restoreReqSeq.get()) {
                    keyToId = emptyMap()
                    anchorResultsFp = null
                    anchorResults = annotations.associate {
                        it.uuid to AnchorResult.Unresolved(HighlightAnchorEngine.UnresolvedReason.CONTENT_CHANGED)
                    }
                }
                return false
            }
            if (expectedGen != docGen.get() || docFp != currentDocFp ||
                requestSeq != restoreReqSeq.get()
            ) {
                return false
            }
            // 只有整批渲染成功后才把新键表正式切换给点击/跳转使用。
            keyToId = keys.entries.associate { (id, key) -> key to id }
            anchorResultsFp = docFp
            return true
        } finally {
            suppressProgress = false
        }
    }

    fun preserveSnapshot(existing: ArticleSnapshot?, hash: String): Boolean =
        SnapshotRetentionPolicy.preserve(
            existing?.contentHash, hash, annotations,
            if (anchorResultsFp != currentDocFp) annotations.size
            else annotations.count { anchorResults[it.uuid] !is AnchorResult.Resolved },
        )

    suspend fun captureSnapshotCore(page: Int): Boolean {
        if (page != navigation || !canInteractPage() || offlineMode || webError) return false
        val id = effectiveArticleId()
        if (id <= 0L) return false
        val hash = currentDocHash ?: return false
        val generation = docGen.get()
        val (existing, priorHash) = withContext(Dispatchers.IO) {
            val stored = repo.getSnapshot(id)
            repo.getValidSnapshot(id) to stored?.contentHash
        }
        if (generation != docGen.get() || page != navigation || currentDocHash != hash) return false
        if (preserveSnapshot(existing, hash)) return false
        if (existing != null && existing.contentHash == hash) {
            offlineSnapshot = existing
            return true
        }
        val wv = webViewRef ?: return false
        val raw = evaluateJsAwait(wv, HighlightJsPolicy.scriptCaptureSnapshotHtml(), 6000) ?: return false
        val obj = parseJsonObject(raw) ?: return false
        if (!obj.optBoolean("ok")) return false
        val html = obj.optString("html")
        if (html.isBlank()) return false
        val currentArticle = article
        val title = obj.optString("title").ifBlank { currentArticle?.title.orEmpty() }
        if (page != navigation || !canInteractPage() || offlineMode) return false
        if (generation != docGen.get() || currentDocHash != hash || preserveSnapshot(existing, hash)) return false
        val outcome = withContext(Dispatchers.IO) {
            repo.saveSnapshot(
                articleId = id,
                rawInnerHtml = html,
                title = title,
                source = currentArticle?.account?.ifBlank { "mp.weixin.qq.com" } ?: "mp.weixin.qq.com",
                contentHash = hash,
                savedAt = System.currentTimeMillis(),
                expectedVersion = dataVersion,
                guard = {
                    when {
                        generation != docGen.get() -> "正文已变化，未保存离线正文"
                        repo.getSnapshot(id)?.contentHash != priorHash -> "对照快照已变化，未保存离线正文"
                        page != navAtomic.get().toInt() -> "页面已变化，未保存离线正文"
                        id != activeArticleAtomic.get() -> "文章已变化，未保存离线正文"
                        else -> null
                    }
                },
            )
        }
        if (outcome.saved) {
            offlineSnapshot = outcome.snapshot
            Log.d(HL_LOG_TAG, "snapshot saved bytes=${outcome.snapshot?.byteSize ?: 0}")
            return true
        }
        Log.w(HL_LOG_TAG, "snapshot failed reason=${outcome.reason}")
        return false
    }

    suspend fun captureSnapshotIfNeeded(): Boolean {
        val id = effectiveArticleId()
        if (id <= 0L) return false
        if (offlineMode) {
            return offlineSnapshot != null && withContext(Dispatchers.IO) { repo.getValidSnapshot(id) } != null
        }
        if (!canInteractPage() || webError) return false
        val hash = currentDocHash ?: return false
        val existing = withContext(Dispatchers.IO) { repo.getValidSnapshot(id) }
        if (existing != null && existing.contentHash == hash) return true
        return captureSnapshotCore(navigation)
    }

    fun scheduleSnapshotCapture(page: Int, delayMs: Long) {
        snapshotJob?.cancel()
        val job = scope.launch {
            delay(delayMs)
            if (page != navigation || !canInteractPage() || offlineMode || webError) return@launch
            val hash = currentDocHash ?: return@launch
            val existing = runCatching { offlineSnapshot }.getOrNull()
            if (existing != null && existing.contentHash == hash) return@launch
            captureSnapshotCore(page)
        }
        snapshotJob = job
    }

    var retryHighlightFn: (suspend (Int) -> Unit)? = null

    fun maybeStartWatchAndRetry(page: Int) {
        if (page != navigation || !canInteractPage()) return
        val wv = webViewRef ?: return
        if (retryCount.get() >= 5L) return
        wv.evaluateJavascript(HighlightJsPolicy.scriptSetWatchMutations(true)) { result ->
            Log.d(HL_LOG_TAG, "watch mutations on result=$result")
        }
        if (highlightRetryJob?.isActive == true) return
        val job = scope.launch {
            delay(400L)
            retryHighlightFn?.invoke(page)
            delay(800L)
            retryHighlightFn?.invoke(page)
        }
        highlightRetryJob = job
    }

    suspend fun resolveAndApplyForPage(
        page: Int,
        fromRetry: Boolean = false,
        allowStaleRetry: Boolean = true,
    ) {
        if (page != navigation || !canInteractPage() || webError) return
        val wv = webViewRef ?: return
        val restoreStartedAt = SystemClock.elapsedRealtime()
        val currentAnns = annotations
        if (currentAnns.isEmpty()) {
            // 0 条高亮：跳过 extractDoc/applySegments 等无意义整篇扫描与重注入（G1 首屏优化），
            // 保留等价 restore done 日志；若此前画过标记则清除，绝不留死色块。
            if (keyToId.isNotEmpty() || anchorResults.values.any { it is AnchorResult.Resolved }) {
                wv.evaluateJavascript(HighlightJsPolicy.scriptClearMarks()) {}
            }
            anchorResults = emptyMap()
            anchorResultsFp = null
            keyToId = emptyMap()
            docGen.incrementAndGet()
            Log.d(
                HL_LOG_TAG,
                "restore done page=$page located=0 unresolved=0 segments=0 " +
                    "ms=${SystemClock.elapsedRealtime() - restoreStartedAt} retry=$fromRetry applied=true skipped_empty=true",
            )
            return
        }
        val seq = restoreReqSeq.incrementAndGet()
        val raw = evaluateJsAwait(wv, HighlightJsPolicy.scriptExtractDoc(), 6000)
        if (seq != restoreReqSeq.get() || page != navigation || !canInteractPage()) return
        val obj = parseJsonObject(raw)
        if (obj == null || !obj.optBoolean("ok")) {
            val rootFound = obj?.optBoolean("rootFound", true) ?: true
            val doc = HighlightAnchorEngine.CanonicalDoc("", "", HighlightAnchorEngine.TEXT_RULE_VERSION)
            val snapshot = HighlightAnchorEngine.resolveAll(
                annotations, doc, rootFound = rootFound, loadFailed = false,
            )
            anchorResults = snapshot.results
            anchorResultsFp = null
            currentDocHash = null
            currentDocLen = 0
            currentDocFp = null
            docGen.incrementAndGet()
            keyToId = emptyMap()
            maybeStartWatchAndRetry(page)
            return
        }
        val norm = obj.optString("normText")
        val len = norm.length
        val hash = withContext(Dispatchers.Default) { HighlightAnchorEngine.contentHash(norm) }
        val fpFromJs = obj.optString("fp")
        val fp = if (fpFromJs.isNotEmpty()) fpFromJs else withContext(Dispatchers.Default) {
            HighlightAnchorEngine.contentFingerprint(norm)
        }
        if (seq != restoreReqSeq.get() || page != navigation || !canInteractPage()) return
        currentDocHash = hash
        currentDocLen = len
        currentDocFp = fp
        val gen = docGen.incrementAndGet()
        val doc = HighlightAnchorEngine.CanonicalDoc(norm, hash, HighlightAnchorEngine.TEXT_RULE_VERSION)
        val rootFound = obj.optBoolean("rootFound", true)
        val targetId = effectiveArticleId()
        val cached = offlineSnapshot?.takeIf { it.articleId == targetId }
        val prior = (cached ?: if (currentAnns.any { it.contentHash != hash }) {
            withContext(Dispatchers.IO) { repo.getValidSnapshot(targetId) }
        } else null)?.takeIf { snap ->
            snap.articleId == effectiveArticleId() && snap.contentHash != hash &&
                currentAnns.any { it.contentHash == snap.contentHash }
        }
        val previousNorm = prior?.let { snap ->
            withContext(Dispatchers.IO) {
                runCatching {
                    ArticleSnapshotSanitizer.canonicalTextFromSnapshotHtml(repo.snapshotFile(snap).readText())
                }.getOrNull()
            }
        }
        val snapshot = withContext(Dispatchers.Default) {
            HighlightAnchorEngine.resolveAll(currentAnns, doc, rootFound = rootFound, previousNorm = previousNorm)
        }
        if (seq != restoreReqSeq.get() || page != navigation || !canInteractPage() || gen != docGen.get()) return
        anchorResults = snapshot.results
        val applied = applyResolutionSnapshotAwait(snapshot, len, fp, gen, seq)
        if (!applied && allowStaleRetry && seq == restoreReqSeq.get() && page == navigation && canInteractPage()) {
            // DOM 在提取与渲染之间再次变化（或渲染被指纹拒绝）：立刻按最新 DOM 重新提取并重算定位一次。
            Log.w(HL_LOG_TAG, "apply rejected or stale, re-resolve page=$page")
            resolveAndApplyForPage(page, fromRetry = true, allowStaleRetry = false)
            return
        }
        Log.d(
            HL_LOG_TAG,
            "restore done page=$page located=${snapshot.located.size} unresolved=${snapshot.unresolvedCount} " +
                "segments=${snapshot.segments.size} ms=${SystemClock.elapsedRealtime() - restoreStartedAt} " +
                "retry=$fromRetry applied=$applied",
        )
        if (page != navigation || !canInteractPage()) return
        val needRetry = !rootFound || len < 20 || snapshot.unresolvedCount > 0
        if (needRetry) {
            maybeStartWatchAndRetry(page)
        } else {
            // P0-1：即使当前全部定位，也必须持续观察外部正文变化（原位改字/局部重建/删段），
            // 由 JS 立即失效旧标记并通知原生重算；自身渲染由 JS _selfRender 标志屏蔽。
            wv.evaluateJavascript(HighlightJsPolicy.scriptSetWatchMutations(true)) {}
        }
        if (fromRetry) {
            Log.d(HL_LOG_TAG, "retry restore page=$page retries=${retryCount.get()} located=${snapshot.located.size}")
        }
        if (SnapshotRetentionPolicy.preserve(prior?.contentHash, hash, currentAnns, snapshot.unresolvedCount)) {
            snapshotJob?.cancel()
            Log.d(HL_LOG_TAG, "snapshot retained unresolved=${snapshot.unresolvedCount}")
        } else if (!offlineMode && len >= 20 && offlineSnapshot?.contentHash != hash) {
            scheduleSnapshotCapture(page, 600L)
        }
    }

    retryHighlightFn = { page ->
        if (page == navigation && canInteractPage() && retryCount.get() < 5L) {
            retryCount.incrementAndGet()
            resolveAndApplyForPage(page, fromRetry = true)
        }
    }

    suspend fun applyFromCachedResolutionAwait() {
        val page = navigation
        if (pageLoaded && !webError && canInteractPage()) {
            // 正文代数优先：任何编辑/改色/删除/撤销后的重绘都必须基于当前 DOM 重新提取规范正文并重算定位，
            // 绝不复用旧坐标；apply 前再由 FNV 指纹二次确认同版。
            resolveAndApplyForPage(page, fromRetry = false)
            return
        }
        // 无可用页面时不绘制缓存坐标：清除键表，已有“已定位”状态转为未定位。
        keyToId = emptyMap()
        if (anchorResults.values.any { it is AnchorResult.Resolved }) {
            anchorResults = annotations.associate {
                it.uuid to AnchorResult.Unresolved(HighlightAnchorEngine.UnresolvedReason.ROOT_MISSING)
            }
        }
    }

    /**
     * P0-1 反例 B：captureSelection 在同一次 JS 扫描内同时返回选区文本/坐标与当次正文长度+指纹+规范正文，
     * 原生核对“选区文本 + 区间 + 正文版本”三项一致才生成草稿；失配返回 null 由调用方重采（不丢编辑草稿）。
     */
    suspend fun captureSelectionDraft(): SelectionDraft? {
        val wv = webViewRef ?: return null
        val page = navigation
        if (!canInteractPage()) return null
        val targetArticleId = effectiveArticleId()
        if (targetArticleId <= 0L) return null
        val expectedFp = currentDocFp
        val expectedLen = currentDocLen
        val expectedHash = currentDocHash
        val selRaw = evaluateJsAwait(wv, HighlightJsPolicy.scriptCaptureSelection(), 4000) ?: return null
        val selObj = parseJsonObject(selRaw) ?: return null
        if (!selObj.optBoolean("ok")) return null
        if (page != navigation || !canInteractPage() || effectiveArticleId() != targetArticleId) return null
        val norm = selObj.optString("normText")
        val selText = selObj.optString("text")
        val selDocLen = selObj.optInt("docLen", -1)
        val selFp = selObj.optString("fp", "")
        if (norm.isEmpty() || selDocLen != norm.length || selFp.isEmpty()) return null
        val computedFp = withContext(Dispatchers.Default) { HighlightAnchorEngine.contentFingerprint(norm) }
        if (computedFp != selFp) return null
        // 三项一致之一：正文版本（长度+指纹）必须与最近一次已解析/已提取版本相同；否则重采。
        if (expectedFp != null && (selFp != expectedFp || selDocLen != expectedLen)) return null
        val rawStart = selObj.optInt("normStart", -1)
        val rawEnd = selObj.optInt("normEnd", -1)
        if (rawStart < 0 || rawEnd <= rawStart || rawEnd > norm.length) return null
        // 原生以规范正文复核并对齐两端（与 JS 共用同一边界规则）：肤色/组合符/ZWJ/代理对整体保留。
        var start = HighlightAnchorEngine.alignUtf16Boundary(norm, rawStart, expandLeft = true)
        var end = HighlightAnchorEngine.alignUtf16Boundary(norm, rawEnd, expandLeft = false)
        while (start < end && (norm[start] == ' ' || norm[start] == '\n')) start++
        while (end > start && (norm[end - 1] == ' ' || norm[end - 1] == '\n')) end--
        if (start < 0 || end <= start || end > norm.length) return null
        // 三项一致之二：对齐后的区间必须与 JS 本次扫描返回的选区区间一致。
        if (start != rawStart || end != rawEnd) return null
        val quote = norm.substring(start, end)
        if (quote.isEmpty() || quote.all { it.isWhitespace() }) return null
        // 三项一致之三：选区文本必须与区间内规范正文逐字一致（跨版本错位会在此暴露）。
        if (quote != selText) return null
        if (quote.length > HighlightAnchorEngine.MAX_QUOTE_LENGTH) return null
        val (prefix, suffix) = HighlightAnchorEngine.extractContext(norm, start, end)
        val blockIndex = norm.substring(0, start).count { it == '\n' }
        if (prefix.length > 64 || suffix.length > 64) return null
        if (prefix != selObj.optString("prefix") || suffix != selObj.optString("suffix")) return null
        val hash = withContext(Dispatchers.Default) { HighlightAnchorEngine.contentHash(norm) }
        if (expectedHash != null && hash != expectedHash) return null
        if (expectedFp == null) {
            // 空高亮页首次选区：以本次单次扫描结果初始化正文版本，后续选区/保存可核对同一版本。
            currentDocHash = hash
            currentDocLen = norm.length
            currentDocFp = computedFp
            docGen.incrementAndGet()
        }
        val anchor = AnnotationAnchor(
            quote = quote,
            startOffset = start,
            endOffset = end,
            prefix = prefix,
            suffix = suffix,
            blockIndex = blockIndex,
            contentHash = hash,
            textRuleVersion = HighlightAnchorEngine.TEXT_RULE_VERSION,
        )
        return SelectionDraft(anchor, page, currentPageUrl ?: wv.url.orEmpty(), targetArticleId)
    }

    /** 失配时重采：短暂等待（给 MutationObserver→原生重算留出窗口）并允许触发一次重算后再采集。 */
    suspend fun captureSelectionDraftWithRetry(): SelectionDraft? {
        captureSelectionDraft()?.let { return it }
        delay(140L)
        captureSelectionDraft()?.let { return it }
        val page = navigation
        if (page == navigation && canInteractPage()) {
            resolveAndApplyForPage(page, fromRetry = false, allowStaleRetry = false)
            delay(60L)
        }
        return captureSelectionDraft()
    }

    /** 校验当前实时 DOM 规范正文哈希是否仍等于预期（编辑新草稿保存前核对，失配保留草稿并提示重选）。 */
    suspend fun currentDocMatchesHash(expectedHash: String): Boolean {
        val wv = webViewRef ?: return false
        val page = navigation
        if (!canInteractPage()) return false
        val raw = evaluateJsAwait(wv, HighlightJsPolicy.scriptExtractDoc(), 5000) ?: return false
        if (page != navigation || !canInteractPage()) return false
        val obj = parseJsonObject(raw) ?: return false
        if (!obj.optBoolean("ok") || !obj.optBoolean("rootFound")) return false
        val norm = obj.optString("normText")
        if (norm.isEmpty()) return false
        val hash = withContext(Dispatchers.Default) { HighlightAnchorEngine.contentHash(norm) }
        return hash == expectedHash
    }

    fun validateDraftForWrite(
        draft: SelectionDraft,
        targetArticle: Article?,
        expectedEpoch: Long? = null,
    ): String? {
        val article = targetArticle ?: return "仅已入库图文文章支持划线高亮"
        return HighlightWriteGate.denyReasonForNew(
            expectedArticleId = draft.articleId,
            currentArticleId = article.id,
            expectedArticleType = article.itemType,
            draftNav = draft.nav,
            currentNav = navigation,
            pageLoaded = pageLoaded,
            webError = webError,
            draftCapturedUrl = draft.capturedUrl,
            currentPageUrl = currentPageUrl,
            webViewUrl = webViewRef?.url,
            isTargetUrl = { isTargetPageUrl(it) },
            expectedEpoch = expectedEpoch ?: writeEpoch.get(),
            currentEpoch = writeEpoch.get(),
        ) ?: if (draft.articleId != effectiveArticleId()) "文章已变化，本次操作未保存" else null
    }

    suspend fun reloadAnnotationsAndApply() {
        val id = effectiveArticleId()
        if (id <= 0L) return
        val epochAtStart = writeEpoch.get()
        val fresh = withContext(Dispatchers.IO) {
            runCatching { repo.listAnnotations(id) }.getOrDefault(annotations)
        }
        // P1-9：异步重载返回前先验代次与文章，过期则放弃旧结果（当前代次会重新读库）。
        if (epochAtStart != writeEpoch.get() || id != effectiveArticleId()) return
        annotations = fresh
        val alive = fresh.map { it.uuid }.toSet()
        anchorResults = anchorResults.filterKeys { it in alive }
        applyFromCachedResolutionAwait()
    }

    /**
     * P1-8：导出前核验实时 DOM 正文版本与 anchorResults 一致；
     * - 一致 → 使用当前定位结果；
     * - 失配 → 按当前 DOM 重算并重绘一次后再核验；
     * - 无法核验（页面未就绪/根缺失/版本仍不稳定）→ 返回 null，由导出层标 UNKNOWN（未核验），绝不沿用旧结果。
     */
    suspend fun computeExportResolution(): Map<String, ExportAnnotationStatus>? {
        if (effectiveArticleId() <= 0L || !pageLoaded || webError) return null
        val wv = webViewRef ?: return null
        val page = navigation
        val liveRaw = evaluateJsAwait(wv, HighlightJsPolicy.scriptDocVersion(), 2500)
        val live = parseJsonObject(liveRaw)
        if (live == null || !live.optBoolean("ok") || !live.optBoolean("rootFound")) return null
        val liveLen = live.optInt("len", -1)
        val liveFp = live.optString("fp", "")
        if (liveFp.isEmpty() || liveLen < 0) return null
        if (liveFp == currentDocFp && liveLen == currentDocLen && anchorResultsFp == currentDocFp) {
            return ExportResolutionPolicy.fromAnchorResults(annotations, anchorResults)
        }
        if (page == navigation && canInteractPage()) {
            resolveAndApplyForPage(page, fromRetry = false, allowStaleRetry = false)
        }
        if (page != navigation) return null
        val verifyRaw = evaluateJsAwait(wv, HighlightJsPolicy.scriptDocVersion(), 2500)
        val verify = parseJsonObject(verifyRaw) ?: return null
        if (!verify.optBoolean("ok") || !verify.optBoolean("rootFound")) return null
        val vLen = verify.optInt("len", -1)
        val vFp = verify.optString("fp", "")
        if (vLen != liveLen || vFp != liveFp) return null
        if (vFp == currentDocFp && vLen == currentDocLen && anchorResultsFp == currentDocFp) {
            return ExportResolutionPolicy.fromAnchorResults(annotations, anchorResults)
        }
        return null
    }

    /** P1-9：新建立即生效的写入闸门，供仓库在 mutationLock 锁内、DB 写入前复核。 */
    fun newWriteGuard(expectedEpoch: Long, expectedArticleId: Long, expectedNav: Int): () -> String? = {
        when {
            expectedEpoch != writeEpoch.get() -> "操作已失效，请重试"
            expectedNav != navAtomic.get().toInt() -> "页面已变化，请重新选择文字"
            expectedArticleId <= 0L || expectedArticleId != activeArticleAtomic.get() ->
                "文章已变化，本次操作未保存"
            else -> null
        }
    }

    /** P1-9：已有批注修改/删除的锁内复核闸门（文章归属 + 动作 epoch）。 */
    fun mutationWriteGuard(expectedEpoch: Long, expectedArticleId: Long): () -> String? = {
        when {
            expectedEpoch != writeEpoch.get() -> "操作已失效，请重试"
            expectedArticleId <= 0L || expectedArticleId != activeArticleAtomic.get() ->
                "文章已变化，本次操作未保存"
            else -> null
        }
    }

    suspend fun persistNewHighlight(
        draft: SelectionDraft,
        draftUuid: String,
        color: HighlightColor,
        note: String,
        page: Int,
        expectedEpoch: Long,
    ): Result<ArticleAnnotation> {
        val targetId = draft.articleId
        if (targetId <= 0L) return Result.failure(IllegalArgumentException("仅已入库图文文章支持划线高亮"))
        val pre = validateDraftForWrite(draft, article, expectedEpoch)
        if (pre != null) return Result.failure(IllegalStateException(pre))
        withTimeoutOrNull(4000L) { captureSnapshotIfNeeded() }
        // 延迟捕获（最长 4 秒）结束后重新过闸门：切页/重载/文章变化/新动作都会让本次写入失效。
        val post = validateDraftForWrite(draft, article, expectedEpoch)
        if (post != null) return Result.failure(IllegalStateException(post))
        if (page != navigation || targetId != effectiveArticleId()) {
            return Result.failure(IllegalStateException("页面已变化，请返回原文后重试"))
        }
        // P1-9：把动作/导航代次校验传入仓库 mutationLock 内、DB 写入前复核（排队期间切页也绝不写库）。
        val guard = newWriteGuard(expectedEpoch, targetId, page)
        val result = withContext(Dispatchers.IO) {
            runCatching {
                repo.createAnnotation(
                    draftUuid = draftUuid,
                    articleId = targetId,
                    anchor = draft.anchor,
                    color = color,
                    note = note,
                    expectedVersion = dataVersion,
                    guard = guard,
                    now = System.currentTimeMillis(),
                )
            }
        }
        result.onSuccess { created ->
            lastHighlightColor = color
            viewModeStore.saveLastHighlightColor(color)
            // 回调更新 UI 列表前先校验 epoch/nav/文章：旧动作完成绝不污染当前页面 UI。
            if (expectedEpoch == writeEpoch.get() && page == navigation &&
                targetId == activeArticleAtomic.get() && targetId == effectiveArticleId()
            ) {
                annotations = annotations.filterNot { it.id == created.id } + created
            }
        }
        return result
    }

    fun submitSelectionWithColor(color: HighlightColor) {
        if (submittingSelection) return
        val cached = selectionSnapshot
        if (cached == null) {
            showToast("选区已失效，请重新选择")
            return
        }
        submittingSelection = true
        val draftUuid = selectionDraftUuid ?: UUID.randomUUID().toString()
        selectionReqSeq.incrementAndGet()
        val epoch = writeEpoch.incrementAndGet()
        scope.launch {
            // P0-1 反例 B：同一次扫描返回选区+正文版本；失配时重采，绝不拿旧缓存坐标落盘。
            val fresh = runCatching { captureSelectionDraftWithRetry() }.getOrNull()
            val draft = fresh?.takeIf { it.nav == navigation }
            if (draft == null) {
                submittingSelection = false
                if (epoch == writeEpoch.get()) showToast("选区已变化，请重新选择文字")
                return@launch
            }
            val err = validateDraftForWrite(draft, article, epoch)
            if (err != null) {
                submittingSelection = false
                showToast(err)
                return@launch
            }
            val page = draft.nav
            val result = persistNewHighlight(draft, draftUuid, color, "", page, epoch)
            result.onSuccess { created ->
                if (epoch != writeEpoch.get()) {
                    submittingSelection = false
                    return@onSuccess
                }
                finishSelectionUi()
                createdBarInfo = CreatedHighlightInfo(created.id, created.revision, created.uuid)
                resolveAndApplyForPage(page, fromRetry = false)
            }.onFailure { e ->
                submittingSelection = false
                if (epoch != writeEpoch.get()) return@onFailure
                val msg = e.message?.takeIf {
                    it.contains("上限") || it.contains("仅图文") || it.contains("清空") || it.contains("太长") || it.contains("长度") ||
                        it.contains("页面") || it.contains("操作已失效") || it.contains("文章")
                } ?: "保存失败，请重试"
                showToast(msg)
            }
        }
    }

    fun openEditorFromSelection() {
        if (submittingSelection) return
        val cached = selectionSnapshot
        if (cached == null) {
            showToast("选区已失效，请重新选择")
            return
        }
        submittingSelection = true
        selectionReqSeq.incrementAndGet()
        scope.launch {
            val fresh = runCatching { captureSelectionDraftWithRetry() }.getOrNull()
            val draft = fresh?.takeIf { it.nav == navigation }
            if (draft == null) {
                submittingSelection = false
                showToast("选区已变化，请重新选择文字")
                return@launch
            }
            val err = validateDraftForWrite(draft, article)
            if (err != null) {
                submittingSelection = false
                showToast(err)
                return@launch
            }
            submittingSelection = false
            finishSelectionUi()
            editorError = null
            editorSaving = false
            editorTarget = EditorTarget(
                isNew = true,
                annotation = null,
                quote = draft.anchor.quote,
                color = lastHighlightColor,
                note = "",
                draftUuid = UUID.randomUUID().toString(),
                anchor = draft.anchor,
                nav = draft.nav,
                capturedUrl = draft.capturedUrl,
                articleId = draft.articleId,
            )
        }
    }

    fun openEditorForEdit(ann: ArticleAnnotation) {
        detailIds = null
        detailLink = null
        showHighlightList = false
        editorError = null
        editorSaving = false
        editorTarget = EditorTarget(
            isNew = false,
            annotation = ann,
            quote = ann.quote,
            color = ann.colorEnum,
            note = ann.note,
            draftUuid = ann.uuid,
            anchor = null,
            nav = navigation,
            capturedUrl = currentPageUrl.orEmpty(),
            articleId = ann.articleId,
        )
    }

    fun saveEditor(color: HighlightColor, note: String) {
        val target = editorTarget ?: return
        if (editorSaving) return
        editorSaving = true
        editorError = null
        val epoch = writeEpoch.incrementAndGet()
        scope.launch {
            if (target.isNew) {
                val anchor = target.anchor
                if (anchor == null) {
                    editorSaving = false
                    editorError = "选区已失效，请关闭后重新选择"
                    return@launch
                }
                val draft = SelectionDraft(anchor, target.nav, target.capturedUrl, target.articleId)
                val err = validateDraftForWrite(draft, article, epoch)
                if (err != null) {
                    editorSaving = false
                    editorError = err
                    return@launch
                }
                // P0-1/P0-2：保存前核对实时 DOM 正文版本仍与选区锚点一致；失配保留编辑器草稿并提示重选。
                if (!currentDocMatchesHash(anchor.contentHash)) {
                    editorSaving = false
                    editorError = "原文已变化，请重新选择文字后重试"
                    return@launch
                }
                val result = persistNewHighlight(draft, target.draftUuid, color, note, target.nav, epoch)
                result.onSuccess {
                    editorSaving = false
                    editorTarget = null
                    editorError = null
                    showToast("已保存")
                    if (epoch == writeEpoch.get()) {
                        resolveAndApplyForPage(target.nav, fromRetry = false)
                    }
                }.onFailure { e ->
                    editorSaving = false
                    editorError = e.message?.takeIf {
                        it.contains("上限") || it.contains("仅图文") || it.contains("字符") ||
                            it.contains("页面") || it.contains("文章") || it.contains("原文") ||
                            it.contains("失效")
                    } ?: "保存失败，请重试"
                }
            } else {
                val ann = target.annotation
                if (ann == null) {
                    editorSaving = false
                    editorTarget = null
                    return@launch
                }
                val deny = HighlightWriteGate.denyReasonForMutation(
                    expectedArticleId = ann.articleId,
                    currentArticleId = effectiveArticleId(),
                    expectedEpoch = epoch,
                    currentEpoch = writeEpoch.get(),
                )
                if (deny != null) {
                    editorSaving = false
                    editorError = deny
                    return@launch
                }
                val guard = mutationWriteGuard(epoch, ann.articleId)
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        repo.updateAnnotation(
                            id = ann.id,
                            expectedRevision = ann.revision,
                            color = color,
                            note = note,
                            expectedVersion = dataVersion,
                            guard = guard,
                            now = System.currentTimeMillis(),
                        )
                    }
                }
                result.onSuccess { updated ->
                    when (updated) {
                        is AnnotationUpdateResult.Updated -> {
                            editorSaving = false
                            editorTarget = null
                            editorError = null
                            lastHighlightColor = color
                            viewModeStore.saveLastHighlightColor(color)
                            if (epoch == writeEpoch.get()) {
                                annotations = annotations.map { if (it.id == updated.row.id) updated.row else it }
                                showToast("已保存")
                                if (effectiveArticleId() == updated.row.articleId) {
                                    applyFromCachedResolutionAwait()
                                }
                            }
                        }
                        is AnnotationUpdateResult.Rejected -> {
                            editorSaving = false
                            editorError = if (epoch == writeEpoch.get()) updated.reason else "操作已失效，请重试"
                        }
                        AnnotationUpdateResult.Conflict -> {
                            editorSaving = false
                            editorError = "内容已在别处更新，请重新打开"
                            reloadAnnotationsAndApply()
                        }
                        AnnotationUpdateResult.Missing -> {
                            editorSaving = false
                            editorError = "记录不存在，可能已删除"
                            reloadAnnotationsAndApply()
                        }
                        AnnotationUpdateResult.Stale -> {
                            editorSaving = false
                            editorError = "数据已清空，本次修改未保存"
                        }
                    }
                }.onFailure {
                    editorSaving = false
                    editorError = "保存失败，请重试"
                }
            }
        }
    }

    fun changeHighlightColor(ann: ArticleAnnotation, newColor: HighlightColor) {
        if (newColor == ann.colorEnum) return
        val epoch = writeEpoch.incrementAndGet()
        fun current() = HighlightWriteGate.isCallbackCurrent(
            epoch, writeEpoch.get(), ann.articleId, effectiveArticleId(),
        )
        fun optimistic(row: ArticleAnnotation) = HighlightWriteGate.matchesOptimistic(row, ann, newColor)
        annotations = annotations.map {
            if (HighlightWriteGate.sameAnnotation(it, ann) && it.revision == ann.revision) it.copy(color = newColor.key) else it
        }
        fun revertOptimistic() {
            if (!current()) return
            annotations = annotations.map { if (optimistic(it)) ann else it }
        }
        scope.launch {
            if (current() && canInteractPage()) applyFromCachedResolutionAwait()
        }
        scope.launch {
            val deny = HighlightWriteGate.denyReasonForMutation(
                expectedArticleId = ann.articleId,
                currentArticleId = effectiveArticleId(),
                expectedEpoch = epoch,
                currentEpoch = writeEpoch.get(),
            )
            if (deny != null) {
                revertOptimistic()
                if (current()) showToast(deny)
                return@launch
            }
            val guard = mutationWriteGuard(epoch, ann.articleId)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    repo.updateAnnotation(
                        id = ann.id,
                        expectedRevision = ann.revision,
                        color = newColor,
                        note = ann.note,
                        expectedVersion = dataVersion,
                        guard = guard,
                        now = System.currentTimeMillis(),
                    )
                }
            }
            result.onSuccess { updated ->
                when (updated) {
                    is AnnotationUpdateResult.Updated -> {
                        if (current() && HighlightWriteGate.sameAnnotation(updated.row, ann) &&
                            annotations.any { optimistic(it) }
                        ) {
                            lastHighlightColor = newColor
                            viewModeStore.saveLastHighlightColor(newColor)
                            annotations = annotations.map { if (optimistic(it)) updated.row else it }
                            applyFromCachedResolutionAwait()
                            showToast("已改色")
                        }
                    }
                    is AnnotationUpdateResult.Rejected -> {
                        revertOptimistic()
                        if (current()) showToast(updated.reason)
                    }
                    AnnotationUpdateResult.Conflict -> {
                        revertOptimistic()
                        if (current()) {
                            reloadAnnotationsAndApply()
                            showToast("内容已在别处更新，请重新打开")
                        }
                    }
                    AnnotationUpdateResult.Missing -> {
                        // P1-9：先验代次与文章，再改列表；过期则交由当前代次重读库。
                        if (HighlightWriteGate.isCallbackCurrent(epoch, writeEpoch.get(), ann.articleId, effectiveArticleId())) {
                            annotations = annotations.filterNot { HighlightWriteGate.sameAnnotation(it, ann) }
                            showToast("这条高亮已不存在")
                        }
                        if (current()) reloadAnnotationsAndApply()
                    }
                    AnnotationUpdateResult.Stale -> {
                        revertOptimistic()
                        if (current()) {
                            applyFromCachedResolutionAwait()
                            showToast("数据已清空，改色未保存")
                        }
                    }
                }
            }.onFailure {
                revertOptimistic()
                if (current()) {
                    applyFromCachedResolutionAwait()
                    showToast("改色失败，请重试")
                }
            }
        }
    }

    fun deleteHighlight(ann: ArticleAnnotation) {
        val epoch = writeEpoch.incrementAndGet()
        scope.launch {
            val deny = HighlightWriteGate.denyReasonForMutation(
                expectedArticleId = ann.articleId,
                currentArticleId = effectiveArticleId(),
                expectedEpoch = epoch,
                currentEpoch = writeEpoch.get(),
            )
            if (deny != null) {
                if (epoch == writeEpoch.get()) showToast(deny)
                return@launch
            }
            val guard = mutationWriteGuard(epoch, ann.articleId)
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    repo.deleteAnnotation(ann.id, ann.revision, dataVersion, guard = guard)
                }.getOrDefault(false)
            }
            if (ok) {
                // P1-9：先验代次与文章，再改列表/详情；过期但已落库时由当前代次重读库。
                if (HighlightWriteGate.isCallbackCurrent(epoch, writeEpoch.get(), ann.articleId, effectiveArticleId())) {
                    annotations = annotations.filterNot { it.id == ann.id }
                    createdBarInfo = createdBarInfo?.takeIf { it.annotationId != ann.id }
                    detailIds = detailIds?.filterNot { it == ann.id }?.takeIf { it.isNotEmpty() }
                    if (detailIds == null) detailLink = null
                    showToast("已删除")
                    applyFromCachedResolutionAwait()
                } else {
                    reloadAnnotationsAndApply()
                }
            } else if (epoch == writeEpoch.get()) {
                showToast("删除失败，请重试")
            }
        }
    }

    fun undoCreatedHighlight(info: CreatedHighlightInfo) {
        if (createdBarInfo != info) return
        createdBarInfo = null
        val epoch = writeEpoch.incrementAndGet()
        val expectedArticleId = activeArticleAtomic.get()
        scope.launch {
            val target = annotations.firstOrNull { it.id == info.annotationId }
            val articleId = target?.articleId ?: expectedArticleId
            if (target != null) {
                val deny = HighlightWriteGate.denyReasonForMutation(
                    expectedArticleId = target.articleId,
                    currentArticleId = effectiveArticleId(),
                    expectedEpoch = epoch,
                    currentEpoch = writeEpoch.get(),
                )
                if (deny != null) {
                    if (epoch == writeEpoch.get()) showToast(deny)
                    return@launch
                }
            }
            val guard = target?.let { mutationWriteGuard(epoch, it.articleId) }
                ?: mutationWriteGuard(epoch, expectedArticleId)
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    repo.deleteAnnotation(info.annotationId, info.revision, dataVersion, guard = guard)
                }.getOrDefault(false)
            }
            if (ok) {
                // P1-9：先验代次与文章，再改列表；过期但已落库时由当前代次重读库。
                if (HighlightWriteGate.isCallbackCurrent(epoch, writeEpoch.get(), articleId, effectiveArticleId())) {
                    annotations = annotations.filterNot { it.id == info.annotationId }
                    showToast("已撤销")
                    applyFromCachedResolutionAwait()
                } else {
                    reloadAnnotationsAndApply()
                }
            } else if (epoch == writeEpoch.get()) {
                showToast("撤销失败，可能已编辑或删除")
            }
        }
    }

    fun jumpToAnnotation(ann: ArticleAnnotation) {
        val resolved = anchorResults[ann.uuid] as? AnchorResult.Resolved
        if (resolved == null) {
            showToast("原文已变化，暂无法定位，可在编辑中查看、复制或删除")
            return
        }
        if (!canInteractPage()) {
            showToast("请先返回原文")
            return
        }
        val key = keyToId.entries.firstOrNull { it.value == ann.id }?.key
        if (key == null) {
            showToast("原文已变化，暂无法定位，可在编辑中查看、复制或删除")
            return
        }
        showHighlightList = false
        takeReaderControl()
        freezeChromeFor(500L)
        scope.launch {
            val wv = webViewRef ?: return@launch
            val page = navigation
            val jumpStartedAt = SystemClock.elapsedRealtime()
            var raw = evaluateJsAwait(wv, HighlightJsPolicy.scriptScrollToKey(key, currentDocFp), 2000)
            var obj = parseJsonObject(raw)
            var stale = obj?.optBoolean("stale", false) == true
            if (stale) {
                // P0-1：DOM 正文版本失配时绝不用旧键错跳；先按当前 DOM 重算定位，再尝试一次。
                Log.d(HL_LOG_TAG, "jump stale re-resolve page=$page")
                resolveAndApplyForPage(page, fromRetry = true, allowStaleRetry = false)
                if (page != navigation || !canInteractPage()) return@launch
                val newKey = keyToId.entries.firstOrNull { it.value == ann.id }?.key
                if (newKey != null) {
                    val retryStartedAt = SystemClock.elapsedRealtime()
                    raw = evaluateJsAwait(wv, HighlightJsPolicy.scriptScrollToKey(newKey, currentDocFp), 2000)
                    obj = parseJsonObject(raw)
                    Log.d(
                        HL_LOG_TAG,
                        "jump retry ms=${SystemClock.elapsedRealtime() - retryStartedAt} found=${obj?.optBoolean("found", false)}",
                    )
                }
            }
            val returnedFp = obj?.optString("fp", "").orEmpty()
            val fpOk = returnedFp.isEmpty() || returnedFp == currentDocFp
            Log.d(
                HL_LOG_TAG,
                "jump ms=${SystemClock.elapsedRealtime() - jumpStartedAt} found=${obj?.optBoolean("found", false)} stale=$stale fpOk=$fpOk",
            )
            if (obj?.optBoolean("found") != true || !fpOk) {
                showToast("原文已变化，暂无法定位，可在编辑中查看、复制或删除")
            }
        }
    }

    suspend fun consumeMarkTap() {
        val wv = webViewRef ?: return
        val page = navigation
        val raw = evaluateJsAwait(wv, HighlightJsPolicy.scriptConsumeLastTap(), 2500) ?: return
        val obj = parseJsonObject(raw) ?: return
        if (!obj.optBoolean("ok") || !obj.optBoolean("trusted")) return
        val age = obj.optLong("ageMs", 99999L)
        if (age < 0L || age > 2000L) return
        if (page != navigation || !canInteractPage()) return
        // P0-1：点击缓存必须来自当前 DOM 版本；版本失配则忽略并触发重算，绝不按旧键错显。
        val tapFp = obj.optString("fp", "")
        if (tapFp.isEmpty() || tapFp != currentDocFp) {
            keyToId = emptyMap()
            scope.launch {
                delay(40L)
                if (page == navigation && canInteractPage()) resolveAndApplyForPage(page, fromRetry = true)
            }
            return
        }
        val keysArr = obj.optJSONArray("keys") ?: return
        val ids = ArrayList<Long>()
        for (i in 0 until keysArr.length()) {
            val id = keyToId[keysArr.optString(i)] ?: continue
            if (!ids.contains(id)) ids.add(id)
        }
        if (ids.isEmpty()) return
        val matched = ids.mapNotNull { id -> annotations.firstOrNull { it.id == id } }
        if (matched.isEmpty()) return
        detailLink = HtmlSafety.safeHttpUrl(obj.optString("linkHref").takeIf { it.isNotBlank() })
        detailIds = matched.map { it.id }
        showHighlightList = false
    }

    fun handleIncomingSignal(raw: String?, fallbackBridge: Boolean) {
        val type = HighlightJsPolicy.validateSignal(raw, fallbackBridge = fallbackBridge) ?: return
        if (!allowedSignal()) return
        if (!canInteractPage()) return
        when (type) {
            "sel_changed" -> {
                val seq = selectionReqSeq.incrementAndGet()
                scope.launch {
                    val draft = runCatching { captureSelectionDraftWithRetry() }.getOrNull()
                    if (seq != selectionReqSeq.get() || !canInteractPage()) return@launch
                    if (draft != null) {
                        selectionSnapshot = draft
                        selectionDraftUuid = UUID.randomUUID().toString()
                        selectionBarVisible = true
                        freezeChromeFor(600L)
                    }
                }
            }
            "sel_cleared" -> {
                selectionReqSeq.incrementAndGet()
                scope.launch {
                    delay(150L)
                    if (!submittingSelection && selectionBarVisible) {
                        selectionBarVisible = false
                        selectionSnapshot = null
                        selectionDraftUuid = null
                    }
                }
            }
            "mark_tap" -> scope.launch { consumeMarkTap() }
            "dom_mutated" -> {
                // P0-1：JS 已立即失效旧 <mark>；原生立刻作废旧键表并按当前 DOM 重算定位，
                // 不再受初始动态重试次数上限影响（原位改字/局部重建后也能及时重算或转未定位）。
                keyToId = emptyMap()
                mutationResolveJob?.cancel()
                val page = navigation
                mutationResolveJob = scope.launch {
                    delay(80L)
                    if (page == navigation && canInteractPage()) {
                        resolveAndApplyForPage(page, fromRetry = true)
                    }
                }
            }
        }
    }

    fun handleFallbackAction(action: String) {
        when (action) {
            "highlight" -> {
                if (submittingSelection) return
                val cached = selectionSnapshot
                if (cached == null) {
                    scope.launch {
                        val draft = runCatching { captureSelectionDraftWithRetry() }.getOrNull() ?: return@launch
                        val epoch = writeEpoch.incrementAndGet()
                        val err = validateDraftForWrite(draft, article, epoch)
                        if (err != null) {
                            showToast(err)
                            return@launch
                        }
                        val uuid = UUID.randomUUID().toString()
                        submittingSelection = true
                        val result = persistNewHighlight(draft, uuid, lastHighlightColor, "", draft.nav, epoch)
                        result.onSuccess { created ->
                            if (epoch != writeEpoch.get()) {
                                submittingSelection = false
                                return@onSuccess
                            }
                            finishSelectionUi()
                            createdBarInfo = CreatedHighlightInfo(created.id, created.revision, created.uuid)
                            resolveAndApplyForPage(draft.nav, false)
                        }.onFailure {
                            submittingSelection = false
                            if (epoch == writeEpoch.get()) showToast("保存失败，请重试")
                        }
                    }
                } else {
                    submitSelectionWithColor(lastHighlightColor)
                }
            }
            "note" -> {
                if (selectionSnapshot != null) openEditorFromSelection()
                else scope.launch {
                    val draft = runCatching { captureSelectionDraftWithRetry() }.getOrNull() ?: return@launch
                    val err = validateDraftForWrite(draft, article)
                    if (err != null) {
                        showToast(err)
                        return@launch
                    }
                    finishSelectionUi()
                    editorError = null
                    editorSaving = false
                    editorTarget = EditorTarget(
                        isNew = true,
                        annotation = null,
                        quote = draft.anchor.quote,
                        color = lastHighlightColor,
                        note = "",
                        draftUuid = UUID.randomUUID().toString(),
                        anchor = draft.anchor,
                        nav = draft.nav,
                        capturedUrl = draft.capturedUrl,
                        articleId = draft.articleId,
                    )
                }
            }
            "copy" -> {
                val cached = selectionSnapshot
                if (cached != null && cached.anchor.contentHash == currentDocHash) {
                    copyPlainText("摘录", cached.anchor.quote)
                    showToast("已复制摘录")
                } else scope.launch {
                    val draft = runCatching { captureSelectionDraftWithRetry() }.getOrNull() ?: return@launch
                    copyPlainText("摘录", draft.anchor.quote)
                    showToast("已复制摘录")
                }
            }
        }
    }

    fun installFallbackSignalBridge(wv: WebView) {
        if (fallbackBridgeInstalled) {
            hlChannelReady = true
            return
        }
        try {
            wv.addJavascriptInterface(
                SignalOnlyBridge { type -> handleIncomingSignal(type, fallbackBridge = true) },
                HighlightJsPolicy.FALLBACK_SIGNAL_OBJECT,
            )
            fallbackBridgeInstalled = true
            hlChannelReady = true
            Log.w(HL_LOG_TAG, "fallback signal bridge installed")
        } catch (e: Exception) {
            Log.w(HL_LOG_TAG, "fallback signal bridge failed: ${e.javaClass.simpleName}")
        }
    }

    fun prepareHighlightChannel(wv: WebView) {
        if (hlChannelReady) return
        if (supportsWebMessageListener) {
            val rules = linkedSetOf<String>()
            HighlightJsPolicy.originRuleForUrl(originalUrl.ifBlank { fallbackUrl })?.let { rules.add(it) }
            rules.add(HighlightJsPolicy.OFFLINE_ORIGIN)
            val normalizedRules = rules.map { normalizeOrigin(it) }.toSet()
            try {
                WebViewCompat.addWebMessageListener(
                    wv,
                    HighlightJsPolicy.SIGNAL_OBJECT,
                    rules,
                    object : WebViewCompat.WebMessageListener {
                        override fun onPostMessage(
                            view: WebView,
                            message: WebMessageCompat,
                            sourceOrigin: Uri,
                            isMainFrame: Boolean,
                            replyProxy: JavaScriptReplyProxy,
                        ) {
                            if (!isMainFrame) return
                            if (message.type != WebMessageCompat.TYPE_STRING) return
                            if (normalizeOrigin(sourceOrigin.toString()) !in normalizedRules) return
                            handleIncomingSignal(message.data, fallbackBridge = false)
                        }
                    },
                )
                hlChannelReady = true
                return
            } catch (e: Exception) {
                Log.w(HL_LOG_TAG, "addWebMessageListener failed: ${e.javaClass.simpleName}")
            }
        }
        // 主通道不可用或注册抛错时，改用只暴露 signal(type) 的降级桥，保证高亮/批注/复制信号不断链。
        installFallbackSignalBridge(wv)
    }

    fun loadOfflineSnapshot(page: Int, snapshot: ArticleSnapshot) {
        if (page != navigation) return
        val wv = webViewRef ?: return
        val id = effectiveArticleId()
        if (id <= 0L) return
        offlineSnapshot = snapshot
        offlineMode = true
        webError = false
        pageLoadFailed = false
        loading = true
        pageLoaded = false
        resetHighlightPageState()
        currentPageUrl = ArticleSnapshotStore.virtualUrl(id)
        wv.stopLoading()
        wv.loadUrl(ArticleSnapshotStore.virtualUrl(id))
    }

    fun handleOnlinePageFailure(page: Int) {
        if (page != navigation) return
        val id = effectiveArticleId()
        val wv = webViewRef
        if (id > 0L && wv != null) {
            scope.launch {
                val valid = withContext(Dispatchers.IO) { runCatching { repo.getValidSnapshot(id) }.getOrNull() }
                if (page != navigation) return@launch
                if (valid != null) {
                    loadOfflineSnapshot(page, valid)
                } else {
                    offlineMode = false
                    pageLoadFailed = true
                    loading = false
                    webError = true
                    pageLoaded = false
                    resetHighlightPageState()
                    markAllUnresolved(HighlightAnchorEngine.UnresolvedReason.CONTENT_CHANGED)
                }
            }
        } else {
            offlineMode = false
            pageLoadFailed = true
            loading = false
            webError = true
            pageLoaded = false
            resetHighlightPageState()
            markAllUnresolved(HighlightAnchorEngine.UnresolvedReason.LOAD_FAILED)
        }
    }

    fun startLoadTimeout(page: Int) {
        loadTimeoutJob?.cancel()
        loadTimeoutJob = scope.launch {
            delay(20_000L)
            if (page == navigation && loading && !pageLoaded) {
                pageLoadFailed = true
                handleOnlinePageFailure(page)
            }
        }
    }

    fun ensureZoomInjected(view: WebView?, page: Int) {
        val pw = view as? ProgressWebView ?: return
        if (pw.zoomInjectedNav == page) return
        pw.zoomInjectedNav = page
        installImageZoomJs(view)
    }

    fun ensureThemeInjected(view: WebView?, page: Int, dark: Boolean) {
        val pw = view as? ProgressWebView ?: return
        if (pw.themeInjectedNav == page && pw.themeInjectedDark == dark) return
        pw.themeInjectedNav = page
        pw.themeInjectedDark = dark
        installReaderThemeJs(view, dark)
    }

    fun ensureHighlightEngine(wv: WebView, page: Int) {
        val pw = wv as? ProgressWebView
        if (pw != null && pw.hlEngineNav == page) return
        if (pw != null) pw.hlEngineNav = page
        installHighlightCss(wv)
        installHighlightEngine(wv)
    }

    /**
     * 0 条高亮页：跳过 extractDoc/applySegments/观察器重注入等无意义工作；
     * 延后到首屏就绪后再安装选区引擎、提取正文并捕获离线快照（不占首屏关键路径）。
     */
    fun scheduleEmptyPageSetup(page: Int) {
        highlightRetryJob?.cancel()
        highlightRetryJob = scope.launch {
            delay(350L)
            if (page != navigation || !pageLoaded || webError || !canInteractPage()) return@launch
            val wv = webViewRef ?: return@launch
            if (annotations.isNotEmpty()) {
                ensureHighlightEngine(wv, page)
                resolveAndApplyForPage(page, fromRetry = false)
                return@launch
            }
            ensureHighlightEngine(wv, page)
            val seq = restoreReqSeq.incrementAndGet()
            val raw = evaluateJsAwait(wv, HighlightJsPolicy.scriptExtractDoc(), 6000)
            if (seq != restoreReqSeq.get() || page != navigation || !pageLoaded || webError || !canInteractPage()) return@launch
            val obj = parseJsonObject(raw) ?: return@launch
            if (!obj.optBoolean("ok")) return@launch
            val norm = obj.optString("normText")
            if (norm.isEmpty()) return@launch
            val hash = withContext(Dispatchers.Default) { HighlightAnchorEngine.contentHash(norm) }
            val fp = obj.optString("fp").ifEmpty {
                withContext(Dispatchers.Default) { HighlightAnchorEngine.contentFingerprint(norm) }
            }
            currentDocHash = hash
            currentDocLen = norm.length
            currentDocFp = fp
            docGen.incrementAndGet()
            if (!offlineMode && norm.length >= 20 && offlineSnapshot?.contentHash != hash) {
                captureSnapshotCore(page)
            }
        }
    }

    fun startHighlightForPage(page: Int, targetPage: Boolean) {
        if (page != navigation || webError || !pageLoaded) return
        if (!targetPage) return
        val wv = webViewRef ?: return
        if (!highlightDataLoaded) {
            pendingResolvePage = page
            return
        }
        pendingResolvePage = -1
        if (annotations.isEmpty()) {
            scheduleEmptyPageSetup(page)
            return
        }
        ensureHighlightEngine(wv, page)
        scope.launch { resolveAndApplyForPage(page, fromRetry = false) }
    }

    LaunchedEffect(pageLoaded, highlightDataLoaded, navigation) {
        val p = pendingResolvePage
        if (p >= 0 && p == navigation && pageLoaded && highlightDataLoaded && !webError && canInteractPage()) {
            pendingResolvePage = -1
            val wv = webViewRef ?: return@LaunchedEffect
            if (annotations.isEmpty()) {
                scheduleEmptyPageSetup(p)
            } else {
                ensureHighlightEngine(wv, p)
                resolveAndApplyForPage(p, fromRetry = false)
            }
        }
    }

    // 导航、重新加载和返回原文各自恢复一次。提示条布局、图片和异步正文都会改变滚动范围。
    LaunchedEffect(navigation, pageLoaded, article?.id, currentPageUrl, originalUrl, userInteracted) {
        if (!pageLoaded || webError || userInteracted || articleId <= 0L) return@LaunchedEffect
        if (!ReadingProgressUrlPolicy.shouldTrackProgress(currentPageUrl, originalUrl)) return@LaunchedEffect
        val view = webViewRef ?: return@LaunchedEffect
        val target = latestPercent ?: return@LaunchedEffect
        if (target <= 0) return@LaunchedEffect
        val page = navigation
        restoring = true
        try {
            // 首次可滚动即定位，短时间内校正重排。用户输入、离开原文或换页时立即让出控制。
            repeat(32) {
                if (userInteracted || page != navigation || !pageLoaded || webError ||
                    !ReadingProgressUrlPolicy.shouldTrackProgress(view.url, originalUrl)
                ) return@LaunchedEffect
                val offset = ReadingProgressPolicy.restoreOffset(
                    target, view.verticalScrollRange(), view.verticalScrollExtent(),
                )
                if (offset != null) {
                    if (view.scrollY != offset) view.scrollTo(view.scrollX, offset)
                    restoredBannerPercent = target
                }
                delay(80)
            }
        } finally {
            if (page == navigation) restoring = false
        }
    }

    // 系统栏切换期间视口会临时变高，Chromium 会把文末位置向上截断。原文和子页都按原像素恢复。
    LaunchedEffect(savedScrollY, navigation, pageLoaded) {
        val y = savedScrollY ?: return@LaunchedEffect
        val view = webViewRef ?: return@LaunchedEffect
        val page = navigation
        repeat(12) {
            delay(80)
            if (savedScrollY == null || navigation != page || !pageLoaded) return@LaunchedEffect
            if (view.scrollY != y) view.scrollTo(view.scrollX, y)
        }
        savedScrollY = null
    }

    // 首屏加载：仅已入库图文支持离线快照与高亮；无网络且快照有效时直接进入离线隔离模式。
    // 首屏优化：文章记录一到即开始加载 URL，不再等待批注/快照查询（二者并行加载）。
    LaunchedEffect(articleLoaded, webViewRef) {
        if (!articleLoaded) return@LaunchedEffect
        val wv = webViewRef ?: return@LaunchedEffect
        if (initialLoadTriggered) return@LaunchedEffect
        initialLoadTriggered = true
        prepareHighlightChannel(wv)
        val loaded = article
        val onlineUrl = loaded?.url?.ifBlank { fallbackUrl } ?: fallbackUrl
        if (loaded != null && loaded.itemTypeEnum == ItemType.ARTICLE) {
            originalUrl = onlineUrl.ifBlank { originalUrl }
            val network = hasNetworkConnection(context)
            if (!network) {
                // 断网时才等待快照加载完成（通常极快）再决定离线/错误页
                val snap = withTimeoutOrNull(1500L) {
                    while (!highlightDataLoaded) delay(20)
                    offlineSnapshot
                } ?: offlineSnapshot
                if (snap != null) {
                    loadOfflineSnapshot(navigation, snap)
                } else {
                    loading = false
                    webError = true
                    pageLoaded = false
                    markAllUnresolved(HighlightAnchorEngine.UnresolvedReason.ROOT_MISSING)
                }
                return@LaunchedEffect
            }
            offlineMode = false
            webError = false
            pageLoadFailed = false
            loading = true
            pageLoaded = false
            if (onlineUrl.isNotBlank()) {
                wv.loadUrl(onlineUrl)
            } else {
                loading = false
                webError = true
            }
        } else if (onlineUrl.isNotBlank()) {
            offlineMode = false
            webError = false
            pageLoadFailed = false
            loading = true
            pageLoaded = false
            wv.loadUrl(onlineUrl)
        } else {
            loading = false
            webError = true
            pageLoaded = false
        }
    }

    LaunchedEffect(createdBarInfo?.annotationId, createdBarInfo?.revision) {
        val info = createdBarInfo ?: return@LaunchedEffect
        delay(3000L)
        if (createdBarInfo == info) createdBarInfo = null
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                flushProgress()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(Unit) {
        onDispose {
            flushProgress()
            snapshotJob?.cancel()
            highlightRetryJob?.cancel()
            mutationResolveJob?.cancel()
            loadTimeoutJob?.cancel()
            pendingJob?.cancel()
            webViewRef?.let { wv ->
                try {
                    wv.onScrollProgress = null
                    wv.onScrollChangedForChrome = null
                    wv.beforeConfigurationChange = null
                    wv.onFallbackAction = null
                    wv.canHostSelectionMenu = null
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    wv.clearHistory()
                    wv.clearCache(false)
                    wv.removeAllViews()
                    wv.destroy()
                } catch (_: Exception) {
                }
            }
            webViewRef = null
            // 释放页面状态引用，避免退出阅读页后残留内存增长（H12 退出增量 ≤10 MiB）。
            annotations = emptyList()
            anchorResults = emptyMap()
            anchorResultsFp = null
            keyToId = emptyMap()
            offlineSnapshot = null
            exportSnapshot = null
            selectionSnapshot = null
            editorTarget = null
            detailIds = null
            createdBarInfo = null
        }
    }

    BackHandler {
        val wv = webViewRef
        if (selectionBarVisible) {
            finishSelectionUi()
        } else if (!webError && !offlineMode && wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            activity?.finish()
        }
    }

    fun retryWeb() {
        val wv = webViewRef ?: return
        val target = originalUrl.ifBlank { fallbackUrl }
        if (target.isBlank()) return
        offlineMode = false
        webError = false
        pageLoadFailed = false
        loading = true
        pageLoaded = false
        resetHighlightPageState()
        wv.stopLoading()
        wv.loadUrl(target)
    }

    fun openInBrowser() {
        val target = originalUrl.ifBlank { fallbackUrl }
        if (target.isBlank()) return
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
        } catch (_: Exception) {
        }
    }

    val mediaType = display.itemTypeEnum
    if (articleLoaded && mediaType != ItemType.ARTICLE) {
        MediaReaderContent(
            article = display,
            repo = repo,
            onBack = onBack,
            onOpenShare = { updated ->
                exportSnapshot = updated
            },
            onOpenAi = { showAidSheet = true },
            onRelinked = { updated ->
                // 仅在发布结果确实仍是当前目标记录时才刷新页面，杜绝选错原件串到其它条目
                if (updated.id == display.id) article = updated
            },
        )
    } else if (!articleLoaded && initialItemType.isNotBlank() && initialItemType != ItemType.ARTICLE.key) {
        Box(Modifier.fillMaxSize()) {
            AmbientBackground()
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator(color = AppColors.Primary, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                Spacer(Modifier.height(Spacing.sm))
                Text("正在打开资料…", color = AppColors.TextMuted, style = AppText.Meta)
            }
        }
    } else {
    Box(Modifier.fillMaxSize()) {
        AmbientBackground()
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            val progressPct = latestPercent
            val onShareClick: () -> Unit = {
                flushProgress()
                val snap = display.copy(
                    progressPercent = latestPercent ?: ReadingProgressPolicy.normalize(display.progressPercent),
                    lastReadAt = System.currentTimeMillis(),
                )
                // P1-8：不再打开面板时冻结定位映射；改为传入实时解析回调，点击格式生成文件前重验。
                exportSnapshot = snap
            }
            val copyLink: () -> Unit = {
                try {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("原文链接", originalUrl))
                    Toast.makeText(context, "已复制原文链接", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {
                }
            }
            if (headerCollapsed) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .background(AppColors.Background),
                ) {
                    ReadingProgressBar(
                        percent = progressPct ?: 0,
                        modifier = Modifier.fillMaxWidth(),
                        height = 3.dp,
                        tint = AppColors.Accent,
                    )
                }
            } else {
                SharedReaderTopBar(
                    onBack = onBack,
                    title = if (webError) display.title.ifBlank { "微信公众号文章" } else null,
                    subtitle = if (webError) {
                        buildString {
                            append(display.account.ifBlank { "mp.weixin.qq.com" })
                            append(" · ")
                            append(DateFormats.formatDateTime(display.publishTime ?: display.createdAt))
                        }
                    } else {
                        null
                    },
                    progressPercent = if (webError) null else progressPct,
                    progressText = if (webError) null else progressPct?.let { "$it%" },
                    onShare = null,
                    onHighlight = { showHighlightList = true },
                    highlightCount = annotations.size,
                    onAi = { showAidSheet = true },
                    menuItems = listOf(
                        ReaderMenuItem("导出分享") { onShareClick() },
                        ReaderMenuItem("用浏览器打开") { openInBrowser() },
                        ReaderMenuItem("回到顶部") { jumpToTop() },
                        ReaderMenuItem("复制原文链接") { copyLink() },
                    ),
                    showDivider = true,
                )
            }

            // 自动续读静默提示条（44-48dp 实色 surface2 + 底部发丝线）
            AnimatedVisibility(
                visible = !headerCollapsed && restoredBannerPercent != null,
                enter = fadeIn(tween(Motion.FAST)),
                exit = fadeOut(tween(Motion.QUICK)),
            ) {
                val pct = restoredBannerPercent
                if (pct != null) {
                    val topInteraction = remember { MutableInteractionSource() }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(AppColors.Surface2)
                            .semantics { contentDescription = "已回到上次阅读位置 $pct%" },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(Sizes.minTouch)
                                .padding(start = Spacing.lg, end = Spacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "已回到上次阅读位置 $pct%",
                                color = AppColors.TextSecondary,
                                style = AppText.Meta,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier = Modifier
                                    .heightIn(min = Sizes.minTouch)
                                    .widthIn(min = Sizes.minTouch)
                                    .clip(RoundedCornerShape(Radius.sm))
                                    .clickable(
                                        interactionSource = topInteraction,
                                        indication = ripple(color = AppColors.Accent),
                                        role = Role.Button,
                                        onClick = { jumpToTop() },
                                    )
                                    .semantics { contentDescription = "回到顶部" }
                                    .padding(horizontal = Spacing.md),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "回到顶部",
                                    color = AppColors.Accent,
                                    style = AppText.Meta,
                                    fontWeight = FontWeight.W600,
                                )
                            }
                        }
                        HairlineDivider()
                    }
                }
            }

            // 离线正文静默横幅：仅离线隔离模式显示，绝不宣称不存在的离线版本
            if (offlineMode && !webError) {
                val savedAt = offlineSnapshot?.savedAt
                if (savedAt != null) {
                    val retryInteraction = remember { MutableInteractionSource() }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(AppColors.Surface2)
                            .semantics { contentDescription = "当前离线正文，保存于 ${DateFormats.formatMonthDayTime(savedAt)}" },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = Sizes.minTouch)
                                .padding(start = Spacing.lg, end = Spacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "离线正文 · 保存于 ${DateFormats.formatMonthDayTime(savedAt)}",
                                color = AppColors.TextSecondary,
                                style = AppText.Meta,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier = Modifier
                                    .heightIn(min = Sizes.minTouch)
                                    .widthIn(min = Sizes.minTouch)
                                    .clip(RoundedCornerShape(Radius.sm))
                                    .clickable(
                                        interactionSource = retryInteraction,
                                        indication = ripple(color = AppColors.Accent),
                                        role = Role.Button,
                                        onClick = { retryWeb() },
                                    )
                                    .semantics { contentDescription = "重新加载原文" }
                                    .padding(horizontal = Spacing.md),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "重新加载原文",
                                    color = AppColors.Accent,
                                    style = AppText.Meta,
                                    fontWeight = FontWeight.W600,
                                    maxLines = 1,
                                )
                            }
                        }
                        HairlineDivider()
                    }
                }
            }

            // WebView 原文区域：全宽直角无外框
            Box(Modifier.fillMaxWidth().weight(1f)) {
                val isDark = AppTheme.isDark
                val latestIsDark = rememberUpdatedState(isDark)
                val lastThemeApplied = remember { arrayOfNulls<Any>(2) }
                val readerContext = remember(context) { ReaderWebContext(context, isDark) }
                AndroidView(
                    factory = {
                        ProgressWebView(readerContext).apply {
                            setBackgroundColor(ReaderThemePolicy.webViewBackgroundArgb(latestIsDark.value))
                            beforeConfigurationChange = {
                                if (pageLoaded && !restoring && savedScrollY == null && scrollY > 0) {
                                    savedScrollY = scrollY
                                }
                            }
                            setOnTouchListener { _, event ->
                                if (event.actionMasked == MotionEvent.ACTION_DOWN) takeReaderControl()
                                false
                            }
                            setOnGenericMotionListener { _, event ->
                                if (event.actionMasked == MotionEvent.ACTION_SCROLL) takeReaderControl()
                                false
                            }
                            setOnKeyListener { _, _, _ ->
                                takeReaderControl()
                                false
                            }
                            onFallbackAction = { action -> handleFallbackAction(action) }
                            canHostSelectionMenu = { canInteractPage() }
                            onScrollProgress = { p -> recordScroll(p) }
                            onScrollChangedForChrome = { y, oldY ->
                                if (pageLoaded && !restoring && savedScrollY == null && !webError &&
                                    !selectionBarVisible &&
                                    SystemClock.elapsedRealtime() >= freezeChromeUntil.get()
                                ) {
                                    val changed = collapsePolicy.onScroll(y, oldY, SystemClock.elapsedRealtime())
                                    if (changed != null) headerCollapsed = changed
                                }
                            }
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): WebResourceResponse? {
                                    val uri = request?.url ?: return null
                                    if (!offlineMode) return null
                                    val id = effectiveArticleId()
                                    val virtual = if (id > 0L) ArticleSnapshotStore.virtualUrl(id) else ""
                                    if (uri.toString() == virtual && virtual.isNotEmpty()) {
                                        val snap = offlineSnapshot
                                        val file = snap?.let { runCatching { repo.snapshotFile(it) }.getOrNull() }
                                        if (file != null && file.isFile) {
                                            return try {
                                                WebResourceResponse(
                                                    "text/html",
                                                    "UTF-8",
                                                    200,
                                                    "OK",
                                                    mapOf("Cache-Control" to "no-store"),
                                                    FileInputStream(file),
                                                )
                                            } catch (_: Exception) {
                                                WebResourceResponse(
                                                    "text/plain", "UTF-8", 500, "Error",
                                                    mapOf("Cache-Control" to "no-store"),
                                                    ByteArrayInputStream(ByteArray(0)),
                                                )
                                            }
                                        }
                                        return WebResourceResponse(
                                            "text/plain", "UTF-8", 404, "Not Found",
                                            mapOf("Cache-Control" to "no-store"),
                                            ByteArrayInputStream(ByteArray(0)),
                                        )
                                    }
                                    // 离线模式硬阻断一切其它请求（外网脚本/图片/字体/XHR/iframe 全部 403 空流）
                                    return WebResourceResponse(
                                        "text/plain", "UTF-8", 403, "Forbidden",
                                        mapOf("Cache-Control" to "no-store"),
                                        ByteArrayInputStream(ByteArray(0)),
                                    )
                                }

                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val uri = request?.url ?: return false
                                    if (offlineMode) return true
                                    val scheme = uri.scheme?.lowercase()
                                    if (scheme == "http" || scheme == "https" || scheme == "about") {
                                        // Chromium 可能先将滚动位置归零，再通知 onPageStarted。
                                        if (request.isForMainFrame &&
                                            !ReadingProgressUrlPolicy.shouldTrackProgress(uri.toString(), originalUrl)
                                        ) {
                                            flushProgress()
                                            pageLoaded = false
                                        }
                                        return false
                                    }
                                    return try {
                                        view?.context?.startActivity(Intent(Intent.ACTION_VIEW, uri))
                                        true
                                    } catch (_: Exception) {
                                        true
                                    }
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    val newUrl = url ?: view?.url
                                    val wasOriginalPage = ReadingProgressUrlPolicy.shouldTrackProgress(currentPageUrl, originalUrl)
                                    val newIsOriginalPage = ReadingProgressUrlPolicy.shouldTrackProgress(newUrl, originalUrl)
                                    if (wasOriginalPage) {
                                        // 离开/刷新原文章前先保存尚未落库的进度；若是跳转到子页面则隐藏续读提示
                                        flushProgress()
                                        if (!newIsOriginalPage) restoredBannerPercent = null
                                    }
                                    if (newUrl != null) currentPageUrl = newUrl
                                    loading = true
                                    webError = false
                                    pageLoadFailed = false
                                    pageLoaded = false
                                    navigation++
                                    navAtomic.set(navigation.toLong())
                                    (view as? ProgressWebView)?.let {
                                        it.zoomInjectedNav = -1
                                        it.themeInjectedNav = -1
                                        it.hlEngineNav = -1
                                    }
                                    pageLoadStartedAt.set(SystemClock.elapsedRealtime())
                                    Log.d(HL_LOG_TAG, "pageStart nav=$navigation")
                                    savedScrollY = null
                                    expandReaderChrome()
                                    restoring = newIsOriginalPage
                                    userInteracted = false
                                    resetHighlightPageState()
                                    showHighlightList = false
                                    pageCheckSeq.incrementAndGet()
                                    loadTimeoutJob?.cancel()
                                    loadTimeoutJob = null
                                    if (!offlineMode) startLoadTimeout(navigation)
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    val visibleUrl = view?.url
                                    if (url != null && visibleUrl != null &&
                                        !ReadingProgressUrlPolicy.shouldTrackProgress(url, visibleUrl)
                                    ) return
                                    currentPageUrl = url ?: view?.url
                                    loading = false
                                    val page = navigation
                                    if (webError || pageLoadFailed || page != navigation) return
                                    val targetPage = isTargetPageUrl(view?.url ?: currentPageUrl)
                                    // 基础脚本每页只注入一次；高亮引擎在确定有批注或延后到首屏就绪后安装。
                                    ensureZoomInjected(view, page)
                                    ensureThemeInjected(view, page, latestIsDark.value)
                                    loading = false
                                    pageLoaded = !webError
                                    Log.d(
                                        HL_LOG_TAG,
                                        "pageReady nav=$page ms=${SystemClock.elapsedRealtime() - pageLoadStartedAt.get()} offline=$offlineMode",
                                    )
                                    if ((latestPercent ?: 0) <= 0) restoring = false
                                    if (offlineMode) {
                                        startHighlightForPage(page, targetPage)
                                        return
                                    }
                                    // 微信异常页检测：命中异常页绝不恢复高亮/捕获快照，有快照则自动切离线
                                    val checkSeq = pageCheckSeq.incrementAndGet()
                                    var handled = false
                                    val handleBad = {
                                        if (!handled && checkSeq == pageCheckSeq.get() && page == navigation) {
                                            handled = true
                                            pageLoadFailed = true
                                            loading = false
                                            pageLoaded = false
                                            handleOnlinePageFailure(page)
                                        }
                                    }
                                    val finishOnlineReady = {
                                        if (!handled && checkSeq == pageCheckSeq.get() && page == navigation) {
                                            handled = true
                                            startHighlightForPage(page, targetPage)
                                        }
                                    }
                                    scope.launch {
                                        delay(1500L)
                                        handleBad()
                                    }
                                    view?.evaluateJavascript(
                                        "(function(){try{return (document.body?document.body.innerText:'').slice(0,400)}catch(e){return ''}})()",
                                    ) { raw ->
                                        if (checkSeq == pageCheckSeq.get() && page == navigation && !handled) {
                                            val text = raw ?: ""
                                            val bad = listOf(
                                                "参数错误", "Parameter error", "环境异常", "访问过于频繁", "请在微信客户端打开",
                                                "该内容已被发布者删除", "此内容因违规无法查看",
                                            ).any { text.contains(it) }
                                            if (bad) handleBad() else finishOnlineReady()
                                        }
                                    }
                                }

                                override fun onPageCommitVisible(view: WebView?, url: String?) {
                                    super.onPageCommitVisible(view, url)
                                    val page = navigation
                                    if (page <= 0) return
                                    ensureZoomInjected(view, page)
                                    ensureThemeInjected(view, page, latestIsDark.value)
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    errorInfo: WebResourceError?,
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        pageLoaded = false
                                        pageLoadFailed = true
                                        pageCheckSeq.incrementAndGet()
                                        if (offlineMode) {
                                            loading = false
                                            webError = true
                                            resetHighlightPageState()
                                            markAllUnresolved(HighlightAnchorEngine.UnresolvedReason.ROOT_MISSING)
                                        } else {
                                            handleOnlinePageFailure(navigation)
                                        }
                                    }
                                }

                                override fun onReceivedHttpError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    errorResponse: WebResourceResponse?,
                                ) {
                                    if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 200) >= 400) {
                                        pageLoaded = false
                                        pageLoadFailed = true
                                        pageCheckSeq.incrementAndGet()
                                        if (offlineMode) {
                                            loading = false
                                            webError = true
                                            resetHighlightPageState()
                                            markAllUnresolved(HighlightAnchorEngine.UnresolvedReason.ROOT_MISSING)
                                        } else {
                                            handleOnlinePageFailure(navigation)
                                        }
                                    }
                                }
                            }
                            webChromeClient = WebChromeClient()
                            addJavascriptInterface(imageBridge, "XinZhiShiImage")
                            if (!supportsWebMessageListener) {
                                addJavascriptInterface(
                                    SignalOnlyBridge { type -> handleIncomingSignal(type, fallbackBridge = true) },
                                    HighlightJsPolicy.FALLBACK_SIGNAL_OBJECT,
                                )
                                fallbackBridgeInstalled = true
                            }
                            visibility = View.VISIBLE
                        }.also { webViewRef = it }
                    },
                    update = { webView ->
                        readerContext.updateTheme(webView, isDark)
                        webViewRef = webView
                        if (lastThemeApplied[0] !== webView || lastThemeApplied[1] != isDark) {
                            lastThemeApplied[0] = webView
                            lastThemeApplied[1] = isDark
                            (webView as? ProgressWebView)?.let {
                                it.themeInjectedNav = navigation
                                it.themeInjectedDark = isDark
                            }
                            suppressProgress = true
                            installReaderThemeJs(webView, isDark)
                            suppressProgress = false
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = if (webError) 0f else 1f },
                )

                if (loading && !webError) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        AppLoadingState(text = if (offlineMode) "正在打开离线正文…" else "正在加载原文…")
                    }
                }

                if (webError) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(AppColors.Background)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = Spacing.lg, vertical = Spacing.lg),
                    ) {
                        val coverPath = display.coverPath?.takeIf { it.isNotBlank() }
                        if (coverPath != null) {
                            var coverFailed by remember(display.id, coverPath) { mutableStateOf(false) }
                            if (!coverFailed) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(16f / 9f)
                                        .clip(RoundedCornerShape(Radius.md))
                                        .background(AppColors.Surface2)
                                        .clickable(role = Role.Button) {
                                            ImageViewerActivity.launch(
                                                context,
                                                listOf(
                                                    ImageGalleryPolicy.GalleryImage(
                                                        originalUrl = Uri.fromFile(File(coverPath)).toString(),
                                                        previewUrl = "",
                                                    ),
                                                ),
                                                0,
                                            )
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    AsyncImage(
                                        model = remember(coverPath) {
                                            ImageRequest.Builder(context)
                                                .data(File(coverPath))
                                                .size(720, 400)
                                                .crossfade(true)
                                                .build()
                                        },
                                        contentDescription = "查看封面大图",
                                        contentScale = ContentScale.Crop,
                                        onError = { coverFailed = true },
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                Spacer(Modifier.height(Spacing.lg))
                            }
                        }
                        Text(
                            text = display.title.ifBlank { "微信公众号文章" },
                            color = AppColors.TextPrimary,
                            style = AppText.Title,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(Spacing.xs))
                        Text(
                            text = buildString {
                                append(display.account.ifBlank { "mp.weixin.qq.com" })
                                append(" · ")
                                append(DateFormats.formatDateTime(display.publishTime ?: display.createdAt))
                            },
                            color = AppColors.TextMuted,
                            style = AppText.Meta,
                        )
                        if (display.tags.isNotEmpty()) {
                            Spacer(Modifier.height(Spacing.sm))
                            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                                display.tags.take(4).forEach { tag ->
                                    val label = if (tag.length <= 8) "#$tag" else "#${tag.take(4)}…${tag.takeLast(3)}"
                                    Text(
                                        text = label,
                                        color = AppColors.Accent,
                                        style = AppText.Badge,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(Radius.xs))
                                            .background(AppColors.Accent.copy(alpha = 0.12f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        if (display.summary.isNotBlank()) {
                            Spacer(Modifier.height(Spacing.md))
                            Text(
                                text = display.summary,
                                color = AppColors.TextSecondary,
                                style = AppText.ReadingBody,
                            )
                        }
                        Spacer(Modifier.height(Spacing.lg))
                        HairlineDivider()
                        Spacer(Modifier.height(Spacing.lg))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = null,
                                tint = AppColors.Warning,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(Spacing.sm))
                            Text("原文暂无法在应用内打开", color = AppColors.TextPrimary, style = AppText.Section)
                        }
                        Spacer(Modifier.height(Spacing.sm))
                        Text(
                            text = if (article != null && article?.itemTypeEnum == ItemType.ARTICLE) {
                                "暂无可用离线正文，请联网重新打开。也可能是演示链接或微信限制了内嵌浏览；可点右上角高亮按钮查看/编辑已有批注，或用浏览器打开。"
                            } else {
                                "可能是演示链接，或微信限制了内嵌浏览。可以用浏览器打开，或直接点右上角「AI 帮读」查看摘要、观点与追问。"
                            },
                            color = AppColors.TextSecondary,
                            style = AppText.Meta,
                        )
                        Spacer(Modifier.height(Spacing.lg))
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            AppButton(
                                label = "重试",
                                onClick = { retryWeb() },
                                primary = false,
                                icon = Icons.Filled.Refresh,
                                tint = AppColors.Accent,
                                height = Sizes.minTouch,
                                modifier = Modifier.weight(1f),
                            )
                            AppButton(
                                label = "浏览器打开",
                                onClick = { openInBrowser() },
                                primary = true,
                                icon = AppIcons.Share,
                                height = Sizes.minTouch,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Spacer(Modifier.height(Spacing.xl))
                    }
                }
            }
        }
        if (selectionBarVisible && selectionSnapshot != null) {
            HighlightSelectionBar(
                selectedColor = lastHighlightColor,
                onSelectColor = { color -> submitSelectionWithColor(color) },
                onWriteNote = { openEditorFromSelection() },
                onCopy = {
                    val draft = selectionSnapshot
                    if (draft != null) {
                        copyPlainText("摘录", draft.anchor.quote)
                        showToast("已复制摘录")
                    }
                },
                onCancel = { finishSelectionUi() },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        } else {
            createdBarInfo?.let { info ->
                HighlightCreatedBar(
                    onWriteNote = {
                        val ann = annotations.firstOrNull { it.id == info.annotationId }
                        createdBarInfo = null
                        if (ann != null) {
                            openEditorForEdit(ann)
                        } else {
                            showToast("这条高亮已不存在")
                        }
                    },
                    onUndo = { undoCreatedHighlight(info) },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
    }

    if (showHighlightList) {
        HighlightListSheet(
            annotations = annotations,
            anchorResults = anchorResults,
            offlineMode = offlineMode,
            offlineSavedAt = offlineSnapshot?.savedAt,
            onDismiss = { showHighlightList = false },
            onJump = { jumpToAnnotation(it) },
            onUnresolvedClick = { ann ->
                // 未定位条目直接打开同一详情浮卡：可改色/编辑/复制摘录/确认删除，不再只有提示。
                detailLink = null
                detailIds = listOf(ann.id)
                showHighlightList = false
            },
            onEdit = { openEditorForEdit(it) },
        )
    }

    val detailItems = detailIds?.let { ids ->
        ids.mapNotNull { id -> annotations.firstOrNull { it.id == id } }
    }.orEmpty()
    if (detailIds != null && detailItems.isNotEmpty()) {
        HighlightDetailSheet(
            annotations = detailItems,
            initialSelectedId = detailItems.firstOrNull()?.id,
            linkHref = detailLink,
            onDismiss = {
                detailIds = null
                detailLink = null
            },
            onSelectColor = { ann, color -> changeHighlightColor(ann, color) },
            onEdit = { openEditorForEdit(it) },
            onCopyQuote = { ann ->
                copyPlainText("摘录", ann.quote)
                showToast("已复制摘录")
            },
            onOpenLink = { url ->
                HtmlSafety.safeHttpUrl(url)?.let { safe ->
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safe)))
                    } catch (_: Exception) {
                    }
                }
            },
            onDelete = { deleteHighlight(it) },
        )
    }

    editorTarget?.let { target ->
        key(target.isNew, target.annotation?.id, target.draftUuid) {
            AnnotationEditorSheet(
                title = if (target.isNew) "写批注" else "编辑批注",
                quote = target.quote,
                initialColor = target.color,
                initialNote = target.note,
                saving = editorSaving,
                errorText = editorError,
                isNew = target.isNew,
                onCopyQuote = {
                    copyPlainText("摘录", target.quote)
                    showToast("已复制摘录")
                },
                onDelete = target.annotation?.let { ann ->
                    {
                        editorTarget = null
                        editorError = null
                        deleteHighlight(ann)
                    }
                },
                onDismiss = {
                    if (!editorSaving) {
                        editorTarget = null
                        editorError = null
                    }
                },
                onSave = { color, note -> saveEditor(color, note) },
            )
        }
    }

    exportSnapshot?.let { snap ->
        ExportSheet(
            article = snap,
            digest = null,
            repo = repo,
            resolveAnnotations = { computeExportResolution() },
            onDismiss = {
                exportSnapshot = null
            },
            onNotify = { text, _ ->
                Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
            },
        )
    }

    if (showAidSheet) {
        ReadingAidSheet(
            article = display,
            repo = repo,
            onDismiss = { showAidSheet = false },
            onGoSettings = {
                showAidSheet = false
                try {
                    context.startActivity(Intent(context, SettingsActivity::class.java))
                } catch (_: Exception) {
                }
            },
        )
    }
}

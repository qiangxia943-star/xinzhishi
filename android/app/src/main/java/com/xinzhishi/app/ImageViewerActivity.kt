package com.xinzhishi.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import coil.size.Scale
import com.xinzhishi.app.data.ImageGalleryPolicy
import com.xinzhishi.app.ui.AppColors
import com.xinzhishi.app.ui.AppText
import com.xinzhishi.app.ui.Radius
import com.xinzhishi.app.ui.Sizes
import java.util.Locale
import kotlin.math.abs

/**
 * 全屏图片查看器（文章正文插图 / 封面共用）：
 * - 双指捏合缩放（1×..4×）、双击放大到 2.5× / 双击还原、放大后单指拖动平移（限制边界不露白）；
 * - 多图左右滑动切换（未放大时启用 Pager，放大后拖动用于平移）；顶部显示「当前 / 总数」与缩放倍率；
 * - 点击空白、右上角关闭按钮、系统返回键均可关闭；关闭后回到原阅读页，WebView 滚动位置保持；
 * - 优先加载原图 URL（微信 mmbiz 图床已由 [ImageGalleryPolicy.originalUrl] 转为 /0 原图），失败回退点击时的图片地址。
 */
class ImageViewerActivity : ComponentActivity() {
    companion object {
        private const val TAG = "XinZhiShiImageZoom"
        private const val EXTRA_URLS = "extra_viewer_urls"
        private const val EXTRA_PREVIEWS = "extra_viewer_previews"
        private const val EXTRA_INDEX = "extra_viewer_index"

        fun launch(context: Context, images: List<ImageGalleryPolicy.GalleryImage>, index: Int) {
            if (images.isEmpty()) return
            val intent = Intent(context, ImageViewerActivity::class.java)
                .putStringArrayListExtra(EXTRA_URLS, ArrayList(images.map { it.originalUrl }))
                .putStringArrayListExtra(EXTRA_PREVIEWS, ArrayList(images.map { it.previewUrl }))
                .putExtra(EXTRA_INDEX, ImageGalleryPolicy.clampIndex(index, images.size))
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
            } catch (e: Exception) {
                Log.w(TAG, "launch viewer failed: ${e.message}")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val urls = intent.getStringArrayListExtra(EXTRA_URLS).orEmpty()
        val previews = intent.getStringArrayListExtra(EXTRA_PREVIEWS).orEmpty()
        val images = urls.mapIndexed { i, url ->
            ImageGalleryPolicy.GalleryImage(url, previews.getOrElse(i) { "" })
        }
        if (images.isEmpty() || images.all { it.originalUrl.isBlank() }) {
            finish()
            return
        }
        val initialIndex = ImageGalleryPolicy.clampIndex(intent.getIntExtra(EXTRA_INDEX, 0), images.size)
        Log.d(TAG, "viewer open count=${images.size} index=$initialIndex first=${images[initialIndex].originalUrl}")
        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(background = Color.Black, surface = Color.Black),
            ) {
                ImageViewerScreen(
                    images = images,
                    initialIndex = initialIndex,
                    onClose = { finish() },
                )
            }
        }
    }
}

private fun formatZoom(zoom: Float): String = String.format(Locale.US, "%.1f", zoom)

@Composable
private fun ImageViewerScreen(
    images: List<ImageGalleryPolicy.GalleryImage>,
    initialIndex: Int,
    onClose: () -> Unit,
) {
    val pagerState = rememberPagerState(
        initialPage = ImageGalleryPolicy.clampIndex(initialIndex, images.size),
        pageCount = { images.size },
    )
    var currentZoom by remember { mutableFloatStateOf(1f) }
    // 翻到新的一页时缩放/平移恢复默认（每页自己的状态也独立）
    LaunchedEffect(pagerState.settledPage) { currentZoom = 1f }
    BackHandler { onClose() }
    val currentPage = pagerState.currentPage.coerceIn(0, images.lastIndex)
    val zoomed = currentZoom > ImageGalleryPolicy.ZOOMED_THRESHOLD

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            beyondViewportPageCount = 1,
            userScrollEnabled = !zoomed && images.size > 1,
            key = { it },
        ) { pageIndex ->
            ZoomableImagePage(
                image = images[pageIndex],
                index = pageIndex,
                isCurrent = pagerState.currentPage == pageIndex,
                onZoomChanged = { z ->
                    if (pagerState.currentPage == pageIndex) currentZoom = z
                },
                onClose = onClose,
            )
        }

        // 顶部信息条：第 X / N 张 + 当前缩放倍率 + 关闭按钮
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${currentPage + 1} / ${images.size}",
                color = Color.White,
                style = AppText.BodyStrong.copy(fontFeatureSettings = "tnum"),
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .semantics { contentDescription = "第 ${currentPage + 1} 张，共 ${images.size} 张" },
            )
            Spacer(Modifier.weight(1f))
            if (zoomed) {
                Text(
                    text = "${formatZoom(currentZoom)}×",
                    color = Color.White,
                    style = AppText.MetaStrong.copy(fontFeatureSettings = "tnum"),
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .semantics { contentDescription = "当前缩放 ${formatZoom(currentZoom)} 倍" },
                )
                Spacer(Modifier.width(8.dp))
            }
            Box(
                modifier = Modifier
                    .size(Sizes.minTouch)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onClose)
                    .semantics { contentDescription = "关闭图片查看器" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        // 底部操作提示
        Text(
            text = when {
                zoomed -> "拖动平移 · 双击还原 · 点击空白关闭"
                images.size > 1 -> "双指缩放 · 双击放大 · 左右滑动切换 · 点击空白关闭"
                else -> "双指缩放 · 双击放大 · 拖动平移 · 点击空白关闭"
            },
            color = Color(0xB3FFFFFF),
            style = AppText.Badge,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black.copy(alpha = 0.45f))
                .padding(horizontal = 12.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun ZoomableImagePage(
    image: ImageGalleryPolicy.GalleryImage,
    index: Int,
    isCurrent: Boolean,
    onZoomChanged: (Float) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var zoom by remember(image.originalUrl) { mutableFloatStateOf(1f) }
    var pan by remember(image.originalUrl) { mutableStateOf(Offset.Zero) }
    var useFallback by remember(image.originalUrl) { mutableStateOf(false) }
    var attempt by remember(image.originalUrl) { mutableIntStateOf(0) }
    var intrinsic by remember(image.originalUrl) { mutableStateOf(Size.Zero) }
    val hasFallback = image.previewUrl.isNotBlank() && image.previewUrl != image.originalUrl
    val data = if (useFallback && hasFallback) image.previewUrl else image.originalUrl

    // 原图 URL 优先；本地图片（封面）也走同一加载器。2160×8000 作为解码上限：
    // 常规插图按原图像素，超长图按高度上限等比缩小，兼顾清晰度与内存。
    val request = remember(data, attempt) {
        ImageRequest.Builder(context)
            .data(data)
            .size(2160, 8000)
            .scale(Scale.FIT)
            .crossfade(false)
            .addHeader("Referer", "https://mp.weixin.qq.com/")
            .memoryCacheKey("xzs-viewer:$data#$attempt")
            .build()
    }

    val latestZoom by rememberUpdatedState(zoom)
    val latestPan by rememberUpdatedState(pan)
    val latestIntrinsic by rememberUpdatedState(intrinsic)
    val latestIsCurrent by rememberUpdatedState(isCurrent)
    val latestOnZoomChanged by rememberUpdatedState(onZoomChanged)
    val latestOnClose by rememberUpdatedState(onClose)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            // 单击关闭 / 双击放大或还原（等待双击超时后才触发单击关闭；拖动/缩放会取消点击判定）
            .pointerInput(image.originalUrl) {
                detectTapGestures(
                    onDoubleTap = {
                        if (latestIsCurrent) {
                            val target = ImageGalleryPolicy.doubleTapTarget(latestZoom)
                            zoom = target
                            pan = Offset.Zero
                            latestOnZoomChanged(target)
                        }
                    },
                    onTap = {
                        if (latestIsCurrent) latestOnClose()
                    },
                )
            }
            // 双指捏合缩放 + 放大后单指拖动平移；未放大时横向让给 Pager 翻页，纵向拖动消费以取消点击
            .pointerInput(image.originalUrl) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var z = latestZoom
                    var p = latestPan
                    var sawMultiTouch = false
                    var singleDrag = Offset.Zero
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size >= 2) {
                            sawMultiTouch = true
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val newZoom = ImageGalleryPolicy.clampZoom(z * zoomChange)
                            val newPan = if (newZoom <= ImageGalleryPolicy.ZOOMED_THRESHOLD) {
                                Offset.Zero
                            } else {
                                clampViewerPan(p + panChange, newZoom, latestIntrinsic, size)
                            }
                            if (newZoom != z || newPan != p) {
                                z = newZoom
                                p = newPan
                                zoom = z
                                pan = p
                                latestOnZoomChanged(z)
                            }
                            event.changes.forEach { it.consume() }
                        } else {
                            val change = pressed.first()
                            val drag = change.positionChange()
                            if (drag == Offset.Zero) continue
                            if (z > ImageGalleryPolicy.ZOOMED_THRESHOLD || sawMultiTouch) {
                                val newPan = clampViewerPan(p + drag, z, latestIntrinsic, size)
                                p = newPan
                                pan = p
                                change.consume()
                            } else {
                                singleDrag += drag
                                // 未放大：横向滑动留给 HorizontalPager；明显纵向拖动消费掉，避免误判为单击关闭
                                if (abs(singleDrag.y) > viewConfiguration.touchSlop && abs(singleDrag.y) > abs(singleDrag.x)) {
                                    change.consume()
                                }
                            }
                        }
                    }
                }
            },
    ) {
        SubcomposeAsyncImage(
            model = request,
            contentDescription = "文章图片 ${index + 1}",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = pan.x
                    translationY = pan.y
                },
            onSuccess = { state ->
                val size = state.painter.intrinsicSize
                if (size.width > 0f && size.height > 0f && size.width.isFinite() && size.height.isFinite()) {
                    intrinsic = size
                }
            },
            onError = {
                if (!useFallback && hasFallback) useFallback = true
            },
            loading = {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                }
            },
            error = {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 28.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("图片加载失败", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.W600)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "可能是网络不可用或图片已失效",
                        color = Color(0xB3FFFFFF),
                        style = AppText.Meta,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .heightIn(min = Sizes.minTouch)
                            .widthIn(min = Sizes.minTouch)
                            .clip(RoundedCornerShape(Radius.md))
                            .background(AppColors.Accent)
                            .clickable(role = Role.Button) {
                                useFallback = false
                                attempt += 1
                            }
                            .semantics { contentDescription = "重试加载图片" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "重试",
                            color = AppColors.OnAccent,
                            style = AppText.BodyStrong,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                    }
                }
            },
        )
    }
}

/** 按内容适配尺寸与当前缩放限制平移，避免露出空白 */
private fun clampViewerPan(
    pan: Offset,
    zoom: Float,
    intrinsic: Size,
    viewport: androidx.compose.ui.unit.IntSize,
): Offset {
    val fitted = ImageGalleryPolicy.fittedSize(
        intrinsic.width,
        intrinsic.height,
        viewport.width.toFloat(),
        viewport.height.toFloat(),
    )
    val contentWidth = fitted?.first ?: viewport.width.toFloat()
    val contentHeight = fitted?.second ?: viewport.height.toFloat()
    return Offset(
        ImageGalleryPolicy.clampOffset(pan.x, contentWidth, viewport.width.toFloat(), zoom),
        ImageGalleryPolicy.clampOffset(pan.y, contentHeight, viewport.height.toFloat(), zoom),
    )
}

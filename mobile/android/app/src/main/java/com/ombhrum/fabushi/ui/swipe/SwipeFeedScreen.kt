package com.ombhrum.fabushi.ui.swipe

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.util.LruCache
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ombhrum.fabushi.core.KernelClient
import com.ombhrum.fabushi.core.pluginsDispatchHostRpc
import com.ombhrum.fabushi.core.pluginsRecordCrash
import com.ombhrum.fabushi.model.PluginOverlayMode
import com.ombhrum.fabushi.model.SwipeFeedItem
import com.ombhrum.fabushi.ui.plugins.PluginKeepAwakeController
import com.ombhrum.fabushi.ui.plugins.buildHostRpcReplyScript
import com.ombhrum.fabushi.ui.plugins.buildLifecycleVisibilityScript
import com.ombhrum.fabushi.ui.plugins.isBridgeOriginTrusted
import com.ombhrum.fabushi.ui.plugins.isHostedOriginAllowed
import com.ombhrum.fabushi.ui.plugins.normalizeHttpOrigin
import com.ombhrum.fabushi.viewmodel.SwipeViewModel
import com.ombhrum.fabushi.viewmodel.buildSceneHostCommandScript
import com.ombhrum.fabushi.viewmodel.buildSceneHostInteractionModeScript
import com.ombhrum.fabushi.viewmodel.dprTierLabel
import com.ombhrum.fabushi.viewmodel.isDirectInteractiveItem
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private object SwipeCoverBitmapCache {
    private val cache = object : LruCache<String, Bitmap>(24) {}

    fun get(url: String): Bitmap? = cache.get(url)

    suspend fun load(url: String): Bitmap? {
        cache.get(url)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5_000
                    readTimeout = 6_000
                    setRequestProperty("User-Agent", "FabushiAndroid/3.2.0")
                }
                try {
                    if (conn.responseCode in 200..299) {
                        conn.inputStream.use { stream ->
                            BitmapFactory.decodeStream(stream)?.also { bmp -> cache.put(url, bmp) }
                        }
                    } else null
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        }
    }
}

/**
 * Desktop v2.64.0 "刷一刷" (Swipe Feed) Screen.
 *
 * Non-occluding Flexbox/Column architecture matching Desktop (`workspace.rs` / `render_stage.rs`):
 * - Hairline progress bar + slim Top Bar strictly ABOVE WebView
 * - Live WebView strictly in `Modifier.weight(1f)` (NEVER occluded — `com.fabushi.global-dharma`
 *   top HUD, bottom composer, and `#tabs` bar stay 100% visible & tappable!)
 * - Compact Caption + Tour/Controls + `↑`/`↓` Slide Dock strictly BELOW WebView
 * - Real `window.__FABUSHI_SCENE_HOST__.command(...)` control, cover-art shimmer, WebGL2 Governor
 *   tier cycle, `HostEvent.SceneBridgeEvent` integration, and full WebView hardening.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeFeedScreen(
    viewModel: SwipeViewModel,
    kernelClient: KernelClient,
    keepAwakeWhenLocked: Boolean,
    onOpenFullscreen: (SwipeFeedItem) -> Unit,
    onOpenCompanionBot: (String) -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var reportTarget by remember { mutableStateOf<SwipeFeedItem?>(null) }
    var detailsTarget by remember { mutableStateOf<SwipeFeedItem?>(null) }

    // File chooser for `<input type="file">` inside Global Dharma or interactive UI plugins in Swipe Feed
    var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val singleFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val cb = pendingFileCallback
        pendingFileCallback = null
        cb?.onReceiveValue(if (uri != null) arrayOf(uri) else null)
    }
    DisposableEffect(Unit) {
        onDispose {
            pendingFileCallback?.onReceiveValue(null)
            pendingFileCallback = null
        }
    }

    LaunchedEffect(Unit) {
        if (state.items.isEmpty()) viewModel.refresh()
    }
    LaunchedEffect(state.statusMessage, state.errorMessage) {
        val msg = state.statusMessage ?: state.errorMessage
        if (msg != null) {
            onShowMessage(msg)
            viewModel.clearNotices()
        }
    }

    // Bind Desktop keep-awake wake lock while active in Swipe Feed
    val keepAwake = remember(context) { PluginKeepAwakeController(context) }
    DisposableEffect(keepAwakeWhenLocked, state.items.isNotEmpty()) {
        keepAwake.sync(active = state.items.isNotEmpty(), keepAwakeWhenLocked = keepAwakeWhenLocked)
        onDispose { keepAwake.release() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF060A12))
            .statusBarsPadding()
            .imePadding(),
    ) {
        when {
            state.isLoading && state.items.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(color = Color.White)
                        Text("正在准备交互式插件与 3D 世界…", color = Color.White.copy(alpha = 0.85f))
                    }
                }
            }

            state.items.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        modifier = Modifier.padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(Icons.Rounded.Explore, contentDescription = null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(48.dp))
                        Text("暂无可刷的交互作品", color = Color.White, style = MaterialTheme.typography.titleMedium)
                        Button(onClick = { viewModel.refresh() }) { Text("重新加载") }
                    }
                }
            }

            else -> {
                val pagerState = rememberPagerState(
                    initialPage = state.currentIndex.coerceIn(0, state.items.lastIndex),
                    pageCount = { state.items.size },
                )
                val activeItem = state.items.getOrElse(pagerState.currentPage) { state.items.first() }
                val activeDirect = isDirectInteractiveItem(activeItem)

                LaunchedEffect(pagerState.settledPage, state.items.size) {
                    if (pagerState.settledPage in state.items.indices) {
                        viewModel.onPageSelected(pagerState.settledPage)
                    }
                }

                // Programmatic jump from Plugins Hub, `↑`/`↓` buttons, or `swipe_next`/`swipe_prev` bridge events
                LaunchedEffect(state.pendingJumpPage, state.items.size) {
                    val target = state.pendingJumpPage ?: return@LaunchedEffect
                    if (target in state.items.indices) {
                        viewModel.clearPendingJumpPage()
                        runCatching { pagerState.animateScrollToPage(target) }
                            .onFailure { pagerState.scrollToPage(target) }
                    } else {
                        viewModel.clearPendingJumpPage()
                    }
                }

                // 1. Hairline Slide Progress Indicator (strictly ABOVE WebView)
                LinearProgressIndicator(
                    progress = { (pagerState.currentPage + 1f) / state.items.size.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = Color(0xFF7C3AED),
                    trackColor = Color(0xFF1A2236),
                )

                // 2. Slim Non-Occluding Top Bar (strictly ABOVE WebView)
                SwipeSlimTopBar(
                    item = activeItem,
                    index = pagerState.currentPage,
                    total = state.items.size,
                    dprTier = state.dprTier,
                    activeFps = state.activeFps,
                    muted = state.muted,
                    onCycleDpr = viewModel::cycleDprTier,
                    onToggleMute = viewModel::toggleMute,
                    onRefresh = viewModel::refresh,
                    onFullscreen = { onOpenFullscreen(activeItem) },
                )

                // 3. Dedicated Unoccluded WebView Stage (`Modifier.weight(1f)`)
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    VerticalPager(
                        state = pagerState,
                        beyondViewportPageCount = 0,
                        userScrollEnabled = !activeDirect && !state.userTookOver,
                        modifier = Modifier.fillMaxSize(),
                    ) { page ->
                        val item = state.items[page]
                        val isCurrentPage = pagerState.settledPage == page
                        val resolvedUrl = state.resolvedUrls[item.id] ?: item.launchUrl
                        val isHydrating = item.id in state.installingIds
                        val firstFrameReady = item.id in state.firstFrameReadyIds
                        val itemError = state.itemErrors[item.id]

                        SwipeStageWebViewSlot(
                            item = item,
                            resolvedUrl = resolvedUrl,
                            isCurrentPage = isCurrentPage,
                            isHydrating = isHydrating,
                            firstFrameReady = firstFrameReady,
                            itemError = itemError,
                            muted = state.muted,
                            tourPlaying = state.tourPlaying,
                            userTookOver = state.userTookOver,
                            kernelClient = kernelClient,
                            scope = scope,
                            onFirstFrameReady = { viewModel.markFirstFrameReady(item.id) },
                            onRetry = { viewModel.retryItem(item) },
                            onRuntimeError = { reason -> viewModel.onSceneRuntimeError(item.id, reason) },
                            onOpenFileChooser = { callback, mimeTypes ->
                                pendingFileCallback?.onReceiveValue(null)
                                pendingFileCallback = callback
                                runCatching {
                                    singleFilePicker.launch(mimeTypes.ifEmpty { arrayOf("*/*") })
                                }.onFailure {
                                    pendingFileCallback?.onReceiveValue(null)
                                    pendingFileCallback = null
                                }
                            },
                        )
                    }
                }

                // 4. Compact Non-Occluding Bottom Caption, Tour & `↑`/`↓` Slide Bar (strictly BELOW WebView)
                SwipeBottomDock(
                    item = activeItem,
                    index = pagerState.currentPage,
                    total = state.items.size,
                    isDirectInteractive = activeDirect,
                    tourPlaying = state.tourPlaying,
                    userTookOver = state.userTookOver,
                    onPrevSlide = { viewModel.requestJumpToPage(pagerState.currentPage - 1) },
                    onNextSlide = { viewModel.requestJumpToPage(pagerState.currentPage + 1) },
                    onToggleTour = viewModel::toggleTour,
                    onLike = { viewModel.toggleLike(activeItem) },
                    onBookmark = { viewModel.toggleBookmark(activeItem) },
                    onCommentsOrDetails = {
                        val sid = activeItem.sceneId
                        if (!sid.isNullOrBlank()) viewModel.openComments(sid)
                        else detailsTarget = activeItem
                    },
                    onDetails = { detailsTarget = activeItem },
                    onCompanionBot = {
                        activeItem.companionBotUsername?.takeIf { it.isNotBlank() }?.let(onOpenCompanionBot)
                    },
                    onReport = { reportTarget = activeItem },
                )
            }
        }
    }

    // Controls & Details Bottom Sheet (for `.fapp` plugins, 3D worlds, games & HostedUrl apps)
    detailsTarget?.let { item ->
        ModalBottomSheet(onDismissRequest = { detailsTarget = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                        Text(
                            text = assetKindBadge(item),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                if (item.description.isNotBlank()) {
                    Text(item.description, style = MaterialTheme.typography.bodyMedium)
                }
                item.controlsHint?.takeIf { it.isNotBlank() }?.let { hint ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("操作说明", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            Text(hint, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                val meta = listOfNotNull(
                    item.appId?.let { "ID: $it" },
                    item.version.takeIf { it.isNotBlank() }?.let { "v$it" },
                    item.authorName?.let { "@$it" },
                    item.attributionText,
                ).joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            detailsTarget = null
                            onOpenFullscreen(item)
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("全屏沉浸打开") }
                    OutlinedButton(
                        onClick = {
                            detailsTarget = null
                            reportTarget = item
                        },
                    ) { Text("举报") }
                }
            }
        }
    }

    // Comments Bottom Sheet (for Code Scenes)
    if (state.commentsSceneId != null) {
        var draft by remember { mutableStateOf("") }
        ModalBottomSheet(onDismissRequest = viewModel::closeComments) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("评论 (${state.comments.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (state.comments.isEmpty()) {
                    Text("还没有评论，来发表第一条吧。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    state.comments.take(20).forEach { c ->
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(c.authorName, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            Text(c.content, style = MaterialTheme.typography.bodyMedium)
                        }
                        HorizontalDivider()
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        placeholder = { Text("写一条评论…") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            viewModel.addComment(draft)
                            draft = ""
                        },
                        enabled = draft.isNotBlank(),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "发送评论")
                    }
                }
            }
        }
    }

    // Moderation Report Dialog (canonical domain/reason_category values)
    reportTarget?.let { target ->
        var selectedReason by remember { mutableStateOf("spam_or_low_quality") }
        var detail by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { reportTarget = null },
            title = { Text("举报作品：${target.title}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "spam_or_low_quality" to "垃圾广告",
                            "nsfw_or_violence" to "不当内容",
                            "other" to "无法运行/其他",
                        ).forEach { (key, label) ->
                            FilterChip(
                                selected = selectedReason == key,
                                onClick = { selectedReason = key },
                                label = { Text(label) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = detail,
                        onValueChange = { detail = it },
                        label = { Text("补充说明（可选）") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.reportItem(target, selectedReason, detail)
                    reportTarget = null
                }) { Text("提交举报") }
            },
            dismissButton = {
                TextButton(onClick = { reportTarget = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun SwipeSlimTopBar(
    item: SwipeFeedItem,
    index: Int,
    total: Int,
    dprTier: String,
    activeFps: Double?,
    muted: Boolean,
    onCycleDpr: () -> Unit,
    onToggleMute: () -> Unit,
    onRefresh: () -> Unit,
    onFullscreen: () -> Unit,
) {
    Surface(color = Color(0xFF0B0F1A)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFF7C3AED).copy(alpha = 0.24f),
            ) {
                Text(
                    text = assetKindBadge(item),
                    color = Color(0xFFD8B4FE),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
            Text(
                text = item.title,
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${index + 1}/$total",
                color = Color.White.copy(alpha = 0.6f),
                style = MaterialTheme.typography.labelSmall,
            )
            // WebGL2 Governor Tier / FPS telemetry pill
            Surface(
                onClick = onCycleDpr,
                shape = RoundedCornerShape(10.dp),
                color = Color.White.copy(alpha = 0.10f),
            ) {
                val fpsLabel = activeFps?.takeIf { it > 0.5 }?.let { "${it.toInt()}fps·" }.orEmpty()
                Text(
                    text = "$fpsLabel${dprTierLabel(dprTier)}",
                    color = Color.White.copy(alpha = 0.9f),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
            IconButton(onClick = onToggleMute, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = if (muted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                    contentDescription = "静音切换",
                    tint = Color.White.copy(alpha = 0.88f),
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = onFullscreen, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Fullscreen,
                    contentDescription = "全屏打开",
                    tint = Color.White.copy(alpha = 0.88f),
                    modifier = Modifier.size(19.dp),
                )
            }
            IconButton(onClick = onRefresh, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "刷新",
                    tint = Color.White.copy(alpha = 0.88f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun SwipeBottomDock(
    item: SwipeFeedItem,
    index: Int,
    total: Int,
    isDirectInteractive: Boolean,
    tourPlaying: Boolean,
    userTookOver: Boolean,
    onPrevSlide: () -> Unit,
    onNextSlide: () -> Unit,
    onToggleTour: () -> Unit,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    onCommentsOrDetails: () -> Unit,
    onDetails: () -> Unit,
    onCompanionBot: () -> Unit,
    onReport: () -> Unit,
) {
    Surface(color = Color(0xFF0B0F1A)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Row 1: Caption + Details + Always-accessible ↑/↓ Slide Navigation
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val caption = item.controlsHint?.takeIf { it.isNotBlank() }
                    ?: item.description.takeIf { it.isNotBlank() }
                    ?: item.title
                Text(
                    text = caption,
                    color = Color.White.copy(alpha = 0.78f),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    onClick = onDetails,
                    shape = RoundedCornerShape(10.dp),
                    color = Color.White.copy(alpha = 0.10f),
                ) {
                    Text(
                        text = "详情",
                        color = Color.White.copy(alpha = 0.9f),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                IconButton(
                    onClick = onPrevSlide,
                    enabled = index > 0,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowUp,
                        contentDescription = "上一个作品",
                        tint = if (index > 0) Color.White else Color.White.copy(alpha = 0.3f),
                        modifier = Modifier.size(22.dp),
                    )
                }
                IconButton(
                    onClick = onNextSlide,
                    enabled = index + 1 < total,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "下一个作品",
                        tint = if (index + 1 < total) Color.White else Color.White.copy(alpha = 0.3f),
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            // Row 2: Honest Tour/Interaction Status + Compact Social Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (!isDirectInteractive && (item.tourSupported || item.autoPlayTour)) {
                    Surface(
                        onClick = onToggleTour,
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF7C3AED).copy(alpha = 0.30f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = if (tourPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = when {
                                    tourPlaying -> "自动导览中 · 可拖动接管"
                                    userTookOver -> "自由漫游 · 恢复导览"
                                    else -> "播放导览"
                                },
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color.White.copy(alpha = 0.08f),
                    ) {
                        Text(
                            text = if (item.appId.equals("com.fabushi.global-dharma", ignoreCase = true)) {
                                "直接交互 · 点 ↑↓ 切换作品"
                            } else {
                                "可自由交互 · 点 ↑↓ 切换"
                            },
                            color = Color.White.copy(alpha = 0.8f),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    CompactDockButton(
                        icon = if (item.viewerLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        tint = if (item.viewerLiked) Color(0xFFFF3B30) else Color.White,
                        label = item.likeCount.takeIf { it > 0 }?.toString(),
                        contentDesc = "点赞",
                        onClick = onLike,
                    )
                    CompactDockButton(
                        icon = if (item.viewerBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                        tint = if (item.viewerBookmarked) Color(0xFFFFCC00) else Color.White,
                        label = item.bookmarkCount.takeIf { it > 0 }?.toString(),
                        contentDesc = "收藏",
                        onClick = onBookmark,
                    )
                    CompactDockButton(
                        icon = Icons.Rounded.ChatBubbleOutline,
                        tint = Color.White,
                        label = null,
                        contentDesc = "评论或详情",
                        onClick = onCommentsOrDetails,
                    )
                    if (!item.companionBotUsername.isNullOrBlank()) {
                        CompactDockButton(
                            icon = Icons.Rounded.SmartToy,
                            tint = Color(0xFF5AC8FA),
                            label = null,
                            contentDesc = "助手对话",
                            onClick = onCompanionBot,
                        )
                    }
                    CompactDockButton(
                        icon = Icons.Rounded.Flag,
                        tint = Color.White.copy(alpha = 0.72f),
                        label = null,
                        contentDesc = "举报",
                        onClick = onReport,
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactDockButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    label: String?,
    contentDesc: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = Color.White.copy(alpha = 0.08f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(imageVector = icon, contentDescription = contentDesc, tint = tint, modifier = Modifier.size(16.dp))
            if (!label.isNullOrBlank()) {
                Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SwipeStageWebViewSlot(
    item: SwipeFeedItem,
    resolvedUrl: String?,
    isCurrentPage: Boolean,
    isHydrating: Boolean,
    firstFrameReady: Boolean,
    itemError: String?,
    muted: Boolean,
    tourPlaying: Boolean,
    userTookOver: Boolean,
    kernelClient: KernelClient,
    scope: CoroutineScope,
    onFirstFrameReady: () -> Unit,
    onRetry: () -> Unit,
    onRuntimeError: (String) -> Unit,
    onOpenFileChooser: (ValueCallback<Array<Uri>>, Array<String>) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isHostedIsolated = item.sourceKind == "hosted_web_game" ||
        item.distributionKind.equals("hostedUrl", ignoreCase = true) ||
        item.distributionKind.equals("hosted_url", ignoreCase = true)

    var activeWebView by remember(item.id, resolvedUrl) { mutableStateOf<WebView?>(null) }
    var coverBitmap by remember(item.coverUrl) { mutableStateOf(item.coverUrl?.let(SwipeCoverBitmapCache::get)) }

    LaunchedEffect(item.coverUrl) {
        val url = item.coverUrl?.takeIf { it.startsWith("http") } ?: return@LaunchedEffect
        if (coverBitmap == null) {
            coverBitmap = SwipeCoverBitmapCache.load(url)
        }
    }

    // Safety fallback: never leave cover shimmer stuck if a scene does not emit first_frame_ready
    LaunchedEffect(isCurrentPage, resolvedUrl, firstFrameReady, itemError) {
        if (isCurrentPage && !resolvedUrl.isNullOrBlank() && !firstFrameReady && itemError == null) {
            delay(2_500L)
            onFirstFrameReady()
        }
    }

    // Push real Desktop `__FABUSHI_SCENE_HOST__` commands whenever tour/mute/mode/active state changes
    LaunchedEffect(tourPlaying, muted, userTookOver, isCurrentPage, activeWebView) {
        val wv = activeWebView ?: return@LaunchedEffect
        if (isHostedIsolated) return@LaunchedEffect
        if (!isCurrentPage) {
            wv.evaluateJavascript(buildSceneHostCommandScript("suspend"), null)
            wv.evaluateJavascript(buildSceneHostCommandScript("mute"), null)
            return@LaunchedEffect
        }
        wv.evaluateJavascript(buildSceneHostCommandScript("resume_view"), null)
        wv.evaluateJavascript(buildSceneHostCommandScript(if (muted) "mute" else "unmute"), null)
        val mode = if (isDirectInteractiveItem(item) || userTookOver) "explore" else "browse"
        wv.evaluateJavascript(buildSceneHostInteractionModeScript(mode), null)
        if (!isDirectInteractiveItem(item) && (item.tourSupported || item.autoPlayTour)) {
            wv.evaluateJavascript(
                buildSceneHostCommandScript(if (tourPlaying) "tour_resume" else "tour_pause"),
                null,
            )
        }
    }

    // Pause/resume WebView & scene rAF cleanly with Activity lifecycle
    DisposableEffect(lifecycleOwner, activeWebView, isCurrentPage) {
        val observer = LifecycleEventObserver { _, event ->
            val wv = activeWebView ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    runCatching { wv.onResume() }
                    if (isCurrentPage) {
                        wv.evaluateJavascript(buildLifecycleVisibilityScript(visible = true, focused = true), null)
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    wv.evaluateJavascript(buildLifecycleVisibilityScript(visible = false, focused = false), null)
                    runCatching { wv.onPause() }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF060A12))) {
        if (itemError != null) {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.Warning, contentDescription = null, tint = Color(0xFFFFB020), modifier = Modifier.size(40.dp))
                Text("无法加载「${item.title}」", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(itemError, color = Color.White.copy(alpha = 0.72f), style = MaterialTheme.typography.bodySmall)
                Button(onClick = onRetry) { Text("重试加载") }
            }
        } else if (isCurrentPage && !resolvedUrl.isNullOrBlank()) {
            DisposableEffect(item.id, resolvedUrl) {
                onDispose {
                    activeWebView?.let { wv ->
                        runCatching {
                            if (!isHostedIsolated) {
                                wv.evaluateJavascript(buildSceneHostCommandScript("suspend"), null)
                            }
                            wv.stopLoading()
                            wv.removeJavascriptInterface("FabushiNativeBridge")
                            wv.destroy()
                        }
                    }
                    activeWebView = null
                }
            }

            val currentPageUrl = remember(item.id, resolvedUrl) { AtomicReference(resolvedUrl) }

            key(item.id, resolvedUrl) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            setLayerType(View.LAYER_TYPE_HARDWARE, null)
                            setBackgroundColor(
                                if (isHostedIsolated) AndroidColor.WHITE else AndroidColor.parseColor("#060A12"),
                            )
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                databaseEnabled = true
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                allowFileAccess = false
                                allowContentAccess = false
                                @Suppress("DEPRECATION")
                                allowFileAccessFromFileURLs = false
                                @Suppress("DEPRECATION")
                                allowUniversalAccessFromFileURLs = false
                                mediaPlaybackRequiresUserGesture = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                cacheMode = WebSettings.LOAD_DEFAULT
                                userAgentString = "$userAgentString FabushiAndroid/3.2.0"
                            }

                            if (!isHostedIsolated && !item.appId.isNullOrBlank()) {
                                addJavascriptInterface(
                                    SwipeLoopbackBridge(
                                        appId = item.appId,
                                        expectedUrl = resolvedUrl,
                                        currentPageUrl = currentPageUrl,
                                        kernelClient = kernelClient,
                                        scope = scope,
                                        webView = this,
                                    ),
                                    "FabushiNativeBridge",
                                )
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onShowFileChooser(
                                    webView: WebView?,
                                    filePathCallback: ValueCallback<Array<Uri>>?,
                                    fileChooserParams: FileChooserParams?,
                                ): Boolean {
                                    if (filePathCallback == null) return false
                                    val accept = fileChooserParams?.acceptTypes
                                        ?.filter { it.isNotBlank() }
                                        ?.map { raw -> if (raw.contains('/')) raw else "*/*" }
                                        ?.distinct()
                                        ?.toTypedArray()
                                        ?: arrayOf("*/*")
                                    onOpenFileChooser(filePathCallback, accept)
                                    return true
                                }

                                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean = true
                            }

                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    super.onPageStarted(view, url, favicon)
                                    if (!url.isNullOrBlank()) currentPageUrl.set(url)
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    if (!url.isNullOrBlank()) currentPageUrl.set(url)
                                    // Clear cover shimmer on hosted web apps and UI plugins without WebGL first_frame_ready
                                    if (isHostedIsolated || isDirectInteractiveItem(item)) {
                                        onFirstFrameReady()
                                    }
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val reqUri = request?.url ?: return false
                                    val scheme = reqUri.scheme?.lowercase(Locale.ROOT).orEmpty()
                                    if (scheme != "http" && scheme != "https") return true
                                    val reqStr = reqUri.toString()
                                    if (isHostedIsolated) {
                                        if (isHostedOriginAllowed(reqStr, resolvedUrl, item.allowedNavOrigins)) {
                                            return false
                                        }
                                        runCatching {
                                            ctx.startActivity(
                                                Intent(Intent.ACTION_VIEW, reqUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                            )
                                        }
                                        return true
                                    }
                                    // Confine privileged loopback WebView main-frame navigation strictly to bound origin / 127.0.0.1
                                    val reqOrigin = normalizeHttpOrigin(reqStr)
                                    val expectedOrigin = normalizeHttpOrigin(resolvedUrl)
                                    val sameOrigin = reqOrigin != null && expectedOrigin != null &&
                                        reqOrigin.equals(expectedOrigin, ignoreCase = true)
                                    if (sameOrigin) {
                                        return false
                                    }
                                    if (request.isForMainFrame) {
                                        runCatching {
                                            ctx.startActivity(
                                                Intent(Intent.ACTION_VIEW, reqUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                            )
                                        }
                                        return true
                                    }
                                    return false
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?,
                                ) {
                                    super.onReceivedError(view, request, error)
                                    if (request?.isForMainFrame == true) {
                                        onRuntimeError(error?.description?.toString() ?: "页面加载失败")
                                    }
                                }

                                override fun onReceivedHttpError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    errorResponse: WebResourceResponse?,
                                ) {
                                    super.onReceivedHttpError(view, request, errorResponse)
                                    if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 500) >= 400) {
                                        onRuntimeError("服务器错误 (HTTP ${errorResponse?.statusCode})")
                                    }
                                }

                                override fun onRenderProcessGone(
                                    view: WebView?,
                                    detail: RenderProcessGoneDetail?,
                                ): Boolean {
                                    val reason = if (detail?.didCrash() == true) "WebView 渲染进程崩溃" else "渲染进程被系统回收"
                                    item.appId?.let { appId ->
                                        scope.launch { kernelClient.pluginsRecordCrash(appId, reason) }
                                    }
                                    onRuntimeError(reason)
                                    return true
                                }
                            }

                            activeWebView = this
                            loadUrl(resolvedUrl)
                        }
                    },
                )
            }
        }

        // Cover-Art Shimmer Overlay while hydrating or waiting for first frame (never blocks active UI once ready)
        val showCoverOverlay = itemError == null && (!isCurrentPage || resolvedUrl.isNullOrBlank() || !firstFrameReady)
        if (showCoverOverlay) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF141B2D), Color(0xFF060A12)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                coverBitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        alpha = 0.45f,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(24.dp),
                ) {
                    if (isHydrating || isCurrentPage) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp, modifier = Modifier.size(30.dp))
                        Text(
                            text = if (isHydrating) "正在加载「${item.title}」…" else "正在渲染「${item.title}」…",
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                    } else {
                        Icon(Icons.Rounded.ViewInAr, contentDescription = null, tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(44.dp))
                        Text(item.title, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

private fun assetKindBadge(item: SwipeFeedItem): String {
    if (item.appId.equals("com.fabushi.global-dharma", ignoreCase = true)) return "全球法布施"
    if (item.sourceKind == "hosted_web_game" || item.distributionKind.equals("hostedUrl", ignoreCase = true)) {
        return "网页应用"
    }
    return when (item.assetKind.lowercase(Locale.ROOT)) {
        "scene3d", "scene_3d" -> "3D 世界"
        "game3d", "game_3d" -> "3D 游戏"
        "game2d", "game_2d" -> "2D 游戏"
        "animation2d", "animation_2d" -> "2D 动画"
        "web_game" -> "网页游戏"
        "ui_plugin" -> "UI 插件"
        else -> when (item.sourceKind) {
            "code_scene" -> "3D 场景"
            "installed_plugin" -> "本地插件"
            else -> "交互作品"
        }
    }
}

private class SwipeLoopbackBridge(
    private val appId: String,
    private val expectedUrl: String,
    private val currentPageUrl: AtomicReference<String>,
    private val kernelClient: KernelClient,
    private val scope: CoroutineScope,
    private val webView: WebView,
) {
    @JavascriptInterface
    fun postMessage(rawJson: String) {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return
        val id = obj.optString("id", "")
        if (!isBridgeOriginTrusted(currentPageUrl.get(), expectedUrl, PluginOverlayMode.FAPP_LOOPBACK)) {
            val errOut = JSONObject()
                .put("protocol", "fabushi.host.v1")
                .put("id", id)
                .put("ok", false)
                .put("error", JSONObject().put("code", -32001).put("kind", "PERMISSION_DENIED").put("message", "Origin mismatch"))
            val script = buildHostRpcReplyScript(id, errOut.toString())
            webView.post { webView.evaluateJavascript(script, null) }
            return
        }
        scope.launch(Dispatchers.IO) {
            val res = kernelClient.pluginsDispatchHostRpc(appId, obj)
            val out = res.getOrElse {
                JSONObject().put("protocol", "fabushi.host.v1").put("id", id).put("ok", false)
            }
            val script = buildHostRpcReplyScript(id, out.toString())
            webView.post {
                webView.evaluateJavascript(script, null)
            }
        }
    }
}

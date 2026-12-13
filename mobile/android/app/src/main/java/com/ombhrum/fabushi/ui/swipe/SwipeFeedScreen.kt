package com.ombhrum.fabushi.ui.swipe

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.view.MotionEvent
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.ombhrum.fabushi.core.KernelClient
import com.ombhrum.fabushi.core.pluginsDispatchHostRpc
import com.ombhrum.fabushi.model.SwipeFeedItem
import com.ombhrum.fabushi.ui.plugins.PluginKeepAwakeController
import com.ombhrum.fabushi.viewmodel.SwipeViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Desktop v2.59.0 "刷一刷" (Swipe Feed) Screen for live interactive 3D/game/UI plugins & Code Scenes.
 * Only the currently settled page mounts a live WebView to guarantee smooth 60fps swiping & bounded RAM.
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

    // Bind Desktop v2.60.2 keep-awake wake lock while active in Swipe Feed
    val keepAwake = remember(context) { PluginKeepAwakeController(context) }
    DisposableEffect(keepAwakeWhenLocked, state.items.isNotEmpty()) {
        keepAwake.sync(active = state.items.isNotEmpty(), keepAwakeWhenLocked = keepAwakeWhenLocked)
        onDispose { keepAwake.release() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0D14)),
    ) {
        when {
            state.isLoading && state.items.isEmpty() -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(color = Color.White)
                    Text("正在准备交互式插件与 3D 场景…", color = Color.White.copy(alpha = 0.85f))
                }
            }

            state.items.isEmpty() -> {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Rounded.Explore, contentDescription = null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(48.dp))
                    Text("暂无可刷的交互作品", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Button(onClick = { viewModel.refresh() }) { Text("重新加载") }
                }
            }

            else -> {
                val pagerState = rememberPagerState(
                    initialPage = state.currentIndex.coerceIn(0, state.items.lastIndex),
                    pageCount = { state.items.size },
                )

                LaunchedEffect(pagerState.settledPage, state.items.size) {
                    if (pagerState.settledPage in state.items.indices) {
                        viewModel.onPageSelected(pagerState.settledPage)
                    }
                }

                VerticalPager(
                    state = pagerState,
                    beyondViewportPageCount = 0,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    val item = state.items[page]
                    val isCurrentPage = pagerState.settledPage == page
                    val resolvedUrl = state.resolvedUrls[item.id] ?: item.launchUrl
                    val isInstalling = item.id in state.installingIds

                    SwipeFeedPage(
                        item = item,
                        resolvedUrl = resolvedUrl,
                        isCurrentPage = isCurrentPage,
                        isInstalling = isInstalling,
                        muted = state.muted,
                        tourPlaying = state.tourPlaying,
                        userTookOver = state.userTookOver,
                        kernelClient = kernelClient,
                        scope = scope,
                        onUserTakeOver = viewModel::onUserTakeOver,
                        onToggleTour = viewModel::toggleTour,
                        onToggleMute = viewModel::toggleMute,
                        onRefresh = viewModel::refresh,
                        onLike = { viewModel.toggleLike(item) },
                        onBookmark = { viewModel.toggleBookmark(item) },
                        onComments = {
                            val sid = item.sceneId
                            if (!sid.isNullOrBlank()) viewModel.openComments(sid)
                            else onShowMessage("该本地插件暂不支持云端评论")
                        },
                        onFullscreen = { onOpenFullscreen(item) },
                        onCompanionBot = {
                            item.companionBotUsername?.takeIf { it.isNotBlank() }?.let(onOpenCompanionBot)
                        },
                        onReport = { reportTarget = item },
                    )
                }
            }
        }
    }

    // Comments Bottom Sheet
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

    // Moderation Report Dialog
    reportTarget?.let { target ->
        var selectedReason by remember { mutableStateOf("spam") }
        var detail by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { reportTarget = null },
            title = { Text("举报作品：${target.title}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("spam" to "垃圾广告", "inappropriate" to "不当内容", "broken" to "无法运行").forEach { (key, label) ->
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

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
private fun SwipeFeedPage(
    item: SwipeFeedItem,
    resolvedUrl: String?,
    isCurrentPage: Boolean,
    isInstalling: Boolean,
    muted: Boolean,
    tourPlaying: Boolean,
    userTookOver: Boolean,
    kernelClient: KernelClient,
    scope: CoroutineScope,
    onUserTakeOver: () -> Unit,
    onToggleTour: () -> Unit,
    onToggleMute: () -> Unit,
    onRefresh: () -> Unit,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    onComments: () -> Unit,
    onFullscreen: () -> Unit,
    onCompanionBot: () -> Unit,
    onReport: () -> Unit,
) {
    var activeWebView by remember(item.id) { mutableStateOf<WebView?>(null) }

    // Push tour play/pause state into active WebView
    LaunchedEffect(tourPlaying, muted, activeWebView) {
        val wv = activeWebView ?: return@LaunchedEffect
        wv.evaluateJavascript(
            """
            try {
              window.postMessage({ type: 'fabushi:tour', playing: $tourPlaying, muted: $muted }, '*');
              if (window.FabushiAutoTour && typeof window.FabushiAutoTour.setPlaying === 'function') {
                window.FabushiAutoTour.setPlaying($tourPlaying);
              }
            } catch (e) {}
            """.trimIndent(),
            null,
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Live WebView ONLY when page is current & URL is resolved
        if (isCurrentPage && !resolvedUrl.isNullOrBlank()) {
            val isHostedIsolated = item.sourceKind == "hosted_web_game" ||
                item.distributionKind.equals("hostedUrl", ignoreCase = true)

            DisposableEffect(item.id, resolvedUrl) {
                onDispose {
                    activeWebView?.let { wv ->
                        runCatching {
                            wv.stopLoading()
                            wv.removeJavascriptInterface("FabushiNativeBridge")
                            wv.destroy()
                        }
                    }
                    activeWebView = null
                }
            }

            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(AndroidColor.parseColor("#0A0D14"))
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            mediaPlaybackRequiresUserGesture = false
                            mixedContentMode = if (resolvedUrl.startsWith("http://127.0.0.1:")) {
                                WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            } else {
                                WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            }
                            userAgentString = "$userAgentString FabushiAndroid/3.1.0"
                        }

                        if (!isHostedIsolated && !item.appId.isNullOrBlank()) {
                            addJavascriptInterface(
                                SwipeLoopbackBridge(item.appId, kernelClient, scope, this),
                                "FabushiNativeBridge",
                            )
                        }

                        // Touch-drag takeover detection for Desktop Auto-Tour parity
                        setOnTouchListener { _, ev ->
                            if (ev.action == MotionEvent.ACTION_DOWN || ev.action == MotionEvent.ACTION_MOVE) {
                                onUserTakeOver()
                            }
                            false
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean = true
                        }
                        webViewClient = WebViewClient()
                        activeWebView = this
                        loadUrl(resolvedUrl)
                    }
                },
            )
        } else {
            // Lightweight placeholder for off-screen pages or installing items
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF151C2C), Color(0xFF0A0D14)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (isInstalling || isCurrentPage) {
                        CircularProgressIndicator(color = Color.White)
                        Text(
                            text = if (isInstalling) "正在安装「${item.title}」…" else "正在启动「${item.title}」…",
                            color = Color.White.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        Icon(Icons.Rounded.ViewInAr, contentDescription = null, tint = Color.White.copy(alpha = 0.45f), modifier = Modifier.size(48.dp))
                        Text(item.title, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }

        // Top translucent bar: Source badge + Auto-Tour status + Mute + Refresh
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.Black.copy(alpha = 0.55f),
                ) {
                    Text(
                        text = sourceKindBadge(item.sourceKind),
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
                if (item.tourSupported || item.autoPlayTour) {
                    Surface(
                        onClick = onToggleTour,
                        shape = RoundedCornerShape(16.dp),
                        color = Color.Black.copy(alpha = 0.55f),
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
                                    tourPlaying -> "自动导览中"
                                    userTookOver -> "已接管 · 重播"
                                    else -> "继续导览"
                                },
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    onClick = onToggleMute,
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.55f),
                ) {
                    Icon(
                        imageVector = if (muted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                        contentDescription = "静音切换",
                        tint = Color.White,
                        modifier = Modifier.padding(8.dp).size(18.dp),
                    )
                }
                Surface(
                    onClick = onRefresh,
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.55f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "刷新",
                        tint = Color.White,
                        modifier = Modifier.padding(8.dp).size(18.dp),
                    )
                }
            }
        }

        // Bottom-left metadata card
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(0.76f)
                .padding(start = 14.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = item.title,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.description.isNotBlank()) {
                Text(
                    text = item.description,
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val metaLine = listOfNotNull(
                item.authorName?.takeIf { it.isNotBlank() }?.let { "@$it" },
                item.controlsHint?.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (metaLine.isNotBlank()) {
                Text(
                    text = metaLine,
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Right vertical action rail (Like, Bookmark, Comments, Fullscreen, Bot Chat, Report)
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 10.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SwipeRailAction(
                icon = if (item.viewerLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                tint = if (item.viewerLiked) Color(0xFFFF3B30) else Color.White,
                label = item.likeCount.toString(),
                onClick = onLike,
            )
            SwipeRailAction(
                icon = if (item.viewerBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                tint = if (item.viewerBookmarked) Color(0xFFFFCC00) else Color.White,
                label = item.bookmarkCount.toString(),
                onClick = onBookmark,
            )
            SwipeRailAction(
                icon = Icons.Rounded.ChatBubbleOutline,
                tint = Color.White,
                label = "评论",
                onClick = onComments,
            )
            SwipeRailAction(
                icon = Icons.Rounded.Fullscreen,
                tint = Color.White,
                label = "全屏",
                onClick = onFullscreen,
            )
            if (!item.companionBotUsername.isNullOrBlank()) {
                SwipeRailAction(
                    icon = Icons.Rounded.SmartToy,
                    tint = Color(0xFF5AC8FA),
                    label = "助手",
                    onClick = onCompanionBot,
                )
            }
            SwipeRailAction(
                icon = Icons.Rounded.Flag,
                tint = Color.White.copy(alpha = 0.75f),
                label = "举报",
                onClick = onReport,
            )
        }
    }
}

@Composable
private fun SwipeRailAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    label: String,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.55f),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.padding(10.dp).size(22.dp),
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}

private fun sourceKindBadge(kind: String): String = when (kind) {
    "installed_plugin" -> "本地插件"
    "catalog_plugin" -> "精选插件"
    "hosted_web_game" -> "网页游戏"
    "code_scene" -> "3D 场景"
    else -> "交互作品"
}

private class SwipeLoopbackBridge(
    private val appId: String,
    private val kernelClient: KernelClient,
    private val scope: CoroutineScope,
    private val webView: WebView,
) {
    @JavascriptInterface
    fun postMessage(rawJson: String) {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return
        val id = obj.optString("id", "")
        scope.launch(Dispatchers.IO) {
            val res = kernelClient.pluginsDispatchHostRpc(appId, obj)
            val out = res.getOrElse {
                JSONObject().put("protocol", "fabushi.host.v1").put("id", id).put("ok", false)
            }
            val quoted = JSONObject.quote(out.toString())
            webView.post {
                webView.evaluateJavascript(
                    "window.__fabushiNativeReply && window.__fabushiNativeReply(${JSONObject.quote(id)}, $quoted);",
                    null,
                )
            }
        }
    }
}

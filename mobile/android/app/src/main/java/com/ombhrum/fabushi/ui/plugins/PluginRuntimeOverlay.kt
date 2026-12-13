package com.ombhrum.fabushi.ui.plugins

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.ombhrum.fabushi.core.KernelClient
import com.ombhrum.fabushi.core.miniAppsCloudStorageGet
import com.ombhrum.fabushi.core.miniAppsCloudStorageSet
import com.ombhrum.fabushi.core.miniAppsSendAction
import com.ombhrum.fabushi.core.pluginsDispatchHostRpc
import com.ombhrum.fabushi.core.pluginsRecordCrash
import com.ombhrum.fabushi.model.ActivePluginSession
import com.ombhrum.fabushi.model.PluginOverlayMode
import com.ombhrum.fabushi.ui.theme.LocalFabushiColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Unified Desktop-aligned Android Plugin & MiniApp Runtime Overlay.
 *
 * Hosts all 4 Desktop runtime modes:
 * 1. [PluginOverlayMode.FAPP_LOOPBACK]: Local `.fapp`/`.zip` served by Rust `LocalSceneRuntimeServer`
 *    (`http://127.0.0.1:<port>/s/<token>/fapp/<app_id>/`) with offline Three.js r180, `fabushi.host.v1`
 *    RPC, native UI bridge, and `FABUSHI_WEBMCP_BRIDGE_JS` v3.
 * 2. [PluginOverlayMode.MINIAPP_ONLINE]: Bot MiniApp with `Telegram.WebApp` + `TelegramWebviewProxy`
 *    shim, CloudStorage, MainButton/BackButton/Haptics, and WebMCP v3 AI Copilot bridge.
 * 3. [PluginOverlayMode.HOSTED_WEB_GAME]: Origin-isolated HTTPS game/web app (ZERO JS bridge when
 *    `bridgeMode == "none"`).
 * 4. [PluginOverlayMode.CODE_SCENE]: Fullscreen interactive 3D/Canvas Code Scene via loopback server.
 *
 * Also supports L1 [FabushiDeclarativeUi] rendering whenever `uiSchemaJson` is present or offline
 * WebView is unavailable, and binds Desktop v2.60.2 [PluginKeepAwakeController].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginRuntimeOverlay(
    session: ActivePluginSession,
    kernelClient: KernelClient,
    keepAwakeWhenLocked: Boolean,
    onClose: () -> Unit,
    onSendChatData: (chatId: Long?, data: String) -> Unit = { _, _ -> },
    onShowToast: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ext = LocalFabushiColors.current

    var dynamicTitle by remember(session) { mutableStateOf(session.title) }
    var headerBgColor by remember(session) { mutableStateOf<Color?>(null) }
    var showBackBtn by remember(session) { mutableStateOf(false) }
    var mainButtonText by remember(session) { mutableStateOf<String?>(null) }
    var mainButtonVisible by remember(session) { mutableStateOf(false) }
    var pageProgress by remember(session) { mutableIntStateOf(0) }
    var crashedReason by remember(session) { mutableStateOf<String?>(null) }
    var webViewRef by remember(session) { mutableStateOf<WebView?>(null) }
    var useDeclarativeTab by remember(session) {
        mutableStateOf(session.url.isNullOrBlank() && !session.uiSchemaJson.isNullOrBlank())
    }

    val declarativeSchema = remember(session.uiSchemaJson) {
        session.uiSchemaJson?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { MiniAppUiSchema.fromJson(JSONObject(raw)) }.getOrNull()
        }
    }

    // Bind Desktop v2.60.2 keep-awake wake lock for active plugin session
    val keepAwakeController = remember(context) { PluginKeepAwakeController(context) }
    DisposableEffect(session, keepAwakeWhenLocked) {
        keepAwakeController.sync(active = true, keepAwakeWhenLocked = keepAwakeWhenLocked)
        onDispose { keepAwakeController.release() }
    }

    BackHandler(enabled = true) {
        val wv = webViewRef
        if (showBackBtn && wv != null) {
            wv.evaluateJavascript("window.Telegram?.WebApp?.BackButton?._trigger?.();", null)
        } else if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onClose()
        }
    }

    val modeLabel = when (session.mode) {
        PluginOverlayMode.FAPP_LOOPBACK -> if (session.offlineFallback) "本地离线" else "本地插件"
        PluginOverlayMode.MINIAPP_ONLINE -> "在线应用"
        PluginOverlayMode.HOSTED_WEB_GAME -> "网页游戏"
        PluginOverlayMode.CODE_SCENE -> "3D 场景"
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = ext.cardSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Compact Desktop/Telegram-style Top Bar
            Surface(
                color = headerBgColor ?: ext.cardSurface,
                tonalElevation = 1.dp,
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (showBackBtn) {
                            IconButton(onClick = {
                                webViewRef?.evaluateJavascript(
                                    "window.Telegram?.WebApp?.BackButton?._trigger?.();",
                                    null,
                                )
                            }) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                            }
                        } else {
                            IconButton(onClick = onClose) {
                                Icon(Icons.Rounded.Close, contentDescription = "关闭")
                            }
                        }

                        Column(modifier = Modifier.weight(1f).padding(horizontal = 6.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = dynamicTitle.ifBlank { "应用" },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = ext.botBadgeBg,
                                ) {
                                    Text(
                                        text = modeLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ext.botBadgeText,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            session.controlsHint?.takeIf { it.isNotBlank() }?.let { hint ->
                                Text(
                                    text = hint,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ext.secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        if (declarativeSchema != null && !session.url.isNullOrBlank()) {
                            TextButton(onClick = { useDeclarativeTab = !useDeclarativeTab }) {
                                Text(if (useDeclarativeTab) "网页视图" else "原生卡片", style = MaterialTheme.typography.labelMedium)
                            }
                        }

                        if (!session.url.isNullOrBlank() && !useDeclarativeTab) {
                            IconButton(onClick = {
                                crashedReason = null
                                webViewRef?.reload()
                            }) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
                            }
                        }

                        if (showBackBtn) {
                            IconButton(onClick = onClose) {
                                Icon(Icons.Rounded.Close, contentDescription = "关闭")
                            }
                        }
                    }

                    if (pageProgress in 1..99 && !useDeclarativeTab) {
                        LinearProgressIndicator(
                            progress = { pageProgress / 100f },
                            modifier = Modifier.fillMaxWidth().height(2.dp),
                        )
                    }
                    HorizontalDivider(color = ext.divider)
                }
            }

            // Main Runtime Content
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    crashedReason != null -> {
                        PluginCrashFallbackView(
                            reason = crashedReason ?: "渲染进程异常退出",
                            hasDeclarativeFallback = declarativeSchema != null,
                            onReload = {
                                crashedReason = null
                                webViewRef?.reload()
                            },
                            onSwitchDeclarative = {
                                crashedReason = null
                                useDeclarativeTab = true
                            },
                            onClose = onClose,
                        )
                    }

                    useDeclarativeTab && declarativeSchema != null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(14.dp),
                        ) {
                            FabushiDeclarativeUi(
                                schema = declarativeSchema,
                                onAction = { action ->
                                    scope.launch {
                                        val payload = JSONObject()
                                            .put("widget_id", action.widgetId)
                                            .apply {
                                                action.stringValue?.let { put("value", it) }
                                                action.boolValue?.let { put("checked", it) }
                                                action.intValue?.let { put("count", it) }
                                            }
                                        val botUser = session.botUsername
                                        val shortName = session.shortName
                                        if (!botUser.isNullOrBlank() && !shortName.isNullOrBlank()) {
                                            kernelClient.miniAppsSendAction(
                                                botUsername = botUser,
                                                shortName = shortName,
                                                actionId = action.actionId,
                                                payload = payload,
                                                chatId = session.chatId,
                                            ).onFailure { err -> onShowToast(err.message ?: "操作失败") }
                                        } else if (!session.appId.isNullOrBlank()) {
                                            val rpc = JSONObject()
                                                .put("protocol", "fabushi.host.v1")
                                                .put("id", "l1_${System.currentTimeMillis()}")
                                                .put("method", "ui.action")
                                                .put("params", payload.put("action_id", action.actionId))
                                            kernelClient.pluginsDispatchHostRpc(session.appId, rpc)
                                        } else {
                                            onShowToast("已触发: ${action.actionId}")
                                        }
                                    }
                                },
                            )
                        }
                    }

                    !session.url.isNullOrBlank() -> {
                        PluginWebViewSurface(
                            session = session,
                            kernelClient = kernelClient,
                            scope = scope,
                            onWebViewReady = { webViewRef = it },
                            onProgress = { pageProgress = it },
                            onTitleChange = { if (it.isNotBlank()) dynamicTitle = it },
                            onHeaderColorChange = { hex -> headerBgColor = parseOptionalColor(hex) },
                            onBackButtonVisible = { showBackBtn = it },
                            onMainButtonChanged = { visible, text ->
                                mainButtonVisible = visible
                                mainButtonText = text
                            },
                            onSendChatData = { data -> onSendChatData(session.chatId, data) },
                            onShowToast = onShowToast,
                            onClose = onClose,
                            onCrash = { reason ->
                                crashedReason = reason
                                session.appId?.let { appId ->
                                    scope.launch { kernelClient.pluginsRecordCrash(appId, reason) }
                                }
                            },
                        )
                    }

                    else -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("该插件无可视界面", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "这是一个后台技能/MCP/自动化插件，可在对话中通过斜杠命令或机器人工具自动调用。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ext.secondaryText,
                                    modifier = Modifier.padding(horizontal = 32.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Telegram WebApp MainButton Footer
            if (mainButtonVisible && !mainButtonText.isNullOrBlank() && !useDeclarativeTab) {
                Surface(color = ext.cardSurface, tonalElevation = 2.dp) {
                    Button(
                        onClick = {
                            webViewRef?.evaluateJavascript(
                                "window.Telegram?.WebApp?.MainButton?._trigger?.();",
                                null,
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .heightIn(min = 48.dp),
                    ) {
                        Text(mainButtonText.orEmpty(), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PluginWebViewSurface(
    session: ActivePluginSession,
    kernelClient: KernelClient,
    scope: CoroutineScope,
    onWebViewReady: (WebView) -> Unit,
    onProgress: (Int) -> Unit,
    onTitleChange: (String) -> Unit,
    onHeaderColorChange: (String) -> Unit,
    onBackButtonVisible: (Boolean) -> Unit,
    onMainButtonChanged: (Boolean, String?) -> Unit,
    onSendChatData: (String) -> Unit,
    onShowToast: (String) -> Unit,
    onClose: () -> Unit,
    onCrash: (String) -> Unit,
) {
    val context = LocalContext.current
    val targetUrl = session.url ?: return
    val isIsolatedHostedGame = session.mode == PluginOverlayMode.HOSTED_WEB_GAME &&
        session.bridgeMode.equals("none", ignoreCase = true)

    var createdWebView by remember(session) { mutableStateOf<WebView?>(null) }

    DisposableEffect(session) {
        onDispose {
            createdWebView?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.removeJavascriptInterface("FabushiNativeBridge")
                    wv.removeJavascriptInterface("TelegramWebviewProxy")
                    wv.destroy()
                }
            }
            createdWebView = null
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    databaseEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = false
                    mediaPlaybackRequiresUserGesture = false
                    setSupportZoom(false)
                    builtInZoomControls = false
                    displayZoomControls = false
                    mixedContentMode = if (targetUrl.startsWith("http://127.0.0.1:")) {
                        WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    } else {
                        WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    }
                    cacheMode = WebSettings.LOAD_DEFAULT
                    userAgentString = "$userAgentString FabushiAndroid/3.1.0"
                }

                if (!isIsolatedHostedGame) {
                    val nativeBridge = FabushiPluginJsBridge(
                        session = session,
                        kernelClient = kernelClient,
                        scope = scope,
                        webView = this,
                        onTitleChange = onTitleChange,
                        onHeaderColorChange = onHeaderColorChange,
                        onBackButtonVisible = onBackButtonVisible,
                        onMainButtonChanged = onMainButtonChanged,
                        onSendChatData = onSendChatData,
                        onShowToast = onShowToast,
                        onHaptic = { triggerHaptic(ctx) },
                        onOpenExternalUrl = { url ->
                            runCatching {
                                ctx.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }.onFailure { onShowToast("无法打开链接: $url") }
                        },
                        onClose = onClose,
                    )
                    addJavascriptInterface(nativeBridge, "FabushiNativeBridge")
                    addJavascriptInterface(nativeBridge, "TelegramWebviewProxy")
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        onProgress(newProgress)
                    }

                    override fun onReceivedTitle(view: WebView?, title: String?) {
                        if (!title.isNullOrBlank() && !title.startsWith("http")) {
                            onTitleChange(title)
                        }
                    }

                    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean = true
                }

                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (view == null || isIsolatedHostedGame) return
                        view.evaluateJavascript(
                            buildHostCompatBootstrapJs(session),
                            null,
                        )
                        session.webMcpBridgeJs?.takeIf { it.isNotBlank() }?.let { bridgeJs ->
                            view.evaluateJavascript(bridgeJs, null)
                        }
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean {
                        val reqUri = request?.url ?: return false
                        val scheme = reqUri.scheme?.lowercase().orEmpty()
                        if (scheme == "http" || scheme == "https") {
                            // Keep same-origin or loopback navigation inside WebView
                            val targetHost = Uri.parse(targetUrl).host.orEmpty()
                            if (reqUri.host.equals(targetHost, ignoreCase = true) ||
                                reqUri.host == "127.0.0.1"
                            ) {
                                return false
                            }
                            if (isIsolatedHostedGame) {
                                runCatching {
                                    ctx.startActivity(
                                        Intent(Intent.ACTION_VIEW, reqUri)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                                return true
                            }
                            return false
                        }
                        // Block file://, content://, javascript: top-level navigations
                        return true
                    }

                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: RenderProcessGoneDetail?,
                    ): Boolean {
                        val didCrash = detail?.didCrash() == true
                        onCrash(if (didCrash) "WebView 渲染进程崩溃" else "系统回收了 WebView 进程")
                        return true
                    }
                }

                createdWebView = this
                onWebViewReady(this)
                loadUrl(targetUrl)
            }
        },
    )
}

private class FabushiPluginJsBridge(
    private val session: ActivePluginSession,
    private val kernelClient: KernelClient,
    private val scope: CoroutineScope,
    private val webView: WebView,
    private val onTitleChange: (String) -> Unit,
    private val onHeaderColorChange: (String) -> Unit,
    private val onBackButtonVisible: (Boolean) -> Unit,
    private val onMainButtonChanged: (Boolean, String?) -> Unit,
    private val onSendChatData: (String) -> Unit,
    private val onShowToast: (String) -> Unit,
    private val onHaptic: () -> Unit,
    private val onOpenExternalUrl: (String) -> Unit,
    private val onClose: () -> Unit,
) {
    /** Unified `fabushi.host.v1` bridge for native UI actions and Rust host RPC calls. */
    @JavascriptInterface
    fun postMessage(rawJson: String) {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return
        val id = obj.optString("id", "")
        val method = obj.optString("method", "")
        val params = obj.optJSONObject("params") ?: JSONObject()

        when (method) {
            "ui.showToast", "ui.toast" -> {
                val msg = params.optString("message", params.optString("text", ""))
                if (msg.isNotBlank()) webView.post { onShowToast(msg) }
                replyOk(id, JSONObject().put("shown", true))
            }
            "ui.setTitle" -> {
                val title = params.optString("title", "")
                if (title.isNotBlank()) webView.post { onTitleChange(title) }
                replyOk(id, JSONObject().put("ok", true))
            }
            "ui.setHeaderColor" -> {
                val color = params.optString("color", "")
                if (color.isNotBlank()) webView.post { onHeaderColorChange(color) }
                replyOk(id, JSONObject().put("ok", true))
            }
            "ui.haptic", "haptic.impact" -> {
                webView.post { onHaptic() }
                replyOk(id, JSONObject().put("ok", true))
            }
            "ui.close" -> {
                webView.post { onClose() }
                replyOk(id, JSONObject().put("ok", true))
            }
            "ui.openExternalUrl" -> {
                val url = params.optString("url", "")
                if (url.startsWith("https://") || url.startsWith("http://")) {
                    webView.post { onOpenExternalUrl(url) }
                    replyOk(id, JSONObject().put("opened", true))
                } else {
                    replyErr(id, "INVALID_URL", "Only http(s) URLs allowed")
                }
            }
            "chat.sendData" -> {
                val data = params.optString("data", "")
                if (data.isNotBlank()) webView.post { onSendChatData(data) }
                replyOk(id, JSONObject().put("sent", true))
            }
            else -> {
                val appId = session.appId
                if (appId.isNullOrBlank()) {
                    replyErr(id, "NO_APP_ID", "Plugin app_id unavailable for host RPC $method")
                    return
                }
                scope.launch(Dispatchers.IO) {
                    val res = kernelClient.pluginsDispatchHostRpc(appId, obj)
                    val out = res.getOrElse { err ->
                        JSONObject()
                            .put("protocol", "fabushi.host.v1")
                            .put("id", id)
                            .put("ok", false)
                            .put("error", JSONObject().put("code", -32000).put("message", err.message ?: "RPC failed"))
                    }
                    deliverHostRpcResponse(id, out)
                }
            }
        }
    }

    /** Telegram WebApp compatibility channel (`window.TelegramWebviewProxy.postEvent(type, data)`). */
    @JavascriptInterface
    fun postEvent(eventType: String, eventData: String?) {
        val data = runCatching {
            if (!eventData.isNullOrBlank()) JSONObject(eventData) else JSONObject()
        }.getOrDefault(JSONObject())

        when (eventType) {
            "web_app_ready", "web_app_expand" -> Unit
            "web_app_close" -> webView.post { onClose() }
            "web_app_trigger_haptic_feedback" -> webView.post { onHaptic() }
            "web_app_set_header_color" -> {
                val hex = data.optString("color", "")
                if (hex.startsWith("#")) webView.post { onHeaderColorChange(hex) }
            }
            "web_app_setup_back_button" -> {
                webView.post { onBackButtonVisible(data.optBoolean("is_visible", false)) }
            }
            "web_app_setup_main_button" -> {
                val vis = data.optBoolean("is_visible", false)
                val txt = data.optString("text", "")
                webView.post { onMainButtonChanged(vis, txt) }
            }
            "web_app_data_send" -> {
                val raw = data.optString("data", eventData.orEmpty())
                if (raw.isNotBlank()) webView.post { onSendChatData(raw) }
            }
            "web_app_open_link" -> {
                val url = data.optString("url", "")
                if (url.startsWith("https://") || url.startsWith("http://")) {
                    webView.post { onOpenExternalUrl(url) }
                }
            }
            "web_app_invoke_custom_method" -> {
                handleTelegramCustomMethod(data)
            }
        }
    }

    private fun handleTelegramCustomMethod(data: JSONObject) {
        val reqId = data.optString("req_id", "")
        val method = data.optString("method", "")
        val params = data.optJSONObject("params") ?: JSONObject()
        val botUsername = session.botUsername.orEmpty()
        if (botUsername.isBlank()) {
            deliverTelegramCustomResult(reqId, null, "NO_BOT_CONTEXT")
            return
        }
        scope.launch(Dispatchers.IO) {
            when (method) {
                "getStorageValues" -> {
                    val keysArr = params.optJSONArray("keys") ?: JSONArray()
                    val keys = (0 until keysArr.length()).map { keysArr.optString(it) }.filter { it.isNotBlank() }
                    kernelClient.miniAppsCloudStorageGet(botUsername, keys)
                        .onSuccess { map ->
                            val out = JSONObject()
                            map.forEach { (k, v) -> out.put(k, v) }
                            deliverTelegramCustomResult(reqId, out, null)
                        }
                        .onFailure { err -> deliverTelegramCustomResult(reqId, null, err.message ?: "error") }
                }
                "saveStorageValue" -> {
                    val k = params.optString("key", "")
                    val v = params.optString("value", "")
                    kernelClient.miniAppsCloudStorageSet(botUsername, k, v)
                        .onSuccess { deliverTelegramCustomResult(reqId, true, null) }
                        .onFailure { err -> deliverTelegramCustomResult(reqId, null, err.message ?: "error") }
                }
                else -> deliverTelegramCustomResult(reqId, null, "UNSUPPORTED_METHOD")
            }
        }
    }

    private fun replyOk(id: String, result: JSONObject) {
        if (id.isBlank()) return
        val out = JSONObject()
            .put("protocol", "fabushi.host.v1")
            .put("id", id)
            .put("ok", true)
            .put("result", result)
        deliverHostRpcResponse(id, out)
    }

    private fun replyErr(id: String, kind: String, message: String) {
        if (id.isBlank()) return
        val out = JSONObject()
            .put("protocol", "fabushi.host.v1")
            .put("id", id)
            .put("ok", false)
            .put("error", JSONObject().put("code", -32000).put("kind", kind).put("message", message))
        deliverHostRpcResponse(id, out)
    }

    private fun deliverHostRpcResponse(id: String, payload: JSONObject) {
        val json = JSONObject.quote(payload.toString())
        webView.post {
            webView.evaluateJavascript(
                "window.__fabushiNativeReply && window.__fabushiNativeReply(${JSONObject.quote(id)}, $json);",
                null,
            )
        }
    }

    private fun deliverTelegramCustomResult(reqId: String, result: Any?, error: String?) {
        val payload = JSONObject().put("req_id", reqId).apply {
            if (error != null) put("error", error) else put("result", result ?: JSONObject.NULL)
        }
        val quoted = JSONObject.quote(payload.toString())
        webView.post {
            webView.evaluateJavascript(
                "window.Telegram?.WebView?.receiveEvent?.('custom_method_invoked', JSON.parse($quoted));",
                null,
            )
        }
    }
}

@Composable
private fun PluginCrashFallbackView(
    reason: String,
    hasDeclarativeFallback: Boolean,
    onReload: () -> Unit,
    onSwitchDeclarative: () -> Unit,
    onClose: () -> Unit,
) {
    val ext = LocalFabushiColors.current
    Column(
        modifier = Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.Warning, contentDescription = null, tint = ext.warningOrange, modifier = Modifier.size(44.dp))
        Spacer(Modifier.height(12.dp))
        Text("应用页面已暂停", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(reason, style = MaterialTheme.typography.bodySmall, color = ext.secondaryText)
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onReload) { Text("重新加载") }
            if (hasDeclarativeFallback) {
                OutlinedButton(onClick = onSwitchDeclarative) { Text("切换原生卡片") }
            }
            TextButton(onClick = onClose) { Text("关闭") }
        }
    }
}

private fun buildHostCompatBootstrapJs(session: ActivePluginSession): String {
    val initDataQuoted = JSONObject.quote(session.initData)
    val appIdQuoted = JSONObject.quote(session.appId.orEmpty())
    return """
        (function() {
          if (window.__fabushiAndroidBootstrapped) return;
          window.__fabushiAndroidBootstrapped = true;

          // 1. Native callback dispatcher for FabushiNativeBridge.postMessage
          var pending = Object.create(null);
          window.__fabushiNativeReply = function(id, rawJson) {
            var fn = pending[id];
            if (!fn) return;
            delete pending[id];
            try { fn(JSON.parse(rawJson)); } catch (e) { fn({ ok: false, error: { message: String(e) } }); }
          };
          window.__fabushiNativeCall = function(method, params) {
            return new Promise(function(resolve) {
              var id = 'and_' + Date.now() + '_' + Math.random().toString(36).slice(2, 8);
              pending[id] = resolve;
              if (window.FabushiNativeBridge && window.FabushiNativeBridge.postMessage) {
                window.FabushiNativeBridge.postMessage(JSON.stringify({
                  protocol: 'fabushi.host.v1',
                  id: id,
                  app_id: $appIdQuoted,
                  method: method,
                  params: params || {}
                }));
              } else {
                delete pending[id];
                resolve({ ok: false, error: { message: 'bridge unavailable' } });
              }
            });
          };

          // 2. Telegram.WebApp compatibility shim for Bot MiniApps
          if (!window.Telegram) window.Telegram = {};
          if (!window.Telegram.WebView) {
            var listeners = Object.create(null);
            window.Telegram.WebView = {
              postEvent: function(type, cb, data) {
                try {
                  window.TelegramWebviewProxy && window.TelegramWebviewProxy.postEvent(type, JSON.stringify(data || {}));
                } catch (e) {}
                if (typeof cb === 'function') cb();
              },
              onEvent: function(type, fn) {
                if (!listeners[type]) listeners[type] = [];
                listeners[type].push(fn);
              },
              receiveEvent: function(type, data) {
                var arr = listeners[type] || [];
                for (var i = 0; i < arr.length; i++) {
                  try { arr[i](type, data); } catch (e) {}
                }
              }
            };
          }
          if (!window.Telegram.WebApp) {
            var mainCb = null, backCb = null;
            var mainBtn = {
              text: 'CONTINUE', isVisible: false, isActive: true,
              setText: function(t) { this.text = t; syncMain(); return this; },
              show: function() { this.isVisible = true; syncMain(); return this; },
              hide: function() { this.isVisible = false; syncMain(); return this; },
              onClick: function(fn) { mainCb = fn; return this; },
              offClick: function() { mainCb = null; return this; },
              _trigger: function() { if (mainCb) mainCb(); }
            };
            function syncMain() {
              window.Telegram.WebView.postEvent('web_app_setup_main_button', null, {
                is_visible: mainBtn.isVisible, text: mainBtn.text
              });
            }
            var backBtn = {
              isVisible: false,
              show: function() { this.isVisible = true; window.Telegram.WebView.postEvent('web_app_setup_back_button', null, { is_visible: true }); return this; },
              hide: function() { this.isVisible = false; window.Telegram.WebView.postEvent('web_app_setup_back_button', null, { is_visible: false }); return this; },
              onClick: function(fn) { backCb = fn; return this; },
              offClick: function() { backCb = null; return this; },
              _trigger: function() { if (backCb) backCb(); }
            };
            var customReqSeq = 1;
            var customCallbacks = Object.create(null);
            window.Telegram.WebView.onEvent('custom_method_invoked', function(_, payload) {
              var cb = payload && customCallbacks[payload.req_id];
              if (!cb) return;
              delete customCallbacks[payload.req_id];
              cb(payload.error || null, payload.result);
            });
            function invokeCustom(method, params, cb) {
              var reqId = 'req_' + (customReqSeq++);
              if (cb) customCallbacks[reqId] = cb;
              window.Telegram.WebView.postEvent('web_app_invoke_custom_method', null, { req_id: reqId, method: method, params: params });
            }
            window.Telegram.WebApp = {
              initData: $initDataQuoted,
              initDataUnsafe: {},
              version: '7.10',
              platform: 'android',
              colorScheme: window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light',
              isExpanded: true,
              viewportHeight: window.innerHeight,
              viewportStableHeight: window.innerHeight,
              MainButton: mainBtn,
              BackButton: backBtn,
              HapticFeedback: {
                impactOccurred: function(s) { window.Telegram.WebView.postEvent('web_app_trigger_haptic_feedback', null, { type: 'impact', impact_style: s || 'light' }); },
                notificationOccurred: function(t) { window.Telegram.WebView.postEvent('web_app_trigger_haptic_feedback', null, { type: 'notification', notification_type: t || 'success' }); },
                selectionChanged: function() { window.Telegram.WebView.postEvent('web_app_trigger_haptic_feedback', null, { type: 'selection_change' }); }
              },
              CloudStorage: {
                getItem: function(key, cb) { invokeCustom('getStorageValues', { keys: [key] }, function(err, res) { cb && cb(err, res ? res[key] : ''); }); },
                getItems: function(keys, cb) { invokeCustom('getStorageValues', { keys: keys }, cb); },
                setItem: function(key, value, cb) { invokeCustom('saveStorageValue', { key: key, value: String(value) }, cb); }
              },
              ready: function() { window.Telegram.WebView.postEvent('web_app_ready', null, {}); },
              expand: function() { window.Telegram.WebView.postEvent('web_app_expand', null, {}); },
              close: function() { window.Telegram.WebView.postEvent('web_app_close', null, {}); },
              sendData: function(d) { window.Telegram.WebView.postEvent('web_app_data_send', null, { data: String(d) }); },
              setHeaderColor: function(c) { window.Telegram.WebView.postEvent('web_app_set_header_color', null, { color: c }); },
              openLink: function(url) { window.Telegram.WebView.postEvent('web_app_open_link', null, { url: url }); },
              openTelegramLink: function(url) { window.Telegram.WebView.postEvent('web_app_open_link', null, { url: url }); }
            };
          }
        })();
    """.trimIndent()
}

private fun triggerHaptic(context: android.content.Context) {
    runCatching {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(android.content.Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(android.content.Context.VIBRATOR_SERVICE) as? Vibrator
        }
        vibrator?.vibrate(VibrationEffect.createOneShot(18L, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}

private fun parseOptionalColor(raw: String): Color? {
    val cleaned = raw.trim().removePrefix("#")
    return runCatching {
        when (cleaned.length) {
            6 -> Color((0xFF000000L or cleaned.toLong(16)).toInt())
            8 -> Color(cleaned.toLong(16).toInt())
            else -> null
        }
    }.getOrNull()
}

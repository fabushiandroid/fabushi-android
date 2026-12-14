package com.ombhrum.fabushi.ui.plugins

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ombhrum.fabushi.buildDeferredMiniAppLaunchUrl
import com.ombhrum.fabushi.core.KernelClient
import com.ombhrum.fabushi.core.miniAppsCloudStorageDelete
import com.ombhrum.fabushi.core.miniAppsCloudStorageGet
import com.ombhrum.fabushi.core.miniAppsCloudStorageSet
import com.ombhrum.fabushi.core.miniAppsSendAction
import com.ombhrum.fabushi.core.pluginsApproveOnceRpc
import com.ombhrum.fabushi.core.pluginsDispatchHostRpc
import com.ombhrum.fabushi.core.pluginsRecordCrash
import com.ombhrum.fabushi.model.ActivePluginSession
import com.ombhrum.fabushi.model.HostEvent
import com.ombhrum.fabushi.model.PluginOverlayMode
import com.ombhrum.fabushi.ui.theme.LocalFabushiColors
import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure-JVM helper: checks whether [candidateUrl] is allowed to stay inside an isolated
 * `HostedUrl` WebView given [targetUrl] and declared [allowedNavOrigins].
 */
internal fun isHostedOriginAllowed(
    candidateUrl: String,
    targetUrl: String,
    allowedNavOrigins: List<String>,
): Boolean {
    val candidateOrigin = normalizeHttpOrigin(candidateUrl) ?: return false
    val allowSet = allowedNavOrigins
        .mapNotNull(::normalizeHttpOrigin)
        .ifEmpty { listOfNotNull(normalizeHttpOrigin(targetUrl)) }
    if (allowSet.isEmpty()) return false
    return candidateOrigin in allowSet
}

internal fun normalizeHttpOrigin(rawUrl: String): String? {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return null
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
    if (scheme != "http" && scheme != "https") return null
    if (uri.userInfo != null || uri.rawUserInfo != null) return null
    val host = uri.host?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return null
    val defaultPort = if (scheme == "https") 443 else 80
    val portSuffix = if (uri.port > 0 && uri.port != defaultPort) ":${uri.port}" else ""
    return "$scheme://$host$portSuffix"
}

/**
 * Pure-JVM origin confinement check for `@JavascriptInterface` calls (`FabushiNativeBridge`).
 * Fails closed if the active WebView document navigated away from its bound origin.
 */
internal fun isBridgeOriginTrusted(
    currentUrl: String?,
    expectedUrl: String,
    mode: PluginOverlayMode,
): Boolean {
    val curOrigin = currentUrl?.let(::normalizeHttpOrigin) ?: return false
    val expOrigin = normalizeHttpOrigin(expectedUrl) ?: return false
    return when (mode) {
        PluginOverlayMode.FAPP_LOOPBACK, PluginOverlayMode.CODE_SCENE -> {
            val host = runCatching { URI(curOrigin).host?.lowercase(Locale.ROOT) }.getOrNull()
            host == "127.0.0.1" && curOrigin.equals(expOrigin, ignoreCase = true)
        }
        PluginOverlayMode.MINIAPP_ONLINE -> {
            curOrigin.equals(expOrigin, ignoreCase = true)
        }
        PluginOverlayMode.HOSTED_WEB_GAME -> {
            curOrigin.equals(expOrigin, ignoreCase = true)
        }
    }
}

/** Whether `FabushiNativeBridge` / `fabushi.host.v1` should be attached for [session]. */
internal fun shouldInjectPluginBridge(session: ActivePluginSession): Boolean {
    if (session.mode == PluginOverlayMode.HOSTED_WEB_GAME &&
        session.bridgeMode.equals("none", ignoreCase = true)
    ) {
        return false
    }
    return true
}

/** Whether `@JavascriptInterface TelegramWebviewProxy` & `window.Telegram.WebApp` should be injected. */
internal fun shouldInjectTelegramProxy(session: ActivePluginSession): Boolean =
    session.mode == PluginOverlayMode.MINIAPP_ONLINE

/** Resolves the initial URL passed to `WebView.loadUrl`, appending `#tgWebAppData` for online MiniApps. */
internal fun resolveInitialLoadUrl(session: ActivePluginSession): String {
    val base = session.url?.trim().orEmpty()
    if (base.isEmpty()) return ""
    if (session.mode == PluginOverlayMode.MINIAPP_ONLINE && session.initData.isNotBlank()) {
        return buildDeferredMiniAppLaunchUrl(base, session.initData, "8.0")
    }
    return base
}

/** Delivers a `fabushi.host.v1` RPC reply to all canonical listeners (`__fabushiHostReceive`, etc.). */
internal fun buildHostRpcReplyScript(id: String, payloadJson: String): String {
    val idQuoted = JSONObject.quote(id)
    val payloadQuoted = JSONObject.quote(payloadJson)
    return """
        (function() {
          var raw = $payloadQuoted;
          try { if (typeof window.__fabushiHostReceive === 'function') window.__fabushiHostReceive(raw); } catch (e) {}
          try { if (typeof window.__FABUSHI_HOST_ON_MESSAGE__ === 'function') window.__FABUSHI_HOST_ON_MESSAGE__(raw); } catch (e) {}
          try { if (typeof window.__fabushiNativeReply === 'function') window.__fabushiNativeReply($idQuoted, raw); } catch (e) {}
        })();
    """.trimIndent()
}

/** Pushes Desktop-aligned `host.visibilityChanged` / `host.focusChanged` and scene suspend/resume events. */
internal fun buildLifecycleVisibilityScript(visible: Boolean, focused: Boolean): String {
    val visPayload = JSONObject()
        .put("protocol", "fabushi.host.v1")
        .put("event", "host.visibilityChanged")
        .put("payload", JSONObject().put("visible", visible).put("occluded", !visible))
        .toString()
    val focusPayload = JSONObject()
        .put("protocol", "fabushi.host.v1")
        .put("event", "host.focusChanged")
        .put("payload", JSONObject().put("focused", focused).put("windowActive", visible && focused))
        .toString()
    val sceneCmd = if (visible) "resume_view" else "suspend"
    return """
        (function() {
          var evs = [${JSONObject.quote(visPayload)}, ${JSONObject.quote(focusPayload)}];
          for (var i = 0; i < evs.length; i++) {
            try { if (typeof window.__fabushiHostReceive === 'function') window.__fabushiHostReceive(evs[i]); } catch (e) {}
            try { window.dispatchEvent(new CustomEvent('fabushi:hostMessage', { detail: JSON.parse(evs[i]) })); } catch (e) {}
          }
          try {
            if (window.__FABUSHI_SCENE_HOST__ && typeof window.__FABUSHI_SCENE_HOST__.command === 'function') {
              window.__FABUSHI_SCENE_HOST__.command('$sceneCmd');
            }
          } catch (e) {}
        })();
    """.trimIndent()
}

private data class PendingRpcApproval(
    val id: String,
    val appId: String,
    val method: String,
    val params: JSONObject,
    val rawRequest: JSONObject,
    val message: String,
    val originalResponse: JSONObject,
    val onDecision: (approved: Boolean) -> Unit,
)

/**
 * Unified Desktop v2.64.0-aligned Android Plugin & MiniApp Runtime Overlay.
 *
 * Hosts all 4 Desktop runtime tracks cleanly:
 * 1. [PluginOverlayMode.FAPP_LOOPBACK]: Local `.fapp`/`.zip` served by Rust `LocalSceneRuntimeServer`
 *    with `fabushi.host.v1` bridge, `ApproveOnce` confirmations, drained `PluginShellAction`s,
 *    `.imePadding()`, file chooser, and circuit breaker crash recovery.
 * 2. [PluginOverlayMode.MINIAPP_ONLINE]: Bot MiniApp with `#tgWebAppData=...` before `loadUrl`,
 *    early `Telegram.WebApp` + `TelegramWebviewProxy` + WebMCP v3 injection.
 * 3. [PluginOverlayMode.HOSTED_WEB_GAME]: Origin-isolated third-party HTTPS Web App (`allowedNavOrigins`,
 *    ZERO bridge injection when `bridgeMode == "none"`, browser nav toolbar + attribution).
 * 4. [PluginOverlayMode.CODE_SCENE]: Fullscreen interactive 3D/Canvas Code Scene via loopback server.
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
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val ext = LocalFabushiColors.current

    var dynamicTitle by remember(session) { mutableStateOf(session.title) }
    var headerBgColor by remember(session) { mutableStateOf<Color?>(null) }
    var showBackBtn by remember(session) { mutableStateOf(false) }
    var mainButtonText by remember(session) { mutableStateOf<String?>(null) }
    var mainButtonVisible by remember(session) { mutableStateOf(false) }
    var pageProgress by remember(session) { mutableIntStateOf(0) }
    var canGoBack by remember(session) { mutableStateOf(false) }
    var canGoForward by remember(session) { mutableStateOf(false) }
    var crashedReason by remember(session) { mutableStateOf<String?>(null) }
    var loadErrorReason by remember(session) { mutableStateOf<String?>(null) }
    var reloadGeneration by remember(session) { mutableIntStateOf(0) }
    var webViewRef by remember(session) { mutableStateOf<WebView?>(null) }
    var pendingApproval by remember(session) { mutableStateOf<PendingRpcApproval?>(null) }
    var pendingExternalUrl by remember(session) { mutableStateOf<String?>(null) }
    var useDeclarativeTab by remember(session) {
        mutableStateOf(session.url.isNullOrBlank() && !session.uiSchemaJson.isNullOrBlank())
    }

    // Native Android file picker backing `<input type="file">` inside WebViews (e.g. Global Dharma)
    var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val singleFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val cb = pendingFileCallback
        pendingFileCallback = null
        cb?.onReceiveValue(if (uri != null) arrayOf(uri) else null)
    }
    val multiFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val cb = pendingFileCallback
        pendingFileCallback = null
        cb?.onReceiveValue(if (uris.isNotEmpty()) uris.toTypedArray() else null)
    }
    DisposableEffect(Unit) {
        onDispose {
            pendingFileCallback?.onReceiveValue(null)
            pendingFileCallback = null
        }
    }

    val declarativeSchema = remember(session.uiSchemaJson) {
        session.uiSchemaJson?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { MiniAppUiSchema.fromJson(JSONObject(raw)) }.getOrNull()
        }
    }

    // Bind Desktop keep-awake wake lock for active plugin session
    val keepAwakeController = remember(context) { PluginKeepAwakeController(context) }
    DisposableEffect(session, keepAwakeWhenLocked) {
        keepAwakeController.sync(active = true, keepAwakeWhenLocked = keepAwakeWhenLocked)
        onDispose { keepAwakeController.release() }
    }

    // Dispatch visibility / focus lifecycle notifications on Android pause/resume
    DisposableEffect(lifecycleOwner, webViewRef) {
        val observer = LifecycleEventObserver { _, event ->
            val wv = webViewRef ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    runCatching { wv.onResume() }
                    wv.evaluateJavascript(buildLifecycleVisibilityScript(visible = true, focused = true), null)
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

    // Listen to Rust-drained PluginShellAction events and MiniAppWebMcpCommand events
    LaunchedEffect(session, kernelClient) {
        kernelClient.events.collect { ev ->
            when (ev) {
                is HostEvent.PluginShellAction -> {
                    val activeApp = session.appId
                    if (!activeApp.isNullOrBlank() && ev.appId.isNotBlank() &&
                        !activeApp.equals(ev.appId, ignoreCase = true)
                    ) {
                        return@collect
                    }
                    when (ev.method) {
                        "ui.toast", "ui.showToast" -> {
                            val msg = ev.params.optString("message", ev.params.optString("text", ""))
                            if (msg.isNotBlank()) onShowToast(msg)
                        }
                        "ui.haptics", "ui.haptic" -> triggerHaptic(context)
                        "ui.setChrome" -> {
                            ev.params.optString("title", "").takeIf { it.isNotBlank() }?.let { dynamicTitle = it }
                            val colorHex = ev.params.optString("headerColor", "")
                                .ifBlank { ev.params.optString("backgroundColor", "") }
                                .ifBlank { ev.params.optString("color", "") }
                            if (colorHex.isNotBlank()) parseOptionalColor(colorHex)?.let { headerBgColor = it }
                        }
                        "ui.close" -> onClose()
                        "ui.openExternal", "ui.openExternalUrl" -> {
                            val url = ev.params.optString("url", "")
                            if (url.startsWith("https://") || url.startsWith("http://")) {
                                pendingExternalUrl = url
                            }
                        }
                        "chat.sendData" -> {
                            val data = ev.params.optString("data", ev.params.optString("text", ""))
                            if (data.isNotBlank()) onSendChatData(session.chatId, data)
                        }
                        "chat.sendCard" -> {
                            val title = ev.params.optString("title", "")
                            val summary = ev.params.optString("summary", ev.params.optString("body", ev.params.optString("text", "")))
                            val formatted = listOf(title, summary).filter { it.isNotBlank() }.joinToString("\n")
                                .ifBlank { ev.params.toString() }
                            onSendChatData(session.chatId, formatted)
                        }
                    }
                }
                is HostEvent.MiniAppWebMcpCommand -> {
                    val wv = webViewRef ?: return@collect
                    if (!shouldInjectPluginBridge(session)) return@collect
                    val quoted = JSONObject.quote(ev.commandJson.toString())
                    wv.post {
                        wv.evaluateJavascript(
                            """
                            (function() {
                              try {
                                var cmd = JSON.parse($quoted);
                                if (window.__GPUI_WEBMCP__ && typeof window.__GPUI_WEBMCP__.handleHostCommand === 'function') {
                                  window.__GPUI_WEBMCP__.handleHostCommand(cmd);
                                } else {
                                  window.dispatchEvent(new CustomEvent('fabushi:webmcp', { detail: cmd }));
                                }
                              } catch (e) {}
                            })();
                            """.trimIndent(),
                            null,
                        )
                    }
                }
                else -> Unit
            }
        }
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

    val isHostedWebApp = session.mode == PluginOverlayMode.HOSTED_WEB_GAME
    val modeLabel = when (session.mode) {
        PluginOverlayMode.FAPP_LOOPBACK -> if (session.offlineFallback) "本地离线" else "本地插件"
        PluginOverlayMode.MINIAPP_ONLINE -> "在线应用"
        PluginOverlayMode.HOSTED_WEB_GAME -> "网页应用"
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
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Compact Desktop/Telegram-style Top Bar (with browser nav controls for HostedUrl Web Apps)
            Surface(
                color = headerBgColor ?: ext.cardSurface,
                tonalElevation = 1.dp,
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .padding(horizontal = 4.dp),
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

                        if (isHostedWebApp) {
                            IconButton(
                                onClick = { webViewRef?.goBack() },
                                enabled = canGoBack,
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "后退", modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                onClick = { webViewRef?.goForward() },
                                enabled = canGoForward,
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "前进", modifier = Modifier.size(20.dp))
                            }
                        }

                        Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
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
                                    modifier = Modifier.weight(1f, fill = false),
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
                            val subtitle = when {
                                isHostedWebApp -> session.attributionText?.takeIf { it.isNotBlank() }
                                    ?: session.canonicalOrigin?.takeIf { it.isNotBlank() }
                                else -> session.controlsHint?.takeIf { it.isNotBlank() }
                            }
                            subtitle?.let { sub ->
                                Text(
                                    text = sub,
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
                                if (crashedReason != null || loadErrorReason != null) {
                                    crashedReason = null
                                    loadErrorReason = null
                                    reloadGeneration++
                                } else {
                                    webViewRef?.reload()
                                }
                            }) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
                            }
                        }

                        if (isHostedWebApp && !session.url.isNullOrBlank()) {
                            IconButton(onClick = {
                                val u = webViewRef?.url?.takeIf { it.startsWith("http") } ?: session.url
                                openInSystemBrowser(context, u, onShowToast)
                            }) {
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "在浏览器打开", modifier = Modifier.size(20.dp))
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
                    crashedReason != null || loadErrorReason != null -> {
                        PluginCrashFallbackView(
                            reason = crashedReason ?: loadErrorReason ?: "页面加载失败",
                            hasDeclarativeFallback = declarativeSchema != null,
                            onReload = {
                                crashedReason = null
                                loadErrorReason = null
                                webViewRef = null
                                reloadGeneration++
                            },
                            onSwitchDeclarative = {
                                crashedReason = null
                                loadErrorReason = null
                                webViewRef = null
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
                        key(session, reloadGeneration) {
                            PluginWebViewSurface(
                                session = session,
                                reloadGeneration = reloadGeneration,
                                kernelClient = kernelClient,
                                scope = scope,
                                onWebViewReady = { webViewRef = it },
                                onWebViewDisposed = { disposed ->
                                    if (webViewRef === disposed) webViewRef = null
                                },
                                onProgress = { pageProgress = it },
                                onNavStateChanged = { back, fwd ->
                                    canGoBack = back
                                    canGoForward = fwd
                                },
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
                                onRequestExternalUrl = { url -> pendingExternalUrl = url },
                                onRequestRpcApproval = { req -> pendingApproval = req },
                                onOpenFileChooser = { callback, multiple, mimeTypes ->
                                    pendingFileCallback?.onReceiveValue(null)
                                    pendingFileCallback = callback
                                    val types = mimeTypes.ifEmpty { arrayOf("*/*") }
                                    runCatching {
                                        if (multiple) multiFilePicker.launch(types)
                                        else singleFilePicker.launch(types)
                                    }.onFailure {
                                        pendingFileCallback?.onReceiveValue(null)
                                        pendingFileCallback = null
                                        onShowToast("无法打开文件选择器")
                                    }
                                },
                                onLoadError = { reason -> loadErrorReason = reason },
                                onCrash = { reason ->
                                    crashedReason = reason
                                    session.appId?.let { appId ->
                                        scope.launch { kernelClient.pluginsRecordCrash(appId, reason) }
                                    }
                                },
                            )
                        }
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

    // Single-use value-bound ApproveOnce confirmation modal (payments / high-risk scopes / openExternal / sendData)
    pendingApproval?.let { req ->
        AlertDialog(
            onDismissRequest = {
                pendingApproval = null
                req.onDecision(false)
            },
            title = { Text("授权确认 · ${dynamicTitle.ifBlank { req.appId }}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = describeRpcApproval(req.method, req.params, req.message),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = "本次授权仅对当前单次操作有效（ApproveOnce）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    pendingApproval = null
                    req.onDecision(true)
                }) { Text("批准一次") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingApproval = null
                    req.onDecision(false)
                }) { Text("拒绝") }
            },
        )
    }

    // External URL confirmation dialog (prevents silent external redirects)
    pendingExternalUrl?.let { extUrl ->
        AlertDialog(
            onDismissRequest = { pendingExternalUrl = null },
            title = { Text("打开外部链接") },
            text = { Text("将在系统浏览器中打开：\n$extUrl", style = MaterialTheme.typography.bodySmall) },
            confirmButton = {
                Button(onClick = {
                    pendingExternalUrl = null
                    openInSystemBrowser(context, extUrl, onShowToast)
                }) { Text("打开") }
            },
            dismissButton = {
                TextButton(onClick = { pendingExternalUrl = null }) { Text("取消") }
            },
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PluginWebViewSurface(
    session: ActivePluginSession,
    reloadGeneration: Int,
    kernelClient: KernelClient,
    scope: CoroutineScope,
    onWebViewReady: (WebView) -> Unit,
    onWebViewDisposed: (WebView?) -> Unit,
    onProgress: (Int) -> Unit,
    onNavStateChanged: (canGoBack: Boolean, canGoForward: Boolean) -> Unit,
    onTitleChange: (String) -> Unit,
    onHeaderColorChange: (String) -> Unit,
    onBackButtonVisible: (Boolean) -> Unit,
    onMainButtonChanged: (Boolean, String?) -> Unit,
    onSendChatData: (String) -> Unit,
    onShowToast: (String) -> Unit,
    onClose: () -> Unit,
    onRequestExternalUrl: (String) -> Unit,
    onRequestRpcApproval: (PendingRpcApproval) -> Unit,
    onOpenFileChooser: (ValueCallback<Array<Uri>>, Boolean, Array<String>) -> Unit,
    onLoadError: (String) -> Unit,
    onCrash: (String) -> Unit,
) {
    val context = LocalContext.current
    val initialUrl = remember(session) { resolveInitialLoadUrl(session) }
    if (initialUrl.isBlank()) return

    val injectPluginBridge = remember(session) { shouldInjectPluginBridge(session) }
    val injectTelegramProxy = remember(session) { shouldInjectTelegramProxy(session) }
    val isHostedIsolated = session.mode == PluginOverlayMode.HOSTED_WEB_GAME
    val currentPageUrl = remember(session, reloadGeneration) { AtomicReference(initialUrl) }

    var createdWebView by remember(session, reloadGeneration) { mutableStateOf<WebView?>(null) }

    DisposableEffect(session, reloadGeneration) {
        onDispose {
            val wv = createdWebView
            onWebViewDisposed(wv)
            wv?.let {
                runCatching {
                    it.stopLoading()
                    it.removeJavascriptInterface("FabushiNativeBridge")
                    it.removeJavascriptInterface("TelegramWebviewProxy")
                    it.destroy()
                }
            }
            createdWebView = null
        }
    }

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
                    setSupportZoom(isHostedIsolated)
                    builtInZoomControls = isHostedIsolated
                    displayZoomControls = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    cacheMode = WebSettings.LOAD_DEFAULT
                    userAgentString = "$userAgentString FabushiAndroid/3.2.0"
                }

                if (injectPluginBridge) {
                    val nativeBridge = FabushiPluginJsBridge(
                        session = session,
                        expectedOriginUrl = initialUrl,
                        currentPageUrl = currentPageUrl,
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
                        onOpenExternalUrl = onRequestExternalUrl,
                        onRequestRpcApproval = onRequestRpcApproval,
                        onClose = onClose,
                    )
                    addJavascriptInterface(nativeBridge, "FabushiNativeBridge")
                    if (injectTelegramProxy) {
                        addJavascriptInterface(nativeBridge, "TelegramWebviewProxy")
                    }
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

                    override fun onShowFileChooser(
                        webView: WebView?,
                        filePathCallback: ValueCallback<Array<Uri>>?,
                        fileChooserParams: FileChooserParams?,
                    ): Boolean {
                        if (filePathCallback == null) return false
                        val multiple = fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE
                        val accept = fileChooserParams?.acceptTypes
                            ?.filter { it.isNotBlank() }
                            ?.map { raw -> if (raw.contains('/')) raw else "*/*" }
                            ?.distinct()
                            ?.toTypedArray()
                            ?: arrayOf("*/*")
                        onOpenFileChooser(filePathCallback, multiple, accept)
                        return true
                    }

                    override fun onPermissionRequest(request: PermissionRequest?) {
                        val req = request ?: return
                        val granted = mutableListOf<String>()
                        for (res in req.resources) {
                            when (res) {
                                PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> granted += res
                                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> {
                                    if (!isHostedIsolated &&
                                        ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                    ) {
                                        granted += res
                                    }
                                }
                                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> {
                                    if (!isHostedIsolated &&
                                        ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                    ) {
                                        granted += res
                                    }
                                }
                            }
                        }
                        if (granted.isNotEmpty()) req.grant(granted.toTypedArray()) else req.deny()
                    }

                    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean = true
                }

                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        if (!url.isNullOrBlank()) currentPageUrl.set(url)
                        if (view == null) return
                        onNavStateChanged(view.canGoBack(), view.canGoForward())
                        if (injectPluginBridge && isBridgeOriginTrusted(url ?: currentPageUrl.get(), initialUrl, session.mode)) {
                            view.evaluateJavascript(
                                buildHostCompatBootstrapJs(session, injectTelegram = injectTelegramProxy),
                                null,
                            )
                            session.webMcpBridgeJs?.takeIf { it.isNotBlank() }?.let { bridgeJs ->
                                view.evaluateJavascript(bridgeJs, null)
                            }
                        }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (!url.isNullOrBlank()) currentPageUrl.set(url)
                        if (view == null) return
                        onNavStateChanged(view.canGoBack(), view.canGoForward())
                        if (!injectPluginBridge || !isBridgeOriginTrusted(url ?: currentPageUrl.get(), initialUrl, session.mode)) return
                        view.evaluateJavascript(
                            buildHostCompatBootstrapJs(session, injectTelegram = injectTelegramProxy),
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
                        val scheme = reqUri.scheme?.lowercase(Locale.ROOT).orEmpty()
                        if (scheme == "http" || scheme == "https") {
                            val reqStr = reqUri.toString()
                            if (isHostedIsolated) {
                                if (isHostedOriginAllowed(reqStr, initialUrl, session.allowedNavOrigins)) {
                                    return false
                                }
                                onRequestExternalUrl(reqStr)
                                return true
                            }
                            if (isBridgeOriginTrusted(reqStr, initialUrl, session.mode)) {
                                return false
                            }
                            if (request.isForMainFrame) {
                                onRequestExternalUrl(reqStr)
                                return true
                            }
                            return false
                        }
                        // Strictly block file://, content://, javascript:, intent:// top-level navigations
                        return true
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?,
                    ) {
                        super.onReceivedError(view, request, error)
                        if (request?.isForMainFrame == true) {
                            val desc = error?.description?.toString()?.takeIf { it.isNotBlank() } ?: "网络连接失败"
                            onLoadError("页面加载失败：$desc")
                        }
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        errorResponse: WebResourceResponse?,
                    ) {
                        super.onReceivedHttpError(view, request, errorResponse)
                        if (request?.isForMainFrame == true) {
                            val code = errorResponse?.statusCode ?: 500
                            if (code >= 400) {
                                onLoadError("服务器返回错误 (HTTP $code)")
                            }
                        }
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
                loadUrl(initialUrl)
            }
        },
    )
}

private class FabushiPluginJsBridge(
    private val session: ActivePluginSession,
    private val expectedOriginUrl: String,
    private val currentPageUrl: AtomicReference<String>,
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
    private val onRequestRpcApproval: (PendingRpcApproval) -> Unit,
    private val onClose: () -> Unit,
) {
    /** Unified `fabushi.host.v1` bridge for native UI actions and Rust host RPC calls. */
    @JavascriptInterface
    fun postMessage(rawJson: String) {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return
        val id = obj.optString("id", "")
        if (!isBridgeOriginTrusted(currentPageUrl.get(), expectedOriginUrl, session.mode)) {
            replyErr(id, "PERMISSION_DENIED", "Origin mismatch: bridge call rejected fail-closed")
            return
        }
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
            "ui.setChrome" -> {
                val title = params.optString("title", "")
                val color = params.optString("headerColor", params.optString("backgroundColor", params.optString("color", "")))
                webView.post {
                    if (title.isNotBlank()) onTitleChange(title)
                    if (color.isNotBlank()) onHeaderColorChange(color)
                }
                replyOk(id, JSONObject().put("ok", true))
            }
            "ui.haptic", "ui.haptics", "haptic.impact" -> {
                webView.post { onHaptic() }
                replyOk(id, JSONObject().put("ok", true))
            }
            "ui.close" -> {
                webView.post { onClose() }
                replyOk(id, JSONObject().put("ok", true))
            }
            "ui.openExternal", "ui.openExternalUrl" -> {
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
                    val errObj = out.optJSONObject("error")
                    val needsApproval = !out.optBoolean("ok", true) &&
                        (errObj?.optInt("code") == -32002 || errObj?.optString("kind") == "APPROVAL_REQUIRED")
                    if (needsApproval) {
                        val approval = PendingRpcApproval(
                            id = id,
                            appId = appId,
                            method = method,
                            params = params,
                            rawRequest = obj,
                            message = errObj?.optString("message", "").orEmpty(),
                            originalResponse = out,
                            onDecision = { approved ->
                                if (!approved) {
                                    deliverHostRpcResponse(id, out)
                                } else {
                                    scope.launch(Dispatchers.IO) {
                                        kernelClient.pluginsApproveOnceRpc(appId, method, params)
                                        val retried = kernelClient.pluginsDispatchHostRpc(appId, obj)
                                            .getOrElse { out }
                                        deliverHostRpcResponse(id, retried)
                                    }
                                }
                            },
                        )
                        webView.post { onRequestRpcApproval(approval) }
                    } else {
                        deliverHostRpcResponse(id, out)
                    }
                }
            }
        }
    }

    /** Telegram WebApp compatibility channel (`window.TelegramWebviewProxy.postEvent(type, data)`). */
    @JavascriptInterface
    fun postEvent(eventType: String, eventData: String?) {
        if (!isBridgeOriginTrusted(currentPageUrl.get(), expectedOriginUrl, session.mode)) return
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
        val shortName = session.shortName?.takeIf { it.isNotBlank() } ?: "app"
        if (botUsername.isBlank()) {
            deliverTelegramCustomResult(reqId, null, "NO_BOT_CONTEXT")
            return
        }
        scope.launch(Dispatchers.IO) {
            when (method) {
                "getStorageValues" -> {
                    val keysArr = params.optJSONArray("keys") ?: JSONArray()
                    val keys = (0 until keysArr.length()).map { keysArr.optString(it) }.filter { it.isNotBlank() }
                    kernelClient.miniAppsCloudStorageGet(botUsername, keys, shortName = shortName)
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
                    kernelClient.miniAppsCloudStorageSet(botUsername, k, v, shortName = shortName)
                        .onSuccess { deliverTelegramCustomResult(reqId, true, null) }
                        .onFailure { err -> deliverTelegramCustomResult(reqId, null, err.message ?: "error") }
                }
                "deleteStorageValues" -> {
                    val keysArr = params.optJSONArray("keys") ?: JSONArray()
                    for (i in 0 until keysArr.length()) {
                        val k = keysArr.optString(i)
                        if (k.isNotBlank()) {
                            kernelClient.miniAppsCloudStorageDelete(botUsername, k, shortName = shortName)
                        }
                    }
                    deliverTelegramCustomResult(reqId, true, null)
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
        val script = buildHostRpcReplyScript(id, payload.toString())
        webView.post {
            webView.evaluateJavascript(script, null)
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

internal fun describeRpcApproval(method: String, params: JSONObject, fallbackMessage: String): String = when (method) {
    "payments.requestPayment", "payments.requestSubscription" -> {
        val token = params.optString("payToken", params.optString("pay_token", "")).take(16)
        "应用请求发起一次支付结算（令牌 ${token.ifBlank { "server-order" }}…）。确认后将由服务器权威核验并完成扣款。"
    }
    "auth.requestScope" -> {
        val scopesArr = params.optJSONArray("scopes")
        val scopeList = if (scopesArr != null && scopesArr.length() > 0) {
            (0 until scopesArr.length())
                .mapNotNull { i -> scopesArr.optString(i, "").takeIf { it.isNotBlank() } }
                .joinToString(", ")
        } else {
            ""
        }
        val scopes = scopeList.ifBlank { params.optString("scope", "profile").ifBlank { "profile" } }
        "应用请求访问你的账号敏感权限：$scopes"
    }
    "ui.openExternal" -> {
        "应用请求打开外部链接：${params.optString("url", "")}"
    }
    "chat.sendData" -> {
        "应用请求向当前对话发送应用数据。"
    }
    else -> fallbackMessage.ifBlank { "应用请求执行受保护操作：$method" }
}

private fun openInSystemBrowser(context: android.content.Context, url: String, onShowToast: (String) -> Unit) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.onFailure { onShowToast("无法打开链接: $url") }
}

internal fun buildHostCompatBootstrapJs(session: ActivePluginSession, injectTelegram: Boolean): String {
    val initDataQuoted = JSONObject.quote(session.initData)
    val appIdQuoted = JSONObject.quote(session.appId.orEmpty())
    val loopbackApproveWrapBlock = if (session.mode == PluginOverlayMode.FAPP_LOOPBACK) {
        """
          // Wrap loopback window.__FABUSHI_HOST_BRIDGE__ (idempotently) so -32002 / APPROVAL_REQUIRED
          // from /fapp-rpc invokes the native Android ApproveOnce modal -> plugins.approveOnceRpc -> retry.
          if (typeof window.__FABUSHI_HOST_BRIDGE__ === 'function' && !window.__FABUSHI_HOST_BRIDGE__.__fabushiAndroidApproveWrapped) {
            var __origFabushiHostBridge = window.__FABUSHI_HOST_BRIDGE__;
            var __wrappedFabushiHostBridge = function(req) {
              return Promise.resolve(__origFabushiHostBridge(req)).then(function(res) {
                var err = res && res.error;
                var needsApproval = res && res.ok === false && err &&
                  (err.code === -32002 || err.kind === 'APPROVAL_REQUIRED');
                if (needsApproval && req && req.method && typeof window.__fabushiNativeCall === 'function') {
                  return window.__fabushiNativeCall(req.method, req.params || {});
                }
                return res;
              });
            };
            __wrappedFabushiHostBridge.__fabushiAndroidApproveWrapped = true;
            window.__FABUSHI_HOST_BRIDGE__ = __wrappedFabushiHostBridge;
          }
        """.trimIndent()
    } else {
        ""
    }
    val telegramBlock = if (injectTelegram) {
        """
          // 2. Telegram.WebApp v8.0 compatibility shim (ONLY for MINIAPP_ONLINE)
          window.__TG_INIT_DATA__ = window.__TG_INIT_DATA__ || $initDataQuoted;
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
            var parsedUnsafe = {};
            try {
              var sp = new URLSearchParams($initDataQuoted || '');
              sp.forEach(function(v, k) {
                if (k === 'user' || k === 'receiver' || k === 'chat') {
                  try { parsedUnsafe[k] = JSON.parse(v); } catch (_) { parsedUnsafe[k] = v; }
                } else {
                  parsedUnsafe[k] = v;
                }
              });
            } catch (_) {}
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
              initDataUnsafe: parsedUnsafe,
              version: '8.0',
              platform: 'android',
              colorScheme: window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light',
              themeParams: {
                bg_color: '#060A12',
                secondary_bg_color: '#111B30',
                text_color: '#F1F5FF',
                hint_color: '#94A3B8',
                button_color: '#7C3AED',
                button_text_color: '#FFFFFF'
              },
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
                setItem: function(key, value, cb) { invokeCustom('saveStorageValue', { key: key, value: String(value) }, cb); },
                removeItem: function(key, cb) { invokeCustom('deleteStorageValues', { keys: [key] }, cb); },
                removeItems: function(keys, cb) { invokeCustom('deleteStorageValues', { keys: keys }, cb); }
              },
              ready: function() { window.Telegram.WebView.postEvent('web_app_ready', null, {}); },
              expand: function() { window.Telegram.WebView.postEvent('web_app_expand', null, {}); },
              close: function() { window.Telegram.WebView.postEvent('web_app_close', null, {}); },
              sendData: function(d) { window.Telegram.WebView.postEvent('web_app_data_send', null, { data: String(d) }); },
              setHeaderColor: function(c) { window.Telegram.WebView.postEvent('web_app_set_header_color', null, { color: c }); },
              openLink: function(url) { window.Telegram.WebView.postEvent('web_app_open_link', null, { url: url }); },
              openTelegramLink: function(url) { window.Telegram.WebView.postEvent('web_app_open_link', null, { url: url }); }
            };
          } else if ($initDataQuoted && !window.Telegram.WebApp.initData) {
            window.Telegram.WebApp.initData = $initDataQuoted;
          }
        """.trimIndent()
    } else {
        ""
    }
    return """
        (function() {
          if (!window.__fabushiAndroidBootstrapped) {
            window.__fabushiAndroidBootstrapped = true;

            // 1. Native callback dispatcher compatible with __fabushiHostReceive & __fabushiNativeReply
            var pending = Object.create(null);
            window.__fabushiNativeReply = function(id, rawJson) {
              var fn = pending[id];
              if (!fn) return;
              delete pending[id];
              try { fn(typeof rawJson === 'string' ? JSON.parse(rawJson) : rawJson); } catch (e) { fn({ ok: false, error: { message: String(e) } }); }
            };
            window.__fabushiNativeCall = function(method, params) {
              return new Promise(function(resolve) {
                var id = 'and_' + Date.now() + '_' + Math.random().toString(36).slice(2, 8);
                pending[id] = resolve;
                if (window.FabushiNativeBridge && window.FabushiNativeBridge.postMessage) {
                  window.FabushiNativeBridge.postMessage(JSON.stringify({
                    protocol: 'fabushi.host.v1',
                    id: id,
                    appId: $appIdQuoted,
                    method: method,
                    params: params || {}
                  }));
                } else {
                  delete pending[id];
                  resolve({ ok: false, error: { message: 'bridge unavailable' } });
                }
              });
            };
            $telegramBlock
          }
          $loopbackApproveWrapBlock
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

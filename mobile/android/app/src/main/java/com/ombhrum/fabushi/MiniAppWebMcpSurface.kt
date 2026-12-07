package com.ombhrum.fabushi

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ombhrum.fabushi.core.MahayanaHost
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val WEB_MCP_ORIGIN = "fabushi.ombhrum.com"
private const val LOCAL_WEB_MCP_ORIGIN = "miniapp.local.fabushi.invalid"

data class MiniAppLaunchResolution(
    val launchUrl: String,
    val signedInitData: String,
    val platform: String = "android",
)

internal fun isAllowedMiniAppUrl(url: String): Boolean {
    val uri = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    if (uri.userInfo != null) return false
    val host = uri.host?.lowercase(java.util.Locale.ROOT) ?: return false
    if (host != WEB_MCP_ORIGIN && host != LOCAL_WEB_MCP_ORIGIN) return false
    return uri.port == -1 || uri.port == 443
}

internal fun isLocalMiniAppUrl(url: String?): Boolean {
    if (url.isNullOrBlank() || !isAllowedMiniAppUrl(url)) return false
    val host = runCatching { java.net.URI(url.trim()).host?.lowercase(java.util.Locale.ROOT) }.getOrNull()
    return host == LOCAL_WEB_MCP_ORIGIN
}

/**
 * Appends signed `tgWebAppData` onto a validated Mini App URL fragment cleanly without duplicating
 * existing `#tgWebAppData=...` parameters (Spec `R6`).
 */
internal fun buildDeferredMiniAppLaunchUrl(baseUrl: String, signedInitData: String?, version: String = "8.0"): String {
    val cleanBase = baseUrl.trim()
    val initData = signedInitData?.trim().orEmpty()
    if (cleanBase.isEmpty() || initData.isEmpty()) return cleanBase
    val baseWithoutFragment = cleanBase.substringBefore('#')
    val encodedInit = URLEncoder.encode(initData, StandardCharsets.UTF_8.toString())
    val encodedVer = URLEncoder.encode(version.ifBlank { "8.0" }, StandardCharsets.UTF_8.toString())
    return "$baseWithoutFragment#tgWebAppData=$encodedInit&tgWebAppVersion=$encodedVer&tgWebAppPlatform=android"
}

/**
 * Builds a JS evaluation snippet invoking `window.Telegram.WebView.receiveEvent(eventType, eventData)`.
 */
internal fun buildTelegramWebViewReceiveEventScript(eventType: String, eventData: JSONObject = JSONObject()): String {
    val safeType = JSONObject.quote(eventType)
    val safeData = JSONObject.quote(eventData.toString())
    return "window.Telegram?.WebView?.receiveEvent?.($safeType, JSON.parse($safeData));"
}

internal class MiniAppLifecycleGate {
    private var _localPageLoaded = false
    private var _lifecycleActive = true
    private var _disposed = false
    private var _navigationFailed = false
    private var _navigationError: String? = null
    private val pendingWebMcpSettleCallbacks = CopyOnWriteArrayList<(String) -> Unit>()

    val localPageLoaded: Boolean
        get() = synchronized(this) { _localPageLoaded }
    val lifecycleActive: Boolean
        get() = synchronized(this) { _lifecycleActive }
    val localDocumentActive: Boolean
        get() = synchronized(this) { !_disposed && _lifecycleActive && _localPageLoaded && !_navigationFailed }
    val disposed: Boolean
        get() = synchronized(this) { _disposed }
    val navigationFailed: Boolean
        get() = synchronized(this) { _navigationFailed }
    val navigationError: String?
        get() = synchronized(this) { _navigationError }

    fun registerPendingWebMcpSettlement(onSettled: (reason: String) -> Unit): () -> Unit {
        pendingWebMcpSettleCallbacks.add(onSettled)
        return { pendingWebMcpSettleCallbacks.remove(onSettled) }
    }

    private fun settlePendingWebMcp(reason: String) {
        val callbacks = pendingWebMcpSettleCallbacks.toList()
        pendingWebMcpSettleCallbacks.clear()
        callbacks.forEach { cb -> runCatching { cb(reason) } }
    }

    fun onLocalHtmlLoaded() {
        synchronized(this) {
            if (_disposed) return
            _localPageLoaded = true
            _navigationFailed = false
            _navigationError = null
        }
    }

    fun onHostedUrlLoaded() {
        synchronized(this) {
            _localPageLoaded = false
            _navigationFailed = false
            _navigationError = null
        }
    }

    fun onPageStarted(url: String?) {
        synchronized(this) {
            _localPageLoaded = !_disposed && isLocalMiniAppUrl(url)
            _navigationFailed = false
            _navigationError = null
        }
    }

    fun onNavigationFailed(reason: String) {
        synchronized(this) {
            _navigationFailed = true
            _navigationError = reason.ifBlank { "NavigationFailed" }
            _localPageLoaded = false
        }
        settlePendingWebMcp("NavigationFailed: ${reason.ifBlank { "load error" }}")
    }

    fun onLifecycleEvent(event: Lifecycle.Event) {
        var shouldSettle = false
        synchronized(this) {
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> {
                    if (_disposed) return
                    _lifecycleActive = true
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    // A page that is no longer foregrounded loses its native
                    // execution grant. Long work must be resumed through the
                    // Host task owner after the page returns.
                    _lifecycleActive = false
                    shouldSettle = true
                }
                Lifecycle.Event.ON_DESTROY -> {
                    _disposed = true
                    _lifecycleActive = false
                    _localPageLoaded = false
                    shouldSettle = true
                }
                else -> Unit
            }
        }
        if (shouldSettle) settlePendingWebMcp("Lifecycle revoked (${event.name})")
    }

    fun onDispose() {
        synchronized(this) {
            _disposed = true
            _lifecycleActive = false
            _localPageLoaded = false
        }
        settlePendingWebMcp("MiniApp surface disposed")
    }

    fun canDispatchHostEvent(): Boolean = synchronized(this) {
        !_disposed && _lifecycleActive && _localPageLoaded && !_navigationFailed
    }

    fun dispatchHostEvent(event: JSONObject, deliver: (JSONObject) -> Unit): Boolean {
        if (!canDispatchHostEvent()) return false
        val projected = miniAppEventProjection(event)
        if (projected.length() == 0) return false
        if (!canDispatchHostEvent()) return false
        deliver(projected)
        return true
    }
}

private fun requestNativeApproval(context: android.content.Context, tool: MiniAppToolContract): Boolean {
    val decided = AtomicBoolean(false)
    val allowed = AtomicBoolean(false)
    val latch = CountDownLatch(1)
    val posted = runCatching {
        Handler(Looper.getMainLooper()).post {
            try {
                val warning = if (tool.approval == "destructive") {
                    "该操作可能产生破坏性修改。"
                } else {
                    "该操作会修改小程序或后台状态。"
                }
                AlertDialog.Builder(context)
                    .setTitle("允许 WebMCP 调用 ${tool.name}？")
                    .setMessage("${tool.description}\n\n$warning")
                    .setPositiveButton("允许") { _, _ ->
                        if (decided.compareAndSet(false, true)) {
                            allowed.set(true)
                            latch.countDown()
                        }
                    }
                    .setNegativeButton("取消") { _, _ ->
                        if (decided.compareAndSet(false, true)) latch.countDown()
                    }
                    .setOnCancelListener {
                        if (decided.compareAndSet(false, true)) latch.countDown()
                    }
                    .setOnDismissListener {
                        if (decided.compareAndSet(false, true)) latch.countDown()
                    }
                    .show()
            } catch (_: Throwable) {
                if (decided.compareAndSet(false, true)) latch.countDown()
            }
        }
    }.getOrDefault(false)
    if (!posted) {
        if (decided.compareAndSet(false, true)) latch.countDown()
        return false
    }
    latch.await(2, TimeUnit.MINUTES)
    return allowed.get()
}

internal class MiniAppNativeWebMcpBridge(
    private val plugin: MarketplacePlugin,
    private val context: android.content.Context,
    private val localDocumentActive: () -> Boolean,
    private val callRuntimeToolJson: (pluginId: String, name: String, argumentsJson: String) -> String,
    private val approvalPrompt: (MiniAppToolContract) -> Boolean = { tool -> requestNativeApproval(context, tool) },
    private val onTelegramWebViewPostEvent: ((eventType: String, eventData: String) -> Unit)? = null,
) {
    private val tools = plugin.tools.associateBy { it.name }

    @JavascriptInterface
    fun callTool(name: String, argumentsJson: String): String {
        if (!localDocumentActive()) {
            return JSONObject()
                .put("ok", false)
                .put("error", "Native WebMCP bridge is available only to the local MiniApp document")
                .toString()
        }
        // Discovery is answered by the host itself: it reveals only what this MiniApp
        // was already granted, and works before any tool is declared.
        if (name == CAPABILITY_PROBE_TOOL) {
            return JSONObject()
                .put("ok", true)
                .put("result", miniAppCapabilityAnswer(plugin.tools))
                .toString()
        }
        val tool = tools[name]
            ?: return JSONObject().put("ok", false).put("error", "Tool is not in this MiniApp contract").toString()
        if (tool.approval != "none") {
            val approved = runCatching { approvalPrompt(tool) }.getOrDefault(false)
            if (!approved) {
                return JSONObject().put("ok", false).put("error", "用户取消了 WebMCP Tool 调用").toString()
            }
            if (!localDocumentActive()) {
                return JSONObject().put("ok", false).put("error", "Local MiniApp document is not active").toString()
            }
        }
        return runCatching {
            val resultJson = callRuntimeToolJson(plugin.pluginId, name, argumentsJson)
            "{\"ok\":true,\"result\":$resultJson}"
        }.getOrElse { error ->
            JSONObject()
                .put("ok", false)
                .put("error", error.message ?: "WebMCP runtime call failed")
                .toString()
        }
    }

    @JavascriptInterface
    fun postEvent(eventType: String, eventData: String) {
        if (!localDocumentActive()) return
        val cleanType = eventType.trim().take(128)
        if (cleanType.isEmpty()) return
        onTelegramWebViewPostEvent?.invoke(cleanType, eventData.take(16_384))
    }
}

private const val CAPABILITY_PROBE_TOOL = "offline.capabilities"
private val CAPABILITY_PREFIXES = setOf(
    "offline", "selection", "transfer", "scan", "state", "config", "platform",
    "hotspot", "update", "diagnostics", "compat",
)

/** What this host granted to the MiniApp, derived from its declared tool contract. */
internal fun miniAppCapabilityDomains(tools: Collection<MiniAppToolContract>): List<String> = tools
    .map { it.name.substringBefore('.').lowercase() }
    .filter { it in CAPABILITY_PREFIXES }
    .distinct()
    .sorted()

internal fun miniAppCapabilityAnswer(tools: Collection<MiniAppToolContract>): JSONObject {
    val capabilities = miniAppCapabilityDomains(tools)
    return JSONObject()
        .put("contract", "fabushi.miniapp.tools.v1")
        .put("platform", "android")
        .put("capabilities", JSONArray(capabilities))
        .put("targetPools", JSONArray())
}

internal fun toolContractJson(plugin: MarketplacePlugin): String {
    val rows = JSONArray()
    // The probe is part of the injected contract so the page can discover what it was
    // granted before calling anything; callTool answers it without a native runtime hop.
    rows.put(
        JSONObject()
            .put("name", CAPABILITY_PROBE_TOOL)
            .put("title", CAPABILITY_PROBE_TOOL)
            .put("description", "Report which capabilities this host granted to the MiniApp.")
            .put("readOnlyHint", true)
            .put("annotations", JSONObject().put("readOnlyHint", true))
            .put("inputSchema", JSONObject().put("type", "object").put("properties", JSONObject())),
    )
    for (tool in plugin.tools) {
        val readOnly = tool.approval == "none"
        val row = JSONObject()
            .put("name", tool.name)
            .put("title", tool.title ?: tool.name)
            .put("description", tool.description)
            .put("readOnlyHint", readOnly)
            .put("annotations", JSONObject().put("readOnlyHint", readOnly))
        tool.inputSchemaJson?.let { schema ->
            runCatching { row.put("inputSchema", JSONObject(schema)) }
        }
        rows.put(row)
    }
    return rows.toString()
}

/** UI-safe Fabushi account projection. Account/session credentials never enter the WebView. */
internal fun miniAppAccountProjection(auth: JSONObject): JSONObject {
    val projection = JSONObject().put("loggedIn", auth.optBoolean("loggedIn", false))
    val source = auth.optJSONObject("user") ?: JSONObject()
    val user = JSONObject()
    for (key in listOf("id", "userId", "username", "nickname", "email", "avatar", "role", "membership")) {
        if (!source.has(key) || source.isNull(key)) continue
        when (val value = source.opt(key)) {
            is String, is Number, is Boolean -> user.put(key, value)
        }
    }
    projection.put("user", user)
    return projection
}

/** FeatureHost events are projected as scalar UI state only; nested credentials/results are dropped. */
internal fun miniAppEventProjection(event: JSONObject): JSONObject {
    val output = JSONObject()
    val allowed = listOf(
        "type", "timestamp", "requestId", "operationId", "miniAppId", "pluginId", "agentId",
        "stepId", "title", "detail", "status", "role", "text", "delta", "label", "tool",
        "progress", "current", "total", "message",
    )
    for (key in allowed) {
        if (!event.has(key) || event.isNull(key)) continue
        when (val value = event.opt(key)) {
            is String, is Number, is Boolean -> output.put(key, value)
        }
    }
    return output
}

private fun escapeJsonForHtmlScript(json: String): String =
    json
        .replace("<", "\\u003c")
        .replace("\u2028", "\\u2028")
        .replace("\u2029", "\\u2029")

/**
 * Non-clobbering early WebView SDK + WebMCP shim (Spec `R6` / `v2.6.1`):
 * - Preserves existing `window.__GPUI_WEBMCP__` and `navigator.modelContext` across script loads
 * - Exposes `window.Telegram.WebView.receiveEvent(eventType, eventData)` and `window.TelegramWebviewProxy.postEvent`
 */
internal fun buildTelegramWebViewAndWebMcpShimScript(): String = """
    (function(){
      const listeners = (window.__FABUSHI_TG_WEBVIEW_LISTENERS__ = window.__FABUSHI_TG_WEBVIEW_LISTENERS__ || new Map());
      window.Telegram = window.Telegram || {};
      const existingWebView = window.Telegram.WebView || {};
      if (typeof existingWebView.onEvent !== 'function') {
        existingWebView.onEvent = function(eventType, cb) {
          if (!eventType || typeof cb !== 'function') return;
          const set = listeners.get(eventType) || new Set();
          set.add(cb);
          listeners.set(eventType, set);
        };
      }
      if (typeof existingWebView.offEvent !== 'function') {
        existingWebView.offEvent = function(eventType, cb) {
          const set = listeners.get(eventType);
          if (set) set.delete(cb);
        };
      }
      if (typeof existingWebView.receiveEvent !== 'function') {
        existingWebView.receiveEvent = function(eventType, eventData) {
          const set = listeners.get(eventType);
          if (set) {
            for (const cb of Array.from(set)) {
              try { cb(eventType, eventData); } catch (_) {}
            }
          }
          try {
            window.dispatchEvent(new CustomEvent('telegram:webview-event', { detail: { eventType, eventData } }));
          } catch (_) {}
        };
      }
      if (typeof existingWebView.postEvent !== 'function') {
        existingWebView.postEvent = function(eventType, callback, eventData) {
          const payload = typeof eventData === 'string' ? eventData : JSON.stringify(eventData || {});
          if (window.FabushiWebMcpNative && typeof window.FabushiWebMcpNative.postEvent === 'function') {
            window.FabushiWebMcpNative.postEvent(String(eventType || ''), payload);
          }
          if (typeof callback === 'function') { try { callback(); } catch (_) {} }
        };
      }
      window.Telegram.WebView = existingWebView;
      if (!window.TelegramWebviewProxy || typeof window.TelegramWebviewProxy.postEvent !== 'function') {
        window.TelegramWebviewProxy = {
          postEvent: function(eventType, eventData) {
            const payload = typeof eventData === 'string' ? eventData : JSON.stringify(eventData || {});
            if (window.FabushiWebMcpNative && typeof window.FabushiWebMcpNative.postEvent === 'function') {
              window.FabushiWebMcpNative.postEvent(String(eventType || ''), payload);
            }
          }
        };
      }
      const existingRegistry = window.__GPUI_WEBMCP__ || { version: 1, tools: new Map(), list: null, call: null, registerTool: null };
      if (!(existingRegistry.tools instanceof Map)) {
        existingRegistry.tools = new Map();
      }
      if (typeof existingRegistry.registerTool !== 'function') {
        existingRegistry.registerTool = function(tool) {
          if (tool && tool.name) existingRegistry.tools.set(tool.name, tool);
        };
      }
      if (typeof existingRegistry.list !== 'function') {
        existingRegistry.list = function() {
          return Array.from(existingRegistry.tools.values()).map(function(t) {
            const copy = Object.assign({}, t);
            delete copy.execute;
            return copy;
          });
        };
      }
      if (typeof existingRegistry.call !== 'function') {
        existingRegistry.call = async function(name, input) {
          const t = existingRegistry.tools.get(name);
          if (!t || typeof t.execute !== 'function') throw new Error('Unknown WebMCP tool: ' + name);
          return t.execute(input || {});
        };
      }
      if (!window.__GPUI_WEBMCP__) {
        Object.defineProperty(window, '__GPUI_WEBMCP__', { configurable: true, writable: false, value: existingRegistry });
      }
      if (typeof navigator !== 'undefined' && !navigator.modelContext) {
        try {
          Object.defineProperty(navigator, 'modelContext', {
            configurable: true,
            value: {
              registerTool: function(tool, opts) {
                existingRegistry.registerTool(tool);
                if (opts && opts.signal && typeof opts.signal.addEventListener === 'function') {
                  opts.signal.addEventListener('abort', function() { existingRegistry.tools.delete(tool.name); }, { once: true });
                }
              },
              listTools: function() { return existingRegistry.list(); },
              callTool: function(name, input) { return existingRegistry.call(name, input); }
            }
          });
        } catch (_) {}
      }
    })();
""".trimIndent()

internal fun injectLocalWebMcp(html: String, plugin: MarketplacePlugin, account: JSONObject): String {
    val tools = escapeJsonForHtmlScript(toolContractJson(plugin))
    val safeAccount = escapeJsonForHtmlScript(account.toString())
    val safePluginId = escapeJsonForHtmlScript(JSONObject.quote(plugin.pluginId))
    val earlyShim = buildTelegramWebViewAndWebMcpShimScript()
    val bootstrap = """
        <script>
        $earlyShim
        (function(){
          const definitions=$tools;
          const account=$safeAccount;
          const localTools=new Map();
          const controllers=[];
          function publicTool(tool){const copy={...tool};delete copy.execute;return copy;}
          function nativeCall(name,input){
            const raw=window.FabushiWebMcpNative.callTool(name,JSON.stringify(input||{}));
            const payload=JSON.parse(raw);
            if(!payload.ok)throw new Error(payload.error||'WebMCP runtime call failed');
            return payload.result;
          }
          function register(item){
            const tool={name:item.name,title:item.title||item.name,description:item.description||item.name,inputSchema:item.inputSchema||{type:'object',properties:{}},annotations:{readOnlyHint:item.readOnlyHint===true},execute:(input)=>nativeCall(item.name,input)};
            localTools.set(tool.name,tool);
            if(window.__GPUI_WEBMCP__&&typeof window.__GPUI_WEBMCP__.registerTool==='function'){
              window.__GPUI_WEBMCP__.registerTool(tool);
            }
            if(document.modelContext&&typeof document.modelContext.registerTool==='function'){
              const controller=new AbortController();controllers.push(controller);
              Promise.resolve(document.modelContext.registerTool(tool,{signal:controller.signal})).catch(()=>{});
            }
          }
          for(const item of definitions)register(item);
          const host={
            version:1,
            pluginId:$safePluginId,
            account,
            lastEvent:null,
            getAccount:()=>account,
            pushEvent:(event)=>{
              host.lastEvent=event;
              window.dispatchEvent(new CustomEvent('fabushi:host-event',{detail:event}));
            }
          };
          Object.defineProperty(window,'__fabushiMiniAppHost',{configurable:true,value:host});
          Object.defineProperty(window,'__fabushiWebMcp',{configurable:true,value:{version:1,list:()=>Array.from(localTools.values()).map(publicTool),call:async(name,input={})=>{const tool=localTools.get(name);if(!tool)throw new Error('Unknown WebMCP tool: '+name);return tool.execute(input);}}});
          window.addEventListener('pagehide',()=>{for(const controller of controllers)controller.abort();},{once:true});
          window.dispatchEvent(new CustomEvent('fabushi:miniapp-auth',{detail:account}));
          window.dispatchEvent(new CustomEvent('fabushi:webmcp-ready',{detail:{pluginId:$safePluginId,tools:definitions.map(t=>t.name)}}));
        })();
        </script>
    """.trimIndent()
    return if (html.contains("</head>", ignoreCase = true)) {
        html.replaceFirst(Regex("</head>", RegexOption.IGNORE_CASE), Regex.escapeReplacement("$bootstrap</head>"))
    } else {
        "$bootstrap$html"
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MiniAppWebMcpSurface(
    plugin: MarketplacePlugin,
    loadLocalHtml: suspend (pluginId: String) -> String?,
    callRuntimeToolJson: (pluginId: String, name: String, argumentsJson: String) -> String,
    onClose: () -> Unit,
    launchSignedInitData: (suspend (pluginId: String) -> MiniAppLaunchResolution?)? = null,
    onNavigationFailed: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val host = remember(plugin.pluginId) { MahayanaHost(context.applicationContext) }
    var status by remember(plugin.pluginId) { mutableStateOf("正在解析本地 WebMCP…") }
    var localHtml by remember(plugin.pluginId) { mutableStateOf<String?>(null) }
    var accountProjection by remember(plugin.pluginId) { mutableStateOf(JSONObject().put("loggedIn", false).put("user", JSONObject())) }
    var sourceResolved by remember(plugin.pluginId) { mutableStateOf(false) }
    var resolvedHostedUrl by remember(plugin.pluginId) { mutableStateOf<String?>(null) }
    var navigationError by remember(plugin.pluginId) { mutableStateOf<String?>(null) }
    var reloadNonce by remember(plugin.pluginId) { mutableIntStateOf(0) }
    val gate = remember(plugin.pluginId) { MiniAppLifecycleGate() }
    val encodedId = URLEncoder.encode(plugin.pluginId, StandardCharsets.UTF_8.toString())
    val defaultHostedUrl = "https://fabushi.ombhrum.com/miniapps/$encodedId/"

    LaunchedEffect(plugin.pluginId, reloadNonce) {
        sourceResolved = false
        navigationError = null
        accountProjection = runCatching { miniAppAccountProjection(host.request("feature.auth.status")) }
            .getOrElse { JSONObject().put("loggedIn", false).put("user", JSONObject()) }
        val loadedLocal = loadLocalHtml(plugin.pluginId)
        localHtml = loadedLocal
        if (loadedLocal != null) {
            resolvedHostedUrl = null
            sourceResolved = true
            status = if (accountProjection.optBoolean("loggedIn")) "正在加载本地 WebMCP · Fabushi 已登录" else "正在加载本地 WebMCP…"
        } else {
            // R6: Defer remote MiniApp WebView navigation until `/launch` returns signed tgWebAppData
            status = "正在签发 tgWebAppData 启动会话…"
            val launchRes = runCatching { launchSignedInitData?.invoke(plugin.pluginId) }.getOrNull()
            val targetUrl = launchRes?.let { res ->
                val candidate = res.launchUrl.takeIf { isAllowedMiniAppUrl(it) } ?: defaultHostedUrl
                buildDeferredMiniAppLaunchUrl(candidate, res.signedInitData)
            } ?: defaultHostedUrl
            resolvedHostedUrl = targetUrl
            sourceResolved = true
            status = "正在加载 Hosted WebMCP…"
        }
    }

    BackHandler(onBack = onClose)

    Column(modifier = Modifier.fillMaxSize().testTag("miniapp-webmcp-surface")) {
        Row(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Button(onClick = onClose, modifier = Modifier.testTag("miniapp-webmcp-close")) {
                Text("返回")
            }
            Column(modifier = Modifier.padding(start = 12.dp)) {
                Text(plugin.displayName, style = MaterialTheme.typography.titleMedium)
                Text(status, style = MaterialTheme.typography.labelSmall, modifier = Modifier.testTag("miniapp-webmcp-status"))
            }
        }

        val activeNavError = navigationError
        if (activeNavError != null) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("miniapp-webmcp-error-card"),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("页面加载失败 (NavigationFailed)", style = MaterialTheme.typography.titleSmall)
                    Text(activeNavError, style = MaterialTheme.typography.bodySmall)
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = {
                            navigationError = null
                            reloadNonce += 1
                        },
                        modifier = Modifier.testTag("miniapp-webmcp-reload"),
                    ) {
                        Text("重新加载 · Reload")
                    }
                }
            }
        }

        val webView = remember(plugin.pluginId) {
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(false)
                addJavascriptInterface(
                    MiniAppNativeWebMcpBridge(
                        plugin = plugin,
                        context = context,
                        localDocumentActive = { gate.localDocumentActive },
                        callRuntimeToolJson = callRuntimeToolJson,
                    ),
                    "FabushiWebMcpNative",
                )
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url.toString()
                        val allowed = isAllowedMiniAppUrl(url)
                        if (!allowed && request.isForMainFrame) {
                            gate.onPageStarted(url)
                        }
                        return !allowed
                    }

                    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                        gate.onPageStarted(url)
                        navigationError = null
                        status = "正在加载 WebMCP…"
                        // Inject non-clobbering early Telegram.WebView + __GPUI_WEBMCP__ shim
                        runCatching { view.evaluateJavascript(buildTelegramWebViewAndWebMcpShimScript(), null) }
                    }

                    override fun onReceivedError(
                        view: WebView,
                        request: WebResourceRequest,
                        error: WebResourceError,
                    ) {
                        if (!request.isForMainFrame) return
                        val msg = "NavigationFailed (${error.errorCode}): ${error.description}"
                        gate.onNavigationFailed(msg)
                        navigationError = msg
                        status = "加载失败 · 点击重新加载"
                        onNavigationFailed?.invoke(msg)
                    }

                    override fun onReceivedHttpError(
                        view: WebView,
                        request: WebResourceRequest,
                        errorResponse: WebResourceResponse,
                    ) {
                        if (!request.isForMainFrame || errorResponse.statusCode < 500) return
                        val msg = "NavigationFailed (HTTP ${errorResponse.statusCode}): ${errorResponse.reasonPhrase.orEmpty()}"
                        gate.onNavigationFailed(msg)
                        navigationError = msg
                        status = "服务错误 · 点击重新加载"
                        onNavigationFailed?.invoke(msg)
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        if (gate.navigationFailed) return
                        runCatching { view.evaluateJavascript(buildTelegramWebViewAndWebMcpShimScript(), null) }
                        val probe = """
                            (() => {
                              const tools = window.__fabushiWebMcp?.list?.() || window.__GPUI_WEBMCP__?.list?.() || [];
                              return JSON.stringify({ ready: tools.length > 0, tools: tools.map(t => t.name), loggedIn: window.__fabushiMiniAppHost?.account?.loggedIn === true });
                            })()
                        """.trimIndent()
                        view.evaluateJavascript(probe) { value ->
                            status = if (value != null && value.contains("\\\"ready\\\":true")) {
                                if (url?.contains(LOCAL_WEB_MCP_ORIGIN) == true) {
                                    if (value.contains("\\\"loggedIn\\\":true")) "本地 WebMCP 已连接 · Fabushi 已登录" else "本地 WebMCP 已连接"
                                } else {
                                    "WebMCP 已连接"
                                }
                            } else {
                                "WebMCP 页面已打开"
                            }
                        }
                    }
                }
            }
        }

        val eventListener = remember(plugin.pluginId, webView) {
            host.addFeatureEventListener { event ->
                gate.dispatchHostEvent(event) { projected ->
                    val script = "window.__fabushiMiniAppHost?.pushEvent(JSON.parse(${JSONObject.quote(projected.toString())}));"
                    Handler(Looper.getMainLooper()).post {
                        if (gate.canDispatchHostEvent()) runCatching { webView.evaluateJavascript(script, null) }
                    }
                }
            }
        }

        AndroidView(
            factory = { webView },
            update = { view ->
                if (!sourceResolved) return@AndroidView
                val local = localHtml
                val hostedTarget = resolvedHostedUrl ?: defaultHostedUrl
                val desiredTag = if (local != null) {
                    "local:${plugin.pluginId}:${accountProjection.optBoolean("loggedIn")}:$reloadNonce"
                } else {
                    "hosted:${plugin.pluginId}:$hostedTarget:$reloadNonce"
                }
                if (view.tag == desiredTag) return@AndroidView
                view.tag = desiredTag
                if (local != null) {
                    gate.onLocalHtmlLoaded()
                    val baseUrl = "https://$LOCAL_WEB_MCP_ORIGIN/miniapps/$encodedId/"
                    view.loadDataWithBaseURL(
                        baseUrl,
                        injectLocalWebMcp(local, plugin, accountProjection),
                        "text/html",
                        "utf-8",
                        null,
                    )
                } else {
                    gate.onHostedUrlLoaded()
                    view.loadUrl(hostedTarget)
                }
            },
            modifier = Modifier.fillMaxSize().testTag("miniapp-webmcp-webview"),
        )

        DisposableEffect(webView, eventListener, host, lifecycleOwner) {
            val lifecycleObserver = LifecycleEventObserver { _, event ->
                gate.onLifecycleEvent(event)
            }
            lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
                eventListener.close()
                gate.onDispose()
                webView.stopLoading()
                webView.removeJavascriptInterface("FabushiWebMcpNative")
                webView.loadUrl("about:blank")
                webView.removeAllViews()
                webView.destroy()
                host.close()
            }
        }
    }
}

package com.ombhrum.fabushi.phonecontrol

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import com.wangzan101.mika.a11y.MikaAccessibilityService
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Snapshot of local Android phone-control readiness for Settings & device registration. */
data class PhoneControlStatus(
    val accessibilityEnabled: Boolean,
    val serviceConnected: Boolean,
    val androidApiLevel: Int,
    val screenWidth: Int,
    val screenHeight: Int,
    val deviceModel: String,
    val osVersion: String,
    val supportedOps: List<String>,
) {
    val isReady: Boolean get() = accessibilityEnabled && serviceConnected
    val resolutionLabel: String get() = "${screenWidth}x${screenHeight}"
}

/** Wire-compatible result for Desktop `gpui_telegram_proto::computer_contracts::RemoteComputerCommandResult`. */
data class PhoneControlResult(
    val commandId: String,
    val nodeId: String,
    val ok: Boolean,
    val exitCode: Int = if (ok) 0 else -1,
    val stdout: String = "",
    val stderr: String = "",
    val entries: List<String> = emptyList(),
    val frameDataUrl: String? = null,
    val executedBy: String = EXECUTED_BY_ANDROID_A11Y,
    val durationMs: Long = 0L,
) {
    fun toResultJson(): JSONObject = JSONObject()
        .put("command_id", commandId)
        .put("node_id", nodeId)
        .put("ok", ok)
        .put("exit_code", exitCode)
        .put("stdout", stdout)
        .put("stderr", stderr)
        .put("entries", JSONArray(entries))
        .put("executed_by", executedBy)
        .put("duration_ms", durationMs)
        .apply { if (frameDataUrl != null) put("frame_data_url", frameDataUrl) }

    companion object {
        const val EXECUTED_BY_ANDROID_A11Y = "android_accessibility"
    }
}

/** Launchable Android app summary returned by `list_apps`. */
data class InstalledAppSummary(val packageName: String, val label: String)

/** Pure policy classifier matching Desktop `RemoteComputerOp::is_read_only()` 1:1. */
object RemoteComputerOpPolicy {
    val SUPPORTED_OPS: List<String> = listOf(
        "get_capabilities", "test_connection", "list_presence",
        "capture_screen", "capture_frame", "accessibility_tree",
        "semantic_action", "targeted_action", "gui_input", "mouse_action",
        "pointer_event", "keyboard_action", "key_event",
        "list_apps", "clipboard_get", "clipboard_set", "sync_clipboard",
    )

    private val ALWAYS_READ_ONLY_OPS = setOf(
        "read_file", "list_dir", "capture_screen", "capture_frame", "test_connection",
        "clipboard_get", "display_list", "accessibility_tree", "terminal_stream_read",
        "get_session_telemetry", "get_capabilities", "list_apps", "list_windows",
        "get_window_state", "verify_state", "list_presence",
    )

    fun isReadOnlyOp(opJson: JSONObject): Boolean {
        val op = opJson.optString("op", "").trim().lowercase(Locale.ROOT)
        if (op in ALWAYS_READ_ONLY_OPS) return true
        return when (op) {
            "sync_clipboard" -> opJson.optString("clipboard_op", opJson.optString("sub_op", ""))
                .trim().lowercase(Locale.ROOT) in setOf("get", "poll", "status")
            "terminal_op" -> opJson.optString("terminal_op", opJson.optString("sub_op", ""))
                .trim().lowercase(Locale.ROOT) in setOf("ls", "has", "read")
            "file_transfer_op" -> opJson.optString("transfer_op", opJson.optString("sub_op", ""))
                .trim().lowercase(Locale.ROOT) in setOf("list", "status", "stat")
            else -> false
        }
    }

    /** Generates a concise approval-banner summary without leaking typed text/secrets. */
    fun describeOp(opJson: JSONObject, isZh: Boolean): String {
        val op = opJson.optString("op", "").trim().lowercase(Locale.ROOT)
        val action = opJson.optString("action", "").trim().lowercase(Locale.ROOT)
        return when (op) {
            "capture_screen", "capture_frame" -> if (isZh) "截取手机屏幕" else "Capture phone screenshot"
            "accessibility_tree" -> if (isZh) "读取屏幕界面结构" else "Inspect screen UI tree"
            "list_apps" -> if (isZh) "获取已安装应用列表" else "List installed apps"
            "get_capabilities", "test_connection" -> if (isZh) "检查手机控制状态" else "Check phone control status"
            "clipboard_get" -> if (isZh) "读取剪贴板" else "Read clipboard"
            "clipboard_set" -> if (isZh) "写入剪贴板" else "Write clipboard"
            "semantic_action" -> {
                val target = opJson.optString("element_id", "")
                if (isZh) "操作界面元素 $target ($action)" else "Semantic action '$action' on $target"
            }
            "targeted_action" -> {
                val target = if (action == "open_app" || action == "launch_app") {
                    opJson.optString("text", "").ifBlank { opJson.optString("package", "") }
                } else {
                    opJson.optString("element_token", "")
                }
                if (isZh) "执行目标操作：$action $target".trim() else "Targeted action: $action $target".trim()
            }
            "gui_input", "mouse_action", "pointer_event" ->
                if (isZh) "屏幕手势操作：${action.ifBlank { op }}" else "Touch input: ${action.ifBlank { op }}"
            "keyboard_action", "key_event" -> {
                val key = opJson.optString("key", "")
                if (key.isNotBlank()) (if (isZh) "系统按键：$key" else "Press key: $key")
                else (if (isZh) "输入文字到当前输入框" else "Type text into focused field")
            }
            "shell_exec" -> if (isZh) "执行 Shell 命令（无障碍模式不支持）" else "Shell command (unsupported in Accessibility mode)"
            else -> if (isZh) "手机操作：$op" else "Phone action: $op"
        }
    }
}

/** Utility methods for checking Android Accessibility state and opening system settings. */
object PhoneControlStatusHelper {
    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val expected = ComponentName(context.packageName, MikaAccessibilityService::class.java.name)
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        return enabled.split(':').any { ComponentName.unflattenFromString(it.trim()) == expected }
    }

    fun openAccessibilitySettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun query(context: Context): PhoneControlStatus {
        val dm = context.resources.displayMetrics
        return PhoneControlStatus(
            accessibilityEnabled = isAccessibilityServiceEnabled(context),
            serviceConnected = PhoneAccessibilityService.isConnected,
            androidApiLevel = Build.VERSION.SDK_INT,
            screenWidth = dm.widthPixels,
            screenHeight = dm.heightPixels,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            osVersion = "Android ${Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT}",
            supportedOps = RemoteComputerOpPolicy.SUPPORTED_OPS,
        )
    }
}

/** Abstraction over Android OS primitives enabling pure-JVM unit testing of [PhoneControlExecutor]. */
interface PhoneControlBackend {
    fun status(): PhoneControlStatus
    suspend fun captureScreenshot(format: String, quality: Int, maxWidth: Int?, maxHeight: Int?): ScreenshotOutcome
    suspend fun dumpAccessibilityTree(maxDepth: Int?): Result<JSONObject>
    suspend fun performSemanticAction(elementId: String, action: String, value: String?): Result<String>
    suspend fun tap(x: Float, y: Float): Result<Unit>
    suspend fun doubleTap(x: Float, y: Float): Result<Unit>
    suspend fun longPress(x: Float, y: Float, durationMs: Long): Result<Unit>
    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Result<Unit>
    suspend fun typeText(text: String): Result<Unit>
    suspend fun pressKey(key: String): Result<Unit>
    suspend fun listApps(): Result<List<InstalledAppSummary>>
    suspend fun openApp(packageOrLabel: String): Result<String>
    suspend fun getClipboardText(): Result<String>
    suspend fun setClipboardText(text: String): Result<Unit>

    sealed interface ScreenshotOutcome {
        data class Ok(val dataUrl: String) : ScreenshotOutcome
        data class Error(val code: String, val detail: String) : ScreenshotOutcome
    }
}

/** Real Android OS backend powered by [PhoneAccessibilityService], [ScreenReader], and [PackageManager]. */
class AndroidPhoneControlBackend(context: Context) : PhoneControlBackend {
    private val appContext = context.applicationContext
    private val nodeIds = NodeIds(keep = 4)

    override fun status(): PhoneControlStatus = PhoneControlStatusHelper.query(appContext)

    private fun requireService(): PhoneAccessibilityService =
        PhoneAccessibilityService.instance.value ?: throw IllegalStateException("ACCESSIBILITY_SERVICE_DISABLED")

    override suspend fun captureScreenshot(
        format: String,
        quality: Int,
        maxWidth: Int?,
        maxHeight: Int?,
    ): PhoneControlBackend.ScreenshotOutcome {
        val service = PhoneAccessibilityService.instance.value
            ?: return PhoneControlBackend.ScreenshotOutcome.Error(
                "ACCESSIBILITY_SERVICE_DISABLED",
                "Enable Fabushi Phone Control in Android Accessibility Settings.",
            )
        return when (val shot = service.takeMainScreenshot()) {
            is PhoneAccessibilityService.MainShot.Ok -> PhoneControlBackend.ScreenshotOutcome.Ok(
                withContext(Dispatchers.Default) {
                    PhoneAccessibilityService.encodeBitmapToDataUrl(shot.bitmap, format, quality, maxWidth, maxHeight)
                },
            )
            PhoneAccessibilityService.MainShot.Secure ->
                PhoneControlBackend.ScreenshotOutcome.Error("SECURE_WINDOW_BLOCKED", "Foreground window blocks screenshots (FLAG_SECURE).")
            PhoneAccessibilityService.MainShot.ApiTooOld ->
                PhoneControlBackend.ScreenshotOutcome.Error("SCREENSHOT_REQUIRES_API_30", "Accessibility screenshot requires Android 11 (API 30+).")
            is PhoneAccessibilityService.MainShot.Failed ->
                PhoneControlBackend.ScreenshotOutcome.Error("SCREENSHOT_FAILED_${shot.code}", "takeScreenshot failed (code ${shot.code}).")
        }
    }

    override suspend fun dumpAccessibilityTree(maxDepth: Int?): Result<JSONObject> = runCatching {
        val service = requireService()
        val dm = appContext.resources.displayMetrics
        val read = ScreenReader.read(service.windowsOnDefaultDisplay(), dm.widthPixels, dm.heightPixels, maxDepth ?: 16)
        val snapId = newPhoneSnapshotId()
        nodeIds.put(NodeSnapshot(snapId, read.entries))
        val snapshot = ScreenSnapshot(
            snapshotId = snapId,
            packageName = read.topPackage,
            width = dm.widthPixels,
            height = dm.heightPixels,
            elements = read.entries.map { it.element },
            windows = read.windows,
            hasWindow = read.hasAppWindow,
        )
        UiTreeJson.toDesktopAccessibilityJson(snapshot, maxDepth)
    }

    override suspend fun performSemanticAction(elementId: String, action: String, value: String?): Result<String> = runCatching {
        val service = requireService()
        val entry = when (val lookup = nodeIds.lookup(elementId)) {
            is NodeIds.Lookup.Current -> lookup.entry
            is NodeIds.Lookup.Old -> lookup.entry
            NodeIds.Lookup.Unknown -> throw IllegalArgumentException("ELEMENT_NOT_FOUND:$elementId")
        }
        val norm = action.trim().lowercase(Locale.ROOT)
        val ok = when (norm) {
            "click", "tap", "invoke" -> entry.node.performAction(AccessibilityNodeInfo.ACTION_CLICK) ||
                service.dispatchTap(entry.element.centerX.toFloat(), entry.element.centerY.toFloat())
            "long_click", "long_press" -> entry.node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) ||
                service.dispatchLongPress(entry.element.centerX.toFloat(), entry.element.centerY.toFloat())
            "set_text", "type", "input" -> {
                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value.orEmpty()) }
                entry.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                entry.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }
            "focus" -> entry.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            "scroll_forward", "scroll_down" -> entry.node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            "scroll_backward", "scroll_up" -> entry.node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            else -> throw IllegalArgumentException("UNSUPPORTED_SEMANTIC_ACTION:$norm")
        }
        if (!ok) error("SEMANTIC_ACTION_REJECTED:$norm:$elementId")
        "ok:$norm:$elementId"
    }

    override suspend fun tap(x: Float, y: Float): Result<Unit> = runCatching {
        val service = requireService()
        if (service.dispatchTap(x, y)) return@runCatching
        val dm = appContext.resources.displayMetrics
        val read = ScreenReader.read(service.windowsOnDefaultDisplay(), dm.widthPixels, dm.heightPixels)
        val candidates = read.entries.filter { it.element.clickable }.map { e ->
            val b = e.element.pixelBounds
            ClickFallback.Candidate(
                item = e.node, left = b[0], top = b[1], right = b[2], bottom = b[3],
                label = e.element.name, resourceId = e.element.resourceId,
                scrollable = e.element.scrollable, webView = e.element.role.contains("WebView", ignoreCase = true),
            )
        }
        val fallback = ClickFallback.pickTarget(x.toInt(), y.toInt(), dm.widthPixels, dm.heightPixels, candidates)
        if (fallback == null || !fallback.performAction(AccessibilityNodeInfo.ACTION_CLICK)) error("TAP_GESTURE_CANCELLED")
    }

    override suspend fun doubleTap(x: Float, y: Float): Result<Unit> = runCatching {
        if (!requireService().dispatchDoubleTap(x, y)) error("DOUBLE_TAP_CANCELLED")
    }

    override suspend fun longPress(x: Float, y: Float, durationMs: Long): Result<Unit> = runCatching {
        if (!requireService().dispatchLongPress(x, y, durationMs)) error("LONG_PRESS_CANCELLED")
    }

    override suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Result<Unit> = runCatching {
        if (!requireService().dispatchSwipe(x1, y1, x2, y2, durationMs)) error("SWIPE_CANCELLED")
    }

    override suspend fun typeText(text: String): Result<Unit> = runCatching {
        val editable = ScreenReader.findFocusedEditable(requireService().windowsOnDefaultDisplay())
            ?: throw IllegalStateException("NO_EDITABLE_NODE_FOCUSED")
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        editable.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (!editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) error("ACTION_SET_TEXT_FAILED")
    }

    override suspend fun pressKey(key: String): Result<Unit> = runCatching {
        val service = requireService()
        val norm = key.trim().lowercase(Locale.ROOT)
        val global = when (norm) {
            "back", "escape", "esc" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents", "overview", "app_switch" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            "lock", "lock_screen" -> AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
            else -> null
        }
        if (global != null) {
            if (!service.performSystemAction(global)) error("GLOBAL_ACTION_FAILED:$norm")
            return@runCatching
        }
        if (norm == "enter" || norm == "return") {
            val editable = ScreenReader.findFocusedEditable(service.windowsOnDefaultDisplay())
            if (editable != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                editable.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            ) return@runCatching
            error("IME_ENTER_UNAVAILABLE")
        }
        throw IllegalArgumentException("UNSUPPORTED_KEY:$norm")
    }

    @Suppress("DEPRECATION")
    override suspend fun listApps(): Result<List<InstalledAppSummary>> = runCatching {
        val pm = appContext.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(intent, 0).mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            InstalledAppSummary(pkg, info.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg })
        }.distinctBy { it.packageName }.sortedBy { it.label.lowercase(Locale.ROOT) }
    }

    override suspend fun openApp(packageOrLabel: String): Result<String> = runCatching {
        val needle = packageOrLabel.trim()
        require(needle.isNotEmpty()) { "EMPTY_APP_TARGET" }
        val pm = appContext.packageManager
        var pkg = needle
        var launch = pm.getLaunchIntentForPackage(needle)
        if (launch == null) {
            val apps = listApps().getOrDefault(emptyList())
            val matched = apps.firstOrNull { it.packageName.equals(needle, ignoreCase = true) }
                ?: apps.firstOrNull { it.label.equals(needle, ignoreCase = true) }
                ?: apps.firstOrNull { it.label.contains(needle, ignoreCase = true) }
                ?: throw IllegalArgumentException("APP_NOT_FOUND:$needle")
            pkg = matched.packageName
            launch = pm.getLaunchIntentForPackage(pkg) ?: throw IllegalStateException("APP_NOT_LAUNCHABLE:$pkg")
        }
        appContext.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        pkg
    }

    override suspend fun getClipboardText(): Result<String> = withContext(Dispatchers.Main) {
        runCatching {
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: error("CLIPBOARD_SERVICE_UNAVAILABLE")
            cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(appContext)?.toString().orEmpty()
        }
    }

    override suspend fun setClipboardText(text: String): Result<Unit> = withContext(Dispatchers.Main) {
        runCatching {
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: error("CLIPBOARD_SERVICE_UNAVAILABLE")
            cm.setPrimaryClip(ClipData.newPlainText("fabushi", text))
        }
    }
}

/** Deterministic headless executor mapping Desktop `RemoteComputerOp` JSON payloads to Android OS primitives. */
class PhoneControlExecutor(private val backend: PhoneControlBackend) {

    constructor(context: Context) : this(AndroidPhoneControlBackend(context))

    suspend fun execute(commandId: String, nodeId: String, operationJson: JSONObject): PhoneControlResult {
        val startedAt = System.currentTimeMillis()
        val op = operationJson.optString("op", "").trim().lowercase(Locale.ROOT)
        val raw = runCatching { dispatch(commandId, nodeId, op, operationJson) }.getOrElse { err ->
            PhoneControlResult(commandId, nodeId, ok = false, stderr = err.message ?: err::class.java.simpleName)
        }
        return raw.copy(durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L))
    }

    private suspend fun dispatch(commandId: String, nodeId: String, op: String, json: JSONObject): PhoneControlResult = when (op) {
        "get_capabilities" -> {
            val st = backend.status()
            val caps = JSONObject()
                .put("os", "android")
                .put("arch", System.getProperty("os.arch") ?: "arm64")
                .put("daemon_version", "3.0.0")
                .put("runtime_kind", PhoneControlResult.EXECUTED_BY_ANDROID_A11Y)
                .put("a11y", capEntry(st.isReady, "AndroidAccessibilityService", if (!st.isReady) "Accessibility service not enabled" else null))
                .put("background_input", capEntry(false, null, "Accessibility mode operates on active display only"))
                .put("window_capture", capEntry(st.isReady && st.androidApiLevel >= 30, "AccessibilityService.takeScreenshot", if (st.androidApiLevel < 30) "Requires API 30+" else null))
                .put("desktop_stream", capEntry(false, null, "Frame-by-frame capture only"))
                .put("h264_hw", capEntry(false, null, null))
                .put("audio_loopback", capEntry(false, null, null))
                .put("cursor_shape", capEntry(false, null, null))
                .put("local_vm", capEntry(false, null, null))
                .put("device_model", st.deviceModel)
                .put("os_version", st.osVersion)
                .put("android_api_level", st.androidApiLevel)
                .put("resolution", st.resolutionLabel)
                .put("supported_ops", JSONArray(st.supportedOps))
            PhoneControlResult(commandId, nodeId, ok = true, stdout = caps.toString())
        }

        "test_connection" -> {
            val st = backend.status()
            val payload = JSONObject()
                .put("ok", true)
                .put("accessibility_enabled", st.accessibilityEnabled)
                .put("service_connected", st.serviceConnected)
                .put("os_version", st.osVersion)
                .put("resolution", st.resolutionLabel)
            PhoneControlResult(commandId, nodeId, ok = true, stdout = payload.toString())
        }

        "list_presence" -> PhoneControlResult(commandId, nodeId, ok = true, stdout = "[]")

        "capture_screen", "capture_frame" -> {
            val fmt = json.optString("format", "jpeg").ifBlank { "jpeg" }
            val q = json.optInt("quality", 80).coerceIn(20, 100)
            val mw = json.optInt("max_width", 0).takeIf { it > 0 }
            val mh = json.optInt("max_height", 0).takeIf { it > 0 }
            when (val shot = backend.captureScreenshot(fmt, q, mw, mh)) {
                is PhoneControlBackend.ScreenshotOutcome.Ok ->
                    PhoneControlResult(commandId, nodeId, ok = true, stdout = "captured", frameDataUrl = shot.dataUrl)
                is PhoneControlBackend.ScreenshotOutcome.Error ->
                    PhoneControlResult(commandId, nodeId, ok = false, stderr = "${shot.code}: ${shot.detail}")
            }
        }

        "accessibility_tree" -> backend.dumpAccessibilityTree(json.optInt("max_depth", 0).takeIf { it > 0 })
            .toStrResult(commandId, nodeId) { it.toString() }

        "semantic_action" -> {
            val elementId = json.optString("element_id", "").trim()
            val action = json.optString("action", "click").trim()
            val value = if (json.has("value") && !json.isNull("value")) json.optString("value") else null
            backend.performSemanticAction(elementId, action, value).toStrResult(commandId, nodeId) { it }
        }

        "targeted_action" -> executeTargetedAction(commandId, nodeId, json)
        "gui_input" -> executeGuiInput(commandId, nodeId, json)
        "mouse_action" -> executeMouseAction(commandId, nodeId, json)
        "pointer_event" -> executePointerEvent(commandId, nodeId, json)
        "keyboard_action", "key_event" -> executeKeyboard(commandId, nodeId, json)

        "list_apps" -> backend.listApps().fold(
            onSuccess = { apps ->
                val arr = JSONArray()
                val entries = apps.map { app ->
                    arr.put(
                        JSONObject().put("pid", 0).put("name", app.label)
                            .put("bundle_id", app.packageName).put("focused", false).put("window_count", 0),
                    )
                    "${app.packageName}|${app.label}"
                }
                PhoneControlResult(commandId, nodeId, ok = true, stdout = arr.toString(), entries = entries)
            },
            onFailure = { PhoneControlResult(commandId, nodeId, ok = false, stderr = it.message ?: "LIST_APPS_FAILED") },
        )

        "clipboard_get" -> backend.getClipboardText().toStrResult(commandId, nodeId) { it }
        "clipboard_set" -> backend.setClipboardText(json.optString("text", "")).toUnitResult(commandId, nodeId, "ok")
        "sync_clipboard" -> {
            val sub = json.optString("clipboard_op", json.optString("sub_op", "get")).trim().lowercase(Locale.ROOT)
            if (sub == "set") backend.setClipboardText(json.optString("text", "")).toUnitResult(commandId, nodeId, "ok")
            else backend.getClipboardText().toStrResult(commandId, nodeId) { it }
        }

        "shell_exec" -> PhoneControlResult(commandId, nodeId, ok = false, exitCode = -1, stderr = SHELL_UNAVAILABLE_ERROR)
        else -> PhoneControlResult(commandId, nodeId, ok = false, exitCode = -1, stderr = "UNSUPPORTED_PHONE_OP:$op")
    }

    private suspend fun executeTargetedAction(commandId: String, nodeId: String, json: JSONObject): PhoneControlResult {
        val action = json.optString("action", "").trim().lowercase(Locale.ROOT)
        val token = json.optString("element_token", "").trim()
        val text = if (json.has("text") && !json.isNull("text")) json.optString("text") else null
        val key = json.optString("key", "").trim()
        if (action == "open_app" || action == "launch_app") {
            val pkg = listOf(text, json.optString("package", ""), json.optString("app", ""), json.optString("bundle_id", ""))
                .firstNotNullOfOrNull { it?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()
            return backend.openApp(pkg).toStrResult(commandId, nodeId) { "launched:$it" }
        }
        if (token.isNotEmpty()) return backend.performSemanticAction(token, action.ifBlank { "click" }, text).toStrResult(commandId, nodeId) { it }
        if (key.isNotEmpty()) return backend.pressKey(key).toUnitResult(commandId, nodeId, "key:$key")
        if (!text.isNullOrEmpty() && action in setOf("type", "set_text", "input")) return backend.typeText(text).toUnitResult(commandId, nodeId, "typed")
        val x = json.optDouble("x", Double.NaN)
        val y = json.optDouble("y", Double.NaN)
        if (!x.isNaN() && !y.isNaN()) {
            return dispatchCoordGesture(action, x.toFloat(), y.toFloat()).toUnitResult(commandId, nodeId, "ok:$action")
        }
        return PhoneControlResult(commandId, nodeId, ok = false, stderr = "INVALID_TARGETED_ACTION:$action")
    }

    private suspend fun dispatchCoordGesture(action: String, x: Float, y: Float): Result<Unit> = when (action) {
        "long_press", "long_click" -> backend.longPress(x, y, 650L)
        "double_tap", "double_click" -> backend.doubleTap(x, y)
        else -> backend.tap(x, y)
    }

    private suspend fun executeGuiInput(commandId: String, nodeId: String, json: JSONObject): PhoneControlResult {
        val action = json.optString("action", "tap").trim().lowercase(Locale.ROOT)
        val x = json.optInt("x", 0).toFloat()
        val y = json.optInt("y", 0).toFloat()
        val text = json.optString("text", "")
        val key = json.optString("key", "")
        return when (action) {
            "open_app", "launch_app" -> backend.openApp(text.ifBlank { key }).toStrResult(commandId, nodeId) { "launched:$it" }
            "type", "input", "set_text" -> backend.typeText(text).toUnitResult(commandId, nodeId, "typed")
            "key", "press", "press_key" -> backend.pressKey(key.ifBlank { text }).toUnitResult(commandId, nodeId, "key")
            "back", "home", "recents", "notifications", "quick_settings" -> backend.pressKey(action).toUnitResult(commandId, nodeId, "key:$action")
            "scroll_down", "scroll_up" -> performDirectionalScroll(commandId, nodeId, down = action == "scroll_down")
            else -> dispatchCoordGesture(action, x, y).toUnitResult(commandId, nodeId, action.ifBlank { "tap" })
        }
    }

    private suspend fun executeMouseAction(commandId: String, nodeId: String, json: JSONObject): PhoneControlResult {
        val action = json.optString("action", "click").trim().lowercase(Locale.ROOT)
        val x = json.optInt("x", 0).toFloat()
        val y = json.optInt("y", 0).toFloat()
        val dx = json.optInt("dx", 0).toFloat()
        val dy = json.optInt("dy", 0).toFloat()
        val clicks = json.optInt("clicks", 1)
        val scrollY = json.optInt("scroll_y", 0)
        return when {
            action == "scroll" || scrollY != 0 -> performDirectionalScroll(commandId, nodeId, down = scrollY >= 0)
            action == "drag" || action == "swipe" -> backend.swipe(x, y, (x + dx).coerceAtLeast(0f), (y + dy).coerceAtLeast(0f), 280L).toUnitResult(commandId, nodeId, "swipe")
            action == "long_press" -> backend.longPress(x, y, 650L).toUnitResult(commandId, nodeId, "long_press")
            action == "double_click" || clicks >= 2 -> backend.doubleTap(x, y).toUnitResult(commandId, nodeId, "double_tap")
            else -> backend.tap(x, y).toUnitResult(commandId, nodeId, "tap")
        }
    }

    private suspend fun executePointerEvent(commandId: String, nodeId: String, json: JSONObject): PhoneControlResult {
        val st = backend.status()
        val w = st.screenWidth.coerceAtLeast(1).toFloat()
        val h = st.screenHeight.coerceAtLeast(1).toFloat()
        val action = json.optString("action", "tap").trim().lowercase(Locale.ROOT)
        val x = json.optDouble("nx", 0.5).toFloat().coerceIn(0f, 1f) * w
        val y = json.optDouble("ny", 0.5).toFloat().coerceIn(0f, 1f) * h
        val dx = json.optDouble("dx", 0.0).toFloat() * w
        val dy = json.optDouble("dy", 0.0).toFloat() * h
        return when (action) {
            "drag", "swipe" -> backend.swipe(x, y, (x + dx).coerceIn(0f, w), (y + dy).coerceIn(0f, h), 280L).toUnitResult(commandId, nodeId, "swipe")
            "scroll" -> performDirectionalScroll(commandId, nodeId, down = dy >= 0f)
            else -> dispatchCoordGesture(action, x, y).toUnitResult(commandId, nodeId, action.ifBlank { "tap" })
        }
    }

    private suspend fun executeKeyboard(commandId: String, nodeId: String, json: JSONObject): PhoneControlResult {
        val text = json.optString("text", "")
        val key = json.optString("key", "").trim()
        val action = json.optString("action", "").trim().lowercase(Locale.ROOT)
        return when {
            key.isNotEmpty() && action != "type" -> backend.pressKey(key).toUnitResult(commandId, nodeId, "key:$key")
            text.isNotEmpty() -> backend.typeText(text).toUnitResult(commandId, nodeId, "typed")
            key.isNotEmpty() -> backend.pressKey(key).toUnitResult(commandId, nodeId, "key:$key")
            else -> PhoneControlResult(commandId, nodeId, ok = false, stderr = "EMPTY_KEYBOARD_OP")
        }
    }

    private suspend fun performDirectionalScroll(commandId: String, nodeId: String, down: Boolean): PhoneControlResult {
        val st = backend.status()
        val cx = st.screenWidth.coerceAtLeast(100) * 0.5f
        val h = st.screenHeight.coerceAtLeast(200).toFloat()
        val startY = if (down) h * 0.72f else h * 0.28f
        val endY = if (down) h * 0.28f else h * 0.72f
        return backend.swipe(cx, startY, cx, endY, 300L).toUnitResult(commandId, nodeId, if (down) "scroll_down" else "scroll_up")
    }

    private fun Result<Unit>.toUnitResult(commandId: String, nodeId: String, okStdout: String): PhoneControlResult =
        fold(
            onSuccess = { PhoneControlResult(commandId, nodeId, ok = true, stdout = okStdout) },
            onFailure = { PhoneControlResult(commandId, nodeId, ok = false, stderr = it.message ?: "PHONE_OP_FAILED") },
        )

    private fun <T> Result<T>.toStrResult(commandId: String, nodeId: String, map: (T) -> String): PhoneControlResult =
        fold(
            onSuccess = { PhoneControlResult(commandId, nodeId, ok = true, stdout = map(it)) },
            onFailure = { PhoneControlResult(commandId, nodeId, ok = false, stderr = it.message ?: "PHONE_OP_FAILED") },
        )

    private fun capEntry(supported: Boolean, backendName: String?, limitation: String?): JSONObject =
        JSONObject().put("supported", supported).apply {
            if (backendName != null) put("backend", backendName)
            if (limitation != null) put("limitation", limitation)
        }

    companion object {
        const val SHELL_UNAVAILABLE_ERROR = "SHELL_UNAVAILABLE_ON_ANDROID_ACCESSIBILITY"
    }
}

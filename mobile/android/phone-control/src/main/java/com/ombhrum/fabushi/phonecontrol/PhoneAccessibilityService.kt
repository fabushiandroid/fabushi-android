package com.ombhrum.fabushi.phonecontrol

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.util.Base64
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Headless Android AccessibilityService powering `:phone-control`.
 *
 * Exposes process-wide lifecycle state, window-tree access, API 30+ screenshots, deterministic
 * gesture dispatch, and global navigation keys without any overlay UI, LLM loop, or dangerous
 * runtime permissions.
 */
open class PhoneAccessibilityService : AccessibilityService() {

    sealed interface MainShot {
        data class Ok(val bitmap: Bitmap) : MainShot
        data object Secure : MainShot
        data object ApiTooOld : MainShot
        data class Failed(val code: Int) : MainShot
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo?.let { info ->
            val needed = AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            if ((info.flags and needed) != needed) {
                info.flags = info.flags or needed
                serviceInfo = info
            }
        }
        _instance.value = this
        Log.i(TAG, "PhoneAccessibilityService connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        Log.i(TAG, "PhoneAccessibilityService unbound")
        _instance.compareAndSet(this, null)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        _instance.compareAndSet(this, null)
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || _instance.value !== this) return
        if (event.packageName?.toString() == packageName && isSensitiveSelfUi()) return
        val type = event.eventType
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        ) {
            _windowGeneration.incrementAndGet()
        }
    }

    override fun onInterrupt() = Unit

    /** Returns interactive windows on the default display (API 29+). */
    fun windowsOnDefaultDisplay(): List<AccessibilityWindowInfo> {
        val service = _instance.value ?: return emptyList()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return service.windowsOnAllDisplays[Display.DEFAULT_DISPLAY].orEmpty()
        }
        @Suppress("DEPRECATION")
        return service.windows.orEmpty()
    }

    /** Dispatches a single tap at ([x], [y]) in screen pixels. */
    suspend fun dispatchTap(x: Float, y: Float, holdMs: Long = 50L): Boolean {
        val path = Path().apply { moveTo(x.coerceAtLeast(0f), y.coerceAtLeast(0f)) }
        return dispatchStrokes(listOf(GestureDescription.StrokeDescription(path, 0L, holdMs.coerceIn(10L, 500L))))
    }

    /** Dispatches two consecutive taps at ([x], [y]) in screen pixels. */
    suspend fun dispatchDoubleTap(x: Float, y: Float, holdMs: Long = 45L, gapMs: Long = 90L): Boolean {
        val px = x.coerceAtLeast(0f)
        val py = y.coerceAtLeast(0f)
        val p1 = Path().apply { moveTo(px, py) }
        val p2 = Path().apply { moveTo(px, py) }
        return dispatchStrokes(
            listOf(
                GestureDescription.StrokeDescription(p1, 0L, holdMs.coerceAtLeast(10L)),
                GestureDescription.StrokeDescription(p2, holdMs + gapMs, holdMs.coerceAtLeast(10L)),
            ),
        )
    }

    /** Dispatches a long-press at ([x], [y]) in screen pixels. */
    suspend fun dispatchLongPress(x: Float, y: Float, durationMs: Long = 650L): Boolean {
        val path = Path().apply { moveTo(x.coerceAtLeast(0f), y.coerceAtLeast(0f)) }
        return dispatchStrokes(
            listOf(GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(450L, 3_000L))),
        )
    }

    /** Dispatches a linear single-finger swipe from ([x1], [y1]) to ([x2], [y2]). */
    suspend fun dispatchSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 280L): Boolean {
        val path = Path().apply {
            moveTo(x1.coerceAtLeast(0f), y1.coerceAtLeast(0f))
            lineTo(x2.coerceAtLeast(0f), y2.coerceAtLeast(0f))
        }
        return dispatchStrokes(
            listOf(GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(50L, 2_500L))),
        )
    }

    /** Invokes an Android global navigation action (`GLOBAL_ACTION_*`). */
    fun performSystemAction(action: Int): Boolean =
        _instance.value?.performGlobalAction(action) ?: false

    /**
     * Captures the default display via `AccessibilityService.takeScreenshot` (API 30+).
     * Automatically retries once after the 1s platform rate-limit window if throttled.
     */
    suspend fun takeMainScreenshot(): MainShot {
        if (isSensitiveSelfUi()) return MainShot.Secure
        val first = screenshotOnce()
        if (first !is MainShot.Failed || first.code != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
            return first
        }
        delay(SCREENSHOT_INTERVAL_MS)
        return screenshotOnce()
    }

    private suspend fun dispatchStrokes(strokes: List<GestureDescription.StrokeDescription>): Boolean {
        val service = _instance.value ?: return false
        val builder = GestureDescription.Builder().apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setDisplayId(Display.DEFAULT_DISPLAY)
            strokes.forEach(::addStroke)
        }
        return suspendCancellableCoroutine { cont ->
            val cb = object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { if (cont.isActive) cont.resume(true) }
                override fun onCancelled(gestureDescription: GestureDescription?) { if (cont.isActive) cont.resume(false) }
            }
            if (!service.dispatchGesture(builder.build(), cb, null) && cont.isActive) cont.resume(false)
        }
    }

    private suspend fun screenshotOnce(): MainShot {
        val service = _instance.value ?: return MainShot.Failed(ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return MainShot.ApiTooOld
        return suspendCancellableCoroutine { cont ->
            service.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                service.mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val shot = runCatching {
                            result.hardwareBuffer.use { buf ->
                                val hw = Bitmap.wrapHardwareBuffer(buf, result.colorSpace) ?: return@runCatching null
                                hw.copy(Bitmap.Config.ARGB_8888, false).also { hw.recycle() }
                            }
                        }.getOrNull()
                        if (cont.isActive) cont.resume(shot?.let(MainShot::Ok) ?: MainShot.Failed(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR))
                    }

                    override fun onFailure(errorCode: Int) {
                        val secure = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                            errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
                        if (cont.isActive) cont.resume(if (secure) MainShot.Secure else MainShot.Failed(errorCode))
                    }
                },
            )
        }
    }

    companion object {
        private const val TAG = "FabushiPhoneA11y"
        private const val SCREENSHOT_INTERVAL_MS = 1_000L
        private val _instance = MutableStateFlow<PhoneAccessibilityService?>(null)
        val instance: StateFlow<PhoneAccessibilityService?> = _instance.asStateFlow()
        val isConnected: Boolean get() = _instance.value != null
        private val _windowGeneration = AtomicLong(0L)
        fun windowGeneration(): Long = _windowGeneration.get()

        /** Optional host hook to suppress observation/screenshots during local sensitive UI (e.g. passcode/vault). */
        @Volatile
        var isSensitiveSelfUi: () -> Boolean = { false }

        /** Encodes [bitmap] (downscaled within [maxWidth] x [maxHeight]) into a data URL and recycles it. */
        fun encodeBitmapToDataUrl(
            bitmap: Bitmap,
            format: String = "jpeg",
            quality: Int = 80,
            maxWidth: Int? = 1080,
            maxHeight: Int? = 1920,
        ): String {
            var working = bitmap
            try {
                val mw = maxWidth?.takeIf { it > 0 } ?: working.width
                val mh = maxHeight?.takeIf { it > 0 } ?: working.height
                if (working.width > mw || working.height > mh) {
                    val scale = minOf(mw.toFloat() / working.width, mh.toFloat() / working.height)
                    val scaled = Bitmap.createScaledBitmap(
                        working,
                        (working.width * scale).toInt().coerceAtLeast(1),
                        (working.height * scale).toInt().coerceAtLeast(1),
                        true,
                    )
                    if (scaled !== working) {
                        working.recycle()
                        working = scaled
                    }
                }
                val isPng = format.equals("png", ignoreCase = true)
                val out = ByteArrayOutputStream()
                working.compress(if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, quality.coerceIn(20, 100), out)
                val mime = if (isPng) "image/png" else "image/jpeg"
                return "data:$mime;base64,${Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)}"
            } finally {
                if (!working.isRecycled) working.recycle()
            }
        }
    }
}

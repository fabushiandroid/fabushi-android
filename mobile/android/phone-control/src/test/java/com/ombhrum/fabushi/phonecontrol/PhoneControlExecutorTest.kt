package com.ombhrum.fabushi.phonecontrol

import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlExecutorTest {

    private class FakeBackend(
        var statusValue: PhoneControlStatus = PhoneControlStatus(
            accessibilityEnabled = true,
            serviceConnected = true,
            androidApiLevel = 35,
            screenWidth = 1080,
            screenHeight = 2400,
            deviceModel = "Google Pixel 9",
            osVersion = "Android 15",
            supportedOps = RemoteComputerOpPolicy.SUPPORTED_OPS,
        ),
    ) : PhoneControlBackend {
        val log = mutableListOf<String>()
        var screenshotOutcome: PhoneControlBackend.ScreenshotOutcome =
            PhoneControlBackend.ScreenshotOutcome.Ok("data:image/jpeg;base64,AAAA")
        var treeJson: JSONObject = JSONObject()
            .put("element_id", "root:phone-1")
            .put("role", "AndroidScreen")
            .put("children", JSONArray())
        var clipboardText: String = "initial clip"
        var apps: List<InstalledAppSummary> = listOf(
            InstalledAppSummary("com.android.settings", "Settings"),
            InstalledAppSummary("com.ombhrum.fabushi", "Fabushi"),
        )

        override fun status(): PhoneControlStatus = statusValue

        override suspend fun captureScreenshot(
            format: String,
            quality: Int,
            maxWidth: Int?,
            maxHeight: Int?,
        ): PhoneControlBackend.ScreenshotOutcome {
            log += "screenshot:$format:$quality:$maxWidth:$maxHeight"
            return screenshotOutcome
        }

        override suspend fun dumpAccessibilityTree(maxDepth: Int?): Result<JSONObject> {
            log += "a11y_tree:$maxDepth"
            return Result.success(treeJson)
        }

        override suspend fun performSemanticAction(
            elementId: String,
            action: String,
            value: String?,
        ): Result<String> {
            log += "semantic:$elementId:$action:$value"
            return Result.success("ok:$action:$elementId")
        }

        override suspend fun tap(x: Float, y: Float): Result<Unit> {
            log += "tap:${x.toInt()},${y.toInt()}"
            return Result.success(Unit)
        }

        override suspend fun doubleTap(x: Float, y: Float): Result<Unit> {
            log += "double_tap:${x.toInt()},${y.toInt()}"
            return Result.success(Unit)
        }

        override suspend fun longPress(x: Float, y: Float, durationMs: Long): Result<Unit> {
            log += "long_press:${x.toInt()},${y.toInt()}:$durationMs"
            return Result.success(Unit)
        }

        override suspend fun swipe(
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            durationMs: Long,
        ): Result<Unit> {
            log += "swipe:${x1.toInt()},${y1.toInt()}->${x2.toInt()},${y2.toInt()}"
            return Result.success(Unit)
        }

        override suspend fun typeText(text: String): Result<Unit> {
            log += "type:$text"
            return Result.success(Unit)
        }

        override suspend fun pressKey(key: String): Result<Unit> {
            log += "key:$key"
            return Result.success(Unit)
        }

        override suspend fun listApps(): Result<List<InstalledAppSummary>> {
            log += "list_apps"
            return Result.success(apps)
        }

        override suspend fun openApp(packageOrLabel: String): Result<String> {
            log += "open_app:$packageOrLabel"
            return Result.success(packageOrLabel)
        }

        override suspend fun getClipboardText(): Result<String> {
            log += "clip_get"
            return Result.success(clipboardText)
        }

        override suspend fun setClipboardText(text: String): Result<Unit> {
            log += "clip_set:$text"
            clipboardText = text
            return Result.success(Unit)
        }
    }

    @Test
    fun shellExecFailsClosedInAccessibilityMode() = runTest {
        val executor = PhoneControlExecutor(FakeBackend())
        val res = executor.execute(
            commandId = "cmd-shell-1",
            nodeId = "node-android-1",
            operationJson = JSONObject().put("op", "shell_exec").put("command", "id"),
        )
        assertFalse(res.ok)
        assertEquals(-1, res.exitCode)
        assertEquals(PhoneControlExecutor.SHELL_UNAVAILABLE_ERROR, res.stderr)
        val wire = res.toResultJson()
        assertEquals("cmd-shell-1", wire.getString("command_id"))
        assertEquals("node-android-1", wire.getString("node_id"))
        assertFalse(wire.getBoolean("ok"))
        assertEquals(-1, wire.getInt("exit_code"))
        assertEquals(PhoneControlExecutor.SHELL_UNAVAILABLE_ERROR, wire.getString("stderr"))
        assertEquals(PhoneControlResult.EXECUTED_BY_ANDROID_A11Y, wire.getString("executed_by"))
    }

    @Test
    fun unsupportedOpFailsClosed() = runTest {
        val executor = PhoneControlExecutor(FakeBackend())
        val res = executor.execute(
            commandId = "cmd-unknown",
            nodeId = "node-1",
            operationJson = JSONObject().put("op", "privacy_screen_toggle").put("enabled", true),
        )
        assertFalse(res.ok)
        assertEquals(-1, res.exitCode)
        assertEquals("UNSUPPORTED_PHONE_OP:privacy_screen_toggle", res.stderr)
    }

    @Test
    fun capabilitiesAndTestConnectionReturnDesktopContractFields() = runTest {
        val backend = FakeBackend()
        val executor = PhoneControlExecutor(backend)

        val capRes = executor.execute("c1", "n1", JSONObject().put("op", "get_capabilities"))
        assertTrue(capRes.ok)
        val caps = JSONObject(capRes.stdout)
        assertEquals("android", caps.getString("os"))
        assertEquals("3.0.0", caps.getString("daemon_version"))
        assertEquals("android_accessibility", caps.getString("runtime_kind"))
        assertTrue(caps.getJSONObject("a11y").getBoolean("supported"))
        assertTrue(caps.getJSONObject("window_capture").getBoolean("supported"))
        assertFalse(caps.getJSONObject("background_input").getBoolean("supported"))
        assertEquals("1080x2400", caps.getString("resolution"))

        val pingRes = executor.execute("c2", "n1", JSONObject().put("op", "test_connection"))
        assertTrue(pingRes.ok)
        val ping = JSONObject(pingRes.stdout)
        assertTrue(ping.getBoolean("accessibility_enabled"))
        assertTrue(ping.getBoolean("service_connected"))
    }

    @Test
    fun captureScreenAndCaptureFrameReturnFrameDataUrlAndErrors() = runTest {
        val backend = FakeBackend()
        val executor = PhoneControlExecutor(backend)

        val ok = executor.execute(
            "c-cap",
            "n1",
            JSONObject()
                .put("op", "capture_frame")
                .put("format", "png")
                .put("quality", 90)
                .put("max_width", 720)
                .put("max_height", 1280),
        )
        assertTrue(ok.ok)
        assertEquals("data:image/jpeg;base64,AAAA", ok.frameDataUrl)
        assertEquals("data:image/jpeg;base64,AAAA", ok.toResultJson().getString("frame_data_url"))
        assertEquals(listOf("screenshot:png:90:720:1280"), backend.log)

        backend.screenshotOutcome = PhoneControlBackend.ScreenshotOutcome.Error(
            "SCREENSHOT_REQUIRES_API_30",
            "Requires API 30+",
        )
        val err = executor.execute("c-cap-err", "n1", JSONObject().put("op", "capture_screen"))
        assertFalse(err.ok)
        assertNull(err.frameDataUrl)
        assertTrue(err.stderr.contains("SCREENSHOT_REQUIRES_API_30"))
    }

    @Test
    fun accessibilityTreeAndSemanticActionDispatchCleanly() = runTest {
        val backend = FakeBackend()
        val executor = PhoneControlExecutor(backend)

        val treeRes = executor.execute(
            "c-tree",
            "n1",
            JSONObject().put("op", "accessibility_tree").put("max_depth", 10),
        )
        assertTrue(treeRes.ok)
        assertEquals("AndroidScreen", JSONObject(treeRes.stdout).getString("role"))

        val actRes = executor.execute(
            "c-sem",
            "n1",
            JSONObject()
                .put("op", "semantic_action")
                .put("element_id", "@e4")
                .put("action", "set_text")
                .put("value", "hello"),
        )
        assertTrue(actRes.ok)
        assertEquals(listOf("a11y_tree:10", "semantic:@e4:set_text:hello"), backend.log)
    }

    @Test
    fun pointerEventNormalizesCoordinatesAndSupportsSwipeAndLongPress() = runTest {
        val backend = FakeBackend()
        val executor = PhoneControlExecutor(backend)

        val tap = executor.execute(
            "c-ptr-1",
            "n1",
            JSONObject().put("op", "pointer_event").put("action", "tap").put("nx", 0.5).put("ny", 0.25),
        )
        assertTrue(tap.ok)

        val swipe = executor.execute(
            "c-ptr-2",
            "n1",
            JSONObject()
                .put("op", "pointer_event")
                .put("action", "swipe")
                .put("nx", 0.5)
                .put("ny", 0.8)
                .put("dx", 0.0)
                .put("dy", -0.5),
        )
        assertTrue(swipe.ok)

        assertEquals(listOf("tap:540,600", "swipe:540,1920->540,720"), backend.log)
    }

    @Test
    fun guiInputMouseKeyboardTargetedListAppsAndClipboardDispatchCleanly() = runTest {
        val backend = FakeBackend()
        val executor = PhoneControlExecutor(backend)

        assertTrue(
            executor.execute(
                "c-g1",
                "n1",
                JSONObject().put("op", "gui_input").put("action", "long_press").put("x", 100).put("y", 200),
            ).ok,
        )
        assertTrue(
            executor.execute(
                "c-g2",
                "n1",
                JSONObject().put("op", "gui_input").put("action", "back"),
            ).ok,
        )
        assertTrue(
            executor.execute(
                "c-m1",
                "n1",
                JSONObject().put("op", "mouse_action").put("action", "double_click").put("x", 300).put("y", 400),
            ).ok,
        )
        assertTrue(
            executor.execute(
                "c-k1",
                "n1",
                JSONObject().put("op", "keyboard_action").put("action", "type").put("text", "Fabushi"),
            ).ok,
        )
        assertTrue(
            executor.execute(
                "c-k2",
                "n1",
                JSONObject().put("op", "key_event").put("action", "press").put("key", "home"),
            ).ok,
        )
        val openRes = executor.execute(
            "c-t1",
            "n1",
            JSONObject().put("op", "targeted_action").put("action", "open_app").put("text", "com.android.settings"),
        )
        assertTrue(openRes.ok)
        assertEquals("launched:com.android.settings", openRes.stdout)

        val appsRes = executor.execute("c-apps", "n1", JSONObject().put("op", "list_apps"))
        assertTrue(appsRes.ok)
        assertEquals(listOf("com.android.settings|Settings", "com.ombhrum.fabushi|Fabushi"), appsRes.entries)
        assertEquals(2, JSONArray(appsRes.stdout).length())

        assertTrue(
            executor.execute("c-cs", "n1", JSONObject().put("op", "clipboard_set").put("text", "updated")).ok,
        )
        val clipGet = executor.execute("c-cg", "n1", JSONObject().put("op", "clipboard_get"))
        assertTrue(clipGet.ok)
        assertEquals("updated", clipGet.stdout)

        assertTrue(backend.log.contains("long_press:100,200:650"))
        assertTrue(backend.log.contains("key:back"))
        assertTrue(backend.log.contains("double_tap:300,400"))
        assertTrue(backend.log.contains("type:Fabushi"))
        assertTrue(backend.log.contains("key:home"))
        assertTrue(backend.log.contains("open_app:com.android.settings"))
    }
}

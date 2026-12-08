package com.ombhrum.fabushi.phonecontrol

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlPolicyAndSafetyTest {

    @Test
    fun isReadOnlyOpMatchesDesktopContract() {
        val readOnlyOps = listOf(
            JSONObject().put("op", "capture_screen"),
            JSONObject().put("op", "capture_frame"),
            JSONObject().put("op", "accessibility_tree"),
            JSONObject().put("op", "list_apps"),
            JSONObject().put("op", "get_capabilities"),
            JSONObject().put("op", "test_connection"),
            JSONObject().put("op", "clipboard_get"),
            JSONObject().put("op", "list_presence"),
            JSONObject().put("op", "sync_clipboard").put("clipboard_op", "get"),
        )
        for (op in readOnlyOps) {
            assertTrue("Expected read-only for $op", RemoteComputerOpPolicy.isReadOnlyOp(op))
        }

        val mutatingOps = listOf(
            JSONObject().put("op", "gui_input").put("action", "tap"),
            JSONObject().put("op", "mouse_action").put("action", "click"),
            JSONObject().put("op", "pointer_event").put("action", "tap"),
            JSONObject().put("op", "semantic_action").put("element_id", "@e1").put("action", "click"),
            JSONObject().put("op", "targeted_action").put("action", "open_app"),
            JSONObject().put("op", "keyboard_action").put("action", "type").put("text", "hi"),
            JSONObject().put("op", "clipboard_set").put("text", "secret"),
            JSONObject().put("op", "sync_clipboard").put("clipboard_op", "set").put("text", "x"),
            JSONObject().put("op", "shell_exec").put("command", "ls"),
        )
        for (op in mutatingOps) {
            assertFalse("Expected mutating for $op", RemoteComputerOpPolicy.isReadOnlyOp(op))
        }
    }

    @Test
    fun describeOpDoesNotLeakTypedTextIntoApprovalBanner() {
        val typeOp = JSONObject()
            .put("op", "keyboard_action")
            .put("action", "type")
            .put("text", "super-secret-password-123")
        val en = RemoteComputerOpPolicy.describeOp(typeOp, isZh = false)
        val zh = RemoteComputerOpPolicy.describeOp(typeOp, isZh = true)
        assertFalse(en.contains("super-secret-password-123"))
        assertFalse(zh.contains("super-secret-password-123"))
    }

    @Test
    fun clickFallbackGuardsIrreversibleSimplifiedTraditionalEnglishAndStatefulButtons() {
        // Irreversible English, Simplified Chinese, Traditional Chinese, and resource IDs
        assertTrue(ClickFallback.mayBeOutward("Pay now \$99", null))
        assertTrue(ClickFallback.mayBeOutward("立即支付 ¥199", null))
        assertTrue(ClickFallback.mayBeOutward("結帳", null))
        assertTrue(ClickFallback.mayBeOutward("刪除全部", null))
        assertTrue(ClickFallback.mayBeOutward("發送消息", null))
        assertTrue(ClickFallback.mayBeOutward("Confirm", null))
        assertTrue(ClickFallback.mayBeOutward("关注", null))
        assertTrue(ClickFallback.mayBeOutward("Follow", null))
        assertTrue(ClickFallback.mayBeOutward("", "com.app:id/btn_checkout_submit"))

        // Safe navigation / benign buttons
        assertFalse(ClickFallback.mayBeOutward("Settings", "com.app:id/nav_settings"))
        assertFalse(ClickFallback.mayBeOutward("搜索", "com.app:id/search_bar"))

        // Target picker picks smallest safe non-scrollable non-WebView container containing (150, 150)
        val picked = ClickFallback.pickTarget(
            x = 150,
            y = 150,
            screenWidth = 1080,
            screenHeight = 2400,
            candidates = listOf(
                ClickFallback.Candidate("large-bg", 0, 0, 1080, 2000, label = "Container"),
                ClickFallback.Candidate("pay-btn", 120, 120, 200, 200, label = "立即支付"),
                ClickFallback.Candidate("scroll-box", 100, 100, 300, 300, label = "List", scrollable = true),
                ClickFallback.Candidate("safe-card", 100, 100, 320, 240, label = "Settings"),
                ClickFallback.Candidate("safe-chip", 130, 130, 190, 190, label = "Details"),
            ),
        )
        assertEquals("safe-chip", picked)
    }

    @Test
    fun uiTreeJsonRedactsPasswordFieldsAndHonorsMaxDepth() {
        val secretNode = UiTreeNode(
            role = "EditText",
            pixelBounds = listOf(40, 200, 1040, 320),
            normalizedBounds = listOf(37, 83, 962, 133),
            ref = "@e1",
            text = "MyTopSecretPass123",
            description = "Password value",
            hintText = "Enter password",
            resourceId = "com.example:id/password_input",
            editable = true,
            focused = true,
            secret = true,
        )
        val deepChild = UiTreeNode(
            role = "TextView",
            pixelBounds = listOf(50, 400, 300, 460),
            normalizedBounds = listOf(46, 166, 277, 191),
            ref = "@e3",
            text = "Too deep",
        )
        val safeButton = UiTreeNode(
            role = "Button",
            pixelBounds = listOf(40, 360, 400, 480),
            normalizedBounds = listOf(37, 150, 370, 200),
            ref = "@e2",
            text = "Continue",
            clickable = true,
            children = listOf(deepChild),
        )
        val snapshot = ScreenSnapshot(
            snapshotId = "phone-test-1",
            packageName = "com.example.bank",
            width = 1080,
            height = 2400,
            elements = listOf(
                UiElement(
                    ref = "@e1",
                    role = "EditText",
                    name = "MyTopSecretPass123",
                    centerX = 540,
                    centerY = 260,
                    pixelBounds = listOf(40, 200, 1040, 320),
                    normalizedBounds = listOf(37, 83, 962, 133),
                    editable = true,
                    secret = true,
                ),
                UiElement(
                    ref = "@e2",
                    role = "Button",
                    name = "Continue",
                    centerX = 220,
                    centerY = 420,
                    pixelBounds = listOf(40, 360, 400, 480),
                    normalizedBounds = listOf(37, 150, 370, 200),
                    clickable = true,
                ),
            ),
            windows = listOf(
                UiWindowTree(
                    id = 7,
                    type = "application",
                    layer = 1,
                    title = "Sign In",
                    packageName = "com.example.bank",
                    active = true,
                    focused = true,
                    nodes = listOf(secretNode, safeButton),
                ),
            ),
            hasWindow = true,
        )

        val json = UiTreeJson.toDesktopAccessibilityJson(snapshot, maxDepth = 1)
        val serialized = json.toString()
        assertFalse("Password plaintext must NEVER appear in serialized tree", serialized.contains("MyTopSecretPass123"))
        assertFalse("Password description must NEVER appear in serialized tree", serialized.contains("Password value"))
        assertTrue("Hint text may remain visible for field identification", serialized.contains("Enter password"))

        val winNode = json.getJSONArray("children").getJSONObject(0)
        val secretDto = winNode.getJSONArray("children").getJSONObject(0)
        assertEquals("@e1", secretDto.getString("element_token"))
        assertTrue(secretDto.getBoolean("secret"))
        assertFalse(secretDto.has("value"))

        // maxDepth = 1 truncates grandchildren of safeButton
        val buttonDto = winNode.getJSONArray("children").getJSONObject(1)
        assertEquals(0, buttonDto.getJSONArray("children").length())
        assertEquals(listOf(40, 360, 360, 120), (0 until 4).map { buttonDto.getJSONArray("bounds").getInt(it) })

        // Verify normalizeCoord clamping
        assertEquals(0, normalizeCoord(-50, 1080))
        assertEquals(500, normalizeCoord(540, 1080))
        assertEquals(1000, normalizeCoord(5000, 1080))
        assertEquals(0, normalizeCoord(100, 0))
        assertNull(ClickFallback.pickTarget<String>(0, 0, 0, 0, emptyList()))
    }
}

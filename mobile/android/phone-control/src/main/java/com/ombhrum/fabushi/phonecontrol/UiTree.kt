package com.ombhrum.fabushi.phonecontrol

import org.json.JSONArray
import org.json.JSONObject

/** Normalizes pixel coordinate [value] into `[0, 1000]` relative to [span]. */
fun normalizeCoord(value: Int, span: Int): Int {
    if (span <= 0) return 0
    return ((value.toLong() * 1000L) / span.toLong()).toInt().coerceIn(0, 1000)
}

/** Interactive UI element extracted from an Android Accessibility snapshot. */
data class UiElement(
    val ref: String,
    val role: String,
    val name: String,
    val centerX: Int,
    val centerY: Int,
    val pixelBounds: List<Int>,
    val normalizedBounds: List<Int>,
    val resourceId: String? = null,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val focused: Boolean = false,
    val secret: Boolean = false,
    val checked: Boolean = false,
    val selected: Boolean = false,
    val enabled: Boolean = true,
)

/** Visible node in an Android Accessibility window tree. */
data class UiTreeNode(
    val role: String,
    val pixelBounds: List<Int>,
    val normalizedBounds: List<Int>,
    val ref: String? = null,
    val text: String? = null,
    val description: String? = null,
    val hintText: String? = null,
    val resourceId: String? = null,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean = false,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val focused: Boolean = false,
    val secret: Boolean = false,
    val children: List<UiTreeNode> = emptyList(),
)

/** Single Android Accessibility window in z-order. */
data class UiWindowTree(
    val id: Int,
    val type: String,
    val layer: Int,
    val title: String?,
    val packageName: String?,
    val active: Boolean,
    val focused: Boolean,
    val nodes: List<UiTreeNode>,
)

/** Full immutable UI snapshot returned by [ScreenReader]. */
data class ScreenSnapshot(
    val snapshotId: String,
    val packageName: String?,
    val width: Int,
    val height: Int,
    val elements: List<UiElement>,
    val windows: List<UiWindowTree>,
    val hasWindow: Boolean,
)

/**
 * Serializes [ScreenSnapshot] into Desktop-compatible `AccessibilityNodeDto` JSON
 * (`element_id`, `role`, `name`, `value`, `bounds: [x, y, width, height]`, `actions`, `children`,
 * `element_token`, `enabled`, `selected`, `focused`, `custom_actions`) with strict password redaction.
 */
object UiTreeJson {

    fun toDesktopAccessibilityJson(
        snapshot: ScreenSnapshot,
        maxDepth: Int? = null,
    ): JSONObject {
        val depthLimit = (maxDepth ?: 16).coerceIn(1, 64)
        val rootChildren = JSONArray()
        snapshot.windows.forEachIndexed { wIdx, w ->
            val windowNode = JSONObject()
                .put("element_id", "window:${w.id}")
                .put("role", "Window")
                .put("actions", JSONArray())
                .put("enabled", true)
                .put("focused", w.focused)
                .put("selected", w.active)
                .put("bounds", JSONArray(listOf(0, 0, snapshot.width, snapshot.height)))
            val windowLabel = w.title?.takeIf { it.isNotBlank() } ?: w.packageName
            if (windowLabel != null) windowNode.put("name", windowLabel)
            val nodeChildren = JSONArray()
            w.nodes.forEachIndexed { nIdx, n ->
                nodeChildren.put(toDesktopNodeDto(n, "w${wIdx}_$nIdx", 1, depthLimit))
            }
            windowNode.put("children", nodeChildren)
            rootChildren.put(windowNode)
        }

        val root = JSONObject()
            .put("element_id", "root:${snapshot.snapshotId}")
            .put("role", "AndroidScreen")
            .put("bounds", JSONArray(listOf(0, 0, snapshot.width, snapshot.height)))
            .put("actions", JSONArray())
            .put("children", rootChildren)
            .put("enabled", true)
            .put("snapshot_id", snapshot.snapshotId)
            .put("screen_width", snapshot.width)
            .put("screen_height", snapshot.height)
            .put("element_count", snapshot.elements.size)
        snapshot.packageName?.let { root.put("name", it).put("package_name", it) }

        val elementsArr = JSONArray()
        for (el in snapshot.elements) {
            val item = JSONObject()
                .put("ref", el.ref)
                .put("role", el.role)
                .put("name", if (el.secret) "" else el.name)
                .put("center_x", el.centerX)
                .put("center_y", el.centerY)
                .put("bounds", JSONArray(toXywh(el.pixelBounds)))
                .put("normalized_bounds", JSONArray(el.normalizedBounds))
                .put("clickable", el.clickable)
                .put("editable", el.editable)
                .put("scrollable", el.scrollable)
                .put("enabled", el.enabled)
                .put("focused", el.focused)
                .put("secret", el.secret)
            el.resourceId?.let { item.put("resource_id", it) }
            elementsArr.put(item)
        }
        root.put("elements", elementsArr)
        return root
    }

    private fun toDesktopNodeDto(
        node: UiTreeNode,
        fallbackId: String,
        depth: Int,
        maxDepth: Int,
    ): JSONObject {
        val actions = JSONArray()
        if (node.clickable) actions.put("click").put("long_click")
        if (node.editable) actions.put("set_text").put("focus")
        if (node.scrollable) actions.put("scroll_forward").put("scroll_backward")

        val safeText = if (node.secret) null else node.text?.takeIf { it.isNotBlank() }
        val safeDesc = if (node.secret) null else node.description?.takeIf { it.isNotBlank() }
        val displayName = safeDesc ?: safeText ?: node.hintText?.takeIf { it.isNotBlank() }

        val obj = JSONObject()
            .put("element_id", node.ref ?: fallbackId)
            .put("role", node.role)
            .put("bounds", JSONArray(toXywh(node.pixelBounds)))
            .put("actions", actions)
            .put("enabled", node.enabled)
            .put("selected", node.selected)
            .put("focused", node.focused)

        if (displayName != null) obj.put("name", displayName)
        if (!node.secret && node.editable && safeText != null) obj.put("value", safeText)
        node.ref?.let { obj.put("element_token", it) }
        if (node.secret) obj.put("secret", true)
        node.resourceId?.let { obj.put("resource_id", it) }

        val childrenArr = JSONArray()
        if (depth < maxDepth) {
            node.children.forEachIndexed { idx, child ->
                childrenArr.put(toDesktopNodeDto(child, "${fallbackId}_$idx", depth + 1, maxDepth))
            }
        }
        obj.put("children", childrenArr)
        return obj
    }

    private fun toXywh(ltrb: List<Int>): List<Int> {
        if (ltrb.size < 4) return listOf(0, 0, 0, 0)
        val l = ltrb[0]
        val t = ltrb[1]
        val r = ltrb[2]
        val b = ltrb[3]
        return listOf(l, t, (r - l).coerceAtLeast(0), (b - t).coerceAtLeast(0))
    }
}

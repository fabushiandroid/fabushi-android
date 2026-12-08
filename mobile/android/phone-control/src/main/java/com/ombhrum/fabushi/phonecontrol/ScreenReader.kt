package com.ombhrum.fabushi.phonecontrol

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** Result of traversing visible Accessibility windows on the default display. */
internal class ScreenRead(
    val entries: List<NodeEntry>,
    val hash: Long,
    val passwordField: Boolean,
    val hasAppWindow: Boolean,
    val topPackage: String?,
    val windows: List<UiWindowTree>,
)

/**
 * Traverses Android Accessibility windows into redacted [UiWindowTree] + `@e1..@eN` interactive
 * [NodeEntry] tables with zero external dependencies.
 */
internal object ScreenReader {
    private const val MIN_SIZE = 5
    private const val MAX_DEPTH = 64
    private const val AGGREGATE_MAX = 60

    private val SKIPPED_TYPES = setOf(
        AccessibilityWindowInfo.TYPE_INPUT_METHOD,
        AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY,
        AccessibilityWindowInfo.TYPE_MAGNIFICATION_OVERLAY,
        AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER,
    )

    fun contentWindows(windows: List<AccessibilityWindowInfo>): List<AccessibilityWindowInfo> =
        windows.filter { it.type !in SKIPPED_TYPES }.sortedByDescending { it.layer }

    fun topPackage(windows: List<AccessibilityWindowInfo>): String? =
        contentWindows(windows)
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .firstNotNullOfOrNull { it.root?.packageName?.toString() }

    fun read(
        windows: List<AccessibilityWindowInfo>,
        width: Int,
        height: Int,
        maxDepth: Int = MAX_DEPTH,
    ): ScreenRead {
        val clampedDepth = maxDepth.coerceIn(1, MAX_DEPTH)
        val content = contentWindows(windows)
        val entries = mutableListOf<NodeEntry>()
        val seen = HashSet<String>()
        var hash = FNV_OFFSET
        var password = false
        val rect = Rect()

        fun visit(n: AccessibilityNodeInfo, depth: Int): List<UiTreeNode> {
            if (depth > clampedDepth) return emptyList()
            val visible = n.isVisibleToUser
            val editable = visible && canSetText(n)
            var ref: String? = null
            var pixelBounds = listOf(0, 0, 0, 0)
            var normalizedBounds = listOf(0, 0, 0, 0)
            if (visible) {
                n.getBoundsInScreen(rect)
                hash = mix(
                    hash,
                    n.className,
                    if (n.isPassword) "<secret>" else n.text,
                    if (n.isPassword) null else n.contentDescription,
                    rect.flattenToString(),
                    states(n),
                )
                if (n.isPassword) password = true
                val own = if (n.isPassword) n.hintText?.toString()?.trim()?.ifEmpty { null } else ownLabel(n)
                clip(rect, width, height)
                pixelBounds = listOf(rect.left, rect.top, rect.right, rect.bottom)
                normalizedBounds = listOf(
                    normalizeCoord(rect.left, width),
                    normalizeCoord(rect.top, height),
                    normalizeCoord(rect.right, width),
                    normalizeCoord(rect.bottom, height),
                )
                val usable = rect.width() >= MIN_SIZE && rect.height() >= MIN_SIZE
                val interactive = n.isClickable || editable || n.isScrollable
                if (usable && (own != null || interactive)) {
                    val label = if (n.isPassword) "" else labelOf(n, own)
                    val role = roleOf(n)
                    if (seen.add("$role|$label|${rect.flattenToString()}")) {
                        val id = "@e${entries.size + 1}"
                        ref = id
                        val rid = n.viewIdResourceName
                        @Suppress("DEPRECATION")
                        val element = UiElement(
                            ref = id,
                            role = role,
                            name = label,
                            centerX = rect.centerX(),
                            centerY = rect.centerY(),
                            pixelBounds = pixelBounds,
                            normalizedBounds = normalizedBounds,
                            resourceId = if (label.isEmpty() || editable) readableResourceId(rid) else null,
                            clickable = n.isClickable,
                            editable = editable,
                            scrollable = n.isScrollable,
                            focused = n.isFocused,
                            secret = n.isPassword,
                            checked = n.isChecked,
                            selected = n.isSelected,
                            enabled = n.isEnabled,
                        )
                        entries += NodeEntry(element, n)
                    }
                }
            }
            val children = buildList {
                for (i in 0 until n.childCount) {
                    n.getChild(i)?.let { addAll(visit(it, depth + 1)) }
                }
            }
            if (!visible) return children
            @Suppress("DEPRECATION")
            return listOf(
                UiTreeNode(
                    role = roleOf(n),
                    pixelBounds = pixelBounds,
                    normalizedBounds = normalizedBounds,
                    ref = ref,
                    text = n.text?.toString()?.takeUnless { n.isPassword || it.isBlank() },
                    description = n.contentDescription?.toString()?.takeUnless { n.isPassword || it.isBlank() },
                    hintText = n.hintText?.toString()?.takeUnless { it.isBlank() },
                    resourceId = n.viewIdResourceName,
                    clickable = n.isClickable,
                    editable = editable,
                    scrollable = n.isScrollable,
                    checkable = n.isCheckable,
                    checked = n.isChecked,
                    selected = n.isSelected,
                    enabled = n.isEnabled,
                    focused = n.isFocused,
                    secret = n.isPassword,
                    children = children,
                ),
            )
        }

        val trees = content.map { w ->
            val root = w.root
            UiWindowTree(
                id = w.id,
                type = when (w.type) {
                    AccessibilityWindowInfo.TYPE_APPLICATION -> "application"
                    AccessibilityWindowInfo.TYPE_SYSTEM -> "system"
                    else -> "other"
                },
                layer = w.layer,
                title = w.title?.toString(),
                packageName = root?.packageName?.toString(),
                active = w.isActive,
                focused = w.isFocused,
                nodes = root?.let { visit(it, 0) }.orEmpty(),
            )
        }
        return ScreenRead(
            entries = entries,
            hash = hash,
            passwordField = password,
            hasAppWindow = content.any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root != null },
            topPackage = topPackage(windows),
            windows = trees,
        )
    }

    /** Finds the currently focused editable node (or first visible editable node) for keyboard text entry. */
    fun findFocusedEditable(windows: List<AccessibilityWindowInfo>): AccessibilityNodeInfo? {
        var firstEditable: AccessibilityNodeInfo? = null
        fun walk(n: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
            if (depth > MAX_DEPTH) return null
            if (n.isVisibleToUser && canSetText(n)) {
                if (n.isFocused) return n
                if (firstEditable == null) firstEditable = n
            }
            for (i in 0 until n.childCount) {
                val child = n.getChild(i) ?: continue
                val found = walk(child, depth + 1)
                if (found != null) return found
            }
            return null
        }
        for (w in contentWindows(windows)) {
            val found = w.root?.let { walk(it, 0) }
            if (found != null) return found
        }
        return firstEditable
    }

    fun canSetText(n: AccessibilityNodeInfo): Boolean =
        n.isEditable || n.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }

    fun ownLabel(n: AccessibilityNodeInfo): String? {
        val text = n.text?.toString()?.trim()
        if (!text.isNullOrEmpty()) return text
        val desc = n.contentDescription?.toString()?.trim()
        if (!desc.isNullOrEmpty()) return desc
        return n.hintText?.toString()?.trim()?.ifEmpty { null }
    }

    fun labelOf(n: AccessibilityNodeInfo, own: String? = ownLabel(n)): String =
        own ?: if (n.isClickable) descendantLabel(n) else ""

    private fun descendantLabel(n: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()
        fun walk(c: AccessibilityNodeInfo, depth: Int) {
            if (depth > 6 || parts.joinToString(" ").length > AGGREGATE_MAX) return
            for (i in 0 until c.childCount) {
                val child = c.getChild(i) ?: continue
                if (!child.isVisibleToUser || child.isPassword) continue
                ownLabel(child)?.let { if (it !in parts) parts += it }
                walk(child, depth + 1)
            }
        }
        walk(n, 0)
        val joined = parts.joinToString(" ")
        return if (joined.length > AGGREGATE_MAX) joined.take(AGGREGATE_MAX) + "…" else joined
    }

    private fun clip(rect: Rect, width: Int, height: Int) {
        if (width <= 0 || height <= 0 || !rect.intersect(0, 0, width, height)) {
            rect.setEmpty()
        }
    }

    private fun roleOf(n: AccessibilityNodeInfo): String =
        n.className?.toString()?.substringAfterLast('.')?.ifEmpty { null } ?: "View"

    @Suppress("DEPRECATION")
    private fun states(n: AccessibilityNodeInfo): String =
        "${n.isChecked}${n.isSelected}${n.isEnabled}${n.isFocused}${n.textSelectionStart}:${n.textSelectionEnd}"

    private fun readableResourceId(id: String?): String? {
        val short = id?.substringAfterLast('/') ?: return null
        return short.takeIf {
            Regex("^[A-Za-z0-9_]{4,}$").matches(it) && Regex("[A-Za-z]{3}").containsMatchIn(it)
        }
    }

    private const val FNV_OFFSET = -0x340d631b7bdddcdbL
    private const val FNV_PRIME = 0x100000001b3L

    private fun mix(h0: Long, vararg parts: Any?): Long {
        var h = h0
        for (p in parts) {
            val s = p?.toString() ?: "\u0000"
            for (c in s) h = (h xor c.code.toLong()) * FNV_PRIME
            h = (h xor 0x1f) * FNV_PRIME
        }
        return h
    }
}

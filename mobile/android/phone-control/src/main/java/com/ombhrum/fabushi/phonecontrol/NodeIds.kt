package com.ombhrum.fabushi.phonecontrol

import android.view.accessibility.AccessibilityNodeInfo
import java.util.UUID

internal fun newPhoneSnapshotId(): String = "phone-${UUID.randomUUID()}"

/** Element entry pairing serialized [UiElement] metadata with its live [AccessibilityNodeInfo]. */
internal class NodeEntry(
    val element: UiElement,
    val node: AccessibilityNodeInfo,
)

internal class NodeSnapshot(
    val id: String,
    val entries: List<NodeEntry>,
)

/**
 * Bounded ring buffer of recent Accessibility snapshots mapping `@e1..@eN` tokens to live nodes.
 */
internal class NodeIds(private val keep: Int = 4) {
    sealed interface Lookup {
        data class Current(val entry: NodeEntry, val snapshot: NodeSnapshot) : Lookup
        data class Old(val entry: NodeEntry, val snapshot: NodeSnapshot) : Lookup
        data object Unknown : Lookup
    }

    private val history = ArrayDeque<NodeSnapshot>()

    @Synchronized
    fun put(snapshot: NodeSnapshot) {
        history.addFirst(snapshot)
        while (history.size > keep) history.removeLast()
    }

    @Synchronized
    fun clear() {
        history.clear()
    }

    @Synchronized
    fun current(): NodeSnapshot? = history.firstOrNull()

    /** Resolves an `@eN` token against the latest snapshot (or [snapshotId] when explicitly given). */
    @Synchronized
    fun lookup(ref: String, snapshotId: String? = null): Lookup {
        val index = ref.trim().removePrefix("@e").toIntOrNull()?.minus(1) ?: return Lookup.Unknown
        if (index < 0) return Lookup.Unknown
        if (snapshotId.isNullOrBlank()) {
            val latest = history.firstOrNull() ?: return Lookup.Unknown
            val entry = latest.entries.getOrNull(index) ?: return Lookup.Unknown
            return Lookup.Current(entry, latest)
        }
        val idx = history.indexOfFirst { it.id == snapshotId }
        if (idx < 0) return Lookup.Unknown
        val snap = history[idx]
        val entry = snap.entries.getOrNull(index) ?: return Lookup.Unknown
        return if (idx == 0) Lookup.Current(entry, snap) else Lookup.Old(entry, snap)
    }
}

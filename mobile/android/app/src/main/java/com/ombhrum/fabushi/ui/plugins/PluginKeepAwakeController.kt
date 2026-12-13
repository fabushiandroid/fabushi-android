package com.ombhrum.fabushi.ui.plugins

import android.annotation.SuppressLint
import android.content.Context
import android.os.PowerManager

/**
 * Desktop v2.60.2 keep-awake parity controller for active `.fapp` / MiniApp sessions.
 *
 * Acquires a bounded [PowerManager.PARTIAL_WAKE_LOCK] only while a plugin/mini-app is active
 * and the user preference `keepAwakeWhenLocked` is enabled (default `true`). Automatically
 * releases on close, disable, or safety timeout.
 */
class PluginKeepAwakeController(context: Context) {
    private val appContext = context.applicationContext
    private var wakeLock: PowerManager.WakeLock? = null

    @Synchronized
    @SuppressLint("WakelockTimeout")
    fun sync(active: Boolean, keepAwakeWhenLocked: Boolean) {
        if (active && keepAwakeWhenLocked) {
            acquire()
        } else {
            release()
        }
    }

    @Synchronized
    private fun acquire() {
        val existing = wakeLock
        if (existing != null && existing.isHeld) return
        runCatching {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fabushi:plugin_runtime")
            lock.setReferenceCounted(false)
            // Bounded 2-hour safety timeout so a crashed process never leaks battery.
            lock.acquire(2L * 60L * 60L * 1000L)
            wakeLock = lock
        }
    }

    @Synchronized
    fun release() {
        runCatching {
            wakeLock?.let { lock ->
                if (lock.isHeld) lock.release()
            }
        }
        wakeLock = null
    }
}

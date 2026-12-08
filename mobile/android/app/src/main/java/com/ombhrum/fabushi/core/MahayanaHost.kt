package com.ombhrum.fabushi.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.withLock

/** Structured error mapped from the Section 18 Rust JNI `{ok:false, error:{...}}` envelope. */
data class KernelError(
    val code: String,
    val message: String,
    val retryable: Boolean = false,
    val httpStatus: Int? = null,
)

class KernelException(val kernelError: KernelError) : RuntimeException(
    "[${kernelError.code}] ${kernelError.message}",
)

/** Result of a single Section 18 JNI JSON-RPC invocation. */
sealed class KernelResult {
    data class Success(val data: Any?) : KernelResult() {
        fun asObject(): JSONObject = when (data) {
            is JSONObject -> data
            null, JSONObject.NULL -> JSONObject()
            else -> JSONObject().put("value", data)
        }

        fun asArray(): JSONArray = when (data) {
            is JSONArray -> data
            else -> JSONArray()
        }
    }

    data class Failure(val error: KernelError) : KernelResult()

    fun getOrThrow(): JSONObject = when (this) {
        is Success -> asObject()
        is Failure -> throw KernelException(error)
    }
}

/** Narrow transport abstraction so [KernelClient] and ViewModels are trivially unit-testable. */
interface KernelTransport {
    fun invoke(method: String, params: JSONObject = JSONObject()): KernelResult
}

/**
 * Android process-owned Mahayana AppHost JNI bridge.
 *
 * Preserves the exact 4 JNI exports (`nativeCreate`, `nativeCreateTest`, `nativeDispatch`,
 * `nativeDestroy`) and `ReentrantReadWriteLock` concurrency contract while exposing the
 * canonical Section 18 `{ok, data, error}` envelope via [invoke] and maintaining backward
 * compatibility with [MiniAppPlatformBridge] / [MiniAppWebMcpSurface].
 */
class MahayanaHost(
    context: Context,
    private val featureHostTest: Boolean = false,
) : Closeable, KernelTransport {
    private val appDataDir = context.filesDir.absolutePath
    private val consumerId = UUID.randomUUID().toString()
    private val ownedListenerIds = mutableSetOf<String>()
    private val shared: SharedHost?
    private val isolatedHandleLock = ReentrantReadWriteLock()
    @Volatile private var isolatedHandle: Long = 0L
    private val closed = AtomicBoolean(false)

    init {
        System.loadLibrary("mahayana_app_host")
        if (featureHostTest) {
            val value = nativeCreateTest(appDataDir)
            check(value != 0L) { "Failed to initialize Mahayana Rust test host" }
            isolatedHandle = value
            shared = null
        } else {
            shared = synchronized(registryLock) {
                val existing = sharedHosts[appDataDir]
                if (existing != null) {
                    synchronized(existing.eventLock) {
                        existing.refCount += 1
                        existing.eventQueues.putIfAbsent(consumerId, ArrayDeque())
                    }
                    existing
                } else {
                    val value = nativeCreate(appDataDir)
                    check(value != 0L) { "Failed to initialize Mahayana Rust host" }
                    SharedHost(handle = value).also { created ->
                        created.refCount = 1
                        created.eventQueues[consumerId] = ArrayDeque()
                        sharedHosts[appDataDir] = created
                    }
                }
            }
        }
    }

    /** Canonical Section 18 RPC invocation returning structured [KernelResult]. */
    override fun invoke(method: String, params: JSONObject): KernelResult {
        if (closed.get()) {
            return KernelResult.Failure(KernelError("host_closed", "Mahayana host is closed"))
        }
        val payload = JSONObject().put("method", method).put("params", params).toString()
        val raw = runCatching { dispatch(payload) }.getOrElse { err ->
            return KernelResult.Failure(
                KernelError("jni_error", err.message ?: "Native dispatch failed"),
            )
        }
        return parseEnvelope(raw)
    }

    /** Raw JSON-in / JSON-out passthrough for tests and diagnostics. */
    fun dispatch(requestJson: String): String {
        check(!closed.get()) { "Mahayana host is closed" }
        return if (featureHostTest) {
            isolatedHandleLock.readLock().withLock {
                val active = isolatedHandle
                check(!closed.get() && active != 0L) { "Mahayana host is closed" }
                nativeDispatch(active, requestJson)
            }
        } else {
            val state = checkNotNull(shared)
            state.handleLock.readLock().withLock {
                val active = state.handle
                check(!closed.get() && active != 0L) { "Mahayana host is closed" }
                nativeDispatch(active, requestJson)
            }
        }
    }

    /** Compatibility helper used by [MiniAppPlatformBridge] and [MiniAppWebMcpSurface]. */
    fun request(method: String, params: JSONObject = JSONObject()): JSONObject {
        check(!closed.get()) { "Mahayana host is closed" }
        if (!featureHostTest && method == "feature.receive") {
            return receiveShared(params)
        }
        return invoke(method, params).getOrThrow()
    }

    fun requestResult(method: String, params: JSONObject = JSONObject()): Result<JSONObject> =
        runCatching { request(method, params) }

    fun requestValue(method: String, params: JSONObject = JSONObject()): Any? {
        check(!closed.get()) { "Mahayana host is closed" }
        if (!featureHostTest && method == "feature.receive") return receiveShared(params)
        return when (val res = invoke(method, params)) {
            is KernelResult.Success -> res.data
            is KernelResult.Failure -> throw KernelException(res.error)
        }
    }

    /** Publishes an Android host-side MiniApp event to local WebView listeners (no credentials). */
    fun publishFeatureEvent(event: JSONObject) {
        check(!closed.get()) { "Mahayana host is closed" }
        if (featureHostTest || event.optString("type").isBlank()) return
        val state = checkNotNull(shared)
        val listeners: List<(JSONObject) -> Unit>
        val serialized = event.toString()
        synchronized(state.eventLock) {
            check(!closed.get() && state.handle != 0L) { "Mahayana host is closed" }
            state.eventQueues.values.forEach { target ->
                if (target.size >= MAX_REPLAY_EVENTS) target.pollFirst()
                target.addLast(JSONObject(serialized))
            }
            listeners = state.listeners.values.toList()
        }
        listeners.forEach { listener -> runCatching { listener(JSONObject(serialized)) } }
    }

    /** Registers a local MiniApp/feature event listener without starting a second native pump. */
    fun addFeatureEventListener(listener: (JSONObject) -> Unit): AutoCloseable {
        check(!closed.get()) { "Mahayana host is closed" }
        val state = shared ?: return AutoCloseable { }
        val listenerId = UUID.randomUUID().toString()
        synchronized(state.eventLock) {
            check(!closed.get() && state.handle != 0L) { "Mahayana host is closed" }
            state.listeners[listenerId] = listener
            ownedListenerIds += listenerId
        }
        return AutoCloseable {
            synchronized(state.eventLock) {
                state.listeners.remove(listenerId)
                ownedListenerIds.remove(listenerId)
            }
        }
    }

    private fun receiveShared(params: JSONObject): JSONObject {
        val state = checkNotNull(shared)
        val queued = synchronized(state.eventLock) {
            check(!closed.get() && state.handle != 0L) { "Mahayana host is closed" }
            state.eventQueues.getOrPut(consumerId) { ArrayDeque() }.pollFirst()
        }
        if (queued != null) return JSONObject(queued.toString())

        val event = invoke("feature.receive", params).getOrThrow()
        if (event.optString("type").isNotBlank()) {
            val serialized = event.toString()
            val listeners = synchronized(state.eventLock) {
                state.eventQueues.forEach { (id, target) ->
                    if (id != consumerId) {
                        if (target.size >= MAX_REPLAY_EVENTS) target.pollFirst()
                        target.addLast(JSONObject(serialized))
                    }
                }
                state.listeners.values.toList()
            }
            listeners.forEach { listener -> runCatching { listener(JSONObject(serialized)) } }
        }
        return event
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        if (featureHostTest) {
            val active = isolatedHandleLock.writeLock().withLock {
                val h = isolatedHandle
                isolatedHandle = 0L
                h
            }
            if (active != 0L) nativeDestroy(active)
            return
        }

        val state = shared ?: return
        var shouldDestroy = false
        synchronized(registryLock) {
            synchronized(state.eventLock) {
                state.eventQueues.remove(consumerId)
                ownedListenerIds.forEach(state.listeners::remove)
                ownedListenerIds.clear()
                state.refCount -= 1
                if (state.refCount <= 0) {
                    sharedHosts.remove(appDataDir)
                    shouldDestroy = true
                }
            }
        }
        if (shouldDestroy) {
            val active = state.handleLock.writeLock().withLock {
                val h = state.handle
                state.handle = 0L
                h
            }
            if (active != 0L) nativeDestroy(active)
        }
    }

    private class SharedHost(
        @Volatile var handle: Long,
        var refCount: Int = 0,
        val handleLock: ReentrantReadWriteLock = ReentrantReadWriteLock(),
        val eventLock: Any = Any(),
        val eventQueues: MutableMap<String, ArrayDeque<JSONObject>> = linkedMapOf(),
        val listeners: MutableMap<String, (JSONObject) -> Unit> = linkedMapOf(),
    )

    private external fun nativeCreate(appDataDir: String): Long
    private external fun nativeCreateTest(appDataDir: String): Long
    private external fun nativeDispatch(handle: Long, requestJson: String): String
    private external fun nativeDestroy(handle: Long)

    companion object {
        private const val MAX_REPLAY_EVENTS = 256
        private val registryLock = Any()
        private val sharedHosts = mutableMapOf<String, SharedHost>()

        internal fun parseEnvelope(rawJson: String): KernelResult {
            val obj = runCatching { JSONObject(rawJson) }.getOrElse { err ->
                return KernelResult.Failure(
                    KernelError("invalid_json", err.message ?: "Malformed host response"),
                )
            }
            if (obj.optBoolean("ok", false)) {
                val payload = when {
                    obj.has("data") -> obj.opt("data")
                    obj.has("result") -> obj.opt("result")
                    else -> JSONObject()
                }
                return KernelResult.Success(payload)
            }
            val errObj = obj.optJSONObject("error")
            val error = if (errObj != null) {
                KernelError(
                    code = errObj.optString("code", "kernel_error").ifBlank { "kernel_error" },
                    message = errObj.optString("message", "Request failed").ifBlank { "Request failed" },
                    retryable = errObj.optBoolean("retryable", false),
                    httpStatus = if (errObj.has("http_status") && !errObj.isNull("http_status")) {
                        errObj.optInt("http_status")
                    } else {
                        null
                    },
                )
            } else {
                KernelError(
                    code = "kernel_error",
                    message = obj.optString("error", "Request failed").ifBlank { "Request failed" },
                )
            }
            return KernelResult.Failure(error)
        }
    }
}

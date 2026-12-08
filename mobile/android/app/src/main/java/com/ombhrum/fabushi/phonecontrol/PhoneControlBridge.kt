package com.ombhrum.fabushi.phonecontrol

import com.ombhrum.fabushi.core.*
import com.ombhrum.fabushi.model.ComputerNodeRecord
import com.ombhrum.fabushi.model.HostEvent
import com.ombhrum.fabushi.model.PendingPhoneCommand
import com.ombhrum.fabushi.model.PhoneCommandResult
import com.ombhrum.fabushi.model.PhoneControlDriverStatus
import com.ombhrum.fabushi.model.PhoneRunPolicy
import com.ombhrum.fabushi.model.WsConnectionStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Decoupled driver boundary wired to `:phone-control`'s headless `PhoneControlExecutor`.
 * Keeping this narrow interface lets `:app` compile and test independently of Android UI services.
 */
interface PhoneControlDriver {
    fun status(): PhoneControlDriverStatus
    fun isReadOnlyOp(opJson: JSONObject): Boolean
    fun summarizeOp(opJson: JSONObject): String
    suspend fun execute(opJson: JSONObject): PhoneCommandResult
}

/** Fail-closed default driver used before Accessibility / `:phone-control` is bound. */
class UnavailablePhoneControlDriver : PhoneControlDriver {
    override fun status(): PhoneControlDriverStatus = PhoneControlDriverStatus()

    override fun isReadOnlyOp(opJson: JSONObject): Boolean =
        opJson.optString("op") in READ_ONLY_OPS

    override fun summarizeOp(opJson: JSONObject): String =
        formatRemoteOpSummary(opJson)

    override suspend fun execute(opJson: JSONObject): PhoneCommandResult = PhoneCommandResult(
        ok = false,
        exitCode = 126,
        stderr = "PHONE_CONTROL_DRIVER_UNAVAILABLE",
    )

    companion object {
        val READ_ONLY_OPS = setOf(
            "get_capabilities",
            "test_connection",
            "list_presence",
            "capture_screen",
            "capture_frame",
            "accessibility_tree",
            "list_apps",
            "clipboard_get",
        )
    }
}

/** Human-readable single-line summary for `PendingPhoneControlApprovalBanner`. */
fun formatRemoteOpSummary(opJson: JSONObject): String {
    val op = opJson.optString("op", "unknown")
    return when (op) {
        "capture_screen", "capture_frame" -> "截取屏幕画面 ($op)"
        "accessibility_tree" -> "读取界面元素树"
        "semantic_action" -> "操作控件 ${opJson.optString("element_id")} (${opJson.optString("action")})"
        "targeted_action" -> "应用操作 ${opJson.optString("action")} ${opJson.optString("element_token")}".trim()
        "gui_input", "mouse_action", "pointer_event" ->
            "手势 ${opJson.optString("action", "tap")} (${opJson.optInt("x", 0)}, ${opJson.optInt("y", 0)})"
        "keyboard_action", "key_event" -> {
            val key = opJson.optString("key")
            val text = opJson.optString("text")
            if (key.isNotBlank()) "按键 $key" else "输入文本 (${text.length} 字符)"
        }
        "list_apps" -> "读取已安装应用列表"
        "clipboard_get" -> "读取剪贴板"
        "clipboard_set" -> "写入剪贴板"
        "shell_exec" -> "执行命令 ${opJson.optString("command").take(40)}"
        "get_capabilities", "test_connection", "list_presence" -> "查询设备能力 ($op)"
        else -> op
    }
}

/**
 * Bridges Desktop Phase-3 `computers.*` RPCs & `HostEvent.ComputerCommandDispatched` WS pushes
 * to `:phone-control`'s [PhoneControlDriver] with strict At-Most-Once execution and policy checks.
 */
class PhoneControlBridge(
    private val client: KernelClient,
    private val driver: PhoneControlDriver,
    private val scope: CoroutineScope,
) {
    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _runPolicy = MutableStateFlow(PhoneRunPolicy.ASK_EVERY_TIME)
    val runPolicy: StateFlow<PhoneRunPolicy> = _runPolicy.asStateFlow()

    private val _localNode = MutableStateFlow<ComputerNodeRecord?>(null)
    val localNode: StateFlow<ComputerNodeRecord?> = _localNode.asStateFlow()

    private val _pendingApprovals = MutableStateFlow<List<PendingPhoneCommand>>(emptyList())
    val pendingApprovals: StateFlow<List<PendingPhoneCommand>> = _pendingApprovals.asStateFlow()

    private val _activeExecutionLabel = MutableStateFlow<String?>(null)
    val activeExecutionLabel: StateFlow<String?> = _activeExecutionLabel.asStateFlow()

    private val _driverStatus = MutableStateFlow(driver.status())
    val driverStatus: StateFlow<PhoneControlDriverStatus> = _driverStatus.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    @Volatile private var eventJob: Job? = null
    @Volatile private var fallbackPollJob: Job? = null
    @Volatile private var currentDeviceId: String = ""

    fun refreshDriverStatus() {
        _driverStatus.value = driver.status()
    }

    fun setEnabled(enabled: Boolean) {
        _enabled.value = enabled
        if (!enabled) {
            _pendingApprovals.value = emptyList()
        }
    }

    fun start(deviceId: String = "") {
        if (deviceId.isNotBlank()) currentDeviceId = deviceId
        refreshDriverStatus()
        if (eventJob?.isActive != true) {
            eventJob = scope.launch {
                client.events.collect { event ->
                    when (event) {
                        is HostEvent.ComputerCommandDispatched -> handleIncomingCommand(event.command)
                        is HostEvent.ComputerCommandCancelled -> removePending(event.commandId)
                        else -> Unit
                    }
                }
            }
        }
        if (fallbackPollJob?.isActive != true) {
            fallbackPollJob = scope.launch {
                while (isActive) {
                    delay(FALLBACK_POLL_INTERVAL_MS)
                    if (!_enabled.value) continue
                    if (client.wsStatus.value == WsConnectionStatus.CONNECTED) continue
                    val res = client.pollComputerCommands()
                    res.getOrNull()?.forEach { cmd -> handleIncomingCommand(cmd) }
                }
            }
        }
    }

    fun stop() {
        eventJob?.cancel()
        eventJob = null
        fallbackPollJob?.cancel()
        fallbackPollJob = null
        _pendingApprovals.value = emptyList()
        _activeExecutionLabel.value = null
    }

    suspend fun registerDevice(
        displayName: String,
        osName: String,
        resolution: String,
        deviceId: String? = null,
    ): Result<ComputerNodeRecord> {
        refreshDriverStatus()
        val res = client.registerLocalComputer(
            displayName = displayName,
            osName = osName,
            resolution = resolution,
            deviceId = deviceId,
        )
        res.onSuccess { node ->
            _localNode.value = node
            _runPolicy.value = node.runPolicy
            node.deviceId?.takeIf { it.isNotBlank() }?.let { currentDeviceId = it }
            _lastError.value = null
        }.onFailure { err ->
            _lastError.value = err.message
        }
        return res
    }

    suspend fun updatePolicy(policy: PhoneRunPolicy): Result<ComputerNodeRecord?> {
        _runPolicy.value = policy
        if (policy == PhoneRunPolicy.DISABLED) {
            _pendingApprovals.value = emptyList()
        }
        val node = _localNode.value ?: return Result.success(null)
        val res = client.updateComputerPolicy(nodeId = node.nodeId, runPolicy = policy)
        res.onSuccess { updated ->
            _localNode.value = updated
            _runPolicy.value = updated.runPolicy
            _lastError.value = null
        }.onFailure { err ->
            _lastError.value = err.message
        }
        return res
    }

    fun approveCommand(commandId: String) {
        val pending = _pendingApprovals.value.firstOrNull { it.commandId == commandId } ?: return
        removePending(commandId)
        scope.launch {
            val approvedRes = client.approveComputerCommand(commandId, approved = true)
            approvedRes.onSuccess { confirmed ->
                executeClaimedOnce(confirmed.copy(approved = true))
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _lastError.value = err.message
            }
        }
    }

    fun denyCommand(commandId: String) {
        removePending(commandId)
        scope.launch {
            client.approveComputerCommand(commandId, approved = false)
        }
    }

    private fun handleIncomingCommand(raw: PendingPhoneCommand) {
        if (raw.commandId.isBlank()) return
        if (currentDeviceId.isNotBlank() &&
            raw.targetDeviceId.isNotBlank() &&
            raw.targetDeviceId != currentDeviceId
        ) {
            return
        }
        val cmd = raw.copy(summary = driver.summarizeOp(raw.operationJson))
        val policy = _runPolicy.value

        if (!_enabled.value || policy == PhoneRunPolicy.DISABLED) {
            scope.launch { client.approveComputerCommand(cmd.commandId, approved = false) }
            return
        }

        val isReadOnly = driver.isReadOnlyOp(cmd.operationJson)
        val canAutoExecute = when {
            cmd.approved -> true
            !cmd.requiresUserApproval && policy == PhoneRunPolicy.ALWAYS_ALLOW_AUTHORIZED -> true
            isReadOnly && policy == PhoneRunPolicy.ALLOW_READ_ONLY -> true
            else -> false
        }

        if (canAutoExecute) {
            removePending(cmd.commandId)
            scope.launch {
                if (!cmd.approved && cmd.requiresUserApproval) {
                    client.approveComputerCommand(cmd.commandId, approved = true)
                }
                executeClaimedOnce(cmd)
            }
        } else {
            enqueuePending(cmd)
        }
    }

    private suspend fun executeClaimedOnce(cmd: PendingPhoneCommand) {
        val claimed = client.claimComputerCommand(cmd.commandId).getOrDefault(false)
        if (!claimed) return

        val startedAt = System.currentTimeMillis()
        _activeExecutionLabel.value = "${cmd.callerLabel}: ${cmd.summary}"
        try {
            val execResult = runCatching { driver.execute(cmd.operationJson) }.getOrElse { err ->
                if (err is CancellationException) throw err
                PhoneCommandResult(
                    ok = false,
                    exitCode = 1,
                    stderr = err.message ?: "Phone control execution failed",
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                )
            }
            val finalResult = if (execResult.durationMs == 0L) {
                execResult.copy(durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L))
            } else {
                execResult
            }
            client.completeComputerCommand(cmd.commandId, cmd.nodeId, finalResult)
        } finally {
            _activeExecutionLabel.value = null
            refreshDriverStatus()
        }
    }

    private fun enqueuePending(cmd: PendingPhoneCommand) {
        _pendingApprovals.update { list ->
            if (list.any { it.commandId == cmd.commandId }) list else list + cmd
        }
    }

    private fun removePending(commandId: String) {
        _pendingApprovals.update { list -> list.filterNot { it.commandId == commandId } }
    }

    companion object {
        private const val FALLBACK_POLL_INTERVAL_MS = 4_000L
    }
}

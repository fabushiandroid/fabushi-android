package com.ombhrum.fabushi.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ombhrum.fabushi.core.*
import com.ombhrum.fabushi.model.AuthUiState
import com.ombhrum.fabushi.model.MainTab
import com.ombhrum.fabushi.model.WsConnectionStatus
import com.ombhrum.fabushi.phonecontrol.PhoneControlBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Root shell ViewModel owning authentication (Split-Key V2 / 2FA / Email / Alipay),
 * multi-account switching, local passcode lock, 3-tab navigation, WS lifecycle, and
 * [PhoneControlBridge] coordination.
 */
class AppViewModel(
    private val client: KernelClient,
    val phoneControl: PhoneControlBridge,
    scopeOverride: CoroutineScope? = null,
) : ViewModel() {
    private val scope: CoroutineScope = scopeOverride ?: viewModelScope

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private var wsObserverJob: Job? = null
    private var alipayPollJob: Job? = null
    private var deviceDisplayName: String = "Android Phone"
    private var deviceOsName: String = "Android"
    private var deviceResolution: String = "1080x2400"

    init {
        wsObserverJob = scope.launch {
            client.wsStatus.collect { status ->
                _uiState.update { it.copy(wsStatus = status) }
            }
        }
    }

    fun configureDeviceMetadata(displayName: String, osName: String, resolution: String) {
        deviceDisplayName = displayName
        deviceOsName = osName
        deviceResolution = resolution
    }

    fun bootstrap() {
        scope.launch {
            val statusRes = client.authStatus()
            val accounts = client.accountsList().getOrDefault(emptyList())
            val prefs = client.getPreferences().getOrNull()
            if (prefs != null) {
                phoneControl.setEnabled(prefs.phoneControlEnabled)
            }

            statusRes.onSuccess { status ->
                val profile = if (status.authenticated) client.me().getOrNull() else null
                _uiState.update {
                    it.copy(
                        isInitialized = true,
                        isAuthenticated = status.authenticated,
                        passcodeEnabled = status.passcodeEnabled,
                        passcodeLocked = status.authenticated && status.passcodeEnabled,
                        serverUrl = status.serverUrl.ifBlank { it.serverUrl },
                        deviceId = status.deviceId,
                        activeUser = profile,
                        accounts = accounts,
                        wsStatus = status.wsStatus,
                        authError = null,
                    )
                }
                if (status.authenticated) {
                    startAuthenticatedServices(status.deviceId)
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isInitialized = true,
                        accounts = accounts,
                        authError = err.message,
                    )
                }
            }
        }
    }

    fun onAppForeground() {
        val st = _uiState.value
        if (!st.isAuthenticated) return
        phoneControl.refreshDriverStatus()
        scope.launch {
            client.startEventPump(scope)
            if (client.wsStatus.value != WsConnectionStatus.CONNECTED) {
                client.wsConnect()
            }
            if (phoneControl.enabled.value) {
                phoneControl.registerDevice(
                    displayName = deviceDisplayName,
                    osName = deviceOsName,
                    resolution = deviceResolution,
                    deviceId = st.deviceId.takeIf { it.isNotBlank() },
                )
            }
        }
    }

    fun onAppBackground() {
        // Keep Rust WS alive briefly for in-flight sends; stop polling if not authenticated.
        if (!_uiState.value.isAuthenticated) {
            client.stopEventPump()
        }
    }

    fun selectTab(tab: MainTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun setEndpoint(serverUrl: String) {
        val trimmed = serverUrl.trim()
        if (trimmed.isBlank()) {
            _uiState.update { it.copy(authError = "服务器地址不能为空") }
            return
        }
        scope.launch {
            _uiState.update { it.copy(authBusy = true, authError = null) }
            client.setEndpoint(trimmed).onSuccess { ep ->
                _uiState.update {
                    it.copy(
                        authBusy = false,
                        serverUrl = ep.serverUrl,
                        serverReachable = ep.reachable,
                        serverVersion = ep.serverVersion,
                        authError = if (ep.reachable) null else "无法连接到服务器",
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        authBusy = false,
                        serverUrl = trimmed,
                        serverReachable = false,
                        authError = err.message ?: "连接服务器失败",
                    )
                }
            }
        }
    }

    fun login(username: String, password: String, twoFaCode: String? = null) {
        if (username.isBlank() || password.isBlank()) {
            _uiState.update { it.copy(authError = "请输入用户名和密码") }
            return
        }
        scope.launch {
            _uiState.update { it.copy(authBusy = true, authError = null) }
            client.login(
                username = username.trim(),
                password = password,
                twoFaCode = twoFaCode?.trim(),
                deviceName = deviceDisplayName,
            ).onSuccess { step ->
                if (step.status.equals("2fa_required", ignoreCase = true)) {
                    _uiState.update {
                        it.copy(
                            authBusy = false,
                            twoFaRequired = true,
                            twoFaHint = step.twoFaHint,
                        )
                    }
                } else {
                    completeLoginSuccess()
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(authBusy = false, authError = err.message ?: "登录失败")
                }
            }
        }
    }

    fun register(username: String, password: String, firstName: String = "") {
        if (username.isBlank() || password.isBlank()) {
            _uiState.update { it.copy(authError = "请填写用户名和密码") }
            return
        }
        scope.launch {
            _uiState.update { it.copy(authBusy = true, authError = null) }
            client.register(
                username = username.trim(),
                password = password,
                firstName = firstName.trim().ifBlank { username.trim() },
                deviceName = deviceDisplayName,
            ).onSuccess {
                completeLoginSuccess()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(authBusy = false, authError = err.message ?: "注册失败")
                }
            }
        }
    }

    fun sendEmailCode(email: String) {
        if (email.isBlank()) {
            _uiState.update { it.copy(authError = "请输入邮箱") }
            return
        }
        scope.launch {
            _uiState.update { it.copy(authBusy = true, authError = null) }
            client.emailSendCode(email.trim()).onSuccess {
                _uiState.update {
                    it.copy(authBusy = false, emailCodeSent = true, toastMessage = "验证码已发送")
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(authBusy = false, authError = err.message ?: "验证码发送失败")
                }
            }
        }
    }

    fun registerWithEmail(
        email: String,
        code: String,
        username: String,
        password: String,
        firstName: String = "",
    ) {
        scope.launch {
            _uiState.update { it.copy(authBusy = true, authError = null) }
            client.emailRegister(
                email = email.trim(),
                code = code.trim(),
                username = username.trim(),
                password = password,
                firstName = firstName.trim().ifBlank { username.trim() },
                deviceName = deviceDisplayName,
            ).onSuccess {
                completeLoginSuccess()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(authBusy = false, authError = err.message ?: "邮箱注册失败")
                }
            }
        }
    }

    fun startAlipayLogin() {
        alipayPollJob?.cancel()
        scope.launch {
            _uiState.update { it.copy(authBusy = true, authError = null) }
            client.alipayStart().onSuccess { challenge ->
                _uiState.update { it.copy(authBusy = false, alipayChallenge = challenge) }
                pollAlipayChallenge(challenge.attemptId)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(authBusy = false, authError = err.message ?: "支付宝登录启动失败")
                }
            }
        }
    }

    fun cancelAlipayLogin() {
        alipayPollJob?.cancel()
        alipayPollJob = null
        _uiState.update { it.copy(alipayChallenge = null) }
    }

    private fun pollAlipayChallenge(attemptId: String) {
        alipayPollJob = scope.launch {
            while (isActive) {
                delay(2_000L)
                val res = client.alipayPoll(attemptId).getOrNull() ?: continue
                _uiState.update { it.copy(alipayChallenge = res) }
                if (res.session != null ||
                    res.status.equals("complete", ignoreCase = true) ||
                    res.status.equals("completed", ignoreCase = true) ||
                    res.status.equals("authenticated", ignoreCase = true)
                ) {
                    completeLoginSuccess()
                    break
                }
                if (res.status.equals("expired", ignoreCase = true) ||
                    res.status.equals("failed", ignoreCase = true)
                ) {
                    _uiState.update { it.copy(authError = "支付宝授权已过期", alipayChallenge = null) }
                    break
                }
            }
        }
    }

    fun logout() {
        alipayPollJob?.cancel()
        scope.launch {
            client.stopEventPump()
            phoneControl.stop()
            client.wsDisconnect()
            client.logout()
            val accounts = client.accountsList().getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    isAuthenticated = false,
                    passcodeLocked = false,
                    activeUser = null,
                    accounts = accounts,
                    wsStatus = WsConnectionStatus.DISCONNECTED,
                    twoFaRequired = false,
                    alipayChallenge = null,
                    activeTab = MainTab.CHATS,
                    toastMessage = "已退出登录",
                )
            }
        }
    }

    fun switchAccount(accountId: String) {
        scope.launch {
            _uiState.update { it.copy(authBusy = true, authError = null) }
            client.stopEventPump()
            phoneControl.stop()
            client.wsDisconnect()
            client.accountSwitch(accountId).onSuccess {
                completeLoginSuccess()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(authBusy = false, authError = err.message ?: "切换账号失败")
                }
            }
        }
    }

    fun removeAccount(accountId: String) {
        scope.launch {
            client.accountRemove(accountId).onSuccess { remaining ->
                _uiState.update { it.copy(accounts = remaining, toastMessage = "已移除账号") }
            }.onFailure { err ->
                showToast(err.message ?: "移除账号失败")
            }
        }
    }

    fun unlockPasscode(code: String) {
        scope.launch {
            client.passcodeVerify(code).onSuccess { valid ->
                if (valid) {
                    _uiState.update { it.copy(passcodeLocked = false, authError = null) }
                } else {
                    _uiState.update { it.copy(authError = "应用锁密码错误") }
                }
            }.onFailure { err ->
                _uiState.update { it.copy(authError = err.message ?: "校验失败") }
            }
        }
    }

    fun setPasscode(newPasscode: String?, currentPasscode: String? = null) {
        scope.launch {
            client.passcodeSet(newPasscode, currentPasscode).onSuccess { enabled ->
                _uiState.update {
                    it.copy(
                        passcodeEnabled = enabled,
                        passcodeLocked = false,
                        toastMessage = if (enabled) "应用锁已开启" else "应用锁已关闭",
                    )
                }
            }.onFailure { err ->
                showToast(err.message ?: "应用锁更新失败")
            }
        }
    }

    fun showToast(message: String) {
        _uiState.update { it.copy(toastMessage = message) }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    fun clearAuthError() {
        _uiState.update { it.copy(authError = null) }
    }

    private suspend fun completeLoginSuccess() {
        val status = client.authStatus().getOrNull()
        val profile = client.me().getOrNull()
        val accounts = client.accountsList().getOrDefault(emptyList())
        val deviceId = status?.deviceId.orEmpty()
        _uiState.update {
            it.copy(
                isInitialized = true,
                isAuthenticated = true,
                passcodeEnabled = status?.passcodeEnabled ?: it.passcodeEnabled,
                passcodeLocked = false,
                deviceId = deviceId,
                activeUser = profile,
                accounts = accounts,
                authBusy = false,
                authError = null,
                twoFaRequired = false,
                twoFaHint = null,
                alipayChallenge = null,
                activeTab = MainTab.CHATS,
            )
        }
        startAuthenticatedServices(deviceId)
    }

    private suspend fun startAuthenticatedServices(deviceId: String) {
        client.startEventPump(scope)
        client.wsConnect()
        phoneControl.start(deviceId)
        val prefs = client.getPreferences().getOrNull()
        if (prefs != null) {
            phoneControl.setEnabled(prefs.phoneControlEnabled)
            if (prefs.phoneControlEnabled) {
                phoneControl.registerDevice(
                    displayName = deviceDisplayName,
                    osName = deviceOsName,
                    resolution = deviceResolution,
                    deviceId = deviceId.takeIf { it.isNotBlank() },
                )
            }
        }
    }

    override fun onCleared() {
        alipayPollJob?.cancel()
        wsObserverJob?.cancel()
        phoneControl.stop()
        client.stopEventPump()
        super.onCleared()
    }
}

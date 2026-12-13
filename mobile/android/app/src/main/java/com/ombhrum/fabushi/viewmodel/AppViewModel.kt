package com.ombhrum.fabushi.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ombhrum.fabushi.core.*
import com.ombhrum.fabushi.model.*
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
        scope.launch {
            client.checkpointWal()
        }
        if (!_uiState.value.isAuthenticated) {
            client.stopEventPump()
        }
    }

    fun selectTab(tab: MainTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun openAuthModal(reason: String? = null) {
        _uiState.update {
            it.copy(
                showAuthModal = true,
                authModalReason = reason,
                authError = null,
            )
        }
    }

    fun dismissAuthModal() {
        _uiState.update {
            it.copy(
                showAuthModal = false,
                authModalReason = null,
                authError = null,
            )
        }
    }

    fun openPluginSession(session: ActivePluginSession) {
        _uiState.update { it.copy(activePluginSession = session) }
    }

    fun closePluginSession() {
        _uiState.update { it.copy(activePluginSession = null) }
    }

    /**
     * Unified Desktop-aligned Bot MiniApp / `.fapp` launcher (used by Global Fabushi `@fabushi_bot`
     * and every app-bound bot across Chat List, Top Bar, Composer Menu Button, Info Sheet, and Inline web_app).
     */
    fun launchBotApp(
        botUsername: String?,
        shortName: String? = null,
        chatId: Long? = null,
        fallbackUrl: String? = null,
        linkedFappAppId: String? = null,
        title: String? = null,
        startParam: String? = null,
    ) {
        scope.launch {
            val cleanBot = botUsername?.trim()?.removePrefix("@").orEmpty()
            // 1. Try canonical miniapps.launch (automatically handles online signed launch + offline `.fapp` fallback)
            if (cleanBot.isNotBlank()) {
                val res = client.miniAppsLaunch(
                    botUsername = cleanBot,
                    shortName = shortName,
                    chatId = chatId,
                    startParam = startParam,
                )
                if (res.isSuccess) {
                    val launch = res.getOrThrow()
                    val isLoopback = launch.offlineFallback ||
                        launch.webAppUrl?.startsWith("http://127.0.0.1:") == true
                    openPluginSession(
                        ActivePluginSession(
                            title = title?.takeIf { it.isNotBlank() } ?: launch.appTitle.ifBlank { cleanBot },
                            url = launch.webAppUrl ?: fallbackUrl,
                            mode = if (isLoopback) PluginOverlayMode.FAPP_LOOPBACK else PluginOverlayMode.MINIAPP_ONLINE,
                            appId = launch.appId ?: linkedFappAppId,
                            botUsername = launch.botUsername.ifBlank { cleanBot },
                            shortName = launch.shortName.ifBlank { shortName.orEmpty() },
                            chatId = launch.chatId ?: chatId,
                            bridgeMode = if (isLoopback) "fabushi_host_v1" else "telegram_webapp",
                            initData = launch.initData,
                            uiSchemaJson = launch.uiSchemaJson,
                            webMcpBridgeJs = launch.webMcpBridgeJs,
                            offlineFallback = launch.offlineFallback,
                            fallbackReason = launch.fallbackReason,
                        ),
                    )
                    return@launch
                }
            }

            // 2. Fall back to locally installed `.fapp` bundle (e.g. Global Fabushi offline v1.6.5)
            val resolvedFapp = linkedFappAppId
                ?: if (cleanBot.equals("fabushi_bot", ignoreCase = true) ||
                    cleanBot.equals("global_dharma_bot", ignoreCase = true)
                ) {
                    "com.fabushi.global-dharma"
                } else {
                    null
                }
            if (!resolvedFapp.isNullOrBlank()) {
                launchInstalledPlugin(
                    appId = resolvedFapp,
                    titleOverride = title,
                    chatId = chatId,
                )
                return@launch
            }

            // 3. Direct web_app_url / menu_button_url fallback
            if (!fallbackUrl.isNullOrBlank()) {
                val webMcp = client.miniAppsGetWebMcpBridgeJs().getOrNull()
                openPluginSession(
                    ActivePluginSession(
                        title = title?.takeIf { it.isNotBlank() } ?: cleanBot.ifBlank { "应用" },
                        url = fallbackUrl,
                        mode = PluginOverlayMode.MINIAPP_ONLINE,
                        botUsername = cleanBot.takeIf { it.isNotBlank() },
                        shortName = shortName,
                        chatId = chatId,
                        bridgeMode = "telegram_webapp",
                        webMcpBridgeJs = webMcp,
                    ),
                )
                return@launch
            }

            showToast("未找到可打开的应用入口")
        }
    }

    fun launchInstalledPlugin(
        appId: String,
        titleOverride: String? = null,
        chatId: Long? = null,
        autoTour: Boolean = false,
    ) {
        scope.launch {
            client.pluginsEnsureFlagship(force = false)
            client.pluginsLaunchInfo(
                appId = appId,
                interactiveMode = "interactive",
                autoTour = autoTour,
                muted = false,
            ).onSuccess { info ->
                val isHosted = info.distributionKind.equals("hostedUrl", ignoreCase = true) ||
                    info.distributionKind.equals("hosted_url", ignoreCase = true)
                openPluginSession(
                    ActivePluginSession(
                        title = titleOverride?.takeIf { it.isNotBlank() } ?: info.name,
                        url = info.launchUrl,
                        mode = if (isHosted) PluginOverlayMode.HOSTED_WEB_GAME else PluginOverlayMode.FAPP_LOOPBACK,
                        appId = info.appId,
                        botUsername = info.companionBotUsername,
                        chatId = chatId,
                        bridgeMode = info.bridgeMode,
                        uiSchemaJson = info.uiSchemaJson,
                        webMcpBridgeJs = info.webMcpBridgeJs,
                        controlsHint = info.controlsHint,
                        tourSupported = info.tourSupported,
                        autoPlayTour = info.autoPlayTour,
                    ),
                )
            }.onFailure { err ->
                showToast(err.message ?: "启动插件失败: $appId")
            }
        }
    }

    fun launchCodeScene(sceneId: String, title: String) {
        scope.launch {
            client.scenesGetBundle(sceneId, autoTour = false, muted = false)
                .onSuccess { url ->
                    if (url.isNotBlank()) {
                        openPluginSession(
                            ActivePluginSession(
                                title = title,
                                url = url,
                                mode = PluginOverlayMode.CODE_SCENE,
                                sceneId = sceneId,
                                bridgeMode = "fabushi_host_v1",
                                tourSupported = true,
                            ),
                        )
                    } else {
                        showToast("场景地址不可用")
                    }
                }
                .onFailure { err -> showToast(err.message ?: "无法加载 3D 场景") }
        }
    }

    /** Routes `fabushi://` and `fabushi-app://` deep links to plugins, bot apps, or tabs. */
    fun handleDeepLink(rawUri: String?) {
        val raw = rawUri?.trim()?.takeIf { it.isNotBlank() } ?: return
        val lower = raw.lowercase()
        when {
            lower.startsWith("fabushi-app://") -> {
                val appId = raw.substringAfter("://").substringBefore("?").trim('/')
                if (appId.isNotBlank()) launchInstalledPlugin(appId)
            }
            lower.startsWith("fabushi://app/") -> {
                val appId = raw.substringAfter("fabushi://app/").substringBefore("?").trim('/')
                if (appId.isNotBlank()) launchInstalledPlugin(appId)
            }
            lower.startsWith("fabushi://bot/") -> {
                val after = raw.substringAfter("fabushi://bot/")
                val botUser = after.substringBefore("?").trim('/')
                val query = after.substringAfter("?", "")
                val params = query.split("&").mapNotNull {
                    val kv = it.split("=", limit = 2)
                    if (kv.size == 2) kv[0] to kv[1] else null
                }.toMap()
                if (botUser.isNotBlank()) {
                    launchBotApp(
                        botUsername = botUser,
                        shortName = params["app"] ?: params["short_name"],
                        startParam = params["startapp"],
                    )
                }
            }
            lower.startsWith("fabushi://swipe") -> selectTab(MainTab.SWIPE)
            lower.startsWith("fabushi://plugin") || lower.startsWith("fabushi://plugins") -> {
                selectTab(MainTab.PLUGINS)
            }
        }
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
                showAuthModal = false,
                authModalReason = null,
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

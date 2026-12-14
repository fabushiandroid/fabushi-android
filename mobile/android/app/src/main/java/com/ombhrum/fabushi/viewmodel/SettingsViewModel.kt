package com.ombhrum.fabushi.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ombhrum.fabushi.core.*
import com.ombhrum.fabushi.model.*
import com.ombhrum.fabushi.phonecontrol.PhoneControlBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

data class SettingsUiState(
    val activeSection: SettingsSection = SettingsSection.OVERVIEW,
    val profile: UserProfile? = null,
    val preferences: AppPreferences = AppPreferences(),
    val sessions: List<SessionRecord> = emptyList(),
    val blockedUsers: List<BlockedUser> = emptyList(),
    val billingSummary: BillingSummary? = null,
    val plans: List<SubscriptionPlan> = emptyList(),
    val usage: UsageSummary? = null,
    val byokProviders: List<ByokProvider> = emptyList(),
    val apiKeys: List<ApiKeyRecord> = emptyList(),
    val lastCreatedApiKeyPlaintext: String? = null,
    val computerNodes: List<ComputerNodeRecord> = emptyList(),
    val marketplaceCatalog: List<MarketplaceItem> = emptyList(),
    val marketplaceConnections: List<MarketplaceConnection> = emptyList(),
    val pendingOAuthUrl: String? = null,
    val vaultStatus: VaultEnvelopeStatus? = null,
    val storageStats: StorageStats? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
)

/**
 * Consolidated single-entry Settings ViewModel covering Profile, Appearance, Privacy/Vault/Sessions,
 * Notifications/Storage/Proxy, Unified AI Providers & Billing, Phone Control, and Marketplace Connectors.
 */
class SettingsViewModel(
    private val client: KernelClient,
    private val phoneControl: PhoneControlBridge,
    scopeOverride: CoroutineScope? = null,
) : ViewModel() {
    private val scope: CoroutineScope = scopeOverride ?: viewModelScope

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    fun selectSection(section: SettingsSection) {
        _uiState.update { it.copy(activeSection = section, errorMessage = null) }
        refreshSection(section)
    }

    fun refreshOverview() {
        scope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val profile = client.me().getOrNull()
            val prefs = client.getPreferences().getOrNull()
            val stats = client.storageStats().getOrNull()
            val billing = client.billingSummary().getOrNull()
            _uiState.update { st ->
                st.copy(
                    isLoading = false,
                    profile = profile ?: st.profile,
                    preferences = prefs ?: st.preferences,
                    storageStats = stats ?: st.storageStats,
                    billingSummary = billing ?: st.billingSummary,
                )
            }
            if (prefs != null) {
                phoneControl.setEnabled(prefs.phoneControlEnabled)
            }
        }
    }

    fun refreshSection(section: SettingsSection) {
        scope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            when (section) {
                SettingsSection.OVERVIEW -> refreshOverview()
                SettingsSection.PROFILE_ACCOUNTS -> {
                    val profile = client.me().getOrNull()
                    _uiState.update { it.copy(isLoading = false, profile = profile ?: it.profile) }
                }
                SettingsSection.APPEARANCE_LANGUAGE -> {
                    val prefs = client.getPreferences().getOrNull()
                    _uiState.update { it.copy(isLoading = false, preferences = prefs ?: it.preferences) }
                }
                SettingsSection.PRIVACY_SECURITY -> {
                    val sessions = client.sessionsList().getOrDefault(emptyList())
                    val blocked = client.listBlocked().getOrDefault(emptyList())
                    val vault = client.vaultGetEnvelope().getOrNull()
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            sessions = sessions,
                            blockedUsers = blocked,
                            vaultStatus = vault ?: it.vaultStatus,
                        )
                    }
                }
                SettingsSection.NOTIFICATIONS_STORAGE -> {
                    val prefs = client.getPreferences().getOrNull()
                    val stats = client.storageStats().getOrNull()
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            preferences = prefs ?: it.preferences,
                            storageStats = stats ?: it.storageStats,
                        )
                    }
                }
                SettingsSection.AI_PROVIDERS_BILLING -> {
                    val summary = client.billingSummary().getOrNull()
                    val plans = client.billingPlans().getOrDefault(emptyList())
                    val usage = client.billingUsage().getOrNull()
                    val byok = client.listByok().getOrDefault(emptyList())
                    val keys = client.listApiKeys().getOrDefault(emptyList())
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            billingSummary = summary ?: it.billingSummary,
                            plans = plans,
                            usage = usage ?: it.usage,
                            byokProviders = byok,
                            apiKeys = keys,
                        )
                    }
                }
                SettingsSection.PHONE_CONTROL -> {
                    phoneControl.refreshDriverStatus()
                    val prefs = client.getPreferences().getOrNull()
                    val computers = client.listComputers().getOrNull()?.first
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            preferences = prefs ?: it.preferences,
                            computerNodes = computers ?: it.computerNodes,
                        )
                    }
                }
                SettingsSection.DISCOVER_CONNECTORS -> {
                    val catalog = client.marketplaceCatalog().getOrDefault(emptyList())
                    val connections = client.marketplaceListApps().getOrDefault(emptyList())
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            marketplaceCatalog = catalog,
                            marketplaceConnections = connections,
                        )
                    }
                }
                SettingsSection.PLUGINS_MANAGER,
                SettingsSection.SCHEDULED_TASKS,
                SettingsSection.ABOUT_UPDATE -> {
                    _uiState.update { it.copy(isLoading = false) }
                }
            }
        }
    }

    // ========================================================================
    // Profile, Preferences & Storage
    // ========================================================================

    fun updateProfile(firstName: String, lastName: String, username: String, bio: String) {
        scope.launch {
            client.updateProfile(
                firstName = firstName.trim(),
                lastName = lastName.trim(),
                username = username.trim().takeIf { it.isNotBlank() },
                bio = bio.trim(),
            ).onSuccess { updated ->
                _uiState.update { it.copy(profile = updated, statusMessage = "个人资料已保存") }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "资料保存失败") }
            }
        }
    }

    fun updateThemeMode(themeMode: String) = patchPreferences(JSONObject().put("theme_mode", themeMode))

    fun updateLanguage(language: String) = patchPreferences(JSONObject().put("language", language))

    fun updateNotifications(enabled: Boolean) = patchPreferences(JSONObject().put("notifications_enabled", enabled))

    fun updateProxy(proxy: ProxyConfig?) {
        val patch = JSONObject()
        if (proxy == null || proxy.type == "direct") {
            patch.put("proxy", JSONObject.NULL)
        } else {
            patch.put(
                "proxy",
                JSONObject()
                    .put("type", proxy.type)
                    .put("host", proxy.host.trim())
                    .put("port", proxy.port)
                    .apply {
                        proxy.username?.takeIf { it.isNotBlank() }?.let { put("username", it) }
                        proxy.password?.takeIf { it.isNotBlank() }?.let { put("password", it) }
                    },
            )
        }
        patchPreferences(patch, successMessage = "代理配置已更新")
    }

    fun updatePhoneControlEnabled(enabled: Boolean) {
        phoneControl.setEnabled(enabled)
        patchPreferences(
            JSONObject().put("phone_control_enabled", enabled),
            successMessage = if (enabled) "手机控制已开启" else "手机控制已关闭",
        )
    }

    fun updatePhoneControlPolicy(policy: PhoneRunPolicy) {
        scope.launch {
            phoneControl.updatePolicy(policy)
            patchPreferences(
                JSONObject().put("phone_control_policy", policy.wire),
                successMessage = "手机控制策略已更新",
            )
        }
    }

    fun clearCache(includeMedia: Boolean = true) {
        scope.launch {
            client.clearCache(includeMedia).onSuccess { freed ->
                val stats = client.storageStats().getOrNull()
                val mb = freed / (1024 * 1024)
                _uiState.update {
                    it.copy(
                        storageStats = stats ?: it.storageStats,
                        statusMessage = "已清理 ${mb}MB 缓存",
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    // ========================================================================
    // Security, Sessions & Vault
    // ========================================================================

    fun revokeSession(sessionId: String) {
        scope.launch {
            client.sessionRevoke(sessionId).onSuccess {
                _uiState.update { st ->
                    st.copy(
                        sessions = st.sessions.filterNot { it.sessionId == sessionId },
                        statusMessage = "已注销该设备会话",
                    )
                }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun revokeOtherSessions() {
        scope.launch {
            client.sessionsRevokeOthers().onSuccess {
                _uiState.update { st ->
                    st.copy(
                        sessions = st.sessions.filter { it.isCurrent },
                        statusMessage = "已注销其他全部设备",
                    )
                }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun unblockUser(userId: Long) {
        scope.launch {
            client.setBlocked(userId, blocked = false).onSuccess {
                _uiState.update { st -> st.copy(blockedUsers = st.blockedUsers.filterNot { it.userId == userId }) }
            }
        }
    }

    fun requestVaultDeviceSync() {
        scope.launch {
            client.vaultRequestDeviceSync().onSuccess { code ->
                _uiState.update { it.copy(statusMessage = "设备同步请求已发起: $code") }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    // ========================================================================
    // Unified AI Providers, Billing & Marketplace Connectors
    // ========================================================================

    fun upsertByok(providerId: String, displayName: String, apiKey: String, baseUrl: String?, models: List<String>) {
        scope.launch {
            client.upsertByok(providerId.trim(), displayName.trim(), apiKey.trim(), baseUrl?.trim(), models)
                .onSuccess { saved ->
                    _uiState.update { st ->
                        val next = st.byokProviders.filterNot { it.providerId == saved.providerId } + saved
                        st.copy(byokProviders = next, statusMessage = "已保存供应商 ${saved.displayName}")
                    }
                }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun deleteByok(providerId: String) {
        scope.launch {
            client.deleteByok(providerId).onSuccess {
                _uiState.update { st ->
                    st.copy(
                        byokProviders = st.byokProviders.filterNot { it.providerId == providerId },
                        statusMessage = "已删除供应商",
                    )
                }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun createApiKey(name: String, scopeName: String = "default") {
        scope.launch {
            client.createApiKey(name.trim(), scopeName).onSuccess { (key, plaintext) ->
                _uiState.update { st ->
                    st.copy(
                        apiKeys = listOf(key) + st.apiKeys,
                        lastCreatedApiKeyPlaintext = plaintext,
                        statusMessage = "API Key 已创建",
                    )
                }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun dismissPlaintextApiKey() {
        _uiState.update { it.copy(lastCreatedApiKeyPlaintext = null) }
    }

    fun revokeApiKey(keyId: String) {
        scope.launch {
            client.revokeApiKey(keyId).onSuccess {
                _uiState.update { st -> st.copy(apiKeys = st.apiKeys.filterNot { it.keyId == keyId }) }
            }
        }
    }

    fun redeemCode(code: String) {
        scope.launch {
            client.redeemCode(code.trim()).onSuccess { msg ->
                _uiState.update { it.copy(statusMessage = msg) }
                refreshSection(SettingsSection.AI_PROVIDERS_BILLING)
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun startCheckout(
        kind: String,
        planId: String? = null,
        amountCents: Long? = null,
        paymentRail: String? = null,
        onUrl: (String) -> Unit = {},
    ) {
        scope.launch {
            client.billingCheckout(kind, planId, amountCents, paymentRail).onSuccess { url ->
                if (url.isNotBlank()) onUrl(url)
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun resetForAccountSwitch() {
        _uiState.value = SettingsUiState(preferences = _uiState.value.preferences)
    }

    fun updateKeepAwakeWhenLocked(enabled: Boolean) = patchPreferences(
        JSONObject().put("keep_awake_when_locked", enabled),
        successMessage = if (enabled) "锁屏保持应用运行已开启" else "锁屏保持应用运行已关闭",
    )

    fun searchMarketplace(query: String, category: String? = null) {
        scope.launch {
            val items = client.marketplaceCatalog(category, query).getOrDefault(emptyList())
            _uiState.update { it.copy(marketplaceCatalog = items) }
        }
    }

    fun connectMarketplaceApp(appId: String, config: JSONObject? = null) {
        scope.launch {
            client.marketplaceConnectApp(appId, config).onSuccess { conn ->
                _uiState.update { st ->
                    st.copy(
                        marketplaceConnections = st.marketplaceConnections + conn,
                        statusMessage = "已连接 ${conn.name}",
                    )
                }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun installMarketplaceAgent(agentId: String) {
        scope.launch {
            client.marketplaceInstallAgent(agentId).onSuccess {
                _uiState.update { it.copy(statusMessage = "助手安装成功，可在「消息」中开始对话") }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message ?: "安装助手失败") } }
        }
    }

    fun installMarketplaceSkill(skillId: String, botId: Long? = null) {
        scope.launch {
            client.marketplaceInstallSkill(skillId, botId).onSuccess {
                _uiState.update { it.copy(statusMessage = "技能 $skillId 已安装") }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message ?: "安装技能失败") } }
        }
    }

    fun probeMarketplaceConnection(appId: String) {
        scope.launch {
            client.marketplaceProbeConnection(appId).onSuccess { status ->
                _uiState.update { it.copy(statusMessage = "连接正常: $status") }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message ?: "连接探测失败") } }
        }
    }

    fun disconnectMarketplaceApp(connectionId: String) {
        scope.launch {
            client.marketplaceDisconnectApp(connectionId).onSuccess {
                _uiState.update { st ->
                    st.copy(
                        marketplaceConnections = st.marketplaceConnections.filterNot { it.connectionId == connectionId },
                        statusMessage = "已断开连接",
                    )
                }
            }
        }
    }

    fun startMarketplaceOAuth(appId: String) {
        scope.launch {
            client.marketplaceStartOAuth(appId).onSuccess { oauth ->
                _uiState.update { it.copy(pendingOAuthUrl = oauth.authorizeUrl) }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun clearPendingOAuthUrl() {
        _uiState.update { it.copy(pendingOAuthUrl = null) }
    }

    fun clearNotices() {
        _uiState.update { it.copy(errorMessage = null, statusMessage = null) }
    }

    private fun patchPreferences(patch: JSONObject, successMessage: String? = null) {
        scope.launch {
            client.setPreferences(patch).onSuccess { updated ->
                _uiState.update {
                    it.copy(preferences = updated, statusMessage = successMessage ?: it.statusMessage)
                }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "设置保存失败") }
            }
        }
    }
}

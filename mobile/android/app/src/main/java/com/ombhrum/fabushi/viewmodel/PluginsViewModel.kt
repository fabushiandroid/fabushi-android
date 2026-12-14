package com.ombhrum.fabushi.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ombhrum.fabushi.core.*
import com.ombhrum.fabushi.model.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class PluginsHubTab {
    PLUGINS,
    APPS,
    AGENTS,
    SKILLS,
}

data class PluginsUiState(
    val selectedTab: PluginsHubTab = PluginsHubTab.PLUGINS,
    val searchQuery: String = "",
    val installedPlugins: List<InstalledPlugin> = emptyList(),
    val pluginCatalog: List<PluginCatalogItem> = emptyList(),
    val shortcuts: List<PersonalWebShortcut> = emptyList(),
    val marketplaceBundle: MarketplaceCatalogBundle = MarketplaceCatalogBundle(),
    val marketplaceConnections: List<MarketplaceConnection> = emptyList(),
    val busyIds: Set<String> = emptySet(),
    val archivePreview: PluginArchivePreview? = null,
    val pendingArchivePath: String? = null,
    val pendingArchiveHint: String? = null,
    val pendingOAuthUrl: String? = null,
    val isLoading: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    val allSlashCommands: List<BotCommandItem>
        get() = installedPlugins
            .filter { it.enabled }
            .flatMap { it.slashCommands }
            .distinctBy { it.command.lowercase() }

    val installedHostedApps: List<InstalledPlugin>
        get() = installedPlugins.filter { isHostedUrlDistribution(it.distributionKind, it.hostedLaunchUrl) }

    val catalogHostedApps: List<PluginCatalogItem>
        get() {
            val installedIds = installedPlugins.map { it.appId }.toSet()
            return pluginCatalog.filter {
                it.appId !in installedIds && isHostedUrlDistribution(it.distributionKind, it.hostedLaunchUrl)
            }
        }
}

internal fun isHostedUrlDistribution(distributionKind: String?, hostedLaunchUrl: String? = null): Boolean {
    val norm = distributionKind?.trim()?.lowercase().orEmpty()
    if (norm == "hostedurl" || norm == "hosted_url" || norm == "hosted_web" || norm == "hosted") return true
    return !hostedLaunchUrl.isNullOrBlank() && norm != "fapp" && norm != "fappbundle" && norm != "fapp_bundle"
}

/**
 * Desktop v2.64.0 Codex-style Plugins Hub + Web Apps / Shortcuts + Lifecycle Manager ViewModel.
 * Works in both Guest (offline flagship + bundled catalog + local `.zip`/`.tar.gz`/`.fapp`)
 * and Authenticated modes.
 */
class PluginsViewModel(
    private val client: KernelClient,
    scopeOverride: CoroutineScope? = null,
) : ViewModel() {
    private val scope: CoroutineScope = scopeOverride ?: viewModelScope

    private val _uiState = MutableStateFlow(PluginsUiState())
    val uiState: StateFlow<PluginsUiState> = _uiState.asStateFlow()

    fun selectTab(tab: PluginsHubTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun refresh() {
        scope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            client.pluginsEnsureFlagship(force = false)
            val installed = client.pluginsListInstalled().getOrDefault(emptyList())
            val catalog = client.pluginsListCatalog().getOrDefault(emptyList())
            val shortcuts = client.pluginsShortcutsList().getOrDefault(emptyList())
            val bundle = client.marketplaceCatalogBundle().getOrDefault(MarketplaceCatalogBundle())
            val connections = client.marketplaceListApps().getOrNull() ?: bundle.connections
            _uiState.update {
                it.copy(
                    isLoading = false,
                    installedPlugins = installed,
                    pluginCatalog = catalog,
                    shortcuts = shortcuts,
                    marketplaceBundle = bundle,
                    marketplaceConnections = connections,
                )
            }
        }
    }

    fun inspectLocalArchive(filePath: String, filenameHint: String? = null) {
        scope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            client.pluginsInspectArchive(filePath = filePath, filenameHint = filenameHint)
                .onSuccess { preview ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            archivePreview = preview,
                            pendingArchivePath = filePath,
                            pendingArchiveHint = filenameHint,
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = err.message ?: "无法解析插件包",
                        )
                    }
                }
        }
    }

    fun dismissArchivePreview() {
        _uiState.update {
            it.copy(
                archivePreview = null,
                pendingArchivePath = null,
                pendingArchiveHint = null,
            )
        }
    }

    fun confirmInstallArchive(approvedDiff: Boolean = true) {
        val path = _uiState.value.pendingArchivePath ?: return
        val hint = _uiState.value.pendingArchiveHint
        scope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            client.pluginsInstallArchive(
                filePath = path,
                filenameHint = hint,
                approvedDiff = approvedDiff,
            ).onSuccess { installed ->
                val list = client.pluginsListInstalled().getOrDefault(_uiState.value.installedPlugins)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        installedPlugins = list,
                        archivePreview = null,
                        pendingArchivePath = null,
                        pendingArchiveHint = null,
                        statusMessage = "已安装插件 ${installed.name} v${installed.version}",
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = err.message ?: "插件安装失败",
                    )
                }
            }
        }
    }

    fun installFromCatalog(item: PluginCatalogItem, onInstalled: (InstalledPlugin) -> Unit = {}) {
        scope.launch {
            markBusy(item.appId, true)
            client.pluginsInstallFromCatalog(item.appId, item.version, approvedDiff = true)
                .onSuccess { plugin ->
                    val list = client.pluginsListInstalled().getOrDefault(_uiState.value.installedPlugins)
                    _uiState.update { st ->
                        st.copy(
                            installedPlugins = list,
                            pluginCatalog = st.pluginCatalog.map {
                                if (it.appId == item.appId) it.copy(isInstalled = true, installedVersion = plugin.version) else it
                            },
                            statusMessage = "已安装 ${plugin.name}",
                        )
                    }
                    onInstalled(plugin)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "安装失败") }
                }
            markBusy(item.appId, false)
        }
    }

    fun setPluginEnabled(appId: String, enabled: Boolean) {
        if (appId.isBlank()) return
        scope.launch {
            markBusy(appId, true)
            client.pluginsSetEnabled(appId, enabled)
                .onSuccess {
                    _uiState.update { st ->
                        val target = st.installedPlugins.firstOrNull { it.appId == appId }
                        val kindLabel = if (target != null && isHostedUrlDistribution(target.distributionKind, target.hostedLaunchUrl)) {
                            "Web 应用"
                        } else {
                            "插件"
                        }
                        st.copy(
                            installedPlugins = st.installedPlugins.map {
                                if (it.appId == appId) it.copy(enabled = enabled, status = if (enabled) "active" else "disabled") else it
                            },
                            statusMessage = if (enabled) "${kindLabel}已启用" else "${kindLabel}已停用",
                        )
                    }
                }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
            markBusy(appId, false)
        }
    }

    fun rollbackPlugin(appId: String) {
        scope.launch {
            markBusy(appId, true)
            client.pluginsRollback(appId)
                .onSuccess { rolled ->
                    val list = client.pluginsListInstalled().getOrDefault(_uiState.value.installedPlugins)
                    _uiState.update {
                        it.copy(installedPlugins = list, statusMessage = "已回滚 ${rolled.name} 至 v${rolled.version}")
                    }
                }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message ?: "回滚失败") } }
            markBusy(appId, false)
        }
    }

    fun uninstallPlugin(appId: String) {
        scope.launch {
            markBusy(appId, true)
            client.pluginsUninstall(appId)
                .onSuccess {
                    _uiState.update { st ->
                        st.copy(
                            installedPlugins = st.installedPlugins.filterNot { it.appId == appId },
                            pluginCatalog = st.pluginCatalog.map {
                                if (it.appId == appId) it.copy(isInstalled = false, installedVersion = null) else it
                            },
                            statusMessage = "插件已卸载",
                        )
                    }
                }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message ?: "卸载失败") } }
            markBusy(appId, false)
        }
    }

    fun syncPluginStorage(appId: String) {
        scope.launch {
            markBusy(appId, true)
            val pull = client.pluginsSyncPull(appId)
            val push = client.pluginsSyncPush(appId)
            if (pull.isSuccess || push.isSuccess) {
                _uiState.update { it.copy(statusMessage = "插件数据云同步完成") }
            } else {
                _uiState.update { it.copy(errorMessage = pull.exceptionOrNull()?.message ?: "云同步需要登录") }
            }
            markBusy(appId, false)
        }
    }

    fun restoreFlagship() {
        scope.launch {
            client.pluginsEnsureFlagship(force = true)
                .onSuccess {
                    refresh()
                    _uiState.update { it.copy(statusMessage = "已恢复内置「全球法布施」旗舰应用") }
                }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun connectApp(appId: String, config: JSONObject? = null) {
        scope.launch {
            markBusy(appId, true)
            client.marketplaceConnectApp(appId, config)
                .onSuccess { conn ->
                    _uiState.update { st ->
                        st.copy(
                            marketplaceConnections = st.marketplaceConnections.filterNot { it.appId == conn.appId } + conn,
                            statusMessage = "已连接 ${conn.name}",
                        )
                    }
                }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
            markBusy(appId, false)
        }
    }

    fun disconnectApp(connectionId: String) {
        scope.launch {
            client.marketplaceDisconnectApp(connectionId)
                .onSuccess {
                    _uiState.update { st ->
                        st.copy(
                            marketplaceConnections = st.marketplaceConnections.filterNot { it.connectionId == connectionId },
                            statusMessage = "已断开连接",
                        )
                    }
                }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun probeConnection(appId: String) {
        scope.launch {
            markBusy(appId, true)
            client.marketplaceProbeConnection(appId)
                .onSuccess { status -> _uiState.update { it.copy(statusMessage = "连接检测成功: $status") } }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message ?: "连接检测失败") } }
            markBusy(appId, false)
        }
    }

    fun deleteMcpServer(serverId: String) {
        scope.launch {
            client.marketplaceDeleteMcp(serverId)
                .onSuccess {
                    _uiState.update { st ->
                        st.copy(
                            marketplaceConnections = st.marketplaceConnections.filterNot { it.connectionId == serverId },
                            statusMessage = "已移除 MCP 服务",
                        )
                    }
                }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun startOAuth(appId: String) {
        scope.launch {
            client.marketplaceStartOAuth(appId)
                .onSuccess { oauth -> _uiState.update { it.copy(pendingOAuthUrl = oauth.authorizeUrl) } }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun clearPendingOAuthUrl() {
        _uiState.update { it.copy(pendingOAuthUrl = null) }
    }

    fun installAgent(agentId: String) {
        scope.launch {
            markBusy(agentId, true)
            client.marketplaceInstallAgent(agentId)
                .onSuccess { _uiState.update { it.copy(statusMessage = "已安装助手，可在「消息」中开始对话") } }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
            markBusy(agentId, false)
        }
    }

    fun upsertShortcut(
        name: String,
        url: String,
        iconEmoji: String = "🌐",
        category: String = "web",
        shortcutId: String? = null,
        onSaved: () -> Unit = {},
    ) {
        val cleanName = name.trim()
        val rawUrl = url.trim()
        if (cleanName.isBlank() || rawUrl.isBlank()) {
            _uiState.update { it.copy(errorMessage = "请输入名称与网址") }
            return
        }
        val normalizedUrl = if (
            rawUrl.startsWith("https://", ignoreCase = true) ||
            rawUrl.startsWith("http://", ignoreCase = true)
        ) {
            rawUrl
        } else {
            "https://$rawUrl"
        }
        if (!normalizedUrl.startsWith("https://", ignoreCase = true) &&
            !normalizedUrl.startsWith("http://", ignoreCase = true)
        ) {
            _uiState.update { it.copy(errorMessage = "仅支持 http:// 或 https:// 网址") }
            return
        }
        val resolvedId = shortcutId?.takeIf { it.isNotBlank() } ?: "web-${System.currentTimeMillis()}"
        val cleanIcon = iconEmoji.trim().ifBlank { "🌐" }
        val cleanCategory = category.trim().ifBlank { "web" }
        scope.launch {
            markBusy(resolvedId, true)
            client.pluginsShortcutUpsert(
                shortcutId = resolvedId,
                name = cleanName,
                url = normalizedUrl,
                iconEmoji = cleanIcon,
                category = cleanCategory,
            ).onSuccess { saved ->
                _uiState.update { st ->
                    val exists = st.shortcuts.any { it.shortcutId == saved.shortcutId }
                    val next = if (exists) {
                        st.shortcuts.map { if (it.shortcutId == saved.shortcutId) saved else it }
                    } else {
                        listOf(saved) + st.shortcuts
                    }
                    st.copy(
                        shortcuts = next,
                        statusMessage = "已保存网页快捷方式「${saved.name}」",
                    )
                }
                onSaved()
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "保存快捷方式失败（请先登录账号）") }
            }
            markBusy(resolvedId, false)
        }
    }

    fun deleteShortcut(shortcutId: String) {
        scope.launch {
            markBusy(shortcutId, true)
            client.pluginsShortcutDelete(shortcutId)
                .onSuccess {
                    _uiState.update { st ->
                        st.copy(
                            shortcuts = st.shortcuts.filterNot { it.shortcutId == shortcutId },
                            statusMessage = "已删除网页快捷方式",
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "删除快捷方式失败") }
                }
            markBusy(shortcutId, false)
        }
    }

    fun installSkill(skillId: String, botId: Long? = null) {
        scope.launch {
            markBusy(skillId, true)
            client.marketplaceInstallSkill(skillId, botId)
                .onSuccess { _uiState.update { it.copy(statusMessage = "已安装技能 $skillId") } }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
            markBusy(skillId, false)
        }
    }

    fun clearNotices() {
        _uiState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    private fun markBusy(id: String, busy: Boolean) {
        _uiState.update { st ->
            st.copy(busyIds = if (busy) st.busyIds + id else st.busyIds - id)
        }
    }
}

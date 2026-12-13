package com.ombhrum.fabushi.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ombhrum.fabushi.ui.plugins.InstalledPluginCard
import com.ombhrum.fabushi.ui.plugins.MarketplaceHubCard
import com.ombhrum.fabushi.ui.plugins.PluginArchivePreflightDialog
import com.ombhrum.fabushi.ui.plugins.copyArchiveToCache
import com.ombhrum.fabushi.viewmodel.PluginsViewModel

private enum class SettingsPluginTab(val label: String) {
    PLUGINS("插件"),
    APPS("应用"),
    AGENTS("助手"),
    MCP("MCP"),
    SKILLS("技能"),
}

/**
 * Desktop v2.56.0 Settings -> Integrations -> Plugins 5-tab lifecycle manager.
 * Provides full enable/disable, A/B rollback, cloud storage sync, uninstall, flagship restore,
 * local `.zip`/`.tar.gz`/`.fapp` import, and MCP connection probe/delete.
 */
@Composable
internal fun SettingsPluginsScreen(
    pluginsViewModel: PluginsViewModel,
    onBack: () -> Unit,
    onOpenPlugin: (String) -> Unit,
    onOpenBotChat: (String) -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val state by pluginsViewModel.uiState.collectAsState()
    val context = LocalContext.current
    var activeTab by remember { mutableStateOf(SettingsPluginTab.PLUGINS) }

    val archivePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            copyArchiveToCache(context, uri)
                .onSuccess { (file, name) -> pluginsViewModel.inspectLocalArchive(file.absolutePath, name) }
                .onFailure { err -> onShowMessage("读取插件包失败: ${err.message}") }
        }
    }

    LaunchedEffect(Unit) { pluginsViewModel.refresh() }
    LaunchedEffect(state.statusMessage, state.errorMessage) {
        val msg = state.statusMessage ?: state.errorMessage
        if (msg != null) {
            onShowMessage(msg)
            pluginsViewModel.clearNotices()
        }
    }

    SettingsSubPageScaffold(
        title = "插件与扩展管理",
        onBack = onBack,
        actions = {
            IconButton(onClick = { archivePicker.launch(arrayOf("*/*")) }) {
                Icon(Icons.Rounded.UploadFile, contentDescription = "导入本地插件包")
            }
            IconButton(onClick = { pluginsViewModel.refresh() }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
            }
        },
    ) {
        if (state.isLoading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsPluginTab.entries.forEach { tab ->
                FilterChip(
                    selected = activeTab == tab,
                    onClick = { activeTab = tab },
                    label = { Text(tab.label) },
                )
            }
        }

        when (activeTab) {
            SettingsPluginTab.PLUGINS -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { archivePicker.launch(arrayOf("*/*")) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("导入 .zip / .tar.gz / .fapp") }
                    OutlinedButton(
                        onClick = pluginsViewModel::restoreFlagship,
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("恢复全球法布施") }
                }

                if (state.installedPlugins.isEmpty()) {
                    Text(
                        text = "当前暂无已安装插件，点击上方按钮可导入桌面端标准插件包。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    state.installedPlugins.forEach { plugin ->
                        InstalledPluginCard(
                            plugin = plugin,
                            busy = plugin.appId in state.busyIds,
                            onOpen = { onOpenPlugin(plugin.appId) },
                            onToggleEnabled = { pluginsViewModel.setPluginEnabled(plugin.appId, it) },
                            onRollback = if (plugin.hasRollback) ({ pluginsViewModel.rollbackPlugin(plugin.appId) }) else null,
                            onSync = { pluginsViewModel.syncPluginStorage(plugin.appId) },
                            onUninstall = { pluginsViewModel.uninstallPlugin(plugin.appId) },
                        )
                    }
                }
            }

            SettingsPluginTab.APPS -> {
                val hostedApps = state.installedPlugins.filter {
                    it.distributionKind.equals("hostedUrl", ignoreCase = true) ||
                        it.distributionKind.equals("hosted_url", ignoreCase = true)
                }
                if (hostedApps.isEmpty() && state.marketplaceBundle.apps.isEmpty()) {
                    Text("暂无已安装的托管应用或外部应用连接。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                hostedApps.forEach { plugin ->
                    InstalledPluginCard(
                        plugin = plugin,
                        busy = plugin.appId in state.busyIds,
                        onOpen = { onOpenPlugin(plugin.appId) },
                        onToggleEnabled = { pluginsViewModel.setPluginEnabled(plugin.appId, it) },
                        onUninstall = { pluginsViewModel.uninstallPlugin(plugin.appId) },
                    )
                }
                state.marketplaceBundle.apps.forEach { item ->
                    val conn = state.marketplaceConnections.firstOrNull { it.appId == item.id }
                    MarketplaceHubCard(
                        item = item,
                        isConnected = conn != null || item.connected,
                        busy = item.id in state.busyIds,
                        primaryLabel = "连接",
                        onPrimary = {
                            if (item.authType.equals("oauth", ignoreCase = true)) pluginsViewModel.startOAuth(item.id)
                            else pluginsViewModel.connectApp(item.id)
                        },
                        onSecondary = conn?.let { { pluginsViewModel.disconnectApp(it.connectionId) } },
                        secondaryLabel = "断开",
                    )
                }
            }

            SettingsPluginTab.AGENTS -> {
                if (state.marketplaceBundle.agents.isEmpty()) {
                    Text("暂无可管理的市场助手模板。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                state.marketplaceBundle.agents.forEach { item ->
                    MarketplaceHubCard(
                        item = item,
                        isConnected = item.connected,
                        busy = item.id in state.busyIds,
                        primaryLabel = "安装助手",
                        onPrimary = { pluginsViewModel.installAgent(item.id) },
                        onSecondary = { onOpenBotChat(item.slug.ifBlank { item.id }) },
                        secondaryLabel = "打开对话",
                    )
                }
            }

            SettingsPluginTab.MCP -> {
                SettingsGroupCard(title = "已连接 MCP 服务 (${state.marketplaceConnections.size})") {
                    if (state.marketplaceConnections.isEmpty()) {
                        Text(
                            text = "暂无已连接的 MCP 服务器。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp),
                        )
                    } else {
                        state.marketplaceConnections.forEachIndexed { idx, conn ->
                            if (idx > 0) SettingsDivider()
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(conn.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                    Text("${conn.appId} · ${conn.status}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = { pluginsViewModel.probeConnection(conn.appId) }) {
                                    Text("探测")
                                }
                                TextButton(onClick = { pluginsViewModel.deleteMcpServer(conn.connectionId) }) {
                                    Text("删除", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }

            SettingsPluginTab.SKILLS -> {
                if (state.marketplaceBundle.skills.isEmpty()) {
                    Text("暂无市场技能扩展。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                state.marketplaceBundle.skills.forEach { item ->
                    MarketplaceHubCard(
                        item = item,
                        isConnected = item.connected,
                        busy = item.id in state.busyIds,
                        primaryLabel = "安装技能",
                        onPrimary = { pluginsViewModel.installSkill(item.id) },
                    )
                }
            }
        }
    }

    state.archivePreview?.let { preview ->
        PluginArchivePreflightDialog(
            preview = preview,
            onDismiss = pluginsViewModel::dismissArchivePreview,
            onConfirm = { pluginsViewModel.confirmInstallArchive(approvedDiff = true) },
        )
    }
}

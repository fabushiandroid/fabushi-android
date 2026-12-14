package com.ombhrum.fabushi.ui.plugins

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ombhrum.fabushi.model.*
import com.ombhrum.fabushi.ui.settings.openExternalUrl
import com.ombhrum.fabushi.ui.theme.LocalFabushiColors
import com.ombhrum.fabushi.viewmodel.PluginsHubTab
import com.ombhrum.fabushi.viewmodel.PluginsViewModel
import com.ombhrum.fabushi.viewmodel.isHostedUrlDistribution
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Desktop v2.64.0 Codex-style Plugins Hub (`插件` / `应用` / `助手` / `技能`).
 * Supports importing Desktop `.zip`/`.tar.gz`/`.tgz`/`.tar`/`.fapp` packages via Android SAF
 * with Preflight Security & Permission Diff Gate, running `.fapp` plugins offline & online,
 * launching `HostedUrl` Web Apps (e.g. 梵音宝典), managing Personal Web Shortcuts,
 * jumping straight to a plugin's 刷一刷 slide, and browsing MCP connectors / agents / skills.
 */
@Composable
fun PluginsHubScreen(
    viewModel: PluginsViewModel,
    onOpenPlugin: (appId: String) -> Unit,
    onOpenSwipeTab: () -> Unit,
    onOpenSwipeItem: (appId: String) -> Unit = { onOpenSwipeTab() },
    onOpenHostedUrl: (title: String, url: String) -> Unit = { _, _ -> },
    onOpenHostedCatalogItem: (PluginCatalogItem) -> Unit = { item ->
        item.hostedLaunchUrl?.let { onOpenHostedUrl(item.name, it) }
    },
    onOpenManagePlugins: () -> Unit,
    onOpenBotChat: (String) -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val ext = LocalFabushiColors.current
    val context = LocalContext.current

    var configuringConnector by remember { mutableStateOf<MarketplaceItem?>(null) }
    var showAddShortcutDialog by remember { mutableStateOf(false) }
    var editingShortcut by remember { mutableStateOf<PersonalWebShortcut?>(null) }
    var deletingShortcut by remember { mutableStateOf<PersonalWebShortcut?>(null) }

    val archivePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            copyArchiveToCache(context, uri)
                .onSuccess { (file, displayName) ->
                    viewModel.inspectLocalArchive(file.absolutePath, displayName)
                }
                .onFailure { err ->
                    onShowMessage("读取插件包失败: ${err.message}")
                }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refresh()
    }
    LaunchedEffect(state.statusMessage, state.errorMessage) {
        val msg = state.statusMessage ?: state.errorMessage
        if (msg != null) {
            onShowMessage(msg)
            viewModel.clearNotices()
        }
    }
    LaunchedEffect(state.pendingOAuthUrl) {
        val url = state.pendingOAuthUrl?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        openExternalUrl(context, url, onShowMessage)
        viewModel.clearPendingOAuthUrl()
    }

    val query = state.searchQuery.trim().lowercase()
    val hasFlagship = state.installedPlugins.any { it.isFlagship || it.appId == "com.fabushi.global-dharma" }
    val connectionByAppId = remember(state.marketplaceConnections) {
        state.marketplaceConnections.associateBy { it.appId }
    }

    val installedHostedApps = state.installedHostedApps
    val catalogHostedApps = state.catalogHostedApps
    val installedFappPlugins = remember(state.installedPlugins) {
        state.installedPlugins.filterNot { isHostedUrlDistribution(it.distributionKind, it.hostedLaunchUrl) }
    }
    val totalAppsTabCount = installedHostedApps.size +
        catalogHostedApps.size +
        state.shortcuts.size +
        state.marketplaceBundle.apps.size

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ext.groupedBackground)
            .statusBarsPadding(),
    ) {
        // Header Bar
        Surface(color = ext.cardSurface, tonalElevation = 0.dp) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "插件",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (state.selectedTab == PluginsHubTab.APPS) {
                            FilledTonalButton(
                                onClick = {
                                    editingShortcut = null
                                    showAddShortcutDialog = true
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("添加网页", style = MaterialTheme.typography.labelMedium)
                            }
                        } else {
                            FilledTonalButton(
                                onClick = { archivePicker.launch(arrayOf("*/*")) },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("导入包", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        IconButton(onClick = onOpenManagePlugins) {
                            Icon(Icons.Rounded.Tune, contentDescription = "管理插件", tint = ext.accent)
                        }
                        IconButton(onClick = { viewModel.refresh() }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = ext.accent)
                        }
                    }
                }

                // Search bar
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = viewModel::updateSearchQuery,
                    placeholder = { Text("搜索插件、3D 作品、Web 应用、连接器或技能…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = ext.secondaryText) },
                    trailingIcon = if (state.searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                Icon(Icons.Rounded.Close, contentDescription = "清除")
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                )

                // 4 Segmented Tabs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = state.selectedTab == PluginsHubTab.PLUGINS,
                        onClick = { viewModel.selectTab(PluginsHubTab.PLUGINS) },
                        label = { Text("插件 (${installedFappPlugins.size})") },
                    )
                    FilterChip(
                        selected = state.selectedTab == PluginsHubTab.APPS,
                        onClick = { viewModel.selectTab(PluginsHubTab.APPS) },
                        label = { Text("应用 ($totalAppsTabCount)") },
                    )
                    FilterChip(
                        selected = state.selectedTab == PluginsHubTab.AGENTS,
                        onClick = { viewModel.selectTab(PluginsHubTab.AGENTS) },
                        label = { Text("助手 (${state.marketplaceBundle.agents.size})") },
                    )
                    FilterChip(
                        selected = state.selectedTab == PluginsHubTab.SKILLS,
                        onClick = { viewModel.selectTab(PluginsHubTab.SKILLS) },
                        label = { Text("技能 (${state.marketplaceBundle.skills.size})") },
                    )
                }

                if (state.isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                HorizontalDivider(color = ext.divider)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (state.selectedTab) {
                PluginsHubTab.PLUGINS -> {
                    if (!hasFlagship) {
                        item(key = "restore-flagship") {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = ext.botBadgeBg,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("全球法布施 · 内置旗舰插件", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                        Text("支持 3D 离线渲染与机器人应用入口", style = MaterialTheme.typography.bodySmall, color = ext.secondaryText)
                                    }
                                    Button(onClick = viewModel::restoreFlagship, shape = RoundedCornerShape(10.dp)) {
                                        Text("恢复安装")
                                    }
                                }
                            }
                        }
                    }

                    val filteredInstalled = installedFappPlugins.filter { p ->
                        query.isEmpty() ||
                            p.name.lowercase().contains(query) ||
                            p.description.lowercase().contains(query) ||
                            p.appId.lowercase().contains(query)
                    }

                    if (filteredInstalled.isNotEmpty()) {
                        item(key = "hdr-installed") {
                            Text("已安装 (${filteredInstalled.size})", style = MaterialTheme.typography.labelLarge, color = ext.secondaryText)
                        }
                        items(filteredInstalled, key = { "inst-${it.appId}" }) { plugin ->
                            InstalledPluginCard(
                                plugin = plugin,
                                busy = plugin.appId in state.busyIds,
                                onOpen = { onOpenPlugin(plugin.appId) },
                                onSwipe = if (plugin.swipeFeedEligible) ({ onOpenSwipeItem(plugin.appId) }) else null,
                                onToggleEnabled = { viewModel.setPluginEnabled(plugin.appId, it) },
                                onRollback = if (plugin.hasRollback) ({ viewModel.rollbackPlugin(plugin.appId) }) else null,
                                onUninstall = { viewModel.uninstallPlugin(plugin.appId) },
                            )
                        }
                    }

                    val installedIds = state.installedPlugins.map { it.appId }.toSet()
                    val filteredCatalog = state.pluginCatalog.filter { c ->
                        c.appId !in installedIds &&
                            !isHostedUrlDistribution(c.distributionKind, c.hostedLaunchUrl) && (
                            query.isEmpty() ||
                                c.name.lowercase().contains(query) ||
                                c.description.lowercase().contains(query) ||
                                c.slug.lowercase().contains(query)
                            )
                    }
                    if (filteredCatalog.isNotEmpty()) {
                        item(key = "hdr-catalog") {
                            Text("插件商店 (${filteredCatalog.size})", style = MaterialTheme.typography.labelLarge, color = ext.secondaryText)
                        }
                        items(filteredCatalog, key = { "cat-${it.appId}" }) { item ->
                            CatalogPluginCard(
                                item = item,
                                busy = item.appId in state.busyIds,
                                onSwipe = if (item.swipeFeedEligible) ({ onOpenSwipeItem(item.appId) }) else null,
                                onInstall = {
                                    viewModel.installFromCatalog(item) { installed ->
                                        if (installed.hasUi) onOpenPlugin(installed.appId)
                                    }
                                },
                            )
                        }
                    }

                    if (filteredInstalled.isEmpty() && filteredCatalog.isEmpty()) {
                        item(key = "empty-plugins") {
                            EmptyHubCard(
                                title = "未找到匹配的插件",
                                subtitle = "支持直接导入桌面端标准 .zip / .tar.gz / .tgz / .fapp 插件包。",
                                actionLabel = "导入本地插件包",
                                onAction = { archivePicker.launch(arrayOf("*/*")) },
                            )
                        }
                    }
                }

                PluginsHubTab.APPS -> {
                    val filteredInstalledHosted = installedHostedApps.filter { p ->
                        query.isEmpty() ||
                            p.name.lowercase().contains(query) ||
                            p.description.lowercase().contains(query) ||
                            p.appId.lowercase().contains(query) ||
                            (p.hostedLaunchUrl?.lowercase()?.contains(query) == true)
                    }
                    val filteredCatalogHosted = catalogHostedApps.filter { c ->
                        query.isEmpty() ||
                            c.name.lowercase().contains(query) ||
                            c.description.lowercase().contains(query) ||
                            c.slug.lowercase().contains(query) ||
                            (c.hostedLaunchUrl?.lowercase()?.contains(query) == true)
                    }
                    val filteredShortcuts = state.shortcuts.filter { s ->
                        query.isEmpty() ||
                            s.name.lowercase().contains(query) ||
                            s.url.lowercase().contains(query) ||
                            s.category.lowercase().contains(query)
                    }
                    val filteredConnectors = state.marketplaceBundle.apps.filter { m ->
                        query.isEmpty() ||
                            m.name.lowercase().contains(query) ||
                            m.description.lowercase().contains(query)
                    }

                    // Quick Add Web App / Shortcut Action Banner (Desktop `添加 ∨` parity)
                    item(key = "add-web-shortcut-banner") {
                        Surface(
                            onClick = {
                                editingShortcut = null
                                showAddShortcutDialog = true
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = ext.botBadgeBg,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(ext.accent.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.AddLink, contentDescription = null, tint = ext.accent)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "添加在线 Web 应用 / 快捷方式",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = "将任意 HTTPS 网页保存为隔离运行的桌面级 Web 应用",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ext.secondaryText,
                                    )
                                }
                                Icon(Icons.Rounded.Add, contentDescription = null, tint = ext.accent)
                            }
                        }
                    }

                    // 1. HostedUrl Web Apps (Installed + Catalog, e.g. 梵音宝典)
                    if (filteredInstalledHosted.isNotEmpty() || filteredCatalogHosted.isNotEmpty()) {
                        item(key = "hdr-hosted-apps") {
                            Text(
                                text = "在线 Web 应用 (${filteredInstalledHosted.size + filteredCatalogHosted.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = ext.secondaryText,
                            )
                        }
                        items(filteredInstalledHosted, key = { "hosted-inst-${it.appId}" }) { plugin ->
                            InstalledPluginCard(
                                plugin = plugin,
                                busy = plugin.appId in state.busyIds,
                                onOpen = {
                                    val launchUrl = plugin.hostedLaunchUrl
                                    if (plugin.appId.isNotBlank()) {
                                        onOpenPlugin(plugin.appId)
                                    } else if (!launchUrl.isNullOrBlank()) {
                                        onOpenHostedUrl(plugin.name, launchUrl)
                                    }
                                },
                                onSwipe = if (plugin.swipeFeedEligible && plugin.appId.isNotBlank()) {
                                    { onOpenSwipeItem(plugin.appId) }
                                } else null,
                                onToggleEnabled = { viewModel.setPluginEnabled(plugin.appId, it) },
                                onUninstall = { viewModel.uninstallPlugin(plugin.appId) },
                            )
                        }
                        items(filteredCatalogHosted, key = { "hosted-cat-${it.appId}" }) { item ->
                            CatalogHostedWebAppCard(
                                item = item,
                                busy = item.appId in state.busyIds,
                                onOpen = { onOpenHostedCatalogItem(item) },
                                onInstall = {
                                    viewModel.installFromCatalog(item) { installed ->
                                        if (installed.appId.isNotBlank()) {
                                            onOpenPlugin(installed.appId)
                                        } else {
                                            onOpenHostedCatalogItem(item)
                                        }
                                    }
                                },
                            )
                        }
                    }

                    // 2. Personal Web Shortcuts (plugins.shortcutsList / Upsert / Delete)
                    if (filteredShortcuts.isNotEmpty()) {
                        item(key = "hdr-shortcuts") {
                            Text(
                                text = "我的网页快捷方式 (${filteredShortcuts.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = ext.secondaryText,
                            )
                        }
                        items(filteredShortcuts, key = { "sc-${it.shortcutId}" }) { shortcut ->
                            PersonalWebShortcutCard(
                                shortcut = shortcut,
                                busy = shortcut.shortcutId in state.busyIds,
                                onOpen = { onOpenHostedUrl(shortcut.name, shortcut.url) },
                                onEdit = {
                                    editingShortcut = shortcut
                                    showAddShortcutDialog = true
                                },
                                onDelete = { deletingShortcut = shortcut },
                            )
                        }
                    }

                    // 3. MCP Connectors & OAuth External Apps
                    if (filteredConnectors.isNotEmpty()) {
                        item(key = "hdr-mcp-apps") {
                            Text(
                                text = "MCP 连接器与外部服务 (${filteredConnectors.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = ext.secondaryText,
                            )
                        }
                        items(filteredConnectors, key = { "app-${it.id}" }) { item ->
                            val conn = connectionByAppId[item.id]
                            MarketplaceHubCard(
                                item = item,
                                isConnected = item.connected || conn != null,
                                busy = item.id in state.busyIds,
                                primaryLabel = when {
                                    item.authType.equals("oauth", ignoreCase = true) -> "OAuth 授权"
                                    else -> "连接"
                                },
                                onPrimary = {
                                    when {
                                        item.authType.equals("oauth", ignoreCase = true) -> viewModel.startOAuth(item.id)
                                        item.authType.equals("api_key", ignoreCase = true) ||
                                            item.authType.equals("token", ignoreCase = true) -> configuringConnector = item
                                        else -> viewModel.connectApp(item.id)
                                    }
                                },
                                onSecondary = conn?.let { { viewModel.disconnectApp(it.connectionId) } },
                                secondaryLabel = "断开",
                            )
                        }
                    }

                    if (filteredInstalledHosted.isEmpty() &&
                        filteredCatalogHosted.isEmpty() &&
                        filteredShortcuts.isEmpty() &&
                        filteredConnectors.isEmpty()
                    ) {
                        item(key = "empty-apps") {
                            EmptyHubCard(
                                title = "暂无匹配的在线应用或连接器",
                                subtitle = "点击上方「添加在线 Web 应用 / 快捷方式」即可收藏任意网址，或刷新同步云端目录。",
                                actionLabel = "添加网页快捷方式",
                                onAction = {
                                    editingShortcut = null
                                    showAddShortcutDialog = true
                                },
                            )
                        }
                    }
                }

                PluginsHubTab.AGENTS -> {
                    val agents = state.marketplaceBundle.agents.filter { m ->
                        query.isEmpty() || m.name.lowercase().contains(query) || m.description.lowercase().contains(query)
                    }
                    if (agents.isEmpty()) {
                        item(key = "empty-agents") {
                            EmptyHubCard("暂无助手模板", "刷新后查看 Fabushi 官方与社区 AI 助手。")
                        }
                    } else {
                        items(agents, key = { "agent-${it.id}" }) { item ->
                            MarketplaceHubCard(
                                item = item,
                                isConnected = item.connected,
                                busy = item.id in state.busyIds,
                                primaryLabel = "安装助手",
                                onPrimary = { viewModel.installAgent(item.id) },
                                onSecondary = { onOpenBotChat(item.slug.ifBlank { item.id }) },
                                secondaryLabel = "对话",
                            )
                        }
                    }
                }

                PluginsHubTab.SKILLS -> {
                    val skills = state.marketplaceBundle.skills.filter { m ->
                        query.isEmpty() || m.name.lowercase().contains(query) || m.description.lowercase().contains(query)
                    }
                    if (skills.isEmpty()) {
                        item(key = "empty-skills") {
                            EmptyHubCard("暂无技能扩展", "刷新后查看可安装到机器人的技能包。")
                        }
                    } else {
                        items(skills, key = { "skill-${it.id}" }) { item ->
                            MarketplaceHubCard(
                                item = item,
                                isConnected = item.connected,
                                busy = item.id in state.busyIds,
                                primaryLabel = "安装技能",
                                onPrimary = { viewModel.installSkill(item.id) },
                            )
                        }
                    }
                }
            }
        }
    }

    // Desktop Permission Diff & Preflight Confirmation Dialog
    state.archivePreview?.let { preview ->
        PluginArchivePreflightDialog(
            preview = preview,
            onDismiss = viewModel::dismissArchivePreview,
            onConfirm = { viewModel.confirmInstallArchive(approvedDiff = true) },
        )
    }

    // Add / Edit Personal Web Shortcut Dialog
    if (showAddShortcutDialog) {
        AddWebShortcutDialog(
            editing = editingShortcut,
            onDismiss = {
                showAddShortcutDialog = false
                editingShortcut = null
            },
            onSave = { name, url, iconEmoji, category ->
                viewModel.upsertShortcut(
                    name = name,
                    url = url,
                    iconEmoji = iconEmoji,
                    category = category,
                    shortcutId = editingShortcut?.shortcutId,
                ) {
                    showAddShortcutDialog = false
                    editingShortcut = null
                }
            },
        )
    }

    // Delete Personal Web Shortcut Confirmation
    deletingShortcut?.let { shortcut ->
        AlertDialog(
            onDismissRequest = { deletingShortcut = null },
            title = { Text("删除快捷方式") },
            text = { Text("确认删除网页快捷方式「${shortcut.name}」吗？") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteShortcut(shortcut.shortcutId)
                    deletingShortcut = null
                }) { Text("删除", color = ext.dangerRed) }
            },
            dismissButton = { TextButton(onClick = { deletingShortcut = null }) { Text("取消") } },
        )
    }

    // API Key / Token Connector Dialog
    configuringConnector?.let { item ->
        var secret by remember(item.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { configuringConnector = null },
            title = { Text("连接 ${item.name}") },
            text = {
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text("API Key / Token") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = secret.isNotBlank(),
                    onClick = {
                        viewModel.connectApp(item.id, JSONObject().put("api_key", secret.trim()))
                        configuringConnector = null
                    },
                ) { Text("连接") }
            },
            dismissButton = { TextButton(onClick = { configuringConnector = null }) { Text("取消") } },
        )
    }
}

@Composable
internal fun InstalledPluginCard(
    plugin: InstalledPlugin,
    busy: Boolean,
    onOpen: () -> Unit,
    onSwipe: (() -> Unit)? = null,
    onToggleEnabled: (Boolean) -> Unit,
    onRollback: (() -> Unit)? = null,
    onSync: (() -> Unit)? = null,
    onUninstall: () -> Unit,
) {
    val ext = LocalFabushiColors.current
    val isHosted = isHostedUrlDistribution(plugin.distributionKind, plugin.hostedLaunchUrl)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ext.cardSurface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PluginCoverThumbnail(
                    coverUrl = plugin.coverUrl,
                    fallbackLabel = if (isHosted) "🌐" else plugin.name.take(1).uppercase(),
                    accentColor = if (isHosted) Color(0xFF0A84FF) else ext.accent,
                    modifier = Modifier.size(48.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = plugin.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        PluginBadge(trustTierLabel(plugin.trustTier), ext.botBadgeBg, ext.botBadgeText)
                        if (isHosted) {
                            PluginBadge("Web 应用", Color(0xFF0A84FF).copy(alpha = 0.14f), Color(0xFF0A84FF))
                        }
                        if (plugin.isFlagship) {
                            PluginBadge("旗舰", ext.accent.copy(alpha = 0.16f), ext.accent)
                        }
                    }
                    val subtitle = if (isHosted && !plugin.hostedLaunchUrl.isNullOrBlank()) {
                        "${extractHost(plugin.hostedLaunchUrl)} · v${plugin.version}"
                    } else {
                        "${plugin.appId} · v${plugin.version}"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = ext.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(
                    checked = plugin.enabled,
                    enabled = !busy && plugin.appId.isNotBlank(),
                    onCheckedChange = onToggleEnabled,
                )
            }

            if (plugin.description.isNotBlank()) {
                Text(
                    text = plugin.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Feature & Security badges
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!plugin.enabled) PluginBadge("已停用", ext.divider, ext.secondaryText)
                if (plugin.swipeFeedEligible && !isHosted) PluginBadge("3D / 刷一刷", ext.accent.copy(alpha = 0.12f), ext.accent)
                if (plugin.sourceProtected) PluginBadge("源码保护", Color(0xFF5856D6).copy(alpha = 0.14f), Color(0xFF5856D6))
                if (plugin.paid) PluginBadge(plugin.priceSummary ?: "付费", ext.warningOrange.copy(alpha = 0.16f), ext.warningOrange)
                if (plugin.slashCommands.isNotEmpty()) PluginBadge("${plugin.slashCommands.size} 条命令", ext.divider, ext.secondaryText)
                if (plugin.aiToolNames.isNotEmpty()) PluginBadge("${plugin.aiToolNames.size} 个工具", ext.divider, ext.secondaryText)
                if (!plugin.quarantineReason.isNullOrBlank()) {
                    PluginBadge("已隔离 (${plugin.crashCount})", ext.dangerRed.copy(alpha = 0.15f), ext.dangerRed)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (plugin.hasUi || isHosted) {
                    Button(
                        onClick = onOpen,
                        enabled = plugin.enabled && !busy,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(
                            imageVector = if (isHosted) Icons.AutoMirrored.Rounded.OpenInNew else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("打开")
                    }
                }
                if (onSwipe != null && plugin.enabled) {
                    FilledTonalButton(onClick = onSwipe, shape = RoundedCornerShape(10.dp)) {
                        Icon(Icons.Rounded.Explore, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("刷一刷")
                    }
                }
                if (onRollback != null) {
                    OutlinedButton(onClick = onRollback, enabled = !busy, shape = RoundedCornerShape(10.dp)) {
                        Text("回滚 ${plugin.previousVersion.orEmpty()}")
                    }
                }
                if (onSync != null) {
                    OutlinedButton(onClick = onSync, enabled = !busy, shape = RoundedCornerShape(10.dp)) {
                        Text("云同步")
                    }
                }
                TextButton(onClick = onUninstall, enabled = !busy) {
                    Text("卸载", color = ext.dangerRed)
                }
            }
        }
    }
}

@Composable
private fun CatalogPluginCard(
    item: PluginCatalogItem,
    busy: Boolean,
    onSwipe: (() -> Unit)? = null,
    onInstall: () -> Unit,
) {
    val ext = LocalFabushiColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ext.cardSurface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PluginCoverThumbnail(
                    coverUrl = item.coverUrl,
                    fallbackLabel = item.iconEmoji?.takeIf { it.isNotBlank() } ?: item.name.take(1).uppercase(),
                    accentColor = ext.accent,
                    modifier = Modifier.size(60.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (item.domainVerified) {
                            Icon(Icons.Rounded.Verified, contentDescription = "域名已认证", tint = ext.accent, modifier = Modifier.size(15.dp))
                        }
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PluginBadge(trustTierLabel(item.trustTier), ext.botBadgeBg, ext.botBadgeText)
                        item.reviewScore?.takeIf { it > 0 }?.let { score ->
                            PluginBadge("★ $score", Color(0xFFFF9500).copy(alpha = 0.16f), Color(0xFFD97706))
                        }
                        if (item.swipeFeedEligible) {
                            PluginBadge("互动 / 3D", ext.accent.copy(alpha = 0.12f), ext.accent)
                        }
                        if (item.sourceProtected) {
                            PluginBadge("源码保护", Color(0xFF5856D6).copy(alpha = 0.14f), Color(0xFF5856D6))
                        }
                    }
                    Text(
                        text = listOfNotNull(
                            "v${item.version}",
                            item.publisherName?.takeIf { it.isNotBlank() },
                            if (item.installCount > 0) "${item.installCount} 次安装" else null,
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = ext.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (item.description.isNotBlank()) {
                Text(
                    text = item.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(onClick = onInstall, enabled = !busy, shape = RoundedCornerShape(10.dp)) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    } else {
                        Text(if (item.paid) item.priceSummary ?: "获取" else "安装")
                    }
                }
                if (onSwipe != null) {
                    FilledTonalButton(onClick = onSwipe, shape = RoundedCornerShape(10.dp)) {
                        Icon(Icons.Rounded.Explore, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("刷一刷")
                    }
                }
            }
        }
    }
}

@Composable
internal fun CatalogHostedWebAppCard(
    item: PluginCatalogItem,
    busy: Boolean,
    onOpen: () -> Unit,
    onInstall: () -> Unit,
) {
    val ext = LocalFabushiColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ext.cardSurface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PluginCoverThumbnail(
                    coverUrl = item.coverUrl,
                    fallbackLabel = item.iconEmoji?.takeIf { it.isNotBlank() } ?: "🌐",
                    accentColor = Color(0xFF0A84FF),
                    modifier = Modifier.size(56.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (item.domainVerified) {
                            Icon(Icons.Rounded.Verified, contentDescription = "域名已认证", tint = ext.accent, modifier = Modifier.size(15.dp))
                        }
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        PluginBadge("Web 应用", Color(0xFF0A84FF).copy(alpha = 0.14f), Color(0xFF0A84FF))
                        PluginBadge(trustTierLabel(item.trustTier), ext.botBadgeBg, ext.botBadgeText)
                        item.reviewScore?.takeIf { it > 0 }?.let { score ->
                            PluginBadge("★ $score", Color(0xFFFF9500).copy(alpha = 0.16f), Color(0xFFD97706))
                        }
                    }
                    Text(
                        text = listOfNotNull(
                            item.hostedLaunchUrl?.let(::extractHost)?.takeIf { it.isNotBlank() },
                            item.publisherName?.takeIf { it.isNotBlank() },
                        ).joinToString(" · ").ifBlank { item.appId },
                        style = MaterialTheme.typography.labelSmall,
                        color = ext.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (item.description.isNotBlank()) {
                Text(
                    text = item.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onOpen, enabled = !busy, shape = RoundedCornerShape(10.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("打开")
                }
                OutlinedButton(onClick = onInstall, enabled = !busy, shape = RoundedCornerShape(10.dp)) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                    } else {
                        Text("添加到已装")
                    }
                }
            }
        }
    }
}

@Composable
internal fun PersonalWebShortcutCard(
    shortcut: PersonalWebShortcut,
    busy: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val ext = LocalFabushiColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ext.cardSurface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(ext.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = shortcut.iconEmoji.ifBlank { "🌐" },
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = shortcut.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    PluginBadge("快捷方式", ext.accent.copy(alpha = 0.12f), ext.accent)
                }
                Text(
                    text = extractHost(shortcut.url).ifBlank { shortcut.url },
                    style = MaterialTheme.typography.labelSmall,
                    color = ext.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FilledTonalButton(
                onClick = onOpen,
                enabled = !busy,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text("打开")
            }
            IconButton(onClick = onEdit, enabled = !busy, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Edit, contentDescription = "编辑", tint = ext.secondaryText, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onDelete, enabled = !busy, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = ext.dangerRed, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
internal fun AddWebShortcutDialog(
    editing: PersonalWebShortcut? = null,
    onDismiss: () -> Unit,
    onSave: (name: String, url: String, iconEmoji: String, category: String) -> Unit,
) {
    var name by remember(editing) { mutableStateOf(editing?.name.orEmpty()) }
    var url by remember(editing) { mutableStateOf(editing?.url.orEmpty()) }
    var iconEmoji by remember(editing) { mutableStateOf(editing?.iconEmoji?.ifBlank { "🌐" } ?: "🌐") }
    var category by remember(editing) { mutableStateOf(editing?.category?.ifBlank { "web" } ?: "web") }

    val emojiPresets = listOf("🌐", "📖", "🪷", "🎮", "🛠", "🎵", "📰", "💼")
    val categoryPresets = listOf("web" to "网页", "study" to "阅读", "tools" to "工具", "games" to "娱乐")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (editing == null) "添加在线 Web 应用 / 快捷方式" else "编辑网页快捷方式",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称") },
                    placeholder = { Text("例如：梵音宝典") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("网址 (HTTPS)") },
                    placeholder = { Text("https://sarvakosa.com/") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("图标（可选）", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        emojiPresets.forEach { emoji ->
                            FilterChip(
                                selected = iconEmoji == emoji,
                                onClick = { iconEmoji = emoji },
                                label = { Text(emoji) },
                            )
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("分类", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        categoryPresets.forEach { (wire, label) ->
                            FilterChip(
                                selected = category == wire,
                                onClick = { category = wire },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank() && url.isNotBlank(),
                onClick = { onSave(name.trim(), url.trim(), iconEmoji.trim().ifBlank { "🌐" }, category) },
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
internal fun MarketplaceHubCard(
    item: MarketplaceItem,
    isConnected: Boolean,
    busy: Boolean,
    primaryLabel: String,
    onPrimary: () -> Unit,
    onSecondary: (() -> Unit)? = null,
    secondaryLabel: String? = null,
) {
    val ext = LocalFabushiColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ext.cardSurface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (item.verified) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = "已验证", tint = ext.accent, modifier = Modifier.size(16.dp))
                }
            }
            val desc = item.tagline.ifBlank { item.description }
            if (desc.isNotBlank()) {
                Text(desc, style = MaterialTheme.typography.bodySmall, color = ext.secondaryText, maxLines = 2)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isConnected) {
                    FilledTonalButton(onClick = onPrimary, enabled = !busy, shape = RoundedCornerShape(10.dp)) {
                        Text(primaryLabel)
                    }
                }
                if (onSecondary != null && !secondaryLabel.isNullOrBlank()) {
                    OutlinedButton(onClick = onSecondary, enabled = !busy, shape = RoundedCornerShape(10.dp)) {
                        Text(secondaryLabel)
                    }
                }
            }
        }
    }
}

@Composable
internal fun PluginArchivePreflightDialog(
    preview: PluginArchivePreview,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val ext = LocalFabushiColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (preview.isUpgrade) "升级插件：${preview.name}" else "安装插件：${preview.name}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${preview.appId} · ${if (preview.isUpgrade && !preview.previousVersion.isNullOrBlank()) "v${preview.previousVersion} → v${preview.version}" else "v${preview.version}"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.secondaryText,
                )
                Text(
                    text = "格式: ${preview.sourceFormat.uppercase()} · 类型: ${preview.packageKind} · 信任级别: ${trustTierLabel(preview.trustTier)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = ext.secondaryText,
                )
                if (preview.description.isNotBlank()) {
                    Text(preview.description, style = MaterialTheme.typography.bodySmall)
                }
                if (preview.skillsCount + preview.mcpCount + preview.automationsCount > 0) {
                    Text(
                        text = "包含组件：技能 ${preview.skillsCount} · MCP ${preview.mcpCount} · 自动化 ${preview.automationsCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ext.accent,
                    )
                }
                if (preview.addedCapabilities.isNotEmpty()) {
                    Text("新增权限（需要确认）：", style = MaterialTheme.typography.labelMedium, color = ext.warningOrange, fontWeight = FontWeight.SemiBold)
                    Text(preview.addedCapabilities.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = ext.warningOrange)
                }
                if (preview.requestedCapabilities.isNotEmpty()) {
                    Text("申请权限：${preview.requestedCapabilities.joinToString(", ")}", style = MaterialTheme.typography.bodySmall, color = ext.secondaryText)
                }
                if (preview.warnings.isNotEmpty()) {
                    preview.warnings.forEach { w ->
                        Text("⚠ $w", style = MaterialTheme.typography.bodySmall, color = ext.warningOrange)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text(if (preview.requiresPermissionApproval) "授权并安装" else "确认安装")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun PluginCoverThumbnail(
    coverUrl: String?,
    fallbackLabel: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    val bitmap by produceState<Bitmap?>(
        initialValue = PluginCoverCache.get(coverUrl),
        key1 = coverUrl,
    ) {
        value = PluginCoverCache.load(coverUrl)
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        accentColor.copy(alpha = 0.22f),
                        accentColor.copy(alpha = 0.08f),
                    ),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap!!.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = fallbackLabel.ifBlank { "❖" },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = accentColor,
            )
        }
    }
}

private object PluginCoverCache {
    private val httpClient = OkHttpClient()
    private val cache = object : LruCache<String, Bitmap>(12 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun get(url: String?): Bitmap? = url?.takeIf { it.isNotBlank() }?.let { cache.get(it) }

    suspend fun load(url: String?): Bitmap? = withContext(Dispatchers.IO) {
        val clean = url?.trim()?.takeIf {
            it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
        } ?: return@withContext null
        cache.get(clean)?.let { return@withContext it }
        runCatching {
            val req = Request.Builder().url(clean).build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val bytes = resp.body.bytes()
                if (bytes.isEmpty() || bytes.size > 4 * 1024 * 1024) return@use null
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                var sample = 1
                var w = opts.outWidth
                var h = opts.outHeight
                while (w > 256 && h > 256) {
                    w /= 2
                    h /= 2
                    sample *= 2
                }
                BitmapFactory.decodeByteArray(
                    bytes,
                    0,
                    bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = sample.coerceAtLeast(1) },
                )?.also { cache.put(clean, it) }
            }
        }.getOrNull()
    }
}

private fun extractHost(url: String): String = runCatching {
    Uri.parse(url).host.orEmpty().removePrefix("www.")
}.getOrDefault("")

@Composable
private fun EmptyHubCard(
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val ext = LocalFabushiColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ext.cardSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = ext.secondaryText)
            if (actionLabel != null && onAction != null) {
                Button(onClick = onAction, shape = RoundedCornerShape(10.dp)) { Text(actionLabel) }
            }
        }
    }
}

@Composable
internal fun PluginBadge(text: String, bg: Color, fg: Color) {
    Surface(shape = RoundedCornerShape(6.dp), color = bg) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

internal fun trustTierLabel(tier: String): String = when (tier.lowercase()) {
    "official", "first_party", "builtin" -> "官方"
    "verified" -> "已验证"
    "local" -> "本地"
    else -> "社区"
}

internal fun copyArchiveToCache(context: Context, uri: Uri): Result<Pair<File, String>> = runCatching {
    var displayName = "plugin-${System.currentTimeMillis()}.zip"
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) {
                cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
            }
        }
    }
    val dir = File(context.cacheDir, "plugin-imports").apply { mkdirs() }
    val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
    val dest = File(dir, "${System.currentTimeMillis()}_$safeName")
    context.contentResolver.openInputStream(uri)?.use { input ->
        dest.outputStream().use { output -> input.copyTo(output) }
    } ?: error("无法打开所选文件流")
    dest to displayName
}

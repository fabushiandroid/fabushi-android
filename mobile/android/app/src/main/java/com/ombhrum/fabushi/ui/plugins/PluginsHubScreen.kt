package com.ombhrum.fabushi.ui.plugins

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import java.io.File
import org.json.JSONObject

/**
 * Desktop v2.56.0 Codex-style Plugins Hub (`插件` / `应用` / `助手` / `技能`).
 * Supports importing Desktop `.zip`/`.tar.gz`/`.tgz`/`.tar`/`.fapp` packages via Android SAF
 * with Preflight Security & Permission Diff Gate, running plugins offline & online, and browsing
 * the unified Marketplace Catalog.
 */
@Composable
fun PluginsHubScreen(
    viewModel: PluginsViewModel,
    onOpenPlugin: (appId: String) -> Unit,
    onOpenSwipeTab: () -> Unit,
    onOpenManagePlugins: () -> Unit,
    onOpenBotChat: (String) -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val ext = LocalFabushiColors.current
    val context = LocalContext.current

    var configuringConnector by remember { mutableStateOf<MarketplaceItem?>(null) }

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
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        FilledTonalButton(
                            onClick = { archivePicker.launch(arrayOf("*/*")) },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("导入包", style = MaterialTheme.typography.labelMedium)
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
                    placeholder = { Text("搜索插件、3D 作品、连接器、助手或技能…") },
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
                        label = { Text("插件 (${state.installedPlugins.size})") },
                    )
                    FilterChip(
                        selected = state.selectedTab == PluginsHubTab.APPS,
                        onClick = { viewModel.selectTab(PluginsHubTab.APPS) },
                        label = { Text("应用 (${state.marketplaceBundle.apps.size})") },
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

                    val filteredInstalled = state.installedPlugins.filter { p ->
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
                                onSwipe = if (plugin.swipeFeedEligible) onOpenSwipeTab else null,
                                onToggleEnabled = { viewModel.setPluginEnabled(plugin.appId, it) },
                                onRollback = if (plugin.hasRollback) ({ viewModel.rollbackPlugin(plugin.appId) }) else null,
                                onUninstall = { viewModel.uninstallPlugin(plugin.appId) },
                            )
                        }
                    }

                    val installedIds = state.installedPlugins.map { it.appId }.toSet()
                    val filteredCatalog = state.pluginCatalog.filter { c ->
                        c.appId !in installedIds && (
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
                    val apps = state.marketplaceBundle.apps.filter { m ->
                        query.isEmpty() || m.name.lowercase().contains(query) || m.description.lowercase().contains(query)
                    }
                    if (apps.isEmpty()) {
                        item(key = "empty-apps") {
                            EmptyHubCard("暂无可用连接器", "刷新或登录后可同步云端 MCP 与外部应用目录。")
                        }
                    } else {
                        items(apps, key = { "app-${it.id}" }) { item ->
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
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = plugin.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        PluginBadge(trustTierLabel(plugin.trustTier), ext.botBadgeBg, ext.botBadgeText)
                        if (plugin.isFlagship) {
                            PluginBadge("旗舰", ext.accent.copy(alpha = 0.16f), ext.accent)
                        }
                    }
                    Text(
                        text = "${plugin.appId} · v${plugin.version}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ext.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(
                    checked = plugin.enabled,
                    enabled = !busy,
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
                if (plugin.swipeFeedEligible) PluginBadge("3D / 刷一刷", ext.accent.copy(alpha = 0.12f), ext.accent)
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
                if (plugin.hasUi) {
                    Button(
                        onClick = onOpen,
                        enabled = plugin.enabled && !busy,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("打开")
                    }
                }
                if (onSwipe != null && plugin.enabled) {
                    FilledTonalButton(onClick = onSwipe, shape = RoundedCornerShape(10.dp)) {
                        Text("刷一刷体验")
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
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(item.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        PluginBadge(trustTierLabel(item.trustTier), ext.botBadgeBg, ext.botBadgeText)
                        if (item.sourceProtected) PluginBadge("源码保护", Color(0xFF5856D6).copy(alpha = 0.14f), Color(0xFF5856D6))
                    }
                    Text(
                        text = listOfNotNull(
                            "v${item.version}",
                            item.publisherName?.takeIf { it.isNotBlank() },
                            if (item.installCount > 0) "${item.installCount} 次安装" else null,
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = ext.secondaryText,
                    )
                }
                Button(onClick = onInstall, enabled = !busy, shape = RoundedCornerShape(10.dp)) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    } else {
                        Text(if (item.paid) item.priceSummary ?: "获取" else "安装")
                    }
                }
            }
            if (item.description.isNotBlank()) {
                Text(item.description, style = MaterialTheme.typography.bodySmall, color = ext.secondaryText, maxLines = 2)
            }
        }
    }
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

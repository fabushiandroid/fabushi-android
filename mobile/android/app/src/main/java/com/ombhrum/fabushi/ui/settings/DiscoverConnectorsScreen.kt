package com.ombhrum.fabushi.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ombhrum.fabushi.model.MarketplaceItem
import com.ombhrum.fabushi.model.SettingsSection
import com.ombhrum.fabushi.viewmodel.SettingsViewModel
import java.util.Locale
import kotlinx.coroutines.delay
import org.json.JSONObject

@Composable
internal fun DiscoverConnectorsScreen(
    settingsViewModel: SettingsViewModel,
    onBack: () -> Unit,
    onOpenBotChat: (String) -> Unit,
    onCreateBotClick: () -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val state by settingsViewModel.uiState.collectAsState()
    val context = LocalContext.current

    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var configuringItem by remember { mutableStateOf<MarketplaceItem?>(null) }

    LaunchedEffect(state.pendingOAuthUrl) {
        val url = state.pendingOAuthUrl?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        openExternalUrl(context, url, onShowMessage)
        settingsViewModel.clearPendingOAuthUrl()
    }

    LaunchedEffect(query, selectedCategory) {
        delay(250L)
        settingsViewModel.searchMarketplace(query = query.trim(), category = selectedCategory)
    }

    val connectionByAppId = remember(state.marketplaceConnections) {
        state.marketplaceConnections.associateBy { it.appId }
    }

    SettingsSubPageScaffold(
        title = "发现与连接器",
        onBack = onBack,
        actions = {
            IconButton(onClick = { settingsViewModel.refreshSection(SettingsSection.DISCOVER_CONNECTORS) }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "刷新目录")
            }
        },
    ) {
        if (state.isLoading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        // 1. Create Bot Hero CTA
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Star,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "创建专属 AI 机器人",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Text(
                    text = "用一句话描述需求即可生成云端隔离机器人，支持绑定定时任务、本机手机控制与外部 MCP 连接器。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f),
                )
                Button(
                    onClick = onCreateBotClick,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("创建机器人")
                }
            }
        }

        // 2. Active MCP Connections
        SettingsGroupCard(title = "已连接的集成 (${state.marketplaceConnections.size})") {
            if (state.marketplaceConnections.isEmpty()) {
                Text(
                    text = "暂未连接外部 MCP 服务，可在下方市场中一键授权连接。",
                    style = MaterialTheme.typography.bodyMedium,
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
                        IconBadge(Icons.Rounded.Build, Color(0xFF34C759))
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(conn.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                text = "${conn.appId} · ${conn.status}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            onClick = { settingsViewModel.probeMarketplaceConnection(conn.appId) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("探测")
                        }
                        TextButton(
                            onClick = { settingsViewModel.disconnectMarketplaceApp(conn.connectionId) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("断开", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }

        // 3. Marketplace Search & Filter
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索 MCP 连接器、机器人或技能…") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Clear, contentDescription = "清除搜索")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val categories = listOf(
                    null to "全部",
                    "apps" to "MCP 连接器",
                    "agents" to "助手模板",
                    "skills" to "技能扩展",
                )
                categories.forEach { (cat, label) ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(label) },
                    )
                }
            }
        }

        // 4. Marketplace Catalog Results
        SettingsGroupCard(title = "发现市场 (${state.marketplaceCatalog.size})") {
            if (state.marketplaceCatalog.isEmpty()) {
                Text(
                    text = if (query.isBlank()) "暂无可用目录项，请点击右上角刷新。" else "未找到匹配「$query」的集成或技能。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(14.dp),
                )
            } else {
                state.marketplaceCatalog.forEachIndexed { idx, item ->
                    if (idx > 0) SettingsDivider()
                    val existingConn = connectionByAppId[item.id]
                    val isConnected = item.connected || existingConn != null
                    MarketplaceCatalogRow(
                        item = item,
                        isConnected = isConnected,
                        onConnect = {
                            when {
                                item.category.equals("agents", ignoreCase = true) || item.kind.equals("agent", ignoreCase = true) ->
                                    settingsViewModel.installMarketplaceAgent(item.id)
                                item.category.equals("skills", ignoreCase = true) || item.kind.equals("skill", ignoreCase = true) ->
                                    settingsViewModel.installMarketplaceSkill(item.id)
                                item.authType.equals("oauth", ignoreCase = true) ->
                                    settingsViewModel.startMarketplaceOAuth(item.id)
                                item.authType.equals("api_key", ignoreCase = true) ||
                                    item.authType.equals("token", ignoreCase = true) ->
                                    configuringItem = item
                                else ->
                                    settingsViewModel.connectMarketplaceApp(item.id)
                            }
                        },
                        onDisconnect = {
                            existingConn?.let { settingsViewModel.disconnectMarketplaceApp(it.connectionId) }
                        },
                        onOpenBot = { onOpenBotChat(item.slug.ifBlank { item.id }) },
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }

    configuringItem?.let { item ->
        var secret by remember(item.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { configuringItem = null },
            title = { Text("连接 ${item.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("请输入该连接器所需的访问密钥（API Key / Token）。", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = secret,
                        onValueChange = { secret = it },
                        label = { Text("API Key / Token") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = secret.isNotBlank(),
                    onClick = {
                        settingsViewModel.connectMarketplaceApp(
                            appId = item.id,
                            config = JSONObject().put("api_key", secret.trim()),
                        )
                        configuringItem = null
                    },
                ) { Text("连接") }
            },
            dismissButton = { TextButton(onClick = { configuringItem = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun MarketplaceCatalogRow(
    item: MarketplaceItem,
    isConnected: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenBot: () -> Unit,
) {
    val isAgent = item.category.equals("agents", ignoreCase = true)
    val isSkill = item.category.equals("skills", ignoreCase = true)
    val isOAuth = item.authType.equals("oauth", ignoreCase = true)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.verified) {
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "已验证",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    text = categoryLabel(item.category),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }

        if (item.description.isNotBlank()) {
            Text(
                text = item.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (isConnected) {
                if (isAgent) {
                    Button(
                        onClick = onOpenBot,
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("打开对话") }
                }
                OutlinedButton(
                    onClick = onDisconnect,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(10.dp),
                ) { Text("断开连接", color = MaterialTheme.colorScheme.error) }
            } else {
                FilledTonalButton(
                    onClick = onConnect,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        when {
                            isOAuth -> "OAuth 授权"
                            isAgent -> "安装助手"
                            isSkill -> "安装技能"
                            else -> "连接"
                        },
                    )
                }
                if (isAgent) {
                    OutlinedButton(
                        onClick = onOpenBot,
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("对话") }
                }
            }
        }
    }
}

private fun categoryLabel(category: String): String = when (category.lowercase(Locale.ROOT)) {
    "agents", "agent", "bots" -> "助手"
    "skills", "skill" -> "技能"
    else -> "连接器"
}

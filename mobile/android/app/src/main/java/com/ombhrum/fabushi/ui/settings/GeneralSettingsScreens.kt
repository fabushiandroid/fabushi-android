package com.ombhrum.fabushi.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ombhrum.fabushi.model.AccountRecord
import com.ombhrum.fabushi.model.AuthUiState
import com.ombhrum.fabushi.model.ProxyConfig
import com.ombhrum.fabushi.viewmodel.SettingsUiState

@Composable
internal fun ProfileAccountsSubPage(
    authState: AuthUiState,
    state: SettingsUiState,
    onBack: () -> Unit,
    onSaveProfile: (String, String, String, String) -> Unit,
    onSwitchAccount: (String) -> Unit,
    onRemoveAccount: (String) -> Unit,
    onAddAccountLogin: (String, String, String?) -> Unit,
) {
    val profile = state.profile ?: authState.activeUser
    var firstName by remember(profile) { mutableStateOf(profile?.firstName.orEmpty()) }
    var lastName by remember(profile) { mutableStateOf(profile?.lastName.orEmpty()) }
    var username by remember(profile) { mutableStateOf(profile?.username.orEmpty()) }
    var bio by remember(profile) { mutableStateOf(profile?.bio.orEmpty()) }
    var showAddDialog by remember { mutableStateOf(false) }

    SettingsSubPageScaffold(title = "个人资料与账号", onBack = onBack) {
        SettingsGroupCard(title = "编辑资料") {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(firstName, { firstName = it }, label = { Text("名") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(lastName, { lastName = it }, label = { Text("姓") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(username, { username = it }, label = { Text("用户名") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(bio, { bio = it }, label = { Text("简介") }, minLines = 2, maxLines = 3, modifier = Modifier.fillMaxWidth())
                Button(
                    onClick = { onSaveProfile(firstName, lastName, username, bio) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("保存个人资料")
                }
            }
        }
        SettingsGroupCard(title = "多账号管理 (${authState.accounts.size})") {
            AccountSwitcherContent(
                accounts = authState.accounts,
                onSwitch = onSwitchAccount,
                onRemove = onRemoveAccount,
                onAddClick = { showAddDialog = true },
                inCard = true,
            )
        }
    }

    if (showAddDialog) {
        AddAccountDialog(
            onDismiss = { showAddDialog = false },
            onSubmit = { u, p, code -> showAddDialog = false; onAddAccountLogin(u, p, code) },
        )
    }
}

@Composable
internal fun AccountSwitcherContent(
    accounts: List<AccountRecord>,
    onSwitch: (String) -> Unit,
    onRemove: (String) -> Unit,
    onAddClick: () -> Unit,
    inCard: Boolean = false,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(if (inCard) 0.dp else 16.dp)) {
        if (!inCard) {
            Text("切换账号", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 10.dp))
        }
        accounts.forEachIndexed { idx, acc ->
            if (idx > 0) SettingsDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable(enabled = !acc.isActive) { onSwitch(acc.accountId) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.AccountCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(acc.displayName.ifBlank { acc.username }, style = MaterialTheme.typography.bodyLarge, fontWeight = if (acc.isActive) FontWeight.SemiBold else FontWeight.Normal)
                    Text("@${acc.username} · ${acc.serverUrl}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (acc.isActive) {
                    Icon(Icons.Rounded.Check, contentDescription = "当前账号", tint = MaterialTheme.colorScheme.primary)
                } else {
                    IconButton(onClick = { onRemove(acc.accountId) }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "移除账号", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (accounts.isNotEmpty()) SettingsDivider()
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onAddClick).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Text("登录并添加其他账号", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
        }
        if (!inCard) Spacer(Modifier.height(16.dp))
    }
}

@Composable
internal fun AddAccountDialog(
    onDismiss: () -> Unit,
    onSubmit: (username: String, password: String, twoFaCode: String?) -> Unit,
) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var twoFa by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加账号") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(username, { username = it }, label = { Text("用户名") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(password, { password = it }, label = { Text("密码") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(twoFa, { twoFa = it }, label = { Text("两步验证码（可选）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(
                enabled = username.isNotBlank() && password.isNotBlank(),
                onClick = { onSubmit(username.trim(), password, twoFa.trim().takeIf { it.isNotBlank() }) },
            ) { Text("登录") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun AppearanceLanguageSubPage(
    state: SettingsUiState,
    onBack: () -> Unit,
    onThemeChange: (String) -> Unit,
    onLanguageChange: (String) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val isEnglish = state.preferences.language.startsWith("en", ignoreCase = true)
    SettingsSubPageScaffold(title = "外观与语言", onBack = onBack) {
        SettingsGroupCard(title = "主题外观") {
            listOf("system" to "跟随系统", "light" to "浅色模式", "dark" to "深色模式").forEachIndexed { idx, (wire, label) ->
                if (idx > 0) SettingsDivider()
                SettingsRadioRow(label = label, selected = state.preferences.themeMode.equals(wire, ignoreCase = true)) { onThemeChange(wire) }
            }
        }
        SettingsGroupCard(
            title = "应用语言",
            footer = if (isEnglish) {
                "Language preference is saved to the kernel, applied to Android per-app locale (API 33+) & WebView Accept-Language headers, and passed to plugins. Native Android shell labels currently default to Simplified Chinese."
            } else {
                "语言偏好已保存至内核并同步应用到系统应用语言（Android 13+）、WebView 请求头与插件上下文；原生菜单文案当前默认以简体中文展示。"
            },
        ) {
            listOf(
                "zh-CN" to ("简体中文" to "中文内核偏好与插件上下文"),
                "en" to ("English" to "Syncs English locale for plugins, WebView & kernel"),
            ).forEachIndexed { idx, (wire, meta) ->
                if (idx > 0) SettingsDivider()
                SettingsRadioRow(
                    label = meta.first,
                    subtitle = meta.second,
                    selected = state.preferences.language.equals(wire, ignoreCase = true),
                ) {
                    applyAppLocalePreference(context, wire)
                    onLanguageChange(wire)
                }
            }
        }
    }
}

private fun applyAppLocalePreference(context: android.content.Context, languageTag: String) {
    runCatching {
        val locale = java.util.Locale.forLanguageTag(languageTag)
        java.util.Locale.setDefault(locale)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            val manager = context.getSystemService(android.app.LocaleManager::class.java)
            manager?.applicationLocales = android.os.LocaleList.forLanguageTags(languageTag)
        }
    }
}

@Composable
internal fun PrivacySecuritySubPage(
    authState: AuthUiState,
    state: SettingsUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSetPasscode: (String?, String?) -> Unit,
    onRequestVaultSync: () -> Unit,
    onRevokeSession: (String) -> Unit,
    onRevokeOthers: () -> Unit,
    onUnblockUser: (Long) -> Unit,
) {
    var showPasscodeDialog by remember { mutableStateOf(false) }

    SettingsSubPageScaffold(
        title = "隐私与安全",
        onBack = onBack,
        actions = { IconButton(onClick = onRefresh) { Icon(Icons.Rounded.Refresh, contentDescription = "刷新") } },
    ) {
        SettingsGroupCard(title = "应用锁与密钥保险箱") {
            SettingsNavRow(
                icon = Icons.Rounded.Lock,
                iconTint = Color(0xFF34C759),
                title = if (authState.passcodeEnabled) "修改或关闭应用锁" else "设置应用锁密码",
                trailingValue = if (authState.passcodeEnabled) "已开启" else "未开启",
                onClick = { showPasscodeDialog = true },
            )
            SettingsDivider()
            val vault = state.vaultStatus
            val vaultSummary = if (vault?.initialized == true) "已初始化 (${vault.kdfAlgorithm.ifBlank { "Split-Key V2" }})" else "等待初始化或同步"
            SettingsNavRow(
                icon = Icons.Rounded.Refresh,
                iconTint = Color(0xFF007AFF),
                title = "Split-Key 保险箱同步",
                subtitle = vaultSummary,
                trailingValue = "发起同步",
                onClick = onRequestVaultSync,
            )
        }

        SettingsGroupCard(title = "活跃设备会话 (${state.sessions.size})") {
            if (state.sessions.isEmpty()) {
                Text("暂无其他活跃会话", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(14.dp))
            } else {
                state.sessions.forEachIndexed { idx, session ->
                    if (idx > 0) SettingsDivider()
                    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = session.deviceName + if (session.isCurrent) "（当前设备）" else "",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (session.isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            Text(
                                text = listOf(session.platform, session.ipAddress).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "已认证会话" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!session.isCurrent) {
                            TextButton(onClick = { onRevokeSession(session.sessionId) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("注销", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                if (state.sessions.any { !it.isCurrent }) {
                    SettingsDivider()
                    TextButton(onClick = onRevokeOthers, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text("注销其他全部设备", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }

        SettingsGroupCard(title = "黑名单 (${state.blockedUsers.size})") {
            if (state.blockedUsers.isEmpty()) {
                Text("暂无已屏蔽用户", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(14.dp))
            } else {
                state.blockedUsers.forEachIndexed { idx, user ->
                    if (idx > 0) SettingsDivider()
                    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Person, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(10.dp))
                        Text(user.displayName.ifBlank { "@${user.username}" }, modifier = Modifier.weight(1f))
                        TextButton(onClick = { onUnblockUser(user.userId) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("解除") }
                    }
                }
            }
        }
    }

    if (showPasscodeDialog) {
        var currentCode by remember { mutableStateOf("") }
        var newCode by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPasscodeDialog = false },
            title = { Text(if (authState.passcodeEnabled) "更新应用锁" else "设置应用锁") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (authState.passcodeEnabled) {
                        OutlinedTextField(currentCode, { currentCode = it }, label = { Text("当前密码") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    OutlinedTextField(newCode, { newCode = it }, label = { Text("新密码（留空可关闭）") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showPasscodeDialog = false
                    onSetPasscode(newCode.takeIf { it.isNotBlank() }, currentCode.takeIf { it.isNotBlank() })
                }) { Text(if (newCode.isBlank() && authState.passcodeEnabled) "关闭应用锁" else "保存") }
            },
            dismissButton = { TextButton(onClick = { showPasscodeDialog = false }) { Text("取消") } },
        )
    }
}

@Composable
internal fun NotificationsStorageSubPage(
    authState: AuthUiState,
    state: SettingsUiState,
    onBack: () -> Unit,
    onNotificationsChange: (Boolean) -> Unit,
    onKeepAwakeChange: (Boolean) -> Unit,
    onClearCache: () -> Unit,
    onSetEndpoint: (String) -> Unit,
    onUpdateProxy: (ProxyConfig?) -> Unit,
) {
    var serverUrl by remember(authState.serverUrl) { mutableStateOf(authState.serverUrl) }
    val curProxy = state.preferences.proxy
    var proxyType by remember(curProxy) { mutableStateOf(curProxy?.type ?: "direct") }
    var proxyHost by remember(curProxy) { mutableStateOf(curProxy?.host.orEmpty()) }
    var proxyPort by remember(curProxy) { mutableStateOf(curProxy?.port?.takeIf { it > 0 }?.toString().orEmpty()) }

    SettingsSubPageScaffold(title = "通知与存储", onBack = onBack) {
        SettingsGroupCard(title = "消息通知与运行") {
            SettingsToggleRow(
                icon = Icons.Rounded.Notifications,
                iconTint = Color(0xFFFF9500),
                title = "启用新消息通知",
                subtitle = "接收人类联系人、机器人及任务审批提醒",
                checked = state.preferences.notificationsEnabled,
                onCheckedChange = onNotificationsChange,
            )
            SettingsDivider()
            SettingsToggleRow(
                icon = Icons.Rounded.Lock,
                iconTint = Color(0xFF0A84FF),
                title = "锁屏保持应用运行",
                subtitle = "运行 3D 插件、刷一刷或实时会话时保持唤醒（对齐桌面端）",
                checked = state.preferences.keepAwakeWhenLocked,
                onCheckedChange = onKeepAwakeChange,
            )
        }
        SettingsGroupCard(title = "本地存储与缓存") {
            val stats = state.storageStats
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("总占用：${formatBytes(stats?.totalBytes ?: 0L)}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "数据库 ${formatBytes(stats?.dbBytes ?: 0L)} · 插件包 ${formatBytes(stats?.appsBytes ?: 0L)} · 媒体缓存 ${formatBytes(stats?.mediaCacheBytes ?: 0L)} · 已缓存 ${stats?.cachedChats ?: 0} 个会话",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = onClearCache, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp)) {
                    Text("一键清理缓存")
                }
            }
        }
        SettingsGroupCard(title = "服务器与代理") {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(serverUrl, { serverUrl = it }, label = { Text("服务器地址") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { onSetEndpoint(serverUrl) }, modifier = Modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(10.dp)) {
                        Text("保存并测试")
                    }
                    authState.serverReachable?.let { ok ->
                        Text(
                            text = if (ok) "连接正常 ${authState.serverVersion.orEmpty()}" else "无法连接",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        )
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Text("网络代理", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("direct" to "直连", "http" to "HTTP", "socks5" to "SOCKS5").forEach { (wire, label) ->
                        FilterChip(selected = proxyType == wire, onClick = { proxyType = wire }, label = { Text(label) })
                    }
                }
                if (proxyType != "direct") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(proxyHost, { proxyHost = it }, label = { Text("主机") }, singleLine = true, modifier = Modifier.weight(2f))
                        OutlinedTextField(proxyPort, { proxyPort = it }, label = { Text("端口") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                }
                OutlinedButton(
                    onClick = {
                        if (proxyType == "direct") onUpdateProxy(null)
                        else onUpdateProxy(ProxyConfig(type = proxyType, host = proxyHost.trim(), port = proxyPort.toIntOrNull() ?: 1080))
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) { Text("应用代理设置") }
            }
        }
    }
}

package com.ombhrum.fabushi.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.browser.customtabs.CustomTabsIntent
import com.ombhrum.fabushi.AndroidUpdatePhase
import com.ombhrum.fabushi.AndroidUpdateUiState
import com.ombhrum.fabushi.AndroidUpdateViewModel
import com.ombhrum.fabushi.model.AuthUiState
import com.ombhrum.fabushi.model.SettingsSection
import com.ombhrum.fabushi.ui.tasks.TasksScreen
import com.ombhrum.fabushi.viewmodel.AppViewModel
import com.ombhrum.fabushi.viewmodel.PluginsViewModel
import com.ombhrum.fabushi.viewmodel.SettingsUiState
import com.ombhrum.fabushi.viewmodel.SettingsViewModel
import com.ombhrum.fabushi.viewmodel.TasksViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    appViewModel: AppViewModel,
    settingsViewModel: SettingsViewModel,
    pluginsViewModel: PluginsViewModel,
    tasksViewModel: TasksViewModel,
    updateViewModel: AndroidUpdateViewModel,
    onOpenPlugin: (String) -> Unit,
    onOpenBotChat: (String) -> Unit,
    onCreateBotClick: () -> Unit,
) {
    val authState by appViewModel.uiState.collectAsState()
    val state by settingsViewModel.uiState.collectAsState()
    val pluginsState by pluginsViewModel.uiState.collectAsState()
    val updateState by updateViewModel.state.collectAsState()
    val phoneEnabled by appViewModel.phoneControl.enabled.collectAsState()
    val driverStatus by appViewModel.phoneControl.driverStatus.collectAsState()
    val pendingPhoneApprovals by appViewModel.phoneControl.pendingApprovals.collectAsState()

    LaunchedEffect(Unit) { settingsViewModel.refreshOverview() }
    LaunchedEffect(state.statusMessage, state.errorMessage) {
        state.statusMessage?.let { appViewModel.showToast(it); settingsViewModel.clearNotices() }
        state.errorMessage?.let { appViewModel.showToast(it); settingsViewModel.clearNotices() }
    }

    val backToOverview = { settingsViewModel.selectSection(SettingsSection.OVERVIEW) }
    BackHandler(enabled = state.activeSection != SettingsSection.OVERVIEW, onBack = backToOverview)

    when (state.activeSection) {
        SettingsSection.OVERVIEW -> SettingsOverviewContent(
            authState = authState,
            state = state,
            installedPluginCount = pluginsState.installedPlugins.size,
            updateState = updateState,
            phoneEnabled = phoneEnabled,
            phoneReady = driverStatus.accessibilityEnabled && driverStatus.serviceConnected,
            pendingPhoneCount = pendingPhoneApprovals.size,
            onSelectSection = settingsViewModel::selectSection,
            onRequestAuth = { appViewModel.openAuthModal("登录 Fabushi 同步消息、插件与云端机器人") },
            onSwitchAccount = appViewModel::switchAccount,
            onRemoveAccount = appViewModel::removeAccount,
            onAddAccountLogin = { u, p, code -> appViewModel.login(u, p, code) },
            onCheckOrInstallUpdate = { handleUpdateAction(updateState, updateViewModel, appViewModel::showToast) },
            onLogout = appViewModel::logout,
        )
        SettingsSection.PROFILE_ACCOUNTS -> ProfileAccountsSubPage(
            authState = authState,
            state = state,
            onBack = backToOverview,
            onSaveProfile = settingsViewModel::updateProfile,
            onSwitchAccount = appViewModel::switchAccount,
            onRemoveAccount = appViewModel::removeAccount,
            onAddAccountLogin = { u, p, code -> appViewModel.login(u, p, code) },
        )
        SettingsSection.APPEARANCE_LANGUAGE -> AppearanceLanguageSubPage(
            state = state,
            onBack = backToOverview,
            onThemeChange = settingsViewModel::updateThemeMode,
            onLanguageChange = settingsViewModel::updateLanguage,
        )
        SettingsSection.PRIVACY_SECURITY -> PrivacySecuritySubPage(
            authState = authState,
            state = state,
            onBack = backToOverview,
            onRefresh = { settingsViewModel.refreshSection(SettingsSection.PRIVACY_SECURITY) },
            onSetPasscode = appViewModel::setPasscode,
            onRequestVaultSync = settingsViewModel::requestVaultDeviceSync,
            onRevokeSession = settingsViewModel::revokeSession,
            onRevokeOthers = settingsViewModel::revokeOtherSessions,
            onUnblockUser = settingsViewModel::unblockUser,
        )
        SettingsSection.NOTIFICATIONS_STORAGE -> NotificationsStorageSubPage(
            authState = authState,
            state = state,
            onBack = backToOverview,
            onNotificationsChange = settingsViewModel::updateNotifications,
            onKeepAwakeChange = settingsViewModel::updateKeepAwakeWhenLocked,
            onClearCache = { settingsViewModel.clearCache(includeMedia = true) },
            onSetEndpoint = appViewModel::setEndpoint,
            onUpdateProxy = settingsViewModel::updateProxy,
        )
        SettingsSection.AI_PROVIDERS_BILLING -> AiBillingScreen(
            settingsViewModel = settingsViewModel,
            onBack = backToOverview,
            onShowMessage = appViewModel::showToast,
        )
        SettingsSection.PHONE_CONTROL -> PhoneControlSettingsScreen(
            appViewModel = appViewModel,
            settingsViewModel = settingsViewModel,
            onBack = backToOverview,
        )
        SettingsSection.PLUGINS_MANAGER -> SettingsPluginsScreen(
            pluginsViewModel = pluginsViewModel,
            onBack = backToOverview,
            onOpenPlugin = onOpenPlugin,
            onLaunchHostedUrl = { title, url, appId, allowedNavOrigins, canonicalOrigin, attributionText, bridgeMode ->
                appViewModel.launchHostedWebApp(
                    title = title,
                    url = url,
                    appId = appId,
                    allowedNavOrigins = allowedNavOrigins,
                    canonicalOrigin = canonicalOrigin,
                    attributionText = attributionText,
                    bridgeMode = bridgeMode,
                )
            },
            onOpenBotChat = onOpenBotChat,
            onShowMessage = appViewModel::showToast,
        )
        SettingsSection.SCHEDULED_TASKS -> TasksScreen(
            viewModel = tasksViewModel,
            isAuthenticated = authState.isAuthenticated,
            onRequestAuth = { appViewModel.openAuthModal("登录后管理定时任务与自动化工作流") },
            onBack = backToOverview,
            onShowMessage = appViewModel::showToast,
        )
        SettingsSection.DISCOVER_CONNECTORS -> DiscoverConnectorsScreen(
            settingsViewModel = settingsViewModel,
            onBack = backToOverview,
            onOpenBotChat = onOpenBotChat,
            onCreateBotClick = onCreateBotClick,
            onShowMessage = appViewModel::showToast,
        )
        SettingsSection.ABOUT_UPDATE -> AboutUpdateSubPage(
            authState = authState,
            updateState = updateState,
            onBack = backToOverview,
            onCheckOrInstallUpdate = { handleUpdateAction(updateState, updateViewModel, appViewModel::showToast) },
            onLogout = appViewModel::logout,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsOverviewContent(
    authState: AuthUiState,
    state: SettingsUiState,
    installedPluginCount: Int,
    updateState: AndroidUpdateUiState,
    phoneEnabled: Boolean,
    phoneReady: Boolean,
    pendingPhoneCount: Int,
    onSelectSection: (SettingsSection) -> Unit,
    onRequestAuth: () -> Unit,
    onSwitchAccount: (String) -> Unit,
    onRemoveAccount: (String) -> Unit,
    onAddAccountLogin: (String, String, String?) -> Unit,
    onCheckOrInstallUpdate: () -> Unit,
    onLogout: () -> Unit,
) {
    var showAccountSheet by remember { mutableStateOf(false) }
    var showAddAccountDialog by remember { mutableStateOf(false) }
    var showLogoutDialog by remember { mutableStateOf(false) }
    val profile = state.profile ?: authState.activeUser

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!authState.isAuthenticated) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("法", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("访客模式", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("登录后解锁云端消息、同步插件与机器人", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Button(onClick = onRequestAuth, shape = RoundedCornerShape(10.dp)) {
                            Text("登录")
                        }
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth().clickable { onSelectSection(SettingsSection.PROFILE_ACCOUNTS) },
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        val displayName = profile?.displayName ?: "Fabushi 用户"
                        Box(
                            modifier = Modifier.size(54.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(displayName.take(1).uppercase(Locale.ROOT), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            val handle = profile?.username?.takeIf { it.isNotBlank() }?.let { "@$it" } ?: authState.serverUrl
                            Text(handle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            profile?.bio?.takeIf { it.isNotBlank() }?.let { bio ->
                                Text(bio, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        TextButton(onClick = { showAccountSheet = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("切换账号")
                        }
                    }
                }
            }

            SettingsGroupCard(title = "通用设置") {
                SettingsNavRow(
                    icon = Icons.Rounded.Settings,
                    iconTint = Color(0xFF007AFF),
                    title = "外观与语言",
                    trailingValue = "${themeModeLabel(state.preferences.themeMode)} · ${languageLabel(state.preferences.language)}",
                    onClick = { onSelectSection(SettingsSection.APPEARANCE_LANGUAGE) },
                )
                SettingsDivider()
                SettingsNavRow(
                    icon = Icons.Rounded.Lock,
                    iconTint = Color(0xFF34C759),
                    title = "隐私与安全",
                    trailingValue = if (authState.passcodeEnabled) "应用锁已开" else "已保护",
                    onClick = { onSelectSection(SettingsSection.PRIVACY_SECURITY) },
                )
                SettingsDivider()
                SettingsNavRow(
                    icon = Icons.Rounded.Notifications,
                    iconTint = Color(0xFFFF9500),
                    title = "通知与存储",
                    trailingValue = state.storageStats?.let { formatBytes(it.totalBytes) } ?: "网络与缓存",
                    onClick = { onSelectSection(SettingsSection.NOTIFICATIONS_STORAGE) },
                )
            }

            SettingsGroupCard(title = "插件、机器人与本机能力") {
                SettingsNavRow(
                    icon = Icons.Rounded.Build,
                    iconTint = Color(0xFF5856D6),
                    title = "插件与扩展管理",
                    subtitle = "导入 .zip/.tar.gz/.fapp、回滚、云同步与 MCP",
                    trailingValue = if (installedPluginCount > 0) "$installedPluginCount 个已装" else null,
                    onClick = { onSelectSection(SettingsSection.PLUGINS_MANAGER) },
                )
                SettingsDivider()
                SettingsNavRow(
                    icon = Icons.Rounded.Refresh,
                    iconTint = Color(0xFF34C759),
                    title = "定时任务与工作流",
                    subtitle = "管理机器人定时任务、Dry-Run 预览与人工审批",
                    onClick = { onSelectSection(SettingsSection.SCHEDULED_TASKS) },
                )
                SettingsDivider()
                SettingsNavRow(
                    icon = Icons.Rounded.Star,
                    iconTint = Color(0xFFAF52DE),
                    title = "AI 供应商与订阅",
                    subtitle = "订阅额度、BYOK 供应商与 API 密钥",
                    trailingValue = state.billingSummary?.planName ?: "Free",
                    onClick = { onSelectSection(SettingsSection.AI_PROVIDERS_BILLING) },
                )
                SettingsDivider()
                SettingsNavRow(
                    icon = Icons.Rounded.Phone,
                    iconTint = Color(0xFF0A84FF),
                    title = "本机手机控制",
                    subtitle = "无障碍服务与机器人执行安全策略",
                    trailingValue = when {
                        !phoneEnabled -> "未开启"
                        phoneReady -> "已就绪"
                        else -> "待授权"
                    },
                    badgeCount = pendingPhoneCount,
                    onClick = { onSelectSection(SettingsSection.PHONE_CONTROL) },
                )
                SettingsDivider()
                SettingsNavRow(
                    icon = Icons.Rounded.Build,
                    iconTint = Color(0xFF32ADE6),
                    title = "发现与连接器",
                    subtitle = "MCP 连接器、技能市场与创建机器人",
                    trailingValue = state.marketplaceConnections.size.takeIf { it > 0 }?.let { "$it 已连接" },
                    onClick = { onSelectSection(SettingsSection.DISCOVER_CONNECTORS) },
                )
            }

            SettingsGroupCard(title = "关于与更新") {
                SettingsNavRow(
                    icon = Icons.Rounded.Info,
                    iconTint = Color(0xFF8E8E93),
                    title = "版本信息",
                    trailingValue = "v${updateState.currentVersion}",
                    onClick = { onSelectSection(SettingsSection.ABOUT_UPDATE) },
                )
                SettingsDivider()
                SettingsNavRow(
                    icon = Icons.Rounded.Refresh,
                    iconTint = Color(0xFF007AFF),
                    title = if (updateState.phase == AndroidUpdatePhase.AVAILABLE) "下载并安装 v${updateState.availableVersion}" else "检查更新",
                    subtitle = updateState.message,
                    trailingValue = updatePhaseBadge(updateState),
                    onClick = onCheckOrInstallUpdate,
                )
                if (authState.isAuthenticated) {
                    SettingsDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { showLogoutDialog = true }.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconBadge(Icons.AutoMirrored.Rounded.ExitToApp, MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(12.dp))
                        Text("退出登录", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }

    if (showAccountSheet) {
        ModalBottomSheet(onDismissRequest = { showAccountSheet = false }) {
            AccountSwitcherContent(
                accounts = authState.accounts,
                onSwitch = { showAccountSheet = false; onSwitchAccount(it) },
                onRemove = onRemoveAccount,
                onAddClick = { showAccountSheet = false; showAddAccountDialog = true },
            )
        }
    }
    if (showAddAccountDialog) {
        AddAccountDialog(
            onDismiss = { showAddAccountDialog = false },
            onSubmit = { u, p, code -> showAddAccountDialog = false; onAddAccountLogin(u, p, code) },
        )
    }
    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("退出登录") },
            text = { Text("退出后将断开实时消息连接与手机控制通道，确定继续吗？") },
            confirmButton = {
                TextButton(onClick = { showLogoutDialog = false; onLogout() }) {
                    Text("退出登录", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { showLogoutDialog = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun AboutUpdateSubPage(
    authState: AuthUiState,
    updateState: AndroidUpdateUiState,
    onBack: () -> Unit,
    onCheckOrInstallUpdate: () -> Unit,
    onLogout: () -> Unit,
) {
    SettingsSubPageScaffold(title = "关于与更新", onBack = onBack) {
        SettingsGroupCard(title = "应用信息") {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Fabushi Android", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("版本：v${updateState.currentVersion} (${updateState.currentVersionCode})", style = MaterialTheme.typography.bodyMedium)
                Text("内核架构：Desktop Single Kernel (v3.2.0 · Desktop v2.64.0)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (authState.serverUrl.isNotBlank()) {
                    Text("当前节点：${authState.serverUrl}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                updateState.progressPercent?.let { pct ->
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
                }
                updateState.message?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(6.dp))
                Button(onClick = onCheckOrInstallUpdate, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp)) {
                    Text(if (updateState.phase == AndroidUpdatePhase.AVAILABLE) "下载并安装 v${updateState.availableVersion}" else "检查更新")
                }
                if (authState.isAuthenticated) {
                    OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp)) {
                        Text("退出登录", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

// ============================================================================
// Shared Telegram iOS Grouped-Card UI Primitives (internal to ui.settings)
// ============================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSubPageScaffold(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回") }
                },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

@Composable
internal fun SettingsGroupCard(
    title: String? = null,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (!title.isNullOrBlank()) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp, bottom = 6.dp))
        }
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth(), content = content)
        }
        if (!footer.isNullOrBlank()) {
            Text(footer, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp, top = 6.dp, end = 12.dp))
        }
    }
}

@Composable
internal fun SettingsNavRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String? = null,
    trailingValue: String? = null,
    badgeCount: Int = 0,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, iconTint)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (badgeCount > 0) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.error) {
                Text(badgeCount.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onError, modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp))
            }
            Spacer(Modifier.width(6.dp))
        }
        if (!trailingValue.isNullOrBlank()) {
            Text(trailingValue, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(4.dp))
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.size(20.dp))
    }
}

@Composable
internal fun SettingsToggleRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable { onCheckedChange(!checked) }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, iconTint)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun SettingsRadioRow(
    label: String,
    subtitle: String? = null,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        RadioButton(selected = selected, onClick = onClick)
    }
}

@Composable
internal fun IconBadge(icon: ImageVector, tint: Color) {
    Box(
        modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(tint.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
internal fun SettingsDivider() {
    HorizontalDivider(modifier = Modifier.padding(start = 56.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
}

internal fun openExternalUrl(context: Context, url: String, onError: (String) -> Unit = {}) {
    val uri = Uri.parse(url)
    val isWebUrl = uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true)
    if (isWebUrl) {
        val openedTab = runCatching {
            val customTabs = CustomTabsIntent.Builder().setShowTitle(true).build()
            customTabs.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            customTabs.launchUrl(context, uri)
        }.isSuccess
        if (openedTab) return
    }
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { onError("无法打开链接：${it.message ?: url}") }
}

internal fun formatBytes(bytes: Long): String = when {
    bytes <= 0L -> "0 B"
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    else -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
}

internal fun formatDateShort(ms: Long?): String {
    if (ms == null || ms <= 0L) return "—"
    return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(ms))
}

private fun handleUpdateAction(
    updateState: AndroidUpdateUiState,
    updateViewModel: AndroidUpdateViewModel,
    onToast: (String) -> Unit,
) {
    when (updateState.phase) {
        AndroidUpdatePhase.DISABLED -> onToast("当前为非 GitHub OTA 渠道构建 (v${updateState.currentVersion})")
        AndroidUpdatePhase.AVAILABLE, AndroidUpdatePhase.WAITING_FOR_PERMISSION -> updateViewModel.downloadAndInstall()
        else -> updateViewModel.checkForUpdates(force = true)
    }
}

private fun updatePhaseBadge(updateState: AndroidUpdateUiState): String = when (updateState.phase) {
    AndroidUpdatePhase.DISABLED -> "商店/本地"
    AndroidUpdatePhase.CHECKING -> "检查中…"
    AndroidUpdatePhase.UP_TO_DATE -> "已是最新"
    AndroidUpdatePhase.AVAILABLE -> "新版本"
    AndroidUpdatePhase.DOWNLOADING -> "${updateState.progressPercent ?: 0}%"
    AndroidUpdatePhase.WAITING_FOR_PERMISSION -> "待授权"
    AndroidUpdatePhase.INSTALLING -> "安装中"
    AndroidUpdatePhase.ERROR -> "重试"
}

private fun themeModeLabel(mode: String): String = when (mode.lowercase(Locale.ROOT)) {
    "light" -> "浅色"
    "dark" -> "深色"
    else -> "系统"
}

private fun languageLabel(lang: String): String =
    if (lang.startsWith("en", ignoreCase = true)) "English" else "简体中文"

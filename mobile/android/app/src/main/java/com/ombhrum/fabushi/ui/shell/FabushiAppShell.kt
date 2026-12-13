package com.ombhrum.fabushi.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ombhrum.fabushi.AndroidUpdateViewModel
import com.ombhrum.fabushi.core.KernelClient
import com.ombhrum.fabushi.model.*
import com.ombhrum.fabushi.ui.auth.AuthScreen
import com.ombhrum.fabushi.ui.auth.PasscodeScreen
import com.ombhrum.fabushi.ui.chats.ChatDetailScreen
import com.ombhrum.fabushi.ui.chats.ChatsListScreen
import com.ombhrum.fabushi.ui.plugins.PluginRuntimeOverlay
import com.ombhrum.fabushi.ui.plugins.PluginsHubScreen
import com.ombhrum.fabushi.ui.settings.SettingsScreen
import com.ombhrum.fabushi.ui.swipe.SwipeFeedScreen
import com.ombhrum.fabushi.ui.theme.FabushiTheme
import com.ombhrum.fabushi.ui.theme.LocalFabushiColors
import com.ombhrum.fabushi.viewmodel.*
import kotlinx.coroutines.delay

/**
 * Root 4-tab Desktop-aligned Fabushi Android v3.1.0 Shell (`消息` / `刷一刷` / `插件` / `设置`).
 * - Guest-first boot (Desktop v2.32.0): unauthenticated users directly explore offline Global Fabushi,
 *   Swipe Feed, and local Plugins Hub; AuthScreen opens as a dismissible modal on demand.
 * - Re-hydrates all ViewModels cleanly on account switch (`userId` keyed).
 * - Hosts global [PluginRuntimeOverlay] for all 4 Desktop plugin/MiniApp runtime modes.
 */
@Composable
fun FabushiAppShell(
    kernelClient: KernelClient,
    appViewModel: AppViewModel,
    chatsViewModel: ChatsViewModel,
    swipeViewModel: SwipeViewModel,
    pluginsViewModel: PluginsViewModel,
    tasksViewModel: TasksViewModel,
    settingsViewModel: SettingsViewModel,
    updateViewModel: AndroidUpdateViewModel,
) {
    val appState by appViewModel.uiState.collectAsState()
    val chatsState by chatsViewModel.uiState.collectAsState()
    val settingsState by settingsViewModel.uiState.collectAsState()
    val pendingPhoneApprovals by appViewModel.phoneControl.pendingApprovals.collectAsState()
    val activePhoneExec by appViewModel.phoneControl.activeExecutionLabel.collectAsState()

    // Account-switch safe hydration (also warms offline flagship & swipe feed in Guest mode)
    LaunchedEffect(appState.isInitialized, appState.isAuthenticated, appState.activeUser?.userId) {
        if (!appState.isInitialized) return@LaunchedEffect
        pluginsViewModel.refresh()
        swipeViewModel.refresh()
        if (appState.isAuthenticated) {
            chatsViewModel.resetForAccountSwitch()
            settingsViewModel.resetForAccountSwitch()
            chatsViewModel.hydrateAndRefresh()
            tasksViewModel.refresh()
            settingsViewModel.refreshOverview()
        } else {
            chatsViewModel.resetForAccountSwitch()
            settingsViewModel.resetForAccountSwitch()
            settingsViewModel.refreshOverview()
        }
    }

    LaunchedEffect(appState.toastMessage) {
        if (appState.toastMessage != null) {
            delay(2_800L)
            appViewModel.clearToast()
        }
    }

    FabushiTheme(themeMode = settingsState.preferences.themeMode) {
        val ext = LocalFabushiColors.current
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ext.groupedBackground),
        ) {
            when {
                !appState.isInitialized -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                appState.passcodeLocked -> {
                    PasscodeScreen(
                        errorMessage = appState.authError,
                        onUnlock = appViewModel::unlockPasscode,
                        onLogout = appViewModel::logout,
                    )
                }
                else -> {
                    val isTablet = LocalConfiguration.current.screenWidthDp >= 700
                    val unreadTotal = chatsState.chats.sumOf { if (!it.isArchived) it.unreadCount else 0 }

                    Column(Modifier.fillMaxSize()) {
                        // Global Phone-Control Approval Banner (Desktop Phase-3 90s approval window)
                        pendingPhoneApprovals.firstOrNull()?.let { pending ->
                            PendingPhoneControlApprovalBanner(
                                command = pending,
                                queueCount = pendingPhoneApprovals.size,
                                onApprove = { appViewModel.phoneControl.approveCommand(pending.commandId) },
                                onDeny = { appViewModel.phoneControl.denyCommand(pending.commandId) },
                            )
                        }

                        // Active headless phone-control execution strip
                        activePhoneExec?.let { label ->
                            Surface(
                                color = ext.accent.copy(alpha = 0.14f),
                                modifier = Modifier.fillMaxWidth().statusBarsPadding(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Rounded.Phone, contentDescription = null, tint = ext.accent, modifier = Modifier.size(16.dp))
                                    Text(
                                        text = "手机控制执行中: $label",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ext.accent,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        if (isTablet) {
                            Row(Modifier.weight(1f).fillMaxWidth()) {
                                NavigationRail(containerColor = ext.cardSurface) {
                                    Spacer(Modifier.height(12.dp))
                                    MainTab.entries.forEach { tab ->
                                        NavigationRailItem(
                                            selected = appState.activeTab == tab,
                                            onClick = { appViewModel.selectTab(tab) },
                                            icon = { TabIcon(tab, unreadTotal) },
                                            label = { Text(tabLabel(tab)) },
                                        )
                                    }
                                }
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                    ShellTabContent(
                                        activeTab = appState.activeTab,
                                        isTablet = true,
                                        kernelClient = kernelClient,
                                        appViewModel = appViewModel,
                                        chatsViewModel = chatsViewModel,
                                        swipeViewModel = swipeViewModel,
                                        pluginsViewModel = pluginsViewModel,
                                        tasksViewModel = tasksViewModel,
                                        settingsViewModel = settingsViewModel,
                                        updateViewModel = updateViewModel,
                                    )
                                }
                            }
                        } else {
                            val inChatDetail = appState.activeTab == MainTab.CHATS && chatsState.activeChatId != null
                            Scaffold(
                                containerColor = ext.groupedBackground,
                                bottomBar = {
                                    if (!inChatDetail) {
                                        NavigationBar(
                                            containerColor = ext.cardSurface,
                                            tonalElevation = 0.dp,
                                        ) {
                                            MainTab.entries.forEach { tab ->
                                                NavigationBarItem(
                                                    selected = appState.activeTab == tab,
                                                    onClick = { appViewModel.selectTab(tab) },
                                                    icon = { TabIcon(tab, unreadTotal) },
                                                    label = { Text(tabLabel(tab)) },
                                                )
                                            }
                                        }
                                    }
                                },
                            ) { innerPadding ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(bottom = innerPadding.calculateBottomPadding()),
                                ) {
                                    ShellTabContent(
                                        activeTab = appState.activeTab,
                                        isTablet = false,
                                        kernelClient = kernelClient,
                                        appViewModel = appViewModel,
                                        chatsViewModel = chatsViewModel,
                                        swipeViewModel = swipeViewModel,
                                        pluginsViewModel = pluginsViewModel,
                                        tasksViewModel = tasksViewModel,
                                        settingsViewModel = settingsViewModel,
                                        updateViewModel = updateViewModel,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Dismissible Guest-Mode Auth Modal Overlay
            if (appState.showAuthModal && !appState.isAuthenticated) {
                AuthScreen(
                    state = appState,
                    onSetEndpoint = appViewModel::setEndpoint,
                    onLogin = appViewModel::login,
                    onRegister = appViewModel::register,
                    onSendEmailCode = appViewModel::sendEmailCode,
                    onEmailRegister = appViewModel::registerWithEmail,
                    onStartAlipay = appViewModel::startAlipayLogin,
                    onCancelAlipay = appViewModel::cancelAlipayLogin,
                    onClearError = appViewModel::clearAuthError,
                    onDismiss = appViewModel::dismissAuthModal,
                    modalReason = appState.authModalReason,
                )
            }

            // Global Desktop-aligned Plugin / Bot MiniApp / 3D Scene Runtime Overlay
            appState.activePluginSession?.let { activeSession ->
                PluginRuntimeOverlay(
                    session = activeSession,
                    kernelClient = kernelClient,
                    keepAwakeWhenLocked = settingsState.preferences.keepAwakeWhenLocked,
                    onClose = appViewModel::closePluginSession,
                    onSendChatData = { _, data ->
                        if (chatsState.activeChatId != null) {
                            chatsViewModel.sendQuickText(data)
                        }
                    },
                    onShowToast = appViewModel::showToast,
                )
            }

            // Global floating toast pill
            appState.toastMessage?.let { toast ->
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 84.dp, start = 24.dp, end = 24.dp),
                ) {
                    Text(
                        text = toast,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ShellTabContent(
    activeTab: MainTab,
    isTablet: Boolean,
    kernelClient: KernelClient,
    appViewModel: AppViewModel,
    chatsViewModel: ChatsViewModel,
    swipeViewModel: SwipeViewModel,
    pluginsViewModel: PluginsViewModel,
    tasksViewModel: TasksViewModel,
    settingsViewModel: SettingsViewModel,
    updateViewModel: AndroidUpdateViewModel,
) {
    val chatsState by chatsViewModel.uiState.collectAsState()
    val appState by appViewModel.uiState.collectAsState()
    val pluginsState by pluginsViewModel.uiState.collectAsState()
    val settingsState by settingsViewModel.uiState.collectAsState()

    val openBotApp: (ChatSummary, BotSummary?) -> Unit = { chat, bot ->
        appViewModel.launchBotApp(
            botUsername = bot?.username?.takeIf { it.isNotBlank() } ?: chat.username,
            shortName = bot?.mainAppShortName ?: chat.botShortName,
            chatId = chat.chatId,
            fallbackUrl = bot?.menuButtonUrl ?: bot?.miniAppUrl ?: chat.menuButtonUrl,
            linkedFappAppId = bot?.linkedFappAppId ?: chat.linkedFappAppId,
            title = chat.title,
        )
    }

    val openFlagshipOffline: () -> Unit = {
        appViewModel.launchInstalledPlugin(
            appId = "com.fabushi.global-dharma",
            titleOverride = "全球法布施",
        )
    }

    val openWebAppUrl: (String, String) -> Unit = { title, url ->
        if (url.startsWith("fabushi://", ignoreCase = true) || url.startsWith("fabushi-app://", ignoreCase = true)) {
            appViewModel.handleDeepLink(url)
        } else {
            appViewModel.launchBotApp(
                botUsername = chatsState.activeBot?.username ?: chatsState.activeChat?.username,
                chatId = chatsState.activeChatId,
                fallbackUrl = url,
                title = title,
            )
        }
    }

    val openScheduledTasks: () -> Unit = {
        settingsViewModel.selectSection(SettingsSection.SCHEDULED_TASKS)
        appViewModel.selectTab(MainTab.SETTINGS)
    }

    val openBotChatByTarget: (String) -> Unit = { target ->
        if (!appState.isAuthenticated) {
            appViewModel.openAuthModal("登录后可与机器人 @$target 对话")
        } else {
            val numericId = target.toLongOrNull()
            if (numericId != null) {
                chatsViewModel.openChat(numericId)
            } else if (target.isNotBlank()) {
                chatsViewModel.createDirectChat(target)
            }
            appViewModel.selectTab(MainTab.CHATS)
        }
    }

    when (activeTab) {
        MainTab.CHATS -> {
            if (isTablet) {
                Row(Modifier.fillMaxSize()) {
                    Box(Modifier.width(340.dp).fillMaxHeight()) {
                        ChatsListScreen(
                            viewModel = chatsViewModel,
                            wsStatus = appState.wsStatus,
                            isAuthenticated = appState.isAuthenticated,
                            onRequestAuth = { appViewModel.openAuthModal() },
                            onOpenBotApp = { chat -> openBotApp(chat, null) },
                            onOpenFlagshipOffline = openFlagshipOffline,
                            onShowMessage = appViewModel::showToast,
                        )
                    }
                    VerticalDivider(color = LocalFabushiColors.current.divider)
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        if (chatsState.activeChatId != null) {
                            ChatDetailScreen(
                                viewModel = chatsViewModel,
                                showBackButton = false,
                                onBack = chatsViewModel::closeChat,
                                pluginSlashCommands = pluginsState.allSlashCommands,
                                onOpenBotApp = openBotApp,
                                onOpenOfflineFapp = { appId, title ->
                                    appViewModel.launchInstalledPlugin(appId, titleOverride = title, chatId = chatsState.activeChatId)
                                },
                                onOpenBoundApp = { botUser, shortName, url, title ->
                                    appViewModel.launchBotApp(
                                        botUsername = botUser,
                                        shortName = shortName,
                                        chatId = chatsState.activeChatId,
                                        fallbackUrl = url,
                                        title = title,
                                    )
                                },
                                onOpenWebAppUrl = openWebAppUrl,
                                onOpenScheduledTasks = openScheduledTasks,
                                onShowMessage = appViewModel::showToast,
                            )
                        } else {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    text = "选择一个对话或机器人开始聊天",
                                    color = LocalFabushiColors.current.secondaryText,
                                )
                            }
                        }
                    }
                }
            } else if (chatsState.activeChatId != null && appState.isAuthenticated) {
                ChatDetailScreen(
                    viewModel = chatsViewModel,
                    showBackButton = true,
                    onBack = chatsViewModel::closeChat,
                    pluginSlashCommands = pluginsState.allSlashCommands,
                    onOpenBotApp = openBotApp,
                    onOpenOfflineFapp = { appId, title ->
                        appViewModel.launchInstalledPlugin(appId, titleOverride = title, chatId = chatsState.activeChatId)
                    },
                    onOpenBoundApp = { botUser, shortName, url, title ->
                        appViewModel.launchBotApp(
                            botUsername = botUser,
                            shortName = shortName,
                            chatId = chatsState.activeChatId,
                            fallbackUrl = url,
                            title = title,
                        )
                    },
                    onOpenWebAppUrl = openWebAppUrl,
                    onOpenScheduledTasks = openScheduledTasks,
                    onShowMessage = appViewModel::showToast,
                )
            } else {
                ChatsListScreen(
                    viewModel = chatsViewModel,
                    wsStatus = appState.wsStatus,
                    isAuthenticated = appState.isAuthenticated,
                    onRequestAuth = { appViewModel.openAuthModal() },
                    onOpenBotApp = { chat -> openBotApp(chat, null) },
                    onOpenFlagshipOffline = openFlagshipOffline,
                    onShowMessage = appViewModel::showToast,
                )
            }
        }

        MainTab.SWIPE -> {
            SwipeFeedScreen(
                viewModel = swipeViewModel,
                kernelClient = kernelClient,
                keepAwakeWhenLocked = settingsState.preferences.keepAwakeWhenLocked,
                onOpenFullscreen = { item ->
                    when {
                        !item.appId.isNullOrBlank() -> appViewModel.launchInstalledPlugin(
                            appId = item.appId,
                            titleOverride = item.title,
                            autoTour = false,
                        )
                        !item.sceneId.isNullOrBlank() -> appViewModel.launchCodeScene(item.sceneId, item.title)
                        !item.launchUrl.isNullOrBlank() -> appViewModel.openPluginSession(
                            ActivePluginSession(
                                title = item.title,
                                url = item.launchUrl,
                                mode = if (item.sourceKind == "hosted_web_game") {
                                    PluginOverlayMode.HOSTED_WEB_GAME
                                } else {
                                    PluginOverlayMode.FAPP_LOOPBACK
                                },
                                bridgeMode = if (item.sourceKind == "hosted_web_game") "none" else "fabushi_host_v1",
                                controlsHint = item.controlsHint,
                            ),
                        )
                    }
                },
                onOpenCompanionBot = openBotChatByTarget,
                onShowMessage = appViewModel::showToast,
            )
        }

        MainTab.PLUGINS -> {
            PluginsHubScreen(
                viewModel = pluginsViewModel,
                onOpenPlugin = { appId -> appViewModel.launchInstalledPlugin(appId) },
                onOpenSwipeTab = { appViewModel.selectTab(MainTab.SWIPE) },
                onOpenManagePlugins = {
                    settingsViewModel.selectSection(SettingsSection.PLUGINS_MANAGER)
                    appViewModel.selectTab(MainTab.SETTINGS)
                },
                onOpenBotChat = openBotChatByTarget,
                onShowMessage = appViewModel::showToast,
            )
        }

        MainTab.SETTINGS -> {
            SettingsScreen(
                appViewModel = appViewModel,
                settingsViewModel = settingsViewModel,
                pluginsViewModel = pluginsViewModel,
                tasksViewModel = tasksViewModel,
                updateViewModel = updateViewModel,
                onOpenPlugin = { appId -> appViewModel.launchInstalledPlugin(appId) },
                onOpenBotChat = openBotChatByTarget,
                onCreateBotClick = {
                    if (!appState.isAuthenticated) {
                        appViewModel.openAuthModal("登录后即可创建专属 AI 机器人")
                    } else {
                        appViewModel.selectTab(MainTab.CHATS)
                        chatsViewModel.requestCreateBotSheet()
                    }
                },
            )
        }
    }
}

@Composable
fun PendingPhoneControlApprovalBanner(
    command: PendingPhoneCommand,
    queueCount: Int,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
    val ext = LocalFabushiColors.current
    Surface(
        color = ext.cardSurface,
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth().statusBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Phone, contentDescription = null, tint = ext.warningOrange, modifier = Modifier.size(18.dp))
                Text(
                    text = "${command.callerLabel} 请求控制本机" + if (queueCount > 1) " (+${queueCount - 1})" else "",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = command.summary.ifBlank { command.operationJson.optString("op", "操作本机") },
                style = MaterialTheme.typography.bodySmall,
                color = ext.secondaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDeny,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("拒绝", color = ext.dangerRed)
                }
                Button(
                    onClick = onApprove,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("批准一次")
                }
            }
        }
    }
}

@Composable
private fun TabIcon(tab: MainTab, unreadTotal: Int) {
    val icon = when (tab) {
        MainTab.CHATS -> Icons.Rounded.MailOutline
        MainTab.SWIPE -> Icons.Rounded.Explore
        MainTab.PLUGINS -> Icons.Rounded.Extension
        MainTab.SETTINGS -> Icons.Rounded.Settings
    }
    if (tab == MainTab.CHATS && unreadTotal > 0) {
        BadgedBox(badge = {
            Badge { Text(if (unreadTotal > 99) "99+" else unreadTotal.toString()) }
        }) {
            Icon(icon, contentDescription = tabLabel(tab))
        }
    } else {
        Icon(icon, contentDescription = tabLabel(tab))
    }
}

private fun tabLabel(tab: MainTab): String = when (tab) {
    MainTab.CHATS -> "消息"
    MainTab.SWIPE -> "刷一刷"
    MainTab.PLUGINS -> "插件"
    MainTab.SETTINGS -> "设置"
}

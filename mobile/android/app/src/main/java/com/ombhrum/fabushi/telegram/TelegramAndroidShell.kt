package com.ombhrum.fabushi.telegram

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ombhrum.fabushi.AndroidMediaViewer
import com.ombhrum.fabushi.AndroidUpdateUiState
import com.ombhrum.fabushi.ConversationKind
import com.ombhrum.fabushi.FabushiAppAgentSurface
import kotlinx.coroutines.delay

/**
 * Single Unified Apple iOS Messages + OpenBot Mobile Android Shell (`F12`, `F13`, `F15` + Desktop v2.2.6+):
 * - Adaptive 2-column split on tablets & unfolded foldables (`maxWidth >= 700.dp`) with collapsible `76.dp` rail
 * - Persistent translucent 4-tab mobile bottom bar (`信息` / `联系人` / `智能体` / `设置`) on compact phones
 * - Slide-over OpenBot Workspace Drawer + Live Marketplace, Usage & Credits, Routines & Tasks, Context Ring,
 *   Trace Waterfall, In-Chat Browser, and What's New overlays
 * - Live `LocalAppleUiStrings` localization (`zh-CN` <-> `en-US`)
 * - Preserves `internal fun publishTelegramSemanticSurface(...)` with canonical `"invoke"` / `"setValue"` actions
 */
@Composable
fun TelegramAndroidShell(
    telegramViewModel: TelegramViewModel = viewModel(),
    mikaBridgeCallbacks: MikaBridgeCallbacks? = null,
    mikaWorkspaceContent: (@Composable (onBackToTelegram: () -> Unit) -> Unit)? = null,
    updateState: AndroidUpdateUiState? = null,
    appAgentSurface: FabushiAppAgentSurface? = null,
    onCheckForUpdates: () -> Unit = {},
    onDownloadAndInstallUpdate: () -> Unit = {},
    onOpenMiniAppPluginId: (String) -> Unit = {},
) {
    val state by telegramViewModel.state.collectAsState()
    val context = LocalContext.current

    var createDialogKind by remember { mutableStateOf<ConversationKind?>(null) }

    LaunchedEffect(mikaBridgeCallbacks) {
        telegramViewModel.attachMikaBridge(mikaBridgeCallbacks)
    }

    LaunchedEffect(state.toastBanner) {
        if (!state.toastBanner.isNullOrBlank()) {
            delay(2800)
            telegramViewModel.clearToastBanner()
        }
    }

    LaunchedEffect(
        appAgentSurface,
        state.subScreen,
        state.activeChatId,
        state.chats.size,
        state.activeChat?.draftText,
        state.selectedFolderId,
    ) {
        val surface = appAgentSurface ?: return@LaunchedEffect
        publishTelegramSemanticSurface(surface = surface, state = state, vm = telegramViewModel)
    }

    val openUrl: (String) -> Unit = { url ->
        val clean = url.trim()
        when {
            isSafeInChatBrowserUrl(clean) -> telegramViewModel.openInChatBrowser(clean)
            isAllowedExternalDeepLinkScheme(clean) -> {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(clean)))
                }
            }
            else -> {
                telegramViewModel.showToastBanner(
                    if (isEnglishLanguage(state.uiLanguage)) "Blocked unsafe URL scheme" else "已拦截不安全的链接协议",
                )
            }
        }
    }

    val uiStrings = remember(state.uiLanguage) { resolveUiStrings(state.uiLanguage) }
    val isZh = !uiStrings.isEnglish
    val totalUnread = remember(state.chats) { state.chats.filter { !it.isArchived }.sumOf { it.unreadCount } }
    val reducedMotion = state.themeSettings.chatDetails.reducedMotion
    var showRailAccountSwitcher by remember { mutableStateOf(false) }
    var lastActiveChat by remember { mutableStateOf<TelegramChatItem?>(null) }
    LaunchedEffect(state.activeChat) {
        if (state.activeChat != null) lastActiveChat = state.activeChat
    }

    ProvideTelegramTheme(settings = state.themeSettings, customThemes = state.customThemes) {
        CompositionLocalProvider(LocalAppleUiStrings provides uiStrings) {
            val palette = LocalTelegramPalette.current

            // Passcode Lock Gate
            if (state.isLocked) {
                TelegramPasscodeScreen(
                    errorMessage = state.passcodeError,
                    biometricEnabled = state.biometricUnlockEnabled,
                    onVerifyPin = telegramViewModel::verifyPasscode,
                    onBiometricSuccess = telegramViewModel::unlockViaBiometricSuccess,
                )
                return@CompositionLocalProvider
            }

            // Auth Wizard Gate when signed out and not in offline mode
            if (!state.isAuthenticated && !state.offlineLocalMode) {
                TelegramAuthWizardScreen(
                    serverEndpoint = state.serverEndpoint,
                    isAuthenticating = state.isAuthenticating,
                    authError = state.authError,
                    alipayLoginUrl = state.alipayLoginUrl,
                    alipayStatusText = state.alipayStatusText,
                    emailCodeSentNotice = state.emailCodeSentNotice,
                    hasPendingTwoFactor = !state.pendingTwoFactorChallengeToken.isNullOrBlank(),
                    pendingTwoFactorHint = state.pendingTwoFactorHint,
                    onUpdateServerEndpoint = telegramViewModel::updateDesktopServerEndpoint,
                    onPasswordLogin = telegramViewModel::loginWithPassword,
                    onPasswordRegister = telegramViewModel::registerWithPassword,
                    onSubmitTwoFactor = telegramViewModel::submitTwoFactorCloudPassword,
                    onCancelTwoFactor = telegramViewModel::cancelTwoFactorChallenge,
                    onSendEmailCode = telegramViewModel::sendEmailVerificationCode,
                    onEmailRegister = telegramViewModel::registerWithEmail,
                    onStartAlipayLogin = telegramViewModel::startAlipayLogin,
                    onPollAlipayLogin = { telegramViewModel.pollAlipayLogin(silent = false) },
                    onToggleTheme = telegramViewModel::toggleAuthThemeMode,
                    onToggleLanguage = telegramViewModel::toggleAuthLanguage,
                    onEnterOfflineLocalMode = telegramViewModel::enterOfflineLocalMode,
                )
                return@CompositionLocalProvider
            }

            val activeTab = when (state.subScreen) {
                TelegramSubScreen.CONTACTS -> AppleShellTab.CONTACTS
                TelegramSubScreen.BOTFATHER,
                TelegramSubScreen.HERMES_STUDIO,
                TelegramSubScreen.MIKA_WORKSPACE,
                TelegramSubScreen.CLOUD_COMPUTER,
                TelegramSubScreen.MARKETPLACE,
                TelegramSubScreen.USAGE_CREDITS,
                TelegramSubScreen.ROUTINES_TASKS,
                TelegramSubScreen.COMMUNITY,
                TelegramSubScreen.CONTENT_HUB,
                TelegramSubScreen.ORCA_WORKSPACE -> AppleShellTab.AGENTS
                TelegramSubScreen.SETTINGS,
                TelegramSubScreen.MAGPIE_GATEWAY,
                TelegramSubScreen.BILLING_SUBSCRIPTIONS -> AppleShellTab.SETTINGS
                else -> AppleShellTab.MESSAGES
            }

            val selectShellTab: (AppleShellTab) -> Unit = { tab ->
                when (tab) {
                    AppleShellTab.MESSAGES -> telegramViewModel.navigateTo(TelegramSubScreen.HOME)
                    AppleShellTab.CONTACTS -> telegramViewModel.navigateTo(TelegramSubScreen.CONTACTS)
                    AppleShellTab.AGENTS -> telegramViewModel.navigateTo(TelegramSubScreen.BOTFATHER)
                    AppleShellTab.SETTINGS -> telegramViewModel.navigateTo(
                        TelegramSubScreen.SETTINGS,
                        TelegramSettingsPage.OVERVIEW,
                    )
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.appBackground),
            ) {
                val layoutSpec = resolveAdaptiveShellLayout(
                    widthDp = maxWidth.value.toInt(),
                    subScreen = state.subScreen,
                    settingsPage = state.settingsPage,
                )

                var showFappCatalogSheet by remember { mutableStateOf(false) }

                val renderHomePane: @Composable () -> Unit = {
                    TelegramHomeScreen(
                        state = state,
                        onSelectFolder = telegramViewModel::selectFolder,
                        onToggleArchiveExpanded = telegramViewModel::toggleArchiveExpanded,
                        onGlobalSearchChange = telegramViewModel::setGlobalSearch,
                        onOpenChat = { chatId -> telegramViewModel.openChat(chatId) },
                        onOpenChatAtMessage = { chatId, msgId -> telegramViewModel.openChat(chatId, jumpToMessageId = msgId) },
                        onToggleSelectChat = telegramViewModel::toggleChatSelection,
                        onClearSelection = telegramViewModel::clearChatSelection,
                        onTogglePinChat = telegramViewModel::togglePinChat,
                        onToggleArchiveChat = telegramViewModel::toggleArchiveChat,
                        onToggleMuteChat = telegramViewModel::toggleMuteChat,
                        onToggleUnreadChat = telegramViewModel::toggleUnreadChat,
                        onDeleteChat = telegramViewModel::leaveChat,
                        onCreateDialogKind = { kind -> createDialogKind = kind },
                        onOpenBotFather = { telegramViewModel.navigateTo(TelegramSubScreen.BOTFATHER) },
                        onAddContactByUsername = { u -> telegramViewModel.addContactByUsername(u) },
                        onLockAppNow = telegramViewModel::lockAppNow,
                        onRefreshChats = telegramViewModel::refreshAllFromHost,
                        onOpenWorkspaceDrawer = { telegramViewModel.setWorkspaceDrawerOpen(true) },
                        onSwitchAccount = telegramViewModel::switchAccount,
                        onAddAccount = { name, phone, user -> telegramViewModel.addAccount(name, phone, user) },
                        onOpenStory = telegramViewModel::openStory,
                        onSelectSavedTagFilter = telegramViewModel::setSavedTagFilter,
                        onDeleteSavedTag = telegramViewModel::deleteSavedTag,
                        onOpenFappCatalog = {
                            telegramViewModel.refreshFappCatalog()
                            showFappCatalogSheet = true
                        },
                    )
                }

                val renderActiveChatPane: @Composable (TelegramChatItem) -> Unit = { activeChat ->
                    val chatMessages = state.messagesByChat[activeChat.id].orEmpty()
                    val chatTopics = state.topicsByChat[activeChat.id].orEmpty()
                    val chatContextUsage = remember(
                        activeChat.id,
                        chatMessages.size,
                        state.contextUsageByChat[activeChat.id],
                        state.fabushiBots,
                        state.marketplace.connections.size,
                    ) {
                        if (activeChat.isBot) telegramViewModel.resolveContextUsageForChat(activeChat.id) else null
                    }
                    TelegramChatScreen(
                        state = state,
                        chat = activeChat,
                        messages = chatMessages,
                        topics = chatTopics,
                        totalUnreadCount = totalUnread,
                        onBack = telegramViewModel::closeChat,
                        onSelectTopic = telegramViewModel::selectForumTopic,
                        onSetInChatSearch = telegramViewModel::setInChatSearch,
                        onUpdateDraft = { draft -> telegramViewModel.updateDraft(activeChat.id, draft) },
                        onSetReplyTarget = telegramViewModel::setReplyTarget,
                        onSetEditTarget = telegramViewModel::setEditTarget,
                        onSendMessage = { text, silent, sched, ttl ->
                            if (ttl != null || sched != null || silent) {
                                telegramViewModel.sendComposerMessage(activeChat.id, text, silent, sched, ttl)
                            } else {
                                telegramViewModel.enqueueOrSendMessage(activeChat.id, text)
                            }
                        },
                        onStartBotChat = { telegramViewModel.startBotChat(activeChat.id) },
                        onOpenMiniApp = { pluginId ->
                            if (pluginId == "global_dharma" || pluginId == "fabushi-global-dharma") {
                                telegramViewModel.navigateTo(TelegramSubScreen.GLOBAL_DHARMA)
                            } else {
                                onOpenMiniAppPluginId(pluginId)
                            }
                        },
                        onRetryFailedMessage = { msgId ->
                            telegramViewModel.retryFailedMessage(activeChat.id, msgId)
                        },
                        onLoadOlderMessages = {
                            telegramViewModel.loadOlderMessages(activeChat.id)
                        },
                        onToggleReaction = { msgId, emoji ->
                            telegramViewModel.toggleReaction(activeChat.id, msgId, emoji)
                        },
                        onTogglePinMessage = { msgId ->
                            telegramViewModel.togglePinMessage(activeChat.id, msgId)
                        },
                        onCyclePinnedBanner = { telegramViewModel.cyclePinnedBanner(activeChat.id) },
                        onDeleteMessage = { msgId, everyone ->
                            telegramViewModel.deleteMessage(activeChat.id, msgId, everyone)
                        },
                        onForwardMessage = telegramViewModel::forwardMessage,
                        onTranslateMessage = { msgId ->
                            telegramViewModel.translateMessage(activeChat.id, msgId)
                        },
                        onSendSticker = { emoji, pack ->
                            telegramViewModel.sendSticker(activeChat.id, emoji, pack)
                        },
                        onSendGif = { gif -> telegramViewModel.sendGif(activeChat.id, gif) },
                        onSendPoll = { q, opts, anon, multi, quiz, corr, expl ->
                            telegramViewModel.sendPollOrQuiz(activeChat.id, q, opts, anon, multi, quiz, corr, expl)
                        },
                        onVotePoll = { msgId, optId ->
                            telegramViewModel.votePoll(activeChat.id, msgId, optId)
                        },
                        onSendLocation = { lat, lon, title ->
                            telegramViewModel.sendLocation(activeChat.id, lat, lon, title)
                        },
                        onSendContact = { name, phone ->
                            telegramViewModel.sendContactCard(activeChat.id, name, phone)
                        },
                        onSendMedia = { name, mime, bytes ->
                            telegramViewModel.sendMediaAttachment(activeChat.id, name, mime, bytes)
                        },
                        onOpenMediaViewer = telegramViewModel::openMediaViewer,
                        onClickInlineButton = { msgId, btn ->
                            telegramViewModel.clickInlineButton(
                                conversationId = activeChat.id,
                                button = btn,
                                onOpenUrl = openUrl,
                                onOpenMiniAppId = onOpenMiniAppPluginId,
                                messageId = msgId,
                            )
                        },
                        onResolveMikaConfirmation = { approved, threadId, askId ->
                            telegramViewModel.resolveMikaConfirmation(approved, threadId, askId)
                        },
                        onSetChatTtl = { ttl -> telegramViewModel.setChatTtl(activeChat.id, ttl) },
                        onClearChatHistory = { telegramViewModel.clearChatHistory(activeChat.id) },
                        onLeaveChat = { telegramViewModel.leaveChat(activeChat.id) },
                        onToggleMuteChat = { telegramViewModel.toggleMuteChat(activeChat.id) },
                        onTogglePinChat = { telegramViewModel.togglePinChat(activeChat.id) },
                        onExportChatHistory = { fmt -> telegramViewModel.exportChatHistory(activeChat.id, fmt) },
                        onOpenSecretVerify = { telegramViewModel.openSecretChatFingerprintDialog(activeChat.id) },
                        onOpenChannelStats = { telegramViewModel.openChannelStats(activeChat.id) },
                        onCloseChannelStats = { telegramViewModel.openChannelStats(null) },
                        onOpenDiscussion = telegramViewModel::openDiscussionSheet,
                        onPostDiscussionComment = telegramViewModel::postDiscussionComment,
                        onToggleRecordMode = telegramViewModel::toggleComposerRecordMode,
                        onStartRecording = telegramViewModel::startVoiceOrVideoRecording,
                        onDragRecording = telegramViewModel::updateRecordingDrag,
                        onCancelRecording = telegramViewModel::cancelRecording,
                        onFinishRecording = { telegramViewModel.finishAndSendRecording(activeChat.id) },
                        onPlayOrToggleAudio = telegramViewModel::playOrToggleAudioMessage,
                        onCycleAudioSpeed = telegramViewModel::cycleAudioSpeed,
                        onStopAudio = telegramViewModel::stopAudioPlayback,
                        onSetAttachmentSheetOpen = telegramViewModel::setComposerAttachmentSheetOpen,
                        onPatchFabushiBot = { id, name, desc, shape, color, model, appr, expr ->
                            telegramViewModel.patchFabushiBot(
                                botId = id,
                                displayName = name,
                                description = desc,
                                avatarShape = shape,
                                avatarColor = color,
                                preferredModel = model,
                                approvalMode = appr,
                                avatarExpression = expr,
                            )
                        },
                        onBindBotComputer = { botId, nodeId, clear ->
                            telegramViewModel.setBotComputer(botId, nodeId, clear)
                        },
                        onRefreshBotComputer = telegramViewModel::getBotComputer,
                        onToast = telegramViewModel::showToastBanner,
                        contextUsage = chatContextUsage,
                        onOpenContextUsage = { telegramViewModel.openContextUsageSheet(activeChat.id) },
                        onStartNewChat = { telegramViewModel.startNewBotChatSession(activeChat.id) },
                        onOpenUsageReport = { telegramViewModel.navigateTo(TelegramSubScreen.USAGE_CREDITS) },
                        onToggleChatPlanCollapsed = { telegramViewModel.toggleChatPlanCollapsed(activeChat.id) },
                        onOpenTurnTrace = telegramViewModel::openTurnTraceSheet,
                        onSteerQueuedMessage = { qId -> telegramViewModel.steerQueuedMessage(activeChat.id, qId) },
                        onMoveQueuedMessage = { qId, up -> telegramViewModel.moveQueuedMessage(activeChat.id, qId, up) },
                        onEditQueuedMessage = { qId, txt -> telegramViewModel.editQueuedMessage(activeChat.id, qId, txt) },
                        onDeleteQueuedMessage = { qId -> telegramViewModel.deleteQueuedMessage(activeChat.id, qId) },
                        onStopBotGeneration = { telegramViewModel.stopBotGeneration(activeChat.id) },
                        onWakeBackgroundTask = telegramViewModel::wakeBackgroundTask,
                        onStopBackgroundTask = telegramViewModel::stopBackgroundTask,
                        onOpenBackgroundTaskChat = { cid -> telegramViewModel.openChat(cid) },
                        onResolveAskUiBlock = { msgId, opt -> telegramViewModel.resolveAskUiBlock(activeChat.id, msgId, opt) },
                        onOpenUrl = openUrl,
                        onInChatSearchNext = telegramViewModel::nextInChatSearchMatch,
                        onInChatSearchPrev = telegramViewModel::prevInChatSearchMatch,
                        onConsumeJumpToMessage = telegramViewModel::clearPendingJumpToMessage,
                        onRequestMediaCache = { mediaId, mime -> telegramViewModel.ensureMediaCached(mediaId, mime) },
                        onSelectReasoningEffort = telegramViewModel::setSelectedReasoningEffort,
                        onSubmitAskUiForm = { msgId, vals ->
                            telegramViewModel.submitAskUiResponse(activeChat.id, msgId, optionId = null, formValues = vals)
                        },
                        onReconnectConnector = { connId ->
                            telegramViewModel.reconnectMarketplaceConnection(connId, targetChatId = activeChat.id.toLongOrNull())
                        },
                        onUpdateLocalCardStatus = { cardId, nextStatus ->
                            activeChat.id.toLongOrNull()?.let { cid ->
                                telegramViewModel.updateLocalCardStatus(cid, cardId, nextStatus)
                            }
                        },
                        onDeleteLocalCard = { cardId ->
                            activeChat.id.toLongOrNull()?.let { cid ->
                                telegramViewModel.deleteLocalCard(cid, cardId)
                            }
                        },
                        onCreateTopic = { title -> telegramViewModel.createOrOpenSideTopic(activeChat.id, title) },
                        onDeleteTopic = { tid -> telegramViewModel.deleteLocalForumTopic(activeChat.id, tid) },
                        onBranchSideThread = { msg -> telegramViewModel.branchSideThreadFromMessage(activeChat.id, msg) },
                        onToggleQueuePaused = { telegramViewModel.toggleQueuePaused(activeChat.id) },
                        onStopMultiBotLoop = { telegramViewModel.stopMultiBotFloorLoop(activeChat.id) },
                        onResumeMultiBotLoop = { telegramViewModel.resumeMultiBotFloorLoop(activeChat.id) },
                        onFetchInstantView = telegramViewModel::fetchInstantView,
                        onCloseInstantView = telegramViewModel::closeInstantView,
                        onSendScheduledMessage = { txt, whenMs, online ->
                            telegramViewModel.sendScheduledMessage(activeChat.id, txt, whenMs, online)
                        },
                        onSendScheduledNow = { msgId -> telegramViewModel.sendScheduledMessageNow(activeChat.id, msgId) },
                        onRefreshScheduledMessages = { telegramViewModel.refreshScheduledMessages(activeChat.id) },
                        onStartHandsFreeRecording = { telegramViewModel.startHandsFreeVoiceRecording(activeChat.id) },
                        onLockRecording = { telegramViewModel.updateRecordingDrag(0f, -240f) },
                        onRunQueuedMessageNow = { qId -> telegramViewModel.runQueuedMessageNow(activeChat.id, qId) },
                        onMoveQueuedMessageUp = { qId -> telegramViewModel.moveQueuedMessageUp(activeChat.id, qId) },
                        onClearQueuedMessages = { telegramViewModel.clearQueuedMessages(activeChat.id) },
                        onToggleTodoItem = { msgId, itemId -> telegramViewModel.toggleTodoItem(activeChat.id, msgId, itemId) },
                        onAppendTodoItem = { msgId, text -> telegramViewModel.appendTodoItem(activeChat.id, msgId, text) },
                        onLoadPollVoters = { pollId -> telegramViewModel.loadPollVoters(pollId) },
                        onUpdateScheduledMessage = { msgId, newText, newMs ->
                            telegramViewModel.updateScheduledMessage(activeChat.id, msgId, newText, newMs)
                        },
                        onDeleteScheduledMessage = { msgId -> telegramViewModel.deleteScheduledMessage(activeChat.id, msgId) },
                        onLoadJoinRequests = { telegramViewModel.loadJoinRequests(activeChat.id) },
                        onDecideJoinRequest = { uid, approve -> telegramViewModel.decideJoinRequest(activeChat.id, uid, approve) },
                        onLoadAdminLog = { telegramViewModel.loadAdminLog(activeChat.id) },
                        onLoadChatBoosts = { telegramViewModel.loadChatBoosts(activeChat.id) },
                        onBoostChat = { telegramViewModel.boostChat(activeChat.id) },
                        onLoadSharedMedia = { mediaType -> telegramViewModel.loadSharedMedia(activeChat.id, mediaType) },
                        onAddSavedTag = { msgId, tag -> telegramViewModel.addSavedTag(activeChat.id, msgId, tag) },
                        onReportMessage = { msgId, reason ->
                            telegramViewModel.reportContent(targetType = "message", targetId = msgId, reason = reason)
                        },
                        onQueryInlineBot = { botUser, q -> telegramViewModel.queryBotInline(botUser, q, activeChat.id) },
                        onSelectInlineResult = { res -> telegramViewModel.enqueueOrSendMessage(activeChat.id, res.sendText) },
                        onClearInlineResults = telegramViewModel::clearInlineBotResults,
                        onDismissCallbackAlert = telegramViewModel::dismissCallbackAlert,
                        onDismissMiniAppControlBanner = telegramViewModel::dismissMiniAppControlBanner,
                        onUpdateChatPermissions = { perms -> telegramViewModel.updateChatPermissions(activeChat.id, perms) },
                        onRestrictChatMember = { uid, rights -> telegramViewModel.restrictChatMember(activeChat.id, uid, rights) },
                        onTransferChatOwnership = { uid, pwd -> telegramViewModel.transferChatOwnership(activeChat.id, uid, pwd) },
                        onForkSession = telegramViewModel::forkAgentSession,
                        onDiffSession = telegramViewModel::diffAgentSession,
                        onRevertSession = telegramViewModel::revertAgentSession,
                        onUnrevertSession = telegramViewModel::unrevertAgentSession,
                        onShareSession = telegramViewModel::shareAgentSession,
                        onSetSessionMode = telegramViewModel::setAgentSessionMode,
                        onSetSessionGoal = telegramViewModel::setAgentSessionGoal,
                    )
                }

                Row(modifier = Modifier.fillMaxSize()) {
                    // Persistent 76dp Tablet Navigation Rail on >=700dp (mutually exclusive with phone bottom bar!)
                    if (layoutSpec.showTabletNavigationRail) {
                        AppleTabletNavigationRail(
                            activeTab = activeTab,
                            unreadMessagesCount = totalUnread,
                            activeAccount = state.activeAccount,
                            showSplitToggle = layoutSpec.showWideSplitPane,
                            splitRailCollapsed = state.splitPaneRailCollapsed,
                            reducedMotion = reducedMotion,
                            onOpenWorkspaceDrawer = { telegramViewModel.setWorkspaceDrawerOpen(true) },
                            onToggleSplitRail = telegramViewModel::toggleSplitPaneRail,
                            onSelectTab = selectShellTab,
                            onOpenAccountSwitcher = { showRailAccountSwitcher = true },
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .width(0.75.dp)
                                .background(palette.groupedBorder),
                        )
                    }

                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {

                        // Minimized MiniApp PiP Banner (crisp vector icon, zero raw emoji)
                        if (state.miniAppPip.minimized && state.subScreen != TelegramSubScreen.GLOBAL_DHARMA) {
                            Surface(
                                color = palette.cardBg,
                                shadowElevation = 2.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .statusBarsPadding()
                                    .clickable { telegramViewModel.restoreMiniAppFromPip() }
                                    .testTag("telegram-miniapp-pip-banner"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TelegramIcon(TelegramGlyph.DHARMA_WHEEL, tint = palette.goldMerit, size = 18.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "${state.miniAppPip.appTitle} · ${state.miniAppPip.statusText}",
                                        color = palette.primaryText,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = telegramViewModel::dismissMiniAppPip) {
                                        Text(uiStrings.done, color = palette.topBarActionColor, fontSize = 12.sp)
                                    }
                                }
                            }
                            TelegramHairlineDivider()
                        }

                        // Main Content Area — Adaptive 2-Column Split (>= 700dp) OR Animated Phone Transitions (< 700dp)
                        val shellPaneKey = if (layoutSpec.showWideSplitPane) "SPLIT_HOME_CHAT" else state.subScreen.name
                        AnimatedContent(
                            targetState = shellPaneKey,
                            transitionSpec = {
                                val rootKeys = setOf(
                                    TelegramSubScreen.HOME.name,
                                    TelegramSubScreen.CONTACTS.name,
                                    TelegramSubScreen.BOTFATHER.name,
                                    TelegramSubScreen.SETTINGS.name,
                                )
                                val isPushingDetail = initialState in rootKeys && targetState !in rootKeys
                                val isPoppingToRoot = initialState !in rootKeys && targetState in rootKeys
                                if (reducedMotion || layoutSpec.isTablet) {
                                    fadeIn(snap(0)) togetherWith fadeOut(snap(0))
                                } else if (isPushingDetail) {
                                    (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(120))) togetherWith
                                        (slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it / 4 } + fadeOut(tween(180)))
                                } else if (isPoppingToRoot) {
                                    (slideInHorizontally(tween(250, easing = FastOutSlowInEasing)) { -it / 4 } + fadeIn(tween(160))) togetherWith
                                        (slideOutHorizontally(tween(250, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(140)))
                                } else {
                                    fadeIn(tween(130)) togetherWith fadeOut(tween(90))
                                }
                            },
                            label = "shellPaneTransition",
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        ) { paneKey ->
                            if (paneKey == "SPLIT_HOME_CHAT") {
                                Row(modifier = Modifier.fillMaxSize()) {
                                    if (state.splitPaneRailCollapsed) {
                                        // 76dp OpenBot Collapsed Plush Chat Avatar Rail
                                        Column(
                                            modifier = Modifier
                                                .fillMaxHeight()
                                                .width(76.dp)
                                                .background(palette.topBarBackground)
                                                .statusBarsPadding()
                                                .padding(vertical = 10.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .background(palette.inputBg)
                                                .clickable { telegramViewModel.toggleSplitPaneRail() },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            TelegramIcon(TelegramGlyph.CHEVRON_RIGHT, tint = palette.primaryText, size = 18.dp)
                                        }
                                        LazyColumn(
                                            modifier = Modifier.weight(1f),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            items(state.chats.filterNot { it.isArchived }, key = { "rail-${it.id}" }) { chat ->
                                                val sel = chat.id == state.activeChatId
                                                Box(
                                                    modifier = Modifier
                                                        .size(50.dp)
                                                        .clip(CircleShape)
                                                        .border(
                                                            width = if (sel) 2.dp else 0.dp,
                                                            color = if (sel) palette.primaryAccent else Color.Transparent,
                                                            shape = CircleShape,
                                                        )
                                                        .clickable { telegramViewModel.openChat(chat.id) },
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    TelegramAvatar(
                                                        idSeed = chat.id,
                                                        title = chat.title,
                                                        size = 44.dp,
                                                        kind = chat.kind,
                                                        isBot = chat.isBot,
                                                        avatarShape = chat.avatarShape,
                                                        avatarColor = chat.avatarColor,
                                                        avatarExpression = chat.avatarExpression,
                                                        botExecutionState = chat.botExecutionState,
                                                        ringKind = if (sel) SidebarPlushRingKind.SELECTED else SidebarPlushRingKind.DEFAULT,
                                                        reducedMotion = reducedMotion,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    Box(modifier = Modifier.fillMaxHeight().width(340.dp)) {
                                        renderHomePane()
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(10.dp)
                                                .size(32.dp)
                                                .clip(CircleShape)
                                                .background(palette.groupedRowBg)
                                                .clickable { telegramViewModel.toggleSplitPaneRail() },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            TelegramIcon(TelegramGlyph.CHEVRON_LEFT, tint = palette.primaryText, size = 16.dp)
                                        }
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .width(0.75.dp)
                                        .background(palette.groupedBorder),
                                )
                                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                    val splitChat = state.activeChat ?: state.chats.firstOrNull { !it.isArchived }
                                    if (splitChat != null) {
                                        renderActiveChatPane(splitChat)
                                    } else {
                                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            Text(
                                                text = if (isZh) "选择一个对话开始交流" else "Select a conversation",
                                                color = palette.groupedSecondaryText,
                                                fontSize = 15.sp,
                                            )
                                        }
                                    }
                                }
                            }
                            } else {
                                val targetScreen = runCatching { TelegramSubScreen.valueOf(paneKey) }.getOrDefault(state.subScreen)
                                when (targetScreen) {
                                    TelegramSubScreen.HOME -> {
                                        renderHomePane()
                                    }

                                    TelegramSubScreen.CHAT -> {
                                        // Exit-race guard: use lastActiveChat while CHAT animates out to HOME
                                        val activeChat = state.activeChat ?: lastActiveChat
                                        if (activeChat == null) {
                                            LaunchedEffect(Unit) { telegramViewModel.closeChat() }
                                        } else {
                                            renderActiveChatPane(activeChat)
                                        }
                                    }

                            TelegramSubScreen.MARKETPLACE -> {
                                MarketplaceScreen(
                                    state = state,
                                    palette = palette,
                                    isZh = isZh,
                                    onBack = { telegramViewModel.navigateTo(TelegramSubScreen.HOME) },
                                    onRefresh = { telegramViewModel.refreshMarketplace() },
                                    onSearchChange = telegramViewModel::updateMarketplaceSearch,
                                    onFilterKind = telegramViewModel::setMarketplaceFilterKind,
                                    onSelectCategory = telegramViewModel::setMarketplaceCategory,
                                    onToggleInstalledOnly = telegramViewModel::setMarketplaceInstalledOnly,
                                    onConnectApp = telegramViewModel::connectMarketplaceApp,
                                    onDisconnectApp = telegramViewModel::disconnectMarketplaceApp,
                                    onProbeApp = telegramViewModel::probeMarketplaceApp,
                                    onStartOAuth = { app -> telegramViewModel.startMarketplaceOAuth(app) },
                                    onCancelOAuth = telegramViewModel::cancelMarketplaceOAuth,
                                    onInstallAgent = { ag -> telegramViewModel.installMarketplaceAgent(ag) },
                                    onInstallSkill = { sk -> telegramViewModel.installMarketplaceSkill(sk) },
                                    onTryPrompt = telegramViewModel::tryMarketplacePromptInChat,
                                    onDiagnoseApp = { appId -> telegramViewModel.diagnoseMarketplaceConnection(appId) },
                                    onReconnectApp = { appId -> telegramViewModel.reconnectMarketplaceConnection(appId) },
                                    onOpenContentHub = { telegramViewModel.navigateTo(TelegramSubScreen.CONTENT_HUB) },
                                )
                            }

                            TelegramSubScreen.USAGE_CREDITS -> {
                                UsageAndCreditsScreen(
                                    state = state,
                                    palette = palette,
                                    isZh = isZh,
                                    onBack = { telegramViewModel.navigateTo(TelegramSubScreen.HOME) },
                                    onSelectRangeDays = telegramViewModel::setUsageRangeDays,
                                    onRefresh = { telegramViewModel.refreshUsageAndCredits() },
                                    onOpenBilling = { telegramViewModel.navigateTo(TelegramSubScreen.BILLING_SUBSCRIPTIONS) },
                                )
                            }

                            TelegramSubScreen.ROUTINES_TASKS -> {
                                RoutinesAndTasksScreen(
                                    state = state,
                                    palette = palette,
                                    isZh = isZh,
                                    onBack = { telegramViewModel.navigateTo(TelegramSubScreen.HOME) },
                                    onRefresh = telegramViewModel::refreshRoutinesAndTasks,
                                    onCreateRoutine = { n, s, p -> telegramViewModel.createRoutineCron(n, s, p) },
                                    onToggleRoutine = telegramViewModel::toggleRoutineCron,
                                    onRunRoutine = telegramViewModel::runRoutineCronNow,
                                    onDeleteRoutine = telegramViewModel::deleteRoutineCron,
                                    onDecideApproval = telegramViewModel::decideServerApproval,
                                    onApproveTask = telegramViewModel::approveServerBackgroundTask,
                                    onWakeTask = telegramViewModel::wakeBackgroundTask,
                                    onStopTask = telegramViewModel::stopBackgroundTask,
                                    onInspectTask = { task ->
                                        when {
                                            task.kind == BackgroundTaskKind.MIKA_PHONE ->
                                                telegramViewModel.navigateTo(TelegramSubScreen.MIKA_WORKSPACE)
                                            !task.chatId.isNullOrBlank() ->
                                                telegramViewModel.openChat(task.chatId)
                                            else ->
                                                telegramViewModel.navigateTo(TelegramSubScreen.ORCA_WORKSPACE)
                                        }
                                    },
                                    onRefreshWorkflows = telegramViewModel::refreshWorkflows,
                                    onCreateOrUpdateWorkflow = { id, name, desc, sched, tz, mode, defJson, enabled ->
                                        telegramViewModel.createOrUpdateWorkflow(
                                            id = id,
                                            name = name,
                                            description = desc,
                                            schedule = sched,
                                            timezone = tz,
                                            executionMode = mode,
                                            definitionJson = defJson,
                                            enabled = enabled,
                                        )
                                    },
                                    onValidateWorkflow = telegramViewModel::validateWorkflow,
                                    onDeleteWorkflow = telegramViewModel::deleteWorkflow,
                                    onRunWorkflow = telegramViewModel::runWorkflow,
                                    onPauseOrResumeWorkflow = telegramViewModel::pauseOrResumeWorkflow,
                                    onLoadWorkflowRuns = telegramViewModel::loadWorkflowRuns,
                                    onResumeWorkflowRunCheckpoint = telegramViewModel::resumeWorkflowRunCheckpoint,
                                    onPreviewSchedule = telegramViewModel::previewSchedule,
                                    onLoadCronHistory = telegramViewModel::loadCronHistory,
                                )
                            }

                            TelegramSubScreen.COMMUNITY -> {
                                CommunityHubScreen(
                                    state = state,
                                    isZh = isZh,
                                    onBack = { telegramViewModel.navigateTo(TelegramSubScreen.HOME) },
                                    onSelectThemeMode = telegramViewModel::setCommunityTheme,
                                    onRefreshFeeds = telegramViewModel::refreshCommunityFeeds,
                                    onLoadFeed = { feedUri, cursor, append, listId ->
                                        telegramViewModel.loadCommunityFeed(
                                            feedUri = feedUri,
                                            cursor = cursor,
                                            append = append,
                                            listId = listId,
                                        )
                                    },
                                    onLoadThread = telegramViewModel::loadPostThread,
                                    onCreatePost = { text, replyTo, quoteUri, threadgate, postgate ->
                                        telegramViewModel.createCommunityPost(
                                            text = text,
                                            replyToUri = replyTo,
                                            quoteUri = quoteUri,
                                            threadgate = threadgate,
                                            postgate = postgate,
                                        )
                                    },
                                    onDeletePost = telegramViewModel::deleteCommunityPost,
                                    onToggleLike = telegramViewModel::toggleCommunityLike,
                                    onToggleRepost = telegramViewModel::toggleCommunityRepost,
                                    onToggleBookmark = telegramViewModel::toggleCommunityBookmark,
                                    onRefreshNotifications = { telegramViewModel.refreshCommunityNotifications() },
                                    onSearch = { q -> telegramViewModel.searchCommunity(q) },
                                    onLoadProfile = telegramViewModel::loadCommunityProfile,
                                    onToggleFollow = telegramViewModel::toggleCommunityFollow,
                                    onRefreshBookmarks = telegramViewModel::refreshCommunityBookmarks,
                                    onRefreshLists = { telegramViewModel.refreshCommunityLists() },
                                    onRefreshBots = telegramViewModel::refreshCommunityBots,
                                    onReportContent = telegramViewModel::reportCommunityContent,
                                    onChatWithBot = { bot ->
                                        telegramViewModel.openBotByUsername(
                                            username = bot.handle,
                                            displayName = bot.displayName,
                                            description = bot.description,
                                            botUserId = bot.chatBotId,
                                            avatarShape = bot.avatarShape,
                                            avatarColor = bot.avatarColor,
                                        )
                                    },
                                    onOpenUrl = openUrl,
                                    onLoadServerMediaBlob = telegramViewModel::loadMediaBlob,
                                    onShowToast = telegramViewModel::showToastBanner,
                                    onTranslatePost = telegramViewModel::translateCommunityPost,
                                    onSelectCommunityTab = telegramViewModel::selectCommunityTab,
                                    onRefreshTrendingAndAlgoPrefs = telegramViewModel::refreshCommunityTrendingAndAlgoPrefs,
                                    onUpdateCommunityAlgoPrefs = telegramViewModel::updateCommunityAlgoPrefs,
                                )
                            }

                            TelegramSubScreen.BILLING_SUBSCRIPTIONS -> {
                                BillingSubscriptionHubScreen(
                                    state = state,
                                    palette = palette,
                                    isZh = isZh,
                                    onBack = { telegramViewModel.navigateTo(TelegramSubScreen.SETTINGS) },
                                    onRefresh = {
                                        telegramViewModel.refreshBillingOverview()
                                        telegramViewModel.refreshBudgets()
                                        telegramViewModel.refreshApiKeys()
                                        telegramViewModel.refreshByokProviders()
                                        telegramViewModel.refreshGoUsage()
                                    },
                                    onCheckoutSubscription = { planId, rail, seats ->
                                        telegramViewModel.checkoutSubscription(planId, rail, seats)
                                    },
                                    onCheckoutCredits = { amountCents, rail ->
                                        telegramViewModel.checkoutCredits(amountCents, rail)
                                    },
                                    onVerifyGooglePlayIap = telegramViewModel::verifyGooglePlayIap,
                                    onPayWithCredit = telegramViewModel::paySubscriptionWithCredit,
                                    onCancelSubscription = telegramViewModel::cancelSubscription,
                                    onUpdateExtraUsage = telegramViewModel::updateExtraUsage,
                                    onUpdateAutoRecharge = telegramViewModel::updateAutoRecharge,
                                    onRedeemCode = telegramViewModel::redeemBillingCode,
                                    onUpsertBudget = { name, limitCents, policyId, alertPct ->
                                        telegramViewModel.upsertBudget(
                                            name = name,
                                            monthlyLimitCents = limitCents,
                                            policyId = policyId,
                                            alertThresholdPct = alertPct,
                                        )
                                    },
                                    onDeleteBudget = telegramViewModel::deleteBudget,
                                    onCreateApiKey = { name, scopes, expiresDays ->
                                        telegramViewModel.createApiKey(name, scopes, expiresDays)
                                    },
                                    onRevokeApiKey = telegramViewModel::revokeApiKey,
                                    onUpsertByok = { slug, protocol, baseUrl, apiKey, displayName, models ->
                                        telegramViewModel.upsertByokProvider(slug, protocol, baseUrl, apiKey, displayName, models)
                                    },
                                    onDeleteByok = telegramViewModel::deleteByokProvider,
                                    onExportCsv = telegramViewModel::exportBillingUsageCsv,
                                    onClearLastCreatedApiKeySecret = telegramViewModel::clearLastCreatedApiKeySecret,
                                    onClearLastCheckoutUrl = telegramViewModel::clearLastCheckoutUrl,
                                    onClearLastExportedCsv = telegramViewModel::clearLastExportedCsv,
                                    onOpenInChatBrowser = { u -> telegramViewModel.openInChatBrowser(u) },
                                    onOpenUsageAnalytics = { telegramViewModel.navigateTo(TelegramSubScreen.USAGE_CREDITS) },
                                    onShowToast = telegramViewModel::showToastBanner,
                                    onOpenBillingPortal = telegramViewModel::openBillingPortal,
                                    onRefreshGoUsage = telegramViewModel::refreshGoUsage,
                                )
                            }

                            TelegramSubScreen.CONTENT_HUB -> {
                                ContentHubScreen(
                                    state = state,
                                    palette = palette,
                                    isZh = isZh,
                                    onBack = { telegramViewModel.navigateTo(TelegramSubScreen.HOME) },
                                    onLoadCatalog = telegramViewModel::loadCatalog,
                                    onUpdateCatalogItemState = telegramViewModel::updateCatalogItemState,
                                    onLoadLeaderboard = { id -> telegramViewModel.loadCatalogLeaderboard(id) },
                                    onSubmitReview = telegramViewModel::submitCatalogReview,
                                    onSetNowPlayingTrack = telegramViewModel::setNowPlayingTrack,
                                    onRefreshCreations = telegramViewModel::refreshCreations,
                                    onCreateCreation = telegramViewModel::createCreation,
                                    onUpdateCreation = { id, title, summary ->
                                        telegramViewModel.updateCreation(id, title = title, summary = summary)
                                    },
                                    onSubmitCreationReview = telegramViewModel::submitCreationForReview,
                                    onUnpublishCreation = telegramViewModel::unpublishCreation,
                                    onOpenGlobalDharma = { telegramViewModel.navigateTo(TelegramSubScreen.GLOBAL_DHARMA) },
                                    onOpenMiniAppPluginId = onOpenMiniAppPluginId,
                                    onPlayOrToggleMusicTrack = telegramViewModel::playOrToggleCatalogMusicTrack,
                                    onRefreshFappCatalog = telegramViewModel::refreshFappCatalog,
                                    onInstallFapp = telegramViewModel::installFappPackage,
                                    onConfirmFappPermissionDiff = telegramViewModel::confirmFappPermissionDiff,
                                    onUninstallFapp = telegramViewModel::uninstallFapp,
                                    onSyncFapp = telegramViewModel::syncFappState,
                                )
                            }

                            TelegramSubScreen.ORCA_WORKSPACE -> {
                                OrcaWorkspaceScreen(
                                    state = state,
                                    palette = palette,
                                    isZh = isZh,
                                    onBack = { telegramViewModel.navigateTo(TelegramSubScreen.BOTFATHER) },
                                    onRefresh = {
                                        telegramViewModel.refreshRoutinesAndTasks()
                                        telegramViewModel.refreshMikaSnapshot()
                                        telegramViewModel.refreshOrcaInbox()
                                    },
                                    onToggleFyiCollapsed = telegramViewModel::toggleOrcaFyiCollapsed,
                                    onDecideInboxItem = telegramViewModel::handleOrcaInboxDecision,
                                    onOpenChat = { cid -> telegramViewModel.openChat(cid) },
                                    onCreateBotFromTemplate = { tpl ->
                                        telegramViewModel.createFabushiBot(
                                            displayName = if (isZh) tpl.nameZh else tpl.nameEn,
                                            username = tpl.handleHint,
                                            description = if (isZh) tpl.descriptionZh else tpl.descriptionEn,
                                            avatarShape = tpl.avatarShape,
                                            avatarColor = tpl.avatarColor,
                                            openAfterCreate = true,
                                            avatarExpression = tpl.avatarExpression,
                                            initialDraftPrompt = if (isZh) tpl.starterPromptZh else tpl.starterPromptEn,
                                        )
                                    },
                                    onOpenBot = telegramViewModel::openBotChat,
                                    onHandoffToBot = telegramViewModel::handoffToBot,
                                    onOpenRoutines = { telegramViewModel.navigateTo(TelegramSubScreen.ROUTINES_TASKS) },
                                )
                            }

                            TelegramSubScreen.CONTACTS -> {
                                TelegramContactsScreen(
                                    contacts = state.serverContacts,
                                    chats = state.chats,
                                    isAuthenticated = state.isAuthenticated,
                                    onOpenContact = { contact ->
                                        val existingChat = contact.chatId?.toString()?.let { cid ->
                                            state.chats.firstOrNull { it.id == cid }
                                        } ?: state.chats.firstOrNull { it.peerUserId == contact.userId }
                                        val resolvedId = existingChat?.id ?: contact.chatId?.toString()
                                        if (resolvedId != null) {
                                            telegramViewModel.openChat(
                                                chatId = resolvedId,
                                                provisionalTitle = contact.displayName.ifBlank { contact.username },
                                                provisionalUsername = contact.username,
                                                provisionalPeerUserId = contact.userId,
                                                provisionalBio = contact.bio.ifBlank { null },
                                            )
                                        } else {
                                            telegramViewModel.addContactByUsername(contact.username.ifBlank { contact.displayName })
                                        }
                                    },
                                    onAddContact = { username -> telegramViewModel.addContactByUsername(username) },
                                    onDeleteContact = { uid -> telegramViewModel.deleteContact(uid) },
                                    onRefreshContacts = telegramViewModel::refreshContacts,
                                    onNewGroup = { createDialogKind = ConversationKind.GROUP },
                                    onNewSecret = { createDialogKind = ConversationKind.SECRET },
                                )
                            }

                            TelegramSubScreen.BOTFATHER,
                            TelegramSubScreen.HERMES_STUDIO -> {
                                BotFatherWorkspaceScreen(
                                    existingBots = state.chats.filter { it.isBot },
                                    fabushiBots = state.fabushiBots,
                                    mikaSnapshot = state.mikaSnapshot,
                                    lastCreatedBotToken = state.lastCreatedBotToken,
                                    isAuthenticated = state.isAuthenticated,
                                    onOpenBot = telegramViewModel::openBotChat,
                                    onOpenBotChat = { id -> telegramViewModel.openChat(id) },
                                    onOpenBotByUsername = { u, name, desc ->
                                        telegramViewModel.openBotByUsername(username = u, displayName = name, description = desc)
                                    },
                                    onOpenMikaWorkspace = { telegramViewModel.navigateTo(TelegramSubScreen.MIKA_WORKSPACE) },
                                    onCreateBot = { name, desc, handle ->
                                        telegramViewModel.createFabushiBot(
                                            displayName = name,
                                            username = handle,
                                            description = desc,
                                            openAfterCreate = true,
                                        )
                                    },
                                    onBotFatherNlCreate = { prompt ->
                                        telegramViewModel.botfatherNlCreate(prompt = prompt, openAfterCreate = true)
                                    },
                                    onRefreshBots = telegramViewModel::refreshServerBots,
                                    onBack = { telegramViewModel.navigateTo(TelegramSubScreen.HOME) },
                                    onOpenMarketplace = { telegramViewModel.navigateTo(TelegramSubScreen.MARKETPLACE) },
                                    onOpenUsage = { telegramViewModel.navigateTo(TelegramSubScreen.USAGE_CREDITS) },
                                    onOpenRoutines = { telegramViewModel.navigateTo(TelegramSubScreen.ROUTINES_TASKS) },
                                    orcaInboxState = state.orcaInboxState,
                                    onOpenOrca = { telegramViewModel.navigateTo(TelegramSubScreen.ORCA_WORKSPACE) },
                                    onOpenCommunity = { telegramViewModel.navigateTo(TelegramSubScreen.COMMUNITY) },
                                    onOpenContentHub = { telegramViewModel.navigateTo(TelegramSubScreen.CONTENT_HUB) },
                                    onOpenBilling = { telegramViewModel.navigateTo(TelegramSubScreen.BILLING_SUBSCRIPTIONS) },
                                    onApproveOrcaItem = telegramViewModel::handleOrcaInboxDecision,
                                )
                            }

                            TelegramSubScreen.SETTINGS,
                            TelegramSubScreen.MAGPIE_GATEWAY -> {
                                val effectiveState = if (state.subScreen == TelegramSubScreen.MAGPIE_GATEWAY) {
                                    state.copy(settingsPage = TelegramSettingsPage.AI_PROVIDERS)
                                } else state
                                TelegramSettingsScreen(
                                    state = effectiveState,
                                    updateState = updateState,
                                    onSelectPage = { p ->
                                        telegramViewModel.navigateTo(TelegramSubScreen.SETTINGS, p)
                                    },
                                    onUpdateProfile = telegramViewModel::updateProfile,
                                    onUpdateTheme = telegramViewModel::updateThemeSettings,
                                    onConfigurePasscode = telegramViewModel::configurePasscode,
                                    onDisablePasscode = telegramViewModel::disablePasscode,
                                    onLockAppNow = telegramViewModel::lockAppNow,
                                    onClearLocalMediaCache = telegramViewModel::clearLocalMediaCache,
                                    onUpsertCustomFolder = telegramViewModel::upsertCustomFolder,
                                    onDeleteCustomFolder = telegramViewModel::deleteCustomFolder,
                                    onUpdatePowerAndNotifications = telegramViewModel::updatePowerAndNotificationPrefs,
                                    onUpdateLanguageAndTranslate = telegramViewModel::updateLanguageAndTranslate,
                                    onConfigureServerEndpoint = telegramViewModel::configureServerEndpoint,
                                    onOpenTonWallet = { telegramViewModel.navigateTo(TelegramSubScreen.TON_WALLET) },
                                    onOpenGlobalDharma = { telegramViewModel.navigateTo(TelegramSubScreen.GLOBAL_DHARMA) },
                                    onSetMagpieStrategy = telegramViewModel::setMagpieStrategy,
                                    onConfigureAiProvider = { id, key -> telegramViewModel.configureMagpieProvider(id, key) },
                                    onSyncModelsDev = telegramViewModel::syncModelsDevCatalog,
                                    onCheckForUpdates = onCheckForUpdates,
                                    onDownloadAndInstallUpdate = onDownloadAndInstallUpdate,
                                    onInitSplitKeyVault = telegramViewModel::initSplitKeyVault,
                                    onRequestDeviceVaultSync = telegramViewModel::requestDeviceVaultSync,
                                    onRefreshSessions = telegramViewModel::refreshSessions,
                                    onRevokeSession = telegramViewModel::revokeSession,
                                    onRevokeOtherSessions = telegramViewModel::revokeOtherSessions,
                                    onSignOut = telegramViewModel::signOutToAuthWizard,
                                    onBackToHome = { telegramViewModel.navigateTo(TelegramSubScreen.HOME) },
                                    onOpenMarketplace = { telegramViewModel.navigateTo(TelegramSubScreen.MARKETPLACE) },
                                    onOpenUsage = { telegramViewModel.navigateTo(TelegramSubScreen.USAGE_CREDITS) },
                                    onOpenRoutines = { telegramViewModel.navigateTo(TelegramSubScreen.ROUTINES_TASKS) },
                                    onOpenWhatsNew = { telegramViewModel.setWhatsNewVisible(true) },
                                    onValidateCustomTheme = telegramViewModel::validateCustomThemeJson,
                                    onSaveCustomTheme = { json -> telegramViewModel.saveCustomThemeJson(json) },
                                    onDeleteCustomTheme = telegramViewModel::deleteCustomTheme,
                                    onRefreshCustomThemes = telegramViewModel::refreshCustomThemes,
                                    onSwitchAccount = telegramViewModel::switchAccount,
                                    onAddAccount = { name, phone, user -> telegramViewModel.addAccount(name, phone, user) },
                                    onOpenBilling = { telegramViewModel.navigateTo(TelegramSubScreen.BILLING_SUBSCRIPTIONS) },
                                    onOpenCommunity = { telegramViewModel.navigateTo(TelegramSubScreen.COMMUNITY) },
                                    onOpenContentHub = { telegramViewModel.navigateTo(TelegramSubScreen.CONTENT_HUB) },
                                    onOpenOrca = { telegramViewModel.navigateTo(TelegramSubScreen.ORCA_WORKSPACE) },
                                    onIssueMcpGrant = telegramViewModel::issueRemoteMcpGrant,
                                    onRevokeMcpGrant = telegramViewModel::revokeRemoteMcpGrant,
                                    onRefreshIntegrations = telegramViewModel::refreshIntegrations,
                                    onConnectIntegrationApiKey = telegramViewModel::connectIntegrationApiKey,
                                    onActivateCredential = telegramViewModel::activateCredential,
                                    onDeleteCredential = telegramViewModel::deleteCredential,
                                    onRefreshExtensionSignIn = telegramViewModel::refreshExtensionSignInRequests,
                                    onAnswerExtensionSignIn = telegramViewModel::answerExtensionSignIn,
                                    onDenyExtensionSignIn = telegramViewModel::denyExtensionSignIn,
                                    onClearExtensionSignInSnooze = telegramViewModel::clearExtensionSignInSnooze,
                                )
                            }

                            TelegramSubScreen.TON_WALLET -> {
                                TonWalletScreen(
                                    walletState = state.tonWallet,
                                    onCreateNewWallet = telegramViewModel::createNewTonWallet,
                                    onImportMnemonic = telegramViewModel::importTonMnemonic,
                                    onSendTon = telegramViewModel::sendTonTransfer,
                                    onSwapTonToUsdt = telegramViewModel::swapTonToUsdt,
                                    onStakeTon = telegramViewModel::stakeTon,
                                    onEmulateTonConnect = telegramViewModel::emulateTonConnectUri,
                                    onResolveTonConnect = telegramViewModel::resolveTonConnect,
                                    onBack = { telegramViewModel.navigateTo(TelegramSubScreen.SETTINGS) },
                                    billingState = state.billingState,
                                    onOpenBilling = { telegramViewModel.navigateTo(TelegramSubScreen.BILLING_SUBSCRIPTIONS) },
                                )
                            }

                            TelegramSubScreen.GLOBAL_DHARMA -> {
                                GlobalDharmaMiniAppScreen(
                                    dharmaState = state.globalDharma,
                                    onSelectCountry = telegramViewModel::selectDharmaCountry,
                                    onOfferDharma = telegramViewModel::offerDharmaToCountry,
                                    onRecordWheelSpin = telegramViewModel::recordPrayerWheelRevolution,
                                    onTapWoodenFish = telegramViewModel::tapWoodenFish,
                                    onCompletePractice = telegramViewModel::completePracticeMinutes,
                                    onAskDharmaAi = telegramViewModel::askDharmaAi,
                                    onMinimizeToPip = telegramViewModel::minimizeGlobalDharmaToPip,
                                    onBack = { telegramViewModel.navigateTo(TelegramSubScreen.SETTINGS) },
                                    uiLanguage = state.uiLanguage,
                                )
                            }

                            TelegramSubScreen.MIKA_WORKSPACE,
                            TelegramSubScreen.CLOUD_COMPUTER -> {
                                if (mikaWorkspaceContent != null) {
                                    mikaWorkspaceContent {
                                        telegramViewModel.navigateTo(TelegramSubScreen.BOTFATHER)
                                    }
                                } else {
                                    BuiltInMikaControlFallbackScreen(
                                        snapshot = state.mikaSnapshot,
                                        onRefresh = telegramViewModel::refreshMikaSnapshot,
                                        onBack = { telegramViewModel.navigateTo(TelegramSubScreen.BOTFATHER) },
                                    )
                                }
                            }

                            TelegramSubScreen.CALLS_HISTORY -> {
                                TelegramCallsHistoryScreen(
                                    onBack = { telegramViewModel.navigateTo(TelegramSubScreen.HOME) },
                                )
                            }
                                }
                            }
                        }

                        // Shell-Docked Unified Background Tasks Bar (suppressed when Chat pane is visible to avoid duplicates!)
                        val showShellBgTasksBar = shouldShowShellBackgroundTasksBar(
                            layoutSpec = layoutSpec,
                            subScreen = state.subScreen,
                            backgroundTasks = state.backgroundTasks,
                        )
                        val activeNowPlaying = state.contentHubState.nowPlaying
                        if (showShellBgTasksBar) {
                            UnifiedBackgroundTasksBar(
                                tasks = state.backgroundTasks,
                                palette = palette,
                                isZh = isZh,
                                applyNavBarsPadding = !layoutSpec.showPhoneBottomBar && activeNowPlaying == null,
                                onWakeTask = telegramViewModel::wakeBackgroundTask,
                                onStopTask = telegramViewModel::stopBackgroundTask,
                                onInspectTask = { task ->
                                    when {
                                        task.kind == BackgroundTaskKind.MIKA_PHONE ->
                                            telegramViewModel.navigateTo(TelegramSubScreen.MIKA_WORKSPACE)
                                        !task.chatId.isNullOrBlank() ->
                                            telegramViewModel.openChat(task.chatId)
                                        else ->
                                            telegramViewModel.navigateTo(TelegramSubScreen.ROUTINES_TASKS)
                                    }
                                },
                            )
                        }

                        // Shell-Docked Persistent Mini Now-Playing Bar (F26)
                        if (activeNowPlaying != null) {
                            ContentHubNowPlayingBar(
                                track = activeNowPlaying,
                                palette = palette,
                                isZh = isZh,
                                applyNavBarsPadding = !layoutSpec.showPhoneBottomBar,
                                onTogglePlay = telegramViewModel::toggleNowPlayingPlayback,
                                onOpenContentHub = { telegramViewModel.navigateTo(TelegramSubScreen.CONTENT_HUB) },
                                onDismiss = telegramViewModel::stopNowPlayingTrack,
                            )
                        }

                        // Persistent 4-Tab Mobile Bottom Bar on < 700dp (mutually exclusive with Tablet Rail!)
                        if (layoutSpec.showPhoneBottomBar) {
                            ApplePersistentBottomTabBar(
                                activeTab = activeTab,
                                unreadMessagesCount = totalUnread,
                                onSelectTab = selectShellTab,
                            )
                        }
                    }
                }

                // Tablet Rail Account Switcher Sheet
                if (showRailAccountSwitcher) {
                    MultiAccountPlushSwitcherSheet(
                        accounts = state.accounts,
                        activeAccountId = state.activeAccountId,
                        onSwitchAccount = { id ->
                            telegramViewModel.switchAccount(id)
                            showRailAccountSwitcher = false
                        },
                        onAddAccount = { name, phone, user -> telegramViewModel.addAccount(name, phone, user) },
                        onDismiss = { showRailAccountSwitcher = false },
                    )
                }

                // Root Overlays
                CreateConversationOrSecretDialog(
                    kind = createDialogKind,
                    onDismiss = { createDialogKind = null },
                    onCreateGroupOrChannel = telegramViewModel::createNewGroupOrChannel,
                    onCreateSecretChat = telegramViewModel::createSecretChat,
                )

                val secretChat = state.secretChatDialogChatId?.let { id -> state.chats.firstOrNull { it.id == id } }
                TelegramSecretChatDialog(
                    chat = secretChat,
                    onVerify = telegramViewModel::markSecretChatVerified,
                    onDismiss = { telegramViewModel.openSecretChatFingerprintDialog(null) },
                    onAccept = telegramViewModel::acceptSecretChat,
                    onRekey = telegramViewModel::rekeySecretChat,
                    onDestroy = telegramViewModel::destroySecretChat,
                    onRefresh = telegramViewModel::refreshSecretChat,
                )

                FabushiFappCatalogSheet(
                    visible = showFappCatalogSheet,
                    fappState = state.fappCatalogState,
                    palette = palette,
                    isZh = isZh,
                    onRefresh = telegramViewModel::refreshFappCatalog,
                    onInstall = telegramViewModel::installFappPackage,
                    onConfirmPermissionDiff = telegramViewModel::confirmFappPermissionDiff,
                    onUninstall = telegramViewModel::uninstallFapp,
                    onSync = telegramViewModel::syncFappState,
                    onDismiss = { showFappCatalogSheet = false },
                )

                state.viewingMediaMessage?.let { mediaMsg ->
                    AndroidMediaViewer(
                        message = mediaMsg.toLegacyChatMessage(),
                        onLoadBlob = telegramViewModel::loadMediaBlob,
                        onClose = { telegramViewModel.openMediaViewer(null) },
                        cachedLocalPath = mediaMsg.mediaBlobId?.let { state.mediaCacheById[it]?.localPath },
                        onToast = telegramViewModel::showToastBanner,
                    )
                }

                // Desktop v2.1.18 + v2.2.6+ OpenBot Mobile Root Overlays
                OpenBotWorkspaceDrawer(
                    visible = state.workspaceDrawerOpen,
                    state = state,
                    palette = palette,
                    isZh = isZh,
                    onDismiss = { telegramViewModel.setWorkspaceDrawerOpen(false) },
                    onOpenMarketplace = { telegramViewModel.navigateTo(TelegramSubScreen.MARKETPLACE) },
                    onOpenUsage = { telegramViewModel.navigateTo(TelegramSubScreen.USAGE_CREDITS) },
                    onOpenRoutines = { telegramViewModel.navigateTo(TelegramSubScreen.ROUTINES_TASKS) },
                    onOpenMika = { telegramViewModel.navigateTo(TelegramSubScreen.MIKA_WORKSPACE) },
                    onOpenBots = { telegramViewModel.navigateTo(TelegramSubScreen.BOTFATHER) },
                    onOpenSettings = { telegramViewModel.navigateTo(TelegramSubScreen.SETTINGS, TelegramSettingsPage.OVERVIEW) },
                    onOpenWhatsNew = { telegramViewModel.setWhatsNewVisible(true) },
                    onOpenCommunity = { telegramViewModel.navigateTo(TelegramSubScreen.COMMUNITY) },
                    onOpenBilling = { telegramViewModel.navigateTo(TelegramSubScreen.BILLING_SUBSCRIPTIONS) },
                    onOpenContentHub = { telegramViewModel.navigateTo(TelegramSubScreen.CONTENT_HUB) },
                    onOpenOrca = { telegramViewModel.navigateTo(TelegramSubScreen.ORCA_WORKSPACE) },
                )

                state.activeContextSheetChatId?.let { ctxChatId ->
                    val usage = state.contextUsageByChat[ctxChatId] ?: telegramViewModel.resolveContextUsageForChat(ctxChatId)
                    ContextUsageSheet(
                        usage = usage,
                        palette = palette,
                        isZh = isZh,
                        onCompactNow = { telegramViewModel.compactChatContext(ctxChatId) },
                        onNewChat = { telegramViewModel.startNewBotChatSession(ctxChatId) },
                        onDismiss = telegramViewModel::closeContextUsageSheet,
                    )
                }

                state.activeTraceModal?.let { trace ->
                    TurnThinkingAndTraceSheet(
                        trace = trace,
                        palette = palette,
                        isZh = isZh,
                        onSearchChange = telegramViewModel::updateTraceSearchQuery,
                        onToggleRootCollapse = telegramViewModel::toggleTraceRootCollapsed,
                        onCycleReplaySpeed = telegramViewModel::cycleTraceReplaySpeed,
                        onDismiss = telegramViewModel::closeTurnTraceSheet,
                    )
                }

                InChatBrowserSheet(
                    browser = state.inChatBrowser,
                    palette = palette,
                    isZh = isZh,
                    onUpdateState = telegramViewModel::updateInChatBrowserState,
                    onDismiss = telegramViewModel::closeInChatBrowser,
                    onResumeBotTakeover = { telegramViewModel.resumeBrowserTakeover() },
                    onShowToast = telegramViewModel::showToastBanner,
                    onReportNavigationFailed = telegramViewModel::reportInChatBrowserNavigationFailed,
                    onReloadBrowser = telegramViewModel::reloadInChatBrowser,
                )

                WhatsNewSheet(
                    visible = state.whatsNewVisible,
                    palette = palette,
                    isZh = isZh,
                    onDismiss = { telegramViewModel.setWhatsNewVisible(false) },
                )

                // Server-Backed Story Viewer Overlay (F33, R11 Story Reply)
                state.viewingStoryId?.let { sid ->
                    state.stories.firstOrNull { it.id == sid }?.let { story ->
                        StoryViewerOverlay(
                            story = story,
                            isZh = isZh,
                            reducedMotion = reducedMotion,
                            onClose = telegramViewModel::closeStory,
                            onReplyStory = telegramViewModel::replyToStory,
                        )
                    }
                }

                // Toast Notification Pill (respects bottom tab bar + shell-docked bars clearance)
                state.toastBanner?.let { banner ->
                    val hasNowPlaying = state.contentHubState.nowPlaying != null
                    val hasShellBgBar = shouldShowShellBackgroundTasksBar(layoutSpec, state.subScreen, state.backgroundTasks)
                    val bottomPad = (if (layoutSpec.showPhoneBottomBar) 74 else 72) +
                        (if (hasNowPlaying) 58 else 0) +
                        (if (hasShellBgBar) 48 else 0)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (palette.isDark) Color(0xEE2C2C2E) else Color(0xEE1C1C1C),
                        shadowElevation = 8.dp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = bottomPad.dp),
                    ) {
                        Text(
                            text = banner,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ApplePersistentBottomTabBar(
    activeTab: AppleShellTab,
    unreadMessagesCount: Int,
    onSelectTab: (AppleShellTab) -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.frostedBarBg)
            .navigationBarsPadding()
            .testTag("apple-bottom-nav-bar"),
    ) {
        TelegramHairlineDivider(color = palette.frostedBarDivider)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val items = listOf(
                Triple(AppleShellTab.MESSAGES, TelegramGlyph.CHAT_BUBBLE, strings.tabMessages),
                Triple(AppleShellTab.CONTACTS, TelegramGlyph.CONTACTS, strings.tabContacts),
                Triple(AppleShellTab.AGENTS, TelegramGlyph.BOT_ROBOT, strings.tabAgents),
                Triple(AppleShellTab.SETTINGS, TelegramGlyph.SETTINGS_GEAR, strings.tabSettings),
            )
            items.forEach { (tab, glyph, label) ->
                val selected = activeTab == tab
                val tint = if (selected) palette.primaryAccent else palette.secondaryText
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectTab(tab) }
                        .padding(vertical = 4.dp)
                        .testTag("apple-tab-${tab.name.lowercase()}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        TelegramIcon(
                            glyph = glyph,
                            tint = tint,
                            size = 23.dp,
                            filled = selected,
                        )
                        if (tab == AppleShellTab.MESSAGES && unreadMessagesCount > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 9.dp, y = (-3).dp)
                                    .clip(CircleShape)
                                    .background(palette.unreadBadgeActive)
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (unreadMessagesCount > 99) "99+" else "$unreadMessagesCount",
                                    color = palette.unreadBadgeContent,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    Text(
                        text = label,
                        style = TelegramTypography.tabLabel,
                        color = tint,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Persistent 76dp Adaptive Tablet Navigation Rail (`F09`, `width >= 700dp`).
 * Mutually exclusive with `ApplePersistentBottomTabBar` so canonical `apple-tab-*` test tags remain unique.
 */
@Composable
private fun AppleTabletNavigationRail(
    activeTab: AppleShellTab,
    unreadMessagesCount: Int,
    activeAccount: TelegramAccount?,
    showSplitToggle: Boolean,
    splitRailCollapsed: Boolean,
    reducedMotion: Boolean,
    onOpenWorkspaceDrawer: () -> Unit,
    onToggleSplitRail: () -> Unit,
    onSelectTab: (AppleShellTab) -> Unit,
    onOpenAccountSwitcher: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val items = listOf(
        Triple(AppleShellTab.MESSAGES, TelegramGlyph.CHAT_BUBBLE, strings.tabMessages),
        Triple(AppleShellTab.CONTACTS, TelegramGlyph.CONTACTS, strings.tabContacts),
        Triple(AppleShellTab.AGENTS, TelegramGlyph.BOT_ROBOT, strings.tabAgents),
        Triple(AppleShellTab.SETTINGS, TelegramGlyph.SETTINGS_GEAR, strings.tabSettings),
    )

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(76.dp)
            .background(palette.frostedBarBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(vertical = 12.dp, horizontal = 6.dp)
            .testTag("tablet-nav-rail"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Workspace Drawer trigger
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.inputBg)
                .clickable(onClick = onOpenWorkspaceDrawer)
                .testTag("tablet-rail-drawer-button"),
            contentAlignment = Alignment.Center,
        ) {
            TelegramIcon(TelegramGlyph.HAMBURGER, tint = palette.topBarActionColor, size = 18.dp)
        }

        if (showSplitToggle) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(palette.inputBg)
                    .clickable(onClick = onToggleSplitRail)
                    .testTag("tablet-rail-split-toggle"),
                contentAlignment = Alignment.Center,
            ) {
                TelegramIcon(
                    glyph = if (splitRailCollapsed) TelegramGlyph.CHEVRON_RIGHT else TelegramGlyph.CHEVRON_LEFT,
                    tint = palette.secondaryText,
                    size = 16.dp,
                )
            }
        }

        Spacer(Modifier.height(4.dp))

        // 4 Primary Destinations (carries apple-bottom-nav-bar + apple-tab-* when bottom bar is hidden on tablet)
        Column(
            modifier = Modifier
                .weight(1f)
                .testTag("apple-bottom-nav-bar"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items.forEach { (tab, glyph, label) ->
                val selected = tab == activeTab
                val tint = if (selected) palette.primaryAccent else palette.secondaryText
                val tag = when (tab) {
                    AppleShellTab.MESSAGES -> "apple-tab-messages"
                    AppleShellTab.CONTACTS -> "apple-tab-contacts"
                    AppleShellTab.AGENTS -> "apple-tab-agents"
                    AppleShellTab.SETTINGS -> "apple-tab-settings"
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) palette.primaryAccent.copy(alpha = 0.14f) else Color.Transparent)
                        .clickable { onSelectTab(tab) }
                        .padding(vertical = 8.dp, horizontal = 4.dp)
                        .testTag(tag),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        TelegramIcon(
                            glyph = glyph,
                            tint = tint,
                            size = 22.dp,
                            filled = selected,
                        )
                        if (tab == AppleShellTab.MESSAGES && unreadMessagesCount > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 8.dp, y = (-3).dp)
                                    .clip(CircleShape)
                                    .background(palette.unreadBadgeActive)
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    text = if (unreadMessagesCount > 99) "99+" else "$unreadMessagesCount",
                                    color = palette.unreadBadgeContent,
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                    Text(
                        text = label,
                        style = TelegramTypography.tabLabel,
                        color = tint,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Bottom Account Plush Switcher (`F10`, R15 borderless floating plush polish)
        Box(
            modifier = Modifier
                .size(44.dp)
                .clickable(onClick = onOpenAccountSwitcher)
                .testTag("tablet-rail-account-switcher"),
            contentAlignment = Alignment.Center,
        ) {
            FlowerFruitPlushAvatar(
                seed = activeAccount?.id ?: "default-account",
                size = 38.dp,
                ringKind = null,
                isDark = palette.isDark,
                reducedMotion = reducedMotion,
            )
        }
    }
}

@Composable
private fun TelegramContactsScreen(
    contacts: List<ServerContactItem>,
    chats: List<TelegramChatItem>,
    isAuthenticated: Boolean,
    onOpenContact: (ServerContactItem) -> Unit,
    onAddContact: (String) -> Unit,
    onDeleteContact: (String) -> Unit,
    onRefreshContacts: () -> Unit,
    onNewGroup: () -> Unit,
    onNewSecret: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    var showAddDialog by remember { mutableStateOf(false) }
    var usernameDraft by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.insetGroupedCanvasBg)
            .testTag("telegram-contacts-screen"),
    ) {
        TelegramNavHeader(
            title = strings.tabContacts,
            leadingContent = {
                Text(
                    text = if (strings.isEnglish) "Refresh" else "刷新",
                    color = palette.topBarActionColor,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Normal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onRefreshContacts)
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                )
            },
            trailingContent = {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable { showAddDialog = true },
                    contentAlignment = Alignment.Center,
                ) {
                    TelegramIcon(TelegramGlyph.PLUS, tint = palette.topBarActionColor, size = 21.dp)
                }
            },
        )

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.insetCardBg,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        ContactQuickActionRow(TelegramGlyph.PLUS, palette.primaryAccent, strings.addContactAction) { showAddDialog = true }
                        TelegramHairlineDivider(Modifier.padding(start = 56.dp))
                        ContactQuickActionRow(TelegramGlyph.CONTACTS, Color(0xFF34C759), strings.newGroupAction, onNewGroup)
                        TelegramHairlineDivider(Modifier.padding(start = 56.dp))
                        ContactQuickActionRow(TelegramGlyph.SECRET_SHIELD, Color(0xFF30B0C7), strings.newSecretChatAction, onNewSecret)
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            if (contacts.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.insetCardBg,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = if (isAuthenticated) {
                                    if (strings.isEnglish) "No Contacts Yet" else "暂无联系人"
                                } else {
                                    if (strings.isEnglish) "Sign in to sync contacts" else "登录服务器账号后同步联系人"
                                },
                                style = TelegramTypography.rowTitle,
                                color = palette.primaryText,
                            )
                            Text(
                                text = if (strings.isEnglish) {
                                    "Tap + in the top right to add someone by @username."
                                } else {
                                    "点击右上角「+」通过 @用户名添加联系人并发起私聊。"
                                },
                                style = TelegramTypography.rowPreview,
                                color = palette.secondaryText,
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(contacts, key = { index, c -> "contact_${index}_${c.userId}" }) { index, c ->
                    val isFirst = index == 0
                    val isLast = index == contacts.lastIndex
                    val shape = RoundedCornerShape(
                        topStart = if (isFirst) 12.dp else 0.dp,
                        topEnd = if (isFirst) 12.dp else 0.dp,
                        bottomStart = if (isLast) 12.dp else 0.dp,
                        bottomEnd = if (isLast) 12.dp else 0.dp,
                    )
                    Surface(
                        shape = shape,
                        color = palette.insetCardBg,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenContact(c) }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TelegramAvatar(
                                    idSeed = c.userId.toString(),
                                    title = c.displayName.ifBlank { c.username },
                                    size = 44.dp,
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = c.displayName.ifBlank { c.username },
                                        style = TelegramTypography.rowTitle,
                                        color = palette.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val sub = listOfNotNull(
                                        c.username.takeIf { it.isNotBlank() }?.let { if (it.startsWith("@")) it else "@$it" },
                                        c.bio.takeIf { it.isNotBlank() },
                                    ).joinToString(" · ")
                                    if (sub.isNotBlank()) {
                                        Text(
                                            text = sub,
                                            style = TelegramTypography.navSubtitle,
                                            color = palette.secondaryText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                TextButton(onClick = { onDeleteContact(c.userId.toString()) }) {
                                    Text(strings.delete, color = palette.destructiveRed, fontSize = 13.sp)
                                }
                            }
                            if (!isLast) {
                                TelegramHairlineDivider(Modifier.padding(start = 70.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            containerColor = palette.modalBg,
            titleContentColor = palette.primaryText,
            textContentColor = palette.primaryText,
            title = { Text(strings.addContactAction) },
            text = {
                OutlinedTextField(
                    value = usernameDraft,
                    onValueChange = { usernameDraft = it },
                    label = { Text(if (strings.isEnglish) "@username or phone" else "@用户名或手机号") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = palette.primaryText,
                        unfocusedTextColor = palette.primaryText,
                        cursorColor = palette.searchCursorColor,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    enabled = usernameDraft.isNotBlank(),
                    onClick = {
                        onAddContact(usernameDraft.trim())
                        usernameDraft = ""
                        showAddDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                ) {
                    Text(if (strings.isEnglish) "Add" else "添加")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) {
                    Text(strings.cancel, color = palette.topBarActionColor)
                }
            },
        )
    }
}

@Composable
private fun ContactQuickActionRow(
    glyph: TelegramGlyph,
    badgeColor: Color,
    title: String,
    onClick: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(badgeColor),
            contentAlignment = Alignment.Center,
        ) {
            TelegramIcon(glyph = glyph, tint = Color.White, size = 15.dp)
        }
        Spacer(Modifier.width(12.dp))
        Text(title, color = palette.primaryText, fontSize = 15.sp, modifier = Modifier.weight(1f))
        TelegramIcon(TelegramGlyph.CHEVRON_RIGHT, tint = palette.hintText, size = 14.dp)
    }
}

@Composable
private fun TelegramCallsHistoryScreen(onBack: () -> Unit) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    BackHandler(onBack = onBack)
    Column(modifier = Modifier.fillMaxSize().background(palette.groupedBackground)) {
        WorkspaceTopBar(
            title = if (strings.isEnglish) "Calls" else "通话记录",
            subtitle = if (strings.isEnglish) "VoIP transport unavailable" else "音视频通话服务暂不可用",
            glyph = TelegramGlyph.PHONE_CALL,
            onBack = onBack,
        )
        Box(modifier = Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
            Text(
                text = if (strings.isEnglish) {
                    "Native WebRTC calling is not enabled on this server. No call records are available."
                } else {
                    "当前服务端未开启原生 WebRTC 音视频通话，暂无通话记录。"
                },
                color = palette.secondaryText,
                fontSize = 14.sp,
            )
        }
    }
}

@Composable
private fun BuiltInMikaControlFallbackScreen(
    snapshot: MikaBridgeUiSnapshot,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val context = LocalContext.current
    BackHandler(onBack = onBack)

    Column(modifier = Modifier.fillMaxSize().background(palette.groupedBackground)) {
        WorkspaceTopBar("Mika 手机操控工作台", if (snapshot.available) "已连接" else "待配置", TelegramGlyph.MIKA_PHONE, onBack)
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.modalBg,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MikaDiagRow("无障碍服务", snapshot.accessibilityEnabled) {
                            runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                        }
                        MikaDiagRow("无线 ADB 配对", snapshot.wirelessAdbPaired, null)
                        MikaDiagRow("Linux PRoot 沙盒", snapshot.sandboxReady, null)
                        MikaDiagRow("MCP LAN 服务", snapshot.mcpLanEnabled, null)
                        Button(
                            onClick = onRefresh,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("刷新设备状态")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MikaDiagRow(label: String, ready: Boolean, onConfigure: (() -> Unit)?) {
    val palette = LocalTelegramPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(if (ready) palette.secretGreen else palette.unreadBadgeMuted),
            )
            Text(label, fontSize = 14.sp, color = palette.primaryText)
        }
        if (onConfigure != null) {
            TextButton(onClick = onConfigure) {
                Text(if (ready) "查看" else "去开启", color = palette.topBarActionColor, fontSize = 12.sp)
            }
        } else {
            Text(
                text = if (ready) "已就绪" else "未开启",
                color = if (ready) palette.statusGreenText else palette.secondaryText,
                fontSize = 12.sp,
            )
        }
    }
}

internal fun publishTelegramSemanticSurface(
    surface: FabushiAppAgentSurface,
    state: TelegramUiState,
    vm: TelegramViewModel,
) {
    val elements = ArrayList<FabushiAppAgentSurface.Element>(32)
    val actions = LinkedHashMap<String, FabushiAppAgentSurface.Action>(32)

    fun registerButton(id: String, name: String, onTap: () -> Unit) {
        val safeId = id.replace(Regex("[^A-Za-z0-9._:/@-]"), "_").take(180)
        if (elements.any { it.agentId == safeId }) return
        elements += FabushiAppAgentSurface.Element(agentId = safeId, role = "button", name = name.take(220))
        actions[safeId] = FabushiAppAgentSurface.Action(setOf("invoke")) { onTap() }
    }

    registerButton("telegram.nav.home", "信息") { vm.navigateTo(TelegramSubScreen.HOME) }
    registerButton("telegram.nav.contacts", "联系人") { vm.navigateTo(TelegramSubScreen.CONTACTS) }
    registerButton("telegram.nav.agents", "智能体") { vm.navigateTo(TelegramSubScreen.BOTFATHER) }
    registerButton("telegram.nav.saved", "收藏夹") { vm.openSavedMessages() }
    registerButton("telegram.nav.dharma", "全球法布施") { vm.navigateTo(TelegramSubScreen.GLOBAL_DHARMA) }
    registerButton("telegram.nav.wallet", "TON 钱包") { vm.navigateTo(TelegramSubScreen.TON_WALLET) }
    registerButton("telegram.nav.hermes", "Hermes Studio") { vm.navigateTo(TelegramSubScreen.HERMES_STUDIO) }
    registerButton("telegram.nav.magpie", "Magpie AI Gateway") { vm.navigateTo(TelegramSubScreen.MAGPIE_GATEWAY) }
    registerButton("telegram.nav.computer", "远程控制中心") { vm.navigateTo(TelegramSubScreen.CLOUD_COMPUTER) }
    registerButton("telegram.nav.mika", "Mika 手机操控工作台") { vm.navigateTo(TelegramSubScreen.MIKA_WORKSPACE) }
    registerButton("telegram.nav.community", "Bluesky 社区") { vm.navigateTo(TelegramSubScreen.COMMUNITY) }
    registerButton("telegram.nav.billing", "订阅与计费") { vm.navigateTo(TelegramSubScreen.BILLING_SUBSCRIPTIONS) }
    registerButton("telegram.nav.content_hub", "内容与创作中心") { vm.navigateTo(TelegramSubScreen.CONTENT_HUB) }
    registerButton("telegram.nav.orca", "Orca 收件箱与画廊") { vm.navigateTo(TelegramSubScreen.ORCA_WORKSPACE) }
    registerButton("telegram.nav.settings", "设置") { vm.navigateTo(TelegramSubScreen.SETTINGS) }

    state.chats.take(15).forEach { chat ->
        registerButton("telegram.chat.open:${chat.id}", "进入会话 ${chat.title}") { vm.openChat(chat.id) }
    }

    state.activeChat?.let { active ->
        val inputId = "telegram.chat.composer:${active.id}".replace(Regex("[^A-Za-z0-9._:/@-]"), "_").take(180)
        elements += FabushiAppAgentSurface.Element(
            agentId = inputId,
            role = "textbox",
            name = "聊天输入框 ${active.title}".take(220),
            valuePresent = active.draftText.isNotEmpty(),
            valueLength = active.draftText.length,
        )
        actions[inputId] = FabushiAppAgentSurface.Action(setOf("setValue")) { text ->
            vm.updateDraft(active.id, text.orEmpty())
        }
        registerButton("telegram.chat.send:${active.id}", "发送消息到 ${active.title}") {
            vm.sendComposerMessage(active.id, active.draftText)
        }
    }

    runCatching {
        surface.publish(
            screen = "telegram.${state.subScreen.name.lowercase()}",
            elements = elements,
            actions = actions,
        )
    }
}

private val SAFE_EXTERNAL_DEEP_LINK_SCHEMES: Set<String> = setOf("tg", "ton", "tc", "fabushi", "mailto")

internal fun isAllowedExternalDeepLinkScheme(raw: String): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.any { it == '\r' || it == '\n' || it == '\u0000' }) return false
    val colonIdx = trimmed.indexOf(':')
    if (colonIdx <= 0) return false
    val scheme = trimmed.substring(0, colonIdx).lowercase(java.util.Locale.ROOT)
    return scheme in SAFE_EXTERNAL_DEEP_LINK_SCHEMES
}

/**
 * Pure-JVM shell docking guard: renders the shell-level `UnifiedBackgroundTasksBar` strictly ONLY
 * when active tasks exist AND the chat pane (which already mounts `BackgroundTasksComposerBar`)
 * is NOT visible, preventing duplicate task bars on phone CHAT or tablet split-pane views.
 */
internal fun shouldShowShellBackgroundTasksBar(
    layoutSpec: AdaptiveShellLayoutSpec,
    subScreen: TelegramSubScreen,
    backgroundTasks: List<BackgroundTaskItem>,
): Boolean {
    val isChatPaneVisible = layoutSpec.showWideSplitPane || subScreen == TelegramSubScreen.CHAT
    return !isChatPaneVisible && backgroundTasks.any { it.status.isActive }
}

/**
 * Apple-styled conversation / secret-chat creation dialog (relocated from retired TelegramDrawer.kt).
 */
@Composable
fun CreateConversationOrSecretDialog(
    kind: ConversationKind?,
    onDismiss: () -> Unit,
    onCreateGroupOrChannel: (ConversationKind, String, String, Boolean) -> Unit,
    onCreateSecretChat: (String) -> Unit,
) {
    if (kind == null) return
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    var title by remember(kind) { mutableStateOf("") }
    var desc by remember(kind) { mutableStateOf("") }
    var forumTopicsEnabled by remember(kind) { mutableStateOf(false) }

    val canSubmit = title.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.modalBg,
        titleContentColor = palette.primaryText,
        textContentColor = palette.primaryText,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val glyph = when (kind) {
                    ConversationKind.SECRET -> TelegramGlyph.SECRET_SHIELD
                    ConversationKind.CHANNEL -> TelegramGlyph.COMPOSE_SQUARE_PEN
                    else -> TelegramGlyph.CONTACTS
                }
                TelegramIcon(glyph = glyph, tint = palette.primaryAccent, size = 20.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    when (kind) {
                        ConversationKind.SECRET -> strings.newSecretChatAction
                        ConversationKind.CHANNEL -> strings.newChannelAction
                        else -> strings.newGroupAction
                    },
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = {
                        Text(
                            if (kind == ConversationKind.SECRET) {
                                if (strings.isEnglish) "Peer @username or display name" else "对方 @用户名或昵称"
                            } else {
                                if (strings.isEnglish) "Name" else "名称"
                            },
                        )
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = palette.primaryText,
                        unfocusedTextColor = palette.primaryText,
                        cursorColor = palette.searchCursorColor,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (kind != ConversationKind.SECRET) {
                    OutlinedTextField(
                        value = desc,
                        onValueChange = { desc = it },
                        label = { Text(if (strings.isEnglish) "Description (optional)" else "简介说明（可选）") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = palette.primaryText,
                            unfocusedTextColor = palette.primaryText,
                            cursorColor = palette.searchCursorColor,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text(
                        text = if (strings.isEnglish) {
                            "Requires a server with E2EE prekey support. Uses X3DH (X25519 + Ed25519) key agreement and Double Ratchet encryption."
                        } else {
                            "需连接支持 E2EE 预密钥的服务器，采用 X3DH (X25519 + Ed25519) 密钥协商与 Double Ratchet 双棘轮加密。"
                        },
                        fontSize = 13.sp,
                        color = palette.secondaryText,
                    )
                }
                if (kind == ConversationKind.GROUP) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { forumTopicsEnabled = !forumTopicsEnabled }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TelegramIcon(
                            glyph = if (forumTopicsEnabled) TelegramGlyph.CHECK_CIRCLE else TelegramGlyph.CIRCLE_OUTLINE,
                            tint = if (forumTopicsEnabled) palette.primaryAccent else palette.secondaryText,
                            size = 20.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (strings.isEnglish) "Enable Forum Topics" else "启用超级群组多话题模式",
                            fontSize = 14.sp,
                            color = palette.primaryText,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = canSubmit,
                onClick = {
                    val cleanTitle = title.trim()
                    if (kind == ConversationKind.SECRET) {
                        onCreateSecretChat(cleanTitle)
                    } else {
                        onCreateGroupOrChannel(kind, cleanTitle, desc.trim(), forumTopicsEnabled)
                    }
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.primaryAccent,
                    contentColor = Color.White,
                ),
            ) {
                Text(if (strings.isEnglish) "Create" else "创建")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel, color = palette.topBarActionColor)
            }
        },
    )
}


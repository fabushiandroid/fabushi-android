package com.ombhrum.fabushi.telegram

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.ombhrum.fabushi.ConversationKind
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

private val DEFAULT_MEDIA_CARD_WIDTH = 264.dp
private val DEFAULT_ALBUM_CARD_WIDTH = 280.dp

private val QUICK_TAPBACK_EMOJIS = listOf("❤️", "👍", "👎", "😂", "‼️", "❓")
private val EXPANDED_REACTION_EMOJIS = listOf(
    "❤️", "👍", "👎", "😂", "😮", "😢", "🔥", "🎉",
    "🙏", "✨", "👏", "🤔", "🥳", "🚀", "💡", "👌",
    "🤝", "💯", "🙌", "😍", "🤯", "😎", "🤩", "🫶",
    "📌", "⭐", "🌿", "☀️", "🌙", "☕", "🎯", "✅",
)

/**
 * Apple iOS Messages + Desktop v2.2.6 Flagship Chat Stage (`F14`, `F16`–`F22`, `R11`–`R15`):
 * - Root `Box` hosts ALL overlays (Attachment Sheet, Muse Inspector, SideChatSwitcherSheet,
 *   Message Action Sheet + 32-Emoji Picker, SelectTextSheet, InstantViewReaderSheet,
 *   ScheduledMessagesSheet, Forward Picker, Channel Stats, Discussion Sheet, Poll & Contact dialogs)
 * - Centered `76dp` glass header with live Flower & Fruit plush avatar (or overlapping multi-bot cluster)
 * - `RichMarkdownContent` (CommonMark 0.30.1 + GFM Tables/Strikethrough + `@file` chips + `E04` auto-collapse)
 * - Conflict-free gestures: swipe-to-reply, double-tap quick react, long-press frosted reaction pill
 * - Definite-width media/album cards (`E05`), waveform tap-to-seek + speed chip, `Working3BallsChatPill`,
 *   Scroll-to-Bottom FAB, and all 7 `LocalBotAssistCard` kinds.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TelegramChatScreen(
    state: TelegramUiState,
    chat: TelegramChatItem,
    messages: List<TelegramMessageItem>,
    topics: List<TelegramForumTopic>,
    totalUnreadCount: Int,
    onBack: () -> Unit,
    onSelectTopic: (String?) -> Unit,
    onSetInChatSearch: (Boolean, String) -> Unit,
    onUpdateDraft: (String) -> Unit,
    onSetReplyTarget: (TelegramMessageItem?) -> Unit,
    onSetEditTarget: (TelegramMessageItem?) -> Unit,
    onSendMessage: (text: String, silent: Boolean, scheduledAtMs: Long?, overrideTtl: Int?) -> Unit,
    onStartBotChat: () -> Unit = {},
    onOpenMiniApp: (String) -> Unit = {},
    onRetryFailedMessage: (String) -> Unit,
    onLoadOlderMessages: () -> Unit,
    onToggleReaction: (String, String) -> Unit,
    onTogglePinMessage: (String) -> Unit,
    onCyclePinnedBanner: () -> String?,
    onDeleteMessage: (String, Boolean) -> Unit,
    onForwardMessage: (TelegramMessageItem, String) -> Unit,
    onTranslateMessage: (String) -> Unit,
    onSendSticker: (String, String) -> Unit,
    onSendGif: (GifItemModel) -> Unit,
    onSendPoll: (String, List<String>, Boolean, Boolean, Boolean, Int, String?) -> Unit,
    onVotePoll: (String, String) -> Unit,
    onSendLocation: (Double, Double, String) -> Unit,
    onSendContact: (String, String) -> Unit,
    onSendMedia: (String, String, ByteArray) -> Unit,
    onOpenMediaViewer: (TelegramMessageItem) -> Unit,
    onClickInlineButton: (messageId: String, button: InlineKeyboardButtonModel) -> Unit,
    onResolveMikaConfirmation: (approved: Boolean, threadId: String?, askId: String?) -> Unit,
    onSetChatTtl: (Int) -> Unit,
    onClearChatHistory: () -> Unit,
    onLeaveChat: () -> Unit,
    onToggleMuteChat: () -> Unit,
    onTogglePinChat: () -> Unit,
    onExportChatHistory: (String) -> File?,
    onOpenSecretVerify: () -> Unit,
    onOpenChannelStats: () -> Unit,
    onCloseChannelStats: () -> Unit,
    onOpenDiscussion: (TelegramMessageItem?) -> Unit,
    onPostDiscussionComment: (TelegramMessageItem, String) -> Unit,
    onToggleRecordMode: () -> Unit,
    onStartRecording: () -> Unit,
    onDragRecording: (Float, Float) -> Unit,
    onCancelRecording: () -> Unit,
    onFinishRecording: () -> Unit,
    onPlayOrToggleAudio: (TelegramMessageItem, Float?) -> Unit,
    onCycleAudioSpeed: () -> Unit,
    onStopAudio: () -> Unit,
    onSetAttachmentSheetOpen: (Boolean) -> Unit,
    onPatchFabushiBot: (
        botId: String,
        displayName: String?,
        description: String?,
        avatarShape: String?,
        avatarColor: String?,
        preferredModel: String?,
        approvalMode: String?,
        avatarExpression: String?,
    ) -> Unit,
    onBindBotComputer: (botId: String, nodeId: String?, clear: Boolean) -> Unit,
    onRefreshBotComputer: (botId: String) -> Unit = {},
    onToast: (String) -> Unit,
    contextUsage: ContextUsageState? = null,
    onOpenContextUsage: () -> Unit = {},
    onStartNewChat: () -> Unit = {},
    onOpenUsageReport: () -> Unit = {},
    onToggleChatPlanCollapsed: () -> Unit = {},
    onOpenTurnTrace: (TelegramMessageItem) -> Unit = {},
    onSteerQueuedMessage: (String) -> Unit = {},
    onMoveQueuedMessage: (String, Boolean) -> Unit = { _, _ -> },
    onEditQueuedMessage: (String, String) -> Unit = { _, _ -> },
    onDeleteQueuedMessage: (String) -> Unit = {},
    onStopBotGeneration: () -> Unit = {},
    onWakeBackgroundTask: (String) -> Unit = {},
    onStopBackgroundTask: (String) -> Unit = {},
    onOpenBackgroundTaskChat: (String) -> Unit = {},
    onResolveAskUiBlock: (String, AskUiOption) -> Unit = { _, _ -> },
    onOpenUrl: ((String) -> Unit)? = null,
    onInChatSearchNext: () -> Unit = {},
    onInChatSearchPrev: () -> Unit = {},
    onConsumeJumpToMessage: () -> Unit = {},
    onRequestMediaCache: (mediaId: String, mimeType: String?) -> Unit = { _, _ -> },
    onSelectReasoningEffort: (ReasoningEffortLevel) -> Unit = {},
    onSubmitAskUiForm: (messageId: String, values: Map<String, String>) -> Unit = { _, _ -> },
    onReconnectConnector: (connectionId: String) -> Unit = {},
    onUpdateLocalCardStatus: (cardId: String, status: String) -> Unit = { _, _ -> },
    onDeleteLocalCard: (cardId: String) -> Unit = {},
    onCreateTopic: (title: String) -> Unit = {},
    onDeleteTopic: (topicId: String) -> Unit = {},
    onBranchSideThread: (TelegramMessageItem) -> Unit = {},
    onToggleQueuePaused: () -> Unit = {},
    onStopMultiBotLoop: () -> Unit = {},
    onResumeMultiBotLoop: () -> Unit = {},
    onFetchInstantView: (String) -> Unit = {},
    onCloseInstantView: () -> Unit = {},
    onSendScheduledMessage: (text: String, scheduledAtMs: Long, sendWhenOnline: Boolean) -> Unit = { _, _, _ -> },
    onSendScheduledNow: (messageId: String) -> Unit = {},
    onRefreshScheduledMessages: () -> Unit = {},
    onStartHandsFreeRecording: () -> Unit = onStartRecording,
    onLockRecording: () -> Unit = { onDragRecording(0f, -240f) },
    onRunQueuedMessageNow: (String) -> Unit = onSteerQueuedMessage,
    onMoveQueuedMessageUp: (String) -> Unit = { onMoveQueuedMessage(it, true) },
    onClearQueuedMessages: () -> Unit = {},
    onToggleTodoItem: (messageId: String, itemId: String) -> Unit = { _, _ -> },
    onAppendTodoItem: (messageId: String, text: String) -> Unit = { _, _ -> },
    onLoadPollVoters: (pollId: String) -> Unit = {},
    onUpdateScheduledMessage: (messageId: String, newText: String, newScheduledAtMs: Long) -> Unit = { _, _, _ -> },
    onDeleteScheduledMessage: (messageId: String) -> Unit = {},
    onLoadJoinRequests: () -> Unit = {},
    onDecideJoinRequest: (userId: String, approve: Boolean) -> Unit = { _, _ -> },
    onLoadAdminLog: () -> Unit = {},
    onLoadChatBoosts: () -> Unit = {},
    onBoostChat: () -> Unit = {},
    onLoadSharedMedia: (mediaType: String) -> Unit = {},
    onAddSavedTag: (messageId: String, tag: String) -> Unit = { _, _ -> },
    onReportMessage: (messageId: String, reason: String) -> Unit = { _, _ -> },
    onQueryInlineBot: (botUsername: String, query: String) -> Unit = { _, _ -> },
    onSelectInlineResult: (BotInlineResultItem) -> Unit = {},
    onClearInlineResults: () -> Unit = {},
    onDismissCallbackAlert: () -> Unit = {},
    onDismissMiniAppControlBanner: () -> Unit = {},
    onUpdateChatPermissions: (permissionsJson: String) -> Unit = {},
    onRestrictChatMember: (userId: String, bannedRightsJson: String) -> Unit = { _, _ -> },
    onTransferChatOwnership: (newOwnerId: String, password: String?) -> Unit = { _, _ -> },
    onForkSession: (String) -> Unit = {},
    onDiffSession: (String) -> Unit = {},
    onRevertSession: (String) -> Unit = {},
    onUnrevertSession: (String) -> Unit = {},
    onShareSession: (String) -> Unit = {},
    onSetSessionMode: (String, String) -> Unit = { _, _ -> },
    onSetSessionGoal: (String, String) -> Unit = { _, _ -> },
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val hapticsEnabled = state.themeSettings.chatDetails.hapticsEnabled
    val reducedMotion = state.themeSettings.chatDetails.reducedMotion

    var showMuseInspector by remember { mutableStateOf(false) }
    var showSideChatSwitcher by remember { mutableStateOf(false) }
    var showScheduledSheet by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showModelPicker by remember { mutableStateOf(false) }
    var showJoinRequestsSheet by remember { mutableStateOf(false) }
    var showAdminLogSheet by remember { mutableStateOf(false) }
    var showBoostsSheet by remember { mutableStateOf(false) }
    var showSharedMediaSheet by remember { mutableStateOf(false) }
    var sharedMediaTab by remember { mutableStateOf("photo") }
    var showModerationSheet by remember { mutableStateOf(false) }
    var activePollVotersId by remember { mutableStateOf<String?>(null) }
    var saveTagTarget by remember { mutableStateOf<TelegramMessageItem?>(null) }
    var reportTargetMessage by remember { mutableStateOf<TelegramMessageItem?>(null) }
    var contextMenuMessage by remember { mutableStateOf<TelegramMessageItem?>(null) }
    var reactionPickerExpanded by remember { mutableStateOf(false) }
    var selectTextMessage by remember { mutableStateOf<TelegramMessageItem?>(null) }
    var forwardMessageTarget by remember { mutableStateOf<TelegramMessageItem?>(null) }
    var showPollCreator by remember { mutableStateOf(false) }
    var showContactDialog by remember { mutableStateOf(false) }

    BackHandler {
        when {
            state.activeInstantView != null -> onCloseInstantView()
            selectTextMessage != null -> selectTextMessage = null
            showSideChatSwitcher -> showSideChatSwitcher = false
            showScheduledSheet -> showScheduledSheet = false
            showMuseInspector -> showMuseInspector = false
            state.composerAttachmentSheetOpen -> onSetAttachmentSheetOpen(false)
            contextMenuMessage != null -> {
                contextMenuMessage = null
                reactionPickerExpanded = false
            }
            forwardMessageTarget != null -> forwardMessageTarget = null
            state.inChatSearchActive -> onSetInChatSearch(false, "")
            else -> onBack()
        }
    }

    // Media picker launcher (real Android SAF)
    val mediaPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                val name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "attachment" } ?: "attachment"
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                if (bytes.isNotEmpty()) {
                    onSendMedia(name, mime, bytes)
                } else {
                    onToast("所选文件为空，无法发送")
                }
            }.onFailure {
                onToast("读取附件失败：${it.message ?: "未知错误"}")
            }
        }
    }

    // Real GPS permission launcher (zero fake Hangzhou fallback!)
    val locationPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants.values.any { it }) {
            val coords = fetchRealDeviceLocationOrNull(context)
            if (coords != null) {
                onSendLocation(coords.first, coords.second, if (strings.isEnglish) "Current Location" else "当前位置")
            } else {
                onToast(if (strings.isEnglish) "Unable to acquire GPS fix." else "暂未获取到有效定位，请确认已开启定位服务")
            }
        } else {
            onToast(if (strings.isEnglish) "Location permission denied." else "未授予位置权限，无法发送定位")
        }
    }

    // Voice permission launcher for attachment sheet Quick Voice
    val voicePermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            onStartRecording()
        } else {
            onToast(if (strings.isEnglish) "Microphone permission denied." else "未授予麦克风权限，无法录制语音")
        }
    }

    // Non-destructive timeline: keep full message history intact during in-chat search (STATIC-INCHAT-SEARCH-01)
    val filteredMessages = remember(messages, state.activeTopicId) {
        messages.filter { msg ->
            state.activeTopicId == null || msg.topicId == null || msg.topicId == state.activeTopicId
        }
    }

    val timelineItems = remember(filteredMessages, state.uiLanguage) {
        buildTimelineItems(filteredMessages, uiLanguage = state.uiLanguage)
    }
    val showLoadOlderHeader = chat.hasMoreHistory && state.isAuthenticated && filteredMessages.isNotEmpty()
    val headerOffset = if (showLoadOlderHeader) 1 else 0

    // Scroll jump for Global Search jumpToMessageId or In-Chat Search ▲/▼ active match
    val activeJumpId = state.pendingJumpToMessageId ?: state.inChatSearchState.activeMatchMessageId
    LaunchedEffect(activeJumpId, timelineItems.size) {
        val targetMsgId = activeJumpId ?: return@LaunchedEffect
        val idx = timelineItems.indexOfFirst { entry ->
            entry is ChatTimelineItem.MessageEntry && entry.message.id == targetMsgId
        }
        if (idx >= 0) {
            listState.animateScrollToItem((idx + headerOffset).coerceAtLeast(0))
            if (state.pendingJumpToMessageId == targetMsgId) {
                onConsumeJumpToMessage()
            }
        }
    }

    // Smart auto-scroll: initial open or when newest message appends while near bottom
    val newestMessageId = filteredMessages.lastOrNull()?.id
    val newestOutgoing = filteredMessages.lastOrNull()?.outgoing == true
    var prevChatId by remember { mutableStateOf<String?>(null) }
    var prevNewestId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(chat.id, newestMessageId) {
        val totalItems = timelineItems.size + headerOffset
        if (totalItems == 0) return@LaunchedEffect
        val switchedChat = prevChatId != chat.id
        val appendedNew = prevNewestId != null && newestMessageId != prevNewestId
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        val nearBottom = (totalItems - 1 - lastVisible) <= 3
        if (switchedChat && state.pendingJumpToMessageId == null) {
            listState.scrollToItem((totalItems - 1).coerceAtLeast(0))
        } else if (appendedNew && (nearBottom || newestOutgoing) && !state.inChatSearchActive) {
            listState.animateScrollToItem((totalItems - 1).coerceAtLeast(0))
        }
        prevChatId = chat.id
        prevNewestId = newestMessageId
    }

    val matchingFabushiBot = remember(state.fabushiBots, chat) {
        state.fabushiBots.firstOrNull { bot ->
            (bot.companionChatId != null && bot.companionChatId.toString() == chat.id) ||
                (chat.peerUserId != null && bot.botUserId == chat.peerUserId) ||
                matchesBotUsername(chat.username, bot.username)
        }
    }
    val botIdKey = matchingFabushiBot?.let {
        if (it.botUserId > 0L) it.botUserId.toString() else it.agentId.ifBlank { it.username }
    }.orEmpty()

    LaunchedEffect(showMuseInspector, botIdKey) {
        if (showMuseInspector && botIdKey.isNotBlank()) {
            onRefreshBotComputer(botIdKey)
        }
    }

    val pinnedMessages = remember(chat.pinnedMessageIds, messages) {
        chat.pinnedMessageIds.mapNotNull { pid -> messages.firstOrNull { it.id == pid } }
    }
    val pinnedBannerIdx = (state.pinnedBannerIndexByChat[chat.id] ?: 0).coerceIn(0, (pinnedMessages.size - 1).coerceAtLeast(0))
    val activePin = pinnedMessages.getOrNull(pinnedBannerIdx)

    val liveBotStatus = formatBotActivitySubtitle(
        executionState = chat.botExecutionState.ifBlank { matchingFabushiBot?.executionState.orEmpty() },
        detail = chat.botActivityDetail,
        uiLanguage = state.uiLanguage,
    )
    val headerSubtitle = remember(chat, liveBotStatus, strings.isEnglish) {
        when {
            !chat.typingLabel.isNullOrBlank() -> chat.typingLabel
            liveBotStatus != null -> liveBotStatus
            chat.kind == ConversationKind.CHANNEL && chat.subscriberCount > 0 ->
                if (strings.isEnglish) "${chat.subscriberCount} subscribers" else "${chat.subscriberCount} 位订阅者"
            chat.kind == ConversationKind.GROUP && chat.memberCount > 0 ->
                if (strings.isEnglish) "${chat.memberCount} members" else "${chat.memberCount} 位成员"
            chat.ttlSeconds > 0 -> if (strings.isEnglish) "Auto-delete ${chat.ttlSeconds}s" else "阅后即焚 ${chat.ttlSeconds}s"
            else -> null // Hidden when idle on DM per Desktop v1.6.6
        }
    }

    // Root Box ensures ALL overlays sit cleanly above Column without ever crushing weight(1f)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.appBackground)
            .testTag("telegram-chat-screen"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Desktop v1.6.6 Centered 76dp Frosted Glass Contact Header
            Surface(
                color = palette.topBarBackground.copy(alpha = 0.94f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .height(76.dp)
                        .padding(horizontal = 12.dp),
                ) {
                    // Left glass Back pill + total unread badge
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = palette.inputBg.copy(alpha = 0.90f),
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .clip(RoundedCornerShape(18.dp))
                            .clickable(onClick = onBack)
                            .testTag("chat-back-button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TelegramIcon(TelegramGlyph.CHEVRON_LEFT, tint = palette.topBarActionColor, size = 16.dp)
                            if (totalUnreadCount > 0) {
                                Spacer(Modifier.width(4.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(palette.unreadBadgeActive)
                                        .padding(horizontal = 6.dp, vertical = 1.dp),
                                ) {
                                    Text(
                                        text = if (totalUnreadCount > 99) "99+" else "$totalUnreadCount",
                                        color = palette.unreadBadgeContent,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }

                    // Center live Flower & Fruit plush avatar (or max 3 overlapping cluster for multi-bot groups)
                    // + overlapping `name` / `name / topic` title pill opening SideChatSwitcherSheet or MuseInspectorSheet
                    val activeTopic = remember(topics, state.activeTopicId) {
                        state.activeTopicId?.let { tid -> topics.firstOrNull { it.id == tid } }
                    }
                    val headerDisplayTitle = if (activeTopic != null) "${chat.title} / ${activeTopic.title}" else chat.title
                    val groupBotCluster = remember(chat, state.multiBotFloorByChat[chat.id], state.fabushiBots) {
                        if (chat.kind != ConversationKind.GROUP) emptyList()
                        else {
                            val awaiting = state.multiBotFloorByChat[chat.id]?.awaitingReplies.orEmpty()
                            if (awaiting.size >= 2) {
                                awaiting.take(3).map { a ->
                                    PlushClusterMember(
                                        idSeed = a.botId,
                                        shape = a.avatarShape,
                                        colorName = a.avatarColor,
                                        plushState = when (a.status) {
                                            AwaitingBotReplyStatus.WORKING -> PlushState.WORKING
                                            AwaitingBotReplyStatus.FAILED -> PlushState.FAILED
                                            AwaitingBotReplyStatus.ASKED -> PlushState.WAITING
                                            else -> PlushState.IDLE
                                        },
                                    )
                                }
                            } else emptyList()
                        }
                    }
                    val headerPlushState = remember(chat.botExecutionState, matchingFabushiBot?.executionState) {
                        PlushState.fromBotExecutionState(
                            chat.botExecutionState.ifBlank { matchingFabushiBot?.executionState.orEmpty() },
                        )
                    }
                    val supportsSideThreads = chat.isBot || chat.isForum || topics.isNotEmpty()

                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 104.dp)
                            .widthIn(max = 200.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                if (supportsSideThreads) showSideChatSwitcher = true
                                else showMuseInspector = true
                            }
                            .testTag("chat-header-title-pill"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (groupBotCluster.size >= 2) {
                            MultiBotPlushHeaderCluster(
                                members = groupBotCluster,
                                avatarSize = 36.dp,
                                overlapDp = 16.dp,
                                ringKind = SidebarPlushRingKind.RAISED,
                                isDark = palette.isDark,
                                reducedMotion = reducedMotion,
                            )
                        } else {
                            TelegramAvatar(
                                idSeed = chat.id,
                                title = chat.title,
                                size = 40.dp,
                                kind = chat.kind,
                                online = chat.online,
                                isSecret = chat.isSecretChat,
                                isCompanionGhost = chat.isCompanionGhost && !chat.isBot,
                                avatarShape = chat.avatarShape ?: matchingFabushiBot?.avatarShape,
                                avatarColor = chat.avatarColor ?: matchingFabushiBot?.avatarColor,
                                avatarExpression = chat.avatarExpression ?: matchingFabushiBot?.avatarExpression,
                                isBot = chat.isBot || matchingFabushiBot != null,
                                botActivityActive = liveBotStatus != null,
                                plushState = headerPlushState,
                                ringKind = null,
                                reducedMotion = reducedMotion,
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.cardBg.copy(alpha = 0.94f),
                            shadowElevation = if (palette.isDark) 0.dp else 1.dp,
                            modifier = Modifier
                                .offset(y = (-4).dp)
                                .border(0.5.dp, palette.borderColor, RoundedCornerShape(12.dp)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = headerDisplayTitle,
                                    color = palette.topBarContent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Spacer(Modifier.width(2.dp))
                                TelegramIcon(
                                    glyph = if (supportsSideThreads) TelegramGlyph.CHEVRON_DOWN else TelegramGlyph.CHEVRON_RIGHT,
                                    tint = palette.secondaryText,
                                    size = 10.dp,
                                )
                            }
                        }
                        if (!headerSubtitle.isNullOrBlank()) {
                            Text(
                                text = headerSubtitle,
                                color = if (liveBotStatus != null || !chat.typingLabel.isNullOrBlank()) palette.primaryAccent else palette.secondaryText,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.offset(y = (-3).dp),
                            )
                        }
                    }

                    // Right compact glass action pill: Search | Inspector | More (ZERO fake call buttons!)
                    Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = palette.inputBg.copy(alpha = 0.90f),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .clickable { onSetInChatSearch(!state.inChatSearchActive, "") },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TelegramIcon(TelegramGlyph.SEARCH, tint = palette.topBarActionColor, size = 15.dp)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .clickable { showMuseInspector = true }
                                        .testTag("chat-header-inspector-button"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TelegramIcon(TelegramGlyph.INFO_CIRCLE, tint = palette.topBarActionColor, size = 16.dp)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .clickable { showOverflowMenu = true },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TelegramIcon(TelegramGlyph.MORE_HORIZ, tint = palette.topBarActionColor, size = 16.dp)
                                }
                            }
                        }

                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(if (chat.isPinned) strings.unpinAction else strings.pinAction) },
                                onClick = {
                                    showOverflowMenu = false
                                    onTogglePinChat()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (chat.isMuted) strings.unmuteAction else strings.muteAction) },
                                onClick = {
                                    showOverflowMenu = false
                                    onToggleMuteChat()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (strings.isEnglish) "Shared Media" else "共享媒体与文件") },
                                onClick = {
                                    showOverflowMenu = false
                                    onLoadSharedMedia(sharedMediaTab)
                                    showSharedMediaSheet = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (strings.isEnglish) "Export JSON & Share" else "导出聊天记录 (JSON)") },
                                onClick = {
                                    showOverflowMenu = false
                                    val exported = onExportChatHistory("json")
                                    if (exported != null) {
                                        shareChatExportFile(context, exported, "application/json")
                                    } else {
                                        onToast(if (strings.isEnglish) "Failed to export chat." else "导出聊天记录失败")
                                    }
                                },
                            )
                            if (chat.isSecretChat) {
                                DropdownMenuItem(
                                    text = { Text(if (strings.isEnglish) "Secret Chat Security & Keys" else "秘密聊天密钥与生命周期") },
                                    onClick = {
                                        showOverflowMenu = false
                                        onOpenSecretVerify()
                                    },
                                )
                            }
                            if (chat.kind == ConversationKind.CHANNEL) {
                                DropdownMenuItem(
                                    text = { Text(if (strings.isEnglish) "Channel Statistics" else "频道统计") },
                                    onClick = {
                                        showOverflowMenu = false
                                        onOpenChannelStats()
                                    },
                                )
                            }
                            if (chat.kind == ConversationKind.GROUP || chat.kind == ConversationKind.CHANNEL) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (strings.isEnglish) "Join Requests" + if (chat.pendingJoinRequestsCount > 0) " (${chat.pendingJoinRequestsCount})" else ""
                                            else "入群申请" + if (chat.pendingJoinRequestsCount > 0) " (${chat.pendingJoinRequestsCount})" else "",
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        onLoadJoinRequests()
                                        showJoinRequestsSheet = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(if (strings.isEnglish) "Admin Log" else "管理员操作日志") },
                                    onClick = {
                                        showOverflowMenu = false
                                        onLoadAdminLog()
                                        showAdminLogSheet = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(if (strings.isEnglish) "Chat Boosts" else "频道 / 群组助力 (Boosts)") },
                                    onClick = {
                                        showOverflowMenu = false
                                        onLoadChatBoosts()
                                        showBoostsSheet = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(if (strings.isEnglish) "Permissions & Moderation" else "权限与群组管理") },
                                    onClick = {
                                        showOverflowMenu = false
                                        showModerationSheet = true
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (strings.isEnglish) "Side Chats / Topics" else "支线话题切换") },
                                onClick = {
                                    showOverflowMenu = false
                                    showSideChatSwitcher = true
                                },
                            )
                            if (!chat.isSecretChat) {
                                val schedCount = state.scheduledMessagesByChat[chat.id].orEmpty().size
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (strings.isEnglish) {
                                                "Scheduled Messages" + if (schedCount > 0) " ($schedCount)" else ""
                                            } else {
                                                "定时发送消息" + if (schedCount > 0) " ($schedCount)" else ""
                                            },
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        onRefreshScheduledMessages()
                                        showScheduledSheet = true
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (strings.isEnglish) "Clear History" else "清空聊天记录", color = palette.destructiveRed) },
                                onClick = {
                                    showOverflowMenu = false
                                    onClearChatHistory()
                                },
                            )
                        }
                    }
                }
            }
            TelegramHairlineDivider()

            // R3: Destroyed Secret Chat Tombstone Banner
            if (chat.isSecretChat && chat.secretChatState.equals("destroyed", ignoreCase = true)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.destructiveRed.copy(alpha = 0.12f))
                        .clickable(onClick = onOpenSecretVerify)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                        .testTag("secret-chat-destroyed-banner"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TelegramIcon(TelegramGlyph.SECRET_SHIELD, tint = palette.destructiveRed, size = 16.dp)
                    Text(
                        text = if (strings.isEnglish) {
                            "Secret chat destroyed — local ratchet keys and messages scrubbed"
                        } else {
                            "秘密聊天已销毁 — 本地双棘轮密钥与历史明文已安全擦除"
                        },
                        color = palette.destructiveRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                }
                TelegramHairlineDivider()
            } else if (chat.isSecretChat && chat.secretChatState.equals("pending", ignoreCase = true)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.warningSoftBg)
                        .clickable(onClick = onOpenSecretVerify)
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                        .testTag("secret-chat-pending-banner"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TelegramIcon(TelegramGlyph.SECRET_SHIELD, tint = palette.warningTextColor, size = 15.dp)
                    Text(
                        text = if (strings.isEnglish) "Secret chat handshake pending — tap to accept or verify keys" else "秘密聊天握手待接受 — 点击查看指纹并接受",
                        color = palette.warningTextColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                }
                TelegramHairlineDivider()
            }

            // R6: Remote MiniApp Control Status Banner
            if (!state.miniAppControlBanner.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.primaryAccent.copy(alpha = 0.12f))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                        .testTag("miniapp-control-status-banner"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TelegramIcon(TelegramGlyph.MINI_APP_GRID, tint = palette.primaryAccent, size = 15.dp)
                    Text(
                        text = state.miniAppControlBanner,
                        color = palette.primaryText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismissMiniAppControlBanner) {
                        Text(if (strings.isEnglish) "Dismiss" else "关闭", color = palette.primaryAccent, fontSize = 11.sp)
                    }
                }
                TelegramHairlineDivider()
            }

            // R11: Active Group Call Read-Only Presence Banner (honest, zero fake call UI!)
            if (chat.activeGroupCallParticipants > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.secretGreen.copy(alpha = 0.12f))
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                        .testTag("active-group-call-banner"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TelegramIcon(TelegramGlyph.TALK_WAVE, tint = palette.statusGreenText, size = 15.dp)
                    Text(
                        text = if (strings.isEnglish) {
                            "Active group call · ${chat.activeGroupCallParticipants} participant(s) (join on desktop)"
                        } else {
                            "群组语音通话进行中 · ${chat.activeGroupCallParticipants} 人在线（请在桌面端加入）"
                        },
                        color = palette.statusGreenText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                }
                TelegramHairlineDivider()
            }

            // R11: Pending Join Requests Banner (Groups & Channels)
            if (chat.pendingJoinRequestsCount > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.warningSoftBg)
                        .clickable {
                            onLoadJoinRequests()
                            showJoinRequestsSheet = true
                        }
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                        .testTag("pending-join-requests-banner"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (strings.isEnglish) {
                            "${chat.pendingJoinRequestsCount} pending join request(s)"
                        } else {
                            "${chat.pendingJoinRequestsCount} 条待审批入群申请"
                        },
                        color = palette.warningTextColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (strings.isEnglish) "Review" else "去审批",
                        color = palette.primaryAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                TelegramHairlineDivider()
            }

            // Non-Destructive In-Chat Search Bar with ▲/▼ match counter
            if (state.inChatSearchActive) {
                val searchSt = state.inChatSearchState
                val counterText = if (searchSt.matchCount > 0) {
                    "${searchSt.activeMatchIndex + 1} / ${searchSt.matchCount}"
                } else if (state.inChatSearchQuery.isNotBlank()) {
                    "0 / 0"
                } else ""
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.topBarBackground)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.inputBg)
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TelegramIcon(TelegramGlyph.SEARCH, tint = palette.secondaryText, size = 15.dp)
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.weight(1f)) {
                            if (state.inChatSearchQuery.isEmpty()) {
                                Text(strings.searchInChatPlaceholder, color = palette.secondaryText, fontSize = 14.sp)
                            }
                            BasicTextField(
                                value = state.inChatSearchQuery,
                                onValueChange = { onSetInChatSearch(true, it) },
                                singleLine = true,
                                textStyle = TextStyle(color = palette.primaryText, fontSize = 14.sp),
                                cursorBrush = SolidColor(palette.searchCursorColor),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (counterText.isNotEmpty()) {
                            Text(
                                text = counterText,
                                color = palette.secondaryText,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                    }
                    if (searchSt.matchCount > 0) {
                        Text(
                            text = "▲",
                            color = palette.topBarActionColor,
                            fontSize = 14.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onInChatSearchPrev)
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                        )
                        Text(
                            text = "▼",
                            color = palette.topBarActionColor,
                            fontSize = 14.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onInChatSearchNext)
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                        )
                    }
                    TextButton(onClick = { onSetInChatSearch(false, "") }) {
                        Text(strings.cancel, color = palette.topBarActionColor, fontSize = 13.sp)
                    }
                }
                TelegramHairlineDivider()
            }

            // Optional Forum Topics Strip
            if (chat.isForum && topics.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.topBarBackground)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    item {
                        val sel = state.activeTopicId == null
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (sel) palette.selectedPillBackground else palette.inputBg,
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { onSelectTopic(null) },
                        ) {
                            Text(
                                text = if (strings.isEnglish) "All Topics" else "全部话题",
                                color = if (sel) palette.selectedPillContent else palette.primaryText,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                    items(topics, key = { it.id }) { topic ->
                        val sel = state.activeTopicId == topic.id
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (sel) palette.selectedPillBackground else palette.inputBg,
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { onSelectTopic(topic.id) },
                        ) {
                            Text(
                                text = topic.title,
                                color = if (sel) palette.selectedPillContent else palette.primaryText,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
                TelegramHairlineDivider()
            }

            // 2. Fixed 46dp Pinned Message Banner (real server pins, media-only preview fallback, exact timeline jump!)
            if (activePin != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .background(palette.cardBg)
                        .clickable {
                            val targetId = onCyclePinnedBanner() ?: activePin.id
                            val timelineIdx = timelineItems.indexOfFirst {
                                it is ChatTimelineItem.MessageEntry && it.message.id == targetId
                            }
                            if (timelineIdx >= 0) {
                                scope.launch { listState.animateScrollToItem(timelineIdx + headerOffset) }
                            }
                        }
                        .padding(horizontal = 14.dp)
                        .testTag("chat-pinned-banner"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .width(2.5.dp)
                            .height(26.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(palette.primaryAccent),
                    )
                    Spacer(Modifier.width(10.dp))
                    TelegramIcon(TelegramGlyph.PIN, tint = palette.primaryAccent, size = 14.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (pinnedMessages.size > 1) {
                                "${strings.pinnedMessage} ${pinnedBannerIdx + 1}/${pinnedMessages.size}"
                            } else {
                                strings.pinnedMessage
                            },
                            color = palette.primaryAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val pinPreview = activePin.text.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() }
                            ?: activePin.mediaFileName?.takeIf { it.isNotBlank() }
                            ?: when (activePin.contentType) {
                                "photo" -> "[图片]"
                                "video", "videoNote" -> "[视频]"
                                "voice" -> "[语音消息]"
                                "poll" -> activePin.poll?.question ?: "[投票]"
                                "location" -> activePin.venueTitle ?: "[位置]"
                                "contact" -> activePin.contactName ?: "[联系人]"
                                else -> "[附件]"
                            }
                        Text(
                            text = pinPreview,
                            color = palette.primaryText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable { onTogglePinMessage(activePin.id) },
                        contentAlignment = Alignment.Center,
                    ) {
                        TelegramIcon(TelegramGlyph.CLOSE, tint = palette.secondaryText, size = 14.dp)
                    }
                }
                TelegramHairlineDivider()
            }

            // Optional Floating Audio Playback Strip
            if (state.audioPlayback.active && state.audioPlayback.messageId.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.cardBg)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TelegramIcon(
                        glyph = if (state.audioPlayback.isPlaying) TelegramGlyph.PAUSE else TelegramGlyph.PLAY,
                        tint = palette.primaryAccent,
                        size = 16.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = state.audioPlayback.title,
                        color = palette.primaryText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onCycleAudioSpeed) {
                        Text("${state.audioPlayback.speedMultiplier}x", color = palette.topBarActionColor, fontSize = 12.sp)
                    }
                    Box(
                        modifier = Modifier.size(26.dp).clip(CircleShape).clickable(onClick = onStopAudio),
                        contentAlignment = Alignment.Center,
                    ) {
                        TelegramIcon(TelegramGlyph.CLOSE, tint = palette.secondaryText, size = 14.dp)
                    }
                }
                TelegramHairlineDivider()
            }

            val isUnstartedBot = chat.isBot &&
                filteredMessages.isEmpty() &&
                !state.inChatSearchActive &&
                chat.id !in state.startedBotChatIds

            // Optional Multi-Bot Group Orchestration Floor Banner (Desktop v2.0.24 / F20 8-hop recovery)
            MultiBotFloorBanner(
                floor = state.multiBotFloorByChat[chat.id],
                palette = palette,
                isZh = !strings.isEnglish,
                onStopLoop = onStopMultiBotLoop,
                onResumeLoop = onResumeMultiBotLoop,
            )

            // Optional Collapsible Live Task Checklist (`ChatPlanCard`, Desktop v2.1.26 `>= 3` milestones)
            val resolvedActivePlan = state.planCardByChat[chat.id] ?: chat.id.toLongOrNull()?.let { state.chatPlansByChat[it] }
            resolvedActivePlan?.let { activePlan ->
                ChatPlanCard(
                    plan = activePlan,
                    palette = palette,
                    isZh = !strings.isEnglish,
                    onToggleCollapse = onToggleChatPlanCollapsed,
                    reducedMotion = reducedMotion,
                )
            }

            val isGenerating = chat.isBot && chat.botExecutionState.trim().lowercase()
                .let { it.isNotEmpty() && it !in setOf("idle", "sleeping", "active_sleep", "waiting", "watching") }
            val localCards = remember(chat.id, state.localCardsByChat) {
                chat.id.toLongOrNull()?.let { state.localCardsByChat[it] }.orEmpty()
            }
            val albumMembersByFirstId = remember(timelineItems) {
                val map = LinkedHashMap<String, List<TelegramMessageItem>>()
                val skipIds = HashSet<String>()
                var i = 0
                while (i < timelineItems.size) {
                    val entry = timelineItems[i]
                    if (entry is ChatTimelineItem.MessageEntry) {
                        val gid = entry.message.mediaGroupId?.takeIf { it.isNotBlank() }
                        if (gid != null) {
                            val group = mutableListOf(entry.message)
                            var j = i + 1
                            while (j < timelineItems.size) {
                                val next = timelineItems[j]
                                if (next is ChatTimelineItem.MessageEntry && next.message.mediaGroupId == gid) {
                                    group += next.message
                                    skipIds += next.message.id
                                    j++
                                } else break
                            }
                            if (group.size >= 2) {
                                map[entry.message.id] = group
                            }
                            i = j
                            continue
                        }
                    }
                    i++
                }
                map to skipIds
            }
            val showScrollToBottomFab by remember(listState, timelineItems.size) {
                derivedStateOf {
                    val total = listState.layoutInfo.totalItemsCount
                    if (total <= 1) false
                    else {
                        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                        (total - 1 - lastVisible) > 2
                    }
                }
            }

            // 3. Monochrome Apple iOS + Ambient Stage (single wallpaper background render)
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                TelegramChatWallpaperBackground(
                    modifier = Modifier.fillMaxSize(),
                ) {
                if (timelineItems.isEmpty() && localCards.isEmpty()) {
                    if (isUnstartedBot) {
                        val botDescription = matchingFabushiBot?.description?.takeIf { it.isNotBlank() }
                            ?: chat.peerBio?.takeIf { it.isNotBlank() }
                            ?: chat.subtitle.takeIf { it.isNotBlank() }
                            ?: if (strings.isEnglish) {
                                "Tap START below to initialize this bot and view its available commands."
                            } else {
                                "点击下方「开始」唤醒机器人并查看可用指令与能力。"
                            }
                        Box(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = palette.cardBg,
                                border = BorderStroke(0.5.dp, palette.borderColor),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 360.dp)
                                    .testTag("bot-what-can-i-do-card"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 22.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    TelegramAvatar(
                                        idSeed = chat.id,
                                        title = chat.title,
                                        size = 64.dp,
                                        isBot = true,
                                        avatarShape = matchingFabushiBot?.avatarShape ?: chat.avatarShape,
                                        avatarColor = matchingFabushiBot?.avatarColor ?: chat.avatarColor,
                                        avatarExpression = matchingFabushiBot?.avatarExpression ?: chat.avatarExpression,
                                        reducedMotion = reducedMotion,
                                    )
                                    Text(
                                        text = strings.botWhatCanIDo,
                                        color = palette.primaryText,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = chat.title,
                                        color = palette.primaryText,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    chat.username?.takeIf { it.isNotBlank() }?.let { uname ->
                                        Text(
                                            text = if (uname.startsWith("@")) uname else "@$uname",
                                            color = palette.primaryAccent,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                    Text(
                                        text = botDescription,
                                        color = palette.secondaryText,
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp,
                                    )
                                }
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize().padding(32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = palette.servicePillBg,
                            ) {
                                Text(
                                    text = strings.noMessagesYet,
                                    color = palette.servicePillFg,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("chat-message-list"),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        if (showLoadOlderHeader) {
                            item(key = "load-older-header") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = palette.servicePillBg,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .clickable(onClick = onLoadOlderMessages),
                                    ) {
                                        Text(
                                            text = strings.loadOlderMessages,
                                            color = palette.primaryAccent,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }

                        itemsIndexed(
                            items = timelineItems,
                            key = { idx, entry -> timelineItemKey(idx, entry) },
                        ) { _, entry ->
                            when (entry) {
                                is ChatTimelineItem.DateDivider -> {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 10.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = palette.servicePillBg,
                                        ) {
                                            Text(
                                                text = entry.label,
                                                color = palette.servicePillFg,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                }

                                is ChatTimelineItem.MessageEntry -> {
                                    val msg = entry.message
                                    if (msg.id in albumMembersByFirstId.second) {
                                        // Grouped into preceding AppleAlbumCard
                                    } else if (msg.contentType == "context_compaction" && msg.contextCompaction != null) {
                                        ContextCompactionMarkerPill(
                                            marker = msg.contextCompaction,
                                            palette = palette,
                                            isZh = !strings.isEnglish,
                                        )
                                    } else if (msg.contentType == "service") {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 6.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = palette.servicePillBg,
                                            ) {
                                                Text(
                                                    text = msg.text,
                                                    color = palette.servicePillFg,
                                                    fontSize = 12.sp,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                                )
                                            }
                                        }
                                    } else {
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            val resolvedTrace = msg.turnTrace ?: state.turnTracesByMessage[msg.id]
                                            val resolvedAskUi = state.askUiBlocksByMessage[msg.id] ?: msg.askUiBlock
                                            val isHighlightedSearchHit = state.inChatSearchState.active &&
                                                msg.id == state.inChatSearchState.activeMatchMessageId
                                            val activeSearchQuery = if (state.inChatSearchActive) state.inChatSearchQuery else ""
                                            val albumGroup = albumMembersByFirstId.first[msg.id]
                                            AppleMessageRow(
                                                chat = chat,
                                                message = msg,
                                                groupedPrev = entry.isGroupedWithPrev,
                                                groupedNext = entry.isGroupedWithNext,
                                                audioPlayback = state.audioPlayback,
                                                cachedMedia = msg.mediaBlobId?.let { state.mediaCacheById[it] },
                                                highlightedMatch = isHighlightedSearchHit,
                                                searchQuery = activeSearchQuery,
                                                albumMessages = albumGroup,
                                                mediaCacheMap = state.mediaCacheById,
                                                hapticsEnabled = hapticsEnabled,
                                                onEnsureMediaCached = onRequestMediaCache,
                                                onSwipeReply = { onSetReplyTarget(msg) },
                                                onDoubleTapReact = { onToggleReaction(msg.id, "❤️") },
                                                onLongClick = {
                                                    if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    reactionPickerExpanded = false
                                                    contextMenuMessage = msg
                                                },
                                                onOpenMedia = { onOpenMediaViewer(msg) },
                                                onOpenAlbumItem = onOpenMediaViewer,
                                                onToggleReaction = { emoji -> onToggleReaction(msg.id, emoji) },
                                                onVotePoll = { optId -> onVotePoll(msg.id, optId) },
                                                onPlayAudio = { frac -> onPlayOrToggleAudio(msg, frac) },
                                                onCycleAudioSpeed = onCycleAudioSpeed,
                                                onClickInlineButton = { btn -> onClickInlineButton(msg.id, btn) },
                                                onResolveMikaConfirmation = { approved ->
                                                    onResolveMikaConfirmation(approved, msg.mikaTaskId ?: chat.id, msg.mikaAskId)
                                                },
                                                onRetryFailed = { onRetryFailedMessage(msg.id) },
                                                onOpenDiscussion = { onOpenDiscussion(msg) },
                                                onCopyCode = { code ->
                                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                    cm?.setPrimaryClip(ClipData.newPlainText("code", code))
                                                    onToast(strings.copied)
                                                },
                                                onOpenUrl = onOpenUrl,
                                                onToggleTodoItem = { itemId -> onToggleTodoItem(msg.id, itemId) },
                                                onAppendTodoItem = { text -> onAppendTodoItem(msg.id, text) },
                                                onViewPollVoters = { pollId ->
                                                    onLoadPollVoters(pollId)
                                                    activePollVotersId = pollId
                                                },
                                            )
                                            // R8: Never render duplicate thinking capsule while trailing Working3BallsChatPill is active on a streaming placeholder
                                            val isStreamingPlaceholder = isGenerating && msg.deliveryState == "streaming"
                                            if (state.themeSettings.chatDetails.showThinkingSteps && resolvedTrace != null && !isStreamingPlaceholder) {
                                                ChatTurnStepsRow(
                                                    trace = resolvedTrace,
                                                    palette = palette,
                                                    isZh = !strings.isEnglish,
                                                    onClick = { onOpenTurnTrace(msg) },
                                                    modifier = Modifier.padding(start = 6.dp, top = 2.dp, bottom = 4.dp),
                                                )
                                            }
                                            val suppressDuplicateMikaAskUi =
                                                (msg.mikaRequiresConfirmation && (msg.inlineKeyboard.isNotEmpty() || resolvedAskUi?.kind == AskUiBlockKind.CONFIRM)) ||
                                                    (msg.mikaTaskId != null && msg.inlineKeyboard.isNotEmpty() && resolvedAskUi?.kind == AskUiBlockKind.CHOICE)
                                            if (!suppressDuplicateMikaAskUi) {
                                                resolvedAskUi?.let { askBlock ->
                                                    AskUiInteractiveCard(
                                                        block = askBlock,
                                                        palette = palette,
                                                        isZh = !strings.isEnglish,
                                                        onSelectOption = { opt -> onResolveAskUiBlock(msg.id, opt) },
                                                        onSubmitForm = { vals -> onSubmitAskUiForm(msg.id, vals) },
                                                        hapticsEnabled = hapticsEnabled,
                                                        modifier = Modifier.padding(vertical = 4.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Account-scoped SQLite local bot assist & reconnect cards (`F19` / v2.1.25)
                        if (localCards.isNotEmpty()) {
                            items(localCards, key = { "local-card-${it.cardId}" }) { card ->
                                LocalBotAssistCard(
                                    card = card,
                                    palette = palette,
                                    isZh = !strings.isEnglish,
                                    onReconnectConnector = onReconnectConnector,
                                    onOpenBrowserUrl = { u -> onOpenUrl?.invoke(u) },
                                    onUpdateStatus = onUpdateLocalCardStatus,
                                    onDismissCard = onDeleteLocalCard,
                                )
                            }
                        }

                        // Inline trailing Working3BallsChatPill while bot is working (ZERO duplicate bottom avatar!)
                        if (isGenerating) {
                            item(key = "bot-working-3balls-pill") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp, bottom = 4.dp, start = 4.dp),
                                    horizontalArrangement = Arrangement.Start,
                                ) {
                                    Working3BallsChatPill(
                                        isDark = palette.isDark,
                                        reducedMotion = reducedMotion,
                                    )
                                }
                            }
                        }
                    }
                }
                }

                // Scroll-to-Bottom FAB with unread badge overlay
                androidx.compose.animation.AnimatedVisibility(
                    visible = showScrollToBottomFab,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 14.dp, bottom = 14.dp),
                ) {
                    Box {
                        Surface(
                            shape = CircleShape,
                            color = palette.cardBg.copy(alpha = 0.94f),
                            shadowElevation = 4.dp,
                            border = BorderStroke(0.75.dp, palette.groupedBorder),
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable {
                                    scope.launch {
                                        val lastIdx = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                                        if (reducedMotion) listState.scrollToItem(lastIdx)
                                        else listState.animateScrollToItem(lastIdx)
                                    }
                                }
                                .testTag("chat-scroll-to-bottom-fab"),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                TelegramIcon(TelegramGlyph.CHEVRON_DOWN, tint = palette.primaryText, size = 18.dp)
                            }
                        }
                        if (chat.unreadCount > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 4.dp, y = (-4).dp)
                                    .clip(CircleShape)
                                    .background(palette.unreadBadgeActive)
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    text = if (chat.unreadCount > 99) "99+" else "${chat.unreadCount}",
                                    color = palette.unreadBadgeContent,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }

            // R15 (5ad6f712e4): Compact Streaming Session HUD Pill (TPS / output tokens / elapsed)
            state.streamingHudByChat[chat.id]?.let { hud ->
                if (hud.active || hud.outputTokens > 0L) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.Start,
                    ) {
                        StreamingSessionHudPill(
                            hud = hud,
                            palette = palette,
                            isZh = !strings.isEnglish,
                        )
                    }
                }
            }

            // Antigravity-Style Background Tasks Bar & Steerable FIFO Queue & Compaction Progress Banner
            val botIsIdleForQueue = !isGenerating
            BackgroundTasksComposerBar(
                tasks = state.backgroundTasks,
                palette = palette,
                isZh = !strings.isEnglish,
                onWakeTask = onWakeBackgroundTask,
                onStopTask = onStopBackgroundTask,
                onOpenTaskChat = onOpenBackgroundTaskChat,
            )
            QueuedMessagesBarAndSheet(
                chatId = chat.id,
                queued = state.queuedMessagesByChat[chat.id].orEmpty(),
                palette = palette,
                isZh = !strings.isEnglish,
                onSteerNow = onSteerQueuedMessage,
                onMove = onMoveQueuedMessage,
                onEdit = onEditQueuedMessage,
                onDelete = onDeleteQueuedMessage,
                paused = chat.id in state.pausedQueueChats,
                onTogglePause = onToggleQueuePaused,
                onRunNow = onRunQueuedMessageNow,
                onMoveUp = onMoveQueuedMessageUp,
                onClearAll = onClearQueuedMessages,
                isBotIdle = botIsIdleForQueue,
                onCopyText = { txt ->
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("queued_message", txt))
                    onToast(strings.copied)
                },
            )
            contextUsage?.let { usage ->
                if (usage.compacting && usage.manualError.isNullOrBlank()) {
                    ComposerCompactionNotice(
                        usage = usage,
                        palette = palette,
                        isZh = !strings.isEnglish,
                    )
                }
            }

            // 4. Desktop v1.6.9 Pre-Start Bot Bar OR Floating Apple Capsule Composer
            if (isUnstartedBot) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.appBackground)
                        .navigationBarsPadding(),
                ) {
                    TelegramHairlineDivider()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .clickable(onClick = onStartBotChat)
                            .testTag("bot-start-bar"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = strings.botStartAction,
                            color = palette.primaryAccent,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.6.sp,
                        )
                    }
                }
            } else {
                val mentionCandidates = remember(chat.kind, state.fabushiBots, state.serverContacts, strings.isEnglish) {
                    buildList {
                        if (chat.kind == ConversationKind.GROUP) {
                            add("everyone" to (if (strings.isEnglish) "Notify all members & bots" else "提及所有成员与智能体"))
                        }
                        state.fabushiBots.forEach { b ->
                            if (b.username.isNotBlank()) add(b.username to b.displayName)
                        }
                        state.serverContacts.forEach { c ->
                            if (c.username.isNotBlank()) add(c.username to c.displayName)
                        }
                    }.distinctBy { it.first.lowercase() }
                }
                val skillSuggestions = remember(state.marketplace.connections, state.marketplace.skills) {
                    buildList {
                        state.marketplace.connections.forEach { conn ->
                            add(conn.appId.substringAfter(':') to (conn.name.ifBlank { conn.appId }))
                        }
                        state.marketplace.skills.forEach { sk ->
                            add(sk.slug to sk.name)
                        }
                    }.distinctBy { it.first.lowercase() }
                }
                val isComposerBotGenerating = chat.isBot && chat.botExecutionState.trim().lowercase()
                    .let { it.isNotEmpty() && it !in setOf("idle", "sleeping", "active_sleep", "waiting", "watching") }

                TelegramComposer(
                    chat = chat,
                    draftText = chat.draftText,
                    replyTarget = state.replyTarget,
                    editTarget = state.editTarget,
                    recordingState = state.recordingState,
                    slashCommands = state.slashCommands,
                    stickerPacks = state.stickerPacks,
                    gifCatalog = state.gifCatalog,
                    onDraftChange = onUpdateDraft,
                    onClearReplyOrEdit = {
                        onSetReplyTarget(null)
                        onSetEditTarget(null)
                    },
                    onSendMessage = onSendMessage,
                    onSendSticker = onSendSticker,
                    onSendGif = onSendGif,
                    onOpenAttachmentSheet = { onSetAttachmentSheetOpen(true) },
                    onOpenMiniApp = onOpenMiniApp,
                    onToggleRecordMode = onToggleRecordMode,
                    onStartRecording = onStartRecording,
                    onPermissionDenied = onToast,
                    onDragRecording = onDragRecording,
                    onCancelRecording = onCancelRecording,
                    onFinishRecording = onFinishRecording,
                    contextUsage = if (chat.isBot) contextUsage else null,
                    onOpenContextUsage = onOpenContextUsage,
                    currentModel = matchingFabushiBot?.preferredModel?.ifBlank { "default" },
                    onOpenModelPicker = { showModelPicker = true },
                    isBotGenerating = isComposerBotGenerating,
                    onStopGeneration = onStopBotGeneration,
                    mentionCandidates = mentionCandidates,
                    skillSuggestions = skillSuggestions,
                    onSendMedia = onSendMedia,
                    onToast = onToast,
                    hapticsEnabled = hapticsEnabled,
                    onStartHandsFreeRecording = onStartHandsFreeRecording,
                    onLockRecording = onLockRecording,
                    activeInlineBotResults = state.activeInlineBotResults,
                    onQueryInlineBot = onQueryInlineBot,
                    onSelectInlineResult = onSelectInlineResult,
                    onClearInlineResults = onClearInlineResults,
                )
            }
        }

        // ====================================================================
        // Root-Level Overlays (never inside the Column!)
        // ====================================================================

        // 1. Hoisted Root Attachment Sheet
        TelegramAttachmentRootOverlay(
            visible = state.composerAttachmentSheetOpen,
            onDismiss = { onSetAttachmentSheetOpen(false) },
            onPickPhotoOrFile = { mediaPickerLauncher.launch(arrayOf("*/*")) },
            onOpenPollCreator = { showPollCreator = true },
            onOpenContactDialog = { showContactDialog = true },
            onRequestLocation = {
                val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (fine || coarse) {
                    val coords = fetchRealDeviceLocationOrNull(context)
                    if (coords != null) {
                        onSendLocation(coords.first, coords.second, if (strings.isEnglish) "Current Location" else "当前位置")
                    } else {
                        onToast(if (strings.isEnglish) "Unable to acquire GPS fix." else "暂未获取到有效定位，请确认已开启定位服务")
                    }
                } else {
                    locationPermLauncher.launch(
                        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    )
                }
            },
            onRequestQuickVoice = {
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                if (granted) onStartHandsFreeRecording() else voicePermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
        )

        // 2. Desktop v1.6.6 / v2.1.8 Muse 4-Tab Peer/Bot Inspector
        MuseInspectorSheet(
            visible = showMuseInspector,
            chat = chat,
            messages = messages,
            fabushiBot = matchingFabushiBot,
            computers = state.cloudComputer.nodes,
            boundNodeId = state.botComputerBindings[botIdKey] ?: matchingFabushiBot?.boundNodeId,
            onDismiss = { showMuseInspector = false },
            onToggleMute = onToggleMuteChat,
            onTogglePin = onTogglePinChat,
            onSetTtl = onSetChatTtl,
            onClearHistory = onClearChatHistory,
            onLeaveChat = onLeaveChat,
            onOpenSecretVerify = onOpenSecretVerify,
            onOpenChannelStats = onOpenChannelStats,
            onOpenMediaViewer = onOpenMediaViewer,
            onSendQuickCommand = { cmd -> onSendMessage(cmd, false, null, null) },
            onPatchBot = onPatchFabushiBot,
            onBindBotComputer = onBindBotComputer,
            onToast = onToast,
            onOpenContextUsage = onOpenContextUsage,
            onStartNewChat = onStartNewChat,
            onOpenUsageReport = onOpenUsageReport,
            integrationsState = state.integrationsState,
            onForkSession = onForkSession,
            onDiffSession = onDiffSession,
            onRevertSession = onRevertSession,
            onUnrevertSession = onUnrevertSession,
            onShareSession = onShareSession,
            onSetSessionMode = onSetSessionMode,
            onSetSessionGoal = onSetSessionGoal,
        )

        // 2b. Model Picker Sheet for Bot chats (live models + reasoning effort)
        if (showModelPicker && matchingFabushiBot != null) {
            ComposerModelPickerSheet(
                currentModel = matchingFabushiBot.preferredModel,
                palette = palette,
                isZh = !strings.isEnglish,
                onSelectModel = { model ->
                    onPatchFabushiBot(botIdKey, null, null, null, null, model, null, null)
                },
                onDismiss = { showModelPicker = false },
                liveModels = state.availableModels,
                reasoningEffort = state.selectedReasoningEffort,
                onSelectReasoningEffort = onSelectReasoningEffort,
            )
        }

        // 3. Message Long-Press Frosted Quick Reaction Pill (6 + 32-Emoji Expand) + Full Action Sheet
        contextMenuMessage?.let { msg ->
            val firstSafeUrl = remember(msg.id, msg.text, msg.entities) {
                extractFirstSafeHttpUrl(msg.text, msg.entities)
            }
            TelegramBottomSheet(
                visible = true,
                onDismiss = {
                    contextMenuMessage = null
                    reactionPickerExpanded = false
                },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 540.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Frosted Quick Reaction Pill (6 emojis + '+' toggle for full 32-emoji 8-col grid)
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = palette.groupedRowBg.copy(alpha = 0.92f),
                        border = BorderStroke(0.6.dp, palette.groupedBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                QUICK_TAPBACK_EMOJIS.forEach { emoji ->
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .background(palette.surfaceColor)
                                            .clickable {
                                                if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onToggleReaction(msg.id, emoji)
                                                contextMenuMessage = null
                                                reactionPickerExpanded = false
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(emoji, fontSize = 18.sp)
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(if (reactionPickerExpanded) palette.primaryAccent else palette.inputBg)
                                        .clickable { reactionPickerExpanded = !reactionPickerExpanded }
                                        .testTag("reaction-picker-expand-button"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TelegramIcon(
                                        glyph = if (reactionPickerExpanded) TelegramGlyph.CLOSE else TelegramGlyph.PLUS,
                                        tint = if (reactionPickerExpanded) Color.White else palette.primaryText,
                                        size = 16.dp,
                                    )
                                }
                            }
                            if (reactionPickerExpanded) {
                                TelegramHairlineDivider()
                                EXPANDED_REACTION_EMOJIS.chunked(8).forEach { rowEmojis ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        rowEmojis.forEach { emoji ->
                                            Box(
                                                modifier = Modifier
                                                    .size(34.dp)
                                                    .clip(CircleShape)
                                                    .clickable {
                                                        if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        onToggleReaction(msg.id, emoji)
                                                        contextMenuMessage = null
                                                        reactionPickerExpanded = false
                                                    },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(emoji, fontSize = 18.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    TelegramHairlineDivider()
                    ContextMenuRow(TelegramGlyph.REPLY_ARROW, if (strings.isEnglish) "Reply" else "回复") {
                        onSetReplyTarget(msg)
                        contextMenuMessage = null
                    }
                    if (msg.text.isNotBlank()) {
                        ContextMenuRow(TelegramGlyph.CHAT_BUBBLE, if (strings.isEnglish) "Quote in Reply" else "引用文本回复") {
                            val snippet = msg.text.trim().take(180).replace("\n", "\n> ")
                            onUpdateDraft("> $snippet\n\n${chat.draftText}")
                            onSetReplyTarget(msg)
                            contextMenuMessage = null
                        }
                        ContextMenuRow(TelegramGlyph.COPY, strings.copy) {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("message", msg.text))
                            onToast(strings.copied)
                            contextMenuMessage = null
                        }
                        ContextMenuRow(TelegramGlyph.DOCUMENT_FILE, if (strings.isEnglish) "Select Text" else "选择部分文本") {
                            selectTextMessage = msg
                            contextMenuMessage = null
                        }
                    }
                    if (!msg.outgoing && (chat.isBot || msg.turnTrace != null || state.turnTracesByMessage.containsKey(msg.id) || msg.mikaStepLogs.isNotEmpty())) {
                        ContextMenuRow(TelegramGlyph.HERMES_SPARK, if (strings.isEnglish) "Thinking & Trace Waterfall" else "思考过程与执行追踪") {
                            onOpenTurnTrace(msg)
                            contextMenuMessage = null
                        }
                    }
                    ContextMenuRow(TelegramGlyph.CHAT_BUBBLE, if (strings.isEnglish) "Branch Side Thread" else "从此消息开启支线话题") {
                        onBranchSideThread(msg)
                        contextMenuMessage = null
                    }
                    if (firstSafeUrl != null) {
                        ContextMenuRow(TelegramGlyph.LINK_CHAIN, if (strings.isEnglish) "Instant View Reader" else "即时阅读视图 (Instant View)") {
                            onFetchInstantView(firstSafeUrl)
                            contextMenuMessage = null
                        }
                    }
                    if (msg.outgoing && msg.text.isNotBlank() && !chat.isSecretChat) {
                        ContextMenuRow(TelegramGlyph.PENCIL, if (strings.isEnglish) "Edit" else "编辑") {
                            onSetEditTarget(msg)
                            contextMenuMessage = null
                        }
                    }
                    ContextMenuRow(TelegramGlyph.PIN, if (msg.pinned) strings.unpinAction else strings.pinAction) {
                        onTogglePinMessage(msg.id)
                        contextMenuMessage = null
                    }
                    if (msg.text.isNotBlank() && state.showTranslateButton) {
                        ContextMenuRow(TelegramGlyph.TRANSLATE, if (strings.isEnglish) "Translate" else "翻译") {
                            onTranslateMessage(msg.id)
                            contextMenuMessage = null
                        }
                    }
                    if (!chat.isSecretChat && !chat.noForwards) {
                        ContextMenuRow(TelegramGlyph.FORWARD_ARROW, if (strings.isEnglish) "Forward" else "转发") {
                            forwardMessageTarget = msg
                            contextMenuMessage = null
                        }
                    } else {
                        ContextMenuRow(
                            glyph = TelegramGlyph.LOCK_CLOSED,
                            label = if (strings.isEnglish) "Forwarding Disabled (Protected)" else "已禁止转发（隐私保护）",
                            tint = palette.secondaryText,
                        ) {
                            onToast(if (strings.isEnglish) "Forwarding is disabled in this protected chat." else "当前会话受隐私保护，禁止转发消息")
                            contextMenuMessage = null
                        }
                    }
                    ContextMenuRow(TelegramGlyph.BOOKMARK_SAVED, if (strings.isEnglish) "Save with Tag" else "收藏并打标签") {
                        saveTagTarget = msg
                        contextMenuMessage = null
                    }
                    ContextMenuRow(TelegramGlyph.INFO_CIRCLE, if (strings.isEnglish) "Report Message" else "举报消息") {
                        reportTargetMessage = msg
                        contextMenuMessage = null
                    }
                    ContextMenuRow(
                        glyph = TelegramGlyph.TRASH,
                        label = strings.delete,
                        tint = palette.destructiveRed,
                    ) {
                        onDeleteMessage(msg.id, true)
                        contextMenuMessage = null
                    }
                }
            }
        }

        // 3b. Dedicated Select-Text Sheet (conflict-free SelectionContainer outside message bubbles!)
        selectTextMessage?.let { target ->
            TelegramBottomSheet(visible = true, onDismiss = { selectTextMessage = null }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (strings.isEnglish) "Select Text" else "长按拖动选择文本",
                            color = palette.primaryText,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                        )
                        TextButton(onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("message", target.text))
                            onToast(strings.copied)
                            selectTextMessage = null
                        }) {
                            Text(if (strings.isEnglish) "Copy All" else "复制全部", color = palette.primaryAccent)
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.groupedRowBg,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        SelectionContainer {
                            Text(
                                text = target.text,
                                color = palette.primaryText,
                                fontSize = palette.settings.boundedFontSp,
                                lineHeight = (palette.settings.messageFontSizeSp.coerceIn(12, 22) + 6).sp,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    }
                }
            }
        }

        // 3c. Swipeable `name / topic` Side-Chat & Topic Switcher Sheet (`F16`)
        if (showSideChatSwitcher) {
            SideChatSwitcherSheet(
                chat = chat,
                topics = topics,
                activeTopicId = state.activeTopicId,
                palette = palette,
                isZh = !strings.isEnglish,
                onSelectTopic = { tid ->
                    onSelectTopic(tid)
                    showSideChatSwitcher = false
                },
                onCreateTopic = { title ->
                    onCreateTopic(title)
                    showSideChatSwitcher = false
                },
                onDeleteTopic = onDeleteTopic,
                onOpenInspector = {
                    showSideChatSwitcher = false
                    showMuseInspector = true
                },
                onDismiss = { showSideChatSwitcher = false },
            )
        }

        // 3d. Instant View Reader Sheet (`F22`)
        state.activeInstantView?.let { article ->
            InstantViewReaderSheet(
                article = article,
                palette = palette,
                isZh = !strings.isEnglish,
                onOpenInBrowser = { u ->
                    onCloseInstantView()
                    onOpenUrl?.invoke(u)
                },
                onDismiss = onCloseInstantView,
            )
        }

        // 3e. Scheduled Messages Sheet (`F22`, `R11` Edit & Delete)
        if (showScheduledSheet) {
            ScheduledMessagesSheet(
                scheduled = state.scheduledMessagesByChat[chat.id].orEmpty(),
                palette = palette,
                isZh = !strings.isEnglish,
                onSchedule = { txt, whenMs, online ->
                    onSendScheduledMessage(txt, whenMs, online)
                },
                onSendNow = onSendScheduledNow,
                onUpdateScheduled = onUpdateScheduledMessage,
                onDeleteScheduled = onDeleteScheduledMessage,
                onDismiss = { showScheduledSheet = false },
            )
        }

        // 4. Forward Target Picker Sheet
        forwardMessageTarget?.let { msg ->
            TelegramBottomSheet(visible = true, onDismiss = { forwardMessageTarget = null }) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(if (strings.isEnglish) "Forward to..." else "转发给…", color = palette.primaryText, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    state.chats.take(10).forEach { target ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    onForwardMessage(msg, target.id)
                                    forwardMessageTarget = null
                                }
                                .padding(vertical = 8.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TelegramAvatar(idSeed = target.id, title = target.title, size = 36.dp, kind = target.kind)
                            Spacer(Modifier.width(10.dp))
                            Text(target.title, color = palette.primaryText, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // 5. Channel Statistics Sheet (guarded against empty dailyViewsBars!)
        state.channelStatsSnapshot?.let { stats ->
            TelegramBottomSheet(visible = true, onDismiss = onCloseChannelStats) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("频道统计 · ${chat.title}", color = palette.primaryText, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("${stats.subscribers}", color = palette.primaryText, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text("订阅者", color = palette.secondaryText, fontSize = 11.sp)
                        }
                        Column {
                            Text("${stats.avgViewsPerPost}", color = palette.primaryText, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text("平均阅读", color = palette.secondaryText, fontSize = 11.sp)
                        }
                        Column {
                            Text("${stats.reactionsPerPost}", color = palette.primaryText, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text("篇均互动", color = palette.secondaryText, fontSize = 11.sp)
                        }
                    }
                    if (stats.dailyViewsBars.isNotEmpty()) {
                        val maxBar = (stats.dailyViewsBars.maxOrNull() ?: 1).coerceAtLeast(1)
                        Canvas(modifier = Modifier.fillMaxWidth().height(90.dp)) {
                            val barW = size.width / (stats.dailyViewsBars.size * 1.8f)
                            val gap = barW * 0.8f
                            stats.dailyViewsBars.forEachIndexed { idx, value ->
                                val h = (value.toFloat() / maxBar.toFloat()) * size.height * 0.9f
                                drawRoundRect(
                                    color = palette.primaryAccent,
                                    topLeft = Offset(idx * (barW + gap), size.height - h),
                                    size = Size(barW, h),
                                    cornerRadius = CornerRadius(6f, 6f),
                                )
                            }
                        }
                    } else {
                        Text("暂无历史浏览趋势数据", color = palette.secondaryText, fontSize = 12.sp)
                    }
                }
            }
        }

        // 6. Channel Discussion Sheet
        state.discussionSheetMessage?.let { rootMsg ->
            val comments = state.discussionCommentsByMessage[rootMsg.id].orEmpty()
            var commentDraft by remember(rootMsg.id) { mutableStateOf("") }
            TelegramBottomSheet(visible = true, onDismiss = { onOpenDiscussion(null) }) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("频道评论 (${comments.size})", color = palette.primaryText, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    if (comments.isEmpty()) {
                        Text("暂无评论", color = palette.secondaryText, fontSize = 13.sp)
                    } else {
                        comments.takeLast(8).forEach { c ->
                            Surface(shape = RoundedCornerShape(10.dp), color = palette.cardBg, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(c.senderName, color = palette.primaryAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    Text(c.text, color = palette.primaryText, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(palette.inputBg)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                        ) {
                            if (commentDraft.isEmpty()) Text("写下评论…", color = palette.hintText, fontSize = 14.sp)
                            BasicTextField(
                                value = commentDraft,
                                onValueChange = { commentDraft = it },
                                textStyle = TextStyle(color = palette.primaryText, fontSize = 14.sp),
                                cursorBrush = SolidColor(palette.searchCursorColor),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Button(
                            enabled = commentDraft.isNotBlank(),
                            onClick = {
                                onPostDiscussionComment(rootMsg, commentDraft.trim())
                                commentDraft = ""
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                        ) {
                            Text("发送")
                        }
                    }
                }
            }
        }

        // 7. Hoisted Poll Creator & Contact Share Dialogs
        if (showPollCreator) {
            TelegramPollCreatorDialog(
                onDismiss = { showPollCreator = false },
                onCreatePoll = onSendPoll,
            )
        }
        if (showContactDialog) {
            TelegramContactShareDialog(
                onDismiss = { showContactDialog = false },
                onSendContact = onSendContact,
            )
        }

        // 8. R11: Callback Query Alert Dialog
        state.activeCallbackAlert?.let { (title, body) ->
            AlertDialog(
                onDismissRequest = onDismissCallbackAlert,
                containerColor = palette.modalBg,
                titleContentColor = palette.primaryText,
                textContentColor = palette.primaryText,
                modifier = Modifier.testTag("bot-callback-alert-dialog"),
                title = { Text(title.ifBlank { if (strings.isEnglish) "Bot Notice" else "机器人提示" }, fontWeight = FontWeight.Bold) },
                text = { Text(body, fontSize = 14.sp) },
                confirmButton = {
                    Button(
                        onClick = onDismissCallbackAlert,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                    ) {
                        Text(if (strings.isEnglish) "OK" else "知道了")
                    }
                },
            )
        }

        // 9. R11: Poll Voters Sheet
        activePollVotersId?.let { pid ->
            val voters = state.pollVotersByPollId[pid].orEmpty()
            TelegramBottomSheet(visible = true, onDismiss = { activePollVotersId = null }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .testTag("poll-voters-sheet"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (strings.isEnglish) "Poll Voters (${voters.size})" else "投票参与者 (${voters.size})",
                        color = palette.primaryText,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                    )
                    if (voters.isEmpty()) {
                        Text(
                            text = if (strings.isEnglish) "No public voters returned." else "暂无公开投票人记录",
                            color = palette.secondaryText,
                            fontSize = 13.sp,
                        )
                    } else {
                        voters.forEach { voter ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.groupedRowBg)
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(voter.displayName.ifBlank { voter.userId }, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    if (voter.username.isNotBlank()) {
                                        Text("@${voter.username.trimStart('@')}", color = palette.secondaryText, fontSize = 11.sp)
                                    }
                                }
                                Text("#${voter.optionId + 1}", color = palette.primaryAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // 10. R11: Join Requests Moderation Sheet
        if (showJoinRequestsSheet) {
            val requests = state.joinRequestsByChat[chat.id].orEmpty()
            TelegramBottomSheet(visible = true, onDismiss = { showJoinRequestsSheet = false }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .testTag("join-requests-sheet"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (strings.isEnglish) "Join Requests (${requests.size})" else "待审批入群申请 (${requests.size})",
                            color = palette.primaryText,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                        )
                        TextButton(onClick = onLoadJoinRequests) {
                            Text(if (strings.isEnglish) "Refresh" else "刷新", color = palette.primaryAccent, fontSize = 12.sp)
                        }
                    }
                    if (requests.isEmpty()) {
                        Text(
                            text = if (strings.isEnglish) "No pending join requests." else "暂无待审批的入群申请",
                            color = palette.secondaryText,
                            fontSize = 13.sp,
                        )
                    } else {
                        requests.forEach { req ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = palette.groupedRowBg,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(req.displayName.ifBlank { req.userId }, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    if (req.bio.isNotBlank()) {
                                        Text(req.bio, color = palette.secondaryText, fontSize = 12.sp)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { onDecideJoinRequest(req.userId, true) },
                                            colors = ButtonDefaults.buttonColors(containerColor = palette.approveActionBg, contentColor = Color.White),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text(if (strings.isEnglish) "Approve" else "批准", fontSize = 12.sp)
                                        }
                                        OutlinedButton(
                                            onClick = { onDecideJoinRequest(req.userId, false) },
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text(if (strings.isEnglish) "Decline" else "拒绝", color = palette.destructiveRed, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 11. R11: Admin Log Sheet
        if (showAdminLogSheet) {
            val entries = state.adminLogByChat[chat.id].orEmpty()
            TelegramBottomSheet(visible = true, onDismiss = { showAdminLogSheet = false }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .testTag("admin-log-sheet"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (strings.isEnglish) "Admin Log (${entries.size})" else "管理员操作日志 (${entries.size})",
                        color = palette.primaryText,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                    )
                    if (entries.isEmpty()) {
                        Text(if (strings.isEnglish) "No recent admin events." else "暂无近期管理操作记录", color = palette.secondaryText, fontSize = 13.sp)
                    } else {
                        entries.forEach { entry ->
                            Surface(shape = RoundedCornerShape(10.dp), color = palette.groupedRowBg, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("${entry.actorName} · ${entry.action}", color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    if (entry.detail.isNotBlank()) {
                                        Text(entry.detail, color = palette.secondaryText, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 12. R11: Chat Boosts Sheet
        if (showBoostsSheet) {
            val boost = state.chatBoostsByChat[chat.id] ?: ChatBoostSummary(chatId = chat.id)
            TelegramBottomSheet(visible = true, onDismiss = { showBoostsSheet = false }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .testTag("chat-boosts-sheet"),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = if (strings.isEnglish) "Chat Boosts · Level ${boost.level}" else "助力等级 · Lv.${boost.level}",
                        color = palette.primaryText,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                    )
                    Text(
                        text = if (strings.isEnglish) {
                            "${boost.boostCount} boosts · ${boost.nextLevelBoosts} needed for next level · My boosts: ${boost.myBoosts}"
                        } else {
                            "当前 ${boost.boostCount} 次助力 · 距下一级还需 ${boost.nextLevelBoosts} 次 · 我的助力：${boost.myBoosts}"
                        },
                        color = palette.secondaryText,
                        fontSize = 13.sp,
                    )
                    Button(
                        onClick = onBoostChat,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (strings.isEnglish) "Boost This Chat" else "助力此频道 / 群组", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // 13. R11: Shared Media Tabs Sheet
        if (showSharedMediaSheet) {
            val mediaItems = state.sharedMediaByChatAndType["${chat.id}:$sharedMediaTab"].orEmpty()
            TelegramBottomSheet(visible = true, onDismiss = { showSharedMediaSheet = false }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 500.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .testTag("shared-media-sheet"),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = if (strings.isEnglish) "Shared Media" else "共享媒体与文件",
                        color = palette.primaryText,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "photo" to (if (strings.isEnglish) "Photos" else "图片"),
                            "video" to (if (strings.isEnglish) "Videos" else "视频"),
                            "document" to (if (strings.isEnglish) "Files" else "文件"),
                            "audio" to (if (strings.isEnglish) "Audio" else "音频"),
                            "link" to (if (strings.isEnglish) "Links" else "链接"),
                        ).forEach { (typeKey, label) ->
                            val sel = sharedMediaTab == typeKey
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (sel) palette.primaryAccent else palette.inputBg,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        sharedMediaTab = typeKey
                                        onLoadSharedMedia(typeKey)
                                    },
                            ) {
                                Text(
                                    text = label,
                                    color = if (sel) Color.White else palette.primaryText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                    if (mediaItems.isEmpty()) {
                        Text(if (strings.isEnglish) "No items in this category." else "该分类下暂无共享媒体", color = palette.secondaryText, fontSize = 13.sp)
                    } else {
                        mediaItems.forEach { item ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = palette.groupedRowBg,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        showSharedMediaSheet = false
                                        onOpenMediaViewer(item)
                                    },
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = item.mediaCaption?.takeIf { it.isNotBlank() }
                                            ?: item.mediaFileName?.takeIf { it.isNotBlank() }
                                            ?: item.text.ifBlank { item.contentType },
                                        color = palette.primaryText,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text("${item.senderName} · ${item.time}", color = palette.secondaryText, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 14. R11: Permissions, Restrict Member & Transfer Ownership Sheet
        if (showModerationSheet) {
            var allowSendMessages by remember { mutableStateOf(true) }
            var allowSendMedia by remember { mutableStateOf(true) }
            var restrictUserId by remember { mutableStateOf("") }
            var transferUserId by remember { mutableStateOf("") }
            TelegramBottomSheet(visible = true, onDismiss = { showModerationSheet = false }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .testTag("chat-moderation-sheet"),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = if (strings.isEnglish) "Group Permissions & Ownership" else "群组权限、限制成员与转让所有权",
                        color = palette.primaryText,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                    )
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (strings.isEnglish) "Allow Send Messages" else "允许发送消息", color = palette.primaryText, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Switch(checked = allowSendMessages, onCheckedChange = { allowSendMessages = it })
                    }
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (strings.isEnglish) "Allow Send Media" else "允许发送媒体", color = palette.primaryText, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Switch(checked = allowSendMedia, onCheckedChange = { allowSendMedia = it })
                    }
                    Button(
                        onClick = {
                            onUpdateChatPermissions("""{"can_send_messages":$allowSendMessages,"can_send_media":$allowSendMedia}""")
                            showModerationSheet = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (strings.isEnglish) "Save Permissions" else "保存默认权限")
                    }
                    HorizontalDivider(color = palette.groupedBorder, thickness = 0.6.dp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = restrictUserId,
                            onValueChange = { restrictUserId = it },
                            label = { Text(if (strings.isEnglish) "Member User ID" else "限制成员 User ID", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            enabled = restrictUserId.isNotBlank(),
                            onClick = {
                                onRestrictChatMember(restrictUserId.trim(), """{"can_send_messages":false}""")
                                restrictUserId = ""
                            },
                        ) {
                            Text(if (strings.isEnglish) "Mute" else "禁言", color = palette.destructiveRed, fontSize = 12.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = transferUserId,
                            onValueChange = { transferUserId = it },
                            label = { Text(if (strings.isEnglish) "New Owner User ID" else "新群主 User ID", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            enabled = transferUserId.isNotBlank(),
                            onClick = {
                                onTransferChatOwnership(transferUserId.trim(), null)
                                transferUserId = ""
                            },
                        ) {
                            Text(if (strings.isEnglish) "Transfer" else "转让", color = palette.destructiveRed, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // 15. R11: Save Message with Tag Dialog
        saveTagTarget?.let { target ->
            var tagDraft by remember(target.id) { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { saveTagTarget = null },
                containerColor = palette.modalBg,
                titleContentColor = palette.primaryText,
                textContentColor = palette.primaryText,
                title = { Text(if (strings.isEnglish) "Add Saved Tag" else "收藏并添加标签", fontWeight = FontWeight.Bold) },
                text = {
                    OutlinedTextField(
                        value = tagDraft,
                        onValueChange = { tagDraft = it },
                        label = { Text(if (strings.isEnglish) "Tag (e.g. work, idea)" else "标签名（如：工作、灵感）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                confirmButton = {
                    Button(
                        enabled = tagDraft.isNotBlank(),
                        onClick = {
                            onAddSavedTag(target.id, tagDraft.trim().trimStart('#'))
                            saveTagTarget = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                    ) {
                        Text(if (strings.isEnglish) "Save" else "保存")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { saveTagTarget = null }) { Text(strings.cancel) }
                },
            )
        }

        // 16. R11: Report Message Dialog
        reportTargetMessage?.let { target ->
            var reasonDraft by remember(target.id) { mutableStateOf("spam") }
            AlertDialog(
                onDismissRequest = { reportTargetMessage = null },
                containerColor = palette.modalBg,
                titleContentColor = palette.primaryText,
                textContentColor = palette.primaryText,
                title = { Text(if (strings.isEnglish) "Report Content" else "举报不良内容", fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("spam", "abuse", "illegal").forEach { preset ->
                                val sel = reasonDraft == preset
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (sel) palette.destructiveRed else palette.inputBg,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { reasonDraft = preset },
                                ) {
                                    Text(
                                        text = preset,
                                        color = if (sel) Color.White else palette.primaryText,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                        OutlinedTextField(
                            value = reasonDraft,
                            onValueChange = { reasonDraft = it },
                            label = { Text(if (strings.isEnglish) "Reason" else "举报原因") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = {
                    Button(
                        enabled = reasonDraft.isNotBlank(),
                        onClick = {
                            onReportMessage(target.id, reasonDraft.trim())
                            reportTargetMessage = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.destructiveRed, contentColor = Color.White),
                    ) {
                        Text(if (strings.isEnglish) "Submit Report" else "提交举报")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { reportTargetMessage = null }) { Text(strings.cancel) }
                },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppleMessageRow(
    chat: TelegramChatItem,
    message: TelegramMessageItem,
    groupedPrev: Boolean,
    groupedNext: Boolean,
    audioPlayback: FloatingAudioPlaybackState,
    cachedMedia: CachedMediaState? = null,
    highlightedMatch: Boolean = false,
    searchQuery: String = "",
    albumMessages: List<TelegramMessageItem>? = null,
    mediaCacheMap: Map<String, CachedMediaState> = emptyMap(),
    hapticsEnabled: Boolean = true,
    onEnsureMediaCached: (mediaId: String, mimeType: String?) -> Unit = { _, _ -> },
    onSwipeReply: () -> Unit = {},
    onDoubleTapReact: () -> Unit = {},
    onLongClick: () -> Unit,
    onOpenMedia: () -> Unit,
    onOpenAlbumItem: (TelegramMessageItem) -> Unit = { onOpenMedia() },
    onToggleReaction: (String) -> Unit,
    onVotePoll: (String) -> Unit,
    onPlayAudio: (Float?) -> Unit,
    onCycleAudioSpeed: () -> Unit = {},
    onClickInlineButton: (InlineKeyboardButtonModel) -> Unit,
    onResolveMikaConfirmation: (Boolean) -> Unit,
    onRetryFailed: () -> Unit,
    onOpenDiscussion: () -> Unit,
    onCopyCode: (String) -> Unit,
    onOpenUrl: ((String) -> Unit)? = null,
    onToggleTodoItem: (String) -> Unit = {},
    onAppendTodoItem: (String) -> Unit = {},
    onViewPollVoters: (String) -> Unit = {},
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val outgoing = message.outgoing
    val r = palette.settings.boundedCornerDp
    val innerR = 6.dp
    val bubbleShape = if (outgoing) {
        RoundedCornerShape(
            topStart = r,
            topEnd = if (groupedPrev) innerR else r,
            bottomStart = r,
            bottomEnd = if (groupedNext) innerR else r,
        )
    } else {
        RoundedCornerShape(
            topStart = if (groupedPrev) innerR else r,
            topEnd = r,
            bottomStart = if (groupedNext) innerR else r,
            bottomEnd = r,
        )
    }

    val seeThrough = palette.settings.hasActiveBackdrop && palette.settings.chatDetails.seeThroughBubbles
    val canvasColor = if (palette.settings.hasActiveBackdrop) {
        resolveWashedBackdropColor(palette.settings.backdropScene, palette.isDark, palette.settings.boundedBackdropStrength)
    } else {
        palette.appBackground
    }
    val outgoingBotHue = if (outgoing && chat.isBot && chat.kind == ConversationKind.DIRECT) {
        chat.avatarColor?.takeIf { isTintedBotHue(it) }?.let { resolveBotHueColors(it, palette.isDark) }
    } else {
        null
    }
    val (resolvedOutgoingBrush, resolvedOutgoingFg) = remember(
        outgoing,
        palette,
        seeThrough,
        canvasColor,
        outgoingBotHue,
    ) {
        when {
            palette.settings.messageColorMode == MessageColorMode.CUSTOM -> {
                val base = Color(palette.settings.customMessageColorArgb.toInt())
                val (fill, fg) = resolveChatBubbleColors(base, canvasColor, palette.isDark, seeThrough)
                Brush.verticalGradient(listOf(fill, fill)) to fg
            }
            outgoingBotHue != null && palette.settings.messageColorMode == MessageColorMode.AGENT -> {
                val (fill, fg) = resolveChatBubbleColors(outgoingBotHue.bubbleFill, canvasColor, palette.isDark, seeThrough)
                val top = if (seeThrough) {
                    fill
                } else {
                    ensureContrastOn(outgoingBotHue.bubbleTop, fg, minRatio = 4.5, fallback = fill)
                }
                Brush.verticalGradient(listOf(top, fill)) to fg
            }
            seeThrough -> {
                val (fill, fg) = resolveChatBubbleColors(palette.outgoingBubbleBottom, canvasColor, palette.isDark, seeThrough = true)
                Brush.verticalGradient(listOf(fill, fill)) to fg
            }
            else -> palette.outgoingBubbleBrush to palette.outgoingText
        }
    }

    val textColor = if (outgoing) resolvedOutgoingFg else palette.incomingText
    val metaColor = if (outgoing) resolvedOutgoingFg.copy(alpha = 0.78f) else palette.incomingMeta
    val linkColor = if (outgoing) resolvedOutgoingFg else palette.linkColor
    val replyBarColor = if (outgoing) resolvedOutgoingFg else palette.primaryAccent
    val codeBg = if (outgoing) {
        if (resolvedOutgoingFg == Color.White) palette.outgoingCodeBg else Color.Black.copy(alpha = 0.08f)
    } else {
        palette.codeBackground
    }
    val codeFg = if (outgoing) resolvedOutgoingFg else palette.codeForeground

    val topPadding = if (groupedPrev) 2.dp else 7.dp
    val showGroupAvatar = !outgoing && (chat.kind == ConversationKind.GROUP || chat.kind == ConversationKind.CHANNEL)

    // Swipe-to-Reply spring state (`44.dp` threshold + haptic)
    val swipeThresholdPx = with(density) { 44.dp.toPx() }
    val swipeMaxPx = with(density) { 64.dp.toPx() }
    var rawSwipeX by remember(message.id) { mutableFloatStateOf(0f) }
    var swipeTriggered by remember(message.id) { mutableStateOf(false) }
    val settledSwipeX by animateFloatAsState(
        targetValue = rawSwipeX,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "msgSwipeReply",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = topPadding, bottom = if (groupedNext) 1.dp else 4.dp)
            .pointerInput(message.id, outgoing, hapticsEnabled) {
                detectHorizontalDragGestures(
                    onDragStart = { swipeTriggered = false },
                    onDragEnd = {
                        if (kotlin.math.abs(rawSwipeX) >= swipeThresholdPx) {
                            onSwipeReply()
                        }
                        rawSwipeX = 0f
                        swipeTriggered = false
                    },
                    onDragCancel = {
                        rawSwipeX = 0f
                        swipeTriggered = false
                    },
                    onHorizontalDrag = { _, dragAmount ->
                        val next = if (outgoing) {
                            (rawSwipeX + dragAmount).coerceIn(-swipeMaxPx, 0f)
                        } else {
                            (rawSwipeX + dragAmount).coerceIn(0f, swipeMaxPx)
                        }
                        rawSwipeX = next
                        if (!swipeTriggered && kotlin.math.abs(next) >= swipeThresholdPx) {
                            swipeTriggered = true
                            if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    },
                )
            },
        horizontalAlignment = if (outgoing) Alignment.End else Alignment.Start,
    ) {
        // Sender name for group incoming first-in-cluster messages
        if (showGroupAvatar && !groupedPrev && message.senderName.isNotBlank()) {
            Text(
                text = message.senderName,
                color = resolvePeerNameColor(message.senderId.ifBlank { message.senderName }, palette),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 38.dp, bottom = 2.dp),
            )
        }

        Box(modifier = Modifier.fillMaxWidth()) {
            if (kotlin.math.abs(settledSwipeX) > 10f) {
                Box(
                    modifier = Modifier
                        .align(if (outgoing) Alignment.CenterEnd else Alignment.CenterStart)
                        .padding(horizontal = 8.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(palette.primaryAccent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    TelegramIcon(TelegramGlyph.REPLY_ARROW, tint = palette.primaryAccent, size = 15.dp)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset { IntOffset(settledSwipeX.roundToInt(), 0) },
                horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start,
                verticalAlignment = Alignment.Bottom,
            ) {
                if (showGroupAvatar) {
                    if (!groupedNext) {
                        TelegramAvatar(
                            idSeed = message.senderId.ifBlank { message.senderName },
                            title = message.senderName.ifBlank { chat.title },
                            size = 28.dp,
                        )
                    } else {
                        Spacer(Modifier.width(28.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                }

                // Bubble + Floating 26dp Tapbacks wrapper
                Box(modifier = Modifier.widthIn(min = 44.dp, max = 304.dp)) {
                    val resolvedIncomingBg = if (seeThrough) palette.incomingBubble.copy(alpha = 0.84f) else palette.incomingBubble
                    val bubbleModifier = Modifier
                        .padding(top = if (message.reactions.isNotEmpty()) 10.dp else 0.dp)
                        .clip(bubbleShape)
                        .let { base ->
                            if (outgoing) base.background(resolvedOutgoingBrush)
                            else base.background(resolvedIncomingBg)
                        }
                        .let { base ->
                            if (highlightedMatch) base.border(1.5.dp, palette.primaryAccent, bubbleShape)
                            else base
                        }
                        .combinedClickable(
                            onClick = {
                                if (message.mediaBlobId != null || message.contentType in setOf("photo", "video", "file", "document")) {
                                    onOpenMedia()
                                } else if (message.deliveryState == "failed") {
                                    onRetryFailed()
                                }
                            },
                            onDoubleClick = {
                                if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onDoubleTapReact()
                            },
                            onLongClick = onLongClick,
                        )

                    Column(
                        modifier = bubbleModifier.padding(horizontal = 13.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // Forwarded Header
                        message.forwardHeader?.let { fwd ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TelegramIcon(
                                    glyph = TelegramGlyph.FORWARD_ARROW,
                                    tint = if (outgoing) linkColor else palette.primaryAccent,
                                    size = 12.dp,
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = (if (strings.isEnglish) "Forwarded from " else "转发自 ") + fwd.originName,
                                    color = if (outgoing) metaColor else palette.primaryAccent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }

                        // Reply Quote Box
                        message.replyHeader?.let { rep ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (outgoing) palette.outgoingSubCardBg else palette.primaryAccent.copy(alpha = 0.10f))
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(2.5.dp)
                                        .height(26.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(replyBarColor),
                                )
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = rep.senderName,
                                        color = if (outgoing) textColor else palette.primaryAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = rep.quoteText,
                                        color = if (outgoing) metaColor else palette.secondaryText,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        // R5: Caption Parity & InvertCaption (`mediaCaption` separated cleanly from file metadata; never fake-caption photos/videos with raw filename)
                        val (rawMarkdownText, hasRawMarkdownSource) = resolveMessageMarkdownSource(message)
                        val explicitMediaCaption = message.mediaCaption?.takeIf { it.isNotBlank() }
                        val isPhotoOrVideo = message.contentType in setOf("photo", "video")
                        val isFakeFilenameText = isPhotoOrVideo &&
                            explicitMediaCaption == null &&
                            !message.mediaFileName.isNullOrBlank() &&
                            rawMarkdownText.trim() == message.mediaFileName.trim()
                        val effectiveBodyText = when {
                            explicitMediaCaption != null -> explicitMediaCaption
                            isFakeFilenameText -> ""
                            else -> rawMarkdownText
                        }

                        if (message.invertCaption && effectiveBodyText.isNotBlank()) {
                            Text(
                                text = effectiveBodyText,
                                color = textColor,
                                fontSize = palette.settings.boundedFontSp,
                                lineHeight = (palette.settings.messageFontSizeSp.coerceIn(12, 22) + 5).sp,
                                modifier = Modifier.testTag("message-inverted-caption-${message.id}"),
                            )
                        }

                        // Specialized Content Bodies + R11 Media Spoiler Veil
                        var mediaSpoilerRevealed by remember(message.id) { mutableStateOf(!message.mediaSpoiler) }
                        when {
                            !albumMessages.isNullOrEmpty() && albumMessages.size >= 2 -> {
                                Box {
                                    AppleAlbumCard(
                                        messages = albumMessages,
                                        outgoing = outgoing,
                                        mediaCacheMap = mediaCacheMap,
                                        onEnsureMediaCached = onEnsureMediaCached,
                                        onOpenItem = onOpenAlbumItem,
                                    )
                                    if (message.mediaSpoiler && !mediaSpoilerRevealed) {
                                        MediaSpoilerVeilOverlay(
                                            isZh = !strings.isEnglish,
                                            onReveal = { mediaSpoilerRevealed = true },
                                            modifier = Modifier
                                                .matchParentSize()
                                                .testTag("media-spoiler-veil-${message.id}"),
                                        )
                                    }
                                }
                            }

                            message.contentType == "sticker" && !message.stickerEmoji.isNullOrBlank() -> {
                                Text(message.stickerEmoji, fontSize = 52.sp)
                            }

                            message.poll != null -> {
                                ApplePollBody(
                                    poll = message.poll,
                                    outgoing = outgoing,
                                    textColor = textColor,
                                    metaColor = metaColor,
                                    onVote = onVotePoll,
                                    onViewVoters = if (!message.poll.isAnonymous) {
                                        { onViewPollVoters(message.id) }
                                    } else null,
                                )
                            }

                            message.contentType == "voice" -> {
                                val isActiveVoice = audioPlayback.active && audioPlayback.messageId == message.id
                                AppleVoiceBody(
                                    message = message,
                                    outgoing = outgoing,
                                    isPlaying = isActiveVoice && audioPlayback.isPlaying,
                                    progress = if (isActiveVoice) audioPlayback.progressFraction else 0f,
                                    speedMultiplier = if (isActiveVoice) audioPlayback.speedMultiplier else 1.0f,
                                    cachedMedia = cachedMedia,
                                    textColor = textColor,
                                    metaColor = metaColor,
                                    onTogglePlay = { onPlayAudio(null) },
                                    onSeekFraction = { frac -> onPlayAudio(frac) },
                                    onCycleSpeed = onCycleAudioSpeed,
                                )
                            }

                            message.contentType == "videoNote" -> {
                                val progress = if (audioPlayback.active && audioPlayback.messageId == message.id) audioPlayback.progressFraction else 0f
                                Box(
                                    modifier = Modifier
                                        .size(160.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.25f))
                                        .clickable(onClick = onOpenMedia),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TelegramIcon(TelegramGlyph.PLAY, tint = Color.White, size = 34.dp)
                                    if (progress > 0f) {
                                        Canvas(modifier = Modifier.fillMaxSize()) {
                                            drawArc(
                                                color = Color.White,
                                                startAngle = -90f,
                                                sweepAngle = 360f * progress,
                                                useCenter = false,
                                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.dp.toPx()),
                                            )
                                        }
                                    }
                                }
                            }

                            message.contentType in setOf("photo", "video", "file", "document", "audio") || message.mediaBlobId != null || !message.mediaThumbnailDataUrl.isNullOrBlank() -> {
                                Box {
                                    AppleMediaCard(
                                        message = message,
                                        outgoing = outgoing,
                                        textColor = textColor,
                                        metaColor = metaColor,
                                        cachedMedia = cachedMedia,
                                        onEnsureMediaCached = onEnsureMediaCached,
                                        onOpen = onOpenMedia,
                                    )
                                    if (message.mediaSpoiler && !mediaSpoilerRevealed) {
                                        MediaSpoilerVeilOverlay(
                                            isZh = !strings.isEnglish,
                                            onReveal = { mediaSpoilerRevealed = true },
                                            modifier = Modifier
                                                .matchParentSize()
                                                .testTag("media-spoiler-veil-${message.id}"),
                                        )
                                    }
                                }
                            }

                            message.contentType == "location" -> {
                                val lat = message.latitude
                                val lon = message.longitude
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (outgoing) palette.outgoingSubCardBg else palette.inputBg)
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TelegramIcon(TelegramGlyph.LOCATION_PIN, tint = if (outgoing) linkColor else palette.primaryAccent, size = 20.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Column {
                                        Text(message.venueTitle ?: "共享位置", color = textColor, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Text(
                                            text = if (lat != null && lon != null) "%.4f, %.4f".format(lat, lon) else "位置信息不可用",
                                            color = metaColor,
                                            fontSize = 11.sp,
                                        )
                                    }
                                }
                            }

                            message.contentType == "contact" -> {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (outgoing) palette.outgoingSubCardBg else palette.inputBg)
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TelegramIcon(TelegramGlyph.CONTACTS, tint = if (outgoing) linkColor else palette.primaryAccent, size = 20.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Column {
                                        Text(message.contactName ?: "联系人", color = textColor, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        if (!message.contactPhone.isNullOrBlank()) {
                                            Text(message.contactPhone, color = if (outgoing) linkColor else palette.primaryAccent, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }

                        // R11: Interactive Todo Checklist Card (mutation locked on Secret Chats per R3)
                        if (message.todoItems.isNotEmpty()) {
                            AppleTodoChecklistCard(
                                title = message.todoTitle,
                                items = message.todoItems,
                                outgoing = outgoing,
                                lockedForSecret = chat.isSecretChat,
                                textColor = textColor,
                                metaColor = metaColor,
                                accentColor = if (outgoing) linkColor else palette.primaryAccent,
                                isZh = !strings.isEnglish,
                                onToggleItem = onToggleTodoItem,
                                onAppendItem = onAppendTodoItem,
                                modifier = Modifier.testTag("todo-checklist-card-${message.id}"),
                            )
                        }

                        // R11: WebPage Link Preview Card
                        message.webPagePreview?.let { preview ->
                            if (isSafeHttpUrl(preview.url)) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (outgoing) palette.outgoingSubCardBg else palette.inputBg,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { onOpenUrl?.invoke(preview.url) }
                                        .testTag("webpage-preview-card-${message.id}"),
                                ) {
                                    Row(modifier = Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Box(
                                            modifier = Modifier
                                                .width(3.dp)
                                                .height(44.dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(if (outgoing) linkColor else palette.primaryAccent),
                                        )
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            if (preview.siteName.isNotBlank()) {
                                                Text(
                                                    text = preview.siteName,
                                                    color = if (outgoing) linkColor else palette.primaryAccent,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (preview.title.isNotBlank()) {
                                                Text(
                                                    text = preview.title,
                                                    color = textColor,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (preview.description.isNotBlank()) {
                                                Text(
                                                    text = preview.description,
                                                    color = metaColor,
                                                    fontSize = 11.sp,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // R11: Sandboxed HtmlWidget Safe Card (opens strictly validated http(s) URL in InChatBrowserSheet)
                        message.htmlWidgetUrl?.takeIf(::isSafeHttpUrl)?.let { widgetUrl ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (outgoing) palette.outgoingSubCardBg else palette.inputBg,
                                border = BorderStroke(0.6.dp, (if (outgoing) linkColor else palette.primaryAccent).copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onOpenUrl?.invoke(widgetUrl) }
                                    .testTag("html-widget-card-${message.id}"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    TelegramIcon(TelegramGlyph.MINI_APP_GRID, tint = if (outgoing) linkColor else palette.primaryAccent, size = 18.dp)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = message.htmlWidgetTitle?.takeIf { it.isNotBlank() }
                                                ?: if (strings.isEnglish) "Interactive Widget" else "交互式小组件",
                                            color = textColor,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = if (strings.isEnglish) "Sandboxed HTML · Tap to open safely" else "安全沙盒 HTML 组件 · 点击打开",
                                            color = metaColor,
                                            fontSize = 11.sp,
                                        )
                                    }
                                    TelegramIcon(TelegramGlyph.CHEVRON_RIGHT, tint = metaColor, size = 14.dp)
                                }
                            }
                        }

                        // Rich CommonMark+GFM Content + E04 Long-Message Auto-Collapse + In-Chat Search Highlight
                        val renderSourceText = if (message.invertCaption) "" else effectiveBodyText
                        if (renderSourceText.isNotBlank()) {
                            val collapsePreview = remember(message.id, renderSourceText) {
                                computeCollapsedMessagePreview(renderSourceText)
                            }
                            var longExpanded by remember(message.id) { mutableStateOf(false) }
                            val displayText = if (collapsePreview != null && !longExpanded) {
                                collapsePreview.previewText
                            } else {
                                renderSourceText
                            }
                            RichMarkdownContent(
                                text = displayText,
                                entities = if (hasRawMarkdownSource || (collapsePreview != null && !longExpanded)) emptyList() else message.entities,
                                searchQuery = searchQuery,
                                textColor = textColor,
                                metaColor = metaColor,
                                linkColor = linkColor,
                                codeBg = codeBg,
                                codeFg = codeFg,
                                spoilerMaskColor = metaColor.copy(alpha = 0.45f),
                                baseFontSizeSp = palette.settings.messageFontSizeSp.coerceIn(12, 22),
                                isDark = palette.isDark,
                                hapticsEnabled = hapticsEnabled,
                                copyCodeLabel = strings.copyCode,
                                onCopyCode = onCopyCode,
                                onOpenUrl = onOpenUrl,
                                hasRawMarkdownSource = hasRawMarkdownSource,
                            )
                            if (collapsePreview != null) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (outgoing) palette.outgoingSubCardBg else palette.primaryAccent.copy(alpha = 0.12f),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { longExpanded = !longExpanded }
                                        .testTag("long-message-expand-${message.id}"),
                                ) {
                                    Text(
                                        text = if (longExpanded) {
                                            if (strings.isEnglish) "Collapse long message" else "收起长消息"
                                        } else {
                                            if (strings.isEnglish) "Show full message (${collapsePreview.totalUtf16Length} chars)"
                                            else "展开全文（共 ${collapsePreview.totalUtf16Length} 字）"
                                        },
                                        color = linkColor,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }

                        // Translated Text Callout
                        if (!message.translatedText.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (outgoing) palette.outgoingSubCardBg else palette.primaryAccent.copy(alpha = 0.10f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = message.translatedText,
                                    color = textColor,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(8.dp),
                                )
                            }
                        }

                        // Mika Live Task Status & Inline ConfirmationGate Approve / Decline Buttons
                        if (message.mikaTaskId != null || message.mikaRequiresConfirmation || message.mikaAskId != null) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (outgoing) palette.outgoingSubCardBg else palette.cardBg,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        TelegramIcon(TelegramGlyph.MIKA_PHONE, tint = if (outgoing) linkColor else palette.primaryAccent, size = 14.dp)
                                        Text(
                                            text = message.mikaTaskStatus?.ifBlank { "Mika Task" } ?: "Mika",
                                            color = textColor,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    message.mikaStepLogs.takeLast(4).forEach { step ->
                                        Text("• $step", color = metaColor, fontSize = 11.sp)
                                    }
                                    if (message.mikaRequiresConfirmation) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Button(
                                                onClick = { onResolveMikaConfirmation(true) },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = palette.approveActionBg,
                                                    contentColor = palette.approveActionContent,
                                                ),
                                                shape = RoundedCornerShape(8.dp),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                modifier = Modifier.weight(1f).testTag("mika-confirm-approve-${message.id}"),
                                            ) {
                                                Text(strings.approve, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                            OutlinedButton(
                                                onClick = { onResolveMikaConfirmation(false) },
                                                shape = RoundedCornerShape(8.dp),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                modifier = Modifier.weight(1f).testTag("mika-confirm-decline-${message.id}"),
                                            ) {
                                                Text(
                                                    strings.decline,
                                                    color = if (outgoing) textColor else palette.destructiveRed,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Footer: Self-Destruct TTL, Edited, Timestamp, Delivery Checkmark
                        Row(
                            modifier = Modifier.align(Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            message.expiresAtMs?.let { expMs ->
                                val remSec = ((expMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
                                Text(
                                    text = if (remSec > 0L) "⏱ ${remSec}s" else "⏱ TTL",
                                    color = metaColor,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            if (message.edited) {
                                Text(if (strings.isEnglish) "edited" else "已编辑", color = metaColor, fontSize = 10.sp)
                            }
                            Text(message.time, color = metaColor, fontSize = 10.sp)
                            if (outgoing) {
                                val checkTint = resolvedOutgoingFg
                                when (message.deliveryState) {
                                    "failed" -> {
                                        TelegramIcon(
                                            TelegramGlyph.RETRY_REFRESH,
                                            tint = if (palette.isAppleStyle) checkTint else palette.destructiveRed,
                                            size = 13.dp,
                                        )
                                    }
                                    "sending" -> {
                                        TelegramIcon(TelegramGlyph.CLOCK_SENDING, tint = checkTint, size = 12.dp)
                                    }
                                    "sent" -> {
                                        TelegramIcon(TelegramGlyph.CHECK_SINGLE, tint = checkTint, size = 13.dp)
                                    }
                                    else -> {
                                        TelegramIcon(TelegramGlyph.CHECK_DOUBLE, tint = checkTint, size = 13.dp)
                                    }
                                }
                            }
                        }

                        // Channel Comments Link
                        if (chat.kind == ConversationKind.CHANNEL && (message.commentsCount ?: 0) > 0) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(onClick = onOpenDiscussion)
                                    .padding(top = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${message.commentsCount} 条评论",
                                    color = if (outgoing) linkColor else palette.primaryAccent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }

                    // Floating 26dp Circular Tapback Pills on top bubble corner
                    if (message.reactions.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .align(if (outgoing) Alignment.TopStart else Alignment.TopEnd)
                                .offset(x = if (outgoing) (-6).dp else 6.dp, y = (-2).dp),
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            message.reactions.take(3).forEach { rx ->
                                Box(
                                    modifier = Modifier
                                        .height(26.dp)
                                        .clip(RoundedCornerShape(13.dp))
                                        .background(if (rx.chosenByMe) palette.primaryAccent else palette.modalBg)
                                        .border(2.dp, palette.appBackground, RoundedCornerShape(13.dp))
                                        .clickable { onToggleReaction(rx.reaction) }
                                        .padding(horizontal = 7.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (rx.count > 1) "${rx.reaction} ${rx.count}" else rx.reaction,
                                        color = if (rx.chosenByMe) palette.selectedPillContent else palette.primaryText,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Inline Bot Keyboard Rows
        val displayedInlineKeyboard = remember(message.inlineKeyboard, message.mikaRequiresConfirmation) {
            filterMessageInlineKeyboard(message)
        }
        if (displayedInlineKeyboard.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .padding(top = 4.dp, start = if (showGroupAvatar) 34.dp else 0.dp)
                    .widthIn(max = 304.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                displayedInlineKeyboard.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        row.boundedButtons.forEach { btn ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = palette.cardBg,
                                modifier = Modifier
                                    .weight(1f)
                                    .border(0.5.dp, palette.borderColor, RoundedCornerShape(10.dp))
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onClickInlineButton(btn) },
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = btn.text,
                                        color = palette.primaryAccent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Explicit Failed-Message Retry Label below outgoing bubble
        if (outgoing && message.deliveryState == "failed") {
            Row(
                modifier = Modifier
                    .padding(top = 3.dp, end = 4.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onRetryFailed)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .testTag("message-retry-${message.id}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TelegramIcon(TelegramGlyph.RETRY_REFRESH, tint = palette.destructiveRed, size = 12.dp)
                Text(
                    text = strings.failedTapRetry,
                    color = palette.destructiveRed,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun AppleAlbumCard(
    messages: List<TelegramMessageItem>,
    outgoing: Boolean,
    mediaCacheMap: Map<String, CachedMediaState>,
    onEnsureMediaCached: (mediaId: String, mimeType: String?) -> Unit,
    onOpenItem: (TelegramMessageItem) -> Unit,
) {
    val palette = LocalTelegramPalette.current
    Column(
        modifier = Modifier.width(DEFAULT_ALBUM_CARD_WIDTH),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        messages.take(4).chunked(2).forEach { rowMsgs ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                rowMsgs.forEach { item ->
                    val cached = item.mediaBlobId?.let { mediaCacheMap[it] }
                    val bmp = remember(item.mediaThumbnailDataUrl, cached?.localPath) {
                        decodeDataUrlBitmap(item.mediaThumbnailDataUrl) ?: cached?.localPath?.let { p ->
                            if (File(p).let { it.isFile && it.length() > 0L }) runCatching { BitmapFactory.decodeFile(p) }.getOrNull() else null
                        }
                    }
                    LaunchedEffect(item.mediaBlobId, bmp == null) {
                        val bid = item.mediaBlobId
                        if (bmp == null && !bid.isNullOrBlank() && cached == null) {
                            onEnsureMediaCached(bid, item.mediaMimeType)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(116.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (outgoing) palette.outgoingSubCardBg else palette.inputBg)
                            .clickable { onOpenItem(item) },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = item.mediaFileName ?: "album",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            TelegramIcon(TelegramGlyph.MEDIA_PHOTO, tint = palette.secondaryText, size = 24.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppleMediaCard(
    message: TelegramMessageItem,
    outgoing: Boolean,
    textColor: Color,
    metaColor: Color,
    cachedMedia: CachedMediaState? = null,
    onEnsureMediaCached: (mediaId: String, mimeType: String?) -> Unit = { _, _ -> },
    onOpen: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val thumbBitmap = remember(message.mediaThumbnailDataUrl) {
        decodeDataUrlBitmap(message.mediaThumbnailDataUrl)
    }
    val diskBitmap = remember(cachedMedia?.localPath) {
        val path = cachedMedia?.localPath
        if (!path.isNullOrBlank() && File(path).let { it.isFile && it.length() > 0L }) {
            runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
        } else null
    }
    val decodedBitmap = thumbBitmap ?: diskBitmap

    val isPhotoLike = message.contentType == "photo" || message.mediaMimeType?.startsWith("image/") == true
    LaunchedEffect(message.mediaBlobId, isPhotoLike, decodedBitmap == null) {
        val blobId = message.mediaBlobId
        if (isPhotoLike && decodedBitmap == null && !blobId.isNullOrBlank() && cachedMedia == null) {
            onEnsureMediaCached(blobId, message.mediaMimeType)
        }
    }

    if (decodedBitmap != null) {
        // Definite width (`E05`) guarantees zero 0px media card collapse in wrap-content bubble!
        Image(
            bitmap = decodedBitmap.asImageBitmap(),
            contentDescription = message.mediaFileName ?: "media",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .width(DEFAULT_MEDIA_CARD_WIDTH)
                .height(176.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onOpen),
        )
    } else {
        Row(
            modifier = Modifier
                .width(DEFAULT_MEDIA_CARD_WIDTH)
                .clip(RoundedCornerShape(12.dp))
                .background(if (outgoing) palette.outgoingSubCardBg else palette.inputBg)
                .clickable(onClick = onOpen)
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(if (outgoing) textColor else palette.primaryAccent),
                contentAlignment = Alignment.Center,
            ) {
                val glyph = when (message.contentType) {
                    "photo" -> TelegramGlyph.MEDIA_PHOTO
                    "video" -> TelegramGlyph.PLAY
                    "audio" -> TelegramGlyph.MUSIC_NOTE
                    else -> TelegramGlyph.DOCUMENT_FILE
                }
                TelegramIcon(
                    glyph = glyph,
                    tint = if (outgoing) solidBubbleTextColor(textColor) else wcagOnAccentTextColor(palette.primaryAccent),
                    size = 18.dp,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                val strings = LocalAppleUiStrings.current
                val cardTitle = when (message.contentType) {
                    "photo" -> if (strings.isEnglish) "Photo" else "图片"
                    "video" -> if (strings.isEnglish) "Video" else "视频"
                    "audio" -> message.mediaFileName?.takeIf { it.isNotBlank() } ?: if (strings.isEnglish) "Audio" else "音频"
                    else -> message.mediaFileName?.takeIf { it.isNotBlank() } ?: if (strings.isEnglish) "File" else "文件"
                }
                Text(
                    text = cardTitle,
                    color = textColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val cachedError = cachedMedia?.error
                val statusSub = when {
                    cachedMedia?.loading == true -> if (strings.isEnglish) "Caching media…" else "正在缓存媒体…"
                    !cachedError.isNullOrBlank() -> (if (strings.isEnglish) "Failed: " else "加载失败：") + cachedError
                    message.mediaSizeBytes > 0 -> "${message.mediaSizeBytes / 1024} KB"
                    else -> ""
                }
                if (statusSub.isNotEmpty()) {
                    Text(
                        text = statusSub,
                        color = metaColor,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppleVoiceBody(
    message: TelegramMessageItem,
    outgoing: Boolean,
    isPlaying: Boolean,
    progress: Float,
    speedMultiplier: Float = 1.0f,
    cachedMedia: CachedMediaState? = null,
    textColor: Color,
    metaColor: Color,
    onTogglePlay: () -> Unit,
    onSeekFraction: (Float) -> Unit = {},
    onCycleSpeed: () -> Unit = {},
) {
    val palette = LocalTelegramPalette.current
    val bars = remember(message.waveformBars) {
        if (message.waveformBars.isNotEmpty()) message.waveformBars.take(28)
        else List(24) { 10 + (it * 7) % 18 }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.width(220.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (outgoing) textColor else palette.primaryAccent)
                    .clickable(onClick = onTogglePlay),
                contentAlignment = Alignment.Center,
            ) {
                TelegramIcon(
                    glyph = if (isPlaying) TelegramGlyph.PAUSE else TelegramGlyph.PLAY,
                    tint = if (outgoing) solidBubbleTextColor(textColor) else wcagOnAccentTextColor(palette.primaryAccent),
                    size = 16.dp,
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                        .pointerInput(message.id) {
                            detectTapGestures { offset ->
                                val frac = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                onSeekFraction(frac)
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    bars.forEachIndexed { idx, v ->
                        val frac = idx.toFloat() / bars.size.coerceAtLeast(1)
                        val activeBar = frac <= progress
                        val hDp = (4 + (v.coerceIn(1, 31) / 31f) * 16f).dp
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(hDp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(
                                    if (outgoing) {
                                        if (activeBar) textColor else textColor.copy(alpha = 0.42f)
                                    } else {
                                        if (activeBar) palette.primaryAccent else palette.secondaryText.copy(alpha = 0.40f)
                                    },
                                ),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = when {
                            cachedMedia?.loading == true -> "缓冲中…"
                            !cachedMedia?.error.isNullOrBlank() -> "加载失败"
                            else -> "%02d:%02d".format(message.durationSeconds / 60, message.durationSeconds % 60)
                        },
                        color = metaColor,
                        fontSize = 11.sp,
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (outgoing) palette.outgoingSubCardBg else palette.inputBg,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onCycleSpeed),
                    ) {
                        Text(
                            text = "${speedMultiplier}x",
                            color = textColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SideChatSwitcherSheet(
    chat: TelegramChatItem,
    topics: List<TelegramForumTopic>,
    activeTopicId: String?,
    palette: TelegramPalette,
    isZh: Boolean,
    onSelectTopic: (String?) -> Unit,
    onCreateTopic: (String) -> Unit,
    onDeleteTopic: (String) -> Unit,
    onOpenInspector: () -> Unit,
    onDismiss: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var newTopicTitle by remember { mutableStateOf("") }
    val filteredTopics = remember(topics, search) {
        val q = search.trim()
        if (q.isEmpty()) topics else topics.filter { it.title.contains(q, ignoreCase = true) }
    }
    TelegramBottomSheet(visible = true, onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .testTag("side-chat-switcher-sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isZh) "${chat.title} · 主对话与支线话题" else "${chat.title} · Topics & Side Chats",
                    color = palette.primaryText,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onOpenInspector) {
                    Text(if (isZh) "详情" else "Details", color = palette.primaryAccent, fontSize = 13.sp)
                }
            }

            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text(if (isZh) "搜索支线话题…" else "Search side threads…", fontSize = 13.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            // Main Chat entry
            val mainActive = activeTopicId == null
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (mainActive) palette.primaryAccent.copy(alpha = 0.14f) else palette.groupedRowBg,
                border = BorderStroke(0.75.dp, if (mainActive) palette.primaryAccent else palette.groupedBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelectTopic(null) },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TelegramIcon(TelegramGlyph.CHAT_BUBBLE, tint = palette.primaryAccent, size = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = if (isZh) "主对话 (${chat.title})" else "Main Chat (${chat.title})",
                        color = palette.primaryText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f),
                    )
                    if (mainActive) TelegramIcon(TelegramGlyph.CHECK_SINGLE, tint = palette.primaryAccent, size = 16.dp)
                }
            }

            filteredTopics.forEach { topic ->
                val active = activeTopicId == topic.id
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (active) palette.primaryAccent.copy(alpha = 0.14f) else palette.groupedRowBg,
                    border = BorderStroke(0.75.dp, if (active) palette.primaryAccent else palette.groupedBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectTopic(topic.id) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(topic.iconEmoji.ifBlank { "💬" }, fontSize = 16.sp)
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(topic.title, color = palette.primaryText, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                            if (topic.lastPreview.isNotBlank()) {
                                Text(topic.lastPreview, color = palette.secondaryText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (active) TelegramIcon(TelegramGlyph.CHECK_SINGLE, tint = palette.primaryAccent, size = 16.dp)
                        TextButton(onClick = { onDeleteTopic(topic.id) }) {
                            Text(if (isZh) "删除" else "Delete", color = palette.destructiveRed, fontSize = 11.sp)
                        }
                    }
                }
            }

            // Create new side topic
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = newTopicTitle,
                    onValueChange = { newTopicTitle = it },
                    placeholder = { Text(if (isZh) "新建支线话题名称…" else "New side topic title…", fontSize = 13.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    enabled = newTopicTitle.isNotBlank(),
                    onClick = {
                        onCreateTopic(newTopicTitle.trim())
                        newTopicTitle = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                ) {
                    Text(if (isZh) "新建" else "Create")
                }
            }
        }
    }
}

@Composable
private fun InstantViewReaderSheet(
    article: InstantViewArticle,
    palette: TelegramPalette,
    isZh: Boolean,
    onOpenInBrowser: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    TelegramBottomSheet(visible = true, onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("instant-view-reader-sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = article.siteName.ifBlank { if (isZh) "即时阅读视图" else "Instant View" },
                    color = palette.primaryAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (isSafeHttpUrl(article.url)) {
                    TextButton(onClick = { onOpenInBrowser(article.url) }) {
                        Text(if (isZh) "浏览器打开" else "Open Browser", color = palette.primaryAccent, fontSize = 12.sp)
                    }
                }
            }
            Text(
                text = article.title.ifBlank { article.url },
                color = palette.primaryText,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
            )
            if (article.author.isNotBlank()) {
                Text(text = article.author, color = palette.secondaryText, fontSize = 12.sp)
            }
            if (article.summary.isNotBlank()) {
                Surface(shape = RoundedCornerShape(10.dp), color = palette.groupedRowBg, modifier = Modifier.fillMaxWidth()) {
                    Text(article.summary, color = palette.primaryText, fontSize = 13.sp, modifier = Modifier.padding(10.dp))
                }
            }
            article.blocks.forEach { para ->
                Text(text = para, color = palette.primaryText, fontSize = 14.sp, lineHeight = 21.sp)
            }
        }
    }
}

@Composable
private fun ScheduledMessagesSheet(
    scheduled: List<ScheduledMessageItem>,
    palette: TelegramPalette,
    isZh: Boolean,
    onSchedule: (text: String, scheduledAtMs: Long, sendWhenOnline: Boolean) -> Unit,
    onSendNow: (messageId: String) -> Unit,
    onUpdateScheduled: (messageId: String, newText: String, newScheduledAtMs: Long) -> Unit = { _, _, _ -> },
    onDeleteScheduled: (messageId: String) -> Unit = {},
    onDismiss: () -> Unit,
) {
    var draftText by remember { mutableStateOf("") }
    var editingItem by remember { mutableStateOf<ScheduledMessageItem?>(null) }
    var editBuffer by remember { mutableStateOf("") }
    TelegramBottomSheet(visible = true, onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 540.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("scheduled-messages-sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (isZh) "定时发送消息 (${scheduled.size})" else "Scheduled Messages (${scheduled.size})",
                color = palette.primaryText,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
            )
            OutlinedTextField(
                value = draftText,
                onValueChange = { draftText = it },
                placeholder = { Text(if (isZh) "输入要定时发送的消息…" else "Compose scheduled message…", fontSize = 13.sp) },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    (if (isZh) "+15 分钟" else "+15m") to (15L * 60_000L to false),
                    (if (isZh) "+1 小时" else "+1h") to (60L * 60_000L to false),
                    (if (isZh) "上线时" else "When Online") to (60_000L to true),
                ).forEach { (label, pair) ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (draftText.isNotBlank()) palette.primaryAccent else palette.inputBg,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = draftText.isNotBlank()) {
                                onSchedule(draftText.trim(), System.currentTimeMillis() + pair.first, pair.second)
                                draftText = ""
                            },
                    ) {
                        Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                            Text(
                                text = label,
                                color = if (draftText.isNotBlank()) Color.White else palette.secondaryText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
            if (scheduled.isEmpty()) {
                Text(
                    text = if (isZh) "暂无待发送的定时消息" else "No scheduled messages queued",
                    color = palette.secondaryText,
                    fontSize = 13.sp,
                )
            } else {
                scheduled.forEach { item ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.groupedRowBg,
                        border = BorderStroke(0.6.dp, palette.groupedBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (editingItem?.id == item.id) {
                                OutlinedTextField(
                                    value = editBuffer,
                                    onValueChange = { editBuffer = it },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                                ) {
                                    TextButton(onClick = { editingItem = null }) {
                                        Text(if (isZh) "取消" else "Cancel", fontSize = 12.sp)
                                    }
                                    Button(
                                        enabled = editBuffer.isNotBlank(),
                                        onClick = {
                                            onUpdateScheduled(item.id, editBuffer.trim(), item.scheduledAtMs)
                                            editingItem = null
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                                    ) {
                                        Text(if (isZh) "保存" else "Save", fontSize = 12.sp)
                                    }
                                }
                            } else {
                                Text(item.text, color = palette.primaryText, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = if (item.sendWhenOnline) {
                                        if (isZh) "对方上线时自动发送" else "Send when online"
                                    } else item.status,
                                    color = palette.secondaryText,
                                    fontSize = 11.sp,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                                ) {
                                    TextButton(onClick = { editingItem = item; editBuffer = item.text }) {
                                        Text(if (isZh) "编辑" else "Edit", color = palette.secondaryText, fontSize = 11.sp)
                                    }
                                    TextButton(onClick = { onDeleteScheduled(item.id) }) {
                                        Text(if (isZh) "删除" else "Delete", color = palette.destructiveRed, fontSize = 11.sp)
                                    }
                                    TextButton(onClick = { onSendNow(item.id) }) {
                                        Text(if (isZh) "立即发送" else "Send Now", color = palette.primaryAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ApplePollBody(
    poll: TelegramPollModel,
    outgoing: Boolean,
    textColor: Color,
    metaColor: Color,
    onVote: (String) -> Unit,
    onViewVoters: (() -> Unit)? = null,
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val accent = if (outgoing) textColor else palette.primaryAccent
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.widthIn(min = 210.dp)) {
        Text(poll.question, color = textColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        poll.options.forEach { opt ->
            val pct = if (poll.totalVotes > 0) ((opt.voterCount * 100) / poll.totalVotes).coerceIn(0, 100) else 0
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (outgoing) {
                    if (opt.chosen) palette.outgoingSubCardSelectedBg else palette.outgoingSubCardBg
                } else {
                    palette.inputBg
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onVote(opt.id) },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(opt.text, color = textColor, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    if (poll.hasVoted) {
                        Text("$pct%", color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (strings.isEnglish) "${poll.totalVotes} vote(s)" else "${poll.totalVotes} 票",
                color = metaColor,
                fontSize = 11.sp,
            )
            if (onViewVoters != null) {
                Text(
                    text = if (strings.isEnglish) "View Voters" else "查看投票人",
                    color = accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onViewVoters)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun MediaSpoilerVeilOverlay(
    isZh: Boolean,
    onReveal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xE014171D))
            .clickable(onClick = onReveal),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = Color.White.copy(alpha = 0.16f),
            border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.35f)),
        ) {
            Text(
                text = if (isZh) "轻触查看剧透内容" else "Tap to reveal spoiler",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun AppleTodoChecklistCard(
    title: String?,
    items: List<TelegramTodoItem>,
    outgoing: Boolean,
    lockedForSecret: Boolean,
    textColor: Color,
    metaColor: Color,
    accentColor: Color,
    isZh: Boolean,
    onToggleItem: (String) -> Unit,
    onAppendItem: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTelegramPalette.current
    var newTaskDraft by remember { mutableStateOf("") }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (outgoing) palette.outgoingSubCardBg else palette.inputBg,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title?.takeIf { it.isNotBlank() } ?: if (isZh) "协作清单" else "Checklist",
                    color = textColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                )
                val doneCount = items.count { it.completed }
                Text(
                    text = "$doneCount/${items.size}",
                    color = accentColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            items.forEach { item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = !lockedForSecret) { onToggleItem(item.id) }
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (item.completed) accentColor else Color.Transparent)
                            .border(1.2.dp, if (item.completed) accentColor else metaColor, RoundedCornerShape(5.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (item.completed) {
                            TelegramIcon(TelegramGlyph.CHECK_SINGLE, tint = Color.White, size = 12.dp)
                        }
                    }
                    Text(
                        text = item.text,
                        color = if (item.completed) metaColor else textColor,
                        fontSize = 13.sp,
                        textDecoration = if (item.completed) TextDecoration.LineThrough else TextDecoration.None,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (!lockedForSecret) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BasicTextField(
                        value = newTaskDraft,
                        onValueChange = { newTaskDraft = it },
                        singleLine = true,
                        textStyle = TextStyle(color = textColor, fontSize = 12.sp),
                        cursorBrush = SolidColor(accentColor),
                        decorationBox = { inner ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(palette.surfaceColor.copy(alpha = 0.25f))
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                            ) {
                                if (newTaskDraft.isEmpty()) {
                                    Text(if (isZh) "+ 添加待办项…" else "+ Add item…", color = metaColor, fontSize = 12.sp)
                                }
                                inner()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    if (newTaskDraft.isNotBlank()) {
                        Text(
                            text = if (isZh) "添加" else "Add",
                            color = accentColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    onAppendItem(newTaskDraft.trim())
                                    newTaskDraft = ""
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ContextMenuRow(
    glyph: TelegramGlyph,
    label: String,
    tint: Color? = null,
    onClick: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val color = tint ?: palette.primaryText
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TelegramIcon(glyph = glyph, tint = tint ?: palette.primaryAccent, size = 18.dp)
        Spacer(Modifier.width(12.dp))
        Text(label, color = color, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

private val INLINE_TOKEN_REGEX = Regex("(https?://[^\\s<>()\\[\\]\"']+|@[A-Za-z0-9_]{3,}|/[A-Za-z0-9_]+|#[A-Za-z0-9_\\u4e00-\\u9fa5]+)")
private val SAFE_HTTP_URL_REGEX = Regex("https?://[^\\s<>()\\[\\]\"']+")

internal fun isSafeHttpUrl(raw: String?): Boolean {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return false
    return trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)
}

internal fun extractFirstSafeHttpUrl(text: String, entities: List<MessageEntity> = emptyList()): String? {
    for (entity in entities) {
        when (entity.type) {
            MessageEntityType.TEXT_URL -> {
                if (isSafeHttpUrl(entity.url)) return entity.url?.trim()
            }
            MessageEntityType.URL -> {
                val slice = TelegramEntitiesEngine.substringSafeUtf16(text, entity.offset, entity.length).trim()
                if (isSafeHttpUrl(slice)) return slice
            }
            else -> Unit
        }
    }
    return SAFE_HTTP_URL_REGEX.find(text)?.value?.trim()?.takeIf(::isSafeHttpUrl)
}

internal fun buildRichMessageAnnotatedString(
    text: String,
    entities: List<MessageEntity>,
    linkColor: Color,
    codeBg: Color,
    textColor: Color,
    spoilerMaskColor: Color,
    revealSpoilers: Boolean = false,
    onOpenUrl: ((String) -> Unit)? = null,
): AnnotatedString = buildAnnotatedString {
    append(text)
    val linkRanges = mutableListOf<IntRange>()
    val codeRanges = mutableListOf<IntRange>()

    for (entity in entities) {
        val (start, end) = TelegramEntitiesEngine.sliceSafeUtf16(text, entity.offset, entity.length)
        if (end <= start) continue
        when (entity.type) {
            MessageEntityType.BOLD -> addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, end)
            MessageEntityType.ITALIC -> addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, end)
            MessageEntityType.UNDERLINE -> addStyle(SpanStyle(textDecoration = TextDecoration.Underline), start, end)
            MessageEntityType.STRIKETHROUGH -> addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), start, end)
            MessageEntityType.CODE, MessageEntityType.PRE -> {
                codeRanges += start until end
                addStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg), start, end)
            }
            MessageEntityType.SPOILER -> {
                if (!revealSpoilers) {
                    addStyle(
                        SpanStyle(
                            color = textColor.copy(alpha = 0.08f),
                            background = spoilerMaskColor,
                        ),
                        start,
                        end,
                    )
                }
            }
            MessageEntityType.URL -> {
                val url = text.substring(start, end).trim()
                linkRanges += start until end
                if (isSafeHttpUrl(url)) {
                    addLink(
                        LinkAnnotation.Url(
                            url = url,
                            styles = TextLinkStyles(
                                style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                            ),
                            linkInteractionListener = onOpenUrl?.let { cb ->
                                { cb(url) }
                            },
                        ),
                        start,
                        end,
                    )
                } else {
                    addStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline), start, end)
                }
            }
            MessageEntityType.TEXT_URL -> {
                val url = entity.url?.trim()
                linkRanges += start until end
                if (isSafeHttpUrl(url)) {
                    val safeUrl = url!!
                    addLink(
                        LinkAnnotation.Url(
                            url = safeUrl,
                            styles = TextLinkStyles(
                                style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                            ),
                            linkInteractionListener = onOpenUrl?.let { cb ->
                                { cb(safeUrl) }
                            },
                        ),
                        start,
                        end,
                    )
                } else {
                    addStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline), start, end)
                }
            }
            MessageEntityType.MENTION, MessageEntityType.HASHTAG, MessageEntityType.BOT_COMMAND -> {
                addStyle(SpanStyle(color = linkColor, fontWeight = FontWeight.Medium), start, end)
            }
        }
    }

    // Supplement plain text (outside explicit links & code spans) with clickable auto-detected URLs & tokens
    for (match in INLINE_TOKEN_REGEX.findAll(text)) {
        val start = match.range.first
        val end = match.range.last + 1
        val overlapsCodeOrLink = codeRanges.any { start < it.last + 1 && end > it.first } ||
            linkRanges.any { start < it.last + 1 && end > it.first }
        if (overlapsCodeOrLink) continue
        val token = match.value
        if (isSafeHttpUrl(token)) {
            addLink(
                LinkAnnotation.Url(
                    url = token,
                    styles = TextLinkStyles(
                        style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                    ),
                    linkInteractionListener = onOpenUrl?.let { cb ->
                        { cb(token) }
                    },
                ),
                start,
                end,
            )
        } else {
            addStyle(
                SpanStyle(
                    color = linkColor,
                    fontWeight = if (token.startsWith("/") || token.startsWith("@")) FontWeight.Medium else FontWeight.Normal,
                ),
                start,
                end,
            )
        }
    }
}

private fun decodeDataUrlBitmap(dataUrl: String?): android.graphics.Bitmap? {
    val raw = dataUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatching {
        val b64 = if (raw.contains(",")) raw.substringAfter(",") else raw
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()
}

private fun shareChatExportFile(context: Context, file: File, mimeType: String) {
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.media", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "分享聊天记录"))
    }
}

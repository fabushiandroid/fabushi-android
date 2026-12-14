package com.ombhrum.fabushi.ui.chats

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Forward
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ombhrum.fabushi.AndroidMediaViewer
import com.ombhrum.fabushi.model.*
import com.ombhrum.fabushi.ui.theme.LocalFabushiColors
import com.ombhrum.fabushi.ui.theme.avatarColorForId
import com.ombhrum.fabushi.viewmodel.ChatsViewModel
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

private val QuickReactions = listOf("👍", "❤️", "🔥", "🎉", "🤔", "🙏")

/**
 * Clean Telegram/Desktop-aligned unified conversation screen for humans, groups, channels, and Fabushi AI bots.
 * Includes:
 * - Bot Open App entry in Top Bar + Composer Menu Button + Bot Inspector + Inline `web_app` buttons
 * - Live Bot Activity header status + Inline Hermes Tool Approval cards + ReplyKeyboardMarkup
 * - Full Inline Keyboard dispatch (`web_app`, `url`, `copy_text`, `switch_inline_query`, `callback_data`)
 * - Message forwarding, Side-Chat history/delete, Voice Notes, and Desktop v2.48/v2.57 Bot Inspector.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatDetailScreen(
    viewModel: ChatsViewModel,
    showBackButton: Boolean,
    onBack: () -> Unit,
    pluginSlashCommands: List<BotCommandItem> = emptyList(),
    onOpenBotApp: (ChatSummary, BotSummary?) -> Unit = { _, _ -> },
    onOpenOfflineFapp: (appId: String, title: String) -> Unit = { _, _ -> },
    onOpenBoundApp: (botUsername: String, shortName: String, url: String?, title: String) -> Unit = { _, _, _, _ -> },
    onOpenWebAppUrl: (title: String, url: String) -> Unit = { _, _ -> },
    onOpenScheduledTasks: () -> Unit = {},
    onShowMessage: (String) -> Unit = {},
) {
    BackHandler(enabled = showBackButton, onBack = onBack)

    val state by viewModel.uiState.collectAsState()
    val ext = LocalFabushiColors.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()

    val chat = state.activeChat
    val chatId = state.activeChatId ?: return
    val isBot = chat?.isBot == true || state.activeBot != null
    val canOpenApp = (chat?.canOpenApp == true) || (state.activeBot?.canOpenApp == true)
    val openAppLabel = state.activeBot?.openAppLabel?.takeIf { it.isNotBlank() }
        ?: chat?.openAppLabel
        ?: "打开应用"
    val typingActive = state.typingUsers[chatId].orEmpty().isNotEmpty()
    val liveBotStatus = state.botActivityStatus[chatId]
    val liveFloorStatus = state.agentFloorStatus[chatId]

    var showSearchBar by remember { mutableStateOf(false) }
    var showInfoSheet by remember { mutableStateOf(false) }
    var showPollCreator by remember { mutableStateOf(false) }
    var showSideChatsSheet by remember { mutableStateOf(false) }
    var contextMessage by remember { mutableStateOf<MessageRecord?>(null) }
    var forwardingMessage by remember { mutableStateOf<MessageRecord?>(null) }
    var viewingMedia by remember { mutableStateOf<Triple<String, String, String>?>(null) } // title, mime, localPath

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            runCatching {
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                val tmp = File(context.cacheDir, "upload_${System.currentTimeMillis()}")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
                viewModel.sendMedia(tmp.absolutePath, tmp.name, mime)
            }.onFailure { onShowMessage("读取文件失败: ${it.message}") }
        }
    }

    val latestMessageId = state.messages.lastOrNull()?.messageId
    LaunchedEffect(chatId, latestMessageId) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    LaunchedEffect(state.statusMessage, state.errorMessage) {
        val msg = state.statusMessage ?: state.errorMessage
        if (msg != null) {
            onShowMessage(msg)
            viewModel.clearNotices()
        }
    }

    LaunchedEffect(state.pendingCallbackUrl) {
        val url = state.pendingCallbackUrl?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        if (url.startsWith("fabushi://", ignoreCase = true) || url.startsWith("fabushi-app://", ignoreCase = true)) {
            onOpenWebAppUrl(chat?.title ?: "应用", url)
        } else {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { onShowMessage("无法打开链接: $url") }
        }
        viewModel.consumeCallbackUrl()
    }

    val latestReplyKeyboard = remember(state.messages, state.activeSideChatId) {
        if (state.activeSideChatId != null) emptyList()
        else state.messages.lastOrNull { it.replyKeyboard.isNotEmpty() }?.replyKeyboard.orEmpty()
    }

    val handleInlineButton: (Long, InlineButton) -> Unit = { msgId, btn ->
        when {
            !btn.webAppUrl.isNullOrBlank() -> onOpenWebAppUrl(btn.text, btn.webAppUrl)
            !btn.url.isNullOrBlank() -> {
                val u = btn.url
                if (u.startsWith("fabushi://", ignoreCase = true) || u.startsWith("fabushi-app://", ignoreCase = true)) {
                    onOpenWebAppUrl(btn.text, u)
                } else {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.onFailure { onShowMessage("无法打开链接: $u") }
                }
            }
            !btn.copyText.isNullOrBlank() -> {
                clipboard.setText(AnnotatedString(btn.copyText))
                onShowMessage("已复制: ${btn.copyText}")
            }
            !btn.switchInlineQuery.isNullOrBlank() -> {
                val botUser = state.activeBot?.username?.takeIf { it.isNotBlank() } ?: chat?.username.orEmpty()
                val prefill = if (botUser.isNotBlank()) "@$botUser ${btn.switchInlineQuery}" else btn.switchInlineQuery
                viewModel.updateComposerText(prefill)
            }
            !btn.callbackData.isNullOrBlank() -> viewModel.sendInlineCallback(msgId, btn.callbackData)
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ext.chatBackground)
                .statusBarsPadding(),
        ) {
            // Top Bar (Dot-style bot activity header + 1-tap Open App button)
            Surface(color = ext.cardSurface, tonalElevation = 0.dp) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (showBackButton) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = ext.accent)
                            }
                        }
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    viewModel.loadMembers(chatId)
                                    showInfoSheet = true
                                }
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(avatarColorForId(chatId)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = (chat?.title ?: "C").take(1).uppercase(),
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = chat?.title ?: "对话 #$chatId",
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val subtitle = when {
                                    !liveBotStatus.isNullOrBlank() -> liveBotStatus
                                    !liveFloorStatus.isNullOrBlank() -> liveFloorStatus
                                    typingActive -> if (isBot) "正在思考回复..." else "正在输入..."
                                    state.activeSideChatId != null -> "子话题模式 · 点击切换"
                                    isBot -> "Fabushi 云端智能体"
                                    chat?.isGroup == true -> "群组"
                                    else -> chat?.username?.let { "@$it" } ?: "在线"
                                }
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (typingActive || !liveBotStatus.isNullOrBlank() || !liveFloorStatus.isNullOrBlank()) {
                                        ext.accent
                                    } else {
                                        ext.secondaryText
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        // Primary Bot App Launch Pill right in the Chat Top Bar!
                        if (canOpenApp && chat != null) {
                            Surface(
                                onClick = { onOpenBotApp(chat, state.activeBot) },
                                shape = RoundedCornerShape(16.dp),
                                color = ext.accent.copy(alpha = 0.14f),
                                modifier = Modifier.padding(end = 4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Rounded.OpenInNew, contentDescription = null, tint = ext.accent, modifier = Modifier.size(14.dp))
                                    Text(
                                        text = if (openAppLabel.length <= 5) openAppLabel else "打开应用",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = ext.accent,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }

                        if (isBot) {
                            IconButton(onClick = { showSideChatsSheet = true }) {
                                Icon(Icons.Rounded.List, contentDescription = "子话题", tint = ext.accent)
                            }
                        }
                        IconButton(onClick = { showSearchBar = !showSearchBar }) {
                            Icon(Icons.Rounded.Search, contentDescription = "搜索", tint = ext.accent)
                        }
                        IconButton(onClick = {
                            viewModel.loadMembers(chatId)
                            showInfoSheet = true
                        }) {
                            Icon(Icons.Rounded.Info, contentDescription = "详情", tint = ext.accent)
                        }
                    }

                    // Live Multi-Agent Floor / Handoff Banner
                    if (!liveFloorStatus.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ext.accent.copy(alpha = 0.10f))
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = ext.accent,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = liveFloorStatus,
                                style = MaterialTheme.typography.labelMedium,
                                color = ext.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    // In-Chat Search Bar
                    if (showSearchBar) {
                        OutlinedTextField(
                            value = state.inChatSearchQuery,
                            onValueChange = viewModel::searchInActiveChat,
                            placeholder = { Text("在当前对话中搜索...") },
                            singleLine = true,
                            trailingIcon = {
                                IconButton(onClick = {
                                    viewModel.searchInActiveChat("")
                                    showSearchBar = false
                                }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "关闭搜索")
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }

                    // Pinned Message Banner
                    state.pinnedMessages.firstOrNull()?.let { pinned ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ext.groupedBackground.copy(alpha = 0.6f))
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(26.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(ext.accent),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("置顶消息", style = MaterialTheme.typography.labelSmall, color = ext.accent)
                                Text(
                                    text = pinned.text,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = { viewModel.unpinMessage(pinned.messageId) },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "取消置顶", modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    // Active Side-Chat indicator banner
                    state.activeSideChatId?.let { activeSide ->
                        val title = state.sideChats.firstOrNull { it.threadId == activeSide }?.title ?: "子话题"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ext.botBadgeBg)
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("当前子话题: $title", style = MaterialTheme.typography.labelMedium, color = ext.botBadgeText)
                            TextButton(onClick = { viewModel.selectSideChat(null) }) {
                                Text("返回主对话")
                            }
                        }
                    }

                    HorizontalDivider(color = ext.divider)
                }
            }

            // Messages List
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.hasMoreMessages) {
                    item(key = "load-more") {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            TextButton(
                                onClick = viewModel::loadOlderMessages,
                                enabled = !state.loadingMessages,
                            ) {
                                Text(if (state.loadingMessages) "加载中..." else "加载更早消息")
                            }
                        }
                    }
                }

                if (state.activeSideChatId != null) {
                    items(state.sideChatMessages, key = { "side-${it.messageId}" }) { sm ->
                        MessageBubble(
                            message = MessageRecord(
                                messageId = sm.messageId,
                                chatId = sm.chatId,
                                senderId = sm.senderId,
                                text = sm.text,
                                dateMs = sm.dateMs,
                                isOutgoing = sm.isOutgoing,
                            ),
                            isGroup = false,
                            localMediaPath = null,
                            onPrefetchImage = {},
                            onLongClick = {},
                            onReactionClick = {},
                            onVotePoll = { _, _ -> },
                            onInlineButtonClick = { _, _ -> },
                            onOpenMedia = {},
                        )
                    }
                } else {
                    val displayed = if (showSearchBar && state.inChatSearchQuery.isNotBlank()) {
                        val hitIds = state.inChatSearchHits.map { it.messageId }.toSet()
                        state.messages.filter {
                            it.messageId in hitIds || it.text.contains(state.inChatSearchQuery, ignoreCase = true)
                        }
                    } else {
                        state.messages
                    }
                    items(displayed, key = { it.messageId }) { msg ->
                        MessageBubble(
                            message = msg,
                            isGroup = chat?.isGroup == true,
                            localMediaPath = msg.mediaFileId?.let { state.downloadedMediaPaths[it] },
                            onPrefetchImage = viewModel::prefetchImageMedia,
                            onLongClick = { contextMessage = msg },
                            onReactionClick = { emoji -> viewModel.toggleReaction(msg.messageId, emoji) },
                            onVotePoll = { msgId, optId -> viewModel.votePoll(msgId, listOf(optId)) },
                            onInlineButtonClick = handleInlineButton,
                            onOpenMedia = { m ->
                                val fid = m.mediaFileId
                                if (!fid.isNullOrBlank()) {
                                    viewModel.downloadMedia(fid) { path ->
                                        if (path != null) {
                                            viewingMedia = Triple(
                                                m.fileName ?: "媒体",
                                                if (isImageMediaMessage(m)) "image/*" else "application/octet-stream",
                                                path,
                                            )
                                        } else {
                                            onShowMessage("媒体下载失败")
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
            }

            // Inline Hermes Tool Approval Cards (Desktop parity)
            state.pendingApprovals.firstOrNull()?.let { approval ->
                Surface(
                    color = ext.cardSurface,
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.Security, contentDescription = null, tint = ext.warningOrange, modifier = Modifier.size(16.dp))
                            Text(
                                text = "工具调用审批 · ${approval.toolName}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = ext.warningOrange.copy(alpha = 0.16f),
                            ) {
                                Text(
                                    text = approval.riskLevel.uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ext.warningOrange,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                        if (approval.commandPreview.isNotBlank()) {
                            Text(
                                text = approval.commandPreview,
                                style = MaterialTheme.typography.bodySmall,
                                color = ext.secondaryText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.decideApproval(approval.approvalId, approved = false) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                            ) { Text("拒绝", color = ext.dangerRed) }
                            Button(
                                onClick = { viewModel.decideApproval(approval.approvalId, approved = true) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                            ) { Text("批准执行") }
                        }
                    }
                }
            }

            // ReplyKeyboardMarkup quick-reply bar
            if (latestReplyKeyboard.isNotEmpty()) {
                Surface(color = ext.cardSurface, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        latestReplyKeyboard.take(3).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                row.forEach { label ->
                                    FilledTonalButton(
                                        onClick = { viewModel.sendQuickText(label) },
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                    ) {
                                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Composer
            ChatComposer(
                text = state.composerText,
                isBotChat = isBot,
                activeBot = state.activeBot,
                models = state.models,
                replyTo = state.replyToMessage,
                editing = state.editingMessage,
                inlineResults = state.inlineResults,
                sending = state.sending,
                canOpenApp = canOpenApp,
                openAppLabel = openAppLabel,
                pluginSlashCommands = pluginSlashCommands,
                onTextChange = viewModel::updateComposerText,
                onSend = { viewModel.sendCurrentComposer() },
                onClearReplyOrEdit = viewModel::clearReplyOrEdit,
                onPickMedia = { mediaPicker.launch("*/*") },
                onOpenPollCreator = { showPollCreator = true },
                onSelectBotModel = { modelId ->
                    val botId = state.resolvedBotId
                    if (botId != null) {
                        viewModel.setBotModel(botId, modelId)
                    } else {
                        onShowMessage("未能解析机器人 ID，请刷新后重试")
                    }
                },
                onInlineQuery = viewModel::queryBotInline,
                onOpenBotApp = {
                    if (chat != null) onOpenBotApp(chat, state.activeBot)
                },
                onSendVoiceNote = { filePath, fileName ->
                    viewModel.sendMedia(filePath, fileName, "audio/mp4")
                },
                onOpenBotInspector = { showInfoSheet = true },
                onOpenScheduledTasks = onOpenScheduledTasks,
                onShowMessage = onShowMessage,
            )
        }

        // Fullscreen Media Viewer overlay
        viewingMedia?.let { (title, mime, path) ->
            AndroidMediaViewer(
                title = title,
                mimeType = mime,
                localPath = path,
                onClose = { viewingMedia = null },
                onToast = onShowMessage,
            )
        }
    }

    // Bot Inline Keyboard Callback Alert Dialog (showAlert = true)
    state.pendingCallbackAlert?.let { alertMsg ->
        AlertDialog(
            onDismissRequest = viewModel::dismissCallbackAlert,
            title = { Text(chat?.title ?: "提示") },
            text = { Text(alertMsg) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissCallbackAlert) { Text("确定") }
            },
        )
    }

    // Message context actions sheet (includes Forward)
    contextMessage?.let { msg ->
        ModalBottomSheet(onDismissRequest = { contextMessage = null }) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    QuickReactions.forEach { emoji ->
                        Text(
                            text = emoji,
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable {
                                    viewModel.toggleReaction(msg.messageId, emoji)
                                    contextMessage = null
                                }
                                .padding(8.dp),
                        )
                    }
                }
                HorizontalDivider(color = ext.divider)
                ListItem(
                    headlineContent = { Text("回复") },
                    leadingContent = { Icon(Icons.AutoMirrored.Rounded.Reply, contentDescription = null, tint = ext.accent) },
                    modifier = Modifier.clickable {
                        viewModel.startReply(msg)
                        contextMessage = null
                    },
                )
                ListItem(
                    headlineContent = { Text("转发") },
                    leadingContent = { Icon(Icons.AutoMirrored.Rounded.Forward, contentDescription = null, tint = ext.accent) },
                    modifier = Modifier.clickable {
                        forwardingMessage = msg
                        contextMessage = null
                    },
                )
                ListItem(
                    headlineContent = { Text("复制文本") },
                    leadingContent = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                    modifier = Modifier.clickable {
                        clipboard.setText(AnnotatedString(msg.text))
                        onShowMessage("已复制")
                        contextMessage = null
                    },
                )
                if (msg.isOutgoing) {
                    ListItem(
                        headlineContent = { Text("编辑") },
                        leadingContent = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                        modifier = Modifier.clickable {
                            viewModel.startEdit(msg)
                            contextMessage = null
                        },
                    )
                }
                ListItem(
                    headlineContent = { Text("置顶消息") },
                    leadingContent = { Icon(Icons.Rounded.PushPin, contentDescription = null) },
                    modifier = Modifier.clickable {
                        viewModel.pinMessage(msg.messageId)
                        contextMessage = null
                    },
                )
                ListItem(
                    headlineContent = { Text("删除消息", color = ext.dangerRed) },
                    leadingContent = { Icon(Icons.Rounded.Delete, contentDescription = null, tint = ext.dangerRed) },
                    modifier = Modifier.clickable {
                        viewModel.deleteMessages(listOf(msg.messageId))
                        contextMessage = null
                    },
                )
            }
        }
    }

    // Forward target chat picker (searchable + scrollable + preview snippet)
    forwardingMessage?.let { msg ->
        var forwardQuery by remember(msg.messageId) { mutableStateOf("") }
        val candidates = remember(state.chats, chatId, forwardQuery) {
            val q = forwardQuery.trim().lowercase()
            state.chats.filter { target ->
                target.chatId != chatId && (
                    q.isEmpty() ||
                        target.title.lowercase().contains(q) ||
                        (target.username?.lowercase()?.contains(q) == true)
                    )
            }
        }
        ModalBottomSheet(onDismissRequest = { forwardingMessage = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("转发消息到…", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                val previewSnippet = msg.text.ifBlank {
                    when {
                        isImageMediaMessage(msg) -> "[图片] ${msg.fileName.orEmpty()}".trim()
                        !msg.mediaType.isNullOrBlank() -> "[${msg.mediaType}] ${msg.fileName.orEmpty()}".trim()
                        else -> "消息 #${msg.messageId}"
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ext.groupedBackground,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = previewSnippet,
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.secondaryText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
                OutlinedTextField(
                    value = forwardQuery,
                    onValueChange = { forwardQuery = it },
                    placeholder = { Text("搜索目标联系人、群组或机器人") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (candidates.isEmpty()) {
                    Text(
                        text = if (forwardQuery.isBlank()) "暂无可转发的其他对话" else "未找到匹配「$forwardQuery」的对话",
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.secondaryText,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(candidates, key = { "fwd-${it.chatId}" }) { target ->
                            ListItem(
                                leadingContent = {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(avatarColorForId(target.chatId)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = target.title.take(1).uppercase(),
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                },
                                headlineContent = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(target.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (target.isBot) {
                                            Surface(shape = RoundedCornerShape(5.dp), color = ext.botBadgeBg) {
                                                Text(
                                                    text = "BOT",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = ext.botBadgeText,
                                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                                )
                                            }
                                        }
                                    }
                                },
                                supportingContent = target.username?.takeIf { it.isNotBlank() }?.let { { Text("@$it") } },
                                modifier = Modifier.clickable {
                                    viewModel.forwardMessage(msg.messageId, target.chatId)
                                    forwardingMessage = null
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    // Poll Creator Sheet
    if (showPollCreator) {
        PollCreatorSheet(
            onDismiss = { showPollCreator = false },
            onCreate = { q, opts ->
                showPollCreator = false
                viewModel.createPoll(q, opts)
            },
        )
    }

    // Bot Side Chats Sheet (with delete support)
    if (showSideChatsSheet) {
        var newTopicTitle by remember { mutableStateOf("") }
        ModalBottomSheet(onDismissRequest = { showSideChatsSheet = false }) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("子话题 (Side Chats)", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newTopicTitle,
                        onValueChange = { newTopicTitle = it },
                        label = { Text("新建子话题标题") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = {
                        viewModel.createSideChat(newTopicTitle)
                        newTopicTitle = ""
                        showSideChatsSheet = false
                    }) {
                        Text("创建")
                    }
                }
                ListItem(
                    headlineContent = { Text("主对话") },
                    modifier = Modifier.clickable {
                        viewModel.selectSideChat(null)
                        showSideChatsSheet = false
                    },
                )
                state.sideChats.forEach { thread ->
                    ListItem(
                        headlineContent = { Text(thread.title) },
                        trailingContent = {
                            IconButton(onClick = { viewModel.deleteSideChat(thread.threadId) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "删除子话题", tint = ext.dangerRed)
                            }
                        },
                        modifier = Modifier.clickable {
                            viewModel.selectSideChat(thread.threadId)
                            showSideChatsSheet = false
                        },
                    )
                }
            }
        }
    }

    // Bot Inspector Sheet (for Bot chats) OR Standard Chat Info Sheet (for Humans/Groups)
    if (showInfoSheet && chat != null) {
        if (isBot) {
            BotInspectorSheet(
                chat = chat,
                state = state,
                viewModel = viewModel,
                onDismiss = { showInfoSheet = false },
                onOpenBotApp = onOpenBotApp,
                onOpenOfflineFapp = onOpenOfflineFapp,
                onOpenBoundApp = onOpenBoundApp,
                onOpenScheduledTasks = onOpenScheduledTasks,
                onShowMessage = onShowMessage,
            )
        } else {
            ModalBottomSheet(onDismissRequest = { showInfoSheet = false }) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).padding(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            modifier = Modifier.size(52.dp).clip(CircleShape).background(avatarColorForId(chat.chatId)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(chat.title.take(1).uppercase(), color = Color.White, style = MaterialTheme.typography.titleLarge)
                        }
                        Column {
                            Text(chat.title, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = chat.username?.let { "@$it" } ?: "ID ${chat.chatId}",
                                style = MaterialTheme.typography.bodySmall,
                                color = ext.secondaryText,
                            )
                        }
                    }
                    if (state.members.isNotEmpty()) {
                        Text("成员 (${state.members.size})", style = MaterialTheme.typography.labelMedium, color = ext.secondaryText)
                        state.members.take(8).forEach { member ->
                            Text("• ${member.displayName} (${member.role})", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    HorizontalDivider(color = ext.divider)
                    ListItem(
                        headlineContent = { Text(if (chat.isMuted) "取消静音" else "静音此对话") },
                        modifier = Modifier.clickable {
                            viewModel.toggleMuteChat(chat.chatId, !chat.isMuted)
                            showInfoSheet = false
                        },
                    )
                    ListItem(
                        headlineContent = { Text("清空聊天记录") },
                        modifier = Modifier.clickable {
                            viewModel.clearHistory(chat.chatId)
                            showInfoSheet = false
                        },
                    )
                    ListItem(
                        headlineContent = { Text("删除对话", color = ext.dangerRed) },
                        modifier = Modifier.clickable {
                            showInfoSheet = false
                            viewModel.deleteChat(chat.chatId)
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: MessageRecord,
    isGroup: Boolean,
    localMediaPath: String?,
    onPrefetchImage: (String) -> Unit,
    onLongClick: () -> Unit,
    onReactionClick: (String) -> Unit,
    onVotePoll: (Long, Int) -> Unit,
    onInlineButtonClick: (Long, InlineButton) -> Unit,
    onOpenMedia: (MessageRecord) -> Unit,
) {
    val ext = LocalFabushiColors.current
    val bubbleColor = if (message.isOutgoing) ext.outgoingBubble else ext.incomingBubble
    val textColor = if (message.isOutgoing) ext.outgoingText else ext.incomingText
    val alignment = if (message.isOutgoing) Alignment.End else Alignment.Start

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = alignment,
    ) {
        Surface(
            color = bubbleColor,
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (message.isOutgoing) 16.dp else 4.dp,
                bottomEnd = if (message.isOutgoing) 4.dp else 16.dp,
            ),
            modifier = Modifier
                .widthIn(max = 310.dp)
                .combinedClickable(onClick = {}, onLongClick = onLongClick),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isGroup && !message.isOutgoing && message.senderName.isNotBlank()) {
                    Text(
                        text = message.senderName,
                        style = MaterialTheme.typography.labelMedium,
                        color = ext.accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                // Forwarded header badge
                if (!message.forwardFrom.isNullOrBlank()) {
                    Text(
                        text = "转发自 ${message.forwardFrom}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ext.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Reply quote
                if (message.replyToId != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(ext.accent.copy(alpha = 0.08f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = message.replySnippet ?: "回复 #${message.replyToId}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Media attachment: inline thumbnail preview for photo/image with graceful chip fallback
                val isImage = isImageMediaMessage(message)
                val hasMedia = !message.mediaType.isNullOrBlank() &&
                    (!message.mediaFileId.isNullOrBlank() || !message.mediaUrl.isNullOrBlank())
                if (hasMedia) {
                    if (isImage) {
                        LaunchedEffect(message.mediaFileId, localMediaPath) {
                            val fid = message.mediaFileId
                            if (localMediaPath.isNullOrBlank() && !fid.isNullOrBlank()) {
                                onPrefetchImage(fid)
                            }
                        }
                        val previewBitmap by produceState<Bitmap?>(
                            initialValue = ChatImageThumbnailCache.get(localMediaPath ?: message.mediaUrl),
                            key1 = localMediaPath,
                            key2 = message.mediaUrl,
                        ) {
                            value = ChatImageThumbnailCache.load(localMediaPath, message.mediaUrl)
                        }
                        if (previewBitmap != null) {
                            Image(
                                bitmap = previewBitmap!!.asImageBitmap(),
                                contentDescription = message.fileName ?: "图片预览",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 120.dp, max = 220.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onOpenMedia(message) },
                            )
                        } else {
                            Surface(
                                onClick = { onOpenMedia(message) },
                                shape = RoundedCornerShape(10.dp),
                                color = ext.accent.copy(alpha = 0.12f),
                            ) {
                                Text(
                                    text = "🖼 ${message.fileName ?: "图片"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ext.accent,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    } else if (!message.mediaFileId.isNullOrBlank()) {
                        Surface(
                            onClick = { onOpenMedia(message) },
                            shape = RoundedCornerShape(10.dp),
                            color = ext.accent.copy(alpha = 0.12f),
                        ) {
                            val icon = if (message.mediaType == "voice") "🎙" else "📎"
                            Text(
                                text = "$icon ${message.fileName ?: message.mediaType}",
                                style = MaterialTheme.typography.bodySmall,
                                color = ext.accent,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                // Poll Card
                message.poll?.let { poll ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(poll.question, fontWeight = FontWeight.SemiBold, color = textColor)
                        poll.options.forEach { opt ->
                            OutlinedButton(
                                onClick = { if (!poll.isClosed) onVotePoll(message.messageId, opt.id) },
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(if (opt.chosen) "✓ ${opt.text}" else opt.text)
                                    Text("${opt.voterCount}")
                                }
                            }
                        }
                        Text("${poll.totalVoters} 票", style = MaterialTheme.typography.labelSmall, color = ext.secondaryText)
                    }
                }

                // Text / Markdown content
                if (message.text.isNotBlank()) {
                    MarkdownText(
                        markdown = message.text,
                        textColor = textColor,
                        linkColor = ext.accent,
                        codeBg = Color.Black.copy(alpha = 0.07f),
                    )
                }

                // Reactions row
                if (message.reactions.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        message.reactions.forEach { r ->
                            Surface(
                                onClick = { onReactionClick(r.emoji) },
                                shape = RoundedCornerShape(12.dp),
                                color = if (r.chosen) ext.accent.copy(alpha = 0.2f) else ext.divider,
                            ) {
                                Text(
                                    text = "${r.emoji} ${r.count}",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }

                // Footer timestamp + edited/streaming indicator
                Row(
                    modifier = Modifier.align(Alignment.End),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (message.isStreaming) {
                        Text("生成中...", style = MaterialTheme.typography.labelSmall, color = ext.accent)
                    } else if (message.isEdited) {
                        Text("已编辑", style = MaterialTheme.typography.labelSmall, color = ext.secondaryText)
                    }
                    Text(
                        text = formatBubbleTime(message.dateMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = ext.secondaryText,
                    )
                }
            }
        }

        // Bot Inline Keyboard buttons (callback, web_app, url, copy_text, switch_inline_query)
        if (message.inlineKeyboard.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Column(
                modifier = Modifier.widthIn(max = 310.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                message.inlineKeyboard.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                        row.forEach { btn ->
                            FilledTonalButton(
                                onClick = { onInlineButtonClick(message.messageId, btn) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            ) {
                                val suffix = when {
                                    !btn.webAppUrl.isNullOrBlank() -> " ↗"
                                    !btn.url.isNullOrBlank() -> " ↗"
                                    else -> ""
                                }
                                Text("${btn.text}$suffix", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PollCreatorSheet(
    onDismiss: () -> Unit,
    onCreate: (String, List<String>) -> Unit,
) {
    var question by remember { mutableStateOf("") }
    var opt1 by remember { mutableStateOf("") }
    var opt2 by remember { mutableStateOf("") }
    var opt3 by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("创建投票", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(value = question, onValueChange = { question = it }, label = { Text("问题") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = opt1, onValueChange = { opt1 = it }, label = { Text("选项 1") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = opt2, onValueChange = { opt2 = it }, label = { Text("选项 2") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = opt3, onValueChange = { opt3 = it }, label = { Text("选项 3（可选）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            val validOptions = listOf(opt1, opt2, opt3).map { it.trim() }.filter { it.isNotBlank() }
            Button(
                onClick = { onCreate(question.trim(), validOptions) },
                enabled = question.isNotBlank() && validOptions.size >= 2,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("发送投票")
            }
        }
    }
}

private fun isImageMediaMessage(message: MessageRecord): Boolean {
    val t = message.mediaType?.lowercase(Locale.ROOT).orEmpty()
    if (t == "image" || t == "photo" || t.startsWith("image/")) return true
    val name = message.fileName?.lowercase(Locale.ROOT).orEmpty()
    return name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") ||
        name.endsWith(".webp") || name.endsWith(".gif")
}

private object ChatImageThumbnailCache {
    private val httpClient = OkHttpClient()
    private val cache = object : LruCache<String, Bitmap>(16 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun get(key: String?): Bitmap? = key?.takeIf { it.isNotBlank() }?.let { cache.get(it) }

    suspend fun load(localPath: String?, remoteUrl: String?): Bitmap? = withContext(Dispatchers.IO) {
        if (!localPath.isNullOrBlank()) {
            cache.get(localPath)?.let { return@withContext it }
            val file = File(localPath)
            if (file.exists() && file.length() > 0L) {
                decodeSampledFromFile(file.absolutePath, maxDim = 640)?.let { bmp ->
                    cache.put(localPath, bmp)
                    return@withContext bmp
                }
            }
        }
        val url = remoteUrl?.takeIf { it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true) }
            ?: return@withContext null
        cache.get(url)?.let { return@withContext it }
        runCatching {
            val req = Request.Builder().url(url).build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val bytes = resp.body.bytes()
                if (bytes.isEmpty() || bytes.size > 6 * 1024 * 1024) return@use null
                decodeSampledFromBytes(bytes, maxDim = 640)?.also { cache.put(url, it) }
            }
        }.getOrNull()
    }

    private fun decodeSampledFromFile(path: String, maxDim: Int): Bitmap? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        val sample = computeInSampleSize(opts.outWidth, opts.outHeight, maxDim)
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    private fun decodeSampledFromBytes(bytes: ByteArray, maxDim: Int): Bitmap? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        val sample = computeInSampleSize(opts.outWidth, opts.outHeight, maxDim)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    private fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        var w = width
        var h = height
        while (w > maxDim * 2 || h > maxDim * 2) {
            w /= 2
            h /= 2
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }
}

private fun formatBubbleTime(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochMs))
}

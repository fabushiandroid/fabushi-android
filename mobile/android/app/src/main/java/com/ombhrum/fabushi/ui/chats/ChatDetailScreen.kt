package com.ombhrum.fabushi.ui.chats

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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

private val QuickReactions = listOf("👍", "❤️", "🔥", "🎉", "🤔", "🙏")

/**
 * Clean Telegram iOS unified conversation screen for humans, groups, channels, and Fabushi AI bots.
 * Driven 100% by Rust `WsTransport` + `ClientSyncCoordinator` via [ChatsViewModel].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatDetailScreen(
    viewModel: ChatsViewModel,
    showBackButton: Boolean,
    onBack: () -> Unit,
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
    val isBot = chat?.isBot == true
    val typingActive = state.typingUsers[chatId].orEmpty().isNotEmpty()

    var showSearchBar by remember { mutableStateOf(false) }
    var showInfoSheet by remember { mutableStateOf(false) }
    var showPollCreator by remember { mutableStateOf(false) }
    var showSideChatsSheet by remember { mutableStateOf(false) }
    var contextMessage by remember { mutableStateOf<MessageRecord?>(null) }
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

    LaunchedEffect(state.messages.size) {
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

    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ext.chatBackground)
                .statusBarsPadding(),
        ) {
            // Top Bar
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
                                    typingActive -> if (isBot) "正在思考回复..." else "正在输入..."
                                    state.activeSideChatId != null -> "子话题模式 · 点击切换"
                                    isBot -> "Fabushi 云端智能体"
                                    chat?.isGroup == true -> "群组"
                                    else -> chat?.username?.let { "@$it" } ?: "在线"
                                }
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (typingActive) ext.accent else ext.secondaryText,
                                    maxLines = 1,
                                )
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
                            onLongClick = { contextMessage = msg },
                            onReactionClick = { emoji -> viewModel.toggleReaction(msg.messageId, emoji) },
                            onVotePoll = { msgId, optId -> viewModel.votePoll(msgId, listOf(optId)) },
                            onInlineButtonClick = { msgId, data -> viewModel.sendInlineCallback(msgId, data) },
                            onOpenMedia = { m ->
                                val fid = m.mediaFileId
                                if (!fid.isNullOrBlank()) {
                                    viewModel.downloadMedia(fid) { path ->
                                        if (path != null) {
                                            viewingMedia = Triple(
                                                m.fileName ?: "媒体",
                                                if (m.mediaType == "image") "image/*" else "application/octet-stream",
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
                onTextChange = viewModel::updateComposerText,
                onSend = { viewModel.sendCurrentComposer() },
                onClearReplyOrEdit = viewModel::clearReplyOrEdit,
                onPickMedia = { mediaPicker.launch("*/*") },
                onOpenPollCreator = { showPollCreator = true },
                onSelectBotModel = { modelId ->
                    val botId = state.activeBot?.botId ?: chat?.peerUserId
                    if (botId != null) viewModel.setBotModel(botId, modelId)
                },
                onInlineQuery = viewModel::queryBotInline,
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

    // Message context actions sheet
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
                    modifier = Modifier.clickable {
                        viewModel.startReply(msg)
                        contextMessage = null
                    },
                )
                ListItem(
                    headlineContent = { Text("复制文本") },
                    modifier = Modifier.clickable {
                        clipboard.setText(AnnotatedString(msg.text))
                        onShowMessage("已复制")
                        contextMessage = null
                    },
                )
                if (msg.isOutgoing) {
                    ListItem(
                        headlineContent = { Text("编辑") },
                        modifier = Modifier.clickable {
                            viewModel.startEdit(msg)
                            contextMessage = null
                        },
                    )
                }
                ListItem(
                    headlineContent = { Text("置顶消息") },
                    modifier = Modifier.clickable {
                        viewModel.pinMessage(msg.messageId)
                        contextMessage = null
                    },
                )
                ListItem(
                    headlineContent = { Text("删除消息", color = ext.dangerRed) },
                    modifier = Modifier.clickable {
                        viewModel.deleteMessages(listOf(msg.messageId))
                        contextMessage = null
                    },
                )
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

    // Bot Side Chats Sheet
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
                        modifier = Modifier.clickable {
                            viewModel.selectSideChat(thread.threadId)
                            showSideChatsSheet = false
                        },
                    )
                }
            }
        }
    }

    // Compact Chat/Bot Info Sheet
    if (showInfoSheet && chat != null) {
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
                            text = if (isBot) "云端托管机器人 · ${state.activeBot?.preferredModel ?: "默认模型"}"
                            else chat.username?.let { "@$it" } ?: "ID ${chat.chatId}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.secondaryText,
                        )
                    }
                }
                state.activeBot?.description?.takeIf { it.isNotBlank() }?.let { desc ->
                    Text(desc, style = MaterialTheme.typography.bodySmall, color = ext.secondaryText)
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: MessageRecord,
    isGroup: Boolean,
    onLongClick: () -> Unit,
    onReactionClick: (String) -> Unit,
    onVotePoll: (Long, Int) -> Unit,
    onInlineButtonClick: (Long, String) -> Unit,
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

                // Media attachment chip
                if (!message.mediaType.isNullOrBlank() && !message.mediaFileId.isNullOrBlank()) {
                    Surface(
                        onClick = { onOpenMedia(message) },
                        shape = RoundedCornerShape(10.dp),
                        color = ext.accent.copy(alpha = 0.12f),
                    ) {
                        Text(
                            text = "📎 ${message.fileName ?: message.mediaType}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.accent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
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

        // Bot Inline Keyboard buttons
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
                                onClick = {
                                    btn.callbackData?.let { data -> onInlineButtonClick(message.messageId, data) }
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            ) {
                                Text(btn.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

private fun formatBubbleTime(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochMs))
}

package com.ombhrum.fabushi.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ombhrum.fabushi.core.*
import com.ombhrum.fabushi.model.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatsUiState(
    val chats: List<ChatSummary> = emptyList(),
    val folders: List<ChatFolder> = emptyList(),
    val contacts: List<ContactSummary> = emptyList(),
    val bots: List<BotSummary> = emptyList(),
    val models: List<ModelOption> = emptyList(),
    val selectedFilter: ChatFilter = ChatFilter.ALL,
    val selectedFolderId: Long? = null,
    val searchQuery: String = "",
    val searchResults: List<SearchHit> = emptyList(),
    val isRefreshing: Boolean = false,
    // Active conversation state
    val activeChatId: Long? = null,
    val messages: List<MessageRecord> = emptyList(),
    val hasMoreMessages: Boolean = false,
    val loadingMessages: Boolean = false,
    val pinnedMessages: List<PinnedMessage> = emptyList(),
    val members: List<ChatMember> = emptyList(),
    val typingUsers: Map<Long, Set<Long>> = emptyMap(),
    val replyToMessage: MessageRecord? = null,
    val editingMessage: MessageRecord? = null,
    val composerText: String = "",
    val sending: Boolean = false,
    val inChatSearchQuery: String = "",
    val inChatSearchHits: List<SearchHit> = emptyList(),
    val inlineResults: List<InlineQueryItem> = emptyList(),
    val scheduledMessages: List<ScheduledMessage> = emptyList(),
    val sideChats: List<SideChatThread> = emptyList(),
    val activeSideChatId: String? = null,
    val sideChatMessages: List<SideChatMessage> = emptyList(),
    val openCreateBotRequested: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
) {
    val activeChat: ChatSummary?
        get() = activeChatId?.let { id -> chats.firstOrNull { it.chatId == id } }

    val activeBot: BotSummary?
        get() {
            val chat = activeChat ?: return null
            if (!chat.isBot) return null
            return bots.firstOrNull {
                (chat.peerUserId != null && it.botId == chat.peerUserId) ||
                    (!chat.username.isNullOrBlank() && it.username.equals(chat.username, ignoreCase = true))
            }
        }

    val filteredChats: List<ChatSummary>
        get() {
            val q = searchQuery.trim().lowercase()
            val folder = selectedFolderId?.let { fid -> folders.firstOrNull { it.folderId == fid } }
            return chats
                .asSequence()
                .filter { !it.isArchived }
                .filter { chat ->
                    when (selectedFilter) {
                        ChatFilter.ALL -> true
                        ChatFilter.BOTS -> chat.isBot
                        ChatFilter.UNREAD -> chat.unreadCount > 0
                        ChatFilter.FOLDER -> folder == null || chat.chatId in folder.includedChatIds
                    }
                }
                .filter { chat ->
                    q.isEmpty() ||
                        chat.title.lowercase().contains(q) ||
                        chat.lastMessage.lowercase().contains(q) ||
                        (chat.username?.lowercase()?.contains(q) == true)
                }
                .sortedWith(compareByDescending<ChatSummary> { it.isPinned }.thenByDescending { it.updatedAtMs })
                .toList()
        }
}

/**
 * Unified Humans + Bots chat list and conversation ViewModel backed 100% by Rust [KernelClient]
 * (`sync.cachedSnapshot`, `chats.*`, `messages.*`, `bots.*`, `resilience.draft*`, and `HostEvent`s).
 */
class ChatsViewModel(
    private val client: KernelClient,
    scopeOverride: CoroutineScope? = null,
) : ViewModel() {
    private val scope: CoroutineScope = scopeOverride ?: viewModelScope

    private val _uiState = MutableStateFlow(ChatsUiState())
    val uiState: StateFlow<ChatsUiState> = _uiState.asStateFlow()

    private var eventsJob: Job? = null
    private var draftSaveJob: Job? = null

    init {
        eventsJob = scope.launch {
            client.events.collect { handleHostEvent(it) }
        }
    }

    /** Instant startup hydration from Rust `LocalStore`, then server refresh. */
    fun hydrateAndRefresh() {
        scope.launch {
            client.cachedSnapshot().onSuccess { snap ->
                _uiState.update { st ->
                    val mergedChats = snap.chats.map { c ->
                        val draft = snap.drafts[c.chatId]
                        if (draft != null) c.copy(draftText = draft) else c
                    }
                    st.copy(
                        chats = if (st.chats.isEmpty()) mergedChats else st.chats,
                        folders = if (st.folders.isEmpty()) snap.folders else st.folders,
                        contacts = if (st.contacts.isEmpty()) snap.contacts else st.contacts,
                    )
                }
            }
            refresh()
        }
    }

    fun refresh() {
        scope.launch {
            _uiState.update { it.copy(isRefreshing = true, errorMessage = null) }
            val chatsRes = client.listChats()
            val folders = client.listFolders().getOrNull()
            val bots = client.listBots().getOrNull()
            val models = client.listModels().getOrNull()
            val contacts = client.listContacts().getOrNull()
            _uiState.update { st ->
                st.copy(
                    isRefreshing = false,
                    chats = chatsRes.getOrNull() ?: st.chats,
                    folders = folders ?: st.folders,
                    bots = bots ?: st.bots,
                    models = models ?: st.models,
                    contacts = contacts ?: st.contacts,
                    errorMessage = chatsRes.exceptionOrNull()?.message,
                )
            }
        }
    }

    fun selectFilter(filter: ChatFilter, folderId: Long? = null) {
        _uiState.update { it.copy(selectedFilter = filter, selectedFolderId = folderId) }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        if (query.trim().length >= 2) {
            scope.launch {
                val hits = client.searchMessages(query.trim()).getOrDefault(emptyList())
                _uiState.update { it.copy(searchResults = hits) }
            }
        } else {
            _uiState.update { it.copy(searchResults = emptyList()) }
        }
    }

    // ========================================================================
    // Active Conversation
    // ========================================================================

    fun openChat(chatId: Long) {
        draftSaveJob?.cancel()
        scope.launch {
            val savedDraft = client.draftLoad(chatId).getOrNull().orEmpty()
            _uiState.update {
                it.copy(
                    activeChatId = chatId,
                    messages = emptyList(),
                    hasMoreMessages = false,
                    loadingMessages = true,
                    pinnedMessages = emptyList(),
                    members = emptyList(),
                    replyToMessage = null,
                    editingMessage = null,
                    composerText = savedDraft,
                    inChatSearchQuery = "",
                    inChatSearchHits = emptyList(),
                    sideChats = emptyList(),
                    activeSideChatId = null,
                    sideChatMessages = emptyList(),
                    errorMessage = null,
                )
            }
            // Instant cached messages first
            client.listMessages(chatId, cacheOnly = true).onSuccess { cached ->
                if (_uiState.value.activeChatId == chatId && cached.messages.isNotEmpty()) {
                    _uiState.update { it.copy(messages = cached.messages, hasMoreMessages = cached.hasMore) }
                }
            }
            // Authoritative server fetch
            val liveRes = client.listMessages(chatId, cacheOnly = false)
            val pinned = client.listPinned(chatId).getOrDefault(emptyList())
            val sideChats = client.listSideChats(chatId).getOrDefault(emptyList())
            if (_uiState.value.activeChatId == chatId) {
                _uiState.update { st ->
                    st.copy(
                        loadingMessages = false,
                        messages = liveRes.getOrNull()?.messages ?: st.messages,
                        hasMoreMessages = liveRes.getOrNull()?.hasMore ?: st.hasMoreMessages,
                        pinnedMessages = pinned,
                        sideChats = sideChats,
                        errorMessage = liveRes.exceptionOrNull()?.message,
                        chats = st.chats.map { c -> if (c.chatId == chatId) c.copy(unreadCount = 0) else c },
                    )
                }
            }
        }
    }

    fun closeChat() {
        draftSaveJob?.cancel()
        _uiState.update {
            it.copy(
                activeChatId = null,
                messages = emptyList(),
                replyToMessage = null,
                editingMessage = null,
                composerText = "",
                inChatSearchQuery = "",
                inChatSearchHits = emptyList(),
                inlineResults = emptyList(),
                activeSideChatId = null,
            )
        }
    }

    fun loadOlderMessages() {
        val st = _uiState.value
        val chatId = st.activeChatId ?: return
        if (st.loadingMessages || !st.hasMoreMessages) return
        val oldestId = st.messages.minOfOrNull { it.messageId } ?: return
        scope.launch {
            _uiState.update { it.copy(loadingMessages = true) }
            client.listMessages(chatId, beforeId = oldestId, limit = 50).onSuccess { page ->
                if (_uiState.value.activeChatId == chatId) {
                    _uiState.update { cur ->
                        val merged = (page.messages + cur.messages).distinctBy { it.messageId }
                            .sortedBy { it.messageId }
                        cur.copy(loadingMessages = false, messages = merged, hasMoreMessages = page.hasMore)
                    }
                }
            }.onFailure { err ->
                _uiState.update { it.copy(loadingMessages = false, errorMessage = err.message) }
            }
        }
    }

    fun updateComposerText(text: String) {
        val chatId = _uiState.value.activeChatId
        _uiState.update { it.copy(composerText = text) }
        if (chatId != null) {
            draftSaveJob?.cancel()
            draftSaveJob = scope.launch {
                delay(350L)
                if (text.isBlank()) {
                    client.draftDelete(chatId)
                } else {
                    client.draftSave(chatId, text, _uiState.value.replyToMessage?.messageId)
                }
            }
        }
    }

    fun startReply(message: MessageRecord) {
        _uiState.update { it.copy(replyToMessage = message, editingMessage = null) }
    }

    fun startEdit(message: MessageRecord) {
        _uiState.update { it.copy(editingMessage = message, replyToMessage = null, composerText = message.text) }
    }

    fun clearReplyOrEdit() {
        _uiState.update { it.copy(replyToMessage = null, editingMessage = null) }
    }

    fun sendCurrentComposer(scheduledAtMs: Long? = null) {
        val st = _uiState.value
        val chatId = st.activeChatId ?: return
        val text = st.composerText.trim()
        if (text.isBlank()) return

        val editing = st.editingMessage
        if (editing != null) {
            editMessage(editing.messageId, text)
            _uiState.update { it.copy(editingMessage = null, composerText = "") }
            return
        }

        val activeSide = st.activeSideChatId
        if (activeSide != null) {
            sendSideChatMessage(activeSide, text)
            _uiState.update { it.copy(composerText = "") }
            return
        }

        val replyTo = st.replyToMessage?.messageId
        _uiState.update { it.copy(composerText = "", replyToMessage = null, sending = true) }
        scope.launch {
            client.draftDelete(chatId)
            client.sendMessage(
                chatId = chatId,
                text = text,
                replyTo = replyTo,
                scheduledAtMs = scheduledAtMs,
            ).onSuccess { sent ->
                if (scheduledAtMs != null) {
                    _uiState.update { it.copy(sending = false, statusMessage = "定时消息已安排") }
                    loadScheduledMessages(chatId)
                } else {
                    val rec = MessageRecord(
                        messageId = sent.messageId,
                        chatId = chatId,
                        senderId = sent.senderId,
                        text = sent.text,
                        dateMs = sent.dateMs,
                        isOutgoing = true,
                        replyToId = replyTo,
                        clientNonce = sent.clientNonce,
                    )
                    upsertMessage(chatId, rec)
                    _uiState.update { it.copy(sending = false) }
                }
            }.onFailure { err ->
                _uiState.update { it.copy(sending = false, composerText = text, errorMessage = err.message) }
            }
        }
    }

    fun sendMedia(filePath: String, fileName: String? = null, mimeType: String? = null, caption: String = "") {
        val chatId = _uiState.value.activeChatId ?: return
        scope.launch {
            _uiState.update { it.copy(sending = true) }
            val uploaded = client.uploadMedia(filePath, fileName, mimeType)
            uploaded.onSuccess { media ->
                val mediaKind = when {
                    media.mimeType.startsWith("image/") -> "image"
                    media.mimeType.startsWith("video/") -> "video"
                    media.mimeType.startsWith("audio/") -> "voice"
                    else -> "file"
                }
                client.sendMessage(
                    chatId = chatId,
                    text = caption,
                    mediaFileId = media.fileId,
                    mediaType = mediaKind,
                ).onSuccess { sent ->
                    upsertMessage(
                        chatId,
                        MessageRecord(
                            messageId = sent.messageId,
                            chatId = chatId,
                            senderId = sent.senderId,
                            text = caption,
                            dateMs = sent.dateMs,
                            isOutgoing = true,
                            mediaType = mediaKind,
                            mediaFileId = media.fileId,
                            mediaUrl = media.url,
                            fileName = fileName,
                        ),
                    )
                    _uiState.update { it.copy(sending = false) }
                }.onFailure { err ->
                    _uiState.update { it.copy(sending = false, errorMessage = err.message) }
                }
            }.onFailure { err ->
                _uiState.update { it.copy(sending = false, errorMessage = err.message) }
            }
        }
    }

    fun editMessage(messageId: Long, newText: String) {
        val chatId = _uiState.value.activeChatId ?: return
        scope.launch {
            client.editMessage(chatId, messageId, newText).onSuccess {
                _uiState.update { st ->
                    st.copy(
                        messages = st.messages.map { m ->
                            if (m.messageId == messageId) m.copy(text = newText, isEdited = true) else m
                        },
                    )
                }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun deleteMessages(messageIds: List<Long>, forEveryone: Boolean = true) {
        val chatId = _uiState.value.activeChatId ?: return
        scope.launch {
            client.deleteMessages(chatId, messageIds, forEveryone).onSuccess {
                _uiState.update { st ->
                    st.copy(messages = st.messages.filterNot { it.messageId in messageIds })
                }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun toggleReaction(messageId: Long, emoji: String) {
        val chatId = _uiState.value.activeChatId ?: return
        scope.launch {
            client.reactMessage(chatId, messageId, emoji).onSuccess { reactions ->
                _uiState.update { st ->
                    st.copy(
                        messages = st.messages.map { m ->
                            if (m.messageId == messageId) m.copy(reactions = reactions) else m
                        },
                    )
                }
            }
        }
    }

    fun pinMessage(messageId: Long) {
        val chatId = _uiState.value.activeChatId ?: return
        scope.launch {
            client.pinMessage(chatId, messageId).onSuccess {
                val pinned = client.listPinned(chatId).getOrDefault(emptyList())
                _uiState.update { it.copy(pinnedMessages = pinned, statusMessage = "消息已置顶") }
            }
        }
    }

    fun unpinMessage(messageId: Long) {
        val chatId = _uiState.value.activeChatId ?: return
        scope.launch {
            client.unpinMessage(chatId, messageId).onSuccess {
                _uiState.update { st ->
                    st.copy(pinnedMessages = st.pinnedMessages.filterNot { it.messageId == messageId })
                }
            }
        }
    }

    fun createPoll(question: String, options: List<String>, anonymous: Boolean = true, multiple: Boolean = false) {
        val chatId = _uiState.value.activeChatId ?: return
        scope.launch {
            client.createPoll(chatId, question, options, anonymous, multiple).onSuccess {
                openChat(chatId)
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun votePoll(messageId: Long, optionIds: List<Int>) {
        val chatId = _uiState.value.activeChatId ?: return
        scope.launch {
            client.votePoll(chatId, messageId, optionIds).onSuccess { poll ->
                _uiState.update { st ->
                    st.copy(
                        messages = st.messages.map { m ->
                            if (m.messageId == messageId) m.copy(poll = poll) else m
                        },
                    )
                }
            }
        }
    }

    fun sendInlineCallback(messageId: Long, callbackData: String) {
        val chatId = _uiState.value.activeChatId ?: return
        scope.launch {
            client.sendCallback(chatId, messageId, callbackData).onSuccess { ans ->
                ans.alertText?.let { msg -> _uiState.update { it.copy(statusMessage = msg) } }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun queryBotInline(botUsername: String, query: String) {
        val chatId = _uiState.value.activeChatId
        scope.launch {
            val items = client.inlineQuery(botUsername, query, chatId).getOrDefault(emptyList())
            _uiState.update { it.copy(inlineResults = items) }
        }
    }

    fun searchInActiveChat(query: String) {
        val chatId = _uiState.value.activeChatId ?: return
        _uiState.update { it.copy(inChatSearchQuery = query) }
        if (query.isBlank()) {
            _uiState.update { it.copy(inChatSearchHits = emptyList()) }
            return
        }
        scope.launch {
            val hits = client.searchMessages(query.trim(), chatId = chatId).getOrDefault(emptyList())
            _uiState.update { it.copy(inChatSearchHits = hits) }
        }
    }

    // ========================================================================
    // Chat / Bot Management & Side Chats
    // ========================================================================

    fun createDirectChat(usernameOrQuery: String, onCreated: (Long) -> Unit = {}) {
        scope.launch {
            val resolved = client.resolvePeer(usernameOrQuery.trim().removePrefix("@")).getOrNull()
            val res = client.createDirectChat(
                peerUserId = resolved?.userId,
                username = usernameOrQuery.trim().removePrefix("@"),
            )
            res.onSuccess { cid ->
                refresh()
                openChat(cid)
                onCreated(cid)
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun createGroupChat(title: String, memberIds: List<Long>, isChannel: Boolean = false) {
        scope.launch {
            client.createGroupChat(title.trim(), memberIds, isChannel).onSuccess { cid ->
                refresh()
                openChat(cid)
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun createBot(username: String, displayName: String, description: String = "", model: String? = null) {
        scope.launch {
            client.createBot(username.trim(), displayName.trim(), description.trim(), model).onSuccess { bot ->
                refresh()
                _uiState.update { it.copy(statusMessage = "已创建机器人 @${bot.username}") }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun createBotFromNl(prompt: String) {
        scope.launch {
            client.createBotFromNl(prompt.trim()).onSuccess { bot ->
                refresh()
                _uiState.update { it.copy(statusMessage = "已创建机器人 @${bot.username}") }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun setBotModel(botId: Long, preferredModel: String, thinkingLevel: String? = null) {
        scope.launch {
            client.setBotModel(botId, preferredModel, thinkingLevel).onSuccess { updated ->
                _uiState.update { st ->
                    st.copy(
                        bots = st.bots.map { if (it.botId == botId) updated else it },
                        statusMessage = "模型已切换为 $preferredModel",
                    )
                }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun togglePinChat(chatId: Long, pinned: Boolean) {
        scope.launch {
            client.setChatPinned(chatId, pinned).onSuccess {
                _uiState.update { st ->
                    st.copy(chats = st.chats.map { if (it.chatId == chatId) it.copy(isPinned = pinned) else it })
                }
            }
        }
    }

    fun toggleMuteChat(chatId: Long, muted: Boolean) {
        scope.launch {
            client.setChatMuted(chatId, muted).onSuccess {
                _uiState.update { st ->
                    st.copy(chats = st.chats.map { if (it.chatId == chatId) it.copy(isMuted = muted) else it })
                }
            }
        }
    }

    fun deleteChat(chatId: Long) {
        scope.launch {
            client.deleteChat(chatId).onSuccess {
                if (_uiState.value.activeChatId == chatId) closeChat()
                _uiState.update { st -> st.copy(chats = st.chats.filterNot { it.chatId == chatId }) }
            }
        }
    }

    fun clearHistory(chatId: Long) {
        scope.launch {
            client.clearChatHistory(chatId).onSuccess {
                if (_uiState.value.activeChatId == chatId) {
                    _uiState.update { it.copy(messages = emptyList(), statusMessage = "聊天记录已清空") }
                }
            }
        }
    }

    fun loadMembers(chatId: Long) {
        scope.launch {
            val members = client.listMembers(chatId).getOrDefault(emptyList())
            _uiState.update { it.copy(members = members) }
        }
    }

    fun loadScheduledMessages(chatId: Long) {
        scope.launch {
            val list = client.listScheduled(chatId).getOrDefault(emptyList())
            _uiState.update { it.copy(scheduledMessages = list) }
        }
    }

    fun deleteScheduledMessage(chatId: Long, scheduledId: Long) {
        scope.launch {
            client.deleteScheduled(chatId, scheduledId).onSuccess {
                _uiState.update { st ->
                    st.copy(scheduledMessages = st.scheduledMessages.filterNot { it.scheduledId == scheduledId })
                }
            }
        }
    }

    fun createSideChat(title: String) {
        val chatId = _uiState.value.activeChatId ?: return
        scope.launch {
            client.createSideChat(chatId, title.ifBlank { "子话题" }).onSuccess { thread ->
                _uiState.update { st ->
                    st.copy(
                        sideChats = listOf(thread) + st.sideChats,
                        activeSideChatId = thread.threadId,
                        sideChatMessages = emptyList(),
                    )
                }
            }
        }
    }

    fun selectSideChat(threadId: String?) {
        _uiState.update { it.copy(activeSideChatId = threadId, sideChatMessages = emptyList()) }
    }

    private fun sendSideChatMessage(threadId: String, text: String) {
        val chatId = _uiState.value.activeChatId ?: return
        scope.launch {
            client.sendSideChatMessage(chatId, threadId, text).onSuccess { msg ->
                _uiState.update { st -> st.copy(sideChatMessages = st.sideChatMessages + msg) }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun requestCreateBotSheet() {
        _uiState.update { it.copy(openCreateBotRequested = true) }
    }

    fun consumeCreateBotSheet() {
        _uiState.update { it.copy(openCreateBotRequested = false) }
    }

    fun downloadMedia(fileId: String, onDone: (String?) -> Unit) {
        scope.launch {
            val path = client.downloadMedia(fileId).getOrNull()?.localPath
            onDone(path)
        }
    }

    fun clearNotices() {
        _uiState.update { it.copy(errorMessage = null, statusMessage = null) }
    }

    // ========================================================================
    // Live Rust Event Delta Application
    // ========================================================================

    private fun handleHostEvent(event: HostEvent) {
        when (event) {
            is HostEvent.MessageNew -> upsertMessage(event.chatId, event.message)
            is HostEvent.MessageEdit -> upsertMessage(
                event.chatId,
                event.message.copy(isEdited = !event.message.isStreaming),
            )
            is HostEvent.MessageDelete -> {
                if (_uiState.value.activeChatId == event.chatId) {
                    _uiState.update { st ->
                        st.copy(messages = st.messages.filterNot { it.messageId in event.messageIds })
                    }
                }
            }
            is HostEvent.Typing -> {
                _uiState.update { st ->
                    val cur = st.typingUsers[event.chatId].orEmpty() + event.userId
                    st.copy(typingUsers = st.typingUsers + (event.chatId to cur))
                }
                scope.launch {
                    delay(4_000L)
                    _uiState.update { st ->
                        val next = st.typingUsers[event.chatId].orEmpty() - event.userId
                        st.copy(typingUsers = st.typingUsers + (event.chatId to next))
                    }
                }
            }
            is HostEvent.ReactionUpdated -> {
                if (_uiState.value.activeChatId == event.chatId) {
                    _uiState.update { st ->
                        st.copy(
                            messages = st.messages.map { m ->
                                if (m.messageId == event.messageId) m.copy(reactions = event.reactions) else m
                            },
                        )
                    }
                }
            }
            is HostEvent.PollUpdated -> {
                if (_uiState.value.activeChatId == event.chatId) {
                    _uiState.update { st ->
                        st.copy(
                            messages = st.messages.map { m ->
                                if (m.messageId == event.messageId) m.copy(poll = event.poll) else m
                            },
                        )
                    }
                }
            }
            is HostEvent.PtsGap -> {
                scope.launch {
                    client.syncDifference(event.chatId, event.localPts).onSuccess { missed ->
                        missed.forEach { m -> upsertMessage(event.chatId, m) }
                    }
                }
            }
            else -> Unit
        }
    }

    private fun upsertMessage(chatId: Long, incoming: MessageRecord) {
        _uiState.update { st ->
            val updatedMessages = if (st.activeChatId == chatId) {
                val idx = st.messages.indexOfFirst { it.messageId == incoming.messageId }
                if (idx >= 0) {
                    st.messages.toMutableList().apply { set(idx, incoming) }
                } else {
                    (st.messages + incoming).sortedBy { it.messageId }
                }
            } else {
                st.messages
            }
            val updatedChats = st.chats.map { c ->
                if (c.chatId == chatId) {
                    c.copy(
                        lastMessage = incoming.text.ifBlank { c.lastMessage },
                        updatedAtMs = maxOf(c.updatedAtMs, incoming.dateMs),
                        unreadCount = if (st.activeChatId == chatId || incoming.isOutgoing) {
                            c.unreadCount
                        } else {
                            c.unreadCount + 1
                        },
                    )
                } else {
                    c
                }
            }
            st.copy(messages = updatedMessages, chats = updatedChats)
        }
    }

    override fun onCleared() {
        draftSaveJob?.cancel()
        eventsJob?.cancel()
        super.onCleared()
    }
}

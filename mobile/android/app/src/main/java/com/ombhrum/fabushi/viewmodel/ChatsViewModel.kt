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
    val activeBotProfile: BotSummary? = null,
    val messages: List<MessageRecord> = emptyList(),
    val hasMoreMessages: Boolean = false,
    val loadingMessages: Boolean = false,
    val pinnedMessages: List<PinnedMessage> = emptyList(),
    val members: List<ChatMember> = emptyList(),
    val typingUsers: Map<Long, Set<Long>> = emptyMap(),
    val botActivityStatus: Map<Long, String> = emptyMap(),
    val agentFloorStatus: Map<Long, String> = emptyMap(),
    val pendingCallbackAlert: String? = null,
    val pendingCallbackUrl: String? = null,
    val downloadedMediaPaths: Map<String, String> = emptyMap(),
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
    // Hermes Bot Inspector & Approvals & Activity Timeline (Desktop v2.48 / v2.57)
    val botSoul: BotSoulDoc? = null,
    val botMemory: BotMemoryDoc? = null,
    val botSkills: List<BotSkillItem> = emptyList(),
    val botToolsets: List<BotToolsetItem> = emptyList(),
    val pendingApprovals: List<HermesApprovalItem> = emptyList(),
    val activityTopics: List<ActivityTopicSummary> = emptyList(),
    val activityFilter: String = "all",
    val inspectorLoading: Boolean = false,
    val openCreateBotRequested: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
) {
    val activeChat: ChatSummary?
        get() = activeChatId?.let { id -> chats.firstOrNull { it.chatId == id } }

    /**
     * Authoritative Bot user ID for Hermes/Bot RPCs.
     * Never falls back to `chat.chatId` (which is a chat ID, not a bot user ID).
     */
    val resolvedBotId: Long?
        get() {
            val chat = activeChat ?: return null
            activeBotProfile?.botId?.takeIf { it > 0L }?.let { return it }
            bots.firstOrNull {
                (chat.peerUserId != null && it.botId == chat.peerUserId) ||
                    (it.companionChatId == chat.chatId) ||
                    (!chat.username.isNullOrBlank() && it.username.equals(chat.username, ignoreCase = true))
            }?.botId?.takeIf { it > 0L }?.let { return it }
            return chat.peerUserId?.takeIf { it > 0L }
        }

    val activeBot: BotSummary?
        get() {
            val chat = activeChat ?: return null
            if (!chat.isBot && activeBotProfile == null) return null
            val listed = bots.firstOrNull {
                (chat.peerUserId != null && it.botId == chat.peerUserId) ||
                    (it.companionChatId == chat.chatId) ||
                    (!chat.username.isNullOrBlank() && it.username.equals(chat.username, ignoreCase = true))
            }
            val prof = activeBotProfile?.takeIf { it.botId > 0L || it.username.isNotBlank() }
            val base = when {
                prof != null && listed != null -> listed.copy(
                    botId = if (prof.botId > 0L) prof.botId else listed.botId,
                    username = prof.username.ifBlank { listed.username },
                    displayName = prof.displayName.ifBlank { listed.displayName },
                    description = prof.description.ifBlank { listed.description },
                    preferredModel = prof.preferredModel ?: listed.preferredModel,
                    miniAppUrl = prof.miniAppUrl ?: listed.miniAppUrl,
                    menuButtonType = prof.menuButtonType ?: listed.menuButtonType,
                    menuButtonText = prof.menuButtonText ?: listed.menuButtonText,
                    menuButtonUrl = prof.menuButtonUrl ?: listed.menuButtonUrl,
                    hasMainApp = prof.hasMainApp || listed.hasMainApp,
                    mainAppShortName = prof.mainAppShortName ?: listed.mainAppShortName,
                    commands = prof.commands.ifEmpty { listed.commands },
                    boundApps = prof.boundApps.ifEmpty { listed.boundApps },
                    linkedFappAppId = prof.linkedFappAppId ?: listed.linkedFappAppId,
                )
                prof != null -> prof
                else -> listed
            }
            if (base != null) {
                return base.copy(
                    menuButtonType = base.menuButtonType ?: chat.menuButtonType,
                    menuButtonText = base.menuButtonText ?: chat.menuButtonText,
                    menuButtonUrl = base.menuButtonUrl ?: chat.menuButtonUrl,
                    hasMainApp = base.hasMainApp || chat.hasMiniApp,
                    mainAppShortName = base.mainAppShortName ?: chat.botShortName,
                    miniAppUrl = base.miniAppUrl ?: chat.menuButtonUrl,
                    linkedFappAppId = base.linkedFappAppId ?: chat.linkedFappAppId,
                )
            }
            return BotSummary(
                botId = chat.peerUserId?.takeIf { it > 0L } ?: 0L,
                username = chat.username.orEmpty(),
                displayName = chat.title,
                preferredModel = chat.preferredModel,
                miniAppUrl = chat.menuButtonUrl,
                companionChatId = chat.chatId,
                menuButtonType = chat.menuButtonType,
                menuButtonText = chat.menuButtonText,
                menuButtonUrl = chat.menuButtonUrl,
                hasMainApp = chat.hasMiniApp,
                mainAppShortName = chat.botShortName,
                linkedFappAppId = chat.linkedFappAppId,
            )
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
 * (`sync.cachedSnapshot`, `chats.*`, `messages.*`, `bots.*`, `hermes.*`, `activity.*`, `resilience.draft*`).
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
    private val inflightMediaDownloads = mutableSetOf<String>()

    init {
        eventsJob = scope.launch {
            client.events.collect { handleHostEvent(it) }
        }
    }

    /** Clears conversation state on account switch / logout so stale account data never leaks. */
    fun resetForAccountSwitch() {
        draftSaveJob?.cancel()
        inflightMediaDownloads.clear()
        _uiState.value = ChatsUiState()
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
            val targetChat = _uiState.value.chats.firstOrNull { it.chatId == chatId }
            _uiState.update {
                it.copy(
                    activeChatId = chatId,
                    activeBotProfile = null,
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
                    botSoul = null,
                    botMemory = null,
                    botSkills = emptyList(),
                    botToolsets = emptyList(),
                    pendingApprovals = emptyList(),
                    activityTopics = emptyList(),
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
            val latestMsgId = liveRes.getOrNull()?.messages?.maxOfOrNull { it.messageId }
            if (latestMsgId != null && latestMsgId > 0L) {
                client.markChatRead(chatId, latestMsgId)
            }

            // Enrich Bot Profile, Approvals & Activity for bot chats (crucial for @fabushi_bot / public bots!)
            val chat = _uiState.value.chats.firstOrNull { it.chatId == chatId } ?: targetChat
            var resolvedProfile: BotSummary? = null
            var approvals: List<HermesApprovalItem> = emptyList()
            if (chat?.isBot == true) {
                resolvedProfile = when {
                    !chat.username.isNullOrBlank() -> client.botProfile(username = chat.username).getOrNull()
                    chat.peerUserId != null -> client.botProfile(botId = chat.peerUserId).getOrNull()
                    else -> null
                }
                val botId = resolvedProfile?.botId ?: chat.peerUserId
                approvals = client.hermesListApprovals(botId).getOrDefault(emptyList())
                    .filter { it.status.equals("pending", ignoreCase = true) }
            }

            if (_uiState.value.activeChatId == chatId) {
                val livePage = liveRes.getOrNull()
                _uiState.update { st ->
                    val nextMessages = livePage?.messages ?: st.messages
                    val nextHasMore = if (livePage != null) {
                        livePage.hasMore && livePage.messages.isNotEmpty()
                    } else {
                        st.hasMoreMessages && nextMessages.isNotEmpty()
                    }
                    st.copy(
                        loadingMessages = false,
                        activeBotProfile = resolvedProfile ?: st.activeBotProfile,
                        messages = nextMessages,
                        hasMoreMessages = nextHasMore,
                        pinnedMessages = pinned,
                        sideChats = sideChats,
                        pendingApprovals = approvals,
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
                hasMoreMessages = false,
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
                        val newOldestId = merged.minOfOrNull { it.messageId }
                        val madeProgress = page.messages.isNotEmpty() &&
                            (merged.size > cur.messages.size || (newOldestId != null && newOldestId < oldestId))
                        cur.copy(
                            loadingMessages = false,
                            messages = merged,
                            hasMoreMessages = page.hasMore && madeProgress,
                        )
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
                    _uiState.update { st ->
                        st.copy(
                            sending = false,
                            downloadedMediaPaths = if (mediaKind == "image" && media.fileId.isNotBlank()) {
                                st.downloadedMediaPaths + (media.fileId to filePath)
                            } else {
                                st.downloadedMediaPaths
                            },
                        )
                    }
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
                _uiState.update { st ->
                    st.copy(
                        statusMessage = ans.alertText?.takeIf { it.isNotBlank() } ?: st.statusMessage,
                        pendingCallbackUrl = ans.url?.takeIf { it.isNotBlank() } ?: st.pendingCallbackUrl,
                    )
                }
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
                        activeBotProfile = if (st.activeBotProfile?.botId == botId) {
                            st.activeBotProfile.copy(preferredModel = updated.preferredModel)
                        } else {
                            st.activeBotProfile
                        },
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
        val chatId = _uiState.value.activeChatId
        _uiState.update { it.copy(activeSideChatId = threadId, sideChatMessages = emptyList()) }
        if (chatId != null && !threadId.isNullOrBlank()) {
            scope.launch {
                val msgs = client.listSideChatMessages(chatId, threadId).getOrDefault(emptyList())
                if (_uiState.value.activeChatId == chatId && _uiState.value.activeSideChatId == threadId) {
                    _uiState.update { it.copy(sideChatMessages = msgs) }
                }
            }
        }
    }

    fun deleteSideChat(threadId: String) {
        val chatId = _uiState.value.activeChatId ?: return
        scope.launch {
            client.deleteSideChat(chatId, threadId).onSuccess {
                _uiState.update { st ->
                    st.copy(
                        sideChats = st.sideChats.filterNot { it.threadId == threadId },
                        activeSideChatId = if (st.activeSideChatId == threadId) null else st.activeSideChatId,
                        sideChatMessages = if (st.activeSideChatId == threadId) emptyList() else st.sideChatMessages,
                        statusMessage = "已删除子话题",
                    )
                }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    private fun sendSideChatMessage(threadId: String, text: String) {
        val chatId = _uiState.value.activeChatId ?: return
        scope.launch {
            client.sendSideChatMessage(chatId, threadId, text).onSuccess { (userMsg, botReply) ->
                _uiState.update { st ->
                    val appended = if (botReply != null) listOf(userMsg, botReply) else listOf(userMsg)
                    st.copy(sideChatMessages = st.sideChatMessages + appended)
                }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun forwardMessage(messageId: Long, toChatId: Long) {
        val fromChatId = _uiState.value.activeChatId ?: return
        scope.launch {
            client.forwardMessage(fromChatId, toChatId, messageId)
                .onSuccess { _uiState.update { it.copy(statusMessage = "消息已转发") } }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message ?: "转发失败") } }
        }
    }

    fun sendQuickText(text: String) {
        val chatId = _uiState.value.activeChatId ?: return
        val trimmed = text.trim()
        if (trimmed.isBlank()) return
        scope.launch {
            client.sendMessage(chatId = chatId, text = trimmed).onSuccess { sent ->
                upsertMessage(
                    chatId,
                    MessageRecord(
                        messageId = sent.messageId,
                        chatId = chatId,
                        senderId = sent.senderId,
                        text = sent.text,
                        dateMs = sent.dateMs,
                        isOutgoing = true,
                        clientNonce = sent.clientNonce,
                    ),
                )
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    // ========================================================================
    // Hermes Bot Inspector (SOUL.md / MEMORY.md / Skills / Toolsets / Approvals / Activity)
    // ========================================================================

    fun loadBotInspector() {
        val snapshot = _uiState.value
        val chat = snapshot.activeChat
        val filter = snapshot.activityFilter
        scope.launch {
            _uiState.update { it.copy(inspectorLoading = true) }
            var botId = _uiState.value.resolvedBotId
            if (botId == null && chat != null && !chat.username.isNullOrBlank()) {
                val prof = client.botProfile(username = chat.username).getOrNull()
                if (prof != null && prof.botId > 0L) {
                    _uiState.update { it.copy(activeBotProfile = prof) }
                    botId = prof.botId
                } else {
                    val peer = client.resolvePeer(chat.username).getOrNull()
                    val peerBotId = peer?.userId?.takeIf { it > 0L }
                    if (peerBotId != null) {
                        val fallbackProf = client.botProfile(botId = peerBotId).getOrNull()
                        _uiState.update {
                            it.copy(
                                activeBotProfile = fallbackProf ?: BotSummary(
                                    botId = peerBotId,
                                    username = chat.username,
                                    displayName = chat.title,
                                    companionChatId = chat.chatId,
                                ),
                            )
                        }
                        botId = peerBotId
                    }
                }
            }
            if (botId == null || botId <= 0L) {
                _uiState.update { it.copy(inspectorLoading = false) }
                return@launch
            }
            val soul = client.hermesGetSoul(botId).getOrNull()
            val memory = client.hermesGetMemory(botId).getOrNull()
            val skills = client.hermesListSkills(botId).getOrDefault(emptyList())
            val toolsets = client.hermesListToolsets(botId).getOrDefault(emptyList())
            val approvals = client.hermesListApprovals(botId).getOrDefault(emptyList())
                .filter { it.status.equals("pending", ignoreCase = true) }
            val topics = client.activityListTopics(botId.toString(), filter = filter).getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    inspectorLoading = false,
                    botSoul = soul ?: it.botSoul,
                    botMemory = memory ?: it.botMemory,
                    botSkills = skills,
                    botToolsets = toolsets,
                    pendingApprovals = approvals,
                    activityTopics = topics,
                )
            }
        }
    }

    fun saveBotSoul(personaName: String, content: String) {
        val botId = _uiState.value.resolvedBotId
        if (botId == null) {
            _uiState.update { it.copy(errorMessage = "未能解析机器人 ID，请刷新后重试") }
            return
        }
        scope.launch {
            client.hermesSaveSoul(
                botId = botId,
                personaName = personaName,
                content = content,
                model = _uiState.value.activeBot?.preferredModel,
            ).onSuccess { saved ->
                _uiState.update { it.copy(botSoul = saved, statusMessage = "SOUL.md 已保存") }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message ?: "保存 SOUL.md 失败") } }
        }
    }

    fun saveBotMemory(memoryMarkdown: String, userMarkdown: String? = null) {
        val botId = _uiState.value.resolvedBotId
        if (botId == null) {
            _uiState.update { it.copy(errorMessage = "未能解析机器人 ID，请刷新后重试") }
            return
        }
        scope.launch {
            client.hermesSaveMemory(botId, memoryMarkdown, userMarkdown).onSuccess { saved ->
                _uiState.update { it.copy(botMemory = saved, statusMessage = "MEMORY.md 已保存") }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message ?: "保存 MEMORY.md 失败") } }
        }
    }

    fun saveBotSkill(
        name: String,
        content: String,
        description: String? = null,
        category: String? = null,
        enabled: Boolean = true,
        onSaved: () -> Unit = {},
    ) {
        val botId = _uiState.value.resolvedBotId
        if (botId == null) {
            _uiState.update { it.copy(errorMessage = "未能解析机器人 ID，请刷新后重试") }
            return
        }
        val cleanName = name.trim()
        if (cleanName.isBlank() || content.isBlank()) {
            _uiState.update { it.copy(errorMessage = "技能名称与内容不能为空") }
            return
        }
        scope.launch {
            client.hermesSaveSkill(
                botId = botId,
                name = cleanName,
                content = content,
                description = description?.trim()?.takeIf { it.isNotBlank() },
                category = category?.trim()?.takeIf { it.isNotBlank() },
                enabled = enabled,
            ).onSuccess { saved ->
                _uiState.update { st ->
                    val replaced = st.botSkills.any { it.name.equals(saved.name, ignoreCase = true) }
                    val next = if (replaced) {
                        st.botSkills.map { if (it.name.equals(saved.name, ignoreCase = true)) saved else it }
                    } else {
                        listOf(saved) + st.botSkills
                    }
                    st.copy(botSkills = next, statusMessage = "技能「${saved.name}」已保存")
                }
                onSaved()
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "保存技能失败") }
            }
        }
    }

    fun approveBotSkill(name: String) {
        val botId = _uiState.value.resolvedBotId
        if (botId == null) {
            _uiState.update { it.copy(errorMessage = "未能解析机器人 ID，请刷新后重试") }
            return
        }
        scope.launch {
            client.hermesApproveSkill(botId, name).onSuccess { updated ->
                _uiState.update { st ->
                    st.copy(
                        botSkills = st.botSkills.map {
                            if (it.name == name) updated.copy(approved = true) else it
                        },
                        statusMessage = "已批准技能「$name」",
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "批准技能失败") }
            }
        }
    }

    fun deleteBotSkill(name: String) {
        val botId = _uiState.value.resolvedBotId
        if (botId == null) {
            _uiState.update { it.copy(errorMessage = "未能解析机器人 ID，请刷新后重试") }
            return
        }
        scope.launch {
            client.hermesDeleteSkill(botId, name).onSuccess {
                _uiState.update { st ->
                    st.copy(
                        botSkills = st.botSkills.filterNot { it.name == name },
                        statusMessage = "已删除技能「$name」",
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "删除技能失败") }
            }
        }
    }

    fun toggleBotSkill(name: String, enabled: Boolean) {
        val botId = _uiState.value.resolvedBotId
        if (botId == null) {
            _uiState.update { it.copy(errorMessage = "未能解析机器人 ID，请刷新后重试") }
            return
        }
        scope.launch {
            client.hermesToggleSkill(botId, name, enabled).onSuccess { updated ->
                _uiState.update { st ->
                    st.copy(
                        botSkills = st.botSkills.map { if (it.name == name) updated else it },
                        statusMessage = if (enabled) "技能已启用" else "技能已停用",
                    )
                }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun toggleBotToolset(toolset: String, enabled: Boolean) {
        val botId = _uiState.value.resolvedBotId
        if (botId == null) {
            _uiState.update { it.copy(errorMessage = "未能解析机器人 ID，请刷新后重试") }
            return
        }
        val current = _uiState.value.botToolsets
        val nextEnabled = buildList {
            current.forEach { ts ->
                val isOn = if (ts.name == toolset) enabled else ts.enabled
                if (isOn) add(ts.name)
            }
            if (enabled && current.none { it.name == toolset }) {
                add(toolset)
            }
        }
        scope.launch {
            client.hermesUpdateToolsets(botId, nextEnabled).onSuccess { list ->
                _uiState.update { st ->
                    val nextList = list.ifEmpty {
                        st.botToolsets.map { if (it.name == toolset) it.copy(enabled = enabled) else it }
                    }
                    st.copy(botToolsets = nextList, statusMessage = "工具集已更新")
                }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message ?: "更新工具集失败") } }
        }
    }

    fun decideApproval(approvalId: String, approved: Boolean) {
        scope.launch {
            client.hermesDecideApproval(approvalId, approved).onSuccess {
                _uiState.update { st ->
                    st.copy(
                        pendingApprovals = st.pendingApprovals.filterNot { it.approvalId == approvalId },
                        statusMessage = if (approved) "已批准工具调用" else "已拒绝工具调用",
                    )
                }
            }.onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun setActivityFilter(filter: String) {
        _uiState.update { it.copy(activityFilter = filter) }
        val botId = _uiState.value.resolvedBotId ?: return
        scope.launch {
            val topics = client.activityListTopics(botId.toString(), filter = filter).getOrDefault(emptyList())
            _uiState.update { it.copy(activityTopics = topics) }
        }
    }

    fun deleteActivityTopic(topic: ActivityTopicSummary) {
        val botId = _uiState.value.resolvedBotId ?: return
        scope.launch {
            val eventIds = if (topic.isSynthetic) topic.steps.map { it.eventId } else emptyList()
            client.activityDeleteTopic(botId.toString(), topic.topicId, eventIds).onSuccess {
                _uiState.update { st ->
                    st.copy(activityTopics = st.activityTopics.filterNot { it.topicId == topic.topicId })
                }
            }
        }
    }

    fun clearBotActivity() {
        val botId = _uiState.value.resolvedBotId ?: return
        scope.launch {
            client.activityClearForBot(botId.toString()).onSuccess {
                _uiState.update { it.copy(activityTopics = emptyList(), statusMessage = "已清空动态记录") }
            }
        }
    }

    fun requestCreateBotSheet() {
        _uiState.update { it.copy(openCreateBotRequested = true) }
    }

    fun consumeCreateBotSheet() {
        _uiState.update { it.copy(openCreateBotRequested = false) }
    }

    fun downloadMedia(fileId: String, onDone: (String?) -> Unit) {
        val cached = _uiState.value.downloadedMediaPaths[fileId]
        if (!cached.isNullOrBlank()) {
            onDone(cached)
            return
        }
        scope.launch {
            val path = client.downloadMedia(fileId).getOrNull()?.localPath?.takeIf { it.isNotBlank() }
            if (path != null) {
                _uiState.update { st ->
                    st.copy(downloadedMediaPaths = st.downloadedMediaPaths + (fileId to path))
                }
            }
            onDone(path)
        }
    }

    fun prefetchImageMedia(fileId: String) {
        if (fileId.isBlank()) return
        if (_uiState.value.downloadedMediaPaths.containsKey(fileId)) return
        if (!inflightMediaDownloads.add(fileId)) return
        scope.launch {
            try {
                val path = client.downloadMedia(fileId).getOrNull()?.localPath?.takeIf { it.isNotBlank() }
                if (path != null) {
                    _uiState.update { st ->
                        st.copy(downloadedMediaPaths = st.downloadedMediaPaths + (fileId to path))
                    }
                }
            } finally {
                inflightMediaDownloads.remove(fileId)
            }
        }
    }

    fun dismissCallbackAlert() {
        _uiState.update { it.copy(pendingCallbackAlert = null) }
    }

    fun consumeCallbackUrl() {
        _uiState.update { it.copy(pendingCallbackUrl = null) }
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
            is HostEvent.BotActivityChanged -> {
                val normalized = event.state.trim().lowercase()
                val cleared = normalized in setOf("idle", "done", "completed", "finished", "cleared", "none")
                val label = event.detail?.takeIf { it.isNotBlank() } ?: when (normalized) {
                    "thinking", "reasoning" -> "正在思考..."
                    "tool_use", "calling_tool", "running_tool", "executing" -> "正在调用工具..."
                    "searching", "web_search" -> "正在检索资料..."
                    "typing", "streaming", "responding" -> "正在回复..."
                    else -> event.state
                }
                _uiState.update { st ->
                    val nextMap = if (cleared || label.isBlank()) st.botActivityStatus - event.chatId
                    else st.botActivityStatus + (event.chatId to label)
                    st.copy(botActivityStatus = nextMap)
                }
            }
            is HostEvent.AgentFloorChanged -> {
                val speaker = event.currentSpeaker?.trim().orEmpty()
                _uiState.update { st ->
                    val nextFloor = if (speaker.isBlank() && event.queuedCount <= 0) {
                        st.agentFloorStatus - event.chatId
                    } else {
                        val parts = buildList {
                            if (speaker.isNotBlank()) add("发言中: $speaker")
                            if (event.queuedCount > 0) add("排队 ${event.queuedCount}")
                            if (event.loopHops > 0) add("轮次 ${event.loopHops}")
                        }
                        st.agentFloorStatus + (event.chatId to parts.joinToString(" · "))
                    }
                    st.copy(agentFloorStatus = nextFloor)
                }
            }
            is HostEvent.AgentHandoff -> {
                val hopSuffix = if (event.maxHops > 0) " (${event.hop}/${event.maxHops})" else ""
                val summary = "智能体接力：${event.fromAgent} → ${event.toAgent}$hopSuffix"
                _uiState.update { st ->
                    st.copy(
                        agentFloorStatus = st.agentFloorStatus + (event.chatId to summary),
                        statusMessage = if (st.activeChatId == event.chatId) summary else st.statusMessage,
                    )
                }
            }
            is HostEvent.CallbackQueryAnswered -> {
                val text = event.text?.takeIf { it.isNotBlank() }
                val url = event.url?.takeIf { it.isNotBlank() }
                if (text != null || url != null) {
                    _uiState.update { st ->
                        st.copy(
                            pendingCallbackAlert = if (event.showAlert && text != null) text else st.pendingCallbackAlert,
                            statusMessage = if (!event.showAlert && text != null) text else st.statusMessage,
                            pendingCallbackUrl = url ?: st.pendingCallbackUrl,
                        )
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

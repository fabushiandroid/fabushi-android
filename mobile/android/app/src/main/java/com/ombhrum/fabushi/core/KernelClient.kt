package com.ombhrum.fabushi.core

import com.ombhrum.fabushi.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Typed coroutine facade over [KernelTransport] covering all 10 Section 18 namespaces
 * and driving a single bounded `sync.pollEvents` pump into [events].
 */
class KernelClient(
    private val transport: KernelTransport,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _events = MutableSharedFlow<HostEvent>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<HostEvent> = _events.asSharedFlow()

    private val _wsStatus = MutableStateFlow(WsConnectionStatus.DISCONNECTED)
    val wsStatus: StateFlow<WsConnectionStatus> = _wsStatus.asStateFlow()

    @Volatile private var pumpJob: Job? = null

    fun startEventPump(scope: CoroutineScope) {
        if (pumpJob?.isActive == true) return
        pumpJob = scope.launch(ioDispatcher) {
            var backoffMs = 250L
            while (isActive) {
                val batchRes = pollEvents(maxEvents = 64, timeoutMs = 1500L)
                if (batchRes.isSuccess) {
                    backoffMs = 250L
                    val batch = batchRes.getOrThrow()
                    _wsStatus.value = batch.wsStatus
                    batch.events.forEach { ev ->
                        if (ev is HostEvent.WsStatus) _wsStatus.value = ev.status
                        _events.tryEmit(ev)
                    }
                    if (batch.events.isEmpty()) delay(150L)
                } else {
                    val err = batchRes.exceptionOrNull()
                    if (err is CancellationException) throw err
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(5_000L)
                }
            }
        }
    }

    fun stopEventPump() {
        pumpJob?.cancel()
        pumpJob = null
    }

    internal suspend fun <T> call(
        method: String,
        params: JSONObject = JSONObject(),
        map: (JSONObject) -> T,
    ): Result<T> = withContext(ioDispatcher) {
        when (val res = transport.invoke(method, params)) {
            is KernelResult.Success -> runCatching { map(res.asObject()) }
            is KernelResult.Failure -> Result.failure(KernelException(res.error))
        }
    }

    internal suspend fun callUnit(method: String, params: JSONObject = JSONObject()): Result<Unit> =
        call(method, params) { Unit }

    // ========================================================================
    // 1. Auth & Accounts (auth.*)
    // ========================================================================

    suspend fun authStatus(): Result<AuthStatus> = call("auth.status") { KernelParsers.parseAuthStatus(it) }

    suspend fun setEndpoint(serverUrl: String): Result<EndpointStatus> = call(
        "auth.setEndpoint",
        JSONObject().put("server_url", serverUrl.trim()),
    ) {
        EndpointStatus(
            serverUrl = it.optString("server_url", serverUrl),
            reachable = it.optBoolean("reachable", false),
            serverVersion = it.optNonBlank("server_version"),
        )
    }

    suspend fun kdfParams(usernameOrEmail: String): Result<KdfParamsInfo> = call(
        "auth.kdfParams",
        JSONObject().put("username_or_email", usernameOrEmail),
    ) {
        KdfParamsInfo(
            authVersion = it.optInt("auth_version", 2),
            authSaltB64 = it.optString("auth_salt_b64", ""),
        )
    }

    suspend fun login(
        username: String,
        password: String,
        twoFaCode: String? = null,
        deviceName: String? = null,
    ): Result<AuthStepResult> = call(
        "auth.login",
        JSONObject().put("username", username).put("password", password).apply {
            twoFaCode?.takeIf { it.isNotBlank() }?.let { put("two_fa_code", it) }
            deviceName?.takeIf { it.isNotBlank() }?.let { put("device_name", it) }
        },
    ) {
        AuthStepResult(
            status = it.optString("status", "authenticated"),
            session = it.optJSONObject("session")?.let(KernelParsers::parseAuthSession)
                ?: if (it.has("user_id")) KernelParsers.parseAuthSession(it) else null,
            twoFaHint = it.optJSONObject("challenge")?.optNonBlank("hint"),
        )
    }

    suspend fun register(
        username: String,
        password: String,
        firstName: String = "",
        lastName: String = "",
        deviceName: String = "Fabushi Android",
        autoWelcome: Boolean = true,
    ): Result<AuthSessionInfo> = call(
        "auth.register",
        JSONObject()
            .put("username", username)
            .put("password", password)
            .put("first_name", firstName)
            .put("last_name", lastName)
            .put("device_name", deviceName)
            .put("auto_welcome", autoWelcome),
    ) { KernelParsers.parseAuthSession(it) }

    suspend fun emailSendCode(email: String): Result<Int?> = call(
        "auth.emailSendCode",
        JSONObject().put("email", email),
    ) { it.optIntOrNull("cooldown_seconds") ?: it.optIntOrNull("retry_after_secs") }

    suspend fun emailRegister(
        email: String,
        code: String,
        username: String,
        password: String,
        firstName: String = "",
        deviceName: String = "Fabushi Android",
    ): Result<AuthSessionInfo> = call(
        "auth.emailRegister",
        JSONObject()
            .put("email", email)
            .put("code", code)
            .put("username", username)
            .put("password", password)
            .put("first_name", firstName)
            .put("device_name", deviceName),
    ) { KernelParsers.parseAuthSession(it) }

    suspend fun alipayStart(): Result<AlipayLoginChallenge> = call("auth.alipayStart") {
        AlipayLoginChallenge(
            attemptId = it.optString("attempt_id", ""),
            authUrl = it.optNonBlank("login_url") ?: it.optString("auth_url", ""),
            qrCode = it.optNonBlank("qr_code"),
            expiresAtMs = it.optLong("expires_at_ms", 0L),
        )
    }

    suspend fun alipayPoll(attemptId: String): Result<AlipayLoginChallenge> = call(
        "auth.alipayPoll",
        JSONObject().put("attempt_id", attemptId),
    ) {
        AlipayLoginChallenge(
            attemptId = attemptId,
            authUrl = it.optNonBlank("login_url") ?: it.optString("auth_url", ""),
            status = it.optString("status", "pending"),
            session = it.optJSONObject("session")?.let(KernelParsers::parseAuthSession),
        )
    }

    suspend fun logout(): Result<Unit> = callUnit("auth.logout")

    suspend fun me(): Result<UserProfile> = call("auth.me") { KernelParsers.parseUserProfile(it) }

    suspend fun updateProfile(
        firstName: String? = null,
        lastName: String? = null,
        username: String? = null,
        bio: String? = null,
    ): Result<UserProfile> = call(
        "auth.updateProfile",
        JSONObject().apply {
            firstName?.let { put("first_name", it) }
            lastName?.let { put("last_name", it) }
            username?.let { put("username", it) }
            bio?.let { put("bio", it) }
        },
    ) { KernelParsers.parseUserProfile(it) }

    suspend fun accountsList(): Result<List<AccountRecord>> = call("auth.accountsList") {
        it.optJSONArray("accounts").mapObjects(KernelParsers::parseAccountRecord)
    }

    suspend fun accountSwitch(accountId: String): Result<AccountRecord?> = call(
        "auth.accountSwitch",
        JSONObject().put("account_id", accountId),
    ) { it.optJSONObject("active_account")?.let(KernelParsers::parseAccountRecord) }

    suspend fun accountRemove(accountId: String): Result<List<AccountRecord>> = call(
        "auth.accountRemove",
        JSONObject().put("account_id", accountId),
    ) { it.optJSONArray("accounts").mapObjects(KernelParsers::parseAccountRecord) }

    suspend fun passcodeSet(passcode: String?, currentPasscode: String? = null): Result<Boolean> = call(
        "auth.passcodeSet",
        JSONObject().apply {
            if (passcode != null) put("passcode", passcode) else put("passcode", JSONObject.NULL)
            currentPasscode?.let { put("current_passcode", it) }
        },
    ) { it.optBoolean("passcode_enabled", false) }

    suspend fun passcodeVerify(passcode: String): Result<Boolean> = call(
        "auth.passcodeVerify",
        JSONObject().put("passcode", passcode),
    ) { it.optBoolean("valid", false) }

    suspend fun sessionsList(): Result<List<SessionRecord>> = call("auth.sessionsList") {
        it.optJSONArray("sessions").mapObjects(KernelParsers::parseSessionRecord)
    }

    suspend fun sessionRevoke(sessionId: String): Result<Unit> =
        callUnit("auth.sessionRevoke", JSONObject().put("session_id", sessionId))

    suspend fun sessionsRevokeOthers(): Result<Unit> = callUnit("auth.sessionsRevokeOthers")

    // ========================================================================
    // 2. Realtime WS & Sync (sync.*)
    // ========================================================================

    suspend fun wsConnect(): Result<WsConnectionStatus> = call("sync.wsConnect") {
        WsConnectionStatus.fromWire(it.optString("status")).also { s -> _wsStatus.value = s }
    }

    suspend fun wsDisconnect(): Result<WsConnectionStatus> = call("sync.wsDisconnect") {
        WsConnectionStatus.fromWire(it.optString("status")).also { s -> _wsStatus.value = s }
    }

    suspend fun wsStatus(): Result<WsConnectionStatus> = call("sync.wsStatus") {
        WsConnectionStatus.fromWire(it.optString("status")).also { s -> _wsStatus.value = s }
    }

    suspend fun pollEvents(maxEvents: Int = 64, timeoutMs: Long = 0L): Result<PollEventsBatch> = call(
        "sync.pollEvents",
        JSONObject().put("max_events", maxEvents).put("timeout_ms", timeoutMs),
    ) {
        val rawEvents = it.optJSONArray("events").mapObjects { ev -> ev }
        PollEventsBatch(
            events = rawEvents.mapNotNull(KernelParsers::parseHostEvent),
            droppedCount = it.optLong("dropped_count", 0L),
            wsStatus = WsConnectionStatus.fromWire(it.optString("ws_status")),
        )
    }

    suspend fun syncDifference(chatId: Long, pts: Long? = null, limit: Int = 50): Result<List<MessageRecord>> = call(
        "sync.difference",
        JSONObject().put("chat_id", chatId).put("limit", limit).apply {
            pts?.let { put("pts", it) }
        },
    ) { it.optJSONArray("messages").mapObjects { m -> KernelParsers.parseMessage(m, chatId) } }

    suspend fun cachedSnapshot(): Result<CachedSnapshot> = call("sync.cachedSnapshot") {
        val draftsMap = mutableMapOf<Long, String>()
        it.optJSONObject("drafts")?.let { dObj ->
            val keys = dObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val cid = k.toLongOrNull() ?: continue
                val text = dObj.optJSONObject(k)?.optNonBlank("text") ?: dObj.optNonBlank(k)
                if (text != null) draftsMap[cid] = text
            }
        }
        CachedSnapshot(
            chats = it.optJSONArray("chats").mapObjects(KernelParsers::parseChatSummary),
            folders = it.optJSONArray("folders").mapObjects(KernelParsers::parseChatFolder),
            drafts = draftsMap,
            contacts = it.optJSONArray("contacts").mapObjects(KernelParsers::parseContact),
        )
    }

    // ========================================================================
    // 3. Chats, Folders & Contacts (chats.*)
    // ========================================================================

    suspend fun listChats(): Result<List<ChatSummary>> = call("chats.list") {
        it.optJSONArray("chats").mapObjects(KernelParsers::parseChatSummary)
    }

    suspend fun getChat(chatId: Long): Result<ChatSummary> = call(
        "chats.get",
        JSONObject().put("chat_id", chatId),
    ) { KernelParsers.parseChatSummary(it) }

    suspend fun createDirectChat(peerUserId: Long? = null, username: String? = null): Result<Long> = call(
        "chats.createDirect",
        JSONObject().apply {
            peerUserId?.let { put("peer_user_id", it) }
            username?.let { put("username", it) }
        },
    ) { it.optLong("chat_id", it.optLong("id", 0L)) }

    suspend fun createGroupChat(
        title: String,
        memberIds: List<Long> = emptyList(),
        isChannel: Boolean = false,
        description: String? = null,
    ): Result<Long> = call(
        "chats.createGroup",
        JSONObject()
            .put("title", title)
            .put("member_ids", JSONArray(memberIds))
            .put("is_channel", isChannel)
            .apply { description?.let { put("description", it) } },
    ) { it.optLong("chat_id", it.optLong("id", 0L)) }

    suspend fun updateChatInfo(chatId: Long, title: String? = null, description: String? = null): Result<ChatSummary> =
        call(
            "chats.updateInfo",
            JSONObject().put("chat_id", chatId).apply {
                title?.let { put("title", it) }
                description?.let { put("description", it) }
            },
        ) { KernelParsers.parseChatSummary(it) }

    suspend fun deleteChat(chatId: Long): Result<Unit> =
        callUnit("chats.delete", JSONObject().put("chat_id", chatId))

    suspend fun clearChatHistory(chatId: Long, revoke: Boolean = false): Result<Unit> =
        callUnit("chats.clearHistory", JSONObject().put("chat_id", chatId).put("revoke", revoke))

    suspend fun leaveChat(chatId: Long): Result<Unit> =
        callUnit("chats.leave", JSONObject().put("chat_id", chatId))

    suspend fun setChatPinned(chatId: Long, pinned: Boolean): Result<Unit> =
        callUnit("chats.setPinned", JSONObject().put("chat_id", chatId).put("pinned", pinned))

    suspend fun setChatMuted(chatId: Long, muted: Boolean): Result<Unit> =
        callUnit("chats.setMuted", JSONObject().put("chat_id", chatId).put("muted", muted))

    suspend fun setChatArchived(chatId: Long, archived: Boolean): Result<Unit> =
        callUnit("chats.setArchived", JSONObject().put("chat_id", chatId).put("archived", archived))

    suspend fun setChatTtl(chatId: Long, ttlSeconds: Int): Result<Unit> =
        callUnit("chats.setTtl", JSONObject().put("chat_id", chatId).put("ttl_seconds", ttlSeconds))

    suspend fun listFolders(): Result<List<ChatFolder>> = call("chats.listFolders") {
        it.optJSONArray("folders").mapObjects(KernelParsers::parseChatFolder)
    }

    suspend fun saveFolder(folder: ChatFolder): Result<ChatFolder> = call(
        "chats.saveFolder",
        JSONObject()
            .apply { if (folder.folderId > 0L) put("folder_id", folder.folderId) }
            .put("title", folder.title)
            .put("icon", folder.icon)
            .put("included_chat_ids", JSONArray(folder.includedChatIds))
            .put("excluded_chat_ids", JSONArray(folder.excludedChatIds)),
    ) { KernelParsers.parseChatFolder(it) }

    suspend fun deleteFolder(folderId: Long): Result<Unit> =
        callUnit("chats.deleteFolder", JSONObject().put("folder_id", folderId))

    suspend fun listMembers(chatId: Long): Result<List<ChatMember>> = call(
        "chats.listMembers",
        JSONObject().put("chat_id", chatId),
    ) { it.optJSONArray("members").mapObjects(KernelParsers::parseChatMember) }

    suspend fun addMembers(chatId: Long, userIds: List<Long>): Result<Unit> = callUnit(
        "chats.addMember",
        JSONObject().put("chat_id", chatId).put("user_ids", JSONArray(userIds)),
    )

    suspend fun removeMember(chatId: Long, userId: Long): Result<Unit> = callUnit(
        "chats.removeMember",
        JSONObject().put("chat_id", chatId).put("user_id", userId),
    )

    suspend fun saveDraft(chatId: Long, text: String, replyTo: Long? = null): Result<Unit> = callUnit(
        "chats.saveDraft",
        JSONObject().put("chat_id", chatId).put("text", text).apply { replyTo?.let { put("reply_to", it) } },
    )

    suspend fun clearDraft(chatId: Long): Result<Unit> =
        callUnit("chats.clearDraft", JSONObject().put("chat_id", chatId))

    suspend fun listContacts(): Result<List<ContactSummary>> = call("chats.listContacts") {
        it.optJSONArray("contacts").mapObjects(KernelParsers::parseContact)
    }

    suspend fun addContact(username: String? = null, userId: Long? = null, firstName: String? = null): Result<ContactSummary> =
        call(
            "chats.addContact",
            JSONObject().apply {
                username?.let { put("username", it) }
                userId?.let { put("user_id", it) }
                firstName?.let { put("first_name", it) }
            },
        ) { KernelParsers.parseContact(it) }

    suspend fun deleteContact(userId: Long): Result<Unit> =
        callUnit("chats.deleteContact", JSONObject().put("user_id", userId))

    suspend fun resolvePeer(query: String): Result<PeerResolution> = call(
        "chats.resolvePeer",
        JSONObject().put("query", query),
    ) {
        PeerResolution(
            userId = it.optLongOrNull("user_id"),
            chatId = it.optLongOrNull("chat_id"),
            username = it.optNonBlank("username"),
            title = it.optNonBlank("title"),
            isBot = it.optBoolean("is_bot", false),
        )
    }

    suspend fun listBlocked(): Result<List<BlockedUser>> = call("chats.listBlocked") {
        it.optJSONArray("blocked").mapObjects { b ->
            BlockedUser(
                userId = b.optLong("user_id", 0L),
                username = b.optString("username", ""),
                displayName = b.optString("display_name", b.optString("first_name", "")),
            )
        }
    }

    suspend fun setBlocked(userId: Long, blocked: Boolean): Result<Unit> =
        callUnit("chats.setBlocked", JSONObject().put("user_id", userId).put("blocked", blocked))

    // ========================================================================
    // 4. Messages, Media, Polls, Scheduled & Side Chats (messages.*)
    // ========================================================================

    suspend fun listMessages(
        chatId: Long,
        beforeId: Long? = null,
        limit: Int = 50,
        cacheOnly: Boolean = false,
    ): Result<MessagePage> = call(
        "messages.list",
        JSONObject()
            .put("chat_id", chatId)
            .put("limit", limit)
            .put("cache_only", cacheOnly)
            .apply { beforeId?.let { put("before_id", it) } },
    ) {
        MessagePage(
            chatId = chatId,
            messages = it.optJSONArray("messages").mapObjects { m -> KernelParsers.parseMessage(m, chatId) },
            hasMore = it.optBoolean("has_more", false),
            fromCache = it.optBoolean("from_cache", cacheOnly),
        )
    }

    suspend fun sendMessage(
        chatId: Long,
        text: String,
        replyTo: Long? = null,
        scheduledAtMs: Long? = null,
        forwardFromChatId: Long? = null,
        forwardFromMsgId: Long? = null,
        mediaFileId: String? = null,
        mediaType: String? = null,
        silent: Boolean = false,
    ): Result<SendMessageResult> = call(
        "messages.send",
        JSONObject().put("chat_id", chatId).put("text", text).put("silent", silent).apply {
            replyTo?.let { put("reply_to", it) }
            scheduledAtMs?.let { put("scheduled_at_ms", it) }
            forwardFromChatId?.let { put("forward_from_chat_id", it) }
            forwardFromMsgId?.let { put("forward_from_msg_id", it) }
            if (mediaFileId != null) {
                put("content", JSONObject().put("type", mediaType ?: "file").put("file_id", mediaFileId).put("text", text))
            }
        },
    ) {
        SendMessageResult(
            messageId = it.optLong("message_id", it.optLong("id", 0L)),
            chatId = it.optLong("chat_id", chatId),
            pts = it.optLong("pts", 0L),
            dateMs = it.optLong("date_ms", System.currentTimeMillis()),
            senderId = it.optLong("sender_id", 0L),
            text = it.optString("text", text),
            clientNonce = it.optLongOrNull("client_nonce"),
            duplicate = it.optBoolean("duplicate", false),
        )
    }

    suspend fun editMessage(chatId: Long, messageId: Long, text: String): Result<Unit> = callUnit(
        "messages.edit",
        JSONObject().put("chat_id", chatId).put("message_id", messageId).put("text", text),
    )

    suspend fun deleteMessages(chatId: Long, messageIds: List<Long>, forEveryone: Boolean = true): Result<Unit> =
        callUnit(
            "messages.delete",
            JSONObject()
                .put("chat_id", chatId)
                .put("message_ids", JSONArray(messageIds))
                .put("for_everyone", forEveryone),
        )

    suspend fun reactMessage(
        chatId: Long,
        messageId: Long,
        emoji: String,
        action: String = "toggle",
    ): Result<List<MessageReaction>> = call(
        "messages.react",
        JSONObject()
            .put("chat_id", chatId)
            .put("message_id", messageId)
            .put("emoji", emoji)
            .put("action", action),
    ) { KernelParsers.parseReactions(it.optJSONArray("reactions")) }

    suspend fun pinMessage(chatId: Long, messageId: Long, silent: Boolean = false): Result<Unit> =
        callUnit("messages.pin", JSONObject().put("chat_id", chatId).put("message_id", messageId).put("silent", silent))

    suspend fun unpinMessage(chatId: Long, messageId: Long): Result<Unit> =
        callUnit("messages.unpin", JSONObject().put("chat_id", chatId).put("message_id", messageId))

    suspend fun listPinned(chatId: Long): Result<List<PinnedMessage>> = call(
        "messages.listPinned",
        JSONObject().put("chat_id", chatId),
    ) {
        it.optJSONArray("pinned").mapObjects { p ->
            PinnedMessage(
                messageId = p.optLong("message_id", p.optLong("id", 0L)),
                text = p.optString("text", ""),
                senderId = p.optLong("sender_id", 0L),
                dateMs = p.optLong("date_ms", 0L),
            )
        }
    }

    suspend fun searchMessages(query: String, chatId: Long? = null, limit: Int = 30): Result<List<SearchHit>> = call(
        "messages.search",
        JSONObject().put("query", query).put("limit", limit).apply { chatId?.let { put("chat_id", it) } },
    ) {
        it.optJSONArray("hits").mapObjects { h ->
            SearchHit(
                chatId = h.optLong("chat_id", 0L),
                messageId = h.optLong("message_id", 0L),
                text = h.optString("text", h.optString("snippet", "")),
                chatTitle = h.optString("chat_title", ""),
                dateMs = h.optLong("date_ms", 0L),
            )
        }
    }

    suspend fun uploadMedia(filePath: String, fileName: String? = null, mimeType: String? = null): Result<UploadedMedia> =
        call(
            "messages.uploadMedia",
            JSONObject().put("file_path", filePath).apply {
                fileName?.let { put("file_name", it) }
                mimeType?.let { put("mime_type", it) }
            },
        ) {
            UploadedMedia(
                fileId = it.optString("file_id", ""),
                url = it.optNonBlank("url"),
                mimeType = it.optString("mime_type", mimeType ?: "application/octet-stream"),
                sizeBytes = it.optLong("size_bytes", 0L),
            )
        }

    suspend fun downloadMedia(fileId: String, destPath: String? = null): Result<DownloadedMedia> = call(
        "messages.downloadMedia",
        JSONObject().put("file_id", fileId).apply { destPath?.let { put("dest_path", it) } },
    ) {
        DownloadedMedia(
            fileId = it.optString("file_id", fileId),
            localPath = it.optString("local_path", ""),
            sizeBytes = it.optLong("size_bytes", 0L),
        )
    }

    suspend fun createPoll(
        chatId: Long,
        question: String,
        options: List<String>,
        isAnonymous: Boolean = true,
        multipleChoice: Boolean = false,
    ): Result<PollInfo> = call(
        "messages.createPoll",
        JSONObject()
            .put("chat_id", chatId)
            .put("question", question)
            .put("options", JSONArray(options))
            .put("is_anonymous", isAnonymous)
            .put("multiple_choice", multipleChoice),
    ) { KernelParsers.parsePoll(it.optJSONObject("poll") ?: it) }

    suspend fun votePoll(chatId: Long, messageId: Long, optionIds: List<Int>): Result<PollInfo> = call(
        "messages.votePoll",
        JSONObject()
            .put("chat_id", chatId)
            .put("message_id", messageId)
            .put("option_ids", JSONArray(optionIds)),
    ) { KernelParsers.parsePoll(it.optJSONObject("poll") ?: it) }

    suspend fun sendCallback(chatId: Long, messageId: Long, data: String): Result<CallbackAnswer> = call(
        "messages.sendCallback",
        JSONObject().put("chat_id", chatId).put("message_id", messageId).put("data", data),
    ) {
        CallbackAnswer(
            ok = it.optBoolean("ok", true),
            alertText = it.optNonBlank("alert_text"),
            url = it.optNonBlank("url"),
        )
    }

    suspend fun inlineQuery(botUsername: String, query: String, chatId: Long? = null): Result<List<InlineQueryItem>> =
        call(
            "messages.inlineQuery",
            JSONObject().put("bot_username", botUsername).put("query", query).apply {
                chatId?.let { put("chat_id", it) }
            },
        ) {
            it.optJSONArray("results").mapObjects { r ->
                InlineQueryItem(
                    id = r.optString("id", ""),
                    title = r.optString("title", ""),
                    description = r.optString("description", ""),
                    sendText = r.optString("send_text", r.optString("title", "")),
                )
            }
        }

    suspend fun listScheduled(chatId: Long): Result<List<ScheduledMessage>> = call(
        "messages.listScheduled",
        JSONObject().put("chat_id", chatId),
    ) {
        it.optJSONArray("scheduled").mapObjects { s ->
            ScheduledMessage(
                scheduledId = s.optLong("scheduled_id", s.optLong("id", 0L)),
                chatId = chatId,
                text = s.optString("text", ""),
                scheduledAtMs = s.optLong("scheduled_at_ms", 0L),
            )
        }
    }

    suspend fun sendScheduled(chatId: Long, scheduledId: Long): Result<Unit> =
        callUnit("messages.sendScheduled", JSONObject().put("chat_id", chatId).put("scheduled_id", scheduledId))

    suspend fun deleteScheduled(chatId: Long, scheduledId: Long): Result<Unit> =
        callUnit("messages.deleteScheduled", JSONObject().put("chat_id", chatId).put("scheduled_id", scheduledId))

    suspend fun listSideChats(chatId: Long): Result<List<SideChatThread>> = call(
        "messages.listSideChats",
        JSONObject().put("chat_id", chatId),
    ) {
        it.optJSONArray("threads").mapObjects { t ->
            SideChatThread(
                chatId = t.optLong("chat_id", chatId),
                threadId = t.optString("thread_id", ""),
                title = t.optString("title", "Side Chat"),
                sortOrder = t.optLong("sort_order", 0L),
                isActive = t.optBoolean("is_active", false),
                updatedAtMs = t.optLong("updated_at_ms", 0L),
            )
        }
    }

    suspend fun createSideChat(chatId: Long, title: String): Result<SideChatThread> = call(
        "messages.createSideChat",
        JSONObject().put("chat_id", chatId).put("title", title),
    ) {
        SideChatThread(
            chatId = it.optLong("chat_id", chatId),
            threadId = it.optString("thread_id", ""),
            title = it.optString("title", title),
            sortOrder = it.optLong("sort_order", 0L),
            isActive = it.optBoolean("is_active", true),
            updatedAtMs = it.optLong("updated_at_ms", System.currentTimeMillis()),
        )
    }

    suspend fun listSideChatMessages(chatId: Long, threadId: String): Result<List<SideChatMessage>> = call(
        "messages.listSideChatMessages",
        JSONObject().put("chat_id", chatId).put("thread_id", threadId),
    ) {
        it.optJSONArray("messages").mapObjects { m ->
            parseSideChatMessage(m, chatId, threadId, "")
        }
    }

    suspend fun deleteSideChat(chatId: Long, threadId: String): Result<Unit> = callUnit(
        "messages.deleteSideChat",
        JSONObject().put("chat_id", chatId).put("thread_id", threadId),
    )

    suspend fun sendSideChatMessage(
        chatId: Long,
        threadId: String,
        text: String,
    ): Result<Pair<SideChatMessage, SideChatMessage?>> = call(
        "messages.sendSideChatMessage",
        JSONObject().put("chat_id", chatId).put("thread_id", threadId).put("text", text),
    ) {
        val userMsg = parseSideChatMessage(it.optJSONObject("user_message") ?: it, chatId, threadId, text)
        val botReplyObj = it.optJSONObject("bot_reply")
        val botReply = botReplyObj?.let { b ->
            parseSideChatMessage(b, chatId, threadId, b.optString("text", ""))
        } ?: it.optNonBlank("reply_text")?.let { reply ->
            SideChatMessage(
                messageId = System.currentTimeMillis() + 1L,
                chatId = chatId,
                threadId = threadId,
                senderId = 0L,
                text = reply,
                isOutgoing = false,
                dateMs = System.currentTimeMillis(),
            )
        }
        Pair(userMsg, botReply)
    }

    suspend fun markChatRead(chatId: Long, maxId: Long? = null): Result<Unit> = callUnit(
        "chats.markRead",
        JSONObject().put("chat_id", chatId).apply { maxId?.let { put("max_id", it) } },
    )

    suspend fun forwardMessage(
        fromChatId: Long,
        toChatId: Long,
        messageId: Long,
    ): Result<SendMessageResult> = call(
        "messages.forward",
        JSONObject()
            .put("from_chat_id", fromChatId)
            .put("to_chat_id", toChatId)
            .put("message_id", messageId),
    ) {
        SendMessageResult(
            messageId = it.optLong("message_id", it.optLong("id", 0L)),
            chatId = it.optLong("chat_id", toChatId),
            pts = it.optLong("pts", 0L),
            dateMs = it.optLong("date_ms", System.currentTimeMillis()),
            senderId = it.optLong("sender_id", 0L),
            text = it.optString("text", ""),
            clientNonce = it.optLongOrNull("client_nonce"),
            duplicate = it.optBoolean("duplicate", false),
        )
    }

    private fun parseSideChatMessage(
        m: JSONObject,
        chatId: Long,
        threadId: String,
        fallbackText: String,
    ): SideChatMessage {
        val payload = m.optNonBlank("payload_json")?.let { raw -> runCatching { JSONObject(raw) }.getOrNull() }
        return SideChatMessage(
            messageId = m.optLongOrNull("msg_id")
                ?: payload?.optLongOrNull("message_id")
                ?: m.optLong("message_id", m.optLong("id", System.currentTimeMillis())),
            chatId = chatId,
            threadId = threadId,
            senderId = payload?.optLongOrNull("sender_id") ?: m.optLong("sender_id", 0L),
            text = payload?.optNonBlank("text") ?: m.optNonBlank("text") ?: fallbackText,
            isOutgoing = payload?.optBoolean("is_outgoing", true) ?: m.optBoolean("is_outgoing", true),
            dateMs = payload?.optLongOrNull("date_ms")
                ?: m.optLongOrNull("created_at_ms")
                ?: m.optLong("date_ms", System.currentTimeMillis()),
        )
    }

    // ========================================================================
    // 5. Bots (bots.*)
    // ========================================================================

    suspend fun listBots(): Result<List<BotSummary>> = call("bots.list") {
        val all = LinkedHashMap<Long, BotSummary>()
        it.optJSONArray("fabushi_bots").mapObjects(KernelParsers::parseBot).forEach { b -> all[b.botId] = b }
        it.optJSONArray("my_bots").mapObjects(KernelParsers::parseBot).forEach { b -> all.putIfAbsent(b.botId, b) }
        all.values.toList()
    }

    suspend fun createBot(
        username: String,
        displayName: String,
        description: String = "",
        preferredModel: String? = null,
    ): Result<BotSummary> = call(
        "bots.create",
        JSONObject()
            .put("username", username)
            .put("display_name", displayName)
            .put("description", description)
            .apply { preferredModel?.let { put("preferred_model", it) } },
    ) { KernelParsers.parseBot(it) }

    suspend fun createBotFromNl(prompt: String, avatarPath: String? = null): Result<BotSummary> = call(
        "bots.createFromNl",
        JSONObject().put("prompt", prompt).apply { avatarPath?.let { put("avatar_path", it) } },
    ) { KernelParsers.parseBot(it) }

    suspend fun patchBot(
        botId: Long,
        displayName: String? = null,
        description: String? = null,
        preferredModel: String? = null,
        thinkingLevel: String? = null,
    ): Result<BotSummary> = call(
        "bots.patch",
        JSONObject().put("bot_id", botId).apply {
            displayName?.let { put("display_name", it) }
            description?.let { put("description", it) }
            preferredModel?.let { put("preferred_model", it) }
            thinkingLevel?.let { put("thinking_level", it) }
        },
    ) { KernelParsers.parseBot(it) }

    suspend fun botProfile(botId: Long? = null, username: String? = null): Result<BotSummary> = call(
        "bots.profile",
        JSONObject().apply {
            botId?.let { put("bot_id", it) }
            username?.let { put("username", it) }
        },
    ) { KernelParsers.parseBot(it) }

    suspend fun setBotModel(botId: Long, preferredModel: String, thinkingLevel: String? = null): Result<BotSummary> =
        call(
            "bots.setBotModel",
            JSONObject().put("bot_id", botId).put("preferred_model", preferredModel).apply {
                thinkingLevel?.let { put("thinking_level", it) }
            },
        ) { KernelParsers.parseBot(it) }

    suspend fun listModels(): Result<List<ModelOption>> = call("bots.listModels") {
        val out = mutableListOf<ModelOption>()
        it.optJSONArray("hosted_models").mapObjects { m ->
            ModelOption(
                id = m.optString("id", m.optString("model_id", "")),
                label = m.optString("display_name", m.optString("label", m.optString("id", ""))),
                provider = m.optString("provider", "Fabushi"),
                isByok = false,
                contextWindow = m.optIntOrNull("context_window"),
            )
        }.filter { m -> m.id.isNotBlank() }.let(out::addAll)
        it.optJSONArray("byok_providers").mapObjects { p ->
            val pName = p.optNonBlank("display_name")
                ?: p.optNonBlank("slug")
                ?: p.optNonBlank("provider_id")
                ?: "BYOK"
            p.optJSONArray("models").toStringList().forEach { modelId ->
                out += ModelOption(id = modelId, label = modelId, provider = pName, isByok = true)
            }
        }
        out.distinctBy { it.id }
    }
}

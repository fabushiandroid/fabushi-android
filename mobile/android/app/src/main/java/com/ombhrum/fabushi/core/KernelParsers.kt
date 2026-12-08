package com.ombhrum.fabushi.core

import com.ombhrum.fabushi.model.*
import org.json.JSONArray
import org.json.JSONObject

/** Pure JSON-to-domain parsers matching Section 18 snake_case Desktop wire schemas 1:1. */
internal object KernelParsers {

    fun parseAuthStatus(o: JSONObject): AuthStatus = AuthStatus(
        authenticated = o.optBoolean("authenticated", false),
        serverUrl = o.optString("server_url", ""),
        userId = o.optLongOrNull("user_id"),
        username = o.optNonBlank("username"),
        deviceId = o.optString("device_id", ""),
        passcodeEnabled = o.optBoolean("passcode_enabled", false),
        wsStatus = WsConnectionStatus.fromWire(o.optString("ws_status")),
    )

    fun parseUserProfile(o: JSONObject): UserProfile = UserProfile(
        userId = o.optLong("user_id", o.optLong("id", 0L)),
        username = o.optString("username", ""),
        firstName = o.optString("first_name", ""),
        lastName = o.optString("last_name", ""),
        bio = o.optString("bio", ""),
        avatarUrl = o.optNonBlank("avatar_url"),
    )

    fun parseAuthSession(o: JSONObject): AuthSessionInfo = AuthSessionInfo(
        userId = o.optLong("user_id", 0L),
        username = o.optString("username", ""),
        sessionId = o.optString("session_id", ""),
        firstName = o.optString("first_name", ""),
    )

    fun parseAccountRecord(o: JSONObject): AccountRecord = AccountRecord(
        accountId = o.optString("account_id", o.optString("id", "")),
        userId = o.optLong("user_id", 0L),
        username = o.optString("username", ""),
        displayName = o.optString("display_name", o.optString("first_name", "")),
        serverUrl = o.optString("server_url", ""),
        isActive = o.optBoolean("is_active", false),
    )

    fun parseSessionRecord(o: JSONObject): SessionRecord = SessionRecord(
        sessionId = o.optString("session_id", o.optString("id", "")),
        deviceName = o.optString("device_name", o.optString("device_model", "Unknown device")),
        platform = o.optString("platform", ""),
        ipAddress = o.optString("ip_address", o.optString("ip", "")),
        createdAtMs = o.optLong("created_at_ms", o.optLong("created_at", 0L)),
        lastActiveMs = o.optLong("last_active_ms", o.optLong("last_active", 0L)),
        isCurrent = o.optBoolean("is_current", o.optBoolean("current", false)),
    )

    fun parseChatSummary(o: JSONObject): ChatSummary {
        val chatType = o.optInt("chat_type", 0)
        return ChatSummary(
            chatId = o.optLong("chat_id", o.optLong("id", 0L)),
            title = o.optString("title", "").ifBlank { o.optString("username", "Chat") },
            chatType = chatType,
            unreadCount = o.optInt("unread_count", 0),
            lastMessage = o.optString("last_message", ""),
            isGroup = o.optBoolean("is_group", chatType == 1),
            isChannel = o.optBoolean("is_channel", chatType == 2),
            isBot = o.optBoolean("is_bot", false),
            isPinned = o.optBoolean("is_pinned", o.optBoolean("pinned", false)),
            isMuted = o.optBoolean("is_muted", o.optBoolean("muted", false)),
            isArchived = o.optBoolean("is_archived", o.optBoolean("archived", false)),
            avatarColor = o.optLong("avatar_color", 0L),
            updatedAtMs = o.optLong("updated_at_ms", o.optLong("updated_at", 0L)),
            peerUserId = o.optLongOrNull("peer_user_id"),
            username = o.optNonBlank("username"),
            ttlSeconds = o.optInt("ttl_seconds", 0),
            draftText = o.optNonBlank("draft_text"),
            preferredModel = o.optNonBlank("preferred_model"),
        )
    }

    fun parseChatFolder(o: JSONObject): ChatFolder = ChatFolder(
        folderId = o.optLong("folder_id", o.optLong("id", 0L)),
        title = o.optString("title", ""),
        icon = o.optNonBlank("emoticon") ?: o.optString("icon", ""),
        includedChatIds = (o.optJSONArray("include_chats") ?: o.optJSONArray("included_chat_ids")).toLongList(),
        excludedChatIds = (o.optJSONArray("exclude_chats") ?: o.optJSONArray("excluded_chat_ids")).toLongList(),
    )

    fun parseChatMember(o: JSONObject): ChatMember = ChatMember(
        userId = o.optLong("user_id", 0L),
        role = o.optString("role", "member"),
        username = o.optNonBlank("username"),
        firstName = o.optString("first_name", ""),
        lastName = o.optString("last_name", ""),
        isBot = o.optBoolean("is_bot", false),
    )

    fun parseContact(o: JSONObject): ContactSummary = ContactSummary(
        userId = o.optLong("user_id", o.optLong("id", 0L)),
        username = o.optString("username", ""),
        firstName = o.optString("first_name", ""),
        lastName = o.optString("last_name", ""),
        isBot = o.optBoolean("is_bot", false),
        isOnline = o.optBoolean("is_online", false),
    )

    fun parsePoll(o: JSONObject): PollInfo = PollInfo(
        pollId = o.optLong("poll_id", o.optLong("id", 0L)),
        question = o.optString("question", ""),
        options = o.optJSONArray("options").mapObjectsIndexed { idx, opt ->
            PollOption(
                id = opt.optInt("option_id", opt.optInt("id", idx)),
                text = opt.optString("text", ""),
                voterCount = opt.optInt("vote_count", opt.optInt("voter_count", opt.optInt("votes", 0))),
                chosen = opt.optBoolean("is_chosen", opt.optBoolean("chosen", false)),
            )
        },
        totalVoters = o.optInt("total_voters", o.optInt("total_votes", 0)),
        isClosed = o.optBoolean("is_closed", o.optBoolean("closed", false)),
        isAnonymous = o.optBoolean("is_anonymous", true),
        multipleChoice = o.optBoolean("allows_multiple_answers", o.optBoolean("multiple_choice", false)),
        isQuiz = o.optBoolean("is_quiz", false),
    )

    fun parseReactions(arr: JSONArray?): List<MessageReaction> = arr.mapObjects { r ->
        MessageReaction(
            emoji = r.optString("emoji", ""),
            count = r.optInt("count", 1),
            chosen = r.optBoolean("chosen", false),
        )
    }.filter { it.emoji.isNotBlank() }

    fun parseInlineKeyboard(arr: JSONArray?): List<List<InlineButton>> {
        if (arr == null) return emptyList()
        val rows = mutableListOf<List<InlineButton>>()
        for (i in 0 until arr.length()) {
            val rowArr = arr.optJSONArray(i) ?: continue
            val buttons = rowArr.mapObjects { b ->
                InlineButton(
                    text = b.optString("text", ""),
                    callbackData = b.optNonBlank("callback_data") ?: b.optNonBlank("data"),
                    url = b.optNonBlank("url"),
                )
            }.filter { it.text.isNotBlank() }
            if (buttons.isNotEmpty()) rows += buttons
        }
        return rows
    }

    fun parseMessage(o: JSONObject, fallbackChatId: Long = 0L): MessageRecord {
        val content = o.optJSONObject("content")
        val replyInfo = o.optJSONObject("reply_to_info")
        val pollObj = o.optJSONObject("poll") ?: content?.optJSONObject("poll")
        val keyboard = o.optJSONArray("inline_keyboard")
            ?: o.optJSONObject("reply_markup")?.optJSONArray("inline_keyboard")
        return MessageRecord(
            messageId = o.optLong("message_id", o.optLong("id", 0L)),
            chatId = o.optLong("chat_id", fallbackChatId),
            senderId = o.optLong("sender_id", 0L),
            senderName = o.optString("sender_name", ""),
            text = o.optString("text", "").ifEmpty { content?.optString("text", "").orEmpty() },
            dateMs = o.optLong("date_ms", o.optLong("date", 0L)),
            isOutgoing = o.optBoolean("is_outgoing", false),
            isEdited = o.optBoolean("is_edited", o.optLong("edit_date", 0L) > 0L),
            isStreaming = o.optBoolean("is_streaming", false),
            replyToId = o.optLongOrNull("reply_to"),
            replySnippet = replyInfo?.optNonBlank("text") ?: o.optNonBlank("reply_snippet"),
            forwardFrom = o.optNonBlank("forward_from"),
            mediaType = o.optNonBlank("media_type") ?: content?.optNonBlank("type"),
            mediaFileId = o.optNonBlank("media_file_id") ?: content?.optNonBlank("file_id"),
            mediaUrl = o.optNonBlank("media_url") ?: content?.optNonBlank("url"),
            fileName = o.optNonBlank("file_name") ?: content?.optNonBlank("file_name"),
            voiceDurationSec = o.optIntOrNull("voice_duration_sec")
                ?: content?.optIntOrNull("duration_secs"),
            poll = pollObj?.let(::parsePoll),
            inlineKeyboard = parseInlineKeyboard(keyboard),
            reactions = parseReactions(o.optJSONArray("reactions")),
            clientNonce = o.optLongOrNull("client_nonce"),
            sendState = MessageSendState.SENT,
        )
    }

    fun parseBot(o: JSONObject): BotSummary = BotSummary(
        botId = o.optLong("bot_user_id", o.optLong("bot_id", o.optLong("user_id", o.optLong("id", 0L)))),
        username = o.optString("username", ""),
        displayName = o.optString("display_name", o.optString("title", o.optString("username", "Bot"))),
        description = o.optString("description", o.optString("ai_persona", "")),
        preferredModel = o.optNonBlank("preferred_model"),
        thinkingLevel = o.optString("thinking_level", "medium"),
        approvalMode = o.optString("approval_mode", "ask"),
        isOfficial = o.optBoolean("is_official", false),
        ownerUserId = o.optLongOrNull("owner_user_id"),
        miniAppUrl = o.optNonBlank("mini_app_url") ?: o.optNonBlank("web_app_url"),
    )

    fun parseWorkflow(o: JSONObject): WorkflowSummary {
        val schedObj = o.optJSONObject("schedule")
        val expr = schedObj?.optNonBlank("expression")
            ?: o.optNonBlank("schedule_expression")
            ?: o.optNonBlank("schedule")
            ?: ""
        val tz = schedObj?.optNonBlank("timezone") ?: o.optNonBlank("timezone")
        return WorkflowSummary(
            workflowId = o.optString("workflow_id", o.optString("id", "")),
            name = o.optString("name", "Untitled Task"),
            description = o.optString("description", ""),
            ownerBotId = o.optNonBlank("owner_bot_id"),
            enabled = o.optBoolean("enabled", true),
            executionMode = o.optString("execution_mode", o.optString("mode", "script")),
            scheduleExpression = expr,
            timezone = tz,
            misfirePolicy = o.optString("misfire_policy", "run_once_on_wake"),
            nextRunAtMs = o.optLongOrNull("next_run_at_ms"),
            nextRunFormatted = o.optNonBlank("next_run_formatted"),
            lastRunId = o.optNonBlank("last_run_id"),
            lastRunStatus = o.optNonBlank("last_run_status"),
            lastRunAtMs = o.optLongOrNull("last_run_at_ms"),
        )
    }

    fun parseWorkflowRun(o: JSONObject): WorkflowRunRecord = WorkflowRunRecord(
        runId = o.optString("run_id", o.optString("id", "")),
        workflowId = o.optString("workflow_id", ""),
        status = o.optString("status", "unknown"),
        dryRun = o.optBoolean("dry_run", false),
        triggerSource = o.optString("trigger_source", "manual"),
        llmTokensUsed = o.optLong("llm_tokens_used", 0L),
        stepsExecuted = o.optInt("steps_executed", 0),
        startedAtMs = o.optLong("started_at_ms", 0L),
        finishedAtMs = o.optLongOrNull("finished_at_ms"),
        durationMs = o.optLong("duration_ms", 0L),
        pendingApprovalReason = o.optNonBlank("pending_approval_reason")
            ?: o.optJSONObject("pending_takeover")?.optNonBlank("reason"),
        error = o.optNonBlank("error"),
        outputSummary = o.optNonBlank("output_summary") ?: o.optJSONObject("step_outputs")?.toString(),
    )

    fun parseCronJob(o: JSONObject): CronJobSummary = CronJobSummary(
        jobId = o.optString("job_id", o.optString("id", "")),
        name = o.optString("name", ""),
        schedule = o.optString("schedule", ""),
        prompt = o.optString("prompt", ""),
        chatId = o.optLongOrNull("chat_id"),
        botId = o.optLongOrNull("bot_id"),
        enabled = o.optBoolean("enabled", true),
        lastRunMs = o.optLongOrNull("last_run_ms"),
        nextRunMs = o.optLongOrNull("next_run_ms"),
        lastStatus = o.optNonBlank("last_status"),
    )

    fun parseComputerNode(o: JSONObject): ComputerNodeRecord = ComputerNodeRecord(
        nodeId = o.optString("node_id", o.optString("id", "")),
        displayName = o.optString("display_name", "Device"),
        kind = o.optString("kind", "local_device"),
        osName = o.optString("os_name", ""),
        resolution = o.optString("resolution", ""),
        online = o.optBoolean("online", false),
        isCurrentDevice = o.optBoolean("is_current_device", false),
        deviceId = o.optNonBlank("device_id"),
        runPolicy = PhoneRunPolicy.fromWire(o.optString("run_policy")),
        boundBotIds = o.optJSONArray("bound_bot_ids").toLongList(),
        lastSeenMs = o.optLong("last_seen_ms", 0L),
    )

    fun parsePendingPhoneCommand(o: JSONObject): PendingPhoneCommand {
        val opObj = o.optJSONObject("operation") ?: JSONObject()
        return PendingPhoneCommand(
            commandId = o.optString("command_id", ""),
            nodeId = o.optString("node_id", ""),
            targetDeviceId = o.optString("target_device_id", ""),
            callerBotId = o.optLongOrNull("caller_bot_id"),
            callerLabel = o.optString("caller_label", "Fabushi Bot"),
            requiresUserApproval = o.optBoolean("requires_user_approval", true),
            approved = o.optBoolean("approved", false),
            operationJson = opObj,
            summary = opObj.optString("op", "action"),
            createdAtMs = o.optLong("created_at_ms", 0L),
        )
    }

    fun parsePreferences(o: JSONObject): AppPreferences {
        val proxyObj = o.optJSONObject("proxy")
        val proxy = proxyObj?.let {
            ProxyConfig(
                type = it.optString("type", it.optString("proxy_type", "direct")),
                host = it.optString("host", ""),
                port = it.optInt("port", 0),
                username = it.optNonBlank("username"),
                password = it.optNonBlank("password"),
            )
        }
        return AppPreferences(
            themeMode = o.optString("theme_mode", "system"),
            language = o.optString("language", "zh-CN"),
            notificationsEnabled = o.optBoolean("notifications_enabled", true),
            phoneControlEnabled = o.optBoolean("phone_control_enabled", false),
            phoneControlPolicy = PhoneRunPolicy.fromWire(o.optString("phone_control_policy")),
            proxy = proxy,
        )
    }

    fun parseHostEvent(o: JSONObject): HostEvent? = when (o.optString("type")) {
        "ws_status" -> HostEvent.WsStatus(
            status = WsConnectionStatus.fromWire(o.optString("status")),
            detail = o.optNonBlank("detail"),
        )
        "message_new" -> o.optJSONObject("message")?.let { msg ->
            val chatId = o.optLong("chat_id", msg.optLong("chat_id", 0L))
            HostEvent.MessageNew(chatId, o.optLong("pts", 0L), parseMessage(msg, chatId))
        }
        "message_edit" -> o.optJSONObject("message")?.let { msg ->
            val chatId = o.optLong("chat_id", msg.optLong("chat_id", 0L))
            HostEvent.MessageEdit(chatId, o.optLong("pts", 0L), parseMessage(msg, chatId))
        }
        "message_delete" -> HostEvent.MessageDelete(
            chatId = o.optLong("chat_id", 0L),
            pts = o.optLong("pts", 0L),
            messageIds = o.optJSONArray("message_ids").toLongList(),
        )
        "typing" -> HostEvent.Typing(
            chatId = o.optLong("chat_id", 0L),
            userId = o.optLong("user_id", 0L),
            action = o.optString("action", "typing"),
        )
        "read_history" -> HostEvent.ReadHistory(
            chatId = o.optLong("chat_id", 0L),
            maxId = o.optLong("max_id", 0L),
            outbox = o.optBoolean("outbox", false),
        )
        "reaction_updated" -> HostEvent.ReactionUpdated(
            chatId = o.optLong("chat_id", 0L),
            messageId = o.optLong("message_id", 0L),
            reactions = parseReactions(o.optJSONArray("reactions")),
        )
        "pinned_changed" -> HostEvent.PinnedChanged(
            chatId = o.optLong("chat_id", 0L),
            pinnedIds = o.optJSONArray("pinned_ids").toLongList(),
        )
        "poll_updated" -> o.optJSONObject("poll")?.let { p ->
            HostEvent.PollUpdated(o.optLong("chat_id", 0L), o.optLong("message_id", 0L), parsePoll(p))
        }
        "draft_updated" -> HostEvent.DraftUpdated(
            chatId = o.optLong("chat_id", 0L),
            topicId = o.optLongOrNull("topic_id"),
            draftText = o.optJSONObject("draft")?.optNonBlank("text") ?: o.optNonBlank("text"),
        )
        "pts_gap" -> HostEvent.PtsGap(
            chatId = o.optLong("chat_id", 0L),
            localPts = o.optLong("local_pts", 0L),
            remotePts = o.optLong("remote_pts", 0L),
        )
        "computer_command_dispatched" -> o.optJSONObject("command")?.let { cmd ->
            HostEvent.ComputerCommandDispatched(parsePendingPhoneCommand(cmd))
        }
        "computer_command_cancelled" -> HostEvent.ComputerCommandCancelled(
            commandId = o.optString("command_id", ""),
            computerId = o.optString("computer_id", ""),
        )
        "ws_ack" -> HostEvent.WsAck(
            clientNonce = o.optLong("client_nonce", 0L),
            messageId = o.optLong("message_id", 0L),
            pts = o.optLong("pts", 0L),
        )
        "ws_error" -> HostEvent.WsError(
            code = o.optInt("code", 0),
            message = o.optString("message", ""),
        )
        else -> null
    }
}

internal fun JSONObject.optNonBlank(key: String): String? =
    if (has(key) && !isNull(key)) optString(key, "").takeIf { it.isNotBlank() } else null

internal fun JSONObject.optLongOrNull(key: String): Long? =
    if (has(key) && !isNull(key)) optLong(key) else null

internal fun JSONObject.optIntOrNull(key: String): Int? =
    if (has(key) && !isNull(key)) optInt(key) else null

internal inline fun <T> JSONArray?.mapObjects(transform: (JSONObject) -> T): List<T> {
    if (this == null) return emptyList()
    val out = ArrayList<T>(length())
    for (i in 0 until length()) {
        optJSONObject(i)?.let { out += transform(it) }
    }
    return out
}

internal inline fun <T> JSONArray?.mapObjectsIndexed(transform: (Int, JSONObject) -> T): List<T> {
    if (this == null) return emptyList()
    val out = ArrayList<T>(length())
    for (i in 0 until length()) {
        optJSONObject(i)?.let { out += transform(i, it) }
    }
    return out
}

internal fun JSONArray?.toLongList(): List<Long> {
    if (this == null) return emptyList()
    val out = ArrayList<Long>(length())
    for (i in 0 until length()) out += optLong(i)
    return out
}

internal fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    val out = ArrayList<String>(length())
    for (i in 0 until length()) optString(i).takeIf { it.isNotBlank() }?.let { out += it }
    return out
}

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
        val rawUsername = o.optNonBlank("peer_username") ?: o.optNonBlank("username")
        val menuType = o.optNonBlank("menu_button_type")
        val menuText = o.optNonBlank("menu_button_text")
        val menuUrl = o.optNonBlank("menu_button_url")
        val shortName = o.optNonBlank("bot_short_name")
        val mainAppUri = o.optNonBlank("main_app_uri")
        val linkedFapp = o.optNonBlank("linked_fapp_app_id")
        val hasMiniApp = o.optBoolean("has_mini_app", false) ||
            !menuUrl.isNullOrBlank() ||
            !shortName.isNullOrBlank() ||
            !mainAppUri.isNullOrBlank() ||
            !linkedFapp.isNullOrBlank()
        return ChatSummary(
            chatId = o.optLong("chat_id", o.optLong("id", 0L)),
            title = o.optString("title", "").ifBlank { rawUsername ?: "Chat" },
            chatType = chatType,
            unreadCount = o.optInt("unread_count", 0),
            lastMessage = o.optString("last_message", ""),
            isGroup = o.optBoolean("is_group", chatType == 1),
            isChannel = o.optBoolean("is_channel", chatType == 2),
            isBot = o.optBoolean("is_bot", chatType == 4) || chatType == 4,
            isPinned = o.optBoolean("is_pinned", o.optBoolean("pinned", false)),
            isMuted = o.optBoolean("is_muted", o.optBoolean("muted", false)),
            isArchived = o.optBoolean("is_archived", o.optBoolean("archived", false)),
            avatarColor = o.optLong("avatar_color", 0L),
            updatedAtMs = o.optLong("updated_at_ms", o.optLong("updated_at", 0L)),
            peerUserId = o.optLongOrNull("peer_user_id"),
            username = rawUsername,
            ttlSeconds = o.optInt("ttl_seconds", 0),
            draftText = o.optNonBlank("draft_text"),
            preferredModel = o.optNonBlank("preferred_model"),
            hasMiniApp = hasMiniApp,
            menuButtonType = menuType,
            menuButtonText = menuText,
            menuButtonUrl = menuUrl,
            botShortName = shortName,
            mainAppUri = mainAppUri,
            linkedFappAppId = linkedFapp,
            peerAvatarShape = o.optNonBlank("peer_avatar_shape"),
            peerAvatarColor = o.optNonBlank("peer_avatar_color"),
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
            chosen = r.optBoolean("chosen", r.optBoolean("is_chosen_by_me", false)),
        )
    }.filter { it.emoji.isNotBlank() }

    fun parseInlineKeyboard(arr: JSONArray?): List<List<InlineButton>> {
        if (arr == null) return emptyList()
        val rows = mutableListOf<List<InlineButton>>()
        for (i in 0 until arr.length()) {
            val rowArr = arr.optJSONArray(i) ?: continue
            val buttons = rowArr.mapObjects { b ->
                val webAppObj = b.optJSONObject("web_app")
                val webAppUrl = webAppObj?.optNonBlank("url")
                    ?: b.optNonBlank("web_app_url")
                    ?: b.optNonBlank("web_app")
                val copyObj = b.optJSONObject("copy_text")
                val copyText = copyObj?.optNonBlank("text") ?: b.optNonBlank("copy_text")
                InlineButton(
                    text = b.optString("text", ""),
                    callbackData = b.optNonBlank("callback_data") ?: b.optNonBlank("data"),
                    url = b.optNonBlank("url"),
                    webAppUrl = webAppUrl,
                    switchInlineQuery = b.optNonBlank("switch_inline_query")
                        ?: b.optNonBlank("switch_inline_query_current_chat"),
                    copyText = copyText,
                )
            }.filter { it.text.isNotBlank() }
            if (buttons.isNotEmpty()) rows += buttons
        }
        return rows
    }

    fun parseReplyKeyboard(replyMarkup: JSONObject?): List<List<String>> {
        if (replyMarkup == null) return emptyList()
        val dataObj = replyMarkup.optJSONObject("data")
            ?: replyMarkup.optJSONObject("ReplyKeyboard")
            ?: replyMarkup.optJSONObject("reply_keyboard")
        val kbArr = replyMarkup.optJSONArray("keyboard")
            ?: dataObj?.optJSONArray("keyboard")
            ?: return emptyList()
        val rows = mutableListOf<List<String>>()
        for (i in 0 until kbArr.length()) {
            val rowArr = kbArr.optJSONArray(i) ?: continue
            val labels = mutableListOf<String>()
            for (j in 0 until rowArr.length()) {
                val obj = rowArr.optJSONObject(j)
                val label = obj?.optNonBlank("text") ?: rowArr.optString(j, "").takeIf { it.isNotBlank() }
                if (label != null) labels += label
            }
            if (labels.isNotEmpty()) rows += labels
        }
        return rows
    }

    fun parseMessage(o: JSONObject, fallbackChatId: Long = 0L): MessageRecord {
        val content = o.optJSONObject("content")
        val replyInfo = o.optJSONObject("reply_to_info")
        val pollObj = o.optJSONObject("poll") ?: content?.optJSONObject("poll")
        val replyMarkup = o.optJSONObject("reply_markup")
        val keyboard = o.optJSONArray("inline_keyboard")
            ?: replyMarkup?.optJSONArray("inline_keyboard")
            ?: replyMarkup?.optJSONObject("data")?.optJSONArray("inline_keyboard")
            ?: replyMarkup?.optJSONObject("InlineKeyboard")?.optJSONArray("inline_keyboard")
            ?: replyMarkup?.optJSONObject("inline_keyboard")?.optJSONArray("inline_keyboard")
        return MessageRecord(
            messageId = o.optLong("message_id", o.optLong("id", 0L)),
            chatId = o.optLong("chat_id", fallbackChatId),
            senderId = o.optLong("sender_id", 0L),
            senderName = o.optString("sender_name", ""),
            text = o.optString("text", "").ifEmpty { content?.optString("text", "").orEmpty() },
            dateMs = o.optLong("date_ms", o.optLong("date", 0L)),
            isOutgoing = o.optBoolean("is_outgoing", false),
            isEdited = o.optBoolean(
                "is_edited",
                o.optLong("edit_date_ms", o.optLong("edit_date", 0L)) > 0L,
            ),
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
            replyKeyboard = parseReplyKeyboard(replyMarkup),
            reactions = parseReactions(o.optJSONArray("reactions")),
            clientNonce = o.optLongOrNull("client_nonce"),
            sendState = MessageSendState.SENT,
        )
    }

    fun parseBot(o: JSONObject): BotSummary {
        // Support flat FabushiBotDto and nested BotPublicProfileDto (`{ bot|profile, main_app, apps, existing_chat_id }`)
        val botObj = o.optJSONObject("bot") ?: o.optJSONObject("profile") ?: o
        val mainAppObj = o.optJSONObject("main_app") ?: botObj.optJSONObject("main_app")
        val menuBtnObj = botObj.optJSONObject("menu_button") ?: o.optJSONObject("menu_button")
        val boundApps = (o.optJSONArray("apps") ?: botObj.optJSONArray("apps")).mapObjects { app ->
            BotBoundApp(
                shortName = app.optString("short_name", ""),
                title = app.optString("title", app.optString("name", "")),
                url = app.optNonBlank("url") ?: app.optNonBlank("web_app_url"),
                isMain = app.optBoolean("is_main", false),
            )
        }
        val commands = (botObj.optJSONArray("commands") ?: o.optJSONArray("commands")).mapObjects { cmd ->
            val raw = cmd.optString("command", "").trim()
            BotCommandItem(
                command = if (raw.startsWith("/")) raw else "/$raw",
                description = cmd.optString("description", ""),
            )
        }.filter { it.command.length > 1 }
        val mainAppShort = botObj.optNonBlank("main_app_short_name")
            ?: mainAppObj?.optNonBlank("short_name")
            ?: boundApps.firstOrNull { it.isMain }?.shortName
            ?: boundApps.firstOrNull()?.shortName
        val menuType = botObj.optNonBlank("menu_button_type") ?: menuBtnObj?.optNonBlank("type")
        val menuText = botObj.optNonBlank("menu_button_text") ?: menuBtnObj?.optNonBlank("text")
        val menuUrl = botObj.optNonBlank("menu_button_url")
            ?: menuBtnObj?.optNonBlank("url")
            ?: menuBtnObj?.optJSONObject("web_app")?.optNonBlank("url")
        val miniAppUrl = botObj.optNonBlank("mini_app_url")
            ?: botObj.optNonBlank("web_app_url")
            ?: mainAppObj?.optNonBlank("url")
            ?: menuUrl
            ?: boundApps.firstOrNull { !it.url.isNullOrBlank() }?.url
        val hasMainApp = botObj.optBoolean("has_main_app", false) ||
            mainAppObj != null ||
            !mainAppShort.isNullOrBlank() ||
            !menuUrl.isNullOrBlank()
        val username = botObj.optString("username", "")
        val linkedFapp = botObj.optNonBlank("linked_fapp_app_id")
            ?: o.optNonBlank("linked_fapp_app_id")
            ?: if (username.equals("fabushi_bot", ignoreCase = true) ||
                username.equals("global_dharma_bot", ignoreCase = true)
            ) {
                "com.fabushi.global-dharma"
            } else {
                null
            }
        return BotSummary(
            botId = botObj.optLong("bot_user_id", botObj.optLong("bot_id", botObj.optLong("user_id", botObj.optLong("id", 0L)))),
            username = username,
            displayName = botObj.optString("display_name", botObj.optString("title", username.ifBlank { "Bot" })),
            description = botObj.optString("description", botObj.optString("ai_persona", "")),
            preferredModel = botObj.optNonBlank("preferred_model"),
            thinkingLevel = botObj.optString("thinking_level", "medium"),
            approvalMode = botObj.optString("approval_mode", "ask"),
            isOfficial = botObj.optBoolean("is_official", false),
            ownerUserId = botObj.optLongOrNull("owner_user_id"),
            miniAppUrl = miniAppUrl,
            agentId = botObj.optNonBlank("agent_id"),
            companionChatId = botObj.optLongOrNull("companion_chat_id") ?: o.optLongOrNull("existing_chat_id"),
            menuButtonType = menuType,
            menuButtonText = menuText,
            menuButtonUrl = menuUrl,
            hasMainApp = hasMainApp,
            mainAppShortName = mainAppShort,
            commands = commands,
            boundApps = boundApps,
            linkedFappAppId = linkedFapp,
        )
    }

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
            keepAwakeWhenLocked = o.optBoolean("keep_awake_when_locked", true),
            proxy = proxy,
        )
    }

    fun parseInstalledPlugin(o: JSONObject): InstalledPlugin {
        val slash = o.optJSONArray("slash_commands").mapObjects { sc ->
            val raw = sc.optString("command", "").trim()
            BotCommandItem(
                command = if (raw.startsWith("/")) raw else "/$raw",
                description = sc.optString("description", ""),
                appId = sc.optNonBlank("app_id") ?: o.optNonBlank("app_id"),
            )
        }.filter { it.command.length > 1 }
        val aiTools = o.optJSONArray("ai_tools").mapObjects { it.optString("name", "") }.filter { it.isNotBlank() }
        val appId = o.optString("app_id", o.optString("id", ""))
        val interactive = o.optJSONObject("interactive")
        val tour = interactive?.optJSONObject("tour")
        val sourcePolicy = o.optJSONObject("source_policy")
        val monetization = o.optJSONObject("monetization")
        val monetModel = monetization?.optNonBlank("model")?.lowercase().orEmpty()
        val caps = o.optJSONArray("granted_capabilities").toStringList()
            .ifEmpty { o.optJSONArray("capabilities").toStringList() }
        return InstalledPlugin(
            appId = appId,
            slug = o.optString("slug", appId),
            name = o.optString("name", appId),
            version = o.optString("version", "1.0.0"),
            previousVersion = o.optNonBlank("previous_version"),
            description = o.optString("description", ""),
            category = o.optString("category", "utilities"),
            trustTier = o.optString("trust_tier", "community"),
            distributionKind = o.optString("distribution_kind", "fapp"),
            status = o.optString("status", "active"),
            enabled = o.optBoolean("enabled", true),
            hasRollback = o.optBoolean("has_rollback", false),
            hasUi = o.optBoolean("has_ui", true),
            swipeFeedEligible = o.optBoolean("swipe_feed_eligible", false),
            tourSupported = o.optBoolean("tour_supported", tour?.optBoolean("supported", false) ?: false),
            autoPlayTour = o.optBoolean("auto_play_tour", tour?.optBoolean("auto_play_on_feed", false) ?: false),
            controlsHint = o.optNonBlank("controls_hint") ?: interactive?.optNonBlank("controls_hint"),
            capabilities = caps,
            slashCommands = slash,
            aiToolNames = aiTools,
            sourceProtected = o.optBoolean(
                "source_protected",
                sourcePolicy?.optString("visibility", "open")?.equals("open", ignoreCase = true) == false,
            ),
            paid = o.optBoolean("paid", monetModel.isNotBlank() && monetModel != "free"),
            priceSummary = o.optNonBlank("price_summary") ?: monetization?.optNonBlank("price_summary"),
            companionBotUsername = o.optNonBlank("companion_bot_username"),
            isFlagship = o.optBoolean("is_flagship", appId == "com.fabushi.global-dharma"),
            crashCount = o.optInt("crash_count", 0),
            quarantineReason = o.optNonBlank("quarantine_reason"),
            hostedLaunchUrl = o.optNonBlank("hosted_launch_url") ?: o.optNonBlank("launch_url"),
            bridgeMode = o.optString("bridge_mode", "fabushi_host_v1"),
        )
    }

    fun parseHostedAppAsPlugin(o: JSONObject): InstalledPlugin {
        val appId = o.optString("app_id", o.optString("id", ""))
        val hosted = o.optJSONObject("hosted_web")
        return InstalledPlugin(
            appId = appId,
            slug = o.optString("slug", appId),
            name = o.optString("name", appId),
            version = o.optString("version", "1.0.0"),
            description = o.optString("description", ""),
            category = o.optString("category", "games"),
            trustTier = o.optString("trust_tier", "community"),
            distributionKind = "hostedUrl",
            status = if (o.optBoolean("enabled", true)) "active" else "disabled",
            enabled = o.optBoolean("enabled", true),
            hasUi = true,
            swipeFeedEligible = true,
            hostedLaunchUrl = hosted?.optNonBlank("launch_url") ?: o.optNonBlank("launch_url"),
            bridgeMode = hosted?.optNonBlank("bridge_mode") ?: "none",
        )
    }

    fun parsePluginCatalogItem(o: JSONObject): PluginCatalogItem {
        val appId = o.optNonBlank("app_id") ?: o.optString("id", "")
        val hosted = o.optJSONObject("hosted_web")
        val interactive = o.optJSONObject("interactive")
        val tour = interactive?.optJSONObject("tour")
        val sourcePolicy = o.optJSONObject("source_policy")
        val monetization = o.optJSONObject("monetization")
        val monetModel = monetization?.optNonBlank("model")?.lowercase().orEmpty()
        return PluginCatalogItem(
            appId = appId,
            slug = o.optString("slug", appId),
            name = o.optString("name", appId),
            version = o.optString("version", "1.0.0"),
            description = o.optString("description", ""),
            category = o.optString("category", "utilities"),
            trustTier = o.optString("trust_tier", "community"),
            distributionKind = o.optString("distribution_kind", "fapp"),
            installCount = o.optLong("install_count", 0L),
            isInstalled = o.optBoolean("is_installed", false),
            installedVersion = o.optNonBlank("installed_version"),
            hasUi = o.optBoolean("has_ui", true),
            swipeFeedEligible = o.optBoolean("swipe_feed_eligible", false),
            tourSupported = tour?.optBoolean("supported", false) ?: false,
            autoPlayTour = tour?.optBoolean("auto_play_on_feed", false) ?: false,
            controlsHint = interactive?.optNonBlank("controls_hint"),
            hostedLaunchUrl = hosted?.optNonBlank("launch_url") ?: o.optNonBlank("hosted_launch_url"),
            coverUrl = o.optNonBlank("cover_url"),
            publisherName = o.optNonBlank("publisher_display_name") ?: o.optNonBlank("publisher_username"),
            domainVerified = o.optBoolean("domain_verified", false),
            sourceProtected = sourcePolicy?.optString("visibility", "open")?.equals("open", ignoreCase = true) == false,
            paid = monetModel.isNotBlank() && monetModel != "free",
            priceSummary = monetization?.optNonBlank("price_summary"),
        )
    }

    fun parsePluginArchivePreview(o: JSONObject): PluginArchivePreview {
        val manifest = o.optJSONObject("manifest")
        val diff = o.optJSONObject("permissionDiff") ?: o.optJSONObject("permission_diff")
        val added = buildList {
            diff?.optJSONArray("addedRequired").toStringList().forEach(::add)
            diff?.optJSONArray("added_required").toStringList().forEach(::add)
            diff?.optJSONArray("addedOptional").toStringList().forEach(::add)
            diff?.optJSONArray("added_optional").toStringList().forEach(::add)
            diff?.optJSONArray("added").toStringList().forEach(::add)
            diff?.optJSONArray("newly_requested").toStringList().forEach(::add)
            o.optJSONArray("addedCapabilities").toStringList().forEach(::add)
            o.optJSONArray("added_capabilities").toStringList().forEach(::add)
        }.distinct()
        val removed = buildList {
            diff?.optJSONArray("removedCapabilities").toStringList().forEach(::add)
            diff?.optJSONArray("removed_capabilities").toStringList().forEach(::add)
            diff?.optJSONArray("removed").toStringList().forEach(::add)
            o.optJSONArray("removed_capabilities").toStringList().forEach(::add)
        }.distinct()
        val requested = buildList {
            o.optJSONArray("requiredCapabilities").toStringList().forEach(::add)
            o.optJSONArray("required_capabilities").toStringList().forEach(::add)
            o.optJSONArray("optionalCapabilities").toStringList().forEach(::add)
            o.optJSONArray("optional_capabilities").toStringList().forEach(::add)
            o.optJSONArray("requested_capabilities").toStringList().forEach(::add)
            manifest?.optJSONArray("capabilities").toStringList().forEach(::add)
        }.distinct()
        val prevVer = o.optNonBlank("alreadyInstalledVersion")
            ?: o.optNonBlank("already_installed_version")
            ?: o.optNonBlank("previous_version")
            ?: o.optNonBlank("existing_version")
        val requiresApproval = diff?.optBoolean("requiresUserApproval", false)
            ?: diff?.optBoolean("requires_user_approval", false)
            ?: o.optBoolean("requires_permission_approval", added.isNotEmpty())
        val hasWebUi = o.optBoolean("hasWebUi", o.optBoolean("has_web_ui", true))
        val hasSchema = o.optBoolean("hasUiSchema", o.optBoolean("has_ui_schema", false))
        return PluginArchivePreview(
            appId = o.optNonBlank("appId") ?: o.optNonBlank("app_id") ?: manifest?.optString("id", "").orEmpty(),
            slug = o.optNonBlank("slug") ?: manifest?.optString("slug", "").orEmpty(),
            name = o.optNonBlank("name") ?: manifest?.optString("name", "Plugin").orEmpty(),
            version = o.optNonBlank("version") ?: manifest?.optString("version", "1.0.0").orEmpty(),
            description = o.optNonBlank("description") ?: manifest?.optString("description", "").orEmpty(),
            packageKind = o.optNonBlank("packageKind") ?: o.optString("package_kind", "fapp"),
            sourceFormat = o.optNonBlank("sourceFormat") ?: o.optString("source_format", "zip"),
            trustTier = o.optNonBlank("trustTier") ?: o.optNonBlank("trust_tier") ?: manifest?.optString("trust_tier", "community").orEmpty(),
            isUpgrade = o.optBoolean("is_upgrade", !prevVer.isNullOrBlank()),
            previousVersion = prevVer,
            requiresPermissionApproval = requiresApproval,
            requestedCapabilities = requested,
            addedCapabilities = added,
            removedCapabilities = removed,
            warnings = o.optJSONArray("warnings").toStringList(),
            skillsCount = o.optJSONArray("skills")?.length() ?: o.optInt("skills_count", 0),
            mcpCount = o.optJSONArray("mcpServers")?.length() ?: o.optJSONArray("mcp_servers")?.length() ?: o.optInt("mcp_servers_count", 0),
            automationsCount = o.optJSONArray("discoveredAutomations")?.length() ?: o.optJSONArray("discovered_automations")?.length() ?: o.optInt("automations_count", 0),
            hasUi = o.optBoolean("has_ui", hasWebUi || hasSchema),
        )
    }

    fun parsePluginLaunchInfo(o: JSONObject): PluginLaunchInfo {
        val interactive = o.optJSONObject("interactive")
        val tour = interactive?.optJSONObject("tour")
        val l1Json = o.optJSONObject("l1_schema")?.toString()
            ?: o.optJSONObject("ui_schema")?.toString()
            ?: o.optNonBlank("ui_schema_json")
        return PluginLaunchInfo(
            appId = o.optString("app_id", ""),
            name = o.optString("name", o.optString("app_id", "App")),
            version = o.optString("version", "1.0.0"),
            distributionKind = o.optString("distribution_kind", "fapp"),
            launchUrl = o.optNonBlank("launch_url"),
            baseOrigin = o.optNonBlank("base_origin"),
            bridgeMode = o.optString("bridge_mode", "fabushi_host_v1"),
            hasUi = o.optBoolean("has_ui", o.optBoolean("has_web_ui", true) || l1Json != null),
            uiSchemaJson = l1Json,
            controlsHint = o.optNonBlank("controls_hint") ?: interactive?.optNonBlank("controls_hint"),
            tourSupported = o.optBoolean("tour_supported", tour?.optBoolean("supported", false) ?: false),
            autoPlayTour = o.optBoolean("auto_play_tour", tour?.optBoolean("auto_play_on_feed", false) ?: false),
            sourceProtected = o.optBoolean("source_protected", false),
            companionBotUsername = o.optNonBlank("companion_bot_username"),
            webMcpBridgeJs = o.optNonBlank("webmcp_bridge_js"),
        )
    }

    fun parseMiniAppLaunchResult(o: JSONObject): MiniAppLaunchResult = MiniAppLaunchResult(
        launchMode = o.optString("launch_mode", "web_view"),
        webAppUrl = o.optNonBlank("web_app_url") ?: o.optNonBlank("launch_url"),
        appTitle = o.optString("app_title", o.optString("title", "应用")),
        botUsername = o.optString("bot_username", ""),
        shortName = o.optString("short_name", ""),
        appId = o.optNonBlank("app_id"),
        chatId = o.optLongOrNull("chat_id"),
        initData = o.optString("init_data", ""),
        uiSchemaJson = o.optJSONObject("ui_schema")?.toString() ?: o.optNonBlank("ui_schema_json"),
        offlineFallback = o.optBoolean("offline_fallback", false),
        fallbackReason = o.optNonBlank("fallback_reason"),
        webMcpBridgeJs = o.optNonBlank("webmcp_bridge_js"),
    )

    fun parseSwipeFeedItem(o: JSONObject): SwipeFeedItem = SwipeFeedItem(
        id = o.optString("id", ""),
        sourceKind = o.optString("source_kind", "installed_plugin"),
        appId = o.optNonBlank("app_id"),
        sceneId = o.optNonBlank("scene_id"),
        slug = o.optString("slug", ""),
        title = o.optString("title", "场景"),
        description = o.optString("description", ""),
        version = o.optString("version", ""),
        category = o.optString("category", "scene3d"),
        distributionKind = o.optString("distribution_kind", "fapp"),
        installed = o.optBoolean("installed", false),
        launchUrl = o.optNonBlank("launch_url"),
        tourSupported = o.optBoolean("tour_supported", false),
        autoPlayTour = o.optBoolean("auto_play_tour", false),
        controlsHint = o.optNonBlank("controls_hint"),
        coverUrl = o.optNonBlank("cover_url"),
        likeCount = o.optLong("like_count", 0L),
        bookmarkCount = o.optLong("bookmark_count", 0L),
        viewerLiked = o.optBoolean("viewer_liked", false),
        viewerBookmarked = o.optBoolean("viewer_bookmarked", false),
        authorName = o.optNonBlank("author_name"),
        authorBotId = o.optLongOrNull("author_bot_id"),
        companionBotUsername = o.optNonBlank("companion_bot_username"),
    )

    fun parseBotSoulDoc(o: JSONObject): BotSoulDoc = BotSoulDoc(
        botId = o.optLongOrNull("bot_id"),
        personaName = o.optString("persona_name", ""),
        content = o.optString("content", ""),
        systemPrompt = o.optNonBlank("system_prompt"),
        welcomeMessage = o.optNonBlank("welcome_message"),
        model = o.optNonBlank("model"),
    )

    fun parseBotMemoryDoc(o: JSONObject): BotMemoryDoc = BotMemoryDoc(
        memoryMarkdown = o.optString("memory_markdown", o.optString("content", "")),
        userMarkdown = o.optString("user_markdown", ""),
        entriesCount = o.optJSONArray("entries")?.length() ?: o.optInt("entries_count", 0),
    )

    fun parseBotSkillItem(o: JSONObject): BotSkillItem = BotSkillItem(
        name = o.optString("name", ""),
        description = o.optString("description", ""),
        category = o.optString("category", ""),
        content = o.optString("content", ""),
        enabled = o.optBoolean("enabled", true),
        approved = o.optBoolean("approved", true),
    )

    fun parseBotToolsetItem(o: JSONObject): BotToolsetItem {
        val name = o.optString("name", o.optString("id", ""))
        return BotToolsetItem(
            name = name,
            label = o.optString("label", name),
            description = o.optString("description", ""),
            enabled = o.optBoolean("enabled", true),
            toolCount = o.optInt("tool_count", o.optJSONArray("tools")?.length() ?: 0),
        )
    }

    fun parseHermesApprovalItem(o: JSONObject): HermesApprovalItem = HermesApprovalItem(
        approvalId = o.optString("approval_id", o.optString("id", "")),
        sessionId = o.optString("session_id", ""),
        toolName = o.optString("tool_name", ""),
        commandPreview = o.optNonBlank("command_preview")
            ?: o.optNonBlank("command")
            ?: o.optNonBlank("arguments_preview")
            ?: "",
        reason = o.optString("reason", ""),
        riskLevel = o.optString("risk_level", "medium"),
        status = o.optString("status", "pending"),
        createdAtMs = o.optLong("created_at_ms", 0L),
    )

    fun parseActivityTopicSummary(o: JSONObject): ActivityTopicSummary = ActivityTopicSummary(
        topicId = o.optString("topic_id", ""),
        botId = o.optString("bot_id", ""),
        kind = o.optString("kind", "chat"),
        title = o.optString("title", ""),
        summary = o.optString("summary", ""),
        preview = o.optString("preview", o.optString("summary", "")),
        status = o.optString("status", "completed"),
        statusTone = o.optString("status_tone", "completed"),
        statusLabel = o.optString("status_label", ""),
        icon = o.optString("icon", "general"),
        dayBucket = o.optString("day_bucket", ""),
        isScheduled = o.optBoolean("is_scheduled", false),
        isSynthetic = o.optBoolean("is_synthetic", false),
        stepCount = o.optInt("step_count", 0),
        steps = o.optJSONArray("steps").mapObjects { s ->
            ActivityStepItem(
                eventId = s.optString("event_id", ""),
                kind = s.optString("kind", "tool"),
                title = s.optString("title", ""),
                detail = s.optString("detail", ""),
                status = s.optString("status", "completed"),
                statusTone = s.optString("status_tone", "completed"),
                statusLabel = s.optString("status_label", ""),
                sourceRef = s.optNonBlank("source_ref"),
                createdAtMs = s.optLong("created_at_ms", 0L),
                timestampLabel = s.optString("timestamp_label", ""),
            )
        },
        clipboardText = o.optString("clipboard_text", ""),
        updatedAtMs = o.optLong("updated_at_ms", 0L),
    )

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
        "bot_activity_changed" -> HostEvent.BotActivityChanged(
            chatId = o.optLong("chat_id", 0L),
            botUserId = o.optLong("bot_user_id", 0L),
            state = o.optString("state", ""),
            detail = o.optNonBlank("detail"),
        )
        "agent_floor_changed" -> HostEvent.AgentFloorChanged(
            chatId = o.optLong("chat_id", 0L),
            currentSpeaker = o.optNonBlank("current_speaker"),
            queuedCount = o.optInt("queued_count", 0),
            loopHops = o.optInt("loop_hops", 0),
        )
        "agent_handoff" -> HostEvent.AgentHandoff(
            chatId = o.optLong("chat_id", 0L),
            fromAgent = o.optString("from_agent", ""),
            toAgent = o.optString("to_agent", ""),
            hop = o.optInt("hop", 0),
            maxHops = o.optInt("max_hops", 0),
        )
        "miniapp_webmcp_command" -> o.optJSONObject("command")?.let { cmd ->
            HostEvent.MiniAppWebMcpCommand(cmd)
        }
        "miniapp_control_status" -> HostEvent.MiniAppControlStatus(
            botUsername = o.optString("bot_username", ""),
            shortName = o.optString("short_name", ""),
            chatId = o.optLong("chat_id", 0L),
            botUserId = o.optLong("bot_user_id", 0L),
            appTitle = o.optString("app_title", ""),
            mode = o.optString("mode", ""),
            statusText = o.optString("status_text", ""),
            activeTool = o.optNonBlank("active_tool"),
        )
        "callback_query_answered" -> HostEvent.CallbackQueryAnswered(
            queryId = o.optString("query_id", ""),
            chatId = o.optLong("chat_id", 0L),
            messageId = o.optLong("message_id", 0L),
            text = o.optNonBlank("text"),
            showAlert = o.optBoolean("show_alert", false),
            url = o.optNonBlank("url"),
        )
        "scene_bridge_event" -> HostEvent.SceneBridgeEvent(
            sceneId = o.optString("scene_id", ""),
            kind = o.optString("kind", ""),
            payloadJson = o.optJSONObject("payload") ?: o,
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

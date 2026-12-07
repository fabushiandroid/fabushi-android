package com.ombhrum.fabushi.telegram

import android.Manifest
import com.ombhrum.fabushi.ConversationKind
import com.ombhrum.fabushi.e2e.harness.E2eViewModelFixture
import com.ombhrum.fabushi.e2e.harness.FaultRule
import com.ombhrum.fabushi.e2e.harness.MainDispatcherRule
import com.ombhrum.fabushi.e2e.harness.MockGpuiTelegramServer
import com.ombhrum.fabushi.e2e.harness.TestFabushiApplication
import com.ombhrum.fabushi.e2e.harness.awaitCondition
import com.ombhrum.fabushi.e2e.harness.awaitState
import com.ombhrum.fabushi.e2e.v260.wsUpdateFrame
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Dedicated regression suite for Fabushi Android v2.8.0 (`versionCode = 20800`):
 * - BC-1 (R1): Positive 63-bit integer `client_nonce` across all send paths & strict mock rejection
 * - BC-2 / BC-3 (R2): Real-time WS `MessageContent::Text` extraction, streaming `EditMessage` merge,
 *   bot `senderName` attribution & `BotActivityChanged(idle)` inline-keyboard reconciliation
 * - BC-4 (R3): `chat_type = 4` Bot DM classification (never SECRET), provisional `bot:*` materialization
 *   before send, and `isBotChatBusy` explicit allowlist
 * - BC-5 / BC-6 / BC-7 (R4): `GET /api/v1/bots/inline-query`, `hermes:open_ai_providers` navigation,
 *   `/compact` 404 slash fallback, canonical `Location`/`Contact`/`MessageEntity`/`Media`/`Voice`/`Poll`
 *   payloads, `last_message` String & `peer_avatar_*` chat parsing, and `cycleCodingAgentPermission` merge
 * - RC-3 / RC-4 / RC-5 (R6..R8): Cache-first cold restart & signout wipe, non-dropping epoch merge +
 *   delete tombstones, and canonical `syncDifference` (`new_messages` + `other_updates` + `has_more`)
 */
class V280SyncAndBotContractTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun bc1_positiveIntegerClientNonceAcrossSendPathsAndStrictServerValidation() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(
                MockGpuiTelegramServer.MockChat(
                    id = 201L,
                    ownerUserId = 1L,
                    title = "Bot Chat",
                    kind = "bot",
                    isBot = true,
                    peerUserId = 2001L,
                ),
            )
            val app = TestFabushiApplication(
                grantedPermissions = mutableSetOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
            E2eViewModelFixture(app = app, preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                val vm = fx.vm

                // 1. nextClientNonce() is strictly monotonic positive 63-bit integer
                val nonces = (1..25).map { vm.nextClientNonce() }
                val parsedNums = nonces.map { it.toLongOrNull() }
                assertTrue("Every nonce must parse as positive Long", parsedNums.all { it != null && it > 0L })
                for (i in 1 until parsedNums.size) {
                    assertTrue("Nonces must be strictly increasing", parsedNums[i]!! > parsedNums[i - 1]!!)
                }

                // 2. Text, Location, Contact & Poll sends all emit positive JSON integer client_nonce
                vm.openChat("201")
                awaitState(vm, description = "chat 201 opened") { it.activeChatId == "201" }

                vm.sendComposerMessage("201", "Hello **Bot** /start")
                vm.sendLocation("201", 37.3349, -122.0090, "Cupertino HQ")
                vm.sendContactCard("201", "Alice Chen", "+14155550199")
                vm.sendPollOrQuiz(
                    conversationId = "201",
                    question = "Pick model?",
                    options = listOf("Claude", "Gemini"),
                    isAnonymous = true,
                    multipleAnswers = false,
                    isQuiz = false,
                    correctIndex = 0,
                    explanation = null,
                )

                awaitCondition(description = "3 /messages/send and 1 /polls recorded") {
                    server.recordedRequests.count { it.method == "POST" && it.path == "/api/v1/messages/send" } >= 3 &&
                        server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/chats/201/polls" }
                }

                val sendReqs = server.recordedRequests.filter { it.method == "POST" && it.path == "/api/v1/messages/send" }
                sendReqs.forEach { req ->
                    val body = req.bodyJsonOrNull()
                    assertNotNull(body)
                    val rawNonce = body!!.opt("client_nonce")
                    assertTrue(
                        "client_nonce on wire MUST be a JSON Number (got ${rawNonce?.javaClass?.simpleName}: $rawNonce)",
                        rawNonce is Number && rawNonce.toLong() > 0L,
                    )
                }

                // Verify canonical MessageEntity tagged enum on the text send
                val textBody = sendReqs.first { it.body.contains("Hello Bot /start") }.bodyJsonOrNull()!!
                val ents = textBody.optJSONArray("entities")
                assertNotNull("entities array must be present", ents)
                assertTrue("Expected at least 1 entity", ents!!.length() >= 1)
                val firstEnt = ents.getJSONObject(0)
                assertTrue("Canonical entity must have entity_type object", firstEnt.optJSONObject("entity_type") != null)
                assertEquals("Bold", firstEnt.getJSONObject("entity_type").optString("type"))

                // Verify canonical PascalCase Location & Contact payloads
                val locBody = sendReqs.first { it.body.contains("Cupertino HQ") }.bodyJsonOrNull()!!
                assertEquals("Location", locBody.optJSONObject("content")?.optString("type"))
                val ctcBody = sendReqs.first { it.body.contains("Alice Chen") }.bodyJsonOrNull()!!
                val ctcContent = ctcBody.optJSONObject("content")
                assertEquals("Contact", ctcContent?.optString("type"))
                assertEquals("Alice", ctcContent?.optJSONObject("data")?.optString("first_name"))
                assertEquals("Chen", ctcContent?.optJSONObject("data")?.optString("last_name"))
                assertEquals("+14155550199", ctcContent?.optJSONObject("data")?.optString("phone_number"))

                // Verify Poll create also emits JSON Number client_nonce
                val pollReq = server.recordedRequests.first { it.method == "POST" && it.path == "/api/v1/chats/201/polls" }
                val pollNonce = pollReq.bodyJsonOrNull()?.opt("client_nonce")
                assertTrue("Poll client_nonce must be positive JSON Number", pollNonce is Number && pollNonce.toLong() > 0L)
            }
        }
    }

    @Test
    fun bc2_bc3_realTimeWsBotTextExtractionStreamingEditAndIdleReconcile() {
        MockGpuiTelegramServer().use { server ->
            val botUserId = 9001L
            server.seedBot(
                MockGpuiTelegramServer.MockBot(
                    botUserId = botUserId,
                    ownerUserId = 1L,
                    agentId = "agent-hermes-9001",
                    username = "hermes_bot",
                    displayName = "Hermes Assistant",
                    description = "Real-time AI Bot",
                    botToken = "bot-token-9001",
                    companionChatId = 301L,
                ),
            )
            server.seedChat(
                MockGpuiTelegramServer.MockChat(
                    id = 301L,
                    ownerUserId = 1L,
                    title = "Hermes Assistant",
                    kind = "bot",
                    isBot = true,
                    peerUserId = botUserId,
                ),
            )
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                val vm = fx.vm
                vm.openChat("301")
                awaitState(vm, description = "bot chat 301 opened & WS connected") {
                    it.activeChatId == "301" && it.serverWsConnected
                }

                // 1. Real server WS PtsPush(NewMessage) with MessageContent::Text (NO top-level "text", NO "sender_name")
                server.pushCanonicalTextPtsPush(
                    chatId = 301L,
                    messageId = 7001L,
                    senderId = botUserId,
                    text = "Thinking about your request...",
                    isEdit = false,
                )
                val afterNew = awaitState(vm, description = "canonical WS bot reply extracted") { st ->
                    st.messagesByChat["301"]?.any { it.id == "7001" && it.text == "Thinking about your request..." } == true
                }
                val initialMsg = afterNew.messagesByChat["301"]!!.first { it.id == "7001" }
                assertEquals("Hermes Assistant", initialMsg.senderName)
                assertFalse("Initial bot reply must not be marked edited", initialMsg.edited)

                // 2. Streaming EditMessage updates text & chat preview WITHOUT setting edited=true
                server.pushCanonicalTextPtsPush(
                    chatId = 301L,
                    messageId = 7001L,
                    senderId = botUserId,
                    text = "Done! Configure an AI provider to unlock full capabilities.",
                    isEdit = true,
                )
                val afterEdit = awaitState(vm, description = "streaming bot EditMessage applied") { st ->
                    st.messagesByChat["301"]?.firstOrNull { it.id == "7001" }?.text ==
                        "Done! Configure an AI provider to unlock full capabilities."
                }
                val streamedMsg = afterEdit.messagesByChat["301"]!!.first { it.id == "7001" }
                assertFalse("Streamed bot EditMessage must NOT mark edited=true", streamedMsg.edited)
                assertTrue(
                    "Chat preview must update to final streamed chunk",
                    afterEdit.chats.first { it.id == "301" }.preview.startsWith("Done! Configure an AI provider"),
                )

                // 3. Server persists inline_keyboard in message_extras; BotActivityChanged(idle) reconciles it
                val providerKeyboard = JSONArray().put(
                    JSONArray().put(
                        JSONObject()
                            .put("text", "⚙️ 选择 AI 供应商")
                            .put("callback_data", "hermes:open_ai_providers"),
                    ),
                )
                server.seedMessage(
                    MockGpuiTelegramServer.MockMessage(
                        id = 7001L,
                        chatId = 301L,
                        senderId = botUserId,
                        senderName = "Hermes Assistant",
                        text = "Done! Configure an AI provider to unlock full capabilities.",
                        dateMs = System.currentTimeMillis(),
                        inlineKeyboard = providerKeyboard,
                    ),
                )
                server.pushWsEvent(
                    wsUpdateFrame(
                        "BotActivityChanged",
                        JSONObject()
                            .put("chat_id", 301L)
                            .put("bot_user_id", botUserId)
                            .put("state", "idle"),
                    ),
                )
                val afterIdle = awaitState(vm, description = "BotActivityChanged(idle) reconciles inline_keyboard") { st ->
                    st.messagesByChat["301"]?.firstOrNull { it.id == "7001" }?.inlineKeyboard?.isNotEmpty() == true
                }
                val btn = afterIdle.messagesByChat["301"]!!.first { it.id == "7001" }.inlineKeyboard.first().buttons.first()
                assertEquals("hermes:open_ai_providers", btn.payload)

                // 4. Tapping hermes:open_ai_providers navigates directly to MAGPIE_GATEWAY
                vm.clickInlineButton("301", btn, messageId = "7001")
                assertEquals(TelegramSubScreen.MAGPIE_GATEWAY, vm.state.value.subScreen)
            }
        }
    }

    @Test
    fun bc4_chatType4BotMappingProvisionalBotSendMaterializationAndBusyAllowlist() {
        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                val vm = fx.vm

                // 1. Canonical gpui_telegram_server chat_type mapping: 0=direct, 1=group, 2=supergroup, 3=channel, 4=bot
                val botChat = vm.parseServerChatObject(
                    JSONObject()
                        .put("chat_id", 401L)
                        .put("title", "BotFather")
                        .put("chat_type", 4)
                        .put("last_message", "Welcome to BotFather!")
                        .put("peer_avatar_shape", "hexagon")
                        .put("peer_avatar_color", "#3390EC"),
                )
                assertNotNull(botChat)
                assertEquals(ConversationKind.DIRECT, botChat!!.kind)
                assertTrue("chat_type=4 MUST set isBot=true", botChat.isBot)
                assertFalse("chat_type=4 MUST NEVER be classified as Secret Chat", botChat.isSecretChat)
                assertEquals("Welcome to BotFather!", botChat.preview)
                assertEquals("hexagon", botChat.avatarShape)
                assertEquals("#3390EC", botChat.avatarColor)

                assertEquals(ConversationKind.GROUP, vm.resolveConversationKind(JSONObject().put("chat_type", 1)))
                assertEquals(ConversationKind.GROUP, vm.resolveConversationKind(JSONObject().put("chat_type", 2)))
                assertEquals(ConversationKind.CHANNEL, vm.resolveConversationKind(JSONObject().put("chat_type", 3)))
                assertEquals(ConversationKind.SECRET, vm.resolveConversationKind(JSONObject().put("kind", "secret")))

                // 2. Provisional bot:<username> send materializes real numeric server chat_id before sending
                vm.openBotByUsername(username = "helper_bot", displayName = "Helper Bot")
                vm.sendComposerMessage("bot:helper_bot", "Hello before materialization")
                awaitCondition(description = "provisional bot send materialized and delivered to real server") {
                    server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/contacts/add" } &&
                        server.recordedRequests.any {
                            it.method == "POST" && it.path == "/api/v1/messages/send" &&
                                it.body.contains("Hello before materialization")
                        }
                }
                val activeId = awaitState(vm, description = "active chat migrated to numeric id") {
                    it.activeChatId?.toLongOrNull() != null
                }.activeChatId!!
                awaitState(vm, description = "Sent message must settle as sent on real numeric chat") { st ->
                    st.messagesByChat[activeId].orEmpty().any {
                        it.text == "Hello before materialization" && it.deliveryState == "sent"
                    }
                }

                // 3. Failed addContact on provisional bot:* marks message failed (NEVER fake offline sent!)
                server.addFault(FaultRule(method = "POST", pathPrefix = "/api/v1/contacts/add", status = 500, remainingHits = AtomicInteger(2)))
                vm.openBotByUsername(username = "broken_bot", displayName = "Broken Bot")
                vm.sendComposerMessage("bot:broken_bot", "Should fail truthfully")
                awaitState(vm, description = "failed bot materialization marks message failed") { st ->
                    st.messagesByChat["bot:broken_bot"].orEmpty().any {
                        it.text == "Should fail truthfully" && it.deliveryState == "failed"
                    }
                }

                // 4. isBotChatBusy uses explicit allowlist (terminal/error/ready states are NOT busy)
                server.pushWsEvent(
                    wsUpdateFrame(
                        "BotActivityChanged",
                        JSONObject().put("chat_id", activeId.toLong()).put("state", "thinking"),
                    ),
                )
                awaitState(vm, description = "bot thinking") { vm.isBotChatBusy(activeId) }
                for (nonBusy in listOf("idle", "error", "failed", "stopped", "completed", "ready", "online")) {
                    server.pushWsEvent(
                        wsUpdateFrame(
                            "BotActivityChanged",
                            JSONObject().put("chat_id", activeId.toLong()).put("state", nonBusy),
                        ),
                    )
                    awaitState(vm, description = "bot state $nonBusy not busy") {
                        it.chats.firstOrNull { c -> c.id == activeId }?.botExecutionState == nonBusy
                    }
                    assertFalse("State '$nonBusy' must NOT be treated as busy", vm.isBotChatBusy(activeId))
                }
            }
        }
    }

    @Test
    fun bc5_bc6_bc7_inlineQueryGetCompact404FallbackMediaVoicePollParsingAndCodingAgentMerge() {
        MockGpuiTelegramServer().use { server ->
            val codingBotId = 5001L
            server.seedChat(
                MockGpuiTelegramServer.MockChat(
                    id = 501L,
                    ownerUserId = 1L,
                    title = "Coder Bot",
                    kind = "bot",
                    isBot = true,
                    peerUserId = codingBotId,
                ),
            )
            server.seedMessage(
                MockGpuiTelegramServer.MockMessage(
                    id = 5101L,
                    chatId = 501L,
                    senderId = 1L,
                    senderName = "Alice",
                    text = "Initial context msg",
                    dateMs = 1_000L,
                ),
            )
            server.overrideRouteHandler = { req, _ ->
                if (req.method == "GET" && req.path == "/api/v1/fabushi-bots") {
                    MockGpuiTelegramServer.HttpResult.json(
                        JSONObject().put(
                            "bots",
                            JSONArray().put(
                                JSONObject()
                                    .put("bot_user_id", codingBotId)
                                    .put("agent_id", "agent-coder")
                                    .put("username", "coder_bot")
                                    .put("display_name", "Coder Bot")
                                    .put("companion_chat_id", 501L)
                                    .put("bound_node_id", "node-mac-1")
                                    .put(
                                        "coding_agent",
                                        JSONObject()
                                            .put("provider_kind", "codex")
                                            .put("permission_mode", "ask")
                                            .put("workspace_path", "/srv/fabushi-repo")
                                            .put("use_worktree", true)
                                            .put("active_branch", "feat/v280")
                                            .put("total_turns", 12),
                                    ),
                            ),
                        ),
                    )
                } else null
            }

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                val vm = fx.vm
                awaitState(vm, description = "coding bot hydrated") { it.codingAgentBots.any { b -> b.botId == "5001" } }

                // 1. queryBotInline uses GET /api/v1/bots/inline-query
                vm.queryBotInline("coder_bot", "refactor", "501")
                awaitState(vm, description = "inline results fetched via GET") {
                    it.activeInlineBotResults.any { r -> r.id == "inline-coder_bot-1" }
                }
                assertTrue(
                    "queryBotInline MUST issue HTTP GET (never POST 405)",
                    server.recordedRequests.any {
                        it.method == "GET" && it.path == "/api/v1/bots/inline-query" && it.rawQuery.contains("bot_username=coder_bot")
                    },
                )

                // 2. /compact returns 404 on real gpui_telegram_server -> falls back cleanly to /compact slash command
                vm.openChat("501")
                awaitState(vm, description = "chat 501 messages hydrated") { it.messagesByChat["501"]?.isNotEmpty() == true }
                server.addFault(FaultRule(method = "POST", pathPrefix = "/api/v1/chats/501/compact", status = 404, remainingHits = AtomicInteger(1)))
                vm.compactChatContext("501")
                awaitCondition(description = "/compact 404 fallback sends /compact via /api/v1/messages/send") {
                    server.recordedRequests.any {
                        it.method == "POST" && it.path == "/api/v1/messages/send" &&
                            it.bodyJsonOrNull()?.optString("text") == "/compact"
                    }
                }
                awaitState(vm, description = "compaction fallback settled cleanly") {
                    it.contextUsageByChat["501"]?.compacting == false &&
                        it.contextUsageByChat["501"]?.compactionStatus == ContextCompactionStatus.COMPLETED
                }

                // 3. cycleCodingAgentPermission preserves provider_kind, workspace_path, use_worktree, bound_node_id
                vm.cycleCodingAgentPermission("5001", CodingPermissionModeUi.AUTO_EDIT)
                awaitCondition(description = "PATCH fabushi-bots preserves coding_agent fields") {
                    server.recordedRequests.any { it.method == "PATCH" && it.path.contains("/api/v1/fabushi-bots/5001") }
                }
                val patchBody = server.recordedRequests
                    .last { it.method == "PATCH" && it.path.contains("/api/v1/fabushi-bots/5001") }
                    .bodyJsonOrNull()!!
                val codingPatch = patchBody.optJSONObject("coding_agent")
                assertNotNull("coding_agent object must be sent", codingPatch)
                assertEquals("auto_edit", codingPatch!!.optString("permission_mode"))
                assertEquals("codex", codingPatch.optString("provider_kind"))
                assertEquals("/srv/fabushi-repo", codingPatch.optString("workspace_path"))
                assertTrue(codingPatch.optBoolean("use_worktree"))
                assertEquals("node-mac-1", codingPatch.optString("bound_node_id"))

                // 4. Canonical Media / Voice (waveform JSON array + duration_seconds) / Poll (poll_id) / Contact parsing
                val mediaMsg = vm.parseServerMessageJson(
                    JSONObject()
                        .put("id", 8001L)
                        .put("sender_id", 2L)
                        .put("date_ms", 1000L)
                        .put(
                            "content",
                            JSONObject()
                                .put("type", "Media")
                                .put(
                                    "data",
                                    JSONObject()
                                        .put("file_id", "media_photo_1")
                                        .put("mime_type", "image/jpeg")
                                        .put("size_bytes", 4096),
                                ),
                        ),
                    chatId = "501",
                    myUid = 1L,
                    readOutboxMaxId = 0L,
                )
                assertEquals("photo", mediaMsg?.contentType)
                assertEquals("media_photo_1", mediaMsg?.mediaBlobId)

                val voiceMsg = vm.parseServerMessageJson(
                    JSONObject()
                        .put("id", 8002L)
                        .put("sender_id", 2L)
                        .put("date_ms", 2000L)
                        .put(
                            "content",
                            JSONObject()
                                .put("type", "Voice")
                                .put(
                                    "data",
                                    JSONObject()
                                        .put("file_id", "voice_1")
                                        .put("duration_seconds", 14)
                                        .put("waveform", JSONArray(listOf(4, 12, 28, 19, 7))),
                                ),
                        ),
                    chatId = "501",
                    myUid = 1L,
                    readOutboxMaxId = 0L,
                )
                assertEquals("voice", voiceMsg?.contentType)
                assertEquals(14, voiceMsg?.durationSeconds)
                assertEquals(listOf(4, 12, 28, 19, 7), voiceMsg?.waveformBars)

                val pollMsg = vm.parseServerMessageJson(
                    JSONObject()
                        .put("id", 8003L)
                        .put("sender_id", 2L)
                        .put("date_ms", 3000L)
                        .put(
                            "content",
                            JSONObject()
                                .put("type", "Poll")
                                .put(
                                    "data",
                                    JSONObject()
                                        .put("poll_id", 98765L)
                                        .put("question", "Ship v2.8.0?")
                                        .put("options", JSONArray().put(JSONObject().put("text", "Yes").put("option_id", 0))),
                                ),
                        ),
                    chatId = "501",
                    myUid = 1L,
                    readOutboxMaxId = 0L,
                )
                assertEquals("98765", pollMsg?.pollId)

                val contactMsg = vm.parseServerMessageJson(
                    JSONObject()
                        .put("id", 8004L)
                        .put("sender_id", 2L)
                        .put("date_ms", 4000L)
                        .put(
                            "content",
                            JSONObject()
                                .put("type", "Contact")
                                .put(
                                    "data",
                                    JSONObject()
                                        .put("first_name", "Satoshi")
                                        .put("last_name", "Nakamoto")
                                        .put("phone_number", "+819012345678"),
                                ),
                        ),
                    chatId = "501",
                    myUid = 1L,
                    readOutboxMaxId = 0L,
                )
                assertEquals("contact", contactMsg?.contentType)
                assertEquals("Satoshi Nakamoto", contactMsg?.contactName)
                assertEquals("+819012345678", contactMsg?.contactPhone)
            }
        }
    }

    @Test
    fun rc3_rc4_rc5_nonDroppingEpochMergeDeleteTombstoneAndCanonicalSyncDifference() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(
                MockGpuiTelegramServer.MockChat(
                    id = 601L,
                    ownerUserId = 1L,
                    title = "Fast Sync Chat",
                    peerUserId = 6001L,
                ),
            )
            server.seedMessage(MockGpuiTelegramServer.MockMessage(6101L, 601L, 6001L, "Peer", "Historical msg 1", dateMs = 1_000L))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(6102L, 601L, 6001L, "Peer", "Historical msg 2", dateMs = 2_000L))

            val getMessagesStarted = CountDownLatch(1)
            val allowGetMessagesFinish = CountDownLatch(1)
            val syncDiffPages = AtomicInteger(0)
            server.overrideRouteHandler = { req, _ ->
                when {
                    req.method == "GET" && req.path == "/api/v1/chats/601/messages" && getMessagesStarted.count > 0L -> {
                        getMessagesStarted.countDown()
                        allowGetMessagesFinish.await(5, TimeUnit.SECONDS)
                        null // fall through to default handler returning 6101 & 6102
                    }
                    req.method == "POST" && req.path == "/api/v1/sync/difference" -> {
                        val page = syncDiffPages.incrementAndGet()
                        if (page == 1) {
                            MockGpuiTelegramServer.HttpResult.json(
                                JSONObject()
                                    .put("chat_id", 601L)
                                    .put("current_pts", 20L)
                                    .put("has_more", true)
                                    .put(
                                        "new_messages",
                                        JSONArray().put(
                                            JSONObject()
                                                .put("id", 6201L)
                                                .put("chat_id", 601L)
                                                .put("sender_id", 6001L)
                                                .put("date_ms", 5_000L)
                                                .put(
                                                    "content",
                                                    JSONObject()
                                                        .put("type", "Text")
                                                        .put("data", JSONObject().put("text", "Delta page 1 msg").put("entities", JSONArray())),
                                                ),
                                        ),
                                    )
                                    .put("other_updates", JSONArray()),
                            )
                        } else {
                            MockGpuiTelegramServer.HttpResult.json(
                                JSONObject()
                                    .put("chat_id", 601L)
                                    .put("current_pts", 21L)
                                    .put("has_more", false)
                                    .put(
                                        "new_messages",
                                        JSONArray().put(
                                            JSONObject()
                                                .put("id", 6202L)
                                                .put("chat_id", 601L)
                                                .put("sender_id", 6001L)
                                                .put("date_ms", 6_000L)
                                                .put(
                                                    "content",
                                                    JSONObject()
                                                        .put("type", "Text")
                                                        .put("data", JSONObject().put("text", "Delta page 2 msg").put("entities", JSONArray())),
                                                ),
                                        ),
                                    )
                                    .put("other_updates", JSONArray()),
                            )
                        }
                    }
                    else -> null
                }
            }

            val persistentApp = TestFabushiApplication()
            try {
                E2eViewModelFixture(app = persistentApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx ->
                    fx.loginAndConnect(server)
                    val vm = fx.vm
                    awaitState(vm, description = "chat 601 + WS ready") {
                        it.chats.any { c -> c.id == "601" } && it.serverWsConnected
                    }

                    // 1. Open chat -> GET /messages pauses in flight -> push WS NewMessage bumping chatMessagesEpoch!
                    vm.openChat("601")
                    assertTrue("Expected GET /chats/601/messages to start", getMessagesStarted.await(5, TimeUnit.SECONDS))
                    assertTrue("loadingMessagesChatIds must contain 601 while loading", "601" in vm.state.value.loadingMessagesChatIds)

                    server.pushCanonicalTextPtsPush(
                        chatId = 601L,
                        messageId = 6150L,
                        senderId = 6001L,
                        text = "Concurrent live WS message",
                        dateMs = 3_000L,
                    )
                    awaitState(vm, description = "WS message arrived while GET in flight") {
                        it.messagesByChat["601"]?.any { m -> m.id == "6150" } == true
                    }

                    // Release GET /messages -> RC-4 fix MUST merge BOTH historical (6101, 6102) AND concurrent WS (6150)!
                    allowGetMessagesFinish.countDown()
                    val merged = awaitState(vm, description = "historical + WS messages merged without drop") { st ->
                        val ids = st.messagesByChat["601"].orEmpty().map { it.id }.toSet()
                        "6101" in ids && "6102" in ids && "6150" in ids && "601" !in st.loadingMessagesChatIds
                    }
                    assertEquals(3, merged.messagesByChat["601"]!!.size)

                    // 2. onAppForegrounded triggers canonical syncDifference consuming new_messages + looping has_more=true
                    vm.onAppForegrounded()
                    val afterDelta = awaitState(vm, description = "syncDifference drained both has_more pages") { st ->
                        val ids = st.messagesByChat["601"].orEmpty().map { it.id }.toSet()
                        "6201" in ids && "6202" in ids
                    }
                    assertTrue(afterDelta.messagesByChat["601"]!!.any { it.text == "Delta page 1 msg" })
                    assertTrue(afterDelta.messagesByChat["601"]!!.any { it.text == "Delta page 2 msg" })
                    assertTrue("syncDifference should paginate across has_more=true", syncDiffPages.get() >= 2)
                }

                // 3. Cold restart hydrates cached chats & messages from SQLite immediately (Phase-0 + getCachedMessages)
                // Block network endpoints so only SQLite cache can supply chats/messages!
                server.addFault(FaultRule(method = "GET", pathPrefix = "/api/v1/chats", status = 503, remainingHits = AtomicInteger(10)))
                E2eViewModelFixture(app = persistentApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx2 ->
                    val cachedChats = awaitState(fx2.vm, description = "cold start hydrated chats from SQLite cache") {
                        it.isAuthenticated && it.chats.any { c -> c.id == "601" }
                    }
                    assertTrue(cachedChats.chats.any { it.id == "601" })

                    fx2.vm.openChat("601")
                    val cachedMsgs = awaitState(fx2.vm, description = "openChat hydrated messages from SQLite cache") {
                        it.messagesByChat["601"]?.any { m -> m.id == "6101" } == true
                    }
                    assertTrue(cachedMsgs.messagesByChat["601"]!!.any { it.id == "6101" })

                    // 4. Sign out synchronously wipes caches so next session sees zero stale data
                    fx2.vm.signOutToAuthWizard()
                    assertFalse(fx2.vm.state.value.isAuthenticated)
                    assertTrue(fx2.vm.state.value.chats.isEmpty())
                    assertTrue(fx2.vm.state.value.messagesByChat.isEmpty())
                }
            } finally {
                persistentApp.cleanup()
            }
        }
    }
}

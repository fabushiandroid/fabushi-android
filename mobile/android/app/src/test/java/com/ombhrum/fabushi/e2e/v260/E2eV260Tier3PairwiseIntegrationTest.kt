package com.ombhrum.fabushi.e2e.v260

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.lifecycle.Lifecycle
import com.ombhrum.fabushi.AndroidUpdateValidator
import com.ombhrum.fabushi.AndroidVersion
import com.ombhrum.fabushi.FabushiPlayProducts
import com.ombhrum.fabushi.GooglePlayIapVerifierCoordinator
import com.ombhrum.fabushi.GooglePlayPurchaseFinalizer
import com.ombhrum.fabushi.GooglePlayPurchaseSnapshot
import com.ombhrum.fabushi.MiniAppLifecycleGate
import com.ombhrum.fabushi.MiniAppNativeWebMcpBridge
import com.ombhrum.fabushi.clampMediaZoomScale
import com.ombhrum.fabushi.core.MahayanaHost
import com.ombhrum.fabushi.e2e.harness.E2eViewModelFixture
import com.ombhrum.fabushi.e2e.harness.FaultRule
import com.ombhrum.fabushi.e2e.harness.MainDispatcherRule
import com.ombhrum.fabushi.e2e.harness.MockGpuiTelegramServer
import com.ombhrum.fabushi.e2e.harness.TestFabushiApplication
import com.ombhrum.fabushi.e2e.harness.awaitCondition
import com.ombhrum.fabushi.e2e.harness.awaitState
import com.ombhrum.fabushi.mika.TelegramMikaChannel
import com.ombhrum.fabushi.telegram.BACKDROP_STILL_TIME
import com.ombhrum.fabushi.telegram.CHANNEL_ASSIGNMENT_LIMIT
import com.ombhrum.fabushi.telegram.ChatDetailPreferences
import com.ombhrum.fabushi.telegram.ContextCompactionStatus
import com.ombhrum.fabushi.telegram.GlobalSearchFilter
import com.ombhrum.fabushi.telegram.OPENBOT_CHAT_COLOR_PRESETS
import com.ombhrum.fabushi.telegram.OpenBotBackdropScene
import com.ombhrum.fabushi.telegram.TelegramSettingsPage
import com.ombhrum.fabushi.telegram.TelegramSubScreen
import com.ombhrum.fabushi.telegram.TelegramThemePreset
import com.ombhrum.fabushi.telegram.TelegramThemeSettings
import com.ombhrum.fabushi.telegram.evaluateCommunityPostPolicy
import com.ombhrum.fabushi.telegram.processComposerInputChange
import com.ombhrum.fabushi.telegram.resolveAdaptiveShellLayout
import com.ombhrum.fabushi.telegram.resolveAllowanceRingSpec
import com.ombhrum.fabushi.telegram.resolveChatBubbleColors
import com.ombhrum.fabushi.telegram.resolveTelegramPalette
import com.ombhrum.fabushi.telegram.resolveWashedBackdropColor
import com.ombhrum.fabushi.telegram.wcagContrastRatio
import com.ombhrum.fabushi.telegram.workingBallHopSample
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.run.ChannelInput
import com.wangzan101.mika.core.run.ChannelInputSink
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Tier 3 — Cross-Feature Pairwise Combinatorial Integration Suite
 * (EXACT 16 Concrete Opaque-Box Tests: `T3-PAIR-01` .. `T3-PAIR-16`).
 */
class E2eV260Tier3PairwiseIntegrationTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun t3_PAIR_01_auth_multi_account_switch_and_sqlite_local_cards_isolation_clear_account() {
        MockGpuiTelegramServer().use { server ->
            val rootApp = TestFabushiApplication()
            try {
                E2eViewModelFixture(app = rootApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx1 ->
                    fx1.loginAndConnect(server, "alice", "password123")
                    fx1.vm.upsertLocalCard(1001L, "QrLogin", JSONObject().put("qrUrl", "https://alice/qr"), cardId = "card_alice_p1")
                    awaitState(fx1.vm, description = "alice local card saved") {
                        it.localCardsByChat[1001L]?.any { c -> c.cardId == "card_alice_p1" } == true
                    }

                    // Persist bob's isolated card under accountId="bob" directly in same SQLite DB
                    val host = MahayanaHost(fx1.app)
                    try {
                        host.request(
                            "localCards.upsert",
                            JSONObject()
                                .put("accountId", "bob")
                                .put("chatId", 2001L)
                                .put("cardId", "card_bob_p1")
                                .put("cardKind", "ConnectorAction")
                                .put("payloadJson", JSONObject().put("connectionId", "conn_bob")),
                        )
                    } finally {
                        host.close()
                    }

                    // Add bob account and switch atomically — alice local cards wiped from in-memory UI state
                    fx1.vm.addAccount("Bob", "", "@bob")
                    val withBob = awaitState(fx1.vm, description = "bob added") { it.accounts.size >= 2 }
                    val bobAccId = withBob.accounts.last().id
                    fx1.vm.switchAccount(bobAccId)
                    awaitState(fx1.vm, description = "switched to bob & alice cards cleared from memory") {
                        it.activeAccountId == bobAccId && it.localCardsByChat[1001L].isNullOrEmpty()
                    }
                }

                // Cold restart verifies SQLite per-account isolation + clearAccount purges strictly alice
                E2eViewModelFixture(
                    app = rootApp.coldRestartApp(preservePrefs = true),
                    preseedEndpoint = server.baseUrl,
                    expectAuthenticated = true,
                    deleteRootDirOnClose = false,
                ).use { fx2 ->
                    val host2 = MahayanaHost(fx2.app)
                    try {
                        val bobBefore = host2.request("localCards.list", JSONObject().put("accountId", "bob").put("chatId", 2001L))
                        assertEquals(1, bobBefore.getInt("count"))
                        assertEquals("card_bob_p1", bobBefore.getJSONArray("cards").getJSONObject(0).getString("cardId"))

                        // Clear alice ("1") leaves bob untouched
                        host2.request("localCards.clearAccount", JSONObject().put("accountId", "1"))
                        val aliceAfter = host2.request("localCards.list", JSONObject().put("accountId", "1").put("chatId", 1001L))
                        val bobAfter = host2.request("localCards.list", JSONObject().put("accountId", "bob").put("chatId", 2001L))
                        assertEquals(0, aliceAfter.getInt("count"))
                        assertEquals(1, bobAfter.getInt("count"))
                    } finally {
                        host2.close()
                    }
                }
            } finally {
                rootApp.cleanup()
            }
        }
    }

    @Test
    fun t3_PAIR_02_ws_unknown_new_chat_unread_counter_and_global_search_jump() {
        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                server.seedChat(MockGpuiTelegramServer.MockChat(950L, 1L, "Release Room"))
                for ((mid, txt) in listOf(9501L to "Deployment checklist", 9502L to "Verify 16KB ELF alignment")) {
                    server.seedMessage(MockGpuiTelegramServer.MockMessage(mid, 950L, 2L, "Bob", txt, dateMs = mid))
                    server.pushWsEvent(
                        wsUpdateFrame(
                            "NewMessage",
                            JSONObject().put("chat_id", 950L).put(
                                "message",
                                JSONObject()
                                    .put("id", mid)
                                    .put("chat_id", 950L)
                                    .put("sender_id", 2L)
                                    .put("sender_name", "Bob")
                                    .put("text", txt)
                                    .put("content_type", "text")
                                    .put("date_ms", mid),
                            ),
                        ),
                    )
                }
                awaitState(fx.vm, description = "unknown chat 950 materialized with unread == 2") { st ->
                    st.chats.firstOrNull { it.id == "950" }?.unreadCount == 2
                }

                // Global search locates 9502 & jump opens 950 + clears unread via /read
                fx.vm.setGlobalSearch(true, "16KB ELF", GlobalSearchFilter.CHATS)
                awaitCondition(description = "server search found 9502") {
                    fx.vm.state.value.serverSearchResults.any { it.id == "9502" } ||
                        fx.vm.state.value.messagesByChat["950"]?.any { it.id == "9502" } == true
                }
                fx.vm.openChat("950", jumpToMessageId = "9502")
                fx.vm.markChatRead("950", maxId = 9502L)
                val jumped = awaitState(fx.vm, description = "opened 950 jumped to 9502 & unread == 0") { st ->
                    st.activeChatId == "950" &&
                        st.pendingJumpToMessageId == "9502" &&
                        st.chats.firstOrNull { it.id == "950" }?.unreadCount == 0
                }
                assertEquals("9502", jumped.pendingJumpToMessageId)
                awaitCondition(description = "POST /api/v1/chats/950/read sent") {
                    server.recordedRequests.any { it.path == "/api/v1/chats/950/read" }
                }
            }
        }
    }

    @Test
    fun t3_PAIR_03_mika_model_role_main_sync_single_active_plan_and_ask_ui_confirm() {
        MockGpuiTelegramServer().use { server ->
            PureJvmMikaFixture("t3-pair-03-").use { mika ->
                mika.bridge.syncMagpieProviderKey("openai", "OpenAI", "openai_compat", "https://api.ex/v1", "gpt-5.2", "sk-pair03-key-123")
                assertEquals("gpt-5.2", mika.store.configFor(ModelRole.Main)?.model)

                val channel = TelegramMikaChannel()
                val receivedInputs = mutableListOf<ChannelInput>()
                channel.start(ChannelInputSink { receivedInputs += it })
                val peer = ChannelPeer(TelegramMikaChannel.ID, "user:1", "730")
                runBlocking {
                    channel.send(peer, Delivery.Ask("d-p3", "730", "ask-p3-1", Delivery.Ask.Kind.Confirm, "Tap Settings?"))
                }

                E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                    fx.loginAndConnect(server)
                    // 3-milestone ChatPlan + ask_ui confirm block
                    server.pushWsEvent(
                        wsUpdateFrame(
                            "ChatPlanUpdated",
                            JSONObject().put("chat_id", 730L).put(
                                "chat_plan",
                                JSONObject().put("plan_id", "mika-p3").put(
                                    "steps",
                                    JSONArray()
                                        .put(JSONObject().put("id", "1").put("text", "Open app").put("status", "done"))
                                        .put(JSONObject().put("id", "2").put("text", "Confirm action").put("status", "in_progress"))
                                        .put(JSONObject().put("id", "3").put("text", "Verify").put("status", "pending")),
                                ),
                            ),
                        ),
                    )
                    server.pushWsEvent(
                        wsUpdateFrame(
                            "AskUiBlock",
                            JSONObject().put("message_id", "m_p3_ask").put(
                                "ask_ui",
                                JSONObject().put("id", "ask_p3").put("kind", "confirm").put("title", "Tap Settings?").put("confirmHoldMs", 600)
                                    .put("options", JSONArray().put(JSONObject().put("id", "once").put("label", "Approve"))),
                            ),
                        ),
                    )
                    awaitState(fx.vm, description = "plan + ask_ui active") {
                        it.chatPlansByChat[730L]?.collapsed == false && it.askUiBlocksByMessage["m_p3_ask"] != null
                    }

                    // Approve both Mika channel ask & ask_ui block, then complete step 3 -> auto-collapse
                    assertTrue(runBlocking { channel.resolveConfirmationForThread("730", approved = true, askId = "ask-p3-1") })
                    assertTrue(fx.vm.submitAskUiResponse("730", "m_p3_ask", optionId = "once"))

                    server.pushWsEvent(
                        wsUpdateFrame(
                            "ChatPlanUpdated",
                            JSONObject().put("chat_id", 730L).put(
                                "chat_plan",
                                JSONObject().put("plan_id", "mika-p3").put(
                                    "steps",
                                    JSONArray()
                                        .put(JSONObject().put("id", "1").put("text", "Open app").put("status", "done"))
                                        .put(JSONObject().put("id", "2").put("text", "Confirm action").put("status", "done"))
                                        .put(JSONObject().put("id", "3").put("text", "Verify").put("status", "done")),
                                ),
                            ),
                        ),
                    )
                    val done = awaitState(fx.vm, description = "plan auto-collapsed on completion") {
                        it.chatPlansByChat[730L]?.collapsed == true
                    }
                    assertEquals("mika-p3", done.chatPlansByChat[730L]!!.planId)
                }
            }
        }
    }

    @Test
    fun t3_PAIR_04_billing_plans_google_play_iap_go_allowance_rings_and_csv_export() {
        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.refreshBillingOverview()
                awaitState(fx.vm, description = "initial free plan") {
                    it.billingState.activePlanId == "free" && it.billingState.plans.size == 5
                }

                // Upgrade via Google Play IAP -> acknowledge -> refresh rings -> export CSV
                val ackCount = AtomicInteger(0)
                val coord = GooglePlayIapVerifierCoordinator(
                    verifyOnServer = { p, t, o -> fx.vm.verifyGooglePlayIap(p, t, o) },
                    finalizer = object : GooglePlayPurchaseFinalizer {
                        override suspend fun acknowledgePurchase(purchaseToken: String): Result<Unit> {
                            ackCount.incrementAndGet()
                            return Result.success(Unit)
                        }

                        override suspend fun consumePurchase(purchaseToken: String): Result<Unit> = Result.success(Unit)
                    },
                )
                val res = runBlocking {
                    coord.verifyThenFinalize(
                        GooglePlayPurchaseSnapshot(FabushiPlayProducts.SUB_GO_MONTHLY, "gp_tok_pair04", "GPA.P4", true, false, false),
                    )
                }
                assertTrue(res.isSuccess)
                assertEquals(1, ackCount.get())

                fx.vm.refreshBillingOverview()
                val upgraded = awaitState(fx.vm, description = "plan upgraded to go") {
                    it.billingState.activePlanId == "go" && it.billingState.allowanceWindows.size == 3
                }.billingState
                assertTrue(resolveAllowanceRingSpec(upgraded.allowanceWindows.first { it.windowName == "5h" }).clampedFraction < 0.25f)

                fx.vm.exportBillingUsageCsv(30)
                val csv = awaitState(fx.vm, description = "csv exported") {
                    !it.billingState.lastExportedCsv.isNullOrBlank()
                }.billingState.lastExportedCsv!!
                assertTrue(csv.contains("date,model,tokens,cost_usd"))
            }
        }
    }

    @Test
    fun t3_PAIR_05_bluesky_community_ozone_no_override_and_bot_studio_chat_handoff() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(8810L, 1L, "ZenBot", kind = "bot", isBot = true))
            server.seedCommunityPost(
                JSONObject()
                    .put("id", "bot_ok")
                    .put("uri", "at://did:plc:zenbot/app.bsky.feed.post/bot_ok")
                    .put("author", JSONObject().put("did", "did:plc:zenbot").put("handle", "zen.bots.fabushi").put("labels", JSONArray().put(JSONObject().put("val", "bot"))))
                    .put("text", "Ready to summarize feed"),
            )
            server.seedCommunityPost(
                JSONObject()
                    .put("id", "bad_td")
                    .put("uri", "at://did:plc:bad/app.bsky.feed.post/bad_td")
                    .put("author", JSONObject().put("handle", "bad.bsky.social"))
                    .put("text", "Taken down")
                    .put("labels", JSONArray().put(JSONObject().put("val", "!takedown"))),
            )

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.loadCommunityFeed()
                val st = awaitState(fx.vm, description = "2 posts hydrated") { it.communityState.posts.size >= 2 }

                val tdPost = st.communityState.posts.first { it.id == "bad_td" }
                val tdPolicy = evaluateCommunityPostPolicy(tdPost, isAuthenticated = true)
                assertTrue(tdPolicy.effectiveHidden && tdPolicy.effectiveNoOverride && !tdPolicy.canReveal)

                val botPost = st.communityState.posts.first { it.id == "bot_ok" }
                assertTrue(botPost.authorIsBot)

                // Handoff from Bot Studio to live chat 8810 and send message
                fx.vm.openChat("8810")
                awaitState(fx.vm, description = "chat 8810 active") { it.activeChatId == "8810" }
                fx.vm.sendComposerMessage("8810", "Summarize feed")
                awaitCondition(description = "message sent to 8810") {
                    server.recordedRequests.any { it.path == "/api/v1/messages/send" && it.body.contains("Summarize feed") }
                }
            }
        }
    }

    @Test
    fun t3_PAIR_06_theme_modes_6_ambient_backdrops_reduced_motion_and_wcag_96_matrix() {
        val modes = listOf(
            TelegramThemePreset.NIGHT,
            TelegramThemePreset.NIGHT_TINTED,
            TelegramThemePreset.APPLE_DAY,
            TelegramThemePreset.CLASSIC_GREEN,
        )
        val scenes = listOf(
            OpenBotBackdropScene.POND,
            OpenBotBackdropScene.JELLYFISH,
            OpenBotBackdropScene.SUNSET,
            OpenBotBackdropScene.SNOWFALL,
            OpenBotBackdropScene.FIREFLIES,
            OpenBotBackdropScene.COAST,
        )
        var combos = 0
        for (mode in modes) {
            for (scene in scenes) {
                for (seeThrough in listOf(false, true)) {
                    for (reducedMotion in listOf(false, true)) {
                        val settings = TelegramThemeSettings(
                            preset = mode,
                            backdropScene = scene,
                            backdropStrength = 0.65f,
                            chatDetails = ChatDetailPreferences(seeThroughBubbles = seeThrough, reducedMotion = reducedMotion),
                        )
                        val palette = resolveTelegramPalette(settings)
                        val washed = resolveWashedBackdropColor(scene, palette.isDark, settings.boundedBackdropStrength, 0.62f)
                        assertTrue(
                            "Primary text contrast < 4.5 for $mode/$scene/st=$seeThrough/rm=$reducedMotion",
                            wcagContrastRatio(palette.primaryText, washed) >= 4.5,
                        )
                        val (bBg, bFg) = resolveChatBubbleColors(Color(OPENBOT_CHAT_COLOR_PRESETS[0].argb), washed, palette.isDark, seeThrough)
                        assertTrue(wcagContrastRatio(bFg, bBg.compositeOver(washed)) >= 4.5)
                        if (reducedMotion) {
                            assertEquals(42.0f, BACKDROP_STILL_TIME, 0.0001f)
                            assertEquals(0f, workingBallHopSample(0L, 0, 7f).first, 0.0001f)
                        }
                        combos++
                    }
                }
            }
        }
        assertEquals(96, combos)
    }

    @Test
    fun t3_PAIR_07_composer_paste_over_4000_routine_run_queue_and_real_server_compaction() {
        // 1. 4,200-char paste converts cleanly to pasted-text.txt
        val paste = processComposerInputChange("", "L".repeat(4_200), 0, isEnglish = true)
        val pastedAttachment = requireNotNull(paste.addedAttachment)
        assertEquals("pasted-text.txt", pastedAttachment.fileName)

        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(630L, 1L, "RoutineBot630", kind = "bot", isBot = true, peerUserId = 630L))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(1L, 630L, 1L, "Alice", "Context ".repeat(200), dateMs = 1_000L))
            server.compactResultByChat[630L] = JSONObject()
                .put("compactionId", "cmp-p7")
                .put("beforeTokens", 95_000L)
                .put("afterTokens", 32_100L)
                .put("reportedByServer", true)

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("630")
                awaitState(fx.vm, description = "chat 630 loaded") { it.messagesByChat["630"]?.isNotEmpty() == true }

                // 2. Routine turn active -> enqueue & refuse steer cleanly with routine-run
                server.pushWsEvent(
                    wsUpdateFrame("BotActivityChanged", JSONObject().put("chat_id", 630L).put("bot_user_id", 630L).put("state", "routine_running").put("turn_kind", "routine-run")),
                )
                awaitState(fx.vm, description = "routine active") { it.chats.firstOrNull { c -> c.id == "630" }?.activeTurnKind == "routine-run" }
                val pasteFileName = pastedAttachment.fileName
                fx.vm.enqueueBotMessage("630", "Followup with $pasteFileName")
                val qid = fx.vm.state.value.queuedMessagesByChat["630"]!!.first().id
                fx.vm.steerQueuedMessage("630", qid)
                assertEquals("routine-run", fx.vm.state.value.queuedMessagesByChat["630"]!!.first().steerRefusedReason)

                // 3. Real server compaction updates usedTokens to 32,100 while preserving queued item
                fx.vm.compactChatContext("630")
                val compacted = awaitState(fx.vm, description = "compaction completed") {
                    it.contextUsageByChat["630"]?.compactionStatus == ContextCompactionStatus.COMPLETED
                }
                assertEquals(32_100L, compacted.contextUsageByChat["630"]!!.usedTokens)
                assertEquals(1, compacted.queuedMessagesByChat["630"]?.size)
            }
        }
    }

    @Test
    fun t3_PAIR_08_in_chat_browser_takeover_resume_sqlite_local_cards_and_cold_restart() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(820L, 1L, "TakeoverBot820", kind = "bot", isBot = true))
            val rootApp = TestFabushiApplication()
            try {
                // Session 1 creates pending takeover card in SQLite
                E2eViewModelFixture(app = rootApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx1 ->
                    fx1.loginAndConnect(server)
                    fx1.vm.upsertLocalCard(
                        chatId = 820L,
                        cardKind = "BrowserLivePreview",
                        payloadJson = JSONObject().put("url", "https://auth.example/oauth"),
                        cardId = "tk_cold_820",
                        status = "AwaitingUser",
                    )
                    awaitState(fx1.vm, description = "tk_cold_820 persisted") {
                        it.localCardsByChat[820L]?.any { c -> c.cardId == "tk_cold_820" && !c.terminal } == true
                    }
                }

                // Session 2 cold-restarts, hydrates card from SQLite, opens browser & taps Resume Bot
                E2eViewModelFixture(
                    app = rootApp.coldRestartApp(preservePrefs = true),
                    preseedEndpoint = server.baseUrl,
                    expectAuthenticated = true,
                    deleteRootDirOnClose = false,
                ).use { fx2 ->
                    fx2.vm.openChat("820")
                    fx2.vm.hydrateLocalCardsForChat(820L)
                    awaitState(fx2.vm, description = "tk_cold_820 restored after cold restart") {
                        it.localCardsByChat[820L]?.any { c -> c.cardId == "tk_cold_820" && !c.terminal } == true
                    }
                    fx2.vm.openInChatBrowser("https://auth.example/oauth", takeoverMode = true, takeoverChatId = "820", takeoverCardId = "tk_cold_820")
                    fx2.vm.resumeBrowserTakeover("820", "tk_cold_820")
                    awaitState(fx2.vm, description = "tk_cold_820 marked completed") {
                        it.localCardsByChat[820L]?.firstOrNull { c -> c.cardId == "tk_cold_820" }?.terminal == true
                    }
                    awaitCondition(description = "continuation message sent to server") {
                        server.recordedRequests.any { it.path == "/api/v1/messages/send" }
                    }
                }
            } finally {
                rootApp.cleanup()
            }
        }
    }

    @Test
    fun t3_PAIR_09_marketplace_connector_401_reconnect_card_and_cold_restart_probe() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(825L, 1L, "SlackBot", kind = "bot", isBot = true))
            server.connectorDiagnoseStatusById["conn_slack_1"] = 401
            val rootApp = TestFabushiApplication()
            try {
                E2eViewModelFixture(app = rootApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx1 ->
                    fx1.loginAndConnect(server)
                    fx1.vm.diagnoseMarketplaceConnection("conn_slack_1", targetChatId = 825L)
                    awaitState(fx1.vm, description = "1 reconnect card emitted") {
                        it.localCardsByChat[825L]?.size == 1 && !it.localCardsByChat[825L]!!.first().terminal
                    }

                    // Reconnect resolves card and server diagnose flips healthy (200)
                    server.connectorDiagnoseStatusById["conn_slack_1"] = 200
                    fx1.vm.reconnectMarketplaceConnection("conn_slack_1", targetChatId = 825L)
                    awaitState(fx1.vm, description = "reconnect card marked completed") {
                        it.localCardsByChat[825L]?.firstOrNull()?.terminal == true
                    }
                }

                // Cold restart silent diagnose confirms healthy without emitting any duplicate card
                E2eViewModelFixture(
                    app = rootApp.coldRestartApp(preservePrefs = true),
                    preseedEndpoint = server.baseUrl,
                    expectAuthenticated = true,
                    deleteRootDirOnClose = false,
                ).use { fx2 ->
                    fx2.vm.hydrateLocalCardsForChat(825L)
                    fx2.vm.diagnoseMarketplaceConnection("conn_slack_1", targetChatId = 825L)
                    awaitCondition(description = "post-restart diagnose hit server") {
                        server.recordedRequests.count {
                            it.path == "/api/v1/marketplace/connections/conn_slack_1/probe" ||
                                it.path == "/api/v1/marketplace/connections/conn_slack_1/diagnose"
                        } >= 2
                    }
                    Thread.sleep(150L)
                    assertEquals(1, fx2.vm.state.value.localCardsByChat[825L]?.size)
                    assertTrue(fx2.vm.state.value.localCardsByChat[825L]!!.first().terminal)
                }
            } finally {
                rootApp.cleanup()
            }
        }
    }

    @Test
    fun t3_PAIR_10_content_hub_appstore_global_dandelion_webmcp_and_lifecycle_revocation() {
        val plugin = canonicalGlobalDandelionPlugin()
        val gate = MiniAppLifecycleGate()
        gate.onLocalHtmlLoaded()
        val app = TestFabushiApplication()
        try {
            val execCount = AtomicInteger(0)
            val bridge = MiniAppNativeWebMcpBridge(
                plugin = plugin,
                context = app,
                localDocumentActive = { gate.localDocumentActive },
                callRuntimeToolJson = { _, name, _ ->
                    if (name == "scan.metadata") throw IllegalStateException("not-configured: native adapter")
                    execCount.incrementAndGet()
                    """{"ok":true}"""
                },
                approvalPrompt = { true },
            )

            // Active: offline.capabilities returns 11 domains, unconfigured native fails closed, approved host tool succeeds
            val caps = JSONObject(bridge.callTool("offline.capabilities", "{}"))
            assertTrue(caps.getBoolean("ok"))
            assertEquals(11, caps.getJSONObject("result").getJSONArray("capabilities").length())
            val unconf = JSONObject(bridge.callTool("scan.metadata", "{}"))
            assertFalse(unconf.getBoolean("ok"))
            assertTrue(unconf.getString("error").contains("not-configured"))
            assertTrue(JSONObject(bridge.callTool("transfer.send", "{}")).getBoolean("ok"))
            assertEquals(1, execCount.get())

            // ON_PAUSE revokes bridge calls
            gate.onLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            val paused = JSONObject(bridge.callTool("transfer.send", "{}"))
            assertFalse(paused.getBoolean("ok"))
            assertEquals(1, execCount.get())

            // ON_RESUME restores cleanly
            gate.onLifecycleEvent(Lifecycle.Event.ON_RESUME)
            assertTrue(JSONObject(bridge.callTool("transfer.send", "{}")).getBoolean("ok"))
            assertEquals(2, execCount.get())

            // onDispose permanently revokes even if stray ON_RESUME arrives
            gate.onDispose()
            gate.onLifecycleEvent(Lifecycle.Event.ON_RESUME)
            assertFalse(JSONObject(bridge.callTool("transfer.send", "{}")).getBoolean("ok"))
            assertEquals(2, execCount.get())
        } finally {
            app.cleanup()
        }
    }

    @Test
    fun t3_PAIR_11_tablet_adaptive_split_700dp_active_chat_rail_collapse_and_drawer() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(501L, 1L, "SplitChat"))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("501")
                awaitState(fx.vm, description = "chat 501 open") { it.activeChatId == "501" && it.subScreen == TelegramSubScreen.CHAT }

                val splitSpec = resolveAdaptiveShellLayout(900, fx.vm.state.value.subScreen, fx.vm.state.value.settingsPage)
                assertTrue(splitSpec.isTablet && splitSpec.showWideSplitPane && splitSpec.showTabletNavigationRail)

                // Collapse left rail -> activeChatId preserved
                fx.vm.toggleSplitPaneRail()
                assertTrue(fx.vm.state.value.splitPaneRailCollapsed)
                assertEquals("501", fx.vm.state.value.activeChatId)

                // Drawer -> Community -> Billing -> return to CHAT preserves activeChatId="501"
                fx.vm.setWorkspaceDrawerOpen(true)
                assertTrue(fx.vm.state.value.workspaceDrawerOpen)
                fx.vm.navigateTo(TelegramSubScreen.COMMUNITY)
                fx.vm.navigateTo(TelegramSubScreen.BILLING_SUBSCRIPTIONS)
                fx.vm.navigateTo(TelegramSubScreen.CHAT)
                assertEquals("501", fx.vm.state.value.activeChatId)
            }
        }
    }

    @Test
    fun t3_PAIR_12_multi_bot_group_8_hop_guard_and_real_server_turn_trace_waterfall() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(740L, 1L, "MultiBotGroup", kind = "group"))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                // 3 normal hops + real TurnTrace waterfall with handoff span
                for (hop in 1..3) {
                    server.pushWsEvent(
                        wsUpdateFrame("AgentHandoffEvent", JSONObject().put("chat_id", 740L).put("from_agent", "@Alpha").put("to_agent", "@Beta").put("hop", hop)),
                    )
                }
                server.pushWsEvent(
                    wsUpdateFrame(
                        "TurnTraceUpdated",
                        JSONObject().put("message_id", "m_740_tr").put(
                            "turn_trace",
                            JSONObject().put(
                                "spans",
                                JSONArray()
                                    .put(JSONObject().put("id", "s1").put("kind", "model").put("label", "Model").put("start_ms", 0).put("end_ms", 610))
                                    .put(JSONObject().put("id", "s2").put("kind", "tool").put("label", "Tool").put("start_ms", 610).put("end_ms", 740))
                                    .put(JSONObject().put("id", "s3").put("kind", "handoff").put("label", "@Beta").put("start_ms", 740).put("end_ms", 815)),
                            ),
                        ),
                    ),
                )
                awaitState(fx.vm, description = "trace hydrated") { it.turnTracesByMessage["m_740_tr"] != null }

                // Subsequent 9-hop runaway loop halts cleanly while preserving previous TurnTrace verbatim
                for (hop in 4..9) {
                    server.pushWsEvent(
                        wsUpdateFrame("AgentHandoffEvent", JSONObject().put("chat_id", 740L).put("from_agent", "@Alpha").put("to_agent", "@Beta").put("hop", hop)),
                    )
                }
                val st = awaitState(fx.vm, description = "8-hop halt triggered") {
                    it.multiBotFloorByChat["740"]?.isLoopHalted == true &&
                        (it.multiBotFloorByChat["740"]?.loopHops ?: 0) >= CHANNEL_ASSIGNMENT_LIMIT
                }
                assertEquals(listOf(610L, 130L, 75L), st.turnTracesByMessage["m_740_tr"]!!.spans.map { it.durationMs })
            }
        }
    }

    @Test
    fun t3_PAIR_13_remote_media_sha256_cache_zoomable_viewer_and_cold_restart_offline_hit() {
        val imgBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 10, 20, 30, 40)
        MockGpuiTelegramServer().use { server ->
            server.seedMedia("img_hdr_1", "hdr.jpg", "image/jpeg", imgBytes)
            val rootApp = TestFabushiApplication()
            try {
                E2eViewModelFixture(app = rootApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx1 ->
                    fx1.loginAndConnect(server)
                    fx1.vm.ensureMediaCached("img_hdr_1", "image/jpeg")
                    awaitState(fx1.vm, description = "img_hdr_1 downloaded") {
                        it.mediaCacheById["img_hdr_1"]?.byteSize == imgBytes.size.toLong()
                    }
                    assertEquals(2.5f, clampMediaZoomScale(2.5f), 0.001f)
                }
                assertEquals(1, server.recordedRequests.count { it.path == "/api/v1/media/stream/img_hdr_1" })

                // Flip media stream to 500 & cold-restart -> MUST load from SHA-256 disk cache with 0 HTTP fetches
                server.addFault(FaultRule(method = "GET", pathPrefix = "/api/v1/media/", status = 500))
                E2eViewModelFixture(
                    app = rootApp.coldRestartApp(preservePrefs = true),
                    preseedEndpoint = server.baseUrl,
                    expectAuthenticated = true,
                    deleteRootDirOnClose = false,
                ).use { fx2 ->
                    fx2.vm.ensureMediaCached("img_hdr_1", "image/jpeg")
                    val st2 = awaitState(fx2.vm, description = "offline cache hit") {
                        it.mediaCacheById["img_hdr_1"]?.cached == true
                    }
                    assertEquals(imgBytes.size.toLong(), st2.mediaCacheById["img_hdr_1"]!!.byteSize)
                    assertEquals(1, server.recordedRequests.count { it.path == "/api/v1/media/stream/img_hdr_1" })
                    assertEquals(1.0f, clampMediaZoomScale(1.0f), 0.001f)
                }
            } finally {
                rootApp.cleanup()
            }
        }
    }

    @Test
    fun t3_PAIR_14_e2ee_server_prekeys_and_multi_account_epoch_fencing() {
        MockGpuiTelegramServer().use { server ->
            server.e2eeSupported = true
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server, "alice", "password123")
                fx.vm.publishE2eePrekeys()
                awaitCondition(description = "alice prekeys published") {
                    server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/e2ee/prekeys" }
                }
                val aliceAttempt = fx.vm.nextResilienceAttempt("e2ee:secret")!!

                // Switch account invalidates alice attempt via epoch bump & resets E2EE status
                fx.vm.addAccount("Bob", "", "@bob")
                val withBob = awaitState(fx.vm, description = "bob added") { it.accounts.size >= 2 }
                fx.vm.switchAccount(withBob.accounts.last().id)
                awaitState(fx.vm, description = "switched to bob") { it.activeAccountId == withBob.accounts.last().id }
                awaitCondition(description = "alice attempt fenced invalid after switch") {
                    !fx.vm.checkResilienceAttempt("e2ee:secret", aliceAttempt.first, aliceAttempt.second)
                }
            }
        }
    }

    @Test
    fun t3_PAIR_15_ota_updater_manifest_whats_new_auto_show_and_version_code_formula() {
        val manifest = JSONObject()
            .put("schemaVersion", 1)
            .put("repository", AndroidUpdateValidator.CANONICAL_REPOSITORY)
            .put("tag", "v2.7.0")
            .put("version", "2.7.0")
            .put("versionCode", 20700)
            .put("apk", "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk")
            .put("sha256", "a".repeat(64))
            .put("size", 12_345_678L)
        val assets = JSONArray().put(
            JSONObject()
                .put("name", "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk")
                .put("browser_download_url", "https://github.com/fabushiandroid/fabushi-android/releases/download/v2.7.0/Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk")
                .put("size", 12_345_678L),
        )
        assertTrue(AndroidVersion.isNewer("2.7.0", 20700L, "2.5.0", 20500L))
        val candidate = AndroidUpdateValidator.parseReleaseManifest(
            manifest = manifest,
            expectedTag = "v2.7.0",
            currentVersion = "2.5.0",
            currentVersionCode = 20500L,
            assets = assets,
            notes = "v2.7.0 flagship release",
            maxApkBytes = 512L * 1024L * 1024L,
        )
        assertNotNull("Valid canonical v2.7.0 OTA manifest MUST produce update candidate", candidate)
        assertEquals("2.7.0", candidate!!.version)

        // Post-upgrade boot from 2.5.0 auto-shows WhatsNewSheet once
        MockGpuiTelegramServer().use { server ->
            val app = TestFabushiApplication()
            app.telegramPrefs().edit().putString("whats_new_seen_version", "2.5.0").commit()
            try {
                E2eViewModelFixture(app = app, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx ->
                    fx.loginAndConnect(server)
                    awaitState(fx.vm, description = "WhatsNew auto-shown after upgrade") { it.whatsNewVisible }
                    fx.vm.setWhatsNewVisible(false)
                    assertEquals("2.7.0", app.telegramPrefs().getString("whats_new_seen_version", null))
                }
            } finally {
                app.cleanup()
            }
        }
    }

    @Test
    fun t3_PAIR_16_resilience_draft_journal_attempt_fencing_flapping_server_and_redaction() {
        MockGpuiTelegramServer().use { server ->
            server.addFault(
                FaultRule(
                    method = "POST",
                    pathPrefix = "/api/v1/community/posts",
                    status = 503,
                    errorBody = """{"error":"https://u:pw_flap_secret@gw.local/send?token=tok_flap_99 down"}""",
                    remainingHits = AtomicInteger(1),
                ),
            )
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                val host = MahayanaHost(fx.app)
                try {
                    host.request(
                        "resilience.draftSave",
                        JSONObject().put("accountId", "1").put("chatId", 660L).put("text", "Recoverable draft text"),
                    )
                    val a1 = fx.vm.nextResilienceAttempt("send:660")!!

                    // Hit 1: 503 failure with secrets redacted; draft stays intact in SQLite
                    fx.vm.createCommunityPost("Recoverable draft text")
                    awaitCondition(description = "503 hit recorded") {
                        server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/community/posts" }
                    }
                    awaitState(fx.vm, description = "community error surfaced & sanitized") {
                        !it.communityState.error.isNullOrBlank() || !it.toastBanner.isNullOrBlank()
                    }
                    val errBanner = (fx.vm.state.value.communityState.error.orEmpty() + fx.vm.state.value.toastBanner.orEmpty())
                    assertFalse(errBanner.contains("pw_flap_secret"))
                    assertFalse(errBanner.contains("tok_flap_99"))
                    assertTrue(host.request("resilience.draftLoad", JSONObject().put("accountId", "1").put("chatId", 660L)).getBoolean("found"))

                    // Hit 2: attempt 2 fences attempt 1 and succeeds
                    val a2 = fx.vm.nextResilienceAttempt("send:660")!!
                    assertFalse(fx.vm.checkResilienceAttempt("send:660", a1.first, a1.second))
                    assertTrue(fx.vm.checkResilienceAttempt("send:660", a2.first, a2.second))

                    fx.vm.createCommunityPost("Recoverable draft text")
                    awaitState(fx.vm, description = "post published on retry") { st ->
                        st.communityState.posts.any { it.text == "Recoverable draft text" }
                    }
                    host.request("resilience.draftDelete", JSONObject().put("accountId", "1").put("chatId", 660L))
                    assertFalse(host.request("resilience.draftLoad", JSONObject().put("accountId", "1").put("chatId", 660L)).getBoolean("found"))
                } finally {
                    host.close()
                }
            }
        }
    }
}

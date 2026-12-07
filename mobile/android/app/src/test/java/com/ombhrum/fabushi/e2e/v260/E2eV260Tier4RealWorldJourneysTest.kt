package com.ombhrum.fabushi.e2e.v260

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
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
import com.ombhrum.fabushi.miniAppAccountProjection
import com.ombhrum.fabushi.telegram.BotAvatarEditorDraft
import com.ombhrum.fabushi.telegram.CHANNEL_ASSIGNMENT_LIMIT
import com.ombhrum.fabushi.telegram.ChatDetailPreferences
import com.ombhrum.fabushi.telegram.CommunityEmbedModel
import com.ombhrum.fabushi.telegram.CommunityThemeMode
import com.ombhrum.fabushi.telegram.ContextCompactionStatus
import com.ombhrum.fabushi.telegram.GlobalSearchFilter
import com.ombhrum.fabushi.telegram.NowPlayingTrackState
import com.ombhrum.fabushi.telegram.OpenBotBackdropScene
import com.ombhrum.fabushi.telegram.PlushShape
import com.ombhrum.fabushi.telegram.RichMarkdownBlock
import com.ombhrum.fabushi.telegram.TelegramMessageItem
import com.ombhrum.fabushi.telegram.TelegramSubScreen
import com.ombhrum.fabushi.telegram.TelegramThemePreset
import com.ombhrum.fabushi.telegram.TelegramThemeSettings
import com.ombhrum.fabushi.telegram.evaluateCommunityPostPolicy
import com.ombhrum.fabushi.telegram.isSafeInChatBrowserUrl
import com.ombhrum.fabushi.telegram.isZeroOrNegativeBalance
import com.ombhrum.fabushi.telegram.parseCatalogMusicTrack
import com.ombhrum.fabushi.telegram.parseCommunityEmbed
import com.ombhrum.fabushi.telegram.parseCommunityRichTextSpans
import com.ombhrum.fabushi.telegram.parseMarkdownBlocks
import com.ombhrum.fabushi.telegram.partitionOrcaInboxDisplay
import com.ombhrum.fabushi.telegram.processComposerInputChange
import com.ombhrum.fabushi.telegram.resolveChatBubbleColors
import com.ombhrum.fabushi.telegram.resolveCommunityColorScheme
import com.ombhrum.fabushi.telegram.resolveTelegramPalette
import com.ombhrum.fabushi.telegram.resolveWashedBackdropColor
import com.ombhrum.fabushi.telegram.wcagContrastRatio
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
 * Tier 4 — Real-World End-User Journeys (EXACT 10 Concrete Multi-Feature Journeys:
 * `T4-JOURNEY-01` .. `T4-JOURNEY-10`).
 */
class E2eV260Tier4RealWorldJourneysTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun t4_JOURNEY_01_cold_start_onboarding_theme_custom_json_plush_local_card_and_cold_restart() {
        MockGpuiTelegramServer().use { server ->
            server.seedBot(
                MockGpuiTelegramServer.MockBot(
                    botUserId = 901L,
                    ownerUserId = 1L,
                    agentId = "agent-muse-j01",
                    username = "MuseBot",
                    displayName = "MuseBot",
                    botToken = "tok_muse_j01",
                    avatarShape = "squircle",
                    avatarColor = "sky",
                    companionChatId = 901L,
                ),
            )
            server.seedChat(MockGpuiTelegramServer.MockChat(901L, 1L, "MuseBot", kind = "bot", isBot = true, peerUserId = 901L))

            val rootApp = TestFabushiApplication()
            try {
                // Session 1: Auth + Theme/Custom JSON/Backdrop + Plush Draft Cancel then Save + Message + Local Card
                E2eViewModelFixture(app = rootApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx1 ->
                    fx1.loginAndConnect(server, "alice", "password123")
                    val hydrated = awaitState(fx1.vm, description = "MuseBot hydrated") {
                        it.fabushiBots.any { b -> b.agentId == "agent-muse-j01" }
                    }
                    val bot = hydrated.fabushiBots.first { it.agentId == "agent-muse-j01" }

                    // Switch theme mode + jellyfish backdrop + see-through bubbles + custom JSON theme
                    val customJson = JSONObject()
                        .put("id", "j01-obsidian")
                        .put("name", "J01 Obsidian")
                        .put("appearance", "dark")
                        .put("canvas", "#1a1a1a").put("frame", "#0d0d0d").put("sidebar", "#141414")
                        .put("surface", "#212121").put("text", "#ffffff").put("textMuted", "#979797")
                        .put("border", "#333335").put("accent", "#007cf7").put("accentForeground", "#ffffff")
                        .put("success", "#31cf76").put("warning", "#ff9412").put("danger", "#fd2f3b")
                        .toString()
                    assertTrue(fx1.vm.validateCustomThemeJson(customJson).getOrThrow().getBoolean("valid"))
                    fx1.vm.saveCustomThemeJson(customJson, "j01-obsidian")
                    fx1.vm.updateThemeSettings {
                        it.copy(
                            preset = TelegramThemePreset.NIGHT_TINTED,
                            backdropScene = OpenBotBackdropScene.JELLYFISH,
                            chatDetails = it.chatDetails.copy(seeThroughBubbles = true),
                        )
                    }
                    val palette = resolveTelegramPalette(fx1.vm.state.value.themeSettings)
                    val washed = resolveWashedBackdropColor(OpenBotBackdropScene.JELLYFISH, true, 0.55f, 0.62f)
                    val (bBg, bFg) = resolveChatBubbleColors(palette.primaryAccent, washed, true, seeThrough = true)
                    assertTrue(wcagContrastRatio(bFg, bBg.compositeOver(washed)) >= 4.5)

                    // BotAvatarEditorDraft: first cancel (E18 live untouched), then save pentagone/violet
                    val baseDraft = BotAvatarEditorDraft.fromSaved(bot.username, bot.avatarShape, bot.avatarColor, bot.avatarExpression)
                    val cancelledDraft = baseDraft.withShape(PlushShape.CARRE)
                    assertTrue(cancelledDraft.hasUnsavedChanges(baseDraft))
                    assertEquals("squircle", fx1.vm.state.value.fabushiBots.first { it.botUserId == bot.botUserId }.avatarShape)

                    val savedDraft = baseDraft.withShape(PlushShape.PENTAGONE).withColorChoice("violet")
                    fx1.vm.patchFabushiBot(bot.botUserId.toString(), avatarShape = savedDraft.shape.wireId, avatarColor = savedDraft.resolvedWireColor())
                    awaitState(fx1.vm, description = "bot saved pentagone") { st ->
                        st.fabushiBots.firstOrNull { it.botUserId == bot.botUserId }?.avatarShape == "pentagone"
                    }

                    // Send message & anchor QrLogin local assist card
                    fx1.vm.openChat("901")
                    fx1.vm.sendComposerMessage("901", "Begin onboarding")
                    awaitCondition(description = "onboarding msg received by server") {
                        server.recordedRequests.any { it.path == "/api/v1/messages/send" && it.body.contains("Begin onboarding") }
                    }
                    fx1.vm.upsertLocalCard(901L, "QrLogin", JSONObject().put("qrUrl", "https://connect.ombhrum.com/qr/j01"), cardId = "card_j01", anchorRemoteMsgId = 1001L)
                    awaitState(fx1.vm, description = "card_j01 persisted") {
                        it.localCardsByChat[901L]?.any { c -> c.cardId == "card_j01" } == true &&
                            it.customThemes.any { t -> t.id == "j01-obsidian" }
                    }
                }

                // Session 2: Full cold restart restores everything + zero plaintext password on disk
                E2eViewModelFixture(
                    app = rootApp.coldRestartApp(preservePrefs = true),
                    preseedEndpoint = server.baseUrl,
                    expectAuthenticated = true,
                    deleteRootDirOnClose = false,
                ).use { fx2 ->
                    fx2.vm.refreshCustomThemes()
                    fx2.vm.hydrateLocalCardsForChat(901L)
                    val restored = awaitState(fx2.vm, description = "cold restart hydrated all journey 01 state") { st ->
                        st.isAuthenticated &&
                            st.customThemes.any { it.id == "j01-obsidian" } &&
                            st.localCardsByChat[901L]?.any { it.cardId == "card_j01" } == true &&
                            st.fabushiBots.any { it.agentId == "agent-muse-j01" && it.avatarShape == "pentagone" }
                    }
                    assertEquals(OpenBotBackdropScene.JELLYFISH, restored.themeSettings.backdropScene)
                    assertTrue(restored.themeSettings.chatDetails.seeThroughBubbles)
                    assertNoPlaintextSecretsOnDisk(fx2, "password123")
                }
            } finally {
                rootApp.cleanup()
            }
        }
    }

    @Test
    fun t4_JOURNEY_02_multi_account_switch_async_passcode_lock_and_stale_callback_isolation() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(1001L, 1L, "Alice Private"))
            val rootApp = TestFabushiApplication()
            try {
                E2eViewModelFixture(app = rootApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx1 ->
                    fx1.loginAndConnect(server, "alice", "password123")
                    awaitState(fx1.vm, description = "alice chat 1001") { it.chats.any { c -> c.id == "1001" } }
                    fx1.vm.upsertLocalCard(1001L, "QrLogin", JSONObject().put("qrUrl", "https://a/1"), cardId = "card_a1")
                    awaitState(fx1.vm, description = "card_a1 saved") { it.localCardsByChat[1001L]?.any { c -> c.cardId == "card_a1" } == true }

                    // Passcode lock -> wrong PIN rejected -> valid PIN unlocks asynchronously
                    fx1.vm.configurePasscode("314159")
                    awaitState(fx1.vm, description = "passcode set") { it.passcodeConfigured }
                    fx1.vm.lockAppNow()
                    assertTrue(fx1.vm.state.value.passcodeLocked)
                    assertFalse(runBlocking { fx1.vm.verifyPasscode("000000") })
                    assertTrue(runBlocking { fx1.vm.verifyPasscode("314159") })
                    assertFalse(fx1.vm.state.value.passcodeLocked)

                    // Add bob + inject 450ms delayed chats refresh for alice + switch to bob immediately
                    fx1.vm.addAccount("Bob", "", "@bob")
                    val withBob = awaitState(fx1.vm, description = "bob account added") { it.accounts.size >= 2 }
                    val bobAccId = withBob.accounts.last().id
                    server.addFault(FaultRule(method = "GET", pathPrefix = "/api/v1/chats", status = 0, delayMs = 450L, remainingHits = AtomicInteger(1)))
                    fx1.vm.refreshAllFromHost()
                    fx1.vm.switchAccount(bobAccId)
                    awaitState(fx1.vm, description = "switched to bob & alice local cards wiped") {
                        it.activeAccountId == bobAccId && it.localCardsByChat[1001L].isNullOrEmpty()
                    }
                    Thread.sleep(550L)
                    assertEquals(bobAccId, fx1.vm.state.value.activeAccountId)
                    assertTrue(fx1.vm.state.value.localCardsByChat[1001L].isNullOrEmpty())
                }

                // Cold restart enforces passcode lock fail-closed, then unlocks cleanly
                E2eViewModelFixture(
                    app = rootApp.coldRestartApp(preservePrefs = true),
                    preseedEndpoint = server.baseUrl,
                    expectAuthenticated = true,
                    deleteRootDirOnClose = false,
                ).use { fx2 ->
                    assertTrue("Cold restart MUST remain locked fail-closed", fx2.vm.state.value.passcodeLocked)
                    assertTrue(runBlocking { fx2.vm.verifyPasscode("314159") })
                    assertFalse(fx2.vm.state.value.passcodeLocked)
                    assertNoPlaintextSecretsOnDisk(fx2, "314159")
                }
            } finally {
                rootApp.cleanup()
            }
        }
    }

    @Test
    fun t4_JOURNEY_03_realtime_ws_unknown_chat_search_jump_markdown_media_voice_translate_schedule() {
        val imgBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4, 5, 6)
        val voiceBytes = ByteArray(1024) { (it % 241).toByte() }
        MockGpuiTelegramServer().use { server ->
            server.serverTranslateEnabled = true
            server.seedMedia("img_970", "shot.png", "image/png", imgBytes)
            server.seedMedia("voice_970", "note.m4a", "audio/mp4", voiceBytes)

            val rootApp = TestFabushiApplication()
            try {
                E2eViewModelFixture(app = rootApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx1 ->
                    fx1.loginAndConnect(server)
                    server.seedChat(MockGpuiTelegramServer.MockChat(970L, 1L, "Field Team"))

                    val gfmTable = "| ColA | ColB |\n|---|---|\n| 1 | zen |"
                    assertTrue(parseMarkdownBlocks(gfmTable).any { it is RichMarkdownBlock.Table })

                    val frames = listOf(
                        JSONObject().put("id", 9701L).put("chat_id", 970L).put("sender_id", 2L).put("sender_name", "Bob").put("text", gfmTable).put("content_type", "text").put("date_ms", 10_001L),
                        JSONObject().put("id", 9702L).put("chat_id", 970L).put("sender_id", 2L).put("sender_name", "Bob").put("text", "zen photo").put("content_type", "photo").put("file_id", "img_970").put("mime_type", "image/png").put("date_ms", 10_002L),
                        JSONObject().put("id", 9703L).put("chat_id", 970L).put("sender_id", 2L).put("sender_name", "Bob").put("text", "zen voice").put("content_type", "voice").put("file_id", "voice_970").put("mime_type", "audio/mp4").put("date_ms", 10_003L),
                    )
                    server.seedMessage(MockGpuiTelegramServer.MockMessage(9701L, 970L, 2L, "Bob", gfmTable, "text", 10_001L))
                    server.seedMessage(MockGpuiTelegramServer.MockMessage(9702L, 970L, 2L, "Bob", "zen photo", "photo", 10_002L, fileId = "img_970", mimeType = "image/png"))
                    server.seedMessage(MockGpuiTelegramServer.MockMessage(9703L, 970L, 2L, "Bob", "zen voice", "voice", 10_003L, fileId = "voice_970", mimeType = "audio/mp4"))
                    frames.forEach { msgObj ->
                        server.pushWsEvent(wsUpdateFrame("NewMessage", JSONObject().put("chat_id", 970L).put("message", msgObj)))
                    }
                    awaitState(fx1.vm, description = "unknown chat 970 arrived with unread 3") { st ->
                        st.chats.firstOrNull { it.id == "970" }?.unreadCount == 3 &&
                            (st.messagesByChat["970"]?.size ?: 0) == 3
                    }

                    // Global search jump + non-destructive in-chat search cycling
                    fx1.vm.setGlobalSearch(true, "zen", GlobalSearchFilter.MEDIA)
                    fx1.vm.openChat("970", jumpToMessageId = "9702")
                    fx1.vm.setInChatSearch(true, "zen")
                    assertEquals(3, fx1.vm.state.value.messagesByChat["970"]?.size)
                    assertEquals(3, fx1.vm.state.value.inChatSearchState.matchCount)
                    fx1.vm.nextInChatSearchMatch()
                    fx1.vm.prevInChatSearchMatch()

                    // Download photo + play voice at 1.5x + translate + schedule
                    fx1.vm.ensureMediaCached("img_970", "image/png")
                    awaitState(fx1.vm, description = "img_970 cached") { it.mediaCacheById["img_970"]?.byteSize == imgBytes.size.toLong() }
                    assertEquals(2.5f, clampMediaZoomScale(2.5f), 0.001f)

                    val voiceMsg = TelegramMessageItem("9703", "970", "2", "Bob", "", contentType = "voice", outgoing = false, time = "10:00", durationSeconds = 8, mediaBlobId = "voice_970", mediaMimeType = "audio/mp4")
                    fx1.vm.playOrToggleAudioMessage(voiceMsg)
                    awaitState(fx1.vm, description = "voice_970 playing") { it.audioPlayback.active && !it.audioPlayback.loading }
                    fx1.vm.cycleAudioSpeed()
                    assertEquals(1.5f, fx1.vm.state.value.audioPlayback.speedMultiplier, 0.01f)
                    fx1.vm.stopAudioPlayback()

                    fx1.vm.translateMessage("970", "9701")
                    awaitState(fx1.vm, description = "9701 translated") { !it.messagesByChat["970"]?.firstOrNull { m -> m.id == "9701" }?.translatedText.isNullOrBlank() }
                    fx1.vm.sendScheduledMessage("970", "Follow up tomorrow", System.currentTimeMillis() + 3_600_000L)
                    awaitCondition(description = "scheduled message sent") {
                        server.recordedRequests.any {
                            it.method == "POST" && (
                                it.path == "/api/v1/chats/970/scheduled" ||
                                    (it.path == "/api/v1/chats/970/messages" && (it.bodyJsonOrNull()?.has("scheduled_at_ms") == true))
                                )
                        }
                    }
                }

                // Cold restart with /media/stream/ returning 500 -> disk cache hits offline!
                server.addFault(FaultRule(method = "GET", pathPrefix = "/api/v1/media/", status = 500))
                E2eViewModelFixture(
                    app = rootApp.coldRestartApp(preservePrefs = true),
                    preseedEndpoint = server.baseUrl,
                    expectAuthenticated = true,
                    deleteRootDirOnClose = false,
                ).use { fx2 ->
                    fx2.vm.ensureMediaCached("img_970", "image/png")
                    fx2.vm.ensureMediaCached("voice_970", "audio/mp4")
                    awaitState(fx2.vm, description = "offline cache hits for img_970 & voice_970") { st ->
                        st.mediaCacheById["img_970"]?.cached == true && st.mediaCacheById["voice_970"]?.cached == true
                    }
                }
            } finally {
                rootApp.cleanup()
            }
        }
    }

    @Test
    fun t4_JOURNEY_04_mika_on_device_fusion_model_role_main_chat_plan_ask_ui_turn_trace_tasks() {
        MockGpuiTelegramServer().use { server ->
            PureJvmMikaFixture("t4-journey-04-").use { mika ->
                // 1. Sync Magpie API key -> ModelRole.Main bound to gpt-5.2
                mika.bridge.syncMagpieProviderKey("openai", "OpenAI", "openai_compat", "https://api.ex/v1", "gpt-5.2", "sk-j04-key-12345")
                assertEquals("gpt-5.2", mika.store.configFor(ModelRole.Main)?.model)
                assertTrue(mika.bridge.currentSnapshot().hasMainModel)

                val channel = TelegramMikaChannel()
                val receivedInputs = mutableListOf<ChannelInput>()
                channel.start(ChannelInputSink { receivedInputs += it })
                val peer = ChannelPeer(TelegramMikaChannel.ID, "user:1", "mika-740")
                runBlocking {
                    channel.send(peer, Delivery.Ask("d-j4", "mika-740", "live-j4-ask", Delivery.Ask.Kind.Confirm, "Toggle Wi-Fi?"))
                }

                E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                    fx.loginAndConnect(server)
                    // 2. Active 3-milestone plan + background task + ask_ui confirmation
                    fx.vm.createServerBackgroundTask("Mika Phone Run", "Toggle Wi-Fi")
                    server.pushWsEvent(
                        wsUpdateFrame(
                            "ChatPlanUpdated",
                            JSONObject().put("chat_id", 740L).put(
                                "chat_plan",
                                JSONObject().put("plan_id", "mika-j04").put(
                                    "steps",
                                    JSONArray()
                                        .put(JSONObject().put("id", "1").put("text", "Inspect screen").put("status", "done"))
                                        .put(JSONObject().put("id", "2").put("text", "Confirm tap").put("status", "in_progress"))
                                        .put(JSONObject().put("id", "3").put("text", "Confirm state").put("status", "pending")),
                                ),
                            ),
                        ),
                    )
                    awaitState(fx.vm, description = "plan + background task running") {
                        it.chatPlansByChat[740L]?.collapsed == false && it.backgroundTasks.any { t -> t.status.isActive }
                    }

                    // 3. Reject stale askId, approve live askId
                    assertFalse(runBlocking { channel.resolveConfirmationForThread("mika-740", true, "spoofed-ask") })
                    assertTrue(runBlocking { channel.resolveConfirmationForThread("mika-740", true, "live-j4-ask") })

                    // 4. Final TurnTrace + all 3 milestones done + stop background task
                    server.pushWsEvent(
                        wsUpdateFrame(
                            "TurnTraceUpdated",
                            JSONObject().put("message_id", "m_j04_done").put(
                                "turn_trace",
                                JSONObject().put(
                                    "spans",
                                    JSONArray()
                                        .put(JSONObject().put("id", "sp1").put("kind", "model").put("label", "gpt-5.2").put("start_ms", 0).put("end_ms", 512))
                                        .put(JSONObject().put("id", "sp2").put("kind", "tool").put("label", "mika.tap").put("start_ms", 512).put("end_ms", 620)),
                                ),
                            ),
                        ),
                    )
                    server.pushWsEvent(
                        wsUpdateFrame(
                            "ChatPlanUpdated",
                            JSONObject().put("chat_id", 740L).put(
                                "chat_plan",
                                JSONObject().put("plan_id", "mika-j04").put(
                                    "steps",
                                    JSONArray()
                                        .put(JSONObject().put("id", "1").put("text", "Inspect screen").put("status", "done"))
                                        .put(JSONObject().put("id", "2").put("text", "Confirm tap").put("status", "done"))
                                        .put(JSONObject().put("id", "3").put("text", "Confirm state").put("status", "done")),
                                ),
                            ),
                        ),
                    )
                    val taskId = fx.vm.state.value.backgroundTasks.first().id
                    fx.vm.stopBackgroundTask(taskId)
                    val done = awaitState(fx.vm, description = "plan collapsed + real trace present") {
                        it.chatPlansByChat[740L]?.collapsed == true && it.turnTracesByMessage["m_j04_done"] != null
                    }
                    assertEquals(listOf(512L, 108L), done.turnTracesByMessage["m_j04_done"]!!.spans.map { it.durationMs })
                }
            }
        }
    }

    @Test
    fun t4_JOURNEY_05_browser_takeover_connector_401_reconnect_orca_approval_and_cold_restart() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(830L, 1L, "OpsBot", kind = "bot", isBot = true))
            server.connectorDiagnoseStatusById["conn_gh_j05"] = 401
            val rootApp = TestFabushiApplication()
            try {
                E2eViewModelFixture(app = rootApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx1 ->
                    fx1.loginAndConnect(server)
                    // 1. Orca "Needs You" pending approval visible unhidden & approved
                    fx1.vm.refreshRoutinesAndTasks()
                    awaitState(fx1.vm, description = "approval appr-1 hydrated") { it.routinesTasks.approvals.any { a -> a.id == "appr-1" } }
                    fx1.vm.refreshOrcaInbox()
                    val part = partitionOrcaInboxDisplay(fx1.vm.state.value.orcaInboxState)
                    val appr = part.visibleNeedsYou.first { it.approvalId == "appr-1" }
                    fx1.vm.handleOrcaInboxDecision(appr, approved = true)
                    awaitCondition(description = "approval decided") {
                        server.recordedRequests.any {
                            it.path == "/api/v1/fabushi/approvals/appr-1/decide" ||
                                it.path == "/api/v1/hermes/approvals/appr-1/decide"
                        }
                    }

                    // 2. Browser takeover card + scheme guard + connector 401 deduplicated card
                    assertFalse(isSafeInChatBrowserUrl("javascript:alert(1)"))
                    assertTrue(isSafeInChatBrowserUrl("https://portal.example/sso"))
                    fx1.vm.upsertLocalCard(830L, "BrowserLivePreview", JSONObject().put("url", "https://portal.example/sso"), cardId = "tk_j05", anchorRemoteMsgId = 10L)
                    fx1.vm.diagnoseMarketplaceConnection("conn_gh_j05", targetChatId = 830L)
                    fx1.vm.diagnoseMarketplaceConnection("conn_gh_j05", targetChatId = 830L)
                    awaitState(fx1.vm, description = "both cards persisted (connector deduplicated)") { st ->
                        val cards = st.localCardsByChat[830L].orEmpty()
                        cards.size == 2 && cards.any { it.cardId == "tk_j05" } && cards.count { it.cardKind.equals("ConnectorAction", true) } == 1
                    }
                }

                // 3. Cold restart -> hydrate both cards -> resume takeover & reconnect connector
                server.connectorDiagnoseStatusById["conn_gh_j05"] = 200
                E2eViewModelFixture(
                    app = rootApp.coldRestartApp(preservePrefs = true),
                    preseedEndpoint = server.baseUrl,
                    expectAuthenticated = true,
                    deleteRootDirOnClose = false,
                ).use { fx2 ->
                    fx2.vm.hydrateLocalCardsForChat(830L)
                    awaitState(fx2.vm, description = "2 cards restored after cold restart") {
                        (it.localCardsByChat[830L]?.size ?: 0) == 2
                    }
                    fx2.vm.resumeBrowserTakeover("830", "tk_j05")
                    fx2.vm.reconnectMarketplaceConnection("conn_gh_j05", targetChatId = 830L)
                    awaitState(fx2.vm, description = "both cards resolved terminal") { st ->
                        val cards = st.localCardsByChat[830L].orEmpty()
                        cards.size == 2 && cards.all { it.terminal }
                    }
                }
            } finally {
                rootApp.cleanup()
            }
        }
    }

    @Test
    fun t4_JOURNEY_06_bluesky_community_full_lifecycle_feeds_threadgate_depth2_ozone_and_bot_handoff() {
        // 1. Light / Dim / Dark contrast & luminance order
        val l = resolveCommunityColorScheme(CommunityThemeMode.LIGHT)
        val d = resolveCommunityColorScheme(CommunityThemeMode.DIM)
        val k = resolveCommunityColorScheme(CommunityThemeMode.DARK)
        assertTrue(l.background.luminance() > d.background.luminance() && d.background.luminance() > k.background.luminance())

        // 2. Depth-4 nested quote caps at depth 2 + CJK+emoji facets
        var q = JSONObject().put("\$type", "app.bsky.embed.record#view").put("record", JSONObject().put("uri", "at://q3").put("value", JSONObject().put("text", "Q3")))
        for (i in 2 downTo 1) {
            q = JSONObject().put("\$type", "app.bsky.embed.record#view").put("record", JSONObject().put("uri", "at://q$i").put("value", JSONObject().put("text", "Q$i")).put("embeds", JSONArray().put(q)))
        }
        val rootEmbed = parseCommunityEmbed(q.toString()) as CommunityEmbedModel.Quote
        assertTrue((rootEmbed.nestedEmbed as CommunityEmbedModel.Quote).nestedEmbed is CommunityEmbedModel.Placeholder)
        val txt = "禅🌸 #Fabushi"
        val tagStart = "禅🌸 ".toByteArray(Charsets.UTF_8).size
        val tagEnd = txt.toByteArray(Charsets.UTF_8).size
        val spans = parseCommunityRichTextSpans(
            txt,
            JSONArray().put(JSONObject().put("index", JSONObject().put("byteStart", tagStart).put("byteEnd", tagEnd)).put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#tag").put("tag", "Fabushi")))).toString(),
        )
        assertEquals("#Fabushi", txt.substring(spans.first().startChar, spans.first().endChar))

        MockGpuiTelegramServer().use { server ->
            val extra = server.installV260Routes()
            extra.blockedRkeys.add("blk_j06")
            server.seedChat(MockGpuiTelegramServer.MockChat(8860L, 1L, "CommunityBot", kind = "bot", isBot = true))
            server.seedCommunityPost(
                JSONObject().put("id", "td_j06").put("uri", "at://did:plc:bad/app.bsky.feed.post/td_j06").put("author", JSONObject().put("handle", "bad.bsky")).put("text", "Hidden").put("labels", JSONArray().put(JSONObject().put("val", "!takedown"))),
            )
            server.seedCommunityPost(
                JSONObject().put("id", "blk_j06").put("uri", "at://did:plc:blk/app.bsky.feed.post/blk_j06").put("author", JSONObject().put("handle", "blk.bsky")).put("text", "Blocked"),
            )
            server.seedCommunityPost(
                JSONObject().put("id", "bot_j06").put("uri", "at://did:plc:bot/app.bsky.feed.post/bot_j06").put("author", JSONObject().put("handle", "bot.bsky").put("labels", JSONArray().put(JSONObject().put("val", "bot")))).put("text", "Bot post"),
            )

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.setCommunityTheme(CommunityThemeMode.DIM)
                fx.vm.refreshCommunityFeeds()
                fx.vm.loadCommunityFeed()
                val feed = awaitState(fx.vm, description = "3 posts hydrated") { it.communityState.posts.size >= 3 }.communityState

                // Ozone !takedown enforces no_override
                val tdPol = evaluateCommunityPostPolicy(feed.posts.first { it.id == "td_j06" }, isAuthenticated = true)
                assertTrue(tdPol.effectiveHidden && tdPol.effectiveNoOverride && !tdPol.canReveal)

                // Blocked user like fails closed
                fx.vm.toggleCommunityLike("at://did:plc:blk/app.bsky.feed.post/blk_j06")
                awaitState(fx.vm, description = "blocked 403 surfaced") { it.toastBanner?.contains("Cannot interact with a blocked user") == true }
                assertFalse(fx.vm.state.value.communityState.posts.first { it.id == "blk_j06" }.liked)

                // Publish new post + Like + Repost + Bookmark + Bot handoff
                fx.vm.createCommunityPost("Journey 06 post", threadgate = "following")
                val withNew = awaitState(fx.vm, description = "Journey 06 post created") { st ->
                    st.communityState.posts.any { it.text == "Journey 06 post" }
                }
                val newPost = withNew.communityState.posts.first { it.text == "Journey 06 post" }
                fx.vm.toggleCommunityLike(newPost.uri)
                fx.vm.toggleCommunityRepost(newPost.uri)
                fx.vm.toggleCommunityBookmark(newPost.uri)
                awaitState(fx.vm, description = "engagement toggles applied") { st ->
                    val p = st.communityState.posts.first { it.uri == newPost.uri }
                    p.liked && p.reposted && p.bookmarked
                }
                fx.vm.openChat("8860")
                fx.vm.sendComposerMessage("8860", "Chat from Community Bot Studio")
                awaitCondition(description = "message sent to companion chat 8860") {
                    server.recordedRequests.any { it.path == "/api/v1/messages/send" && it.body.contains("Chat from Community Bot Studio") }
                }
            }
        }
    }

    @Test
    fun t4_JOURNEY_07_v51_billing_full_lifecycle_free_to_iap_go_plus_keys_byok_csv_and_disk_forensics() {
        assertTrue(isZeroOrNegativeBalance(0L))
        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.refreshBillingOverview()
                awaitState(fx.vm, description = "free plan hydrated") { it.billingState.activePlanId == "free" }

                // 1. Reject tampered IAP (400) & duplicate redeem (409) -> stays free
                server.addFault(FaultRule(method = "POST", pathPrefix = "/api/v1/billing/iap/verify", status = 400, remainingHits = AtomicInteger(1)))
                server.addFault(FaultRule(method = "POST", pathPrefix = "/api/v1/billing/redeem", status = 409, remainingHits = AtomicInteger(1)))
                val badIap = runBlocking { fx.vm.verifyGooglePlayIap(FabushiPlayProducts.SUB_GO_PLUS_MONTHLY, "bad_tok") }
                assertTrue(badIap.isFailure)
                fx.vm.redeemBillingCode("USED-J07")
                awaitCondition(description = "409 redeem hit") { server.recordedRequests.any { it.path == "/api/v1/billing/redeem" } }
                assertEquals("free", fx.vm.state.value.billingState.activePlanId)

                // 2. Valid Google Play IAP succeeds -> upgrades plan & acknowledges
                val acked = AtomicInteger(0)
                val coord = GooglePlayIapVerifierCoordinator(
                    verifyOnServer = { p, t, o -> fx.vm.verifyGooglePlayIap(p, t, o) },
                    finalizer = object : GooglePlayPurchaseFinalizer {
                        override suspend fun acknowledgePurchase(purchaseToken: String): Result<Unit> {
                            acked.incrementAndGet()
                            return Result.success(Unit)
                        }

                        override suspend fun consumePurchase(purchaseToken: String): Result<Unit> = Result.success(Unit)
                    },
                )
                assertTrue(
                    runBlocking {
                        coord.verifyThenFinalize(
                            GooglePlayPurchaseSnapshot(FabushiPlayProducts.SUB_GO_PLUS_MONTHLY, "gp_tok_j07_valid", "GPA.J7", true, false, false),
                        )
                    }.isSuccess,
                )
                assertEquals(1, acked.get())

                // 3. Budget + fb_sk API key + BYOK + 403 workspace rejection + key revoke + CSV export
                val byokSecret = "sk-byok-j07-never-on-disk-999"
                fx.vm.upsertBudget("J07 Cap", 6000L)
                fx.vm.createApiKey("J07 Key", listOf("chat:read"))
                fx.vm.upsertByokProvider("byok-j07", "openai_compat", "https://api.ex/v1", byokSecret)
                val populated = awaitState(fx.vm, description = "budget/key/byok hydrated") { st ->
                    st.billingState.budgets.isNotEmpty() &&
                        st.billingState.apiKeys.isNotEmpty() &&
                        st.billingState.byokProviders.any { it.slug == "byok-j07" }
                }
                val keyId = populated.billingState.apiKeys.first().id

                server.addFault(FaultRule(method = "POST", pathPrefix = "/api/v1/billing/budgets", status = 403, remainingHits = AtomicInteger(1)))
                fx.vm.upsertBudget("OtherWS", 1000L, workspaceId = "ws_other")
                awaitCondition(description = "403 cross-ws recorded") {
                    server.recordedRequests.count { it.method == "POST" && it.path == "/api/v1/billing/budgets" } >= 2
                }
                assertTrue("403 must keep session alive", fx.vm.state.value.isAuthenticated)

                fx.vm.revokeApiKey(keyId)
                fx.vm.exportBillingUsageCsv(30)
                awaitState(fx.vm, description = "key revoked + csv exported") { st ->
                    st.billingState.apiKeys.none { it.id == keyId } &&
                        !st.billingState.lastExportedCsv.isNullOrBlank()
                }
                assertNoPlaintextSecretsOnDisk(fx, byokSecret)
            }
        }
    }

    @Test
    fun t4_JOURNEY_08_apple_content_hub_books_music_games_creations_webmcp_lifecycle_and_wallet() {
        MockGpuiTelegramServer().use { server ->
            server.installV260Routes()
            server.seedCatalogItem(JSONObject().put("id", "b_j08").put("category", "books").put("title", "Sutra Reader").put("status", "published").put("visibility", "public"))
            server.seedCatalogItem(JSONObject().put("id", "m_j08").put("category", "music").put("title", "Bell Chime").put("status", "published").put("visibility", "public").put("payload", JSONObject().put("audioUrl", "https://audio.ex/bell.mp3")))
            server.seedCatalogItem(JSONObject().put("id", "g_j08").put("category", "games").put("title", "Weiqi").put("status", "published").put("visibility", "public"))
            server.seedCatalogItem(JSONObject().put("id", "a_j08").put("category", "appstore").put("title", "Global Dandelion").put("status", "published").put("visibility", "public"))

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.loadCatalog("all")
                val hub = awaitState(fx.vm, description = "all 4 verticals loaded") { it.contentHubState.catalogItems.size >= 4 }.contentHubState

                // Update book reading progress 65% + play music track persistent across screen switch
                fx.vm.updateCatalogItemState("b_j08", progressPercent = 65)
                val trackMeta = parseCatalogMusicTrack(hub.catalogItems.first { it.id == "m_j08" })
                assertEquals("https://audio.ex/bell.mp3", trackMeta.audioUrl)
                fx.vm.setNowPlayingTrack(
                    NowPlayingTrackState(
                        itemId = trackMeta.itemId,
                        title = trackMeta.title,
                        artist = trackMeta.artist,
                        isPlaying = true,
                        audioUrl = trackMeta.audioUrl,
                    ),
                )
                fx.vm.navigateTo(TelegramSubScreen.GLOBAL_DHARMA)
                assertEquals("Bell Chime", fx.vm.state.value.contentHubState.nowPlaying?.title)

                // Private creation isolated from public catalog -> submit for review
                fx.vm.createCreation("book", "J08 Draft", "Hidden draft")
                val withCr = awaitState(fx.vm, description = "J08 draft created") { st ->
                    st.contentHubState.creations.any { it.title == "J08 Draft" }
                }
                val crId = withCr.contentHubState.creations.first { it.title == "J08 Draft" }.id
                assertFalse(fx.vm.state.value.contentHubState.catalogItems.any { it.id == crId })
                fx.vm.submitCreationForReview(crId)
                awaitCondition(description = "submit-review hit") { server.recordedRequests.any { it.path == "/api/v1/creations/$crId/submit-review" } }

                // Global Dandelion WebMCP full lifecycle (AND-GD-01..05)
                val proj = miniAppAccountProjection(JSONObject().put("loggedIn", true).put("token", "secret-tok").put("user", JSONObject().put("id", "1").put("password", "pw")))
                assertFalse(proj.has("token") || proj.getJSONObject("user").has("password"))
                val gate = MiniAppLifecycleGate().apply { onLocalHtmlLoaded() }
                val bridge = MiniAppNativeWebMcpBridge(
                    plugin = canonicalGlobalDandelionPlugin(),
                    context = fx.app,
                    localDocumentActive = { gate.localDocumentActive },
                    callRuntimeToolJson = { _, _, _ -> """{"ok":true}""" },
                    approvalPrompt = { true },
                )
                assertEquals(11, JSONObject(bridge.callTool("offline.capabilities", "{}")).getJSONObject("result").getJSONArray("capabilities").length())
                assertTrue(JSONObject(bridge.callTool("transfer.send", "{}")).getBoolean("ok"))
                gate.onLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                assertFalse(JSONObject(bridge.callTool("transfer.send", "{}")).getBoolean("ok"))
                gate.onDispose()
                gate.onLifecycleEvent(Lifecycle.Event.ON_RESUME)
                assertFalse(JSONObject(bridge.callTool("transfer.send", "{}")).getBoolean("ok"))

                // Wallet honest gating
                fx.vm.refreshUsageAndCredits()
                awaitState(fx.vm, description = "stars balance loaded") { it.usageCredits.starsBalance == 680L }
                fx.vm.swapTonToUsdt(2.0)
                assertTrue(fx.vm.state.value.tonWallet.transactions.isEmpty())
            }
        }
    }

    @Test
    fun t4_JOURNEY_09_multi_bot_group_steerable_queue_routine_run_guard_compaction_and_8_hop_halt() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(790L, 1L, "Council Group", kind = "group", isBot = true, peerUserId = 790L))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(1L, 790L, 1L, "Alice", "Council context ".repeat(150), dateMs = 1_000L))
            server.compactResultByChat[790L] = JSONObject()
                .put("compactionId", "cmp-j09")
                .put("beforeTokens", 90_000L)
                .put("afterTokens", 41_234L)
                .put("reportedByServer", true)

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("790")
                awaitState(fx.vm, description = "chat 790 loaded") { it.messagesByChat["790"]?.isNotEmpty() == true }

                // 1. Routine turn active + >4000 char paste + enqueue 2 + reorder + refuse steer ("routine-run")
                server.pushWsEvent(
                    wsUpdateFrame("BotActivityChanged", JSONObject().put("chat_id", 790L).put("bot_user_id", 790L).put("state", "routine_running").put("turn_kind", "routine-run")),
                )
                awaitState(fx.vm, description = "routine active on 790") { it.chats.firstOrNull { c -> c.id == "790" }?.activeTurnKind == "routine-run" }
                val pasted = processComposerInputChange("", "Z".repeat(4_500), 0, isEnglish = true)
                assertEquals("pasted-text.txt", pasted.addedAttachment!!.fileName)

                fx.vm.enqueueBotMessage("790", "First queued")
                fx.vm.enqueueBotMessage("790", "Second queued")
                val secondId = fx.vm.state.value.queuedMessagesByChat["790"]!![1].id
                fx.vm.moveQueuedMessage("790", secondId, moveUp = true)
                assertEquals(listOf("Second queued", "First queued"), fx.vm.state.value.queuedMessagesByChat["790"]!!.map { it.text })
                fx.vm.steerQueuedMessage("790", secondId)
                assertEquals("routine-run", fx.vm.state.value.queuedMessagesByChat["790"]!!.first { it.id == secondId }.steerRefusedReason)

                // 2. Routine finishes with tool_calls_json + reasoning -> queued items drain
                server.pushWsEvent(
                    wsUpdateFrame(
                        "NewMessage",
                        JSONObject().put("chat_id", 790L).put(
                            "message",
                            JSONObject().put("id", 7909L).put("chat_id", 790L).put("sender_id", 790L).put("sender_name", "@AlphaBot")
                                .put("text", "Routine done").put("tool_calls_json", """[{"name":"deploy_check"}]""").put("reasoning", "Checked all gates").put("date_ms", 2_000L),
                        ),
                    ),
                )
                server.pushWsEvent(wsUpdateFrame("BotActivityChanged", JSONObject().put("chat_id", 790L).put("bot_user_id", 790L).put("state", "idle")))
                awaitCondition(description = "reordered queue drained") {
                    server.recordedRequests.any { it.path == "/api/v1/messages/send" && it.body.contains("Second queued") }
                }

                // 3. Compaction 500 fails honestly -> retry succeeds with exact 41,234 preserving tool_calls_json
                server.addFault(FaultRule(method = "POST", pathPrefix = "/api/v1/chats/790/compact", status = 500, remainingHits = AtomicInteger(1)))
                val beforeTok = fx.vm.resolveContextUsageForChat("790").usedTokens
                fx.vm.compactChatContext("790")
                awaitState(fx.vm, description = "compact 500 failed honestly") {
                    it.contextUsageByChat["790"]?.compactionStatus == ContextCompactionStatus.FAILED &&
                        it.contextUsageByChat["790"]?.usedTokens == beforeTok
                }
                fx.vm.compactChatContext("790")
                val compacted = awaitState(fx.vm, description = "compact succeeded with 41,234") {
                    it.contextUsageByChat["790"]?.compactionStatus == ContextCompactionStatus.COMPLETED &&
                        it.contextUsageByChat["790"]?.usedTokens == 41_234L
                }
                assertTrue(compacted.messagesByChat["790"]!!.first { it.id == "7909" }.toolCallsJson!!.contains("deploy_check"))

                // 4. 9-hop runaway loop halts cleanly at CHANNEL_ASSIGNMENT_LIMIT (8)
                for (hop in 1..9) {
                    server.pushWsEvent(
                        wsUpdateFrame("AgentHandoffEvent", JSONObject().put("chat_id", 790L).put("from_agent", "@Alpha").put("to_agent", "@Beta").put("hop", hop)),
                    )
                }
                awaitState(fx.vm, description = "8-hop loop guard halted") {
                    it.multiBotFloorByChat["790"]?.isLoopHalted == true &&
                        (it.multiBotFloorByChat["790"]?.loopHops ?: 0) >= CHANNEL_ASSIGNMENT_LIMIT
                }
            }
        }
    }

    @Test
    fun t4_JOURNEY_10_flaky_network_draft_recovery_ota_whats_new_and_layer4_binary_release_gate() {
        MockGpuiTelegramServer().use { server ->
            val rootApp = TestFabushiApplication()
            rootApp.telegramPrefs().edit().putString("whats_new_seen_version", "2.5.0").commit()
            try {
                // 1. Save draft, endure 503 + WS drop -> error sanitized, draft survives cold restart
                E2eViewModelFixture(app = rootApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx1 ->
                    fx1.loginAndConnect(server)
                    awaitState(fx1.vm, description = "WhatsNew auto-shown for 2.5.0 -> 2.7.0") { it.whatsNewVisible }
                    fx1.vm.setWhatsNewVisible(false)

                    val host = MahayanaHost(fx1.app)
                    try {
                        host.request("resilience.draftSave", JSONObject().put("accountId", "1").put("chatId", 990L).put("text", "Critical v2.7.0 release note"))
                    } finally {
                        host.close()
                    }

                    val sanitized = fx1.vm.sanitizeDiagnosticError("HTTP 503 https://svc:secret_j10_pw@gw.local/ws?token=tok_j10_99 " + "x".repeat(1500))
                    assertTrue(sanitized.length <= 1000)
                    assertFalse(sanitized.contains("secret_j10_pw") || sanitized.contains("tok_j10_99"))

                    // Drop WS -> automatic reconnect
                    val wsBefore = server.wsConnectCount.get()
                    server.dropAllWebSockets()
                    awaitCondition(timeoutMs = 8_000L, description = "WS reconnected after outage") {
                        server.wsConnectCount.get() > wsBefore && fx1.vm.state.value.serverWsConnected
                    }
                }

                // 2. Cold restart -> recover draft -> send cleanly -> delete draft
                E2eViewModelFixture(
                    app = rootApp.coldRestartApp(preservePrefs = true),
                    preseedEndpoint = server.baseUrl,
                    expectAuthenticated = true,
                    deleteRootDirOnClose = false,
                ).use { fx2 ->
                    assertFalse("WhatsNew must not re-open after dismissal", fx2.vm.state.value.whatsNewVisible)
                    val host2 = MahayanaHost(fx2.app)
                    try {
                        val loaded = host2.request("resilience.draftLoad", JSONObject().put("accountId", "1").put("chatId", 990L))
                        assertTrue(loaded.getBoolean("found"))
                        assertEquals("Critical v2.7.0 release note", loaded.getString("text"))
                        host2.request("resilience.draftDelete", JSONObject().put("accountId", "1").put("chatId", 990L))
                    } finally {
                        host2.close()
                    }
                }
            } finally {
                rootApp.cleanup()
            }
        }

        // 3. Canonical OTA check + Layer-4 static (23/23) + synthetic 3-APK release bundle gate
        assertEquals("fabushiandroid/fabushi-android", AndroidUpdateValidator.CANONICAL_REPOSITORY)
        assertTrue(AndroidVersion.isNewer("2.7.0", 20700L, "2.5.0", 20500L))
        assertTrue(cachedStaticVerifierJson.getBoolean("passed"))
        assertEquals(23, cachedStaticVerifierJson.getJSONObject("summary").getInt("passed"))

        withTempSyntheticDir("v260-journey10-apk-") { distDir ->
            writeSyntheticReleaseBundle(distDir)
            val runApk = runPythonVerifier(
                "--mode=apk",
                "--apk-dir=${distDir.absolutePath}",
                "--tag=v2.7.0",
                "--version=2.7.0",
                "--version-code=20700",
                "--expected-repo=fabushiandroid/fabushi-android",
                "--json",
            )
            assertEquals("Layer-4 APK gate must exit 0: ${runApk.stdout}", 0, runApk.exitCode)
            assertTrue(JSONObject(runApk.stdout).getBoolean("passed"))
        }
    }
}

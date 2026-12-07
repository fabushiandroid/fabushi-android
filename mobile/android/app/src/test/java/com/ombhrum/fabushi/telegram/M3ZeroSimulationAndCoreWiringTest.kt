package com.ombhrum.fabushi.telegram

import androidx.compose.ui.geometry.Offset
import com.ombhrum.fabushi.AndroidUpdateValidator
import com.ombhrum.fabushi.clampMediaPanOffset
import com.ombhrum.fabushi.clampMediaZoomScale
import com.ombhrum.fabushi.e2e.harness.E2eViewModelFixture
import com.ombhrum.fabushi.e2e.harness.FaultRule
import com.ombhrum.fabushi.e2e.harness.MainDispatcherRule
import com.ombhrum.fabushi.e2e.harness.MockGpuiTelegramServer
import com.ombhrum.fabushi.e2e.harness.TestFabushiApplication
import com.ombhrum.fabushi.e2e.harness.awaitCondition
import com.ombhrum.fabushi.e2e.harness.awaitState
import com.ombhrum.fabushi.mika.MikaChannelCardEvent
import com.ombhrum.fabushi.mika.TelegramMikaChannel
import com.ombhrum.fabushi.mika.TelegramMikaChannelBridge
import com.ombhrum.fabushi.stageMediaFileForSharing
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.settings.AesGcmKeyCipher
import com.wangzan101.mika.settings.ProviderStore
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test

/**
 * Comprehensive M3 Zero-Simulation, Core Services, Media/Voice, Multi-Account,
 * Local Cards, Connector Diagnostics, Billing/Community/ContentHub & OTA verification suite.
 */
class M3ZeroSimulationAndCoreWiringTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    /** Emulates Android ART's org.json.JSONObject.optString returning literal "null" on JSONObject.NULL. */
    private class ArtEmulatingJSONObject(source: String) : JSONObject(source) {
        override fun optString(name: String?): String = optString(name, "")
        override fun optString(name: String?, fallback: String): String {
            if (name == null || !has(name)) return fallback
            return if (isNull(name)) "null" else super.optString(name, fallback)
        }
    }

    @Test
    fun otaValidatorHardensUrlsAndHandlesExplicitJsonNullsUnderArt() {
        assertEquals("fabushiandroid/fabushi-android", AndroidUpdateValidator.CANONICAL_REPOSITORY)
        assertTrue(AndroidUpdateValidator.isTrustedRepository("fabushiandroid/fabushi-android"))
        assertTrue(AndroidUpdateValidator.isTrustedRepository("fabu-android/fabushi-android"))
        assertTrue(AndroidUpdateValidator.isTrustedRepository("bhrumom/fabushi-android"))
        assertTrue(AndroidUpdateValidator.isTrustedRepository("bhrumom/fabushi"))

        val rejected = listOf(
            "",
            "http://github.com/fabushiandroid/fabushi-android/releases/download/v2.7.0/app.apk",
            "https://user:pass@github.com/fabushiandroid/fabushi-android/releases/download/v2.7.0/app.apk",
            "https://github.com:8443/fabushiandroid/fabushi-android/releases/download/v2.7.0/app.apk",
            "https://github.com/fabushiandroid/fabushi-android/releases/download/../evil/app.apk",
            "https://github.com/fabushiandroid/fabushi-android/releases/download/%2e%2e/app.apk",
            "https://github.com/fabushiandroid/fabushi-android/releases/download/v2.7.0/a%5cb.apk",
            "https://github.com/evil/fabushi-android/releases/download/v2.7.0/app.apk",
            "https://github.com/fabushiandroid/fabushi-android/releases/download/",
        )
        for (bad in rejected) {
            try {
                AndroidUpdateValidator.trustedReleaseDownloadUrl(bad)
                fail("Expected IllegalArgumentException for URL: $bad")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }

        // ArtEmulatingJSONObject null safety: explicit null fields must NOT become literal "null"
        val sha = "a".repeat(64)
        val validManifest = ArtEmulatingJSONObject(
            """
            {
              "schemaVersion": 1,
              "repository": "fabushiandroid/fabushi-android",
              "tag": "v2.7.0",
              "version": "2.7.0",
              "versionCode": 20700,
              "apk": "Fabushi-v2.7.0.apk",
              "sha256": "$sha",
              "size": 1048576
            }
            """.trimIndent(),
        )
        val assets = JSONArray().put(
            ArtEmulatingJSONObject(
                """
                {
                  "name": "Fabushi-v2.7.0.apk",
                  "size": 1048576,
                  "browser_download_url": "https://github.com/fabushiandroid/fabushi-android/releases/download/v2.7.0/Fabushi-v2.7.0.apk"
                }
                """.trimIndent(),
            ),
        )
        val candidate = AndroidUpdateValidator.parseReleaseManifest(
            manifest = validManifest,
            expectedTag = "v2.7.0",
            currentVersion = "2.5.0",
            currentVersionCode = 20500L,
            assets = assets,
            notes = null,
            maxApkBytes = 500L * 1024L * 1024L,
        )
        assertNotNull(candidate)
        assertEquals("2.7.0", candidate!!.version)
        assertNull(candidate.notes)

        val nullRepoManifest = ArtEmulatingJSONObject(
            """{"schemaVersion":1,"repository":null,"tag":"v2.7.0","version":"2.7.0","versionCode":20700,"apk":"a.apk","sha256":"$sha","size":100}""",
        )
        assertNull(
            AndroidUpdateValidator.parseReleaseManifest(
                manifest = nullRepoManifest,
                expectedTag = "v2.7.0",
                currentVersion = "2.5.0",
                currentVersionCode = 20500L,
                assets = assets,
                notes = null,
                maxApkBytes = 500L * 1024L * 1024L,
            ),
        )
    }

    @Test
    fun askUiValidatorAndSecretStripperEnforceStrictBoundaries() {
        // Reject _-prefixed ID
        assertTrue(
            AgentPayloadParsers.validateAskUiBlock(
                AskUiBlockModel(id = "_internal", kind = AskUiBlockKind.CONFIRM, title = "t"),
            ).isFailure,
        )
        // Reject duplicate option IDs
        assertTrue(
            AgentPayloadParsers.validateAskUiBlock(
                AskUiBlockModel(
                    id = "blk-1",
                    kind = AskUiBlockKind.CHOICE,
                    title = "Pick",
                    options = listOf(AskUiOption("dup", "A"), AskUiOption("dup", "B")),
                ),
            ).isFailure,
        )
        // Reject out-of-range confirmHoldMs (<400 or >3000)
        assertTrue(
            AgentPayloadParsers.validateAskUiBlock(
                AskUiBlockModel(id = "blk-2", kind = AskUiBlockKind.CONFIRM, title = "Hold", confirmHoldMs = 399),
            ).isFailure,
        )
        assertTrue(
            AgentPayloadParsers.validateAskUiBlock(
                AskUiBlockModel(id = "blk-3", kind = AskUiBlockKind.CONFIRM, title = "Hold", confirmHoldMs = 3001),
            ).isFailure,
        )
        // Accept valid hold (400..3000)
        assertTrue(
            AgentPayloadParsers.validateAskUiBlock(
                AskUiBlockModel(id = "blk-4", kind = AskUiBlockKind.CONFIRM, title = "Hold", confirmHoldMs = 800),
            ).isSuccess,
        )

        // Secret stripping & masking
        val rawForm = mapOf(
            "username" to "alice",
            "password" to "hunter2",
            "api_key" to "sk-live-secret",
            "cvv" to "999",
            "region" to "us-west",
        )
        val stripped = AgentPayloadParsers.stripSecretFields(rawForm)
        assertEquals(mapOf("username" to "alice", "region" to "us-west"), stripped)
        val masked = AgentPayloadParsers.maskSecretFields(rawForm)
        assertEquals("alice", masked["username"])
        assertEquals("••••••••", masked["password"])
        assertEquals("••••••••", masked["api_key"])
        assertEquals("••••••••", masked["cvv"])

        // ArtEmulatingJSONObject parsing of TurnTrace & AskUi with explicit nulls
        val traceJson = ArtEmulatingJSONObject(
            """
            {
              "title": null,
              "agent_name": "Coder",
              "total_tokens": 512,
              "spans": [
                {"id": "s1", "kind": "model", "label": "Plan", "duration_ms": 120},
                {"id": "s2", "kind": "tool", "label": "Read", "duration_ms": 200}
              ]
            }
            """.trimIndent(),
        )
        val parsedTrace = AgentPayloadParsers.parseTurnTraceJson(traceJson, "msg-77")
        assertNotNull(parsedTrace)
        assertEquals(320L, parsedTrace!!.totalDurationMs())
        assertEquals(2, parsedTrace.spans.size)
        assertEquals("执行追踪", parsedTrace.title)
    }

    @Test
    fun realServerCompactionPlanTraceAskUiSearchAndRoutineSteerWorkEndToEnd() {
        MockGpuiTelegramServer().use { server ->
            val botUserId = 9501L
            server.seedBot(
                MockGpuiTelegramServer.MockBot(
                    botUserId = botUserId,
                    ownerUserId = 1L,
                    agentId = "coder-bot",
                    username = "coder_bot",
                    displayName = "Coder Bot",
                    description = "Coding agent",
                    botToken = "tok_coder",
                    companionChatId = 801L,
                    preferredModel = "gpt-5",
                    isFabushi = true,
                ),
            )
            server.seedChat(
                MockGpuiTelegramServer.MockChat(
                    id = 801L,
                    ownerUserId = 1L,
                    title = "Coder Bot",
                    kind = "direct",
                    isBot = true,
                    peerUserId = botUserId,
                    lastMessageDateMs = System.currentTimeMillis(),
                ),
            )
            server.seedChat(
                MockGpuiTelegramServer.MockChat(
                    id = 802L,
                    ownerUserId = 1L,
                    title = "Empty Bot",
                    kind = "direct",
                    isBot = true,
                    peerUserId = botUserId,
                    lastMessageDateMs = System.currentTimeMillis() - 1000L,
                ),
            )

            // Configure custom server compaction returning exact 777 afterTokens (clearly not 0.24!)
            server.compactResultByChat[801L] = JSONObject()
                .put("compactionId", "srv-cmp-exact")
                .put("beforeTokens", 3100L)
                .put("afterTokens", 777L)
                .put("reportedByServer", true)
                .put("preservedToolCalls", 2)

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fix ->
                fix.loginAndConnect(server, "alice", "password123", awaitWs = true)
                awaitState(fix.vm, description = "chats loaded") { it.chats.any { c -> c.id == "801" } }
                fix.vm.openChat("801")
                fix.vm.sendComposerMessage("801", "Alpha beta search hit 1")
                fix.vm.sendComposerMessage("801", "Middle non-matching message")
                fix.vm.sendComposerMessage("801", "Alpha search hit 2 https://example.com")
                awaitState(fix.vm, description = "3 messages persisted") {
                    it.messagesByChat["801"].orEmpty().size >= 3
                }

                // 1. Real server `/compact` uses exact server afterTokens (777)
                fix.vm.compactChatContext("801")
                val compacted = awaitState(fix.vm, description = "server compaction completed") {
                    it.contextUsageByChat["801"]?.compactionStatus == ContextCompactionStatus.COMPLETED
                }
                assertEquals(777L, compacted.contextUsageByChat["801"]?.usedTokens)
                assertFalse(compacted.contextUsageByChat["801"]!!.estimated)
                assertTrue(server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/chats/801/compact" })

                // 2. Empty chat compaction makes 0 HTTP requests
                val compactReqsBefore = server.recordedRequests.count { it.path.endsWith("/compact") }
                fix.vm.compactChatContext("802")
                assertEquals(compactReqsBefore, server.recordedRequests.count { it.path.endsWith("/compact") })

                // 3. Server 500 on /compact fails closed without mutating tokens or appending fake marker
                server.addFault(FaultRule(method = "POST", pathPrefix = "/api/v1/chats/801/compact", status = 500, remainingHits = AtomicInteger(1)))
                val markersBefore = fix.vm.state.value.messagesByChat["801"].orEmpty().count { it.contentType == "context_compaction" }
                val tokensBeforeFail = fix.vm.state.value.contextUsageByChat["801"]!!.usedTokens
                fix.vm.compactChatContext("801")
                val afterFail = awaitState(fix.vm, description = "failed compaction") {
                    it.contextUsageByChat["801"]?.compactionStatus == ContextCompactionStatus.FAILED
                }
                assertEquals(tokensBeforeFail, afterFail.contextUsageByChat["801"]?.usedTokens)
                assertNotNull(afterFail.contextUsageByChat["801"]?.manualError)
                assertEquals(markersBefore, afterFail.messagesByChat["801"].orEmpty().count { it.contentType == "context_compaction" })

                // 4. Single-active-plan ChatPlan: < 3 steps ignored; >= 3 steps synced to both maps & respects userCollapsedOverride
                fix.vm.upsertChatPlan(
                    "801",
                    ChatPlanCardModel(
                        planId = "short-plan",
                        chatId = "801",
                        steps = listOf(ChatPlanStepItem("1", "a"), ChatPlanStepItem("2", "b")),
                    ),
                )
                assertNull(fix.vm.state.value.planCardByChat["801"])
                assertNull(fix.vm.state.value.chatPlansByChat[801L])

                val threeStepPlan = ChatPlanCardModel(
                    planId = "plan-main",
                    chatId = "801",
                    title = "Deploy",
                    steps = listOf(
                        ChatPlanStepItem("1", "Build", ChatPlanStepStatus.COMPLETED),
                        ChatPlanStepItem("2", "Verify", ChatPlanStepStatus.IN_PROGRESS),
                        ChatPlanStepItem("3", "Ship", ChatPlanStepStatus.PENDING),
                    ),
                )
                fix.vm.upsertChatPlan("801", threeStepPlan)
                assertEquals("plan-main", fix.vm.state.value.chatPlansByChat[801L]?.planId)
                assertFalse(fix.vm.state.value.chatPlansByChat[801L]!!.collapsed)
                // User collapses -> override persists across updates
                fix.vm.toggleChatPlanCollapsed("801")
                assertTrue(fix.vm.state.value.chatPlansByChat[801L]!!.collapsed)
                assertEquals(true, fix.vm.state.value.chatPlansByChat[801L]!!.userCollapsedOverride)
                fix.vm.upsertChatPlan("801", threeStepPlan.copy(collapsed = false))
                assertTrue(fix.vm.state.value.chatPlansByChat[801L]!!.collapsed)

                // 5. TurnTrace without telemetry opens honest unavailable modal (zero fabrication)
                val plainMsg = fix.vm.state.value.messagesByChat["801"]!!.first()
                fix.vm.openTurnTraceSheet(plainMsg)
                val modal = fix.vm.state.value.activeTraceModal
                assertNotNull(modal)
                assertTrue(modal!!.unavailable)
                assertTrue(modal.spans.isEmpty())
                assertEquals(0L, modal.totalDurationMs())
                assertFalse(fix.vm.state.value.turnTracesByMessage.containsKey(plainMsg.id))
                fix.vm.closeTurnTraceSheet()

                // 6. Non-destructive in-chat search preserves full messagesByChat and cycles matches
                val totalMsgs = fix.vm.state.value.messagesByChat["801"]!!.size
                fix.vm.setInChatSearch(true, "Alpha")
                val s1 = fix.vm.state.value.inChatSearchState
                assertEquals(2, s1.matchCount)
                assertEquals(totalMsgs, fix.vm.state.value.messagesByChat["801"]!!.size)
                val firstActive = s1.activeMatchMessageId
                fix.vm.prevInChatSearchMatch()
                val secondActive = fix.vm.state.value.inChatSearchState.activeMatchMessageId
                assertTrue(firstActive != secondActive)

                // GlobalSearchFilter matching
                val linkMsg = fix.vm.state.value.messagesByChat["801"]!!.first { it.text.contains("https://") }
                assertTrue(matchesGlobalSearchFilter(linkMsg, GlobalSearchFilter.LINKS))
                assertFalse(matchesGlobalSearchFilter(linkMsg, GlobalSearchFilter.VOICE))

                // 7. Routine-run steer refusal guard (E08)
                server.pushWsEvent(
                    JSONObject()
                        .put("type", "Update")
                        .put(
                            "payload",
                            JSONObject()
                                .put("type", "BotActivityChanged")
                                .put(
                                    "data",
                                    JSONObject()
                                        .put("chat_id", 801L)
                                        .put("bot_user_id", botUserId)
                                        .put("state", "running")
                                        .put("turn_kind", "routine-run"),
                                ),
                        )
                        .toString(),
                )
                awaitState(fix.vm, description = "routine-run active") {
                    it.chats.firstOrNull { c -> c.id == "801" }?.activeTurnKind == "routine-run"
                }
                fix.vm.enqueueBotMessage("801", "Try steering during routine")
                val queuedId = fix.vm.state.value.queuedMessagesByChat["801"]!!.first().id
                fix.vm.steerQueuedMessage("801", queuedId)
                val afterSteer = fix.vm.state.value.queuedMessagesByChat["801"]!!.first { it.id == queuedId }
                assertTrue("Steer must be refused during routine-run", afterSteer.steerRefused)
                assertEquals("routine-run", afterSteer.steerRefusedReason)

                // 8. Incoming WS message for unknown chat inserts provisional chat immediately & reconciles via listChats
                server.seedChat(
                    MockGpuiTelegramServer.MockChat(
                        id = 9999L,
                        ownerUserId = 1L,
                        title = "Brand New Server Chat",
                        kind = "direct",
                        lastMessageDateMs = System.currentTimeMillis(),
                    ),
                )
                server.pushWsEvent(
                    JSONObject()
                        .put("type", "Update")
                        .put(
                            "payload",
                            JSONObject()
                                .put("type", "NewMessage")
                                .put(
                                    "data",
                                    JSONObject()
                                        .put("chat_id", 9999L)
                                        .put(
                                            "message",
                                            JSONObject()
                                                .put("id", 77001L)
                                                .put("chat_id", 9999L)
                                                .put("sender_id", 5555L)
                                                .put("sender_name", "New Stranger")
                                                .put("text", "Hello from brand new chat")
                                                .put("date_ms", System.currentTimeMillis()),
                                        ),
                                ),
                        )
                        .toString(),
                )
                val afterUnknown = awaitState(fix.vm, description = "unknown chat inserted") {
                    it.chats.any { c -> c.id == "9999" }
                }
                assertTrue(afterUnknown.messagesByChat["9999"].orEmpty().any { it.text == "Hello from brand new chat" })
            }
        }
    }

    @Test
    fun mediaCacheVoiceFailClosedLocalCardsConnectorDiagE2eeBillingCommunityAndAccountSwitch() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(
                MockGpuiTelegramServer.MockChat(
                    id = 101L,
                    ownerUserId = 1L,
                    title = "General",
                    kind = "direct",
                    lastMessageDateMs = System.currentTimeMillis(),
                ),
            )
            val pngStubBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
            server.seedMedia("media-pic-1", "sample.png", "image/png", pngStubBytes)
            server.connectorDiagnoseStatusById["github-mcp"] = 401
            server.seedCommunityPost(
                JSONObject()
                    .put("id", "p1")
                    .put("uri", "at://did:plc:test/app.bsky.feed.post/p1")
                    .put("author", JSONObject().put("handle", "zen.bsky.social").put("displayName", "Zen"))
                    .put("text", "Hello Bluesky")
                    .put("labels", JSONArray().put(JSONObject().put("val", "!takedown"))),
            )
            server.seedCatalogItem(
                JSONObject().put("id", "book-1").put("category", "books").put("title", "Diamond Sutra").put("rating", 4.9),
            )

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fix ->
                fix.loginAndConnect(server, "alice", "password123", awaitWs = true)
                awaitState(fix.vm, description = "chat 101 ready") { it.chats.any { c -> c.id == "101" } }
                fix.vm.openChat("101")

                // 1. Real remote media download & disk cache via Rust downloadMediaCached
                fix.vm.ensureMediaCached("media-pic-1", "image/png")
                val cachedState = awaitState(fix.vm, description = "media cached on disk") {
                    it.mediaCacheById["media-pic-1"]?.localPath != null && !it.mediaCacheById["media-pic-1"]!!.loading
                }.mediaCacheById["media-pic-1"]!!
                val diskFile = File(cachedState.localPath!!)
                assertTrue(diskFile.isFile)
                assertEquals(pngStubBytes.size.toLong(), diskFile.length())
                assertTrue(fix.vm.measureLocalMediaCacheMb() > 0.0)

                // Clear cache removes filesDir/media_cache and clears state map
                fix.vm.clearLocalMediaCache()
                assertFalse(diskFile.exists())
                assertTrue(fix.vm.state.value.mediaCacheById.isEmpty())

                // 2. Round Video Note fails closed honestly (ZS-6) & missing voice playback fails closed (ZS-5)
                fix.vm.toggleComposerRecordMode()
                assertEquals(ComposerRecordMode.ROUND_VIDEO_NOTE, fix.vm.state.value.recordingState.mode)
                fix.vm.clearToastBanner()
                fix.vm.startVoiceOrVideoRecording()
                assertFalse(fix.vm.state.value.recordingState.isRecording)
                assertTrue(fix.vm.state.value.toastBanner.orEmpty().contains("圆形视频"))

                val missingVoice = TelegramMessageItem(
                    id = "v-missing",
                    conversationId = "101",
                    senderId = "2",
                    senderName = "Bob",
                    text = "Voice",
                    contentType = "voice",
                    outgoing = false,
                    time = "10:00",
                    durationSeconds = 5,
                    mediaBlobId = null,
                )
                fix.vm.playOrToggleAudioMessage(missingVoice)
                assertFalse(fix.vm.state.value.audioPlayback.isPlaying)
                assertNotNull(fix.vm.state.value.audioPlayback.error)

                // Audio speed cycles 1.0 -> 1.5 -> 2.0 -> 0.75 -> 1.0
                assertEquals(1.0f, fix.vm.state.value.audioPlayback.speedMultiplier, 0.01f)
                fix.vm.cycleAudioSpeed()
                assertEquals(1.5f, fix.vm.state.value.audioPlayback.speedMultiplier, 0.01f)
                fix.vm.cycleAudioSpeed()
                assertEquals(2.0f, fix.vm.state.value.audioPlayback.speedMultiplier, 0.01f)
                fix.vm.cycleAudioSpeed()
                assertEquals(0.75f, fix.vm.state.value.audioPlayback.speedMultiplier, 0.01f)

                // 3. Honest Server E2EE: 501 fails closed with 0 simulated chats
                server.e2eeSupported = false
                fix.vm.clearToastBanner()
                fix.vm.createSecretChat("Bob")
                val afterE2eeFail = awaitState(fix.vm, description = "E2EE 501 fail-closed") {
                    it.e2eeStatus.checked && !it.e2eeStatus.supported
                }
                assertTrue(afterE2eeFail.chats.none { it.isSecretChat })

                // 4. Honest Device Vault Sync status (local_sqlite_only, ZS-8)
                fix.vm.requestDeviceVaultSync()
                val afterVault = awaitState(fix.vm, description = "device vault sync status") {
                    !it.userVault.activeSyncVerificationCode.isNullOrBlank()
                }
                assertTrue(afterVault.userVault.activeSyncStatus.contains("local_sqlite_only"))
                assertFalse(afterVault.userVault.activeSyncStatus.contains("等待受信任桌面端批准"))

                // 5. SQLite local_chat_messages + Connector Diagnose -> ConnectorAction card -> Reconnect
                fix.vm.diagnoseMarketplaceConnection("github-mcp", targetChatId = 101L)
                val afterDiag = awaitState(fix.vm, description = "connector reauth local card persisted") {
                    it.localCardsByChat[101L].orEmpty().any { card -> card.cardId == "connector-reauth-github-mcp" }
                }
                assertEquals("ConnectorAction", afterDiag.localCardsByChat[101L]!!.first { it.cardId == "connector-reauth-github-mcp" }.cardKind)
                fix.vm.reconnectMarketplaceConnection("github-mcp", targetChatId = 101L)
                awaitState(fix.vm, description = "connector card resolved") {
                    it.localCardsByChat[101L].orEmpty().any { c -> c.cardId == "connector-reauth-github-mcp" && c.terminal }
                }

                // 6. V51 Billing + Google Play IAP + Bluesky Community Ozone + Content Hub + Custom Themes
                fix.vm.refreshBillingOverview()
                awaitState(fix.vm, description = "billing plans hydrated") {
                    it.billingState.plans.size >= 5 && it.billingState.allowanceWindows.size == 3
                }
                val iapRes = runBlocking { fix.vm.verifyGooglePlayIap("fabushi_go_monthly", "gp-tok-123", "GPA.123") }
                assertTrue(iapRes.isSuccess)

                fix.vm.loadCommunityFeed()
                val comm = awaitState(fix.vm, description = "community feed hydrated with Ozone hider") {
                    it.communityState.posts.any { p -> p.id == "p1" }
                }.communityState
                val p1 = comm.posts.first { it.id == "p1" }
                assertTrue("Rust Ozone !takedown must enforce hidden + noOverride", p1.contentHider.hidden && p1.contentHider.noOverride)

                fix.vm.loadCatalog("books")
                awaitState(fix.vm, description = "catalog hydrated") {
                    it.contentHubState.catalogItems.any { item -> item.id == "book-1" }
                }

                val invalidThemeJson = """{"name":"Evil","appearance":"dark","palette":{"canvas":"url(javascript:alert(1))"}}"""
                val invalidResp = fix.vm.validateCustomThemeJson(invalidThemeJson).getOrThrow()
                assertFalse(invalidResp.optBoolean("valid", true))
                assertEquals("CSS_INJECTION_ATTEMPT", invalidResp.optString("errorCode"))
                assertEquals("#1a1a1a", invalidResp.optString("fallbackCanvas"))

                val themeJson = """
                    {
                      "name": "M3 Midnight",
                      "appearance": "dark",
                      "palette": {
                        "canvas": "#101216",
                        "frame": "#141820",
                        "sidebar": "#181C24",
                        "surface": "#1E2430",
                        "text": "#F5F7FA",
                        "textMuted": "#98A2B3",
                        "border": "#2A3242",
                        "accent": "#0A84FF",
                        "accentForeground": "#FFFFFF",
                        "success": "#30D158",
                        "warning": "#FF9F0A",
                        "danger": "#FF453A"
                      }
                    }
                """.trimIndent()
                val validResp = fix.vm.validateCustomThemeJson(themeJson).getOrThrow()
                assertTrue(validResp.optBoolean("valid", false))
                fix.vm.saveCustomThemeJson(themeJson)
                awaitState(fix.vm, description = "custom theme saved") {
                    it.customThemes.any { t -> t.name == "M3 Midnight" }
                }

                // 7. Media viewer zoom & pan math + What's New v2.7.0
                assertEquals(1f, clampMediaZoomScale(0.2f), 0.001f)
                assertEquals(5f, clampMediaZoomScale(9.0f), 0.001f)
                assertEquals(Offset.Zero, clampMediaPanOffset(Offset(999f, 999f), 1f, 1000, 1000))
                val clampedPan = clampMediaPanOffset(Offset(5000f, -5000f), 2f, 1000, 800)
                assertEquals(500f, clampedPan.x, 0.01f)
                assertEquals(-400f, clampedPan.y, 0.01f)
                assertEquals("2.7.0", FabushiWhatsNewCatalog.CURRENT_RELEASE_VERSION)

                // 8. Atomic multi-account switch wipes previous account in-memory caches
                fix.vm.addAccount("First Account", "", "first_user")
                val firstId = awaitState(fix.vm, description = "first account added") {
                    it.accounts.any { a -> a.username == "@first_user" }
                }.accounts.first { it.username == "@first_user" }.id
                fix.vm.addAccount("Second User", "", "second_user")
                val secondId = awaitState(fix.vm, description = "second account added") {
                    it.accounts.any { a -> a.username == "@second_user" }
                }.accounts.first { it.username == "@second_user" }.id
                assertTrue(secondId != firstId)
                fix.vm.clearToastBanner()
                fix.vm.switchAccount(firstId)
                val afterSwitch = awaitState(fix.vm, description = "switched back to first account atomically") {
                    it.activeAccountId == firstId && it.toastBanner?.contains("已切换至账号") == true
                }
                assertTrue(afterSwitch.localCardsByChat.isEmpty())
                assertTrue(afterSwitch.mediaCacheById.isEmpty())
                assertTrue(afterSwitch.planCardByChat.isEmpty())
                assertTrue(afterSwitch.billingState.plans.isEmpty())
                assertTrue(afterSwitch.communityState.posts.isEmpty())
            }
        }
    }

    @Test
    fun mikaProviderStoreSyncSetsPureModelIdUpdatesSameProviderAndHandlesBlankModel() {
        val tempDir = Files.createTempDirectory("mika-provider-store-test-").toFile()
        val aesKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val testStore = ProviderStore(
            dir = tempDir,
            cipher = AesGcmKeyCipher { aesKey },
            userAgent = "FabushiTest/2.7.0",
        )
        val testMikaApp = object : MikaApp() {
            override fun getFilesDir(): File = tempDir
            override val providers: ProviderStore = testStore
        }
        val bridge = TelegramMikaChannelBridge(testMikaApp)
        try {
            // 1. Initial sync sets ModelRole.Main -> hasMainModel = true & mainModelLabel = "gpt-4o-mini" (NOT a UUID!)
            bridge.syncMagpieProviderKey(
                presetId = "openai",
                displayName = "OpenAI",
                protocol = "openai_compat",
                baseUrl = "https://api.openai.com/v1",
                defaultModel = "gpt-4o-mini",
                apiKey = "sk-test-initial",
            )
            val snap1 = bridge.currentSnapshot()
            assertTrue("hasMainModel must be true after initial sync", snap1.hasMainModel)
            assertEquals("gpt-4o-mini", snap1.mainModelLabel)
            assertEquals("gpt-4o-mini", testStore.configFor(ModelRole.Main)?.model)
            assertFalse("mainModelLabel must never leak ProviderConfig.id UUID", snap1.mainModelLabel == testStore.roles.value.main)

            // Verify TelegramViewModel.computeAvailableModels exposes the pure model ID ("gpt-4o-mini")
            E2eViewModelFixture().use { fix ->
                val liveModels = fix.vm.computeAvailableModels(TelegramUiState(mikaSnapshot = snap1))
                val mikaOpt = liveModels.firstOrNull { it.providerId == "mika" }
                assertNotNull(mikaOpt)
                assertEquals("gpt-4o-mini", mikaOpt!!.modelId)
            }

            // 2. Re-syncing the SAME provider ("OpenAI") with "gpt-5" updates ModelRole.Main to "gpt-5"
            bridge.syncMagpieProviderKey(
                presetId = "openai",
                displayName = "OpenAI",
                protocol = "openai_compat",
                baseUrl = "https://api.openai.com/v1",
                defaultModel = "gpt-5",
                apiKey = "sk-test-updated",
            )
            val snap2 = bridge.currentSnapshot()
            assertTrue(snap2.hasMainModel)
            assertEquals("gpt-5", snap2.mainModelLabel)
            assertEquals("gpt-5", testStore.configFor(ModelRole.Main)?.model)

            // 3. Blank/whitespace defaultModel skips role assignment safely without crashing or clobbering gpt-5
            bridge.syncMagpieProviderKey(
                presetId = "openai",
                displayName = "OpenAI",
                protocol = "openai_compat",
                baseUrl = "https://api.openai.com/v1",
                defaultModel = "   ",
                apiKey = "sk-test-blank-model",
            )
            val snap3 = bridge.currentSnapshot()
            assertTrue(snap3.hasMainModel)
            assertEquals("gpt-5", snap3.mainModelLabel)
            assertEquals("gpt-5", testStore.configFor(ModelRole.Main)?.model)
        } finally {
            bridge.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun otaValidatorRejectsQueryFragmentDoubleEncodingBadSegmentsBadIntegersAndUntrustedAssetWithoutThrowing() {
        val rejectedUrls = listOf(
            "https://github.com/fabushiandroid/fabushi-android/releases/download/v2.7.0/a.apk?redirect=https://evil.com",
            "https://github.com/fabushiandroid/fabushi-android/releases/download/v2.7.0/a.apk#evil",
            "https://github.com/fabushiandroid/fabushi-android/releases/download/%252e%252e/a.apk",
            "https://github.com/fabushiandroid/fabushi-android/releases/download/v2.7.0",
            "https://github.com/fabushiandroid/fabushi-android/releases/download/v2.7.0/sub/a.apk",
            "https://github.com/fabushiandroid/fabushi-android/releases/download/not-a-tag/a.apk",
            "https://github.com/fabushiandroid/fabushi-android/releases/download/v2.7.0/.hidden.apk",
        )
        for (bad in rejectedUrls) {
            try {
                AndroidUpdateValidator.trustedReleaseDownloadUrl(bad)
                fail("Expected IllegalArgumentException for OTA URL: $bad")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }

        val sha = "b".repeat(64)
        val goodAssets = JSONArray().put(
            ArtEmulatingJSONObject(
                """{"name":"app.apk","size":1048576,"browser_download_url":"https://github.com/fabushiandroid/fabushi-android/releases/download/v2.7.0/app.apk"}""",
            ),
        )
        val badManifests = listOf(
            """{"schemaVersion":1,"repository":"fabushiandroid/fabushi-android","tag":"v2.7.0","version":"2.7.0","versionCode":20700,"apk":"app.apk","sha256":"$sha","size":-500}""",
            """{"schemaVersion":1,"repository":"fabushiandroid/fabushi-android","tag":"v2.7.0","version":"2.7.0","versionCode":20700,"apk":"app.apk","sha256":"$sha","size":0}""",
            """{"schemaVersion":1,"repository":"fabushiandroid/fabushi-android","tag":"v2.7.0","version":"2.7.0","versionCode":20700,"apk":"app.apk","sha256":"$sha","size":null}""",
            """{"schemaVersion":"1","repository":"fabushiandroid/fabushi-android","tag":"v2.7.0","version":"2.7.0","versionCode":20700,"apk":"app.apk","sha256":"$sha","size":1048576}""",
            """{"schemaVersion":1.9,"repository":"fabushiandroid/fabushi-android","tag":"v2.7.0","version":"2.7.0","versionCode":20700,"apk":"app.apk","sha256":"$sha","size":1048576}""",
            """{"schemaVersion":1,"repository":"fabushiandroid/fabushi-android","tag":"v2.7.0","version":"2.7.0","versionCode":"20700","apk":"app.apk","sha256":"$sha","size":1048576}""",
        )
        for (raw in badManifests) {
            val res = AndroidUpdateValidator.parseReleaseManifest(
                manifest = ArtEmulatingJSONObject(raw),
                expectedTag = "v2.7.0",
                currentVersion = "2.5.0",
                currentVersionCode = 20500L,
                assets = goodAssets,
                notes = null,
                maxApkBytes = 500L * 1024L * 1024L,
            )
            assertNull("Expected manifest rejection for: $raw", res)
        }

        // Untrusted asset URL must return null instead of throwing uncaught IllegalArgumentException (OTA-03)
        val validManifest = ArtEmulatingJSONObject(
            """{"schemaVersion":1,"repository":"fabushiandroid/fabushi-android","tag":"v2.7.0","version":"2.7.0","versionCode":20700,"apk":"app.apk","sha256":"$sha","size":1048576}""",
        )
        val evilAssets = JSONArray().put(
            ArtEmulatingJSONObject(
                """{"name":"app.apk","size":1048576,"browser_download_url":"https://evil.com/app.apk"}""",
            ),
        )
        assertNull(
            AndroidUpdateValidator.parseReleaseManifest(
                manifest = validManifest,
                expectedTag = "v2.7.0",
                currentVersion = "2.5.0",
                currentVersionCode = 20500L,
                assets = evilAssets,
                notes = null,
                maxApkBytes = 500L * 1024L * 1024L,
            ),
        )
    }

    @Test
    fun secretStrippingHandlesNestedArraysPaddedKeysCompositeNamesAndAskUiValidationRejectsInvalidForms() {
        // 1. Nested JSONArray inside JSONArray completely stripped (SEC-01)
        val nestedMatrix = JSONObject(
            """{"matrix":[[{"apiKey":"SECRET_MATRIX_LEAK","passPhrase":"SECRET_MATRIX_2","safe":"ok"}]],"ok":true}""",
        )
        val cleaned = AgentPayloadParsers.stripSecretsFromJson(nestedMatrix)
        assertFalse(cleaned.toString().contains("SECRET_MATRIX_LEAK"))
        assertFalse(cleaned.toString().contains("SECRET_MATRIX_2"))
        val innerObj = cleaned.getJSONArray("matrix").getJSONArray(0).getJSONObject(0)
        assertEquals("ok", innerObj.getString("safe"))
        assertFalse(innerObj.has("apiKey"))
        assertFalse(innerObj.has("passPhrase"))

        // 2. Padded arbitrary isSecret=true field (" field_1 ") masked AND stripped
        val fields = listOf(AskUiFormField(id = "field_1", name = "field_1", isSecret = true))
        val paddedForm = mapOf(" field_1 " to "TOP_SECRET_PADDED", "note" to "ok")
        val strippedPadded = AgentPayloadParsers.stripSecretFields(paddedForm, fields)
        assertEquals(mapOf("note" to "ok"), strippedPadded)
        val maskedPadded = AgentPayloadParsers.maskSecretFields(paddedForm, fields)
        assertEquals("••••••••", maskedPadded[" field_1 "])
        assertEquals("ok", maskedPadded["note"])

        // 3. Composite secret names matched; benign words like "pinned", "opinion", "refreshTokenPreserved" preserved
        val secretNames = listOf(
            "secret_key", "user_pin", "wallet_pin", "otp_code", "sms_otp",
            "totp_code", "card_cvv2", "password_confirm", "private_key_pem",
            "auth_credentials", "auth_code",
        )
        for (name in secretNames) {
            assertTrue("Expected isSecretFieldName('$name') == true", AgentPayloadParsers.isSecretFieldName(name))
        }
        val benignNames = listOf("pinned", "opinion", "spin", "spin_code", "desktop", "refreshTokenPreserved", "username")
        for (name in benignNames) {
            assertFalse("Expected isSecretFieldName('$name') == false", AgentPayloadParsers.isSecretFieldName(name))
        }

        // 4. AskUi validation hardening (ASKUI-01)
        assertTrue(
            AgentPayloadParsers.validateAskUiBlock(
                AskUiBlockModel(
                    id = "f-proto",
                    kind = AskUiBlockKind.FORM,
                    title = "Form",
                    fields = listOf(AskUiFormField(id = "f1", name = "__proto__")),
                ),
            ).isFailure,
        )
        assertTrue(
            AgentPayloadParsers.validateAskUiBlock(
                AskUiBlockModel(
                    id = "f-under",
                    kind = AskUiBlockKind.FORM,
                    title = "Form",
                    fields = listOf(AskUiFormField(id = "f1", name = "_secret")),
                ),
            ).isFailure,
        )
        assertTrue(
            AgentPayloadParsers.validateAskUiBlock(
                AskUiBlockModel(
                    id = "qr-hold",
                    kind = AskUiBlockKind.QUICK_REPLIES,
                    title = "Quick",
                    confirmHoldMs = 800,
                    options = listOf(AskUiOption("yes", "Yes")),
                ),
            ).isFailure,
        )
        assertTrue(
            AgentPayloadParsers.validateAskUiBlock(
                AskUiBlockModel(id = "choice-empty", kind = AskUiBlockKind.CHOICE, title = "Choice", options = emptyList()),
            ).isFailure,
        )
        assertTrue(
            AgentPayloadParsers.validateAskUiBlock(
                AskUiBlockModel(id = "qr-empty", kind = AskUiBlockKind.QUICK_REPLIES, title = "Quick", options = emptyList()),
            ).isFailure,
        )
        assertTrue(
            AgentPayloadParsers.validateAskUiBlock(
                AskUiBlockModel(
                    id = "case-dup",
                    kind = AskUiBlockKind.CHOICE,
                    title = "Choice",
                    options = listOf(AskUiOption("optA", "A"), AskUiOption("opta", "B")),
                ),
            ).isFailure,
        )
    }

    @Test
    fun wave2EndToEndE2eeMultiTakeoverZoomScheduledCompactWhatsNewTranslateCommunityMikaAndAccountSwitch() {
        // 1. NaN / Infinity zoom & pan math safety (C2-#4)
        assertEquals(1f, clampMediaZoomScale(Float.NaN), 0.0001f)
        assertEquals(1f, clampMediaZoomScale(Float.POSITIVE_INFINITY), 0.0001f)
        assertEquals(1f, clampMediaZoomScale(Float.NEGATIVE_INFINITY), 0.0001f)
        assertEquals(Offset.Zero, clampMediaPanOffset(Offset(100f, 100f), Float.NaN, 1000, 800))
        val nanPan = clampMediaPanOffset(Offset(Float.NaN, Float.POSITIVE_INFINITY), 2f, 1000, 800)
        assertTrue(nanPan.x.isFinite() && nanPan.y.isFinite())
        assertEquals(Offset.Zero, nanPan)
        val infPan = clampMediaPanOffset(Offset(Float.POSITIVE_INFINITY, -999999f), Float.POSITIVE_INFINITY, 1000, 800)
        assertTrue(infPan.x.isFinite() && infPan.y.isFinite())
        assertEquals(Offset.Zero, infPan)

        // 2. Stage extensionless Rust media_cache file with proper filename/extension (C2-#2)
        val stageApp = TestFabushiApplication()
        try {
            val cacheDir = File(stageApp.filesDir, "media_cache").apply { mkdirs() }
            val rawShaFile = File(cacheDir, "a".repeat(64)).apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val staged = stageMediaFileForSharing(stageApp, rawShaFile, "report.pdf", "msg-99")
            assertEquals("report.pdf", staged.name)
            assertTrue(staged.parentFile?.name == "fabushi-media")
            assertEquals(4L, staged.length())
        } finally {
            stageApp.cleanup()
        }

        // 3. Post-unlock WhatsNewSheet auto-prompt (C2-#8 / Rev2-#3) + Passcode single-flight
        val wnApp = TestFabushiApplication()
        E2eViewModelFixture(app = wnApp).use { fix ->
            awaitState(fix.vm) { it.syncStatusLabel != "同步中…" }
            // Stays false while unauthenticated
            assertFalse(fix.vm.state.value.whatsNewVisible)
            // Configure passcode & lock before entering offline mode
            fix.vm.configurePasscode("2468")
            awaitState(fix.vm) { it.passcodeConfigured }
            fix.vm.lockAppNow()
            assertTrue(fix.vm.state.value.isLocked)
            fix.vm.enterOfflineLocalMode()
            // Must remain hidden while locked!
            assertFalse(fix.vm.state.value.whatsNewVisible)
            // Unlocking via verifyPasscode triggers WhatsNewSheet automatically!
            assertTrue(runBlocking { fix.vm.verifyPasscode("2468") })
            assertFalse(fix.vm.state.value.isLocked)
            assertFalse(fix.vm.state.value.passcodeVerifying)
            assertTrue("WhatsNewSheet must auto-show after unlocking passcode", fix.vm.state.value.whatsNewVisible)
            fix.vm.setWhatsNewVisible(false)
            assertEquals(FabushiWhatsNewCatalog.CURRENT_RELEASE_VERSION, wnApp.telegramPrefs().getString("whats_new_seen_version", null))
        }

        // 4. Full server-backed integration tests for all remaining Wave 2 fixes
        MockGpuiTelegramServer().use { server ->
            val botUserId = 9601L
            server.seedBot(
                MockGpuiTelegramServer.MockBot(
                    botUserId = botUserId,
                    ownerUserId = 1L,
                    agentId = "wave2-bot",
                    username = "wave2_bot",
                    displayName = "Wave2 Bot",
                    description = "Assistant",
                    botToken = "tok_w2",
                    companionChatId = 101L,
                    preferredModel = "gpt-5",
                    isFabushi = true,
                ),
            )
            server.seedChat(
                MockGpuiTelegramServer.MockChat(
                    id = 101L,
                    ownerUserId = 1L,
                    title = "Wave2 Bot",
                    kind = "direct",
                    isBot = true,
                    peerUserId = botUserId,
                    lastMessageDateMs = System.currentTimeMillis(),
                ),
            )
            server.seedChat(
                MockGpuiTelegramServer.MockChat(
                    id = 102L,
                    ownerUserId = 1L,
                    title = "Empty Bot",
                    kind = "direct",
                    isBot = true,
                    peerUserId = botUserId,
                    lastMessageDateMs = System.currentTimeMillis() - 500L,
                ),
            )
            server.e2eeSupported = true
            server.serverTranslateEnabled = true
            server.connectorDiagnoseStatusById["gmail"] = 401
            server.seedScheduledMessage(
                101L,
                JSONObject()
                    .put("id", "sched-ms")
                    .put("text", "Scheduled via ms")
                    .put("scheduled_at_ms", 1_733_350_000_000L)
                    .put("schedule_date", 1_733_350_000L),
            )
            server.seedScheduledMessage(
                101L,
                JSONObject()
                    .put("id", "sched-sec")
                    .put("text", "Scheduled via seconds")
                    .put("schedule_date", 1_733_360_000L),
            )
            server.extraRouteHandler = { req, _ ->
                when {
                    req.method == "GET" && req.path.startsWith("/api/v1/community/posts/") -> {
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put(
                                "thread",
                                JSONObject()
                                    .put(
                                        "post",
                                        JSONObject()
                                            .put("post_id", "at-root-1")
                                            .put("uri", "at://did:plc:root/app.bsky.feed.post/1")
                                            .put("text", "Root ATProto post"),
                                    )
                                    .put(
                                        "replies",
                                        JSONArray().put(
                                            JSONObject().put(
                                                "post",
                                                JSONObject()
                                                    .put("post_id", "at-reply-1")
                                                    .put("uri", "at://did:plc:reply/app.bsky.feed.post/2")
                                                    .put("text", "Nested ATProto reply"),
                                            ),
                                        ),
                                    ),
                            ),
                        )
                    }
                    else -> null
                }
            }

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fix ->
                fix.loginAndConnect(server, "alice", "password123", awaitWs = true)
                awaitState(fix.vm, description = "chats ready") { it.chats.any { c -> c.id == "101" } }
                fix.vm.openChat("101")

                // 4a. Real X3DH prekeys + E2EE safetyFingerprint reads Rust "key_sha256_hex" (64-char SHA-256 hex, NOT chatId) (C2-#1)
                fix.vm.publishE2eePrekeys()
                awaitCondition(description = "prekeys published to mock server") {
                    server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/e2ee/prekeys" }
                }
                fix.vm.createSecretChat("1")
                val afterSecret = awaitState(fix.vm, description = "secret chat created") {
                    it.chats.any { c -> c.isSecretChat }
                }
                val secChat = afterSecret.chats.first { it.isSecretChat }
                assertTrue(
                    "secretFingerprintSeed must be real 64-char key_sha256_hex (was '${secChat.secretFingerprintSeed}')",
                    secChat.secretFingerprintSeed.matches(Regex("^[a-f0-9]{64}$")),
                )
                assertTrue(secChat.secretFingerprintSeed != secChat.id)

                // 4b. Multi-takeover connector diagnose -> reconnect -> 2nd diagnose -> 2nd reconnect (C2-#3)
                fix.vm.diagnoseMarketplaceConnection("gmail", targetChatId = 101L)
                awaitState(fix.vm, description = "1st connector card created") {
                    it.localCardsByChat[101L].orEmpty().any { c -> c.cardId == "connector-reauth-gmail" && !c.terminal }
                }
                fix.vm.reconnectMarketplaceConnection("gmail", targetChatId = 101L)
                awaitState(fix.vm, description = "1st connector card completed") {
                    it.localCardsByChat[101L].orEmpty().any { c -> c.cardId == "connector-reauth-gmail" && c.terminal }
                }
                // Token expires a 2nd time -> 2nd diagnose allocates distinct takeover ID while preserving terminal 1st card
                server.connectorDiagnoseStatusById["gmail"] = 401
                fix.vm.diagnoseMarketplaceConnection("gmail", targetChatId = 101L)
                val secondCardId = awaitState(fix.vm, description = "2nd takeover connector card created") {
                    it.localCardsByChat[101L].orEmpty().any { c -> c.cardId.startsWith("connector-reauth-gmail_takeover_") && !c.terminal }
                }.localCardsByChat[101L]!!.first { it.cardId.startsWith("connector-reauth-gmail_takeover_") }.cardId
                fix.vm.clearToastBanner()
                fix.vm.reconnectMarketplaceConnection("gmail", targetChatId = 101L)
                val afterSecondReconnect = awaitState(fix.vm, description = "2nd takeover connector card completed") {
                    it.localCardsByChat[101L].orEmpty().any { c -> c.cardId == secondCardId && c.terminal }
                }
                assertFalse(
                    "Must never fail with TERMINAL_CARD_IMMUTABLE toast",
                    afterSecondReconnect.toastBanner.orEmpty().contains("TERMINAL_CARD_IMMUTABLE"),
                )

                // 4c. Scheduled messages: scheduled_at_ms & Unix-second schedule_date * 1000 (C2-#5)
                fix.vm.refreshScheduledMessages("101")
                val sched = awaitState(fix.vm, description = "scheduled messages parsed") {
                    it.scheduledMessagesByChat["101"].orEmpty().size >= 2
                }.scheduledMessagesByChat["101"]!!
                assertEquals(1_733_350_000_000L, sched.first { it.id == "sched-ms" }.scheduledAtMs)
                assertEquals(1_733_360_000_000L, sched.first { it.id == "sched-sec" }.scheduledAtMs)

                // 4d. /compact empty-chat 0-HTTP guard EVEN AFTER openContextUsageSheet + afterTokens == 0L preservation (C2-#6)
                fix.vm.openContextUsageSheet("102")
                assertTrue(fix.vm.state.value.contextUsageByChat["102"]!!.estimated)
                val compactReqsBeforeEmpty = server.recordedRequests.count { it.path == "/api/v1/chats/102/compact" }
                fix.vm.compactChatContext("102")
                assertEquals(compactReqsBeforeEmpty, server.recordedRequests.count { it.path == "/api/v1/chats/102/compact" })

                fix.vm.sendComposerMessage("101", "Hello translation and compact")
                val sentMsg = awaitState(fix.vm, description = "message sent to 101") {
                    it.messagesByChat["101"].orEmpty().any { m -> m.id.toLongOrNull() != null && m.text.contains("Hello translation") }
                }.messagesByChat["101"]!!.first { m -> m.text.contains("Hello translation") }

                server.compactResultByChat[101L] = JSONObject()
                    .put("compactionId", "cmp-zero")
                    .put("beforeTokens", 1200L)
                    .put("afterTokens", 0L)
                    .put("reportedByServer", true)
                fix.vm.compactChatContext("101")
                val afterZeroCompact = awaitState(fix.vm, description = "zero-token compaction") {
                    it.contextUsageByChat["101"]?.compactionId == "cmp-zero"
                }
                assertEquals(0L, afterZeroCompact.contextUsageByChat["101"]!!.usedTokens)
                assertFalse(afterZeroCompact.contextUsageByChat["101"]!!.estimated)
                // Recomputing ContextUsageEngine must preserve 0L server-reported tokens (no re-inflation!)
                val recomputed = fix.vm.resolveContextUsageForChat("101")
                assertEquals(0L, recomputed.usedTokens)
                assertFalse(recomputed.estimated)

                // 4e. Authenticated translateMessage invokes telegram.server.translateMessage (C2-#9)
                fix.vm.translateMessage("101", sentMsg.id)
                val afterTranslate = awaitState(fix.vm, description = "server translation applied") {
                    it.messagesByChat["101"].orEmpty().firstOrNull { m -> m.id == sentMsg.id }?.translatedText != null
                }
                val translated = afterTranslate.messagesByChat["101"]!!.first { it.id == sentMsg.id }.translatedText!!
                assertTrue(translated.contains("Hello translation"))
                assertTrue(server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/messages/translate" })

                // 4f. WS ChatPlanUpdated accepts camelCase chatId (C2-#9)
                server.pushWsEvent(
                    JSONObject()
                        .put("type", "Update")
                        .put(
                            "payload",
                            JSONObject()
                                .put("type", "ChatPlanUpdated")
                                .put(
                                    "data",
                                    JSONObject()
                                        .put("chatId", 101L)
                                        .put(
                                            "chatPlan",
                                            JSONObject()
                                                .put("planId", "ws-camel-plan")
                                                .put(
                                                    "steps",
                                                    JSONArray()
                                                        .put(JSONObject().put("id", "s1").put("text", "One").put("status", "completed"))
                                                        .put(JSONObject().put("id", "s2").put("text", "Two").put("status", "in_progress"))
                                                        .put(JSONObject().put("id", "s3").put("text", "Three").put("status", "pending")),
                                                ),
                                        ),
                                ),
                        )
                        .toString(),
                )
                awaitState(fix.vm, description = "camelCase ChatPlanUpdated applied") {
                    it.chatPlansByChat[101L]?.planId == "ws-camel-plan"
                }

                // 4g. ATProto thread object {"thread":{"post":{"post_id":...},"replies":[...]}} (C2-#9)
                fix.vm.loadPostThread("at://did:plc:root/app.bsky.feed.post/1")
                val threadPosts = awaitState(fix.vm, description = "ATProto thread parsed") {
                    it.communityState.activeThreadPosts.size >= 2
                }.communityState.activeThreadPosts
                assertEquals("at-root-1", threadPosts[0].id)
                assertEquals("at-reply-1", threadPosts[1].id)

                // 4h. Mika unification (MIKA-03): mid-sentence "Done" stays running, AskUi approve/stop routes to bridge without chat text
                val mikaEvents = MutableSharedFlow<MikaChannelCardEvent>(extraBufferCapacity = 16)
                val confirmDecisions = CopyOnWriteArrayList<Pair<Boolean, String?>>()
                val stopCalled = AtomicBoolean(false)
                var stepSink: ((String) -> Unit)? = null
                fix.vm.attachMikaBridge(
                    object : MikaBridgeCallbacks {
                        override fun currentSnapshot(): MikaBridgeUiSnapshot = MikaBridgeUiSnapshot(available = true)
                        override fun channelEvents(): SharedFlow<MikaChannelCardEvent> = mikaEvents
                        override fun submitPhoneTask(prompt: String, sourceConversationId: String?, onStepUpdate: (String) -> Unit) {
                            stepSink = onStepUpdate
                        }
                        override fun stopActiveTask() {
                            stopCalled.set(true)
                        }
                        override fun resolveConfirmation(approved: Boolean, threadId: String?, askId: String?) {
                            confirmDecisions.add(approved to askId)
                        }
                    },
                )
                fix.vm.runWithMikaFromChat("101", "Open Wi-Fi settings")
                stepSink?.invoke("Done opening Settings, now tapping Wi-Fi")
                val midState = awaitState(fix.vm, description = "mid-sentence Done keeps running") {
                    it.messagesByChat["101"].orEmpty().any { m -> m.mikaStepLogs.any { l -> l.contains("Done opening Settings") } }
                }
                assertTrue("Mid-sentence 'Done' must NOT remove mika-101 background task", midState.backgroundTasks.any { it.id == "mika-101" })
                assertEquals("running", midState.messagesByChat["101"]!!.last { it.mikaTaskId != null }.mikaTaskStatus)

                // Emit ASK_CONFIRM with reserved askId="system" -> falls back to valid ID, and AskUi approve routes to bridge (NOT sendMessage!)
                val msgCountBeforeConfirm = fix.vm.state.value.messagesByChat["101"].orEmpty().size
                mikaEvents.tryEmit(
                    MikaChannelCardEvent(
                        deliveryId = "del-confirm-1",
                        peer = ChannelPeer(TelegramMikaChannel.ID, "user:1", "101"),
                        threadId = "101",
                        kind = MikaChannelCardEvent.Kind.ASK_CONFIRM,
                        text = "Approve tapping Wi-Fi?",
                        askId = "system",
                    ),
                )
                val confirmCard = awaitState(fix.vm, description = "Mika confirm card delivered") {
                    it.messagesByChat["101"].orEmpty().any { m -> m.id == "mika-evt-del-confirm-1" }
                }.messagesByChat["101"]!!.first { it.id == "mika-evt-del-confirm-1" }
                assertNotNull(confirmCard.askUiBlock)
                assertTrue(confirmCard.askUiBlock!!.id.startsWith("mika-confirm-"))
                fix.vm.resolveAskUiBlock("101", confirmCard.id, AskUiOption("approve", "批准执行"))
                assertEquals(1, confirmDecisions.size)
                assertTrue(confirmDecisions.first().first)
                assertEquals("submitted", fix.vm.state.value.askUiBlocksByMessage[confirmCard.id]?.status)
                assertFalse(
                    "Resolving Mika AskUi must NOT send literal '批准执行' text message to chat",
                    fix.vm.state.value.messagesByChat["101"].orEmpty().drop(msgCountBeforeConfirm).any { it.outgoing && it.text == "批准执行" },
                )
                // Stopping task cleans up mika-101 background task
                fix.vm.clickInlineButton("101", InlineKeyboardButtonModel("stop", "Stop", InlineKeyboardButtonKind.MIKA_ACTION, "stop_task"))
                assertTrue(stopCalled.get())
                assertTrue(fix.vm.state.value.backgroundTasks.none { it.id == "mika-101" })

                // 4i. switchAccount persists activeAccountId AFTER refreshAllFromHost() AND wipes sensitive fields (AUTH-01, Rev2-#2)
                fix.vm.createServerBot("TokenBot", "token_leak_bot", "Check wipe")
                awaitState(fix.vm, description = "lastCreatedBotToken set") { !it.lastCreatedBotToken.isNullOrBlank() }
                fix.vm.requestDeviceVaultSync()
                awaitState(fix.vm, description = "userVault sync code set") { !it.userVault.activeSyncVerificationCode.isNullOrBlank() }
                fix.vm.openInChatBrowser("https://example.com/private")
                assertTrue(fix.vm.state.value.inChatBrowser.visible)

                fix.vm.addAccount("Switched First", "", "switched_first")
                val firstAccId = awaitState(fix.vm, description = "first extra account added") {
                    it.accounts.any { a -> a.username == "@switched_first" }
                }.accounts.first { it.username == "@switched_first" }.id
                fix.vm.addAccount("Switched Second", "", "switched_second")
                awaitState(fix.vm, description = "second extra account added") {
                    it.accounts.any { a -> a.username == "@switched_second" }
                }

                val grantsBeforeSwitch = server.recordedRequests.count { it.path == "/api/v1/mcp/grants" }
                fix.vm.switchAccount(firstAccId)
                // Wait until refreshAllFromHost() triggered by switchAccount has COMPLETED!
                awaitCondition(description = "refreshAllFromHost completed after switchAccount") {
                    server.recordedRequests.count { it.path == "/api/v1/mcp/grants" } > grantsBeforeSwitch &&
                        fix.vm.state.value.syncStatusLabel != "同步中…"
                }
                val settled = fix.vm.state.value
                assertEquals("activeAccountId must remain switched account after refreshAllFromHost", firstAccId, settled.activeAccountId)
                assertTrue(settled.accounts.first { it.id == firstAccId }.isActive)
                assertNull("lastCreatedBotToken must be wiped on switchAccount", settled.lastCreatedBotToken)
                assertNull("userVault sync code must be wiped on switchAccount", settled.userVault.activeSyncVerificationCode)
                assertTrue("backgroundTasks must be wiped on switchAccount", settled.backgroundTasks.isEmpty())
                assertFalse("inChatBrowser must be closed on switchAccount", settled.inChatBrowser.visible)

                // 4j. Synchronous logout wipe clears both active account AND "default" fallback SQLite local cards (AUTH-02)
                fix.vm.upsertLocalCard(
                    chatId = 101L,
                    cardKind = "ErrorCard",
                    payloadJson = JSONObject().put("msg", "logout-wipe-check"),
                    cardId = "card-logout-check",
                )
                awaitState(fix.vm, description = "local card persisted before logout") {
                    it.localCardsByChat[101L].orEmpty().any { c -> c.cardId == "card-logout-check" }
                }
                fix.vm.signOutToAuthWizard()
                assertFalse(fix.vm.state.value.isAuthenticated)
                assertTrue(fix.vm.state.value.localCardsByChat.isEmpty())
                fix.vm.hydrateLocalCardsForChat(101L)
                awaitCondition(description = "local cards remain empty after sync logout wipe") {
                    fix.vm.state.value.localCardsByChat[101L]?.isEmpty() == true
                }
            }
        }
    }
}

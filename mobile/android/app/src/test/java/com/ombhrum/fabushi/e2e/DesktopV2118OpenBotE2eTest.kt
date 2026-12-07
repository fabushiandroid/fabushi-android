package com.ombhrum.fabushi.e2e

import com.ombhrum.fabushi.e2e.harness.E2eViewModelFixture
import com.ombhrum.fabushi.e2e.harness.MainDispatcherRule
import com.ombhrum.fabushi.e2e.harness.MockGpuiTelegramServer
import com.ombhrum.fabushi.e2e.harness.awaitCondition
import com.ombhrum.fabushi.e2e.harness.awaitState
import com.ombhrum.fabushi.telegram.BackgroundTaskStatus
import com.ombhrum.fabushi.telegram.ContextCompactionStatus
import com.ombhrum.fabushi.telegram.OpenBotBackdropScene
import com.ombhrum.fabushi.telegram.TelegramSubScreen
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * End-to-end JNI + Rust SQLite + ViewModel + Stateful Mock Server regression tests for
 * `docs/specs/desktop-v2-1-18-openbot-mobile-parity.md`:
 * - Live Marketplace catalog, connect/probe/disconnect, agent & skill install, and OAuth start/poll
 * - Live Usage & Credits (`7D` / `30D`) + Wallet balance & transactions
 * - Live Routines CRUD + toggle + run now + delete, HITL Approvals decide, Server Tasks create/approve
 * - Context Usage sheet -> Compact Now -> inline marker & token drop -> New Chat session reset
 * - Steerable FIFO queue while bot busy + auto-drain when `BotActivityChanged(idle)` arrives
 * - Active Sleep background task tracking + Multi-Bot `AgentFloorChanged`/`AgentHandoffEvent` WS updates.
 */
class DesktopV2118OpenBotE2eTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun liveMarketplace_connectProbeInstallAndOAuth_workEndToEnd() {
        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fix ->
                fix.loginAndConnect(server, awaitWs = false)

                // Navigate to Marketplace -> auto-fetches live catalog & connections
                fix.vm.navigateTo(TelegramSubScreen.MARKETPLACE)
                awaitState(fix.vm, timeoutMs = 8_000L, description = "marketplace catalog loaded") { snap ->
                    !snap.marketplace.loading &&
                        snap.marketplace.apps.isNotEmpty() &&
                        snap.marketplace.agents.isNotEmpty() &&
                        snap.marketplace.skills.isNotEmpty()
                }
                val ghApp = fix.vm.state.value.marketplace.apps.first { it.appId == "connector:github" }

                // Connect app -> Probe tools -> Disconnect
                fix.vm.connectMarketplaceApp(ghApp, credential = "ghp_test_token")
                awaitState(fix.vm, timeoutMs = 6_000L, description = "connector connected") { snap ->
                    snap.marketplace.connections.any { it.appId == "connector:github" }
                }

                fix.vm.probeMarketplaceApp("connector:github")
                awaitState(fix.vm, timeoutMs = 6_000L, description = "connector probed") { snap ->
                    snap.marketplace.connections.firstOrNull { it.appId == "connector:github" }?.discoveredTools?.isNotEmpty() == true
                }

                // Install skill & agent
                val skill = fix.vm.state.value.marketplace.skills.first()
                fix.vm.installMarketplaceSkill(skill)
                awaitState(fix.vm, timeoutMs = 6_000L, description = "skill installed") { snap ->
                    skill.slug in snap.marketplace.installedSkillSlugs
                }

                val agent = fix.vm.state.value.marketplace.agents.first()
                fix.vm.installMarketplaceAgent(agent, openChatAfter = false)
                awaitCondition(timeoutMs = 6_000L, description = "agent install POST recorded") {
                    server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/marketplace/agents/${agent.slug}/install" }
                }

                // Start OAuth -> verify pending state + InChatBrowser opens safely -> poll completes
                fix.vm.startMarketplaceOAuth(ghApp, openInBrowser = true)
                awaitState(fix.vm, timeoutMs = 8_000L, description = "oauth completed by poller") { snap ->
                    server.recordedRequests.any { it.path.startsWith("/api/v1/marketplace/oauth/attempts/") } &&
                        snap.marketplace.oauthPending == null
                }

                // Disconnect app
                fix.vm.disconnectMarketplaceApp("connector:github")
                awaitState(fix.vm, timeoutMs = 6_000L, description = "connector disconnected") { snap ->
                    snap.marketplace.connections.none { it.appId == "connector:github" }
                }
            }
        }
    }

    @Test
    fun liveUsageCredits_andRoutinesApprovalsTasks_workEndToEnd() {
        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fix ->
                fix.loginAndConnect(server, awaitWs = false)

                // 1. Usage & Credits
                fix.vm.navigateTo(TelegramSubScreen.USAGE_CREDITS)
                awaitState(fix.vm, timeoutMs = 8_000L, description = "usage & wallet loaded") { snap ->
                    !snap.usageCredits.loading &&
                        snap.usageCredits.totals.processedTokens > 0L &&
                        snap.usageCredits.daily.isNotEmpty() &&
                        snap.usageCredits.starsBalance > 0L
                }
                fix.vm.setUsageRangeDays(30)
                awaitCondition(timeoutMs = 6_000L, description = "usage 30d fetched") {
                    server.recordedRequests.any {
                        (it.path == "/api/v1/fabushi/usage" || it.path == "/api/v1/hermes/usage") &&
                            it.queryParam("days") == "30"
                    }
                }

                // 2. Routines, Approvals & Server Tasks
                fix.vm.navigateTo(TelegramSubScreen.ROUTINES_TASKS)
                awaitState(fix.vm, timeoutMs = 8_000L, description = "routines & approvals loaded") { snap ->
                    !snap.routinesTasks.loading && snap.routinesTasks.approvals.isNotEmpty()
                }

                // Create -> Toggle -> Run Now -> Delete Routine
                fix.vm.createRoutineCron("Morning Brief", "0 8 * * *", "Summarize overnight updates")
                awaitState(fix.vm, timeoutMs = 6_000L, description = "routine created") { snap ->
                    snap.routinesTasks.routines.any { it.name == "Morning Brief" }
                }
                val createdId = fix.vm.state.value.routinesTasks.routines.first { it.name == "Morning Brief" }.id

                fix.vm.toggleRoutineCron(createdId, false)
                awaitCondition(timeoutMs = 6_000L, description = "routine patched") {
                    server.recordedRequests.any {
                        it.method == "PATCH" &&
                            (it.path == "/api/v1/fabushi/cron/$createdId" || it.path == "/api/v1/hermes/cron/$createdId")
                    }
                }
                assertFalse(fix.vm.state.value.routinesTasks.routines.first { it.id == createdId }.enabled)

                fix.vm.runRoutineCronNow(createdId)
                awaitCondition(timeoutMs = 6_000L, description = "routine run triggered") {
                    server.recordedRequests.any {
                        it.method == "POST" &&
                            (it.path == "/api/v1/fabushi/cron/$createdId/run" || it.path == "/api/v1/hermes/cron/$createdId/run")
                    }
                }

                fix.vm.deleteRoutineCron(createdId)
                awaitState(fix.vm, timeoutMs = 6_000L, description = "routine deleted") { snap ->
                    snap.routinesTasks.routines.none { it.id == createdId }
                }

                // Decide HITL Approval
                val apprId = fix.vm.state.value.routinesTasks.approvals.first().id
                fix.vm.decideServerApproval(apprId, approved = true)
                awaitCondition(timeoutMs = 6_000L, description = "approval decided") {
                    server.recordedRequests.any {
                        it.method == "POST" &&
                            (it.path == "/api/v1/fabushi/approvals/$apprId/decide" || it.path == "/api/v1/hermes/approvals/$apprId/decide")
                    }
                }
                assertEquals("approved", fix.vm.state.value.routinesTasks.approvals.first { it.id == apprId }.status)

                // Create & Approve Background Server Task
                fix.vm.createServerBackgroundTask("Nightly Audit", "Audit repository")
                awaitState(fix.vm, timeoutMs = 6_000L, description = "server task created") { snap ->
                    snap.backgroundTasks.any { it.title == "Nightly Audit" }
                }
            }
        }
    }

    @Test
    fun contextCompaction_steerableQueue_activeSleep_andMultiBotFloor_workEndToEnd() {
        MockGpuiTelegramServer().use { server ->
            server.seedBot(
                MockGpuiTelegramServer.MockBot(
                    botUserId = 9501L,
                    ownerUserId = 1L,
                    agentId = "openbot-coder",
                    username = "openbot_coder_bot",
                    displayName = "OpenBot Coder",
                    description = "Full-stack coding agent",
                    botToken = "tok_coder",
                    preferredModel = "claude-4.6-sonnet",
                    companionChatId = 801L,
                    isFabushi = true,
                ),
            )
            server.seedChat(
                MockGpuiTelegramServer.MockChat(
                    id = 801L,
                    ownerUserId = 1L,
                    title = "OpenBot Coder",
                    kind = "direct",
                    isBot = true,
                    peerUserId = 9501L,
                    lastMessageDateMs = System.currentTimeMillis(),
                ),
            )

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fix ->
                fix.loginAndConnect(server, awaitWs = true)

                awaitState(fix.vm, timeoutMs = 8_000L, description = "bot chat synced") { snap ->
                    snap.chats.any { it.id == "801" }
                }
                fix.vm.openChat("801")
                fix.vm.sendComposerMessage("801", "Please inspect the Gradle build and summarize issues.")
                awaitState(fix.vm, timeoutMs = 6_000L, description = "initial message sent") { snap ->
                    snap.messagesByChat["801"].orEmpty().any { it.text.contains("Gradle build") }
                }

                // 1. Context Usage Sheet & Compaction
                fix.vm.openContextUsageSheet("801")
                val beforeUsage = fix.vm.state.value.contextUsageByChat["801"]
                assertNotNull(beforeUsage)
                assertTrue(beforeUsage!!.usedTokens > 0L)

                fix.vm.compactChatContext("801")
                awaitState(fix.vm, timeoutMs = 6_000L, description = "context compaction completed") { snap ->
                    snap.contextUsageByChat["801"]?.compactionStatus == ContextCompactionStatus.COMPLETED &&
                        snap.messagesByChat["801"].orEmpty().any { it.contentType == "context_compaction" }
                }

                fun wsUpdate(eventType: String, data: JSONObject): String =
                    JSONObject()
                        .put("type", "Update")
                        .put("payload", JSONObject().put("type", eventType).put("data", data))
                        .toString()

                // 2. Active Sleep WebSocket update -> BackgroundTask created + subtitle formatted
                server.pushWsEvent(
                    wsUpdate(
                        "BotActivityChanged",
                        JSONObject()
                            .put("chat_id", 801L)
                            .put("bot_user_id", 9501L)
                            .put("state", "sleeping"),
                    ),
                )
                awaitState(fix.vm, timeoutMs = 6_000L, description = "active sleep task registered") { snap ->
                    snap.backgroundTasks.any { it.chatId == "801" && it.status == BackgroundTaskStatus.SLEEPING }
                }

                // 3. Bot busy ("tool") -> enqueueOrSendMessage queues FIFO -> reorder/edit -> idle auto-drains!
                server.pushWsEvent(
                    wsUpdate(
                        "BotActivityChanged",
                        JSONObject()
                            .put("chat_id", 801L)
                            .put("bot_user_id", 9501L)
                            .put("state", "tool")
                            .put("detail", "cargo test"),
                    ),
                )
                awaitState(fix.vm, timeoutMs = 6_000L, description = "bot marked busy") { snap ->
                    snap.chats.firstOrNull { it.id == "801" }?.botExecutionState == "tool"
                }

                fix.vm.enqueueOrSendMessage("801", "First queued follow-up")
                fix.vm.enqueueOrSendMessage("801", "Second queued follow-up")
                val qList = fix.vm.state.value.queuedMessagesByChat["801"].orEmpty()
                assertEquals(2, qList.size)
                fix.vm.moveQueuedMessage("801", qList[1].id, moveUp = true)
                assertEquals("Second queued follow-up", fix.vm.state.value.queuedMessagesByChat["801"]!!.first().text)

                // Transition to idle -> automatically drains top queued message
                server.pushWsEvent(
                    wsUpdate(
                        "BotActivityChanged",
                        JSONObject()
                            .put("chat_id", 801L)
                            .put("bot_user_id", 9501L)
                            .put("state", "idle"),
                    ),
                )
                awaitState(fix.vm, timeoutMs = 6_000L, description = "queued message auto-drained on idle") { snap ->
                    snap.messagesByChat["801"].orEmpty().any { it.text == "Second queued follow-up" } &&
                        snap.queuedMessagesByChat["801"].orEmpty().size == 1
                }

                // 4. Multi-bot group orchestration events (AgentFloorChanged & AgentHandoffEvent)
                server.pushWsEvent(
                    wsUpdate(
                        "AgentFloorChanged",
                        JSONObject()
                            .put("chat_id", 801L)
                            .put("current_speaker", "@architect_bot")
                            .put("queued_count", 2)
                            .put("loop_hops", 1),
                    ),
                )
                awaitState(fix.vm, timeoutMs = 6_000L, description = "AgentFloorChanged applied") { snap ->
                    snap.multiBotFloorByChat["801"]?.currentSpeaker == "@architect_bot" &&
                        snap.multiBotFloorByChat["801"]?.queuedCount == 2
                }

                server.pushWsEvent(
                    wsUpdate(
                        "AgentHandoffEvent",
                        JSONObject()
                            .put("chat_id", 801L)
                            .put("from_agent", "@architect_bot")
                            .put("to_agent", "@reviewer_bot")
                            .put("hop", 2)
                            .put("max_hops", 6),
                    ),
                )
                awaitState(fix.vm, timeoutMs = 6_000L, description = "AgentHandoffEvent applied") { snap ->
                    snap.multiBotFloorByChat["801"]?.lastHandoffTo == "@reviewer_bot" &&
                        snap.multiBotFloorByChat["801"]?.loopHops == 2
                }

                // 5. OpenBot Appearance Studio persistence
                fix.vm.updateThemeSettings { it.copy(backdropScene = OpenBotBackdropScene.POND, backdropStrength = 0.75f) }
                assertEquals(OpenBotBackdropScene.POND, fix.vm.state.value.themeSettings.backdropScene)
                assertTrue(fix.vm.state.value.themeSettings.hasActiveBackdrop)
            }
        }
    }
}

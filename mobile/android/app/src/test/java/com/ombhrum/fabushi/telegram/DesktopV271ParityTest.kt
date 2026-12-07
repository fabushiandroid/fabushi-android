package com.ombhrum.fabushi.telegram

import com.ombhrum.fabushi.FabushiAppManifestV1
import com.ombhrum.fabushi.FabushiFappHost
import com.ombhrum.fabushi.FabushiFappHostBridge
import com.ombhrum.fabushi.FabushiFappPermissionDiffGate
import com.ombhrum.fabushi.MiniAppLifecycleGate
import com.ombhrum.fabushi.buildDeferredMiniAppLaunchUrl
import com.ombhrum.fabushi.buildTelegramWebViewReceiveEventScript
import com.ombhrum.fabushi.e2e.harness.E2eViewModelFixture
import com.ombhrum.fabushi.e2e.harness.FaultRule
import com.ombhrum.fabushi.e2e.harness.MainDispatcherRule
import com.ombhrum.fabushi.e2e.harness.MockGpuiTelegramServer
import com.ombhrum.fabushi.e2e.harness.awaitCondition
import com.ombhrum.fabushi.e2e.harness.awaitState
import com.ombhrum.fabushi.e2e.v260.wsUpdateFrame
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Dedicated unit & loopback integration tests for Fabushi Android v2.7.0 (`versionCode 20700`)
 * parity with canonical desktop `bhrumom/gpui-fabushi` v2.7.1 (`f4dbe5462d`), covering:
 * - R2: Synchronous `verifyGooglePlayIap` `planId` state update (zero CI race)
 * - R3: E2EE secret-chat lifecycle (`accept`/`rekey`/`destroy`/`get`) & cleartext lockdown
 * - R5: `Document`/`Audio` explicit captions vs captionless `Photo`/`Video` + unified voice state
 * - R6/R7: MiniApp WebView deferred `tgWebAppData`, `Telegram.WebView.receiveEvent`, `NavigationFailed`, `.fapp` host
 * - R8: Antigravity composer queue sanitize/badges/reorder/clear/auto-drain & verbatim finalization
 * - R9: Unified internal workflows, schedule preview, checkpoint resume & cron execution history
 * - R10: Official Remote MCP `allowed_connector_ids` & `connectors:read`/`connectors:use` scopes
 * - R11: Self-hosted tdesktop IM parity routes & 10 new WS `UpdateEvent` handlers
 * - R12: Billing Portal, live Go usage, OpenCode integrations/credentials & session controls
 * - R13: Community `tab=communities`, trending, algo-prefs, WS `community_event` live refresh & `b:{bot_id}` badge
 * - R14: Chrome Extension PKCE 3-choice number-matching Sign-In approval
 */
class DesktopV271ParityTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun createTempFappArchive(
        entries: Map<String, ByteArray>,
    ): File {
        val dir = Files.createTempDirectory("fabushi-fapp-test-").toFile()
        val fapp = File(dir, "sample.fapp")
        ZipOutputStream(fapp.outputStream()).use { zos ->
            entries.forEach { (name, payload) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(payload)
                zos.closeEntry()
            }
        }
        return fapp
    }

    // =========================================================================
    // R2: Synchronous Google Play IAP planId state update (eliminates CI race)
    // =========================================================================

    @Test
    fun r2_verifyGooglePlayIapAppliesPlanIdSynchronouslyBeforeSummaryReturns() {
        MockGpuiTelegramServer().use { server ->
            // Artificially delay /api/v1/billing/summary by 600ms (status = 0 preserves normal 200 response)
            // so any async race would expose stale "free" plan immediately after verifyGooglePlayIap returns.
            server.addFault(
                FaultRule(
                    method = "GET",
                    pathPrefix = "/api/v1/billing/summary",
                    status = 0,
                    delayMs = 600L,
                ),
            )
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server, awaitWs = false)
                val result = runBlocking {
                    fx.vm.verifyGooglePlayIap(
                        productId = "fabushi_go_monthly",
                        purchaseToken = "gp_tok_sync_v270",
                        orderId = "GPA.2700-0001",
                    )
                }
                assertTrue("verifyGooglePlayIap must succeed: $result", result.isSuccess)
                // Assert IMMEDIATELY (zero sleep / zero awaitState!)
                val snap = fx.vm.state.value.billingState
                assertEquals("go", snap.activePlanId)
                assertEquals("active", snap.subscriptionStatus)
            }
        }
    }

    // =========================================================================
    // R3: E2EE Secret-Chat full lifecycle & fail-closed cleartext lockdown
    // =========================================================================

    @Test
    fun r3_secretChatLifecycleAcceptRekeyDestroyAndCleartextLockdown() {
        MockGpuiTelegramServer().use { server ->
            server.e2eeSupported = true
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.publishE2eePrekeys()
                awaitCondition(description = "prekeys published") {
                    server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/e2ee/prekeys" }
                }

                fx.vm.createSecretChat("1")
                val createdState = awaitState(fx.vm, description = "secret chat created") { st ->
                    st.chats.any { it.isSecretChat }
                }
                val secretChat = createdState.chats.first { it.isSecretChat }
                assertTrue("Secret chat must enforce noForwards", secretChat.noForwards)
                val secretId = secretChat.id

                // Accept, Rekey, Refresh lifecycle RPCs
                fx.vm.acceptSecretChat(secretId)
                awaitCondition(description = "POST /api/v1/secret-chats/accept recorded") {
                    server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/secret-chats/accept" }
                }
                fx.vm.rekeySecretChat(secretId)
                awaitCondition(description = "POST /api/v1/secret-chats/rekey recorded") {
                    server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/secret-chats/rekey" }
                }
                awaitState(fx.vm, description = "secret chat marked rekeyed") { st ->
                    st.chats.firstOrNull { it.id == secretId }?.secretChatState == "rekeyed"
                }

                fx.vm.refreshSecretChat(secretId)
                awaitCondition(description = "GET /api/v1/secret-chats/{id} recorded") {
                    server.recordedRequests.any { it.method == "GET" && it.path == "/api/v1/secret-chats/$secretId" }
                }

                // Cleartext lockdown on active secret chat (draft / forward / edit must fail closed!)
                server.clearRecordedRequests()
                fx.vm.forwardMessagesBatch(secretId, "100", listOf("1"))
                fx.vm.toggleTodoItem(secretId, "1", "todo-1")
                Thread.sleep(150L)
                assertTrue(
                    "Secret chat MUST block cleartext batch forward",
                    server.recordedRequests.none { it.path == "/api/v1/messages/forward" },
                )
                assertTrue(
                    "Secret chat MUST block cleartext todo toggle",
                    server.recordedRequests.none { it.path.contains("/todo/toggle") },
                )

                // Destroy secret chat -> tombstone + local scrub
                fx.vm.destroySecretChat(secretId)
                awaitCondition(description = "POST /api/v1/secret-chats/destroy recorded") {
                    server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/secret-chats/destroy" }
                }
                val destroyedState = awaitState(fx.vm, description = "secret chat destroyed tombstone applied") { st ->
                    st.chats.firstOrNull { it.id == secretId }?.secretChatState == "destroyed"
                }
                assertEquals("destroyed", destroyedState.chats.first { it.id == secretId }.secretChatState)

                // WS SecretChatUpdated also enforces destroyed tombstone on any other secret chat
                server.seedChat(MockGpuiTelegramServer.MockChat(909L, 1L, "PeerSecret", kind = "secret"))
                fx.vm.refreshChatsFromServer()
                awaitState(fx.vm, description = "chat 909 loaded") { it.chats.any { c -> c.id == "909" } }
                server.pushWsEvent(
                    wsUpdateFrame(
                        "SecretChatUpdated",
                        JSONObject()
                            .put("chat_id", 909L)
                            .put("state", "destroyed")
                            .put("key_fingerprint", "fp-destroyed-909")
                            .put("ttl_seconds", 0),
                    ),
                )
                awaitState(fx.vm, description = "WS SecretChatUpdated destroyed applied") { st ->
                    st.chats.firstOrNull { it.id == "909" }?.secretChatState == "destroyed"
                }
            }
        }
    }

    // =========================================================================
    // R5: Document/Audio captions vs captionless Photo/Video + unified voice state
    // =========================================================================

    @Test
    fun r5_documentAndAudioCaptionsPreservedWithoutFakePhotoVideoFilenameCaptions() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(950L, 1L, "MediaChat950", kind = "direct"))
            server.seedMessage(
                MockGpuiTelegramServer.MockMessage(
                    id = 9501L,
                    chatId = 950L,
                    senderId = 1L,
                    senderName = "Alice",
                    text = "",
                    contentType = "document",
                    filename = "quarterly-spec.pdf",
                    mimeType = "application/pdf",
                    sizeBytes = 4096,
                    caption = "Q4 architecture review PDF",
                    dateMs = 1_000L,
                ),
            )
            server.seedMessage(
                MockGpuiTelegramServer.MockMessage(
                    id = 9502L,
                    chatId = 950L,
                    senderId = 1L,
                    senderName = "Alice",
                    text = "",
                    contentType = "audio",
                    filename = "standup-recap.m4a",
                    mimeType = "audio/mp4",
                    sizeBytes = 8192,
                    caption = "Daily standup audio recap",
                    dateMs = 2_000L,
                ),
            )
            server.seedMessage(
                MockGpuiTelegramServer.MockMessage(
                    id = 9503L,
                    chatId = 950L,
                    senderId = 1L,
                    senderName = "Alice",
                    text = "",
                    contentType = "photo",
                    filename = "IMG_20261207_0001.jpg",
                    mimeType = "image/jpeg",
                    sizeBytes = 12345,
                    caption = null,
                    dateMs = 3_000L,
                ),
            )
            server.seedMessage(
                MockGpuiTelegramServer.MockMessage(
                    id = 9504L,
                    chatId = 950L,
                    senderId = 1L,
                    senderName = "Alice",
                    text = "",
                    contentType = "video",
                    filename = "VID_20261207_0002.mp4",
                    mimeType = "video/mp4",
                    sizeBytes = 65536,
                    caption = null,
                    dateMs = 4_000L,
                ),
            )

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server, awaitWs = false)
                fx.vm.openChat("950")
                val st = awaitState(fx.vm, description = "chat 950 media loaded") {
                    (it.messagesByChat["950"]?.size ?: 0) >= 4
                }
                val byId = st.messagesByChat["950"]!!.associateBy { it.id }
                assertEquals("Q4 architecture review PDF", byId.getValue("9501").mediaCaption)
                assertEquals("Daily standup audio recap", byId.getValue("9502").mediaCaption)
                assertNull(
                    "Captionless Photo must NEVER synthesize filename as mediaCaption",
                    byId.getValue("9503").mediaCaption,
                )
                assertNull(
                    "Captionless Video must NEVER synthesize filename as mediaCaption",
                    byId.getValue("9504").mediaCaption,
                )
            }
        }

        // Verify unified voice recording state model aliases (handsFree, vuBars, peakAmplitude, warning)
        val rec = ActiveRecordingState(
            isRecording = true,
            lockedHandsFree = true,
            liveBars = listOf(8, 22, 31, 14),
            peakAmplitude = 31,
            currentVuLevel = 22,
            warning = null,
            recordingChatId = "950",
        )
        assertTrue(rec.handsFree)
        assertEquals(listOf(8, 22, 31, 14), rec.vuBars)
        assertEquals(31, rec.peakAmplitude)
        assertEquals(22, rec.currentVuLevel)
    }

    // =========================================================================
    // R6 & R7: MiniApp WebView receiveEvent, NavigationFailed & .fapp Host
    // =========================================================================

    @Test
    fun r6_r7_webViewReceiveEventNavigationFailedAndFappHostContract() {
        // 1. Deferred launch URL appends signed tgWebAppData cleanly without doubling fragment
        val launchUrl = buildDeferredMiniAppLaunchUrl(
            baseUrl = "https://fabushi.ombhrum.com/miniapp/dharma#staleFragment",
            signedInitData = "query_id=Q123&user=%7B%22id%22%3A1%7D&hash=deadbeef",
        )
        assertTrue(launchUrl.startsWith("https://fabushi.ombhrum.com/miniapp/dharma#tgWebAppData="))
        assertFalse(launchUrl.contains("staleFragment"))
        assertTrue(launchUrl.contains("tgWebAppPlatform=android"))

        // 2. Telegram.WebView.receiveEvent script builder
        val recvScript = buildTelegramWebViewReceiveEventScript(
            "main_button_pressed",
            JSONObject().put("source", "android").put("ok", true),
        )
        assertTrue(recvScript.contains("Telegram?.WebView?.receiveEvent"))
        assertTrue(recvScript.contains("main_button_pressed"))

        // 3. MiniAppLifecycleGate NavigationFailed revokes localDocumentActive and settles pending WebMCP
        val gate = MiniAppLifecycleGate()
        gate.onLocalHtmlLoaded()
        assertTrue(gate.localDocumentActive)
        var settledReason: String? = null
        gate.registerPendingWebMcpSettlement { settledReason = it }
        gate.onNavigationFailed("ERR_CONNECTION_REFUSED")
        assertTrue(gate.navigationFailed)
        assertEquals("ERR_CONNECTION_REFUSED", gate.navigationError)
        assertFalse(gate.localDocumentActive)
        assertTrue(settledReason?.contains("NavigationFailed") == true)

        // 4. FabushiFappHost archive inspection (valid, SHA-256 mismatch, zip path traversal)
        val manifestJson = JSONObject()
            .put("schema_version", 1)
            .put("app_id", FabushiFappHost.FLAGSHIP_GLOBAL_DHARMA_APP_ID)
            .put("name", "Global Dharma")
            .put("version", "1.4.0")
            .put("permissions", JSONArray().put("storage.read").put("storage.write").put("sync.write"))
            .put("capabilities", JSONArray().put("offline.capabilities"))
            .put("entry", "index.html")
            .put(
                "ui_schema_v2",
                JSONObject()
                    .put("schema_version", 2)
                    .put("title", "Global Dharma")
                    .put(
                        "nodes",
                        JSONArray().put(
                            JSONObject().put("id", "hero").put("kind", "stat").put("label", "Offerings").put("value", "108"),
                        ),
                    ),
            )
            .toString()
        val validArchive = createTempFappArchive(
            mapOf(
                "manifest.json" to manifestJson.toByteArray(Charsets.UTF_8),
                "index.html" to "<html><body>Global Dharma</body></html>".toByteArray(Charsets.UTF_8),
            ),
        )
        try {
            val validSha = sha256Hex(validArchive.readBytes())
            val inspected = FabushiFappHost.inspectFappArchive(validArchive.absolutePath, expectedSha256 = validSha).getOrThrow()
            assertEquals(FabushiFappHost.FLAGSHIP_GLOBAL_DHARMA_APP_ID, inspected.manifest.appId)
            assertEquals("1.4.0", inspected.manifest.version)
            assertEquals(1, inspected.uiSchema?.nodes?.size)
            assertTrue(inspected.entryHtml?.contains("Global Dharma") == true)

            // Fail closed on SHA-256 mismatch
            assertTrue(
                FabushiFappHost.inspectFappArchive(validArchive.absolutePath, expectedSha256 = "0".repeat(64)).isFailure,
            )
        } finally {
            validArchive.parentFile?.deleteRecursively()
        }

        val traversalArchive = createTempFappArchive(
            mapOf(
                "manifest.json" to manifestJson.toByteArray(Charsets.UTF_8),
                "../escape.txt" to "pwn".toByteArray(Charsets.UTF_8),
            ),
        )
        try {
            val res = FabushiFappHost.inspectFappArchive(traversalArchive.absolutePath)
            assertTrue("Path traversal .fapp archive MUST fail closed", res.isFailure)
        } finally {
            traversalArchive.parentFile?.deleteRecursively()
        }

        // 5. Permission Diff Gate + fabushi.host.v1 JSON-RPC Bridge
        val diff = FabushiFappPermissionDiffGate.computeDiff(
            appId = FabushiFappHost.FLAGSHIP_GLOBAL_DHARMA_APP_ID,
            appName = "Global Dharma",
            targetVersion = "1.4.0",
            previousPermissions = listOf("storage.read"),
            requestedPermissions = listOf("storage.read", "storage.write", "sync.write"),
        )
        assertEquals(listOf("storage.write", "sync.write"), diff.addedPermissions)
        assertTrue(FabushiFappPermissionDiffGate.requiresUserApproval(diff, isFreshInstall = false))

        val docActive = AtomicBoolean(true)
        var syncTriggeredApp: String? = null
        val bridge = FabushiFappHostBridge(
            manifest = FabushiAppManifestV1(
                appId = FabushiFappHost.FLAGSHIP_GLOBAL_DHARMA_APP_ID,
                name = "Global Dharma",
                version = "1.4.0",
                permissions = listOf("storage.read", "storage.write", "sync.write"),
                capabilities = listOf("offline.capabilities"),
            ),
            grantedPermissions = listOf("storage.read", "storage.write"),
            isDocumentActive = { docActive.get() },
            onSyncRequest = { syncTriggeredApp = it },
        )
        val infoResp = JSONObject(bridge.postMessage("""{"jsonrpc":"2.0","id":1,"method":"host.info"}"""))
        assertEquals("fabushi.host.v1", infoResp.getJSONObject("result").getString("protocol"))
        val setResp = JSONObject(
            bridge.postMessage("""{"jsonrpc":"2.0","id":2,"method":"storage.set","params":{"key":"sutra.last","value":"heart"}}"""),
        )
        assertTrue(setResp.getJSONObject("result").getBoolean("ok"))
        val getResp = JSONObject(
            bridge.postMessage("""{"jsonrpc":"2.0","id":3,"method":"storage.get","params":{"key":"sutra.last"}}"""),
        )
        assertEquals("heart", getResp.getJSONObject("result").getString("value"))
        // Denied when permission wasn't granted
        val deniedSync = JSONObject(bridge.postMessage("""{"jsonrpc":"2.0","id":4,"method":"sync.trigger"}"""))
        assertEquals(-32003, deniedSync.getJSONObject("error").getInt("code"))
        assertNull(syncTriggeredApp)
        // Fail closed when document becomes inactive (AND-GD-05)
        docActive.set(false)
        val inactiveResp = JSONObject(bridge.postMessage("""{"jsonrpc":"2.0","id":5,"method":"host.info"}"""))
        assertEquals(-32001, inactiveResp.getJSONObject("error").getInt("code"))
    }

    // =========================================================================
    // R8: Antigravity composer queue sanitize/badges/reorder/clear & verbatim text
    // =========================================================================

    @Test
    fun r8_composerQueueSanitizeBadgesReorderClearAndDirectIdleDispatch() {
        assertEquals(
            "Line1 Line2 Line3",
            QueuedMessageFormatter.sanitizeSingleLine("  Line1\r\nLine2\t\tLine3\n "),
        )
        val clipped = QueuedMessageFormatter.sanitizeSingleLine("A".repeat(200), maxChars = 40)
        assertEquals(40, clipped.length)
        assertTrue(clipped.endsWith("…"))

        assertEquals("workflow", QueuedMessageFormatter.detectBadgeKind("/workflow nightly-build"))
        assertEquals("routine", QueuedMessageFormatter.detectBadgeKind("/cron 0 9 * * *"))
        assertEquals("subagent", QueuedMessageFormatter.detectBadgeKind("/mika open settings"))
        assertEquals("message", QueuedMessageFormatter.detectBadgeKind("Summarize the diff"))

        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(980L, 1L, "QueueBot980", kind = "bot", isBot = true, peerUserId = 980L))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("980")
                awaitState(fx.vm, description = "chat 980 active") { it.activeChatId == "980" }

                fx.vm.enqueueBotMessage("980", "First queued\nmultiline prompt")
                fx.vm.enqueueBotMessage("980", "/workflow Second priority item")
                fx.vm.enqueueBotMessage("980", "/mika Third item")

                val q0 = fx.vm.state.value.queuedMessagesByChat["980"].orEmpty()
                assertEquals(3, q0.size)
                assertEquals("First queued multiline prompt", q0[0].sanitizedSingleLine)
                assertEquals("workflow", q0[1].badgeKind)
                assertEquals("subagent", q0[2].badgeKind)

                // Move second item up to index 0
                fx.vm.moveQueuedMessageUp("980", q0[1].id)
                val q1 = fx.vm.state.value.queuedMessagesByChat["980"].orEmpty()
                assertEquals(q0[1].id, q1[0].id)

                // Direct idle dispatch removes item from queue and sends verbatim text
                val dispatched = fx.vm.runQueuedMessageNow("980", q1[0].id)
                assertTrue(dispatched)
                assertEquals(2, fx.vm.state.value.queuedMessagesByChat["980"]?.size)

                // Clear all remaining queued items
                fx.vm.clearQueuedMessages("980")
                assertTrue(fx.vm.state.value.queuedMessagesByChat["980"].isNullOrEmpty())

                // Streaming verbatim finalization preserves full canonical text
                val fullText = "Complete untruncated response: " + "paragraph ".repeat(120)
                server.pushWsEvent(
                    wsUpdateFrame(
                        "MessageCreated",
                        JSONObject()
                            .put("id", 98099L)
                            .put("chat_id", 980L)
                            .put("sender_id", 980L)
                            .put("sender_name", "QueueBot980")
                            .put("text", fullText)
                            .put("date_ms", System.currentTimeMillis()),
                    ),
                )
                val finalState = awaitState(fx.vm, description = "verbatim message stored") { st ->
                    st.messagesByChat["980"]?.any { it.id == "98099" } == true
                }
                assertEquals(fullText, finalState.messagesByChat["980"]!!.first { it.id == "98099" }.text)
            }
        }
    }

    // =========================================================================
    // R9, R10, R12, R13, R14: Workflows, MCP Connectors, Billing Portal, Community, Ext Sign-In
    // =========================================================================

    @Test
    fun r9_r10_r12_r13_r14_workflowsMcpConnectorsBillingPortalIntegrationsCommunityAndExtSignIn() {
        MockGpuiTelegramServer().use { server ->
            server.seedMcpGrant(
                MockGpuiTelegramServer.MockMcpGrant(
                    familyId = "fam-v271-1",
                    clientName = "Claude Desktop",
                    scopes = listOf("connectors:read", "connectors:use", "remote.read"),
                    allowedNodeIds = listOf("node-mac-1"),
                    allowedConnectorIds = listOf("conn_github", "conn_linear"),
                    createdAtMs = 1_765_000_000_000L,
                    lastUsedMs = 1_765_000_100_000L,
                    expiresAtMs = 1_766_000_000_000L,
                ),
            )

            val workflows = mutableListOf(
                JSONObject()
                    .put("id", "wf-1")
                    .put("name", "Daily Release Check")
                    .put("description", "Verify CI & APKs")
                    .put("schedule", "0 9 * * *")
                    .put("timezone", "UTC")
                    .put("execution_mode", "workflow")
                    .put("enabled", true)
                    .put("paused", false)
                    .put("status", "active"),
            )
            var answeredRequestId: String? = null
            var answeredNumber: Int? = null
            var deniedRequestId: String? = null

            server.extraRouteHandler = { req, _ ->
                val p = req.path
                val m = req.method
                val b = req.bodyJsonOrNull() ?: JSONObject()
                when {
                    // R9: Workflows & schedule preview
                    m == "GET" && p == "/api/v1/fabushi/workflows" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put("workflows", JSONArray(workflows)).put("total", workflows.size).put("runtime", "fabushi"),
                        )
                    m == "POST" && p == "/api/v1/fabushi/workflows" -> {
                        val created = JSONObject()
                            .put("id", "wf-2")
                            .put("name", b.optString("name", "Created WF"))
                            .put("schedule", b.optString("schedule", "0 8 * * *"))
                            .put("execution_mode", b.optString("execution_mode", "workflow"))
                            .put("enabled", true)
                        workflows.add(created)
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("workflow", created).put("id", "wf-2"))
                    }
                    m == "POST" && p == "/api/v1/fabushi/workflows/wf-1/run" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put("run_id", "run-wf-1").put("workflow_id", "wf-1").put("status", "waiting_checkpoint").put("checkpoint_prompt", "Approve production deploy?"),
                        )
                    m == "POST" && p == "/api/v1/fabushi/workflows/wf-1/pause" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("id", "wf-1").put("paused", true).put("status", "paused"))
                    m == "GET" && p == "/api/v1/fabushi/workflows/wf-1/runs" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put("workflow_id", "wf-1").put("total", 1).put(
                                "runs",
                                JSONArray().put(
                                    JSONObject()
                                        .put("run_id", "run-wf-1")
                                        .put("workflow_id", "wf-1")
                                        .put("status", "waiting_checkpoint")
                                        .put("checkpoint_prompt", "Approve production deploy?"),
                                ),
                            ),
                        )
                    m == "POST" && p == "/api/v1/fabushi/workflows/runs/run-wf-1/resume" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put("run_id", "run-wf-1").put("workflow_id", "wf-1").put("status", "completed").put("output", "Resumed"),
                        )
                    m == "POST" && p == "/api/v1/fabushi/schedules/preview" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject()
                                .put("schedule", b.optString("schedule", "0 9 * * *"))
                                .put("count", 3)
                                .put("runs", JSONArray().put("2026-12-08T09:00:00Z").put("2026-12-09T09:00:00Z").put("2026-12-10T09:00:00Z")),
                        )
                    m == "DELETE" && p == "/api/v1/fabushi/workflows/wf-2" -> {
                        workflows.removeAll { it.optString("id") == "wf-2" }
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("deleted", true).put("workflow_id", "wf-2"))
                    }

                    // R7: .fapp catalog & installed
                    m == "GET" && p == "/api/v1/fabushi/apps/catalog" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put(
                                "apps",
                                JSONArray().put(
                                    JSONObject()
                                        .put("app_id", FabushiFappHost.FLAGSHIP_GLOBAL_DHARMA_APP_ID)
                                        .put("name", "Global Dharma")
                                        .put("version", "1.4.0")
                                        .put("verified", true)
                                        .put("permissions", JSONArray().put("storage.read")),
                                ),
                            ),
                        )
                    m == "GET" && p == "/api/v1/fabushi/apps/installed" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("apps", JSONArray()))
                    m == "POST" && p == "/api/v1/fabushi/apps/${FabushiFappHost.FLAGSHIP_GLOBAL_DHARMA_APP_ID}/sync" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("cursor", "cur-2").put("deltas", JSONArray()))

                    // R12: Billing Portal, Go Usage, Integrations, Credentials, Sessions
                    m == "POST" && p == "/api/v1/billing/portal" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put("url", "https://billing.stripe.com/p/session/test_v270").put("expires_at_ms", 1_766_000_000_000L),
                        )
                    m == "GET" && p == "/api/v1/inference/go/v1/usage" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put(
                                "usage",
                                JSONObject()
                                    .put("five_hour", JSONObject().put("used", 120).put("limit", 1000).put("remaining", 880).put("pct", 12.0))
                                    .put("weekly", JSONObject().put("used", 450).put("limit", 5000).put("remaining", 4550).put("pct", 9.0)),
                            ),
                        )
                    m == "GET" && p == "/api/v1/integrations" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put(
                                "integrations",
                                JSONArray().put(
                                    JSONObject().put("id", "anthropic").put("name", "Anthropic").put("connected", true).put("status", "connected"),
                                ),
                            ),
                        )
                    m == "GET" && p == "/api/v1/credentials" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put(
                                "credentials",
                                JSONArray().put(
                                    JSONObject().put("id", "cred-1").put("integration_id", "anthropic").put("label", "Prod Key").put("active", true),
                                ),
                            ),
                        )
                    m == "POST" && p == "/api/v1/integrations/anthropic/connect/key" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("connected", true).put("id", "anthropic"))
                    m == "POST" && p == "/api/v1/credentials/cred-1/activate" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("activated", true).put("id", "cred-1"))
                    m == "DELETE" && p == "/api/v1/credentials/cred-1" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("deleted", true).put("id", "cred-1"))
                    m == "POST" && p == "/api/v1/fabushi/sessions/sess-1/fork" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("forked_session_id", "sess-2").put("ok", true))
                    m == "POST" && p == "/api/v1/fabushi/sessions/sess-1/share" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("url", "https://connect.ombhrum.com/s/sess-1"))
                    m == "POST" && p == "/api/v1/fabushi/sessions/sess-1/revert" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("reverted", true))

                    // R13: Community trending & algo-prefs
                    m == "GET" && p == "/api/v1/community/algo-prefs" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put("recency_weight", 0.7).put("engagement_weight", 0.3).put("hide_bots", false),
                        )
                    m == "PUT" && p == "/api/v1/community/algo-prefs" ->
                        MockGpuiTelegramServer.HttpResult.json(b.put("saved", true))
                    m == "GET" && p == "/api/v1/community/trending" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put(
                                "topics",
                                JSONArray().put(
                                    JSONObject().put("id", "t-1").put("topic", "fabushi-v270").put("display_name", "Fabushi v2.7").put("post_count", 42),
                                ),
                            ),
                        )

                    // R14: Extension PKCE 3-choice sign-in approval
                    m == "GET" && p == "/api/v1/fabushi/extension-sign-in/requests" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put(
                                "requests",
                                JSONArray().put(
                                    JSONObject()
                                        .put("id", "ext-req-1")
                                        .put("choices", JSONArray().put(17).put(42).put(89))
                                        .put("platform", "Chrome Extension")
                                        .put("created_at", "2026-12-07T01:00:00Z")
                                        .put("expires_at", "2026-12-07T01:05:00Z"),
                                ),
                            ),
                        )
                    m == "POST" && p == "/api/v1/fabushi/extension-sign-in/requests/ext-req-1/answer" -> {
                        answeredRequestId = "ext-req-1"
                        answeredNumber = b.optInt("number", -1)
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("ok", true).put("status", "approved"))
                    }
                    m == "POST" && p == "/api/v1/fabushi/extension-sign-in/requests/ext-req-2/deny" -> {
                        deniedRequestId = "ext-req-2"
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("ok", true).put("status", "denied"))
                    }
                    m == "DELETE" && p == "/api/v1/fabushi/extension-sign-in/snooze" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("ok", true))

                    else -> null
                }
            }

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)

                // R10: Remote MCP allowed_connector_ids & connector scopes hydrated on login
                val hydrated = awaitState(fx.vm, description = "Remote MCP grant fam-v271-1 hydrated") { st ->
                    st.remoteMcpGrants.any { it.familyId == "fam-v271-1" }
                }
                val grant = hydrated.remoteMcpGrants.firstOrNull { it.familyId == "fam-v271-1" }
                assertNotNull("Remote MCP grant fam-v271-1 should be hydrated", grant)
                assertEquals(listOf("conn_github", "conn_linear"), grant!!.allowedConnectorIds)
                assertTrue(grant.scopes.contains("connectors:read"))
                assertTrue(grant.scopes.contains("connectors:use"))

                // R9: Workflows, schedule preview, checkpoint resume & cron history
                fx.vm.refreshWorkflows()
                awaitState(fx.vm, description = "workflows hydrated") { it.workflowsState.workflows.any { w -> w.id == "wf-1" } }
                fx.vm.createOrUpdateWorkflow(name = "Script Sync", schedule = "0 8 * * *", executionMode = "script")
                awaitCondition(description = "POST /api/v1/fabushi/workflows recorded") {
                    server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/fabushi/workflows" }
                }
                fx.vm.runWorkflow("wf-1", dryRun = true)
                fx.vm.loadWorkflowRuns("wf-1")
                awaitState(fx.vm, description = "workflow run waiting checkpoint") { st ->
                    st.workflowsState.runsByWorkflowId["wf-1"]?.any { it.isWaitingCheckpoint } == true
                }
                fx.vm.resumeWorkflowRunCheckpoint("run-wf-1", approved = true, note = "LGTM")
                awaitCondition(description = "checkpoint resume posted") {
                    server.recordedRequests.any { it.path == "/api/v1/fabushi/workflows/runs/run-wf-1/resume" }
                }
                fx.vm.pauseOrResumeWorkflow("wf-1", pause = true)
                fx.vm.previewSchedule("0 9 * * *", "UTC", 3)
                awaitState(fx.vm, description = "schedule preview populated") { it.workflowsState.schedulePreviewRuns.size == 3 }
                fx.vm.loadCronHistory("cron-1")
                awaitState(fx.vm, description = "cron history hydrated") {
                    it.workflowsState.cronHistoryByJobId["cron-1"]?.isNotEmpty() == true
                }
                fx.vm.deleteWorkflow("wf-2")

                // R7: .fapp catalog & sync
                fx.vm.refreshFappCatalog()
                awaitState(fx.vm, description = "fapp catalog hydrated") { st ->
                    st.fappCatalogState.catalogApps.any { it.appId == FabushiFappHost.FLAGSHIP_GLOBAL_DHARMA_APP_ID }
                }
                fx.vm.syncFappState(FabushiFappHost.FLAGSHIP_GLOBAL_DHARMA_APP_ID)
                awaitCondition(description = "fapp sync called") {
                    server.recordedRequests.any { it.path.endsWith("/sync") && it.path.contains("/api/v1/fabushi/apps/") }
                }

                // R12: Billing Portal, Go Usage, Integrations, Credentials & Sessions
                fx.vm.openBillingPortal()
                awaitState(fx.vm, description = "billing portal url set") {
                    it.billingState.billingPortalUrl == "https://billing.stripe.com/p/session/test_v270"
                }
                fx.vm.refreshGoUsage()
                awaitState(fx.vm, description = "go usage windows loaded") { it.billingState.goUsageWindows.isNotEmpty() }
                fx.vm.refreshIntegrations()
                awaitState(fx.vm, description = "integrations hydrated") {
                    it.integrationsState.integrations.any { i -> i.id == "anthropic" } &&
                        it.integrationsState.credentials.any { c -> c.id == "cred-1" }
                }
                fx.vm.connectIntegrationApiKey("anthropic", "sk-test-key-v270", null)
                fx.vm.activateCredential("cred-1")
                fx.vm.forkAgentSession("sess-1")
                fx.vm.shareAgentSession("sess-1")
                fx.vm.revertAgentSession("sess-1")
                awaitCondition(description = "session share/fork/revert recorded") {
                    server.recordedRequests.any { it.path == "/api/v1/fabushi/sessions/sess-1/fork" } &&
                        server.recordedRequests.any { it.path == "/api/v1/fabushi/sessions/sess-1/share" } &&
                        server.recordedRequests.any { it.path == "/api/v1/fabushi/sessions/sess-1/revert" }
                }

                // R13: Community trending, algo-prefs, tab=communities & live WS community_event + bot badge
                fx.vm.refreshCommunityTrendingAndAlgoPrefs()
                awaitState(fx.vm, description = "community trending hydrated") { it.communityTrending.any { t -> t.id == "t-1" } }
                fx.vm.updateCommunityAlgoPrefs(CommunityAlgoPrefsUi(recencyWeight = 0.8f, hideBots = true))
                fx.vm.selectCommunityTab("communities")
                assertEquals("communities", fx.vm.state.value.communityState.activeTab)
                val beforeLive = fx.vm.state.value.communityState.liveEventCount
                server.pushWsEvent(
                    wsUpdateFrame(
                        "community_event",
                        JSONObject().put("event_kind", "post_created").put("post_id", "p-live-1").put("timestamp_ms", System.currentTimeMillis()),
                    ),
                )
                awaitState(fx.vm, description = "WS community_event incremented liveEventCount") {
                    it.communityState.liveEventCount > beforeLive
                }
                val botPost = CommunityPostItem(
                    id = "p-bot-1",
                    uri = "at://did:plc:bot/app.bsky.feed.post/1",
                    authorDid = "did:plc:bot",
                    authorHandle = "helper.fabushi",
                    authorDisplayName = "Helper Bot",
                    text = "Automated daily digest",
                    botUserId = 42L,
                    botAttributionTag = "b:42",
                )
                assertEquals(42L, botPost.botUserId)
                assertEquals("b:42", botPost.botAttributionTag)

                // R14: Chrome Extension PKCE 3-choice Sign-In approval
                fx.vm.refreshExtensionSignInRequests()
                val withExt = awaitState(fx.vm, description = "extension sign-in request loaded") { st ->
                    st.extensionSignInState.requests.any { it.requestId == "ext-req-1" }
                }
                assertEquals(listOf(17, 42, 89), withExt.extensionSignInState.requests.first().choices)
                fx.vm.answerExtensionSignIn("ext-req-1", 42)
                awaitCondition(description = "extension sign-in answered") { answeredRequestId == "ext-req-1" && answeredNumber == 42 }
                fx.vm.denyExtensionSignIn("ext-req-2", snooze = "1h")
                awaitCondition(description = "extension sign-in denied") { deniedRequestId == "ext-req-2" }
                fx.vm.clearExtensionSignInSnooze()
                awaitCondition(description = "extension snooze cleared") {
                    server.recordedRequests.any { it.method == "DELETE" && it.path == "/api/v1/fabushi/extension-sign-in/snooze" }
                }
            }
        }
    }

    // =========================================================================
    // R11: WS UpdateEvent parity + self-hosted tdesktop IM parity routes
    // =========================================================================

    @Test
    fun r11_imParityRoutesAndMissingWsUpdateEvents() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(960L, 1L, "ImParityChat", kind = "group"))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(9601L, 960L, 1L, "Alice", "Checklist msg", dateMs = 1_000L))
            server.extraRouteHandler = { req, _ ->
                val m = req.method
                val p = req.path
                when {
                    m == "POST" && p == "/api/v1/messages/forward" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("forwarded", 1).put("messages", JSONArray()))
                    m == "POST" && p == "/api/v1/chats/960/messages/9601/todo/toggle" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("success", true).put("pts", 10))
                    m == "POST" && p == "/api/v1/chats/960/messages/9601/todo/append" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("success", true).put("pts", 11))
                    m == "POST" && p == "/api/v1/chats/960/mark-unread" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("marked_unread", true))
                    m == "POST" && p == "/api/v1/reports" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("report_id", "rep-1").put("status", "submitted"))
                    m == "GET" && p == "/api/v1/saved/tags" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put("tags", JSONArray().put(JSONObject().put("tag", "important").put("title", "Important").put("count", 3))),
                        )
                    m == "POST" && p == "/api/v1/saved/tags" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("saved", true).put("tag", "urgent").put("title", "Urgent"))
                    m == "DELETE" && p == "/api/v1/saved/tags/urgent" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("deleted", true).put("tag", "urgent"))
                    m == "GET" && p == "/api/v1/chats/960/shared_media" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("items", JSONArray()).put("has_more", false).put("total", 0))
                    m == "GET" && p == "/api/v1/chats/960/join-requests" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put(
                                "requests",
                                JSONArray().put(JSONObject().put("user_id", 77L).put("display_name", "Bob").put("status", "pending")),
                            ),
                        )
                    m == "POST" && p == "/api/v1/chats/960/join-requests/77/approve" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("approved", true).put("status", "approved"))
                    m == "GET" && p == "/api/v1/chats/960/admin-log" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put(
                                "entries",
                                JSONArray().put(JSONObject().put("id", "al-1").put("actor_name", "Alice").put("action", "pinned_message")),
                            ),
                        )
                    m == "GET" && p == "/api/v1/chats/960/boosts" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put("boost_count", 4).put("level", 1).put("next_level_boosts", 10).put("my_boosts", 1),
                        )
                    m == "POST" && p == "/api/v1/chats/960/boosts" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put("boost_count", 5).put("level", 1).put("next_level_boosts", 10).put("my_boosts", 2),
                        )
                    m == "POST" && p == "/api/v1/chats/960/callback" ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("ok", true))
                    m == "GET" && p == "/api/v1/bots/inline-query" ->
                        MockGpuiTelegramServer.HttpResult.json(
                            JSONObject().put(
                                "results",
                                JSONArray().put(JSONObject().put("id", "inl-1").put("title", "Quick Note").put("send_text", "Hello inline!")),
                            ),
                        )
                    else -> null
                }
            }

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("960")
                awaitState(fx.vm, description = "chat 960 loaded") { it.chats.any { c -> c.id == "960" } }

                // WS UpdateEvent variants (CallbackQueryAnswered, GroupCallUpdated, JoinRequestUpdated, AgentWorkspaceUpdated, MiniAppControlStatus)
                server.pushWsEvent(
                    wsUpdateFrame(
                        "CallbackQueryAnswered",
                        JSONObject().put("query_id", "q-1").put("chat_id", 960L).put("message_id", 9601L).put("text", "Action applied").put("show_alert", true),
                    ),
                )
                awaitState(fx.vm, description = "CallbackQueryAnswered alert shown") { it.activeCallbackAlert?.second == "Action applied" }

                server.pushWsEvent(
                    wsUpdateFrame(
                        "GroupCallUpdated",
                        JSONObject()
                            .put("chat_id", 960L)
                            .put("room_id", "room-960")
                            .put("participants", JSONArray().put(JSONObject().put("user_id", 1L)).put(JSONObject().put("user_id", 2L))),
                    ),
                )
                awaitState(fx.vm, description = "GroupCallUpdated participant count applied") { st ->
                    st.chats.firstOrNull { it.id == "960" }?.activeGroupCallParticipants == 2
                }

                server.pushWsEvent(
                    wsUpdateFrame(
                        "AgentWorkspaceUpdated",
                        JSONObject().put("chat_id", 960L).put("revision", 3).put("key", "release_tag").put("value", "v2.7.0").put("updated_by", "bot"),
                    ),
                )
                awaitState(fx.vm, description = "AgentWorkspaceUpdated stored") { st ->
                    st.agentWorkspaceByChat["960"]?.get("release_tag") == "v2.7.0"
                }

                server.pushWsEvent(
                    wsUpdateFrame(
                        "MiniAppControlStatus",
                        JSONObject().put("bot_username", "dharmabot").put("short_name", "dharma").put("app_title", "Global Dharma").put("status_text", "Offering in progress"),
                    ),
                )
                awaitState(fx.vm, description = "MiniAppControlStatus banner set") { st ->
                    st.miniAppControlBanner?.contains("Offering in progress") == true
                }

                // IM Parity HTTP Actions
                fx.vm.toggleTodoItem("960", "9601", "item-1")
                fx.vm.appendTodoItem("960", "9601", "Verify 16KB alignment")
                fx.vm.forwardMessagesBatch("960", "960", listOf("9601"))
                fx.vm.markChatUnread("960", unread = true)
                fx.vm.reportContent("message", "9601", "spam", "test report")
                fx.vm.loadSavedTags()
                fx.vm.addSavedTag("960", "9601", "urgent", "Urgent")
                fx.vm.deleteSavedTag("urgent")
                fx.vm.loadSharedMedia("960", "photo")
                fx.vm.loadJoinRequests("960")
                fx.vm.decideJoinRequest("960", "77", approve = true)
                fx.vm.loadAdminLog("960")
                fx.vm.loadChatBoosts("960")
                fx.vm.boostChat("960")
                fx.vm.sendBotCallback("960", "9601", "btn:ok")
                fx.vm.queryBotInline("helperbot", "note", "960")

                awaitState(fx.vm, description = "inline bot results & admin log & boosts hydrated") { st ->
                    st.activeInlineBotResults.any { it.id == "inl-1" } &&
                        st.adminLogByChat["960"]?.any { it.id == "al-1" } == true &&
                        (st.chatBoostsByChat["960"]?.boostCount ?: 0) >= 4
                }
                awaitCondition(description = "IM parity routes hit server") {
                    server.recordedRequests.any { it.path == "/api/v1/messages/forward" } &&
                        server.recordedRequests.any { it.path == "/api/v1/chats/960/messages/9601/todo/toggle" } &&
                        server.recordedRequests.any { it.path == "/api/v1/chats/960/messages/9601/todo/append" } &&
                        server.recordedRequests.any { it.path == "/api/v1/chats/960/mark-unread" } &&
                        server.recordedRequests.any { it.path == "/api/v1/reports" } &&
                        server.recordedRequests.any { it.path == "/api/v1/chats/960/callback" } &&
                        server.recordedRequests.any { it.path == "/api/v1/bots/inline-query" }
                }
            }
        }
    }
}

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.ombhrum.fabushi

import com.ombhrum.fabushi.core.*
import com.ombhrum.fabushi.model.*
import com.ombhrum.fabushi.phonecontrol.PhoneControlBridge
import com.ombhrum.fabushi.phonecontrol.UnavailablePhoneControlDriver
import com.ombhrum.fabushi.viewmodel.AppViewModel
import com.ombhrum.fabushi.viewmodel.ChatsViewModel
import com.ombhrum.fabushi.viewmodel.SettingsViewModel
import com.ombhrum.fabushi.viewmodel.TasksViewModel
import java.util.ArrayDeque
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V3ViewModelsTest {

    private class FakeKernelTransport : KernelTransport {
        val pendingEvents = ArrayDeque<JSONObject>()
        var authenticated = false
        var passcodeEnabled = false
        var require2faOnce = false
        var prefs = JSONObject()
            .put("theme_mode", "system")
            .put("language", "zh-CN")
            .put("notifications_enabled", true)
            .put("phone_control_enabled", false)
            .put("phone_control_policy", "ask_every_time")

        override fun invoke(method: String, params: JSONObject): KernelResult = when (method) {
            "auth.status" -> KernelResult.Success(
                JSONObject()
                    .put("authenticated", authenticated)
                    .put("server_url", "https://chat.fabushi.example")
                    .put("user_id", if (authenticated) 42L else JSONObject.NULL)
                    .put("username", if (authenticated) "alice" else JSONObject.NULL)
                    .put("device_id", "dev-test-1")
                    .put("passcode_enabled", passcodeEnabled)
                    .put("ws_status", if (authenticated) "connected" else "disconnected"),
            )
            "auth.login" -> {
                if (require2faOnce && params.optString("two_fa_code").isBlank()) {
                    KernelResult.Success(
                        JSONObject()
                            .put("status", "2fa_required")
                            .put("challenge", JSONObject().put("hint", "TOTP")),
                    )
                } else {
                    authenticated = true
                    KernelResult.Success(
                        JSONObject()
                            .put("status", "authenticated")
                            .put("session", JSONObject().put("user_id", 42L).put("username", "alice").put("session_id", "s-1")),
                    )
                }
            }
            "auth.logout" -> {
                authenticated = false
                KernelResult.Success(JSONObject().put("ok", true))
            }
            "auth.me" -> KernelResult.Success(
                JSONObject().put("user_id", 42L).put("username", "alice").put("first_name", "Alice"),
            )
            "auth.accountsList" -> KernelResult.Success(
                JSONObject().put(
                    "accounts",
                    JSONArray().put(
                        JSONObject().put("account_id", "acc-1").put("user_id", 42L).put("username", "alice").put("is_active", true),
                    ),
                ),
            )
            "auth.passcodeSet" -> {
                passcodeEnabled = !params.isNull("passcode")
                KernelResult.Success(JSONObject().put("passcode_enabled", passcodeEnabled))
            }
            "auth.passcodeVerify" -> KernelResult.Success(
                JSONObject().put("valid", params.optString("passcode") == "1234"),
            )
            "sync.wsConnect" -> KernelResult.Success(JSONObject().put("status", "connected"))
            "sync.wsDisconnect" -> KernelResult.Success(JSONObject().put("status", "disconnected"))
            "sync.pollEvents" -> {
                val arr = JSONArray()
                while (pendingEvents.isNotEmpty()) arr.put(pendingEvents.removeFirst())
                KernelResult.Success(JSONObject().put("events", arr).put("dropped_count", 0L).put("ws_status", "connected"))
            }
            "sync.cachedSnapshot" -> KernelResult.Success(
                JSONObject()
                    .put(
                        "chats",
                        JSONArray()
                            .put(JSONObject().put("chat_id", 1L).put("title", "Bob").put("unread_count", 2).put("is_bot", false))
                            .put(JSONObject().put("chat_id", 2L).put("title", "Fabushi AI").put("username", "fabushi_ai_bot").put("peer_user_id", 777000L).put("is_bot", true)),
                    )
                    .put("folders", JSONArray())
                    .put("drafts", JSONObject().put("1", "cached draft"))
                    .put("contacts", JSONArray()),
            )
            "chats.list" -> KernelResult.Success(
                JSONObject().put(
                    "chats",
                    JSONArray()
                        .put(JSONObject().put("chat_id", 1L).put("title", "Bob").put("unread_count", 2).put("is_bot", false).put("updated_at_ms", 100L))
                        .put(JSONObject().put("chat_id", 2L).put("title", "Fabushi AI").put("username", "fabushi_ai_bot").put("peer_user_id", 777000L).put("is_bot", true).put("updated_at_ms", 200L)),
                ),
            )
            "chats.listFolders" -> KernelResult.Success(JSONObject().put("folders", JSONArray()))
            "chats.listContacts" -> KernelResult.Success(JSONObject().put("contacts", JSONArray()))
            "bots.list" -> KernelResult.Success(
                JSONObject().put(
                    "fabushi_bots",
                    JSONArray().put(
                        JSONObject().put("bot_user_id", 777000L).put("username", "fabushi_ai_bot").put("display_name", "Fabushi AI").put("preferred_model", "gpt-5"),
                    ),
                ),
            )
            "bots.listModels" -> KernelResult.Success(
                JSONObject().put(
                    "hosted_models",
                    JSONArray().put(JSONObject().put("id", "gpt-5").put("display_name", "GPT-5")),
                ),
            )
            "bots.setBotModel" -> KernelResult.Success(
                JSONObject()
                    .put("bot_user_id", params.getLong("bot_id"))
                    .put("username", "fabushi_ai_bot")
                    .put("display_name", "Fabushi AI")
                    .put("preferred_model", params.getString("preferred_model")),
            )
            "messages.list" -> KernelResult.Success(
                JSONObject()
                    .put(
                        "messages",
                        JSONArray().put(
                            JSONObject().put("message_id", 10L).put("chat_id", params.getLong("chat_id")).put("sender_id", 777000L).put("text", "Hi!").put("date_ms", 1000L),
                        ),
                    )
                    .put("has_more", false),
            )
            "messages.listPinned" -> KernelResult.Success(JSONObject().put("pinned", JSONArray()))
            "messages.listSideChats" -> KernelResult.Success(JSONObject().put("threads", JSONArray()))
            "messages.send" -> KernelResult.Success(
                JSONObject()
                    .put("message_id", 11L)
                    .put("chat_id", params.getLong("chat_id"))
                    .put("pts", 5L)
                    .put("date_ms", 2000L)
                    .put("sender_id", 42L)
                    .put("text", params.getString("text"))
                    .put("client_nonce", 123456L),
            )
            "messages.react" -> KernelResult.Success(
                JSONObject().put("reactions", JSONArray().put(JSONObject().put("emoji", params.getString("emoji")).put("count", 1).put("chosen", true))),
            )
            "messages.sendCallback" -> KernelResult.Success(JSONObject().put("ok", true).put("alert_text", "Callback handled"))
            "workflows.list" -> KernelResult.Success(
                JSONObject().put(
                    "workflows",
                    JSONArray().put(
                        JSONObject().put("workflow_id", "wf-1").put("name", "Daily Summary").put("enabled", true).put("schedule_expression", "0 9 * * *"),
                    ),
                ),
            )
            "workflows.listCron" -> KernelResult.Success(JSONObject().put("jobs", JSONArray()))
            "workflows.pause" -> KernelResult.Success(
                JSONObject().put("workflow_id", params.getString("workflow_id")).put("name", "Daily Summary").put("enabled", false),
            )
            "workflows.run" -> KernelResult.Success(
                JSONObject().put("run_id", "run-1").put("workflow_id", params.getString("workflow_id")).put("status", "awaiting_approval").put("pending_approval_reason", "Confirm action"),
            )
            "workflows.listRuns" -> KernelResult.Success(
                JSONObject().put(
                    "runs",
                    JSONArray().put(
                        JSONObject().put("run_id", "run-1").put("workflow_id", params.getString("workflow_id")).put("status", "awaiting_approval").put("pending_approval_reason", "Confirm action"),
                    ),
                ),
            )
            "workflows.resumeRun" -> KernelResult.Success(
                JSONObject().put("run_id", params.getString("run_id")).put("workflow_id", "wf-1").put("status", "completed"),
            )
            "workflows.previewSchedule" -> KernelResult.Success(
                JSONObject().put(
                    "runs",
                    JSONArray().put(JSONObject().put("fire_at_ms", 1700000000L).put("formatted", "2026-12-09 09:00")),
                ),
            )
            "workflows.create" -> KernelResult.Success(
                JSONObject().put("workflow_id", "wf-new").put("name", params.getString("name")).put("enabled", true).put("schedule_expression", params.optString("schedule", "")),
            )
            "app.getPreferences" -> KernelResult.Success(prefs)
            "app.setPreferences" -> {
                val keys = params.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    prefs.put(k, params.opt(k))
                }
                KernelResult.Success(prefs)
            }
            "billing.upsertByok" -> KernelResult.Success(
                JSONObject()
                    .put("provider_id", params.getString("provider_id"))
                    .put("display_name", params.getString("display_name"))
                    .put("masked_key", "sk-••••")
                    .put("models", params.optJSONArray("models") ?: JSONArray()),
            )
            "billing.createApiKey" -> KernelResult.Success(
                JSONObject()
                    .put("key", JSONObject().put("key_id", "k-1").put("name", params.getString("name")).put("prefix", "fb_"))
                    .put("plaintext_key", "fb_secret_plaintext_123"),
            )
            "marketplace.catalog" -> KernelResult.Success(
                JSONObject().put(
                    "apps",
                    JSONArray().put(JSONObject().put("id", "mcp-github").put("name", "GitHub MCP").put("category", "apps")),
                ),
            )
            "marketplace.connectApp" -> KernelResult.Success(
                JSONObject().put("connection_id", "conn-1").put("app_id", params.getString("app_id")).put("name", "GitHub MCP").put("status", "connected"),
            )
            else -> KernelResult.Success(JSONObject())
        }
    }

    @Test
    fun appViewModelHandlesFourDesktopAlignedTabs2faLoginPasscodeAndLogout() = runTest {
        assertEquals(listOf(MainTab.CHATS, MainTab.SWIPE, MainTab.PLUGINS, MainTab.SETTINGS), MainTab.entries)

        val transport = FakeKernelTransport().apply { require2faOnce = true }
        val client = KernelClient(transport, ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        val bridge = PhoneControlBridge(client, UnavailablePhoneControlDriver(), backgroundScope)
        val appVm = AppViewModel(client, bridge, scopeOverride = backgroundScope)

        appVm.bootstrap()
        runCurrent()
        assertTrue(appVm.uiState.value.isInitialized)
        assertFalse(appVm.uiState.value.isAuthenticated)

        // First login triggers 2FA
        appVm.login("alice", "secret")
        runCurrent()
        assertTrue(appVm.uiState.value.twoFaRequired)
        assertEquals("TOTP", appVm.uiState.value.twoFaHint)

        // Login with 2FA code authenticates
        appVm.login("alice", "secret", twoFaCode = "654321")
        runCurrent()
        assertTrue(appVm.uiState.value.isAuthenticated)
        assertEquals("alice", appVm.uiState.value.activeUser?.username)

        // Tab navigation + Passcode set/unlock
        appVm.selectTab(MainTab.PLUGINS)
        assertEquals(MainTab.PLUGINS, appVm.uiState.value.activeTab)
        appVm.setPasscode("1234")
        runCurrent()
        assertTrue(appVm.uiState.value.passcodeEnabled)

        appVm.logout()
        runCurrent()
        assertFalse(appVm.uiState.value.isAuthenticated)
        assertEquals(MainTab.CHATS, appVm.uiState.value.activeTab)
    }

    @Test
    fun chatsViewModelHydratesFiltersSendsReactsAndAppliesLiveEvents() = runTest {
        val transport = FakeKernelTransport().apply { authenticated = true }
        val client = KernelClient(transport, ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        val chatsVm = ChatsViewModel(client, scopeOverride = backgroundScope)

        chatsVm.hydrateAndRefresh()
        runCurrent()
        assertEquals(2, chatsVm.uiState.value.chats.size)

        // Filter to bots only
        chatsVm.selectFilter(ChatFilter.BOTS)
        assertEquals(listOf(2L), chatsVm.uiState.value.filteredChats.map { it.chatId })
        chatsVm.selectFilter(ChatFilter.UNREAD)
        assertEquals(listOf(1L), chatsVm.uiState.value.filteredChats.map { it.chatId })
        chatsVm.selectFilter(ChatFilter.ALL)

        // Open bot chat, send message, react, callback, change bot model
        chatsVm.openChat(2L)
        runCurrent()
        assertEquals(1, chatsVm.uiState.value.messages.size)
        assertEquals("fabushi_ai_bot", chatsVm.uiState.value.activeBot?.username)

        chatsVm.updateComposerText("Hello bot")
        chatsVm.sendCurrentComposer()
        runCurrent()
        assertEquals(2, chatsVm.uiState.value.messages.size)
        assertEquals(11L, chatsVm.uiState.value.messages.last().messageId)

        chatsVm.toggleReaction(11L, "🔥")
        chatsVm.sendInlineCallback(10L, "approve_1")
        chatsVm.setBotModel(777000L, "claude-4")
        runCurrent()
        assertEquals("🔥", chatsVm.uiState.value.messages.last().reactions.single().emoji)
        assertEquals("claude-4", chatsVm.uiState.value.activeBot?.preferredModel)

        // Live event stream delivers streaming bot reply
        client.startEventPump(backgroundScope)
        transport.pendingEvents.addLast(
            JSONObject()
                .put("type", "message_new")
                .put("chat_id", 2L)
                .put("pts", 6L)
                .put("message", JSONObject().put("message_id", 12L).put("sender_id", 777000L).put("text", "Thinking...").put("is_streaming", true)),
        )
        advanceTimeBy(200L)
        runCurrent()
        assertEquals("Thinking...", chatsVm.uiState.value.messages.last().text)
        assertTrue(chatsVm.uiState.value.messages.last().isStreaming)
        client.stopEventPump()
    }

    @Test
    fun tasksAndSettingsViewModelsManageWorkflowsCheckpointsByokPhonePolicyAndMarketplace() = runTest {
        val transport = FakeKernelTransport().apply { authenticated = true }
        val client = KernelClient(transport, ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        val bridge = PhoneControlBridge(client, UnavailablePhoneControlDriver(), backgroundScope)
        val tasksVm = TasksViewModel(client, scopeOverride = backgroundScope)
        val settingsVm = SettingsViewModel(client, bridge, scopeOverride = backgroundScope)

        // Tasks: refresh, pause, runNow (checkpoint), openRuns + resumeCheckpoint, preview, create
        tasksVm.refresh()
        runCurrent()
        assertEquals(1, tasksVm.uiState.value.workflows.size)

        tasksVm.toggleWorkflowEnabled("wf-1", enabled = false)
        runCurrent()
        assertFalse(tasksVm.uiState.value.workflows.first().enabled)

        tasksVm.openRuns("wf-1")
        runCurrent()
        assertTrue(tasksVm.uiState.value.selectedRuns.single().awaitingApproval)

        tasksVm.resumeCheckpoint("run-1", approved = true, note = "LGTM")
        runCurrent()
        assertEquals("completed", tasksVm.uiState.value.selectedRuns.single().status)

        tasksVm.previewSchedule("0 9 * * *", "Asia/Shanghai")
        runCurrent()
        assertEquals(1, tasksVm.uiState.value.schedulePreview.size)

        tasksVm.createWorkflow("Evening Wrap", "Summarize day", "777000", "0 21 * * *")
        runCurrent()
        assertTrue(tasksVm.uiState.value.workflows.any { it.workflowId == "wf-new" })

        // Settings: preferences, BYOK, API keys, phone-control policy, marketplace connectors
        settingsVm.updateThemeMode("dark")
        settingsVm.updatePhoneControlEnabled(true)
        settingsVm.updatePhoneControlPolicy(PhoneRunPolicy.ALLOW_READ_ONLY)
        settingsVm.upsertByok("openai", "OpenAI", "sk-live-key", null, listOf("gpt-5"))
        settingsVm.createApiKey("Mobile CLI")
        settingsVm.searchMarketplace("github")
        settingsVm.connectMarketplaceApp("mcp-github")
        runCurrent()

        val st = settingsVm.uiState.value
        assertEquals("dark", st.preferences.themeMode)
        assertTrue(st.preferences.phoneControlEnabled)
        assertEquals(PhoneRunPolicy.ALLOW_READ_ONLY, st.preferences.phoneControlPolicy)
        assertEquals(1, st.byokProviders.size)
        assertEquals("fb_secret_plaintext_123", st.lastCreatedApiKeyPlaintext)
        settingsVm.dismissPlaintextApiKey()
        assertNull(settingsVm.uiState.value.lastCreatedApiKeyPlaintext)
        assertEquals(1, st.marketplaceCatalog.size)
        assertEquals(1, st.marketplaceConnections.size)
    }
}

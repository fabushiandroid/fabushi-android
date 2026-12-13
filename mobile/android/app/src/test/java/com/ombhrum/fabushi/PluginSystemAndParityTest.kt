@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.ombhrum.fabushi

import android.app.Application
import com.ombhrum.fabushi.core.*
import com.ombhrum.fabushi.model.*
import com.ombhrum.fabushi.phonecontrol.PhoneControlBridge
import com.ombhrum.fabushi.phonecontrol.UnavailablePhoneControlDriver
import com.ombhrum.fabushi.viewmodel.AppViewModel
import com.ombhrum.fabushi.viewmodel.PluginsViewModel
import com.ombhrum.fabushi.viewmodel.SwipeViewModel
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v3.1.0 Desktop v2.60.2 parity contract tests covering:
 * - Bot App entry parsing (`@fabushi_bot`, `reply_markup`, `ReplyKeyboardMarkup`, `BotPublicProfileDto`)
 * - Live JNI Rust `LocalSceneRuntimeServer` + Global Dharma v1.6.5 auto-seed + offline `@fabushi_bot` fallback
 * - Swipe Feed guest experience, Marketplace apps/agents/skills bundle, 2-level Activity Timeline,
 *   `keep_awake_when_locked` preference, WAL checkpoint, and Guest-first AppViewModel / PluginsViewModel / SwipeViewModel.
 */
class PluginSystemAndParityTest {

    private fun createIsolatedHost(): Pair<MahayanaHost, File> {
        val tempDir = Files.createTempDirectory("fabushi-v310-parity").toFile()
        val app = object : Application() {
            override fun getFilesDir(): File = tempDir
            override fun getCacheDir(): File = tempDir
        }
        return MahayanaHost(app, featureHostTest = true) to tempDir
    }

    @Test
    fun parsersDecodeBotAppEntriesInlineWebAppButtonsReplyKeyboardAndKeepAwake() {
        // 1. ChatSummary with Global Fabushi bot metadata
        val chatJson = JSONObject()
            .put("chat_id", 9001L)
            .put("title", "全球法布施")
            .put("chat_type", 4)
            .put("is_bot", true)
            .put("username", "fabushi_bot")
            .put("has_mini_app", true)
            .put("menu_button_type", "web_app")
            .put("menu_button_text", "打开禅房")
            .put("menu_button_url", "https://app.fabushi.com/dharma")
            .put("linked_fapp_app_id", "com.fabushi.global-dharma")
        val chat = KernelParsers.parseChatSummary(chatJson)
        assertTrue(chat.isBot)
        assertTrue(chat.canOpenApp)
        assertEquals("打开禅房", chat.openAppLabel)
        assertEquals("com.fabushi.global-dharma", chat.linkedFappAppId)

        // 2. Message with serde-tagged reply_markup (inline_keyboard containing web_app & copy_text)
        val msgJson = JSONObject()
            .put("message_id", 55L)
            .put("chat_id", 9001L)
            .put("sender_id", 777000L)
            .put("text", "欢迎来到全球法布施")
            .put(
                "reply_markup",
                JSONObject()
                    .put("type", "inline_keyboard")
                    .put(
                        "data",
                        JSONObject().put(
                            "inline_keyboard",
                            JSONArray().put(
                                JSONArray()
                                    .put(
                                        JSONObject()
                                            .put("text", "打开全球法布施")
                                            .put("web_app", JSONObject().put("url", "https://app.fabushi.com/dharma")),
                                    )
                                    .put(
                                        JSONObject()
                                            .put("text", "复制口令")
                                            .put("copy_text", JSONObject().put("text", "OM-MANI")),
                                    ),
                            ),
                        ),
                    ),
            )
        val msg = KernelParsers.parseMessage(msgJson, 9001L)
        assertEquals(1, msg.inlineKeyboard.size)
        assertEquals(2, msg.inlineKeyboard[0].size)
        assertEquals("https://app.fabushi.com/dharma", msg.inlineKeyboard[0][0].webAppUrl)
        assertEquals("OM-MANI", msg.inlineKeyboard[0][1].copyText)

        // 3. Message with ReplyKeyboardMarkup
        val rkMsgJson = JSONObject()
            .put("message_id", 56L)
            .put("chat_id", 9001L)
            .put("sender_id", 777000L)
            .put("text", "请选择模式")
            .put(
                "reply_markup",
                JSONObject().put(
                    "keyboard",
                    JSONArray().put(
                        JSONArray()
                            .put(JSONObject().put("text", "静坐冥想"))
                            .put(JSONObject().put("text", "全球共修")),
                    ),
                ),
            )
        val rkMsg = KernelParsers.parseMessage(rkMsgJson, 9001L)
        assertEquals(listOf(listOf("静坐冥想", "全球共修")), rkMsg.replyKeyboard)

        // 4. Nested BotPublicProfileDto + automatic @fabushi_bot -> flagship link
        val botProfileJson = JSONObject()
            .put(
                "profile",
                JSONObject()
                    .put("bot_id", 777000L)
                    .put("username", "fabushi_bot")
                    .put("display_name", "全球法布施")
                    .put("has_main_app", true)
                    .put("main_app_short_name", "fabushi"),
            )
            .put(
                "menu_button",
                JSONObject()
                    .put("type", "web_app")
                    .put("text", "打开应用")
                    .put("web_app", JSONObject().put("url", "https://app.fabushi.com/dharma")),
            )
            .put(
                "commands",
                JSONArray().put(JSONObject().put("command", "zen").put("description", "进入禅房")),
            )
        val bot = KernelParsers.parseBot(botProfileJson)
        assertTrue(bot.canOpenApp)
        assertEquals("com.fabushi.global-dharma", bot.linkedFappAppId)
        assertEquals("打开应用", bot.openAppLabel)
        assertEquals(1, bot.commands.size)
        assertEquals("/zen", bot.commands[0].command)

        // 5. AppPreferences keep_awake_when_locked
        assertTrue(KernelParsers.parsePreferences(JSONObject()).keepAwakeWhenLocked)
        assertFalse(
            KernelParsers.parsePreferences(JSONObject().put("keep_awake_when_locked", false)).keepAwakeWhenLocked,
        )
    }

    @Test
    fun liveJniPluginSystemFlagshipLoopbackOfflineBotLaunchSwipeFeedAndActivityWorkEndToEnd() = runTest {
        val (host, tempDir) = createIsolatedHost()
        try {
            val dispatcher = UnconfinedTestDispatcher(testScheduler)
            val client = KernelClient(host, ioDispatcher = dispatcher)
            val bridge = PhoneControlBridge(client, UnavailablePhoneControlDriver(), backgroundScope)

            // 1. Flagship Global Dharma v1.6.5 auto-seeded & launchable over real loopback HTTP
            val installed = client.pluginsListInstalled().getOrThrow()
            val flagship = installed.firstOrNull { it.appId == "com.fabushi.global-dharma" }
            assertNotNull("Global Dharma flagship must be auto-seeded", flagship)
            assertTrue(flagship!!.enabled)
            assertTrue(flagship.swipeFeedEligible)

            val launchInfo = client.pluginsLaunchInfo("com.fabushi.global-dharma").getOrThrow()
            val loopbackUrl = launchInfo.launchUrl
            assertNotNull(loopbackUrl)
            assertTrue("Expected 127.0.0.1 loopback URL, got $loopbackUrl", loopbackUrl!!.startsWith("http://127.0.0.1:"))

            val conn = (URL(loopbackUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 3_000
                readTimeout = 3_000
            }
            assertEquals(200, conn.responseCode)
            conn.disconnect()

            // 2. Offline @fabushi_bot MiniApp launch falls back cleanly to local Global Dharma .fapp
            client.setEndpoint("http://127.0.0.1:1").getOrThrow()
            val botLaunch = client.miniAppsLaunch("fabushi_bot", shortName = "fabushi").getOrThrow()
            assertTrue(botLaunch.offlineFallback)
            assertEquals("com.fabushi.global-dharma", botLaunch.appId)
            assertTrue(botLaunch.webAppUrl?.startsWith("http://127.0.0.1:") == true)
            assertTrue(botLaunch.webMcpBridgeJs?.contains("__FABUSHI_WEBMCP_BRIDGE_V__") == true)

            // 3. SwipeViewModel loads Global Dharma immediately in Guest mode
            val swipeVm = SwipeViewModel(client, scopeOverride = backgroundScope)
            swipeVm.refresh()
            runCurrent()
            assertTrue(swipeVm.uiState.value.items.any { it.appId == "com.fabushi.global-dharma" })
            swipeVm.onUserTakeOver()
            assertTrue(swipeVm.uiState.value.userTookOver)
            assertFalse(swipeVm.uiState.value.tourPlaying)

            // 4. PluginsViewModel loads installed plugins + bundled guest Marketplace (apps + agents + skills)
            val pluginsVm = PluginsViewModel(client, scopeOverride = backgroundScope)
            pluginsVm.refresh()
            runCurrent()
            val pState = pluginsVm.uiState.value
            assertTrue(pState.installedPlugins.any { it.appId == "com.fabushi.global-dharma" })
            assertTrue(pState.marketplaceBundle.apps.isNotEmpty())
            assertTrue(pState.marketplaceBundle.agents.isNotEmpty())
            assertTrue(pState.marketplaceBundle.skills.isNotEmpty())

            // 5. Activity 2-level timeline round-trip + WAL checkpoint + keepAwakeWhenLocked
            val recRes = host.invoke(
                "activity.record",
                JSONObject()
                    .put("bot_id", "777000")
                    .put("topic_id", "t1")
                    .put("kind", "tool")
                    .put("title", "打开全球法布施")
                    .put("detail", "启动离线三维场景")
                    .put("status", "completed"),
            )
            assertTrue("activity.record must succeed: $recRes", recRes is KernelResult.Success)
            val topics = client.activityListTopics("777000").getOrThrow()
            assertEquals(1, topics.size)
            assertEquals("t1", topics[0].topicId)
            assertEquals(1, topics[0].stepCount)
            client.activityClearForBot("777000").getOrThrow()
            assertTrue(client.activityListTopics("777000").getOrThrow().isEmpty())

            val prefsOff = client.setPreferences(JSONObject().put("keep_awake_when_locked", false)).getOrThrow()
            assertFalse(prefsOff.keepAwakeWhenLocked)
            assertTrue(client.checkpointWal().isSuccess)

            // 6. AppViewModel guest-first modal + unified launchBotApp + deep link routing
            val appVm = AppViewModel(client, bridge, scopeOverride = backgroundScope)
            appVm.bootstrap()
            runCurrent()
            assertTrue(appVm.uiState.value.isInitialized)
            assertFalse(appVm.uiState.value.isAuthenticated)
            assertFalse(appVm.uiState.value.showAuthModal)

            appVm.openAuthModal("登录体验云端消息")
            assertTrue(appVm.uiState.value.showAuthModal)
            appVm.dismissAuthModal()
            assertFalse(appVm.uiState.value.showAuthModal)

            appVm.launchBotApp(botUsername = "fabushi_bot", shortName = "fabushi", title = "全球法布施")
            runCurrent()
            val activeSession = appVm.uiState.value.activePluginSession
            assertNotNull("launchBotApp must open PluginRuntimeOverlay session", activeSession)
            assertEquals("com.fabushi.global-dharma", activeSession!!.appId)
            assertEquals(PluginOverlayMode.FAPP_LOOPBACK, activeSession.mode)
            appVm.closePluginSession()
            assertEquals(null, appVm.uiState.value.activePluginSession)

            appVm.handleDeepLink("fabushi://plugins")
            assertEquals(MainTab.PLUGINS, appVm.uiState.value.activeTab)
            appVm.handleDeepLink("fabushi://swipe")
            assertEquals(MainTab.SWIPE, appVm.uiState.value.activeTab)
        } finally {
            host.close()
            tempDir.deleteRecursively()
        }
    }
}

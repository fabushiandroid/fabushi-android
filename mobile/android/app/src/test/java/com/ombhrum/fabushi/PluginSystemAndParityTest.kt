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
 * v3.2.0 Desktop v2.64.0 parity contract tests covering:
 * - Bot App entry parsing (`@fabushi_bot`, `reply_markup`, `ReplyKeyboardMarkup`, `BotPublicProfileDto`)
 * - Live JNI Rust `LocalSceneRuntimeServer` + Global Dharma v1.6.7 auto-seed + offline `@fabushi_bot` fallback
 * - Swipe Feed guest experience, ephemeral hydration, SceneBridgeEvent, C1-C13 wire contracts,
 *   HostedUrl isolation, `#tgWebAppData` boot URL, and Guest-first ViewModels.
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

            appVm.openInSwipeFeed("io.fabushi.showcase.world-slices-xl-sonnet")
            assertEquals(MainTab.SWIPE, appVm.uiState.value.activeTab)
            assertEquals("io.fabushi.showcase.world-slices-xl-sonnet", appVm.uiState.value.pendingSwipeTargetAppId)
            appVm.clearPendingSwipeTarget()
            assertEquals(null, appVm.uiState.value.pendingSwipeTargetAppId)
        } finally {
            host.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun v320CamelCaseAndSnakeCaseParsersDecodeHostedAppsCatalogShortcutsAndEvents() {
        // C3: HostedInstalledAppRecord (camelCase)
        val hostedJson = JSONObject()
            .put("appId", "web.thirdparty.com.sarvakosa")
            .put("name", "梵音宝典")
            .put("version", "1.0.0")
            .put("launchUrl", "https://sarvakosa.com/")
            .put("canonicalOrigin", "https://sarvakosa.com")
            .put("allowedNavOrigins", JSONArray().put("https://sarvakosa.com"))
            .put("bridgeInjection", "none")
            .put("attributionText", "Third-party website hosted at sarvakosa.com")
            .put("trustTier", "community")
        val hostedPlugin = KernelParsers.parseHostedAppAsPlugin(hostedJson)
        assertEquals("web.thirdparty.com.sarvakosa", hostedPlugin.appId)
        assertEquals("hostedUrl", hostedPlugin.distributionKind)
        assertEquals("https://sarvakosa.com/", hostedPlugin.hostedLaunchUrl)
        assertEquals("none", hostedPlugin.bridgeMode)
        assertEquals(listOf("https://sarvakosa.com"), hostedPlugin.allowedNavOrigins)
        assertEquals("https://sarvakosa.com", hostedPlugin.canonicalOrigin)
        assertTrue(hostedPlugin.enabled)

        // P1 #4: HostedInstalledAppRecord.status="disabled" derives enabled=false
        val disabledHosted = KernelParsers.parseHostedAppAsPlugin(
            JSONObject(hostedJson.toString()).put("status", "disabled"),
        )
        assertFalse(disabledHosted.enabled)
        assertEquals("disabled", disabledHosted.status)

        // C4: AppCatalogItemDto (camelCase live response from connect.ombhrum.com)
        val catalogJson = JSONObject()
            .put("id", "io.fabushi.showcase.world-slices-xl-sonnet")
            .put("slug", "world-slices-xl-sonnet")
            .put("name", "世界切片 XL")
            .put("version", "1.0.0")
            .put("trustTier", "verified")
            .put("distributionKind", "fappBundle")
            .put("installCount", 42L)
            .put("hasUi", true)
            .put("iconEmoji", "🌍")
            .put("publisherDisplayName", "Fabushi Studio")
            .put("domainVerified", true)
            .put("sourcePolicy", JSONObject().put("visibility", "inspectOnly"))
            .put("monetization", JSONObject().put("pricingModel", "oneTime").put("priceSummary", "$4.99"))
            .put("reviewBadge", JSONObject().put("overallScore", 96))
            .put(
                "interactive",
                JSONObject()
                    .put("swipeFeedEligible", true)
                    .put("assetKind", "scene3d")
                    .put("renderEngine", "three_js")
                    .put("hasAudio", true)
                    .put("controlsHint", "拖拽旋转 · T 漫游")
                    .put("tour", JSONObject().put("supported", true).put("autoPlayOnFeed", true)),
            )
        val catalogItem = KernelParsers.parsePluginCatalogItem(catalogJson)
        assertEquals("io.fabushi.showcase.world-slices-xl-sonnet", catalogItem.appId)
        assertEquals("verified", catalogItem.trustTier)
        assertEquals("fappBundle", catalogItem.distributionKind)
        assertEquals(42L, catalogItem.installCount)
        assertTrue(catalogItem.tourSupported)
        assertTrue(catalogItem.autoPlayTour)
        assertEquals("拖拽旋转 · T 漫游", catalogItem.controlsHint)
        assertEquals("scene3d", catalogItem.assetKind)
        assertEquals("three_js", catalogItem.renderEngine)
        assertTrue(catalogItem.hasAudio)
        assertEquals(96, catalogItem.reviewScore)
        assertEquals("🌍", catalogItem.iconEmoji)
        assertTrue(catalogItem.sourceProtected)
        assertTrue(catalogItem.paid)
        assertEquals("$4.99", catalogItem.priceSummary)
        assertEquals("Fabushi Studio", catalogItem.publisherName)

        // C5: SceneBridgeEvent with slug + FirstFrameReady + telemetry
        val sceneEv = KernelParsers.parseHostEvent(
            JSONObject()
                .put("type", "scene_bridge_event")
                .put("slug", "world-slices-xl-sonnet")
                .put("kind", "first_frame_ready")
                .put("fps", 59.8)
                .put("drs_scale", 0.85)
                .put("capability", "interactive_3d")
                .put("tour_state", "playing"),
        ) as HostEvent.SceneBridgeEvent
        assertEquals("world-slices-xl-sonnet", sceneEv.slug)
        assertEquals("world-slices-xl-sonnet", sceneEv.sceneId)
        assertEquals("first_frame_ready", sceneEv.kind)
        assertEquals(59.8, sceneEv.fps!!, 0.01)
        assertEquals(0.85, sceneEv.drsScale!!, 0.01)
        assertEquals("interactive_3d", sceneEv.capability)

        // New PluginShellAction event
        val shellEv = KernelParsers.parseHostEvent(
            JSONObject()
                .put("type", "plugin_shell_action")
                .put("app_id", "com.fabushi.global-dharma")
                .put("method", "ui.toast")
                .put("params", JSONObject().put("message", "功德回向已记录")),
        ) as HostEvent.PluginShellAction
        assertEquals("com.fabushi.global-dharma", shellEv.appId)
        assertEquals("ui.toast", shellEv.method)
        assertEquals("功德回向已记录", shellEv.params.optString("message"))

        // PersonalWebShortcut parser
        val sc = KernelParsers.parsePersonalWebShortcut(
            JSONObject()
                .put("shortcutId", "sc-1")
                .put("name", "梵音宝典")
                .put("url", "https://sarvakosa.com/")
                .put("iconEmoji", "📿"),
        )
        assertEquals("sc-1", sc.shortcutId)
        assertEquals("梵音宝典", sc.name)
        assertEquals("https://sarvakosa.com/", sc.url)
        assertEquals("📿", sc.iconEmoji)
    }

    @Test
    fun v320WebViewIsolationOriginGuardsBootstrapUrlsAndHostReplyContracts() {
        // HostedUrl zero-bridge & allowedNavOrigins isolation
        val hostedSession = ActivePluginSession(
            title = "梵音宝典",
            url = "https://sarvakosa.com/",
            mode = PluginOverlayMode.HOSTED_WEB_GAME,
            appId = "web.thirdparty.com.sarvakosa",
            bridgeMode = "none",
            allowedNavOrigins = listOf("https://sarvakosa.com"),
            canonicalOrigin = "https://sarvakosa.com",
        )
        assertFalse(com.ombhrum.fabushi.ui.plugins.shouldInjectPluginBridge(hostedSession))
        assertFalse(com.ombhrum.fabushi.ui.plugins.shouldInjectTelegramProxy(hostedSession))
        assertTrue(
            com.ombhrum.fabushi.ui.plugins.isHostedOriginAllowed(
                "https://sarvakosa.com/sutra/heart",
                "https://sarvakosa.com/",
                hostedSession.allowedNavOrigins,
            ),
        )
        assertFalse(
            com.ombhrum.fabushi.ui.plugins.isHostedOriginAllowed(
                "https://evil.example.com/phish",
                "https://sarvakosa.com/",
                hostedSession.allowedNavOrigins,
            ),
        )
        assertFalse(
            com.ombhrum.fabushi.ui.plugins.isHostedOriginAllowed(
                "javascript:alert(1)",
                "https://sarvakosa.com/",
                hostedSession.allowedNavOrigins,
            ),
        )

        // Online Bot MiniApp appends #tgWebAppData before loadUrl & enables TelegramWebviewProxy
        val miniAppSession = ActivePluginSession(
            title = "全球法布施",
            url = "https://connect.ombhrum.com/miniapps/fabushi_bot/fabushi",
            mode = PluginOverlayMode.MINIAPP_ONLINE,
            botUsername = "fabushi_bot",
            shortName = "fabushi",
            bridgeMode = "telegram_webapp",
            initData = "query_id=AA123&hash=deadbeef",
        )
        assertTrue(com.ombhrum.fabushi.ui.plugins.shouldInjectPluginBridge(miniAppSession))
        assertTrue(com.ombhrum.fabushi.ui.plugins.shouldInjectTelegramProxy(miniAppSession))
        val initialUrl = com.ombhrum.fabushi.ui.plugins.resolveInitialLoadUrl(miniAppSession)
        assertTrue(initialUrl.contains("#tgWebAppData="))
        assertTrue(initialUrl.contains("tgWebAppPlatform=android"))

        // Offline .fapp loopback uses FabushiNativeBridge (NOT TelegramWebviewProxy) and replies to __fabushiHostReceive
        val fappSession = ActivePluginSession(
            title = "全球法布施",
            url = "http://127.0.0.1:43210/s/tok/fapp/com.fabushi.global-dharma/",
            mode = PluginOverlayMode.FAPP_LOOPBACK,
            appId = "com.fabushi.global-dharma",
            bridgeMode = "fabushi_host_v1",
        )
        assertTrue(com.ombhrum.fabushi.ui.plugins.shouldInjectPluginBridge(fappSession))
        assertFalse(com.ombhrum.fabushi.ui.plugins.shouldInjectTelegramProxy(fappSession))
        val replyJs = com.ombhrum.fabushi.ui.plugins.buildHostRpcReplyScript("req_1", """{"ok":true}""")
        assertTrue(replyJs.contains("__fabushiHostReceive"))
        assertTrue(replyJs.contains("__FABUSHI_HOST_ON_MESSAGE__"))

        // P0 #2: FAPP_LOOPBACK bootstrap wraps window.__FABUSHI_HOST_BRIDGE__ to catch -32002 / APPROVAL_REQUIRED
        val loopbackBootstrap = com.ombhrum.fabushi.ui.plugins.buildHostCompatBootstrapJs(fappSession, injectTelegram = false)
        assertTrue(loopbackBootstrap.contains("__FABUSHI_HOST_BRIDGE__"))
        assertTrue(loopbackBootstrap.contains("-32002"))
        assertTrue(loopbackBootstrap.contains("APPROVAL_REQUIRED"))
        assertTrue(loopbackBootstrap.contains("__fabushiNativeCall"))
        assertFalse(loopbackBootstrap.contains("window.Telegram.WebApp"))

        // P0 #2: describeRpcApproval formats auth.requestScope `scopes` array cleanly
        val scopeDesc = com.ombhrum.fabushi.ui.plugins.describeRpcApproval(
            method = "auth.requestScope",
            params = JSONObject().put("scopes", JSONArray().put("email").put("phone")),
            fallbackMessage = "",
        )
        assertTrue(scopeDesc.contains("email"))
        assertTrue(scopeDesc.contains("phone"))

        // P0 #3: Bridge origin confinement rejects navigated-away external origins fail-closed
        assertTrue(
            com.ombhrum.fabushi.ui.plugins.isBridgeOriginTrusted(
                currentUrl = "http://127.0.0.1:43210/s/tok/fapp/com.fabushi.global-dharma/ui/web/index.html",
                expectedUrl = "http://127.0.0.1:43210/s/tok/fapp/com.fabushi.global-dharma/",
                mode = PluginOverlayMode.FAPP_LOOPBACK,
            ),
        )
        assertFalse(
            com.ombhrum.fabushi.ui.plugins.isBridgeOriginTrusted(
                currentUrl = "https://evil.example.com/spoof",
                expectedUrl = "http://127.0.0.1:43210/s/tok/fapp/com.fabushi.global-dharma/",
                mode = PluginOverlayMode.FAPP_LOOPBACK,
            ),
        )
        assertFalse(
            com.ombhrum.fabushi.ui.plugins.isBridgeOriginTrusted(
                currentUrl = "http://127.0.0.1:9999/other",
                expectedUrl = "http://127.0.0.1:43210/s/tok/fapp/com.fabushi.global-dharma/",
                mode = PluginOverlayMode.FAPP_LOOPBACK,
            ),
        )

        // Swipe Scene Host commands use window.__FABUSHI_SCENE_HOST__
        val pauseJs = com.ombhrum.fabushi.viewmodel.buildSceneHostCommandScript("tour_pause")
        assertTrue(pauseJs.contains("__FABUSHI_SCENE_HOST__"))
        assertTrue(pauseJs.contains("tour_pause"))
        val exploreJs = com.ombhrum.fabushi.viewmodel.buildSceneHostInteractionModeScript("explore")
        assertTrue(exploreJs.contains("setInteractionMode"))
        assertTrue(exploreJs.contains("explore"))
    }

    @Test
    fun v320WireContractRpcPayloadsAndSwipeViewModelEventDrivenFlow() = runTest {
        val captured = mutableListOf<Pair<String, JSONObject>>()
        val fakeClient = KernelClient(
            transport = object : KernelTransport {
                override fun invoke(method: String, params: JSONObject): KernelResult {
                    captured += method to JSONObject(params.toString())
                    return when (method) {
                        "scenes.getBundle" -> KernelResult.Success(
                            JSONObject().put("scene_url", "http://127.0.0.1:5000/s/tok/scene/s1/"),
                        )
                        "scenes.like" -> KernelResult.Success(
                            JSONObject().put("liked_by_me", false).put("likes_count", 9L),
                        )
                        "scenes.bookmark" -> KernelResult.Success(
                            JSONObject().put("bookmarked_by_me", false).put("bookmarks_count", 3L),
                        )
                        "scenes.commentsList" -> KernelResult.Success(
                            JSONObject().put(
                                "comments",
                                JSONArray().put(JSONObject().put("id", "c1").put("author_name", "Alice").put("body", "太震撼了")),
                            ),
                        )
                        "scenes.commentAdd" -> KernelResult.Success(
                            JSONObject().put(
                                "comment",
                                JSONObject().put("id", "c2").put("author_name", "我").put("body", "赞叹随喜"),
                            ),
                        )
                        "moderation.report" -> KernelResult.Success(JSONObject().put("ok", true))
                        "miniapps.sendAction" -> KernelResult.Success(JSONObject().put("ok", true))
                        "miniapps.cloudStorageGet" -> KernelResult.Success(
                            JSONObject().put("items", JSONObject().put("k1", "v1")),
                        )
                        "hermes.updateToolsets" -> KernelResult.Success(JSONObject().put("toolsets", JSONArray()))
                        "plugins.launchInfo" -> KernelResult.Success(
                            JSONObject()
                                .put("app_id", "web.thirdparty.com.sarvakosa")
                                .put("name", "梵音宝典")
                                .put("distribution_kind", "hostedUrl")
                                .put("launch_url", "https://sarvakosa.com/")
                                .put("bridge_mode", "none")
                                .put("allowed_nav_origins", JSONArray().put("https://sarvakosa.com")),
                        )
                        "scenes.swipeFeed" -> KernelResult.Success(
                            JSONObject().put(
                                "items",
                                JSONArray()
                                    .put(
                                        JSONObject()
                                            .put("id", "fapp:com.fabushi.global-dharma")
                                            .put("source_kind", "installed_plugin")
                                            .put("app_id", "com.fabushi.global-dharma")
                                            .put("slug", "global-dharma")
                                            .put("title", "全球法布施")
                                            .put("asset_kind", "ui_plugin"),
                                    )
                                    .put(
                                        JSONObject()
                                            .put("id", "cat:io.fabushi.showcase.world-slices-xl-sonnet")
                                            .put("source_kind", "catalog_plugin")
                                            .put("app_id", "io.fabushi.showcase.world-slices-xl-sonnet")
                                            .put("slug", "world-slices-xl-sonnet")
                                            .put("title", "世界切片 XL")
                                            .put("version", "1.0.0")
                                            .put("asset_kind", "scene3d")
                                            .put("tour_supported", true)
                                            .put("auto_play_tour", true),
                                    ),
                            ),
                        )
                        "scenes.prepareSwipeItem" -> KernelResult.Success(
                            JSONObject()
                                .put("app_id", params.optString("app_id"))
                                .put("distribution_kind", "fappBundle")
                                .put("launch_url", "http://127.0.0.1:5000/s/tok/fapp/${params.optString("app_id")}/")
                                .put("hydrated_ephemeral", true),
                        )
                        "plugins.ensureFlagship" -> KernelResult.Success(JSONObject())
                        else -> KernelResult.Success(JSONObject())
                    }
                }
            },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        // C1: scenes.getBundle reads scene_url
        assertEquals("http://127.0.0.1:5000/s/tok/scene/s1/", fakeClient.scenesGetBundle("s1").getOrThrow())
        // C6: scenes.like / bookmark read liked_by_me / bookmarked_by_me (false stays false!)
        assertEquals(Pair(false, 9L), fakeClient.scenesToggleLike("s1").getOrThrow())
        assertEquals(Pair(false, 3L), fakeClient.scenesToggleBookmark("s1").getOrThrow())
        // C7 & C8: comments read & send body + unwrap nested comment
        assertEquals("太震撼了", fakeClient.scenesListComments("s1").getOrThrow().first().content)
        assertEquals("赞叹随喜", fakeClient.scenesAddComment("s1", "赞叹随喜").getOrThrow().content)
        val addCommentReq = captured.last { it.first == "scenes.commentAdd" }.second
        assertEquals("赞叹随喜", addCommentReq.optString("body"))
        // C9: moderation.report sends canonical ModerationContentDomain & ReportReasonCategory enums
        fakeClient.moderationReport("code_scene", "s1", "inappropriate", "test detail").getOrThrow()
        val reportReq = captured.last { it.first == "moderation.report" }.second
        assertEquals("code_scene", reportReq.optString("domain"))
        assertEquals("nsfw_or_violence", reportReq.optString("reason_category"))
        assertEquals("test detail", reportReq.optString("reason_detail"))
        fakeClient.moderationReport("fapp_app", "com.fabushi.global-dharma", "spam", "").getOrThrow()
        val pluginReportReq = captured.last { it.first == "moderation.report" }.second
        assertEquals("mini_app", pluginReportReq.optString("domain"))
        assertEquals("spam_or_low_quality", pluginReportReq.optString("reason_category"))
        // C10: miniapps.sendAction sends action_type + widget_id
        fakeClient.miniAppsSendAction("fabushi_bot", "fabushi", "btn_ok", JSONObject().put("widget_id", "w1").put("value", "hi")).getOrThrow()
        val actionReq = captured.last { it.first == "miniapps.sendAction" }.second
        assertEquals("widget_event", actionReq.optString("action_type"))
        assertEquals("w1", actionReq.optString("widget_id"))
        // C11: miniapps.cloudStorageGet reads items & passes short_name
        val csMap = fakeClient.miniAppsCloudStorageGet("fabushi_bot", listOf("k1"), shortName = "fabushi").getOrThrow()
        assertEquals("v1", csMap["k1"])
        assertEquals("fabushi", captured.last { it.first == "miniapps.cloudStorageGet" }.second.optString("short_name"))
        // C12: hermesUpdateToolsets sends enabled_toolsets
        fakeClient.hermesUpdateToolsets(777L, listOf("web", "files")).getOrThrow()
        assertEquals(2, captured.last { it.first == "hermes.updateToolsets" }.second.optJSONArray("enabled_toolsets")?.length())
        // C2: plugins.launchInfo sends interaction="explore" & autoplay_tour & parses HostedUrl fields
        val launchInfo = fakeClient.pluginsLaunchInfo("web.thirdparty.com.sarvakosa", interactiveMode = "interactive").getOrThrow()
        assertEquals("hostedUrl", launchInfo.distributionKind)
        assertEquals("none", launchInfo.bridgeMode)
        assertEquals("explore", captured.last { it.first == "plugins.launchInfo" }.second.optString("interaction"))

        // SwipeViewModel uses scenes.prepareSwipeItem, starts Global Dharma in interactive mode, handles SceneBridgeEvent
        val swipeVm = SwipeViewModel(fakeClient, scopeOverride = backgroundScope)
        swipeVm.refresh()
        runCurrent()
        assertEquals(2, swipeVm.uiState.value.items.size)
        assertTrue(swipeVm.uiState.value.userTookOver) // Item #0 Global Dharma starts in Explore mode!
        assertFalse(swipeVm.uiState.value.tourPlaying)

        // Jump to slide #1 (world-slices-xl-sonnet) -> hydrated ephemerally via scenes.prepareSwipeItem
        swipeVm.onPageSelected(1)
        runCurrent()
        assertTrue(swipeVm.uiState.value.resolvedUrls["cat:io.fabushi.showcase.world-slices-xl-sonnet"]?.contains("world-slices-xl-sonnet") == true)
        assertTrue(swipeVm.uiState.value.tourPlaying)
        assertFalse(swipeVm.uiState.value.userTookOver)

        // Simulate FirstFrameReady + InteractionAutoTakeover + SwipePrev bridge events
        swipeVm.handleSceneBridgeEvent(
            HostEvent.SceneBridgeEvent(
                sceneId = "world-slices-xl-sonnet",
                slug = "world-slices-xl-sonnet",
                kind = "first_frame_ready",
                payloadJson = JSONObject(),
                fps = 60.0,
            ),
        )
        assertTrue("cat:io.fabushi.showcase.world-slices-xl-sonnet" in swipeVm.uiState.value.firstFrameReadyIds)
        assertEquals(60.0, swipeVm.uiState.value.activeFps!!, 0.01)

        swipeVm.handleSceneBridgeEvent(
            HostEvent.SceneBridgeEvent(
                sceneId = "world-slices-xl-sonnet",
                slug = "world-slices-xl-sonnet",
                kind = "interaction_auto_takeover",
                payloadJson = JSONObject(),
            ),
        )
        assertTrue(swipeVm.uiState.value.userTookOver)
        assertFalse(swipeVm.uiState.value.tourPlaying)

        swipeVm.handleSceneBridgeEvent(
            HostEvent.SceneBridgeEvent(
                sceneId = "world-slices-xl-sonnet",
                slug = "world-slices-xl-sonnet",
                kind = "swipe_prev",
                payloadJson = JSONObject(),
            ),
        )
        assertEquals(0, swipeVm.uiState.value.pendingJumpPage)
    }
}

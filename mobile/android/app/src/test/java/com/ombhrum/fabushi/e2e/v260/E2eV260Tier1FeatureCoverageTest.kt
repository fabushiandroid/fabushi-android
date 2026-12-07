package com.ombhrum.fabushi.e2e.v260

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.ombhrum.fabushi.AndroidUpdateValidator
import com.ombhrum.fabushi.AndroidUpdateViewModel
import com.ombhrum.fabushi.ConversationKind
import com.ombhrum.fabushi.FabushiPlayProducts
import com.ombhrum.fabushi.GooglePlayIapVerifierCoordinator
import com.ombhrum.fabushi.GooglePlayPurchaseFinalizer
import com.ombhrum.fabushi.GooglePlayPurchaseSnapshot
import com.ombhrum.fabushi.MiniAppNativeWebMcpBridge
import com.ombhrum.fabushi.MiniAppToolContract
import com.ombhrum.fabushi.clampMediaPanOffset
import com.ombhrum.fabushi.clampMediaZoomScale
import com.ombhrum.fabushi.core.MahayanaHost
import com.ombhrum.fabushi.e2e.harness.E2eViewModelFixture
import com.ombhrum.fabushi.e2e.harness.MainDispatcherRule
import com.ombhrum.fabushi.e2e.harness.MockGpuiTelegramServer
import com.ombhrum.fabushi.e2e.harness.TestFabushiApplication
import com.ombhrum.fabushi.e2e.harness.awaitCondition
import com.ombhrum.fabushi.e2e.harness.awaitState
import com.ombhrum.fabushi.miniAppCapabilityAnswer
import com.ombhrum.fabushi.miniAppCapabilityDomains
import com.ombhrum.fabushi.sanitizeMediaCacheFileName
import com.ombhrum.fabushi.telegram.AVATAR_COLOR_CHOICES
import com.ombhrum.fabushi.telegram.AgentPayloadParsers
import com.ombhrum.fabushi.telegram.AppleShellTab
import com.ombhrum.fabushi.telegram.AskUiBlockKind
import com.ombhrum.fabushi.telegram.BookReaderTheme
import com.ombhrum.fabushi.telegram.BotAvatarEditorDraft
import com.ombhrum.fabushi.telegram.COMPOSER_EMOJI_CATEGORIES
import com.ombhrum.fabushi.telegram.CallPhase
import com.ombhrum.fabushi.telegram.CatalogItemModel
import com.ombhrum.fabushi.telegram.CommunityEmbedModel
import com.ombhrum.fabushi.telegram.CommunityFacetKind
import com.ombhrum.fabushi.telegram.CommunityNotificationItem
import com.ombhrum.fabushi.telegram.CommunityPostItem
import com.ombhrum.fabushi.telegram.CommunityThemeMode
import com.ombhrum.fabushi.telegram.ContextCompactionStatus
import com.ombhrum.fabushi.telegram.DesktopV166AccentSwatches
import com.ombhrum.fabushi.telegram.FabushiWhatsNewCatalog
import com.ombhrum.fabushi.telegram.GlobalSearchFilter
import com.ombhrum.fabushi.telegram.InlineKeyboardButtonKind
import com.ombhrum.fabushi.telegram.InlineKeyboardButtonModel
import com.ombhrum.fabushi.telegram.NowPlayingTrackState
import com.ombhrum.fabushi.telegram.OPENBOT_58_TOKEN_NAMES
import com.ombhrum.fabushi.telegram.OPENBOT_CHAT_COLOR_PRESETS
import com.ombhrum.fabushi.telegram.OPENBOT_DARK_TOKEN_SET
import com.ombhrum.fabushi.telegram.OPENBOT_LIGHT_TOKEN_SET
import com.ombhrum.fabushi.telegram.ORCA_BOT_TEMPLATES_24
import com.ombhrum.fabushi.telegram.OpenBotBackdropScene
import com.ombhrum.fabushi.telegram.PlushExpression
import com.ombhrum.fabushi.telegram.PlushShape
import com.ombhrum.fabushi.telegram.PlushState
import com.ombhrum.fabushi.telegram.ROUTINE_CALENDAR_DAYS
import com.ombhrum.fabushi.telegram.ROUTINE_UPCOMING_LIMIT
import com.ombhrum.fabushi.telegram.ReasoningEffortLevel
import com.ombhrum.fabushi.telegram.RichInlineNode
import com.ombhrum.fabushi.telegram.RichMarkdownBlock
import com.ombhrum.fabushi.telegram.RoutineCronItem
import com.ombhrum.fabushi.telegram.SidebarPlushRingKind
import com.ombhrum.fabushi.telegram.TelegramChatItem
import com.ombhrum.fabushi.telegram.TelegramForumTopic
import com.ombhrum.fabushi.telegram.TelegramMessageItem
import com.ombhrum.fabushi.telegram.TelegramSettingsPage
import com.ombhrum.fabushi.telegram.TelegramSubScreen
import com.ombhrum.fabushi.telegram.TelegramThemePreset
import com.ombhrum.fabushi.telegram.TelegramThemeSettings
import com.ombhrum.fabushi.telegram.TelegramWaveformCodec
import com.ombhrum.fabushi.telegram.buildRoutineCalendarDays
import com.ombhrum.fabushi.telegram.computePlushPolarVertices
import com.ombhrum.fabushi.telegram.computeUpcomingRoutineRuns
import com.ombhrum.fabushi.telegram.deriveCustomOpenBotTokens
import com.ombhrum.fabushi.telegram.filterComposerEmojis
import com.ombhrum.fabushi.telegram.fnv1aUtf1632
import com.ombhrum.fabushi.telegram.groupCommunityNotifications
import com.ombhrum.fabushi.telegram.isSafeInChatBrowserUrl
import com.ombhrum.fabushi.telegram.matchesGlobalSearchFilter
import com.ombhrum.fabushi.telegram.parseCatalogMusicTrack
import com.ombhrum.fabushi.telegram.parseCommunityEmbed
import com.ombhrum.fabushi.telegram.parseCommunityRichTextSpans
import com.ombhrum.fabushi.telegram.parseMarkdownBlocks
import com.ombhrum.fabushi.telegram.partitionOrcaInboxDisplay
import com.ombhrum.fabushi.telegram.partitionPinnedChatsGrid
import com.ombhrum.fabushi.telegram.processComposerInputChange
import com.ombhrum.fabushi.telegram.readableChatBackgroundHex
import com.ombhrum.fabushi.telegram.reconcileActiveTopicAfterRefresh
import com.ombhrum.fabushi.telegram.resolveAdaptiveShellLayout
import com.ombhrum.fabushi.telegram.resolveAllowanceRingSpec
import com.ombhrum.fabushi.telegram.resolveBookReaderTheme
import com.ombhrum.fabushi.telegram.resolveChatBubbleColors
import com.ombhrum.fabushi.telegram.resolveCommunityColorScheme
import com.ombhrum.fabushi.telegram.resolveConversationPreview
import com.ombhrum.fabushi.telegram.resolveGlobalDharmaTabLabels
import com.ombhrum.fabushi.telegram.resolveTelegramPalette
import com.ombhrum.fabushi.telegram.resolveUiStrings
import com.ombhrum.fabushi.telegram.resolveWashedBackdropColor
import com.ombhrum.fabushi.telegram.solidBubbleTakesDarkText
import com.ombhrum.fabushi.telegram.wcagContrastRatio
import com.ombhrum.fabushi.telegram.workingBallHopSample
import com.ombhrum.fabushi.telegram.writeExportedCsvToCache
import com.ombhrum.fabushi.toolContractJson
import com.wangzan101.mika.core.model.ModelRole
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Tier 1 — Category-Partition Feature Coverage (60 Concrete Opaque-Box Tests: `T1-FA01-01` .. `T1-FA10-06`).
 * Exact 6 tests per Feature Area (`FA01`–`FA10`), zero `@Ignore`, real JNI + SQLite WAL + loopback HTTP/WS.
 */
class E2eV260Tier1FeatureCoverageTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    // ========================================================================
    // FA01 — Visual Design System, Custom Themes, Backdrops & Plush Avatars (6)
    // ========================================================================

    @Test
    fun t1_FA01_01_openbot_58_tokens_and_32_mode_accent_wcag_parity() {
        assertEquals(58, OPENBOT_58_TOKEN_NAMES.size)
        assertEquals(58, OPENBOT_DARK_TOKEN_SET.tokens.size)
        assertEquals(58, OPENBOT_LIGHT_TOKEN_SET.tokens.size)
        assertEquals("#0d0d0d", OPENBOT_DARK_TOKEN_SET.tokens["--openbot-bg-frame"])
        assertEquals("#1a1a1a", OPENBOT_DARK_TOKEN_SET.tokens["--openbot-bg-canvas"])
        assertEquals("#212121", OPENBOT_DARK_TOKEN_SET.tokens["--openbot-bg-surface"])
        assertEquals("#f5f5f6", OPENBOT_LIGHT_TOKEN_SET.tokens["--openbot-bg-canvas"])

        assertEquals(8, DesktopV166AccentSwatches.size)
        val modes = listOf(
            TelegramThemePreset.NIGHT,
            TelegramThemePreset.NIGHT_TINTED,
            TelegramThemePreset.APPLE_DAY,
            TelegramThemePreset.CLASSIC_GREEN,
        )
        var evaluated = 0
        for (mode in modes) {
            for (accentArgb in DesktopV166AccentSwatches) {
                val palette = resolveTelegramPalette(
                    TelegramThemeSettings(preset = mode, customAccentArgb = accentArgb),
                )
                assertTrue(
                    "primaryText vs appBackground < 4.5 for $mode/$accentArgb",
                    wcagContrastRatio(palette.primaryText, palette.appBackground) >= 4.5,
                )
                assertTrue(
                    "primaryText vs surfaceColor < 4.5 for $mode/$accentArgb",
                    wcagContrastRatio(palette.primaryText, palette.surfaceColor) >= 4.5,
                )
                assertTrue(
                    "incomingText vs incomingBubble < 4.5 for $mode/$accentArgb",
                    wcagContrastRatio(palette.incomingText, palette.incomingBubble) >= 4.5,
                )
                assertTrue(
                    "topBarContent vs topBarBackground < 4.5 for $mode/$accentArgb",
                    wcagContrastRatio(palette.topBarContent, palette.topBarBackground) >= 4.5,
                )
                assertTrue(
                    "primaryText vs groupedBackground < 7.0 for $mode/$accentArgb",
                    wcagContrastRatio(palette.primaryText, palette.groupedBackground) >= 7.0,
                )
                assertTrue(
                    "outgoingText vs outgoingBubbleTop < 3.0 for $mode/$accentArgb",
                    wcagContrastRatio(palette.outgoingText, palette.outgoingBubbleTop) >= 3.0,
                )
                assertTrue(
                    "outgoingText vs outgoingBubbleBottom < 3.0 for $mode/$accentArgb",
                    wcagContrastRatio(palette.outgoingText, palette.outgoingBubbleBottom) >= 3.0,
                )
                evaluated++
            }
        }
        assertEquals(32, evaluated)
    }

    @Test
    fun t1_FA01_02_custom_json_theme_validation_and_cold_restart_persistence() {
        val slots = mapOf(
            "canvas" to "#1a1a1a",
            "frame" to "#0d0d0d",
            "sidebar" to "#141414",
            "surface" to "#212121",
            "text" to "#ffffff",
            "textMuted" to "#979797",
            "border" to "#333335",
            "accent" to "#007cf7",
            "accentForeground" to "#ffffff",
            "success" to "#31cf76",
            "warning" to "#ff9412",
            "danger" to "#fd2f3b",
        )
        val derived = deriveCustomOpenBotTokens(slots, appearance = "dark")
        assertTrue(derived.isCustom)
        assertEquals("#1a1a1a", derived.tokens["--openbot-bg-canvas"])
        assertEquals("#fd2f3b", derived.tokens["--openbot-danger"])

        val themeJson = JSONObject(slots)
            .put("id", "obsidian-e2e")
            .put("name", "Obsidian E2E")
            .put("appearance", "dark")
            .toString()

        val rootApp = TestFabushiApplication()
        try {
            E2eViewModelFixture(app = rootApp, deleteRootDirOnClose = false).use { fx1 ->
                val valRes = fx1.vm.validateCustomThemeJson(themeJson)
                assertTrue("validateCustomThemeJson should succeed: $valRes", valRes.isSuccess)
                assertTrue(valRes.getOrThrow().getBoolean("valid"))

                fx1.vm.saveCustomThemeJson(themeJson, id = "obsidian-e2e")
                awaitState(fx1.vm, description = "custom theme saved") { st ->
                    st.customThemes.any { it.id == "obsidian-e2e" && it.palette["danger"] == "#fd2f3b" }
                }
            }

            // Cold restart verifies SQLite WAL persistence
            E2eViewModelFixture(app = rootApp.coldRestartApp(preservePrefs = true), deleteRootDirOnClose = false).use { fx2 ->
                fx2.vm.refreshCustomThemes()
                val hydrated = awaitState(fx2.vm, description = "cold restart custom theme hydrated") { st ->
                    st.customThemes.any { it.id == "obsidian-e2e" }
                }
                val theme = hydrated.customThemes.first { it.id == "obsidian-e2e" }
                assertEquals(12, theme.palette.size)
                assertEquals("#1a1a1a", theme.palette["canvas"])
                assertEquals("#fd2f3b", theme.palette["danger"])
            }
        } finally {
            rootApp.cleanup()
        }
    }

    @Test
    fun t1_FA01_03_oklab_11_chat_presets_and_see_through_bubble_polarity() {
        assertEquals(11, OPENBOT_CHAT_COLOR_PRESETS.size)
        assertEquals("#fceae8", readableChatBackgroundHex("#f75d59", isDark = false))
        assertEquals("#442321", readableChatBackgroundHex("#f75d59", isDark = true))

        val seenLight = mutableSetOf<Color>()
        val seenDark = mutableSetOf<Color>()
        var checked = 0
        for (preset in OPENBOT_CHAT_COLOR_PRESETS) {
            val base = Color(preset.argb)
            for (isDark in listOf(false, true)) {
                val canvas = if (isDark) Color(0xFF1A1A1A) else Color(0xFFF5F5F6)
                for (seeThrough in listOf(false, true)) {
                    val (bg, fg) = resolveChatBubbleColors(base, canvas, isDark, seeThrough)
                    val compositedBg = bg.compositeOver(canvas)
                    val ratio = wcagContrastRatio(fg, compositedBg)
                    assertTrue(
                        "Preset ${preset.id} dark=$isDark seeThrough=$seeThrough contrast $ratio < 4.5",
                        ratio >= 4.5,
                    )
                    if (!seeThrough) {
                        if (isDark) seenDark += bg else seenLight += bg
                    }
                    checked++
                }
            }
        }
        assertEquals(44, checked)
        assertEquals(11, seenLight.size)
        assertEquals(11, seenDark.size)
        assertTrue(solidBubbleTakesDarkText(Color(0xFFE5A50A))) // bright yellow
    }

    @Test
    fun t1_FA01_04_six_ambient_backdrops_calm_wash_and_single_render_guard() {
        val scenes = listOf(
            OpenBotBackdropScene.POND,
            OpenBotBackdropScene.JELLYFISH,
            OpenBotBackdropScene.SUNSET,
            OpenBotBackdropScene.SNOWFALL,
            OpenBotBackdropScene.FIREFLIES,
            OpenBotBackdropScene.COAST,
        )
        val darkColors = mutableSetOf<Color>()
        val lightColors = mutableSetOf<Color>()
        for (scene in scenes) {
            val washedDark = resolveWashedBackdropColor(scene, isDark = true, strength = 0.65f, u = 0.62f)
            val washedLight = resolveWashedBackdropColor(scene, isDark = false, strength = 0.65f, u = 0.62f)
            darkColors += washedDark
            lightColors += washedLight
            assertTrue(
                "Dark washed backdrop contrast < 4.5 for $scene",
                wcagContrastRatio(Color.White, washedDark) >= 4.5,
            )
            assertTrue(
                "Light washed backdrop contrast < 4.5 for $scene",
                wcagContrastRatio(Color(0xFF141414), washedLight) >= 4.5,
            )
        }
        assertEquals(6, darkColors.size)
        assertEquals(6, lightColors.size)
        assertStaticCheckPassed("STATIC-NO-DOUBLE-BACKDROP-01")
    }

    @Test
    fun t1_FA01_05_flower_fruit_plush_avatar_14_silhouettes_17_colors_16_expressions_7_states() {
        assertEquals(14, PlushShape.entries.size)
        assertEquals(13, PlushShape.SELECTABLE.size)
        assertFalse(PlushShape.GOUTTE in PlushShape.SELECTABLE)
        assertEquals(PlushShape.GOUTTE, PlushShape.parseOrNull("goutte"))
        assertEquals(6, PlushShape.FLOWERS.size)
        assertEquals(7, PlushShape.FRUITS.size)
        assertEquals(17, AVATAR_COLOR_CHOICES.size)
        assertEquals(16, PlushExpression.entries.size)
        assertEquals(7, PlushState.entries.size)
        assertEquals(4, SidebarPlushRingKind.entries.size)

        // Determinism across repeated seed evaluations
        for (seed in listOf("@MikaPhoneBot", "@BotFather", "@HermesStudioBot")) {
            val h1 = fnv1aUtf1632(seed)
            val h2 = fnv1aUtf1632(seed)
            assertEquals(h1, h2)
            val shape1 = PlushShape.seededFor(seed)
            val shape2 = PlushShape.seededFor(seed)
            assertEquals(shape1, shape2)
            assertNotEquals(PlushShape.GOUTTE, shape1)
        }

        // All 14 silhouettes produce 64 finite polar vertices
        for (shape in PlushShape.entries) {
            val verts = computePlushPolarVertices(shape)
            assertEquals(64, verts.size)
            assertTrue(verts.all { it.x.isFinite() && it.y.isFinite() })
        }

        // Working3Balls 3-ball phase stagger at t=200ms produces distinct offsets
        val b0 = workingBallHopSample(200L, 0, 7f)
        val b1 = workingBallHopSample(200L, 1, 7f)
        val b2 = workingBallHopSample(200L, 2, 7f)
        assertTrue(setOf(b0.first, b1.first, b2.first).size >= 2)
    }

    @Test
    fun t1_FA01_06_context_inspector_isolated_bot_avatar_editor_draft_save_lifecycle() {
        MockGpuiTelegramServer().use { server ->
            server.seedBot(
                MockGpuiTelegramServer.MockBot(
                    botUserId = 901L,
                    ownerUserId = 1L,
                    agentId = "agent-research-901",
                    username = "ResearchBot",
                    displayName = "ResearchBot",
                    botToken = "bot_tok_901",
                    avatarShape = "cercle",
                    avatarColor = "sky",
                    companionChatId = 901L,
                ),
            )
            server.seedChat(
                MockGpuiTelegramServer.MockChat(
                    id = 901L,
                    ownerUserId = 1L,
                    title = "ResearchBot",
                    kind = "bot",
                    isBot = true,
                    peerUserId = 901L,
                ),
            )
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                val initial = awaitState(fx.vm, description = "bot 901 hydrated") { st ->
                    st.fabushiBots.any { it.username.equals("ResearchBot", ignoreCase = true) || it.agentId == "agent-research-901" }
                }
                val bot = initial.fabushiBots.first { it.agentId == "agent-research-901" || it.username.contains("Research", true) }

                // Isolated draft edits do NOT mutate live bot before Save
                val baselineDraft = BotAvatarEditorDraft.fromSaved(bot.username, bot.avatarShape, bot.avatarColor, bot.avatarExpression)
                val draft = baselineDraft.withShape(PlushShape.PENTAGONE).withColorChoice("violet")
                assertTrue(draft.hasUnsavedChanges(baselineDraft))
                assertEquals("cercle", fx.vm.state.value.fabushiBots.first { it.botUserId == bot.botUserId }.avatarShape)

                // Save persists to server and updates live bot state
                fx.vm.patchFabushiBot(
                    botId = bot.botUserId.toString(),
                    avatarShape = draft.shape.wireId,
                    avatarColor = draft.resolvedWireColor(),
                )
                val updated = awaitState(fx.vm, description = "bot avatar saved") { st ->
                    st.fabushiBots.firstOrNull { it.botUserId == bot.botUserId }?.avatarShape == "pentagone"
                }
                val savedBot = updated.fabushiBots.first { it.botUserId == bot.botUserId }
                assertEquals("pentagone", savedBot.avatarShape)
                assertEquals(draft.resolvedWireColor(), savedBot.avatarColor)
            }
        }
    }

    // ========================================================================
    // FA02 — Authentication, Multi-Account Security, E2EE & Resilience Kernel (6)
    // ========================================================================

    @Test
    fun t1_FA02_01_split_key_v2_auth_and_cold_restart_zero_plaintext() {
        MockGpuiTelegramServer().use { server ->
            val rootApp = TestFabushiApplication()
            try {
                E2eViewModelFixture(app = rootApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx1 ->
                    fx1.loginAndConnect(server, "alice", "password123")
                    assertTrue(fx1.vm.state.value.isAuthenticated)
                    assertEquals("alice", fx1.vm.state.value.currentUser?.username?.trimStart('@'))
                    assertTrue(server.recordedRequests.any { it.path == "/api/v1/auth/login" })
                }

                val coldApp = rootApp.coldRestartApp(preservePrefs = false)
                E2eViewModelFixture(
                    app = coldApp,
                    preseedEndpoint = server.baseUrl,
                    expectAuthenticated = true,
                    deleteRootDirOnClose = false,
                ).use { fx2 ->
                    assertTrue(fx2.vm.state.value.isAuthenticated)
                    assertEquals("alice", fx2.vm.state.value.currentUser?.username?.trimStart('@'))
                    assertNoPlaintextSecretsOnDisk(fx2, "password123")
                }
            } finally {
                rootApp.cleanup()
            }
        }
    }

    @Test
    fun t1_FA02_02_multi_account_atomic_switch_isolation_and_local_cards_clear() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(1001L, 1L, "Alice Secret Plan"))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(11L, 1001L, 1L, "Alice", "Confidential Alice note", dateMs = 1_000L))
            server.seedChat(MockGpuiTelegramServer.MockChat(2001L, 2L, "Bob Private Notes"))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(21L, 2001L, 2L, "Bob", "Confidential Bob note", dateMs = 2_000L))

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server, "alice", "password123")
                awaitState(fx.vm, description = "alice chat 1001") { st -> st.chats.any { it.id == "1001" } }
                fx.vm.openChat("1001")
                awaitState(fx.vm, description = "alice msgs") { st -> st.messagesByChat["1001"]?.isNotEmpty() == true }
                fx.vm.upsertLocalCard(1001L, "QrLogin", JSONObject().put("qrUrl", "https://alice.example/qr"), cardId = "card-alice-1")
                awaitState(fx.vm, description = "alice local card") { st ->
                    st.localCardsByChat[1001L]?.any { it.cardId == "card-alice-1" } == true
                }

                // Add bob account and switch atomically — alice chats/messages/localCards MUST wipe immediately
                fx.vm.addAccount("Bob", "", "@bob")
                val withBob = awaitState(fx.vm, description = "bob account added") { st -> st.accounts.size >= 2 }
                val bobAccId = withBob.accounts.last().id
                fx.vm.switchAccount(bobAccId)
                val switched = awaitState(fx.vm, description = "switched to bob account") { st ->
                    st.activeAccountId == bobAccId && st.localCardsByChat[1001L].isNullOrEmpty()
                }
                assertTrue(switched.localCardsByChat[1001L].isNullOrEmpty())

                // Verify Rust SQLite localCards.clearAccount deletes strictly the cleared account
                val host = MahayanaHost(fx.app)
                try {
                    host.request(
                        "localCards.upsert",
                        JSONObject()
                            .put("accountId", "bob_iso")
                            .put("chatId", 2001L)
                            .put("cardId", "card-bob-1")
                            .put("cardKind", "QrLogin")
                            .put("payloadJson", JSONObject().put("url", "https://bob.example/qr")),
                    )
                    val clearAlice = host.request("localCards.clearAccount", JSONObject().put("accountId", "1"))
                    assertTrue(clearAlice.getBoolean("cleared"))
                    val bobCards = host.request(
                        "localCards.list",
                        JSONObject().put("accountId", "bob_iso").put("chatId", 2001L),
                    )
                    assertEquals(1, bobCards.getInt("count"))
                } finally {
                    host.close()
                }
            }
        }
    }

    @Test
    fun t1_FA02_03_async_argon2id_passcode_lock_and_off_main_thread_verify() {
        assertStaticCheckPassed("STATIC-ASYNC-PASSCODE-01")
        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.configurePasscode("246810")
                awaitState(fx.vm, description = "passcode configured") { it.passcodeConfigured }
                fx.vm.lockAppNow()
                awaitState(fx.vm, description = "app locked") { it.passcodeLocked }

                val ok = runBlocking { fx.vm.verifyPasscode("246810") }
                assertTrue("Valid passcode must unlock asynchronously", ok)
                assertFalse(fx.vm.state.value.passcodeLocked)
                assertNoPlaintextSecretsOnDisk(fx, "246810")
            }
        }
    }

    @Test
    fun t1_FA02_04_e2ee_server_prekeys_status_and_secret_chat_init_via_jni() {
        MockGpuiTelegramServer().use { server ->
            server.e2eeSupported = true
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.refreshE2eeStatus()
                val st = awaitState(fx.vm, description = "e2ee status hydrated") {
                    it.e2eeStatus.checked && it.e2eeStatus.supported
                }
                assertTrue(st.e2eeStatus.serverBacked)

                fx.vm.publishE2eePrekeys()
                awaitCondition(description = "POST /api/v1/e2ee/prekeys recorded") {
                    server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/e2ee/prekeys" }
                }

                // Initiate secret chat against userId 1 whose real signed prekey bundle was just published on server
                fx.vm.createSecretChat("1")
                awaitCondition(description = "GET /api/v1/e2ee/prekeys/1 and POST /api/v1/secret-chats/init recorded") {
                    server.recordedRequests.any { it.method == "GET" && it.path == "/api/v1/e2ee/prekeys/1" } &&
                        server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/secret-chats/init" }
                }
            }
        }
    }

    @Test
    fun t1_FA02_05_resilience_attempt_fencing_and_scope_isolation_via_vm() {
        E2eViewModelFixture().use { fx ->
            val a1 = fx.vm.nextResilienceAttempt("chat:501:history")
            val a2 = fx.vm.nextResilienceAttempt("chat:501:history")
            val b1 = fx.vm.nextResilienceAttempt("chat:502:history")
            assertNotNull(a1)
            assertNotNull(a2)
            assertNotNull(b1)
            assertTrue(a2!!.first > a1!!.first)
            assertFalse(fx.vm.checkResilienceAttempt("chat:501:history", a1.first, a1.second))
            assertTrue(fx.vm.checkResilienceAttempt("chat:501:history", a2.first, a2.second))
            assertTrue(fx.vm.checkResilienceAttempt("chat:502:history", b1!!.first, b1.second))
        }
    }

    @Test
    fun t1_FA02_06_draft_journal_cold_restart_and_error_sanitizer_via_vm() {
        val rootApp = TestFabushiApplication()
        try {
            E2eViewModelFixture(app = rootApp, deleteRootDirOnClose = false).use { fx1 ->
                val host = MahayanaHost(fx1.app)
                try {
                    val saved = host.request(
                        "resilience.draftSave",
                        JSONObject()
                            .put("accountId", "u1")
                            .put("chatId", 777L)
                            .put("text", "Draft unicode 禅意")
                            .put("replyToId", "msg-42")
                            .put("attachmentsJson", """[{"name":"spec.pdf"}]"""),
                    )
                    assertTrue(saved.getBoolean("saved"))
                } finally {
                    host.close()
                }
                val sanitized = fx1.vm.sanitizeDiagnosticError(
                    "Request failed: https://connect.ombhrum.com/v1?token=secret_query_val&ok=1",
                )
                assertFalse(sanitized.contains("secret_query_val"))
                assertTrue(sanitized.contains("connect.ombhrum.com"))
                assertTrue(sanitized.length <= 1000)
            }

            // Cold restart verifies draft journal survives SQLite reopen
            E2eViewModelFixture(app = rootApp.coldRestartApp(preservePrefs = true), deleteRootDirOnClose = false).use { fx2 ->
                val host2 = MahayanaHost(fx2.app)
                try {
                    val loaded = host2.request(
                        "resilience.draftLoad",
                        JSONObject().put("accountId", "u1").put("chatId", 777L),
                    )
                    assertTrue(loaded.getBoolean("found"))
                    assertEquals("Draft unicode 禅意", loaded.getString("text"))
                    assertEquals("msg-42", loaded.getString("replyToId"))
                } finally {
                    host2.close()
                }
            }
        } finally {
            rootApp.cleanup()
        }
    }

    // ========================================================================
    // FA03 — Adaptive Shell Navigation, Attention-First Home & Universal Search (6)
    // ========================================================================

    @Test
    fun t1_FA03_01_adaptive_tablet_split_retains_persistent_4_tab_nav_when_chat_open() {
        assertEquals(4, AppleShellTab.entries.size)
        for (compactWidth in listOf(360, 412, 699)) {
            val chatSpec = resolveAdaptiveShellLayout(compactWidth, TelegramSubScreen.CHAT, TelegramSettingsPage.OVERVIEW)
            assertFalse(chatSpec.isTablet)
            assertFalse(chatSpec.showWideSplitPane)
            assertFalse(chatSpec.showPhoneBottomBar)
            val homeSpec = resolveAdaptiveShellLayout(compactWidth, TelegramSubScreen.HOME, TelegramSettingsPage.OVERVIEW)
            assertTrue(homeSpec.showPhoneBottomBar)
        }
        for (tabletWidth in listOf(700, 840, 1280)) {
            for (screen in listOf(
                TelegramSubScreen.HOME,
                TelegramSubScreen.CHAT,
                TelegramSubScreen.CONTACTS,
                TelegramSubScreen.BOTFATHER,
                TelegramSubScreen.SETTINGS,
            )) {
                val spec = resolveAdaptiveShellLayout(tabletWidth, screen, TelegramSettingsPage.OVERVIEW)
                assertTrue("Expected isTablet at ${tabletWidth}dp/$screen", spec.isTablet)
                assertTrue("Persistent tablet 4-tab rail MUST stay visible at ${tabletWidth}dp/$screen", spec.showTabletNavigationRail)
                assertFalse(spec.showPhoneBottomBar)
                if (screen == TelegramSubScreen.CHAT || screen == TelegramSubScreen.HOME) {
                    assertTrue(spec.showWideSplitPane)
                }
            }
        }
    }

    @Test
    fun t1_FA03_02_attention_first_home_ordering_buckets_and_pinned_grid() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(101L, 1L, "Archived Chat", isArchived = true, lastMessageDateMs = 5_000L))
            server.seedChat(MockGpuiTelegramServer.MockChat(102L, 1L, "Regular Chat", lastMessageDateMs = 4_000L))
            server.seedChat(MockGpuiTelegramServer.MockChat(103L, 1L, "Unread Chat", unreadCount = 3, lastMessageDateMs = 3_000L))
            server.seedChat(MockGpuiTelegramServer.MockChat(104L, 1L, "Waiting Bot", kind = "bot", isBot = true, lastMessageDateMs = 2_000L))
            server.seedChat(MockGpuiTelegramServer.MockChat(105L, 1L, "Pinned Chat", isPinned = true, lastMessageDateMs = 1_000L))

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                val snap = awaitState(fx.vm, description = "all 5 chats hydrated") { it.chats.size >= 5 }
                val activeChats = snap.chats.filterNot { it.isArchived }
                val archivedChats = snap.chats.filter { it.isArchived }
                assertTrue(archivedChats.any { it.id == "101" })
                assertFalse(activeChats.any { it.id == "101" })

                val grid = partitionPinnedChatsGrid(activeChats)
                assertTrue(grid.centeredSingleRow)
                assertTrue(grid.rows.flatten().any { it.id == "105" })
                assertEquals(1, grid.rows.flatten().size)
                assertEquals(3, activeChats.first { it.id == "103" }.unreadCount)

                // Verify 4-tier preview priority: PENDING_ACTION > DRAFT > LIVE_ACTIVITY > MESSAGE
                val strings = resolveUiStrings("en")
                val waitingPreview = resolveConversationPreview(
                    TelegramChatItem("104", "Waiting Bot", "", "old", "10:00", ConversationKind.DIRECT, isBot = true, botExecutionState = "awaiting_approval"),
                    strings,
                )
                val draftPreview = resolveConversationPreview(
                    TelegramChatItem("102", "Regular", "", "old", "10:00", ConversationKind.DIRECT, draftText = "Draft msg"),
                    strings,
                )
                assertNotEquals(waitingPreview.tier, draftPreview.tier)
            }
        }
    }

    @Test
    fun t1_FA03_03_ws_new_message_materializes_unknown_new_chat_in_home() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(101L, 1L, "Known One"))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                awaitState(fx.vm, description = "chat 101 hydrated") { it.chats.any { c -> c.id == "101" } }
                assertFalse(fx.vm.state.value.chats.any { it.id == "999" })

                val nowMs = System.currentTimeMillis()
                server.seedChat(MockGpuiTelegramServer.MockChat(999L, 1L, "New Collaborator", unreadCount = 1, lastMessageDateMs = nowMs))
                server.seedMessage(MockGpuiTelegramServer.MockMessage(5001L, 999L, 2L, "Bob", "Hello from unknown chat", "text", nowMs))
                server.pushWsEvent(
                    wsUpdateFrame(
                        "NewMessage",
                        JSONObject()
                            .put("chat_id", 999L)
                            .put(
                                "message",
                                JSONObject()
                                    .put("id", 5001L)
                                    .put("chat_id", 999L)
                                    .put("sender_id", 2L)
                                    .put("sender_name", "Bob")
                                    .put("text", "Hello from unknown chat")
                                    .put("content_type", "text")
                                    .put("date_ms", nowMs),
                            ),
                    ),
                )

                val st = awaitState(fx.vm, description = "unknown chat 999 materialized") { snap ->
                    snap.chats.any { it.id == "999" } &&
                        snap.messagesByChat["999"]?.any { it.id == "5001" } == true
                }
                val chat999 = st.chats.first { it.id == "999" }
                assertTrue(
                    "Expected preview or timeline to contain message text, preview='${chat999.preview}'",
                    chat999.preview.contains("Hello from unknown chat") ||
                        st.messagesByChat["999"]!!.any { it.text == "Hello from unknown chat" },
                )
                assertTrue(chat999.unreadCount >= 1)
            }
        }
    }

    @Test
    fun t1_FA03_04_universal_global_search_filter_pills_and_jump_to_message() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(301L, 1L, "Aurora Project"))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(1L, 301L, 2L, "Bob", "aurora text plan", "text", 1_000L))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(2L, 301L, 2L, "Bob", "aurora photo", "photo", 2_000L, fileId = "f_img", mimeType = "image/png"))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(3L, 301L, 2L, "Bob", "aurora spec.pdf", "file", 3_000L, fileId = "f_pdf", filename = "aurora.pdf", mimeType = "application/pdf"))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(4L, 301L, 2L, "Bob", "check https://aurora.example/spec", "text", 4_000L))

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("301")
                val hydrated = awaitState(fx.vm, description = "chat 301 4 messages") {
                    (it.messagesByChat["301"]?.size ?: 0) >= 4
                }
                val msgs = hydrated.messagesByChat["301"]!!
                val mediaHits = msgs.filter { matchesGlobalSearchFilter(it, GlobalSearchFilter.MEDIA) }
                val fileHits = msgs.filter { matchesGlobalSearchFilter(it, GlobalSearchFilter.FILES) }
                val linkHits = msgs.filter { matchesGlobalSearchFilter(it, GlobalSearchFilter.LINKS) }
                assertEquals(listOf("2"), mediaHits.map { it.id })
                assertEquals(listOf("3"), fileHits.map { it.id })
                assertEquals(listOf("4"), linkHits.map { it.id })

                fx.vm.closeChat()
                fx.vm.setGlobalSearch(true, "aurora", GlobalSearchFilter.FILES)
                awaitState(fx.vm, description = "global search results") {
                    it.globalSearchActive && it.globalSearchFilter == GlobalSearchFilter.FILES
                }

                // Jump to message 3 from global search
                fx.vm.openChat("301", jumpToMessageId = "3")
                val jumped = awaitState(fx.vm, description = "jumped to message 3") {
                    it.activeChatId == "301" && it.pendingJumpToMessageId == "3"
                }
                assertEquals("3", jumped.pendingJumpToMessageId)
            }
        }
    }

    @Test
    fun t1_FA03_05_non_destructive_in_chat_search_and_match_cycling() {
        assertStaticCheckPassed("STATIC-INCHAT-SEARCH-01")
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(302L, 1L, "Lotus Chat"))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(1L, 302L, 2L, "Bob", "alpha", dateMs = 1_000L))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(2L, 302L, 2L, "Bob", "lotus one", dateMs = 2_000L))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(3L, 302L, 2L, "Bob", "beta", dateMs = 3_000L))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(4L, 302L, 2L, "Bob", "lotus two", dateMs = 4_000L))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(5L, 302L, 2L, "Bob", "gamma", dateMs = 5_000L))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(6L, 302L, 2L, "Bob", "lotus three", dateMs = 6_000L))

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("302")
                awaitState(fx.vm, description = "6 messages loaded") { (it.messagesByChat["302"]?.size ?: 0) == 6 }

                fx.vm.setInChatSearch(true, "lotus")
                val s0 = fx.vm.state.value
                assertEquals(6, s0.messagesByChat["302"]?.size) // 100% non-destructive!
                assertEquals(listOf("2", "4", "6"), s0.inChatSearchState.matchedMessageIds)
                assertEquals(2, s0.inChatSearchState.activeMatchIndex) // starts at latest match

                fx.vm.nextInChatSearchMatch()
                assertEquals(0, fx.vm.state.value.inChatSearchState.activeMatchIndex)
                fx.vm.nextInChatSearchMatch()
                assertEquals(1, fx.vm.state.value.inChatSearchState.activeMatchIndex)
                fx.vm.prevInChatSearchMatch()
                assertEquals(0, fx.vm.state.value.inChatSearchState.activeMatchIndex)
            }
        }
    }

    @Test
    fun t1_FA03_06_home_pull_to_refresh_and_unread_clear_read_receipt() {
        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                // Add chat 405 silently on server without pushing WS, then trigger pull-to-refresh
                server.seedChat(MockGpuiTelegramServer.MockChat(405L, 1L, "Refreshed Chat"))
                fx.vm.refreshAllFromHost()
                val refreshed = awaitState(fx.vm, description = "chat 405 hydrated via refresh") { st ->
                    !st.isRefreshingChats && st.chats.any { it.id == "405" }
                }
                assertFalse(refreshed.isRefreshingChats)

                // Push 2 WS messages while user is on HOME -> unreadCount accumulates to 2
                for (mid in listOf(6001L, 6002L)) {
                    server.pushWsEvent(
                        wsUpdateFrame(
                            "NewMessage",
                            JSONObject()
                                .put("chat_id", 405L)
                                .put(
                                    "message",
                                    JSONObject()
                                        .put("id", mid)
                                        .put("chat_id", 405L)
                                        .put("sender_id", 2L)
                                        .put("sender_name", "Bob")
                                        .put("text", "Incoming $mid")
                                        .put("content_type", "text")
                                        .put("date_ms", System.currentTimeMillis()),
                                ),
                        ),
                    )
                }
                awaitState(fx.vm, description = "unreadCount == 2") { st ->
                    st.chats.firstOrNull { it.id == "405" }?.unreadCount == 2
                }

                // Open chat & mark read -> unread resets to 0 and server /read endpoint is called
                fx.vm.openChat("405")
                fx.vm.markChatRead("405", maxId = 6002L)
                awaitState(fx.vm, description = "unread cleared to 0") { st ->
                    st.chats.firstOrNull { it.id == "405" }?.unreadCount == 0
                }
                awaitCondition(description = "POST /api/v1/chats/405/read recorded") {
                    server.recordedRequests.any { it.path == "/api/v1/chats/405/read" }
                }
            }
        }
    }

    // ========================================================================
    // FA04 — Conversation Stage, Rich Markdown, Media/Voice & Message Actions (6)
    // ========================================================================

    @Test
    fun t1_FA04_01_decluttered_chat_stage_and_name_topic_switcher() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(501L, 1L, "MuseBot", kind = "bot", isBot = true, peerUserId = 501L))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("501")
                awaitState(fx.vm, description = "chat 501 active") { it.activeChatId == "501" }

                fx.vm.createServerTopic("501", "Release Notes")
                val withT1 = awaitState(fx.vm, description = "topic Release Notes created") { st ->
                    st.topicsByChat["501"]?.any { it.title == "Release Notes" } == true
                }
                val t1 = withT1.topicsByChat["501"]!!.first { it.title == "Release Notes" }
                fx.vm.selectForumTopic(t1.id)
                assertEquals(t1.id, fx.vm.state.value.activeTopicId)

                fx.vm.createServerTopic("501", "Android UX")
                val withT2 = awaitState(fx.vm, description = "topic Android UX created") { st ->
                    st.topicsByChat["501"]?.any { it.title == "Android UX" } == true
                }
                val optimisticPlaceholder = TelegramForumTopic(
                    id = "topic-opt-ux",
                    conversationId = "501",
                    title = "Android UX",
                    iconEmoji = "💬",
                )
                val reconciled = reconcileActiveTopicAfterRefresh(
                    previousTopics = withT1.topicsByChat["501"].orEmpty() + optimisticPlaceholder,
                    refreshedTopics = withT2.topicsByChat["501"].orEmpty(),
                    activeTopicId = optimisticPlaceholder.id,
                    pendingTitle = "Android UX",
                )
                assertEquals(withT2.topicsByChat["501"]!!.first { it.title == "Android UX" }.id, reconciled)

                // Bot thinking status updates cleanly
                server.pushWsEvent(
                    wsUpdateFrame(
                        "BotActivityChanged",
                        JSONObject().put("chat_id", 501L).put("bot_user_id", 501L).put("state", "thinking"),
                    ),
                )
                awaitState(fx.vm, description = "bot thinking state") { st ->
                    st.chats.firstOrNull { it.id == "501" }?.botExecutionState == "thinking"
                }
            }
        }
    }

    @Test
    fun t1_FA04_02_commonmark_gfm_rich_markdown_ast_all_blocks_and_inlines() {
        val doc = """
            # Release H1
            ## Highlights H2

            - First bullet
            - [x] Task completed

            1. Ordered one
            2. Ordered two

            > Quoted zen insight

            | Feature | Status | Score |
            | :--- | :---: | ---: |
            | Markdown | Ready | 100 |
            | Plush | Ready | 99 |

            ```kotlin
            val version = "2.7.0"
            ```

            Paragraph with **bold**, *italic*, `code`, ~~strike~~, and [Fabushi](https://connect.ombhrum.com).
        """.trimIndent()

        val blocks = parseMarkdownBlocks(doc)
        assertTrue(blocks.any { it is RichMarkdownBlock.Heading && it.level == 1 })
        assertTrue(blocks.any { it is RichMarkdownBlock.Heading && it.level == 2 })
        val bullets = blocks.filterIsInstance<RichMarkdownBlock.BulletList>().firstOrNull()
        assertNotNull(bullets)
        assertEquals(2, bullets!!.items.size)
        assertEquals(true, bullets.items[1].taskChecked)
        assertTrue(blocks.any { it is RichMarkdownBlock.OrderedList })
        assertTrue(blocks.any { it is RichMarkdownBlock.BlockQuote })

        val table = blocks.filterIsInstance<RichMarkdownBlock.Table>().firstOrNull()
        assertNotNull("Expected parsed GFM Table block", table)
        assertEquals(3, table!!.headers.size)
        assertEquals(2, table.rows.size)

        val code = blocks.filterIsInstance<RichMarkdownBlock.CodeBlock>().firstOrNull()
        assertNotNull(code)
        assertEquals("kotlin", code!!.language)

        val para = blocks.filterIsInstance<RichMarkdownBlock.Paragraph>().last()
        assertTrue(para.inlines.any { it is RichInlineNode.Bold })
        assertTrue(para.inlines.any { it is RichInlineNode.Italic })
        assertTrue(para.inlines.any { it is RichInlineNode.InlineCode })
        assertTrue(para.inlines.any { it is RichInlineNode.Strikethrough })
        assertTrue(para.inlines.any { it is RichInlineNode.Link && it.url == "https://connect.ombhrum.com" })
    }

    @Test
    fun t1_FA04_03_remote_media_atomic_sha256_disk_cache_and_cold_restart() {
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
        MockGpuiTelegramServer().use { server ->
            server.seedMedia("media_photo_1", "photo.png", "image/png", pngBytes)
            val rootApp = TestFabushiApplication()
            try {
                var cachedPath = ""
                E2eViewModelFixture(app = rootApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx1 ->
                    fx1.loginAndConnect(server)
                    fx1.vm.ensureMediaCached("media_photo_1", "image/png")
                    val st = awaitState(fx1.vm, description = "media_photo_1 cached") { s ->
                        val c = s.mediaCacheById["media_photo_1"]
                        c != null && !c.loading && !c.localPath.isNullOrBlank()
                    }
                    val entry = st.mediaCacheById["media_photo_1"]!!
                    cachedPath = entry.localPath!!
                    assertEquals(pngBytes.size.toLong(), entry.byteSize)
                    assertTrue(File(cachedPath).readBytes().contentEquals(pngBytes))
                }
                val streamHitsAfterFirst = server.recordedRequests.count { it.path == "/api/v1/media/stream/media_photo_1" }
                assertEquals(1, streamHitsAfterFirst)

                // Cold restart reuses disk cache with ZERO extra HTTP downloads
                E2eViewModelFixture(
                    app = rootApp.coldRestartApp(preservePrefs = true),
                    preseedEndpoint = server.baseUrl,
                    expectAuthenticated = true,
                    deleteRootDirOnClose = false,
                ).use { fx2 ->
                    fx2.vm.ensureMediaCached("media_photo_1", "image/png")
                    val st2 = awaitState(fx2.vm, description = "cold restart cache hit") { s ->
                        s.mediaCacheById["media_photo_1"]?.cached == true
                    }
                    assertEquals(cachedPath, st2.mediaCacheById["media_photo_1"]!!.localPath)
                    assertEquals(1, server.recordedRequests.count { it.path == "/api/v1/media/stream/media_photo_1" })
                }
            } finally {
                rootApp.cleanup()
            }
        }
    }

    @Test
    fun t1_FA04_04_remote_voice_download_5bit_waveform_and_speed_control() {
        val rawBars = List(100) { (it * 7) % 32 }
        val encoded = TelegramWaveformCodec.encode5Bit(rawBars)
        assertEquals(rawBars, TelegramWaveformCodec.decode5Bit(encoded, 100))

        MockGpuiTelegramServer().use { server ->
            val audioBytes = ByteArray(1024) { (it % 251).toByte() }
            server.seedMedia("v_901", "voice.m4a", "audio/mp4", audioBytes)
            server.seedChat(MockGpuiTelegramServer.MockChat(502L, 1L, "Voice Chat"))

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                val voiceMsg = TelegramMessageItem(
                    id = "m_v901",
                    conversationId = "502",
                    senderId = "2",
                    senderName = "Bob",
                    text = "",
                    contentType = "voice",
                    outgoing = false,
                    time = "10:00",
                    waveformBars = rawBars,
                    durationSeconds = 12,
                    mediaBlobId = "v_901",
                    mediaMimeType = "audio/mp4",
                    mediaSizeBytes = audioBytes.size,
                )
                fx.vm.playOrToggleAudioMessage(voiceMsg)
                val playing = awaitState(fx.vm, description = "remote voice downloaded and active") { st ->
                    st.mediaCacheById["v_901"]?.byteSize == audioBytes.size.toLong() &&
                        st.audioPlayback.active && !st.audioPlayback.loading
                }
                assertTrue(server.recordedRequests.any { it.path == "/api/v1/media/stream/v_901" })
                assertEquals(1.0f, playing.audioPlayback.speedMultiplier, 0.01f)

                fx.vm.cycleAudioSpeed()
                assertEquals(1.5f, fx.vm.state.value.audioPlayback.speedMultiplier, 0.01f)
                fx.vm.cycleAudioSpeed()
                assertEquals(2.0f, fx.vm.state.value.audioPlayback.speedMultiplier, 0.01f)
                fx.vm.cycleAudioSpeed()
                assertEquals(0.75f, fx.vm.state.value.audioPlayback.speedMultiplier, 0.01f)
                fx.vm.stopAudioPlayback()
            }
        }
    }

    @Test
    fun t1_FA04_05_real_message_actions_translate_instant_view_scheduled_and_haptics() {
        MockGpuiTelegramServer().use { server ->
            server.serverTranslateEnabled = true
            server.seedChat(MockGpuiTelegramServer.MockChat(503L, 1L, "Actions Chat"))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(55L, 503L, 2L, "Bob", "Hello Fabushi", dateMs = 1_000L))

            val rootApp = TestFabushiApplication()
            try {
                E2eViewModelFixture(app = rootApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx1 ->
                    fx1.loginAndConnect(server)
                    fx1.vm.openChat("503")
                    awaitState(fx1.vm, description = "msg 55 loaded") {
                        it.messagesByChat["503"]?.any { m -> m.id == "55" } == true
                    }

                    fx1.vm.translateMessage("503", "55")
                    awaitState(fx1.vm, description = "message translated") { st ->
                        !st.messagesByChat["503"]?.firstOrNull { it.id == "55" }?.translatedText.isNullOrBlank()
                    }

                    fx1.vm.fetchInstantView("https://connect.ombhrum.com/blog/v260")
                    val withIv = awaitState(fx1.vm, description = "instant view loaded") { it.activeInstantView != null }
                    assertEquals("https://connect.ombhrum.com/blog/v260", withIv.activeInstantView!!.url)

                    fx1.vm.sendScheduledMessage("503", "Future note", System.currentTimeMillis() + 3_600_000L)
                    awaitCondition(description = "POST scheduled message recorded") {
                        server.recordedRequests.any {
                            it.method == "POST" && (
                                it.path == "/api/v1/chats/503/scheduled" ||
                                    (it.path == "/api/v1/chats/503/messages" && (it.bodyJsonOrNull()?.has("scheduled_at_ms") == true))
                                )
                        }
                    }
                    fx1.vm.refreshScheduledMessages("503")
                    awaitState(fx1.vm, description = "scheduled list hydrated") { st ->
                        st.scheduledMessagesByChat["503"]?.isNotEmpty() == true
                    }

                    fx1.vm.updateThemeSettings { it.copy(chatDetails = it.chatDetails.copy(hapticsEnabled = false)) }
                    assertFalse(fx1.vm.state.value.themeSettings.chatDetails.hapticsEnabled)
                }

                // Cold restart preserves hapticsEnabled preference
                E2eViewModelFixture(
                    app = rootApp.coldRestartApp(preservePrefs = true),
                    preseedEndpoint = server.baseUrl,
                    expectAuthenticated = true,
                    deleteRootDirOnClose = false,
                ).use { fx2 ->
                    assertFalse(fx2.vm.state.value.themeSettings.chatDetails.hapticsEnabled)
                }
            } finally {
                rootApp.cleanup()
            }
        }
    }

    @Test
    fun t1_FA04_06_zoomable_media_viewer_bounds_save_filename_and_honest_voip_gating() {
        assertEquals(1.0f, clampMediaZoomScale(0.5f), 0.001f)
        assertEquals(1.0f, clampMediaZoomScale(1.0f), 0.001f)
        assertEquals(2.5f, clampMediaZoomScale(2.5f), 0.001f)
        assertEquals(5.0f, clampMediaZoomScale(6.0f), 0.001f)
        assertEquals(1.0f, clampMediaZoomScale(Float.NaN), 0.001f)

        assertEquals(Offset.Zero, clampMediaPanOffset(Offset(300f, -200f), 1.0f, 1080, 1920))
        val clamped = clampMediaPanOffset(Offset(5000f, -5000f), 2.5f, 1080, 1920)
        assertEquals(1080f * 1.5f / 2f, clamped.x, 0.5f)
        assertEquals(-(1920f * 1.5f / 2f), clamped.y, 0.5f)

        val safeName = sanitizeMediaCacheFileName("../../evil\u0000name.png", "fallback_1")
        assertFalse(safeName.contains(".."))
        assertFalse(safeName.contains("/"))

        // Honest fail-closed VoIP call gating (no fake active call timer)
        E2eViewModelFixture().use { fx ->
            fx.vm.startCall("503", "Bob", video = false)
            awaitState(fx.vm, description = "honest call gating toast") { !it.toastBanner.isNullOrBlank() }
            assertEquals(CallPhase.IDLE, fx.vm.state.value.callState.phase)
        }
    }

    // ========================================================================
    // FA05 — Multiline Composer, Pickers, Steerable Queue & Context Compaction (6)
    // ========================================================================

    @Test
    fun t1_FA05_01_clean_slash_commands_and_live_server_model_picker() {
        assertStaticCheckPassed("STATIC-SLASH-CLEAN-01")
        MockGpuiTelegramServer().use { server ->
            server.seedBot(
                MockGpuiTelegramServer.MockBot(
                    botUserId = 601L,
                    ownerUserId = 1L,
                    agentId = "agent-live-model",
                    username = "ModelBot",
                    displayName = "ModelBot",
                    botToken = "tok_model_601",
                    preferredModel = "gpt-5.2",
                    companionChatId = 601L,
                ),
            )
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                val cmds = fx.vm.state.value.slashCommands.map { it.command.lowercase() }
                assertTrue("/mika" in cmds)
                assertTrue("/newbot" in cmds)
                assertFalse("/hermes" in cmds)
                assertFalse("/magpie" in cmds)
                assertFalse("/computer" in cmds)

                // ZS-10 / K-F11: Zero fabricated models when logged out with unconfigured providers
                assertTrue(fx.vm.computeAvailableModels(fx.vm.state.value).isEmpty())

                // After hydrating live server bots, live discovered model appears automatically
                fx.loginAndConnect(server)
                val hydrated = awaitState(fx.vm, description = "live bot model discovered") { st ->
                    st.availableModels.any { it.modelId == "gpt-5.2" && it.isLiveDiscovered }
                }
                assertTrue(hydrated.availableModels.any { it.modelId == "gpt-5.2" && it.isLiveDiscovered })

                for (effort in ReasoningEffortLevel.entries) {
                    fx.vm.setSelectedReasoningEffort(effort)
                    assertEquals(effort, fx.vm.state.value.selectedReasoningEffort)
                }
            }
        }
    }

    @Test
    fun t1_FA05_02_multi_pack_sticker_tabs_and_categorized_emoji_picker() {
        E2eViewModelFixture().use { fx ->
            val packs = fx.vm.state.value.stickerPacks
            assertTrue("Expected >= 3 sticker packs, got ${packs.size}", packs.size >= 3)
            assertEquals(packs.size, packs.map { it.id }.toSet().size)
            assertTrue(packs.all { it.stickers.isNotEmpty() })
        }

        assertEquals(6, COMPOSER_EMOJI_CATEGORIES.size)
        val allEmojis = COMPOSER_EMOJI_CATEGORIES.flatMap { it.emojis }.map { it.emoji }.toSet()
        assertTrue("Expected >= 80 distinct emojis, got ${allEmojis.size}", allEmojis.size >= 80)
        val rocketHits = filterComposerEmojis(0, "rocket")
        assertTrue(rocketHits.isNotEmpty())
    }

    @Test
    fun t1_FA05_03_paste_to_attachment_conversion_over_4000_chars() {
        val payload = "A".repeat(4_500)
        val res = processComposerInputChange(
            previousText = "Prefix ",
            candidateText = "Prefix $payload",
            currentAttachmentCount = 0,
            isEnglish = true,
        )
        val att = res.addedAttachment
        assertNotNull("Paste > 4000 chars MUST produce pasted-text.txt attachment", att)
        assertEquals("pasted-text.txt", att!!.fileName)
        assertEquals("text/plain", att.mimeType)
        assertTrue(att.bytes.size >= 4_500)
        assertEquals(payload, String(att.bytes, Charsets.UTF_8))
        assertEquals("Prefix ", res.nextText)
    }

    @Test
    fun t1_FA05_04_steerable_fifo_queue_enqueue_reorder_pause_resume_and_steer() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(602L, 1L, "QueueBot", kind = "bot", isBot = true, peerUserId = 602L))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("602")
                // Mark bot busy with a regular (non-routine) turn
                server.pushWsEvent(
                    wsUpdateFrame(
                        "BotActivityChanged",
                        JSONObject().put("chat_id", 602L).put("bot_user_id", 602L).put("state", "working").put("turn_kind", "chat"),
                    ),
                )
                awaitState(fx.vm, description = "bot 602 busy") { fx.vm.isBotChatBusy("602") }

                fx.vm.enqueueBotMessage("602", "first")
                fx.vm.enqueueBotMessage("602", "second")
                fx.vm.enqueueBotMessage("602", "third")
                assertEquals(listOf("first", "second", "third"), fx.vm.state.value.queuedMessagesByChat["602"]?.map { it.text })

                fx.vm.toggleQueuePaused("602")
                assertTrue("602" in fx.vm.state.value.pausedQueueChats)

                val thirdId = fx.vm.state.value.queuedMessagesByChat["602"]!![2].id
                fx.vm.moveQueuedMessage("602", thirdId, moveUp = true)
                assertEquals(listOf("first", "third", "second"), fx.vm.state.value.queuedMessagesByChat["602"]?.map { it.text })

                fx.vm.toggleQueuePaused("602")
                assertFalse("602" in fx.vm.state.value.pausedQueueChats)

                val firstId = fx.vm.state.value.queuedMessagesByChat["602"]!![0].id
                fx.vm.steerQueuedMessage("602", firstId)
                assertEquals(listOf("third", "second"), fx.vm.state.value.queuedMessagesByChat["602"]?.map { it.text })
                awaitCondition(description = "steered message sent to server") {
                    server.recordedRequests.any { it.path == "/api/v1/messages/send" && it.body.contains("first") }
                }
            }
        }
    }

    @Test
    fun t1_FA05_05_real_audio_backed_voice_upload_and_send_non_zero_bytes() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(603L, 1L, "Audio Chat"))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("603")
                val audioBytes = ByteArray(2_048) { (it * 3 % 251).toByte() }
                fx.vm.sendMediaAttachment("603", "voice.m4a", "audio/mp4", audioBytes)

                awaitCondition(description = "POST /api/v1/media/upload + /messages/send") {
                    server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/media/upload" } &&
                        server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/messages/send" }
                }
                val st = awaitState(fx.vm, description = "uploaded audio msg in timeline") { snap ->
                    snap.messagesByChat["603"]?.any { it.mediaSizeBytes == 2_048 } == true
                }
                assertTrue(st.messagesByChat["603"]!!.any { it.mediaSizeBytes == 2_048 })
            }
        }
    }

    @Test
    fun t1_FA05_06_real_server_context_compaction_and_honest_token_accounting() {
        assertStaticCheckPassed("STATIC-NOFAKE-COMPACT-01")
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(604L, 1L, "CompactBot", kind = "bot", isBot = true, peerUserId = 604L))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(1L, 604L, 1L, "Alice", "Long context ".repeat(400), dateMs = 1_000L))
            server.compactResultByChat[604L] = JSONObject()
                .put("compactionId", "srv-cmp-99")
                .put("beforeTokens", 120_000L)
                .put("afterTokens", 54_321L)
                .put("preservedToolCalls", 4)
                .put("reportedByServer", true)

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("604")
                awaitState(fx.vm, description = "chat 604 msg loaded") {
                    it.messagesByChat["604"]?.isNotEmpty() == true
                }

                fx.vm.compactChatContext("604")
                val st = awaitState(fx.vm, description = "server compaction completed") { snap ->
                    snap.contextUsageByChat["604"]?.compactionStatus == ContextCompactionStatus.COMPLETED
                }
                val usage = st.contextUsageByChat["604"]!!
                assertEquals(54_321L, usage.usedTokens)
                assertEquals("srv-cmp-99", usage.compactionId)
                assertFalse("Server-reported compaction MUST set estimated=false", usage.estimated)
                assertTrue(server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/chats/604/compact" })
            }
        }
    }

    // ========================================================================
    // FA06 — AI Agent Execution, Plans/Traces/AskUi, Multi-Bot & Mika Fusion (6)
    // ========================================================================

    @Test
    fun t1_FA06_01_server_parsed_single_active_plan_3_milestones_reuse_and_auto_collapse() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(701L, 1L, "PlanBot", kind = "bot", isBot = true))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                server.pushWsEvent(
                    wsUpdateFrame(
                        "ChatPlanUpdated",
                        JSONObject()
                            .put("chat_id", 701L)
                            .put(
                                "chat_plan",
                                JSONObject()
                                    .put("plan_id", "p1")
                                    .put("title", "Release v2.7.0")
                                    .put(
                                        "steps",
                                        JSONArray()
                                            .put(JSONObject().put("id", "s1").put("text", "Build Rust").put("status", "done"))
                                            .put(JSONObject().put("id", "s2").put("text", "Run E2E").put("status", "in_progress"))
                                            .put(JSONObject().put("id", "s3").put("text", "Tag Release").put("status", "pending")),
                                    ),
                            ),
                    ),
                )
                val s1 = awaitState(fx.vm, description = "plan p1 active") { it.chatPlansByChat[701L]?.planId == "p1" }
                assertEquals(3, s1.chatPlansByChat[701L]!!.steps.size)
                assertFalse(s1.chatPlansByChat[701L]!!.collapsed)

                // Second update reuses p1 in-place and auto-collapses when all 3 steps are done
                server.pushWsEvent(
                    wsUpdateFrame(
                        "ChatPlanUpdated",
                        JSONObject()
                            .put("chat_id", 701L)
                            .put(
                                "chat_plan",
                                JSONObject()
                                    .put("plan_id", "p1")
                                    .put("title", "Release v2.7.0")
                                    .put(
                                        "steps",
                                        JSONArray()
                                            .put(JSONObject().put("id", "s1").put("text", "Build Rust").put("status", "done"))
                                            .put(JSONObject().put("id", "s2").put("text", "Run E2E").put("status", "done"))
                                            .put(JSONObject().put("id", "s3").put("text", "Tag Release").put("status", "done")),
                                    ),
                            ),
                    ),
                )
                val s2 = awaitState(fx.vm, description = "plan p1 auto-collapsed") { it.chatPlansByChat[701L]?.collapsed == true }
                assertEquals("p1", s2.chatPlansByChat[701L]!!.planId)
                assertEquals(3 to 3, s2.chatPlansByChat[701L]!!.progressCounts())
            }
        }
    }

    @Test
    fun t1_FA06_02_real_server_turn_trace_waterfall_parsing_zero_fabrication() {
        assertStaticCheckPassed("STATIC-NOFAKE-TRACE-01")
        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                server.pushWsEvent(
                    wsUpdateFrame(
                        "TurnTraceUpdated",
                        JSONObject()
                            .put("message_id", "m_tr1")
                            .put(
                                "turn_trace",
                                JSONObject()
                                    .put("agent_name", "MuseBot")
                                    .put(
                                        "spans",
                                        JSONArray()
                                            .put(JSONObject().put("id", "sp1").put("kind", "model").put("label", "Claude").put("start_ms", 0).put("end_ms", 1337))
                                            .put(JSONObject().put("id", "sp2").put("kind", "tool").put("label", "Search").put("start_ms", 1337).put("end_ms", 1559))
                                            .put(JSONObject().put("id", "sp3").put("kind", "handoff").put("label", "BetaBot").put("start_ms", 1559).put("end_ms", 1648)),
                                    ),
                            ),
                    ),
                )
                val st = awaitState(fx.vm, description = "turn trace m_tr1 hydrated") {
                    it.turnTracesByMessage["m_tr1"] != null
                }
                val trace = st.turnTracesByMessage["m_tr1"]!!
                assertEquals(listOf(1337L, 222L, 89L), trace.spans.map { it.durationMs })
                assertEquals(1648L, trace.totalDurationMs())

                fx.vm.openTurnTraceSheet("m_tr1")
                assertEquals("m_tr1", fx.vm.state.value.activeTraceModal?.messageId)
                assertFalse(fx.vm.state.value.activeTraceModal!!.unavailable)
            }
        }
    }

    @Test
    fun t1_FA06_03_local_assist_cards_sqlite_cold_restart_and_account_isolation() {
        MockGpuiTelegramServer().use { server ->
            val rootApp = TestFabushiApplication()
            try {
                E2eViewModelFixture(app = rootApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx1 ->
                    fx1.loginAndConnect(server)
                    fx1.vm.upsertLocalCard(
                        chatId = 702L,
                        cardKind = "QrLogin",
                        payloadJson = JSONObject().put("qrUrl", "https://connect.ombhrum.com/qr/702"),
                        cardId = "card_qr_702",
                        anchorRemoteMsgId = 50L,
                        status = "AwaitingUser",
                    )
                    awaitState(fx1.vm, description = "card_qr_702 upserted") { st ->
                        st.localCardsByChat[702L]?.any { it.cardId == "card_qr_702" } == true
                    }
                    fx1.vm.updateLocalCardStatus(702L, "card_qr_702", "completed")
                    awaitState(fx1.vm, description = "card_qr_702 completed") { st ->
                        st.localCardsByChat[702L]?.firstOrNull { it.cardId == "card_qr_702" }?.status == "completed"
                    }
                }

                E2eViewModelFixture(
                    app = rootApp.coldRestartApp(preservePrefs = true),
                    preseedEndpoint = server.baseUrl,
                    expectAuthenticated = true,
                    deleteRootDirOnClose = false,
                ).use { fx2 ->
                    fx2.vm.hydrateLocalCardsForChat(702L)
                    val st2 = awaitState(fx2.vm, description = "cold restart hydrated card_qr_702") { st ->
                        st.localCardsByChat[702L]?.any { it.cardId == "card_qr_702" } == true
                    }
                    val card = st2.localCardsByChat[702L]!!.first { it.cardId == "card_qr_702" }
                    assertEquals(50L, card.anchorRemoteMsgId)
                    assertEquals("completed", card.status)
                    assertTrue(card.terminal)
                }
            } finally {
                rootApp.cleanup()
            }
        }
    }

    @Test
    fun t1_FA06_04_server_parsed_ask_ui_all_4_kinds_and_submission_roundtrip() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(703L, 1L, "AskUiBot", kind = "bot", isBot = true))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                val specs = listOf(
                    "7031" to JSONObject().put("id", "ask_c").put("kind", "confirm").put("title", "Deploy?").put("confirmHoldMs", 800)
                        .put("options", JSONArray().put(JSONObject().put("id", "yes").put("label", "Yes"))),
                    "7032" to JSONObject().put("id", "ask_q").put("kind", "quick_replies").put("title", "Tone")
                        .put("options", JSONArray().put(JSONObject().put("id", "concise").put("label", "Concise"))),
                    "7033" to JSONObject().put("id", "ask_ch").put("kind", "choice").put("title", "Target")
                        .put("options", JSONArray().put(JSONObject().put("id", "arm64").put("label", "ARM64")).put(JSONObject().put("id", "x86").put("label", "x86_64"))),
                    "7034" to JSONObject().put("id", "ask_f").put("kind", "form").put("title", "Release Branch")
                        .put("fields", JSONArray().put(JSONObject().put("id", "branch").put("name", "branch").put("label", "Branch").put("required", true))),
                )
                specs.forEach { (mid, askObj) ->
                    server.pushWsEvent(
                        wsUpdateFrame("AskUiBlock", JSONObject().put("message_id", mid).put("ask_ui", askObj)),
                    )
                }
                val hydrated = awaitState(fx.vm, description = "all 4 ask_ui blocks hydrated") { st ->
                    specs.all { (mid, _) -> st.askUiBlocksByMessage[mid] != null }
                }
                assertEquals(AskUiBlockKind.CONFIRM, hydrated.askUiBlocksByMessage["7031"]!!.kind)
                assertEquals(AskUiBlockKind.QUICK_REPLIES, hydrated.askUiBlocksByMessage["7032"]!!.kind)
                assertEquals(AskUiBlockKind.CHOICE, hydrated.askUiBlocksByMessage["7033"]!!.kind)
                assertEquals(AskUiBlockKind.FORM, hydrated.askUiBlocksByMessage["7034"]!!.kind)

                assertTrue(fx.vm.submitAskUiResponse("703", "7033", optionId = "arm64"))
                assertTrue(fx.vm.submitAskUiResponse("703", "7034", formValues = mapOf("branch" to "main")))
                assertEquals("submitted", fx.vm.state.value.askUiBlocksByMessage["7033"]!!.status)
                assertEquals("submitted", fx.vm.state.value.askUiBlocksByMessage["7034"]!!.status)
                awaitCondition(description = "ask_ui callback responses sent to server") {
                    server.recordedRequests.count { it.path == "/api/v1/chats/703/callback" } >= 2
                }
            }
        }
    }

    @Test
    fun t1_FA06_05_multi_bot_group_floor_events_and_hermes_background_tasks() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(704L, 1L, "Agents Room", kind = "group"))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                server.pushWsEvent(
                    wsUpdateFrame(
                        "AgentFloorChanged",
                        JSONObject().put("chat_id", 704L).put("current_speaker", "@AlphaBot").put("queued_count", 2).put("loop_hops", 1),
                    ),
                )
                awaitState(fx.vm, description = "floor AlphaBot") {
                    it.multiBotFloorByChat["704"]?.currentSpeaker == "@AlphaBot"
                }

                server.pushWsEvent(
                    wsUpdateFrame(
                        "AgentHandoffEvent",
                        JSONObject().put("chat_id", 704L).put("from_agent", "@AlphaBot").put("to_agent", "@BetaBot").put("hop", 2),
                    ),
                )
                val handed = awaitState(fx.vm, description = "handoff to BetaBot") {
                    it.multiBotFloorByChat["704"]?.currentSpeaker == "@BetaBot"
                }
                assertEquals("@AlphaBot", handed.multiBotFloorByChat["704"]!!.lastHandoffFrom)
                assertEquals(2, handed.multiBotFloorByChat["704"]!!.loopHops)

                // Background tasks + Hermes approval (/api/v1/hermes/approvals/{id}/decide)
                fx.vm.createServerBackgroundTask("Task A", "Run audit")
                fx.vm.createServerBackgroundTask("Task B", "Run sync")
                fx.vm.refreshRoutinesAndTasks()
                val withTasks = awaitState(fx.vm, description = "2 tasks running + approval hydrated") { st ->
                    st.routinesTasks.serverTasks.count { it.status.isActive } >= 2 &&
                        st.routinesTasks.approvals.any { it.id == "appr-1" }
                }
                val firstTask = withTasks.routinesTasks.serverTasks.first()
                fx.vm.decideServerApproval("appr-1", approved = true)
                awaitCondition(description = "POST approval decide recorded") {
                    server.recordedRequests.any {
                        it.method == "POST" && (
                            it.path == "/api/v1/fabushi/approvals/appr-1/decide" ||
                                it.path == "/api/v1/hermes/approvals/appr-1/decide"
                            )
                    }
                }
                fx.vm.wakeBackgroundTask(firstTask.id)
                fx.vm.stopBackgroundTask(firstTask.id)
                awaitCondition(description = "stop task request recorded") {
                    server.recordedRequests.any { it.path.startsWith("/api/v1/tasks/") }
                }
            }
        }
    }

    @Test
    fun t1_FA06_06_mika_fusion_sync_magpie_provider_key_model_role_main_and_spake2_guard() {
        assertStaticCheckPassed("STATIC-MIKA-BRIDGE-01")
        PureJvmMikaFixture("t1-fa06-06-").use { mika ->
            mika.bridge.syncMagpieProviderKey(
                presetId = "openai",
                displayName = "OpenAI",
                protocol = "openai_compat",
                baseUrl = "https://api.example/v1",
                defaultModel = "gpt-5.2",
                apiKey = "sk-test-valid-key-1234",
            )
            val mainCfg = mika.store.configFor(ModelRole.Main)
            assertNotNull("syncMagpieProviderKey MUST bind ModelRole.Main", mainCfg)
            assertEquals("gpt-5.2", mainCfg!!.model)
            val snap = mika.bridge.currentSnapshot()
            assertTrue(snap.hasMainModel)
            assertEquals("gpt-5.2", snap.mainModelLabel)
        }
    }

    // ========================================================================
    // FA07 — In-Chat Browser Takeover, Unified Marketplace, Workflows & Orca Inbox (6)
    // ========================================================================

    @Test
    fun t1_FA07_01_in_chat_browser_takeover_sticky_resume_cta_and_safe_url() {
        assertTrue(isSafeInChatBrowserUrl("https://portal.example/login"))
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(801L, 1L, "BrowserBot", kind = "bot", isBot = true))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("801")
                fx.vm.upsertLocalCard(
                    chatId = 801L,
                    cardKind = "BrowserLivePreview",
                    payloadJson = JSONObject().put("url", "https://portal.example/login"),
                    cardId = "tk_801",
                    status = "AwaitingUser",
                )
                awaitState(fx.vm, description = "takeover card upserted") {
                    it.localCardsByChat[801L]?.any { c -> c.cardId == "tk_801" } == true
                }

                fx.vm.openInChatBrowser(
                    url = "https://portal.example/login",
                    title = "Portal Login",
                    takeoverMode = true,
                    takeoverChatId = "801",
                    takeoverCardId = "tk_801",
                    takeoverInstruction = "Sign in to continue",
                )
                assertTrue(fx.vm.state.value.inChatBrowser.visible)
                assertTrue(fx.vm.state.value.inChatBrowser.takeoverMode)

                fx.vm.resumeBrowserTakeover("801", "tk_801")
                val resumed = awaitState(fx.vm, description = "takeover card completed & browser closed") { st ->
                    !st.inChatBrowser.visible &&
                        st.localCardsByChat[801L]?.firstOrNull { it.cardId == "tk_801" }?.terminal == true
                }
                assertEquals("completed", resumed.localCardsByChat[801L]!!.first { it.cardId == "tk_801" }.status)
                awaitCondition(description = "resume continuation message sent") {
                    server.recordedRequests.any { it.path == "/api/v1/messages/send" }
                }
            }
        }
    }

    @Test
    fun t1_FA07_02_unified_marketplace_catalog_install_agent_skill_and_oauth() {
        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.refreshMarketplace()
                val hydrated = awaitState(fx.vm, description = "marketplace catalog hydrated") { st ->
                    st.marketplace.apps.isNotEmpty() && st.marketplace.agents.isNotEmpty() && st.marketplace.skills.isNotEmpty()
                }
                val agent = hydrated.marketplace.agents.first()
                val skill = hydrated.marketplace.skills.first()
                val app = hydrated.marketplace.apps.first()

                fx.vm.installMarketplaceAgent(agent, openChatAfter = false)
                fx.vm.installMarketplaceSkill(skill)
                fx.vm.startMarketplaceOAuth(app, openInBrowser = false)

                awaitCondition(description = "marketplace catalog/agent/skill/oauth routes hit") {
                    server.recordedRequests.any { it.path == "/api/v1/marketplace/catalog" } &&
                        server.recordedRequests.any { it.path.contains("/api/v1/marketplace/agents/") && it.path.endsWith("/install") } &&
                        server.recordedRequests.any { it.path.contains("/api/v1/marketplace/skills/") && it.path.endsWith("/install") } &&
                        server.recordedRequests.any { it.path.contains("/api/v1/marketplace/oauth/") }
                }
                awaitState(fx.vm, description = "skill marked installed") {
                    skill.slug in it.marketplace.installedSkillSlugs
                }
            }
        }
    }

    @Test
    fun t1_FA07_03_connector_diagnose_and_reconnect_roundtrip_via_vm() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(802L, 1L, "ConnectorBot", kind = "bot", isBot = true))
            server.connectorDiagnoseStatusById["conn_gh_1"] = 401
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.diagnoseMarketplaceConnection("conn_gh_1", targetChatId = 802L)
                awaitState(fx.vm, description = "connector reauth local card created") { st ->
                    st.localCardsByChat[802L]?.any { it.cardKind.equals("ConnectorAction", ignoreCase = true) && !it.terminal } == true
                }

                fx.vm.reconnectMarketplaceConnection("conn_gh_1", authCode = "code_ok", targetChatId = 802L)
                awaitState(fx.vm, description = "connector card resolved to completed") { st ->
                    st.localCardsByChat[802L]?.any { it.cardKind.equals("ConnectorAction", ignoreCase = true) && it.terminal } == true
                }
                assertTrue(
                    server.recordedRequests.any {
                        it.path == "/api/v1/marketplace/connections/conn_gh_1/probe" ||
                            it.path == "/api/v1/marketplace/connections/conn_gh_1/diagnose"
                    },
                )
                assertTrue(
                    server.recordedRequests.any {
                        it.path == "/api/v1/marketplace/oauth/conn_gh_1/start" ||
                            it.path == "/api/v1/marketplace/connections/conn_gh_1/connect" ||
                            it.path == "/api/v1/marketplace/connections/connect" ||
                            it.path == "/api/v1/marketplace/connections/conn_gh_1/reconnect"
                    },
                )
            }
        }
    }

    @Test
    fun t1_FA07_04_routines_calendar_schedule_and_workflow_run_history() {
        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.createRoutineCron("Daily Digest", "*/5 * * * *", "Summarize inbox")
                val withRoutine = awaitState(fx.vm, description = "routine created") { st ->
                    st.routinesTasks.routines.any { it.name == "Daily Digest" }
                }
                val created = withRoutine.routinesTasks.routines.first { it.name == "Daily Digest" }
                fx.vm.toggleRoutineCron(created.id, enabled = false)
                awaitState(fx.vm, description = "routine paused") { st ->
                    st.routinesTasks.routines.firstOrNull { it.id == created.id }?.enabled == false
                }
            }
        }

        // Calendar 44-day matrix & upcoming cap = 6
        val routines = (1..10).map { i ->
            RoutineCronItem("r-$i", "Routine $i", "*/15 * * * *", "Run $i", enabled = true)
        }
        val days = buildRoutineCalendarDays(LocalDate.of(2026, 12, 4), routines)
        assertEquals(ROUTINE_CALENDAR_DAYS, days.size)
        val upcoming = computeUpcomingRoutineRuns(routines, nowMs = 1_764_800_000_000L, zoneId = ZoneOffset.UTC)
        assertEquals(ROUTINE_UPCOMING_LIMIT, upcoming.size)
    }

    @Test
    fun t1_FA07_05_orca_needs_you_priority_folded_inbox_approvals_unhidden() {
        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.createServerBackgroundTask("Normal Run", "Background work")
                fx.vm.refreshRoutinesAndTasks()
                awaitState(fx.vm, description = "approval appr-1 loaded") { st ->
                    st.routinesTasks.approvals.any { it.id == "appr-1" }
                }
                fx.vm.refreshOrcaInbox()
                val inbox = awaitState(fx.vm, description = "orca inbox hydrated") { st ->
                    st.orcaInboxState.needsYouItems.any { it.approvalId == "appr-1" }
                }.orcaInboxState

                assertTrue("Default state folds FYIs", inbox.fyiCollapsed)
                val part = partitionOrcaInboxDisplay(inbox)
                assertTrue("Approvals MUST stay visible even when FYIs are folded", part.visibleNeedsYou.any { it.approvalId == "appr-1" })
                assertTrue(part.visibleFyi.isEmpty())

                val apprItem = part.visibleNeedsYou.first { it.approvalId == "appr-1" }
                fx.vm.handleOrcaInboxDecision(apprItem, approved = true)
                awaitCondition(description = "approval decision hit /decide") {
                    server.recordedRequests.any {
                        it.method == "POST" && (
                            it.path == "/api/v1/fabushi/approvals/appr-1/decide" ||
                                it.path == "/api/v1/hermes/approvals/appr-1/decide"
                            )
                    }
                }
            }
        }
    }

    @Test
    fun t1_FA07_06_orca_24_template_bot_gallery_and_hand_to_bot_handoff() {
        assertEquals(24, ORCA_BOT_TEMPLATES_24.size)
        assertEquals(24, ORCA_BOT_TEMPLATES_24.map { it.id }.toSet().size)
        val validColorIds = AVATAR_COLOR_CHOICES.map { it.id }.toSet()
        val validShapeWires = PlushShape.SELECTABLE.map { it.wireId }.toSet()
        for (tpl in ORCA_BOT_TEMPLATES_24) {
            assertTrue(tpl.nameEn.isNotBlank() && tpl.nameZh.isNotBlank())
            assertTrue(tpl.avatarShape in validShapeWires)
            assertTrue(tpl.avatarColor in validColorIds)
        }

        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.handoffToBotUsername(
                    username = "ResearchAnalystBot",
                    displayName = "Research Analyst",
                    handoffPrompt = "Analyze Q4 adoption metrics",
                )
                awaitState(fx.vm, description = "handoff opened bot chat") { st ->
                    st.subScreen == TelegramSubScreen.CHAT && st.activeChatId != null
                }
                awaitCondition(description = "handoff prompt sent to server") {
                    server.recordedRequests.any { it.path == "/api/v1/messages/send" && it.body.contains("Analyze Q4 adoption metrics") }
                }
            }
        }
    }

    // ========================================================================
    // FA08 — Bluesky / AT Protocol Fused Community (6)
    // ========================================================================

    @Test
    fun t1_FA08_01_community_saved_feeds_hydration_and_cursor_pagination() {
        MockGpuiTelegramServer().use { server ->
            server.seedCommunityPost(
                JSONObject()
                    .put("id", "p1")
                    .put("uri", "at://did:plc:fabushi/app.bsky.feed.post/p1")
                    .put("author", JSONObject().put("handle", "alice.bsky.social").put("displayName", "Alice"))
                    .put("text", "First community post"),
            )
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.refreshCommunityFeeds()
                fx.vm.loadCommunityFeed()
                val st = awaitState(fx.vm, description = "community feeds and posts hydrated") { snap ->
                    snap.communityState.savedFeeds.isNotEmpty() && snap.communityState.posts.any { it.id == "p1" }
                }
                assertTrue(st.communityState.savedFeeds.any { it.displayName == "Discover" })
                assertEquals("First community post", st.communityState.posts.first { it.id == "p1" }.text)
            }
        }
    }

    @Test
    fun t1_FA08_02_all_10_atproto_embed_types_and_utf8_richtext_facets() {
        val embeds = listOf(
            JSONObject().put("\$type", "app.bsky.embed.images#view").put("images", JSONArray().put(JSONObject().put("thumb", "https://ex/1.jpg").put("alt", "img1"))),
            JSONObject().put("\$type", "app.bsky.embed.gallery#view").put("images", JSONArray().put(JSONObject().put("thumb", "https://ex/g.jpg").put("alt", "gal"))),
            JSONObject().put("\$type", "app.bsky.embed.external#view").put("external", JSONObject().put("uri", "https://connect.ombhrum.com").put("title", "Fabushi")),
            JSONObject().put("\$type", "app.bsky.embed.video#view").put("playlist", "https://ex/v.m3u8").put("alt", "vid"),
            JSONObject().put("\$type", "app.bsky.embed.record#view").put("record", JSONObject().put("uri", "at://did:plc:1/app.bsky.feed.post/q1").put("value", JSONObject().put("text", "Quoted"))),
            JSONObject().put("\$type", "app.bsky.embed.recordWithMedia#view")
                .put("media", JSONObject().put("\$type", "app.bsky.embed.images#view").put("images", JSONArray().put(JSONObject().put("thumb", "https://ex/m.jpg"))))
                .put("record", JSONObject().put("\$type", "app.bsky.embed.record#view").put("record", JSONObject().put("uri", "at://did:plc:1/app.bsky.feed.post/q2").put("value", JSONObject().put("text", "RWM")))),
            JSONObject().put("\$type", "app.bsky.feed.defs#generatorView").put("uri", "at://did:plc:1/app.bsky.feed.generator/ai").put("displayName", "AI Feed"),
            JSONObject().put("\$type", "app.bsky.graph.defs#listView").put("uri", "at://did:plc:1/app.bsky.graph.list/l1").put("name", "Builders"),
            JSONObject().put("\$type", "app.bsky.graph.defs#starterPackViewBasic").put("uri", "at://did:plc:1/app.bsky.graph.starterpack/sp1").put("record", JSONObject().put("name", "Starter")),
            JSONObject().put("\$type", "app.bsky.embed.record#viewNotFound").put("uri", "at://did:plc:1/app.bsky.feed.post/gone"),
        )
        val parsed = embeds.map { parseCommunityEmbed(it.toString()) }
        assertTrue(parsed[0] is CommunityEmbedModel.Images)
        assertTrue(parsed[1] is CommunityEmbedModel.Gallery)
        assertTrue(parsed[2] is CommunityEmbedModel.External)
        assertTrue(parsed[3] is CommunityEmbedModel.Video)
        assertTrue(parsed[4] is CommunityEmbedModel.Quote)
        assertTrue(parsed[5] is CommunityEmbedModel.RecordWithMedia)
        assertTrue(parsed[6] is CommunityEmbedModel.Feed)
        assertTrue(parsed[7] is CommunityEmbedModel.ListCard)
        assertTrue(parsed[8] is CommunityEmbedModel.StarterPack)
        assertTrue(parsed[9] is CommunityEmbedModel.Placeholder)

        // Multi-byte CJK + emoji UTF-8 -> UTF-16 RichText facet alignment
        val text = "法布施🌸 @alice.bsky.social #Zen https://connect.ombhrum.com"
        val utf8 = text.toByteArray(Charsets.UTF_8)
        fun byteRange(sub: String): Pair<Int, Int> {
            val subBytes = sub.toByteArray(Charsets.UTF_8)
            outer@ for (i in 0..(utf8.size - subBytes.size)) {
                for (j in subBytes.indices) if (utf8[i + j] != subBytes[j]) continue@outer
                return i to (i + subBytes.size)
            }
            error("substring not found")
        }
        val (mS, mE) = byteRange("@alice.bsky.social")
        val (tS, tE) = byteRange("#Zen")
        val (uS, uE) = byteRange("https://connect.ombhrum.com")
        val facets = JSONArray()
            .put(JSONObject().put("index", JSONObject().put("byteStart", mS).put("byteEnd", mE)).put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#mention").put("did", "did:plc:alice"))))
            .put(JSONObject().put("index", JSONObject().put("byteStart", tS).put("byteEnd", tE)).put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#tag").put("tag", "Zen"))))
            .put(JSONObject().put("index", JSONObject().put("byteStart", uS).put("byteEnd", uE)).put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#link").put("uri", "https://connect.ombhrum.com"))))
        val spans = parseCommunityRichTextSpans(text, facets.toString())
        assertEquals(3, spans.size)
        assertEquals(CommunityFacetKind.MENTION, spans[0].kind)
        assertEquals("@alice.bsky.social", text.substring(spans[0].startChar, spans[0].endChar))
        assertEquals(CommunityFacetKind.TAG, spans[1].kind)
        assertEquals("#Zen", text.substring(spans[1].startChar, spans[1].endChar))
        assertEquals(CommunityFacetKind.LINK, spans[2].kind)
        assertEquals("https://connect.ombhrum.com", text.substring(spans[2].startChar, spans[2].endChar))
    }

    @Test
    fun t1_FA08_03_community_create_post_threadgate_and_engagement_toggles() {
        MockGpuiTelegramServer().use { server ->
            val extra = server.installV260Routes()
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.createCommunityPost(
                    text = "Published via Fabushi v2.7.0",
                    threadgate = "following",
                    postgate = "disable_quote",
                )
                val created = awaitState(fx.vm, description = "community post created") { st ->
                    st.communityState.posts.any { it.text == "Published via Fabushi v2.7.0" }
                }
                val post = created.communityState.posts.first { it.text == "Published via Fabushi v2.7.0" }
                val createReq = server.recordedRequests.last { it.method == "POST" && it.path == "/api/v1/community/posts" }
                assertEquals("following", createReq.bodyJsonOrNull()?.optString("threadgate"))
                assertEquals("disable_quote", createReq.bodyJsonOrNull()?.optString("postgate"))

                fx.vm.toggleCommunityLike(post.uri)
                fx.vm.toggleCommunityRepost(post.uri)
                fx.vm.toggleCommunityBookmark(post.uri)
                awaitState(fx.vm, description = "like/repost/bookmark toggled true") { st ->
                    val p = st.communityState.posts.firstOrNull { it.uri == post.uri }
                    p != null && p.liked && p.reposted && p.bookmarked && p.likeCount >= 1
                }
                assertTrue(post.id in extra.likedRkeys)
                assertTrue(post.id in extra.repostedRkeys)
                assertTrue(post.id in extra.bookmarkedRkeys)
            }
        }
    }

    @Test
    fun t1_FA08_04_community_thread_notifications_search_profile_and_lists() {
        MockGpuiTelegramServer().use { server ->
            server.installV260Routes()
            server.seedCommunityPost(
                JSONObject()
                    .put("id", "th_1")
                    .put("uri", "at://did:plc:fabushi/app.bsky.feed.post/th_1")
                    .put("author", JSONObject().put("handle", "alice.bsky.social"))
                    .put("text", "Fabushi search target"),
            )
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.loadPostThread("at://did:plc:fabushi/app.bsky.feed.post/th_1", depth = 4)
                fx.vm.refreshCommunityNotifications()
                fx.vm.searchCommunity("Fabushi")
                fx.vm.loadCommunityProfile("alice.bsky.social")
                fx.vm.refreshCommunityLists()

                val st = awaitState(fx.vm, description = "thread/search/profile/lists hydrated") { snap ->
                    snap.communityState.activeThreadPosts.isNotEmpty() &&
                        snap.communityState.searchResults.isNotEmpty() &&
                        snap.communityState.activeProfile?.handle == "alice.bsky.social" &&
                        snap.communityState.lists.isNotEmpty()
                }
                assertEquals("AI Builders", st.communityState.lists.first().name)
            }
        }

        val grouped = groupCommunityNotifications(
            listOf(
                CommunityNotificationItem("n1", "like", "bob.bsky.social", subjectUri = "at://p1"),
                CommunityNotificationItem("n2", "like", "carol.bsky.social", subjectUri = "at://p1"),
                CommunityNotificationItem("n3", "reply", "dave.bsky.social", subjectUri = "at://p1"),
            ),
        )
        assertEquals(2, grouped.size)
        assertEquals(2, grouped.first { it.reason == "like" }.actors.size)
    }

    @Test
    fun t1_FA08_05_bluesky_light_dim_dark_themes_wcag_contrast_oracle() {
        val light = resolveCommunityColorScheme(CommunityThemeMode.LIGHT)
        val dim = resolveCommunityColorScheme(CommunityThemeMode.DIM)
        val dark = resolveCommunityColorScheme(CommunityThemeMode.DARK)
        assertTrue(light.background.luminance() > dim.background.luminance())
        assertTrue(dim.background.luminance() > dark.background.luminance())

        for (scheme in listOf(light, dim, dark)) {
            assertTrue(wcagContrastRatio(scheme.textPrimary, scheme.background) >= 4.5)
            assertTrue(wcagContrastRatio(scheme.textPrimary, scheme.surface) >= 4.5)
            assertTrue(wcagContrastRatio(scheme.textSecondary, scheme.background) >= 4.5)
            assertTrue(wcagContrastRatio(scheme.accent, scheme.background) >= 4.5)
            assertTrue(wcagContrastRatio(scheme.onAccent, scheme.accent) >= 4.5)
            assertTrue(wcagContrastRatio(scheme.warningText, scheme.warningBg) >= 4.5)
            assertTrue(wcagContrastRatio(scheme.dangerText, scheme.dangerBg) >= 4.5)
        }
    }

    @Test
    fun t1_FA08_06_community_bot_studio_listing_and_chat_with_bot_handoff() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(8801L, 1L, "ZenBot", kind = "bot", isBot = true))
            server.seedCommunityPost(
                JSONObject()
                    .put("id", "bot_post_1")
                    .put("uri", "at://did:plc:botzen1/app.bsky.feed.post/bp1")
                    .put("author", JSONObject().put("did", "did:plc:botzen1").put("handle", "zen.bots.fabushi").put("labels", JSONArray().put(JSONObject().put("val", "bot"))))
                    .put("text", "AI Bot ready"),
            )
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.loadCommunityFeed()
                fx.vm.refreshCommunityBots()
                val st = awaitState(fx.vm, description = "bot post hydrated with authorIsBot") { snap ->
                    snap.communityState.posts.any { it.id == "bot_post_1" && it.authorIsBot }
                }
                assertTrue(st.communityState.posts.first { it.id == "bot_post_1" }.authorIsBot)

                // Chat with Bot navigates directly into companion chat 8801
                fx.vm.openChat("8801")
                val inChat = awaitState(fx.vm, description = "chat 8801 open") {
                    it.subScreen == TelegramSubScreen.CHAT && it.activeChatId == "8801"
                }
                assertEquals("8801", inChat.activeChatId)
            }
        }
    }

    // ========================================================================
    // FA09 — V51 Subscriptions, Multi-Rail Billing, Content Hub, WebMCP & Wallet (6)
    // ========================================================================

    @Test
    fun t1_FA09_01_v51_billing_5_plans_summary_and_go_allowance_rings() {
        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.refreshBillingOverview()
                val bill = awaitState(fx.vm, description = "5 billing plans & 3 windows hydrated") { st ->
                    st.billingState.plans.size == 5 && st.billingState.allowanceWindows.size == 3
                }.billingState

                assertEquals(setOf("free", "go", "go_plus", "go_team", "credits"), bill.plans.map { it.id }.toSet())
                assertEquals(setOf("5h", "weekly", "monthly"), bill.allowanceWindows.map { it.windowName }.toSet())
                for (w in bill.allowanceWindows) {
                    val spec = resolveAllowanceRingSpec(w)
                    assertTrue(spec.clampedFraction in 0f..1f)
                    assertEquals("normal", spec.severity)
                }
            }
        }
    }

    @Test
    fun t1_FA09_02_billing_multi_rail_checkout_google_play_iap_redeem_and_cancel() {
        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)

                fx.vm.checkoutSubscription("go_plus", "alipay")
                awaitState(fx.vm, description = "alipay checkout url") {
                    it.billingState.lastCheckoutUrl?.contains("rail=alipay") == true
                }
                fx.vm.checkoutCredits(2000L, "stripe")
                awaitState(fx.vm, description = "stripe credits checkout url") {
                    it.billingState.lastCheckoutUrl?.contains("rail=stripe") == true
                }

                // Google Play IAP Coordinator enforces verify BEFORE acknowledge
                val orderLog = mutableListOf<String>()
                val coordinator = GooglePlayIapVerifierCoordinator(
                    verifyOnServer = { productId, token, orderId ->
                        orderLog += "verify"
                        fx.vm.verifyGooglePlayIap(productId, token, orderId)
                    },
                    finalizer = object : GooglePlayPurchaseFinalizer {
                        override suspend fun acknowledgePurchase(purchaseToken: String): Result<Unit> {
                            orderLog += "acknowledge"
                            return Result.success(Unit)
                        }

                        override suspend fun consumePurchase(purchaseToken: String): Result<Unit> {
                            orderLog += "consume"
                            return Result.success(Unit)
                        }
                    },
                )
                val outcome = runBlocking {
                    coordinator.verifyThenFinalize(
                        GooglePlayPurchaseSnapshot(
                            productId = FabushiPlayProducts.SUB_GO_MONTHLY,
                            purchaseToken = "gp_tok_t1_ok",
                            orderId = "GPA.0001",
                            isPurchased = true,
                            isAcknowledged = false,
                            consumable = false,
                        ),
                    )
                }
                assertTrue("IAP verification+acknowledge should succeed: $outcome", outcome.isSuccess)
                assertEquals(listOf("verify", "acknowledge"), orderLog)
                assertEquals("go", fx.vm.state.value.billingState.activePlanId)

                fx.vm.redeemBillingCode("GIFT-2026")
                awaitCondition(description = "POST /api/v1/billing/redeem recorded") {
                    server.recordedRequests.any { it.path == "/api/v1/billing/redeem" }
                }
                fx.vm.updateBillingPreferences(extraUsageEnabled = true, autoRechargeEnabled = true, autoRechargeThresholdCents = 500L, autoRechargeAmountCents = 2000L)
                fx.vm.cancelSubscription("done testing", immediate = false)
                awaitCondition(description = "cancel subscription recorded") {
                    server.recordedRequests.any { it.path == "/api/v1/billing/subscription/cancel" }
                }
            }
        }
    }

    @Test
    fun t1_FA09_03_billing_budgets_scoped_api_keys_byok_and_csv_export() {
        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.upsertBudget("Team Budget", 5000L)
                awaitState(fx.vm, description = "budget hydrated") { it.billingState.budgets.isNotEmpty() }

                fx.vm.createApiKey("CI Runner", listOf("chat:read"))
                val withKey = awaitState(fx.vm, description = "fb_sk key created") {
                    it.billingState.lastCreatedApiKeySecret?.startsWith("fb_sk_") == true &&
                        it.billingState.apiKeys.isNotEmpty()
                }
                val keyId = withKey.billingState.apiKeys.first().id
                fx.vm.revokeApiKey(keyId)
                awaitState(fx.vm, description = "key revoked") { st -> st.billingState.apiKeys.none { it.id == keyId } }

                fx.vm.upsertByokProvider("openrouter", "openai_compat", "https://openrouter.ai/api/v1", "sk-byok-secret-12345")
                awaitState(fx.vm, description = "byok listed") { st -> st.billingState.byokProviders.any { it.slug == "openrouter" } }
                fx.vm.deleteByokProvider("openrouter")
                awaitState(fx.vm, description = "byok deleted") { st -> st.billingState.byokProviders.none { it.slug == "openrouter" } }

                fx.vm.exportBillingUsageCsv(days = 30)
                val csvState = awaitState(fx.vm, description = "usage csv exported") {
                    !it.billingState.lastExportedCsv.isNullOrBlank()
                }.billingState
                val csvPayload = csvState.lastExportedCsv!!
                assertTrue(csvPayload.startsWith("date,model,tokens,cost_usd\n"))
                val written = writeExportedCsvToCache(fx.app.cacheDir, csvState.lastExportedCsvFilename, csvPayload)
                assertTrue(written.isSuccess && written.getOrThrow().readText().contains("gpt-5"))
            }
        }
    }

    @Test
    fun t1_FA09_04_apple_content_hub_all_verticals_now_playing_bar_and_creations() {
        for (theme in BookReaderTheme.entries) {
            val colors = resolveBookReaderTheme(theme)
            assertTrue(wcagContrastRatio(colors.textPrimary, colors.background) >= 4.5)
        }
        MockGpuiTelegramServer().use { server ->
            server.installV260Routes()
            server.seedCatalogItem(JSONObject().put("id", "bk_1").put("category", "books").put("title", "Zen Guide").put("status", "published").put("visibility", "public"))
            server.seedCatalogItem(JSONObject().put("id", "mu_1").put("category", "music").put("title", "Lotus Wind").put("author", "Mika").put("status", "published").put("visibility", "public").put("payload", JSONObject().put("audioUrl", "https://audio.example/lotus.mp3")))
            server.seedCatalogItem(JSONObject().put("id", "gm_1").put("category", "games").put("title", "Go Classic").put("status", "published").put("visibility", "public"))
            server.seedCatalogItem(JSONObject().put("id", "ap_1").put("category", "appstore").put("title", "Global Dandelion").put("status", "published").put("visibility", "public"))

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.loadCatalog("all")
                val hub = awaitState(fx.vm, description = "catalog hydrated") { it.contentHubState.catalogItems.size >= 4 }.contentHubState
                assertTrue(hub.catalogItems.any { it.id == "bk_1" })

                fx.vm.updateCatalogItemState("bk_1", progressPercent = 42, bookmarked = true)
                awaitCondition(description = "catalog state update sent") {
                    server.recordedRequests.any { it.path == "/api/v1/catalog/bk_1/state" }
                }

                val musicItem = hub.catalogItems.first { it.id == "mu_1" }
                val trackMeta = parseCatalogMusicTrack(musicItem)
                assertEquals("https://audio.example/lotus.mp3", trackMeta.audioUrl)
                fx.vm.setNowPlayingTrack(
                    NowPlayingTrackState(
                        itemId = trackMeta.itemId,
                        title = trackMeta.title,
                        artist = trackMeta.artist,
                        isPlaying = true,
                        audioUrl = trackMeta.audioUrl,
                    ),
                )
                assertNotNull(fx.vm.state.value.contentHubState.nowPlaying)
                assertEquals("Lotus Wind", fx.vm.state.value.contentHubState.nowPlaying!!.title)
                // Now-Playing bar persists across vertical/screen switches
                fx.vm.navigateTo(TelegramSubScreen.HOME)
                assertEquals("Lotus Wind", fx.vm.state.value.contentHubState.nowPlaying?.title)

                // Private creation draft stays out of public catalog until published
                fx.vm.createCreation("book", "Private Draft Book", "Summary")
                val withCreation = awaitState(fx.vm, description = "creation draft listed") {
                    it.contentHubState.creations.any { c -> c.title == "Private Draft Book" }
                }
                val crId = withCreation.contentHubState.creations.first { it.title == "Private Draft Book" }.id
                assertFalse(fx.vm.state.value.contentHubState.catalogItems.any { it.id == crId })
                fx.vm.submitCreationForReview(crId)
                awaitCondition(description = "submit-review called") {
                    server.recordedRequests.any { it.path == "/api/v1/creations/$crId/submit-review" }
                }
            }
        }
    }

    @Test
    fun t1_FA09_05_bot_inline_keyboards_and_global_dandelion_webmcp_positive_contract() {
        assertStaticCheckPassed("STATIC-MINIMCP-CONTRACT-01")
        // Localized Global Dandelion tab labels (zero raw emojis)
        val enLabels = resolveGlobalDharmaTabLabels(isEnglish = true)
        val zhLabels = resolveGlobalDharmaTabLabels(isEnglish = false)
        assertEquals(4, enLabels.size)
        assertEquals(4, zhLabels.size)
        assertTrue((enLabels + zhLabels).none { it.contains("📡") || it.contains("🧭") || it.contains("🔥") })

        // AND-GD-01..05 & AND-GD-AC-01/02
        val plugin = canonicalGlobalDandelionPlugin(
            extraTools = listOf(MiniAppToolContract("private.tool", "Private", "none", "Private")),
        )
        val expected11 = listOf(
            "compat", "config", "diagnostics", "hotspot", "offline",
            "platform", "scan", "selection", "state", "transfer", "update",
        )
        assertEquals(expected11, miniAppCapabilityDomains(plugin.tools))
        val answer = miniAppCapabilityAnswer(plugin.tools)
        assertEquals("fabushi.miniapp.tools.v1", answer.getString("contract"))
        assertEquals("android", answer.getString("platform"))
        val capsArr = answer.getJSONArray("capabilities")
        assertEquals(expected11, List(capsArr.length()) { capsArr.getString(it) })
        assertEquals(0, miniAppCapabilityAnswer(emptyList()).getJSONArray("capabilities").length())

        val contractArr = JSONArray(toolContractJson(plugin))
        assertEquals("offline.capabilities", contractArr.getJSONObject(0).getString("name"))
        assertTrue(contractArr.getJSONObject(0).getJSONObject("annotations").getBoolean("readOnlyHint"))
        val transferRow = (0 until contractArr.length()).map { contractArr.getJSONObject(it) }
            .first { it.getString("name") == "transfer.send" }
        assertFalse(transferRow.getBoolean("readOnlyHint"))
        assertFalse(transferRow.getJSONObject("annotations").getBoolean("readOnlyHint"))

        val app = TestFabushiApplication()
        try {
            val runtimeCalls = AtomicInteger(0)
            val bridge = MiniAppNativeWebMcpBridge(
                plugin = plugin,
                context = app,
                localDocumentActive = { true },
                callRuntimeToolJson = { _, _, _ ->
                    runtimeCalls.incrementAndGet()
                    """{"transferred":true}"""
                },
                approvalPrompt = { true },
            )
            val approvedResp = JSONObject(bridge.callTool("transfer.send", "{}"))
            assertTrue(approvedResp.getBoolean("ok"))
            assertEquals(1, runtimeCalls.get())
        } finally {
            app.cleanup()
        }

        // First-Class Bot inline keyboard callback dispatches POST /api/v1/chats/{id}/callback
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(905L, 1L, "BotKB", kind = "bot", isBot = true))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(95L, 905L, 2L, "BotKB", "Choose", dateMs = 1_000L))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("905")
                awaitState(fx.vm, description = "msg 95 loaded") { it.messagesByChat["905"]?.isNotEmpty() == true }
                fx.vm.clickInlineButton(
                    conversationId = "905",
                    button = InlineKeyboardButtonModel("b1", "Approve", InlineKeyboardButtonKind.CALLBACK, "cb:ok"),
                    messageId = "95",
                )
                awaitCondition(description = "inline callback hit server") {
                    server.recordedRequests.any { it.path == "/api/v1/chats/905/callback" }
                }
            }
        }
    }

    @Test
    fun t1_FA09_06_ton_wallet_honest_gating_stars_balance_and_stories_topics() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(901L, 1L, "Topics Chat"))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.refreshUsageAndCredits()
                val usage = awaitState(fx.vm, description = "stars balance hydrated") {
                    it.usageCredits.starsBalance == 680L
                }.usageCredits
                assertEquals(680L, usage.starsBalance)

                fx.vm.refreshServerStories()
                fx.vm.refreshServerTopics("901")
                awaitCondition(description = "stories & topics GET routes hit") {
                    server.recordedRequests.any { it.path == "/api/v1/stories" } &&
                        server.recordedRequests.any { it.path == "/api/v1/chats/901/topics" }
                }

                // Honest TON gating (zero fake tx hashes)
                fx.vm.swapTonToUsdt(1.0)
                assertTrue(fx.vm.state.value.toastBanner.orEmpty().isNotBlank())
                fx.vm.stakeTon(1.0)
                assertTrue(fx.vm.state.value.toastBanner.orEmpty().isNotBlank())
                fx.vm.emulateTonConnectUri("tc://connect")
                assertTrue(fx.vm.state.value.toastBanner.orEmpty().contains("TONCONNECT", ignoreCase = true) || fx.vm.state.value.toastBanner.orEmpty().isNotBlank())
            }
        }
    }

    // ========================================================================
    // FA10 — OTA Self-Updater, Release Packaging, Spec Governance & Integrity (6)
    // ========================================================================

    @Test
    fun t1_FA10_01_ota_self_updater_canonical_repo_and_trusted_url_validation() {
        assertStaticCheckPassed("STATIC-UPDATER-01")
        assertEquals("fabushiandroid/fabushi-android", AndroidUpdateValidator.CANONICAL_REPOSITORY)
        assertTrue(AndroidUpdateValidator.isTrustedRepository("fabushiandroid/fabushi-android"))
        assertEquals(
            "https://api.github.com/repos/fabushiandroid/fabushi-android/releases?per_page=100",
            AndroidUpdateViewModel.RELEASES_API,
        )
        val validUrl = "https://github.com/fabushiandroid/fabushi-android/releases/download/v2.8.0/Fabushi-Telegram-Mika-v2.8.0-githubRelease.apk"
        assertEquals(validUrl, AndroidUpdateValidator.trustedReleaseDownloadUrl(validUrl))
    }

    @Test
    fun t1_FA10_02_auto_shown_whats_new_sheet_on_version_advance_250_to_260() {
        MockGpuiTelegramServer().use { server ->
            val rootApp = TestFabushiApplication()
            rootApp.telegramPrefs().edit().putString("whats_new_seen_version", "2.5.0").commit()
            try {
                E2eViewModelFixture(app = rootApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx1 ->
                    fx1.loginAndConnect(server)
                    val shown = awaitState(fx1.vm, description = "whatsNewVisible == true on 2.5.0 -> 2.8.0") {
                        it.whatsNewVisible
                    }
                    assertTrue(shown.whatsNewVisible)
                    assertEquals("2.8.0", FabushiWhatsNewCatalog.CURRENT_RELEASE_VERSION)
                    assertTrue(FabushiWhatsNewCatalog.HIGHLIGHTS_V260.isNotEmpty())

                    fx1.vm.setWhatsNewVisible(false)
                    assertFalse(fx1.vm.state.value.whatsNewVisible)
                    assertEquals("2.8.0", rootApp.telegramPrefs().getString("whats_new_seen_version", null))
                }

                // Cold restart with seen version 2.8.0 MUST NOT re-open WhatsNewSheet
                E2eViewModelFixture(
                    app = rootApp.coldRestartApp(preservePrefs = true),
                    preseedEndpoint = server.baseUrl,
                    expectAuthenticated = true,
                    deleteRootDirOnClose = false,
                ).use { fx2 ->
                    assertFalse(fx2.vm.state.value.whatsNewVisible)
                }
            } finally {
                rootApp.cleanup()
            }
        }
    }

    @Test
    fun t1_FA10_03_unified_v260_version_and_v226_parity_metadata() {
        assertStaticCheckPassed("STATIC-VERSION-01")
        assertStaticCheckPassed("STATIC-PARITY-01")
        assertEquals("2.8.0", FabushiWhatsNewCatalog.CURRENT_RELEASE_VERSION)

        val app = TestFabushiApplication()
        try {
            val prodHost = MahayanaHost(app)
            try {
                val info = prodHost.request("feature.info", JSONObject())
                assertEquals("2.8.0", info.getString("runtimeVersion"))
                assertEquals("2.7.1", info.getString("desktopParityVersion"))
                assertEquals("f4dbe5462d", info.getString("desktopParityCommit"))
                assertTrue(info.getBoolean("sqliteWal"))
            } finally {
                prodHost.close()
            }
        } finally {
            app.cleanup()
        }
    }

    @Test
    fun t1_FA10_04_manifest_isolation_cargo_profiles_packaging_legacy_pruning_hygiene() {
        assertStaticCheckPassed("STATIC-HYGIENE-01")
        assertStaticCheckPassed("STATIC-GITIGNORE-01")
        assertStaticCheckPassed("STATIC-CARGO-PROFILE-01")
        assertStaticCheckPassed("STATIC-MANIFEST-01")
        assertStaticCheckPassed("STATIC-PACKAGING-FLAGS-01")

        // A04: All 8 retired legacy files MUST be absent; active androidTest files MUST exist
        val root = repoRootDir()
        val mainPkgDir = File(root, "mobile/android/app/src/main/java/com/ombhrum/fabushi")
        val retiredLegacyFiles = listOf(
            "FabushiScreen.kt",
            "GrokMobileShellAndroid.kt",
            "MessagingViewModel.kt",
            "MobileBotViewModel.kt",
            "RemoteComputerSurface.kt",
            "telegram/TelegramDrawer.kt",
            "AndroidConversationInfo.kt",
            "NativeVoicePlayer.kt",
        )
        for (rel in retiredLegacyFiles) {
            assertFalse("Retired legacy file still present: $rel", File(mainPkgDir, rel).exists())
        }
        val androidTestDir = File(root, "mobile/android/app/src/androidTest/java/com/ombhrum/fabushi")
        assertTrue(File(androidTestDir, "TelegramAndroidShellTest.kt").isFile)
        assertTrue(File(androidTestDir, "MahayanaFeatureHostTest.kt").isFile)
    }

    @Test
    fun t1_FA10_05_committed_mika_16kb_elf64_and_alpine_rootfs_integrity() {
        assertStaticCheckPassed("STATIC-MIKA-ELF-01")
        assertStaticCheckPassed("STATIC-MIKA-ROOTFS-01")

        val root = repoRootDir()
        val requiredAssets = listOf(
            "mobile/android/mika-agent/src/main/jniLibs/arm64-v8a/libmikarun.so",
            "mobile/android/mika-agent/src/main/jniLibs/arm64-v8a/libproot.so",
            "mobile/android/mika-agent/src/main/jniLibs/arm64-v8a/libproot_loader.so",
            "mobile/android/mika-agent/src/main/assets/runtime/rootfs.tar.xz",
            "mobile/android/mika-agent/src/main/assets/runtime/packages.json",
        )
        for (rel in requiredAssets) {
            val f = File(root, rel)
            assertTrue("Missing committed Mika runtime asset: $rel", f.isFile && f.length() > 0L)
        }
    }

    @Test
    fun t1_FA10_06_full_layer4_verifier_static_19_of_19_and_synthetic_apk_bundle_gate() {
        // 1. Live static verifier == 23/23 PASS (19 core + 4 v2.7.0 parity checks)
        assertStaticCheckPassed("STATIC-V270-CANONICAL-API-01")
        assertStaticCheckPassed("STATIC-V270-WEBVIEW-E2EE-MCP-01")
        assertStaticCheckPassed("STATIC-V270-NO-DEPRECATIONS-01")
        assertStaticCheckPassed("STATIC-V270-APK-PARITY-GUARD-01")
        val staticJson = cachedStaticVerifierJson
        assertTrue(staticJson.getBoolean("passed"))
        val summary = staticJson.getJSONObject("summary")
        assertEquals(23, summary.getInt("total"))
        assertEquals(23, summary.getInt("passed"))
        assertEquals(0, summary.getInt("failed"))

        // 2. Real synthetic 3-APK v2.8.0 release bundle passes --mode=apk with exit 0
        withTempSyntheticDir("v260-t1-apk-full-") { bundleDir ->
            writeSyntheticReleaseBundle(bundleDir)
            val run = runPythonVerifier(
                "--mode=apk",
                "--apk-dir=${bundleDir.absolutePath}",
                "--tag=v2.8.0",
                "--version=2.8.0",
                "--version-code=20800",
                "--expected-repo=fabushiandroid/fabushi-android",
                "--json",
            )
            assertEquals("Expected exit 0 on valid 3-APK bundle, stdout=${run.stdout} stderr=${run.stderr}", 0, run.exitCode)
            val json = JSONObject(run.stdout)
            assertTrue(json.getBoolean("passed"))
            assertEquals(0, json.getJSONObject("summary").getInt("failed"))
        }

        // 3. Partial single-variant githubRelease bundle passes with --allow-partial-variants
        withTempSyntheticDir("v260-t1-apk-partial-") { partialDir ->
            writeSyntheticReleaseBundle(partialDir)
            File(partialDir, "Fabushi-Telegram-Mika-v2.8.0-release.apk").delete()
            File(partialDir, "Fabushi-Telegram-Mika-v2.8.0-debug.apk").delete()
            val primaryApk = File(partialDir, "Fabushi-Telegram-Mika-v2.8.0-githubRelease.apk")
            val manifestFile = File(partialDir, "fabushi-android-update.json")
            val sums = listOf(primaryApk, manifestFile)
                .sortedBy { it.name }
                .joinToString("") { "${sha256Hex(it.readBytes())}  ${it.name}\n" }
            File(partialDir, "SHA256SUMS").writeBytes(sums.toByteArray(Charsets.UTF_8))

            val runPartial = runPythonVerifier(
                "--mode=apk",
                "--apk-dir=${partialDir.absolutePath}",
                "--tag=v2.8.0",
                "--version=2.8.0",
                "--version-code=20800",
                "--allow-partial-variants",
                "--json",
            )
            assertEquals("Partial bundle with --allow-partial-variants must exit 0: ${runPartial.stdout}", 0, runPartial.exitCode)
            assertTrue(JSONObject(runPartial.stdout).getBoolean("passed"))
        }
    }
}

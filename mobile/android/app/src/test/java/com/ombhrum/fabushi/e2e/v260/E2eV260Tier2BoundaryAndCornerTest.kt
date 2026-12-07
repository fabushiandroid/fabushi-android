package com.ombhrum.fabushi.e2e.v260

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.lifecycle.Lifecycle
import com.ombhrum.fabushi.AndroidUpdateValidator
import com.ombhrum.fabushi.AndroidVersion
import com.ombhrum.fabushi.ConversationKind
import com.ombhrum.fabushi.FabushiPlayProducts
import com.ombhrum.fabushi.GooglePlayIapVerifierCoordinator
import com.ombhrum.fabushi.GooglePlayPurchaseFinalizer
import com.ombhrum.fabushi.GooglePlayPurchaseSnapshot
import com.ombhrum.fabushi.MiniAppLifecycleGate
import com.ombhrum.fabushi.MiniAppNativeWebMcpBridge
import com.ombhrum.fabushi.clampMediaPanOffset
import com.ombhrum.fabushi.clampMediaZoomScale
import com.ombhrum.fabushi.core.MahayanaHost
import com.ombhrum.fabushi.e2e.harness.E2eViewModelFixture
import com.ombhrum.fabushi.e2e.harness.FaultRule
import com.ombhrum.fabushi.e2e.harness.MainDispatcherRule
import com.ombhrum.fabushi.e2e.harness.MockGpuiTelegramServer
import com.ombhrum.fabushi.e2e.harness.TestFabushiApplication
import com.ombhrum.fabushi.e2e.harness.awaitCondition
import com.ombhrum.fabushi.e2e.harness.awaitState
import com.ombhrum.fabushi.injectLocalWebMcp
import com.ombhrum.fabushi.isAllowedMiniAppUrl
import com.ombhrum.fabushi.isAllowedRemoteComputerUrl
import com.ombhrum.fabushi.isIapServerPayloadVerified
import com.ombhrum.fabushi.mika.TelegramMikaChannel
import com.ombhrum.fabushi.miniAppAccountProjection
import com.ombhrum.fabushi.miniAppEventProjection
import com.ombhrum.fabushi.telegram.AgentPayloadParsers
import com.ombhrum.fabushi.telegram.AskUiBlockKind
import com.ombhrum.fabushi.telegram.AskUiBlockModel
import com.ombhrum.fabushi.telegram.AskUiFormField
import com.ombhrum.fabushi.telegram.AskUiOption
import com.ombhrum.fabushi.telegram.BACKDROP_STILL_TIME
import com.ombhrum.fabushi.telegram.BSKY_MAX_EMBED_DEPTH
import com.ombhrum.fabushi.telegram.BackgroundTaskItem
import com.ombhrum.fabushi.telegram.BackgroundTaskStatus
import com.ombhrum.fabushi.telegram.BillingAllowanceWindow
import com.ombhrum.fabushi.telegram.BotAvatarEditorDraft
import com.ombhrum.fabushi.telegram.CHANNEL_ASSIGNMENT_LIMIT
import com.ombhrum.fabushi.telegram.COMPOSER_MAX_ATTACHMENTS
import com.ombhrum.fabushi.telegram.COMPOSER_MAX_MESSAGE_CHARS
import com.ombhrum.fabushi.telegram.CatalogItemModel
import com.ombhrum.fabushi.telegram.ChatDetailPreferences
import com.ombhrum.fabushi.telegram.CommunityContentHiderState
import com.ombhrum.fabushi.telegram.CommunityEmbedModel
import com.ombhrum.fabushi.telegram.CommunityPostItem
import com.ombhrum.fabushi.telegram.ComposerRecordMode
import com.ombhrum.fabushi.telegram.ContextCompactionStatus
import com.ombhrum.fabushi.telegram.ContextMeterLevel
import com.ombhrum.fabushi.telegram.ContextUsageState
import com.ombhrum.fabushi.telegram.GlobalSearchFilter
import com.ombhrum.fabushi.telegram.InlineKeyboardButtonKind
import com.ombhrum.fabushi.telegram.InlineKeyboardButtonModel
import com.ombhrum.fabushi.telegram.InlineKeyboardRow
import com.ombhrum.fabushi.telegram.OPENBOT_CHAT_COLOR_PRESETS
import com.ombhrum.fabushi.telegram.OPENBOT_DARK_TOKEN_SET
import com.ombhrum.fabushi.telegram.OpenBotBackdropScene
import com.ombhrum.fabushi.telegram.PlushShape
import com.ombhrum.fabushi.telegram.RedirectedDownloadDecision
import com.ombhrum.fabushi.telegram.RichInlineNode
import com.ombhrum.fabushi.telegram.RichMarkdownBlock
import com.ombhrum.fabushi.telegram.SAFE_FALLBACK_CANVAS_HEX
import com.ombhrum.fabushi.telegram.TelegramChatItem
import com.ombhrum.fabushi.telegram.TelegramFolderFilter
import com.ombhrum.fabushi.telegram.TelegramMessageItem
import com.ombhrum.fabushi.telegram.TelegramSettingsPage
import com.ombhrum.fabushi.telegram.TelegramSubScreen
import com.ombhrum.fabushi.telegram.TelegramThemePreset
import com.ombhrum.fabushi.telegram.TelegramThemeSettings
import com.ombhrum.fabushi.telegram.buildTimelineItems
import com.ombhrum.fabushi.telegram.calmCenterAlphaAt
import com.ombhrum.fabushi.telegram.computeCollapsedMessagePreview
import com.ombhrum.fabushi.telegram.deriveCustomOpenBotTokens
import com.ombhrum.fabushi.telegram.evaluateCommunityPostPolicy
import com.ombhrum.fabushi.telegram.evaluateCommunityQuoteHider
import com.ombhrum.fabushi.telegram.evaluateRedirectedDownloadResponse
import com.ombhrum.fabushi.telegram.filterMessageInlineKeyboard
import com.ombhrum.fabushi.telegram.filterPublicCatalogItems
import com.ombhrum.fabushi.telegram.fnv1aUtf1632
import com.ombhrum.fabushi.telegram.formatBillingCents
import com.ombhrum.fabushi.telegram.formatQueueSteerRefusalLabel
import com.ombhrum.fabushi.telegram.isAllowedExternalDeepLinkScheme
import com.ombhrum.fabushi.telegram.isDangerousExecutableDownload
import com.ombhrum.fabushi.telegram.isPublicCatalogEntry
import com.ombhrum.fabushi.telegram.isSafeInChatBrowserUrl
import com.ombhrum.fabushi.telegram.isZeroOrNegativeBalance
import com.ombhrum.fabushi.telegram.nearestAvatarHue
import com.ombhrum.fabushi.telegram.optNonNullString
import com.ombhrum.fabushi.telegram.optNullableString
import com.ombhrum.fabushi.telegram.parseCatalogMusicTrack
import com.ombhrum.fabushi.telegram.parseCommunityEmbed
import com.ombhrum.fabushi.telegram.parseCommunityRichTextSpans
import com.ombhrum.fabushi.telegram.parseMarkdownBlocks
import com.ombhrum.fabushi.telegram.partitionPinnedChatsGrid
import com.ombhrum.fabushi.telegram.plushFailedShakeDeg
import com.ombhrum.fabushi.telegram.processComposerInputChange
import com.ombhrum.fabushi.telegram.readableChatBackgroundHex
import com.ombhrum.fabushi.telegram.resolveAdaptiveShellLayout
import com.ombhrum.fabushi.telegram.resolveAllowanceRingSpec
import com.ombhrum.fabushi.telegram.resolveChatBubbleColors
import com.ombhrum.fabushi.telegram.resolveTelegramPalette
import com.ombhrum.fabushi.telegram.resolveWashedBackdropColor
import com.ombhrum.fabushi.telegram.shouldShowShellBackgroundTasksBar
import com.ombhrum.fabushi.telegram.smallSizeEyeScale
import com.ombhrum.fabushi.telegram.stableIndex
import com.ombhrum.fabushi.telegram.timelineItemKey
import com.ombhrum.fabushi.telegram.truncateUtf16SurrogateSafe
import com.ombhrum.fabushi.telegram.validateAutoRechargeSave
import com.ombhrum.fabushi.telegram.validateRoutineCronInterval
import com.ombhrum.fabushi.telegram.wcagContrastRatio
import com.ombhrum.fabushi.telegram.workingBallHopSample
import com.wangzan101.mika.core.action.ConfirmChoice
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.run.ChannelInput
import com.wangzan101.mika.core.run.ChannelInputSink
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import java.io.File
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
 * Tier 2 — Boundary Value Analysis, Corner Cases, `E01`–`E20`, `G6` ART Null Coercion,
 * Anti-Fake Guards, `AND-GD-01..05` Security Probes & Layer-4 Negative Binary Verifier Tests
 * (EXACT 60 Concrete Opaque-Box Tests: `T2-FA01-01` .. `T2-FA10-06`, 6 per Feature Area).
 */
class E2eV260Tier2BoundaryAndCornerTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    // ========================================================================
    // FA01 Boundaries — E01, E02, E03, E18, Clamping, Light Contrast (6)
    // ========================================================================

    @Test
    fun t2_FA01_01_custom_theme_css_injection_and_oversized_fallback_e01() {
        val baseSlots = mapOf(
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
        val hostileMaps = listOf(
            baseSlots + ("canvas" to "#1a1a1a; background: url(javascript:alert(1))"),
            baseSlots + ("accent" to "expression(alert(1))"),
            baseSlots - "danger",
            baseSlots + ("surface" to "#gggggg"),
            baseSlots + ("border" to "#-12345"),
        )
        for (slots in hostileMaps) {
            val derived = deriveCustomOpenBotTokens(slots, "dark")
            assertFalse("Hostile custom theme MUST fall back fail-closed: $slots", derived.isCustom)
            assertEquals(OPENBOT_DARK_TOKEN_SET.tokens["--openbot-bg-canvas"], derived.tokens["--openbot-bg-canvas"])
            assertEquals(SAFE_FALLBACK_CANVAS_HEX, derived.tokens["--openbot-bg-canvas"])
        }

        // Also validate via real JNI theme.validateCustomJson including >64KiB oversized payload
        E2eViewModelFixture().use { fx ->
            val oversized = """{"id":"big","name":"Big","canvas":"#1a1a1a","pad":"${"x".repeat(70_000)}"}"""
            val inputs = hostileMaps.map { JSONObject(it).put("id", "bad").put("name", "Bad").toString() } + oversized
            for (raw in inputs) {
                val res = fx.vm.validateCustomThemeJson(raw).getOrThrow()
                assertFalse("JNI validateCustomThemeJson must reject hostile payload", res.getBoolean("valid"))
                assertEquals("#1a1a1a", res.getString("fallbackCanvas"))
            }
        }
    }

    @Test
    fun t2_FA01_02_backdrop_legacy_aliases_unknown_and_reduced_motion_freeze_e02() {
        assertEquals(OpenBotBackdropScene.JELLYFISH, OpenBotBackdropScene.fromWire("forest"))
        assertEquals(OpenBotBackdropScene.SUNSET, OpenBotBackdropScene.fromWire("city"))
        assertEquals(OpenBotBackdropScene.SNOWFALL, OpenBotBackdropScene.fromWire("snow"))
        assertEquals(OpenBotBackdropScene.FIREFLIES, OpenBotBackdropScene.fromWire("desert"))
        assertEquals(OpenBotBackdropScene.NONE, OpenBotBackdropScene.fromWire("nonexistent_scene"))
        assertEquals(OpenBotBackdropScene.NONE, OpenBotBackdropScene.fromWire(null))

        assertEquals(42.0f, BACKDROP_STILL_TIME, 0.0001f)
        assertEquals(0f, calmCenterAlphaAt(Float.NaN), 0.0001f)
        assertEquals(0f, calmCenterAlphaAt(Float.POSITIVE_INFINITY), 0.0001f)
        assertTrue(calmCenterAlphaAt(0.62f) >= 0.50f)

        // reducedMotion freezes Working3Balls cleanly at nowMs <= 0L
        val frozen = workingBallHopSample(0L, 1, 7f)
        assertEquals(0f, frozen.first, 0.0001f)
        assertEquals(7f, frozen.second, 0.0001f)
        assertEquals(7f, frozen.third, 0.0001f)
    }

    @Test
    fun t2_FA01_03_plush_avatar_edge_seeds_empty_int_min_surrogate_and_legacy_goutte_e03() {
        // Exact unsigned FNV-1a offset basis for empty string (zero fallback substitution)
        assertEquals(0x811c9dc5u, fnv1aUtf1632(""))
        assertEquals(Int.MIN_VALUE, "polygenelubricants".hashCode())
        val idxMin = stableIndex("polygenelubricants", 13)
        assertTrue("stableIndex must never return negative or out of range: $idxMin", idxMin in 0 until 13)
        val surrogateShape = PlushShape.seededFor("🌸🍑")
        assertNotEquals(PlushShape.GOUTTE, surrogateShape)
        assertEquals(PlushShape.GOUTTE, PlushShape.parseOrNull("goutte"))
        assertFalse(PlushShape.GOUTTE in PlushShape.SELECTABLE)

        // Non-finite numeric guards
        assertEquals(1.0f, smallSizeEyeScale(Float.NaN), 0.0001f)
        assertEquals(1.30f, smallSizeEyeScale(16f), 0.0001f)
        assertEquals(0.0, plushFailedShakeDeg(Double.NaN), 0.0001)
        assertEquals(0.0, plushFailedShakeDeg(0.85), 0.0001)
    }

    @Test
    fun t2_FA01_04_bot_avatar_editor_draft_cancel_dismiss_leaves_live_untouched_e18() {
        MockGpuiTelegramServer().use { server ->
            server.seedBot(
                MockGpuiTelegramServer.MockBot(
                    botUserId = 914L,
                    ownerUserId = 1L,
                    agentId = "agent-muse-914",
                    username = "MuseBot",
                    displayName = "MuseBot",
                    botToken = "tok_muse_914",
                    avatarShape = "squircle",
                    avatarColor = "blue",
                    companionChatId = 914L,
                ),
            )
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                val hydrated = awaitState(fx.vm, description = "MuseBot loaded") { st ->
                    st.fabushiBots.any { it.agentId == "agent-muse-914" }
                }
                val live = hydrated.fabushiBots.first { it.agentId == "agent-muse-914" }
                server.clearRecordedRequests()

                // Mutate isolated draft, then simulate Cancel & Dismiss (never calling patchFabushiBot)
                val savedDraft = BotAvatarEditorDraft.fromSaved(live.username, live.avatarShape, live.avatarColor, live.avatarExpression)
                val mutated = savedDraft
                    .withShape(PlushShape.CARRE)
                    .withColorChoice("red")
                    .withCustomHex("#FF0000")
                assertTrue(mutated.hasUnsavedChanges(savedDraft))

                // Live bot remains strictly squircle/blue and 0 server PATCH requests occurred
                val stillLive = fx.vm.state.value.fabushiBots.first { it.agentId == "agent-muse-914" }
                assertEquals("squircle", stillLive.avatarShape)
                assertEquals("blue", stillLive.avatarColor)
                assertTrue(server.recordedRequests.none { it.method == "PATCH" })

                // Reopening editor starts fresh from live state (stale draft cleared)
                val reopened = BotAvatarEditorDraft.fromSaved(stillLive.username, stillLive.avatarShape, stillLive.avatarColor, stillLive.avatarExpression)
                assertEquals(PlushShape.SQUIRCLE, reopened.shape)
                assertFalse(reopened.hasUnsavedChanges(savedDraft))
            }
        }
    }

    @Test
    fun t2_FA01_05_theme_bounds_clamping_invalid_preset_and_invalid_hex_fallback() {
        val low = TelegramThemeSettings(bubbleCornerRadiusDp = -10, messageFontSizeSp = 0, backdropStrength = -2f)
        val high = TelegramThemeSettings(bubbleCornerRadiusDp = 100, messageFontSizeSp = 999, backdropStrength = 5f)
        assertEquals(4f, low.boundedCornerDp.value, 0.01f)
        assertEquals(18f, high.boundedCornerDp.value, 0.01f)
        assertEquals(12f, low.boundedFontSp.value, 0.01f)
        assertEquals(22f, high.boundedFontSp.value, 0.01f)
        assertEquals(0f, low.boundedBackdropStrength, 0.001f)
        assertEquals(1f, high.boundedBackdropStrength, 0.001f)

        assertEquals(SAFE_FALLBACK_CANVAS_HEX, readableChatBackgroundHex("#12Z", isDark = true))
        assertNull(nearestAvatarHue("#808080")) // neutral grey
        assertNull(nearestAvatarHue("#-12345")) // signed hex rejected
        assertNull(nearestAvatarHue("#AABBCCDD")) // 8-digit hex rejected

        // Invalid persisted theme preset wire falls back safely to APPLE_DAY on startup
        val app = TestFabushiApplication()
        app.telegramPrefs().edit().putString("theme_preset", "ULTRA_INVALID_MODE").commit()
        try {
            E2eViewModelFixture(app = app, deleteRootDirOnClose = false).use { fx ->
                assertEquals(TelegramThemePreset.APPLE_DAY, fx.vm.state.value.themeSettings.preset)
            }
        } finally {
            app.cleanup()
        }
    }

    @Test
    fun t2_FA01_06_apple_day_and_classic_anti_white_on_white_extreme_see_through_oracle() {
        val lightModes = listOf(TelegramThemePreset.APPLE_DAY, TelegramThemePreset.CLASSIC_GREEN)
        val scenes = listOf(
            OpenBotBackdropScene.POND,
            OpenBotBackdropScene.JELLYFISH,
            OpenBotBackdropScene.SUNSET,
            OpenBotBackdropScene.SNOWFALL,
            OpenBotBackdropScene.FIREFLIES,
            OpenBotBackdropScene.COAST,
        )
        for (mode in lightModes) {
            val palette = resolveTelegramPalette(
                TelegramThemeSettings(
                    preset = mode,
                    chatDetails = ChatDetailPreferences(seeThroughBubbles = true),
                ),
            )
            assertNotEquals(palette.topBarBackground, palette.topBarActionColor)
            assertTrue(
                "topBarActionColor contrast < 3.0 for $mode",
                wcagContrastRatio(palette.topBarActionColor, palette.topBarBackground) >= 3.0,
            )
            if (mode == TelegramThemePreset.APPLE_DAY) {
                assertNotEquals(Color.White, palette.topBarActionColor)
            }
            assertNotEquals(Color.White, palette.searchCursorColor)
            assertNotEquals(palette.outgoingBubble, palette.outgoingText)
            for (scene in scenes) {
                val washed = resolveWashedBackdropColor(scene, isDark = false, strength = 0.85f, u = 0.62f)
                for (preset in OPENBOT_CHAT_COLOR_PRESETS) {
                    val (bg, fg) = resolveChatBubbleColors(Color(preset.argb), washed, isDark = false, seeThrough = true)
                    val ratio = wcagContrastRatio(fg, bg.compositeOver(washed))
                    assertTrue(
                        "Contrast collapsed for $mode/$scene/${preset.id}: $ratio",
                        ratio >= 4.5,
                    )
                }
            }
        }
    }

    // ========================================================================
    // FA02 Boundaries — E17, E20, Zero-Plaintext WAL, Fail-Closed E2EE (6)
    // ========================================================================

    @Test
    fun t2_FA02_01_stale_in_flight_http_callback_discarded_after_rapid_account_switch_e17() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(1011L, 1L, "Alice Delayed Chat"))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server, "alice", "password123")
                fx.vm.addAccount("Bob", "", "@bob")
                val accountsState = awaitState(fx.vm, description = "2 accounts present") { it.accounts.size >= 2 }
                val bobAccId = accountsState.accounts.last().id

                // Inject out-of-lock 450ms delay on GET /api/v1/chats for alice's refresh
                server.addFault(
                    FaultRule(
                        method = "GET",
                        pathPrefix = "/api/v1/chats",
                        status = 0,
                        delayMs = 450L,
                        remainingHits = AtomicInteger(1),
                    ),
                )
                val genBefore = fx.vm.currentGenerationForTest()
                fx.vm.refreshAllFromHost()
                // Immediately switch account while alice's delayed response is in flight
                fx.vm.switchAccount(bobAccId)
                awaitState(fx.vm, description = "generation advanced & active account is bob") {
                    it.activeAccountId == bobAccId && fx.vm.currentGenerationForTest() > genBefore
                }
                Thread.sleep(600L)
                // Stale generation remained fenced; active account stays bob
                assertEquals(bobAccId, fx.vm.state.value.activeAccountId)
            }
        }
    }

    @Test
    fun t2_FA02_02_wrong_passcode_rejection_and_fail_closed_cold_restart_lockout() {
        MockGpuiTelegramServer().use { server ->
            val rootApp = TestFabushiApplication()
            try {
                E2eViewModelFixture(app = rootApp, preseedEndpoint = server.baseUrl, deleteRootDirOnClose = false).use { fx1 ->
                    fx1.loginAndConnect(server)
                    fx1.vm.configurePasscode("908172")
                    awaitState(fx1.vm, description = "passcode set") { it.passcodeConfigured }
                    fx1.vm.lockAppNow()
                    awaitState(fx1.vm, description = "locked") { it.passcodeLocked }

                    for (badPin in listOf("", "000000", "908173")) {
                        val res = runBlocking { fx1.vm.verifyPasscode(badPin) }
                        assertFalse("Wrong PIN '$badPin' MUST be rejected", res)
                        assertTrue(fx1.vm.state.value.passcodeLocked)
                    }
                }

                // Cold restart without unlocking MUST remain locked fail-closed
                E2eViewModelFixture(
                    app = rootApp.coldRestartApp(preservePrefs = true),
                    preseedEndpoint = server.baseUrl,
                    expectAuthenticated = true,
                    deleteRootDirOnClose = false,
                ).use { fx2 ->
                    assertTrue("Passcode lock MUST persist across cold restart", fx2.vm.state.value.passcodeLocked)
                }
            } finally {
                rootApp.cleanup()
            }
        }
    }

    @Test
    fun t2_FA02_03_e2ee_fail_closed_when_server_returns_501_zero_local_simulation() {
        MockGpuiTelegramServer().use { server ->
            server.e2eeSupported = false
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.refreshE2eeStatus()
                val st = awaitState(fx.vm, description = "e2ee unsupported") { it.e2eeStatus.checked }
                assertFalse(st.e2eeStatus.supported)
                assertFalse(st.e2eeStatus.available)
                assertFalse(st.e2eeStatus.serverBacked)

                val secretChatsBefore = fx.vm.state.value.chats.count { it.isSecretChat }
                val statusCallsBefore = server.recordedRequests.count {
                    it.path == "/api/v1/e2ee/prekeys/count" || it.path == "/api/v1/e2ee/status"
                }
                fx.vm.createSecretChat("bob")
                awaitCondition(description = "createSecretChat re-checked 501 e2ee prekeys/status and failed closed") {
                    server.recordedRequests.count {
                        it.path == "/api/v1/e2ee/prekeys/count" || it.path == "/api/v1/e2ee/status"
                    } > statusCallsBefore
                }
                awaitState(fx.vm, description = "e2eeStatus marked unsupported_by_server") {
                    it.e2eeStatus.status == "unsupported_by_server" && !it.e2eeStatus.supported
                }
                assertTrue(
                    "Fail-closed 501 MUST NOT call /secret-chats/init",
                    server.recordedRequests.none { it.path == "/api/v1/secret-chats/init" },
                )
                assertEquals(
                    "Fail-closed 501 MUST NOT fabricate local secret chat",
                    secretChatsBefore,
                    fx.vm.state.value.chats.count { it.isSecretChat },
                )
            }
        }
    }

    @Test
    fun t2_FA02_04_sanitized_error_1000_char_utf8_boundary_and_all_secret_classes_e20() {
        E2eViewModelFixture().use { fx ->
            val longInput = "A".repeat(996) + "🌸禅意" + "B".repeat(2_500)
            val truncated = fx.vm.sanitizeDiagnosticError(longInput, maxChars = 1000)
            val codePoints = truncated.codePointCount(0, truncated.length)
            assertTrue("Truncated error > 1000 Unicode chars: $codePoints", codePoints <= 1000)
            assertFalse(Character.isHighSurrogate(truncated.last()))

            val multiSecret = "https://admin:super_secret_pw@proxy.local:8080/v1?token=secret_tok_99&api_key=sk-live-secret999&access_token=abc_tok " +
                "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload_xyz.sig X-Api-Key: fb_sk_live_000111222"
            val clean = fx.vm.sanitizeDiagnosticError(multiSecret)
            for (needle in listOf("super_secret_pw", "secret_tok_99", "sk-live-secret999", "abc_tok", "eyJhbGciOi", "fb_sk_live_000111222")) {
                assertFalse("Leaked secret '$needle' in '$clean'", clean.contains(needle))
            }
        }
    }

    @Test
    fun t2_FA02_05_zero_plaintext_wal_and_prefs_forensics_auth_passcode_vault_card() {
        MockGpuiTelegramServer().use { server ->
            server.seedUser(MockGpuiTelegramServer.MockUser(55L, "vaultuser", "VaultUser", password = "S3cr3tPass_v260!"))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server, "vaultuser", "S3cr3tPass_v260!")
                fx.vm.configurePasscode("739184")
                awaitState(fx.vm, description = "passcode configured") { it.passcodeConfigured }
                fx.vm.upsertLocalCard(
                    chatId = 905L,
                    cardKind = "VaultLogin",
                    payloadJson = JSONObject()
                        .put("site", "vault.example")
                        .put("password", "VaultSecret_999")
                        .put("hasTotp", true),
                    cardId = "card_vault_forensics",
                )
                awaitState(fx.vm, description = "vault card saved") {
                    it.localCardsByChat[905L]?.any { c -> c.cardId == "card_vault_forensics" } == true
                }
                assertNoPlaintextSecretsOnDisk(fx, "S3cr3tPass_v260!", "739184", "VaultSecret_999")
            }
        }
    }

    @Test
    fun t2_FA02_06_offline_closed_loopback_failover_sanitized_without_hang_e20() {
        val deadUrl = MockGpuiTelegramServer.closedLoopbackUrl()
        E2eViewModelFixture(preseedEndpoint = deadUrl).use { fx ->
            fx.vm.loginWithPassword("alice", "password123")
            val st = awaitState(fx.vm, timeoutMs = 8_000L, description = "offline login failed closed") { snap ->
                !snap.isAuthenticating && !snap.isAuthenticated && (!snap.authError.isNullOrBlank() || !snap.toastBanner.isNullOrBlank())
            }
            assertFalse(st.isAuthenticated)
            val errText = st.authError ?: st.toastBanner.orEmpty()
            assertTrue(errText.length <= 1000)

            // Local resilience RPCs still work cleanly without lock poisoning
            val attempt = fx.vm.nextResilienceAttempt("offline:scope")
            assertNotNull(attempt)
            assertTrue(fx.vm.checkResilienceAttempt("offline:scope", attempt!!.first, attempt.second))
        }
    }

    // ========================================================================
    // FA03 Boundaries — E17 Rapid Switch, 699/700dp, G6 ART Null, Search (6)
    // ========================================================================

    @Test
    fun t2_FA03_01_rapid_chat_switch_a_b_c_discards_delayed_history_from_a_e17() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(101L, 1L, "Chat A"))
            server.seedChat(MockGpuiTelegramServer.MockChat(102L, 1L, "Chat B"))
            server.seedChat(MockGpuiTelegramServer.MockChat(103L, 1L, "Chat C"))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(1L, 101L, 2L, "A", "Msg only in A", dateMs = 1_000L))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(2L, 102L, 2L, "B", "Msg only in B", dateMs = 2_000L))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(3L, 103L, 2L, "C", "Msg only in C", dateMs = 3_000L))

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                server.addFault(
                    FaultRule(
                        method = "GET",
                        pathPrefix = "/api/v1/chats/101/messages",
                        status = 0,
                        delayMs = 450L,
                        remainingHits = AtomicInteger(1),
                    ),
                )
                fx.vm.openChat("101")
                fx.vm.openChat("102")
                fx.vm.openChat("103")
                awaitState(fx.vm, description = "chat 103 loaded") {
                    it.activeChatId == "103" && it.messagesByChat["103"]?.any { m -> m.text == "Msg only in C" } == true
                }
                Thread.sleep(600L)
                assertEquals("103", fx.vm.state.value.activeChatId)
                assertTrue(fx.vm.state.value.messagesByChat["103"]!!.all { it.conversationId == "103" })
                assertFalse(fx.vm.state.value.messagesByChat["103"]!!.any { it.text.contains("only in A") })
            }
        }
    }

    @Test
    fun t2_FA03_02_width_boundary_699dp_vs_700dp_exact_adaptive_split_threshold() {
        val compact = resolveAdaptiveShellLayout(699, TelegramSubScreen.CHAT, TelegramSettingsPage.OVERVIEW)
        val tablet = resolveAdaptiveShellLayout(700, TelegramSubScreen.CHAT, TelegramSettingsPage.OVERVIEW)
        assertFalse(compact.isTablet)
        assertFalse(compact.showWideSplitPane)
        assertFalse(compact.showTabletNavigationRail)
        assertTrue(tablet.isTablet)
        assertTrue(tablet.showWideSplitPane)
        assertTrue(tablet.showTabletNavigationRail)
        assertFalse(tablet.showPhoneBottomBar)
    }

    @Test
    fun t2_FA03_03_ws_unknown_chat_art_emulating_json_null_coercion_g6() {
        val rawMsgJson = ArtEmulatingJSONObject(
            """
            {
              "id": 9981,
              "chat_id": 998,
              "sender_id": 2,
              "sender_name": null,
              "avatar_url": null,
              "reply_to_id": null,
              "topic_id": null,
              "text": "Safe payload with nulls",
              "content_type": "text",
              "date_ms": 1733000000000
            }
            """.trimIndent(),
        )
        assertEquals("null", rawMsgJson.optString("sender_name")) // prove ArtEmulatingJSONObject works!

        E2eViewModelFixture().use { fx ->
            val parsed = fx.vm.parseServerMessageJson(rawMsgJson, chatId = "998", myUid = 1L, readOutboxMaxId = 0L)
            assertNotNull(parsed)
            assertNotEquals("null", parsed!!.senderName)
            assertNotEquals("null", parsed.topicId)
            assertNotEquals("null", parsed.mediaFileName)

            val wsFrame = ArtEmulatingJSONObject(
                wsUpdateFrame(
                    "NewMessage",
                    JSONObject().put("chat_id", 998L).put("message", rawMsgJson),
                ),
            )
            fx.vm.handleWsServerFrame(wsFrame, fx.vm.currentGenerationForTest())
            val chat998 = fx.vm.state.value.chats.firstOrNull { it.id == "998" }
            assertNotNull(chat998)
            assertNotEquals("null", chat998!!.title)
            assertFalse(chat998.title.equals("null", ignoreCase = true))
            assertEquals(1, chat998.unreadCount)
        }
    }

    @Test
    fun t2_FA03_04_in_chat_search_boundary_zero_matches_single_match_wrap_and_reset() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(304L, 1L, "SearchBounds"))
            for (i in 1..5) {
                server.seedMessage(MockGpuiTelegramServer.MockMessage(i.toLong(), 304L, 2L, "Bob", if (i == 3) "unique_needle" else "filler $i", dateMs = i * 1000L))
            }
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("304")
                awaitState(fx.vm, description = "5 messages hydrated") { (it.messagesByChat["304"]?.size ?: 0) == 5 }

                // Zero matches: no crash on next/prev, full timeline preserved
                fx.vm.setInChatSearch(true, "zzz_no_match_zzz")
                assertEquals(5, fx.vm.state.value.messagesByChat["304"]?.size)
                assertTrue(fx.vm.state.value.inChatSearchState.matchedMessageIds.isEmpty())
                assertNull(fx.vm.state.value.inChatSearchState.activeMatchMessageId)
                fx.vm.nextInChatSearchMatch()
                fx.vm.prevInChatSearchMatch()
                assertNull(fx.vm.state.value.inChatSearchState.activeMatchMessageId)

                // Single match wraps cleanly at index 0
                fx.vm.setInChatSearch(true, "unique_needle")
                assertEquals(listOf("3"), fx.vm.state.value.inChatSearchState.matchedMessageIds)
                assertEquals(0, fx.vm.state.value.inChatSearchState.activeMatchIndex)
                fx.vm.nextInChatSearchMatch()
                assertEquals(0, fx.vm.state.value.inChatSearchState.activeMatchIndex)
                fx.vm.prevInChatSearchMatch()
                assertEquals(0, fx.vm.state.value.inChatSearchState.activeMatchIndex)

                // Clearing resets cleanly
                fx.vm.setInChatSearch(false, "")
                assertFalse(fx.vm.state.value.inChatSearchActive)
                assertEquals("", fx.vm.state.value.inChatSearchQuery)
            }
        }
    }

    @Test
    fun t2_FA03_05_global_search_cjk_regex_sql_metacharacters_under_server_500() {
        val specialQuery = "法布施 [.*+?^$()] ' OR 1=1 --"
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(305L, 1L, "SpecialSearch"))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(1L, 305L, 2L, "Bob", "Matched $specialQuery ok", dateMs = 1_000L))
            server.addFault(FaultRule(method = "GET", pathPrefix = "/api/v1/search/messages", status = 500))

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("305")
                awaitState(fx.vm, description = "msg loaded") { it.messagesByChat["305"]?.isNotEmpty() == true }
                // Must not throw PatternSyntaxException or crash on server 500
                fx.vm.setInChatSearch(true, specialQuery)
                assertEquals(listOf("1"), fx.vm.state.value.inChatSearchState.matchedMessageIds)

                fx.vm.setGlobalSearch(true, specialQuery, GlobalSearchFilter.CHATS)
                awaitCondition(description = "server search 500 hit") {
                    server.recordedRequests.any { it.path == "/api/v1/search/messages" }
                }
                assertEquals(specialQuery, fx.vm.state.value.globalSearchQuery)
            }
        }
    }

    @Test
    fun t2_FA03_06_folder_tabs_pinned_grid_and_shell_background_task_bar_boundaries() {
        assertEquals(6, TelegramFolderFilter.DEFAULT_BUILT_IN_TABS.size)
        val botChat = TelegramChatItem("b1", "Bot", "", "", "10:00", ConversationKind.DIRECT, isBot = true, isPinned = true)
        val groupChat = TelegramChatItem("g1", "Group", "", "", "10:00", ConversationKind.GROUP, isPinned = false)
        val botsTab = TelegramFolderFilter.DEFAULT_BUILT_IN_TABS.first { it.id == "bots" }
        assertTrue(TelegramFolderFilter.matches(botsTab, botChat))
        assertFalse(TelegramFolderFilter.matches(botsTab, groupChat))

        val grid = partitionPinnedChatsGrid(listOf(botChat, groupChat))
        assertTrue(grid.centeredSingleRow)
        assertEquals(listOf("b1"), grid.rows.flatten().map { it.id })

        val activeTask = listOf(BackgroundTaskItem("t1", "b1", "Running", status = BackgroundTaskStatus.RUNNING))
        val phoneHome = resolveAdaptiveShellLayout(412, TelegramSubScreen.HOME, TelegramSettingsPage.OVERVIEW)
        val phoneChat = resolveAdaptiveShellLayout(412, TelegramSubScreen.CHAT, TelegramSettingsPage.OVERVIEW)
        val tabletChat = resolveAdaptiveShellLayout(900, TelegramSubScreen.CHAT, TelegramSettingsPage.OVERVIEW)
        assertTrue(shouldShowShellBackgroundTasksBar(phoneHome, TelegramSubScreen.HOME, activeTask))
        assertFalse(shouldShowShellBackgroundTasksBar(phoneChat, TelegramSubScreen.CHAT, activeTask))
        assertFalse(shouldShowShellBackgroundTasksBar(tabletChat, TelegramSubScreen.CHAT, activeTask))
    }

    // ========================================================================
    // FA04 Boundaries — E04, E05, E06, Anti-Fake Video/Voice, Pathological MD (6)
    // ========================================================================

    @Test
    fun t2_FA04_01_long_message_20000_vs_20001_utf16_auto_collapse_surrogate_safe_e04() {
        // Exact 20,000 UTF-16 code units MUST NOT auto-collapse
        assertNull(computeCollapsedMessagePreview("a".repeat(20_000)))

        // 20,001 UTF-16 code units with newline at 2,100 snaps cleanly to newline
        val withNewline = "a".repeat(2_100) + "\n" + "b".repeat(17_900)
        assertEquals(20_001, withNewline.length)
        val snapPreview = computeCollapsedMessagePreview(withNewline)
        assertNotNull(snapPreview)
        assertTrue(snapPreview!!.previewText.length <= 3_000)
        assertEquals(2_100, snapPreview.previewText.length)
        assertFalse(Character.isHighSurrogate(snapPreview.previewText.last()))

        // 20,001 UTF-16 code units with surrogate emoji "🌸" straddling index 2,999..3,000 (no newlines)
        val surrogateEdge = "a".repeat(2_999) + "🌸" + "b".repeat(17_000)
        assertEquals(20_001, surrogateEdge.length)
        val surrPreview = computeCollapsedMessagePreview(surrogateEdge)
        assertNotNull(surrPreview)
        assertTrue(surrPreview!!.previewText.length <= 3_000)
        assertFalse("Preview MUST NOT end with orphan high surrogate!", Character.isHighSurrogate(surrPreview.previewText.last()))
    }

    @Test
    fun t2_FA04_02_media_only_blank_text_preservation_and_timeline_keys_e05() {
        val msgs = listOf(
            TelegramMessageItem("m1", "500", "2", "Bob", "", contentType = "photo", outgoing = false, time = "10:00", timestampMs = 1_733_000_000_000L, mediaBlobId = "p1", mediaSizeBytes = 1024),
            TelegramMessageItem("m2", "500", "2", "Bob", "Multi-line caption\nLine 2\nLine 3", contentType = "document", outgoing = false, time = "10:01", timestampMs = 1_733_000_060_000L, mediaFileName = "spec.pdf", mediaSizeBytes = 2048),
            TelegramMessageItem("m3", "500", "2", "Bob", "", contentType = "video", outgoing = false, time = "10:02", timestampMs = 1_733_000_120_000L, mediaBlobId = "v1", mediaSizeBytes = 4096),
        )
        val timeline = buildTimelineItems(msgs, uiLanguage = "en")
        val keys = timeline.mapIndexed { idx, entry -> timelineItemKey(idx, entry) }
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(timeline.size >= 4) // date header + 3 media items preserved even when text is blank!
    }

    @Test
    fun t2_FA04_03_media_viewer_pan_edge_clamping_and_surrogate_truncation_e06() {
        // Extreme viewport and scale boundaries
        assertEquals(Offset.Zero, clampMediaPanOffset(Offset(999f, 999f), 2.5f, 0, 0))
        assertEquals(Offset.Zero, clampMediaPanOffset(Offset(999f, 999f), 1.0f, 320, 568))
        val edge = clampMediaPanOffset(Offset(5000f, -5000f), 3.0f, 320, 568)
        assertEquals(320f, edge.x, 0.5f)
        assertEquals(-568f, edge.y, 0.5f)
        assertEquals(1.0f, clampMediaZoomScale(-5f), 0.001f)
        assertEquals(5.0f, clampMediaZoomScale(99f), 0.001f)

        // Inline keyboard caps at max 8 columns per row
        val tenButtons = InlineKeyboardRow((1..10).map { InlineKeyboardButtonModel("b$it", "B$it", InlineKeyboardButtonKind.CALLBACK, "p$it") })
        val filtered = filterMessageInlineKeyboard(
            TelegramMessageItem("m", "1", "2", "Bot", "Hi", outgoing = false, time = "10:00", inlineKeyboard = listOf(tenButtons)),
        )
        assertEquals(8, filtered.first().boundedButtons.size)

        // Surrogate-safe truncation never splits emoji pair
        val trunc = truncateUtf16SurrogateSafe("abc🌸def", 4)
        assertFalse(Character.isHighSurrogate(trunc.last()))
    }

    @Test
    fun t2_FA04_04_anti_fake_round_video_note_never_emits_zero_byte_mp4() {
        assertStaticCheckPassed("STATIC-NOFAKE-VIDEONOTE-01")
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(610L, 1L, "NoFakeVideo"))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("610")
                val beforeCount = fx.vm.state.value.messagesByChat["610"]?.size ?: 0
                if (fx.vm.state.value.recordingState.mode != ComposerRecordMode.ROUND_VIDEO_NOTE) {
                    fx.vm.toggleComposerRecordMode()
                }
                assertEquals(ComposerRecordMode.ROUND_VIDEO_NOTE, fx.vm.state.value.recordingState.mode)
                fx.vm.startVoiceOrVideoRecording()
                fx.vm.finishAndSendRecording("610")
                Thread.sleep(150L)

                val msgs = fx.vm.state.value.messagesByChat["610"].orEmpty()
                assertEquals("Zero 0-byte fake round video notes may be appended", beforeCount, msgs.size)
                assertTrue(msgs.none { it.text.contains("圆形视频消息") || (it.contentType == "videoNote" && it.mediaSizeBytes == 0) })
                assertTrue(!fx.vm.state.value.toastBanner.isNullOrBlank())
            }
        }
    }

    @Test
    fun t2_FA04_05_anti_fake_remote_voice_playback_404_fails_honestly_no_silent_ticker() {
        MockGpuiTelegramServer().use { server ->
            server.addFault(FaultRule(method = "GET", pathPrefix = "/api/v1/media/stream/", status = 404))
            server.addFault(FaultRule(method = "GET", pathPrefix = "/api/v1/media/download/", status = 404))
            server.addFault(FaultRule(method = "GET", pathPrefix = "/api/v1/media/", status = 404))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                val missingVoice = TelegramMessageItem(
                    id = "m_v404",
                    conversationId = "502",
                    senderId = "2",
                    senderName = "Bob",
                    text = "",
                    contentType = "voice",
                    outgoing = false,
                    time = "10:00",
                    durationSeconds = 10,
                    mediaBlobId = "v_missing",
                    mediaMimeType = "audio/mp4",
                )
                fx.vm.playOrToggleAudioMessage(missingVoice)
                val failed = awaitState(fx.vm, description = "404 voice fails honestly") { st ->
                    !st.audioPlayback.loading && !st.audioPlayback.error.isNullOrBlank()
                }
                Thread.sleep(350L)
                assertFalse(failed.audioPlayback.isPlaying)
                assertEquals(0f, fx.vm.state.value.audioPlayback.progressFraction, 0.0001f)
            }
        }
    }

    @Test
    fun t2_FA04_06_pathological_markdown_and_unsafe_links_stripped_in_bounded_time() {
        val pathological = buildString {
            repeat(50) { append("> ") }
            append("deeply nested\n\n")
            append("```kotlin\nunclosed fence\n")
            append("| a | b\n|---|\n| 1 |\n")
            append("-".repeat(10_000))
            append("\n\n[xss](javascript:alert(1)) [local](file:///etc/passwd) [ok](https://connect.ombhrum.com)")
        }
        val t0 = System.nanoTime()
        val blocks = parseMarkdownBlocks(pathological)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertTrue("Pathological markdown parse took ${elapsedMs}ms (>500ms)", elapsedMs < 500L)
        assertTrue(blocks.isNotEmpty())

        val allLinks = blocks.filterIsInstance<RichMarkdownBlock.Paragraph>()
            .flatMap { it.inlines }
            .filterIsInstance<RichInlineNode.Link>()
            .map { it.url }
        assertTrue(allLinks.none { it.startsWith("javascript:", true) || it.startsWith("file:", true) })
    }

    // ========================================================================
    // FA05 Boundaries — E07, E08, E09, Anti-Fake Compaction, Context Ring (6)
    // ========================================================================

    @Test
    fun t2_FA05_01_composer_caps_4000_vs_4001_paste_100000_limit_and_10_attachments_e07() {
        // Exact 4,000 stays inline
        val inline4000 = processComposerInputChange("", "a".repeat(4_000), 0, isEnglish = true)
        assertNull(inline4000.addedAttachment)
        assertEquals(4_000, inline4000.nextText.length)

        // 4,001 converts to pasted-text.txt
        val paste4001 = processComposerInputChange("keep ", "keep " + "a".repeat(4_001), 0, isEnglish = true)
        assertNotNull(paste4001.addedAttachment)
        assertEquals("pasted-text.txt", paste4001.addedAttachment!!.fileName)
        assertEquals("keep ", paste4001.nextText)

        // > 10 attachments rejected without wiping draft text
        val cappedAtt = processComposerInputChange("my draft", "my draft" + "b".repeat(4_100), COMPOSER_MAX_ATTACHMENTS, isEnglish = true)
        assertNull(cappedAtt.addedAttachment)
        assertEquals("my draft", cappedAtt.nextText)
        assertNotNull(cappedAtt.notice)

        // > 100,000 chars clamped surrogate-safely
        val over100k = processComposerInputChange("x".repeat(99_999), "x".repeat(99_999) + "🌸" + "y".repeat(50), 0, isEnglish = true)
        assertTrue(over100k.nextText.length <= COMPOSER_MAX_MESSAGE_CHARS)
        assertFalse(Character.isHighSurrogate(over100k.nextText.last()))
    }

    @Test
    fun t2_FA05_02_queue_steering_refused_explicitly_on_routine_run_e08() {
        assertEquals("Not steered · Routine run", formatQueueSteerRefusalLabel("routine-run", isZh = false))
        assertEquals("Not steered · Provider unsupported", formatQueueSteerRefusalLabel("provider-unsupported", isZh = false))
        assertNotEquals(
            formatQueueSteerRefusalLabel("routine-run", isZh = false),
            formatQueueSteerRefusalLabel("provider-unsupported", isZh = false),
        )

        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(620L, 1L, "RoutineBot", kind = "bot", isBot = true, peerUserId = 620L))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("620")
                server.pushWsEvent(
                    wsUpdateFrame(
                        "BotActivityChanged",
                        JSONObject().put("chat_id", 620L).put("bot_user_id", 620L).put("state", "routine_running").put("turn_kind", "routine-run"),
                    ),
                )
                awaitState(fx.vm, description = "chat 620 activeTurnKind == routine-run") { st ->
                    st.chats.firstOrNull { it.id == "620" }?.activeTurnKind == "routine-run"
                }

                fx.vm.enqueueBotMessage("620", "interrupt now")
                val qid = fx.vm.state.value.queuedMessagesByChat["620"]!!.first().id
                server.clearRecordedRequests()

                fx.vm.steerQueuedMessage("620", qid)
                val qItem = fx.vm.state.value.queuedMessagesByChat["620"]!!.first { it.id == qid }
                assertTrue(qItem.steerRefused)
                assertEquals("routine-run", qItem.steerRefusedReason)
                assertTrue(server.recordedRequests.none { it.path == "/api/v1/messages/send" })
            }
        }
    }

    @Test
    fun t2_FA05_03_fifo_queue_100_item_reorder_cap_and_edit_hold_via_jni_resilience() {
        val app = TestFabushiApplication()
        try {
            val host = MahayanaHost(app)
            try {
                // Enqueue 100 items -> reorder 100 succeeds
                val ids100 = JSONArray()
                for (i in 0 until 100) {
                    val id = "q_$i"
                    ids100.put(id)
                    host.request(
                        "resilience.queueStep",
                        JSONObject()
                            .put("scopeKey", "q_cap_test")
                            .put("nowMs", 1000L + i)
                            .put("event", JSONObject().put("kind", "enqueue").put("id", id).put("text", "m$i")),
                    )
                }
                val okReorder = host.request(
                    "resilience.queueStep",
                    JSONObject()
                        .put("scopeKey", "q_cap_test")
                        .put("nowMs", 2000L)
                        .put("event", JSONObject().put("kind", "reorder").put("orderedIds", ids100)),
                )
                assertTrue(okReorder.getJSONArray("effects").toString().contains("mutation_started"))

                // 101st item reorder exceeds QUEUE_REORDER_LIMIT (100) -> mutation_error
                ids100.put("q_100")
                val errReorder = host.request(
                    "resilience.queueStep",
                    JSONObject()
                        .put("scopeKey", "q_cap_test")
                        .put("nowMs", 2100L)
                        .put("event", JSONObject().put("kind", "reorder").put("orderedIds", ids100)),
                )
                assertTrue(errReorder.getJSONArray("effects").toString().contains("mutation_error"))

                // Routine-run steer refusal via JNI resilience.queueStep
                val steerRefused = host.request(
                    "resilience.queueStep",
                    JSONObject()
                        .put("scopeKey", "q_cap_test")
                        .put("nowMs", 2200L)
                        .put("activeTurnRoutine", true)
                        .put("event", JSONObject().put("kind", "steer").put("id", "q_0")),
                )
                val eval = steerRefused.getJSONObject("steerEvaluation")
                assertTrue(eval.getBoolean("steerRefused"))
                assertEquals("routine-run", eval.getString("fallbackReason"))
                assertEquals("Not steered", eval.getString("badgeLabel"))
                assertEquals("Routine run", eval.getString("tooltip"))
            } finally {
                host.close()
            }
        } finally {
            app.cleanup()
        }
    }

    @Test
    fun t2_FA05_04_anti_fake_context_compaction_server_500_fails_honestly_zero_024_drop() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(621L, 1L, "FailCompactBot", kind = "bot", isBot = true))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(1L, 621L, 1L, "Alice", "Real token context ".repeat(200), dateMs = 1_000L))
            server.addFault(FaultRule(method = "POST", pathPrefix = "/api/v1/chats/621/compact", status = 500))

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("621")
                awaitState(fx.vm, description = "chat 621 hydrated") { it.messagesByChat["621"]?.isNotEmpty() == true }
                val tokensBefore = fx.vm.resolveContextUsageForChat("621").usedTokens
                assertTrue(tokensBefore > 0L)

                fx.vm.compactChatContext("621")
                val failed = awaitState(fx.vm, description = "compaction FAILED on 500") {
                    it.contextUsageByChat["621"]?.compactionStatus == ContextCompactionStatus.FAILED
                }
                val usage = failed.contextUsageByChat["621"]!!
                assertEquals("Token count MUST stay untouched on server 500 (zero 0.24 fake drop)", tokensBefore, usage.usedTokens)
                assertFalse(usage.manualError.isNullOrBlank())
                assertTrue(failed.messagesByChat["621"].orEmpty().none { it.contentType == "context_compaction" })
            }
        }
    }

    @Test
    fun t2_FA05_05_compaction_preserves_tool_calls_reasoning_and_single_flight_lock_e09() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(622L, 1L, "ToolBot", kind = "bot", isBot = true))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(1L, 622L, 1L, "Alice", "Run tools ".repeat(120), dateMs = 1_000L))
            server.compactResultByChat[622L] = JSONObject()
                .put("compactionId", "cmp-sf-1")
                .put("beforeTokens", 40_000L)
                .put("afterTokens", 18_500L)
                .put("reportedByServer", true)

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("622")
                awaitState(fx.vm, description = "chat 622 loaded") { it.messagesByChat["622"]?.isNotEmpty() == true }

                // Deliver paired tool_calls_json + reasoning assistant turn via WS
                server.pushWsEvent(
                    wsUpdateFrame(
                        "NewMessage",
                        JSONObject()
                            .put("chat_id", 622L)
                            .put(
                                "message",
                                JSONObject()
                                    .put("id", 77L)
                                    .put("chat_id", 622L)
                                    .put("sender_id", 622L)
                                    .put("sender_name", "ToolBot")
                                    .put("text", "Tool result ready")
                                    .put("tool_calls_json", """[{"name":"read_file","ok":true}]""")
                                    .put("reasoning", "Verified build config")
                                    .put("date_ms", 2_000L),
                            ),
                    ),
                )
                awaitState(fx.vm, description = "tool message 77 present") {
                    it.messagesByChat["622"]?.any { m -> m.id == "77" && !m.toolCallsJson.isNullOrBlank() } == true
                }

                // Single-flight compaction lock under 300ms delay
                server.addFault(
                    FaultRule(
                        method = "POST",
                        pathPrefix = "/api/v1/chats/622/compact",
                        status = 0,
                        delayMs = 300L,
                        remainingHits = AtomicInteger(1),
                    ),
                )
                fx.vm.compactChatContext("622")
                fx.vm.compactChatContext("622")
                val done = awaitState(fx.vm, description = "single-flight compact completed") {
                    it.contextUsageByChat["622"]?.compactionStatus == ContextCompactionStatus.COMPLETED
                }
                assertEquals(1, server.recordedRequests.count { it.method == "POST" && it.path == "/api/v1/chats/622/compact" })
                val toolMsg = done.messagesByChat["622"]!!.first { it.id == "77" }
                assertTrue(toolMsg.toolCallsJson!!.contains("read_file"))
                assertEquals("Verified build config", toolMsg.reasoning)
            }
        }
    }

    @Test
    fun t2_FA05_06_context_ring_thresholds_quiet_normal_warning_danger_and_empty_chat_guard() {
        fun stateAt(used: Long, autoAt: Float? = 0.80f, paused: Boolean = false) = ContextUsageState(
            chatId = "test-ring",
            usedTokens = used,
            windowTokens = 1_000L,
            autoCompactAt = autoAt,
            autoCompactPaused = paused,
            nativeManaged = false,
        )
        assertEquals(ContextMeterLevel.QUIET, stateAt(499L).meterLevel)
        assertEquals(ContextMeterLevel.NORMAL, stateAt(500L).meterLevel)
        assertEquals(ContextMeterLevel.NORMAL, stateAt(699L).meterLevel)
        assertEquals(ContextMeterLevel.WARNING, stateAt(700L).meterLevel)
        assertEquals(ContextMeterLevel.DANGER, stateAt(900L, autoAt = null).meterLevel)
        assertEquals(ContextMeterLevel.DANGER, stateAt(900L, autoAt = 0.80f, paused = true).meterLevel)
        assertFalse(stateAt(0L).canCompactNow)

        // Empty chat refuses no-op compaction with 0 HTTP calls
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(623L, 1L, "EmptyBot", kind = "bot", isBot = true))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.openChat("623")
                server.clearRecordedRequests()
                fx.vm.compactChatContext("623")
                Thread.sleep(150L)
                assertEquals(0, server.recordedRequests.count { it.path.endsWith("/compact") })
            }
        }
    }

    // ========================================================================
    // FA06 Boundaries — E10, E11, E12, E14, G6, Anti-Fake Trace, Mika (6)
    // ========================================================================

    @Test
    fun t2_FA06_01_chat_plan_rejects_under_3_milestones_and_respects_user_toggle_e10() {
        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                // 2-milestone payload MUST be suppressed
                server.pushWsEvent(
                    wsUpdateFrame(
                        "ChatPlanUpdated",
                        JSONObject().put("chat_id", 709L).put(
                            "chat_plan",
                            JSONObject().put("plan_id", "p_small").put(
                                "steps",
                                JSONArray()
                                    .put(JSONObject().put("id", "1").put("text", "One").put("status", "done"))
                                    .put(JSONObject().put("id", "2").put("text", "Two").put("status", "pending")),
                            ),
                        ),
                    ),
                )
                Thread.sleep(200L)
                assertNull("Plans with < 3 milestones MUST NOT emit a ChatPlan card", fx.vm.state.value.chatPlansByChat[709L])

                // 3-milestone completed plan auto-collapses, then user manually re-expands it
                val done3 = JSONObject().put("plan_id", "p_big").put(
                    "steps",
                    JSONArray()
                        .put(JSONObject().put("id", "1").put("text", "One").put("status", "done"))
                        .put(JSONObject().put("id", "2").put("text", "Two").put("status", "done"))
                        .put(JSONObject().put("id", "3").put("text", "Three").put("status", "done")),
                )
                server.pushWsEvent(wsUpdateFrame("ChatPlanUpdated", JSONObject().put("chat_id", 709L).put("chat_plan", done3)))
                awaitState(fx.vm, description = "p_big auto-collapsed") { it.chatPlansByChat[709L]?.collapsed == true }

                fx.vm.toggleChatPlanCollapsed("709")
                assertFalse(fx.vm.state.value.chatPlansByChat[709L]!!.collapsed)

                // Subsequent update on same planId MUST respect explicit user expand override!
                server.pushWsEvent(wsUpdateFrame("ChatPlanUpdated", JSONObject().put("chat_id", 709L).put("chat_plan", done3)))
                Thread.sleep(200L)
                assertFalse("User explicit expand toggle MUST be honored", fx.vm.state.value.chatPlansByChat[709L]!!.collapsed)
            }
        }
    }

    @Test
    fun t2_FA06_02_anti_fake_turn_trace_missing_server_trace_stays_null_under_art_null_g6() {
        val raw = ArtEmulatingJSONObject(
            """{"id": 9101, "chat_id": 701, "sender_id": 2, "sender_name": "Bot", "text": "Plain reply without server trace", "turn_trace": null, "date_ms": 1733000000000}""",
        )
        E2eViewModelFixture().use { fx ->
            val msg = fx.vm.parseServerMessageJson(raw, "701", myUid = 1L, readOutboxMaxId = 0L)
            assertNotNull(msg)
            assertNull("Missing server turn_trace MUST stay strictly null", msg!!.turnTrace)
            assertNull(fx.vm.state.value.turnTracesByMessage["9101"])

            fx.vm.openTurnTraceSheet(msg)
            val modal = fx.vm.state.value.activeTraceModal
            assertNotNull(modal)
            assertTrue("Opening trace sheet without server spans MUST report unavailable=true", modal!!.unavailable)
            assertTrue(modal.spans.isEmpty())
            assertEquals(0L, modal.totalDurationMs())
        }
    }

    @Test
    fun t2_FA06_03_multi_takeover_local_cards_distinct_ids_and_preserved_across_history_reload_e11() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(710L, 1L, "TakeoverChat", kind = "bot", isBot = true))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(10L, 710L, 2L, "Bot", "Step 1", dateMs = 1_000L))
            server.seedMessage(MockGpuiTelegramServer.MockMessage(20L, 710L, 2L, "Bot", "Step 2", dateMs = 2_000L))

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.upsertLocalCard(710L, "BrowserLivePreview", JSONObject().put("url", "https://ex/1"), cardId = "card_tk_1", anchorRemoteMsgId = 10L)
                awaitState(fx.vm, description = "card_tk_1 present") { it.localCardsByChat[710L]?.size == 1 }
                fx.vm.updateLocalCardStatus(710L, "card_tk_1", "completed")
                awaitState(fx.vm, description = "card_tk_1 terminal") { it.localCardsByChat[710L]?.first()?.terminal == true }

                // Second takeover reusing card_tk_1 preserves card_tk_1 untouched and allocates distinct ID
                fx.vm.upsertLocalCard(710L, "BrowserLivePreview", JSONObject().put("url", "https://ex/2"), cardId = "card_tk_1", anchorRemoteMsgId = 20L)
                val withTwo = awaitState(fx.vm, description = "2 distinct takeover cards") { (it.localCardsByChat[710L]?.size ?: 0) == 2 }
                assertEquals("completed", withTwo.localCardsByChat[710L]!!.first { it.cardId == "card_tk_1" }.status)

                // Background history reload MUST NOT wipe local cards!
                fx.vm.openChat("710")
                awaitState(fx.vm, description = "remote history loaded") { (it.messagesByChat["710"]?.size ?: 0) == 2 }
                assertEquals(2, fx.vm.state.value.localCardsByChat[710L]?.size)
            }
        }
    }

    @Test
    fun t2_FA06_04_ask_ui_validation_bounds_and_secret_field_masking_stripping_e12() {
        val holdTooLow = AskUiBlockModel("c1", AskUiBlockKind.CONFIRM, "Confirm", confirmHoldMs = 399, options = listOf(AskUiOption("ok", "OK")))
        val holdTooHigh = AskUiBlockModel("c2", AskUiBlockKind.CONFIRM, "Confirm", confirmHoldMs = 3001, options = listOf(AskUiOption("ok", "OK")))
        val reservedId = AskUiBlockModel("_internal", AskUiBlockKind.CHOICE, "Bad", options = listOf(AskUiOption("a", "A")))
        val dupOpts = AskUiBlockModel("c3", AskUiBlockKind.CHOICE, "Dup", options = listOf(AskUiOption("a", "A"), AskUiOption("a", "A2")))

        assertTrue(AgentPayloadParsers.validateAskUiBlock(holdTooLow).isFailure)
        assertTrue(AgentPayloadParsers.validateAskUiBlock(holdTooHigh).isFailure)
        assertTrue(AgentPayloadParsers.validateAskUiBlock(reservedId).isFailure)
        assertTrue(AgentPayloadParsers.validateAskUiBlock(dupOpts).isFailure)

        val validForm = AskUiBlockModel(
            id = "form_vault",
            kind = AskUiBlockKind.FORM,
            title = "Login",
            fields = listOf(
                AskUiFormField("user", "username", "Username"),
                AskUiFormField("pw", "password", "Password", fieldType = "password", isSecret = true),
            ),
        )
        assertTrue(AgentPayloadParsers.validateAskUiBlock(validForm).isSuccess)
        val input = mapOf("username" to "alice", "password" to "MySecretPass#1")
        val masked = AgentPayloadParsers.maskSecretFields(input, validForm.fields)
        assertFalse(masked["password"].orEmpty().contains("MySecretPass#1"))
        val stripped = AgentPayloadParsers.stripSecretFields(input, validForm.fields)
        assertEquals("alice", stripped["username"])
        assertFalse(stripped.containsKey("password"))
    }

    @Test
    fun t2_FA06_05_multi_bot_8_hop_loop_halt_and_short_vs_long_watch_boundary_e14() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(720L, 1L, "LoopGroup", kind = "group"))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                for (hop in 1..9) {
                    server.pushWsEvent(
                        wsUpdateFrame(
                            "AgentHandoffEvent",
                            JSONObject()
                                .put("chat_id", 720L)
                                .put("from_agent", if (hop % 2 == 1) "@AlphaBot" else "@BetaBot")
                                .put("to_agent", if (hop % 2 == 1) "@BetaBot" else "@AlphaBot")
                                .put("hop", hop),
                        ),
                    )
                }
                val halted = awaitState(fx.vm, description = "8-hop loop guard triggered") { st ->
                    val floor = st.multiBotFloorByChat["720"]
                    floor != null && floor.isLoopHalted && floor.loopHops >= CHANNEL_ASSIGNMENT_LIMIT
                }
                assertTrue(halted.multiBotFloorByChat["720"]!!.isLoopHalted)
                fx.vm.resumeMultiBotFloorLoop("720")
                assertFalse(fx.vm.state.value.multiBotFloorByChat["720"]!!.isLoopHalted)
                fx.vm.stopMultiBotFloorLoop("720")
                val stopped = fx.vm.state.value.multiBotFloorByChat["720"]!!
                assertNull(stopped.currentSpeaker)
                assertEquals(0, stopped.loopHops)
                assertFalse(stopped.isLoopHalted)
            }
        }

        // ART null safety on TurnTrace / ChatPlan with null agent_name
        val nullAgentTrace = AgentPayloadParsers.parseTurnTraceJson(
            ArtEmulatingJSONObject("""{"agent_name": null, "spans": [{"id": "s1", "kind": "model", "label": "M", "start_ms": 0, "end_ms": 100}]}"""),
            messageId = "m_null_agent",
        )
        assertNotNull(nullAgentTrace)
        assertNotEquals("null", nullAgentTrace!!.agentName)
    }

    @Test
    fun t2_FA06_06_mika_bridge_negative_boundaries_blank_key_preserve_main_and_stale_ask_id() {
        PureJvmMikaFixture("t2-fa06-06-").use { mika ->
            // (a) Blank API key creates zero providers
            mika.bridge.syncMagpieProviderKey("openai", "OpenAI", "openai_compat", "https://api.ex/v1", "gpt-5.2", "   ")
            assertNull(mika.store.configFor(ModelRole.Main))

            // (b) Existing ModelRole.Main is NOT clobbered when syncing a second distinct provider
            mika.bridge.syncMagpieProviderKey("openai", "OpenAI", "openai_compat", "https://api.ex/v1", "existing-model", "sk-key-11111")
            assertEquals("existing-model", mika.store.configFor(ModelRole.Main)?.model)
            mika.bridge.syncMagpieProviderKey("anthropic", "Anthropic", "anthropic", "https://api.anthropic.com", "claude-4", "sk-ant-22222")
            assertEquals("Existing ModelRole.Main MUST be preserved", "existing-model", mika.store.configFor(ModelRole.Main)?.model)
        }

        // (c) Stale askId rejected fail-closed while live askId remains unresolved and resolves on exact ID
        val received = mutableListOf<ChannelInput>()
        val channel = TelegramMikaChannel()
        channel.start(ChannelInputSink { input -> received += input })
        val peer = ChannelPeer(TelegramMikaChannel.ID, "user:1", "chat-720")
        runBlocking {
            channel.send(
                peer,
                Delivery.Ask(
                    id = "d-1",
                    threadId = "chat-720",
                    askId = "live-ask-1",
                    kind = Delivery.Ask.Kind.Confirm,
                    text = "Tap button?",
                ),
            )
            assertFalse(
                "Stale askId MUST NOT resolve live-ask-1",
                channel.resolveConfirmationForThread("chat-720", approved = true, askId = "stale-ask-999"),
            )
            assertTrue("Stale askId must emit 0 confirmations", received.isEmpty())
            assertTrue(
                "Exact live-ask-1 MUST resolve cleanly",
                channel.resolveConfirmationForThread("chat-720", approved = true, askId = "live-ask-1"),
            )
            val confirm = received.single() as ChannelInput.Confirm
            assertEquals("live-ask-1", confirm.askId)
            assertEquals(ConfirmChoice.Once, confirm.choice)
        }
    }

    // ========================================================================
    // FA07 Boundaries — E13, E14, E15, Browser Security, Routine <3m, G6 (6)
    // ========================================================================

    @Test
    fun t2_FA07_01_in_chat_browser_and_deep_link_scheme_security_rejects_unsafe_uris() {
        for (unsafe in listOf(
            "file:///etc/hosts",
            "javascript:alert(1)",
            "content://com.android.contacts/data",
            "intent://scan/#Intent;end",
            "data:text/html,<script>alert(1)</script>",
            "https://evil.example/bad\r\nheader",
            "",
        )) {
            assertFalse("Unsafe URL MUST be rejected: $unsafe", isSafeInChatBrowserUrl(unsafe))
        }
        assertTrue(isSafeInChatBrowserUrl("http://connect.ombhrum.com/ok"))
        assertTrue(isSafeInChatBrowserUrl("https://connect.ombhrum.com/ok"))

        assertTrue(isAllowedExternalDeepLinkScheme("tg://resolve?domain=fabushi"))
        assertTrue(isAllowedExternalDeepLinkScheme("mailto:support@ombhrum.com"))
        assertFalse(isAllowedExternalDeepLinkScheme("javascript:alert(1)"))
        assertFalse(isAllowedExternalDeepLinkScheme("file:///data/local/tmp"))

        assertTrue(isAllowedRemoteComputerUrl("https://fabushi.ombhrum.com/remote"))
        assertFalse(isAllowedRemoteComputerUrl("http://fabushi.ombhrum.com/remote"))
        assertFalse(isAllowedRemoteComputerUrl("https://evil.example/remote"))
    }

    @Test
    fun t2_FA07_02_browser_takeover_pinning_and_background_bot_activity_non_hijacking_e13() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(810L, 1L, "TakeoverBot", kind = "bot", isBot = true, peerUserId = 810L))
            server.seedChat(MockGpuiTelegramServer.MockChat(811L, 1L, "ActiveChat"))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.upsertLocalCard(810L, "BrowserLivePreview", JSONObject().put("url", "https://portal.example"), cardId = "tk_810")
                awaitState(fx.vm, description = "tk_810 upserted") { it.localCardsByChat[810L]?.isNotEmpty() == true }

                // User switches actively to chat 811 while background bot 810 updates status
                fx.vm.openChat("811")
                awaitState(fx.vm, description = "811 active") { it.activeChatId == "811" }
                server.pushWsEvent(
                    wsUpdateFrame("BotActivityChanged", JSONObject().put("chat_id", 810L).put("bot_user_id", 810L).put("state", "working")),
                )
                Thread.sleep(150L)
                assertEquals("Background bot activity MUST NOT hijack activeChatId", "811", fx.vm.state.value.activeChatId)

                // Explicit resume on pinned takeover card 810 completes cleanly
                fx.vm.resumeBrowserTakeover("810", "tk_810")
                awaitState(fx.vm, description = "tk_810 completed") {
                    it.localCardsByChat[810L]?.firstOrNull { c -> c.cardId == "tk_810" }?.terminal == true
                }
            }
        }
    }

    @Test
    fun t2_FA07_03_browser_executable_download_guard_redirect_decision_and_error_redaction_e14() {
        for (bad in listOf(
            "https://dl.example/installer.apk",
            "https://dl.example/script.sh",
            "https://dl.example/payload%2Eapk",
            "https://dl.example/payload%252Eapk",
            "https://dl.example/run.exe.",
        )) {
            assertTrue("Executable download MUST require confirmation: $bad", isDangerousExecutableDownload(bad))
        }
        assertTrue(isDangerousExecutableDownload("https://dl.example/blob", mimeType = "application/vnd.android.package-archive"))
        assertTrue(isDangerousExecutableDownload("https://dl.example/blob", contentDisposition = """attachment; filename="update.apk""""))
        assertFalse("Normal .com hostname MUST NOT false-positive as executable", isDangerousExecutableDownload("https://example.com/report.pdf"))

        assertEquals(
            RedirectedDownloadDecision.BLOCK_UNSAFE_URL,
            evaluateRedirectedDownloadResponse(true, "javascript:alert(1)", null, null),
        )
        assertEquals(
            RedirectedDownloadDecision.REQUIRE_EXECUTABLE_CONFIRMATION,
            evaluateRedirectedDownloadResponse(false, "https://dl.example/app.apk", null, null),
        )
        assertEquals(
            RedirectedDownloadDecision.ALLOW,
            evaluateRedirectedDownloadResponse(true, "https://dl.example/app.apk", null, null),
        )

        E2eViewModelFixture().use { fx ->
            val clean = fx.vm.sanitizeDiagnosticError("Token failed: Bearer secret_xyz_88")
            assertFalse(clean.contains("secret_xyz_88"))
        }
    }

    @Test
    fun t2_FA07_04_connector_401_needs_reauth_deduplicates_reconnect_card_e15() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(MockGpuiTelegramServer.MockChat(815L, 1L, "ConnBot", kind = "bot", isBot = true))
            server.connectorDiagnoseStatusById["conn_gh_exp"] = 401
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.diagnoseMarketplaceConnection("conn_gh_exp", targetChatId = 815L)
                awaitState(fx.vm, description = "1st diagnose creates card") { (it.localCardsByChat[815L]?.size ?: 0) == 1 }
                fx.vm.diagnoseMarketplaceConnection("conn_gh_exp", targetChatId = 815L)
                awaitCondition(description = "2nd diagnose hit server") {
                    server.recordedRequests.count {
                        it.path == "/api/v1/marketplace/connections/conn_gh_exp/probe" ||
                            it.path == "/api/v1/marketplace/connections/conn_gh_exp/diagnose"
                    } >= 2
                }
                Thread.sleep(200L)
                assertEquals(
                    "Repeated 401 diagnose MUST deduplicate to strictly 1 ConnectorAction card",
                    1,
                    fx.vm.state.value.localCardsByChat[815L]?.size,
                )
                assertTrue("401 on connector MUST NOT wipe primary Telegram session", fx.vm.state.value.isAuthenticated)
            }
        }
    }

    @Test
    fun t2_FA07_05_routine_interval_under_3m_rejected_fail_closed() {
        for (tooFast in listOf("* * * * *", "*/2 * * * *", "@every 2m", "@every 30s", "invalid cron")) {
            assertTrue("Cron '$tooFast' MUST be rejected fail-closed", validateRoutineCronInterval(tooFast).isFailure)
        }
        assertTrue(validateRoutineCronInterval("*/3 * * * *").isSuccess)
        assertTrue(validateRoutineCronInterval("*/5 * * * *").isSuccess)

        MockGpuiTelegramServer().use { server ->
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                server.clearRecordedRequests()
                fx.vm.createRoutineCron("TooFast", "*/2 * * * *", "Run too often")
                Thread.sleep(150L)
                assertEquals(
                    0,
                    server.recordedRequests.count {
                        it.method == "POST" && (it.path == "/api/v1/fabushi/cron" || it.path == "/api/v1/hermes/cron")
                    },
                )
                assertFalse(fx.vm.state.value.toastBanner.isNullOrBlank())
            }
        }
    }

    @Test
    fun t2_FA07_06_orca_inbox_and_marketplace_art_emulating_json_null_coercion_g6() {
        val raw = ArtEmulatingJSONObject(
            """
            {
              "cardId": "c_null",
              "accountId": "1",
              "chatId": 816,
              "cardKind": "ConnectorAction",
              "status": "AwaitingUser",
              "summary": null,
              "botHandle": null,
              "reauthUrl": null,
              "lastError": null,
              "iconUrl": null,
              "payload": {"reauthUrl": null, "lastError": null}
            }
            """.trimIndent(),
        )
        assertEquals("null", raw.optString("reauthUrl")) // prove ART null emulation active
        assertNull(raw.optNullableString("summary"))
        assertNull(raw.optNullableString("botHandle"))
        assertNull(raw.optNullableString("reauthUrl"))
        assertEquals("", raw.optNonNullString("lastError"))
        val card = AgentPayloadParsers.parseLocalAssistCardJson(raw)
        assertNotNull(card)
        assertNotEquals("null", card!!.status)
    }

    // ========================================================================
    // FA08 Boundaries — E16, Ozone no_override, Blocked, PWI, UTF-8, G6 (6)
    // ========================================================================

    @Test
    fun t2_FA08_01_atproto_nested_quote_recursion_halts_at_depth_2_and_rwm_400_deep_e16() {
        assertEquals(2, BSKY_MAX_EMBED_DEPTH)
        // Build 5-level nested quote
        var inner = JSONObject().put("\$type", "app.bsky.embed.record#view")
            .put("record", JSONObject().put("uri", "at://q4").put("value", JSONObject().put("text", "Q4_DEEP")))
        for (level in 3 downTo 1) {
            inner = JSONObject().put("\$type", "app.bsky.embed.record#view")
                .put("record", JSONObject().put("uri", "at://q$level").put("value", JSONObject().put("text", "Q$level")).put("embeds", JSONArray().put(inner)))
        }
        val parsed = parseCommunityEmbed(inner.toString(), depth = 0)
        assertTrue(parsed is CommunityEmbedModel.Quote)
        val q1 = parsed as CommunityEmbedModel.Quote
        assertTrue(q1.nestedEmbed is CommunityEmbedModel.Quote)
        val q2 = q1.nestedEmbed as CommunityEmbedModel.Quote
        val q2Nested = q2.nestedEmbed
        assertTrue(
            "Depth-2 quote MUST truncate deeper recursion",
            q2Nested is CommunityEmbedModel.Placeholder && q2Nested.kind == "truncated",
        )

        // 400-level deep RecordWithMedia MUST NOT StackOverflow
        var rwm = JSONObject().put("\$type", "app.bsky.embed.images#view").put("images", JSONArray())
        repeat(400) {
            rwm = JSONObject().put("\$type", "app.bsky.embed.recordWithMedia#view").put("media", rwm).put("record", JSONObject().put("uri", "at://x"))
        }
        val rwmParsed = parseCommunityEmbed(rwm.toString(), depth = -3)
        assertNotNull(rwmParsed)
    }

    @Test
    fun t2_FA08_02_ozone_content_hider_forced_no_override_for_suspend_takedown_hide_e16() {
        for (hardLabel in listOf("!suspend", "!takedown", "!hide")) {
            // Even if server/viewer tries to set hidden=false or noOverride=false or revealed=true,
            // evaluateCommunityPostPolicy MUST enforce hard no_override!
            val post = CommunityPostItem(
                id = "p_$hardLabel",
                uri = "at://did:plc:1/app.bsky.feed.post/$hardLabel",
                authorHandle = "bad.bsky.social",
                text = "Blocked body",
                contentHider = CommunityContentHiderState(hidden = false, noOverride = false, revealed = true, labels = listOf(hardLabel)),
            )
            val policy = evaluateCommunityPostPolicy(post, isAuthenticated = true)
            assertTrue("Hard label $hardLabel MUST be hidden", policy.effectiveHidden)
            assertTrue("Hard label $hardLabel MUST force noOverride", policy.effectiveNoOverride)
            assertFalse("Hard label $hardLabel MUST NOT allow reveal", policy.canReveal)
            assertFalse(policy.canCopy)
            assertFalse(policy.canEmbed)
            assertFalse(policy.canTranslate)

            val quotePolicy = evaluateCommunityQuoteHider(
                CommunityEmbedModel.Quote(uri = post.uri, authorHandle = post.authorHandle, text = post.text, contentHider = post.contentHider),
                revealed = true,
            )
            assertTrue(quotePolicy.effectiveHidden)
            assertFalse(quotePolicy.canReveal)
        }

        // Overridable warning label permits explicit reveal
        val soft = CommunityPostItem(
            id = "p_soft",
            uri = "at://did:plc:1/app.bsky.feed.post/soft",
            authorHandle = "user.bsky.social",
            text = "Warning post",
            contentHider = CommunityContentHiderState(hidden = true, noOverride = false, labels = listOf("graphic-media")),
        )
        val softPolicy = evaluateCommunityPostPolicy(soft, isAuthenticated = true)
        assertTrue(softPolicy.effectiveHidden)
        assertFalse(softPolicy.effectiveNoOverride)
        assertTrue(softPolicy.canReveal)
    }

    @Test
    fun t2_FA08_03_pwi_no_unauthenticated_hides_copy_translate_embed_and_404_blob_e16() {
        val pwiPost = CommunityPostItem(
            id = "pwi_1",
            uri = "at://did:plc:pwi/app.bsky.feed.post/pwi_1",
            authorHandle = "pwi.bsky.social",
            text = "Restricted",
            pwiRestricted = true,
            pwiHidden = true,
        )
        val loggedOutPolicy = evaluateCommunityPostPolicy(pwiPost, isAuthenticated = false)
        assertFalse(loggedOutPolicy.canCopy)
        assertFalse(loggedOutPolicy.canTranslate)
        assertFalse(loggedOutPolicy.canEmbed)

        val loggedInPolicy = evaluateCommunityPostPolicy(pwiPost.copy(pwiHidden = false), isAuthenticated = true)
        assertTrue(loggedInPolicy.canCopy)
        assertTrue(loggedInPolicy.canTranslate)
        assertTrue(loggedInPolicy.canEmbed)

        // 404 taken-down media blob fails closed cleanly
        MockGpuiTelegramServer().use { server ->
            server.addFault(FaultRule(method = "GET", pathPrefix = "/api/v1/media/", status = 404))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.ensureMediaCached("takedown_blob_404")
                val st = awaitState(fx.vm, description = "404 media cache error") { snap ->
                    val entry = snap.mediaCacheById["takedown_blob_404"]
                    entry != null && !entry.loading && !entry.error.isNullOrBlank()
                }
                assertNull(st.mediaCacheById["takedown_blob_404"]!!.localPath)
            }
        }
    }

    @Test
    fun t2_FA08_04_blocked_user_403_interaction_fails_closed_no_stuck_like() {
        MockGpuiTelegramServer().use { server ->
            val extra = server.installV260Routes()
            extra.blockedRkeys.add("blk_1")
            server.seedCommunityPost(
                JSONObject()
                    .put("id", "blk_1")
                    .put("uri", "at://did:plc:blocked99/app.bsky.feed.post/blk_1")
                    .put("author", JSONObject().put("handle", "blocked.bsky.social"))
                    .put("text", "Blocked author post")
                    .put("likeCount", 3),
            )
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.loadCommunityFeed()
                awaitState(fx.vm, description = "blk_1 loaded") { it.communityState.posts.any { p -> p.id == "blk_1" } }

                fx.vm.toggleCommunityLike("at://did:plc:blocked99/app.bsky.feed.post/blk_1")
                awaitState(fx.vm, description = "blocked 403 banner surfaced") {
                    it.toastBanner?.contains("Cannot interact with a blocked user") == true
                }
                val post = fx.vm.state.value.communityState.posts.first { it.id == "blk_1" }
                assertFalse("Blocked like MUST NOT stay stuck true", post.liked)
                assertEquals(3, post.likeCount)
            }
        }
    }

    @Test
    fun t2_FA08_05_community_malformed_utf8_facet_ranges_mid_codepoint_oob_inverted_safe() {
        val text = "你好🌍" // 3 + 3 + 4 = 10 UTF-8 bytes
        val facets = JSONArray()
            .put(JSONObject().put("index", JSONObject().put("byteStart", 1).put("byteEnd", 5)).put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#tag").put("tag", "mid"))))
            .put(JSONObject().put("index", JSONObject().put("byteStart", 8).put("byteEnd", 999)).put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#tag").put("tag", "oob"))))
            .put(JSONObject().put("index", JSONObject().put("byteStart", 6).put("byteEnd", 2)).put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#tag").put("tag", "inv"))))
            .put(JSONObject().put("index", JSONObject().put("byteStart", 0).put("byteEnd", 3)).put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#link").put("uri", "javascript:alert(1)"))))
        val spans = parseCommunityRichTextSpans(text, facets.toString())
        for (sp in spans) {
            assertTrue(sp.startChar in 0..text.length && sp.endChar in sp.startChar..text.length)
            assertFalse(sp.target.startsWith("javascript:", true))
        }
    }

    @Test
    fun t2_FA08_06_community_post_profile_art_emulating_json_null_coercion_g6() {
        val raw = ArtEmulatingJSONObject(
            """
            {
              "id": "p_null",
              "uri": "at://did:plc:1/app.bsky.feed.post/p_null",
              "displayName": null,
              "avatar": null,
              "embed": null,
              "cursor": null
            }
            """.trimIndent(),
        )
        assertEquals("null", raw.optString("cursor"))
        assertNull(raw.optNullableString("displayName"))
        assertNull(raw.optNullableString("avatar"))
        assertNull(raw.optNullableString("cursor"))
        assertNull(parseCommunityEmbed(raw.optNullableString("embed")))
    }

    // ========================================================================
    // FA09 Boundaries — E19, AND-GD-01..05 Negative, Catalog Isolation, G6 (6)
    // ========================================================================

    @Test
    fun t2_FA09_01_billing_zero_negative_balance_exhausted_rings_and_auto_recharge_guard_e19() {
        assertTrue(isZeroOrNegativeBalance(0L))
        assertTrue(isZeroOrNegativeBalance(-1L))
        assertFalse(isZeroOrNegativeBalance(500L))
        assertTrue(formatBillingCents(Long.MIN_VALUE, "USD").isNotBlank())

        val exhausted = resolveAllowanceRingSpec(BillingAllowanceWindow("5h", 1_000_000L, 1_000_000L, "2026-12-05T10:00:00Z"))
        assertEquals(1.0f, exhausted.clampedFraction, 0.0001f)
        assertEquals("danger", exhausted.severity)

        val zeroLimit = resolveAllowanceRingSpec(BillingAllowanceWindow("5h", 500L, 0L))
        assertEquals(0f, zeroLimit.clampedFraction, 0.0001f)

        assertTrue(validateAutoRechargeSave(enabled = true, thresholdCents = 500L, amountCents = 0L).isFailure)
        assertTrue(validateAutoRechargeSave(enabled = true, thresholdCents = -1L, amountCents = 1000L).isFailure)
        assertTrue(validateAutoRechargeSave(enabled = true, thresholdCents = 500L, amountCents = 2000L).isSuccess)
    }

    @Test
    fun t2_FA09_02_billing_revoked_api_key_401_and_workspace_403_preserve_session_e19() {
        MockGpuiTelegramServer().use { server ->
            server.addFault(FaultRule(method = "DELETE", pathPrefix = "/api/v1/billing/api-keys/", status = 401, errorBody = """{"error":"api_key_revoked"}"""))
            server.addFault(FaultRule(method = "POST", pathPrefix = "/api/v1/billing/budgets", status = 403, errorBody = """{"error":"workspace_mismatch"}"""))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.revokeApiKey("key_rev_1")
                awaitState(fx.vm, description = "401 surfaced in billing error") { !it.billingState.error.isNullOrBlank() || !it.toastBanner.isNullOrBlank() }
                assertTrue("Billing 401 MUST NOT wipe primary Telegram session", fx.vm.state.value.isAuthenticated)

                fx.vm.upsertBudget("CrossWS", 1000L, workspaceId = "ws_other")
                awaitCondition(description = "403 budget POST recorded") {
                    server.recordedRequests.any { it.method == "POST" && it.path == "/api/v1/billing/budgets" }
                }
                Thread.sleep(150L)
                assertTrue("Billing 403 MUST NOT wipe primary Telegram session", fx.vm.state.value.isAuthenticated)
            }
        }
    }

    @Test
    fun t2_FA09_03_iap_coordinator_fail_closed_on_tampered_payload_never_acknowledges() {
        assertFalse(isIapServerPayloadVerified(JSONObject()))
        assertFalse(isIapServerPayloadVerified(JSONObject().put("verified", false)))
        assertFalse(isIapServerPayloadVerified(JSONObject().put("ok", true).put("error", "tampered")))
        assertFalse(isIapServerPayloadVerified(JSONObject().put("status", "rejected")))
        assertTrue(isIapServerPayloadVerified(JSONObject().put("verified", true)))

        MockGpuiTelegramServer().use { server ->
            server.addFault(FaultRule(method = "POST", pathPrefix = "/api/v1/billing/iap/verify", status = 400, errorBody = """{"error":"invalid_receipt"}"""))
            server.addFault(FaultRule(method = "POST", pathPrefix = "/api/v1/billing/redeem", status = 409, errorBody = """{"error":"duplicate_code"}"""))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                val finalizedCount = AtomicInteger(0)
                val coord = GooglePlayIapVerifierCoordinator(
                    verifyOnServer = { p, t, o -> fx.vm.verifyGooglePlayIap(p, t, o) },
                    finalizer = object : GooglePlayPurchaseFinalizer {
                        override suspend fun acknowledgePurchase(purchaseToken: String): Result<Unit> {
                            finalizedCount.incrementAndGet()
                            return Result.success(Unit)
                        }

                        override suspend fun consumePurchase(purchaseToken: String): Result<Unit> {
                            finalizedCount.incrementAndGet()
                            return Result.success(Unit)
                        }
                    },
                )
                val res = runBlocking {
                    coord.verifyThenFinalize(
                        GooglePlayPurchaseSnapshot(
                            productId = FabushiPlayProducts.SUB_GO_MONTHLY,
                            purchaseToken = "tampered_tok_400",
                            isPurchased = true,
                            isAcknowledged = false,
                            consumable = false,
                        ),
                    )
                }
                assertTrue("Tampered receipt MUST fail closed", res.isFailure)
                assertEquals("Failed verification MUST NEVER acknowledge purchase", 0, finalizedCount.get())
                assertEquals("free", fx.vm.state.value.billingState.activePlanId)

                fx.vm.redeemBillingCode("USED-2026")
                awaitCondition(description = "409 redeem hit") { server.recordedRequests.any { it.path == "/api/v1/billing/redeem" } }
                assertEquals("free", fx.vm.state.value.billingState.activePlanId)
            }
        }
    }

    @Test
    fun t2_FA09_04_content_hub_draft_pending_rejected_unlisted_filtered_from_public_catalog() {
        assertFalse(isPublicCatalogEntry("draft", "public"))
        assertFalse(isPublicCatalogEntry("pending_review", "public"))
        assertFalse(isPublicCatalogEntry("rejected", "public"))
        assertFalse(isPublicCatalogEntry("unlisted", "public"))
        assertFalse(isPublicCatalogEntry("published", "private"))
        assertTrue(isPublicCatalogEntry("published", "public"))

        val mixed = listOf(
            CatalogItemModel("c1", "books", "Draft", payloadJson = """{"status":"draft","visibility":"private"}"""),
            CatalogItemModel("c2", "books", "Pending", payloadJson = """{"status":"pending_review","visibility":"public"}"""),
            CatalogItemModel("c3", "books", "Rejected", payloadJson = """{"status":"rejected","visibility":"public"}"""),
            CatalogItemModel("c4", "books", "Published", payloadJson = """{"status":"published","visibility":"public"}"""),
        )
        val filtered = filterPublicCatalogItems(mixed)
        assertEquals(listOf("c4"), filtered.map { it.id })

        // Unsafe music URL schemes blocked
        val badAudio = parseCatalogMusicTrack(CatalogItemModel("m1", "music", "Bad", payloadJson = """{"audioUrl":"javascript:alert(1)"}"""))
        assertNull(badAudio.audioUrl)
    }

    @Test
    fun t2_FA09_05_global_dandelion_webmcp_security_negative_probes_and_lifecycle_revocation() {
        // (a) Credential stripping (AND-GD-01)
        val projAcc = miniAppAccountProjection(
            JSONObject()
                .put("loggedIn", true)
                .put("token", "jwt-secret")
                .put("accessToken", "acc-secret")
                .put("user", JSONObject().put("id", "u1").put("password", "pw").put("privateKey", "pk").put("sessionId", "sid").put("localPath", "/etc")),
        )
        assertFalse(projAcc.has("token") || projAcc.has("accessToken"))
        val user = projAcc.getJSONObject("user")
        for (forbidden in listOf("password", "privateKey", "sessionId", "localPath")) {
            assertFalse("Credential '$forbidden' leaked!", user.has(forbidden))
        }
        val projEv = miniAppEventProjection(JSONObject().put("type", "tick").put("token", "leak").put("credentials", JSONObject().put("k", "v")))
        assertFalse(projEv.has("token") || projEv.has("credentials"))

        // (d) Origin allowlist (AND-GD-05)
        for (badOrigin in listOf(
            "http://fabushi.ombhrum.com",
            "https://user@fabushi.ombhrum.com",
            "https://fabushi.ombhrum.com:8443",
            "file:///index.html",
            "javascript:void(0)",
        )) {
            assertFalse("Disallowed origin MUST return false: $badOrigin", isAllowedMiniAppUrl(badOrigin))
        }
        assertTrue(isAllowedMiniAppUrl("https://fabushi.ombhrum.com/miniapp"))
        assertTrue(isAllowedMiniAppUrl("https://miniapp.local.fabushi.invalid/index.html"))

        // (e) Lifecycle revocation gate (AND-GD-05)
        val gate = MiniAppLifecycleGate()
        gate.onLocalHtmlLoaded()
        assertTrue(gate.localDocumentActive)
        gate.onLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        assertFalse(gate.localDocumentActive)
        assertFalse(gate.dispatchHostEvent(JSONObject().put("type", "ping")) { })
        gate.onLifecycleEvent(Lifecycle.Event.ON_STOP)
        assertFalse(gate.localDocumentActive)
        gate.onDispose()
        gate.onLifecycleEvent(Lifecycle.Event.ON_RESUME) // stray resume after dispose
        assertFalse("Disposed gate MUST NEVER resurrect", gate.localDocumentActive)
        assertFalse(gate.dispatchHostEvent(JSONObject().put("type", "late")) { })

        // (b)(c)(f) Bridge undeclared, declined, throwing approval & unconfigured fail-closed native gate (AND-GD-04 / AND-GD-AC-03)
        val app = TestFabushiApplication()
        try {
            val calls = AtomicInteger(0)
            val plugin = canonicalGlobalDandelionPlugin()
            val declinedBridge = MiniAppNativeWebMcpBridge(
                plugin = plugin,
                context = app,
                localDocumentActive = { true },
                callRuntimeToolJson = { _, _, _ ->
                    calls.incrementAndGet()
                    throw IllegalStateException("not-configured: native adapter absent")
                },
                approvalPrompt = { false },
            )
            assertFalse(JSONObject(declinedBridge.callTool("shell.exec", "{}")).getBoolean("ok"))
            assertFalse(JSONObject(declinedBridge.callTool("transfer.send", "{}")).getBoolean("ok"))
            assertEquals(0, calls.get())

            // Throwing approvalPrompt fails closed with 0 executions
            val throwBridge = MiniAppNativeWebMcpBridge(
                plugin = plugin,
                context = app,
                localDocumentActive = { true },
                callRuntimeToolJson = { _, _, _ -> calls.incrementAndGet(); "{}" },
                approvalPrompt = { throw RuntimeException("BadToken") },
            )
            assertFalse(JSONObject(throwBridge.callTool("transfer.send", "{}")).getBoolean("ok"))
            assertEquals(0, calls.get())

            // Unconfigured native capability fails closed with explicit "not-configured" error
            val unconfResp = JSONObject(declinedBridge.callTool("scan.metadata", "{}"))
            assertFalse(unconfResp.getBoolean("ok"))
            assertTrue(unconfResp.getString("error").contains("not-configured"))
        } finally {
            app.cleanup()
        }
    }

    @Test
    fun t2_FA09_06_webmcp_html_escaping_billing_art_nulls_and_ton_stories_fail_closed() {
        // (a) HTML escaping + regex replacement safety
        val plugin = canonicalGlobalDandelionPlugin()
        val hostileAccount = JSONObject()
            .put("loggedIn", true)
            .put("user", JSONObject().put("username", "\$1\$0\\</script>\u2028\u2029"))
        val html = injectLocalWebMcp("<html><head><title>T</title></head><body>literal </head> here</body></html>", plugin, hostileAccount)
        assertFalse("Unescaped </script> breaks out of script tag!", html.contains("\\</script>"))
        assertTrue(html.contains("\\u003c/script>") || html.contains("\\u003c\\/script>"))
        assertFalse("Raw U+2028 must be escaped", html.contains("\u2028"))
        assertFalse("Raw U+2029 must be escaped", html.contains("\u2029"))
        assertTrue(html.contains("\\u2028"))
        assertTrue(html.contains("\\u2029"))
        assertTrue(html.contains("literal </head> here"))

        // (b) Billing ART null coercion (G6)
        val artBill = ArtEmulatingJSONObject("""{"planId":"free","subscriptionEndsAt":null,"cancelAt":null,"paymentMethodLast4":null}""")
        assertEquals("null", artBill.optString("subscriptionEndsAt"))
        assertNull(artBill.optNullableString("subscriptionEndsAt"))
        assertNull(artBill.optNullableString("cancelAt"))
        assertNull(artBill.optNullableString("paymentMethodLast4"))

        // (c)(d) TON transfer fail-closed & 404 stories graceful empty degradation
        MockGpuiTelegramServer().use { server ->
            server.addFault(FaultRule(method = "GET", pathPrefix = "/api/v1/stories", status = 404))
            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fx ->
                fx.loginAndConnect(server)
                fx.vm.refreshServerStories()
                awaitCondition(description = "404 stories requested") { server.recordedRequests.any { it.path == "/api/v1/stories" } }
                assertTrue(fx.vm.state.value.stories.isEmpty())

                fx.vm.sendTonTransfer("EQ_DEST_TEST", 1.5, "memo")
                awaitState(fx.vm, description = "TON unconfigured transfer fails honestly") { !it.toastBanner.isNullOrBlank() }
                assertTrue(fx.vm.state.value.tonWallet.transactions.none { it.bocHash.startsWith("fake") })
            }
        }
    }

    // ========================================================================
    // FA10 Boundaries — OTA Security, Binary ELF/APK/Manifest/CLI Negative (6)
    // ========================================================================

    @Test
    fun t2_FA10_01_ota_validator_rejects_untrusted_host_repo_downgrade_traversal_and_bad_sha256() {
        for (badUrl in listOf(
            "http://github.com/fabushiandroid/fabushi-android/releases/download/v2.7.0/a.apk",
            "https://evil.example/fabushiandroid/fabushi-android/releases/download/v2.7.0/a.apk",
            "https://github.com/evil/repo/releases/download/v2.7.0/a.apk",
            "https://github.com/fabushiandroid/fabushi-android/releases/download/v2.7.0/..%2Fevil.apk",
        )) {
            val threw = runCatching { AndroidUpdateValidator.trustedReleaseDownloadUrl(badUrl) }.isFailure
            assertTrue("Untrusted URL MUST throw IllegalArgumentException: $badUrl", threw)
        }
        assertFalse(AndroidUpdateValidator.isValidApkFileName("../evil.apk"))
        assertFalse(AndroidUpdateValidator.isValidApkFileName("a/b.apk"))
        assertFalse(AndroidUpdateValidator.isValidSha256Hex("a".repeat(63)))
        assertFalse(AndroidUpdateValidator.isValidSha256Hex("g".repeat(64)))
        assertFalse(AndroidVersion.isNewer("2.5.0", 20500L, "2.7.0", 20700L))
        assertTrue(AndroidVersion.isNewer("2.7.0", 20700L, "2.5.0", 20500L))
    }

    @Test
    fun t2_FA10_02_layer4_elf64_binary_verifier_rejects_4kb_24kb_wrong_machine_32bit_et_rel() {
        val negativeCases = listOf(
            "4kb_align" to { f: File -> writeSyntheticApk(f, arm64HostElf = buildSyntheticElf64(eType = 3, eMachine = 183, pAlign = 0x1000L)) },
            "24kb_non_pow2" to { f: File -> writeSyntheticApk(f, arm64HostElf = buildSyntheticElf64(eType = 3, eMachine = 183, pAlign = 0x6000L)) },
            "elf32" to { f: File -> writeSyntheticApk(f, arm64HostElf = buildSyntheticElf64(eiClass = 1)) },
            "wrong_machine" to { f: File -> writeSyntheticApk(f, arm64HostElf = buildSyntheticElf64(eType = 3, eMachine = 62, pAlign = 0x4000L)) },
            "et_rel_loader" to { f: File -> writeSyntheticApk(f, prootLoaderElf = buildSyntheticElf64(eType = 1, eMachine = 183, pAlign = 0x4000L)) },
        )
        for ((label, writer) in negativeCases) {
            withTempSyntheticDir("v260-elf-$label-") { dir ->
                writeSyntheticReleaseBundle(dir, apkMutator = { v, f ->
                    if (v == "githubRelease") writer(f) else writeSyntheticApk(f)
                })
                val run = runPythonVerifier("--mode=apk", "--apk-dir=${dir.absolutePath}", "--tag=v2.7.0", "--version=2.7.0", "--version-code=20700", "--json")
                assertEquals("ELF mutation '$label' MUST exit 1, stdout=${run.stdout}", 1, run.exitCode)
                val json = JSONObject(run.stdout)
                assertFalse(json.getBoolean("passed"))
                val failedIds = (0 until json.getJSONArray("checks").length())
                    .map { json.getJSONArray("checks").getJSONObject(it) }
                    .filter { it.getString("status") == "FAIL" }
                    .map { it.getString("id") }
                assertTrue("ELF mutation '$label' must fail APK-ELF16K-*, got $failedIds", failedIds.any { it.startsWith("APK-ELF16K-") })
            }
        }
    }

    @Test
    fun t2_FA10_03_layer4_apk_verifier_rejects_deflated_rootfs_bad_xz_missing_dex_and_plain_xml() {
        val mutations = listOf(
            "deflated_rootfs" to { f: File -> writeSyntheticApk(f, rootfsStored = false) },
            "non_xz_rootfs" to { f: File -> writeSyntheticApk(f, rootfsBytes = "not-xz-magic".toByteArray()) },
            "missing_dex" to { f: File -> writeSyntheticApk(f, includeDex = false) },
            "missing_x86_so" to { f: File -> writeSyntheticApk(f, includeX86HostSo = false) },
            "plain_ascii_xml" to { f: File -> writeSyntheticApk(f, manifestBytes = "<manifest/>".toByteArray()) },
        )
        for ((label, writer) in mutations) {
            withTempSyntheticDir("v260-apk-$label-") { dir ->
                writeSyntheticReleaseBundle(dir, apkMutator = { v, f ->
                    if (v == "githubRelease") writer(f) else writeSyntheticApk(f)
                })
                val run = runPythonVerifier("--mode=apk", "--apk-dir=${dir.absolutePath}", "--tag=v2.7.0", "--version=2.7.0", "--version-code=20700", "--json")
                assertEquals("APK mutation '$label' MUST exit 1, stdout=${run.stdout}", 1, run.exitCode)
                assertFalse(JSONObject(run.stdout).getBoolean("passed"))
            }
        }
    }

    @Test
    fun t2_FA10_04_layer4_manifest_sha256sums_crlf_wrong_repo_and_version_code_mismatch() {
        // 1. Wrong stale repo
        withTempSyntheticDir("v260-man-repo-") { dir ->
            writeSyntheticReleaseBundle(dir, repository = "fabu-android/fabushi-android")
            val run = runPythonVerifier("--mode=apk", "--apk-dir=${dir.absolutePath}", "--tag=v2.7.0", "--version=2.7.0", "--version-code=20700", "--json")
            assertEquals(1, run.exitCode)
            assertFalse(JSONObject(run.stdout).getBoolean("passed"))
        }
        // 2. Wrong versionCode (20500 for v2.7.0)
        withTempSyntheticDir("v260-man-vc-") { dir ->
            writeSyntheticReleaseBundle(dir, manifestMutator = { it.put("versionCode", 20500) })
            val run = runPythonVerifier("--mode=apk", "--apk-dir=${dir.absolutePath}", "--tag=v2.7.0", "--version=2.7.0", "--version-code=20700", "--json")
            assertEquals(1, run.exitCode)
            assertFalse(JSONObject(run.stdout).getBoolean("passed"))
        }
        // 3. Unknown extra manifest key
        withTempSyntheticDir("v260-man-extra-") { dir ->
            writeSyntheticReleaseBundle(dir, manifestMutator = { it.put("evilExtraKey", "injected") })
            val run = runPythonVerifier("--mode=apk", "--apk-dir=${dir.absolutePath}", "--tag=v2.7.0", "--version=2.7.0", "--version-code=20700", "--json")
            assertEquals(1, run.exitCode)
            assertFalse(JSONObject(run.stdout).getBoolean("passed"))
        }
        // 4. CRLF SHA256SUMS rejected fail-closed
        withTempSyntheticDir("v260-man-crlf-") { dir ->
            writeSyntheticReleaseBundle(dir, crlfChecksums = true)
            val run = runPythonVerifier("--mode=apk", "--apk-dir=${dir.absolutePath}", "--tag=v2.7.0", "--version=2.7.0", "--version-code=20700", "--json")
            assertEquals(1, run.exitCode)
            assertFalse(JSONObject(run.stdout).getBoolean("passed"))
        }
    }

    @Test
    fun t2_FA10_05_layer4_verifier_self_test_comment_stripper_hygiene_and_xml_suite() {
        val run = runPythonVerifier("--self-test", "--verbose")
        assertEquals(
            "verify_v260_opaque_e2e.py --self-test MUST exit 0!\nstderr=${run.stderr}\nstdout=${run.stdout}",
            0,
            run.exitCode,
        )
        assertTrue(run.stderr.contains("OK") || run.stdout.contains("OK"))
    }

    @Test
    fun t2_FA10_06_layer4_verifier_cli_exit_code_2_invalid_args_and_json_contract() {
        val invalidInvocations = listOf(
            emptyArray(),
            arrayOf("--mode=apk"),
            arrayOf("--mode=apk", "--apk-dir=/nonexistent/fabushi/v260/path"),
            arrayOf("--mode=static", "--self-test"),
            arrayOf("--mode=static", "--repo-root=/nonexistent/fabushi/repo"),
            arrayOf("--mode=apk", "--apk-dir=${repoRootDir().absolutePath}", "--expected-repo=invalid-slug"),
        )
        for (args in invalidInvocations) {
            val run = runPythonVerifier(*args)
            assertEquals(
                "Invalid CLI args ${args.toList()} MUST exit 2, got ${run.exitCode} stderr=${run.stderr}",
                2,
                run.exitCode,
            )
        }
    }
}

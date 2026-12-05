package com.ombhrum.fabushi.telegram

import com.ombhrum.fabushi.FabushiPlayProducts
import com.ombhrum.fabushi.GooglePlayIapVerifierCoordinator
import com.ombhrum.fabushi.GooglePlayPurchaseFinalizer
import com.ombhrum.fabushi.GooglePlayPurchaseSnapshot
import com.ombhrum.fabushi.isIapServerPayloadVerified
import com.ombhrum.fabushi.e2e.harness.E2eViewModelFixture
import com.ombhrum.fabushi.e2e.harness.MainDispatcherRule
import com.ombhrum.fabushi.e2e.harness.MockGpuiTelegramServer
import com.ombhrum.fabushi.e2e.harness.awaitState
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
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

/**
 * Milestone M5 Flagship Super-App Verification Suite:
 * - Bluesky / ATProto Community (`F25`, `R15`, `E16`, `AC-12`)
 * - V51 Paid Subscriptions, Go Allowance Rings & Google Play IAP (`F28`, `R16`, `E19`, `AC-13`)
 * - Apple Content Hub, Private-vs-Public Isolation & Global Dandelion Localization (`F26`, `R17`, `AC-14`)
 * - Orca 24-Template Gallery, Priority-Folded "Needs You" Inbox, 44-Day Routine Calendar >= 3m Guard,
 *   In-Chat Browser Takeover Resume + Executable Download Safeguards & Shell Docking (`F21`-`F24`, `F27`, `F33`, `R18`, `R19`, `E13`-`E15`, `AC-15`)
 */
class M5FlagshipSurfacesTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun communityThemesMeetWcagContrastAcrossLightDimDark() {
        CommunityThemeMode.entries.forEach { mode ->
            val scheme = resolveCommunityColorScheme(mode)
            assertTrue(
                "Primary text on background failed WCAG AA for $mode",
                wcagContrastRatio(scheme.textPrimary, scheme.background) >= 4.5,
            )
            assertTrue(
                "Primary text on surface failed WCAG AA for $mode",
                wcagContrastRatio(scheme.textPrimary, scheme.surface) >= 4.5,
            )
            assertTrue(
                "Secondary text on background failed WCAG AA for $mode",
                wcagContrastRatio(scheme.textSecondary, scheme.background) >= 4.5,
            )
            assertTrue(
                "Secondary text on surface failed WCAG AA for $mode",
                wcagContrastRatio(scheme.textSecondary, scheme.surface) >= 4.5,
            )
            assertTrue(
                "Accent on background failed WCAG AA for $mode",
                wcagContrastRatio(scheme.accent, scheme.background) >= 4.5,
            )
            assertTrue(
                "onAccent on accent button failed WCAG AA for $mode",
                wcagContrastRatio(scheme.onAccent, scheme.accent) >= 4.5,
            )
            assertTrue(
                "Warning text on warningBg failed WCAG AA for $mode",
                wcagContrastRatio(scheme.warningText, scheme.warningBg) >= 4.5,
            )
            assertTrue(
                "Danger text on dangerBg failed WCAG AA for $mode",
                wcagContrastRatio(scheme.dangerText, scheme.dangerBg) >= 4.5,
            )
        }
    }

    @Test
    fun communityRichTextFacetsHandleMultibyteCjkEmojiAndBlockUnsafeLinks() {
        // "你好🚀 @alice #rust https://bsky.app bad"
        // UTF-8 byte lengths: 你(3) 好(3) 🚀(4) ' '(1) @alice(6) ' '(1) #rust(5) ' '(1) https://bsky.app(16) ' '(1) bad(3)
        val text = "你好🚀 @alice #rust https://bsky.app bad"
        val utf8Bytes = text.toByteArray(Charsets.UTF_8)
        val mentionStart = "你好🚀 ".toByteArray(Charsets.UTF_8).size // 11
        val mentionEnd = mentionStart + "@alice".toByteArray(Charsets.UTF_8).size // 17
        val tagStart = "你好🚀 @alice ".toByteArray(Charsets.UTF_8).size // 18
        val tagEnd = tagStart + "#rust".toByteArray(Charsets.UTF_8).size // 23
        val linkStart = "你好🚀 @alice #rust ".toByteArray(Charsets.UTF_8).size // 24
        val linkEnd = linkStart + "https://bsky.app".toByteArray(Charsets.UTF_8).size // 40
        val badStart = utf8Bytes.size - 3
        val badEnd = utf8Bytes.size + 50 // intentionally out-of-bounds

        val facetsJson = JSONArray()
            .put(
                JSONObject()
                    .put("index", JSONObject().put("byteStart", mentionStart).put("byteEnd", mentionEnd))
                    .put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#mention").put("did", "did:plc:alice"))),
            )
            .put(
                JSONObject()
                    .put("index", JSONObject().put("byteStart", tagStart).put("byteEnd", tagEnd))
                    .put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#tag").put("tag", "rust"))),
            )
            .put(
                JSONObject()
                    .put("index", JSONObject().put("byteStart", linkStart).put("byteEnd", linkEnd))
                    .put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#link").put("uri", "https://bsky.app"))),
            )
            .put(
                JSONObject()
                    .put("index", JSONObject().put("byteStart", badStart).put("byteEnd", badEnd))
                    .put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#link").put("uri", "javascript:alert(1)"))),
            )
            .toString()

        val spans = parseCommunityRichTextSpans(text, facetsJson)
        assertEquals(3, spans.size)
        assertEquals(CommunityFacetKind.MENTION, spans[0].kind)
        assertEquals("@alice", text.substring(spans[0].startChar, spans[0].endChar))
        assertEquals("did:plc:alice", spans[0].target)

        assertEquals(CommunityFacetKind.TAG, spans[1].kind)
        assertEquals("#rust", text.substring(spans[1].startChar, spans[1].endChar))
        assertEquals("rust", spans[1].target)

        assertEquals(CommunityFacetKind.LINK, spans[2].kind)
        assertEquals("https://bsky.app", text.substring(spans[2].startChar, spans[2].endChar))

        // Mid-emoji byte slice must never split UTF-16 surrogate pairs or throw
        val midEmojiFacet = JSONArray().put(
            JSONObject()
                .put("index", JSONObject().put("byteStart", 7).put("byteEnd", 8))
                .put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#tag").put("tag", "rocket"))),
        ).toString()
        val safeEmojiSpans = parseCommunityRichTextSpans(text, midEmojiFacet)
        assertEquals(1, safeEmojiSpans.size)
        assertEquals("🚀", text.substring(safeEmojiSpans[0].startChar, safeEmojiSpans[0].endChar))
    }

    @Test
    fun communityEmbedParserSupportsAllTenTypesAndEnforcesDepthTwoCap() {
        // 1. Images (1-4)
        val imgs = parseCommunityEmbed(
            JSONObject()
                .put("\$type", "app.bsky.embed.images#view")
                .put("images", JSONArray().put(JSONObject().put("thumb", "https://cdn.bsky.app/t.jpg").put("fullsize", "https://cdn.bsky.app/f.jpg").put("alt", "Lotus")))
                .toString(),
        )
        assertTrue(imgs is CommunityEmbedModel.Images)
        assertEquals(1, (imgs as CommunityEmbedModel.Images).images.size)

        // 2. Gallery
        val gallery = parseCommunityEmbed(
            JSONObject()
                .put("\$type", "app.bsky.embed.gallery#view")
                .put("title", "Nature")
                .put("images", JSONArray().put(JSONObject().put("thumb", "https://cdn.bsky.app/1.jpg").put("fullsize", "https://cdn.bsky.app/1.jpg")))
                .toString(),
        )
        assertTrue(gallery is CommunityEmbedModel.Gallery)

        // 3. External
        val ext = parseCommunityEmbed(
            JSONObject()
                .put("\$type", "app.bsky.embed.external#view")
                .put("external", JSONObject().put("uri", "https://fabushi.ombhrum.com").put("title", "Fabushi"))
                .toString(),
        )
        assertTrue(ext is CommunityEmbedModel.External)
        assertEquals("https://fabushi.ombhrum.com", (ext as CommunityEmbedModel.External).uri)

        // 4. Video
        val video = parseCommunityEmbed(
            JSONObject()
                .put("\$type", "app.bsky.embed.video#view")
                .put("cid", "bafy123")
                .put("playlist", "https://video.bsky.app/stream.m3u8")
                .toString(),
        )
        assertTrue(video is CommunityEmbedModel.Video)

        // 5. Nested Quote depth cap at BSKY_MAX_EMBED_DEPTH = 2
        val level3Quote = JSONObject()
            .put("\$type", "app.bsky.embed.record#view")
            .put("record", JSONObject().put("uri", "at://did:plc:3/post/3").put("text", "Depth 3 must truncate"))
        val level2Quote = JSONObject()
            .put("\$type", "app.bsky.embed.record#view")
            .put(
                "record",
                JSONObject()
                    .put("uri", "at://did:plc:2/post/2")
                    .put("text", "Depth 2 visible")
                    .put("embed", level3Quote),
            )
        val level1Quote = JSONObject()
            .put("\$type", "app.bsky.embed.record#view")
            .put(
                "record",
                JSONObject()
                    .put("uri", "at://did:plc:1/post/1")
                    .put("text", "Depth 1 visible")
                    .put("embed", level2Quote),
            )
        val parsedQuote = parseCommunityEmbed(level1Quote.toString(), depth = 0)
        assertTrue(parsedQuote is CommunityEmbedModel.Quote)
        val q1 = parsedQuote as CommunityEmbedModel.Quote
        assertTrue(q1.nestedEmbed is CommunityEmbedModel.Quote)
        val q2 = q1.nestedEmbed as CommunityEmbedModel.Quote
        assertTrue(q2.nestedEmbed is CommunityEmbedModel.Placeholder)
        assertEquals("truncated", (q2.nestedEmbed as CommunityEmbedModel.Placeholder).kind)

        // 6. RecordWithMedia (valid at depth 0, truncated at depth >= 1, and media cannot be Quote)
        val rwm = parseCommunityEmbed(
            JSONObject()
                .put("\$type", "app.bsky.embed.recordWithMedia#view")
                .put("media", JSONObject().put("\$type", "app.bsky.embed.images#view").put("images", JSONArray().put(JSONObject().put("thumb", "https://cdn.bsky.app/a.jpg"))))
                .put("record", JSONObject().put("uri", "at://did:plc:a/post/1").put("text", "Quoted"))
                .toString(),
            depth = 0,
        )
        assertTrue(rwm is CommunityEmbedModel.RecordWithMedia)
        val rwmAtDepth1 = parseCommunityEmbed(
            JSONObject()
                .put("\$type", "app.bsky.embed.recordWithMedia#view")
                .put("media", JSONObject())
                .put("record", JSONObject())
                .toString(),
            depth = 1,
        )
        assertTrue(rwmAtDepth1 is CommunityEmbedModel.Placeholder)
        assertEquals("truncated", (rwmAtDepth1 as CommunityEmbedModel.Placeholder).kind)

        // 7. Feed
        assertTrue(
            parseCommunityEmbed(
                JSONObject().put("\$type", "app.bsky.feed.defs#generatorView").put("uri", "at://did:plc:f/feed/1").put("displayName", "Discover").toString(),
            ) is CommunityEmbedModel.Feed,
        )
        // 8. ListCard
        assertTrue(
            parseCommunityEmbed(
                JSONObject().put("\$type", "app.bsky.graph.defs#listView").put("uri", "at://did:plc:l/list/1").put("name", "Builders").toString(),
            ) is CommunityEmbedModel.ListCard,
        )
        // 9. StarterPack
        assertTrue(
            parseCommunityEmbed(
                JSONObject().put("\$type", "app.bsky.graph.defs#starterPackViewBasic").put("uri", "at://did:plc:s/sp/1").put("name", "Welcome Pack").toString(),
            ) is CommunityEmbedModel.StarterPack,
        )
        // 10. Placeholder (deleted / blocked / detached)
        listOf("app.bsky.embed.record#viewNotFound" to "deleted", "app.bsky.embed.record#viewBlocked" to "blocked", "app.bsky.embed.record#viewDetached" to "detached").forEach { (t, k) ->
            val ph = parseCommunityEmbed(JSONObject().put("\$type", t).toString())
            assertTrue(ph is CommunityEmbedModel.Placeholder)
            assertEquals(k, (ph as CommunityEmbedModel.Placeholder).kind)
        }
    }

    @Test
    fun communityOzoneNoOverrideAndPwiEnforcedStrictly() {
        // !suspend, !takedown, !hide ALWAYS force noOverride + hidden + !canReveal even if flags were false
        FORCED_NO_OVERRIDE_OZONE_LABELS.forEach { hardLabel ->
            val post = CommunityPostItem(
                id = "p-$hardLabel",
                uri = "at://did:plc:mod/post/$hardLabel",
                authorHandle = "bad.actor",
                text = "Sensitive",
                contentHider = CommunityContentHiderState(hidden = false, noOverride = false, labels = listOf(hardLabel)),
            )
            val policy = evaluateCommunityPostPolicy(post, isAuthenticated = true)
            assertTrue("Must force hidden for $hardLabel", policy.effectiveHidden)
            assertTrue("Must force noOverride for $hardLabel", policy.effectiveNoOverride)
            assertFalse("Must NEVER allow Show Anyway for $hardLabel", policy.canReveal)
            assertFalse(policy.canCopy)
            assertFalse(policy.canEmbed)
        }

        // Soft warning allows reveal toggle
        val softPost = CommunityPostItem(
            id = "p-soft",
            uri = "at://did:plc:soft/post/1",
            authorHandle = "user.bsky",
            text = "Spoiler",
            contentHider = CommunityContentHiderState(hidden = true, noOverride = false, labels = listOf("!warn"), reason = "Spoiler"),
        )
        val softPolicy = evaluateCommunityPostPolicy(softPost, isAuthenticated = true)
        assertTrue(softPolicy.effectiveHidden)
        assertFalse(softPolicy.effectiveNoOverride)
        assertTrue(softPolicy.canReveal)

        // PWI !no-unauthenticated omits Copy/Embed/Translate for unauthenticated viewers
        val pwiPost = CommunityPostItem(
            id = "p-pwi",
            uri = "at://did:plc:pwi/post/1",
            authorHandle = "private.user",
            text = "Logged-in only",
            pwiRestricted = true,
            allowCopy = true,
            allowEmbed = true,
            allowTranslate = true,
        )
        val loggedOutPolicy = evaluateCommunityPostPolicy(pwiPost, isAuthenticated = false)
        assertFalse(loggedOutPolicy.canCopy)
        assertFalse(loggedOutPolicy.canEmbed)
        assertFalse(loggedOutPolicy.canTranslate)
        val loggedInPolicy = evaluateCommunityPostPolicy(pwiPost, isAuthenticated = true)
        assertTrue(loggedInPolicy.canCopy)
        assertTrue(loggedInPolicy.canEmbed)
        assertTrue(loggedInPolicy.canTranslate)

        // Grouped notifications aggregate consecutive likes on same subjectUri
        val grouped = groupCommunityNotifications(
            listOf(
                CommunityNotificationItem("n1", "like", "a.bsky", "Alice", subjectUri = "at://post/1"),
                CommunityNotificationItem("n2", "like", "b.bsky", "Bob", subjectUri = "at://post/1"),
                CommunityNotificationItem("n3", "reply", "c.bsky", "Carol", text = "Great!", subjectUri = "at://post/1"),
            ),
        )
        assertEquals(2, grouped.size)
        assertEquals(listOf("Alice", "Bob"), grouped[0].actors)
        assertEquals("reply", grouped[1].reason)
    }

    @Test
    fun googlePlayIapCoordinatorVerifiesStrictlyBeforeAcknowledgeOrConsume() = runBlocking {
        // 1. Subscription: verify MUST run before acknowledgePurchase
        val subEvents = CopyOnWriteArrayList<String>()
        val subCoordinator = GooglePlayIapVerifierCoordinator(
            verifyOnServer = { pid, tok, _ ->
                subEvents += "verify:$pid:$tok"
                Result.success(JSONObject().put("verified", true).put("ok", true).put("planId", "go"))
            },
            finalizer = object : GooglePlayPurchaseFinalizer {
                override suspend fun acknowledgePurchase(purchaseToken: String): Result<Unit> {
                    subEvents += "ack:$purchaseToken"
                    return Result.success(Unit)
                }

                override suspend fun consumePurchase(purchaseToken: String): Result<Unit> {
                    subEvents += "consume:$purchaseToken"
                    return Result.success(Unit)
                }
            },
        )
        val subOutcome = subCoordinator.verifyThenFinalize(
            GooglePlayPurchaseSnapshot(
                productId = FabushiPlayProducts.SUB_GO_MONTHLY,
                purchaseToken = "tok-sub-1",
                orderId = "GPA.1111",
                isPurchased = true,
                isAcknowledged = false,
                consumable = false,
            ),
        )
        assertTrue(subOutcome.isSuccess)
        assertEquals(listOf("verify:fabushi_go_monthly:tok-sub-1", "ack:tok-sub-1"), subEvents.toList())

        // 2. Consumable credits pack: verify MUST run before consumePurchase
        val credEvents = CopyOnWriteArrayList<String>()
        val credCoordinator = GooglePlayIapVerifierCoordinator(
            verifyOnServer = { pid, tok, _ ->
                credEvents += "verify:$pid:$tok"
                Result.success(JSONObject().put("verified", true))
            },
            finalizer = object : GooglePlayPurchaseFinalizer {
                override suspend fun acknowledgePurchase(purchaseToken: String): Result<Unit> {
                    credEvents += "ack:$purchaseToken"
                    return Result.success(Unit)
                }

                override suspend fun consumePurchase(purchaseToken: String): Result<Unit> {
                    credEvents += "consume:$purchaseToken"
                    return Result.success(Unit)
                }
            },
        )
        val credOutcome = credCoordinator.verifyThenFinalize(
            GooglePlayPurchaseSnapshot(
                productId = FabushiPlayProducts.PACK_CREDITS_500,
                purchaseToken = "tok-cred-500",
                isPurchased = true,
                consumable = true,
            ),
        )
        assertTrue(credOutcome.isSuccess)
        assertEquals(listOf("verify:fabushi_credits_500:tok-cred-500", "consume:tok-cred-500"), credEvents.toList())

        // 3. Server error / network failure -> ZERO acknowledge or consume calls!
        val failEvents = CopyOnWriteArrayList<String>()
        val failCoordinator = GooglePlayIapVerifierCoordinator(
            verifyOnServer = { _, _, _ ->
                failEvents += "verify_failed"
                Result.failure(IllegalStateException("HTTP 500 server down"))
            },
            finalizer = object : GooglePlayPurchaseFinalizer {
                override suspend fun acknowledgePurchase(purchaseToken: String): Result<Unit> {
                    failEvents += "ack_MUST_NOT_RUN"
                    return Result.success(Unit)
                }

                override suspend fun consumePurchase(purchaseToken: String): Result<Unit> {
                    failEvents += "consume_MUST_NOT_RUN"
                    return Result.success(Unit)
                }
            },
        )
        assertTrue(
            failCoordinator.verifyThenFinalize(
                GooglePlayPurchaseSnapshot("fabushi_go_monthly", "tok-fail", isPurchased = true),
            ).isFailure,
        )
        assertEquals(listOf("verify_failed"), failEvents.toList())

        // 4. HTTP 200 with {"verified": false} -> ZERO acknowledge/consume!
        val rejectEvents = CopyOnWriteArrayList<String>()
        val rejectCoordinator = GooglePlayIapVerifierCoordinator(
            verifyOnServer = { _, _, _ ->
                rejectEvents += "verify_rejected"
                Result.success(JSONObject().put("verified", false).put("reason", "forged receipt"))
            },
            finalizer = object : GooglePlayPurchaseFinalizer {
                override suspend fun acknowledgePurchase(purchaseToken: String): Result<Unit> {
                    rejectEvents += "ack_MUST_NOT_RUN"
                    return Result.success(Unit)
                }

                override suspend fun consumePurchase(purchaseToken: String): Result<Unit> {
                    rejectEvents += "consume_MUST_NOT_RUN"
                    return Result.success(Unit)
                }
            },
        )
        assertTrue(
            rejectCoordinator.verifyThenFinalize(
                GooglePlayPurchaseSnapshot("fabushi_go_monthly", "tok-forged", isPurchased = true),
            ).isFailure,
        )
        assertEquals(listOf("verify_rejected"), rejectEvents.toList())

        // 5. PENDING purchase -> ZERO verify and ZERO finalize calls!
        val pendingEvents = CopyOnWriteArrayList<String>()
        val pendingCoordinator = GooglePlayIapVerifierCoordinator(
            verifyOnServer = { _, _, _ ->
                pendingEvents += "verify_MUST_NOT_RUN"
                Result.success(JSONObject().put("verified", true))
            },
            finalizer = object : GooglePlayPurchaseFinalizer {
                override suspend fun acknowledgePurchase(purchaseToken: String): Result<Unit> {
                    pendingEvents += "ack_MUST_NOT_RUN"
                    return Result.success(Unit)
                }

                override suspend fun consumePurchase(purchaseToken: String): Result<Unit> {
                    pendingEvents += "consume_MUST_NOT_RUN"
                    return Result.success(Unit)
                }
            },
        )
        assertTrue(
            pendingCoordinator.verifyThenFinalize(
                GooglePlayPurchaseSnapshot("fabushi_go_monthly", "tok-pend", isPurchased = false),
            ).isFailure,
        )
        assertTrue(pendingEvents.isEmpty())
    }

    @Test
    fun billingHelpersClampAllowanceRingsDetectZeroBalanceValidateAutoRechargeAndSanitizeCsv() {
        val zeroLimit = resolveAllowanceRingSpec(BillingAllowanceWindow("5h", usedPpm = 500_000L, limitPpm = 0L))
        assertEquals(0f, zeroLimit.clampedFraction, 1e-6f)
        assertEquals(0, zeroLimit.percentInt)

        val overLimit = resolveAllowanceRingSpec(BillingAllowanceWindow("weekly", usedPpm = 2_000_000L, limitPpm = 1_000_000L))
        assertEquals(1f, overLimit.clampedFraction, 1e-6f)
        assertEquals("danger", overLimit.severity)

        val warningLimit = resolveAllowanceRingSpec(BillingAllowanceWindow("monthly", usedPpm = 850_000L, limitPpm = 1_000_000L))
        assertEquals(85, warningLimit.percentInt)
        assertEquals("warning", warningLimit.severity)

        assertTrue(isZeroOrNegativeBalance(0L))
        assertTrue(isZeroOrNegativeBalance(-150L))
        assertFalse(isZeroOrNegativeBalance(1L))

        assertEquals("$19.00", formatBillingCents(1900L, "USD"))
        assertEquals("-$2.50", formatBillingCents(-250L, "USD"))
        assertEquals("¥68.00", formatBillingCents(6800L, "CNY"))

        // Auto-recharge >0 guard mirroring Rust billing.rs:219-221
        assertTrue(validateAutoRechargeSave(enabled = true, thresholdCents = 500L, amountCents = 0L).isFailure)
        assertTrue(validateAutoRechargeSave(enabled = true, thresholdCents = -100L, amountCents = 500L).isFailure)
        assertTrue(validateAutoRechargeSave(enabled = true, thresholdCents = 500L, amountCents = 1000L).isSuccess)
        assertTrue(validateAutoRechargeSave(enabled = false, thresholdCents = 0L, amountCents = 0L).isSuccess)

        // CSV filename sanitization & safe cache write
        val safeName = sanitizeCsvExportFilename("../../etc/passwd\u0000")
        assertFalse(safeName.contains(".."))
        assertFalse(safeName.contains("/"))
        assertTrue(safeName.endsWith(".csv"))

        val tempDir = Files.createTempDirectory("fabushi_csv_test").toFile()
        try {
            val written = writeExportedCsvToCache(tempDir, "../usage-report", "date,tokens\n2026-12-04,1200\n").getOrThrow()
            assertTrue(written.isFile)
            assertTrue(written.readText().contains("2026-12-04,1200"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun contentHubEnforcesStrictPrivateVsPublicIsolationBookReaderWcagAndGlobalDharmaLocalization() {
        val rawCatalog = listOf(
            CatalogItemModel("pub-1", "books", "Published Book", payloadJson = """{"status":"published","visibility":"public"}"""),
            CatalogItemModel("draft-1", "books", "Private Draft", payloadJson = """{"status":"draft","visibility":"private"}"""),
            CatalogItemModel("pend-1", "music", "Pending Review", payloadJson = """{"status":"pending_review","visibility":"public"}"""),
            CatalogItemModel("rej-1", "games", "Rejected Game", payloadJson = """{"status":"rejected"}"""),
            CatalogItemModel("priv-1", "appstore", "Unlisted App", payloadJson = """{"status":"published","visibility":"unlisted"}"""),
        )
        val publicOnly = filterPublicCatalogItems(rawCatalog)
        assertEquals(listOf("pub-1"), publicOnly.map { it.id })

        // Book reader themes meet WCAG AA >= 4.5:1
        BookReaderTheme.entries.forEach { t ->
            val colors = resolveBookReaderTheme(t)
            assertTrue("Book reader primary contrast failed for $t", wcagContrastRatio(colors.textPrimary, colors.background) >= 4.5)
            assertTrue("Book reader secondary contrast failed for $t", wcagContrastRatio(colors.textSecondary, colors.background) >= 4.5)
            assertTrue("Book reader accent button contrast failed for $t", wcagContrastRatio(colors.onAccent, colors.accent) >= 4.5)
        }

        // Global Dandelion localized tabs have ZERO raw emoji chrome in both EN and ZH
        val enLabels = resolveGlobalDharmaTabLabels(isEnglish = true)
        val zhLabels = resolveGlobalDharmaTabLabels(isEnglish = false)
        assertEquals(4, enLabels.size)
        assertEquals(4, zhLabels.size)
        val forbiddenEmojis = listOf("🌍", "☸️", "📖", "🏆")
        (enLabels + zhLabels).forEach { label ->
            forbiddenEmojis.forEach { emoji ->
                assertFalse("Global Dandelion tab must not contain raw emoji $emoji: $label", label.contains(emoji))
            }
        }
        assertTrue(enLabels.any { it.contains("Globe") })
        assertTrue(zhLabels.any { it.contains("地球") })
    }

    @Test
    fun orcaGalleryHasExact24TemplatesAndPriorityFoldedInboxNeverHidesNeedsYou() {
        assertEquals(24, ORCA_BOT_TEMPLATES_24.size)
        assertEquals(24, ORCA_BOT_TEMPLATES_24.map { it.id }.toSet().size)
        assertEquals(24, ORCA_BOT_TEMPLATES_24.map { it.handleHint }.toSet().size)
        val validShapes = PlushShape.SELECTABLE.map { it.wireId }.toSet()
        val validColors = AVATAR_COLOR_CHOICES.map { it.id }.toSet()
        val validExprs = PlushExpression.entries.map { it.wireId }.toSet()
        ORCA_BOT_TEMPLATES_24.forEach { tpl ->
            assertTrue("Invalid PlushShape ${tpl.avatarShape} on ${tpl.id}", tpl.avatarShape in validShapes)
            assertTrue("Invalid PlushColor ${tpl.avatarColor} on ${tpl.id}", tpl.avatarColor in validColors)
            assertTrue("Invalid PlushExpression ${tpl.avatarExpression} on ${tpl.id}", tpl.avatarExpression in validExprs)
        }

        // Priority-folded inbox: Needs You items MUST remain visible even when fyiCollapsed == true
        val collapsedState = OrcaInboxUiState(
            needsYouItems = listOf(
                OrcaInboxItem("mika-1", "mika_confirmation", "Mika Confirmation", "Confirm tap", priorityHigh = true),
                OrcaInboxItem("appr-1", "approval", "Shell exec", "Risk R3", priorityHigh = true),
            ),
            fyiItems = listOf(
                OrcaInboxItem("fyi-1", "fyi", "Background summary", "Running"),
            ),
            fyiCollapsed = true,
        )
        val folded = partitionOrcaInboxDisplay(collapsedState)
        assertEquals(2, folded.visibleNeedsYou.size)
        assertTrue(folded.visibleFyi.isEmpty())
        assertEquals(1, folded.hiddenFyiCount)

        val expanded = partitionOrcaInboxDisplay(collapsedState.copy(fyiCollapsed = false))
        assertEquals(2, expanded.visibleNeedsYou.size)
        assertEquals(1, expanded.visibleFyi.size)
        assertEquals(0, expanded.hiddenFyiCount)
    }

    @Test
    fun routineCalendarEnforces44DaysUpcomingCap6AndMinimum3MinuteIntervalGuard() {
        // Reject < 3m schedules & malformed cron
        assertTrue(validateRoutineCronInterval("* * * * *").isFailure)
        assertTrue(validateRoutineCronInterval("*/1 * * * *").isFailure)
        assertTrue(validateRoutineCronInterval("*/2 * * * *").isFailure)
        assertTrue(validateRoutineCronInterval("0,1,2 * * * *").isFailure)
        assertTrue(validateRoutineCronInterval("@every 30s").isFailure)
        assertTrue(validateRoutineCronInterval("@every 2m").isFailure)
        assertTrue(validateRoutineCronInterval("not-a-cron").isFailure)

        // Accept >= 3m schedules
        assertEquals(3, validateRoutineCronInterval("*/3 * * * *").getOrThrow())
        assertEquals(5, validateRoutineCronInterval("*/5 * * * *").getOrThrow())
        assertEquals(1440, validateRoutineCronInterval("0 9 * * *").getOrThrow())
        assertEquals(60, validateRoutineCronInterval("@hourly").getOrThrow())
        assertEquals(15, validateRoutineCronInterval("@every 15m").getOrThrow())

        // 44-day DST-safe calendar projection + UPCOMING_LIMIT = 6 cap
        val routines = (1..10).map { i ->
            RoutineCronItem(id = "r-$i", name = "Routine $i", schedule = "${(i * 5) % 60} ${(8 + i) % 24} * * *", prompt = "Run $i", enabled = true)
        }
        val days = buildRoutineCalendarDays(LocalDate.of(2026, 3, 1), routines)
        assertEquals(ROUTINE_CALENDAR_DAYS, days.size)
        assertEquals(44, days.size)
        assertTrue(days.all { it.scheduledRoutineCount == 10 })

        val fixedNowMs = LocalDate.of(2026, 12, 4).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val upcoming = computeUpcomingRoutineRuns(routines, nowMs = fixedNowMs, zoneId = ZoneOffset.UTC)
        assertEquals(ROUTINE_UPCOMING_LIMIT, upcoming.size)
        assertTrue(upcoming.zipWithNext().all { (a, b) -> a.nextRunEpochMs <= b.nextRunEpochMs })
    }

    @Test
    fun inChatBrowserGuardsUrlsAndExecutableDownloads() {
        // Hardened http(s)-only browser guard
        assertTrue(isSafeInChatBrowserUrl("https://github.com/login/oauth/authorize"))
        assertTrue(isSafeInChatBrowserUrl("http://127.0.0.1:8080/health"))
        assertFalse(isSafeInChatBrowserUrl("https://"))
        assertFalse(isSafeInChatBrowserUrl("javascript:alert(1)"))
        assertFalse(isSafeInChatBrowserUrl("file:///etc/passwd"))
        assertFalse(isSafeInChatBrowserUrl("content://com.ombhrum.fabushi.media/secret"))
        assertFalse(isSafeInChatBrowserUrl("data:text/html,<script>alert(1)</script>"))
        assertFalse(isSafeInChatBrowserUrl("intent://scan/#Intent;end"))
        assertFalse(isSafeInChatBrowserUrl("https://example.com/a\r\nb"))

        // Allowed external deep-link schemes strictly exclude file/content/javascript/intent/data
        assertTrue(isAllowedExternalDeepLinkScheme("tg://resolve?domain=fabushi"))
        assertTrue(isAllowedExternalDeepLinkScheme("ton://transfer/UQ123"))
        assertTrue(isAllowedExternalDeepLinkScheme("tc://connect"))
        assertTrue(isAllowedExternalDeepLinkScheme("mailto:support@ombhrum.com"))
        assertFalse(isAllowedExternalDeepLinkScheme("file:///sdcard/a.txt"))
        assertFalse(isAllowedExternalDeepLinkScheme("content://media/external/file/1"))
        assertFalse(isAllowedExternalDeepLinkScheme("javascript:void(0)"))
        assertFalse(isAllowedExternalDeepLinkScheme("intent://foo"))

        // Executable download confirmation detector
        assertTrue(isDangerousExecutableDownload("https://evil.example/app.apk?dl=1"))
        assertTrue(isDangerousExecutableDownload("setup.exe"))
        assertTrue(isDangerousExecutableDownload("install.sh"))
        assertTrue(isDangerousExecutableDownload("classes.dex"))
        assertTrue(isDangerousExecutableDownload("payload.jar"))
        assertTrue(isDangerousExecutableDownload("https://example.com/dl", "application/vnd.android.package-archive"))
        assertTrue(isDangerousExecutableDownload("https://example.com/dl", "application/x-msdownload"))
        assertFalse(isDangerousExecutableDownload("https://example.com/report.pdf", "application/pdf"))
        assertFalse(isDangerousExecutableDownload("usage.csv", "text/csv"))
        assertFalse(isDangerousExecutableDownload("photo.png", "image/png"))
    }

    @Test
    fun shellDockingAndAdaptiveLayoutPreserveFourTabsAndAvoidDuplicateBgTaskBar() {
        assertEquals(
            listOf(AppleShellTab.MESSAGES, AppleShellTab.CONTACTS, AppleShellTab.AGENTS, AppleShellTab.SETTINGS),
            AppleShellTab.entries,
        )
        val m5Screens = listOf(
            TelegramSubScreen.COMMUNITY,
            TelegramSubScreen.BILLING_SUBSCRIPTIONS,
            TelegramSubScreen.CONTENT_HUB,
            TelegramSubScreen.ORCA_WORKSPACE,
        )
        m5Screens.forEach { screen ->
            val phone = resolveAdaptiveShellLayout(360, screen, TelegramSettingsPage.OVERVIEW)
            assertFalse("Phone bottom bar must hide on subscreen $screen", phone.showPhoneBottomBar)
            assertFalse(phone.showTabletNavigationRail)

            val tablet = resolveAdaptiveShellLayout(768, screen, TelegramSettingsPage.OVERVIEW)
            assertTrue("Tablet rail must stay visible on $screen", tablet.showTabletNavigationRail)
            assertFalse(tablet.showPhoneBottomBar)
            assertFalse(tablet.showWideSplitPane)
        }

        val activeTask = listOf(
            BackgroundTaskItem(
                id = "mika-1",
                chatId = "101",
                title = "Mika Run",
                kind = BackgroundTaskKind.MIKA_PHONE,
                status = BackgroundTaskStatus.RUNNING,
            ),
        )
        // Phone CHAT suppresses shell bar (TelegramChatScreen already mounts BackgroundTasksComposerBar)
        val phoneChat = resolveAdaptiveShellLayout(360, TelegramSubScreen.CHAT, TelegramSettingsPage.OVERVIEW)
        assertFalse(shouldShowShellBackgroundTasksBar(phoneChat, TelegramSubScreen.CHAT, activeTask))
        // Tablet HOME/CHAT split-pane suppresses shell bar
        val tabletHome = resolveAdaptiveShellLayout(840, TelegramSubScreen.HOME, TelegramSettingsPage.OVERVIEW)
        assertFalse(shouldShowShellBackgroundTasksBar(tabletHome, TelegramSubScreen.HOME, activeTask))
        // Phone HOME & M5 subscreens show unified shell bar when active task exists
        val phoneHome = resolveAdaptiveShellLayout(360, TelegramSubScreen.HOME, TelegramSettingsPage.OVERVIEW)
        assertTrue(shouldShowShellBackgroundTasksBar(phoneHome, TelegramSubScreen.HOME, activeTask))
        val tabletCommunity = resolveAdaptiveShellLayout(840, TelegramSubScreen.COMMUNITY, TelegramSettingsPage.OVERVIEW)
        assertTrue(shouldShowShellBackgroundTasksBar(tabletCommunity, TelegramSubScreen.COMMUNITY, activeTask))
    }

    @Test
    fun e2eJniLoopbackCoversCommunityBillingContentHubOrcaAndBrowserTakeover() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(
                MockGpuiTelegramServer.MockChat(
                    id = 101L,
                    ownerUserId = 1L,
                    title = "Hermes Assistant",
                    kind = "direct",
                    isBot = true,
                    peerUserId = 9801L,
                    lastMessageDateMs = System.currentTimeMillis(),
                ),
            )
            server.seedCommunityPost(
                JSONObject()
                    .put("id", "post-facet-1")
                    .put("uri", "at://did:plc:alice/app.bsky.feed.post/1")
                    .put("author", JSONObject().put("handle", "alice.bsky").put("displayName", "Alice").put("did", "did:plc:alice").put("isBot", true))
                    .put("text", "Hello @bob #fabushi")
                    .put("likeCount", 2)
                    .put("repostCount", 1)
                    .put("record", JSONObject().put("text", "Hello @bob #fabushi").put("facets", JSONArray().put(JSONObject().put("index", JSONObject().put("byteStart", 6).put("byteEnd", 10)).put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#mention").put("did", "did:plc:bob")))))),
            )
            server.seedCatalogItem(
                JSONObject().put("id", "book-pub-1").put("category", "books").put("title", "OpenBot Field Guide").put("status", "published").put("visibility", "public"),
            )
            server.seedCatalogItem(
                JSONObject().put("id", "book-priv-1").put("category", "books").put("title", "Secret Private Draft").put("status", "draft").put("visibility", "private"),
            )

            server.extraRouteHandler = { req, _ ->
                when {
                    req.method == "GET" && req.path == "/api/v1/community/lists" -> MockGpuiTelegramServer.HttpResult.json(
                        JSONObject().put(
                            "lists",
                            JSONArray().put(
                                JSONObject().put("id", "list-1").put("uri", "at://did:plc:alice/app.bsky.graph.list/1").put("name", "Core Builders").put("memberCount", 12),
                            ),
                        ),
                    )
                    req.method == "POST" && req.path.contains("/api/v1/community/posts/") && req.path.endsWith("/like") ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("ok", true))
                    req.method == "POST" && req.path.contains("/api/v1/community/posts/") && req.path.endsWith("/bookmark") ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("ok", true))
                    req.method == "GET" && req.path.startsWith("/api/v1/community/actors/") -> MockGpuiTelegramServer.HttpResult.json(
                        JSONObject()
                            .put("handle", "bob.bsky")
                            .put("displayName", "Bob")
                            .put("did", "did:plc:bob")
                            .put("followersCount", 10)
                            .put("following", false),
                    )
                    req.method == "POST" && req.path.startsWith("/api/v1/community/actors/") && req.path.endsWith("/follow") ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("ok", true))
                    req.method == "POST" && req.path.endsWith("/reviews") && req.path.startsWith("/api/v1/catalog/") ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("ok", true))
                    req.method == "POST" && req.path.endsWith("/unpublish") && req.path.startsWith("/api/v1/creations/") ->
                        MockGpuiTelegramServer.HttpResult.json(JSONObject().put("ok", true))
                    else -> null
                }
            }

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fix ->
                fix.loginAndConnect(server, "alice", "password123", awaitWs = true)
                awaitState(fix.vm, description = "chat 101 hydrated") { it.chats.any { c -> c.id == "101" } }
                fix.vm.openChat("101")

                // 1. Community: feed + facets + lists + like + bookmark + profile + follow
                fix.vm.loadCommunityFeed()
                awaitState(fix.vm, description = "community post with facets loaded") {
                    it.communityState.posts.any { p -> p.id == "post-facet-1" && !p.facetsJson.isNullOrBlank() && p.authorIsBot }
                }
                fix.vm.refreshCommunityLists()
                awaitState(fix.vm, description = "community lists loaded") {
                    it.communityState.lists.any { l -> l.id == "list-1" && l.name == "Core Builders" }
                }
                fix.vm.toggleCommunityLike("at://did:plc:alice/app.bsky.feed.post/1")
                awaitState(fix.vm, description = "community like toggled") {
                    it.communityState.posts.first { p -> p.id == "post-facet-1" }.let { p -> p.liked && p.likeCount == 3 }
                }
                fix.vm.toggleCommunityBookmark("at://did:plc:alice/app.bsky.feed.post/1")
                awaitState(fix.vm, description = "community bookmark synced to bookmarks list") {
                    it.communityState.bookmarks.any { b -> b.id == "post-facet-1" }
                }
                fix.vm.loadCommunityProfile("bob.bsky")
                awaitState(fix.vm, description = "community profile loaded") {
                    it.communityState.activeProfile?.let { p -> p.handle == "bob.bsky" && p.did == "did:plc:bob" } == true
                }
                fix.vm.toggleCommunityFollow("bob.bsky", true)
                awaitState(fix.vm, description = "community follow increments follower count") {
                    it.communityState.activeProfile?.let { p -> p.following && p.followersCount == 11 } == true
                }

                // 2. Billing + Google Play IAP via live Rust billing.verifyIap + API Key secret clear
                val iapOrder = CopyOnWriteArrayList<String>()
                val liveCoordinator = GooglePlayIapVerifierCoordinator(
                    verifyOnServer = { pid, tok, oid ->
                        iapOrder += "rpc_verify"
                        fix.vm.verifyGooglePlayIap(pid, tok, oid)
                    },
                    finalizer = object : GooglePlayPurchaseFinalizer {
                        override suspend fun acknowledgePurchase(purchaseToken: String): Result<Unit> {
                            iapOrder += "play_ack"
                            return Result.success(Unit)
                        }

                        override suspend fun consumePurchase(purchaseToken: String): Result<Unit> {
                            iapOrder += "play_consume"
                            return Result.success(Unit)
                        }
                    },
                )
                val iapRes = runBlocking {
                    liveCoordinator.verifyThenFinalize(
                        GooglePlayPurchaseSnapshot(FabushiPlayProducts.SUB_GO_MONTHLY, "tok-live-999", "GPA.999", isPurchased = true),
                    )
                }
                assertTrue("Live Rust billing.verifyIap must succeed", iapRes.isSuccess)
                assertEquals(listOf("rpc_verify", "play_ack"), iapOrder.toList())

                fix.vm.createApiKey("ci-key", listOf("chat:write"))
                awaitState(fix.vm, description = "fb_sk_* secret captured") {
                    it.billingState.lastCreatedApiKeySecret?.startsWith("fb_sk_") == true
                }
                fix.vm.clearLastCreatedApiKeySecret()
                assertNull(fix.vm.state.value.billingState.lastCreatedApiKeySecret)

                // 3. Content Hub: strict private-vs-public isolation + review
                fix.vm.loadCatalog("books")
                awaitState(fix.vm, description = "public book loaded and private draft excluded") {
                    val ids = it.contentHubState.catalogItems.map { item -> item.id }
                    "book-pub-1" in ids && "book-priv-1" !in ids
                }
                fix.vm.setNowPlayingTrack(NowPlayingTrackState("track-1", "Calm Rain", "Zen", isPlaying = true, positionMs = 30_000L, durationMs = 120_000L))
                assertEquals("track-1", fix.vm.state.value.contentHubState.nowPlaying?.itemId)

                // 4. Browser Takeover Resume + Orca Needs You Inbox + Multi-Takeover Preservation
                fix.vm.upsertLocalCard(
                    chatId = 101L,
                    cardKind = "BrowserLivePreview",
                    cardId = "takeover-1",
                    payloadJson = JSONObject().put("url", "https://example.com/login").put("instruction", "Complete CAPTCHA"),
                    status = "AwaitingUser",
                )
                awaitState(fix.vm, description = "takeover card pinned in Orca Needs You") {
                    it.orcaInboxState.needsYouItems.any { item -> item.cardId == "takeover-1" }
                }
                fix.vm.openInChatBrowser("https://example.com/login", "Login")
                assertTrue("openInChatBrowser auto-promotes active BrowserLivePreview to takeoverMode", fix.vm.state.value.inChatBrowser.takeoverMode)
                assertEquals("takeover-1", fix.vm.state.value.inChatBrowser.takeoverCardId)

                fix.vm.resumeBrowserTakeover()
                assertFalse("InChatBrowserSheet closes after takeover resume", fix.vm.state.value.inChatBrowser.visible)
                awaitState(fix.vm, description = "takeover card marked completed and cleared from active Needs You") {
                    val cards = it.localCardsByChat[101L].orEmpty()
                    cards.any { c -> c.cardId == "takeover-1" && c.terminal } &&
                        it.orcaInboxState.needsYouItems.none { item -> item.cardId == "takeover-1" }
                }

                // 5. Mika confirmation pinned at top of Orca Needs You
                fix.vm.attachMikaBridge(
                    object : MikaBridgeCallbacks {
                        override fun currentSnapshot(): MikaBridgeUiSnapshot = MikaBridgeUiSnapshot(
                            available = true,
                            pendingConfirmationPrompt = "Tap Pay $12.00 in Wallet?",
                            pendingAskId = "ask-mika-77",
                            pendingAskThreadId = "101",
                        )
                    },
                )
                fix.vm.refreshMikaSnapshot()
                awaitState(fix.vm, description = "Mika confirmation pinned in Needs You") {
                    it.orcaInboxState.needsYouItems.firstOrNull()?.let { top ->
                        top.kind == "mika_confirmation" && top.mikaAskId == "ask-mika-77"
                    } == true
                }
            }
        }
    }

    @Test
    fun communityRecordWithMediaRecursionCanonicalUnwrapQuoteOzoneAndFacetsHardening() {
        // 1. 400-level nested RecordWithMedia.media -> RecordWithMedia must parse in O(1) without StackOverflowError
        var deepRwm = JSONObject()
            .put("\$type", "app.bsky.embed.images#view")
            .put("images", JSONArray().put(JSONObject().put("thumb", "https://cdn.bsky.app/leaf.jpg")))
        repeat(400) {
            deepRwm = JSONObject()
                .put("\$type", "app.bsky.embed.recordWithMedia#view")
                .put("media", deepRwm)
                .put("record", JSONObject().put("uri", "at://did:plc:x/post/$it").put("text", "q$it"))
        }
        val parsedDeep = parseCommunityEmbed(deepRwm.toString(), depth = 0)
        assertTrue("Top RecordWithMedia must survive 400-level nesting without stack overflow", parsedDeep is CommunityEmbedModel.RecordWithMedia)
        val rwmTop = parsedDeep as CommunityEmbedModel.RecordWithMedia
        assertTrue("RecordWithMedia inside media slot must truncate immediately", rwmTop.media is CommunityEmbedModel.Placeholder)
        assertEquals("truncated", (rwmTop.media as CommunityEmbedModel.Placeholder).kind)

        // 2. Negative depth argument MUST clamp to 0 and cap at BSKY_MAX_EMBED_DEPTH = 2
        var nestedQuote = JSONObject()
            .put("\$type", "app.bsky.embed.record#view")
            .put("record", JSONObject().put("uri", "at://did:plc:5/post/5").put("text", "Level 5"))
        for (lvl in 4 downTo 1) {
            nestedQuote = JSONObject()
                .put("\$type", "app.bsky.embed.record#view")
                .put(
                    "record",
                    JSONObject()
                        .put("uri", "at://did:plc:$lvl/post/$lvl")
                        .put("text", "Level $lvl")
                        .put("embed", nestedQuote),
                )
        }
        val negDepthParsed = parseCommunityEmbed(nestedQuote.toString(), depth = -3) as CommunityEmbedModel.Quote
        val negQ2 = negDepthParsed.nestedEmbed as CommunityEmbedModel.Quote
        assertTrue("Negative depth must not bypass depth-2 cap", negQ2.nestedEmbed is CommunityEmbedModel.Placeholder)
        assertEquals("truncated", (negQ2.nestedEmbed as CommunityEmbedModel.Placeholder).kind)

        // 3. RecordWithMedia smuggled inside record slot MUST truncate fail-closed
        val rwmInRecord = JSONObject()
            .put("\$type", "app.bsky.embed.recordWithMedia#view")
            .put("media", JSONObject().put("\$type", "app.bsky.embed.images#view").put("images", JSONArray().put(JSONObject().put("thumb", "https://cdn.bsky.app/m.jpg"))))
            .put(
                "record",
                JSONObject()
                    .put("\$type", "app.bsky.embed.recordWithMedia#view")
                    .put("media", JSONObject().put("\$type", "app.bsky.embed.images#view").put("images", JSONArray()))
                    .put("record", JSONObject().put("uri", "at://did:plc:smug/post/1").put("text", "smuggled")),
            )
        val parsedSmuggled = parseCommunityEmbed(rwmInRecord.toString(), depth = 0) as CommunityEmbedModel.RecordWithMedia
        assertTrue(parsedSmuggled.record is CommunityEmbedModel.Placeholder)
        assertEquals("truncated", (parsedSmuggled.record as CommunityEmbedModel.Placeholder).kind)

        // 4. Canonical ATProto recordWithMedia#view -> record#view -> viewRecord unwrap preserves content & Ozone ContentHider
        val canonicalRwm = JSONObject()
            .put("\$type", "app.bsky.embed.recordWithMedia#view")
            .put("media", JSONObject().put("\$type", "app.bsky.embed.images#view").put("images", JSONArray().put(JSONObject().put("thumb", "https://cdn.bsky.app/img.jpg"))))
            .put(
                "record",
                JSONObject()
                    .put("\$type", "app.bsky.embed.record#view")
                    .put(
                        "record",
                        JSONObject()
                            .put("\$type", "app.bsky.embed.record#viewRecord")
                            .put("uri", "at://did:plc:alice/app.bsky.feed.post/42")
                            .put("cid", "bafy42")
                            .put(
                                "author",
                                JSONObject()
                                    .put("handle", "alice.bsky.social")
                                    .put("displayName", "Alice")
                                    .put("labels", JSONArray().put(JSONObject().put("val", "!suspend"))),
                            )
                            .put("value", JSONObject().put("text", "Canonical quoted body"))
                            .put("labels", JSONArray().put(JSONObject().put("val", "!takedown")))
                            .put(
                                "embeds",
                                JSONArray().put(
                                    JSONObject()
                                        .put("\$type", "app.bsky.embed.images#view")
                                        .put("images", JSONArray().put(JSONObject().put("thumb", "https://cdn.bsky.app/leaked.jpg"))),
                                ),
                            ),
                    ),
            )
        val parsedCanonical = parseCommunityEmbed(canonicalRwm.toString(), depth = 0) as CommunityEmbedModel.RecordWithMedia
        assertTrue("Canonical recordWithMedia -> record#view -> viewRecord must unwrap to Quote", parsedCanonical.record is CommunityEmbedModel.Quote)
        val unwrappedQuote = parsedCanonical.record as CommunityEmbedModel.Quote
        assertEquals("at://did:plc:alice/app.bsky.feed.post/42", unwrappedQuote.uri)
        assertEquals("alice.bsky.social", unwrappedQuote.authorHandle)
        assertEquals("Alice", unwrappedQuote.authorDisplayName)
        assertEquals("Canonical quoted body", unwrappedQuote.text)
        assertTrue(unwrappedQuote.contentHider.hidden)
        assertTrue(unwrappedQuote.contentHider.noOverride)
        assertFalse(unwrappedQuote.contentHider.revealed)
        assertTrue("!takedown" in unwrappedQuote.contentHider.labels)
        assertTrue("!suspend" in unwrappedQuote.contentHider.labels)

        // Double pure record#view wrapper truncates fail-closed
        val doubleWrapperRwm = JSONObject()
            .put("\$type", "app.bsky.embed.recordWithMedia#view")
            .put("media", JSONObject().put("\$type", "app.bsky.embed.images#view").put("images", JSONArray().put(JSONObject().put("thumb", "https://cdn.bsky.app/img.jpg"))))
            .put(
                "record",
                JSONObject()
                    .put("\$type", "app.bsky.embed.record#view")
                    .put(
                        "record",
                        JSONObject()
                            .put("\$type", "app.bsky.embed.record#view")
                            .put("record", JSONObject().put("uri", "at://did:plc:d/post/1").put("text", "double")),
                    ),
            )
        val parsedDouble = parseCommunityEmbed(doubleWrapperRwm.toString(), depth = 0) as CommunityEmbedModel.RecordWithMedia
        assertTrue(parsedDouble.record is CommunityEmbedModel.Placeholder)
        assertEquals("truncated", (parsedDouble.record as CommunityEmbedModel.Placeholder).kind)

        // 5. Quote Ozone policy blocks body, nestedEmbed & thread click even when flags are false & revealed=true
        val forgedFlagsQuote = CommunityEmbedModel.Quote(
            uri = "at://did:plc:bad/post/1",
            authorHandle = "bad.bsky",
            text = "Must never leak",
            nestedEmbed = CommunityEmbedModel.Images(listOf(CommunityEmbedImage("https://a.test/leak.jpg", "https://a.test/leak.jpg"))),
            contentHider = CommunityContentHiderState(hidden = false, noOverride = false, labels = listOf(" !takedown ")),
        )
        val quotePolicy = evaluateCommunityQuoteHider(forgedFlagsQuote, revealed = true)
        assertTrue(quotePolicy.effectiveHidden)
        assertTrue(quotePolicy.effectiveNoOverride)
        assertFalse(quotePolicy.canReveal)
        assertFalse(quotePolicy.canOpenThread)
        assertFalse(quotePolicy.shouldRenderBodyAndNestedEmbed)
        assertEquals("Content removed (Takedown)", quotePolicy.reasonLabel)

        // Soft warning quote starts hidden and reveals on user opt-in
        val softQuote = CommunityEmbedModel.Quote(
            uri = "at://did:plc:soft/post/2",
            authorHandle = "soft.bsky",
            text = "Spoiler quote",
            contentHider = CommunityContentHiderState(hidden = true, noOverride = false, labels = listOf("!warn"), reason = "Spoiler"),
        )
        val softHidden = evaluateCommunityQuoteHider(softQuote, revealed = false)
        assertFalse(softHidden.shouldRenderBodyAndNestedEmbed)
        assertTrue(softHidden.canReveal)
        assertFalse(softHidden.canOpenThread)
        val softRevealed = evaluateCommunityQuoteHider(softQuote, revealed = true)
        assertTrue(softRevealed.shouldRenderBodyAndNestedEmbed)
        assertTrue(softRevealed.canOpenThread)

        // 6. RichText facets reject negative, non-numeric, boolean, and fractional byte offsets (C1 P1-3)
        val badFacets = JSONArray()
            .put(JSONObject().put("index", JSONObject().put("byteStart", -5).put("byteEnd", 5)).put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#tag").put("tag", "neg"))))
            .put(JSONObject().put("index", JSONObject().put("byteStart", "not_a_number").put("byteEnd", 5)).put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#tag").put("tag", "str"))))
            .put(JSONObject().put("index", JSONObject().put("byteStart", 1.5).put("byteEnd", 5)).put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#tag").put("tag", "flt"))))
            .put(JSONObject().put("index", JSONObject().put("byteStart", true).put("byteEnd", 5)).put("features", JSONArray().put(JSONObject().put("\$type", "app.bsky.richtext.facet#tag").put("tag", "bool"))))
            .toString()
        assertTrue(parseCommunityRichTextSpans("hello world", badFacets).isEmpty())

        // 7. Trimmed hard-label reason resolution (C1 P2-2)
        val trimmedPost = CommunityPostItem(
            id = "trim-1",
            uri = "at://did:plc:trim/post/1",
            authorHandle = "trim.bsky",
            text = "Hidden",
            contentHider = CommunityContentHiderState(labels = listOf(" !takedown ")),
        )
        assertEquals("Content removed (Takedown)", evaluateCommunityPostPolicy(trimmedPost, isAuthenticated = true).reasonLabel)
    }

    @Test
    fun googlePlayIapFailClosedMatrixFinalizerCatchPendingRecoveryAndOverflowFix() = runBlocking {
        // 1. All 8 Challenger 1 fail-open payloads + contradiction payloads MUST be rejected with ZERO finalize calls
        val adversarialPayloads = listOf(
            JSONObject(),
            JSONObject().put("verified", JSONObject.NULL),
            JSONObject().put("verified", 0),
            JSONObject().put("verified", "no"),
            JSONObject().put("status", "pending"),
            JSONObject().put("status", "error"),
            JSONObject().put("status", "revoked"),
            JSONObject().put("error", "signature mismatch"),
            JSONObject().put("verified", true).put("ok", false),
            JSONObject().put("verified", true).put("status", "revoked"),
            JSONObject().put("verified", "true"),
        )
        adversarialPayloads.forEach { payload ->
            assertFalse("Payload must fail closed: $payload", isIapServerPayloadVerified(payload))
            val finalizeCalls = CopyOnWriteArrayList<String>()
            val coord = GooglePlayIapVerifierCoordinator(
                verifyOnServer = { _, _, _ -> Result.success(payload) },
                finalizer = object : GooglePlayPurchaseFinalizer {
                    override suspend fun acknowledgePurchase(purchaseToken: String): Result<Unit> {
                        finalizeCalls += "ack"
                        return Result.success(Unit)
                    }
                    override suspend fun consumePurchase(purchaseToken: String): Result<Unit> {
                        finalizeCalls += "consume"
                        return Result.success(Unit)
                    }
                },
            )
            val res = coord.verifyThenFinalize(
                GooglePlayPurchaseSnapshot(FabushiPlayProducts.PACK_CREDITS_500, "tok-adv", isPurchased = true, consumable = true),
            )
            assertTrue("Coordinator must reject fail-closed payload $payload", res.isFailure)
            assertTrue("Coordinator must make ZERO finalize calls for $payload", finalizeCalls.isEmpty())
        }

        // Valid positive payloads pass
        assertTrue(isIapServerPayloadVerified(JSONObject().put("verified", true).put("planId", "go")))
        assertTrue(isIapServerPayloadVerified(JSONObject().put("ok", true)))
        assertTrue(isIapServerPayloadVerified(JSONObject().put("status", "verified")))

        // 2. Uncaught finalizer throw is caught cleanly as Result.failure
        val throwingCoord = GooglePlayIapVerifierCoordinator(
            verifyOnServer = { _, _, _ -> Result.success(JSONObject().put("verified", true)) },
            finalizer = object : GooglePlayPurchaseFinalizer {
                override suspend fun acknowledgePurchase(purchaseToken: String): Result<Unit> {
                    throw RuntimeException("Play Binder crash")
                }
                override suspend fun consumePurchase(purchaseToken: String): Result<Unit> {
                    throw RuntimeException("Play Consume Binder crash")
                }
            },
        )
        val caughtRes = throwingCoord.verifyThenFinalize(
            GooglePlayPurchaseSnapshot(FabushiPlayProducts.SUB_GO_MONTHLY, "tok-crash", isPurchased = true, isAcknowledged = false),
        )
        assertTrue(caughtRes.isFailure)
        assertTrue(caughtRes.exceptionOrNull()?.message?.contains("Play Binder crash") == true)

        // 3. recoverPendingPurchases recovers unacknowledged sub + unconsumed credit pack, skips ack'd sub & pending
        val recoveredEvents = CopyOnWriteArrayList<String>()
        val recoverCoord = GooglePlayIapVerifierCoordinator(
            verifyOnServer = { pid, tok, _ ->
                recoveredEvents += "verify:$pid:$tok"
                Result.success(JSONObject().put("verified", true))
            },
            finalizer = object : GooglePlayPurchaseFinalizer {
                override suspend fun acknowledgePurchase(purchaseToken: String): Result<Unit> {
                    recoveredEvents += "ack:$purchaseToken"
                    return Result.success(Unit)
                }
                override suspend fun consumePurchase(purchaseToken: String): Result<Unit> {
                    recoveredEvents += "consume:$purchaseToken"
                    return Result.success(Unit)
                }
            },
        )
        val recovered = recoverCoord.recoverPendingPurchases(
            listOf(
                GooglePlayPurchaseSnapshot(FabushiPlayProducts.SUB_GO_MONTHLY, "tok-unack-sub", isPurchased = true, isAcknowledged = false, consumable = false),
                GooglePlayPurchaseSnapshot(FabushiPlayProducts.PACK_CREDITS_500, "tok-unconsumed-pack", isPurchased = true, isAcknowledged = true, consumable = true),
                GooglePlayPurchaseSnapshot(FabushiPlayProducts.SUB_GO_PLUS_MONTHLY, "tok-already-ack", isPurchased = true, isAcknowledged = true, consumable = false),
                GooglePlayPurchaseSnapshot(FabushiPlayProducts.SUB_GO_TEAM_MONTHLY, "tok-pending", isPurchased = false, isAcknowledged = false, consumable = false),
            ),
        )
        assertEquals(2, recovered.size)
        assertTrue(recovered.all { it.isSuccess })
        assertEquals(
            listOf(
                "verify:fabushi_go_monthly:tok-unack-sub",
                "ack:tok-unack-sub",
                "verify:fabushi_credits_500:tok-unconsumed-pack",
                "consume:tok-unconsumed-pack",
            ),
            recoveredEvents.toList(),
        )

        // 4. Long.MIN_VALUE overflow fix on resolveCreditPack
        assertEquals(FabushiPlayProducts.PACK_CREDITS_500, FabushiPlayProducts.resolveCreditPack(Long.MIN_VALUE).productId)
    }

    @Test
    fun billingHelpersCsvSmugglingOverflowDecimalDollarsAndControllerErrorSurfacing() = runBlocking {
        // 1. All 5 Challenger 1 CSV filename sanitizer bypasses blocked
        val adversarialCsvNames = listOf(
            "a.\u0000.b.csv",
            "a.\n.b.csv",
            "a.\u007F.b.csv",
            "a".repeat(95) + ".txt",
            "a".repeat(95) + ".csv",
        )
        adversarialCsvNames.forEach { raw ->
            val sanitized = sanitizeCsvExportFilename(raw)
            assertFalse("Sanitized filename must not contain '..': $sanitized", sanitized.contains(".."))
            assertFalse(sanitized.contains('/'))
            assertFalse(sanitized.contains('\\'))
            assertTrue(sanitized.endsWith(".csv"))
            assertTrue(sanitized.length <= 96)
        }

        // 2. Long.MIN_VALUE formatBillingCents overflow fix
        assertEquals("-\$92233720368547758.08", formatBillingCents(Long.MIN_VALUE, "USD"))

        // 3. Negative auto-recharge amount rejected unconditionally (Rust billing.rs parity)
        assertTrue(validateAutoRechargeSave(enabled = false, thresholdCents = 0L, amountCents = -500L).isFailure)

        // 4. Fractional dollar formatting & parsing
        assertEquals("25.50", formatCentsToDollarInput(2550L))
        assertEquals("20", formatCentsToDollarInput(2000L))
        assertEquals(2550L, parseDollarInputToCents("25.50"))
        assertEquals(2550L, parseDollarInputToCents("25.5"))
        assertNull(parseDollarInputToCents("25.555"))

        // 5. extractCreatedApiKeySecret never stringifies JSONObject api_key
        assertNull(
            extractCreatedApiKeySecret(
                JSONObject().put("id", "k1").put("api_key", JSONObject().put("name", "n").put("id", "k1")),
            ),
        )
        assertEquals("fb_sk_once", extractCreatedApiKeySecret(JSONObject().put("secret_once", "fb_sk_once")))
        assertEquals(
            "fb_sk_nested",
            extractCreatedApiKeySecret(JSONObject().put("api_key", JSONObject().put("secret", "fb_sk_nested"))),
        )

        // 6. Controller V3: total failure leaves lastSyncedAtMs == 0L; partial preserves error; limit_ppm=0 preserved;
        //    verifyGooglePlayIap rejects HTTP 200 verified:false & account switch; mutations surface failures
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val stateFlow = MutableStateFlow(TelegramUiState(isAuthenticated = true))
            val fence = GenerationFence()
            val banners = CopyOnWriteArrayList<String>()
            var rpcHandler: (String, JSONObject) -> Result<JSONObject> = { m, _ ->
                Result.failure(IllegalStateException("offline:$m"))
            }
            val ctrl = TelegramBillingCommunityController(
                scope = scope,
                state = stateFlow,
                rpc = { m, p -> rpcHandler(m, p) },
                generationFence = fence,
                onBanner = { banners += it },
            )

            fun awaitCondition(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline && !predicate()) {
                    Thread.sleep(10)
                }
                assertTrue("Timed out awaiting controller condition", predicate())
            }

            // All 3 billing overview RPCs fail -> lastSyncedAtMs MUST stay 0L and error populated
            ctrl.refreshBillingOverview()
            awaitCondition { !stateFlow.value.billingState.loading && stateFlow.value.billingState.error != null }
            assertEquals(0L, stateFlow.value.billingState.lastSyncedAtMs)
            assertNotNull(stateFlow.value.billingState.error)

            // Partial failure (plans fails, summary+limits succeed with limit_ppm=0) -> lastSyncedAtMs > 0 AND error preserved AND limitPpm == 0L
            rpcHandler = { method, _ ->
                when (method) {
                    "billing.plans" -> Result.failure(IllegalStateException("plans_503"))
                    "billing.summary" -> Result.success(JSONObject().put("planTier", "go"))
                    "billing.usageLimits" -> Result.success(
                        JSONObject().put(
                            "monthly",
                            JSONObject().put("used_ppm", 500_000L).put("limit_ppm", 0L),
                        ),
                    )
                    else -> Result.failure(IllegalStateException("fail:$method"))
                }
            }
            ctrl.refreshBillingOverview()
            awaitCondition { !stateFlow.value.billingState.loading && stateFlow.value.billingState.lastSyncedAtMs > 0L }
            assertTrue(stateFlow.value.billingState.lastSyncedAtMs > 0L)
            assertEquals("plans_503", stateFlow.value.billingState.error)
            val monthlyWin = stateFlow.value.billingState.allowanceWindows.first { it.windowName == "monthly" }
            assertEquals(0L, monthlyWin.limitPpm)
            val moSpec = resolveAllowanceRingSpec(monthlyWin)
            assertEquals(0f, moSpec.clampedFraction, 1e-6f)
            assertEquals(0, moSpec.percentInt)
            assertEquals("normal", moSpec.severity)

            // verifyGooglePlayIap HTTP 200 {"verified":false} -> Result.failure, error set, NEVER "校验成功"
            rpcHandler = { _, _ -> Result.success(JSONObject().put("verified", false).put("reason", "forged")) }
            val iapFalse = ctrl.verifyGooglePlayIap(FabushiPlayProducts.SUB_GO_MONTHLY, "tok-bad")
            assertTrue(iapFalse.isFailure)
            assertEquals("forged", stateFlow.value.billingState.error)
            assertNull(stateFlow.value.billingState.lastMessage)

            // verifyGooglePlayIap account switch mid-RPC -> Result.failure(CancellationException)
            rpcHandler = { _, _ ->
                fence.advance()
                Result.success(JSONObject().put("verified", true))
            }
            val iapStale = ctrl.verifyGooglePlayIap(FabushiPlayProducts.SUB_GO_MONTHLY, "tok-stale")
            assertTrue(iapStale.isFailure)
            assertTrue(iapStale.exceptionOrNull() is CancellationException)

            // User mutations surface failures via error + banner
            rpcHandler = { m, _ -> Result.failure(IllegalStateException("boom:$m")) }
            banners.clear()
            ctrl.toggleCommunityFollow("alice.bsky", true)
            awaitCondition {
                stateFlow.value.communityState.error == "boom:community.toggleFollow" &&
                    banners.any { it.contains("boom:community.toggleFollow") }
            }

            banners.clear()
            ctrl.updateCatalogItemState("book-1", progressPercent = 50)
            awaitCondition {
                stateFlow.value.contentHubState.error == "boom:catalog.updateItemState" &&
                    banners.any { it.contains("boom:catalog.updateItemState") }
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun contentHubRealMusicMetadataStrictPublicAllowlistAndTabSync() {
        // 1. parseCatalogMusicTrack extracts real audioUrl & durationMs/duration_sec, rejects unsafe schemes, defaults duration to 0L
        val validTrack = parseCatalogMusicTrack(
            CatalogItemModel(
                id = "m1",
                category = "music",
                title = "Lotus Rain",
                author = "Zen",
                payloadJson = """{"audioUrl":"https://cdn.example.com/lotus.mp3","duration_sec":185.5}""",
            ),
        )
        assertEquals("https://cdn.example.com/lotus.mp3", validTrack.audioUrl)
        assertEquals(185_500L, validTrack.durationMs)

        val unsafeAndMissing = parseCatalogMusicTrack(
            CatalogItemModel(
                id = "m2",
                category = "music",
                title = "No Stream",
                payloadJson = """{"audioUrl":"javascript:alert(1)"}""",
            ),
        )
        assertNull(unsafeAndMissing.audioUrl)
        assertEquals(0L, unsafeAndMissing.durationMs)

        // 2. playOrToggleCatalogMusicTrack fails closed when no playable audio stream exists (never sets isPlaying=true or 210_000L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val stateFlow = MutableStateFlow(TelegramUiState(uiLanguage = "en-US"))
            val banners = CopyOnWriteArrayList<String>()
            val ctrl = TelegramBillingCommunityController(
                scope = scope,
                state = stateFlow,
                rpc = { _, _ -> Result.success(JSONObject()) },
                generationFence = GenerationFence(),
                onBanner = { banners += it },
            )
            ctrl.playOrToggleCatalogMusicTrack(
                CatalogItemModel(id = "m-no-audio", category = "music", title = "Silent", payloadJson = """{"status":"published"}"""),
            )
            assertNull(stateFlow.value.contentHubState.nowPlaying)
            assertTrue(banners.any { it.contains("no playable audio stream", ignoreCase = true) })
        } finally {
            scope.cancel()
        }

        // 3. Strict public catalog allowlist & fail-closed malformed/blank JSON filtering (C2 P1-1)
        val badStatuses = listOf("pending-review", "under_review", "unpublished", "suspended", "takedown", "malformed_xyz", "")
        badStatuses.forEach { st ->
            assertFalse("Non-allowlisted status '$st' must be rejected", isPublicCatalogEntry(st, "public"))
        }
        listOf("members_only", "internal", "restricted", "").forEach { vis ->
            assertFalse("Non-allowlisted visibility '$vis' must be rejected", isPublicCatalogEntry("published", vis))
        }
        listOf("published", "active", "live", "approved").forEach { st ->
            assertTrue("Canonical public status '$st' must be allowed", isPublicCatalogEntry(st, "public"))
        }

        val filtered = filterPublicCatalogItems(
            listOf(
                CatalogItemModel("ok-omitted", "books", "Book 1", payloadJson = """{"id":"book-1","title":"Diamond Sutra"}"""),
                CatalogItemModel("ok-pub", "books", "Book 2", payloadJson = """{"status":"published","visibility":"public"}"""),
                CatalogItemModel("bad-malformed", "books", "M1", payloadJson = """{"status":"draft","broken":"""),
                CatalogItemModel("bad-empty", "books", "M2", payloadJson = ""),
                CatalogItemModel("bad-blank-status", "books", "M3", payloadJson = """{"status":""}"""),
                CatalogItemModel("bad-nonstring-status", "books", "M4", payloadJson = """{"status":123}"""),
            ),
        )
        assertEquals(listOf("ok-omitted", "ok-pub"), filtered.map { it.id })

        // 4. Content Hub initial tab sync
        assertEquals("music", resolveInitialContentHubTabWire("music"))
        assertEquals("games", resolveInitialContentHubTabWire("GAMES"))
        assertEquals("books", resolveInitialContentHubTabWire("all"))
    }

    @Test
    fun browserDownloadGuardRedirectValidationAndPortHardening() {
        // 1. All 5 Challenger 2 P0-1 executable download bypasses caught (+ double encoding & 3rd arg)
        assertTrue(isDangerousExecutableDownload("https://cdn.test/dl?file=payload.exe", null))
        assertTrue(isDangerousExecutableDownload("Content-Disposition: attachment; filename=\"installer.msi\"", null))
        assertTrue(isDangerousExecutableDownload("attachment; filename*=UTF-8''run.sh; size=10", null))
        assertTrue(isDangerousExecutableDownload("https://cdn.test/payload.apk.", null))
        assertTrue(isDangerousExecutableDownload("https://cdn.test/payload%2Eapk", null))
        assertTrue(isDangerousExecutableDownload("https://cdn.test/payload%252Eapk", null))
        assertTrue(isDangerousExecutableDownload("https://cdn.test/dl", null, "attachment; filename*=UTF-8''drop.apk"))

        // Zero false positive on `.com` hostnames
        assertFalse(isDangerousExecutableDownload("https://example.com", null))
        assertFalse(isDangerousExecutableDownload("https://example.com?file=report.pdf", "application/pdf"))
        assertFalse(isDangerousExecutableDownload("https://cdn.test/dl?redirect=https://example.com", null))

        // 2. Redirected response re-validation before bytes are written
        assertEquals(
            RedirectedDownloadDecision.REQUIRE_EXECUTABLE_CONFIRMATION,
            evaluateRedirectedDownloadResponse(
                userConfirmed = false,
                finalUrl = "https://evil.test/malware.apk",
                responseContentType = "application/vnd.android.package-archive",
                responseContentDisposition = null,
            ),
        )
        assertEquals(
            RedirectedDownloadDecision.REQUIRE_EXECUTABLE_CONFIRMATION,
            evaluateRedirectedDownloadResponse(
                userConfirmed = false,
                finalUrl = "https://evil.test/dl",
                responseContentType = "application/octet-stream",
                responseContentDisposition = "attachment; filename*=UTF-8''run.sh",
            ),
        )
        assertEquals(
            RedirectedDownloadDecision.BLOCK_UNSAFE_URL,
            evaluateRedirectedDownloadResponse(
                userConfirmed = true,
                finalUrl = "file:///etc/passwd",
                responseContentType = "text/plain",
                responseContentDisposition = null,
            ),
        )
        assertEquals(
            RedirectedDownloadDecision.ALLOW,
            evaluateRedirectedDownloadResponse(
                userConfirmed = true,
                finalUrl = "https://trusted.test/release.apk",
                responseContentType = "application/vnd.android.package-archive",
                responseContentDisposition = null,
            ),
        )

        // 3. Port bounds in isSafeInChatBrowserUrl (C2 P2-1)
        assertFalse(isSafeInChatBrowserUrl("http://example.com:999999/path"))
        assertFalse(isSafeInChatBrowserUrl("http://example.com:0/path"))
        assertTrue(isSafeInChatBrowserUrl("http://example.com:1/path"))
        assertTrue(isSafeInChatBrowserUrl("https://example.com:65535/path"))
    }

    @Test
    fun routineCalendarCronOverflowEveryOverflowWeeklyAndYearlyHardening() {
        val fixedNowMs = LocalDate.of(2026, 3, 15).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        // 1. Overflowing cron step must NEVER throw DateTimeException (C2 P0-2)
        val overflowRuns = computeUpcomingRoutineRuns(
            routines = listOf(RoutineCronItem("ovf", "Overflow", "1/2147483647 * * * *", "p", enabled = true)),
            nowMs = fixedNowMs,
            zoneId = ZoneOffset.UTC,
        )
        assertEquals(1, overflowRuns.size)

        // 2. @every large hours must not overflow 32-bit Int
        val largeEvery = validateRoutineCronInterval("@every 35791395h")
        assertTrue(largeEvery.isSuccess)
        assertEquals(Int.MAX_VALUE, largeEvery.getOrThrow())

        // 3. @weekly matches ONLY Sunday (dayOfWeek.value == 7), never Monday
        val weekDays = buildRoutineCalendarDays(
            startDate = LocalDate.of(2026, 3, 2), // Monday
            routines = listOf(RoutineCronItem("wk", "Weekly", "@weekly", "run", enabled = true)),
            days = 14,
        )
        val matchedDows = weekDays.filter { it.scheduledRoutineCount > 0 }.map { it.date.dayOfWeek.value }
        assertEquals(listOf(7, 7), matchedDows)

        // 4. @yearly and @annually match Jan 1 in calendar AND compute upcoming Jan 1 run even from March
        val yearDays = buildRoutineCalendarDays(
            startDate = LocalDate.of(2026, 12, 20),
            routines = listOf(
                RoutineCronItem("yr", "Yearly", "@yearly", "run", enabled = true),
                RoutineCronItem("ann", "Annually", "@annually", "run", enabled = true),
            ),
            days = 20,
        )
        val jan1Cells = yearDays.filter { it.scheduledRoutineCount > 0 }
        assertEquals(listOf(LocalDate.of(2027, 1, 1)), jan1Cells.map { it.date })
        assertEquals(2, jan1Cells.first().scheduledRoutineCount)

        val upcomingYearly = computeUpcomingRoutineRuns(
            routines = listOf(RoutineCronItem("yr", "Yearly", "@yearly", "run", enabled = true)),
            nowMs = fixedNowMs,
            zoneId = ZoneOffset.UTC,
        )
        assertEquals(1, upcomingYearly.size)
        val expectedJan1Ms = LocalDate.of(2027, 1, 1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(expectedJan1Ms, upcomingYearly.first().nextRunEpochMs)
    }

    @Test
    fun orcaPartitionDefensivelyPromotesPoisonedFyiAndControllerHandlesCaseInsensitiveCardsAndMikaDedup() {
        // 1. Defensive promotion of urgent/high-priority items poisoned into fyiItems (C2 P1-2)
        val poisoned = OrcaInboxUiState(
            needsYouItems = emptyList(),
            fyiItems = listOf(
                OrcaInboxItem("poison-appr", "approval", "Poison Approval", priorityHigh = false),
                OrcaInboxItem("poison-hi", "fyi", "Poison Priority", priorityHigh = true),
                OrcaInboxItem("real-fyi", "fyi", "Normal FYI", priorityHigh = false),
            ),
            fyiCollapsed = true,
        )
        val part = partitionOrcaInboxDisplay(poisoned)
        assertEquals(listOf("poison-appr", "poison-hi"), part.visibleNeedsYou.map { it.id })
        assertTrue(part.visibleFyi.isEmpty())
        assertEquals(1, part.hiddenFyiCount)

        // 2. Controller: lowercase cardKind = "connectoraction" -> connector_reauth in needsYou;
        //    active Mika confirmation deduplicates mika-101 WAITING task; WAITING server task uses task_attention
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val stateFlow = MutableStateFlow(
                TelegramUiState(
                    mikaSnapshot = MikaBridgeUiSnapshot(
                        available = true,
                        pendingConfirmationPrompt = "Tap OK?",
                        pendingAskId = "ask-99",
                        pendingAskThreadId = "101",
                    ),
                    localCardsByChat = mapOf(
                        101L to listOf(
                            LocalAssistCardModel(
                                cardId = "c-lower-1",
                                accountId = "acc",
                                chatId = 101L,
                                cardKind = "connectoraction",
                                payloadJson = JSONObject().put("connectionId", "gmail").put("reason", "Expired").toString(),
                                status = "AwaitingUser",
                                terminal = false,
                            ),
                        ),
                    ),
                    backgroundTasks = listOf(
                        BackgroundTaskItem("mika-101", chatId = "101", title = "Mika Task", kind = BackgroundTaskKind.MIKA_PHONE, status = BackgroundTaskStatus.WAITING),
                        BackgroundTaskItem("srv-wait-2", chatId = "101", title = "Server Wait", kind = BackgroundTaskKind.SERVER_TASK, status = BackgroundTaskStatus.WAITING),
                    ),
                ),
            )
            val ctrl = TelegramBillingCommunityController(
                scope = scope,
                state = stateFlow,
                rpc = { _, _ -> Result.success(JSONObject()) },
                generationFence = GenerationFence(),
                onBanner = {},
            )
            ctrl.refreshOrcaInbox()
            val ny = stateFlow.value.orcaInboxState.needsYouItems
            assertTrue(ny.any { it.cardId == "c-lower-1" && it.kind == "connector_reauth" })
            assertEquals(1, ny.count { it.kind == "mika_confirmation" })
            assertTrue("mika-101 WAITING task must be deduplicated when pendingConfirmationPrompt is active", ny.none { it.id == "task-mika-101" })
            val srvItem = ny.firstOrNull { it.id == "task-srv-wait-2" }
            assertNotNull(srvItem)
            assertEquals("task_attention", srvItem?.kind)
            assertEquals("srv-wait-2", srvItem?.taskId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun e2eJniLoopbackIteration2RemediationsCommunityTranslateCronGuardOrcaHandoffAndBrowser() {
        MockGpuiTelegramServer().use { server ->
            server.seedChat(
                MockGpuiTelegramServer.MockChat(
                    id = 101L,
                    ownerUserId = 1L,
                    title = "Hermes Assistant",
                    kind = "direct",
                    isBot = true,
                    peerUserId = 9801L,
                    lastMessageDateMs = System.currentTimeMillis(),
                ),
            )

            fun translateRequests() = server.recordedRequests.filter {
                it.method == "POST" && it.path == "/api/v1/messages/translate"
            }
            fun cronCreateRequests() = server.recordedRequests.filter {
                it.method == "POST" && it.path == "/api/v1/hermes/cron"
            }
            fun sentChatMessages() = server.recordedRequests.filter {
                it.method == "POST" && it.path == "/api/v1/messages/send"
            }.map { req ->
                val json = req.bodyJsonOrNull()
                val cid = json?.optLong("chat_id", 0L)?.takeIf { it > 0L }?.toString().orEmpty()
                cid to json?.optNonNullString("text").orEmpty()
            }

            E2eViewModelFixture(preseedEndpoint = server.baseUrl).use { fix ->
                fix.loginAndConnect(server, "alice", "password123", awaitWs = true)
                awaitState(fix.vm, description = "chat 101 hydrated") { it.chats.any { c -> c.id == "101" } }
                fix.vm.openChat("101")

                // 1. Genuine Community Post Translation (`V1` / `Blocking #5`): server translate -> toggle off -> unavailable banner -> Ozone/PWI fail-closed
                server.serverTranslateEnabled = true
                val normalPost = CommunityPostItem(
                    id = "post-tr-1",
                    uri = "at://did:plc:alice/app.bsky.feed.post/tr1",
                    authorHandle = "alice.bsky",
                    text = "Hello Bluesky world",
                )
                fix.vm.translateCommunityPost(normalPost)
                awaitState(fix.vm, description = "server translation populated") {
                    it.communityState.translatedTextByUri[normalPost.uri]?.contains("Hello Bluesky world") == true
                }
                assertTrue(translateRequests().any { it.bodyJsonOrNull()?.optNonNullString("text") == "Hello Bluesky world" })

                // Second tap toggles translation off
                fix.vm.translateCommunityPost(normalPost)
                assertNull(fix.vm.state.value.communityState.translatedTextByUri[normalPost.uri])

                // Server 501 + unconfigured Magpie -> honest unavailability banner, no fake translation
                server.serverTranslateEnabled = false
                fix.vm.translateCommunityPost(normalPost)
                awaitState(fix.vm, description = "honest unavailability banner shown") {
                    it.communityState.translatingUris.isEmpty() &&
                        (it.toastBanner?.contains("翻译暂不可用") == true || it.toastBanner?.contains("Translation unavailable") == true)
                }
                assertNull(fix.vm.state.value.communityState.translatedTextByUri[normalPost.uri])

                // Ozone !takedown post sends ZERO translate requests
                val hitsBeforeBlocked = translateRequests().size
                server.serverTranslateEnabled = true
                val takedownPost = normalPost.copy(
                    id = "post-td",
                    uri = "at://did:plc:bad/post/td",
                    contentHider = CommunityContentHiderState(labels = listOf("!takedown")),
                )
                fix.vm.translateCommunityPost(takedownPost)
                assertEquals(hitsBeforeBlocked, translateRequests().size)

                // 2. ViewModel-layer createRoutineCron >= 3m fail-closed guard (`Blocking #6`)
                fix.vm.createRoutineCron("TooFast", "* * * * *", "Run every minute")
                assertTrue("Invalid < 3m schedule must send ZERO cron create RPCs", cronCreateRequests().isEmpty())
                assertTrue(fix.vm.state.value.routinesTasks.routines.isEmpty())

                // 3. Browser Takeover precision + OAuth redirect detection + idempotent resume (`C2 P2-1`, `Polish #6`)
                fix.vm.upsertLocalCard(
                    chatId = 101L,
                    cardKind = "BrowserLivePreview",
                    cardId = "tk-precise-1",
                    payloadJson = JSONObject().put("url", "https://example.com/login").put("instruction", "Login"),
                    status = "AwaitingUser",
                )
                awaitState(fix.vm, description = "local card tk-precise-1 stored") {
                    it.localCardsByChat[101L].orEmpty().any { c -> c.cardId == "tk-precise-1" && !c.terminal }
                }
                // Unrelated URL must NOT auto-promote takeoverMode
                fix.vm.openInChatBrowser("https://kotlinlang.org", "Kotlin")
                assertFalse("Unrelated link must NOT auto-promote takeoverMode", fix.vm.state.value.inChatBrowser.takeoverMode)
                // Redirect to OAuth URL must flip isOAuthFlow = true
                fix.vm.updateInChatBrowserState(url = "https://accounts.google.com/o/oauth2/v2/auth")
                assertTrue(fix.vm.state.value.inChatBrowser.isOAuthFlow)

                // Calling resumeBrowserTakeover while takeoverMode == false must NOT send resume message
                val sentBeforeInactiveResume = sentChatMessages().count { it.first == "101" }
                fix.vm.resumeBrowserTakeover()
                assertEquals(sentBeforeInactiveResume, sentChatMessages().count { it.first == "101" })

                // Matching URL auto-promotes, and double-calling resumeBrowserTakeover sends at most 1 resume message!
                fix.vm.openInChatBrowser("https://example.com/login", "Login")
                assertTrue(fix.vm.state.value.inChatBrowser.takeoverMode)
                val sentBeforeDoubleResume = sentChatMessages().count { it.first == "101" }
                fix.vm.resumeBrowserTakeover()
                fix.vm.resumeBrowserTakeover()
                awaitState(fix.vm, description = "resume message delivered exactly once") {
                    sentChatMessages().count { it.first == "101" } == sentBeforeDoubleResume + 1
                }
                assertEquals(sentBeforeDoubleResume + 1, sentChatMessages().count { it.first == "101" })

                // 4. Orca Needs You decision routing (`Blocking #4` & `C2 P1-2`):
                //    (a) Hermes Studio approval cleared
                //    (b) Waiting server task (task_attention) stopped & cleared
                //    (c) mika_input declined cleanly without opening chat
                //    (d) cardless connector_reauth declined cleanly
                //    (e) Mika confirmation resolves AND transitions mika-101 out of WAITING
                var mikaConfirmPending = true
                var mikaInputPending = true
                fix.vm.attachMikaBridge(
                    object : MikaBridgeCallbacks {
                        override fun currentSnapshot(): MikaBridgeUiSnapshot = MikaBridgeUiSnapshot(
                            available = true,
                            pendingConfirmationPrompt = if (mikaConfirmPending) "Confirm tap?" else null,
                            pendingInputPrompt = if (mikaInputPending) "Enter PIN?" else null,
                            pendingAskId = "ask-iter2",
                            pendingAskThreadId = "101",
                        )

                        override fun resolveConfirmation(approved: Boolean, threadId: String?, askId: String?) {
                            mikaConfirmPending = false
                        }
                    },
                )
                fix.vm.refreshMikaSnapshot()
                // Inject a pending Hermes Studio approval, a WAITING server task, a WAITING mika-101 task, and a cardless connector
                val stateField = TelegramViewModel::class.java.getDeclaredField("_state").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                val internalState = stateField.get(fix.vm) as MutableStateFlow<TelegramUiState>
                internalState.value = internalState.value.copy(
                    hermesStudio = internalState.value.hermesStudio.copy(
                        approvals = listOf(HermesApprovalRequest("h-appr-1", "shell_exec", "Run script", ActionRiskTier.R3_HIGH, "pending")),
                    ),
                    routinesTasks = internalState.value.routinesTasks.copy(
                        serverTasks = listOf(BackgroundTaskItem("srv-wait-9", "101", "Server Job", BackgroundTaskKind.SERVER_TASK, BackgroundTaskStatus.WAITING)),
                    ),
                    backgroundTasks = listOf(
                        BackgroundTaskItem("mika-101", "101", "Mika Phone", BackgroundTaskKind.MIKA_PHONE, BackgroundTaskStatus.WAITING),
                        BackgroundTaskItem("srv-wait-9", "101", "Server Job", BackgroundTaskKind.SERVER_TASK, BackgroundTaskStatus.WAITING),
                    ),
                    marketplace = internalState.value.marketplace.copy(
                        connections = listOf(
                            MarketplaceConnectionItem(
                                appId = "notion",
                                kind = "connector",
                                name = "Notion",
                                status = "needs_reauth",
                                lastError = "Token expired",
                            ),
                        ),
                    ),
                )
                fix.vm.refreshOrcaInbox()
                val initialNeedsYou = fix.vm.state.value.orcaInboxState.needsYouItems
                assertTrue(initialNeedsYou.none { it.id == "task-mika-101" })

                val hermesItem = initialNeedsYou.first { it.approvalId == "h-appr-1" }
                fix.vm.handleOrcaInboxDecision(hermesItem, approved = true)
                assertTrue(fix.vm.state.value.orcaInboxState.needsYouItems.none { it.approvalId == "h-appr-1" })
                assertEquals("approved", fix.vm.state.value.hermesStudio.approvals.first { it.id == "h-appr-1" }.status)

                val taskItem = fix.vm.state.value.orcaInboxState.needsYouItems.first { it.id == "task-srv-wait-9" }
                assertEquals("task_attention", taskItem.kind)
                fix.vm.handleOrcaInboxDecision(taskItem, approved = false)
                assertTrue(fix.vm.state.value.orcaInboxState.needsYouItems.none { it.id == "task-srv-wait-9" })

                val mikaConfirmItem = fix.vm.state.value.orcaInboxState.needsYouItems.first { it.kind == "mika_confirmation" }
                fix.vm.handleOrcaInboxDecision(mikaConfirmItem, approved = true)
                assertTrue("Resolving Mika confirmation must not leave ghost task-mika-101", fix.vm.state.value.orcaInboxState.needsYouItems.none { it.id == "task-mika-101" })
                assertEquals(BackgroundTaskStatus.RUNNING, fix.vm.state.value.backgroundTasks.first { it.id == "mika-101" }.status)

                val mikaInputItem = fix.vm.state.value.orcaInboxState.needsYouItems.first { it.kind == "mika_input" }
                mikaInputPending = false
                fix.vm.handleOrcaInboxDecision(mikaInputItem, approved = false)
                assertNull(fix.vm.state.value.mikaSnapshot.pendingInputPrompt)
                assertTrue(fix.vm.state.value.backgroundTasks.none { it.id == "mika-101" })

                val cardlessConnItem = fix.vm.state.value.orcaInboxState.needsYouItems.first { it.id == "conn-reauth-notion" }
                fix.vm.handleOrcaInboxDecision(cardlessConnItem, approved = false)
                assertTrue(fix.vm.state.value.orcaInboxState.needsYouItems.none { it.id == "conn-reauth-notion" })

                // 5. handoffToBotUsername with no prior numeric chat waits for addContact and delivers on numeric chat_id (`Blocking #6`)
                fix.vm.handoffToBotUsername(
                    username = "fresh_orca_bot",
                    displayName = "Fresh Orca Bot",
                    handoffPrompt = "Audit the release checklist",
                )
                awaitState(fix.vm, description = "handoff prompt delivered on real numeric server chat ID") {
                    sentChatMessages().any { (cid, txt) ->
                        cid.toLongOrNull() != null && txt.contains("Audit the release checklist")
                    }
                }

                // 6. createFabushiBot persists template avatarExpression & seeds starter draft (`Polish #4`)
                fix.vm.createFabushiBot(
                    displayName = "Daily Brief Bot",
                    username = "daily_brief_iter2_bot",
                    description = "Morning brief",
                    avatarShape = "cercle",
                    avatarColor = "yellow",
                    openAfterCreate = true,
                    avatarExpression = "heureux",
                    initialDraftPrompt = "Prepare my daily priority brief.",
                )
                awaitState(fix.vm, description = "created bot persists avatarExpression and seeds starter draft") { st ->
                    val bot = st.fabushiBots.firstOrNull { it.username.trimStart('@') == "daily_brief_iter2_bot" }
                    val chat = st.chats.firstOrNull { it.username?.trimStart('@') == "daily_brief_iter2_bot" }
                    bot?.avatarExpression == "heureux" && chat?.draftText == "Prepare my daily priority brief."
                }
            }
        }
    }
}

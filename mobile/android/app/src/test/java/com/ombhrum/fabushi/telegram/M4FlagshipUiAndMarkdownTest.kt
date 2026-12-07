package com.ombhrum.fabushi.telegram

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.ombhrum.fabushi.ConversationKind
import com.ombhrum.fabushi.e2e.harness.E2eViewModelFixture
import com.ombhrum.fabushi.e2e.harness.MainDispatcherRule
import com.ombhrum.fabushi.e2e.harness.MockGpuiTelegramServer
import com.ombhrum.fabushi.e2e.harness.TestFabushiApplication
import com.ombhrum.fabushi.e2e.harness.awaitState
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
 * Comprehensive JVM Verification Suite for M4 Flagship Desktop-Parity UI,
 * Flower & Fruit Angora Plush Avatars, 58-Token OKLab Theme Engine,
 * CommonMark 0.30.1 + GFM Markdown AST, Composer E07 Guards, and Adaptive Tablet Rail.
 */
class M4FlagshipUiAndMarkdownTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    // ========================================================================
    // 1. Flower & Fruit Angora Plush Avatar Engine (R11 / E03 / E18)
    // ========================================================================

    @Test
    fun `fnv1a UTF-16 hash matches exact Desktop offset basis and deterministic indexing`() {
        // E03: empty string must hash strictly to offset basis 0x811c9dc5u (never substitute fallback)
        assertEquals(0x811c9dc5u, fnv1aUtf1632(""))
        assertEquals(fnv1aUtf1632("mika-agent"), fnv1aUtf1632("mika-agent"))
        assertNotEquals(fnv1aUtf1632("agent-a"), fnv1aUtf1632("agent-b"))

        for (i in 0 until 200) {
            val idx = stableIndex("seed-$i:shape", 13)
            assertTrue("stableIndex out of bounds: $idx", idx in 0 until 13)
        }
        val phase = avatarAnimationPhase("seed-alpha")
        assertTrue("phase must lie in [0.0, 1.4), got $phase", phase in 0.0..1.4)
    }

    @Test
    fun `all 14 silhouettes emit 64 finite polar vertices and goutte is excluded from picker and seeded remap`() {
        assertEquals(14, PlushShape.entries.size)
        assertEquals(13, PlushShape.SELECTABLE.size)
        assertEquals(6, PlushShape.FLOWERS.size)
        assertEquals(7, PlushShape.FRUITS.size)
        assertFalse("Internal goutte must not appear in picker", PlushShape.GOUTTE in PlushShape.SELECTABLE)

        for (shape in PlushShape.entries) {
            val verts = computePlushPolarVertices(shape)
            assertEquals("Expected 64 polar vertices for ${shape.wireId}", 64, verts.size)
            verts.forEach { pt ->
                assertTrue("Non-finite X in ${shape.wireId}", pt.x.isFinite())
                assertTrue("Non-finite Y in ${shape.wireId}", pt.y.isFinite())
            }
        }

        // Legacy Android & semantic aliases resolve cleanly
        assertEquals(PlushShape.CERCLE, PlushShape.parseOrNull("classic"))
        assertEquals(PlushShape.CERCLE, PlushShape.parseOrNull("circle"))
        assertEquals(PlushShape.CERCLE, PlushShape.parseOrNull("daisy"))
        assertEquals(PlushShape.NUAGE, PlushShape.parseOrNull("blob"))
        assertEquals(PlushShape.NUAGE, PlushShape.parseOrNull("cloud"))
        assertEquals(PlushShape.GALET, PlushShape.parseOrNull("pebble"))
        assertEquals(PlushShape.CAPSULE, PlushShape.parseOrNull("tablet"))
        assertEquals(PlushShape.LOSANGE, PlushShape.parseOrNull("wedge"))
        assertEquals(PlushShape.LOSANGE, PlushShape.parseOrNull("lotus"))
        assertEquals(PlushShape.HEXAGONE, PlushShape.parseOrNull("hex"))
        assertEquals(PlushShape.GOUTTE, PlushShape.parseOrNull("teardrop"))
        assertEquals(PlushShape.POULPE, PlushShape.parseOrNull("crown"))

        // 2-step goutte remap: seededFor NEVER returns GOUTTE across 500 seeds
        for (i in 0 until 500) {
            assertNotEquals(PlushShape.GOUTTE, PlushShape.seededFor("bot-seed-$i"))
        }
        // Named suffix override matches Desktop regex
        assertEquals(PlushShape.FANTOME, PlushShape.seededFor("bot:pear:face:1"))
        assertEquals(PlushShape.MEDUSE, PlushShape.seededFor("bot:bellflower:flat:2"))
        assertEquals(PlushShape.POULPE, PlushShape.seededFor("bot:pomegranate:face:3"))
    }

    @Test
    fun `plush colors expressions felt shading working hops and E18 draft isolation behave deterministically`() {
        assertEquals(17, AVATAR_COLOR_CHOICES.size)
        assertEquals(8, AUTOMATIC_PLUSH_COLORS.size)
        assertEquals(16, PlushExpression.entries.size)
        assertEquals(7, PlushState.entries.size)
        assertEquals(4, SidebarPlushRingKind.entries.size)

        // nearestAvatarHue returns null for neutral greys (S < 0.15)
        assertNull(nearestAvatarHue("#808080"))
        assertNull(nearestAvatarHue("#a3a3a3"))
        assertEquals("red", nearestAvatarHue("#e8483f"))
        assertEquals("blue", nearestAvatarHue("#3b93f0"))
        assertEquals("green", nearestAvatarHue("#3ecf8e"))
        assertEquals("indigo", nearestAvatarHue("#8b5cf6")) // hue 258.3° -> nearest 245° (indigo)
        assertEquals("violet", nearestAvatarHue("#b474f4")) // hue 270.0° -> nearest 280° (violet)

        // Working expression step never repeats consecutive expressions
        var expr = workingExpressionForStep("bot-42", 0)
        assertEquals(PlushExpression.ATTENTIF, expr)
        for (step in 1..20) {
            val next = workingExpressionForStep("bot-42", step, expr)
            assertNotEquals("Adjacent working expressions must not repeat at step $step", expr, next)
            expr = next
        }

        // Small-size eye scaling & failed shake math
        assertEquals(1.30f, smallSizeEyeScale(16f), 0.001f)
        assertEquals(1.30f, smallSizeEyeScale(18f), 0.001f)
        assertEquals(1.15f, smallSizeEyeScale(27f), 0.001f)
        assertEquals(1.00f, smallSizeEyeScale(36f), 0.001f)
        assertEquals(1.00f, smallSizeEyeScale(64f), 0.001f)
        assertEquals(0.0, plushFailedShakeDeg(0.0), 1e-6)
        assertEquals(0.0, plushFailedShakeDeg(0.80), 1e-6)
        assertTrue(kotlin.math.abs(plushFailedShakeDeg(0.20)) > 5.0)

        // Felt shading ramp monotonic brightness
        val ink = Color(0xFF3B93F0)
        val darkTone = plushFeltTintRamp(ink, 0.30)
        val midTone = plushFeltTintRamp(ink, 0.55)
        val brightTone = plushFeltTintRamp(ink, 0.90)
        assertTrue(darkTone.red < midTone.red && midTone.red < brightTone.red)

        // Working3Balls static when nowMs <= 0 and hops cleanly at 200ms
        val staticSample = workingBallHopSample(0L, 0, 7f)
        assertEquals(Triple(0f, 7f, 7f), staticSample)
        val hopSample = workingBallHopSample(200L, 0, 7f)
        assertTrue("Ball should hop upward (dy < 0) at 200ms, got ${hopSample.first}", hopSample.first < 0f)

        // E18 Editor Draft isolation: editing draft leaves saved draft untouched
        val saved = BotAvatarEditorDraft.fromSaved("bot-9", "cercle", "blue", "neutre")
        val edited = saved
            .withShape(PlushShape.LOSANGE)
            .withColorChoice("pink")
            .withExpression(PlushExpression.HEUREUX)
            .withCustomHex("#1084FE")
        assertTrue(edited.hasUnsavedChanges(saved))
        assertEquals(PlushShape.CERCLE, saved.shape)
        assertEquals("blue", saved.resolvedWireColor())
        assertEquals(PlushExpression.NEUTRE, saved.expression)
        assertEquals("#1084FE", edited.resolvedWireColor())
        assertTrue(edited.isCustomHexValid())
        assertFalse(saved.withCustomHex("#ZZZZZZ").isCustomHexValid())
    }

    // ========================================================================
    // 2. 58-Token OpenBot Palette, 12-Slot Custom JSON (E01) & OKLab Contrast
    // ========================================================================

    @Test
    fun `OpenBot dark and light token tables expose exact 58 tokens and canonical values`() {
        assertEquals(58, OPENBOT_58_TOKEN_NAMES.size)
        assertEquals(58, OPENBOT_DARK_TOKEN_SET.tokens.size)
        assertEquals(58, OPENBOT_LIGHT_TOKEN_SET.tokens.size)
        OPENBOT_58_TOKEN_NAMES.forEach { key ->
            assertTrue("Missing dark token $key", OPENBOT_DARK_TOKEN_SET.tokens.containsKey(key))
            assertTrue("Missing light token $key", OPENBOT_LIGHT_TOKEN_SET.tokens.containsKey(key))
        }
        assertEquals("#0d0d0d", OPENBOT_DARK_TOKEN_SET.tokens["--openbot-bg-frame"])
        assertEquals("#1a1a1a", OPENBOT_DARK_TOKEN_SET.tokens["--openbot-bg-canvas"])
        assertEquals("#212121", OPENBOT_DARK_TOKEN_SET.tokens["--openbot-bg-surface"])
        assertEquals("#e8e8eb", OPENBOT_LIGHT_TOKEN_SET.tokens["--openbot-bg-frame"])
        assertEquals("#f5f5f6", OPENBOT_LIGHT_TOKEN_SET.tokens["--openbot-bg-canvas"])
        assertEquals("#ffffff", OPENBOT_LIGHT_TOKEN_SET.tokens["--openbot-bg-surface"])
    }

    @Test
    fun `custom 12-slot JSON theme derives 58 tokens and falls back safely to #1a1a1a on invalid or CSS injection`() {
        val validSlots = mapOf(
            "canvas" to "#16181d",
            "frame" to "#0e1014",
            "sidebar" to "#16181d",
            "surface" to "#20232b",
            "text" to "#f5f7fa",
            "textMuted" to "#9aa3b2",
            "border" to "#323746",
            "accent" to "#3b82f6",
            "accentForeground" to "#ffffff",
            "success" to "#22c55e",
            "warning" to "#f59e0b",
            "danger" to "#ef4444",
        )
        val derived = deriveCustomOpenBotTokens(validSlots, "dark")
        assertTrue(derived.isCustom)
        assertEquals(58, derived.tokens.size)
        assertEquals("#16181d", derived.tokens["--openbot-bg-canvas"])
        assertEquals("#3b82f6", derived.tokens["--openbot-accent"])

        // E01 CSS injection attempt falls back safely to #1a1a1a dark token set
        val injected = validSlots + ("accent" to "#3b82f6; background: url(javascript:alert(1))")
        val fallback = deriveCustomOpenBotTokens(injected, "dark")
        assertFalse(fallback.isCustom)
        assertEquals(SAFE_FALLBACK_CANVAS_HEX, fallback.tokens["--openbot-bg-canvas"])

        // Missing required slot falls back safely
        val incomplete = validSlots - "danger"
        val fallback2 = deriveCustomOpenBotTokens(incomplete, "dark")
        assertEquals(SAFE_FALLBACK_CANVAS_HEX, fallback2.tokens["--openbot-bg-canvas"])
    }

    @Test
    fun `OKLab readableChatBackground matches exact Desktop reference vectors and all 44 bubble combos meet 4_5 WCAG`() {
        // Exact Desktop tokens.rs reference vectors for #f75d59
        assertEquals("#fceae8", readableChatBackgroundHex("#f75d59", isDark = false))
        assertEquals("#442321", readableChatBackgroundHex("#f75d59", isDark = true))

        // Bright yellow takes dark text; deep navy takes white text
        assertTrue(solidBubbleTakesDarkText(Color(0xFFE5A50A)))
        assertFalse(solidBubbleTakesDarkText(Color(0xFF1D3B73)))

        // All 11 OKLab presets x {Light, Dark} x {solid, seeThrough} = 44 combos >= 4.5:1 WCAG contrast
        assertEquals(11, OPENBOT_CHAT_COLOR_PRESETS.size)
        var verifiedCombos = 0
        for (preset in OPENBOT_CHAT_COLOR_PRESETS) {
            val base = Color(preset.argb.toInt())
            for (isDark in listOf(false, true)) {
                val canvas = if (isDark) Color(0xFF1A1A1A) else Color(0xFFF5F5F6)
                for (seeThrough in listOf(false, true)) {
                    val (bubbleBg, textFg) = resolveChatBubbleColors(base, canvas, isDark, seeThrough)
                    val compositedBg = bubbleBg.compositeOver(canvas)
                    val ratio = wcagContrastRatio(textFg, compositedBg)
                    assertTrue(
                        "Preset ${preset.id} (isDark=$isDark, seeThrough=$seeThrough) contrast=$ratio < 4.5",
                        ratio >= 4.5,
                    )
                    verifiedCombos++
                }
            }
        }
        assertEquals(44, verifiedCombos)
    }

    @Test
    fun `backdrop alias normalization calm-center curve and washed text contrast hold across all 6 scenes`() {
        assertEquals(OpenBotBackdropScene.JELLYFISH, OpenBotBackdropScene.fromWire("forest"))
        assertEquals(OpenBotBackdropScene.SUNSET, OpenBotBackdropScene.fromWire("city"))
        assertEquals(OpenBotBackdropScene.SNOWFALL, OpenBotBackdropScene.fromWire("snow"))
        assertEquals(OpenBotBackdropScene.FIREFLIES, OpenBotBackdropScene.fromWire("desert"))
        assertEquals(42.0f, BACKDROP_STILL_TIME, 0.0001f)
        assertEquals(0f, calmCenterAlphaAt(0.0f), 0.0001f)
        assertEquals(0f, calmCenterAlphaAt(0.30f), 0.0001f)
        assertEquals(0.55f, calmCenterAlphaAt(0.62f), 0.0001f)
        assertEquals(0f, calmCenterAlphaAt(0.90f), 0.0001f)

        for (scene in OpenBotBackdropScene.entries.filterNot { it == OpenBotBackdropScene.NONE }) {
            for (isDark in listOf(false, true)) {
                val washed = resolveWashedBackdropColor(scene, isDark, strength = 0.55f)
                val primaryText = if (isDark) Color.White else Color(0xFF141414)
                val ratio = wcagContrastRatio(primaryText, washed)
                assertTrue("Scene $scene isDark=$isDark washed contrast=$ratio < 4.5", ratio >= 4.5)
            }
        }
    }

    // ========================================================================
    // 3. CommonMark 0.30.1 + GFM Markdown AST & E04 Long-Message Collapse
    // ========================================================================

    @Test
    fun `CommonMark GFM AST parses headings tables strikethrough task lists blockquotes code blocks spoilers and 8 file chip tones`() {
        val md = """
            # Heading One
            ## Heading Two

            Hello **bold**, *italic*, ~~struck~~, `inline()`, ||secret spoiler||, and [Safe Link](https://example.com).
            Unsafe [XSS](javascript:alert(1)) and [Local](file:///etc/passwd) and [Data](data:text/html,hi).
            Check @src/Main.kt @scripts/run.py @web/index.html @styles/app.css @cfg/data.json @docs/guide.md @media/pic.png @bin/raw.xyz

            > Quoted insight

            - [x] Completed task
            - [ ] Pending task

            1. First item
            2. Second item

            | Col A | Col B | Col C |
            | :--- | :---: | ---: |
            | left | mid | right |

            ```kotlin
            val x = 42
            ```

            ---
        """.trimIndent()

        val blocks = parseMarkdownBlocks(md)
        assertTrue(blocks.any { it is RichMarkdownBlock.Heading && it.level == 1 })
        assertTrue(blocks.any { it is RichMarkdownBlock.Heading && it.level == 2 })
        assertTrue(blocks.any { it is RichMarkdownBlock.BlockQuote })
        assertTrue(blocks.any { it is RichMarkdownBlock.ThematicBreak })

        val codeBlock = blocks.filterIsInstance<RichMarkdownBlock.CodeBlock>().firstOrNull()
        assertNotNull(codeBlock)
        assertEquals("kotlin", codeBlock!!.language)
        assertEquals("val x = 42", codeBlock.code)

        val table = blocks.filterIsInstance<RichMarkdownBlock.Table>().firstOrNull()
        assertNotNull(table)
        assertEquals(3, table!!.headers.size)
        assertEquals(listOf(RichTableAlignment.LEFT, RichTableAlignment.CENTER, RichTableAlignment.RIGHT), table.alignments)
        assertEquals(1, table.rows.size)

        val bulletList = blocks.filterIsInstance<RichMarkdownBlock.BulletList>().firstOrNull()
        assertNotNull(bulletList)
        assertEquals(true, bulletList!!.items[0].taskChecked)
        assertEquals(false, bulletList.items[1].taskChecked)

        val orderedList = blocks.filterIsInstance<RichMarkdownBlock.OrderedList>().firstOrNull()
        assertNotNull(orderedList)
        assertEquals(1, orderedList!!.startNumber)
        assertEquals(2, orderedList.items.size)

        // Verify safe link preserved, unsafe links stripped of RichInlineNode.Link, spoiler & all 8 file chip tones parsed
        val paragraphs = blocks.filterIsInstance<RichMarkdownBlock.Paragraph>()
        val allInlines = paragraphs.flatMap { it.inlines }
        val links = allInlines.filterIsInstance<RichInlineNode.Link>()
        assertEquals(1, links.size)
        assertEquals("https://example.com", links.first().url)
        assertTrue(allInlines.any { it is RichInlineNode.Bold })
        assertTrue(allInlines.any { it is RichInlineNode.Italic })
        assertTrue(allInlines.any { it is RichInlineNode.Strikethrough })
        assertTrue(allInlines.any { it is RichInlineNode.InlineCode })
        assertTrue(allInlines.any { it is RichInlineNode.Spoiler })

        val chips = allInlines.filterIsInstance<RichInlineNode.FileChip>()
        val tones = chips.map { it.tone }.toSet()
        assertEquals(FileChipTone.entries.toSet(), tones)
    }

    @Test
    fun `E04 long message collapse thresholds newline snapping and UTF-16 surrogate pair safety`() {
        // <= 20,000 chars does not collapse
        assertNull(computeCollapsedMessagePreview("a".repeat(20_000)))

        // > 20,000 chars collapses at <= 3,000 chars and snaps to last newline in (1_500..3_000]
        val withNewline = "x".repeat(2_200) + "\n" + "y".repeat(19_000)
        val preview1 = computeCollapsedMessagePreview(withNewline)
        assertNotNull(preview1)
        assertEquals(2_200, preview1!!.previewText.length)
        assertEquals(withNewline.length, preview1.totalUtf16Length)

        // Surrogate pair placed squarely at UTF-16 indices 2999..3000 MUST NOT split
        val emoji = "\uD83D\uDE80" // rocket 🚀 (2 UTF-16 code units)
        val boundaryStr = "z".repeat(2_999) + emoji + "w".repeat(18_000)
        val preview2 = computeCollapsedMessagePreview(boundaryStr)
        assertNotNull(preview2)
        assertEquals(2_999, preview2!!.previewText.length)
        assertFalse(Character.isHighSurrogate(preview2.previewText.last()))
    }

    // ========================================================================
    // 4. Composer E07 Paste/Cap Guards, Emoji Catalog, E08 Refusal, 8-Hop Floor & F09 Layout
    // ========================================================================

    @Test
    fun `E07 composer converts large pastes to file chips enforces 10-attachment and 100K character caps`() {
        val normal = processComposerInputChange("hi", "hi there", 0)
        assertEquals("hi there", normal.nextText)
        assertNull(normal.addedAttachment)
        assertFalse(normal.convertedPasteToFile)

        // > 4,000-char paste -> pasted-text.txt attachment chip
        val bigPaste = "p".repeat(4_500)
        val converted = processComposerInputChange("prefix ", "prefix $bigPaste", 0, nextAttachmentIndex = 1, isEnglish = true)
        assertTrue(converted.convertedPasteToFile)
        assertEquals("prefix ", converted.nextText)
        val att = converted.addedAttachment
        assertNotNull(att)
        assertEquals("pasted-text.txt", att!!.fileName)
        assertEquals(bigPaste, att.bytes.toString(Charsets.UTF_8))

        // At 10 attachments, further large paste is rejected cleanly
        val atCap = processComposerInputChange("prefix ", "prefix $bigPaste", COMPOSER_MAX_ATTACHMENTS, isEnglish = true)
        assertTrue(atCap.hitAttachmentCap)
        assertNull(atCap.addedAttachment)

        // Typing beyond 100,000 chars caps cleanly
        val nearCap = "a".repeat(COMPOSER_MAX_MESSAGE_CHARS - 1)
        val capped = processComposerInputChange(nearCap, nearCap + "12345", 0, isEnglish = true)
        assertTrue(capped.hitCharCap)
        assertEquals(COMPOSER_MAX_MESSAGE_CHARS, capped.nextText.length)

        // Emoji picker catalog has 6 categories and >= 120 unique emojis + working keyword search
        assertEquals(6, COMPOSER_EMOJI_CATEGORIES.size)
        val uniqueCount = COMPOSER_EMOJI_CATEGORIES.flatMap { it.emojis }.map { it.emoji }.toSet().size
        assertTrue("Expected >= 120 unique emojis, got $uniqueCount", uniqueCount >= 120)
        assertTrue(filterComposerEmojis(0, "rocket").any { it.emoji == "🚀" })
    }

    @Test
    fun `E08 steer refusal labels 8-hop multi-bot floor limit and F09 adaptive tablet breakpoint behave accurately`() {
        // E08 steer refusal labels
        assertEquals("Not steered · Routine run", formatQueueSteerRefusalLabel("routine-run", isZh = false))
        assertEquals("未插入 · 定时任务", formatQueueSteerRefusalLabel("routine-run", isZh = true))
        assertEquals("Not steered · Provider unsupported", formatQueueSteerRefusalLabel("provider-unsupported", isZh = false))

        // Multi-bot 8-hop assignment loop limit
        assertEquals(8, CHANNEL_ASSIGNMENT_LIMIT)
        val floorActive = MultiBotFloorState(chatId = "g1", currentSpeaker = "BotA", loopHops = 7)
        assertFalse(floorActive.isLoopHalted)
        val floorHalted = floorActive.copy(loopHops = 8)
        assertTrue(floorHalted.isLoopHalted)

        // F09 adaptive tablet vs phone layout resolver
        val phoneHome = resolveAdaptiveShellLayout(360, TelegramSubScreen.HOME, TelegramSettingsPage.OVERVIEW)
        assertFalse(phoneHome.isTablet)
        assertFalse(phoneHome.showTabletNavigationRail)
        assertTrue(phoneHome.showPhoneBottomBar)

        val phoneChat = resolveAdaptiveShellLayout(360, TelegramSubScreen.CHAT, TelegramSettingsPage.OVERVIEW)
        assertFalse(phoneChat.showTabletNavigationRail)
        assertFalse(phoneChat.showPhoneBottomBar)

        val tabletChat = resolveAdaptiveShellLayout(840, TelegramSubScreen.CHAT, TelegramSettingsPage.OVERVIEW)
        assertTrue(tabletChat.isTablet)
        assertTrue(tabletChat.showTabletNavigationRail)
        assertTrue(tabletChat.showWideSplitPane)
        assertFalse(tabletChat.showPhoneBottomBar)

        val tabletSettings = resolveAdaptiveShellLayout(700, TelegramSubScreen.SETTINGS, TelegramSettingsPage.CHAT_THEMES)
        assertTrue(tabletSettings.showTabletNavigationRail)
        assertFalse(tabletSettings.showWideSplitPane)
        assertFalse(tabletSettings.showPhoneBottomBar)
    }

    // ========================================================================
    // 5. Iteration-2 Adversarial & End-to-End Regression Guards (W1-01..13 + P2)
    // ========================================================================

    @Test
    fun `W1-01 containsMarkdownBlockSyntax handles 10000-char divider runs in O(1) stack without StackOverflowError`() {
        val payloads = listOf(
            "*".repeat(10_000),
            "-".repeat(10_000),
            "_".repeat(10_000),
            "* ".repeat(5_000).trim(),
            "- ".repeat(5_000).trim(),
        )
        for (p in payloads) {
            val startNs = System.nanoTime()
            val matched = containsMarkdownBlockSyntax(p)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            assertTrue("Expected thematic break hint match for len=${p.length}", matched)
            assertTrue("Regex took too long (${elapsedMs}ms) for len=${p.length}", elapsedMs < 500L)
        }
    }

    @Test
    fun `W1-02 W1-04 W1-12 end-to-end parseServerMessageJson preserves rawMarkdownText mixed AST long @file ext and mediaGroupId`() {
        val rawMd = """
            # Release v2.7.0
            Check **bold**, [Safe](https://example.com), ||secret||, @src/Main.kt and @foo/bar.unknownext.

            | Name | Value |
            | :--- | ---: |
            | ok | 42 |

            ```kotlin
            val answer = 42
            ```
        """.trimIndent()

        E2eViewModelFixture().use { fx ->
            val msgJson = JSONObject()
                .put("id", 7001L)
                .put("sender_id", 200L)
                .put("sender_name", "Mika")
                .put("text", rawMd)
                .put("date_ms", 1_765_000_000_000L)
                .put("media_group_id", "album-42")
            val parsed = fx.vm.parseServerMessageJson(msgJson, "5001", myUid = 1L, readOutboxMaxId = 0L)
            assertNotNull(parsed)
            assertEquals(rawMd, parsed!!.rawMarkdownText)
            assertEquals("album-42", parsed.mediaGroupId)

            val (renderSrc, hasRaw) = resolveMessageMarkdownSource(parsed)
            assertTrue(hasRaw)
            assertEquals(rawMd, renderSrc)
            assertFalse(shouldUseEntitiesFastPath(renderSrc, parsed.entities, hasRaw))

            val blocks = parseMarkdownBlocks(renderSrc)
            assertTrue(blocks.any { it is RichMarkdownBlock.Heading && it.level == 1 })
            assertTrue(blocks.any { it is RichMarkdownBlock.Table })
            val codeBlock = blocks.filterIsInstance<RichMarkdownBlock.CodeBlock>().firstOrNull()
            assertNotNull(codeBlock)
            assertEquals("kotlin", codeBlock!!.language)
            assertEquals("val answer = 42", codeBlock.code)
            val inlines = blocks.filterIsInstance<RichMarkdownBlock.Paragraph>().flatMap { it.inlines }
            assertTrue(inlines.any { it is RichInlineNode.Bold })
            assertTrue(inlines.any { it is RichInlineNode.Link && it.url == "https://example.com" })
            assertTrue(inlines.any { it is RichInlineNode.Spoiler })
            val chips = inlines.filterIsInstance<RichInlineNode.FileChip>()
            assertTrue(chips.any { it.path == "src/Main.kt" && it.extBadge == "KT" && it.tone == FileChipTone.SOURCE })
            assertTrue(chips.any { it.path == "foo/bar.unknownext" && it.extBadge == "UNKN" && it.tone == FileChipTone.DEFAULT })

            // Pure entity-only message without rawMarkdownText or inline special tokens still uses fast path
            val entityOnly = TelegramMessageItem(
                id = "e1",
                conversationId = "5001",
                senderId = "2",
                senderName = "Peer",
                text = "Hello world",
                entities = listOf(MessageEntity(MessageEntityType.BOLD, 0, 5)),
                outgoing = false,
                time = "10:00",
            )
            val (eSrc, eHasRaw) = resolveMessageMarkdownSource(entityOnly)
            assertFalse(eHasRaw)
            assertTrue(shouldUseEntitiesFastPath(eSrc, entityOnly.entities, eHasRaw))

            // mediaGroupId parsing variants (numeric, nested grouped_id, JSON null / "null" / 0 safety)
            val numAlbum = fx.vm.parseServerMessageJson(
                JSONObject().put("id", 7002L).put("text", "img1").put("mediaGroupId", 9876543210L),
                "5001",
                1L,
                0L,
            )
            assertEquals("9876543210", numAlbum?.mediaGroupId)

            val nestedAlbum = fx.vm.parseServerMessageJson(
                JSONObject()
                    .put("id", 7003L)
                    .put("content", JSONObject().put("type", "photo").put("data", JSONObject().put("grouped_id", 777L).put("caption", "cap"))),
                "5001",
                1L,
                0L,
            )
            assertEquals("777", nestedAlbum?.mediaGroupId)

            val nullAlbum = fx.vm.parseServerMessageJson(
                JSONObject().put("id", 7004L).put("text", "plain").put("media_group_id", JSONObject.NULL),
                "5001",
                1L,
                0L,
            )
            assertNull(nullAlbum?.mediaGroupId)

            val zeroAlbum = fx.vm.parseServerMessageJson(
                JSONObject().put("id", 7005L).put("text", "plain").put("media_group_id", 0L),
                "5001",
                1L,
                0L,
            )
            assertNull(zeroAlbum?.mediaGroupId)

            val literalNullAlbum = fx.vm.parseServerMessageJson(
                JSONObject().put("id", 7006L).put("text", "plain").put("media_group_id", "null"),
                "5001",
                1L,
                0L,
            )
            assertNull(literalNullAlbum?.mediaGroupId)
        }
    }

    @Test
    fun `W1-13 E04 collapse newline snap includes exact index 3000 when earlier newline exists at 2000`() {
        val sb = StringBuilder(20_100)
        repeat(20_100) { idx ->
            sb.append(if (idx == 2_000 || idx == 3_000) '\n' else 'a')
        }
        val preview = computeCollapsedMessagePreview(sb.toString())
        assertNotNull(preview)
        assertEquals(3_000, preview!!.previewText.length)

        // Newline at exact 1_500 must NOT snap (strictly > 1_500)
        val at1500 = "a".repeat(1_500) + "\n" + "b".repeat(19_000)
        assertEquals(3_000, computeCollapsedMessagePreview(at1500)!!.previewText.length)
        // Newline at 1_501 snaps
        val at1501 = "a".repeat(1_501) + "\n" + "b".repeat(19_000)
        assertEquals(1_501, computeCollapsedMessagePreview(at1501)!!.previewText.length)
    }

    @Test
    fun `W1-10 W1-11 P2-C UTF-16 surrogate-pair safety across 100K cap shared-high-surrogate middle paste and ErrorCard truncation`() {
        val lotus = "\uD83E\uDEB7" // 🪷
        val robot = "\uD83E\uDD16" // 🤖 (shares high surrogate \uD83E with 🪷!)

        // D2: 100K cap with supplementary emoji straddling indices 99_999..100_000
        val nearCap = "a".repeat(COMPOSER_MAX_MESSAGE_CHARS - 1)
        val capped = processComposerInputChange(nearCap, nearCap + lotus, currentAttachmentCount = 0, isEnglish = true)
        assertTrue(capped.hitCharCap)
        assertEquals(COMPOSER_MAX_MESSAGE_CHARS - 1, capped.nextText.length)
        assertFalse(Character.isHighSurrogate(capped.nextText.last()))
        assertFalse(capped.nextText.any { Character.isSurrogate(it) })

        // D3: Pasting 🤖 + 4000 'x' before 🪷 (shared high surrogate \uD83E) roundtrips losslessly in UTF-8
        val pasted = robot + "x".repeat(4_000)
        val pasteResult = processComposerInputChange(
            previousText = lotus,
            candidateText = pasted + lotus,
            currentAttachmentCount = 0,
            isEnglish = true,
        )
        assertTrue(pasteResult.convertedPasteToFile)
        assertEquals(lotus, pasteResult.nextText)
        val att = pasteResult.addedAttachment
        assertNotNull(att)
        val recovered = att!!.bytes.toString(Charsets.UTF_8)
        assertEquals(pasted, recovered)

        // P2-C: ErrorCard 1000-char surrogate-safe truncation
        val longErr = "e".repeat(999) + lotus + "tail"
        val trunc = truncateUtf16SurrogateSafe(longErr, 1000)
        assertEquals(999, trunc.length)
        assertFalse(Character.isHighSurrogate(trunc.last()))
    }

    @Test
    fun `W1-05 strict ASCII hex validation rejects signed hex and honors CSS RRGGBBAA order`() {
        val validDarkSlots = mapOf(
            "canvas" to "#16181d",
            "frame" to "#0e1014",
            "sidebar" to "#16181d",
            "surface" to "#20232b",
            "text" to "#f5f7fa",
            "textMuted" to "#9aa3b2",
            "border" to "#323746",
            "accent" to "#3b82f6",
            "accentForeground" to "#ffffff",
            "success" to "#22c55e",
            "warning" to "#f59e0b",
            "danger" to "#ef4444",
        )
        for (badHex in listOf("#-12345", "#+12345", "#-00001")) {
            assertNull("parseCssColorOrNull must reject $badHex", parseCssColorOrNull(badHex))
            assertNull("parsePlushHexOrNull must reject $badHex", parsePlushHexOrNull(badHex))
            assertNull("nearestAvatarHue must reject $badHex", nearestAvatarHue(badHex))
            assertEquals(SAFE_FALLBACK_CANVAS_HEX, readableChatBackgroundHex(badHex, isDark = true))
            val derived = deriveCustomOpenBotTokens(validDarkSlots + ("canvas" to badHex), "dark")
            assertFalse("deriveCustomOpenBotTokens must reject $badHex", derived.isCustom)
            assertEquals(SAFE_FALLBACK_CANVAS_HEX, derived.tokens["--openbot-bg-canvas"])
            // resolveBotAvatarColor falls back to deterministic palette instead of decoding signed hex
            assertEquals(
                resolveBotAvatarColor(null, "seed-signed"),
                resolveBotAvatarColor(badHex, "seed-signed"),
            )
        }

        // nearestAvatarHue strictly requires 6-digit #RRGGBB (rejects 8-digit #12345678 per Desktop avatar.rs:1043)
        assertNull(nearestAvatarHue("#12345678"))

        // CSS 8-digit #RRGGBBAA parsed in CSS RGBA order (NOT Android AARRGGBB)
        val rgba = parseCssColorOrNull("#12345680")
        assertNotNull(rgba)
        assertEquals(0x12 / 255f, rgba!!.red, 0.005f)
        assertEquals(0x34 / 255f, rgba.green, 0.005f)
        assertEquals(0x56 / 255f, rgba.blue, 0.005f)
        assertEquals(0x80 / 255f, rgba.alpha, 0.005f)

        val derived8 = deriveCustomOpenBotTokens(validDarkSlots + ("accent" to "#3b82f6cc"), "dark")
        assertTrue(derived8.isCustom)
    }

    @Test
    fun `W1-06 W1-07 W1-09 P2-D full WCAG 2_1 contrast sweep across CLASSIC_GREEN 8 CUSTOM_ACCENT swatches bot hues washed backdrops and 16 file chip tones`() {
        // 1. CLASSIC_GREEN
        val classic = resolveTelegramPalette(TelegramThemeSettings(preset = TelegramThemePreset.CLASSIC_GREEN))
        assertEquals(Color.White, classic.selectedPillContent)
        assertTrue(wcagContrastRatio(classic.outgoingText, classic.outgoingBubble) >= 4.5)
        assertTrue(wcagContrastRatio(classic.outgoingCheckMarkColor, classic.outgoingBubble) >= 4.5)
        assertTrue(wcagContrastRatio(classic.outgoingLinkColor, classic.outgoingBubble) >= 4.5)
        assertTrue(wcagContrastRatio(classic.outgoingReplyBarColor, classic.outgoingBubble) >= 4.5)
        assertTrue(wcagContrastRatio(classic.selectedPillContent, classic.selectedPillBackground) >= 4.5)
        assertTrue(wcagContrastRatio(classic.unreadBadgeContent, classic.unreadBadgeActive) >= 4.5)

        // 2. All 8 DesktopV166AccentSwatches x {Light, Dark} in CUSTOM_ACCENT
        for (swatch in DesktopV166AccentSwatches) {
            for (dark in listOf(false, true)) {
                val p = resolveTelegramPalette(
                    TelegramThemeSettings(
                        preset = TelegramThemePreset.CUSTOM_ACCENT,
                        customAccentArgb = swatch,
                        customDark = dark,
                    ),
                )
                val tag = "swatch=0x${swatch.toString(16)} dark=$dark"
                assertTrue("$tag topBar", wcagContrastRatio(p.topBarContent, p.topBarBackground) >= 4.5)
                assertTrue("$tag topBarAction", wcagContrastRatio(p.topBarActionColor, p.topBarBackground) >= 4.5)
                assertTrue("$tag outTextTop", wcagContrastRatio(p.outgoingText, p.outgoingBubbleTop) >= 4.5)
                assertTrue("$tag outTextBot", wcagContrastRatio(p.outgoingText, p.outgoingBubbleBottom) >= 4.5)
                assertTrue("$tag outCheckTop", wcagContrastRatio(p.outgoingCheckMarkColor, p.outgoingBubbleTop) >= 4.5)
                assertTrue("$tag outLinkTop", wcagContrastRatio(p.outgoingLinkColor, p.outgoingBubbleTop) >= 4.5)
                assertTrue("$tag outReplyTop", wcagContrastRatio(p.outgoingReplyBarColor, p.outgoingBubbleTop) >= 4.5)
                assertTrue("$tag selectedPill", wcagContrastRatio(p.selectedPillContent, p.selectedPillBackground) >= 4.5)
                assertTrue("$tag unreadBadge", wcagContrastRatio(p.unreadBadgeContent, p.unreadBadgeActive) >= 4.5)
                assertTrue("$tag onPrimary", wcagContrastRatio(wcagOnAccentTextColor(p.primaryAccent), p.primaryAccent) >= 4.5)
            }
        }

        // 3. Outgoing bot hue top gradient stop contrast across all 9 hues x {Light, Dark}
        for (hueName in listOf("blue", "purple", "cyan", "green", "orange", "magenta", "red", "yellow", "brown")) {
            for (isDark in listOf(false, true)) {
                val hue = resolveBotHueColors(hueName, isDark)
                val canvas = if (isDark) Color(0xFF161616) else Color.White
                val (fill, fg) = resolveChatBubbleColors(hue.bubbleFill, canvas, isDark, seeThrough = false)
                val safeTop = ensureContrastOn(hue.bubbleTop, fg, minRatio = 4.5, fallback = fill)
                assertTrue("BotHue $hueName dark=$isDark top contrast < 4.5", wcagContrastRatio(fg, safeTop) >= 4.5)
                assertTrue("BotHue $hueName dark=$isDark fill contrast < 4.5", wcagContrastRatio(fg, fill) >= 4.5)
            }
        }

        // 4. Washed backdrop worst-case sprite readability at strength=0.0, 0.55, 1.0 (edge u=0 and center u=0.62)
        for (scene in OpenBotBackdropScene.entries.filterNot { it == OpenBotBackdropScene.NONE }) {
            for (isDark in listOf(false, true)) {
                val primaryText = if (isDark) Color.White else Color(0xFF141414)
                val calmEdge = resolveWashedBackdropColor(scene, isDark, strength = 0.0f, u = 0.0f)
                val vividEdge = resolveWashedBackdropColor(scene, isDark, strength = 1.0f, u = 0.0f)
                val vividCenter = resolveWashedBackdropColor(scene, isDark, strength = 1.0f, u = 0.62f)
                assertNotEquals("resolveWashedBackdropColor must vary with strength ($scene dark=$isDark)", calmEdge, vividEdge)
                assertNotEquals("resolveWashedBackdropColor must vary with u ($scene dark=$isDark)", vividEdge, vividCenter)
                for (strength in listOf(0.0f, 0.55f, 1.0f)) {
                    for (u in listOf(0.0f, 0.62f)) {
                        val washed = resolveWashedBackdropColor(scene, isDark, strength = strength, u = u)
                        val ratio = wcagContrastRatio(primaryText, washed)
                        assertTrue(
                            "Washed backdrop $scene dark=$isDark strength=$strength u=$u contrast=$ratio < 4.5",
                            ratio >= 4.5,
                        )
                    }
                }
            }
        }

        // 5. All 16 FileChipTone x {dark, light} badges >= 4.5:1 WCAG contrast
        for (tone in FileChipTone.entries) {
            for (isDark in listOf(false, true)) {
                val bg = tone.accentColor(isDark)
                val fg = solidBubbleTextColor(bg)
                val ratio = wcagContrastRatio(fg, bg)
                assertTrue("FileChipTone $tone isDark=$isDark contrast=$ratio < 4.5", ratio >= 4.5)
            }
        }
    }

    @Test
    fun `W1-08 NaN and Infinity inputs produce finite safe outputs across all backdrop and plush math helpers`() {
        for (badF in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(0f, calmCenterAlphaAt(badF), 0f)
            assertEquals(1.0f, smallSizeEyeScale(badF), 0f)
            val (dy, w, h) = workingBallHopSample(200L, 0, badF)
            assertTrue(dy.isFinite() && w.isFinite() && h.isFinite() && w > 0f && h > 0f)
        }
        val (dyZero, wZero, hZero) = workingBallHopSample(200L, 1, -5f)
        assertTrue(dyZero.isFinite() && wZero > 0f && hZero > 0f)

        for (badD in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            assertEquals(0.0, plushFailedShakeDeg(badD), 0.0)
        }

        for (expr in PlushExpression.entries) {
            val (left, right) = projectPlushEyes3d(
                expression = expr,
                yawOverrideDeg = Double.NaN,
                pitchOverrideDeg = Double.POSITIVE_INFINITY,
                rollOverrideDeg = Double.NEGATIVE_INFINITY,
                sizeDp = Float.NaN,
            )
            listOfNotNull(left, right).forEach { eye ->
                assertTrue("Non-finite eye in $expr: $eye", eye.x.isFinite() && eye.y.isFinite() && eye.rx.isFinite() && eye.ry.isFinite() && eye.alpha.isFinite() && eye.tiltDeg.isFinite())
            }
        }
    }

    @Test
    fun `W1-03 P2-E P2-G withCustomHex empty clear plushStateAlpha topic reconciliation and avatarExpression persistence survive cold restart`() {
        // withCustomHex("") clears custom hex back to Auto while preserving preset choice if non-hex
        val fromHex = BotAvatarEditorDraft.fromSaved("bot-9", "cercle", "blue", "neutre")
            .withCustomHex("#1084FE")
            .withCustomHex("")
        assertNull(fromHex.colorChoiceId)
        assertEquals("", fromHex.customHexInput)
        assertEquals("auto", fromHex.resolvedWireColor())

        val fromPreset = BotAvatarEditorDraft.fromSaved("bot-9", "cercle", "blue", "neutre")
            .withCustomHex("#12")
            .withCustomHex("")
        assertEquals("blue", fromPreset.colorChoiceId)

        // plushStateAlpha custom photo vs angora plush
        assertEquals(0.60f, plushStateAlpha(PlushState.ASLEEP, isCustomPhoto = true), 0.0001f)
        assertEquals(0.78f, plushStateAlpha(PlushState.ASLEEP, isCustomPhoto = false), 0.0001f)
        assertEquals(1.00f, plushStateAlpha(PlushState.IDLE, isCustomPhoto = true), 0.0001f)

        // Side-topic activeTopicId reconciliation
        val localTopics = listOf(TelegramForumTopic("topic-1001", "5001", "Design Sync", iconEmoji = "💬"))
        val serverTopics = listOf(TelegramForumTopic("42", "5001", "Design Sync", iconEmoji = "💬"))
        assertEquals("42", reconcileActiveTopicAfterRefresh(localTopics, serverTopics, "topic-1001"))
        assertNull(reconcileActiveTopicAfterRefresh(localTopics, serverTopics, "9999"))
        assertEquals("42", reconcileActiveTopicAfterRefresh(serverTopics, serverTopics, "42"))

        // End-to-end avatarExpression persistence across patchFabushiBot -> server omit -> cold restart
        MockGpuiTelegramServer().use { server ->
            val sharedApp = TestFabushiApplication()
            var capturedBotUserId = 0L
            var capturedUsername = ""
            var capturedDisplayName = ""
            E2eViewModelFixture(app = sharedApp, deleteRootDirOnClose = false).use { fx1 ->
                fx1.loginAndConnect(server, awaitWs = false)
                fx1.vm.createFabushiBot(
                    displayName = "Lotus Bot",
                    username = "lotus_bot",
                    avatarShape = "cercle",
                    avatarColor = "blue",
                    openAfterCreate = true,
                )
                awaitState(fx1.vm, timeoutMs = 6_000L, description = "bot created and hydrated") { it.fabushiBots.isNotEmpty() }
                val targetBot = fx1.vm.state.value.fabushiBots.first()
                capturedBotUserId = targetBot.botUserId
                capturedUsername = targetBot.username
                capturedDisplayName = targetBot.displayName
                val botKey = if (targetBot.botUserId > 0L) targetBot.botUserId.toString() else targetBot.agentId
                fx1.vm.patchFabushiBot(
                    botId = botKey,
                    avatarShape = "losange",
                    avatarColor = "pink",
                    avatarExpression = "heureux",
                )
                awaitState(fx1.vm, timeoutMs = 6_000L, description = "avatarExpression patched") { snap ->
                    snap.fabushiBots.any { it.botUserId == targetBot.botUserId && it.avatarExpression == "heureux" }
                }
                val patchedBot = fx1.vm.state.value.fabushiBots.first { it.botUserId == targetBot.botUserId }
                assertEquals("heureux", patchedBot.avatarExpression)
                val matchingChat = fx1.vm.state.value.chats.firstOrNull {
                    (patchedBot.companionChatId != null && it.id == patchedBot.companionChatId.toString()) ||
                        it.peerUserId == patchedBot.botUserId ||
                        matchesBotUsername(it.username, patchedBot.username)
                }
                assertNotNull("Companion chat should exist for created bot", matchingChat)
                assertEquals("heureux", matchingChat!!.avatarExpression)

                // Server DTO with explicit avatar_expression parses directly
                val explicitDto = fx1.vm.parseFabushiBotDto(
                    JSONObject()
                        .put("bot_user_id", 8888L)
                        .put("username", "expr_bot")
                        .put("display_name", "ExprBot")
                        .put("avatar_expression", "malicieux"),
                    isFabushi = true,
                )
                assertEquals("malicieux", explicitDto?.avatarExpression)
            }

            // Cold restart with same SharedPreferences & server that omits avatar_expression
            E2eViewModelFixture(app = sharedApp, preseedEndpoint = server.baseUrl, expectAuthenticated = true).use { fx2 ->
                val persisted = fx2.vm.parseFabushiBotDto(
                    JSONObject()
                        .put("bot_user_id", capturedBotUserId)
                        .put("username", capturedUsername)
                        .put("display_name", capturedDisplayName),
                    isFabushi = true,
                )
                assertEquals("heureux", persisted?.avatarExpression)
            }
        }
    }

    // ========================================================================
    // 6. v2.8.0 Telegram iOS Chat Stage & Single-Bar Composer Pure-JVM Guards (R11)
    // ========================================================================

    @Test
    fun `v280 composer primary action slot keeps RECORD mounted while recording and morphs cleanly across RECORD SEND STOP`() {
        // Idle empty draft -> RECORD (Mic / Video Note)
        assertEquals(
            ComposerPrimaryAction.RECORD,
            resolveComposerPrimaryAction(canSend = false, isRecording = false, isBotGenerating = false),
        )
        // Non-empty draft -> Telegram Blue SEND (even if bot is currently generating so follow-up can queue)
        assertEquals(
            ComposerPrimaryAction.SEND,
            resolveComposerPrimaryAction(canSend = true, isRecording = false, isBotGenerating = false),
        )
        assertEquals(
            ComposerPrimaryAction.SEND,
            resolveComposerPrimaryAction(canSend = true, isRecording = false, isBotGenerating = true),
        )
        // Empty draft while bot generating -> Red STOP
        assertEquals(
            ComposerPrimaryAction.STOP,
            resolveComposerPrimaryAction(canSend = false, isRecording = false, isBotGenerating = true),
        )
        // Active recording ALWAYS stays RECORD so drag-to-lock/cancel pointerInput never unmounts
        assertEquals(
            ComposerPrimaryAction.RECORD,
            resolveComposerPrimaryAction(canSend = true, isRecording = true, isBotGenerating = true),
        )

        // Localized Emoji / Stickers / GIF tabs
        assertEquals(listOf("Emoji", "Stickers", "GIF"), resolveEmojiPanelTabs(isEnglish = true))
        assertEquals(listOf("表情", "贴纸", "GIF"), resolveEmojiPanelTabs(isEnglish = false))
    }

    @Test
    fun `v280 chat header subtitle priority banner consolidation loading discipline and bot busy-state allowlist`() {
        val dmOffline = TelegramChatItem(
            id = "101",
            title = "Alice",
            subtitle = "",
            preview = "",
            time = "10:00",
            kind = ConversationKind.DIRECT,
            online = false,
        )
        val offlineSub = resolveChatHeaderSubtitle(dmOffline, liveBotStatus = null, syncBannerText = null, isEnglish = true)
        assertEquals("last seen recently", offlineSub.text)
        assertFalse(offlineSub.isAccent)
        assertFalse(offlineSub.showLiveDots)

        val onlineSub = resolveChatHeaderSubtitle(dmOffline.copy(online = true), liveBotStatus = null, syncBannerText = null, isEnglish = false)
        assertEquals("在线", onlineSub.text)
        assertTrue(onlineSub.isAccent)
        assertFalse(onlineSub.showLiveDots)

        val typingSub = resolveChatHeaderSubtitle(
            dmOffline.copy(typingLabel = "typing"),
            liveBotStatus = "Thinking...",
            syncBannerText = "Syncing...",
            isEnglish = true,
        )
        assertEquals("typing", typingSub.text)
        assertTrue(typingSub.isAccent)
        assertTrue(typingSub.showLiveDots)

        val botIdle = dmOffline.copy(isBot = true)
        assertEquals("bot", resolveChatHeaderSubtitle(botIdle, liveBotStatus = null, syncBannerText = null, isEnglish = true).text)
        assertEquals("机器人", resolveChatHeaderSubtitle(botIdle, liveBotStatus = null, syncBannerText = null, isEnglish = false).text)

        val groupChat = dmOffline.copy(kind = ConversationKind.GROUP, memberCount = 12)
        assertEquals("12 members", resolveChatHeaderSubtitle(groupChat, liveBotStatus = null, syncBannerText = null, isEnglish = true).text)

        val channelChat = dmOffline.copy(kind = ConversationKind.CHANNEL, subscriberCount = 420)
        assertEquals("420 位订阅者", resolveChatHeaderSubtitle(channelChat, liveBotStatus = null, syncBannerText = null, isEnglish = false).text)

        // Single priority banner consolidation
        val destroyedSecret = dmOffline.copy(isSecretChat = true, secretChatState = "destroyed", activeGroupCallParticipants = 3)
        assertEquals(
            ChatPriorityBannerKind.SECRET_DESTROYED,
            resolveChatPriorityBanner(destroyedSecret, miniAppControlBanner = "ctrl", audioPlaybackActive = true, multiBotFloorActive = true, syncBannerText = "Syncing"),
        )
        assertEquals(
            ChatPriorityBannerKind.AUDIO_PLAYBACK,
            resolveChatPriorityBanner(dmOffline.copy(activeGroupCallParticipants = 2), miniAppControlBanner = null, audioPlaybackActive = true, multiBotFloorActive = true, syncBannerText = "Syncing"),
        )
        assertEquals(
            ChatPriorityBannerKind.SYNC_STATUS,
            resolveChatPriorityBanner(dmOffline, miniAppControlBanner = null, audioPlaybackActive = false, multiBotFloorActive = false, syncBannerText = "Updating..."),
        )
        assertEquals(
            ChatPriorityBannerKind.NONE,
            resolveChatPriorityBanner(dmOffline, miniAppControlBanner = null, audioPlaybackActive = false, multiBotFloorActive = false, syncBannerText = null),
        )

        // Loading state discipline suppresses false empty / unstarted bot flash
        assertTrue(shouldSuppressEmptyAndUnstartedBot("101", setOf("101"), messagesEmpty = true))
        assertFalse(shouldSuppressEmptyAndUnstartedBot("101", setOf("101"), messagesEmpty = false))
        assertFalse(shouldSuppressEmptyAndUnstartedBot("101", emptySet(), messagesEmpty = true))

        // Bot busy-state allowlist never traps terminal/error states
        assertTrue(isBotGeneratingState("thinking"))
        assertTrue(isBotGeneratingState("tool_running"))
        assertTrue(isBotGeneratingState("streaming"))
        assertFalse(isBotGeneratingState("idle"))
        assertFalse(isBotGeneratingState("error"))
        assertFalse(isBotGeneratingState("failed"))
        assertFalse(isBotGeneratingState("completed"))
        assertFalse(isBotGeneratingState("stopped"))
        assertFalse(isBotGeneratingState("ready"))
        assertFalse(isBotGeneratingState("online"))
        assertFalse(isBotGeneratingState(""))
    }
}

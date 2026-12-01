package com.ombhrum.fabushi.telegram

import androidx.compose.ui.graphics.Color
import com.ombhrum.fabushi.ConversationKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * Pure unit tests verifying Desktop v2.1.18 + OpenBot Mobile domain logic:
 * - `ContextUsageEngine` (locale compact tokens zh/en, 4 meter levels, 7-category breakdown,
 *   exponential compaction progress curve, slow-mode M:SS fallback, model window inference)
 * - `ChatPlanCardModel` & `TurnTraceWaterfallModel` (Desktop v2.1.9 exact duration/cost formatters,
 *   slowest span detection, search filtering, replay speed cycling)
 * - Active Sleep / Waiting / Awaiting Approval labels (Desktop v2.1.18 + OpenBot Mobile)
 * - Safe In-Chat Browser URL validation (blocks `javascript:`, `file:`, `intent:`)
 * - OpenBot backdrop scenes & WCAG 2.1 contrast invariants across Light/Dark palettes.
 */
class OpenBotDesktopV2118ParityTest {

    @Test
    fun contextUsageEngine_compactTokenFormatting_matchesDesktopV2117() {
        // Chinese (`zh`)
        assertEquals("8,420", ContextUsageEngine.formatCompactTokens(8_420L, isZh = true))
        assertEquals("3.1万", ContextUsageEngine.formatCompactTokens(31_000L, isZh = true))
        assertEquals("20万", ContextUsageEngine.formatCompactTokens(200_000L, isZh = true))
        assertEquals("47.5万", ContextUsageEngine.formatCompactTokens(475_000L, isZh = true))
        assertEquals("1.2亿", ContextUsageEngine.formatCompactTokens(120_000_000L, isZh = true))

        // English (`en`)
        assertEquals("850", ContextUsageEngine.formatCompactTokens(850L, isZh = false))
        assertEquals("31K", ContextUsageEngine.formatCompactTokens(31_000L, isZh = false))
        assertEquals("475K", ContextUsageEngine.formatCompactTokens(475_000L, isZh = false))
        assertEquals("1M", ContextUsageEngine.formatCompactTokens(1_000_000L, isZh = false))
    }

    @Test
    fun contextUsageEngine_meterLevels_andExponentialCompactionProgress() {
        val quiet = ContextUsageState(chatId = "1", usedTokens = 20_000L, windowTokens = 100_000L, autoCompactAt = 0.80f)
        assertEquals(ContextMeterLevel.QUIET, quiet.meterLevel)

        val normal = ContextUsageState(chatId = "1", usedTokens = 60_000L, windowTokens = 100_000L, autoCompactAt = 0.80f)
        assertEquals(ContextMeterLevel.NORMAL, normal.meterLevel)

        val warning = ContextUsageState(chatId = "1", usedTokens = 75_000L, windowTokens = 100_000L, autoCompactAt = 0.80f)
        assertEquals(ContextMeterLevel.WARNING, warning.meterLevel)

        val danger = ContextUsageState(chatId = "1", usedTokens = 92_000L, windowTokens = 100_000L, autoCompactAt = null)
        assertEquals(ContextMeterLevel.DANGER, danger.meterLevel)

        // Exponential progress curve stays within [0, 0.95] and monotonically increases
        val f0 = ContextUsageEngine.estimatedCompactionFraction(0L, 30_000L)
        val fMid = ContextUsageEngine.estimatedCompactionFraction(15_000L, 30_000L)
        val fLate = ContextUsageEngine.estimatedCompactionFraction(60_000L, 30_000L)
        assertEquals(0.0, f0, 0.0001)
        assertTrue(fMid > 0.60 && fMid < 0.80)
        assertTrue(fLate > fMid && fLate <= 0.95)

        // Completed returns 100%; slow-mode (> 2x expected) switches to M:SS
        assertEquals("100%", ContextUsageEngine.formatCompactionProgress(5_000L, 30_000L, completed = true))
        assertEquals("1:05", ContextUsageEngine.formatCompactionProgress(65_000L, 30_000L, completed = false))
    }

    @Test
    fun contextUsageEngine_computeForBotChat_producesSevenCategorySlices() {
        val chat = TelegramChatItem(
            id = "42",
            title = "Research Bot",
            subtitle = "@research_bot",
            preview = "Deep research assistant",
            time = "10:01",
            kind = ConversationKind.DIRECT,
            isBot = true,
            peerBio = "Deep research assistant",
        )
        val bot = FabushiBotItem(
            botUserId = 900L,
            username = "research_bot",
            displayName = "Research Bot",
            description = "Analyzes repos and papers",
            preferredModel = "claude-4.6-sonnet",
            skillsCount = 3,
            memoryEntriesCount = 4,
        )
        val msgs = listOf(
            TelegramMessageItem(
                id = "m1",
                conversationId = "42",
                senderId = "1",
                senderName = "Alice",
                text = "请帮我分析一下桌面端与移动端的架构差异",
                outgoing = true,
                time = "10:00",
            ),
            TelegramMessageItem(
                id = "m2",
                conversationId = "42",
                senderId = "900",
                senderName = "Research Bot",
                text = "已完成代码扫描与比对报告。",
                outgoing = false,
                time = "10:01",
                mikaStepLogs = listOf("Scanned 14 crates and 22 routes"),
            ),
        )
        val usage = ContextUsageEngine.computeForBotChat(chat, msgs, bot, connectedToolsCount = 5)
        assertEquals(200_000L, usage.windowTokens)
        assertTrue(usage.usedTokens > 1_000L)
        assertEquals(7, usage.categories.size)
        assertEquals(usage.categories.sumOf { it.tokens }, usage.usedTokens)
    }

    @Test
    fun turnTraceWaterfall_andChatPlanCard_formattersAndFilteringWork() {
        assertEquals("420ms", formatTurnDuration(420L, isZh = true))
        assertEquals("12 秒", formatTurnDuration(12_000L, isZh = true))
        assertEquals("5 分 34 秒", formatTurnDuration(334_000L, isZh = true))
        assertEquals("5m 34s", formatTurnDuration(334_000L, isZh = false))

        assertEquals("0秒", formatTraceDuration(0L, isZh = true))
        assertEquals("27ms", formatTraceDuration(27L, isZh = true))
        assertEquals("5.9秒", formatTraceDuration(5_900L, isZh = true))
        assertEquals("1分钟 52秒", formatTraceDuration(112_000L, isZh = true))

        assertEquals("—", formatTraceCostUsd(0.0, isZh = true))
        assertEquals("US$0.16", formatTraceCostUsd(0.16, isZh = true))
        assertEquals("$0.16", formatTraceCostUsd(0.16, isZh = false))

        val plan = ChatPlanCardModel(
            planId = "p1",
            chatId = "42",
            steps = listOf(
                ChatPlanStepItem("s1", "Inspect repo", ChatPlanStepStatus.COMPLETED),
                ChatPlanStepItem("s2", "Run tests", ChatPlanStepStatus.IN_PROGRESS),
                ChatPlanStepItem("s3", "Publish release", ChatPlanStepStatus.PENDING),
            ),
        )
        assertEquals(1 to 3, plan.progressCounts())
        assertEquals("s2", plan.activeStep()?.id)
        assertEquals("任务 (1/3)", plan.summaryText(isZh = true))
        assertEquals("Tasks (1/3)", plan.summaryText(isZh = false))

        val trace = TurnTraceWaterfallModel(
            messageId = "m1",
            spans = listOf(
                TraceSpanItem("sp1", kind = TraceSpanKind.MODEL, label = "LLM Planning", startMs = 0L, endMs = 1200L),
                TraceSpanItem("sp2", kind = TraceSpanKind.TOOL, label = "git_status", startMs = 1200L, endMs = 4500L),
                TraceSpanItem("sp3", kind = TraceSpanKind.WAITING, label = "Active Sleep", startMs = 4500L, endMs = 5000L),
            ),
        )
        assertEquals(5000L, trace.totalDurationMs())
        assertEquals("sp2", trace.slowestSpanId())
        assertEquals(1, trace.copy(searchQuery = "git").filteredSpans().size)
        assertEquals("1", trace.replaySpeedLabel)
        assertEquals("2", trace.cycleReplaySpeed().replaySpeedLabel)
        assertEquals("5", trace.cycleReplaySpeed().cycleReplaySpeed().replaySpeedLabel)
        assertEquals("10", trace.cycleReplaySpeed().cycleReplaySpeed().cycleReplaySpeed().replaySpeedLabel)
    }

    @Test
    fun activeSleepLabels_andInChatBrowserUrlSafetyGuard() {
        assertEquals("后台等待自动唤醒…", formatBotActivitySubtitle("sleeping", null, "zh-CN"))
        assertEquals("Sleeping · waiting for wakeup…", formatBotActivitySubtitle("active_sleep", null, "en-US"))
        assertEquals("后台监听中…", formatBotActivitySubtitle("waiting", null, "zh-CN"))
        assertEquals("等待你的确认", formatBotActivitySubtitle("awaiting_approval", null, "zh-CN"))
        assertNull(formatBotActivitySubtitle("idle", null, "zh-CN"))

        assertTrue(isSafeInChatBrowserUrl("https://github.com/fabushiandroid/fabushi-android"))
        assertTrue(isSafeInChatBrowserUrl("http://127.0.0.1:8080/health"))
        assertFalse(isSafeInChatBrowserUrl("javascript:alert(1)"))
        assertFalse(isSafeInChatBrowserUrl("file:///etc/passwd"))
        assertFalse(isSafeInChatBrowserUrl("intent://scan/#Intent;end"))
        assertFalse(isSafeInChatBrowserUrl(""))
    }

    @Test
    fun openBotThemeTokens_andBackdropCatalog_preserveWcagContrast() {
        assertEquals(7, OpenBotBackdropScene.entries.size) // NONE + 6 ambient scenes
        assertEquals(11, OPENBOT_CHAT_COLOR_PRESETS.size)
        assertNotNull(OpenBotBackdropScene.fromWire("pond"))
        assertEquals(OpenBotBackdropScene.JELLYFISH, OpenBotBackdropScene.fromWire("jellyfish"))

        val lightPalette = resolveTelegramPalette(TelegramThemeSettings(preset = TelegramThemePreset.APPLE_DAY))
        val darkPalette = resolveTelegramPalette(TelegramThemeSettings(preset = TelegramThemePreset.APPLE_NIGHT))

        assertTrue("Light warning text contrast >= 4.5:1", contrastRatio(lightPalette.warningTextColor, lightPalette.sheetBg) >= 4.5)
        assertTrue("Dark warning text contrast >= 4.5:1", contrastRatio(darkPalette.warningTextColor, darkPalette.sheetBg) >= 4.5)
        assertTrue("Light grouped primary text contrast >= 7:1", contrastRatio(lightPalette.primaryText, lightPalette.groupedRowBg) >= 7.0)
        assertTrue("Dark grouped primary text contrast >= 7:1", contrastRatio(darkPalette.primaryText, darkPalette.groupedRowBg) >= 7.0)
    }

    private fun contrastRatio(fg: Color, bg: Color): Double {
        fun relLum(c: Color): Double {
            fun ch(v: Float): Double = if (v <= 0.03928f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
            return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
        }
        val l1 = relLum(fg)
        val l2 = relLum(bg)
        return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
    }
}

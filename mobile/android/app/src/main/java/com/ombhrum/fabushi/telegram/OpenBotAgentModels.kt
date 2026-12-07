package com.ombhrum.fabushi.telegram

import androidx.compose.runtime.Immutable
import java.net.URI
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

// ============================================================================
// OpenBot Mobile + Desktop v2.1.18 Unified Models
// ============================================================================

/**
 * OpenBot's 6 procedural Ambient Backdrop scenes (`@openbot/brand/chat-backdrop-scenes.ts`)
 * plus `NONE`. Base colors match OpenBot light/dark palette tokens.
 */
enum class OpenBotBackdropScene(
    val wire: String,
    val labelZh: String,
    val labelEn: String,
    val baseLightArgb: Long,
    val baseDarkArgb: Long,
) {
    NONE("none", "无背景", "None", 0xFFFFFFFFL, 0xFF161616L),
    POND("pond", "锦鲤池塘", "Pond", 0xFFE8F6F3L, 0xFF0F2426L),
    JELLYFISH("jellyfish", "深海水母", "Jellyfish", 0xFFEBF3FAL, 0xFF0E1A2BL),
    SUNSET("sunset", "暮色霞光", "Sunset", 0xFFFBF0F3L, 0xFF1D1528L),
    SNOWFALL("snowfall", "静谧飞雪", "Snowfall", 0xFFEEF3F7L, 0xFF111A26L),
    FIREFLIES("fireflies", "林间流萤", "Fireflies", 0xFFF2F5EAL, 0xFF121A14L),
    COAST("coast", "海岸微风", "Coast", 0xFFFDF0ECL, 0xFF1A1030L);

    companion object {
        fun fromWire(raw: String?): OpenBotBackdropScene = when (raw?.trim()?.lowercase(Locale.ROOT).orEmpty()) {
            "pond" -> POND
            "jellyfish", "forest" -> JELLYFISH
            "sunset", "city" -> SUNSET
            "snowfall", "snow" -> SNOWFALL
            "fireflies", "desert" -> FIREFLIES
            "coast" -> COAST
            else -> NONE
        }
    }
}

enum class MessageColorMode(val wire: String, val labelZh: String, val labelEn: String) {
    NONE("none", "极简默认", "Default"),
    AGENT("agent", "跟随智能体", "Agent Hue"),
    CUSTOM("custom", "自定义色", "Custom");

    companion object {
        fun fromWire(raw: String?): MessageColorMode =
            entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) } ?: AGENT
    }
}

@Immutable
data class OpenBotChatColorPreset(
    val id: String,
    val labelZh: String,
    val labelEn: String,
    val argb: Long,
    val lightSwatchArgb: Long = argb,
    val darkSwatchArgb: Long = argb,
)

/** Desktop v2.2.6 / OpenBot exact 11 OKLab-balanced chat color presets (`tokens.rs:1062-1293`). */
val OPENBOT_CHAT_COLOR_PRESETS: List<OpenBotChatColorPreset> = listOf(
    OpenBotChatColorPreset("red", "朱红", "Red", 0xFFF75D59L, 0xFFFFEFEDL, 0xFF311B19L),
    OpenBotChatColorPreset("orange", "暖橙", "Orange", 0xFFEB7007L, 0xFFFEF0E9L, 0xFF2F1D12L),
    OpenBotChatColorPreset("yellow", "琥珀", "Yellow", 0xFFE5A50AL, 0xFFFAF2E6L, 0xFF2A200DL),
    OpenBotChatColorPreset("green", "翠绿", "Green", 0xFF07B655L, 0xFFEBF7EDL, 0xFF152619L),
    OpenBotChatColorPreset("cyan", "青碧", "Cyan", 0xFF0EAFA2L, 0xFFE7F8F5L, 0xFF0A2724L),
    OpenBotChatColorPreset("sky", "晴空", "Sky", 0xFF06A8D3L, 0xFFE7F6FDL, 0xFF0C252EL),
    OpenBotChatColorPreset("blue", "海蓝", "Blue", 0xFF4699FEL, 0xFFECF4FFL, 0xFF162232L),
    OpenBotChatColorPreset("indigo", "靛青", "Indigo", 0xFF8688FFL, 0xFFF1F2FFL, 0xFF1E2032L),
    OpenBotChatColorPreset("violet", "紫罗兰", "Violet", 0xFFB474F4L, 0xFFF6F1FEL, 0xFF251D2FL),
    OpenBotChatColorPreset("magenta", "玫红", "Magenta", 0xFFDC63C6L, 0xFFFCEFF8L, 0xFF2C1B28L),
    OpenBotChatColorPreset("pink", "樱粉", "Pink", 0xFFF05B93L, 0xFFFFEFF3L, 0xFF2F1A21L),
)

@Immutable
data class ChatDetailPreferences(
    val showThinkingSteps: Boolean = true,
    val showMemoryChanges: Boolean = true,
    val collapseCompletedPlans: Boolean = false,
    val seeThroughBubbles: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val reducedMotion: Boolean = false,
)

// ============================================================================
// Staged Bot Progress: Live Task Checklist (`ChatPlan`) & Trace Waterfall (v2.1.9)
// ============================================================================

enum class ChatPlanStepStatus(val wire: String) {
    PENDING("pending"),
    IN_PROGRESS("in_progress"),
    COMPLETED("completed");

    companion object {
        fun fromWire(raw: String?): ChatPlanStepStatus = when (raw?.trim()?.lowercase(Locale.ROOT)) {
            "completed", "done" -> COMPLETED
            "in_progress", "active", "running" -> IN_PROGRESS
            else -> PENDING
        }
    }
}

@Immutable
data class ChatPlanStepItem(
    val id: String,
    val text: String,
    val status: ChatPlanStepStatus = ChatPlanStepStatus.PENDING,
)

@Immutable
data class ChatPlanCardModel(
    val planId: String,
    val chatId: String,
    val title: String? = null,
    val explanation: String? = null,
    val steps: List<ChatPlanStepItem> = emptyList(),
    val collapsed: Boolean = false,
    val stopped: Boolean = false,
    val userCollapsedOverride: Boolean? = null,
) {
    fun progressCounts(): Pair<Int, Int> {
        val done = steps.count { it.status == ChatPlanStepStatus.COMPLETED }
        return done to steps.size
    }

    fun activeStep(): ChatPlanStepItem? =
        steps.firstOrNull { it.status == ChatPlanStepStatus.IN_PROGRESS }

    fun summaryText(isZh: Boolean): String {
        val (done, total) = progressCounts()
        val heading = when {
            stopped -> if (isZh) "任务已停止" else "Plan stopped"
            !title.isNullOrBlank() -> title
            else -> if (isZh) "任务" else "Tasks"
        }
        return "$heading ($done/$total)"
    }
}

typealias ChatPlanState = ChatPlanCardModel

enum class TurnStepKind(val wire: String) {
    THINKING("thinking"),
    PROGRESS("progress"),
    MEMORY("memory"),
    MEMORY_SUMMARY("memory-summary");

    companion object {
        fun fromWire(raw: String?): TurnStepKind = when (raw?.trim()?.lowercase(Locale.ROOT)) {
            "thinking", "reasoning" -> THINKING
            "memory" -> MEMORY
            "memory-summary", "memory_summary" -> MEMORY_SUMMARY
            else -> PROGRESS
        }
    }
}

@Immutable
data class TurnStepItem(
    val id: String,
    val kind: TurnStepKind,
    val label: String,
    val detail: String? = null,
    val failed: Boolean = false,
    val stderr: String? = null,
    val memoryOp: String? = null, // "saved" | "updated" | "forgotten" | "notChanged"
    val previousText: String? = null,
    val durationMs: Long? = null,
) {
    val isStrikethroughMemory: Boolean
        get() = kind == TurnStepKind.MEMORY &&
            (memoryOp == "updated" || memoryOp == "forgotten" || !previousText.isNullOrBlank())
}

enum class TraceSpanKind(val wire: String, val hueBandIndex: Int) {
    MODEL("model", 0),
    TOOL("tool", 1),
    WAITING("waiting", 2),
    HANDOFF("handoff", 3);

    companion object {
        val HUE_BAND_ARGB: List<Long> = listOf(
            0xFF007CF7L,
            0xFF31CF76L,
            0xFFFF9412L,
            0xFFD6ADF2L,
            0xFF6BC7D9L,
        )
    }
}

@Immutable
data class TraceSpanItem(
    val id: String,
    val parentId: String? = null,
    val depth: Int = 0,
    val kind: TraceSpanKind = TraceSpanKind.TOOL,
    val label: String,
    val detail: String? = null,
    val startMs: Long = 0L,
    val endMs: Long = 0L,
    val hueBand: Int = kind.hueBandIndex,
    val failed: Boolean = false,
    val tokens: Long? = null,
    val cachedInput: Long? = null,
    val costUsd: Double? = null,
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

@Immutable
data class TurnTraceWaterfallModel(
    val messageId: String,
    val title: String = "追踪",
    val agentName: String = "",
    val steps: List<TurnStepItem> = emptyList(),
    val spans: List<TraceSpanItem> = emptyList(),
    val totalTokens: Long = 0L,
    val cachedInputTokens: Long = 0L,
    val totalCostUsd: Double = 0.0,
    val llmCalls: Int = 0,
    val toolCalls: Int = 0,
    val errorCount: Int = 0,
    val totalDurationMsOverride: Long? = null,
    val searchQuery: String = "",
    val rootCollapsed: Boolean = false,
    val replaySpeedIndex: Int = 0, // 0->"1", 1->"2", 2->"5", 3->"10"
    val unavailable: Boolean = false,
    val unavailableReason: String? = null,
) {
    val replaySpeedLabel: String
        get() = REPLAY_SPEEDS[replaySpeedIndex.coerceIn(0, REPLAY_SPEEDS.lastIndex)]

    fun cycleReplaySpeed(): TurnTraceWaterfallModel =
        copy(replaySpeedIndex = (replaySpeedIndex + 1) % REPLAY_SPEEDS.size)

    fun effectiveLlmCalls(): Int =
        if (llmCalls > 0) llmCalls else spans.count { it.kind == TraceSpanKind.MODEL }

    fun effectiveToolCalls(): Int =
        if (toolCalls > 0) toolCalls else spans.count { it.kind == TraceSpanKind.TOOL }

    fun effectiveErrorCount(): Int =
        if (errorCount > 0) errorCount else spans.count { it.failed }

    fun totalDurationMs(): Long {
        if (unavailable && spans.isEmpty() && steps.all { it.durationMs == null }) return 0L
        totalDurationMsOverride?.let { if (it > 0L) return it }
        if (spans.isEmpty()) {
            return steps.sumOf { it.durationMs ?: 0L }
        }
        val minStart = spans.minOf { it.startMs }
        val maxEnd = spans.maxOf { it.endMs }
        return (maxEnd - minStart).coerceAtLeast(0L)
    }

    fun slowestSpanId(): String? =
        spans.maxByOrNull { it.durationMs }?.id

    fun filteredSpans(): List<TraceSpanItem> {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            return if (rootCollapsed) emptyList() else spans
        }
        return spans.filter { sp ->
            sp.label.contains(q, ignoreCase = true) ||
                (sp.detail?.contains(q, ignoreCase = true) == true) ||
                sp.kind.wire.contains(q, ignoreCase = true)
        }
    }

    companion object {
        val REPLAY_SPEEDS = listOf("1", "2", "5", "10")
    }
}

typealias TurnTraceModel = TurnTraceWaterfallModel

/** Matches Desktop `v2.1.9` `format_turn_duration` (`420ms`, `12 秒`, `5 分 34 秒` / `12s`, `5m 34s`). */
fun formatTurnDuration(ms: Long, isZh: Boolean): String {
    val clamped = ms.coerceAtLeast(0L)
    if (clamped < 1_000L) return "${clamped}ms"
    val totalSecs = (clamped / 1_000.0).roundToLong()
    val mins = totalSecs / 60L
    val secs = totalSecs % 60L
    return if (mins == 0L) {
        if (isZh) "$secs 秒" else "${secs}s"
    } else {
        if (isZh) "$mins 分 $secs 秒" else "${mins}m ${secs}s"
    }
}

/** Matches Desktop `v2.1.9` `format_trace_duration` (`0秒`, `27ms`, `5.9秒`, `1分钟 52秒` / `1m 52s`). */
fun formatTraceDuration(ms: Long, isZh: Boolean): String {
    val clamped = ms.coerceAtLeast(0L)
    if (clamped == 0L) return if (isZh) "0秒" else "0s"
    if (clamped < 1_000L) return "${clamped}ms"
    if (clamped < 60_000L) {
        val tenths = (clamped / 100.0).roundToLong()
        val whole = tenths / 10L
        val frac = tenths % 10L
        val num = if (frac == 0L) "$whole" else "$whole.$frac"
        return if (isZh) "${num}秒" else "${num}s"
    }
    val totalSecs = (clamped / 1_000.0).roundToLong()
    val mins = totalSecs / 60L
    val secs = totalSecs % 60L
    return if (isZh) "${mins}分钟 ${secs}秒" else "${mins}m ${secs}s"
}

/** Matches Desktop `v2.1.9` `format_trace_cost_usd` (`US$0.16` / `$0.16` / `—`). */
fun formatTraceCostUsd(costUsd: Double, isZh: Boolean): String {
    if (costUsd <= 0.0 || costUsd.isNaN()) return "—"
    val formatted = if (costUsd >= 0.01) {
        String.format(Locale.US, "%.2f", costUsd)
    } else {
        String.format(Locale.US, "%.4f", costUsd)
    }
    return if (isZh) "US\$$formatted" else "\$$formatted"
}

// ============================================================================
// Antigravity-Style Background Tasks & Active Sleep (Desktop v2.1.18)
// ============================================================================

enum class BackgroundTaskStatus(val wire: String) {
    RUNNING("running"),
    SLEEPING("sleeping"),
    WAITING("waiting"),
    ANOMALY_DETECTED("anomaly_detected"),
    COMPLETED("completed"),
    FAILED("failed");

    val isActive: Boolean
        get() = this == RUNNING || this == SLEEPING || this == WAITING || this == ANOMALY_DETECTED
}

enum class BackgroundTaskKind(val wire: String, val glyph: String) {
    MIKA_PHONE("mika_phone", "MK"),
    SERVER_TASK("server_task", "TS"),
    ACTIVE_SLEEP_WATCH("active_sleep", "ZZ"),
    CRON_RUN("cron_run", "CR"),
}

@Immutable
data class BackgroundTaskItem(
    val id: String,
    val chatId: String? = null,
    val title: String,
    val kind: BackgroundTaskKind = BackgroundTaskKind.SERVER_TASK,
    val status: BackgroundTaskStatus = BackgroundTaskStatus.RUNNING,
    val detail: String = "",
    val startedAtMs: Long = System.currentTimeMillis(),
    val progressPercent: Int = 0,
    val wakeIntervalSecs: Int? = null,
    val outputPreview: String = "",
)

// ============================================================================
// Steerable FIFO Queue & Multi-Bot Group Orchestration (Desktop v2.0.24)
// ============================================================================

@Immutable
data class QueuedMessageItem(
    val id: String,
    val chatId: String,
    val text: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val steerRefused: Boolean = false,
    val steerRefusedReason: String? = null,
    val badgeKind: String = "message", // "workflow" | "routine" | "subagent" | "running" | "message"
    val sanitizedSingleLine: String = QueuedMessageFormatter.sanitizeSingleLine(text),
)

object QueuedMessageFormatter {
    fun sanitizeSingleLine(raw: String, maxChars: Int = 140): String {
        val collapsed = raw
            .replace("\r\n", " ")
            .replace('\r', ' ')
            .replace('\n', ' ')
            .replace('\t', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (collapsed.length <= maxChars) collapsed else collapsed.take((maxChars - 1).coerceAtLeast(1)) + "…"
    }

    fun detectBadgeKind(raw: String, explicitKind: String? = null): String {
        val explicit = explicitKind?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (explicit in setOf("workflow", "routine", "subagent", "running", "message")) {
            return explicit
        }
        val trimmed = raw.trim().lowercase(Locale.ROOT)
        return when {
            trimmed.startsWith("/workflow") || trimmed.contains("[workflow]") -> "workflow"
            trimmed.startsWith("/routine") || trimmed.startsWith("/cron") || trimmed.contains("[routine]") -> "routine"
            trimmed.startsWith("/subagent") || trimmed.startsWith("/mika") || trimmed.contains("[subagent]") -> "subagent"
            else -> "message"
        }
    }
}

const val CHANNEL_ASSIGNMENT_LIMIT: Int = 8

enum class AwaitingBotReplyStatus(val labelEn: String, val labelZh: String) {
    ASKED("Asked", "已指派"),
    WORKING("Working", "处理中"),
    REPLIED("Replied", "已回复"),
    FAILED("Failed", "失败"),
    STOPPED("Stopped", "已停止");

    companion object {
        fun fromWire(raw: String?): AwaitingBotReplyStatus = when (raw?.trim()?.lowercase(Locale.ROOT)) {
            "working", "running", "thinking" -> WORKING
            "replied", "done", "completed" -> REPLIED
            "failed", "error" -> FAILED
            "stopped", "cancelled", "canceled" -> STOPPED
            else -> ASKED
        }
    }
}

@Immutable
data class AwaitingBotReplyItem(
    val botId: String,
    val botName: String,
    val avatarShape: String? = null,
    val avatarColor: String? = null,
    val status: AwaitingBotReplyStatus = AwaitingBotReplyStatus.ASKED,
    val detail: String = "",
)

@Immutable
data class MultiBotFloorState(
    val chatId: String,
    val currentSpeaker: String? = null,
    val queuedCount: Int = 0,
    val loopHops: Int = 0,
    val lastHandoffFrom: String? = null,
    val lastHandoffTo: String? = null,
    val maxHops: Int = CHANNEL_ASSIGNMENT_LIMIT,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val awaitingReplies: List<AwaitingBotReplyItem> = emptyList(),
    val loopHalted: Boolean = false,
) {
    val isLoopHalted: Boolean
        get() = loopHalted || (maxHops > 0 && loopHops >= maxHops)

    val isActive: Boolean
        get() = !currentSpeaker.isNullOrBlank() ||
            queuedCount > 0 ||
            !lastHandoffTo.isNullOrBlank() ||
            awaitingReplies.isNotEmpty() ||
            isLoopHalted
}

// ============================================================================
// Interactive ask_ui Card Model (OpenBot / Desktop OB-F15)
// ============================================================================

enum class AskUiBlockKind {
    CONFIRM,
    QUICK_REPLIES,
    CHOICE,
    FORM,
}

@Immutable
data class AskUiOption(
    val id: String,
    val label: String,
    val description: String = "",
    val isDestructive: Boolean = false,
)

@Immutable
data class AskUiFormField(
    val id: String,
    val name: String = id,
    val label: String = name,
    val fieldType: String = "text", // "text" | "password" | "email" | "number" | "textarea"
    val placeholder: String = "",
    val required: Boolean = false,
    val isSecret: Boolean = false,
)

@Immutable
data class AskUiBlockModel(
    val id: String,
    val kind: AskUiBlockKind,
    val title: String,
    val prompt: String = "",
    val options: List<AskUiOption> = emptyList(),
    val resolvedSelection: String? = null,
    val confirmHoldMs: Int? = null,
    val fields: List<AskUiFormField> = emptyList(),
    val status: String = "pending", // "pending" | "submitted" | "dismissed"
    val resolvedValues: Map<String, String> = emptyMap(),
)

// ============================================================================
// Live Server Marketplace (Desktop v2.0.10–v2.1.16 & OpenBot Mobile)
// ============================================================================

enum class MarketplaceFilterKind(val wire: String, val labelZh: String, val labelEn: String) {
    ALL("all", "全部", "All"),
    APPS("app", "连接器与应用", "Apps"),
    AGENTS("agent", "智能体", "Agents"),
    SKILLS("skill", "技能", "Skills"),
}

@Immutable
data class MarketplaceToolSchema(
    val name: String,
    val description: String = "",
)

@Immutable
data class MarketplacePromptItem(
    val id: String,
    val text: String,
    val zhText: String? = null,
)

@Immutable
data class MarketplaceAppItem(
    val appId: String,
    val slug: String,
    val kind: String, // "connector" | "plugin" | "custom_published"
    val name: String,
    val tagline: String,
    val zhTagline: String? = null,
    val description: String = "",
    val zhDescription: String? = null,
    val category: String = "General",
    val creatorName: String = "Fabushi",
    val version: String = "1.0.0",
    val brandHex: String = "#126FD4",
    val transport: String = "http",
    val url: String? = null,
    val authKind: String = "open", // "open" | "key" | "link" | "local" | "channel" | "vault" | "account"
    val authLabel: String? = null,
    val authNote: String? = null,
    val verified: Boolean = false,
    val installCount: Long = 0L,
    val prompts: List<MarketplacePromptItem> = emptyList(),
)

@Immutable
data class MarketplaceAgentItem(
    val slug: String,
    val name: String,
    val title: String = "",
    val description: String = "",
    val category: String = "General",
    val creatorName: String = "Fabushi",
    val avatarHue: Int = 210,
    val skills: List<String> = emptyList(),
    val verified: Boolean = false,
    val featured: Boolean = false,
    val installCount: Long = 0L,
)

@Immutable
data class MarketplaceSkillItem(
    val slug: String,
    val name: String,
    val description: String = "",
    val category: String = "General",
    val creatorName: String = "Fabushi",
    val source: String = "official",
    val verified: Boolean = false,
    val featured: Boolean = false,
    val installCount: Long = 0L,
    val skillMd: String = "",
)

@Immutable
data class MarketplaceConnectionItem(
    val appId: String,
    val kind: String = "connector",
    val name: String = "",
    val status: String = "connected", // "connected" | "needs_sign_in" | "needs_key" | "error"
    val accountLabel: String? = null,
    val endpoint: String? = null,
    val transport: String = "http",
    val discoveredTools: List<MarketplaceToolSchema> = emptyList(),
    val lastError: String? = null,
)

@Immutable
data class MarketplaceOAuthPendingState(
    val connector: String,
    val attemptId: String,
    val authorizeUrl: String,
    val status: String = "pending",
)

@Immutable
data class MarketplaceUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val apps: List<MarketplaceAppItem> = emptyList(),
    val agents: List<MarketplaceAgentItem> = emptyList(),
    val skills: List<MarketplaceSkillItem> = emptyList(),
    val connections: List<MarketplaceConnectionItem> = emptyList(),
    val installedSkillSlugs: Set<String> = emptySet(),
    val searchQuery: String = "",
    val filterKind: MarketplaceFilterKind = MarketplaceFilterKind.ALL,
    val selectedCategory: String? = null,
    val installedOnly: Boolean = false,
    val oauthPending: MarketplaceOAuthPendingState? = null,
    val lastSyncedAtMs: Long = 0L,
)

// ============================================================================
// Live Usage & Credits Report (Desktop v2.0.28 & OpenBot Mobile)
// ============================================================================

@Immutable
data class UsageDailyPoint(
    val date: String,
    val processedTokens: Long = 0L,
    val cachedInput: Long = 0L,
    val estimatedCostUsd: Double = 0.0,
    val sessions: Int = 0,
)

@Immutable
data class UsageProviderSummary(
    val provider: String,
    val tokens: Long = 0L,
    val costUsd: Double = 0.0,
    val requests: Long = 0L,
)

@Immutable
data class UsageTotals(
    val processedTokens: Long = 0L,
    val uncachedInput: Long = 0L,
    val cachedInput: Long = 0L,
    val cacheCreation: Long = 0L,
    val output: Long = 0L,
    val estimatedCostUsd: Double = 0.0,
    val sessions: Int = 0,
    val userMessages: Int = 0,
    val assistantMessages: Int = 0,
)

@Immutable
data class WalletTxItem(
    val id: String,
    val title: String,
    val kind: String,
    val amount: Long,
    val timeLabel: String = "",
)

@Immutable
data class UsageAndCreditsUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val rangeDays: Int = 7,
    val totals: UsageTotals = UsageTotals(),
    val daily: List<UsageDailyPoint> = emptyList(),
    val providers: List<UsageProviderSummary> = emptyList(),
    val starsBalance: Long = 0L,
    val creditsBalance: Double = 0.0,
    val currency: String = "USD",
    val transactions: List<WalletTxItem> = emptyList(),
    val lastUpdatedMs: Long = 0L,
)

// ============================================================================
// Live Routines (Cron), Server Tasks & Approvals (Desktop v2.0.15 / v2.1.18)
// ============================================================================

@Immutable
data class RoutineCronItem(
    val id: String,
    val name: String,
    val schedule: String,
    val prompt: String,
    val enabled: Boolean = true,
    val lastRunStatus: String = "",
    val botId: Long? = null,
    val timezone: String = "UTC",
    val executionMode: String = "agent", // "agent" | "script" | "workflow"
    val scriptProgram: String? = null,
    val scriptArgsJson: String? = null,
    val scriptCwd: String? = null,
    val inlineScript: String? = null,
    val interpreter: String? = null,
    val workflowJson: String? = null,
    val lastRunMs: Long? = null,
    val nextRunMs: Long? = null,
)

@Immutable
data class PendingServerApprovalItem(
    val id: String,
    val toolName: String,
    val summary: String,
    val riskTier: String = "R3",
    val status: String = "pending",
)

@Immutable
data class RoutinesAndTasksUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val routines: List<RoutineCronItem> = emptyList(),
    val approvals: List<PendingServerApprovalItem> = emptyList(),
    val serverTasks: List<BackgroundTaskItem> = emptyList(),
)

// ============================================================================
// In-Chat Mobile Browser Sheet & Post-Update What's New (v2.7.0)
// ============================================================================

@Immutable
data class InChatBrowserState(
    val visible: Boolean = false,
    val url: String = "",
    val title: String = "",
    val isLoading: Boolean = false,
    val takeoverMode: Boolean = false,
    val takeoverChatId: String? = null,
    val takeoverCardId: String? = null,
    val takeoverInstruction: String = "",
    val isOAuthFlow: Boolean = false,
    val navigationFailed: Boolean = false,
    val errorMessage: String? = null,
    val reloadNonce: Int = 0,
    val initDataSigned: String? = null,
    val launchReady: Boolean = true,
)

fun isSafeInChatBrowserUrl(raw: String): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return false
    if (trimmed.any { it == '\r' || it == '\n' || it == '\u0000' || it == '\t' }) return false
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
    if (scheme != "http" && scheme != "https") return false
    val host = uri.host?.trim().orEmpty()
    if (host.isEmpty()) return false
    val port = uri.port
    if (port != -1 && port !in 1..65535) return false
    return true
}

internal fun isOAuthBrowserUrl(url: String): Boolean {
    val lower = url.trim().lowercase(Locale.ROOT)
    return lower.contains("oauth") ||
        lower.contains("/authorize") ||
        lower.contains("accounts.google.com") ||
        lower.contains("github.com/login")
}

@Immutable
data class WhatsNewHighlight(
    val badge: String,
    val titleZh: String,
    val titleEn: String,
    val bodyZh: String,
    val bodyEn: String,
)

object FabushiWhatsNewCatalog {
    const val CURRENT_RELEASE_VERSION = "2.7.0"

    val HIGHLIGHTS_V270: List<WhatsNewHighlight> = listOf(
        WhatsNewHighlight(
            badge = "E2EE Security",
            titleZh = "端到端加密聊天完整生命周期与防明文降级锁",
            titleEn = "Full E2EE Secret Chat Lifecycle & Plaintext Lockdown",
            bodyZh = "支持 Accept / Rekey / Destroy 服务端全生命周期、销毁墓碑与本地消息擦除，并在编辑、草稿、转发 (NoForwards) 与清单操作上强制防明文降级。",
            bodyEn = "Server-backed Accept/Rekey/Destroy lifecycle with destroyed-chat tombstones, local key/plaintext scrubbing, and fail-closed cleartext blocking across edits, drafts, forwards, and checklists.",
        ),
        WhatsNewHighlight(
            badge = "Workflows & Cron V55",
            titleZh = "统一工作流引擎、纯脚本定时任务与人工审批恢复",
            titleEn = "Unified Workflows, Pure-Script Schedules & Checkpoint Resume",
            bodyZh = "对齐 gpui-fabushi v2.7.1，原生支持 /api/v1/fabushi/workflows 工作流管理、零 Token 脚本定时任务、时区排程预览、执行历史与 HumanCheckpoint 审批恢复。",
            bodyEn = "Aligned with gpui-fabushi v2.7.1: manage workflows, zero-token script schedules, IANA timezone cron previews, execution history, and HumanCheckpoint approvals on Android.",
        ),
        WhatsNewHighlight(
            badge = "MiniApps & .fapp",
            titleZh = "离线 .fapp 小程序生态与 WebView SDK/WebMCP 加固",
            titleEn = "Installable .fapp Mini Apps & Hardened WebView WebMCP",
            bodyZh = "新增 .fapp 离线包目录、权限差异门控与增量同步，延迟签名 tgWebAppData 导航，注入 Telegram.WebView.receiveEvent 与失败重载恢复。",
            bodyEn = "Installable .fapp catalog with Permission Diff Gate and sync, deferred signed tgWebAppData launch, Telegram.WebView.receiveEvent support, WS WebMCP routing, and reload recovery.",
        ),
        WhatsNewHighlight(
            badge = "IM & Queue Craft",
            titleZh = "Antigravity 消息队列托盘、文档/音频说明与全量 IM 对齐",
            titleEn = "Antigravity Queue Tray, Media Captions & Full IM Parity",
            bodyZh = "升级单行队列托盘（排序/清空/空闲直发/自动续发）、支持点击+长按统一录音与真实 VU 波形、文档/音频独立说明以及互动待办清单、投票成员、入群审批与收藏标签。",
            bodyEn = "Single-line composer queue tray with badges/reorder/clear/auto-drain, unified tap+hold voice recording with live VU bars, Document/Audio captions, interactive checklists, join requests, and saved tags.",
        ),
        WhatsNewHighlight(
            badge = "MCP, Billing & Community",
            titleZh = "远程 MCP 连接器权限、社区实时流与浏览器扩展安全登录",
            titleEn = "Remote MCP Connectors, Live Community & Extension PKCE Approval",
            bodyZh = "支持 Remote MCP 连接器授权域展示、Stripe 计费门户与实时 Go 用量、社区实时事件刷新与 Bot 归属徽章，以及 Chrome 扩展三选一数字核验登录审批。",
            bodyEn = "Account-scoped MCP connector allowlists, Billing Portal & live Go usage, live community_event refresh with bot attribution badges, and Chrome Extension 3-choice PKCE sign-in approval.",
        ),
    )

    val HIGHLIGHTS_V260: List<WhatsNewHighlight>
        get() = HIGHLIGHTS_V270

    val HIGHLIGHTS_V250: List<WhatsNewHighlight>
        get() = HIGHLIGHTS_V270
}

// ============================================================================
// Desktop v2.2.6+ Flagship Alignment State Contracts (M3 -> M4/M5)
// ============================================================================

@Immutable
data class LocalAssistCardModel(
    val cardId: String,
    val accountId: String,
    val chatId: Long,
    val cardKind: String, // QrLogin | VaultLogin | ReuseConfirm | ClickCaptcha | BrowserLivePreview | ConnectorAction | ErrorCard
    val anchorRemoteMsgId: Long = 0L,
    val payloadJson: String = "{}",
    val status: String = "AwaitingUser",
    val terminal: Boolean = false,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

@Immutable
data class CachedMediaState(
    val mediaId: String,
    val localPath: String? = null,
    val byteSize: Long = 0L,
    val mimeType: String? = null,
    val sha256: String? = null,
    val cached: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
)

@Immutable
data class InChatSearchState(
    val active: Boolean = false,
    val query: String = "",
    val matchedMessageIds: List<String> = emptyList(),
    val activeMatchIndex: Int = 0,
) {
    val matchCount: Int get() = matchedMessageIds.size

    val activeMatchMessageId: String?
        get() = matchedMessageIds.getOrNull(activeMatchIndex)

    fun nextMatch(): InChatSearchState {
        if (matchedMessageIds.isEmpty()) return this
        val next = (activeMatchIndex + 1) % matchedMessageIds.size
        return copy(activeMatchIndex = next)
    }

    fun prevMatch(): InChatSearchState {
        if (matchedMessageIds.isEmpty()) return this
        val prev = if (activeMatchIndex <= 0) matchedMessageIds.lastIndex else activeMatchIndex - 1
        return copy(activeMatchIndex = prev)
    }
}

@Immutable
data class E2eeCapabilityState(
    val checked: Boolean = false,
    val supported: Boolean = false,
    val available: Boolean = false,
    val serverBacked: Boolean = false,
    val localDeviceInitialized: Boolean = false,
    val status: String = "unchecked",
    val reason: String? = null,
)

enum class ReasoningEffortLevel(val wire: String, val labelZh: String, val labelEn: String) {
    OFF("off", "关闭", "Off"),
    LOW("low", "低", "Low"),
    MEDIUM("medium", "中", "Medium"),
    HIGH("high", "高", "High"),
    XHIGH("xhigh", "极高", "XHigh");

    companion object {
        fun fromWire(raw: String?): ReasoningEffortLevel =
            entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) } ?: MEDIUM
    }
}

@Immutable
data class LiveModelOption(
    val modelId: String,
    val providerId: String,
    val providerName: String,
    val protocol: String = "openai_compat",
    val region: String = "Global",
    val isLiveDiscovered: Boolean = false,
    val configured: Boolean = false,
)

@Immutable
data class CustomJsonThemeSummary(
    val id: String,
    val name: String,
    val appearance: String = "dark",
    val palette: Map<String, String> = emptyMap(),
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

@Immutable
data class ScheduledMessageItem(
    val id: String,
    val chatId: String,
    val text: String,
    val scheduledAtMs: Long = 0L,
    val status: String = "scheduled",
    val sendWhenOnline: Boolean = false,
)

@Immutable
data class InstantViewArticle(
    val url: String,
    val title: String,
    val siteName: String = "",
    val author: String = "",
    val summary: String = "",
    val blocks: List<String> = emptyList(),
    val fetchedAtMs: Long = System.currentTimeMillis(),
)

// ============================================================================
// V51 Paid Subscriptions & Multi-Rail Billing State (25fd2165)
// ============================================================================

@Immutable
data class BillingPlanItem(
    val id: String,
    val name: String,
    val description: String = "",
    val priceMonthlyCents: Long = 0L,
    val currency: String = "USD",
    val features: List<String> = emptyList(),
    val badge: String? = null,
)

@Immutable
data class BillingAllowanceWindow(
    val windowName: String, // "5h" | "weekly" | "monthly"
    val usedPpm: Long = 0L,
    val limitPpm: Long = 1_000_000L,
    val resetsAt: String = "",
) {
    val fraction: Float
        get() = if (limitPpm <= 0L) 0f else (usedPpm.toDouble() / limitPpm.toDouble()).toFloat().coerceIn(0f, 1f)
}

@Immutable
data class BillingBudgetItem(
    val id: String,
    val name: String,
    val workspaceId: String? = null,
    val monthlyLimitCents: Long = 0L,
    val spentCents: Long = 0L,
    val alertThresholdPct: Int = 80,
    val enabled: Boolean = true,
)

@Immutable
data class BillingApiKeyItem(
    val id: String,
    val name: String,
    val prefix: String = "fb_sk_",
    val scopes: List<String> = emptyList(),
    val createdAt: String = "",
    val expiresAt: String? = null,
    val revoked: Boolean = false,
)

@Immutable
data class BillingByokProviderItem(
    val slug: String,
    val displayName: String,
    val protocol: String = "openai_compat",
    val baseUrl: String = "",
    val models: List<String> = emptyList(),
    val enabled: Boolean = true,
)

@Immutable
data class BillingSubscriptionUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val activePlanId: String = "free",
    val subscriptionStatus: String = "inactive",
    val seats: Int = 1,
    val creditBalanceCents: Long = 0L,
    val currency: String = "USD",
    val extraUsageEnabled: Boolean = false,
    val extraUsageMonthlyCapCents: Long? = null,
    val autoRechargeEnabled: Boolean = false,
    val autoRechargeThresholdCents: Long = 0L,
    val autoRechargeAmountCents: Long = 0L,
    val plans: List<BillingPlanItem> = emptyList(),
    val allowanceWindows: List<BillingAllowanceWindow> = emptyList(),
    val budgets: List<BillingBudgetItem> = emptyList(),
    val apiKeys: List<BillingApiKeyItem> = emptyList(),
    val lastCreatedApiKeySecret: String? = null,
    val byokProviders: List<BillingByokProviderItem> = emptyList(),
    val lastCheckoutUrl: String? = null,
    val lastExportedCsv: String? = null,
    val lastExportedCsvFilename: String? = null,
    val lastMessage: String? = null,
    val lastSyncedAtMs: Long = 0L,
    val billingPortalUrl: String? = null,
    val goUsageLoading: Boolean = false,
    val goUsageError: String? = null,
    val goUsageWindows: List<BillingAllowanceWindow> = emptyList(),
    val goUsageSummary: String? = null,
)

// ============================================================================
// Bluesky / AT Protocol Fused Community State (v2.2.0-v2.7.0)
// ============================================================================

enum class CommunityThemeMode(val wire: String) {
    LIGHT("light"),
    DIM("dim"),
    DARK("dark");
}

@Immutable
data class CommunityContentHiderState(
    val hidden: Boolean = false,
    val noOverride: Boolean = false,
    val revealed: Boolean = false,
    val blur: Boolean = false,
    val severity: Int = 0,
    val reason: String = "",
    val labels: List<String> = emptyList(),
    val attribution: String = "",
)

@Immutable
data class CommunityPostItem(
    val id: String,
    val uri: String,
    val authorHandle: String,
    val authorDisplayName: String = "",
    val authorAvatarUrl: String? = null,
    val text: String = "",
    val createdAt: String = "",
    val likeCount: Int = 0,
    val repostCount: Int = 0,
    val replyCount: Int = 0,
    val liked: Boolean = false,
    val reposted: Boolean = false,
    val bookmarked: Boolean = false,
    val embedJson: String? = null,
    val embedTruncated: Boolean = false,
    val pwiRestricted: Boolean = false,
    val contentHider: CommunityContentHiderState = CommunityContentHiderState(),
    val facetsJson: String? = null,
    val pwiHidden: Boolean = false,
    val allowCopy: Boolean = true,
    val allowEmbed: Boolean = true,
    val allowTranslate: Boolean = true,
    val authorDid: String = "",
    val authorIsBot: Boolean = false,
    val botUserId: Long? = null,
    val botAttributionTag: String? = null,
)

@Immutable
data class CommunitySavedFeedItem(
    val id: String,
    val uri: String,
    val displayName: String,
    val description: String = "",
)

@Immutable
data class CommunityListItem(
    val id: String,
    val uri: String,
    val name: String,
    val purpose: String = "curatelist",
    val description: String = "",
    val memberCount: Int = 0,
    val creatorHandle: String = "",
)

@Immutable
data class CommunityNotificationItem(
    val id: String,
    val reason: String,
    val actorHandle: String,
    val actorDisplayName: String = "",
    val text: String = "",
    val createdAt: String = "",
    val isRead: Boolean = false,
    val subjectUri: String? = null,
)

@Immutable
data class CommunityProfileModel(
    val actor: String,
    val handle: String,
    val displayName: String = "",
    val description: String = "",
    val followersCount: Int = 0,
    val followsCount: Int = 0,
    val postsCount: Int = 0,
    val following: Boolean = false,
    val avatarUrl: String? = null,
    val did: String = "",
)

@Immutable
data class CommunityBotIdentity(
    val id: String,
    val handle: String,
    val displayName: String,
    val description: String = "",
    val chatBotId: Long? = null,
    val did: String = "",
    val avatarShape: String? = null,
    val avatarColor: String? = null,
)

@Immutable
data class CommunityUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val themeMode: CommunityThemeMode = CommunityThemeMode.DARK,
    val savedFeeds: List<CommunitySavedFeedItem> = emptyList(),
    val activeFeedUri: String? = null,
    val posts: List<CommunityPostItem> = emptyList(),
    val nextCursor: String? = null,
    val activeThreadPosts: List<CommunityPostItem> = emptyList(),
    val notifications: List<CommunityNotificationItem> = emptyList(),
    val searchQuery: String = "",
    val searchResults: List<CommunityPostItem> = emptyList(),
    val activeProfile: CommunityProfileModel? = null,
    val bookmarks: List<CommunityPostItem> = emptyList(),
    val bots: List<CommunityBotIdentity> = emptyList(),
    val lastSyncedAtMs: Long = 0L,
    val lists: List<CommunityListItem> = emptyList(),
    val profilePosts: List<CommunityPostItem> = emptyList(),
    val unreadNotificationCount: Int = 0,
    val translatedTextByUri: Map<String, String> = emptyMap(),
    val translatingUris: Set<String> = emptySet(),
    val activeTab: String = "discover",
    val liveEventCount: Int = 0,
    val lastLiveEventAtMs: Long = 0L,
)

// ============================================================================
// Apple Content Hub & Creations State (Books/Music/Games/AppStore/Creations)
// ============================================================================

@Immutable
data class CatalogItemModel(
    val id: String,
    val category: String, // books | music | games | appstore
    val title: String,
    val subtitle: String = "",
    val author: String = "",
    val coverUrl: String? = null,
    val rating: Double = 0.0,
    val progressPercent: Int = 0,
    val bookmarked: Boolean = false,
    val played: Boolean = false,
    val payloadJson: String = "{}",
)

@Immutable
data class CatalogLeaderboardEntry(
    val rank: Int,
    val displayName: String,
    val score: Long,
    val handle: String = "",
)

@Immutable
data class CreationItemModel(
    val id: String,
    val kind: String,
    val title: String,
    val summary: String = "",
    val status: String = "draft", // draft | pending_review | published | rejected
    val revision: Int = 1,
    val updatedAtMs: Long = 0L,
    val visibility: String = "private",
)

@Immutable
data class NowPlayingTrackState(
    val itemId: String = "",
    val title: String = "",
    val artist: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val audioUrl: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

@Immutable
data class ContentHubUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val activeCategory: String = "all",
    val searchQuery: String = "",
    val catalogItems: List<CatalogItemModel> = emptyList(),
    val creations: List<CreationItemModel> = emptyList(),
    val nowPlaying: NowPlayingTrackState? = null,
    val lastSyncedAtMs: Long = 0L,
    val leaderboardByItemId: Map<String, List<CatalogLeaderboardEntry>> = emptyMap(),
)

// ============================================================================
// Orca Priority-Folded "Needs You" Inbox State (F27)
// ============================================================================

@Immutable
data class OrcaInboxItem(
    val id: String,
    val kind: String, // "approval" | "mika_confirmation" | "mika_input" | "takeover" | "connector_reauth" | "task_attention" | "fyi"
    val title: String,
    val summary: String = "",
    val chatId: String? = null,
    val botHandle: String? = null,
    val priorityHigh: Boolean = false,
    val status: String = "pending",
    val createdAtMs: Long = System.currentTimeMillis(),
    val approvalId: String? = null,
    val mikaThreadId: String? = null,
    val mikaAskId: String? = null,
    val connectionId: String? = null,
    val cardId: String? = null,
    val taskId: String? = null,
)

@Immutable
data class OrcaInboxUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val needsYouItems: List<OrcaInboxItem> = emptyList(),
    val fyiItems: List<OrcaInboxItem> = emptyList(),
    val fyiCollapsed: Boolean = true,
    val lastSyncedAtMs: Long = 0L,
)

// ============================================================================
// Desktop v2.7.1 Flagship Parity State Contracts (R7, R9, R12, R13, R14)
// ============================================================================

@Immutable
data class FabushiWorkflowItem(
    val id: String,
    val name: String,
    val description: String = "",
    val schedule: String? = null,
    val timezone: String = "UTC",
    val executionMode: String = "workflow", // "workflow" | "script" | "agent"
    val enabled: Boolean = true,
    val paused: Boolean = false,
    val status: String = "active",
    val stepCount: Int = 0,
    val botId: Long? = null,
    val definitionJson: String = "{}",
    val lastRunStatus: String = "",
    val updatedAtMs: Long = 0L,
)

@Immutable
data class FabushiWorkflowStepTrace(
    val stepId: String,
    val name: String,
    val kind: String = "step",
    val status: String = "pending",
    val output: String = "",
    val error: String? = null,
    val durationMs: Long? = null,
)

@Immutable
data class FabushiWorkflowRunItem(
    val runId: String,
    val workflowId: String,
    val status: String = "running",
    val dryRun: Boolean = false,
    val checkpointPrompt: String? = null,
    val startedAtMs: Long = 0L,
    val finishedAtMs: Long? = null,
    val output: String = "",
    val error: String? = null,
    val steps: List<FabushiWorkflowStepTrace> = emptyList(),
) {
    val isWaitingCheckpoint: Boolean
        get() = status.equals("waiting_checkpoint", ignoreCase = true) ||
            status.equals("human_checkpoint", ignoreCase = true) ||
            status.equals("awaiting_approval", ignoreCase = true) ||
            (status.equals("paused", ignoreCase = true) && !checkpointPrompt.isNullOrBlank())
}

@Immutable
data class CronExecutionHistoryItem(
    val id: String,
    val jobId: String,
    val runId: String = "",
    val status: String = "completed",
    val startedAtMs: Long = 0L,
    val finishedAtMs: Long? = null,
    val output: String = "",
    val error: String? = null,
)

@Immutable
data class FabushiWorkflowsUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val workflows: List<FabushiWorkflowItem> = emptyList(),
    val selectedWorkflowId: String? = null,
    val runsByWorkflowId: Map<String, List<FabushiWorkflowRunItem>> = emptyMap(),
    val selectedRunDetail: FabushiWorkflowRunItem? = null,
    val cronHistoryByJobId: Map<String, List<CronExecutionHistoryItem>> = emptyMap(),
    val schedulePreviewExpression: String = "",
    val schedulePreviewTimezone: String = "UTC",
    val schedulePreviewRuns: List<String> = emptyList(),
    val lastValidationMessage: String? = null,
    val lastValidationValid: Boolean? = null,
    val lastSyncedAtMs: Long = 0L,
)

@Immutable
data class FappCatalogEntry(
    val appId: String,
    val name: String,
    val version: String,
    val description: String = "",
    val category: String = "general",
    val publisher: String = "Fabushi",
    val sha256: String? = null,
    val permissions: List<String> = emptyList(),
    val iconUrl: String? = null,
    val verified: Boolean = false,
    val installedVersion: String? = null,
)

@Immutable
data class FappInstalledRecord(
    val appId: String,
    val name: String,
    val version: String,
    val grantedPermissions: List<String> = emptyList(),
    val localPath: String? = null,
    val sha256: String? = null,
    val installedAtMs: Long = 0L,
    val lastSyncCursor: String? = null,
)

@Immutable
data class FappPermissionDiffPrompt(
    val appId: String,
    val appName: String,
    val targetVersion: String,
    val previousPermissions: List<String> = emptyList(),
    val requestedPermissions: List<String> = emptyList(),
    val addedPermissions: List<String> = emptyList(),
)

@Immutable
data class FabushiFappCatalogUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val catalogApps: List<FappCatalogEntry> = emptyList(),
    val installedApps: List<FappInstalledRecord> = emptyList(),
    val pendingPermissionDiff: FappPermissionDiffPrompt? = null,
    val syncingAppId: String? = null,
    val lastSyncStatus: String? = null,
    val lastSyncedAtMs: Long = 0L,
)

@Immutable
data class ExtensionSignInRequestItem(
    val requestId: String,
    val choices: List<Int> = emptyList(),
    val platform: String = "Chrome Extension",
    val browserLabel: String = "",
    val createdAt: String = "",
    val expiresAt: String = "",
)

@Immutable
data class ExtensionSignInUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val requests: List<ExtensionSignInRequestItem> = emptyList(),
    val snoozedUntil: String? = null,
    val lastMessage: String? = null,
)

@Immutable
data class IntegrationProviderItem(
    val id: String,
    val name: String,
    val description: String = "",
    val category: String = "provider",
    val authMethods: List<String> = emptyList(),
    val connected: Boolean = false,
    val status: String = "disconnected",
    val defaultBaseUrl: String? = null,
)

@Immutable
data class IntegrationCredentialItem(
    val id: String,
    val integrationId: String,
    val label: String = "",
    val authMethod: String = "key",
    val active: Boolean = false,
    val maskedHint: String = "",
    val createdAt: String = "",
)

@Immutable
data class IntegrationsUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val integrations: List<IntegrationProviderItem> = emptyList(),
    val credentials: List<IntegrationCredentialItem> = emptyList(),
    val lastSessionOpOutput: String? = null,
    val lastSessionShareUrl: String? = null,
    val lastSyncedAtMs: Long = 0L,
)

@Immutable
data class CommunityAlgoPrefsUi(
    val recencyWeight: Float = 0.5f,
    val engagementWeight: Float = 0.5f,
    val followingBoost: Float = 0.5f,
    val hideBots: Boolean = false,
    val hideReposts: Boolean = false,
    val preferredTopics: List<String> = emptyList(),
    val mutedKeywords: List<String> = emptyList(),
)

@Immutable
data class CommunityTrendingItem(
    val id: String,
    val topic: String,
    val displayName: String = topic,
    val postCount: Int = 0,
    val summary: String = "",
    val category: String = "",
    val postUri: String? = null,
)


package com.ombhrum.fabushi.telegram

import androidx.compose.runtime.Immutable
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
        fun fromWire(raw: String?): OpenBotBackdropScene =
            entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) } ?: NONE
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
)

/** OpenBot Mobile's 11 curated message color presets (`appearance-settings-screen.tsx`). */
val OPENBOT_CHAT_COLOR_PRESETS: List<OpenBotChatColorPreset> = listOf(
    OpenBotChatColorPreset("blue", "海蓝", "Blue", 0xFF126FD4L),
    OpenBotChatColorPreset("sky", "晴空", "Sky", 0xFF0EA5E9L),
    OpenBotChatColorPreset("cyan", "青碧", "Cyan", 0xFF0D9381L),
    OpenBotChatColorPreset("green", "翠绿", "Green", 0xFF0D9655L),
    OpenBotChatColorPreset("yellow", "琥珀", "Yellow", 0xFFC2730BL),
    OpenBotChatColorPreset("orange", "暖橙", "Orange", 0xFFD2550AL),
    OpenBotChatColorPreset("red", "朱红", "Red", 0xFFC82532L),
    OpenBotChatColorPreset("pink", "樱粉", "Pink", 0xFFDB2777L),
    OpenBotChatColorPreset("magenta", "玫红", "Magenta", 0xFFC82779L),
    OpenBotChatColorPreset("violet", "紫罗兰", "Violet", 0xFF7442D1L),
    OpenBotChatColorPreset("indigo", "靛青", "Indigo", 0xFF4F46E5L),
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
        totalDurationMsOverride?.let { if (it > 0L) return it }
        if (spans.isEmpty()) {
            return steps.sumOf { it.durationMs ?: 0L }
        }
        val minStart = spans.minOf { it.startMs }
        val maxEnd = spans.maxOf { it.endMs }
        return (maxEnd - minStart).coerceAtLeast(1L)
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
)

@Immutable
data class MultiBotFloorState(
    val chatId: String,
    val currentSpeaker: String? = null,
    val queuedCount: Int = 0,
    val loopHops: Int = 0,
    val lastHandoffFrom: String? = null,
    val lastHandoffTo: String? = null,
    val maxHops: Int = 6,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    val isActive: Boolean
        get() = !currentSpeaker.isNullOrBlank() || queuedCount > 0 || !lastHandoffTo.isNullOrBlank()
}

// ============================================================================
// Interactive ask_ui Card Model (OpenBot / Desktop OB-F15)
// ============================================================================

enum class AskUiBlockKind {
    CONFIRM,
    QUICK_REPLIES,
    CHOICE,
}

@Immutable
data class AskUiOption(
    val id: String,
    val label: String,
    val description: String = "",
    val isDestructive: Boolean = false,
)

@Immutable
data class AskUiBlockModel(
    val id: String,
    val kind: AskUiBlockKind,
    val title: String,
    val prompt: String = "",
    val options: List<AskUiOption> = emptyList(),
    val resolvedSelection: String? = null,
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
// In-Chat Mobile Browser Sheet & Post-Update What's New (v2.1.11 & v2.0.14)
// ============================================================================

@Immutable
data class InChatBrowserState(
    val visible: Boolean = false,
    val url: String = "",
    val title: String = "",
    val isLoading: Boolean = false,
)

fun isSafeInChatBrowserUrl(raw: String): Boolean {
    val trimmed = raw.trim().lowercase(Locale.ROOT)
    return trimmed.startsWith("https://") || trimmed.startsWith("http://")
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
    const val CURRENT_RELEASE_VERSION = "2.5.0"

    val HIGHLIGHTS_V250: List<WhatsNewHighlight> = listOf(
        WhatsNewHighlight(
            badge = "OpenBot Mobile",
            titleZh = "OpenBot 移动优先界面与平板分栏",
            titleEn = "OpenBot Mobile-First UI & Adaptive Split",
            bodyZh = "首页新增「等你处理」焦点分组、Workspace 侧滑快捷抽屉，平板/折叠屏 >= 700dp 自动切换双栏并支持 76dp 头像窄轨折叠。",
            bodyEn = "Attention-first 'Waiting for you' Home grouping, slide-over Workspace drawer, and adaptive 2-column split with 76dp rail on tablets/foldables (>= 700dp).",
        ),
        WhatsNewHighlight(
            badge = "Desktop v2.1.17",
            titleZh = "上下文占用环与一键压缩引擎",
            titleEn = "Context Utilization Ring & Compaction Engine",
            bodyZh = "聊天输入栏集成实时上下文进度环、80% 自动压缩刻度、7 维 Token 占比分布，以及「立即压缩」与「新对话」操作。",
            bodyEn = "Live 21dp context ring in bot chats with 80% auto-compact tick, 7-category breakdown, one-tap Compact Now with exponential progress, and New Chat.",
        ),
        WhatsNewHighlight(
            badge = "Desktop v2.1.9 & v2.1.18",
            titleZh = "任务清单、追踪瀑布流与后台任务栏",
            titleEn = "Task Checklists, Trace Waterfall & Background Tasks",
            bodyZh = "支持可折叠实时任务清单、思考过程与 Gantt 追踪瀑布流（1x–10x 回放）、Active Sleep 状态与 Antigravity 风格后台任务控制栏。",
            bodyEn = "Collapsible live task checklists, Thinking timeline + Gantt Trace Waterfall (1x–10x replay), Active Sleep labels, and Antigravity-style Background Tasks bar.",
        ),
        WhatsNewHighlight(
            badge = "Desktop v2.1.16",
            titleZh = "应用市场、用量报表与定时任务",
            titleEn = "Live Marketplace, Usage Report & Routines",
            bodyZh = "直连服务器实时应用市场（连接器/智能体/技能）、多日 Token/成本可视化报表、定时任务与 HITL 审批中心。",
            bodyEn = "Live server Marketplace (connectors, agents, skills, OAuth), interactive daily Usage & Credits charts, and Routines & Approvals hub.",
        ),
        WhatsNewHighlight(
            badge = "Appearance Studio",
            titleZh = "4 标签外观工作室与 6 套动态自然背景",
            titleEn = "4-Tab Appearance Studio & 6 Ambient Backdrops",
            bodyZh = "内置锦鲤池塘、深海水母、暮色霞光、静谧飞雪、林间流萤、海岸微风 6 套程序化像素背景、半透明气泡开关与实时预览。",
            bodyEn = "Real-time preview Studio with Pond, Jellyfish, Sunset, Snowfall, Fireflies, and Coast procedural backdrops plus see-through bubble toggle.",
        ),
    )
}

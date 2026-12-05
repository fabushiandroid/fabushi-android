package com.ombhrum.fabushi.telegram

import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// ============================================================================
// Desktop v2.1.17 & OpenBot Mobile Context Utilization & Compaction Engine
// Mirrors `crates/gpui_telegram_desktop/src/views/openbot/context_usage.rs`
// and `nightly-labs/openbot/apps/mobile/src/features/chat/model/context-usage.ts`.
// ============================================================================

enum class ContextMeterLevel {
    QUIET,
    NORMAL,
    WARNING,
    DANGER,
}

enum class ContextCompactionStatus(val wire: String) {
    RUNNING("running"),
    COMPLETED("completed"),
    FAILED("failed"),
}

enum class ContextCompactionReason(val wire: String) {
    MANUAL("manual"),
    AUTO_THRESHOLD("auto_threshold"),
}

enum class ContextCategory(
    val wire: String,
    val labelZh: String,
    val labelEn: String,
    val colorLightArgb: Long,
    val colorDarkArgb: Long,
) {
    SYSTEM_PROMPT("systemPrompt", "系统提示词", "System prompt", 0xFF1F6FD1L, 0xFF74B9FFL),
    MEMORY_FILES("memoryFiles", "记忆与上下文文件", "Memory files", 0xFF7442D1L, 0xFFD6ADF2L),
    TOOLS("tools", "工具定义", "Tools", 0xFF1C7F92L, 0xFF6BC7D9L),
    SKILLS("skills", "已启用技能", "Skills", 0xFF1E6F3BL, 0xFF31CF76L),
    TOOL_RESULTS("toolResults", "工具返回结果", "Tool results", 0xFFB55A1FL, 0xFFF0A06AL),
    MESSAGES("messages", "对话消息", "Messages", 0xFF3A3A3CL, 0xFFDCDCDCL),
    OTHER("other", "其他开销", "Other", 0xFF8E8E93L, 0xFF6A6A6AL),
}

@Immutable
data class ContextCategorySlice(
    val category: ContextCategory,
    val tokens: Long,
)

@Immutable
data class ContextCompactionMarkerModel(
    val compactionId: String,
    val status: ContextCompactionStatus,
    val beforeTokens: Long? = null,
    val afterTokens: Long? = null,
    val reason: ContextCompactionReason? = null,
) {
    fun summaryText(isZh: Boolean): String {
        val base = ContextUsageEngine.compactionStatusLabel(status, reason, isZh)
        return if (beforeTokens != null && afterTokens != null) {
            val b = ContextUsageEngine.formatCompactTokens(beforeTokens, isZh)
            val a = ContextUsageEngine.formatCompactTokens(afterTokens, isZh)
            if (isZh) "$base · $b → $a 个 token" else "$base · $b → $a tokens"
        } else {
            base
        }
    }
}

@Immutable
data class ContextUsageState(
    val chatId: String,
    val model: String = "",
    val usedTokens: Long = 0L,
    val windowTokens: Long = 128_000L,
    val autoCompactAt: Float? = 0.80f,
    val nativeManaged: Boolean = false,
    val estimated: Boolean = true,
    val compacting: Boolean = false,
    val compactionId: String? = null,
    val compactionStartedAtMs: Long? = null,
    val compactionFinishedAtMs: Long? = null,
    val compactionExpectedMs: Long = ContextUsageEngine.DEFAULT_COMPACTION_EXPECTED_MS,
    val compactionStatus: ContextCompactionStatus? = null,
    val compactionReason: ContextCompactionReason? = null,
    val lastCompactionBeforeTokens: Long? = null,
    val lastCompactionAfterTokens: Long? = null,
    val categories: List<ContextCategorySlice> = emptyList(),
    val autoCompactPaused: Boolean = false,
    val autoCompactPauseReason: String? = null,
    val manualError: String? = null,
) {
    val usedShare: Float
        get() = if (windowTokens <= 0L) 0f
        else (usedTokens.toDouble() / windowTokens.toDouble()).coerceIn(0.0, 1.0).toFloat()

    val usedPercentRounded: Int
        get() = (usedShare.toDouble() * 100.0).roundToInt().coerceIn(0, 100)

    val freeTokens: Long
        get() = (windowTokens - usedTokens).coerceAtLeast(0L)

    /** OpenBot's exact 4-tier `meterLevel(usage)` rule (`context_usage.rs::meter_level`). */
    val meterLevel: ContextMeterLevel
        get() {
            val share = usedShare
            if ((!nativeManaged && autoCompactAt == null && share >= 0.90f) ||
                (autoCompactPaused && share >= 0.90f)
            ) {
                return ContextMeterLevel.DANGER
            }
            val warnAt = (autoCompactAt ?: 0.90f) - 0.10f
            if (share >= warnAt) return ContextMeterLevel.WARNING
            return if (share < 0.50f) ContextMeterLevel.QUIET else ContextMeterLevel.NORMAL
        }

    val canCompactNow: Boolean
        get() = !compacting && autoCompactAt != null && usedTokens > 0L
}

object ContextUsageEngine {
    const val DEFAULT_COMPACTION_EXPECTED_MS: Long = 30_000L
    const val COMPACTION_DONE_HOLD_MS: Long = 2_000L
    const val COMPACTION_SLOW_FACTOR: Long = 2L

    /**
     * Exact port of Desktop `v2.1.17` `format_compact_tokens`:
     * - `zh`: `31_000 -> "3.1万"`, `475_000 -> "47.5万"`, `200_000 -> "20万"`, `8_420 -> "8,420"`
     * - `en`: `31_000 -> "31K"`, `475_000 -> "475K"`, `1_048_576 -> "1M"`, `850 -> "850"`
     */
    fun formatCompactTokens(tokens: Long, isZh: Boolean): String {
        val t = tokens.coerceAtLeast(0L)
        fun formatOneDecimal(value: Double, suffix: String): String {
            val roundedTenths = (value * 10.0).roundToLong()
            val whole = roundedTenths / 10L
            val frac = roundedTenths % 10L
            return if (frac == 0L) "$whole$suffix" else "$whole.$frac$suffix"
        }

        fun formatGrouped(n: Long): String {
            val s = n.toString()
            val sb = StringBuilder(s.length + s.length / 3)
            for (i in s.indices) {
                if (i > 0 && (s.length - i) % 3 == 0) sb.append(',')
                sb.append(s[i])
            }
            return sb.toString()
        }

        return if (isZh) {
            when {
                t >= 100_000_000L -> formatOneDecimal(t / 100_000_000.0, "亿")
                t >= 10_000L -> formatOneDecimal(t / 10_000.0, "万")
                else -> formatGrouped(t)
            }
        } else {
            when {
                t >= 1_000_000_000L -> formatOneDecimal(t / 1_000_000_000.0, "B")
                t >= 1_000_000L -> formatOneDecimal(t / 1_000_000.0, "M")
                t >= 1_000L -> formatOneDecimal(t / 1_000.0, "K")
                else -> formatGrouped(t)
            }
        }
    }

    /**
     * OpenBot's exponential compaction progress curve:
     * `0.95 * (1 - exp(-2.5 * elapsed / expected))`.
     */
    fun estimatedCompactionFraction(elapsedMs: Long, expectedMs: Long = DEFAULT_COMPACTION_EXPECTED_MS): Double {
        val expMs = expectedMs.coerceAtLeast(1_000L).toDouble()
        val elapsed = elapsedMs.coerceAtLeast(0L).toDouble()
        return (0.95 * (1.0 - exp(-2.5 * elapsed / expMs))).coerceIn(0.0, 0.95)
    }

    /**
     * Right-hand compaction indicator (`42%`, `100%`, or `1:05` once elapsed > 2 * expected).
     */
    fun formatCompactionProgress(
        elapsedMs: Long,
        expectedMs: Long = DEFAULT_COMPACTION_EXPECTED_MS,
        completed: Boolean = false,
    ): String {
        if (completed) return "100%"
        val expMs = expectedMs.coerceAtLeast(1_000L)
        if (elapsedMs > expMs * COMPACTION_SLOW_FACTOR) {
            val totalSecs = (elapsedMs / 1_000L).coerceAtLeast(0L)
            return "${totalSecs / 60L}:${(totalSecs % 60L).toString().padStart(2, '0')}"
        }
        val pct = (estimatedCompactionFraction(elapsedMs, expMs) * 100.0).roundToInt().coerceIn(1, 95)
        return "$pct%"
    }

    fun compactionStatusLabel(
        status: ContextCompactionStatus,
        reason: ContextCompactionReason?,
        isZh: Boolean,
    ): String = when (status) {
        ContextCompactionStatus.RUNNING -> if (reason == ContextCompactionReason.AUTO_THRESHOLD) {
            if (isZh) "正在自动压缩上下文…" else "Auto-compacting context…"
        } else {
            if (isZh) "正在压缩上下文…" else "Compacting context…"
        }
        ContextCompactionStatus.COMPLETED -> if (isZh) "上下文已压缩" else "Context compacted"
        ContextCompactionStatus.FAILED -> if (isZh) "上下文压缩失败" else "Context compaction failed"
    }

    /** Infers authoritative model context window size from preferred model name. */
    fun resolveModelContextWindow(modelName: String?): Long {
        val m = modelName?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when {
            m.contains("gemini") -> 1_000_000L
            m.contains("claude") -> 200_000L
            m.contains("gpt-5") || m.contains("o3") || m.contains("o4") -> 400_000L
            m.contains("gpt-4.1") -> 1_000_000L
            m.contains("grok") -> 256_000L
            m.contains("qwen") || m.contains("kimi") -> 256_000L
            m.contains("deepseek") -> 128_000L
            else -> 128_000L
        }
    }

    /** Estimates tokens accurately for mixed CJK + Latin text (~1.4 chars/token CJK, ~4 chars/token ASCII). */
    fun estimateTextTokens(text: String): Long {
        if (text.isEmpty()) return 0L
        var cjk = 0
        var other = 0
        for (ch in text) {
            if (ch.code in 0x4E00..0x9FFF || ch.code in 0x3000..0x30FF || ch.code in 0xAC00..0xD7AF) {
                cjk++
            } else {
                other++
            }
        }
        return ((cjk / 1.4) + (other / 4.0)).roundToLong().coerceAtLeast(1L)
    }

    /**
     * Derives truthful, deterministic 7-category context occupancy for a bot conversation
     * from actual messages, bot metadata, connected MCP tools, and any previous compaction snapshot.
     */
    fun computeForBotChat(
        chat: TelegramChatItem,
        messages: List<TelegramMessageItem>,
        bot: FabushiBotItem?,
        connectedToolsCount: Int = 0,
        existing: ContextUsageState? = null,
    ): ContextUsageState {
        val model = bot?.preferredModel?.ifBlank { "default" } ?: existing?.model.orEmpty()
        val window = resolveModelContextWindow(model)

        // Only count messages after the last completed compaction marker if one exists
        val lastCompactionIdx = messages.indexOfLast { it.contentType == "context_compaction" }
        val activeMessages = if (lastCompactionIdx >= 0) {
            messages.subList((lastCompactionIdx + 1).coerceAtMost(messages.size), messages.size)
        } else {
            messages
        }

        val systemPromptTokens = (480L + estimateTextTokens(bot?.description.orEmpty()) + estimateTextTokens(chat.peerBio.orEmpty()))
        val memoryTokens = ((bot?.memoryEntriesCount ?: 0).coerceAtLeast(0) * 140L)
        val skillsTokens = ((bot?.skillsCount ?: 0).coerceAtLeast(0) * 260L)
        val toolsTokens = (connectedToolsCount.coerceAtLeast(0) * 180L) + if (bot != null) 420L else 0L

        var messageTokens = 0L
        var toolResultTokens = 0L
        for (msg in activeMessages) {
            if (msg.contentType == "service" || msg.contentType == "context_compaction") continue
            val t = estimateTextTokens(msg.text) + 12L
            if (msg.mikaStepLogs.isNotEmpty()) {
                toolResultTokens += msg.mikaStepLogs.sumOf { estimateTextTokens(it) + 16L }
            }
            if (msg.mediaSizeBytes > 0) {
                toolResultTokens += 320L
            }
            messageTokens += t
        }
        // Carry over retained summary tokens after a compaction
        val summaryCarryTokens = if (lastCompactionIdx >= 0) {
            existing?.lastCompactionAfterTokens?.let { (it - systemPromptTokens - toolsTokens).coerceAtLeast(350L) } ?: 650L
        } else 0L
        messageTokens += summaryCarryTokens

        val otherTokens = if (activeMessages.isNotEmpty()) 120L else 0L

        val rawSlices = listOf(
            ContextCategorySlice(ContextCategory.SYSTEM_PROMPT, systemPromptTokens),
            ContextCategorySlice(ContextCategory.MEMORY_FILES, memoryTokens),
            ContextCategorySlice(ContextCategory.TOOLS, toolsTokens),
            ContextCategorySlice(ContextCategory.SKILLS, skillsTokens),
            ContextCategorySlice(ContextCategory.TOOL_RESULTS, toolResultTokens),
            ContextCategorySlice(ContextCategory.MESSAGES, messageTokens),
            ContextCategorySlice(ContextCategory.OTHER, otherTokens),
        ).filter { it.tokens > 0L }

        val preserveServerReported = existing != null &&
            !existing.estimated &&
            existing.usedTokens >= 0L &&
            (lastCompactionIdx >= 0 && activeMessages.none { it.contentType != "service" && it.contentType != "context_compaction" })

        val totalUsed = if (preserveServerReported) {
            existing!!.usedTokens.coerceAtMost(window)
        } else {
            rawSlices.sumOf { it.tokens }.coerceAtMost(window)
        }

        return (existing ?: ContextUsageState(chatId = chat.id)).copy(
            chatId = chat.id,
            model = model,
            usedTokens = totalUsed,
            windowTokens = window,
            estimated = !preserveServerReported,
            categories = rawSlices,
        )
    }
}

package com.ombhrum.fabushi.telegram

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject

// ============================================================================
// 1. Strict Private-vs-Public Catalog Isolation (`F26`, `R17`, `AC-14`)
// ============================================================================

private val ALLOWED_PUBLIC_CATALOG_STATUSES = setOf(
    "published",
    "active",
    "live",
    "approved",
)

private val ALLOWED_PUBLIC_VISIBILITIES = setOf(
    "public",
)

/**
 * Enforces strict private-vs-public isolation for Apple Content Hub using an explicit public
 * allowlist (`published`/`active`/`live`/`approved` + `public`): any non-allowlisted, blank, or
 * malformed status/visibility is strictly rejected from the public catalog!
 */
fun isPublicCatalogEntry(status: String?, visibility: String?): Boolean {
    if (status != null) {
        val normStatus = status.trim().lowercase(Locale.ROOT)
        if (normStatus !in ALLOWED_PUBLIC_CATALOG_STATUSES) return false
    }
    if (visibility != null) {
        val normVis = visibility.trim().lowercase(Locale.ROOT)
        if (normVis !in ALLOWED_PUBLIC_VISIBILITIES) return false
    }
    return true
}

internal fun isPublicCatalogJsonObject(obj: JSONObject): Boolean {
    val status: String? = if (obj.has("status") && !obj.isNull("status")) {
        (obj.opt("status") as? String) ?: return false
    } else {
        null
    }
    val vis: String? = if (obj.has("visibility") && !obj.isNull("visibility")) {
        (obj.opt("visibility") as? String) ?: return false
    } else {
        null
    }
    return isPublicCatalogEntry(status, vis)
}

fun filterPublicCatalogItems(items: List<CatalogItemModel>): List<CatalogItemModel> =
    items.filter { item ->
        val raw = item.payloadJson.trim()
        if (raw.isEmpty()) return@filter false
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return@filter false
        isPublicCatalogJsonObject(obj)
    }

@Immutable
data class CatalogMusicTrackMeta(
    val itemId: String,
    val title: String,
    val artist: String,
    val audioUrl: String?,
    val durationMs: Long,
)

/**
 * Pure-JVM music metadata extractor: extracts strictly validated `http(s)` audio stream URLs and
 * authentic duration metadata from `item.payloadJson`, defaulting strictly to `0L` (zero fabricated
 * constants).
 */
fun parseCatalogMusicTrack(item: CatalogItemModel): CatalogMusicTrackMeta {
    val root = runCatching { JSONObject(item.payloadJson) }.getOrNull()
    val sources = listOfNotNull(
        root,
        root?.optJSONObject("payload"),
        root?.optJSONObject("audio"),
        root?.optJSONObject("media"),
    )
    val urlKeys = listOf(
        "audioUrl", "audio_url",
        "streamUrl", "stream_url",
        "mediaUrl", "media_url",
        "previewUrl", "preview_url",
        "trackUrl", "track_url",
    )
    var resolvedUrl: String? = null
    outerUrl@ for (src in sources) {
        for (k in urlKeys) {
            if (!src.has(k) || src.isNull(k)) continue
            val candidate = (src.opt(k) as? String)?.trim().orEmpty()
            if (candidate.isNotEmpty() && isSafeInChatBrowserUrl(candidate)) {
                resolvedUrl = candidate
                break@outerUrl
            }
        }
    }

    val msKeys = listOf("durationMs", "duration_ms")
    val secKeys = listOf("durationSec", "duration_sec", "durationSeconds", "duration_seconds", "duration")
    var resolvedDurationMs = 0L
    outerDur@ for (src in sources) {
        for (k in msKeys) {
            if (!src.has(k) || src.isNull(k)) continue
            val parsed = when (val raw = src.opt(k)) {
                is Number -> raw.toLong()
                is String -> raw.trim().toLongOrNull()
                else -> null
            }
            if (parsed != null && parsed > 0L) {
                resolvedDurationMs = parsed
                break@outerDur
            }
        }
        for (k in secKeys) {
            if (!src.has(k) || src.isNull(k)) continue
            val parsedSec = when (val raw = src.opt(k)) {
                is Number -> raw.toDouble()
                is String -> raw.trim().toDoubleOrNull()
                else -> null
            }
            if (parsedSec != null && parsedSec.isFinite() && parsedSec > 0.0) {
                resolvedDurationMs = (parsedSec * 1000.0).toLong().coerceAtLeast(0L)
                break@outerDur
            }
        }
    }

    return CatalogMusicTrackMeta(
        itemId = item.id,
        title = item.title,
        artist = item.author.ifBlank { item.subtitle },
        audioUrl = resolvedUrl,
        durationMs = resolvedDurationMs,
    )
}

// ============================================================================
// 2. Book Reader WCAG-Verified Themes (`Light` / `Sepia` / `Dark`)
// ============================================================================

enum class BookReaderTheme(val labelZh: String, val labelEn: String) {
    LIGHT("日间", "Light"),
    SEPIA("护眼纸", "Sepia"),
    DARK("夜间", "Dark"),
}

@Immutable
data class BookReaderColors(
    val theme: BookReaderTheme,
    val background: Color,
    val surface: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val onAccent: Color,
)

fun resolveBookReaderTheme(theme: BookReaderTheme): BookReaderColors = when (theme) {
    BookReaderTheme.LIGHT -> {
        val accent = Color(0xFF005BB5)
        BookReaderColors(
            theme = theme,
            background = Color(0xFFFFFFFF),
            surface = Color(0xFFF3F5F8),
            textPrimary = Color(0xFF14181F),
            textSecondary = Color(0xFF475569),
            accent = accent,
            onAccent = wcagOnAccentTextColor(accent),
        )
    }
    BookReaderTheme.SEPIA -> {
        val accent = Color(0xFF7C3F00)
        BookReaderColors(
            theme = theme,
            background = Color(0xFFFBF3E4),
            surface = Color(0xFFF3E6CE),
            textPrimary = Color(0xFF2B2118),
            textSecondary = Color(0xFF5C4735),
            accent = accent,
            onAccent = wcagOnAccentTextColor(accent),
        )
    }
    BookReaderTheme.DARK -> {
        val accent = Color(0xFF5CB0FF)
        BookReaderColors(
            theme = theme,
            background = Color(0xFF101318),
            surface = Color(0xFF1B2029),
            textPrimary = Color(0xFFF1F5F9),
            textSecondary = Color(0xFFA6B4C4),
            accent = accent,
            onAccent = wcagOnAccentTextColor(accent),
        )
    }
}

// ============================================================================
// 3. Mobile 44-Day Routine Calendar & Cron >= 3m Guard (`F24`, `R18`, `E15`)
// ============================================================================

const val ROUTINE_CALENDAR_DAYS: Int = 44
const val ROUTINE_UPCOMING_LIMIT: Int = 6
const val ROUTINE_MIN_INTERVAL_MINUTES: Int = 3

@Immutable
data class RoutineCalendarDayCell(
    val date: LocalDate,
    val dayOfMonth: Int,
    val dayOfWeekShort: String,
    val scheduledRoutineCount: Int,
    val routineIds: List<String>,
)

@Immutable
data class UpcomingRoutineRunItem(
    val routineId: String,
    val routineName: String,
    val schedule: String,
    val nextRunEpochMs: Long,
    val formattedLocalTime: String,
)

private val EVERY_DURATION_REGEX = Regex("""^@every\s+(\d+)\s*(s|sec|secs|m|min|mins|h|hr|hrs|d|day|days)$""", RegexOption.IGNORE_CASE)

/**
 * Validates cron or `@every` routine schedules against the Desktop/OpenBot minimum 3-minute interval
 * guard (`ROUTINE_MIN_INTERVAL_MINUTES = 3`). Returns `Result.success(minIntervalMinutes)` on valid
 * schedules (`>= 3m`) and `Result.failure(...)` for invalid syntax or `< 3m` intervals.
 */
fun validateRoutineCronInterval(expr: String): Result<Int> {
    val clean = expr.trim()
    if (clean.isEmpty()) {
        return Result.failure(IllegalArgumentException("Cron schedule cannot be empty"))
    }
    val lower = clean.lowercase(Locale.ROOT)
    when (lower) {
        "@hourly" -> return Result.success(60)
        "@daily", "@midnight" -> return Result.success(1440)
        "@weekly" -> return Result.success(10_080)
        "@monthly" -> return Result.success(43_200)
        "@yearly", "@annually" -> return Result.success(525_600)
    }
    val everyMatch = EVERY_DURATION_REGEX.matchEntire(clean)
    if (everyMatch != null) {
        val n = everyMatch.groupValues[1].toLongOrNull()
            ?: return Result.failure(IllegalArgumentException("Routine interval out of range (got $clean)"))
        if (n <= 0L) {
            return Result.failure(
                IllegalArgumentException("Routine interval must be at least $ROUTINE_MIN_INTERVAL_MINUTES minutes (got $clean)"),
            )
        }
        val unit = everyMatch.groupValues[2].lowercase(Locale.ROOT)
        val minutesLong = when {
            unit.startsWith("s") -> n / 60L
            unit.startsWith("m") -> n
            unit.startsWith("h") -> if (n > Long.MAX_VALUE / 60L) Long.MAX_VALUE else n * 60L
            unit.startsWith("d") -> if (n > Long.MAX_VALUE / 1440L) Long.MAX_VALUE else n * 1440L
            else -> 0L
        }
        return if (minutesLong < ROUTINE_MIN_INTERVAL_MINUTES.toLong()) {
            Result.failure(
                IllegalArgumentException("Routine interval must be at least $ROUTINE_MIN_INTERVAL_MINUTES minutes (got $clean)"),
            )
        } else {
            Result.success(minutesLong.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        }
    }

    val fields = clean.split(Regex("\\s+"))
    if (fields.size != 5) {
        return Result.failure(IllegalArgumentException("Expected 5-field cron expression (min hour dom month dow)"))
    }

    val minutesSet = parseCronFieldValues(fields[0], 0, 59)
        ?: return Result.failure(IllegalArgumentException("Invalid minute field: ${fields[0]}"))
    val hoursSet = parseCronFieldValues(fields[1], 0, 23)
        ?: return Result.failure(IllegalArgumentException("Invalid hour field: ${fields[1]}"))
    parseCronFieldValues(fields[2], 1, 31)
        ?: return Result.failure(IllegalArgumentException("Invalid day-of-month field: ${fields[2]}"))
    parseCronFieldValues(fields[3], 1, 12)
        ?: return Result.failure(IllegalArgumentException("Invalid month field: ${fields[3]}"))
    parseCronFieldValues(fields[4], 0, 7)
        ?: return Result.failure(IllegalArgumentException("Invalid day-of-week field: ${fields[4]}"))

    if (minutesSet.isEmpty() || hoursSet.isEmpty()) {
        return Result.failure(IllegalArgumentException("Cron schedule never triggers"))
    }

    // Compute exact minimum gap in minutes across a 24-hour cycle (with wrap-around)
    val sortedDayMinutes = ArrayList<Int>(hoursSet.size * minutesSet.size)
    for (h in hoursSet.sorted()) {
        for (m in minutesSet.sorted()) {
            sortedDayMinutes += h * 60 + m
        }
    }
    val minGap = if (sortedDayMinutes.size == 1) {
        1440
    } else {
        var best = Int.MAX_VALUE
        for (i in 1 until sortedDayMinutes.size) {
            val diff = sortedDayMinutes[i] - sortedDayMinutes[i - 1]
            if (diff < best) best = diff
        }
        val wrapGap = (1440 - sortedDayMinutes.last()) + sortedDayMinutes.first()
        if (wrapGap < best) best = wrapGap
        best
    }

    if (minGap < ROUTINE_MIN_INTERVAL_MINUTES) {
        return Result.failure(
            IllegalArgumentException("Routine interval ($minGap min) is below minimum $ROUTINE_MIN_INTERVAL_MINUTES minutes"),
        )
    }
    return Result.success(minGap)
}

private fun parseCronFieldValues(field: String, min: Int, max: Int): Set<Int>? {
    val clean = field.trim()
    if (clean.isEmpty()) return null
    val result = linkedSetOf<Int>()
    for (part in clean.split(',')) {
        val token = part.trim()
        if (token.isEmpty()) return null
        val stepSplit = token.split('/')
        if (stepSplit.size > 2) return null
        val step = if (stepSplit.size == 2) {
            stepSplit[1].trim().toLongOrNull()?.takeIf { it > 0L } ?: return null
        } else 1L
        val rangePart = stepSplit[0].trim()
        val (start, end) = when {
            rangePart == "*" -> min to max
            rangePart.contains('-') -> {
                val bounds = rangePart.split('-')
                if (bounds.size != 2) return null
                val a = bounds[0].trim().toIntOrNull() ?: return null
                val b = bounds[1].trim().toIntOrNull() ?: return null
                if (a < min || b > max || a > b) return null
                a to b
            }
            else -> {
                val v = rangePart.toIntOrNull() ?: return null
                if (v < min || v > max) return null
                if (stepSplit.size == 2) v to max else v to v
            }
        }
        val endLong = end.toLong()
        var cur = start.toLong()
        while (cur <= endLong) {
            result += cur.toInt()
            if (step > endLong - cur) break
            cur += step
        }
    }
    return result
}

private fun cronMatchesDate(schedule: String, date: LocalDate): Boolean {
    val clean = schedule.trim().lowercase(Locale.ROOT)
    if (clean == "@hourly" || clean == "@daily" || clean == "@midnight") return true
    if (EVERY_DURATION_REGEX.matches(clean)) return validateRoutineCronInterval(clean).isSuccess
    if (clean == "@weekly") return date.dayOfWeek.value == 7
    if (clean == "@monthly") return date.dayOfMonth == 1
    if (clean == "@yearly" || clean == "@annually") return date.monthValue == 1 && date.dayOfMonth == 1
    val fields = clean.split(Regex("\\s+"))
    if (fields.size != 5) return false
    val domSet = parseCronFieldValues(fields[2], 1, 31) ?: return false
    val monSet = parseCronFieldValues(fields[3], 1, 12) ?: return false
    val dowRaw = parseCronFieldValues(fields[4], 0, 7) ?: return false
    val dowSet = dowRaw.map { if (it == 7) 0 else it }.toSet() // 0=Sunday..6=Saturday
    val javaDowAsCron = date.dayOfWeek.value % 7 // Monday=1..Saturday=6, Sunday=0
    return date.monthValue in monSet && date.dayOfMonth in domSet && javaDowAsCron in dowSet
}

/**
 * DST-safe 44-day calendar projection built with `java.time.LocalDate`.
 */
fun buildRoutineCalendarDays(
    startDate: LocalDate,
    routines: List<RoutineCronItem>,
    days: Int = ROUTINE_CALENDAR_DAYS,
): List<RoutineCalendarDayCell> {
    val safeDays = days.coerceIn(1, 90)
    val enabled = routines.filter { it.enabled }
    val dowLabels = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    return List(safeDays) { offset ->
        val date = startDate.plusDays(offset.toLong())
        val matchingIds = enabled.filter { cronMatchesDate(it.schedule, date) }.map { it.id }
        RoutineCalendarDayCell(
            date = date,
            dayOfMonth = date.dayOfMonth,
            dayOfWeekShort = dowLabels[(date.dayOfWeek.value - 1).coerceIn(0, 6)],
            scheduledRoutineCount = matchingIds.size,
            routineIds = matchingIds,
        )
    }
}

private fun nextRunEpochForRoutine(schedule: String, nowMs: Long, zoneId: ZoneId): Long? {
    val clean = schedule.trim()
    val lower = clean.lowercase(Locale.ROOT)
    val nowZdt = Instant.ofEpochMilli(nowMs).atZone(zoneId).withSecond(0).withNano(0).plusMinutes(1)
    val everyMatch = EVERY_DURATION_REGEX.matchEntire(clean)
    if (everyMatch != null) {
        val intervalMin = validateRoutineCronInterval(clean).getOrNull() ?: return null
        return runCatching { nowZdt.plusMinutes(intervalMin.toLong()).toInstant().toEpochMilli() }.getOrNull()
    }
    val effectiveExpr = when (lower) {
        "@hourly" -> "0 * * * *"
        "@daily", "@midnight" -> "0 0 * * *"
        "@weekly" -> "0 0 * * 0"
        "@monthly" -> "0 0 1 * *"
        "@yearly", "@annually" -> "0 0 1 1 *"
        else -> clean
    }
    val fields = effectiveExpr.split(Regex("\\s+"))
    if (fields.size != 5) return null
    val mins = parseCronFieldValues(fields[0], 0, 59)?.sorted() ?: return null
    val hours = parseCronFieldValues(fields[1], 0, 23)?.sorted() ?: return null
    val doms = parseCronFieldValues(fields[2], 1, 31) ?: return null
    val mons = parseCronFieldValues(fields[3], 1, 12) ?: return null
    val dows = parseCronFieldValues(fields[4], 0, 7)?.map { if (it == 7) 0 else it }?.toSet() ?: return null

    var cursorDate = nowZdt.toLocalDate()
    val limitDate = cursorDate.plusDays(366L)
    while (!cursorDate.isAfter(limitDate)) {
        val cronDow = cursorDate.dayOfWeek.value % 7
        if (cursorDate.monthValue in mons && cursorDate.dayOfMonth in doms && cronDow in dows) {
            for (h in hours) {
                for (m in mins) {
                    val candidate = runCatching {
                        ZonedDateTime.of(cursorDate.year, cursorDate.monthValue, cursorDate.dayOfMonth, h, m, 0, 0, zoneId)
                    }.getOrNull() ?: continue
                    if (!candidate.isBefore(nowZdt)) {
                        return candidate.toInstant().toEpochMilli()
                    }
                }
            }
        }
        cursorDate = cursorDate.plusDays(1)
    }
    return null
}

fun computeUpcomingRoutineRuns(
    routines: List<RoutineCronItem>,
    nowMs: Long = System.currentTimeMillis(),
    limit: Int = ROUTINE_UPCOMING_LIMIT,
    zoneId: ZoneId = ZoneId.systemDefault(),
): List<UpcomingRoutineRunItem> {
    val safeLimit = limit.coerceAtLeast(0)
    if (safeLimit == 0) return emptyList()
    val fmt = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US).withZone(zoneId)
    return routines
        .filter { it.enabled }
        .mapNotNull { r ->
            val nextMs = nextRunEpochForRoutine(r.schedule, nowMs, zoneId) ?: return@mapNotNull null
            UpcomingRoutineRunItem(
                routineId = r.id,
                routineName = r.name,
                schedule = r.schedule,
                nextRunEpochMs = nextMs,
                formattedLocalTime = fmt.format(Instant.ofEpochMilli(nextMs)),
            )
        }
        .sortedBy { it.nextRunEpochMs }
        .take(safeLimit)
}

// ============================================================================
// 4. Orca 24-Template Curated Bot Gallery & Priority-Folded Inbox (`F27`)
// ============================================================================

@Immutable
data class OrcaBotTemplate(
    val id: String,
    val nameEn: String,
    val nameZh: String,
    val handleHint: String,
    val categoryEn: String,
    val categoryZh: String,
    val descriptionEn: String,
    val descriptionZh: String,
    val avatarShape: String, // exact PlushShape.wireId
    val avatarColor: String, // exact AVATAR_COLOR_CHOICES id
    val avatarExpression: String, // exact PlushExpression.wireId
    val starterPromptEn: String,
    val starterPromptZh: String,
)

/**
 * Exact 24 curated Orca Bot Templates spanning 6 categories (`Productivity`, `Engineering`,
 * `Research`, `Writing`, `Operations`, `Personal`) with Flower & Fruit plush identities.
 */
val ORCA_BOT_TEMPLATES_24: List<OrcaBotTemplate> = listOf(
    // Productivity (4)
    OrcaBotTemplate("tpl_daily_brief", "Daily Briefing", "晨间简报官", "daily_brief_bot", "Productivity", "效率", "Summarizes unread threads, meetings, and priorities each morning.", "每日汇总未读消息、待办与关键优先事项。", "cercle", "yellow", "heureux", "Prepare my daily priority brief.", "帮我整理今天的重点事项简报。"),
    OrcaBotTemplate("tpl_inbox_triage", "Inbox Triage", "消息分诊助手", "inbox_triage_bot", "Productivity", "效率", "Sorts action items, urgent requests, and FYI updates.", "自动梳理紧急事项与待回复清单。", "squircle", "sky", "attentif", "Triage my open tasks by urgency.", "按紧急程度帮我分拣待处理事项。"),
    OrcaBotTemplate("tpl_meeting_notes", "Meeting Scribe", "会议纪要官", "meeting_scribe_bot", "Productivity", "效率", "Turns raw transcripts into structured decisions and owners.", "将会议记录提炼为决议、行动项与负责人。", "nuage", "blue", "attentif", "Structure these meeting notes into action items.", "把这份会议内容整理为行动项与结论。"),
    OrcaBotTemplate("tpl_habit_coach", "Focus Coach", "专注节律教练", "focus_coach_bot", "Productivity", "效率", "Runs deep-work sprints and tracks weekly momentum.", "协助规划深度工作番茄钟与每周复盘。", "galet", "lime", "excite", "Plan a 90-minute deep work sprint for me.", "为我规划一个 90 分钟的深度工作时段。"),
    // Engineering (4)
    OrcaBotTemplate("tpl_code_reviewer", "PR Reviewer", "代码审查官", "pr_reviewer_bot", "Engineering", "工程", "Audits diffs for correctness, races, security, and tests.", "审查变更中的并发竞态、安全隐患与测试覆盖。", "hexagone", "indigo", "mefiant", "Review this diff for bugs and edge cases.", "帮我审查这段代码变更的边界与风险。"),
    OrcaBotTemplate("tpl_rust_architect", "Rust Systems", "Rust 架构师", "rust_systems_bot", "Engineering", "工程", "Designs safe zero-copy Rust modules and FFI boundaries.", "设计零 unsafe 的 Rust 核心模块与 JNI 协议边界。", "losange", "orange", "fier", "Design a lock-free Rust state machine.", "帮我设计一个无锁 Rust 状态机方案。"),
    OrcaBotTemplate("tpl_android_craft", "Compose Craft", "Compose 设计师", "compose_craft_bot", "Engineering", "工程", "Builds adaptive Jetpack Compose layouts and WCAG themes.", "打造自适应 Jetpack Compose 界面与高对比度主题。", "pentagone", "cyan", "curieux", "Audit this Compose layout for tablet & accessibility.", "帮我优化这个 Compose 界面的平板适配与无障碍体验。"),
    OrcaBotTemplate("tpl_incident_sre", "Incident SRE", "应急排障 SRE", "incident_sre_bot", "Engineering", "工程", "Triages stack traces, logs, and root-cause timelines.", "快速定位线上异常堆栈、日志与根因时间线。", "carre", "red", "colere", "Analyze this crash trace and propose a safe fix.", "分析这份崩溃日志并给出最小风险修复方案。"),
    // Research (4)
    OrcaBotTemplate("tpl_paper_digest", "Paper Digest", "论文精读员", "paper_digest_bot", "Research", "研究", "Extracts methodology, proofs, and limitations from papers.", "提炼论文方法论、实验对比与局限性。", "meduse", "violet", "curieux", "Summarize the core contributions of this paper.", "精读这篇论文并总结核心贡献与局限。"),
    OrcaBotTemplate("tpl_market_intel", "Market Scout", "行业情报员", "market_scout_bot", "Research", "研究", "Tracks competitive launches, pricing, and product shifts.", "追踪行业竞品发布、定价策略与产品趋势。", "capsule", "green", "attentif", "Compare top 3 competitors in this segment.", "对比该领域前三名竞品的核心差异。"),
    OrcaBotTemplate("tpl_sql_analyst", "Data Analyst", "数据分析师", "data_analyst_bot", "Research", "研究", "Writes clean SQL, sanity-checks metrics, and explains cohorts.", "撰写 SQL 查询、校验口径并解读留存趋势。", "triangle", "blue", "neutre", "Inspect these metrics for anomalies.", "帮我排查这组业务指标的波动原因。"),
    OrcaBotTemplate("tpl_fact_checker", "Source Verifier", "事实核查员", "fact_checker_bot", "Research", "研究", "Cross-checks claims against primary sources and citations.", "交叉核验信息来源与一手数据引用。", "fantome", "sand", "mefiant", "Verify these claims and flag unsupported assumptions.", "核查以下论点并标出缺乏证据之处。"),
    // Writing (4)
    OrcaBotTemplate("tpl_spec_author", "Spec Writer", "规格说明书官", "spec_writer_bot", "Writing", "写作", "Drafts crisp RFCs, acceptance criteria, and edge-case tables.", "起草清晰的技术规格、验收标准与边界清单。", "cercle", "navy", "attentif", "Draft a spec with acceptance criteria for this feature.", "为这个需求撰写包含验收标准的规格文档。"),
    OrcaBotTemplate("tpl_release_notes", "Release Editor", "版本发布编辑", "release_editor_bot", "Writing", "写作", "Turns commits into user-friendly bilingual changelogs.", "将代码提交整理为双语版本更新日志。", "squircle", "pink", "heureux", "Write bilingual EN/ZH release notes from these highlights.", "根据这些亮点撰写中英文版本更新说明。"),
    OrcaBotTemplate("tpl_bilingual_trans", "Nuance Translator", "双语润色官", "nuance_trans_bot", "Writing", "写作", "Translates EN↔ZH preserving technical precision and tone.", "精准互译中英文并保留技术术语与自然语气。", "losange", "magenta", "curieux", "Polish and translate this paragraph naturally.", "帮我润色并地道翻译这段文字。"),
    OrcaBotTemplate("tpl_community_voice", "Community Host", "社区运营官", "community_host_bot", "Writing", "写作", "Drafts engaging Bluesky threads and answers member questions.", "撰写高质量 Bluesky 讨论串并回复社区提问。", "poulpe", "sky", "excite", "Draft a concise 3-post thread announcing our launch.", "起草一组 3 条精炼的社区发布动态。"),
    // Operations (4)
    OrcaBotTemplate("tpl_connector_ops", "Connector Watch", "连接器管家", "connector_ops_bot", "Operations", "运维", "Monitors MCP connectors, OAuth expiry, and health probes.", "监控 MCP 连接器健康状态与 OAuth 续期提醒。", "hexagone", "cyan", "attentif", "Check connector health and flag expired auth.", "检查连接器健康度并列出需重新授权的项目。"),
    OrcaBotTemplate("tpl_finops_guard", "FinOps Guard", "账单与预算官", "finops_guard_bot", "Operations", "运维", "Watches AI token spend, Go rings, and workspace budgets.", "监控 Token 消耗、Go 周期额度与团队预算预警。", "capsule", "orange", "fier", "Review this week's token spend and suggest savings.", "分析本周模型账单并给出成本优化建议。"),
    OrcaBotTemplate("tpl_qa_challenger", "QA Challenger", "边界质检官", "qa_challenger_bot", "Operations", "运维", "Designs adversarial boundary tests and failure scenarios.", "设计极端边界用例与容错故障演练场景。", "carre", "wine", "colere", "Generate top 10 adversarial edge cases for this flow.", "为这个流程设计 10 个高危边界测试用例。"),
    OrcaBotTemplate("tpl_mika_automator", "Mika Phone Pilot", "Mika 手机领航员", "mika_pilot_bot", "Operations", "运维", "Plans safe on-device Android workflows with confirmation gates.", "编排带人工确认护栏的 Android 本机操控流程。", "meduse", "violet", "excite", "Plan a safe on-device Android workflow step-by-step.", "分步规划一个安全可控的手机自动化任务。"),
    // Personal (4)
    OrcaBotTemplate("tpl_dharma_companion", "Zen Companion", "禅修伴行者", "zen_companion_bot", "Personal", "生活", "Guides mindful breathing, sutra reading, and daily reflection.", "陪伴静心呼吸、经藏共读与每日省思。", "nuage", "sand", "somnolent", "Guide a calm 5-minute mindfulness reflection.", "带我进行一次 5 分钟的静心正念练习。"),
    OrcaBotTemplate("tpl_book_tutor", "Reading Tutor", "共读书童", "reading_tutor_bot", "Personal", "生活", "Discusses chapters, builds reading notes, and quizzes recall.", "围绕书籍章节展开讨论并生成读书笔记。", "pentagone", "brown", "heureux", "Help me reflect on the chapter I just finished.", "帮我梳理刚读完这一章的核心启发。"),
    OrcaBotTemplate("tpl_travel_planner", "Trip Curator", "行程策划师", "trip_curator_bot", "Personal", "生活", "Builds realistic day-by-day itineraries with transit buffers.", "规划节奏舒适、交通衔接合理的每日旅行路线。", "galet", "green", "hilare", "Create a relaxed 3-day itinerary with local food spots.", "规划一份轻松且含地道美食的 3 天行程。"),
    OrcaBotTemplate("tpl_lang_partner", "Language Partner", "口语陪练伙伴", "lang_partner_bot", "Personal", "生活", "Practices everyday conversation with gentle inline corrections.", "进行真实情景对话并提供温和的表达纠错。", "triangle", "pink", "timide", "Let's practice a 5-minute real-world conversation.", "我们来做 5 分钟的真实场景口语对话练习。"),
)

@Immutable
data class OrcaInboxDisplayPartition(
    val visibleNeedsYou: List<OrcaInboxItem>,
    val visibleFyi: List<OrcaInboxItem>,
    val hiddenFyiCount: Int,
)

private val URGENT_ORCA_INBOX_KINDS: Set<String> = setOf(
    "approval",
    "mika_confirmation",
    "mika_input",
    "connector_reauth",
    "takeover",
    "task_attention",
)

private fun OrcaInboxItem.isUrgentNeedsYou(): Boolean =
    priorityHigh || kind.trim().lowercase(Locale.ROOT) in URGENT_ORCA_INBOX_KINDS

/**
 * Pure-JVM Orca priority-folding partition (`F27`, `AC-15`):
 * Pending HITL approvals, Mika confirmations/inputs, waiting tasks, connector reauth, and browser
 * takeovers are **ALWAYS pinned visible at top** (defensively promoted even if misfiled in `fyiItems`)
 * and NEVER collapsed even when `fyiCollapsed == true`!
 */
fun partitionOrcaInboxDisplay(state: OrcaInboxUiState): OrcaInboxDisplayPartition {
    val promotedFromFyi = state.fyiItems.filter { it.isUrgentNeedsYou() }
    val safeFyi = state.fyiItems.filterNot { it.isUrgentNeedsYou() }
    val allNeedsYou = (state.needsYouItems + promotedFromFyi).distinctBy { it.id }
    return OrcaInboxDisplayPartition(
        visibleNeedsYou = allNeedsYou,
        visibleFyi = if (state.fyiCollapsed) emptyList() else safeFyi,
        hiddenFyiCount = if (state.fyiCollapsed) safeFyi.size else 0,
    )
}

// ============================================================================
// 5. Apple Content Hub Screen (Books / Music / Games / AppStore / Creations)
// ============================================================================

private enum class ContentHubTab(val wire: String, val labelZh: String, val labelEn: String) {
    BOOKS("books", "图书", "Books"),
    MUSIC("music", "音乐", "Music"),
    GAMES("games", "游戏", "Games"),
    APPSTORE("appstore", "应用商店", "App Store"),
    CREATIONS("creations", "我的创作", "My Creations"),
}

internal fun resolveInitialContentHubTabWire(activeCategory: String): String =
    ContentHubTab.entries.firstOrNull { it.wire.equals(activeCategory.trim(), ignoreCase = true) }?.wire
        ?: ContentHubTab.BOOKS.wire

@Composable
fun ContentHubScreen(
    state: TelegramUiState,
    palette: TelegramPalette,
    isZh: Boolean,
    onBack: () -> Unit,
    onLoadCatalog: (category: String, query: String?) -> Unit,
    onUpdateCatalogItemState: (itemId: String, progressPercent: Int?, bookmarked: Boolean?, played: Boolean?) -> Unit,
    onLoadLeaderboard: (itemId: String) -> Unit,
    onSubmitReview: (itemId: String, rating: Int, title: String?, comment: String) -> Unit,
    onSetNowPlayingTrack: (NowPlayingTrackState?) -> Unit,
    onRefreshCreations: () -> Unit,
    onCreateCreation: (kind: String, title: String, summary: String, payload: JSONObject) -> Unit,
    onUpdateCreation: (creationId: String, title: String?, summary: String?) -> Unit,
    onSubmitCreationReview: (creationId: String) -> Unit,
    onUnpublishCreation: (creationId: String) -> Unit,
    onOpenGlobalDharma: () -> Unit,
    onOpenMiniAppPluginId: (String) -> Unit = {},
    onPlayOrToggleMusicTrack: (CatalogItemModel) -> Unit = {},
    onRefreshFappCatalog: () -> Unit = {},
    onInstallFapp: (appId: String, version: String) -> Unit = { _, _ -> },
    onConfirmFappPermissionDiff: (appId: String, approved: Boolean) -> Unit = { _, _ -> },
    onUninstallFapp: (appId: String) -> Unit = {},
    onSyncFapp: (appId: String) -> Unit = {},
) {
    val hub = state.contentHubState
    var activeTab by remember {
        mutableStateOf(
            ContentHubTab.entries.firstOrNull { it.wire.equals(hub.activeCategory.trim(), ignoreCase = true) }
                ?: ContentHubTab.BOOKS,
        )
    }
    LaunchedEffect(hub.activeCategory) {
        val synced = ContentHubTab.entries.firstOrNull { it.wire.equals(hub.activeCategory.trim(), ignoreCase = true) }
        if (synced != null && activeTab != ContentHubTab.CREATIONS && activeTab != synced) {
            activeTab = synced
        }
    }
    var searchDraft by remember { mutableStateOf(hub.searchQuery) }
    var readingBook by remember { mutableStateOf<CatalogItemModel?>(null) }
    var leaderboardGame by remember { mutableStateOf<CatalogItemModel?>(null) }
    var reviewingItem by remember { mutableStateOf<CatalogItemModel?>(null) }
    var showCreateCreationDialog by remember { mutableStateOf(false) }
    var editingCreation by remember { mutableStateOf<CreationItemModel?>(null) }

    BackHandler {
        when {
            readingBook != null -> readingBook = null
            leaderboardGame != null -> leaderboardGame = null
            else -> onBack()
        }
    }

    // Embedded Native Book Reader
    readingBook?.let { book ->
        val liveBook = hub.catalogItems.firstOrNull { it.id == book.id } ?: book
        NativeBookReaderView(
            book = liveBook,
            isZh = isZh,
            onUpdateProgress = { pct, bookmarked ->
                onUpdateCatalogItemState(liveBook.id, pct, bookmarked, null)
            },
            onClose = { readingBook = null },
        )
        return
    }

    val publicCatalog = remember(hub.catalogItems) { filterPublicCatalogItems(hub.catalogItems) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.sheetBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("content-hub-screen"),
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack) {
                TelegramIcon(TelegramGlyph.BACK, tint = palette.primaryText, size = 20.dp)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isZh) "内容与创作中心" else "Content Hub",
                    color = palette.primaryText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (isZh) "图书 · 音乐 · 游戏 · 应用 · 我的创作" else "Books · Music · Games · Apps · Creations",
                    color = palette.groupedSecondaryText,
                    fontSize = 11.sp,
                )
            }
            IconButton(
                onClick = {
                    if (activeTab == ContentHubTab.CREATIONS) onRefreshCreations()
                    else onLoadCatalog(activeTab.wire, searchDraft.ifBlank { null })
                },
            ) {
                TelegramIcon(TelegramGlyph.RETRY_REFRESH, tint = palette.primaryAccent, size = 20.dp)
            }
        }

        // 5-Tab Switcher
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ContentHubTab.entries.forEach { tab ->
                val selected = activeTab == tab
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (selected) palette.primaryAccent else palette.groupedRowBg,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable {
                            activeTab = tab
                            if (tab == ContentHubTab.CREATIONS) {
                                onRefreshCreations()
                            } else {
                                onLoadCatalog(tab.wire, searchDraft.ifBlank { null })
                            }
                        }
                        .testTag("content-hub-tab-${tab.wire}"),
                ) {
                    Text(
                        text = if (isZh) tab.labelZh else tab.labelEn,
                        color = if (selected) wcagOnAccentTextColor(palette.primaryAccent) else palette.primaryText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        if (hub.loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.primaryAccent)
        }
        HorizontalDivider(color = palette.groupedBorder, thickness = 0.6.dp)

        if (activeTab != ContentHubTab.CREATIONS) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = searchDraft,
                    onValueChange = { searchDraft = it },
                    placeholder = { Text(if (isZh) "搜索公开目录…" else "Search public catalog…") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { onLoadCatalog(activeTab.wire, searchDraft.trim().ifBlank { null }) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.primaryAccent,
                        contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                    ),
                ) {
                    Text(if (isZh) "搜索" else "Go", fontSize = 12.sp)
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!hub.error.isNullOrBlank()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.warningSoftBg,
                        border = BorderStroke(0.6.dp, palette.warningColor.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("content-hub-error-banner"),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = hub.error,
                                color = palette.warningTextColor,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    if (activeTab == ContentHubTab.CREATIONS) onRefreshCreations()
                                    else onLoadCatalog(activeTab.wire, searchDraft.trim().ifBlank { null })
                                },
                            ) {
                                Text(if (isZh) "重试" else "Retry", color = palette.warningTextColor, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            if (activeTab == ContentHubTab.APPSTORE) {
                // Featured Global Dandelion MiniApp card (preserves WebMCP AND-GD-01..05)
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = palette.groupedRowBg,
                        border = BorderStroke(1.dp, palette.goldMerit.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .clickable(onClick = onOpenGlobalDharma)
                            .testTag("content-hub-global-dandelion-card"),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(palette.goldMerit.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                TelegramIcon(TelegramGlyph.DHARMA_WHEEL, tint = palette.goldMerit, size = 24.dp)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isZh) "全球法布施 · 光明坛城" else "Global Dandelion MiniApp",
                                    color = palette.primaryText,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                )
                                Text(
                                    text = if (isZh) "WebMCP 认证小程序 · 3D 地球供养与摩尼转经轮" else "Verified WebMCP MiniApp · 3D Globe, Prayer Wheel & Sutras",
                                    color = palette.groupedSecondaryText,
                                    fontSize = 12.sp,
                                )
                            }
                            Button(
                                onClick = onOpenGlobalDharma,
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.primaryAccent,
                                    contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                                ),
                            ) {
                                Text(if (isZh) "打开" else "Open", fontSize = 12.sp)
                            }
                        }
                    }
                }

                // R7: Offline Installable `.fapp` MiniApp Catalog, Installed & Sync Section
                item {
                    FappCatalogAndInstalledSection(
                        fappState = state.fappCatalogState,
                        palette = palette,
                        isZh = isZh,
                        onRefresh = onRefreshFappCatalog,
                        onInstall = onInstallFapp,
                        onConfirmPermissionDiff = onConfirmFappPermissionDiff,
                        onUninstall = onUninstallFapp,
                        onSync = onSyncFapp,
                    )
                }
            }

            if (activeTab == ContentHubTab.CREATIONS) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isZh) "我的私密草稿与发布审核 (${hub.creations.size})" else "My Creations & Review Queue (${hub.creations.size})",
                                color = palette.primaryText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                            )
                            Text(
                                text = if (isZh) "草稿默认仅自己可见，通过审核后才会出现在公开目录。" else "Drafts stay private and never appear in the public catalog until approved.",
                                color = palette.groupedSecondaryText,
                                fontSize = 11.sp,
                            )
                        }
                        Button(
                            onClick = { showCreateCreationDialog = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.primaryAccent,
                                contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                            ),
                        ) {
                            Text(if (isZh) "+ 新建" else "+ New", fontSize = 12.sp)
                        }
                    }
                }
                if (hub.creations.isEmpty()) {
                    item {
                        Text(
                            text = if (isZh) "还没有创作作品，点击 + 新建创建私密草稿。" else "No creations yet. Tap + New to start a private draft.",
                            color = palette.groupedSecondaryText,
                            fontSize = 13.sp,
                        )
                    }
                } else {
                    items(hub.creations, key = { "cr-${it.id}" }) { cr ->
                        val statusColor = when (cr.status.lowercase(Locale.ROOT)) {
                            "published" -> palette.statusGreenText
                            "pending_review" -> palette.warningTextColor
                            "rejected" -> palette.destructiveRed
                            else -> palette.groupedSecondaryText
                        }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.groupedRowBg,
                            border = BorderStroke(0.6.dp, palette.groupedBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(text = cr.title, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = statusColor.copy(alpha = 0.14f),
                                    ) {
                                        Text(
                                            text = "${cr.status} · ${cr.visibility}",
                                            color = statusColor,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                                if (cr.summary.isNotBlank()) {
                                    Text(text = cr.summary, color = palette.groupedSecondaryText, fontSize = 12.sp)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { editingCreation = cr }) {
                                        Text(if (isZh) "编辑" else "Edit", fontSize = 12.sp)
                                    }
                                    if (cr.status.equals("draft", ignoreCase = true) || cr.status.equals("rejected", ignoreCase = true)) {
                                        Button(
                                            onClick = { onSubmitCreationReview(cr.id) },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = palette.primaryAccent,
                                                contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                                            ),
                                        ) {
                                            Text(if (isZh) "提交审核" else "Submit for Review", fontSize = 12.sp)
                                        }
                                    } else if (cr.status.equals("published", ignoreCase = true)) {
                                        TextButton(onClick = { onUnpublishCreation(cr.id) }) {
                                            Text(if (isZh) "下架" else "Unpublish", color = palette.destructiveRed, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                val filtered = publicCatalog.filter {
                    activeTab.wire == "all" || it.category.equals(activeTab.wire, ignoreCase = true)
                }
                if (filtered.isEmpty() && !hub.loading) {
                    item {
                        Text(
                            text = if (isZh) "该分类下暂无公开内容" else "No public catalog items in this category yet",
                            color = palette.groupedSecondaryText,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                } else {
                    items(filtered, key = { "cat-${it.id}" }) { item ->
                        val isPlayingThis = hub.nowPlaying?.itemId == item.id && hub.nowPlaying.isPlaying
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.groupedRowBg,
                            border = BorderStroke(0.6.dp, palette.groupedBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(text = item.title, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                        val meta = listOfNotNull(
                                            item.author.takeIf { it.isNotBlank() },
                                            item.subtitle.takeIf { it.isNotBlank() },
                                            item.rating.takeIf { it > 0.0 }?.let { "★ ${"%.1f".format(it)}" },
                                        ).joinToString(" · ")
                                        if (meta.isNotBlank()) {
                                            Text(text = meta, color = palette.groupedSecondaryText, fontSize = 12.sp, maxLines = 2)
                                        }
                                    }
                                    IconButton(
                                        onClick = { onUpdateCatalogItemState(item.id, null, !item.bookmarked, null) },
                                    ) {
                                        TelegramIcon(
                                            glyph = TelegramGlyph.BOOKMARK_SAVED,
                                            tint = if (item.bookmarked) palette.primaryAccent else palette.groupedSecondaryText,
                                            size = 18.dp,
                                        )
                                    }
                                }
                                if (item.progressPercent > 0) {
                                    LinearProgressIndicator(
                                        progress = { item.progressPercent / 100f },
                                        modifier = Modifier.fillMaxWidth(),
                                        color = palette.primaryAccent,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    when (activeTab) {
                                        ContentHubTab.BOOKS -> {
                                            Button(
                                                onClick = { readingBook = item },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = palette.primaryAccent,
                                                    contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                                                ),
                                            ) {
                                                Text(
                                                    text = if (item.progressPercent > 0) {
                                                        if (isZh) "继续阅读 (${item.progressPercent}%)" else "Resume (${item.progressPercent}%)"
                                                    } else {
                                                        if (isZh) "开始阅读" else "Read"
                                                    },
                                                    fontSize = 12.sp,
                                                )
                                            }
                                        }
                                        ContentHubTab.MUSIC -> {
                                            val musicMeta = remember(item.id, item.payloadJson, item.title, item.author, item.subtitle) {
                                                parseCatalogMusicTrack(item)
                                            }
                                            val isLoadingThis = hub.nowPlaying?.itemId == item.id && hub.nowPlaying.loading
                                            Button(
                                                onClick = { onPlayOrToggleMusicTrack(item) },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = if (musicMeta.audioUrl != null || isPlayingThis || isLoadingThis) {
                                                        palette.primaryAccent
                                                    } else {
                                                        palette.groupedBorder
                                                    },
                                                    contentColor = if (musicMeta.audioUrl != null || isPlayingThis || isLoadingThis) {
                                                        wcagOnAccentTextColor(palette.primaryAccent)
                                                    } else {
                                                        palette.primaryText
                                                    },
                                                ),
                                            ) {
                                                val label = when {
                                                    isLoadingThis -> if (isZh) "缓冲中…" else "Buffering…"
                                                    isPlayingThis -> if (isZh) "暂停" else "Pause"
                                                    musicMeta.audioUrl == null -> if (isZh) "无音频流" else "No Audio"
                                                    else -> if (isZh) "播放" else "Play"
                                                }
                                                Text(text = label, fontSize = 12.sp)
                                            }
                                        }
                                        ContentHubTab.GAMES -> {
                                            Button(
                                                onClick = {
                                                    leaderboardGame = item
                                                    onLoadLeaderboard(item.id)
                                                },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = palette.primaryAccent,
                                                    contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                                                ),
                                            ) {
                                                Text(if (isZh) "排行榜" else "Leaderboard", fontSize = 12.sp)
                                            }
                                            OutlinedButton(onClick = { reviewingItem = item }) {
                                                Text(if (isZh) "评分" else "Review", fontSize = 12.sp)
                                            }
                                        }
                                        ContentHubTab.APPSTORE -> {
                                            Button(
                                                onClick = { onOpenMiniAppPluginId(item.id) },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = palette.primaryAccent,
                                                    contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                                                ),
                                            ) {
                                                Text(if (isZh) "启动" else "Launch", fontSize = 12.sp)
                                            }
                                            OutlinedButton(onClick = { reviewingItem = item }) {
                                                Text(if (isZh) "评价" else "Rate", fontSize = 12.sp)
                                            }
                                        }
                                        ContentHubTab.CREATIONS -> Unit
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Games Leaderboard Modal
    leaderboardGame?.let { game ->
        val entries = hub.leaderboardByItemId[game.id].orEmpty()
        AlertDialog(
            onDismissRequest = { leaderboardGame = null },
            containerColor = palette.modalBg,
            title = { Text("${game.title} · ${if (isZh) "排行榜" else "Leaderboard"}", color = palette.primaryText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (entries.isEmpty()) {
                        Text(if (isZh) "暂无排行数据" else "No leaderboard entries yet", color = palette.secondaryText, fontSize = 13.sp)
                    } else {
                        entries.take(10).forEach { e ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("#${e.rank} ${e.displayName}", color = palette.primaryText, fontSize = 13.sp)
                                Text("${e.score}", color = palette.primaryAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { leaderboardGame = null }) { Text(if (isZh) "关闭" else "Close") }
            },
        )
    }

    // 1..5 Star Review Dialog
    reviewingItem?.let { item ->
        var rating by remember(item.id) { mutableIntStateOf(5) }
        var comment by remember(item.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { reviewingItem = null },
            containerColor = palette.modalBg,
            title = { Text(if (isZh) "评价 ${item.title}" else "Review ${item.title}", color = palette.primaryText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (1..5).forEach { star ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (star <= rating) palette.primaryAccent else palette.inputBg,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { rating = star },
                            ) {
                                Text(
                                    text = "$star★",
                                    color = if (star <= rating) wcagOnAccentTextColor(palette.primaryAccent) else palette.primaryText,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = comment,
                        onValueChange = { comment = it },
                        label = { Text(if (isZh) "简短评价（可选）" else "Comment (optional)") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSubmitReview(item.id, rating, null, comment.trim())
                        reviewingItem = null
                    },
                ) { Text(if (isZh) "提交" else "Submit") }
            },
            dismissButton = {
                TextButton(onClick = { reviewingItem = null }) { Text(if (isZh) "取消" else "Cancel") }
            },
        )
    }

    // Create Private Draft Dialog
    if (showCreateCreationDialog) {
        var kind by remember { mutableStateOf("book") }
        var title by remember { mutableStateOf("") }
        var summary by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateCreationDialog = false },
            containerColor = palette.modalBg,
            title = { Text(if (isZh) "新建私密创作草稿" else "New Private Creation Draft", color = palette.primaryText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("book", "music", "game", "app").forEach { k ->
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (kind == k) palette.primaryAccent else palette.inputBg,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { kind = k },
                            ) {
                                Text(
                                    text = k,
                                    color = if (kind == k) wcagOnAccentTextColor(palette.primaryAccent) else palette.primaryText,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(if (isZh) "标题" else "Title") }, singleLine = true)
                    OutlinedTextField(value = summary, onValueChange = { summary = it }, label = { Text(if (isZh) "简介" else "Summary") }, minLines = 2)
                }
            },
            confirmButton = {
                Button(
                    enabled = title.isNotBlank(),
                    onClick = {
                        onCreateCreation(kind, title.trim(), summary.trim(), JSONObject().put("visibility", "private"))
                        showCreateCreationDialog = false
                    },
                ) { Text(if (isZh) "保存私密草稿" else "Save Draft") }
            },
            dismissButton = { TextButton(onClick = { showCreateCreationDialog = false }) { Text(if (isZh) "取消" else "Cancel") } },
        )
    }

    // Edit Creation Dialog (`creations.update`)
    editingCreation?.let { cr ->
        var title by remember(cr.id) { mutableStateOf(cr.title) }
        var summary by remember(cr.id) { mutableStateOf(cr.summary) }
        AlertDialog(
            onDismissRequest = { editingCreation = null },
            containerColor = palette.modalBg,
            title = { Text(if (isZh) "编辑作品草稿" else "Edit Creation", color = palette.primaryText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(if (isZh) "标题" else "Title") }, singleLine = true)
                    OutlinedTextField(value = summary, onValueChange = { summary = it }, label = { Text(if (isZh) "简介" else "Summary") }, minLines = 2)
                }
            },
            confirmButton = {
                Button(
                    enabled = title.isNotBlank(),
                    onClick = {
                        onUpdateCreation(cr.id, title.trim(), summary.trim())
                        editingCreation = null
                    },
                ) { Text(if (isZh) "保存更新" else "Update") }
            },
            dismissButton = { TextButton(onClick = { editingCreation = null }) { Text(if (isZh) "取消" else "Cancel") } },
        )
    }
}

@Composable
private fun NativeBookReaderView(
    book: CatalogItemModel,
    isZh: Boolean,
    onUpdateProgress: (progressPercent: Int, bookmarked: Boolean) -> Unit,
    onClose: () -> Unit,
) {
    var readerTheme by remember { mutableStateOf(BookReaderTheme.SEPIA) }
    var fontSizeSp by remember { mutableIntStateOf(17) }
    var progressPct by remember(book.id, book.progressPercent) { mutableIntStateOf(book.progressPercent.coerceIn(0, 100)) }
    var bookmarked by remember(book.id, book.bookmarked) { mutableStateOf(book.bookmarked) }
    val colors = remember(readerTheme) { resolveBookReaderTheme(readerTheme) }

    val readerBody = remember(book.payloadJson, book.subtitle, book.title) {
        val obj = runCatching { JSONObject(book.payloadJson) }.getOrNull()
        obj?.optNullableString("content")
            ?: obj?.optNullableString("body")
            ?: obj?.optNullableString("description")
            ?: book.subtitle.ifBlank { book.title }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("native-book-reader"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(onClick = onClose) {
                TelegramIcon(TelegramGlyph.BACK, tint = colors.textPrimary, size = 20.dp)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(book.title, color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (book.author.isNotBlank()) {
                    Text(book.author, color = colors.textSecondary, fontSize = 11.sp, maxLines = 1)
                }
            }
            IconButton(
                onClick = {
                    bookmarked = !bookmarked
                    onUpdateProgress(progressPct, bookmarked)
                },
            ) {
                TelegramIcon(
                    TelegramGlyph.BOOKMARK_SAVED,
                    tint = if (bookmarked) colors.accent else colors.textSecondary,
                    size = 18.dp,
                )
            }
        }

        // Theme & Font Size Controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BookReaderTheme.entries.forEach { t ->
                    val sel = readerTheme == t
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (sel) colors.accent else colors.background,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { readerTheme = t },
                    ) {
                        Text(
                            text = if (isZh) t.labelZh else t.labelEn,
                            color = if (sel) colors.onAccent else colors.textPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { fontSizeSp = (fontSizeSp - 2).coerceAtLeast(14) }) {
                    Text("A-", color = colors.textPrimary, fontWeight = FontWeight.Bold)
                }
                Text("${fontSizeSp}sp", color = colors.textSecondary, fontSize = 11.sp)
                TextButton(onClick = { fontSizeSp = (fontSizeSp + 2).coerceAtMost(26) }) {
                    Text("A+", color = colors.textPrimary, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Reading Viewport
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = readerBody,
                color = colors.textPrimary,
                fontSize = fontSizeSp.sp,
                lineHeight = (fontSizeSp + 10).sp,
            )
        }

        // Progress Bar & Persist Controls
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(if (isZh) "阅读进度" else "Reading Progress", color = colors.textSecondary, fontSize = 11.sp)
                Text("$progressPct%", color = colors.accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            Slider(
                value = progressPct.toFloat(),
                onValueChange = { progressPct = it.toInt().coerceIn(0, 100) },
                onValueChangeFinished = { onUpdateProgress(progressPct, bookmarked) },
                valueRange = 0f..100f,
            )
        }
    }
}

// ============================================================================
// 6. Persistent Mini Now-Playing Bar & Unified Background Tasks Bar (Shell-Docked)
// ============================================================================

@Composable
fun ContentHubNowPlayingBar(
    track: NowPlayingTrackState,
    palette: TelegramPalette,
    isZh: Boolean,
    applyNavBarsPadding: Boolean,
    onTogglePlay: () -> Unit,
    onOpenContentHub: () -> Unit,
    onDismiss: () -> Unit,
) {
    val progress = if (track.durationMs > 0L) {
        (track.positionMs.toFloat() / track.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Surface(
        color = palette.groupedRowBg,
        shadowElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (applyNavBarsPadding) Modifier.navigationBarsPadding() else Modifier)
            .clickable(onClick = onOpenContentHub)
            .testTag("content-hub-now-playing-bar"),
    ) {
        Column {
            if (track.loading) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = palette.primaryAccent,
                )
            } else {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = palette.primaryAccent,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.primaryAccent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    TelegramIcon(TelegramGlyph.MUSIC_NOTE, tint = palette.primaryAccent, size = 18.dp)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title.ifBlank { if (isZh) "正在播放" else "Now Playing" },
                        color = palette.primaryText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = when {
                        track.loading -> if (isZh) "缓冲中…" else "Buffering…"
                        !track.error.isNullOrBlank() -> track.error
                        else -> track.artist
                    }
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            color = palette.groupedSecondaryText,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onTogglePlay) {
                    TelegramIcon(
                        glyph = if (track.isPlaying) TelegramGlyph.PAUSE else TelegramGlyph.PLAY,
                        tint = palette.primaryAccent,
                        size = 18.dp,
                    )
                }
                IconButton(onClick = onDismiss) {
                    TelegramIcon(TelegramGlyph.CLOSE, tint = palette.secondaryText, size = 16.dp)
                }
            }
        }
    }
}

/**
 * Shell-level Unified Background Tasks Bar (`F21`, `R18`) spanning BOTH Hermes server tasks and
 * Mika on-device phone tasks, providing Wake, Stop, and Inspect actions.
 * Mounted in `TelegramAndroidShell` strictly ONLY when `!isChatPaneVisible` to prevent duplication.
 */
@Composable
fun UnifiedBackgroundTasksBar(
    tasks: List<BackgroundTaskItem>,
    palette: TelegramPalette,
    isZh: Boolean,
    applyNavBarsPadding: Boolean,
    onWakeTask: (String) -> Unit,
    onStopTask: (String) -> Unit,
    onInspectTask: (BackgroundTaskItem) -> Unit,
) {
    val active = remember(tasks) { tasks.filter { it.status.isActive } }
    if (active.isEmpty()) return
    val top = active.first()
    val originLabel = if (top.kind == BackgroundTaskKind.MIKA_PHONE) "Mika" else "Hermes"

    Surface(
        color = palette.cardBg,
        shadowElevation = 4.dp,
        border = BorderStroke(0.5.dp, palette.groupedBorder),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (applyNavBarsPadding) Modifier.navigationBarsPadding() else Modifier)
            .testTag("unified-background-tasks-bar"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (top.kind == BackgroundTaskKind.MIKA_PHONE) palette.sleepVioletColor.copy(alpha = 0.20f) else palette.primaryAccent.copy(alpha = 0.16f),
            ) {
                Text(
                    text = originLabel,
                    color = if (top.kind == BackgroundTaskKind.MIKA_PHONE) palette.sleepVioletColor else palette.primaryAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (active.size == 1) top.title else "${active.size} ${if (isZh) "个后台任务运行中" else "tasks running"} · ${top.title}",
                    color = palette.primaryText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (top.detail.isNotBlank()) {
                    Text(
                        text = top.detail,
                        color = palette.groupedSecondaryText,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (top.status == BackgroundTaskStatus.SLEEPING || top.status == BackgroundTaskStatus.WAITING) {
                TextButton(
                    onClick = { onWakeTask(top.id) },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(if (isZh) "唤醒" else "Wake", fontSize = 11.sp)
                }
            }
            TextButton(
                onClick = { onInspectTask(top) },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(if (isZh) "查看" else "Inspect", fontSize = 11.sp)
            }
            TextButton(
                onClick = { onStopTask(top.id) },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(if (isZh) "停止" else "Stop", color = palette.destructiveRed, fontSize = 11.sp)
            }
        }
    }
}

// ============================================================================
// 7. Orca Workspace Screen: Priority-Folded "Needs You" Inbox, 24-Template Gallery & 4-Tab Bot Home
// ============================================================================

private enum class OrcaSectionTab(val labelZh: String, val labelEn: String) {
    INBOX("待你处理", "Needs You"),
    GALLERY("24 模板画廊", "24 Templates"),
    BOT_HOME("智能体主页", "Bot Home"),
}

private enum class OrcaBotHomeSubTab(val labelZh: String, val labelEn: String) {
    CHAT("对话", "Chat"),
    ITEMS("事项", "Items"),
    UP_NEXT("日程", "Up Next"),
    SETTINGS("设置", "Settings"),
}

@Composable
fun OrcaWorkspaceScreen(
    state: TelegramUiState,
    palette: TelegramPalette,
    isZh: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onToggleFyiCollapsed: () -> Unit,
    onDecideInboxItem: (OrcaInboxItem, Boolean) -> Unit,
    onOpenChat: (String) -> Unit,
    onCreateBotFromTemplate: (OrcaBotTemplate) -> Unit,
    onOpenBot: (FabushiBotItem) -> Unit,
    onHandoffToBot: (FabushiBotItem, String) -> Unit,
    onOpenRoutines: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val inbox = state.orcaInboxState
    val partition = remember(inbox) { partitionOrcaInboxDisplay(inbox) }
    val reducedMotion = state.themeSettings.chatDetails.reducedMotion

    var activeSection by remember { mutableStateOf(OrcaSectionTab.INBOX) }
    var templateQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var selectedBot by remember(state.fabushiBots) { mutableStateOf(state.fabushiBots.firstOrNull()) }
    var botHomeTab by remember { mutableStateOf(OrcaBotHomeSubTab.CHAT) }
    var handoffBot by remember { mutableStateOf<FabushiBotItem?>(null) }

    val categories = remember { ORCA_BOT_TEMPLATES_24.map { it.categoryEn }.distinct() }
    val filteredTemplates = remember(templateQuery, selectedCategory) {
        val q = templateQuery.trim()
        ORCA_BOT_TEMPLATES_24.filter { t ->
            val catOk = selectedCategory == null || t.categoryEn.equals(selectedCategory, ignoreCase = true)
            val qOk = q.isEmpty() ||
                t.nameEn.contains(q, ignoreCase = true) ||
                t.nameZh.contains(q, ignoreCase = true) ||
                t.descriptionEn.contains(q, ignoreCase = true) ||
                t.descriptionZh.contains(q, ignoreCase = true) ||
                t.categoryEn.contains(q, ignoreCase = true) ||
                t.categoryZh.contains(q, ignoreCase = true)
            catOk && qOk
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.sheetBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("orca-workspace-screen"),
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack) {
                TelegramIcon(TelegramGlyph.BACK, tint = palette.primaryText, size = 20.dp)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isZh) "Orca 收件箱与智能体画廊" else "Orca Inbox & Bot Gallery",
                    color = palette.primaryText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (isZh) "${partition.visibleNeedsYou.size} 项需立即处理 · 24 个精选模板" else "${partition.visibleNeedsYou.size} Needs You · 24 Curated Templates",
                    color = if (partition.visibleNeedsYou.isNotEmpty()) palette.warningTextColor else palette.groupedSecondaryText,
                    fontSize = 11.sp,
                )
            }
            IconButton(onClick = onRefresh) {
                TelegramIcon(TelegramGlyph.RETRY_REFRESH, tint = palette.primaryAccent, size = 20.dp)
            }
        }

        // Section Tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OrcaSectionTab.entries.forEach { tab ->
                val sel = activeSection == tab
                val badge = if (tab == OrcaSectionTab.INBOX && partition.visibleNeedsYou.isNotEmpty()) {
                    " (${partition.visibleNeedsYou.size})"
                } else ""
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (sel) palette.primaryAccent else palette.groupedRowBg,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { activeSection = tab }
                        .testTag("orca-tab-${tab.name.lowercase(Locale.ROOT)}"),
                ) {
                    Text(
                        text = (if (isZh) tab.labelZh else tab.labelEn) + badge,
                        color = if (sel) wcagOnAccentTextColor(palette.primaryAccent) else palette.primaryText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
        HorizontalDivider(color = palette.groupedBorder, thickness = 0.6.dp)

        when (activeSection) {
            OrcaSectionTab.INBOX -> {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // ALWAYS pinned visible at top (NEVER hidden by fyiCollapsed!)
                    item {
                        Text(
                            text = if (isZh) "需要你立即处理 (${partition.visibleNeedsYou.size})" else "Needs You (${partition.visibleNeedsYou.size})",
                            color = palette.warningTextColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("orca-needs-you-header"),
                        )
                    }
                    if (partition.visibleNeedsYou.isEmpty()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = palette.groupedRowBg,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = if (isZh) "太棒了！当前没有待审批、待重连或待接管的阻塞项。" else "All clear! No pending approvals, Mika confirmations, or connector reauth items.",
                                    color = palette.groupedSecondaryText,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(14.dp),
                                )
                            }
                        }
                    } else {
                        items(partition.visibleNeedsYou, key = { "ny-${it.id}" }) { item ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = palette.warningSoftBg,
                                border = BorderStroke(0.75.dp, palette.warningColor.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(text = item.title, color = palette.primaryText, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        Text(
                                            text = item.kind.uppercase(Locale.ROOT),
                                            color = palette.warningTextColor,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    if (item.summary.isNotBlank()) {
                                        Text(text = item.summary, color = palette.secondaryText, fontSize = 12.sp)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { onDecideInboxItem(item, true) },
                                            colors = ButtonDefaults.buttonColors(containerColor = palette.approveActionBg, contentColor = Color.White),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text(
                                                text = when (item.kind.trim().lowercase(Locale.ROOT)) {
                                                    "connector_reauth" -> if (isZh) "重新连接" else "Reconnect"
                                                    "takeover" -> if (isZh) "前往接管" else "Open Chat"
                                                    "mika_input" -> if (isZh) "回复输入" else "Reply"
                                                    "task_attention" -> if (isZh) "继续/唤醒" else "Resume"
                                                    else -> if (isZh) "批准" else "Approve"
                                                },
                                                fontSize = 12.sp,
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { onDecideInboxItem(item, false) },
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text(
                                                text = when (item.kind.trim().lowercase(Locale.ROOT)) {
                                                    "task_attention" -> if (isZh) "停止任务" else "Stop"
                                                    else -> if (isZh) "拒绝/忽略" else "Decline"
                                                },
                                                color = palette.destructiveRed,
                                                fontSize = 12.sp,
                                            )
                                        }
                                        if (!item.chatId.isNullOrBlank()) {
                                            TextButton(onClick = { onOpenChat(item.chatId) }) {
                                                Text(if (isZh) "对话" else "Chat", fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Collapsible FYI Fold
                    item {
                        val fyiCount = if (inbox.fyiCollapsed) partition.hiddenFyiCount else partition.visibleFyi.size
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onToggleFyiCollapsed)
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (isZh) "知会动态 FYI ($fyiCount)" else "FYI Updates ($fyiCount)",
                                color = palette.groupedSecondaryText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = if (inbox.fyiCollapsed) (if (isZh) "展开" else "Show") else (if (isZh) "折叠" else "Hide"),
                                color = palette.primaryAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    items(partition.visibleFyi, key = { "fyi-${it.id}" }) { fyi ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.groupedRowBg,
                            border = BorderStroke(0.5.dp, palette.groupedBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !fyi.chatId.isNullOrBlank()) { fyi.chatId?.let(onOpenChat) },
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(text = fyi.title, color = palette.primaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                if (fyi.summary.isNotBlank()) {
                                    Text(text = fyi.summary, color = palette.groupedSecondaryText, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            OrcaSectionTab.GALLERY -> {
                Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    OutlinedTextField(
                        value = templateQuery,
                        onValueChange = { templateQuery = it },
                        placeholder = { Text(if (isZh) "搜索 24 个智能体模板…" else "Search 24 bot templates…") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (selectedCategory == null) palette.primaryAccent else palette.groupedRowBg,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { selectedCategory = null },
                        ) {
                            Text(
                                text = if (isZh) "全部 (${ORCA_BOT_TEMPLATES_24.size})" else "All (${ORCA_BOT_TEMPLATES_24.size})",
                                color = if (selectedCategory == null) wcagOnAccentTextColor(palette.primaryAccent) else palette.primaryText,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                        categories.forEach { cat ->
                            val active = selectedCategory == cat
                            val zhCat = ORCA_BOT_TEMPLATES_24.first { it.categoryEn == cat }.categoryZh
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (active) palette.primaryAccent else palette.groupedRowBg,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { selectedCategory = if (active) null else cat },
                            ) {
                                Text(
                                    text = if (isZh) zhCat else cat,
                                    color = if (active) wcagOnAccentTextColor(palette.primaryAccent) else palette.primaryText,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(filteredTemplates, key = { it.id }) { tpl ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = palette.groupedRowBg,
                                border = BorderStroke(0.6.dp, palette.groupedBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    FlowerFruitPlushAvatar(
                                        seed = tpl.id,
                                        shape = tpl.avatarShape,
                                        colorName = tpl.avatarColor,
                                        expression = tpl.avatarExpression,
                                        size = 46.dp,
                                        isDark = palette.isDark,
                                        reducedMotion = reducedMotion,
                                    )
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = if (isZh) tpl.nameZh else tpl.nameEn,
                                            color = palette.primaryText,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 15.sp,
                                        )
                                        Text(
                                            text = if (isZh) tpl.descriptionZh else tpl.descriptionEn,
                                            color = palette.groupedSecondaryText,
                                            fontSize = 12.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Button(
                                        onClick = { onCreateBotFromTemplate(tpl) },
                                        shape = RoundedCornerShape(999.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = palette.primaryAccent,
                                            contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                                        ),
                                    ) {
                                        Text(if (isZh) "启用" else "Use", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            OrcaSectionTab.BOT_HOME -> {
                Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    // Bot selector ribbon
                    if (state.fabushiBots.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            state.fabushiBots.forEach { bot ->
                                val active = selectedBot?.botUserId == bot.botUserId
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (active) palette.primaryAccent else palette.groupedRowBg,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { selectedBot = bot },
                                ) {
                                    Text(
                                        text = bot.displayName.ifBlank { bot.username },
                                        color = if (active) wcagOnAccentTextColor(palette.primaryAccent) else palette.primaryText,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                    // 4-Tab Bot Home (`Chat` / `Items` / `Up Next` / `Settings`)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OrcaBotHomeSubTab.entries.forEach { sub ->
                            val sel = botHomeTab == sub
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (sel) palette.selectedPillBackground else palette.groupedRowBg,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { botHomeTab = sub },
                            ) {
                                Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = if (isZh) sub.labelZh else sub.labelEn,
                                        color = if (sel) palette.selectedPillContent else palette.primaryText,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }

                    val bot = selectedBot ?: state.fabushiBots.firstOrNull()
                    if (bot == null) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text(
                                text = if (isZh) "从上方「24 模板画廊」创建你的第一个智能体。" else "Create your first bot from the 24 Templates tab.",
                                color = palette.groupedSecondaryText,
                                fontSize = 13.sp,
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            when (botHomeTab) {
                                OrcaBotHomeSubTab.CHAT -> {
                                    item {
                                        Surface(
                                            shape = RoundedCornerShape(16.dp),
                                            color = palette.groupedRowBg,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                    FlowerFruitPlushAvatar(
                                                        seed = bot.username.ifBlank { bot.displayName },
                                                        shape = bot.avatarShape,
                                                        colorName = bot.avatarColor,
                                                        expression = bot.avatarExpression,
                                                        size = 50.dp,
                                                        isDark = palette.isDark,
                                                        reducedMotion = reducedMotion,
                                                    )
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(bot.displayName, color = palette.primaryText, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                                        Text("@${bot.username.trimStart('@')}", color = palette.primaryAccent, fontSize = 12.sp)
                                                    }
                                                }
                                                if (bot.description.isNotBlank()) {
                                                    Text(bot.description, color = palette.secondaryText, fontSize = 13.sp)
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Button(onClick = { onOpenBot(bot) }, modifier = Modifier.weight(1f)) {
                                                        Text(if (isZh) "进入对话" else "Open Chat")
                                                    }
                                                    OutlinedButton(onClick = { handoffBot = bot }, modifier = Modifier.weight(1f)) {
                                                        Text(if (isZh) "交办任务…" else "Hand to bot…")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                OrcaBotHomeSubTab.ITEMS -> {
                                    val botTasks = state.backgroundTasks.filter {
                                        bot.companionChatId != null && it.chatId == bot.companionChatId.toString()
                                    }
                                    if (botTasks.isEmpty()) {
                                        item {
                                            Text(if (isZh) "该智能体当前无进行中事项" else "No active items for this bot", color = palette.groupedSecondaryText, fontSize = 13.sp)
                                        }
                                    } else {
                                        items(botTasks, key = { "bi-${it.id}" }) { t ->
                                            Surface(shape = RoundedCornerShape(14.dp), color = palette.groupedRowBg, modifier = Modifier.fillMaxWidth()) {
                                                Column(modifier = Modifier.padding(12.dp)) {
                                                    Text(t.title, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                                    Text("${t.status.wire} · ${t.detail}", color = palette.groupedSecondaryText, fontSize = 12.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                                OrcaBotHomeSubTab.UP_NEXT -> {
                                    val botRoutines = state.routinesTasks.routines.filter { it.botId == null || it.botId == bot.botUserId }
                                    val upcoming = computeUpcomingRoutineRuns(botRoutines)
                                    if (upcoming.isEmpty()) {
                                        item {
                                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Text(if (isZh) "暂无即将运行的定时日程" else "No upcoming scheduled runs", color = palette.groupedSecondaryText, fontSize = 13.sp)
                                                OutlinedButton(onClick = onOpenRoutines) {
                                                    Text(if (isZh) "前往定时日历管理" else "Open Routine Calendar")
                                                }
                                            }
                                        }
                                    } else {
                                        items(upcoming, key = { "up-${it.routineId}-${it.nextRunEpochMs}" }) { u ->
                                            Surface(shape = RoundedCornerShape(14.dp), color = palette.groupedRowBg, modifier = Modifier.fillMaxWidth()) {
                                                Row(
                                                    modifier = Modifier.padding(12.dp),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(u.routineName, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                                        Text(u.schedule, color = palette.groupedSecondaryText, fontSize = 11.sp)
                                                    }
                                                    Text(u.formattedLocalTime, color = palette.primaryAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                                OrcaBotHomeSubTab.SETTINGS -> {
                                    item {
                                        Surface(shape = RoundedCornerShape(14.dp), color = palette.groupedRowBg, modifier = Modifier.fillMaxWidth()) {
                                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text("${if (isZh) "首选模型" else "Model"}: ${bot.preferredModel.ifBlank { "Auto" }}", color = palette.primaryText, fontSize = 13.sp)
                                                Text("${if (isZh) "审批策略" else "Approval"}: ${bot.approvalMode}", color = palette.primaryText, fontSize = 13.sp)
                                                Text("${if (isZh) "记忆条目" else "Memory"}: ${bot.memoryEntriesCount} · ${if (isZh) "技能" else "Skills"}: ${bot.skillsCount}", color = palette.groupedSecondaryText, fontSize = 12.sp)
                                                OutlinedButton(onClick = { onOpenBot(bot) }) {
                                                    Text(if (isZh) "在对话详情中编辑外观与配置" else "Customize in Chat Inspector")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // "Hand to bot…" Handoff Dialog
    handoffBot?.let { bot ->
        var prompt by remember(bot.botUserId) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { handoffBot = null },
            containerColor = palette.modalBg,
            title = { Text(if (isZh) "交办任务给 ${bot.displayName}" else "Hand to ${bot.displayName}", color = palette.primaryText) },
            text = {
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text(if (isZh) "任务说明或上下文" else "Task prompt or context") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    enabled = prompt.isNotBlank(),
                    onClick = {
                        onHandoffToBot(bot, prompt.trim())
                        handoffBot = null
                    },
                ) { Text(if (isZh) "发送并切换" else "Hand Off") }
            },
            dismissButton = {
                TextButton(onClick = { handoffBot = null }) { Text(if (isZh) "取消" else "Cancel") }
            },
        )
    }
}

// ============================================================================
// 8. Full-Screen Story Viewer Overlay (`F33`)
// ============================================================================

@Composable
fun StoryViewerOverlay(
    story: TelegramStoryItem,
    isZh: Boolean,
    reducedMotion: Boolean,
    onClose: () -> Unit,
    onReplyStory: ((storyId: String, text: String) -> Unit)? = null,
) {
    BackHandler(onBack = onClose)
    var replyDraft by remember(story.id) { mutableStateOf("") }
    var replySentNotice by remember(story.id) { mutableStateOf(false) }
    val gradients = listOf(
        listOf(Color(0xFF141E30), Color(0xFF243B55)),
        listOf(Color(0xFF232526), Color(0xFF414345)),
        listOf(Color(0xFF1A2A6C), Color(0xFFB21F1F)),
        listOf(Color(0xFF134E5E), Color(0xFF71B280)),
    )
    val colors = gradients[(story.gradientIndex.coerceAtLeast(0)) % gradients.size]

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(colors))
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("story-viewer-overlay"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LinearProgressIndicator(
                    progress = { 1f },
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(999.dp)),
                    color = Color.White,
                    trackColor = Color.White.copy(alpha = 0.3f),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FlowerFruitPlushAvatar(
                        seed = story.avatarSeed.ifBlank { story.authorId },
                        size = 38.dp,
                        isDark = true,
                        reducedMotion = reducedMotion,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(story.authorName, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            text = "${story.viewCount} ${if (isZh) "次查看" else "views"}",
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 11.sp,
                        )
                    }
                    IconButton(onClick = onClose) {
                        TelegramIcon(TelegramGlyph.CLOSE, tint = Color.White, size = 22.dp)
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onClose)
                    .padding(horizontal = 8.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (story.headline.isNotBlank()) {
                    Text(
                        text = story.headline,
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (story.caption.isNotBlank()) {
                    Text(
                        text = story.caption,
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 16.sp,
                        lineHeight = 23.sp,
                    )
                }
            }

            // R11: Story Reply Composer
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (replySentNotice) {
                    Text(
                        text = if (isZh) "已发送动态回复" else "Story reply sent",
                        color = Color(0xFF7EE787),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                }
                if (onReplyStory != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("story-reply-composer"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = replyDraft,
                            onValueChange = { replyDraft = it; replySentNotice = false },
                            placeholder = {
                                Text(
                                    text = if (isZh) "回复这条动态…" else "Reply to story…",
                                    color = Color.White.copy(alpha = 0.70f),
                                    fontSize = 13.sp,
                                )
                            },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = Color.White.copy(alpha = 0.75f),
                                unfocusedBorderColor = Color.White.copy(alpha = 0.38f),
                                cursorColor = Color.White,
                            ),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            enabled = replyDraft.isNotBlank(),
                            onClick = {
                                val text = replyDraft.trim()
                                if (text.isNotEmpty()) {
                                    onReplyStory(story.id, text)
                                    replyDraft = ""
                                    replySentNotice = true
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color(0xFF141E30),
                            ),
                            modifier = Modifier.testTag("story-reply-send-button"),
                        ) {
                            Text(if (isZh) "发送" else "Send", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    Text(
                        text = if (isZh) "轻触内容区关闭动态" else "Tap content to close",
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 12.sp,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                }
            }
        }
    }
}

// ============================================================================
// 9. Installable Offline `.fapp` MiniApp Catalog, Installed & Sync UI (`R7`)
// ============================================================================

@Composable
fun FappCatalogAndInstalledSection(
    fappState: FabushiFappCatalogUiState,
    palette: TelegramPalette,
    isZh: Boolean,
    onRefresh: () -> Unit,
    onInstall: (appId: String, version: String) -> Unit,
    onConfirmPermissionDiff: (appId: String, approved: Boolean) -> Unit,
    onUninstall: (appId: String) -> Unit,
    onSync: (appId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("fapp-catalog-section"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isZh) "离线 .fapp 小程序生态" else "Offline .fapp MiniApp Catalog",
                    color = palette.primaryText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (isZh) {
                        "已安装 ${fappState.installedApps.size} · 目录 ${fappState.catalogApps.size}" +
                            (fappState.lastSyncStatus?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
                    } else {
                        "${fappState.installedApps.size} installed · ${fappState.catalogApps.size} in catalog" +
                            (fappState.lastSyncStatus?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
                    },
                    color = palette.groupedSecondaryText,
                    fontSize = 11.sp,
                )
            }
            TextButton(onClick = onRefresh) {
                Text(if (isZh) "同步目录" else "Refresh", color = palette.primaryAccent, fontSize = 12.sp)
            }
        }

        if (fappState.loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.primaryAccent)
        }
        if (!fappState.error.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.destructiveRed.copy(alpha = 0.12f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = fappState.error,
                    color = palette.destructiveRed,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }

        // Installed `.fapp` Packages
        if (fappState.installedApps.isNotEmpty()) {
            Text(
                text = if (isZh) "已安装应用 (${fappState.installedApps.size})" else "Installed Apps (${fappState.installedApps.size})",
                color = palette.groupedSecondaryText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            fappState.installedApps.forEach { rec ->
                val isSyncing = fappState.syncingAppId == rec.appId
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.groupedRowBg,
                    border = BorderStroke(0.6.dp, palette.groupedBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("fapp-installed-${rec.appId}"),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(rec.name, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text(
                                    text = "${rec.appId} · v${rec.version}",
                                    color = palette.groupedSecondaryText,
                                    fontSize = 11.sp,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    enabled = !isSyncing,
                                    onClick = { onSync(rec.appId) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        text = if (isSyncing) (if (isZh) "同步中…" else "Syncing…") else (if (isZh) "同步" else "Sync"),
                                        fontSize = 11.sp,
                                    )
                                }
                                TextButton(
                                    onClick = { onUninstall(rec.appId) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Text(if (isZh) "卸载" else "Uninstall", color = palette.destructiveRed, fontSize = 11.sp)
                                }
                            }
                        }
                        if (rec.grantedPermissions.isNotEmpty()) {
                            Text(
                                text = (if (isZh) "已授权权限：" else "Granted: ") + rec.grantedPermissions.joinToString(", "),
                                color = palette.secondaryText,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }
        }

        // Catalog `.fapp` Packages
        if (fappState.catalogApps.isNotEmpty()) {
            Text(
                text = if (isZh) "可安装 .fapp 目录 (${fappState.catalogApps.size})" else "Catalog Packages (${fappState.catalogApps.size})",
                color = palette.groupedSecondaryText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            fappState.catalogApps.forEach { entry ->
                val isInstalled = !entry.installedVersion.isNullOrBlank()
                val needsUpgrade = isInstalled && entry.installedVersion != entry.version
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.groupedRowBg,
                    border = BorderStroke(0.6.dp, palette.groupedBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("fapp-catalog-${entry.appId}"),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(entry.name, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    if (entry.verified) {
                                        Surface(shape = RoundedCornerShape(6.dp), color = palette.secretGreen.copy(alpha = 0.14f)) {
                                            Text(
                                                text = if (isZh) "已验签" else "Verified",
                                                color = palette.statusGreenText,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = "${entry.publisher} · v${entry.version} · ${entry.category}",
                                    color = palette.groupedSecondaryText,
                                    fontSize = 11.sp,
                                )
                            }
                            Button(
                                onClick = { onInstall(entry.appId, entry.version) },
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.primaryAccent,
                                    contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                                ),
                            ) {
                                Text(
                                    text = when {
                                        needsUpgrade -> if (isZh) "升级" else "Update"
                                        isInstalled -> if (isZh) "重装" else "Reinstall"
                                        else -> if (isZh) "安装" else "Install"
                                    },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        if (entry.description.isNotBlank()) {
                            Text(entry.description, color = palette.secondaryText, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (entry.permissions.isNotEmpty()) {
                            Text(
                                text = (if (isZh) "声明能力：" else "Capabilities: ") + entry.permissions.joinToString(", "),
                                color = palette.groupedSecondaryText,
                                fontSize = 10.sp,
                            )
                        }
                    }
                }
            }
        }
    }

    // R7: Permission Diff Gate Dialog
    fappState.pendingPermissionDiff?.let { diff ->
        AlertDialog(
            onDismissRequest = { onConfirmPermissionDiff(diff.appId, false) },
            containerColor = palette.modalBg,
            titleContentColor = palette.primaryText,
            textContentColor = palette.primaryText,
            modifier = Modifier.testTag("fapp-permission-diff-dialog"),
            title = {
                Text(
                    text = if (isZh) "权限变更审核 · ${diff.appName}" else "Permission Diff Gate · ${diff.appName}",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (isZh) {
                            "安装 / 升级至 v${diff.targetVersion} 需要以下新增权限："
                        } else {
                            "Installing/updating to v${diff.targetVersion} requests new capabilities:"
                        },
                        fontSize = 13.sp,
                        color = palette.secondaryText,
                    )
                    val highlightList = diff.addedPermissions.ifEmpty { diff.requestedPermissions }
                    highlightList.forEach { perm ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = palette.warningSoftBg,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "+ $perm",
                                color = palette.warningTextColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { onConfirmPermissionDiff(diff.appId, true) },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                ) {
                    Text(if (isZh) "批准并安装" else "Approve & Install")
                }
            },
            dismissButton = {
                TextButton(onClick = { onConfirmPermissionDiff(diff.appId, false) }) {
                    Text(if (isZh) "拒绝" else "Deny", color = palette.destructiveRed)
                }
            },
        )
    }
}

@Composable
fun FabushiFappCatalogSheet(
    visible: Boolean,
    fappState: FabushiFappCatalogUiState,
    palette: TelegramPalette,
    isZh: Boolean,
    onRefresh: () -> Unit,
    onInstall: (appId: String, version: String) -> Unit,
    onConfirmPermissionDiff: (appId: String, approved: Boolean) -> Unit,
    onUninstall: (appId: String) -> Unit,
    onSync: (appId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!visible) return
    TelegramModalOverlay(onDismiss = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp),
            shape = RoundedCornerShape(22.dp),
            color = palette.sheetBg,
            border = BorderStroke(0.75.dp, palette.groupedBorder),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isZh) ".fapp 离线小程序商店" else ".fapp MiniApp Store",
                        color = palette.primaryText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    IconButton(onClick = onDismiss) {
                        TelegramIcon(TelegramGlyph.CLOSE, tint = palette.secondaryText, size = 20.dp)
                    }
                }
                FappCatalogAndInstalledSection(
                    fappState = fappState,
                    palette = palette,
                    isZh = isZh,
                    onRefresh = onRefresh,
                    onInstall = onInstall,
                    onConfirmPermissionDiff = onConfirmPermissionDiff,
                    onUninstall = onUninstall,
                    onSync = onSync,
                )
            }
        }
    }
}

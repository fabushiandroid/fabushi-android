package com.ombhrum.fabushi.telegram

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ombhrum.fabushi.AndroidMediaViewer
import com.ombhrum.fabushi.ChatMessage
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

// ============================================================================
// Pure-JVM Bluesky / AT Protocol Fused Community Contracts (`F25`, `R15`, `E16`, `AC-12`)
// ============================================================================

const val BSKY_MAX_EMBED_DEPTH: Int = 2

val FORCED_NO_OVERRIDE_OZONE_LABELS: Set<String> = setOf("!suspend", "!takedown", "!hide")

@Immutable
data class CommunityColorScheme(
    val mode: CommunityThemeMode,
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val onAccent: Color,
    val like: Color,
    val repost: Color,
    val warningBg: Color,
    val warningText: Color,
    val dangerBg: Color,
    val dangerText: Color,
)

/**
 * WCAG 2.1 AA-verified independent Light / Dim / Dark color schemes for Bluesky Community (`F25`).
 * Primary & secondary text pairs exceed >= 4.5:1; interactive accents & filled buttons use
 * `wcagOnAccentTextColor` guaranteeing >= 4.5:1 button ink contrast.
 */
fun resolveCommunityColorScheme(mode: CommunityThemeMode): CommunityColorScheme = when (mode) {
    CommunityThemeMode.LIGHT -> {
        val accent = Color(0xFF005BB5)
        CommunityColorScheme(
            mode = mode,
            isDark = false,
            background = Color(0xFFFFFFFF),
            surface = Color(0xFFF5F7FA),
            surfaceElevated = Color(0xFFEFF3F8),
            border = Color(0xFFD5DCE5),
            textPrimary = Color(0xFF0F1419),
            textSecondary = Color(0xFF475569),
            accent = accent,
            onAccent = wcagOnAccentTextColor(accent),
            like = Color(0xFFC81E4B),
            repost = Color(0xFF0B7A3E),
            warningBg = Color(0xFFFEF3C7),
            warningText = Color(0xFF78350F),
            dangerBg = Color(0xFFFEE2E2),
            dangerText = Color(0xFFB91C1C),
        )
    }
    CommunityThemeMode.DIM -> {
        val accent = Color(0xFF4DA6FF)
        CommunityColorScheme(
            mode = mode,
            isDark = true,
            background = Color(0xFF161E27),
            surface = Color(0xFF1E2936),
            surfaceElevated = Color(0xFF253343),
            border = Color(0xFF334659),
            textPrimary = Color(0xFFF1F5F9),
            textSecondary = Color(0xFFA8B9CC),
            accent = accent,
            onAccent = wcagOnAccentTextColor(accent),
            like = Color(0xFFFF6B95),
            repost = Color(0xFF34D399),
            warningBg = Color(0xFF332713),
            warningText = Color(0xFFFDE68A),
            dangerBg = Color(0xFF3B1820),
            dangerText = Color(0xFFFECACA),
        )
    }
    CommunityThemeMode.DARK -> {
        val accent = Color(0xFF5CB0FF)
        CommunityColorScheme(
            mode = mode,
            isDark = true,
            background = Color(0xFF000000),
            surface = Color(0xFF12151A),
            surfaceElevated = Color(0xFF1B2028),
            border = Color(0xFF2B3340),
            textPrimary = Color(0xFFF8FAFC),
            textSecondary = Color(0xFFA6B4C4),
            accent = accent,
            onAccent = wcagOnAccentTextColor(accent),
            like = Color(0xFFFF6B95),
            repost = Color(0xFF34D399),
            warningBg = Color(0xFF2E220F),
            warningText = Color(0xFFFDE68A),
            dangerBg = Color(0xFF36141B),
            dangerText = Color(0xFFFECACA),
        )
    }
}

// ============================================================================
// UTF-8 Byte-Offset RichText Facet Engine (Surrogate-Pair & CJK Safe)
// ============================================================================

enum class CommunityFacetKind {
    MENTION,
    TAG,
    LINK,
}

@Immutable
data class CommunityRichTextSpan(
    val startChar: Int,
    val endChar: Int,
    val kind: CommunityFacetKind,
    val target: String,
)

/**
 * Builds an exact mapping table from UTF-8 byte offset (`0..utf8ByteLength`) to UTF-16 char offset
 * (`0..text.length`) without ever splitting a UTF-16 surrogate pair (`E16`).
 */
fun utf8ByteToUtf16Index(text: String): IntArray {
    var totalBytes = 0
    var i = 0
    while (i < text.length) {
        val cp = Character.codePointAt(text, i)
        totalBytes += when {
            cp <= 0x7F -> 1
            cp <= 0x7FF -> 2
            cp <= 0xFFFF -> 3
            else -> 4
        }
        i += Character.charCount(cp)
    }
    val table = IntArray(totalBytes + 1)
    var bytePos = 0
    var charPos = 0
    while (charPos < text.length) {
        val cp = Character.codePointAt(text, charPos)
        val charLen = Character.charCount(cp)
        val byteLen = when {
            cp <= 0x7F -> 1
            cp <= 0x7FF -> 2
            cp <= 0xFFFF -> 3
            else -> 4
        }
        for (b in 0 until byteLen) {
            table[bytePos + b] = charPos
        }
        bytePos += byteLen
        charPos += charLen
    }
    table[totalBytes] = text.length
    return table
}

private val FALLBACK_MENTION_REGEX = Regex("""(?<![\w@])@([a-zA-Z0-9][a-zA-Z0-9._-]{0,252})""")
private val FALLBACK_TAG_REGEX = Regex("""(?<![\w#])#([^\s#.,!?;:()\[\]{}"']{1,64})""")
private val FALLBACK_LINK_REGEX = Regex("""https?://[^\s<>()]+""")

private fun JSONObject.optStrictNonNegativeInt(key: String): Int? {
    if (!has(key) || isNull(key)) return null
    val raw = opt(key) ?: return null
    return when (raw) {
        is Int -> raw.takeIf { it >= 0 }
        is Long -> raw.takeIf { it in 0L..Int.MAX_VALUE.toLong() }?.toInt()
        is Short -> raw.toInt().takeIf { it >= 0 }
        is Byte -> raw.toInt().takeIf { it >= 0 }
        is Number -> {
            val d = raw.toDouble()
            if (!d.isFinite() || d < 0.0 || d > Int.MAX_VALUE.toDouble() || d % 1.0 != 0.0) null else d.toInt()
        }
        else -> null
    }
}

/**
 * Parses ATProto UTF-8 byte-offset `facetsJson` into non-overlapping, surrogate-safe UTF-16 spans.
 * Strictly gates link targets with `isSafeInChatBrowserUrl` (`http`/`https` only), rejects negative
 * or non-integer byte offsets, and safely snaps mid-codepoint offsets without throwing.
 */
fun parseCommunityRichTextSpans(text: String, facetsJson: String?): List<CommunityRichTextSpan> {
    if (text.isEmpty()) return emptyList()
    val spans = mutableListOf<CommunityRichTextSpan>()

    val arr = facetsJson?.trim()?.takeIf { it.startsWith("[") }?.let { raw ->
        runCatching { JSONArray(raw) }.getOrNull()
    }
    if (arr != null && arr.length() > 0) {
        val byteTable = utf8ByteToUtf16Index(text)
        val maxByte = byteTable.lastIndex
        for (i in 0 until arr.length()) {
            val facet = arr.optJSONObject(i) ?: continue
            val idxObj = facet.optJSONObject("index") ?: continue
            val rawStart = idxObj.optStrictNonNegativeInt("byteStart") ?: continue
            val rawEnd = idxObj.optStrictNonNegativeInt("byteEnd") ?: continue
            if (rawStart >= maxByte || rawEnd <= rawStart) continue
            val clampedByteStart = rawStart
            val clampedByteEnd = rawEnd.coerceAtMost(maxByte)
            if (clampedByteEnd <= clampedByteStart) continue
            val startChar = byteTable[clampedByteStart].coerceIn(0, text.length)
            var endChar = byteTable[clampedByteEnd].coerceIn(startChar, text.length)
            // If byteEnd landed mid-codepoint, snap forward to the end of that codepoint without splitting surrogates.
            if (clampedByteEnd < maxByte && endChar == byteTable[clampedByteStart] && endChar < text.length) {
                endChar = (endChar + Character.charCount(Character.codePointAt(text, endChar))).coerceAtMost(text.length)
            }
            if (endChar <= startChar) continue

            val features = facet.optJSONArray("features") ?: continue
            for (j in 0 until features.length()) {
                val feat = features.optJSONObject(j) ?: continue
                val fType = (feat.optNullableString("\$type") ?: feat.optNullableString("type") ?: "").lowercase(Locale.ROOT)
                when {
                    fType.contains("mention") -> {
                        val target = feat.optNullableString("did")
                            ?: feat.optNullableString("handle")
                            ?: text.substring(startChar, endChar).trimStart('@')
                        if (target.isNotBlank()) {
                            spans += CommunityRichTextSpan(startChar, endChar, CommunityFacetKind.MENTION, target)
                            break
                        }
                    }
                    fType.contains("tag") -> {
                        val tag = feat.optNullableString("tag")
                            ?: text.substring(startChar, endChar).trimStart('#')
                        if (tag.isNotBlank()) {
                            spans += CommunityRichTextSpan(startChar, endChar, CommunityFacetKind.TAG, tag)
                            break
                        }
                    }
                    fType.contains("link") -> {
                        val uri = feat.optNullableString("uri") ?: feat.optNullableString("url") ?: ""
                        if (isSafeInChatBrowserUrl(uri)) {
                            spans += CommunityRichTextSpan(startChar, endChar, CommunityFacetKind.LINK, uri)
                            break
                        }
                    }
                }
            }
        }
    } else {
        FALLBACK_LINK_REGEX.findAll(text).forEach { m ->
            val cleaned = m.value.trimEnd('.', ',', ')', ']', '!', '?')
            if (isSafeInChatBrowserUrl(cleaned)) {
                spans += CommunityRichTextSpan(m.range.first, m.range.first + cleaned.length, CommunityFacetKind.LINK, cleaned)
            }
        }
        FALLBACK_MENTION_REGEX.findAll(text).forEach { m ->
            val handle = m.groupValues.getOrNull(1).orEmpty()
            if (handle.isNotBlank()) {
                spans += CommunityRichTextSpan(m.range.first, m.range.last + 1, CommunityFacetKind.MENTION, handle)
            }
        }
        FALLBACK_TAG_REGEX.findAll(text).forEach { m ->
            val tag = m.groupValues.getOrNull(1).orEmpty()
            if (tag.isNotBlank()) {
                spans += CommunityRichTextSpan(m.range.first, m.range.last + 1, CommunityFacetKind.TAG, tag)
            }
        }
    }

    // Remove overlapping spans deterministically (earliest & longest first)
    val sorted = spans.sortedWith(compareBy<CommunityRichTextSpan> { it.startChar }.thenByDescending { it.endChar })
    val dedup = mutableListOf<CommunityRichTextSpan>()
    var cursor = 0
    for (s in sorted) {
        if (s.startChar >= cursor && s.endChar > s.startChar && s.endChar <= text.length) {
            dedup += s
            cursor = s.endChar
        }
    }
    return dedup
}

// ============================================================================
// All 10 ATProto Embed Models & Depth-2 Guarded Parser (`F25`, `R15`, `E16`)
// ============================================================================

@Immutable
data class CommunityEmbedImage(
    val thumbUrl: String,
    val fullsizeUrl: String,
    val alt: String = "",
    val aspectRatio: Float? = null,
)

sealed interface CommunityEmbedModel {
    // 1. 1-4 Image Grid
    @Immutable
    data class Images(val images: List<CommunityEmbedImage>) : CommunityEmbedModel

    // 2. Gallery (>4 or explicit gallery embed)
    @Immutable
    data class Gallery(val title: String, val items: List<CommunityEmbedImage>) : CommunityEmbedModel

    // 3. External link / GIF card (http(s)-only)
    @Immutable
    data class External(
        val uri: String,
        val title: String,
        val description: String = "",
        val thumbUrl: String? = null,
        val isGif: Boolean = false,
    ) : CommunityEmbedModel

    // 4. Video card
    @Immutable
    data class Video(
        val cid: String,
        val playlistUrl: String? = null,
        val thumbnailUrl: String? = null,
        val alt: String = "",
        val aspectRatio: Float? = null,
    ) : CommunityEmbedModel

    // 5. Quote Post (strictly depth-capped at BSKY_MAX_EMBED_DEPTH = 2)
    @Immutable
    data class Quote(
        val uri: String,
        val cid: String = "",
        val authorHandle: String,
        val authorDisplayName: String = "",
        val text: String = "",
        val nestedEmbed: CommunityEmbedModel? = null,
        val contentHider: CommunityContentHiderState = CommunityContentHiderState(),
        val truncated: Boolean = false,
    ) : CommunityEmbedModel

    // 6. RecordWithMedia (media + quoted record, forbidden at depth >= 1)
    @Immutable
    data class RecordWithMedia(
        val media: CommunityEmbedModel,
        val record: CommunityEmbedModel,
    ) : CommunityEmbedModel

    // 7. Custom Feed Card
    @Immutable
    data class Feed(
        val uri: String,
        val displayName: String,
        val creatorHandle: String = "",
        val description: String = "",
        val likeCount: Int = 0,
    ) : CommunityEmbedModel

    // 8. Curated / Moderation List Card
    @Immutable
    data class ListCard(
        val uri: String,
        val name: String,
        val purpose: String = "curatelist",
        val creatorHandle: String = "",
        val description: String = "",
    ) : CommunityEmbedModel

    // 9. Starter Pack Card
    @Immutable
    data class StarterPack(
        val uri: String,
        val name: String,
        val creatorHandle: String = "",
        val joinedCount: Int = 0,
    ) : CommunityEmbedModel

    // 10. Placeholder (deleted / blocked / detached / truncated)
    @Immutable
    data class Placeholder(
        val kind: String, // "deleted" | "blocked" | "detached" | "truncated"
        val message: String = "",
    ) : CommunityEmbedModel
}

internal fun resolveOzoneHardLabelReason(labels: List<String>): String {
    val norm = labels.map { it.trim().lowercase(Locale.ROOT) }
    return when {
        "!takedown" in norm -> "Content removed (Takedown)"
        "!suspend" in norm -> "Account suspended"
        "!hide" in norm -> "Hidden by moderation"
        else -> ""
    }
}

private fun collectOzoneLabelsFromAny(raw: Any?, out: MutableList<String>, onExplicitNoOverride: () -> Unit) {
    when (raw) {
        is JSONArray -> {
            for (i in 0 until raw.length()) {
                when (val el = raw.opt(i)) {
                    is String -> {
                        val trimmed = el.trim()
                        if (trimmed.isNotEmpty()) out += trimmed
                    }
                    is JSONObject -> {
                        val v = (el.optNullableString("val")
                            ?: el.optNullableString("label")
                            ?: el.optNullableString("name"))?.trim().orEmpty()
                        if (v.isNotEmpty()) out += v
                        if (el.optBoolean("noOverride", el.optBoolean("no_override", false))) {
                            onExplicitNoOverride()
                        }
                    }
                }
            }
        }
        is JSONObject -> {
            // ATProto selfLabels: { "$type": "com.atproto.label.defs#selfLabels", "values": [{"val": "..."}] }
            collectOzoneLabelsFromAny(raw.optJSONArray("values"), out, onExplicitNoOverride)
        }
    }
}

internal fun buildNormalizedContentHider(
    hiderObj: JSONObject?,
    vararg extraLabelSources: Any?,
): CommunityContentHiderState {
    val rawLabels = mutableListOf<String>()
    var explicitLabelNoOverride = false
    collectOzoneLabelsFromAny(hiderObj?.opt("labels"), rawLabels) { explicitLabelNoOverride = true }
    extraLabelSources.forEach { src ->
        collectOzoneLabelsFromAny(src, rawLabels) { explicitLabelNoOverride = true }
    }
    // Filter out non-moderation metadata labels matching Rust community.rs ("bot", "!no-unauthenticated")
    val mergedLabels = rawLabels
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.equals("bot", ignoreCase = true) && !it.equals("!no-unauthenticated", ignoreCase = true) }
        .distinct()

    val hasForcedHardLabel = mergedLabels.any { it.lowercase(Locale.ROOT) in FORCED_NO_OVERRIDE_OZONE_LABELS }
    val rawNoOverride = (hiderObj?.optBoolean("noOverride", hiderObj.optBoolean("no_override", false)) == true) ||
        explicitLabelNoOverride
    val effectiveNoOverride = rawNoOverride || hasForcedHardLabel
    val rawHidden = hiderObj?.optBoolean("hidden", false) == true
    val effectiveHidden = rawHidden || effectiveNoOverride
    val effectiveRevealed = if (effectiveNoOverride) false else (hiderObj?.optBoolean("revealed", false) == true)
    val effectiveBlur = (hiderObj?.optBoolean("blur", false) == true) || effectiveHidden
    val severity = maxOf(
        hiderObj?.optInt("severity", 0) ?: 0,
        when {
            hasForcedHardLabel -> 4
            effectiveNoOverride -> 3
            else -> 0
        },
    )
    val reason = (hiderObj?.optNullableString("reason") ?: "").trim().ifBlank {
        resolveOzoneHardLabelReason(mergedLabels).ifBlank {
            if (effectiveHidden) {
                mergedLabels.joinToString(", ").ifBlank { "Content Hidden" }
            } else {
                ""
            }
        }
    }
    val attribution = (hiderObj?.optNullableString("attribution") ?: "").trim()
    if (hiderObj == null && mergedLabels.isEmpty() && !effectiveHidden && !effectiveNoOverride) {
        return CommunityContentHiderState()
    }
    return CommunityContentHiderState(
        hidden = effectiveHidden,
        noOverride = effectiveNoOverride,
        revealed = effectiveRevealed,
        blur = effectiveBlur,
        severity = severity,
        reason = reason,
        labels = mergedLabels,
        attribution = attribution,
    )
}

private fun isRecordWithMediaJson(obj: JSONObject): Boolean {
    val typeRaw = (obj.optNullableString("\$type") ?: obj.optNullableString("type") ?: "").lowercase(Locale.ROOT)
    if (typeRaw.contains("recordwithmedia")) return true
    return obj.has("media") && !obj.isNull("media") && obj.has("record") && !obj.isNull("record")
}

private fun isRecordLikeEmbedJson(obj: JSONObject): Boolean {
    val typeRaw = (obj.optNullableString("\$type") ?: obj.optNullableString("type") ?: "").lowercase(Locale.ROOT)
    if (typeRaw.contains("recordwithmedia") || typeRaw.contains("embed.record") || typeRaw.contains("record#")) {
        return true
    }
    return obj.has("record") && !obj.isNull("record")
}

// Mirrors Rust community.rs (`is_pure_record_view_wrapper`)
private fun isPureRecordViewWrapper(obj: JSONObject): Boolean {
    val typeRaw = (obj.optNullableString("\$type") ?: obj.optNullableString("type") ?: "")
        .trim()
        .lowercase(Locale.ROOT)
    val isViewType = typeRaw == "app.bsky.embed.record#view" || typeRaw == "app.bsky.embed.record"
    val hasPostFields = (obj.has("uri") && !obj.isNull("uri")) ||
        (obj.has("cid") && !obj.isNull("cid")) ||
        (obj.has("text") && !obj.isNull("text")) ||
        (obj.has("body") && !obj.isNull("body")) ||
        (obj.has("value") && !obj.isNull("value")) ||
        (obj.has("author") && !obj.isNull("author")) ||
        (obj.has("post_id") && !obj.isNull("post_id")) ||
        (obj.has("labels") && !obj.isNull("labels"))
    return isViewType && !hasPostFields && obj.optJSONObject("record") != null
}

fun parseCommunityEmbed(embedJson: String?, depth: Int = 0): CommunityEmbedModel? {
    val raw = embedJson?.trim()?.takeIf { it.startsWith("{") } ?: return null
    val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    val safeDepth = depth.coerceAtLeast(0)
    return parseCommunityEmbedObject(obj, safeDepth)
}

private fun parseCommunityEmbedObject(obj: JSONObject, depth: Int): CommunityEmbedModel? {
    val safeDepth = depth.coerceAtLeast(0)
    if (safeDepth >= BSKY_MAX_EMBED_DEPTH ||
        obj.optBoolean("depthCapped", false) ||
        obj.optBoolean("embedTruncated", false)
    ) {
        return CommunityEmbedModel.Placeholder(
            kind = "truncated",
            message = "Quoted post hidden (max embed depth $BSKY_MAX_EMBED_DEPTH reached)",
        )
    }

    val typeRaw = (obj.optNullableString("\$type") ?: obj.optNullableString("type") ?: "").lowercase(Locale.ROOT)

    // 10. Placeholders
    if (typeRaw.contains("viewnotfound") || typeRaw.contains("notfound") || typeRaw.contains("deleted")) {
        return CommunityEmbedModel.Placeholder("deleted", "Post not found or deleted")
    }
    if (typeRaw.contains("viewblocked") || typeRaw.contains("blocked")) {
        return CommunityEmbedModel.Placeholder("blocked", "Blocked post")
    }
    if (typeRaw.contains("viewdetached") || typeRaw.contains("detached")) {
        return CommunityEmbedModel.Placeholder("detached", "Quote detached by author")
    }
    if (typeRaw.contains("truncated")) {
        return CommunityEmbedModel.Placeholder("truncated", "Nested quote truncated at depth $BSKY_MAX_EMBED_DEPTH")
    }

    // 6. RecordWithMedia (strictly capped at safeDepth >= 1; media pre-checked & parsed at safeDepth + 1)
    if (isRecordWithMediaJson(obj)) {
        if (safeDepth >= 1) {
            return CommunityEmbedModel.Placeholder("truncated", "Nested recordWithMedia truncated")
        }
        val mediaObj = obj.optJSONObject("media")
        val recordObj = obj.optJSONObject("record")
        val safeMedia = when {
            mediaObj == null -> CommunityEmbedModel.Placeholder("detached", "Media unavailable")
            isRecordLikeEmbedJson(mediaObj) ->
                CommunityEmbedModel.Placeholder("truncated", "Invalid nested quote inside media slot")
            else -> {
                val rawMedia = parseCommunityEmbedObject(mediaObj, safeDepth + 1)
                    ?: CommunityEmbedModel.Placeholder("detached", "Media unavailable")
                if (rawMedia is CommunityEmbedModel.Quote || rawMedia is CommunityEmbedModel.RecordWithMedia) {
                    CommunityEmbedModel.Placeholder("truncated", "Invalid nested quote inside media slot")
                } else {
                    rawMedia
                }
            }
        }
        val parsedRec = recordObj?.let {
            parseCommunityRecordView(it, nextDepth = safeDepth + 1, allowWrapperUnwrap = true)
        } ?: CommunityEmbedModel.Placeholder("deleted", "Quoted record unavailable")
        return CommunityEmbedModel.RecordWithMedia(media = safeMedia, record = parsedRec)
    }

    // 2. Explicit Gallery
    if (typeRaw.contains("gallery") || (obj.has("gallery") && !obj.isNull("gallery"))) {
        val gObj = obj.optJSONObject("gallery") ?: obj
        val imgs = parseEmbedImagesArray(gObj.optJSONArray("images") ?: gObj.optJSONArray("items"))
        return CommunityEmbedModel.Gallery(
            title = gObj.optNullableString("title") ?: "Gallery",
            items = imgs,
        )
    }

    // 1. Images (1-4 grid; >4 promotes cleanly to Gallery)
    val imagesArr = obj.optJSONArray("images")
    if (typeRaw.contains("embed.images") || (imagesArr != null && imagesArr.length() > 0)) {
        val parsed = parseEmbedImagesArray(imagesArr)
        if (parsed.isEmpty()) return null
        return if (parsed.size > 4) {
            CommunityEmbedModel.Gallery(title = obj.optNullableString("title") ?: "Photos (${parsed.size})", items = parsed)
        } else {
            CommunityEmbedModel.Images(images = parsed.take(4))
        }
    }

    // 3. External / GIF card
    val extObj = obj.optJSONObject("external") ?: if (typeRaw.contains("external")) obj else null
    if (extObj != null) {
        val uri = extObj.optNullableString("uri") ?: extObj.optNullableString("url") ?: ""
        val thumb = extObj.optNullableString("thumb") ?: extObj.optNullableString("thumbnail")
        val lowerUri = uri.lowercase(Locale.ROOT)
        val isGif = lowerUri.endsWith(".gif") ||
            lowerUri.contains("tenor.com") ||
            lowerUri.contains("giphy.com") ||
            extObj.optBoolean("isGif", false)
        return CommunityEmbedModel.External(
            uri = if (isSafeInChatBrowserUrl(uri)) uri else "",
            title = extObj.optNullableString("title") ?: uri,
            description = extObj.optNullableString("description").orEmpty(),
            thumbUrl = thumb?.takeIf { isSafeInChatBrowserUrl(it) },
            isGif = isGif,
        )
    }

    // 4. Video card
    if (typeRaw.contains("embed.video") || obj.has("playlist") || obj.has("video")) {
        val vid = obj.optJSONObject("video") ?: obj
        val aspect = parseAspectRatio(vid.optJSONObject("aspectRatio"))
        return CommunityEmbedModel.Video(
            cid = vid.optNullableString("cid") ?: vid.optNullableString("id") ?: "video",
            playlistUrl = (vid.optNullableString("playlist") ?: vid.optNullableString("playlistUrl"))?.takeIf { isSafeInChatBrowserUrl(it) },
            thumbnailUrl = (vid.optNullableString("thumbnail") ?: vid.optNullableString("thumb"))?.takeIf { isSafeInChatBrowserUrl(it) },
            alt = vid.optNullableString("alt").orEmpty(),
            aspectRatio = aspect,
        )
    }

    // 7, 8, 9, 5: Record views (Feed / List / StarterPack / Quote)
    if (typeRaw.contains("generatorview") || typeRaw.contains("feed.defs#")) {
        return parseFeedCard(obj)
    }
    if (typeRaw.contains("listview") || typeRaw.contains("graph.defs#list")) {
        return parseListCard(obj)
    }
    if (typeRaw.contains("starterpack")) {
        return parseStarterPackCard(obj)
    }
    val innerRec = obj.optJSONObject("record")
    if (innerRec != null || typeRaw.contains("embed.record")) {
        return parseCommunityRecordView(
            rec = innerRec ?: obj,
            nextDepth = safeDepth + 1,
            allowWrapperUnwrap = false,
            inheritedHiderObj = if (innerRec != null) {
                obj.optJSONObject("contentHider") ?: obj.optJSONObject("moderation")
            } else {
                null
            },
        )
    }

    return null
}

private fun parseCommunityRecordView(
    rec: JSONObject,
    nextDepth: Int,
    allowWrapperUnwrap: Boolean = false,
    inheritedHiderObj: JSONObject? = null,
): CommunityEmbedModel {
    val safeNextDepth = nextDepth.coerceAtLeast(1)

    // Strictly reject RecordWithMedia smuggled inside `record` slot (mirrors Rust community.rs)
    if (isRecordWithMediaJson(rec)) {
        return CommunityEmbedModel.Placeholder("truncated", "Nested recordWithMedia truncated")
    }

    // Single safe unwrap for canonical ATProto `recordWithMedia#view -> record#view -> viewRecord`.
    // Double pure wrappers are truncated fail-closed!
    if (isPureRecordViewWrapper(rec)) {
        if (!allowWrapperUnwrap || safeNextDepth >= BSKY_MAX_EMBED_DEPTH) {
            return CommunityEmbedModel.Placeholder("truncated", "Nested quote wrapper truncated at depth $BSKY_MAX_EMBED_DEPTH")
        }
        val innerRec = rec.optJSONObject("record")
            ?: return CommunityEmbedModel.Placeholder("deleted", "Quoted record unavailable")
        val wrapperHider = rec.optJSONObject("contentHider")
            ?: rec.optJSONObject("moderation")
            ?: inheritedHiderObj
        return parseCommunityRecordView(
            rec = innerRec,
            nextDepth = safeNextDepth,
            allowWrapperUnwrap = false,
            inheritedHiderObj = wrapperHider,
        )
    }

    val recType = (rec.optNullableString("\$type") ?: rec.optNullableString("type") ?: "").lowercase(Locale.ROOT)
    if (recType.contains("viewnotfound") || recType.contains("notfound") || recType.contains("deleted")) {
        return CommunityEmbedModel.Placeholder("deleted", "Quoted post was deleted")
    }
    if (recType.contains("viewblocked") || recType.contains("blocked")) {
        return CommunityEmbedModel.Placeholder("blocked", "Quoted post is blocked")
    }
    if (recType.contains("viewdetached") || recType.contains("detached")) {
        return CommunityEmbedModel.Placeholder("detached", "Quoted post was detached")
    }
    if (recType.contains("truncated") || rec.optBoolean("depthCapped", false) || rec.optBoolean("embedTruncated", false)) {
        return CommunityEmbedModel.Placeholder("truncated", "Quoted post truncated at depth $BSKY_MAX_EMBED_DEPTH")
    }
    if (recType.contains("generatorview") || recType.contains("feed.defs")) {
        return parseFeedCard(rec)
    }
    if (recType.contains("listview") || recType.contains("graph.defs#list")) {
        return parseListCard(rec)
    }
    if (recType.contains("starterpack")) {
        return parseStarterPackCard(rec)
    }

    val author = rec.optJSONObject("author")
    val explicitValue = rec.optJSONObject("value")
    val nestedRecordObj = rec.optJSONObject("record")
    val valueObj = explicitValue ?: nestedRecordObj?.takeUnless { isRecordWithMediaJson(it) }
    val nestedEmbedObj = rec.optJSONObject("embed")
        ?: valueObj?.optJSONObject("embed")
        ?: rec.optJSONArray("embeds")?.optJSONObject(0)
        ?: valueObj?.optJSONArray("embeds")?.optJSONObject(0)
        ?: nestedRecordObj?.takeIf { isRecordWithMediaJson(it) }
    val nestedEmbed = if (nestedEmbedObj != null) {
        if (safeNextDepth >= BSKY_MAX_EMBED_DEPTH) {
            CommunityEmbedModel.Placeholder("truncated", "Nested quote capped at depth $BSKY_MAX_EMBED_DEPTH")
        } else {
            parseCommunityEmbedObject(nestedEmbedObj, safeNextDepth)
        }
    } else null

    val hiderObj = rec.optJSONObject("contentHider")
        ?: rec.optJSONObject("moderation")
        ?: inheritedHiderObj
    val hider = buildNormalizedContentHider(
        hiderObj = hiderObj,
        rec.opt("labels"),
        author?.opt("labels"),
        valueObj?.opt("labels"),
        inheritedHiderObj?.opt("labels"),
    )

    return CommunityEmbedModel.Quote(
        uri = rec.optNullableString("uri") ?: rec.optNullableString("id") ?: "",
        cid = rec.optNullableString("cid").orEmpty(),
        authorHandle = author?.optNullableString("handle") ?: rec.optNullableString("authorHandle") ?: "unknown",
        authorDisplayName = author?.optNullableString("displayName") ?: rec.optNullableString("authorDisplayName") ?: "",
        text = valueObj?.optNullableString("text") ?: rec.optNullableString("text") ?: rec.optNullableString("body") ?: "",
        nestedEmbed = nestedEmbed,
        contentHider = hider,
        truncated = nestedEmbed is CommunityEmbedModel.Placeholder && nestedEmbed.kind == "truncated",
    )
}

private fun parseFeedCard(obj: JSONObject): CommunityEmbedModel.Feed {
    val creator = obj.optJSONObject("creator")
    return CommunityEmbedModel.Feed(
        uri = obj.optNullableString("uri") ?: obj.optNullableString("id") ?: "",
        displayName = obj.optNullableString("displayName") ?: obj.optNullableString("name") ?: "Custom Feed",
        creatorHandle = creator?.optNullableString("handle") ?: obj.optNullableString("creatorHandle") ?: "",
        description = obj.optNullableString("description").orEmpty(),
        likeCount = obj.optInt("likeCount", obj.optInt("like_count", 0)),
    )
}

private fun parseListCard(obj: JSONObject): CommunityEmbedModel.ListCard {
    val creator = obj.optJSONObject("creator")
    return CommunityEmbedModel.ListCard(
        uri = obj.optNullableString("uri") ?: obj.optNullableString("id") ?: "",
        name = obj.optNullableString("name") ?: obj.optNullableString("displayName") ?: "List",
        purpose = obj.optNullableString("purpose") ?: "curatelist",
        creatorHandle = creator?.optNullableString("handle") ?: obj.optNullableString("creatorHandle") ?: "",
        description = obj.optNullableString("description").orEmpty(),
    )
}

private fun parseStarterPackCard(obj: JSONObject): CommunityEmbedModel.StarterPack {
    val creator = obj.optJSONObject("creator")
    val rec = obj.optJSONObject("record")
    return CommunityEmbedModel.StarterPack(
        uri = obj.optNullableString("uri") ?: obj.optNullableString("id") ?: "",
        name = rec?.optNullableString("name") ?: obj.optNullableString("name") ?: obj.optNullableString("displayName") ?: "Starter Pack",
        creatorHandle = creator?.optNullableString("handle") ?: obj.optNullableString("creatorHandle") ?: "",
        joinedCount = obj.optInt("joinedAllTimeCount", obj.optInt("joinedWeekCount", obj.optInt("joinedCount", 0))),
    )
}

private fun parseEmbedImagesArray(arr: JSONArray?): List<CommunityEmbedImage> {
    if (arr == null) return emptyList()
    return buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val thumb = o.optNullableString("thumb") ?: o.optNullableString("thumbUrl") ?: o.optNullableString("fullsize") ?: o.optNullableString("url") ?: continue
            val full = o.optNullableString("fullsize") ?: o.optNullableString("fullsizeUrl") ?: thumb
            if (!isSafeInChatBrowserUrl(thumb) && !isSafeInChatBrowserUrl(full)) continue
            add(
                CommunityEmbedImage(
                    thumbUrl = if (isSafeInChatBrowserUrl(thumb)) thumb else full,
                    fullsizeUrl = if (isSafeInChatBrowserUrl(full)) full else thumb,
                    alt = o.optNullableString("alt").orEmpty(),
                    aspectRatio = parseAspectRatio(o.optJSONObject("aspectRatio")),
                ),
            )
        }
    }
}

private fun parseAspectRatio(ar: JSONObject?): Float? {
    if (ar == null) return null
    val w = ar.optDouble("width", 0.0)
    val h = ar.optDouble("height", 0.0)
    if (w <= 0.0 || h <= 0.0 || w.isNaN() || h.isNaN()) return null
    return (w / h).toFloat().coerceIn(0.4f, 3.0f)
}

// ============================================================================
// Ozone ContentHider & PWI `!no-unauthenticated` Policy (`E16`)
// ============================================================================

@Immutable
data class CommunityPostPolicy(
    val effectiveHidden: Boolean,
    val effectiveNoOverride: Boolean,
    val canReveal: Boolean,
    val canCopy: Boolean,
    val canEmbed: Boolean,
    val canTranslate: Boolean,
    val reasonLabel: String,
    val attribution: String,
)

/**
 * Pure-JVM policy evaluator enforcing Ozone & PWI invariants (defense-in-depth alongside Rust):
 * - `!suspend`, `!takedown`, `!hide` ALWAYS force `effectiveHidden = true`, `effectiveNoOverride = true`,
 *   `canReveal = false` (ZERO "Show anyway" button).
 * - Soft warnings allow explicit reveal (`canReveal = true`).
 * - PWI `!no-unauthenticated` omits Copy / Embed / Translate for unauthenticated viewers.
 */
fun evaluateCommunityPostPolicy(
    post: CommunityPostItem,
    isAuthenticated: Boolean,
): CommunityPostPolicy {
    val hider = post.contentHider
    val hasForcedHardLabel = hider.labels.any { it.trim().lowercase(Locale.ROOT) in FORCED_NO_OVERRIDE_OZONE_LABELS }
    val effectiveNoOverride = hider.noOverride || hasForcedHardLabel
    val effectiveHidden = hider.hidden || effectiveNoOverride
    val canReveal = effectiveHidden && !effectiveNoOverride

    val pwiBlocked = !isAuthenticated && (post.pwiRestricted || post.pwiHidden)
    val canCopy = post.allowCopy && !pwiBlocked && !effectiveNoOverride
    val canEmbed = post.allowEmbed && !pwiBlocked && !effectiveNoOverride
    val canTranslate = post.allowTranslate && !pwiBlocked && !effectiveNoOverride

    val reason = hider.reason.trim().ifBlank {
        resolveOzoneHardLabelReason(hider.labels).ifBlank {
            val cleanedLabels = hider.labels.map { it.trim() }.filter { it.isNotEmpty() }
            when {
                cleanedLabels.isNotEmpty() -> cleanedLabels.joinToString(", ")
                effectiveHidden -> "Content Warning"
                else -> ""
            }
        }
    }

    return CommunityPostPolicy(
        effectiveHidden = effectiveHidden,
        effectiveNoOverride = effectiveNoOverride,
        canReveal = canReveal,
        canCopy = canCopy,
        canEmbed = canEmbed,
        canTranslate = canTranslate,
        reasonLabel = reason,
        attribution = hider.attribution,
    )
}

@Immutable
data class CommunityQuoteHiderPolicy(
    val effectiveHidden: Boolean,
    val effectiveNoOverride: Boolean,
    val canReveal: Boolean,
    val canOpenThread: Boolean,
    val shouldRenderBodyAndNestedEmbed: Boolean,
    val reasonLabel: String,
)

fun evaluateCommunityQuoteHider(
    quote: CommunityEmbedModel.Quote,
    revealed: Boolean = false,
): CommunityQuoteHiderPolicy {
    val hider = quote.contentHider
    val normalizedLabels = hider.labels.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
    val hasForcedHardLabel = normalizedLabels.any { it in FORCED_NO_OVERRIDE_OZONE_LABELS }
    val effectiveNoOverride = hider.noOverride || hasForcedHardLabel
    val effectiveHidden = hider.hidden || effectiveNoOverride
    val canReveal = effectiveHidden && !effectiveNoOverride
    val isCurrentlyHidden = effectiveHidden && (!revealed || effectiveNoOverride)
    val canOpenThread = !effectiveNoOverride && !isCurrentlyHidden && quote.uri.isNotBlank()
    val reason = hider.reason.trim().ifBlank {
        resolveOzoneHardLabelReason(hider.labels).ifBlank {
            val cleaned = hider.labels.map { it.trim() }.filter { it.isNotEmpty() }
            when {
                cleaned.isNotEmpty() -> cleaned.joinToString(", ")
                effectiveHidden -> "Quoted content hidden"
                else -> ""
            }
        }
    }
    return CommunityQuoteHiderPolicy(
        effectiveHidden = effectiveHidden,
        effectiveNoOverride = effectiveNoOverride,
        canReveal = canReveal,
        canOpenThread = canOpenThread,
        shouldRenderBodyAndNestedEmbed = !isCurrentlyHidden,
        reasonLabel = reason,
    )
}

// ============================================================================
// Grouped Notifications Aggregator
// ============================================================================

@Immutable
data class GroupedCommunityNotification(
    val id: String,
    val reason: String,
    val subjectUri: String?,
    val actors: List<String>,
    val previewText: String,
    val createdAt: String,
    val isRead: Boolean,
)

fun groupCommunityNotifications(items: List<CommunityNotificationItem>): List<GroupedCommunityNotification> {
    if (items.isEmpty()) return emptyList()
    val groupableReasons = setOf("like", "repost", "follow")
    val out = mutableListOf<GroupedCommunityNotification>()
    val indexByKey = HashMap<Pair<String, String?>, Int>()

    items.forEach { n ->
        val actorLabel = n.actorDisplayName.ifBlank { n.actorHandle.ifBlank { "Someone" } }
        val reasonNorm = n.reason.trim().lowercase(Locale.ROOT)
        if (reasonNorm in groupableReasons) {
            val key = reasonNorm to n.subjectUri
            val existingIdx = indexByKey[key]
            if (existingIdx != null) {
                val prev = out[existingIdx]
                val nextActors = if (actorLabel in prev.actors) prev.actors else prev.actors + actorLabel
                out[existingIdx] = prev.copy(
                    actors = nextActors,
                    isRead = prev.isRead && n.isRead,
                )
            } else {
                indexByKey[key] = out.size
                out += GroupedCommunityNotification(
                    id = n.id,
                    reason = reasonNorm,
                    subjectUri = n.subjectUri,
                    actors = listOf(actorLabel),
                    previewText = n.text,
                    createdAt = n.createdAt,
                    isRead = n.isRead,
                )
            }
        } else {
            out += GroupedCommunityNotification(
                id = n.id,
                reason = reasonNorm,
                subjectUri = n.subjectUri,
                actors = listOf(actorLabel),
                previewText = n.text,
                createdAt = n.createdAt,
                isRead = n.isRead,
            )
        }
    }
    return out
}

// ============================================================================
// Native Jetpack Compose Bluesky / ATProto Community Hub UI (`F25`)
// ============================================================================

private enum class CommunityTab(val labelZh: String, val labelEn: String) {
    FEED("动态", "Feed"),
    NOTIFICATIONS("通知", "Alerts"),
    SEARCH("搜索", "Search"),
    BOOKMARKS("收藏", "Saved"),
    LISTS("列表", "Lists"),
    BOT_STUDIO("机器人", "Bots"),
}

private data class CommunityImageLightbox(
    val url: String,
    val alt: String,
    val title: String,
)

private val communityImageHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
}

private const val MAX_COMMUNITY_IMAGE_BYTES = 16 * 1024 * 1024

private fun fetchBoundedCommunityImage(url: String): Result<ByteArray> = runCatching {
    require(isSafeInChatBrowserUrl(url)) { "Blocked non-HTTP(S) image URL" }
    val req = Request.Builder().url(url).get().build()
    communityImageHttpClient.newCall(req).execute().use { resp ->
        check(resp.isSuccessful) { "Image download failed (HTTP ${resp.code})" }
        val body = resp.body
        val stream = body.byteStream()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            check(total <= MAX_COMMUNITY_IMAGE_BYTES) { "Image exceeds 16 MiB limit" }
            out.write(buf, 0, read)
        }
        val bytes = out.toByteArray()
        check(bytes.isNotEmpty()) { "Downloaded image is empty" }
        bytes
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommunityHubScreen(
    state: TelegramUiState,
    isZh: Boolean,
    onBack: () -> Unit,
    onSelectThemeMode: (CommunityThemeMode) -> Unit,
    onRefreshFeeds: () -> Unit,
    onLoadFeed: (feedUri: String?, cursor: String?, append: Boolean, listId: String?) -> Unit,
    onLoadThread: (String) -> Unit,
    onCreatePost: (text: String, replyToUri: String?, quoteUri: String?, threadgate: String?, postgate: String?) -> Unit,
    onDeletePost: (String) -> Unit,
    onToggleLike: (String) -> Unit,
    onToggleRepost: (String) -> Unit,
    onToggleBookmark: (String) -> Unit,
    onRefreshNotifications: () -> Unit,
    onSearch: (String) -> Unit,
    onLoadProfile: (String) -> Unit,
    onToggleFollow: (String, Boolean) -> Unit,
    onRefreshBookmarks: () -> Unit,
    onRefreshLists: () -> Unit,
    onRefreshBots: () -> Unit,
    onReportContent: (postId: String, reasonType: String, reason: String) -> Unit,
    onChatWithBot: (CommunityBotIdentity) -> Unit,
    onOpenUrl: (String) -> Unit,
    onLoadServerMediaBlob: (String, Int, (Result<ByteArray>) -> Unit) -> Unit = { _, _, cb ->
        cb(Result.failure(IllegalStateException("Media blob loader unavailable")))
    },
    onShowToast: (String) -> Unit = {},
    onTranslatePost: (CommunityPostItem) -> Unit = {},
    onSelectCommunityTab: (String) -> Unit = {},
    onRefreshTrendingAndAlgoPrefs: () -> Unit = {},
    onUpdateCommunityAlgoPrefs: (CommunityAlgoPrefsUi) -> Unit = {},
) {
    val cs = state.communityState
    val colors = remember(cs.themeMode) { resolveCommunityColorScheme(cs.themeMode) }
    val reducedMotion = state.themeSettings.chatDetails.reducedMotion
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeTab by remember { mutableStateOf(CommunityTab.FEED) }
    var activeThreadUri by remember { mutableStateOf<String?>(null) }
    var activeProfileActor by remember { mutableStateOf<String?>(null) }
    var showComposer by remember { mutableStateOf(false) }
    var showAlgoPrefsDialog by remember { mutableStateOf(false) }
    var composerReplyUri by remember { mutableStateOf<String?>(null) }
    var composerQuoteUri by remember { mutableStateOf<String?>(null) }
    var reportTargetPostId by remember { mutableStateOf<String?>(null) }
    var lightboxImage by remember { mutableStateOf<CommunityImageLightbox?>(null) }
    var searchDraft by remember { mutableStateOf(cs.searchQuery) }
    val revealedPostUris = remember { mutableStateMapOf<String, Boolean>() }

    BackHandler {
        when {
            showAlgoPrefsDialog -> showAlgoPrefsDialog = false
            lightboxImage != null -> lightboxImage = null
            activeThreadUri != null -> activeThreadUri = null
            activeProfileActor != null -> activeProfileActor = null
            else -> onBack()
        }
    }

    val openThread: (String) -> Unit = { uri ->
        activeThreadUri = uri
        onLoadThread(uri)
    }

    val openProfile: (String) -> Unit = { actor ->
        activeProfileActor = actor
        onLoadProfile(actor)
    }

    val openExternalSafe: (String) -> Unit = { url ->
        if (isSafeInChatBrowserUrl(url)) {
            onOpenUrl(url)
        } else {
            onShowToast(if (isZh) "已拦截不安全的外部链接" else "Blocked unsafe external link")
        }
    }

    val copyToClipboard: (String) -> Unit = { txt ->
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("community", txt))
        }
        onShowToast(if (isZh) "已复制到剪贴板" else "Copied to clipboard")
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .testTag("community-hub-screen"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Top Bar with Back, Title, Live indicator, Algo-Prefs, Light/Dim/Dark switcher & Compose CTA
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(
                    onClick = {
                        when {
                            activeThreadUri != null -> activeThreadUri = null
                            activeProfileActor != null -> activeProfileActor = null
                            else -> onBack()
                        }
                    },
                ) {
                    TelegramIcon(TelegramGlyph.BACK, tint = colors.textPrimary, size = 20.dp)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = when {
                                activeThreadUri != null -> if (isZh) "帖子详情" else "Post Thread"
                                activeProfileActor != null -> "@${activeProfileActor!!.trimStart('@')}"
                                else -> if (isZh) "Bluesky 社区" else "Community"
                            },
                            color = colors.textPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // R13: Live refresh indicator on WS `community_event`
                        if (cs.liveEventCount > 0) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = Color(0xFF1F8F5F).copy(alpha = 0.16f),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        onRefreshFeeds()
                                        onLoadFeed(cs.activeFeedUri, null, false, null)
                                    }
                                    .testTag("community-live-event-indicator"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFF2ECC71)),
                                    )
                                    Text(
                                        text = if (isZh) "实时+${cs.liveEventCount}" else "Live +${cs.liveEventCount}",
                                        color = Color(0xFF2ECC71),
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = "ATProto · ${cs.activeTab.uppercase(Locale.ROOT)} · ${cs.themeMode.wire.uppercase(Locale.ROOT)}",
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                    )
                }

                // R13: Algo-Prefs Tuner Trigger
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(0.6.dp, colors.border),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable {
                            onRefreshTrendingAndAlgoPrefs()
                            showAlgoPrefsDialog = true
                        }
                        .testTag("community-algo-prefs-button"),
                ) {
                    Text(
                        text = if (isZh) "算法" else "Algo",
                        color = colors.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    )
                }

                // Independent Light / Dim / Dark Theme Switcher Pill
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(0.6.dp, colors.border),
                    modifier = Modifier.testTag("community-theme-switcher"),
                ) {
                    Row(modifier = Modifier.padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        CommunityThemeMode.entries.forEach { mode ->
                            val selected = cs.themeMode == mode
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (selected) colors.accent else Color.Transparent)
                                    .clickable { onSelectThemeMode(mode) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("community-theme-${mode.wire}"),
                            ) {
                                Text(
                                    text = when (mode) {
                                        CommunityThemeMode.LIGHT -> if (isZh) "浅" else "L"
                                        CommunityThemeMode.DIM -> if (isZh) "暮" else "D"
                                        CommunityThemeMode.DARK -> if (isZh) "暗" else "B"
                                    },
                                    color = if (selected) colors.onAccent else colors.textSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable {
                            composerReplyUri = null
                            composerQuoteUri = null
                            showComposer = true
                        }
                        .testTag("community-compose-button"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        TelegramIcon(TelegramGlyph.PLUS, tint = colors.onAccent, size = 14.dp)
                        Text(
                            text = if (isZh) "发帖" else "Post",
                            color = colors.onAccent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            HorizontalDivider(color = colors.border, thickness = 0.6.dp)

            if (activeThreadUri != null) {
                // Thread View
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    if (cs.activeThreadPosts.isEmpty()) {
                        item {
                            Text(
                                text = if (isZh) "正在加载帖子串…" else "Loading thread…",
                                color = colors.textSecondary,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(20.dp),
                            )
                        }
                    } else {
                        items(cs.activeThreadPosts, key = { "thr-${it.uri}" }) { post ->
                            val postKey = post.uri.ifBlank { post.id }
                            CommunityPostRow(
                                post = post,
                                colors = colors,
                                isZh = isZh,
                                isAuthenticated = state.isAuthenticated,
                                reducedMotion = reducedMotion,
                                revealed = revealedPostUris[post.uri] == true,
                                onReveal = { revealedPostUris[post.uri] = true },
                                onOpenThreadByUri = openThread,
                                onOpenProfile = openProfile,
                                onSearchTag = { tag ->
                                    activeThreadUri = null
                                    activeTab = CommunityTab.SEARCH
                                    searchDraft = "#$tag"
                                    onSearch("#$tag")
                                },
                                onOpenUrl = openExternalSafe,
                                onOpenImage = { img -> lightboxImage = CommunityImageLightbox(img.fullsizeUrl, img.alt, post.authorHandle) },
                                onReply = {
                                    composerReplyUri = post.uri
                                    composerQuoteUri = null
                                    showComposer = true
                                },
                                onQuote = {
                                    composerReplyUri = null
                                    composerQuoteUri = post.uri
                                    showComposer = true
                                },
                                onToggleLike = { onToggleLike(post.uri) },
                                onToggleRepost = { onToggleRepost(post.uri) },
                                onToggleBookmark = { onToggleBookmark(post.uri) },
                                onCopy = copyToClipboard,
                                onReport = { reportTargetPostId = post.id },
                                onDelete = { onDeletePost(post.uri) },
                                translatedText = cs.translatedTextByUri[postKey],
                                isTranslating = postKey in cs.translatingUris,
                                onTranslate = { onTranslatePost(post) },
                            )
                            HorizontalDivider(color = colors.border, thickness = 0.5.dp)
                        }
                    }
                }
            } else if (activeProfileActor != null) {
                // Actor Profile View
                val profile = cs.activeProfile
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    item {
                        Surface(
                            color = colors.surface,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    FlowerFruitPlushAvatar(
                                        seed = profile?.handle ?: activeProfileActor!!,
                                        size = 56.dp,
                                        isDark = colors.isDark,
                                        reducedMotion = reducedMotion,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = profile?.displayName?.ifBlank { profile.handle } ?: activeProfileActor!!,
                                            color = colors.textPrimary,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            text = "@${(profile?.handle ?: activeProfileActor!!).trimStart('@')}",
                                            color = colors.textSecondary,
                                            fontSize = 13.sp,
                                        )
                                        profile?.did?.takeIf { it.isNotBlank() }?.let { didText ->
                                            Text(
                                                text = didText,
                                                color = colors.textSecondary,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    if (profile != null) {
                                        Button(
                                            onClick = { onToggleFollow(profile.handle.ifBlank { profile.actor }, !profile.following) },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = if (profile.following) colors.surfaceElevated else colors.accent,
                                                contentColor = if (profile.following) colors.textPrimary else colors.onAccent,
                                            ),
                                            shape = RoundedCornerShape(999.dp),
                                        ) {
                                            Text(
                                                text = if (profile.following) (if (isZh) "已关注" else "Following") else (if (isZh) "关注" else "Follow"),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                }
                                profile?.description?.takeIf { it.isNotBlank() }?.let { descText ->
                                    Text(text = descText, color = colors.textPrimary, fontSize = 13.sp)
                                }
                                if (profile != null) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                        Text(
                                            text = "${profile.followersCount} ${if (isZh) "粉丝" else "Followers"}",
                                            color = colors.textSecondary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = "${profile.followsCount} ${if (isZh) "关注" else "Following"}",
                                            color = colors.textSecondary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = "${profile.postsCount} ${if (isZh) "帖子" else "Posts"}",
                                            color = colors.textSecondary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = colors.border, thickness = 0.6.dp)
                    }
                    items(cs.profilePosts, key = { "prof-${it.uri}" }) { post ->
                        val postKey = post.uri.ifBlank { post.id }
                        CommunityPostRow(
                            post = post,
                            colors = colors,
                            isZh = isZh,
                            isAuthenticated = state.isAuthenticated,
                            reducedMotion = reducedMotion,
                            revealed = revealedPostUris[post.uri] == true,
                            onReveal = { revealedPostUris[post.uri] = true },
                            onOpenThreadByUri = openThread,
                            onOpenProfile = openProfile,
                            onSearchTag = { tag ->
                                activeProfileActor = null
                                activeTab = CommunityTab.SEARCH
                                searchDraft = "#$tag"
                                onSearch("#$tag")
                            },
                            onOpenUrl = openExternalSafe,
                            onOpenImage = { img -> lightboxImage = CommunityImageLightbox(img.fullsizeUrl, img.alt, post.authorHandle) },
                            onReply = {
                                composerReplyUri = post.uri
                                composerQuoteUri = null
                                showComposer = true
                            },
                            onQuote = {
                                composerReplyUri = null
                                composerQuoteUri = post.uri
                                showComposer = true
                            },
                            onToggleLike = { onToggleLike(post.uri) },
                            onToggleRepost = { onToggleRepost(post.uri) },
                            onToggleBookmark = { onToggleBookmark(post.uri) },
                            onCopy = copyToClipboard,
                            onReport = { reportTargetPostId = post.id },
                            onDelete = { onDeletePost(post.uri) },
                            translatedText = cs.translatedTextByUri[postKey],
                            isTranslating = postKey in cs.translatingUris,
                            onTranslate = { onTranslatePost(post) },
                        )
                        HorizontalDivider(color = colors.border, thickness = 0.5.dp)
                    }
                }
            } else {
                // Primary 6-section tab strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surface)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CommunityTab.entries.forEach { tab ->
                        val selected = activeTab == tab
                        val badgeCount = if (tab == CommunityTab.NOTIFICATIONS && cs.unreadNotificationCount > 0) {
                            " (${cs.unreadNotificationCount})"
                        } else ""
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (selected) colors.accent else colors.surfaceElevated,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    activeTab = tab
                                    when (tab) {
                                        CommunityTab.FEED -> onLoadFeed(cs.activeFeedUri, null, false, null)
                                        CommunityTab.NOTIFICATIONS -> onRefreshNotifications()
                                        CommunityTab.BOOKMARKS -> onRefreshBookmarks()
                                        CommunityTab.LISTS -> onRefreshLists()
                                        CommunityTab.BOT_STUDIO -> onRefreshBots()
                                        CommunityTab.SEARCH -> Unit
                                    }
                                }
                                .testTag("community-tab-${tab.name.lowercase(Locale.ROOT)}"),
                        ) {
                            Text(
                                text = (if (isZh) tab.labelZh else tab.labelEn) + badgeCount,
                                color = if (selected) colors.onAccent else colors.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                HorizontalDivider(color = colors.border, thickness = 0.6.dp)

                if (cs.loading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colors.accent)
                }

                when (activeTab) {
                    CommunityTab.FEED -> {
                        // R13: Feed Mode Switcher (`discover` | `following` | `communities`)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.background)
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                "discover" to (if (isZh) "发现" else "Discover"),
                                "following" to (if (isZh) "关注" else "Following"),
                                "communities" to (if (isZh) "社区圈子" else "Communities"),
                            ).forEach { (tabWire, label) ->
                                val selected = cs.activeTab.equals(tabWire, ignoreCase = true)
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (selected) colors.accent else colors.surfaceElevated,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { onSelectCommunityTab(tabWire) }
                                        .testTag("community-feed-tab-$tabWire"),
                                ) {
                                    Text(
                                        text = label,
                                        color = if (selected) colors.onAccent else colors.textPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                    )
                                }
                            }
                            cs.savedFeeds.forEach { feed ->
                                CommunityFeedChip(
                                    label = feed.displayName,
                                    selected = cs.activeFeedUri == feed.uri,
                                    colors = colors,
                                    onClick = { onLoadFeed(feed.uri, null, false, null) },
                                )
                            }
                        }

                        // R13: Trending Topics Strip
                        if (state.communityTrending.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colors.surface)
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                                    .testTag("community-trending-strip"),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (isZh) "热门" else "Trending",
                                    color = colors.accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                state.communityTrending.forEach { trend ->
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = colors.surfaceElevated,
                                        border = BorderStroke(0.5.dp, colors.border),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .clickable {
                                                val uri = trend.postUri
                                                if (!uri.isNullOrBlank()) {
                                                    openThread(uri)
                                                } else {
                                                    activeTab = CommunityTab.SEARCH
                                                    searchDraft = trend.topic
                                                    onSearch(trend.topic)
                                                }
                                            },
                                    ) {
                                        Text(
                                            text = buildString {
                                                append("#")
                                                append(trend.displayName.trimStart('#'))
                                                if (trend.postCount > 0) append(" · ${trend.postCount}")
                                            },
                                            color = colors.textPrimary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = colors.border, thickness = 0.5.dp)

                        PullToRefreshBox(
                            isRefreshing = cs.loading,
                            onRefresh = {
                                onRefreshFeeds()
                                onLoadFeed(cs.activeFeedUri, null, false, null)
                            },
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        ) {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(bottom = 24.dp),
                            ) {
                                if (!cs.error.isNullOrBlank()) {
                                    item {
                                        Surface(
                                            color = colors.dangerBg,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(12.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text(
                                                    text = cs.error,
                                                    color = colors.dangerText,
                                                    fontSize = 12.sp,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                TextButton(onClick = { onLoadFeed(cs.activeFeedUri, null, false, null) }) {
                                                    Text(if (isZh) "重试" else "Retry", color = colors.dangerText)
                                                }
                                            }
                                        }
                                    }
                                }
                                if (cs.posts.isEmpty() && !cs.loading) {
                                    item {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(32.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = if (isZh) "暂无社区动态，下拉刷新或点击右上角发帖" else "No community posts yet. Pull to refresh or tap Post.",
                                                color = colors.textSecondary,
                                                fontSize = 13.sp,
                                            )
                                        }
                                    }
                                } else {
                                    items(cs.posts, key = { "feed-${it.uri}" }) { post ->
                                        val postKey = post.uri.ifBlank { post.id }
                                        CommunityPostRow(
                                            post = post,
                                            colors = colors,
                                            isZh = isZh,
                                            isAuthenticated = state.isAuthenticated,
                                            reducedMotion = reducedMotion,
                                            revealed = revealedPostUris[post.uri] == true,
                                            onReveal = { revealedPostUris[post.uri] = true },
                                            onOpenThreadByUri = openThread,
                                            onOpenProfile = openProfile,
                                            onSearchTag = { tag ->
                                                activeTab = CommunityTab.SEARCH
                                                searchDraft = "#$tag"
                                                onSearch("#$tag")
                                            },
                                            onOpenUrl = openExternalSafe,
                                            onOpenImage = { img -> lightboxImage = CommunityImageLightbox(img.fullsizeUrl, img.alt, post.authorHandle) },
                                            onReply = {
                                                composerReplyUri = post.uri
                                                composerQuoteUri = null
                                                showComposer = true
                                            },
                                            onQuote = {
                                                composerReplyUri = null
                                                composerQuoteUri = post.uri
                                                showComposer = true
                                            },
                                            onToggleLike = { onToggleLike(post.uri) },
                                            onToggleRepost = { onToggleRepost(post.uri) },
                                            onToggleBookmark = { onToggleBookmark(post.uri) },
                                            onCopy = copyToClipboard,
                                            onReport = { reportTargetPostId = post.id },
                                            onDelete = { onDeletePost(post.uri) },
                                            translatedText = cs.translatedTextByUri[postKey],
                                            isTranslating = postKey in cs.translatingUris,
                                            onTranslate = { onTranslatePost(post) },
                                        )
                                        HorizontalDivider(color = colors.border, thickness = 0.5.dp)
                                    }
                                    if (!cs.nextCursor.isNullOrBlank()) {
                                        item {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(14.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                OutlinedButton(
                                                    onClick = { onLoadFeed(cs.activeFeedUri, cs.nextCursor, true, null) },
                                                ) {
                                                    Text(if (isZh) "加载更多" else "Load More", color = colors.accent)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    CommunityTab.NOTIFICATIONS -> {
                        val grouped = remember(cs.notifications) { groupCommunityNotifications(cs.notifications) }
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (grouped.isEmpty()) {
                                item {
                                    Text(
                                        text = if (isZh) "暂无社区通知" else "No notifications yet",
                                        color = colors.textSecondary,
                                        fontSize = 13.sp,
                                        modifier = Modifier.padding(16.dp),
                                    )
                                }
                            } else {
                                items(grouped, key = { "grp-${it.id}" }) { grp ->
                                    val headline = buildString {
                                        val firstTwo = grp.actors.take(2).joinToString(", ")
                                        append(firstTwo)
                                        if (grp.actors.size > 2) {
                                            val more = grp.actors.size - 2
                                            append(if (isZh) " 等 $more 人" else " and $more others")
                                        }
                                        append(" ")
                                        append(
                                            when (grp.reason) {
                                                "like" -> if (isZh) "赞了你的帖子" else "liked your post"
                                                "repost" -> if (isZh) "转发了你的帖子" else "reposted your post"
                                                "follow" -> if (isZh) "关注了你" else "followed you"
                                                "reply" -> if (isZh) "回复了你" else "replied to you"
                                                "mention" -> if (isZh) "提到了你" else "mentioned you"
                                                "quote" -> if (isZh) "引用了你的帖子" else "quoted your post"
                                                else -> grp.reason
                                            },
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (grp.isRead) colors.surface else colors.surfaceElevated,
                                        border = BorderStroke(0.6.dp, colors.border),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .clickable {
                                                grp.subjectUri?.let(openThread)
                                            },
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text(text = headline, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                            if (grp.previewText.isNotBlank()) {
                                                Text(text = grp.previewText, color = colors.textSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            }
                                            if (grp.createdAt.isNotBlank()) {
                                                Text(text = grp.createdAt, color = colors.textSecondary, fontSize = 10.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    CommunityTab.SEARCH -> {
                        Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = searchDraft,
                                    onValueChange = { searchDraft = it },
                                    placeholder = { Text(if (isZh) "搜索帖子、#话题 或 @作者" else "Search posts, #tags or @handles", color = colors.textSecondary) },
                                    singleLine = true,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = colors.textPrimary,
                                        unfocusedTextColor = colors.textPrimary,
                                        focusedBorderColor = colors.accent,
                                        unfocusedBorderColor = colors.border,
                                    ),
                                    modifier = Modifier.weight(1f),
                                )
                                Button(
                                    onClick = { onSearch(searchDraft) },
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                                ) {
                                    Text(if (isZh) "搜索" else "Go")
                                }
                            }
                            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                items(cs.searchResults, key = { "srch-${it.uri}" }) { post ->
                                    val postKey = post.uri.ifBlank { post.id }
                                    CommunityPostRow(
                                        post = post,
                                        colors = colors,
                                        isZh = isZh,
                                        isAuthenticated = state.isAuthenticated,
                                        reducedMotion = reducedMotion,
                                        revealed = revealedPostUris[post.uri] == true,
                                        onReveal = { revealedPostUris[post.uri] = true },
                                        onOpenThreadByUri = openThread,
                                        onOpenProfile = openProfile,
                                        onSearchTag = { tag ->
                                            searchDraft = "#$tag"
                                            onSearch("#$tag")
                                        },
                                        onOpenUrl = openExternalSafe,
                                        onOpenImage = { img -> lightboxImage = CommunityImageLightbox(img.fullsizeUrl, img.alt, post.authorHandle) },
                                        onReply = {
                                            composerReplyUri = post.uri
                                            composerQuoteUri = null
                                            showComposer = true
                                        },
                                        onQuote = {
                                            composerReplyUri = null
                                            composerQuoteUri = post.uri
                                            showComposer = true
                                        },
                                        onToggleLike = { onToggleLike(post.uri) },
                                        onToggleRepost = { onToggleRepost(post.uri) },
                                        onToggleBookmark = { onToggleBookmark(post.uri) },
                                        onCopy = copyToClipboard,
                                        onReport = { reportTargetPostId = post.id },
                                        onDelete = { onDeletePost(post.uri) },
                                        translatedText = cs.translatedTextByUri[postKey],
                                        isTranslating = postKey in cs.translatingUris,
                                        onTranslate = { onTranslatePost(post) },
                                    )
                                    HorizontalDivider(color = colors.border, thickness = 0.5.dp)
                                }
                            }
                        }
                    }

                    CommunityTab.BOOKMARKS -> {
                        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            if (cs.bookmarks.isEmpty()) {
                                item {
                                    Text(
                                        text = if (isZh) "暂无收藏的社区帖子" else "No bookmarked posts yet",
                                        color = colors.textSecondary,
                                        fontSize = 13.sp,
                                        modifier = Modifier.padding(20.dp),
                                    )
                                }
                            } else {
                                items(cs.bookmarks, key = { "bm-${it.uri}" }) { post ->
                                    val postKey = post.uri.ifBlank { post.id }
                                    CommunityPostRow(
                                        post = post,
                                        colors = colors,
                                        isZh = isZh,
                                        isAuthenticated = state.isAuthenticated,
                                        reducedMotion = reducedMotion,
                                        revealed = revealedPostUris[post.uri] == true,
                                        onReveal = { revealedPostUris[post.uri] = true },
                                        onOpenThreadByUri = openThread,
                                        onOpenProfile = openProfile,
                                        onSearchTag = { tag ->
                                            activeTab = CommunityTab.SEARCH
                                            searchDraft = "#$tag"
                                            onSearch("#$tag")
                                        },
                                        onOpenUrl = openExternalSafe,
                                        onOpenImage = { img -> lightboxImage = CommunityImageLightbox(img.fullsizeUrl, img.alt, post.authorHandle) },
                                        onReply = {
                                            composerReplyUri = post.uri
                                            composerQuoteUri = null
                                            showComposer = true
                                        },
                                        onQuote = {
                                            composerReplyUri = null
                                            composerQuoteUri = post.uri
                                            showComposer = true
                                        },
                                        onToggleLike = { onToggleLike(post.uri) },
                                        onToggleRepost = { onToggleRepost(post.uri) },
                                        onToggleBookmark = { onToggleBookmark(post.uri) },
                                        onCopy = copyToClipboard,
                                        onReport = { reportTargetPostId = post.id },
                                        onDelete = { onDeletePost(post.uri) },
                                        translatedText = cs.translatedTextByUri[postKey],
                                        isTranslating = postKey in cs.translatingUris,
                                        onTranslate = { onTranslatePost(post) },
                                    )
                                    HorizontalDivider(color = colors.border, thickness = 0.5.dp)
                                }
                            }
                        }
                    }

                    CommunityTab.LISTS -> {
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (cs.lists.isEmpty()) {
                                item {
                                    Text(
                                        text = if (isZh) "暂无精选列表或审核列表" else "No curated or moderation lists yet",
                                        color = colors.textSecondary,
                                        fontSize = 13.sp,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                            } else {
                                items(cs.lists, key = { "lst-${it.id}" }) { lst ->
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = colors.surface,
                                        border = BorderStroke(0.6.dp, colors.border),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .clickable {
                                                activeTab = CommunityTab.FEED
                                                onLoadFeed(null, null, false, lst.id)
                                            },
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(text = lst.name, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                                Text(
                                                    text = "${lst.memberCount} ${if (isZh) "成员" else "members"}",
                                                    color = colors.accent,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                            }
                                            if (lst.creatorHandle.isNotBlank()) {
                                                Text(text = "@${lst.creatorHandle} · ${lst.purpose}", color = colors.textSecondary, fontSize = 11.sp)
                                            }
                                            if (lst.description.isNotBlank()) {
                                                Text(text = lst.description, color = colors.textSecondary, fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    CommunityTab.BOT_STUDIO -> {
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            item {
                                Text(
                                    text = if (isZh) "ATProto 社区智能体身份 (${cs.bots.size})" else "AI Bots as ATProto Citizens (${cs.bots.size})",
                                    color = colors.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            if (cs.bots.isEmpty()) {
                                item {
                                    Text(
                                        text = if (isZh) "当前暂无可对话的社区智能体" else "No community bot citizens synced yet",
                                        color = colors.textSecondary,
                                        fontSize = 13.sp,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                            } else {
                                items(cs.bots, key = { "cbot-${it.id}" }) { bot ->
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = colors.surface,
                                        border = BorderStroke(0.6.dp, colors.border),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            FlowerFruitPlushAvatar(
                                                seed = bot.handle.ifBlank { bot.id },
                                                shape = bot.avatarShape,
                                                colorName = bot.avatarColor,
                                                size = 46.dp,
                                                isDark = colors.isDark,
                                                reducedMotion = reducedMotion,
                                                showActiveDot = true,
                                            )
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(
                                                    text = bot.displayName,
                                                    color = colors.textPrimary,
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                                Text(
                                                    text = "@${bot.handle.trimStart('@')}",
                                                    color = colors.accent,
                                                    fontSize = 12.sp,
                                                )
                                                if (bot.did.isNotBlank()) {
                                                    Text(
                                                        text = bot.did,
                                                        color = colors.textSecondary,
                                                        fontSize = 10.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                                if (bot.description.isNotBlank()) {
                                                    Text(
                                                        text = bot.description,
                                                        color = colors.textSecondary,
                                                        fontSize = 12.sp,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                            Button(
                                                onClick = { onChatWithBot(bot) },
                                                colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                                                shape = RoundedCornerShape(999.dp),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                modifier = Modifier.testTag("community-chat-bot-${bot.id}"),
                                            ) {
                                                Text(if (isZh) "对话" else "Chat with Bot", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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

        // Composer Sheet with Threadgate & Postgate controls
        CommunityPostComposerSheet(
            visible = showComposer,
            colors = colors,
            isZh = isZh,
            replyToUri = composerReplyUri,
            quoteUri = composerQuoteUri,
            onDismiss = { showComposer = false },
            onSubmit = { text, threadgate, postgate ->
                onCreatePost(text, composerReplyUri, composerQuoteUri, threadgate, postgate)
                showComposer = false
            },
        )

        // R13: Community Algorithm Preferences Tuner Sheet
        if (showAlgoPrefsDialog) {
            val curPrefs = state.communityAlgoPrefs
            var recency by remember(curPrefs) { mutableStateOf(curPrefs.recencyWeight) }
            var engagement by remember(curPrefs) { mutableStateOf(curPrefs.engagementWeight) }
            var followingBoost by remember(curPrefs) { mutableStateOf(curPrefs.followingBoost) }
            var hideBots by remember(curPrefs) { mutableStateOf(curPrefs.hideBots) }
            var hideReposts by remember(curPrefs) { mutableStateOf(curPrefs.hideReposts) }
            var mutedDraft by remember(curPrefs) { mutableStateOf(curPrefs.mutedKeywords.joinToString(", ")) }
            AlertDialog(
                onDismissRequest = { showAlgoPrefsDialog = false },
                containerColor = colors.surface,
                titleContentColor = colors.textPrimary,
                textContentColor = colors.textPrimary,
                modifier = Modifier.testTag("community-algo-prefs-dialog"),
                title = {
                    Text(
                        text = if (isZh) "推荐算法偏好调校" else "Feed Algorithm Preferences",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = (if (isZh) "时效权重：" else "Recency: ") + "${(recency * 100).toInt()}%",
                            color = colors.textPrimary,
                            fontSize = 12.sp,
                        )
                        Slider(value = recency, onValueChange = { recency = it }, valueRange = 0f..1f)
                        Text(
                            text = (if (isZh) "互动权重：" else "Engagement: ") + "${(engagement * 100).toInt()}%",
                            color = colors.textPrimary,
                            fontSize = 12.sp,
                        )
                        Slider(value = engagement, onValueChange = { engagement = it }, valueRange = 0f..1f)
                        Text(
                            text = (if (isZh) "关注加权：" else "Following Boost: ") + "${(followingBoost * 100).toInt()}%",
                            color = colors.textPrimary,
                            fontSize = 12.sp,
                        )
                        Slider(value = followingBoost, onValueChange = { followingBoost = it }, valueRange = 0f..1f)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (isZh) "隐藏机器人动态" else "Hide Bot Posts", color = colors.textPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Switch(checked = hideBots, onCheckedChange = { hideBots = it })
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (isZh) "隐藏转发帖" else "Hide Reposts", color = colors.textPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Switch(checked = hideReposts, onCheckedChange = { hideReposts = it })
                        }
                        OutlinedTextField(
                            value = mutedDraft,
                            onValueChange = { mutedDraft = it },
                            label = { Text(if (isZh) "屏蔽关键词（逗号分隔）" else "Muted keywords (comma-separated)", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val mutedList = mutedDraft.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                            onUpdateCommunityAlgoPrefs(
                                curPrefs.copy(
                                    recencyWeight = recency,
                                    engagementWeight = engagement,
                                    followingBoost = followingBoost,
                                    hideBots = hideBots,
                                    hideReposts = hideReposts,
                                    mutedKeywords = mutedList,
                                ),
                            )
                            showAlgoPrefsDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                    ) {
                        Text(if (isZh) "保存偏好" else "Save")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showAlgoPrefsDialog = false }) {
                        Text(if (isZh) "取消" else "Cancel", color = colors.textSecondary)
                    }
                },
            )
        }

        // Moderation Report Dialog
        reportTargetPostId?.let { targetId ->
            CommunityModReportDialog(
                colors = colors,
                isZh = isZh,
                onDismiss = { reportTargetPostId = null },
                onSubmit = { reasonType, note ->
                    onReportContent(targetId, reasonType, note)
                    reportTargetPostId = null
                },
            )
        }

        // Zoomable Lightbox hosted directly via AndroidMediaViewer with safe HTTP(S)-only bounded OkHttp loader
        lightboxImage?.let { img ->
            val syntheticMsg = remember(img) {
                ChatMessage(
                    id = "community-img-${img.url.hashCode()}",
                    conversationId = "community",
                    text = img.alt,
                    contentType = "photo",
                    mediaFileName = "community_${img.title.replace(Regex("[^A-Za-z0-9._-]"), "_")}.jpg",
                    mediaBlobId = img.url,
                    mediaMimeType = "image/jpeg",
                    outgoing = false,
                    time = "",
                )
            }
            AndroidMediaViewer(
                message = syntheticMsg,
                onLoadBlob = { blobId, sizeBytes, cb ->
                    if (isSafeInChatBrowserUrl(blobId)) {
                        scope.launch {
                            val res = withContext(Dispatchers.IO) { fetchBoundedCommunityImage(blobId) }
                            cb(res)
                        }
                    } else if (!blobId.contains("://")) {
                        onLoadServerMediaBlob(blobId, sizeBytes, cb)
                    } else {
                        cb(Result.failure(IllegalArgumentException("Unsupported image URL scheme")))
                    }
                },
                onClose = { lightboxImage = null },
                onToast = onShowToast,
            )
        }
    }
}

@Composable
private fun CommunityFeedChip(
    label: String,
    selected: Boolean,
    colors: CommunityColorScheme,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (selected) colors.accent else colors.surface,
        border = BorderStroke(0.6.dp, if (selected) colors.accent else colors.border),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            color = if (selected) colors.onAccent else colors.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun CommunityPostRow(
    post: CommunityPostItem,
    colors: CommunityColorScheme,
    isZh: Boolean,
    isAuthenticated: Boolean,
    reducedMotion: Boolean,
    revealed: Boolean,
    onReveal: () -> Unit,
    onOpenThreadByUri: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
    onSearchTag: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenImage: (CommunityEmbedImage) -> Unit,
    onReply: () -> Unit,
    onQuote: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleRepost: () -> Unit,
    onToggleBookmark: () -> Unit,
    onCopy: (String) -> Unit,
    onReport: () -> Unit,
    onDelete: () -> Unit,
    translatedText: String? = null,
    isTranslating: Boolean = false,
    onTranslate: () -> Unit = {},
) {
    val policy = remember(post, isAuthenticated) { evaluateCommunityPostPolicy(post, isAuthenticated) }
    val embed = remember(post.embedJson) { parseCommunityEmbed(post.embedJson, depth = 0) }
    val spans = remember(post.text, post.facetsJson) { parseCommunityRichTextSpans(post.text, post.facetsJson) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !policy.effectiveNoOverride && post.uri.isNotBlank()) { onOpenThreadByUri(post.uri) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 42dp Flower & Fruit Plush Avatar Gutter
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .clickable { if (post.authorHandle.isNotBlank()) onOpenProfile(post.authorHandle) },
        ) {
            FlowerFruitPlushAvatar(
                seed = post.authorHandle.ifBlank { post.authorDid.ifBlank { post.id } },
                size = 42.dp,
                isDark = colors.isDark,
                reducedMotion = reducedMotion,
                showActiveDot = post.authorIsBot,
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Author Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = post.authorDisplayName.ifBlank { post.authorHandle.ifBlank { "Member" } },
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable {
                        if (post.authorHandle.isNotBlank()) onOpenProfile(post.authorHandle)
                    },
                )
                if (post.authorIsBot || post.botUserId != null || !post.botAttributionTag.isNullOrBlank()) {
                    val botBadgeText = post.botAttributionTag?.takeIf { it.isNotBlank() }
                        ?: post.botUserId?.let { "b:$it" }
                        ?: "BOT"
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = colors.accent.copy(alpha = 0.16f),
                        modifier = Modifier.testTag("community-bot-badge-${post.id}"),
                    ) {
                        Text(
                            text = botBadgeText,
                            color = colors.accent,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                }
                Text(
                    text = "@${post.authorHandle.trimStart('@')}",
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (post.createdAt.isNotBlank()) {
                    Text(
                        text = post.createdAt.take(16),
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
            }

            // Ozone ContentHider Gate (`E16`)
            if (policy.effectiveHidden && (!revealed || policy.effectiveNoOverride)) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (policy.effectiveNoOverride) colors.dangerBg else colors.warningBg,
                    border = BorderStroke(0.6.dp, colors.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(if (policy.effectiveNoOverride) "ozone-hider-no-override-${post.id}" else "ozone-hider-soft-${post.id}"),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = policy.reasonLabel.ifBlank { if (isZh) "敏感内容已隐藏" else "Content Hidden" },
                                color = if (policy.effectiveNoOverride) colors.dangerText else colors.warningText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (policy.attribution.isNotBlank()) {
                                Text(
                                    text = policy.attribution,
                                    color = if (policy.effectiveNoOverride) colors.dangerText else colors.warningText,
                                    fontSize = 11.sp,
                                )
                            }
                            if (policy.effectiveNoOverride) {
                                Text(
                                    text = if (isZh) "此内容受平台强制规则限制，无法展开查看。" else "Enforced moderation action. This content cannot be revealed.",
                                    color = colors.dangerText,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                        // STRICT INVARIANT: ZERO "Show anyway" control when effectiveNoOverride == true!
                        if (policy.canReveal) {
                            TextButton(
                                onClick = onReveal,
                                modifier = Modifier.testTag("ozone-show-anyway-${post.id}"),
                            ) {
                                Text(
                                    text = if (isZh) "仍然显示" else "Show anyway",
                                    color = colors.warningText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            } else {
                // RichText Faceted Body
                if (post.text.isNotBlank()) {
                    val annotated = remember(post.text, spans, colors.accent, onOpenProfile, onSearchTag, onOpenUrl) {
                        buildAnnotatedString {
                            append(post.text)
                            val linkStyles = TextLinkStyles(
                                style = SpanStyle(color = colors.accent, fontWeight = FontWeight.Medium),
                            )
                            spans.forEach { s ->
                                addLink(
                                    clickable = LinkAnnotation.Clickable(
                                        tag = "${s.kind.name}:${s.target}",
                                        styles = linkStyles,
                                        linkInteractionListener = {
                                            when (s.kind) {
                                                CommunityFacetKind.MENTION -> onOpenProfile(s.target)
                                                CommunityFacetKind.TAG -> onSearchTag(s.target)
                                                CommunityFacetKind.LINK -> onOpenUrl(s.target)
                                            }
                                        },
                                    ),
                                    start = s.startChar,
                                    end = s.endChar,
                                )
                            }
                        }
                    }
                    Text(
                        text = annotated,
                        style = TextStyle(color = colors.textPrimary, fontSize = 14.sp, lineHeight = 20.sp),
                        modifier = Modifier.clickable(enabled = !policy.effectiveNoOverride && post.uri.isNotBlank()) {
                            onOpenThreadByUri(post.uri)
                        },
                    )
                }

                if (!translatedText.isNullOrBlank() && policy.canTranslate) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colors.surfaceElevated,
                        border = BorderStroke(0.6.dp, colors.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("community-post-translation-${post.id}"),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = if (isZh) "译文" else "Translated",
                                color = colors.accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = translatedText,
                                color = colors.textPrimary,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                            )
                        }
                    }
                }

                // All 10 ATProto Embeds
                embed?.let { model ->
                    CommunityEmbedView(
                        embed = model,
                        colors = colors,
                        isZh = isZh,
                        onOpenUrl = onOpenUrl,
                        onOpenImage = onOpenImage,
                        onOpenThread = { uri -> if (uri.isNotBlank()) onOpenThreadByUri(uri) },
                        onOpenProfile = onOpenProfile,
                    )
                }

                // Action Row (Copy / Embed / Translate strictly gated by PWI policy!)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CommunityActionChip(
                        label = "${if (isZh) "回复" else "Reply"} ${post.replyCount.takeIf { it > 0 } ?: ""}".trim(),
                        color = colors.textSecondary,
                        onClick = onReply,
                    )
                    CommunityActionChip(
                        label = "${if (isZh) "转发" else "Repost"} ${post.repostCount.takeIf { it > 0 } ?: ""}".trim(),
                        color = if (post.reposted) colors.repost else colors.textSecondary,
                        onClick = onToggleRepost,
                    )
                    CommunityActionChip(
                        label = "${if (isZh) "赞" else "Like"} ${post.likeCount.takeIf { it > 0 } ?: ""}".trim(),
                        color = if (post.liked) colors.like else colors.textSecondary,
                        onClick = onToggleLike,
                    )
                    CommunityActionChip(
                        label = if (post.bookmarked) (if (isZh) "已收藏" else "Saved") else (if (isZh) "收藏" else "Save"),
                        color = if (post.bookmarked) colors.accent else colors.textSecondary,
                        onClick = onToggleBookmark,
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (policy.canEmbed) {
                        CommunityActionChip(
                            label = if (isZh) "引用" else "Quote",
                            color = colors.textSecondary,
                            onClick = onQuote,
                        )
                    }
                    if (policy.canCopy && post.text.isNotBlank()) {
                        CommunityActionChip(
                            label = if (isZh) "复制" else "Copy",
                            color = colors.textSecondary,
                            onClick = { onCopy(post.text) },
                        )
                    }
                    if (policy.canTranslate && post.text.isNotBlank()) {
                        val translateLabel = when {
                            isTranslating -> if (isZh) "翻译中…" else "Translating…"
                            !translatedText.isNullOrBlank() -> if (isZh) "隐藏译文" else "Hide translation"
                            else -> if (isZh) "翻译" else "Translate"
                        }
                        CommunityActionChip(
                            label = translateLabel,
                            color = if (!translatedText.isNullOrBlank()) colors.accent else colors.textSecondary,
                            onClick = { if (!isTranslating) onTranslate() },
                        )
                    }
                    CommunityActionChip(
                        label = if (isZh) "举报" else "Report",
                        color = colors.textSecondary,
                        onClick = onReport,
                    )
                    CommunityActionChip(
                        label = if (isZh) "删除" else "Delete",
                        color = colors.dangerText,
                        onClick = onDelete,
                    )
                }
            }
        }
    }
}

@Composable
private fun CommunityActionChip(
    label: String,
    color: Color,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        color = color,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 3.dp),
    )
}

@Composable
private fun CommunityEmbedView(
    embed: CommunityEmbedModel,
    colors: CommunityColorScheme,
    isZh: Boolean,
    onOpenUrl: (String) -> Unit,
    onOpenImage: (CommunityEmbedImage) -> Unit,
    onOpenThread: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
) {
    when (embed) {
        is CommunityEmbedModel.Images -> {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val rows = embed.images.chunked(2)
                rows.forEach { rowImgs ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        rowImgs.forEach { img ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = colors.surfaceElevated,
                                border = BorderStroke(0.6.dp, colors.border),
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(img.aspectRatio ?: 1.45f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onOpenImage(img) },
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    Column(
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .padding(10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        TelegramIcon(TelegramGlyph.MEDIA_PHOTO, tint = colors.accent, size = 24.dp)
                                        Text(
                                            text = if (isZh) "点击放大查看" else "Tap to zoom",
                                            color = colors.textSecondary,
                                            fontSize = 11.sp,
                                        )
                                    }
                                    if (img.alt.isNotBlank()) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = Color.Black.copy(alpha = 0.72f),
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .padding(6.dp),
                                        ) {
                                            Text(
                                                text = "ALT",
                                                color = Color.White,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        is CommunityEmbedModel.Gallery -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surface,
                border = BorderStroke(0.6.dp, colors.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "${embed.title} (${embed.items.size})",
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        embed.items.forEachIndexed { idx, img ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = colors.surfaceElevated,
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onOpenImage(img) },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("#${idx + 1}", color = colors.accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        is CommunityEmbedModel.External -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surface,
                border = BorderStroke(0.6.dp, colors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = embed.uri.isNotBlank()) { onOpenUrl(embed.uri) },
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TelegramIcon(TelegramGlyph.LINK_CHAIN, tint = colors.accent, size = 14.dp)
                        Text(
                            text = if (embed.isGif) "GIF" else (embed.uri.removePrefix("https://").removePrefix("http://").substringBefore("/")),
                            color = colors.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                    Text(
                        text = embed.title,
                        color = colors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (embed.description.isNotBlank()) {
                        Text(
                            text = embed.description,
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        is CommunityEmbedModel.Video -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surfaceElevated,
                border = BorderStroke(0.6.dp, colors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = !embed.playlistUrl.isNullOrBlank()) {
                        embed.playlistUrl?.let(onOpenUrl)
                    },
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(colors.accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        TelegramIcon(TelegramGlyph.PLAY, tint = colors.onAccent, size = 18.dp)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isZh) "视频动态" else "Video Post",
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (embed.alt.isNotBlank()) {
                            Text(text = embed.alt, color = colors.textSecondary, fontSize = 11.sp, maxLines = 2)
                        }
                    }
                }
            }
        }

        is CommunityEmbedModel.Quote -> {
            var quoteRevealed by remember(embed.uri, embed.cid) { mutableStateOf(false) }
            val quotePolicy = remember(embed, quoteRevealed) { evaluateCommunityQuoteHider(embed, quoteRevealed) }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surface,
                border = BorderStroke(0.75.dp, colors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = quotePolicy.canOpenThread) { onOpenThread(embed.uri) },
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "${embed.authorDisplayName.ifBlank { embed.authorHandle }} · @${embed.authorHandle.trimStart('@')}",
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!quotePolicy.shouldRenderBodyAndNestedEmbed) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (quotePolicy.effectiveNoOverride) colors.dangerBg else colors.warningBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(
                                    if (quotePolicy.effectiveNoOverride) {
                                        "ozone-quote-no-override-${embed.cid.ifBlank { embed.uri }}"
                                    } else {
                                        "ozone-quote-soft-${embed.cid.ifBlank { embed.uri }}"
                                    },
                                ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = quotePolicy.reasonLabel.ifBlank {
                                        if (isZh) "引用内容已隐藏" else "Quoted content hidden"
                                    },
                                    color = if (quotePolicy.effectiveNoOverride) colors.dangerText else colors.warningText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                )
                                // STRICT INVARIANT: ZERO "Show anyway" button when effectiveNoOverride == true!
                                if (quotePolicy.canReveal) {
                                    TextButton(onClick = { quoteRevealed = true }) {
                                        Text(
                                            text = if (isZh) "仍然显示" else "Show anyway",
                                            color = colors.warningText,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        if (embed.text.isNotBlank()) {
                            Text(
                                text = embed.text,
                                color = colors.textPrimary,
                                fontSize = 13.sp,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        embed.nestedEmbed?.let { nested ->
                            CommunityEmbedView(nested, colors, isZh, onOpenUrl, onOpenImage, onOpenThread, onOpenProfile)
                        }
                    }
                }
            }
        }

        is CommunityEmbedModel.RecordWithMedia -> {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CommunityEmbedView(embed.media, colors, isZh, onOpenUrl, onOpenImage, onOpenThread, onOpenProfile)
                CommunityEmbedView(embed.record, colors, isZh, onOpenUrl, onOpenImage, onOpenThread, onOpenProfile)
            }
        }

        is CommunityEmbedModel.Feed -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surface,
                border = BorderStroke(0.6.dp, colors.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(text = if (isZh) "自定义信息流 · ${embed.displayName}" else "Feed · ${embed.displayName}", color = colors.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    if (embed.creatorHandle.isNotBlank()) {
                        Text(text = "by @${embed.creatorHandle} · ${embed.likeCount} likes", color = colors.textSecondary, fontSize = 11.sp)
                    }
                    if (embed.description.isNotBlank()) {
                        Text(text = embed.description, color = colors.textSecondary, fontSize = 12.sp, maxLines = 2)
                    }
                }
            }
        }

        is CommunityEmbedModel.ListCard -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surface,
                border = BorderStroke(0.6.dp, colors.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(text = if (isZh) "列表 · ${embed.name}" else "List · ${embed.name}", color = colors.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(text = "${embed.purpose} · @${embed.creatorHandle}", color = colors.textSecondary, fontSize = 11.sp)
                    if (embed.description.isNotBlank()) {
                        Text(text = embed.description, color = colors.textSecondary, fontSize = 12.sp, maxLines = 2)
                    }
                }
            }
        }

        is CommunityEmbedModel.StarterPack -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surface,
                border = BorderStroke(0.6.dp, colors.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(text = if (isZh) "新手推荐包 · ${embed.name}" else "Starter Pack · ${embed.name}", color = colors.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(text = "@${embed.creatorHandle} · ${embed.joinedCount} joined", color = colors.textSecondary, fontSize = 11.sp)
                }
            }
        }

        is CommunityEmbedModel.Placeholder -> {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.surfaceElevated,
                border = BorderStroke(0.5.dp, colors.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = embed.message.ifBlank { "[${embed.kind}]" },
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }
    }
}

@Composable
private fun CommunityPostComposerSheet(
    visible: Boolean,
    colors: CommunityColorScheme,
    isZh: Boolean,
    replyToUri: String?,
    quoteUri: String?,
    onDismiss: () -> Unit,
    onSubmit: (text: String, threadgate: String?, postgate: String?) -> Unit,
) {
    var draft by remember(visible) { mutableStateOf("") }
    var threadgate by remember(visible) { mutableStateOf("everyone") }
    var disableQuotes by remember(visible) { mutableStateOf(false) }

    TelegramBottomSheet(visible = visible, onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when {
                        !replyToUri.isNullOrBlank() -> if (isZh) "回复帖子" else "Reply to Post"
                        !quoteUri.isNullOrBlank() -> if (isZh) "引用发帖" else "Quote Post"
                        else -> if (isZh) "发布新帖" else "New Community Post"
                    },
                    color = colors.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "${draft.length}/300",
                    color = if (draft.length > 300) colors.dangerText else colors.textSecondary,
                    fontSize = 12.sp,
                )
            }

            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text(if (isZh) "分享想法… 支持 @提及 与 #话题" else "What's happening? Use @mention or #tag") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
            )

            // Quick @ and # insert chips
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { draft += if (draft.isEmpty() || draft.endsWith(" ")) "@" else " @" }) {
                    Text("@mention", fontSize = 11.sp)
                }
                OutlinedButton(onClick = { draft += if (draft.isEmpty() || draft.endsWith(" ")) "#" else " #" }) {
                    Text("#tag", fontSize = 11.sp)
                }
            }

            // Threadgate selector
            Text(
                text = if (isZh) "回复权限 (Threadgate)" else "Who can reply (Threadgate)",
                color = colors.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    "everyone" to (if (isZh) "所有人" else "Everyone"),
                    "following" to (if (isZh) "我关注的" else "Following"),
                    "mentioned" to (if (isZh) "被提及者" else "Mentioned"),
                    "nobody" to (if (isZh) "禁止回复" else "Nobody"),
                ).forEach { (wire, label) ->
                    val active = threadgate == wire
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (active) colors.accent else colors.surfaceElevated,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { threadgate = wire },
                    ) {
                        Text(
                            text = label,
                            color = if (active) colors.onAccent else colors.textPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            // Postgate toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isZh) "禁止他人引用此帖 (Postgate)" else "Disable quote posts (Postgate)",
                    color = colors.textPrimary,
                    fontSize = 12.sp,
                )
                TextButton(onClick = { disableQuotes = !disableQuotes }) {
                    Text(
                        text = if (disableQuotes) (if (isZh) "已禁止" else "Disabled") else (if (isZh) "允许引用" else "Allowed"),
                        color = colors.accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(if (isZh) "取消" else "Cancel")
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = draft.isNotBlank() && draft.length <= 300,
                    onClick = {
                        onSubmit(
                            draft.trim(),
                            if (threadgate == "everyone") null else threadgate,
                            if (disableQuotes) "disable_quotes" else null,
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                ) {
                    Text(if (isZh) "发布" else "Publish")
                }
            }
        }
    }
}

@Composable
private fun CommunityModReportDialog(
    colors: CommunityColorScheme,
    isZh: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (reasonType: String, note: String) -> Unit,
) {
    var selectedReason by remember { mutableStateOf("spam") }
    var note by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textPrimary,
        title = { Text(if (isZh) "举报社区内容" else "Report Content") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "spam" to (if (isZh) "垃圾信息" else "Spam"),
                    "abuse" to (if (isZh) "骚扰或违规" else "Abuse / Harassment"),
                    "misleading" to (if (isZh) "误导信息" else "Misleading"),
                    "other" to (if (isZh) "其他原因" else "Other"),
                ).forEach { (wire, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selectedReason == wire) colors.accent.copy(alpha = 0.16f) else Color.Transparent)
                            .clickable { selectedReason = wire }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, color = colors.textPrimary, fontSize = 13.sp)
                    }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(if (isZh) "补充说明（可选）" else "Details (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(selectedReason, note.trim()) },
                colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
            ) {
                Text(if (isZh) "提交举报" else "Submit Report")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(if (isZh) "取消" else "Cancel") }
        },
    )
}

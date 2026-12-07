package com.ombhrum.fabushi.telegram

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

enum class TelegramThemePreset(val wire: String, val label: String, val isDark: Boolean) {
    APPLE_DAY("apple_day", "Apple 明亮", false),
    APPLE_NIGHT("apple_night", "Apple 深色", true),
    APPLE_TINTED("apple_tinted", "Apple 靛蓝深色", true),
    DAY_BLUE("day_blue", "经典蓝 (日间)", false),
    NIGHT("night", "深夜模式", true),
    NIGHT_TINTED("night_tinted", "深海蓝调", true),
    CLASSIC_GREEN("classic_green", "经典翠绿", false),
    CUSTOM_ACCENT("custom_accent", "自定义主题色", false),
}

enum class TelegramWallpaperStyle(val wire: String, val label: String) {
    DOODLE_CLASSIC("doodle_classic", "经典几何涂鸦"),
    OCEAN_MIST("ocean_mist", "晴空蔚蓝渐变"),
    AURORA_NIGHT("aurora_night", "极光星云深邃"),
    LOTUS_GOLD("lotus_gold", "琉璃金莲禅韵"),
    FOREST_ZEN("forest_zen", "竹林松风护眼"),
    SOLID_MINIMAL("solid_minimal", "极简纯色"),
}

/** Desktop v1.6.6 canonical 8 accent swatches. */
val DesktopV166AccentSwatches: List<Long> = listOf(
    0xFF007AFFL,
    0xFF40A7E3L,
    0xFF3FC1B0L,
    0xFF34C759L,
    0xFFE5A030L,
    0xFFE86C52L,
    0xFFE16794L,
    0xFF8544D6L,
)

/** Desktop v1.6.6 canonical 7 peer name colors per theme mode. */
val DesktopV166PeerNameColorsDay: List<Color> = listOf(
    Color(0xFFC03D33), Color(0xFF4FAD2D), Color(0xFFD09306), Color(0xFF168ACD),
    Color(0xFF8544D6), Color(0xFFCD4073), Color(0xFF2996AD),
)

val DesktopV166PeerNameColorsNight: List<Color> = listOf(
    Color(0xFFFB6169), Color(0xFF85DE85), Color(0xFFF3BC5C), Color(0xFF65BDF3),
    Color(0xFFB48BF2), Color(0xFFFF5694), Color(0xFF62D4E3),
)

val DesktopV166PeerNameColorsTinted: List<Color> = listOf(
    Color(0xFFEC7577), Color(0xFF86D67F), Color(0xFFE4C054), Color(0xFF68C7F3),
    Color(0xFFB383F3), Color(0xFFE16794), Color(0xFF57C9E0),
)

/** Desktop v1.6.6 canonical 7 peer avatar gradients (indexed by peer_id % 7). */
val DesktopV166PeerAvatarGradients: List<Pair<Color, Color>> = listOf(
    Color(0xFFFF845E) to Color(0xFFD45246),
    Color(0xFF9AD164) to Color(0xFF46BA43),
    Color(0xFFECC65B) to Color(0xFFD59F36),
    Color(0xFF5CAFFA) to Color(0xFF408ACF),
    Color(0xFFB694F9) to Color(0xFF6C61DF),
    Color(0xFFFF8AAC) to Color(0xFFD95574),
    Color(0xFF5BCBE3) to Color(0xFF359AD4),
)

fun resolvePeerNameColor(peerSeed: String, palette: TelegramPalette): Color {
    val idx = (peerSeed.hashCode() and 0x7FFFFFFF) % 7
    return when (palette.settings.preset) {
        TelegramThemePreset.APPLE_TINTED, TelegramThemePreset.NIGHT_TINTED -> DesktopV166PeerNameColorsTinted[idx]
        else -> if (palette.isDark) DesktopV166PeerNameColorsNight[idx] else DesktopV166PeerNameColorsDay[idx]
    }
}

/**
 * Desktop v1.6.9 9-hue per-bot chromatic identity (`tdesktop_palette.rs::bot_hue_colors`).
 */
@Immutable
data class BotHueColors(
    val bubbleFill: Color,
    val bubbleTop: Color,
    val pillBg: Color,
    val pillText: Color,
)

private val BOT_HUE_RING = listOf(
    "blue", "purple", "cyan", "green", "orange", "magenta", "red", "yellow", "brown",
)

fun botHueNameForId(id: Long): String {
    val idx = ((id xor (id ushr 32)).toInt() and 0x7FFFFFFF) % BOT_HUE_RING.size
    return BOT_HUE_RING[idx]
}

fun isTintedBotHue(hueName: String?): Boolean {
    val lower = hueName?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
    return lower.isNotEmpty() && lower !in setOf("black", "gray", "grey", "neutral", "default")
}

fun resolveBotHueColors(hueName: String?, isDark: Boolean): BotHueColors {
    val raw = hueName?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
    val (fill, top, pillBg, pillText) = when (raw) {
        "red", "danger", "rose", "crimson" -> if (isDark) {
            listOf(Color(0xFFCF2B35), Color(0xFFE03E47), Color(0xFF36191C), Color(0xFFFF6463))
        } else {
            listOf(Color(0xFFC82532), Color(0xFFDB3845), Color(0xFFFFEAEC), Color(0xFFCD2834))
        }
        "green", "success", "emerald", "mint" -> if (isDark) {
            listOf(Color(0xFF0E9F5A), Color(0xFF18B469), Color(0xFF162E22), Color(0xFF00BA69))
        } else {
            listOf(Color(0xFF0D9655), Color(0xFF18AA64), Color(0xFFE7F9F0), Color(0xFF00854A))
        }
        "yellow", "warn", "amber", "gold" -> if (isDark) {
            listOf(Color(0xFFC8770C), Color(0xFFDA881B), Color(0xFF352815), Color(0xFFE28600))
        } else {
            listOf(Color(0xFFC2730B), Color(0xFFD58319), Color(0xFFFEF4E7), Color(0xFFAA6300))
        }
        "orange", "coral" -> if (isDark) {
            listOf(Color(0xFFCD5309), Color(0xFFDF661C), Color(0xFF362115), Color(0xFFFE6600))
        } else {
            listOf(Color(0xFFD2550A), Color(0xFFE5681E), Color(0xFFFFF0E7), Color(0xFFC14C00))
        }
        "cyan", "teal", "aqua" -> if (isDark) {
            listOf(Color(0xFF0E9886), Color(0xFF19AD9A), Color(0xFF162D2A), Color(0xFF00B7A2))
        } else {
            listOf(Color(0xFF0D9381), Color(0xFF18A794), Color(0xFFE7F8F6), Color(0xFF008273))
        }
        "purple", "violet", "lavender", "indigo" -> if (isDark) {
            listOf(Color(0xFF7845D7), Color(0xFF8A59E5), Color(0xFF271F39), Color(0xFFA582FF))
        } else {
            listOf(Color(0xFF7442D1), Color(0xFF8656DF), Color(0xFFF4EEFE), Color(0xFF7547D0))
        }
        "magenta", "pink", "fuchsia" -> if (isDark) {
            listOf(Color(0xFFCF297E), Color(0xFFE13D91), Color(0xFF361A28), Color(0xFFFF55A4))
        } else {
            listOf(Color(0xFFC82779), Color(0xFFDA3B8C), Color(0xFFFEEBF5), Color(0xFFC62378))
        }
        "brown", "bronze", "earth" -> if (isDark) {
            listOf(Color(0xFF8C5D31), Color(0xFF9E6E41), Color(0xFF2A221B), Color(0xFFC59E7D))
        } else {
            listOf(Color(0xFF86592E), Color(0xFF986A3E), Color(0xFFF5F0EB), Color(0xFF996B42))
        }
        else -> if (isDark) {
            listOf(Color(0xFF116DD2), Color(0xFF1884FC), Color(0xFF162639), Color(0xFF4D9BFF))
        } else {
            listOf(Color(0xFF126FD4), Color(0xFF1E86FC), Color(0xFFE7F2FF), Color(0xFF0B6DD3))
        }
    }
    return BotHueColors(bubbleFill = fill, bubbleTop = top, pillBg = pillBg, pillText = pillText)
}

// ============================================================================
// Desktop v2.2.6 58-Token OpenBot Palette, 12-Slot Custom JSON Derivation & OKLab Math
// (`theme/openbot_palette/tokens.rs:210-1293`)
// ============================================================================

const val SAFE_FALLBACK_CANVAS_HEX: String = "#1a1a1a"

val REQUIRED_CUSTOM_THEME_SLOTS: List<String> = listOf(
    "canvas", "frame", "sidebar", "surface", "text", "textMuted",
    "border", "accent", "accentForeground", "success", "warning", "danger",
)

val OPENBOT_58_TOKEN_NAMES: List<String> = listOf(
    "--openbot-bg-canvas",
    "--openbot-bg-canvas-clear",
    "--openbot-bg-frame",
    "--openbot-bg-sidebar",
    "--openbot-bg-native-sidebar",
    "--openbot-bg-sheet",
    "--openbot-bg-sheet-inset",
    "--openbot-bg-grouped",
    "--openbot-bg-surface",
    "--openbot-bg-surface-raised",
    "--openbot-bg-control",
    "--openbot-bg-control-hover",
    "--openbot-bg-control-active",
    "--openbot-tabs-bar-bg",
    "--openbot-tabs-pill-bg",
    "--openbot-marketplace-detail-bg",
    "--openbot-bg-overlay",
    "--openbot-bg-glass",
    "--openbot-scroll-edge-overlay",
    "--openbot-border",
    "--openbot-border-strong",
    "--openbot-border-grouped",
    "--openbot-dialog-ring",
    "--openbot-image-outline",
    "--openbot-hover",
    "--openbot-text-primary",
    "--openbot-text-secondary",
    "--openbot-text-muted",
    "--openbot-text-dim",
    "--openbot-text-placeholder",
    "--openbot-text-readable",
    "--openbot-text-grouped-secondary",
    "--openbot-settings-text-muted",
    "--openbot-surface-light",
    "--openbot-text-on-light",
    "--openbot-text-muted-on-light",
    "--openbot-text-dim-on-light",
    "--openbot-border-on-light",
    "--openbot-accent",
    "--openbot-accent-hover",
    "--openbot-accent-text",
    "--openbot-accent-soft",
    "--openbot-accent-strong",
    "--openbot-text-on-accent",
    "--openbot-success",
    "--openbot-success-text",
    "--openbot-success-soft",
    "--openbot-success-wash",
    "--openbot-warning",
    "--openbot-warning-text",
    "--openbot-warning-soft",
    "--openbot-danger",
    "--openbot-danger-hover",
    "--openbot-danger-text",
    "--openbot-danger-soft",
    "--openbot-danger-soft-hover",
    "--openbot-danger-focus",
    "--openbot-danger-border",
)

@Immutable
data class OpenBotTokenSet(
    val isDark: Boolean,
    val isCustom: Boolean = false,
    val tokens: Map<String, String>,
    val colors: Map<String, Color>,
) {
    val bgCanvas: Color get() = colors["--openbot-bg-canvas"] ?: Color(0xFF1A1A1A)
    val bgFrame: Color get() = colors["--openbot-bg-frame"] ?: Color(0xFF0D0D0D)
    val bgSidebar: Color get() = colors["--openbot-bg-sidebar"] ?: bgCanvas
    val bgSheet: Color get() = colors["--openbot-bg-sheet"] ?: bgCanvas
    val bgSurface: Color get() = colors["--openbot-bg-surface"] ?: Color(0xFF212121)
    val bgSurfaceRaised: Color get() = colors["--openbot-bg-surface-raised"] ?: bgSurface
    val borderGrouped: Color get() = colors["--openbot-border-grouped"] ?: Color(0xFF333335)
    val textPrimary: Color get() = colors["--openbot-text-primary"] ?: Color.White
    val textSecondary: Color get() = colors["--openbot-text-secondary"] ?: Color(0xFFDCDCDC)
    val textMuted: Color get() = colors["--openbot-text-muted"] ?: Color(0xFF979797)
    val accent: Color get() = colors["--openbot-accent"] ?: Color(0xFF007CF7)
    val accentText: Color get() = colors["--openbot-accent-text"] ?: accent
    val textOnAccent: Color get() = colors["--openbot-text-on-accent"] ?: Color.White
    val success: Color get() = colors["--openbot-success"] ?: Color(0xFF31CF76)
    val warning: Color get() = colors["--openbot-warning"] ?: Color(0xFFFF9412)
    val danger: Color get() = colors["--openbot-danger"] ?: Color(0xFFFD2F3B)
}

private fun formatCssHex(c: Color): String {
    val r = (c.red * 255f).roundToInt().coerceIn(0, 255)
    val g = (c.green * 255f).roundToInt().coerceIn(0, 255)
    val b = (c.blue * 255f).roundToInt().coerceIn(0, 255)
    return String.format(Locale.US, "#%02x%02x%02x", r, g, b)
}

private fun formatCssRgba(c: Color, alpha: Float): String {
    val r = (c.red * 255f).roundToInt().coerceIn(0, 255)
    val g = (c.green * 255f).roundToInt().coerceIn(0, 255)
    val b = (c.blue * 255f).roundToInt().coerceIn(0, 255)
    val a = alpha.coerceIn(0f, 1f)
    val aStr = if (a == 0f) "0" else String.format(Locale.US, "%.3f", a).trimEnd('0').trimEnd('.')
    return "rgba($r, $g, $b, $aStr)"
}

internal fun srgbMix(a: Color, b: Color, weightB: Float): Color {
    val w = weightB.coerceIn(0f, 1f)
    val inv = 1f - w
    return Color(
        red = (a.red * inv + b.red * w).coerceIn(0f, 1f),
        green = (a.green * inv + b.green * w).coerceIn(0f, 1f),
        blue = (a.blue * inv + b.blue * w).coerceIn(0f, 1f),
        alpha = 1f,
    )
}

internal fun parseCssColorOrNull(raw: String?): Color? {
    val clean = raw?.trim() ?: return null
    if (clean.startsWith("#")) {
        val hex = clean.removePrefix("#")
        if (hex.isEmpty() || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return null
        }
        return when (hex.length) {
            6 -> hex.toLongOrNull(16)?.let { Color((0xFF000000L or it).toInt()) }
            8 -> {
                // CSS Color 4 `#RRGGBBAA` order (matching Rust `theme.rs:102-111`), NOT Android AARRGGBB
                val r = hex.substring(0, 2).toInt(16)
                val g = hex.substring(2, 4).toInt(16)
                val b = hex.substring(4, 6).toInt(16)
                val a = hex.substring(6, 8).toInt(16)
                Color(red = r / 255f, green = g / 255f, blue = b / 255f, alpha = a / 255f)
            }
            else -> null
        }
    }
    if (clean.startsWith("rgba(", ignoreCase = true) && clean.endsWith(")")) {
        val parts = clean.substring(5, clean.length - 1).split(",").map { it.trim() }
        if (parts.size == 4) {
            val r = parts[0].toIntOrNull()?.coerceIn(0, 255) ?: return null
            val g = parts[1].toIntOrNull()?.coerceIn(0, 255) ?: return null
            val b = parts[2].toIntOrNull()?.coerceIn(0, 255) ?: return null
            val a = parts[3].toFloatOrNull()?.coerceIn(0f, 1f) ?: return null
            return Color(r / 255f, g / 255f, b / 255f, a)
        }
    }
    return null
}

private fun buildTokenSetFromCss(isDark: Boolean, isCustom: Boolean, rawMap: Map<String, String>): OpenBotTokenSet {
    val colorMap = rawMap.mapValues { (_, v) -> parseCssColorOrNull(v) ?: Color(0xFF1A1A1A) }
    return OpenBotTokenSet(isDark = isDark, isCustom = isCustom, tokens = rawMap, colors = colorMap)
}

val OPENBOT_DARK_TOKEN_SET: OpenBotTokenSet = buildTokenSetFromCss(
    isDark = true,
    isCustom = false,
    rawMap = linkedMapOf(
        "--openbot-bg-canvas" to "#1a1a1a",
        "--openbot-bg-canvas-clear" to "rgba(26, 26, 26, 0)",
        "--openbot-bg-frame" to "#0d0d0d",
        "--openbot-bg-sidebar" to "#1a1a1a",
        "--openbot-bg-native-sidebar" to "#141414",
        "--openbot-bg-sheet" to "#141414",
        "--openbot-bg-sheet-inset" to "#101010",
        "--openbot-bg-grouped" to "#212121",
        "--openbot-bg-surface" to "#212121",
        "--openbot-bg-surface-raised" to "#242424",
        "--openbot-bg-control" to "#212121",
        "--openbot-bg-control-hover" to "#242424",
        "--openbot-bg-control-active" to "#2a2a2a",
        "--openbot-tabs-bar-bg" to "#212121",
        "--openbot-tabs-pill-bg" to "#2a2a2a",
        "--openbot-marketplace-detail-bg" to "#111111",
        "--openbot-bg-overlay" to "rgba(26, 26, 26, 0.92)",
        "--openbot-bg-glass" to "rgba(33, 33, 33, 0.76)",
        "--openbot-scroll-edge-overlay" to "rgba(0, 0, 0, 0.72)",
        "--openbot-border" to "rgba(255, 255, 255, 0.035)",
        "--openbot-border-strong" to "rgba(255, 255, 255, 0.045)",
        "--openbot-border-grouped" to "#333335",
        "--openbot-dialog-ring" to "rgba(255, 255, 255, 0.1)",
        "--openbot-image-outline" to "rgba(255, 255, 255, 0.1)",
        "--openbot-hover" to "rgba(255, 255, 255, 0.06)",
        "--openbot-text-primary" to "#ffffff",
        "--openbot-text-secondary" to "#dcdcdc",
        "--openbot-text-muted" to "#979797",
        "--openbot-text-dim" to "#6a6a6a",
        "--openbot-text-placeholder" to "#bfbfbf",
        "--openbot-text-readable" to "rgba(255, 255, 255, 0.52)",
        "--openbot-text-grouped-secondary" to "#96969b",
        "--openbot-settings-text-muted" to "rgba(255, 255, 255, 0.59)",
        "--openbot-surface-light" to "#f0f0f0",
        "--openbot-text-on-light" to "#141414",
        "--openbot-text-muted-on-light" to "rgba(20, 20, 20, 0.52)",
        "--openbot-text-dim-on-light" to "rgba(20, 20, 20, 0.36)",
        "--openbot-border-on-light" to "rgba(20, 20, 20, 0.14)",
        "--openbot-accent" to "#007cf7",
        "--openbot-accent-hover" to "#1f8fff",
        "--openbot-accent-text" to "#42a0ff",
        "--openbot-accent-soft" to "rgba(0, 124, 247, 0.16)",
        "--openbot-accent-strong" to "rgba(0, 124, 247, 0.34)",
        "--openbot-text-on-accent" to "#ffffff",
        "--openbot-success" to "#31cf76",
        "--openbot-success-text" to "#31cf76",
        "--openbot-success-soft" to "rgba(49, 207, 118, 0.12)",
        "--openbot-success-wash" to "rgba(49, 207, 118, 0.045)",
        "--openbot-warning" to "#ff9412",
        "--openbot-warning-text" to "#ff9412",
        "--openbot-warning-soft" to "rgba(255, 148, 18, 0.12)",
        "--openbot-danger" to "#fd2f3b",
        "--openbot-danger-hover" to "#fd5d67",
        "--openbot-danger-text" to "#ff6069",
        "--openbot-danger-soft" to "rgba(253, 47, 59, 0.16)",
        "--openbot-danger-soft-hover" to "rgba(253, 47, 59, 0.28)",
        "--openbot-danger-focus" to "rgba(253, 47, 59, 0.4)",
        "--openbot-danger-border" to "rgba(253, 47, 59, 0.5)",
    ),
)

val OPENBOT_LIGHT_TOKEN_SET: OpenBotTokenSet = buildTokenSetFromCss(
    isDark = false,
    isCustom = false,
    rawMap = linkedMapOf(
        "--openbot-bg-canvas" to "#f5f5f6",
        "--openbot-bg-canvas-clear" to "rgba(245, 245, 246, 0)",
        "--openbot-bg-frame" to "#e8e8eb",
        "--openbot-bg-sidebar" to "#f5f5f6",
        "--openbot-bg-native-sidebar" to "#f5f5f6",
        "--openbot-bg-sheet" to "#ffffff",
        "--openbot-bg-sheet-inset" to "#f0f0f2",
        "--openbot-bg-grouped" to "#ffffff",
        "--openbot-bg-surface" to "#ffffff",
        "--openbot-bg-surface-raised" to "#fcfcfc",
        "--openbot-bg-control" to "#ffffff",
        "--openbot-bg-control-hover" to "#f0f0f2",
        "--openbot-bg-control-active" to "#e8e8eb",
        "--openbot-tabs-bar-bg" to "#ececee",
        "--openbot-tabs-pill-bg" to "#ffffff",
        "--openbot-marketplace-detail-bg" to "#ececee",
        "--openbot-bg-overlay" to "rgba(245, 245, 246, 0.92)",
        "--openbot-bg-glass" to "rgba(255, 255, 255, 0.76)",
        "--openbot-scroll-edge-overlay" to "rgba(245, 245, 246, 0.72)",
        "--openbot-border" to "rgba(20, 20, 20, 0.07)",
        "--openbot-border-strong" to "rgba(20, 20, 20, 0.1)",
        "--openbot-border-grouped" to "#e3e3e6",
        "--openbot-dialog-ring" to "rgba(20, 20, 20, 0.1)",
        "--openbot-image-outline" to "rgba(20, 20, 20, 0.1)",
        "--openbot-hover" to "rgba(20, 20, 20, 0.05)",
        "--openbot-text-primary" to "#141414",
        "--openbot-text-secondary" to "#3a3a3c",
        "--openbot-text-muted" to "#6b6b70",
        "--openbot-text-dim" to "#8e8e93",
        "--openbot-text-placeholder" to "#5c5c61",
        "--openbot-text-readable" to "rgba(20, 20, 20, 0.6)",
        "--openbot-text-grouped-secondary" to "#6b6b70",
        "--openbot-settings-text-muted" to "rgba(20, 20, 20, 0.6)",
        "--openbot-surface-light" to "#1c1c1e",
        "--openbot-text-on-light" to "#ffffff",
        "--openbot-text-muted-on-light" to "rgba(255, 255, 255, 0.64)",
        "--openbot-text-dim-on-light" to "rgba(255, 255, 255, 0.4)",
        "--openbot-border-on-light" to "rgba(255, 255, 255, 0.16)",
        "--openbot-accent" to "#007cf7",
        "--openbot-accent-hover" to "#006ad4",
        "--openbot-accent-text" to "#0064c8",
        "--openbot-accent-soft" to "rgba(0, 124, 247, 0.12)",
        "--openbot-accent-strong" to "rgba(0, 124, 247, 0.26)",
        "--openbot-text-on-accent" to "#ffffff",
        "--openbot-success" to "#1fa85a",
        "--openbot-success-text" to "#187a41",
        "--openbot-success-soft" to "rgba(31, 168, 90, 0.12)",
        "--openbot-success-wash" to "rgba(31, 168, 90, 0.06)",
        "--openbot-warning" to "#f08a00",
        "--openbot-warning-text" to "#9c5200",
        "--openbot-warning-soft" to "rgba(240, 138, 0, 0.14)",
        "--openbot-danger" to "#e8222d",
        "--openbot-danger-hover" to "#f04a53",
        "--openbot-danger-text" to "#c0141d",
        "--openbot-danger-soft" to "rgba(232, 34, 45, 0.12)",
        "--openbot-danger-soft-hover" to "rgba(232, 34, 45, 0.2)",
        "--openbot-danger-focus" to "rgba(232, 34, 45, 0.36)",
        "--openbot-danger-border" to "rgba(232, 34, 45, 0.45)",
    ),
)

fun resolveOpenBotTokens(isDark: Boolean): OpenBotTokenSet =
    if (isDark) OPENBOT_DARK_TOKEN_SET else OPENBOT_LIGHT_TOKEN_SET

private val CSS_INJECTION_GUARD_REGEX = Regex(
    "(;|\\{|\\}|url\\s*\\(|expression\\s*\\(|@import|</|<script|javascript:)",
    RegexOption.IGNORE_CASE,
)

/**
 * Derives all 58 `--openbot-*` tokens from a validated 12-slot custom JSON palette (`tokens.rs:548-736`).
 * Falls back safely to `#1a1a1a` canvas (`OPENBOT_DARK_TOKEN_SET`, `E01`) if any required slot is
 * missing, malformed, or contains CSS injection sequences.
 */
fun deriveCustomOpenBotTokens(
    paletteSlots: Map<String, String>,
    appearance: String? = null,
): OpenBotTokenSet {
    val parsed = LinkedHashMap<String, Color>(12)
    for (slot in REQUIRED_CUSTOM_THEME_SLOTS) {
        val raw = paletteSlots[slot]?.trim() ?: return OPENBOT_DARK_TOKEN_SET
        if (raw.isEmpty() || CSS_INJECTION_GUARD_REGEX.containsMatchIn(raw)) {
            return OPENBOT_DARK_TOKEN_SET
        }
        val color = parseCssColorOrNull(raw)?.takeIf { raw.startsWith("#") && (raw.length == 7 || raw.length == 9) }
            ?: return OPENBOT_DARK_TOKEN_SET
        parsed[slot] = color
    }
    val canvas = parsed.getValue("canvas")
    val frame = parsed.getValue("frame")
    val sidebar = parsed.getValue("sidebar")
    val surface = parsed.getValue("surface")
    val text = parsed.getValue("text")
    val textMuted = parsed.getValue("textMuted")
    val border = parsed.getValue("border")
    val accent = parsed.getValue("accent")
    val accentForeground = parsed.getValue("accentForeground")
    val success = parsed.getValue("success")
    val warning = parsed.getValue("warning")
    val danger = parsed.getValue("danger")

    val isLight = when (appearance?.trim()?.lowercase(Locale.ROOT)) {
        "light" -> true
        "dark" -> false
        else -> canvas.luminance() >= 0.45f
    }

    val raised = if (isLight) srgbMix(canvas, Color.White, 0.70f) else surface
    val tabsBar = if (isLight) srgbMix(canvas, surface, 0.30f) else surface
    val tabsPill = if (isLight) raised else srgbMix(surface, text, 0.08f)
    val surfaceRaised = srgbMix(raised, text, 0.03f)
    val controlHover = srgbMix(raised, text, 0.04f)
    val controlActive = srgbMix(raised, text, 0.08f)
    val textSecondary = srgbMix(text, textMuted, 0.25f)
    val textDim = srgbMix(textMuted, canvas, 0.30f)
    val accentHover = srgbMix(accent, text, 0.15f)
    val dangerHover = srgbMix(danger, text, 0.15f)
    val sheetInset = srgbMix(frame, canvas, 0.45f)
    val surfaceLight = if (isLight) Color(0xFF1C1C1E) else Color(0xFFF0F0F0)
    val textOnLight = if (isLight) Color.White else Color(0xFF141414)

    val raw = linkedMapOf(
        "--openbot-bg-canvas" to formatCssHex(canvas),
        "--openbot-bg-canvas-clear" to formatCssRgba(canvas, 0f),
        "--openbot-bg-frame" to formatCssHex(frame),
        "--openbot-bg-sidebar" to formatCssHex(sidebar),
        "--openbot-bg-native-sidebar" to formatCssHex(if (isLight) sidebar else frame),
        "--openbot-bg-sheet" to formatCssHex(if (isLight) Color.White else frame),
        "--openbot-bg-sheet-inset" to formatCssHex(sheetInset),
        "--openbot-bg-grouped" to formatCssHex(raised),
        "--openbot-bg-surface" to formatCssHex(surface),
        "--openbot-bg-surface-raised" to formatCssHex(surfaceRaised),
        "--openbot-bg-control" to formatCssHex(raised),
        "--openbot-bg-control-hover" to formatCssHex(controlHover),
        "--openbot-bg-control-active" to formatCssHex(controlActive),
        "--openbot-tabs-bar-bg" to formatCssHex(tabsBar),
        "--openbot-tabs-pill-bg" to formatCssHex(tabsPill),
        "--openbot-marketplace-detail-bg" to formatCssHex(frame),
        "--openbot-bg-overlay" to formatCssRgba(canvas, 0.92f),
        "--openbot-bg-glass" to formatCssRgba(raised, 0.76f),
        "--openbot-scroll-edge-overlay" to formatCssRgba(frame, 0.72f),
        "--openbot-border" to formatCssRgba(border, 0.35f),
        "--openbot-border-strong" to formatCssRgba(border, 0.50f),
        "--openbot-border-grouped" to formatCssHex(border),
        "--openbot-dialog-ring" to formatCssRgba(border, 0.70f),
        "--openbot-image-outline" to formatCssRgba(border, 0.60f),
        "--openbot-hover" to formatCssRgba(text, 0.05f),
        "--openbot-text-primary" to formatCssHex(text),
        "--openbot-text-secondary" to formatCssHex(textSecondary),
        "--openbot-text-muted" to formatCssHex(textMuted),
        "--openbot-text-dim" to formatCssHex(textDim),
        "--openbot-text-placeholder" to formatCssHex(textMuted),
        "--openbot-text-readable" to formatCssRgba(text, if (isLight) 0.60f else 0.52f),
        "--openbot-text-grouped-secondary" to formatCssHex(textMuted),
        "--openbot-settings-text-muted" to formatCssRgba(text, 0.60f),
        "--openbot-surface-light" to formatCssHex(surfaceLight),
        "--openbot-text-on-light" to formatCssHex(textOnLight),
        "--openbot-text-muted-on-light" to formatCssRgba(textOnLight, 0.58f),
        "--openbot-text-dim-on-light" to formatCssRgba(textOnLight, 0.38f),
        "--openbot-border-on-light" to formatCssRgba(textOnLight, 0.15f),
        "--openbot-accent" to formatCssHex(accent),
        "--openbot-accent-hover" to formatCssHex(accentHover),
        "--openbot-accent-text" to formatCssHex(accent),
        "--openbot-accent-soft" to formatCssRgba(accent, 0.16f),
        "--openbot-accent-strong" to formatCssRgba(accent, 0.34f),
        "--openbot-text-on-accent" to formatCssHex(accentForeground),
        "--openbot-success" to formatCssHex(success),
        "--openbot-success-text" to formatCssHex(success),
        "--openbot-success-soft" to formatCssRgba(success, 0.14f),
        "--openbot-success-wash" to formatCssRgba(success, 0.06f),
        "--openbot-warning" to formatCssHex(warning),
        "--openbot-warning-text" to formatCssHex(warning),
        "--openbot-warning-soft" to formatCssRgba(warning, 0.14f),
        "--openbot-danger" to formatCssHex(danger),
        "--openbot-danger-hover" to formatCssHex(dangerHover),
        "--openbot-danger-text" to formatCssHex(danger),
        "--openbot-danger-soft" to formatCssRgba(danger, 0.14f),
        "--openbot-danger-soft-hover" to formatCssRgba(danger, 0.22f),
        "--openbot-danger-focus" to formatCssRgba(danger, 0.36f),
        "--openbot-danger-border" to formatCssRgba(danger, 0.45f),
    )
    return buildTokenSetFromCss(isDark = !isLight, isCustom = true, rawMap = raw)
}

/**
 * Exact Desktop OKLab forward/inverse clamping (`readable_chat_background`, `tokens.rs:1163-1245`).
 * Reference vector: `#f75d59` -> `#fceae8` (Light) and `#442321` (Dark).
 */
fun readableChatBackground(color: Color, isDark: Boolean): Color {
    fun lin(ch: Float): Double {
        val c = ch.toDouble().coerceIn(0.0, 1.0)
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }
    fun gam(ch: Double): Float {
        val c = ch.coerceIn(0.0, 1.0)
        val out = if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1.0 / 2.4) - 0.055
        return out.toFloat().coerceIn(0f, 1f)
    }
    val r = lin(color.red)
    val g = lin(color.green)
    val b = lin(color.blue)

    val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
    val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
    val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)

    val capL = 0.2104542553 * l + 0.793617785 * m - 0.0040720468 * s
    val a = 1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s
    val bLab = 0.0259040371 * l + 0.7827717662 * m - 0.808675766 * s

    val chroma = hypot(a, bLab)
    val targetL = if (isDark) min(capL, 0.30) else max(capL, 0.95)
    val maxChroma = if (isDark) 0.05 else 0.02
    val scale = if (chroma > maxChroma && chroma > 1e-9) maxChroma / chroma else 1.0
    val aPrime = a * scale
    val bPrime = bLab * scale

    val l2 = targetL + 0.3963377774 * aPrime + 0.2158037573 * bPrime
    val m2 = targetL - 0.1055613458 * aPrime - 0.0638541728 * bPrime
    val s2 = targetL - 0.0894841775 * aPrime - 1.2914855480 * bPrime

    val l3 = l2 * l2 * l2
    val m3 = m2 * m2 * m2
    val s3 = s2 * s2 * s2

    val rOut = +4.0767416621 * l3 - 3.3077115913 * m3 + 0.2309699292 * s3
    val gOut = -1.2684380046 * l3 + 2.6097574011 * m3 - 0.3413193965 * s3
    val bOut = -0.0041960863 * l3 - 0.7034186147 * m3 + 1.7076147010 * s3

    return Color(gam(rOut), gam(gOut), gam(bOut), 1f)
}

fun readableChatBackgroundHex(hex: String, isDark: Boolean): String {
    val parsed = parseCssColorOrNull(hex) ?: return SAFE_FALLBACK_CANVAS_HEX
    return formatCssHex(readableChatBackground(parsed, isDark))
}

internal fun wcagContrastRatio(fg: Color, bg: Color): Double {
    val effFg = if (fg.alpha < 1f) fg.compositeOver(bg) else fg
    val l1 = effFg.luminance().toDouble()
    val l2 = bg.luminance().toDouble()
    val hi = max(l1, l2)
    val lo = min(l1, l2)
    return (hi + 0.05) / (lo + 0.05)
}

/**
 * Exact Desktop `solid_bubble_takes_dark_text` (`tokens.rs:1264-1293`):
 * Returns `true` (`#141414` dark text) iff white-on-bg contrast `< 3.0`, else `false` (`#ffffff`).
 */
fun solidBubbleTakesDarkText(bg: Color): Boolean {
    val lum = bg.luminance().toDouble()
    return (1.05 / (lum + 0.05)) < 3.0
}

fun solidBubbleTextColor(bg: Color): Color =
    if (solidBubbleTakesDarkText(bg)) Color(0xFF141414) else Color.White

/**
 * WCAG 2.1 AA (`>= 4.5:1`) foreground ink selector for arbitrary accent fills
 * (e.g., all 8 `DesktopV166AccentSwatches`, pills, unread badges, and Material3 `onPrimary`).
 */
internal fun wcagOnAccentTextColor(bg: Color): Color {
    val white = Color.White
    val dark = Color(0xFF141414)
    val whiteCr = wcagContrastRatio(white, bg)
    if (whiteCr >= 4.5) return white
    val darkCr = wcagContrastRatio(dark, bg)
    if (darkCr >= 4.5) return dark
    return if (darkCr >= whiteCr) dark else white
}

/**
 * Gently adjusts `preferred` toward dark or light along its own hue until it meets `minRatio`
 * against `bg` (defaulting to `fallback` if needed).
 */
internal fun ensureContrastOn(
    preferred: Color,
    bg: Color,
    minRatio: Double = 4.5,
    fallback: Color = wcagOnAccentTextColor(bg),
): Color {
    if (wcagContrastRatio(preferred, bg) >= minRatio) return preferred
    val target = if (bg.luminance() >= 0.5f) Color(0xFF141414) else Color.White
    for (step in 1..20) {
        val candidate = srgbMix(preferred, target, step * 0.05f)
        if (wcagContrastRatio(candidate, bg) >= minRatio) return candidate
    }
    return fallback
}

/**
 * Resolves outgoing chat bubble fill and foreground text color guaranteeing `>= 4.5:1` WCAG 2.1
 * contrast when composited over `canvasColor`, for both solid and see-through frosted bubbles.
 */
fun resolveChatBubbleColors(
    baseColor: Color,
    canvasColor: Color,
    isDark: Boolean,
    seeThrough: Boolean,
): Pair<Color, Color> {
    if (seeThrough) {
        val frostedTint = readableChatBackground(baseColor, isDark).copy(alpha = 0.84f)
        val composited = frostedTint.compositeOver(canvasColor)
        val darkInk = Color(0xFF141414)
        val lightInk = Color.White
        val chosenInk = if (wcagContrastRatio(darkInk, composited) >= wcagContrastRatio(lightInk, composited)) {
            darkInk
        } else {
            lightInk
        }
        return frostedTint to chosenInk
    }
    var fill = baseColor.copy(alpha = 1f)
    val darkInk = Color(0xFF141414)
    val lightInk = Color.White
    val preferDark = solidBubbleTakesDarkText(fill)
    var ink = if (preferDark) darkInk else lightInk
    if (wcagContrastRatio(ink, fill) < 4.5) {
        val altInk = if (preferDark) lightInk else darkInk
        if (wcagContrastRatio(altInk, fill) >= 4.5) {
            ink = altInk
        } else {
            // Gently adjust bubble luminance in the chosen polarity until WCAG AA 4.5:1 holds
            val targetMix = if (ink == darkInk) Color.White else Color.Black
            for (step in 1..20) {
                val candidate = srgbMix(fill, targetMix, step * 0.04f)
                if (wcagContrastRatio(ink, candidate) >= 4.55) {
                    fill = candidate
                    break
                }
            }
        }
    }
    return fill to ink
}

@Immutable
data class TelegramThemeSettings(
    val preset: TelegramThemePreset = TelegramThemePreset.APPLE_DAY,
    val customAccentArgb: Long = 0xFF007AFFL,
    val customDark: Boolean = false,
    val bubbleCornerRadiusDp: Int = 18,
    val messageFontSizeSp: Int = 16,
    val wallpaperStyle: TelegramWallpaperStyle = TelegramWallpaperStyle.SOLID_MINIMAL,
    val wallpaperDimPercent: Int = 0,
    val animationsEnabled: Boolean = true,
    val autoNightMode: Boolean = false,
    // OpenBot Mobile Appearance Studio (`DESIGN.md` & `appearance-settings-screen.tsx`)
    val backdropScene: OpenBotBackdropScene = OpenBotBackdropScene.NONE,
    val backdropStrength: Float = 0.55f,
    val messageColorMode: MessageColorMode = MessageColorMode.NONE,
    val customMessageColorArgb: Long = 0xFF126FD4L,
    val chatDetails: ChatDetailPreferences = ChatDetailPreferences(),
    // Custom 12-slot JSON Theme overlay (Desktop v2.2.6 `F02`/`E01`)
    val activeCustomThemeId: String? = null,
    val customThemePalette: Map<String, String> = emptyMap(),
    val customThemeAppearance: String? = null,
) {
    val boundedCornerDp: Dp get() = bubbleCornerRadiusDp.coerceIn(4, 18).dp
    val boundedFontSp: TextUnit get() = messageFontSizeSp.coerceIn(12, 22).sp
    val boundedBackdropStrength: Float get() = backdropStrength.coerceIn(0f, 1f)
    val hasActiveBackdrop: Boolean get() = backdropScene != OpenBotBackdropScene.NONE
    val isDarkEffective: Boolean
        get() = when {
            !activeCustomThemeId.isNullOrBlank() && customThemeAppearance != null ->
                !customThemeAppearance.equals("light", ignoreCase = true)
            else -> when (preset) {
                TelegramThemePreset.APPLE_DAY, TelegramThemePreset.DAY_BLUE, TelegramThemePreset.CLASSIC_GREEN -> false
                TelegramThemePreset.APPLE_NIGHT, TelegramThemePreset.APPLE_TINTED, TelegramThemePreset.NIGHT, TelegramThemePreset.NIGHT_TINTED -> true
                TelegramThemePreset.CUSTOM_ACCENT -> customDark
            }
        }
}

/**
 * Unified Telegram iOS typography scale (`v2.8.0` Spec §8.3).
 * Uses tabular numerals (`tnum`) for aligned chat timestamps and counters.
 */
@Immutable
object TelegramTypography {
    val largeTitle: TextStyle = TextStyle(
        fontSize = 34.sp,
        lineHeight = 40.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.4).sp,
    )
    val navTitle: TextStyle = TextStyle(
        fontSize = 17.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
    )
    val navSubtitle: TextStyle = TextStyle(
        fontSize = 12.sp,
        lineHeight = 15.sp,
        fontWeight = FontWeight.Normal,
    )
    val rowTitle: TextStyle = TextStyle(
        fontSize = 16.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.15).sp,
    )
    val rowPreview: TextStyle = TextStyle(
        fontSize = 14.5.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Normal,
    )
    val messageBody: TextStyle = TextStyle(
        fontSize = 15.5.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Normal,
    )
    val metaTimestamp: TextStyle = TextStyle(
        fontSize = 11.5.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Normal,
        fontFeatureSettings = "tnum",
    )
    val sectionHeader: TextStyle = TextStyle(
        fontSize = 13.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.2.sp,
    )
    val tabLabel: TextStyle = TextStyle(
        fontSize = 10.5.sp,
        lineHeight = 13.sp,
        fontWeight = FontWeight.Medium,
    )
}

@Immutable
data class TelegramPalette(
    val isDark: Boolean,
    val topBarBackground: Color,
    val topBarContent: Color,
    val topBarSubtitle: Color,
    val drawerHeaderStart: Color,
    val drawerHeaderEnd: Color,
    val appBackground: Color,
    val surfaceColor: Color,
    val elevatedSurface: Color,
    val primaryAccent: Color,
    val outgoingBubble: Color,
    val incomingBubble: Color,
    val outgoingText: Color,
    val incomingText: Color,
    val outgoingMeta: Color,
    val incomingMeta: Color,
    val checkMarkColor: Color,
    val unreadBadgeActive: Color,
    val unreadBadgeMuted: Color,
    val secretGreen: Color,
    val destructiveRed: Color,
    val goldMerit: Color,
    val linkColor: Color,
    val codeBackground: Color,
    val dividerColor: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val hintText: Color,
    val wallpaperStart: Color,
    val wallpaperEnd: Color,
    val doodleTint: Color,
    val settings: TelegramThemeSettings,
    val isAppleStyle: Boolean = false,
    val outgoingBubbleTop: Color = outgoingBubble,
    val outgoingBubbleBottom: Color = outgoingBubble,
    // Desktop v1.6.6 surface & interaction tokens
    val groupedBackground: Color = appBackground,
    val accentHover: Color = primaryAccent,
    val inputBg: Color = elevatedSurface,
    val cardBg: Color = surfaceColor,
    val modalBg: Color = surfaceColor,
    val hoverBg: Color = elevatedSurface,
    val borderColor: Color = dividerColor,
    val servicePillBg: Color = elevatedSurface,
    val servicePillFg: Color = secondaryText,
    val codeForeground: Color = primaryText,
    // 9 mandatory WCAG/iOS contrast tokens (TEST_INFRA.md §3.3 & §5.3) + outgoing code bg
    val outgoingCheckMarkColor: Color = checkMarkColor,
    val outgoingLinkColor: Color = linkColor,
    val outgoingReplyBarColor: Color = primaryAccent,
    val outgoingReactionTextColor: Color = outgoingText,
    val topBarActionColor: Color = if (isAppleStyle) primaryAccent else topBarContent,
    val searchCursorColor: Color = primaryAccent,
    val selectedPillBackground: Color = primaryAccent,
    val selectedPillContent: Color = Color.White,
    val unreadBadgeContent: Color = Color.White,
    val unreadBadgeMutedContent: Color = if (isDark) Color.White else Color(0xFF1D1D1F),
    val outgoingCodeBg: Color = when {
        isAppleStyle -> Color(0x33000000)
        isDark -> codeBackground
        else -> Color.Black.copy(alpha = 0.08f)
    },
    val outgoingSubCardBg: Color = when {
        isAppleStyle -> Color.Black.copy(alpha = 0.20f)
        isDark -> Color.Black.copy(alpha = 0.20f)
        else -> Color.Black.copy(alpha = 0.06f)
    },
    val outgoingSubCardSelectedBg: Color = when {
        isAppleStyle -> Color.Black.copy(alpha = 0.30f)
        isDark -> Color.Black.copy(alpha = 0.30f)
        else -> Color.Black.copy(alpha = 0.12f)
    },
    val approveActionBg: Color = Color(0xFF1A7F37),
    val approveActionContent: Color = Color.White,
    val statusGreenText: Color = if (isDark) Color(0xFF30D158) else Color(0xFF146C2E),
    // OpenBot Mobile semantic tokens (`packages/brand/src/tokens-native.css` & `apps/mobile/DESIGN.md`)
    val sheetBg: Color = if (isDark) Color(0xFF141414) else Color(0xFFFCFCFC),
    val groupedRowBg: Color = if (isDark) Color(0xFF212121) else Color(0xFFF2F2F2),
    val groupedSecondaryText: Color = if (isDark) Color(0xFF96969B) else Color(0xFF69696E),
    val groupedBorder: Color = if (isDark) Color(0xFF333335) else Color(0xFFDDDDDF),
    val warningColor: Color = if (isDark) Color(0xFFFF9412) else Color(0xFFC58A23),
    val warningTextColor: Color = if (isDark) Color(0xFFFF9412) else Color(0xFF865700),
    val warningSoftBg: Color = if (isDark) Color(0x1FFF9412) else Color(0x24C58A23),
    val sleepVioletColor: Color = Color(0xFF8E75B2),
    val successSoftBg: Color = if (isDark) Color(0x1F31CF76) else Color(0x1F32A85D),
    val openBotTokens: OpenBotTokenSet = resolveOpenBotTokens(isDark = isDark),
    // v2.8.0 Telegram iOS additive surface & chrome tokens (Spec §8.3)
    val frostedBarBg: Color = if (isDark) Color(0xE614181E) else Color(0xECFCFCFC),
    val frostedBarDivider: Color = if (isDark) Color(0x2EFFFFFF) else Color(0x1F000000),
    val chatCanvasBg: Color = if (isDark) Color(0xFF0E1621) else Color(0xFFE7EFF7),
    val chatWallpaperPatternTint: Color = if (isDark) Color(0x1493B4D8) else Color(0x165A85B0),
    val chatIncomingCardBg: Color = if (isDark) Color(0xFF1E2936) else Color(0xFFFFFFFF),
    val chatIncomingCardShadow: Color = if (isDark) Color(0x33000000) else Color(0x14000000),
    val pinnedRowBg: Color = if (isDark) Color(0xFF1A2029) else Color(0xFFF6F8FA),
    val insetCardBg: Color = if (isDark) Color(0xFF1C1C1E) else Color(0xFFFFFFFF),
    val insetGroupedCanvasBg: Color = if (isDark) Color(0xFF000000) else Color(0xFFF2F2F7),
    val datePillBg: Color = if (isDark) Color(0xAA1C242F) else Color(0x883A5268),
    val datePillFg: Color = Color.White,
    val mediaTimePillBg: Color = Color(0x78000000),
    val mediaTimePillFg: Color = Color.White,
    val swipeMuteBg: Color = Color(0xFFFF9500),
    val swipeArchiveBg: Color = Color(0xFF8E8E93),
    val swipeDeleteBg: Color = Color(0xFFFF3B30),
    val swipeReadBg: Color = Color(0xFF007AFF),
    val swipePinBg: Color = Color(0xFF34C759),
) {
    val outgoingBubbleBrush: Brush
        get() = Brush.verticalGradient(listOf(outgoingBubbleTop, outgoingBubbleBottom))
}

fun resolveTelegramPalette(
    settings: TelegramThemeSettings,
    customTheme: CustomJsonThemeSummary? = null,
): TelegramPalette {
    val activePaletteSlots = customTheme?.palette?.takeIf { it.isNotEmpty() }
        ?: settings.customThemePalette.takeIf { !settings.activeCustomThemeId.isNullOrBlank() && it.isNotEmpty() }
    val activeAppearance = customTheme?.appearance ?: settings.customThemeAppearance
    if (activePaletteSlots != null) {
        val tokens = deriveCustomOpenBotTokens(activePaletteSlots, activeAppearance)
        val isDark = tokens.isDark
        val accent = tokens.accent
        val (outBubble, outText) = resolveChatBubbleColors(accent, tokens.bgCanvas, isDark, seeThrough = false)
        val outMeta = outText.copy(alpha = 0.78f)
        return TelegramPalette(
            isDark = isDark,
            topBarBackground = tokens.bgFrame,
            topBarContent = tokens.textPrimary,
            topBarSubtitle = tokens.textMuted,
            drawerHeaderStart = accent,
            drawerHeaderEnd = tokens.bgFrame,
            appBackground = tokens.bgCanvas,
            surfaceColor = tokens.bgSurface,
            elevatedSurface = tokens.bgSurfaceRaised,
            primaryAccent = accent,
            outgoingBubble = outBubble,
            incomingBubble = tokens.bgSurface,
            outgoingText = outText,
            incomingText = tokens.textPrimary,
            outgoingMeta = outMeta,
            incomingMeta = tokens.textMuted,
            checkMarkColor = accent,
            unreadBadgeActive = accent,
            unreadBadgeMuted = tokens.borderGrouped,
            secretGreen = tokens.success,
            destructiveRed = tokens.danger,
            goldMerit = tokens.warning,
            linkColor = tokens.accentText,
            codeBackground = tokens.bgSurfaceRaised,
            dividerColor = tokens.borderGrouped.copy(alpha = 0.65f),
            primaryText = tokens.textPrimary,
            secondaryText = tokens.textSecondary,
            hintText = tokens.textMuted,
            wallpaperStart = tokens.bgCanvas,
            wallpaperEnd = tokens.bgCanvas,
            doodleTint = accent.copy(alpha = 0.14f),
            settings = settings,
            isAppleStyle = true,
            outgoingBubbleTop = outBubble,
            outgoingBubbleBottom = outBubble,
            groupedBackground = tokens.bgFrame,
            accentHover = tokens.colors["--openbot-accent-hover"] ?: accent,
            inputBg = tokens.bgSurface,
            cardBg = tokens.bgSurface,
            modalBg = tokens.bgSheet,
            hoverBg = tokens.bgSurfaceRaised,
            borderColor = tokens.borderGrouped,
            servicePillBg = tokens.bgSurface,
            servicePillFg = tokens.textMuted,
            codeForeground = tokens.textPrimary,
            outgoingCheckMarkColor = outText,
            outgoingLinkColor = outText,
            outgoingReplyBarColor = outText,
            outgoingReactionTextColor = outText,
            topBarActionColor = tokens.accentText,
            searchCursorColor = accent,
            selectedPillBackground = accent,
            selectedPillContent = tokens.textOnAccent,
            unreadBadgeContent = tokens.textOnAccent,
            unreadBadgeMutedContent = tokens.textPrimary,
            sheetBg = tokens.bgSheet,
            groupedRowBg = tokens.bgSurface,
            groupedSecondaryText = tokens.textMuted,
            groupedBorder = tokens.borderGrouped,
            warningColor = tokens.warning,
            warningTextColor = tokens.colors["--openbot-warning-text"] ?: tokens.warning,
            warningSoftBg = tokens.colors["--openbot-warning-soft"] ?: tokens.warning.copy(alpha = 0.14f),
            successSoftBg = tokens.colors["--openbot-success-soft"] ?: tokens.success.copy(alpha = 0.14f),
            openBotTokens = tokens,
            frostedBarBg = tokens.bgFrame.copy(alpha = 0.92f),
            frostedBarDivider = tokens.borderGrouped.copy(alpha = 0.55f),
            chatCanvasBg = tokens.bgCanvas,
            chatWallpaperPatternTint = accent.copy(alpha = if (isDark) 0.08f else 0.09f),
            chatIncomingCardBg = tokens.bgSurface,
            pinnedRowBg = tokens.bgSurfaceRaised,
            insetCardBg = tokens.bgSurface,
            insetGroupedCanvasBg = tokens.bgFrame,
            datePillBg = if (isDark) Color(0xBD1C242F) else Color(0xB832495E),
        )
    }

    return when (settings.preset) {
        TelegramThemePreset.APPLE_DAY -> TelegramPalette(
            // Desktop v1.6.9 `sand-light` 4-step elevation ladder:
            // Sidebar/Grouped `#F5F5F5` -> Chrome `#FCFCFC` -> Stage `#FFFFFF` -> Input/Hover `#F1F1F1`
            isDark = false,
            topBarBackground = Color(0xFFFCFCFC),
            topBarContent = Color(0xFF1C1C1C),
            topBarSubtitle = Color(0xFF636366),
            drawerHeaderStart = Color(0xFF1E86FC),
            drawerHeaderEnd = Color(0xFF126FD4),
            appBackground = Color(0xFFFFFFFF),
            surfaceColor = Color(0xFFFFFFFF),
            elevatedSurface = Color(0xFFF1F1F1),
            primaryAccent = Color(0xFF126FD4),
            outgoingBubble = Color(0xFF126FD4),
            incomingBubble = Color(0xFFF1F1F1),
            outgoingText = Color(0xFFFFFFFF),
            incomingText = Color(0xFF1C1C1C),
            outgoingMeta = Color(0xFFE5F2FF),
            incomingMeta = Color(0xFF7A7A80),
            checkMarkColor = Color(0xFF0B6DD3),
            unreadBadgeActive = Color(0xFF126FD4),
            unreadBadgeMuted = Color(0xFFC7C7CC),
            secretGreen = Color(0xFF10AB61),
            destructiveRed = Color(0xFFE72E3B),
            goldMerit = Color(0xFFD99B26),
            linkColor = Color(0xFF0B6DD3),
            codeBackground = Color(0xFFF1F1F4),
            dividerColor = Color(0xFF1C1C1C).copy(alpha = 0.08f),
            primaryText = Color(0xFF1C1C1C),
            secondaryText = Color(0xFF636366),
            hintText = Color(0xFF8E8E93),
            wallpaperStart = Color(0xFFFFFFFF),
            wallpaperEnd = Color(0xFFFFFFFF),
            doodleTint = Color(0x12126FD4),
            settings = settings,
            isAppleStyle = true,
            outgoingBubbleTop = Color(0xFF1E86FC),
            outgoingBubbleBottom = Color(0xFF126FD4),
            groupedBackground = Color(0xFFF5F5F5),
            accentHover = Color(0xFF0B5DB8),
            inputBg = Color(0xFFF1F1F1),
            cardBg = Color(0xFFFFFFFF),
            modalBg = Color(0xFFFFFFFF),
            hoverBg = Color(0xFFF1F1F1),
            borderColor = Color(0xFFE5E5E7),
            servicePillBg = Color(0xFFF1F1F1),
            servicePillFg = Color(0xFF7A7A80),
            codeForeground = Color(0xFF1C1C1C),
            outgoingCheckMarkColor = Color(0xFFFFFFFF),
            outgoingLinkColor = Color(0xFFFFFFFF),
            outgoingReplyBarColor = Color(0xFFFFFFFF),
            outgoingReactionTextColor = Color(0xFFFFFFFF),
            topBarActionColor = Color(0xFF126FD4),
            searchCursorColor = Color(0xFF126FD4),
            selectedPillBackground = Color(0xFF126FD4),
            selectedPillContent = Color(0xFFFFFFFF),
            unreadBadgeContent = Color(0xFFFFFFFF),
            unreadBadgeMutedContent = Color(0xFF1C1C1C),
            outgoingCodeBg = Color(0x33000000),
            outgoingSubCardBg = Color.Black.copy(alpha = 0.20f),
            outgoingSubCardSelectedBg = Color.Black.copy(alpha = 0.30f),
            approveActionBg = Color(0xFF1A7F37),
            approveActionContent = Color.White,
            statusGreenText = Color(0xFF0E7C47),
            datePillBg = Color(0xB832495E),
        )

        TelegramThemePreset.APPLE_NIGHT -> TelegramPalette(
            // Desktop v1.6.9 `sand-dark` 4-step elevation ladder:
            // Sidebar/Grouped `#0E0E0E` -> Chrome `#121212` -> Stage `#161616` -> Elevated `#1F1F1F` (hover `#2C2C2C`)
            isDark = true,
            topBarBackground = Color(0xFF121212),
            topBarContent = Color(0xFFF5F5F5),
            topBarSubtitle = Color(0xFFA3A3A8),
            drawerHeaderStart = Color(0xFF1884FC),
            drawerHeaderEnd = Color(0xFF116DD2),
            appBackground = Color(0xFF161616),
            surfaceColor = Color(0xFF1F1F1F),
            elevatedSurface = Color(0xFF2C2C2C),
            primaryAccent = Color(0xFF0A84FF),
            outgoingBubble = Color(0xFF116DD2),
            incomingBubble = Color(0xFF1F1F1F),
            outgoingText = Color(0xFFFFFFFF),
            incomingText = Color(0xFFF5F5F5),
            outgoingMeta = Color(0xFFD6EBFF),
            incomingMeta = Color(0xFF8A8A8E),
            checkMarkColor = Color(0xFF4D9BFF),
            unreadBadgeActive = Color(0xFF0A84FF),
            unreadBadgeMuted = Color(0xFF48484A),
            secretGreen = Color(0xFF00BA69),
            destructiveRed = Color(0xFFFF6463),
            goldMerit = Color(0xFFF5B841),
            linkColor = Color(0xFF4D9BFF),
            codeBackground = Color(0xFF242424),
            dividerColor = Color.White.copy(alpha = 0.10f),
            primaryText = Color(0xFFF5F5F5),
            secondaryText = Color(0xFFA3A3A8),
            hintText = Color(0xFF76767C),
            wallpaperStart = Color(0xFF161616),
            wallpaperEnd = Color(0xFF161616),
            doodleTint = Color(0x160A84FF),
            settings = settings,
            isAppleStyle = true,
            outgoingBubbleTop = Color(0xFF1884FC),
            outgoingBubbleBottom = Color(0xFF116DD2),
            groupedBackground = Color(0xFF0E0E0E),
            accentHover = Color(0xFF1884FC),
            inputBg = Color(0xFF1F1F1F),
            cardBg = Color(0xFF1F1F1F),
            modalBg = Color(0xFF1F1F1F),
            hoverBg = Color(0xFF2C2C2C),
            borderColor = Color(0xFF2C2C2C),
            servicePillBg = Color(0xFF2C2C2C),
            servicePillFg = Color(0xFF9E9EA4),
            codeForeground = Color(0xFFE8E8EC),
            outgoingCheckMarkColor = Color(0xFFFFFFFF),
            outgoingLinkColor = Color(0xFFFFFFFF),
            outgoingReplyBarColor = Color(0xFFFFFFFF),
            outgoingReactionTextColor = Color(0xFFFFFFFF),
            topBarActionColor = Color(0xFF0A84FF),
            searchCursorColor = Color(0xFF0A84FF),
            selectedPillBackground = Color(0xFF0A84FF),
            selectedPillContent = Color(0xFFFFFFFF),
            unreadBadgeContent = Color(0xFFFFFFFF),
            unreadBadgeMutedContent = Color(0xFFFFFFFF),
            outgoingCodeBg = Color(0x33000000),
            outgoingSubCardBg = Color.Black.copy(alpha = 0.20f),
            outgoingSubCardSelectedBg = Color.Black.copy(alpha = 0.30f),
            approveActionBg = Color(0xFF1A7F37),
            approveActionContent = Color.White,
            statusGreenText = Color(0xFF00BA69),
            frostedBarBg = Color(0xE8121214),
            chatCanvasBg = Color(0xFF0D1117),
            chatIncomingCardBg = Color(0xFF1E1F24),
            pinnedRowBg = Color(0xFF19191C),
            datePillBg = Color(0xBD1B2028),
        )

        TelegramThemePreset.APPLE_TINTED -> TelegramPalette(
            isDark = true,
            topBarBackground = Color(0xFF181C22),
            topBarContent = Color(0xFFF5F7FA),
            topBarSubtitle = Color(0xFF949DA8),
            drawerHeaderStart = Color(0xFF1E8FFF),
            drawerHeaderEnd = Color(0xFF0A84FF),
            appBackground = Color(0xFF181C22),
            surfaceColor = Color(0xFF1E232B),
            elevatedSurface = Color(0xFF242A33),
            primaryAccent = Color(0xFF0A84FF),
            outgoingBubble = Color(0xFF0A84FF),
            incomingBubble = Color(0xFF242A33),
            outgoingText = Color(0xFFFFFFFF),
            incomingText = Color(0xFFF5F7FA),
            outgoingMeta = Color(0xFFD6EBFF),
            incomingMeta = Color(0xFF8E96A0),
            checkMarkColor = Color(0xFF0A84FF),
            unreadBadgeActive = Color(0xFF0A84FF),
            unreadBadgeMuted = Color(0xFF444D5A),
            secretGreen = Color(0xFF30D158),
            destructiveRed = Color(0xFFFF453A),
            goldMerit = Color(0xFFF5B841),
            linkColor = Color(0xFF409CFF),
            codeBackground = Color(0xFF242A33),
            dividerColor = Color.White.copy(alpha = 0.08f),
            primaryText = Color(0xFFF5F7FA),
            secondaryText = Color(0xFF949DA8),
            hintText = Color(0xFF5A6370),
            wallpaperStart = Color(0xFF181C22),
            wallpaperEnd = Color(0xFF181C22),
            doodleTint = Color(0x160A84FF),
            settings = settings,
            isAppleStyle = true,
            outgoingBubbleTop = Color(0xFF1E8FFF),
            outgoingBubbleBottom = Color(0xFF0A84FF),
            groupedBackground = Color(0xFF11151B),
            accentHover = Color(0xFF2994FF),
            inputBg = Color(0xFF242A33),
            cardBg = Color(0xFF222831),
            modalBg = Color(0xFF1E232B),
            hoverBg = Color(0xFF242A33),
            borderColor = Color(0xFF303844),
            servicePillBg = Color(0xFF242A33),
            servicePillFg = Color(0xFF8E96A0),
            codeForeground = Color(0xFFE5EAF0),
            outgoingCheckMarkColor = Color(0xFFFFFFFF),
            outgoingLinkColor = Color(0xFFFFFFFF),
            outgoingReplyBarColor = Color(0xFFFFFFFF),
            outgoingReactionTextColor = Color(0xFFFFFFFF),
            topBarActionColor = Color(0xFF0A84FF),
            searchCursorColor = Color(0xFF0A84FF),
            selectedPillBackground = Color(0xFF0A84FF),
            selectedPillContent = Color(0xFFFFFFFF),
            unreadBadgeContent = Color(0xFFFFFFFF),
            unreadBadgeMutedContent = Color(0xFFFFFFFF),
            outgoingCodeBg = Color(0x33000000),
            outgoingSubCardBg = Color.Black.copy(alpha = 0.20f),
            outgoingSubCardSelectedBg = Color.Black.copy(alpha = 0.30f),
            approveActionBg = Color(0xFF1A7F37),
            approveActionContent = Color.White,
            statusGreenText = Color(0xFF30D158),
        )

        TelegramThemePreset.DAY_BLUE -> TelegramPalette(
            isDark = false,
            topBarBackground = Color(0xFF517DA2),
            topBarContent = Color(0xFFFFFFFF),
            topBarSubtitle = Color(0xFFD2E5F6),
            drawerHeaderStart = Color(0xFF517DA2),
            drawerHeaderEnd = Color(0xFF3E678B),
            appBackground = Color(0xFFF0F2F5),
            surfaceColor = Color(0xFFFFFFFF),
            elevatedSurface = Color(0xFFF7F9FB),
            primaryAccent = Color(0xFF2AABEE),
            outgoingBubble = Color(0xFFEFFDDE),
            incomingBubble = Color(0xFFFFFFFF),
            outgoingText = Color(0xFF1F2328),
            incomingText = Color(0xFF1F2328),
            outgoingMeta = Color(0xFF55A14E),
            incomingMeta = Color(0xFF8E99A4),
            checkMarkColor = Color(0xFF4FAE4E),
            unreadBadgeActive = Color(0xFF4ECC5E),
            unreadBadgeMuted = Color(0xFFC4C9CC),
            secretGreen = Color(0xFF32A852),
            destructiveRed = Color(0xFFE53935),
            goldMerit = Color(0xFFD99B26),
            linkColor = Color(0xFF168ACD),
            codeBackground = Color(0x16295278),
            dividerColor = Color(0xFFE4E8EC),
            primaryText = Color(0xFF222222),
            secondaryText = Color(0xFF707579),
            hintText = Color(0xFF9AA1A8),
            wallpaperStart = Color(0xFFD5E6D0),
            wallpaperEnd = Color(0xFFA9C8B6),
            doodleTint = Color(0x28436A53),
            settings = settings,
        )

        TelegramThemePreset.CLASSIC_GREEN -> TelegramPalette(
            isDark = false,
            topBarBackground = Color(0xFF4A769A),
            topBarContent = Color(0xFFFFFFFF),
            topBarSubtitle = Color(0xFFD6E7F5),
            drawerHeaderStart = Color(0xFF4A769A),
            drawerHeaderEnd = Color(0xFF365E7D),
            appBackground = Color(0xFFEDF1EE),
            surfaceColor = Color(0xFFFFFFFF),
            elevatedSurface = Color(0xFFF6F9F6),
            primaryAccent = Color(0xFF196FA8),
            outgoingBubble = Color(0xFFE5F6DF),
            incomingBubble = Color(0xFFFFFFFF),
            outgoingText = Color(0xFF1B241B),
            incomingText = Color(0xFF1E2226),
            outgoingMeta = Color(0xFF2B6F2B),
            incomingMeta = Color(0xFF667077),
            checkMarkColor = Color(0xFF1F7A2E),
            unreadBadgeActive = Color(0xFF1F7A2E),
            unreadBadgeMuted = Color(0xFFC2C8CC),
            secretGreen = Color(0xFF1F7A2E),
            destructiveRed = Color(0xFFC62828),
            goldMerit = Color(0xFF9C6600),
            linkColor = Color(0xFF1565A8),
            codeBackground = Color(0x162E5D34),
            dividerColor = Color(0xFFE2E7E3),
            primaryText = Color(0xFF202321),
            secondaryText = Color(0xFF5D6560),
            hintText = Color(0xFF707873),
            wallpaperStart = Color(0xFFCBD9C4),
            wallpaperEnd = Color(0xFFA3BF9E),
            doodleTint = Color(0x2A3F623E),
            settings = settings,
            outgoingCheckMarkColor = Color(0xFF1F7A2E),
            outgoingLinkColor = Color(0xFF1565A8),
            outgoingReplyBarColor = Color(0xFF1565C0),
            selectedPillBackground = Color(0xFF196FA8),
            selectedPillContent = Color.White,
            unreadBadgeContent = Color.White,
        )

        TelegramThemePreset.NIGHT -> TelegramPalette(
            isDark = true,
            topBarBackground = Color(0xFF17212B),
            topBarContent = Color(0xFFF5F5F5),
            topBarSubtitle = Color(0xFF7F91A4),
            drawerHeaderStart = Color(0xFF1F2C3A),
            drawerHeaderEnd = Color(0xFF141D26),
            appBackground = Color(0xFF0E1621),
            surfaceColor = Color(0xFF17212B),
            elevatedSurface = Color(0xFF202B36),
            primaryAccent = Color(0xFF64B5EF),
            outgoingBubble = Color(0xFF2B5278),
            incomingBubble = Color(0xFF182533),
            outgoingText = Color(0xFFF5F5F5),
            incomingText = Color(0xFFF5F5F5),
            outgoingMeta = Color(0xFF7EB8E8),
            incomingMeta = Color(0xFF6D7F8F),
            checkMarkColor = Color(0xFF64B5EF),
            unreadBadgeActive = Color(0xFF3E99DC),
            unreadBadgeMuted = Color(0xFF3B4A59),
            secretGreen = Color(0xFF4CD964),
            destructiveRed = Color(0xFFFF5C5C),
            goldMerit = Color(0xFFF5B841),
            linkColor = Color(0xFF6EC1FF),
            codeBackground = Color(0x330B1119),
            dividerColor = Color(0xFF101921),
            primaryText = Color(0xFFF5F5F5),
            secondaryText = Color(0xFF8A9AA9),
            hintText = Color(0xFF5D6E7E),
            wallpaperStart = Color(0xFF0E1621),
            wallpaperEnd = Color(0xFF132131),
            doodleTint = Color(0x2264B5EF),
            settings = settings,
        )

        TelegramThemePreset.NIGHT_TINTED -> TelegramPalette(
            isDark = true,
            topBarBackground = Color(0xFF18222D),
            topBarContent = Color(0xFFF4F7FA),
            topBarSubtitle = Color(0xFF8498AE),
            drawerHeaderStart = Color(0xFF213245),
            drawerHeaderEnd = Color(0xFF15202B),
            appBackground = Color(0xFF101923),
            surfaceColor = Color(0xFF18222D),
            elevatedSurface = Color(0xFF223040),
            primaryAccent = Color(0xFF3E88F7),
            outgoingBubble = Color(0xFF2A4B7C),
            incomingBubble = Color(0xFF1D2A3A),
            outgoingText = Color(0xFFF6F8FB),
            incomingText = Color(0xFFF4F7FA),
            outgoingMeta = Color(0xFF8DB8FA),
            incomingMeta = Color(0xFF74889D),
            checkMarkColor = Color(0xFF6CA6FF),
            unreadBadgeActive = Color(0xFF3E88F7),
            unreadBadgeMuted = Color(0xFF3A4B5E),
            secretGreen = Color(0xFF48D568),
            destructiveRed = Color(0xFFFF6161),
            goldMerit = Color(0xFFF6C04A),
            linkColor = Color(0xFF75B0FF),
            codeBackground = Color(0x360C131C),
            dividerColor = Color(0xFF121C27),
            primaryText = Color(0xFFF4F7FA),
            secondaryText = Color(0xFF8C9FB3),
            hintText = Color(0xFF607387),
            wallpaperStart = Color(0xFF101923),
            wallpaperEnd = Color(0xFF172738),
            doodleTint = Color(0x243E88F7),
            settings = settings,
        )

        TelegramThemePreset.CUSTOM_ACCENT -> {
            val accent = Color(settings.customAccentArgb.toInt())
            val dark = settings.customDark
            val onAccent = wcagOnAccentTextColor(accent)
            if (dark) {
                val topBarBg = Color(0xFF121212)
                val appBg = Color(0xFF0F141B)
                val surfBg = Color(0xFF181E27)
                val rawOutBubble = Color(
                    red = (accent.red * 0.42f + 0.10f).coerceIn(0f, 1f),
                    green = (accent.green * 0.42f + 0.12f).coerceIn(0f, 1f),
                    blue = (accent.blue * 0.42f + 0.16f).coerceIn(0f, 1f),
                    alpha = 1f,
                )
                val (outBubble, outText) = resolveChatBubbleColors(rawOutBubble, appBg, isDark = true, seeThrough = false)
                val outAccentControl = ensureContrastOn(accent, outBubble, minRatio = 4.5, fallback = outText)
                val surfaceAccent = ensureContrastOn(accent, surfBg, minRatio = 4.5, fallback = Color(0xFFF5F7FA))
                val topBarAction = ensureContrastOn(accent, topBarBg, minRatio = 4.5, fallback = Color(0xFFF5F5F5))
                val outMeta = ensureContrastOn(Color(0xFFC8D4E3), outBubble, minRatio = 4.5, fallback = outText)
                TelegramPalette(
                    isDark = true,
                    topBarBackground = topBarBg,
                    topBarContent = Color(0xFFF5F5F5),
                    topBarSubtitle = Color(0xFFA3A3A8),
                    drawerHeaderStart = accent.copy(alpha = 0.85f),
                    drawerHeaderEnd = Color(0xFF161C24),
                    appBackground = appBg,
                    surfaceColor = surfBg,
                    elevatedSurface = Color(0xFF222A36),
                    primaryAccent = accent,
                    outgoingBubble = outBubble,
                    incomingBubble = Color(0xFF1D2430),
                    outgoingText = outText,
                    incomingText = Color(0xFFF3F5F8),
                    outgoingMeta = outMeta,
                    incomingMeta = Color(0xFF8E9BA8),
                    checkMarkColor = surfaceAccent,
                    unreadBadgeActive = accent,
                    unreadBadgeMuted = Color(0xFF3E4957),
                    secretGreen = Color(0xFF4CD964),
                    destructiveRed = Color(0xFFFF6463),
                    goldMerit = Color(0xFFF5B841),
                    linkColor = surfaceAccent,
                    codeBackground = Color(0x330A0E14),
                    dividerColor = Color(0xFF141A22),
                    primaryText = Color(0xFFF5F7FA),
                    secondaryText = Color(0xFF9AA5B4),
                    hintText = Color(0xFF7B8794),
                    wallpaperStart = Color(0xFF10151D),
                    wallpaperEnd = Color(0xFF1A2230),
                    doodleTint = accent.copy(alpha = 0.16f),
                    settings = settings,
                    outgoingBubbleTop = outBubble,
                    outgoingBubbleBottom = outBubble,
                    outgoingCheckMarkColor = outAccentControl,
                    outgoingLinkColor = outAccentControl,
                    outgoingReplyBarColor = outAccentControl,
                    outgoingReactionTextColor = outText,
                    topBarActionColor = topBarAction,
                    selectedPillBackground = accent,
                    selectedPillContent = onAccent,
                    unreadBadgeContent = onAccent,
                )
            } else {
                val topBarBg = Color(0xFFFCFCFC)
                val appBg = Color(0xFFF2F4F7)
                val surfBg = Color(0xFFFFFFFF)
                val rawOutBubble = Color(
                    red = (1f - (1f - accent.red) * 0.14f).coerceIn(0f, 1f),
                    green = (1f - (1f - accent.green) * 0.14f).coerceIn(0f, 1f),
                    blue = (1f - (1f - accent.blue) * 0.14f).coerceIn(0f, 1f),
                    alpha = 1f,
                )
                val (outBubble, outText) = resolveChatBubbleColors(rawOutBubble, appBg, isDark = false, seeThrough = false)
                val outAccentControl = ensureContrastOn(accent, outBubble, minRatio = 4.5, fallback = outText)
                val surfaceAccent = ensureContrastOn(accent, surfBg, minRatio = 4.5, fallback = Color(0xFF1C1C1C))
                val topBarAction = ensureContrastOn(accent, topBarBg, minRatio = 4.5, fallback = Color(0xFF1C1C1C))
                TelegramPalette(
                    isDark = false,
                    topBarBackground = topBarBg,
                    topBarContent = Color(0xFF1C1C1C),
                    topBarSubtitle = Color(0xFF636366),
                    drawerHeaderStart = accent,
                    drawerHeaderEnd = Color(
                        red = (accent.red * 0.75f).coerceIn(0f, 1f),
                        green = (accent.green * 0.75f).coerceIn(0f, 1f),
                        blue = (accent.blue * 0.75f).coerceIn(0f, 1f),
                        alpha = 1f,
                    ),
                    appBackground = appBg,
                    surfaceColor = surfBg,
                    elevatedSurface = Color(0xFFF8F9FC),
                    primaryAccent = accent,
                    outgoingBubble = outBubble,
                    incomingBubble = Color(0xFFFFFFFF),
                    outgoingText = outText,
                    incomingText = Color(0xFF1E2228),
                    outgoingMeta = outAccentControl,
                    incomingMeta = Color(0xFF636B75),
                    checkMarkColor = surfaceAccent,
                    unreadBadgeActive = accent,
                    unreadBadgeMuted = Color(0xFFC4C9D0),
                    secretGreen = Color(0xFF1F7A2E),
                    destructiveRed = Color(0xFFC62828),
                    goldMerit = Color(0xFF9C6600),
                    linkColor = surfaceAccent,
                    codeBackground = accent.copy(alpha = 0.10f),
                    dividerColor = Color(0xFFE5E8EE),
                    primaryText = Color(0xFF202328),
                    secondaryText = Color(0xFF5D646E),
                    hintText = Color(0xFF707882),
                    wallpaperStart = Color(
                        red = (1f - (1f - accent.red) * 0.22f).coerceIn(0f, 1f),
                        green = (1f - (1f - accent.green) * 0.22f).coerceIn(0f, 1f),
                        blue = (1f - (1f - accent.blue) * 0.22f).coerceIn(0f, 1f),
                        alpha = 1f,
                    ),
                    wallpaperEnd = Color(0xFFDDE4EE),
                    doodleTint = accent.copy(alpha = 0.16f),
                    settings = settings,
                    outgoingBubbleTop = outBubble,
                    outgoingBubbleBottom = outBubble,
                    outgoingCheckMarkColor = outAccentControl,
                    outgoingLinkColor = outAccentControl,
                    outgoingReplyBarColor = outAccentControl,
                    outgoingReactionTextColor = outText,
                    topBarActionColor = topBarAction,
                    selectedPillBackground = accent,
                    selectedPillContent = onAccent,
                    unreadBadgeContent = onAccent,
                )
            }
        }
    }
}

val LocalTelegramPalette = staticCompositionLocalOf { resolveTelegramPalette(TelegramThemeSettings()) }

@Composable
fun ProvideTelegramTheme(
    settings: TelegramThemeSettings,
    customThemes: List<CustomJsonThemeSummary> = emptyList(),
    content: @Composable () -> Unit,
) {
    val activeCustom = remember(settings.activeCustomThemeId, customThemes) {
        val id = settings.activeCustomThemeId?.takeIf { it.isNotBlank() } ?: return@remember null
        customThemes.firstOrNull { it.id == id }
    }
    val palette = remember(settings, activeCustom) { resolveTelegramPalette(settings, activeCustom) }
    val m3Scheme = remember(palette) {
        val onPrimaryInk = wcagOnAccentTextColor(palette.primaryAccent)
        if (palette.isDark) {
            darkColorScheme(
                primary = palette.primaryAccent,
                onPrimary = onPrimaryInk,
                background = palette.appBackground,
                surface = palette.surfaceColor,
                onSurface = palette.primaryText,
                surfaceVariant = palette.elevatedSurface,
                onSurfaceVariant = palette.secondaryText,
                error = palette.destructiveRed,
            )
        } else {
            lightColorScheme(
                primary = palette.primaryAccent,
                onPrimary = onPrimaryInk,
                background = palette.appBackground,
                surface = palette.surfaceColor,
                onSurface = palette.primaryText,
                surfaceVariant = palette.elevatedSurface,
                onSurfaceVariant = palette.secondaryText,
                error = palette.destructiveRed,
            )
        }
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context.findActivityOrNull()
            val window = activity?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !palette.isDark
                controller.isAppearanceLightNavigationBars = !palette.isDark
            }
        }
    }
    CompositionLocalProvider(LocalTelegramPalette provides palette) {
        MaterialTheme(colorScheme = m3Scheme, content = content)
    }
}

private tailrec fun Context.findActivityOrNull(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext?.findActivityOrNull()
    else -> null
}

@Composable
fun TelegramHairlineDivider(
    modifier: Modifier = Modifier,
    color: Color = LocalTelegramPalette.current.dividerColor,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(color),
    )
}

/**
 * Unified Telegram iOS translucent navigation header (`v2.8.0` Spec §8.3).
 * Renders a 52dp frosted bar with borderless `< Back` (+ optional unread pill),
 * centered bold title + optional subtitle, optional custom slots, and hairline bottom divider.
 */
@Composable
fun TelegramNavHeader(
    title: String,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    backLabel: String? = null,
    backBadgeCount: Int = 0,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    centerContent: (@Composable () -> Unit)? = null,
    showBottomDivider: Boolean = true,
) {
    val palette = LocalTelegramPalette.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(palette.frostedBarBg)
            .statusBarsPadding(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = 8.dp),
        ) {
            // Leading slot
            Box(
                modifier = Modifier.align(Alignment.CenterStart),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (leadingContent != null) {
                    leadingContent()
                } else if (onBack != null) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onBack)
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        TelegramIcon(
                            glyph = TelegramGlyph.CHEVRON_LEFT,
                            tint = palette.topBarActionColor,
                            size = 20.dp,
                        )
                        if (backBadgeCount > 0) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(palette.unreadBadgeActive)
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (backBadgeCount > 99) "99+" else backBadgeCount.toString(),
                                    color = palette.unreadBadgeContent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        } else if (!backLabel.isNullOrBlank()) {
                            Text(
                                text = backLabel,
                                color = palette.topBarActionColor,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Center title / custom content
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 84.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (centerContent != null) {
                    centerContent()
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = title,
                            style = TelegramTypography.navTitle,
                            color = palette.topBarContent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                style = TelegramTypography.navSubtitle,
                                color = palette.topBarSubtitle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Trailing slot
            if (trailingContent != null) {
                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    content = trailingContent,
                )
            }
        }
        if (showBottomDivider) {
            TelegramHairlineDivider(color = palette.frostedBarDivider)
        }
    }
}

/**
 * Procedural Telegram Android chat wallpaper renderer with geometric/dharma doodle vector motifs,
 * smooth multi-stop gradients, and configurable dim overlay.
 */
@Composable
fun TelegramChatWallpaperBackground(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    if (palette.settings.hasActiveBackdrop) {
        Box(modifier = modifier.fillMaxSize()) {
            OpenBotBackdropLayer(
                scene = palette.settings.backdropScene,
                isDark = palette.isDark,
                strength = palette.settings.boundedBackdropStrength,
                animated = palette.settings.animationsEnabled && !palette.settings.chatDetails.reducedMotion,
            )
            content()
        }
        return
    }
    val style = palette.settings.wallpaperStyle
    val dimAlpha = (palette.settings.wallpaperDimPercent.coerceIn(0, 80) / 100f)

    val (gradTop, gradBottom, motifTint) = remember(palette, style) {
        when (style) {
            TelegramWallpaperStyle.DOODLE_CLASSIC -> Triple(palette.wallpaperStart, palette.wallpaperEnd, palette.doodleTint)
            TelegramWallpaperStyle.OCEAN_MIST -> if (palette.isDark) {
                Triple(Color(0xFF0E2235), Color(0xFF14354B), Color(0x2664B5EF))
            } else {
                Triple(Color(0xFFCDE5F7), Color(0xFFD9F0E8), Color(0x263478A8))
            }
            TelegramWallpaperStyle.AURORA_NIGHT -> Triple(Color(0xFF12182B), Color(0xFF1E2D3D), Color(0x297EE8FA))
            TelegramWallpaperStyle.LOTUS_GOLD -> if (palette.isDark) {
                Triple(Color(0xFF1F1A14), Color(0xFF141822), Color(0x28F5B841))
            } else {
                Triple(Color(0xFFF7EFE0), Color(0xFFEBDCC3), Color(0x28B68224))
            }
            TelegramWallpaperStyle.FOREST_ZEN -> if (palette.isDark) {
                Triple(Color(0xFF102019), Color(0xFF152922), Color(0x2458C486))
            } else {
                Triple(Color(0xFFD5E8D4), Color(0xFFBCD8C1), Color(0x243A784C))
            }
            TelegramWallpaperStyle.SOLID_MINIMAL -> {
                if (palette.isAppleStyle) {
                    val top = palette.chatCanvasBg
                    val bottom = if (palette.isDark) palette.chatCanvasBg else Color(0xFFDFEAF5)
                    Triple(top, bottom, palette.chatWallpaperPatternTint)
                } else {
                    Triple(palette.appBackground, palette.appBackground, Color.Transparent)
                }
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(brush = Brush.verticalGradient(listOf(gradTop, gradBottom)))
            if (motifTint.alpha > 0f) {
                val cell = 96.dp.toPx().coerceAtLeast(64f)
                val cols = (size.width / cell).toInt() + 2
                val rows = (size.height / cell).toInt() + 2
                val stroke = Stroke(width = 1.4.dp.toPx())
                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        val staggerX = if (r % 2 == 1) cell * 0.48f else 0f
                        val cx = c * cell + staggerX + cell * 0.3f
                        val cy = r * cell + cell * 0.35f
                        when ((r * 7 + c * 3) % 5) {
                            0 -> {
                                // Paper plane glyph
                                val s = cell * 0.13f
                                val p = Path().apply {
                                    moveTo(cx - s, cy + s * 0.2f)
                                    lineTo(cx + s, cy - s * 0.8f)
                                    lineTo(cx + s * 0.25f, cy + s)
                                    lineTo(cx - s * 0.15f, cy + s * 0.35f)
                                    close()
                                }
                                drawPath(p, color = motifTint, style = stroke)
                            }
                            1 -> {
                                // Chat bubble outline
                                val s = cell * 0.14f
                                drawRoundRect(
                                    color = motifTint,
                                    topLeft = Offset(cx - s, cy - s * 0.7f),
                                    size = Size(s * 2f, s * 1.4f),
                                    cornerRadius = CornerRadius(s * 0.5f, s * 0.5f),
                                    style = stroke,
                                )
                            }
                            2 -> {
                                // 8-spoke Dharma / star motif
                                val s = cell * 0.11f
                                drawCircle(color = motifTint, radius = s, center = Offset(cx, cy), style = stroke)
                                for (k in 0 until 4) {
                                    val angle = (k * PI / 4.0)
                                    val dx = (cos(angle) * s * 1.35f).toFloat()
                                    val dy = (sin(angle) * s * 1.35f).toFloat()
                                    drawLine(motifTint, Offset(cx - dx, cy - dy), Offset(cx + dx, cy + dy), strokeWidth = stroke.width)
                                }
                            }
                            3 -> {
                                // Sparkle diamond
                                val s = cell * 0.10f
                                val p = Path().apply {
                                    moveTo(cx, cy - s)
                                    quadraticTo(cx, cy, cx + s, cy)
                                    quadraticTo(cx, cy, cx, cy + s)
                                    quadraticTo(cx, cy, cx - s, cy)
                                    quadraticTo(cx, cy, cx, cy - s)
                                    close()
                                }
                                drawPath(p, color = motifTint, style = stroke)
                            }
                            else -> {
                                // Ringed planet
                                val s = cell * 0.09f
                                drawCircle(color = motifTint, radius = s, center = Offset(cx, cy), style = stroke)
                                drawOval(
                                    color = motifTint,
                                    topLeft = Offset(cx - s * 1.7f, cy - s * 0.45f),
                                    size = Size(s * 3.4f, s * 0.9f),
                                    style = stroke,
                                )
                            }
                        }
                    }
                }
            }
            if (dimAlpha > 0f) {
                drawRect(color = Color.Black.copy(alpha = dimAlpha))
            }
        }
        content()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TelegramBottomSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!visible) return
    val palette = LocalTelegramPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.sheetBg,
        contentColor = palette.primaryText,
        scrimColor = Color.Black.copy(alpha = 0.46f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .width(38.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(palette.hintText.copy(alpha = 0.45f)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 12.dp),
        ) {
            content()
            Spacer(Modifier.height(4.dp))
        }
    }
}

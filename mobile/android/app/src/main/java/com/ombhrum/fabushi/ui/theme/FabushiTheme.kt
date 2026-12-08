package com.ombhrum.fabushi.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Telegram iOS inspired color tokens for crisp light and dark mobile surfaces. */
@Immutable
data class FabushiColors(
    val accent: Color,
    val groupedBackground: Color,
    val cardSurface: Color,
    val chatBackground: Color,
    val outgoingBubble: Color,
    val incomingBubble: Color,
    val outgoingText: Color,
    val incomingText: Color,
    val secondaryText: Color,
    val divider: Color,
    val onlineGreen: Color,
    val warningOrange: Color,
    val dangerRed: Color,
    val botBadgeBg: Color,
    val botBadgeText: Color,
)

private val LightFabushiColors = FabushiColors(
    accent = Color(0xFF007AFF),
    groupedBackground = Color(0xFFF2F2F7),
    cardSurface = Color(0xFFFFFFFF),
    chatBackground = Color(0xFFEFEFF4),
    outgoingBubble = Color(0xFFDCF8C6),
    incomingBubble = Color(0xFFFFFFFF),
    outgoingText = Color(0xFF111827),
    incomingText = Color(0xFF111827),
    secondaryText = Color(0xFF6B7280),
    divider = Color(0x1F000000),
    onlineGreen = Color(0xFF34C759),
    warningOrange = Color(0xFFFF9500),
    dangerRed = Color(0xFFFF3B30),
    botBadgeBg = Color(0x1A007AFF),
    botBadgeText = Color(0xFF0062CC),
)

private val DarkFabushiColors = FabushiColors(
    accent = Color(0xFF2AABEE),
    groupedBackground = Color(0xFF000000),
    cardSurface = Color(0xFF1C1C1E),
    chatBackground = Color(0xFF0E1621),
    outgoingBubble = Color(0xFF2B5278),
    incomingBubble = Color(0xFF182533),
    outgoingText = Color(0xFFF3F4F6),
    incomingText = Color(0xFFF3F4F6),
    secondaryText = Color(0xFF9CA3AF),
    divider = Color(0x26FFFFFF),
    onlineGreen = Color(0xFF30D158),
    warningOrange = Color(0xFFFF9F0A),
    dangerRed = Color(0xFFFF453A),
    botBadgeBg = Color(0x332AABEE),
    botBadgeText = Color(0xFF64D2FF),
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF007AFF),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6EAFF),
    onPrimaryContainer = Color(0xFF00325A),
    secondary = Color(0xFF2AABEE),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0C4A6E),
    background = Color(0xFFF2F2F7),
    onBackground = Color(0xFF111827),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFE5E7EB),
    onSurfaceVariant = Color(0xFF6B7280),
    outline = Color(0xFFD1D5DB),
    outlineVariant = Color(0x1F000000),
    error = Color(0xFFFF3B30),
    onError = Color.White,
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF2AABEE),
    onPrimary = Color(0xFF001E30),
    primaryContainer = Color(0xFF173B59),
    onPrimaryContainer = Color(0xFFCDE9FF),
    secondary = Color(0xFF64D2FF),
    onSecondary = Color(0xFF002736),
    secondaryContainer = Color(0xFF1E3A52),
    onSecondaryContainer = Color(0xFFCAE9FF),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF3F4F6),
    surface = Color(0xFF1C1C1E),
    onSurface = Color(0xFFF3F4F6),
    surfaceVariant = Color(0xFF2C2C2E),
    onSurfaceVariant = Color(0xFF9CA3AF),
    outline = Color(0xFF3A3A3C),
    outlineVariant = Color(0x26FFFFFF),
    error = Color(0xFFFF453A),
    onError = Color.White,
)

private val FabushiTypography = Typography(
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 26.sp),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp),
    titleSmall = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, lineHeight = 16.sp),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, lineHeight = 14.sp),
)

val LocalFabushiColors = staticCompositionLocalOf { LightFabushiColors }

@Composable
fun FabushiTheme(
    themeMode: String = "system",
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode.lowercase()) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val scheme = if (isDark) DarkColorScheme else LightColorScheme
    val ext = if (isDark) DarkFabushiColors else LightFabushiColors

    CompositionLocalProvider(LocalFabushiColors provides ext) {
        MaterialTheme(
            colorScheme = scheme,
            typography = FabushiTypography,
            content = content,
        )
    }
}

/** Deterministic avatar background palette for human & bot initials circles. */
fun avatarColorForId(id: Long): Color {
    val palette = listOf(
        Color(0xFF007AFF),
        Color(0xFF34C759),
        Color(0xFF5856D6),
        Color(0xFFFF9500),
        Color(0xFFFF2D55),
        Color(0xFF00C7BE),
        Color(0xFFAF52DE),
    )
    val idx = ((id % palette.size) + palette.size).toInt() % palette.size
    return palette[idx]
}

package com.ombhrum.fabushi.telegram

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * OpenBot 4-Tab Appearance Studio (`R10`, `F01`–`F04`, `F34`, `E01`, `E02`):
 * - Live interactive chat preview with contrast-aware OKLab outgoing bubble polarity
 * - Tab 0 (`Theme`): All 4 modes (Light / Dark / Tinted / Classic) + 8 accents + Custom 12-Slot JSON Themes
 * - Tab 1 (`Colors`): Message color mode + all 11 OKLab presets (`red`..`pink`)
 * - Tab 2 (`Backdrop`): All 6 scenes + None (static tiles frozen at `t=42.0f`) + Calm-Vivid + See-Through Bubbles
 * - Tab 3 (`Chat`): Corner radius, font size, thinking/memory/plans, `hapticsEnabled`, and `reducedMotion`
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OpenBotAppearanceStudioContent(
    cur: TelegramThemeSettings,
    palette: TelegramPalette,
    isZh: Boolean,
    onUpdateTheme: ((TelegramThemeSettings) -> TelegramThemeSettings) -> Unit,
    customThemes: List<CustomJsonThemeSummary> = emptyList(),
    onValidateCustomTheme: ((String) -> Result<JSONObject>)? = null,
    onSaveCustomTheme: (String) -> Unit = {},
    onDeleteCustomTheme: (String) -> Unit = {},
    onRefreshCustomThemes: () -> Unit = {},
) {
    var activeTab by remember { mutableIntStateOf(0) } // 0=Theme, 1=Colors, 2=Backdrop, 3=Chat
    var customJsonDraft by remember { mutableStateOf("") }
    var customThemeError by remember { mutableStateOf<String?>(null) }
    var customThemeValidating by remember { mutableStateOf(false) }
    var showJsonImporter by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        onRefreshCustomThemes()
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 1. Live Interactive Chat Preview Card (contrast-aware OKLab outgoing bubble text polarity!)
        val previewOutgoingBase = when (cur.messageColorMode) {
            MessageColorMode.NONE -> palette.primaryAccent
            MessageColorMode.CUSTOM -> Color(cur.customMessageColorArgb.toInt())
            MessageColorMode.AGENT -> palette.primaryAccent
        }
        val seeThrough = cur.hasActiveBackdrop && cur.chatDetails.seeThroughBubbles
        val previewCanvas = if (cur.hasActiveBackdrop) {
            resolveWashedBackdropColor(cur.backdropScene, palette.isDark, cur.boundedBackdropStrength)
        } else {
            palette.appBackground
        }
        val (resolvedOutgoingFill, resolvedOutgoingFg) = remember(
            previewOutgoingBase,
            previewCanvas,
            palette.isDark,
            seeThrough,
        ) {
            resolveChatBubbleColors(
                baseColor = previewOutgoingBase,
                canvasColor = previewCanvas,
                isDark = palette.isDark,
                seeThrough = seeThrough,
            )
        }
        val bubbleRadius = cur.boundedCornerDp

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = palette.appBackground,
            border = BorderStroke(0.75.dp, palette.groupedBorder),
            modifier = Modifier
                .fillMaxWidth()
                .height(166.dp),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (cur.hasActiveBackdrop) {
                    OpenBotBackdropLayer(
                        scene = cur.backdropScene,
                        isDark = palette.isDark,
                        strength = cur.boundedBackdropStrength,
                        animated = cur.animationsEnabled && !cur.chatDetails.reducedMotion,
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                ) {
                    // Incoming preview bubble
                    Surface(
                        shape = RoundedCornerShape(bubbleRadius),
                        color = if (seeThrough) palette.incomingBubble.copy(alpha = 0.84f) else palette.incomingBubble,
                    ) {
                        Text(
                            text = if (isZh) "早安！今天的定时简报与代码检查已就绪。" else "Morning! Daily brief and code checks are ready.",
                            color = palette.incomingText,
                            fontSize = cur.boundedFontSp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                    // Outgoing preview bubble with contrast-safe text polarity (never hardcoded white!)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Surface(
                            shape = RoundedCornerShape(bubbleRadius),
                            color = resolvedOutgoingFill,
                        ) {
                            Text(
                                text = if (isZh) "太棒了，顺便把上下文压缩一下 ✨" else "Awesome, compact the context too ✨",
                                color = resolvedOutgoingFg,
                                fontSize = cur.boundedFontSp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }

        // 2. OpenBot 4-Tab Segmented Bar
        val tabs = listOf(
            if (isZh) "主题" else "Theme",
            if (isZh) "配色" else "Colors",
            if (isZh) "背景" else "Backdrop",
            if (isZh) "对话" else "Chat",
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.groupedRowBg)
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            tabs.forEachIndexed { idx, label ->
                val sel = activeTab == idx
                Surface(
                    shape = RoundedCornerShape(11.dp),
                    color = if (sel) palette.surfaceColor else Color.Transparent,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(11.dp))
                        .clickable { activeTab = idx },
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (sel) palette.primaryText else palette.groupedSecondaryText,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }

        // 3. Active Tab Surface
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = palette.cardBg,
            border = BorderStroke(0.6.dp, palette.groupedBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (activeTab) {
                    0 -> {
                        // All 4 Theme Modes (Light / Dark / Tinted / Classic)
                        Text(
                            text = if (isZh) "外观模式 (4 种)" else "Theme Mode (4)",
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val modeItems = listOf(
                            Triple(TelegramThemePreset.APPLE_DAY, if (isZh) "明亮" else "Day", Color(0xFFFFFFFF) to Color(0xFF1D1D1F)),
                            Triple(TelegramThemePreset.APPLE_NIGHT, if (isZh) "深色" else "Night", Color(0xFF1A1A1A) to Color(0xFFF5F5F7)),
                            Triple(TelegramThemePreset.APPLE_TINTED, if (isZh) "靛蓝" else "Tinted", Color(0xFF181C22) to Color(0xFFF5F7FA)),
                            Triple(TelegramThemePreset.CLASSIC_GREEN, if (isZh) "经典" else "Classic", Color(0xFFEDF1EE) to Color(0xFF202321)),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            modeItems.forEach { (preset, label, previewColors) ->
                                val selected = cur.activeCustomThemeId.isNullOrBlank() && cur.preset == preset
                                val accentBar = if (preset == TelegramThemePreset.CLASSIC_GREEN) Color(0xFF39A5DB) else Color(0xFF126FD4)
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = previewColors.first,
                                    modifier = Modifier
                                        .weight(1f)
                                        .border(
                                            width = if (selected) 2.dp else 1.dp,
                                            color = if (selected) palette.primaryAccent else palette.borderColor,
                                            shape = RoundedCornerShape(12.dp),
                                        )
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            onUpdateTheme {
                                                it.copy(
                                                    preset = preset,
                                                    wallpaperStyle = TelegramWallpaperStyle.SOLID_MINIMAL,
                                                    wallpaperDimPercent = 0,
                                                    activeCustomThemeId = null,
                                                    customThemePalette = emptyMap(),
                                                    customThemeAppearance = null,
                                                )
                                            }
                                        },
                                ) {
                                    Column(
                                        modifier = Modifier.padding(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(12.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(accentBar),
                                        )
                                        Text(
                                            text = label,
                                            color = previewColors.second,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }

                        // 8 Desktop Accent Swatches
                        Text(
                            text = if (isZh) "强调色板 (8 色)" else "Accent Swatches (8)",
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            DesktopV166AccentSwatches.forEach { argb ->
                                val sel = cur.activeCustomThemeId.isNullOrBlank() &&
                                    cur.customAccentArgb == argb &&
                                    cur.preset == TelegramThemePreset.CUSTOM_ACCENT
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(Color(argb.toInt()))
                                        .border(
                                            width = if (sel) 2.5.dp else 1.dp,
                                            color = if (sel) palette.primaryText else palette.borderColor,
                                            shape = CircleShape,
                                        )
                                        .clickable {
                                            onUpdateTheme {
                                                it.copy(
                                                    preset = TelegramThemePreset.CUSTOM_ACCENT,
                                                    customAccentArgb = argb,
                                                    customDark = cur.isDarkEffective,
                                                    activeCustomThemeId = null,
                                                    customThemePalette = emptyMap(),
                                                    customThemeAppearance = null,
                                                )
                                            }
                                        },
                                )
                            }
                        }

                        // Custom 12-Slot JSON Themes Section (F02 / E01)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (isZh) "自定义 JSON 主题 (12 槽位)" else "Custom JSON Themes (12 Slots)",
                                color = palette.groupedSecondaryText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            TextButton(
                                onClick = {
                                    showJsonImporter = !showJsonImporter
                                    customThemeError = null
                                },
                                modifier = Modifier.testTag("appearance-custom-json-toggle"),
                            ) {
                                Text(
                                    text = if (showJsonImporter) {
                                        if (isZh) "收起导入" else "Hide Import"
                                    } else {
                                        if (isZh) "+ 导入 JSON" else "+ Import JSON"
                                    },
                                    color = palette.primaryAccent,
                                    fontSize = 12.sp,
                                )
                            }
                        }

                        if (customThemes.isEmpty()) {
                            Text(
                                text = if (isZh) {
                                    "尚未导入自定义 JSON 主题。支持 12 槽位色板校验与 CSS 注入防护（异常安全回退 #1a1a1a）。"
                                } else {
                                    "No saved custom JSON themes yet. Validated against 12 required slots with CSS-injection guard (safe #1a1a1a fallback)."
                                },
                                color = palette.groupedSecondaryText,
                                fontSize = 12.sp,
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                customThemes.forEach { theme ->
                                    val isActive = cur.activeCustomThemeId == theme.id
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isActive) palette.primaryAccent.copy(alpha = 0.14f) else palette.groupedRowBg,
                                        border = BorderStroke(
                                            width = if (isActive) 1.5.dp else 0.75.dp,
                                            color = if (isActive) palette.primaryAccent else palette.groupedBorder,
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                onUpdateTheme {
                                                    it.copy(
                                                        activeCustomThemeId = theme.id,
                                                        customThemePalette = theme.palette,
                                                        customThemeAppearance = theme.appearance,
                                                    )
                                                }
                                            },
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            // 4-dot palette preview
                                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                                listOf("canvas", "surface", "accent", "text").forEach { slot ->
                                                    val dotHex = theme.palette[slot] ?: SAFE_FALLBACK_CANVAS_HEX
                                                    val dotColor = parsePlushHexOrNull(dotHex) ?: Color(0xFF1A1A1A)
                                                    Box(
                                                        modifier = Modifier
                                                            .size(12.dp)
                                                            .clip(CircleShape)
                                                            .background(dotColor)
                                                            .border(0.5.dp, palette.groupedBorder, CircleShape),
                                                    )
                                                }
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = theme.name,
                                                    color = palette.primaryText,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = theme.appearance,
                                                    color = palette.groupedSecondaryText,
                                                    fontSize = 11.sp,
                                                )
                                            }
                                            if (isActive) {
                                                TelegramIcon(TelegramGlyph.CHECK_SINGLE, tint = palette.primaryAccent, size = 16.dp)
                                            }
                                            TextButton(
                                                onClick = {
                                                    if (isActive) {
                                                        onUpdateTheme {
                                                            it.copy(
                                                                activeCustomThemeId = null,
                                                                customThemePalette = emptyMap(),
                                                                customThemeAppearance = null,
                                                            )
                                                        }
                                                    }
                                                    onDeleteCustomTheme(theme.id)
                                                },
                                            ) {
                                                Text(
                                                    text = if (isZh) "删除" else "Delete",
                                                    color = palette.destructiveRed,
                                                    fontSize = 11.sp,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (!cur.activeCustomThemeId.isNullOrBlank()) {
                            TextButton(
                                onClick = {
                                    onUpdateTheme {
                                        it.copy(
                                            activeCustomThemeId = null,
                                            customThemePalette = emptyMap(),
                                            customThemeAppearance = null,
                                        )
                                    }
                                },
                            ) {
                                Text(
                                    text = if (isZh) "恢复内置主题" else "Clear Custom Theme",
                                    color = palette.primaryAccent,
                                    fontSize = 12.sp,
                                )
                            }
                        }

                        if (showJsonImporter) {
                            OutlinedTextField(
                                value = customJsonDraft,
                                onValueChange = {
                                    customJsonDraft = it
                                    customThemeError = null
                                },
                                label = { Text(if (isZh) "粘贴 12 槽位主题 JSON" else "Paste 12-slot Theme JSON") },
                                placeholder = {
                                    Text(
                                        text = "{\"name\":\"Obsidian\",\"appearance\":\"dark\",\"palette\":{\"canvas\":\"#1a1a1a\",...}}",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                    )
                                },
                                minLines = 3,
                                maxLines = 6,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = palette.primaryText,
                                    unfocusedTextColor = palette.primaryText,
                                    cursorColor = palette.searchCursorColor,
                                    focusedBorderColor = palette.primaryAccent,
                                    unfocusedBorderColor = palette.borderColor,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("appearance-custom-json-input"),
                            )
                            customThemeError?.let { err ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = palette.destructiveRed.copy(alpha = 0.12f),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = err,
                                        color = palette.destructiveRed,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(10.dp),
                                    )
                                }
                            }
                            Button(
                                enabled = customJsonDraft.isNotBlank() && !customThemeValidating,
                                onClick = {
                                    val payload = customJsonDraft.trim()
                                    if (onValidateCustomTheme != null) {
                                        customThemeValidating = true
                                        customThemeError = null
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) { onValidateCustomTheme(payload) }
                                            customThemeValidating = false
                                            result.onSuccess { resp ->
                                                val valid = resp.optBoolean("valid", false)
                                                if (valid) {
                                                    onSaveCustomTheme(payload)
                                                    customJsonDraft = ""
                                                    showJsonImporter = false
                                                } else {
                                                    val code = resp.optNonNullString("errorCode", "INVALID_THEME").ifBlank { "INVALID_THEME" }
                                                    val msg = resp.optNonNullString("error").ifBlank {
                                                        if (isZh) "主题校验失败" else "Theme validation failed"
                                                    }
                                                    val fb = resp.optNonNullString("fallbackCanvas", SAFE_FALLBACK_CANVAS_HEX)
                                                        .ifBlank { SAFE_FALLBACK_CANVAS_HEX }
                                                    customThemeError = "$code: $msg (fallback $fb)"
                                                }
                                            }.onFailure { err ->
                                                customThemeError = "${err.message ?: "Invalid JSON"} (fallback $SAFE_FALLBACK_CANVAS_HEX)"
                                            }
                                        }
                                    } else {
                                        onSaveCustomTheme(payload)
                                        customJsonDraft = ""
                                        showJsonImporter = false
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.primaryAccent,
                                    contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("appearance-custom-json-save"),
                            ) {
                                Text(
                                    text = if (customThemeValidating) {
                                        if (isZh) "校验中…" else "Validating…"
                                    } else {
                                        if (isZh) "校验并保存自定义主题" else "Validate & Save Theme"
                                    },
                                )
                            }
                        }
                    }

                    1 -> {
                        // Message Color Mode + all 11 OKLab Chat Color Presets
                        Text(
                            text = if (isZh) "消息气泡配色模式" else "Message Bubble Color Mode",
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MessageColorMode.entries.forEach { mode ->
                                val sel = cur.messageColorMode == mode
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (sel) palette.primaryAccent else palette.groupedRowBg,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { onUpdateTheme { it.copy(messageColorMode = mode) } },
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 9.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = if (isZh) mode.labelZh else mode.labelEn,
                                            color = if (sel) solidBubbleTextColor(palette.primaryAccent) else palette.primaryText,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            text = if (isZh) "OpenBot 11 色 OKLab 精选调色板" else "OpenBot 11 OKLab Message Colors",
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OPENBOT_CHAT_COLOR_PRESETS.forEach { preset ->
                                val sel = cur.messageColorMode == MessageColorMode.CUSTOM && cur.customMessageColorArgb == preset.argb
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            onUpdateTheme {
                                                it.copy(
                                                    messageColorMode = MessageColorMode.CUSTOM,
                                                    customMessageColorArgb = preset.argb,
                                                )
                                            }
                                        }
                                        .padding(4.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .background(Color(preset.argb.toInt()))
                                            .border(
                                                width = if (sel) 2.5.dp else 1.dp,
                                                color = if (sel) palette.primaryText else palette.borderColor,
                                                shape = CircleShape,
                                            ),
                                    )
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = if (isZh) preset.labelZh else preset.labelEn,
                                        color = palette.groupedSecondaryText,
                                        fontSize = 10.sp,
                                    )
                                }
                            }
                        }
                    }

                    2 -> {
                        // All 6 Procedural Ambient Backdrop Scenes + None + Calm-Vivid + See-through bubbles
                        Text(
                            text = if (isZh) "程序化自然背景场景（后台自动休眠省电）" else "Ambient Backdrop Scenes (Lifecycle-Aware)",
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        OpenBotBackdropScene.entries.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                pair.forEach { scene ->
                                    val sel = cur.backdropScene == scene
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = Color(if (palette.isDark) scene.baseDarkArgb else scene.baseLightArgb),
                                        border = BorderStroke(
                                            width = if (sel) 2.dp else 0.75.dp,
                                            color = if (sel) palette.primaryAccent else palette.groupedBorder,
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(64.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .clickable { onUpdateTheme { it.copy(backdropScene = scene) } },
                                    ) {
                                        Box(modifier = Modifier.fillMaxSize()) {
                                            if (scene != OpenBotBackdropScene.NONE) {
                                                OpenBotBackdropLayer(
                                                    scene = scene,
                                                    isDark = palette.isDark,
                                                    strength = cur.boundedBackdropStrength,
                                                    animated = false,
                                                )
                                            }
                                            Text(
                                                text = if (isZh) scene.labelZh else scene.labelEn,
                                                color = palette.primaryText,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 13.sp,
                                                modifier = Modifier
                                                    .align(Alignment.BottomStart)
                                                    .padding(8.dp),
                                            )
                                        }
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }

                        if (cur.hasActiveBackdrop) {
                            Text(
                                text = if (isZh) {
                                    "场景层次感（柔和 → 鲜明）：${(cur.boundedBackdropStrength * 100).roundToInt()}%"
                                } else {
                                    "Backdrop Strength (Calm → Vivid): ${(cur.boundedBackdropStrength * 100).roundToInt()}%"
                                },
                                color = palette.primaryText,
                                fontSize = 13.sp,
                            )
                            Slider(
                                value = cur.boundedBackdropStrength,
                                onValueChange = { v -> onUpdateTheme { it.copy(backdropStrength = v.coerceIn(0f, 1f)) } },
                                valueRange = 0f..1f,
                            )
                            StudioSwitchRow(
                                label = if (isZh) "半透明磨砂消息气泡" else "See-through frosted bubbles",
                                checked = cur.chatDetails.seeThroughBubbles,
                                palette = palette,
                                onCheckedChange = { v ->
                                    onUpdateTheme { it.copy(chatDetails = it.chatDetails.copy(seeThroughBubbles = v)) }
                                },
                            )
                        }
                    }

                    else -> {
                        // Chat Details, Typography, Haptics & Reduced Motion
                        Text(
                            text = if (isZh) "气泡圆角：${cur.bubbleCornerRadiusDp}dp" else "Bubble Corner Radius: ${cur.bubbleCornerRadiusDp}dp",
                            color = palette.primaryText,
                            fontSize = 13.sp,
                        )
                        Slider(
                            value = cur.bubbleCornerRadiusDp.toFloat(),
                            onValueChange = { v -> onUpdateTheme { it.copy(bubbleCornerRadiusDp = v.roundToInt().coerceIn(4, 18)) } },
                            valueRange = 4f..18f,
                        )

                        Text(
                            text = if (isZh) "消息字号：${cur.messageFontSizeSp}sp" else "Message Font Size: ${cur.messageFontSizeSp}sp",
                            color = palette.primaryText,
                            fontSize = 13.sp,
                        )
                        Slider(
                            value = cur.messageFontSizeSp.toFloat(),
                            onValueChange = { v -> onUpdateTheme { it.copy(messageFontSizeSp = v.roundToInt().coerceIn(12, 22)) } },
                            valueRange = 12f..22f,
                        )

                        StudioSwitchRow(
                            label = if (isZh) "显示思考与执行步骤胶囊" else "Show thinking & tool step pills",
                            checked = cur.chatDetails.showThinkingSteps,
                            palette = palette,
                            onCheckedChange = { v ->
                                onUpdateTheme { it.copy(chatDetails = it.chatDetails.copy(showThinkingSteps = v)) }
                            },
                        )
                        StudioSwitchRow(
                            label = if (isZh) "显示记忆变更与删除线对比" else "Show memory changes",
                            checked = cur.chatDetails.showMemoryChanges,
                            palette = palette,
                            onCheckedChange = { v ->
                                onUpdateTheme { it.copy(chatDetails = it.chatDetails.copy(showMemoryChanges = v)) }
                            },
                        )
                        StudioSwitchRow(
                            label = if (isZh) "任务清单完成后自动折叠" else "Auto-collapse completed plans",
                            checked = cur.chatDetails.collapseCompletedPlans,
                            palette = palette,
                            onCheckedChange = { v ->
                                onUpdateTheme { it.copy(chatDetails = it.chatDetails.copy(collapseCompletedPlans = v)) }
                            },
                        )
                        StudioSwitchRow(
                            label = if (isZh) "触感反馈（滑动回复/表情反应/发送）" else "Haptic feedback (swipe, react, send)",
                            checked = cur.chatDetails.hapticsEnabled,
                            palette = palette,
                            switchModifier = Modifier.testTag("settings-haptics-toggle"),
                            onCheckedChange = { v ->
                                onUpdateTheme { it.copy(chatDetails = it.chatDetails.copy(hapticsEnabled = v)) }
                            },
                        )
                        StudioSwitchRow(
                            label = if (isZh) "减弱动态效果（静态背景与即时转场）" else "Reduced motion (static backdrops & instant transitions)",
                            checked = cur.chatDetails.reducedMotion,
                            palette = palette,
                            switchModifier = Modifier.testTag("settings-reduced-motion-toggle"),
                            onCheckedChange = { v ->
                                onUpdateTheme { it.copy(chatDetails = it.chatDetails.copy(reducedMotion = v)) }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioSwitchRow(
    label: String,
    checked: Boolean,
    palette: TelegramPalette,
    switchModifier: Modifier = Modifier,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, color = palette.primaryText, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = switchModifier)
    }
}

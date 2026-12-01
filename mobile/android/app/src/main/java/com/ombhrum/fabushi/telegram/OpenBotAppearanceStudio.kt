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
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * OpenBot Mobile 4-Tab Appearance Studio (`apps/mobile/src/features/settings/screens/appearance-settings-screen.tsx`):
 * - Live interactive chat preview card over the active procedural ambient backdrop
 * - 4 tabs: `主题 / Theme` | `配色 / Colors` | `背景 / Backdrop` | `对话 / Chat`
 * - Persists immediately via `onUpdateTheme`
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OpenBotAppearanceStudioContent(
    cur: TelegramThemeSettings,
    palette: TelegramPalette,
    isZh: Boolean,
    onUpdateTheme: ((TelegramThemeSettings) -> TelegramThemeSettings) -> Unit,
) {
    var activeTab by remember { mutableIntStateOf(0) } // 0=Theme, 1=Colors, 2=Backdrop, 3=Chat

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 1. Live Interactive Chat Preview Card
        val previewOutgoingColor = when (cur.messageColorMode) {
            MessageColorMode.NONE -> palette.primaryAccent
            MessageColorMode.CUSTOM -> Color(cur.customMessageColorArgb.toInt())
            MessageColorMode.AGENT -> palette.primaryAccent
        }
        val seeThrough = cur.hasActiveBackdrop && cur.chatDetails.seeThroughBubbles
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
                        color = if (seeThrough) palette.incomingBubble.copy(alpha = 0.78f) else palette.incomingBubble,
                    ) {
                        Text(
                            text = if (isZh) "早安！今天的定时简报与代码检查已就绪。" else "Morning! Daily brief and code checks are ready.",
                            color = palette.incomingText,
                            fontSize = cur.boundedFontSp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                    // Outgoing preview bubble
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Surface(
                            shape = RoundedCornerShape(bubbleRadius),
                            color = if (seeThrough) previewOutgoingColor.copy(alpha = 0.84f) else previewOutgoingColor,
                        ) {
                            Text(
                                text = if (isZh) "太棒了，顺便把上下文压缩一下 ✨" else "Awesome, compact the context too ✨",
                                color = Color.White,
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
                        // Theme Presets (Apple Day / Night / Tinted + Desktop Accent Swatches)
                        Text(
                            text = if (isZh) "外观模式" else "Theme Mode",
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                TelegramThemePreset.APPLE_DAY to (if (isZh) "明亮" else "Light"),
                                TelegramThemePreset.APPLE_NIGHT to (if (isZh) "深色" else "Dark"),
                                TelegramThemePreset.APPLE_TINTED to (if (isZh) "靛蓝" else "Tinted"),
                            ).forEach { (preset, label) ->
                                val selected = cur.preset == preset
                                val previewBg = when (preset) {
                                    TelegramThemePreset.APPLE_DAY -> Color(0xFFFFFFFF)
                                    TelegramThemePreset.APPLE_NIGHT -> Color(0xFF1E1E1E)
                                    else -> Color(0xFF181C22)
                                }
                                val previewFg = if (preset == TelegramThemePreset.APPLE_DAY) Color(0xFF1D1D1F) else Color(0xFFF5F5F7)
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = previewBg,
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
                                                )
                                            }
                                        },
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(14.dp)
                                                .clip(RoundedCornerShape(7.dp))
                                                .background(Color(0xFF126FD4)),
                                        )
                                        Text(label, color = previewFg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }

                        Text(
                            text = if (isZh) "桌面端强调色 (Desktop v1.6.6)" else "Desktop Accent Swatches",
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            DesktopV166AccentSwatches.forEach { argb ->
                                val sel = cur.customAccentArgb == argb && cur.preset == TelegramThemePreset.CUSTOM_ACCENT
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
                                                )
                                            }
                                        },
                                )
                            }
                        }
                    }

                    1 -> {
                        // OpenBot Message Color Mode + 11 Curated Chat Color Presets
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
                                            color = if (sel) Color.White else palette.primaryText,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            text = if (isZh) "OpenBot 11 色精选调色板" else "OpenBot 11 Curated Message Colors",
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
                        // OpenBot 6 Procedural Ambient Backdrop Scenes + Calm-Vivid Strength + See-through bubbles
                        Text(
                            text = if (isZh) "程序化自然背景场景 (15fps 低功耗)" else "Ambient Backdrop Scenes (15fps)",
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
                                label = if (isZh) "半透明消息气泡" else "See-through chat bubbles",
                                checked = cur.chatDetails.seeThroughBubbles,
                                palette = palette,
                                onCheckedChange = { v ->
                                    onUpdateTheme { it.copy(chatDetails = it.chatDetails.copy(seeThroughBubbles = v)) }
                                },
                            )
                        }
                    }

                    else -> {
                        // Chat Details & Typography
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
                            label = if (isZh) "减弱动态背景动画（省电）" else "Reduced motion for backdrops",
                            checked = cur.chatDetails.reducedMotion,
                            palette = palette,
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
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, color = palette.primaryText, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

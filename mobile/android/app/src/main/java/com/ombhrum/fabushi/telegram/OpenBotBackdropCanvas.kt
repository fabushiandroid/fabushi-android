package com.ombhrum.fabushi.telegram

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * OpenBot Mobile Procedural Ambient Backdrop Renderer (`apps/mobile/DESIGN.md` §Backdrop &
 * `packages/brand/src/chat-backdrop-scenes.ts`):
 * - Paints all 6 scenes (`POND`, `JELLYFISH`, `SUNSET`, `SNOWFALL`, `FIREFLIES`, `COAST`)
 *   in crisp low-power ~15fps procedural cells, pausing automatically when `animated == false`
 *   or reduced motion is enabled.
 * - Overlays the scene's light/dark base wash scaled by Calm–Vivid `strength` (`0f..1f`)
 *   so conversation bubbles remain effortlessly legible at every setting.
 */
@Composable
fun OpenBotBackdropLayer(
    scene: OpenBotBackdropScene,
    isDark: Boolean,
    strength: Float,
    animated: Boolean,
    modifier: Modifier = Modifier,
) {
    if (scene == OpenBotBackdropScene.NONE) return

    var timeSec by remember(scene) { mutableFloatStateOf(1.5f) }
    LaunchedEffect(scene, animated) {
        if (!animated) return@LaunchedEffect
        while (true) {
            delay(67L) // ~15fps per OpenBot Mobile DESIGN.md §Backdrop
            timeSec += 0.067f
        }
    }

    val clampedStrength = strength.coerceIn(0f, 1f)
    val baseColor = Color(if (isDark) scene.baseDarkArgb else scene.baseLightArgb)

    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(color = baseColor)
        val cellPx = (6f * density).coerceAtLeast(6f)
        when (scene) {
            OpenBotBackdropScene.POND -> drawPondScene(isDark, timeSec, cellPx)
            OpenBotBackdropScene.JELLYFISH -> drawJellyfishScene(isDark, timeSec, cellPx)
            OpenBotBackdropScene.SUNSET -> drawSunsetScene(isDark, timeSec, cellPx)
            OpenBotBackdropScene.SNOWFALL -> drawSnowfallScene(isDark, timeSec, cellPx)
            OpenBotBackdropScene.FIREFLIES -> drawFirefliesScene(isDark, timeSec, cellPx)
            OpenBotBackdropScene.COAST -> drawCoastScene(isDark, timeSec, cellPx)
            OpenBotBackdropScene.NONE -> Unit
        }
        // Calm-to-Vivid wash: higher strength lets more of the scene shine through,
        // lower strength veils it softly toward the base color so text always reads cleanly.
        val veilAlpha = (0.72f - clampedStrength * 0.56f).coerceIn(0.12f, 0.78f)
        drawRect(color = baseColor.copy(alpha = veilAlpha))
    }
}

private fun hashNoise(seed: Float): Float {
    val x = sin(seed * 127.1f + 311.7f) * 43_758.547f
    return x - floor(x)
}

private fun DrawScope.drawCell(gx: Float, gy: Float, cellPx: Float, color: Color, alpha: Float = 1f) {
    drawRect(
        color = color.copy(alpha = alpha.coerceIn(0f, 1f)),
        topLeft = Offset(floor(gx) * cellPx, floor(gy) * cellPx),
        size = Size(cellPx + 0.5f, cellPx + 0.5f),
    )
}

private fun DrawScope.drawPondScene(isDark: Boolean, t: Float, cellPx: Float) {
    val waterTop = if (isDark) Color(0xFF0A2429) else Color(0xFFD0EFE8)
    val waterBot = if (isDark) Color(0xFF0E3438) else Color(0xFFE7F7F3)
    drawRect(Brush.verticalGradient(listOf(waterTop, waterBot)))

    val cols = (size.width / cellPx).coerceAtLeast(24f)
    val rows = (size.height / cellPx).coerceAtLeast(36f)
    val rippleColor = if (isDark) Color(0xFF3DA7B5) else Color(0xFF53B8AC)
    val padColor = if (isDark) Color(0xFF1F634C) else Color(0xFF66B98B)
    val koiOrange = if (isDark) Color(0xFFFF884D) else Color(0xFFF06A2E)
    val koiWhite = if (isDark) Color(0xFFFFEDE1) else Color(0xFFFFFFFF)

    // Gentle expanding water ripples
    for (i in 0 until 4) {
        val phase = ((t * 0.25f + hashNoise(i * 11f)) % 1f)
        val cx = (0.15f + 0.7f * hashNoise(i * 17f + 3f)) * size.width
        val cy = (0.15f + 0.7f * hashNoise(i * 23f + 7f)) * size.height
        val radius = phase * size.minDimension * 0.22f
        drawCircle(
            color = rippleColor.copy(alpha = (1f - phase) * 0.26f),
            radius = radius,
            center = Offset(cx, cy),
            style = Stroke(width = cellPx * 0.35f),
        )
    }
    // Floating pixel lily pads
    for (i in 0 until 5) {
        val px = (0.12f + 0.76f * hashNoise(i * 31f)) * cols
        val py = (0.12f + 0.76f * hashNoise(i * 43f)) * rows + sin(t * 0.8f + i) * 0.4f
        for (dy in -2..2) {
            for (dx in -2..2) {
                if (dx * dx + dy * dy <= 5 && !(dx == 2 && dy == 0)) {
                    drawCell(px + dx, py + dy, cellPx, padColor, 0.55f)
                }
            }
        }
    }
    // Drifting pixel koi sprites
    for (i in 0 until 3) {
        val dir = if (i % 2 == 0) 1f else -1f
        val x = ((hashNoise(i * 59f) * cols + t * 2.2f * dir) % cols + cols) % cols
        val y = (0.22f + i * 0.27f) * rows + sin(t * 1.4f + i * 2f) * 1.2f
        val wag = if (sin(t * 5f + i) > 0f) 1f else -1f
        drawCell(x, y, cellPx, koiOrange, 0.85f)
        drawCell(x - dir, y, cellPx, koiWhite, 0.85f)
        drawCell(x - dir * 2f, y, cellPx, koiOrange, 0.8f)
        drawCell(x - dir * 3f, y + wag * 0.6f, cellPx, koiOrange, 0.65f)
    }
}

private fun DrawScope.drawJellyfishScene(isDark: Boolean, t: Float, cellPx: Float) {
    val top = if (isDark) Color(0xFF091324) else Color(0xFFD5E6FA)
    val bot = if (isDark) Color(0xFF102542) else Color(0xFFEDF5FC)
    drawRect(Brush.verticalGradient(listOf(top, bot)))

    val cols = (size.width / cellPx).coerceAtLeast(24f)
    val rows = (size.height / cellPx).coerceAtLeast(36f)
    val jellyColors = if (isDark) {
        listOf(Color(0xFF7FD1FF), Color(0xFFD49EFF), Color(0xFF66E3C4))
    } else {
        listOf(Color(0xFF4B9FE8), Color(0xFF9F7AEA), Color(0xFF38B2AC))
    }
    for (i in 0 until 4) {
        val c = jellyColors[i % jellyColors.size]
        val cx = (0.18f + 0.64f * hashNoise(i * 19f + 2f)) * cols + sin(t * 0.5f + i) * 1.6f
        val cy = (((hashNoise(i * 37f) * rows) - t * 1.1f) % rows + rows) % rows
        val pulse = 0.85f + 0.15f * sin(t * 2.4f + i * 1.7f)
        for (dx in -2..2) {
            drawCell(cx + dx, cy, cellPx, c, 0.55f * pulse)
            if (dx in -1..1) drawCell(cx + dx, cy - 1f, cellPx, c, 0.68f * pulse)
        }
        for (ty in 1..4) {
            val sway = sin(t * 2.6f + ty * 0.7f + i) * 0.6f
            drawCell(cx - 1f + sway, cy + ty, cellPx, c, 0.35f)
            drawCell(cx + 1f - sway, cy + ty, cellPx, c, 0.32f)
        }
    }
    // Rising bioluminescent bubbles
    val bubbleColor = if (isDark) Color(0xFF9CD8FF) else Color(0xFF5CA5E8)
    for (i in 0 until 14) {
        val bx = hashNoise(i * 41f + 5f) * cols
        val by = (((hashNoise(i * 67f) * rows) - t * (1.5f + hashNoise(i * 7f))) % rows + rows) % rows
        drawCell(bx, by, cellPx, bubbleColor, 0.28f)
    }
}

private fun DrawScope.drawSunsetScene(isDark: Boolean, t: Float, cellPx: Float) {
    val stops = if (isDark) {
        listOf(Color(0xFF141028), Color(0xFF2D193C), Color(0xFF4C223B), Color(0xFF211427))
    } else {
        listOf(Color(0xFFF6D9E7), Color(0xFFFDE2D8), Color(0xFFFFEED9), Color(0xFFFBF0F3))
    }
    drawRect(Brush.verticalGradient(stops))

    val cols = (size.width / cellPx).coerceAtLeast(24f)
    val rows = (size.height / cellPx).coerceAtLeast(36f)
    val sunColor = if (isDark) Color(0xFFFF8E6B) else Color(0xFFFF9A62)
    drawCircle(
        color = sunColor.copy(alpha = if (isDark) 0.42f else 0.48f),
        radius = size.minDimension * 0.16f,
        center = Offset(size.width * 0.5f, size.height * 0.38f + sin(t * 0.4f) * 3f),
    )
    // Twinkling high-sky pixel stars
    val starColor = if (isDark) Color(0xFFFFF4D6) else Color(0xFFFFFFFF)
    for (i in 0 until 18) {
        val tw = 0.25f + 0.55f * ((sin(t * (0.8f + hashNoise(i * 5f)) + i * 2f) + 1f) * 0.5f)
        drawCell(hashNoise(i * 29f) * cols, hashNoise(i * 13f) * rows * 0.35f, cellPx, starColor, tw)
    }
    // Soft drifting cloud bars
    val cloudColor = if (isDark) Color(0xFF7B446A) else Color(0xFFFFFFFF)
    for (i in 0 until 4) {
        val cx = ((hashNoise(i * 53f) * cols + t * 0.6f) % cols + cols) % cols
        val cy = (0.24f + i * 0.11f) * rows
        for (dx in 0..5) {
            drawCell(cx + dx, cy, cellPx, cloudColor, 0.32f)
        }
    }
}

private fun DrawScope.drawSnowfallScene(isDark: Boolean, t: Float, cellPx: Float) {
    val top = if (isDark) Color(0xFF0E1826) else Color(0xFFDAE6F2)
    val bot = if (isDark) Color(0xFF1A283A) else Color(0xFFF2F6FA)
    drawRect(Brush.verticalGradient(listOf(top, bot)))

    val cols = (size.width / cellPx).coerceAtLeast(24f)
    val rows = (size.height / cellPx).coerceAtLeast(36f)
    val flakeColor = if (isDark) Color(0xFFE6F1FF) else Color(0xFFFFFFFF)
    for (i in 0 until 32) {
        val speed = 1.4f + hashNoise(i * 11f) * 2.2f
        val x = (hashNoise(i * 31f) * cols + sin(t * 0.9f + i) * 1.4f + cols) % cols
        val y = ((hashNoise(i * 47f) * rows + t * speed) % rows + rows) % rows
        val alpha = if (isDark) 0.35f + 0.45f * hashNoise(i * 19f) else 0.65f + 0.3f * hashNoise(i * 19f)
        drawCell(x, y, cellPx, flakeColor, alpha)
    }
}

private fun DrawScope.drawFirefliesScene(isDark: Boolean, t: Float, cellPx: Float) {
    val top = if (isDark) Color(0xFF0D1712) else Color(0xFFE4EEDB)
    val bot = if (isDark) Color(0xFF16261B) else Color(0xFFF4F7EE)
    drawRect(Brush.verticalGradient(listOf(top, bot)))

    val cols = (size.width / cellPx).coerceAtLeast(24f)
    val rows = (size.height / cellPx).coerceAtLeast(36f)
    val glowColor = if (isDark) Color(0xFFD9FF66) else Color(0xFF9AC936)
    for (i in 0 until 20) {
        val x = (hashNoise(i * 23f) * cols + sin(t * 0.7f + i * 1.3f) * 2.0f + cols) % cols
        val y = (hashNoise(i * 37f) * rows + cos(t * 0.55f + i * 1.7f) * 1.8f + rows) % rows
        val glow = ((sin(t * (1.4f + hashNoise(i * 7f)) + i * 2.1f) + 1f) * 0.5f)
        drawCircle(
            color = glowColor.copy(alpha = glow * 0.28f),
            radius = cellPx * 1.8f,
            center = Offset(x * cellPx, y * cellPx),
        )
        drawCell(x, y, cellPx, glowColor, 0.35f + glow * 0.6f)
    }
}

private fun DrawScope.drawCoastScene(isDark: Boolean, t: Float, cellPx: Float) {
    val stops = if (isDark) {
        listOf(Color(0xFF160E2C), Color(0xFF231942), Color(0xFF13294B), Color(0xFF0F1E36))
    } else {
        listOf(Color(0xFFFEE5DD), Color(0xFFFDECE6), Color(0xFFD6EEF8), Color(0xFFE6F4FA))
    }
    drawRect(Brush.verticalGradient(stops))

    val cols = (size.width / cellPx).coerceAtLeast(24f)
    val rows = (size.height / cellPx).coerceAtLeast(36f)
    val waveColor = if (isDark) Color(0xFF5FA8D3) else Color(0xFF58A6D6)
    val starColor = if (isDark) Color(0xFFFCEBC0) else Color(0xFFFFFFFF)
    for (i in 0 until 14) {
        val tw = 0.25f + 0.5f * ((sin(t * 1.2f + i * 2f) + 1f) * 0.5f)
        drawCell(hashNoise(i * 17f) * cols, hashNoise(i * 29f) * rows * 0.42f, cellPx, starColor, tw)
    }
    // Gentle rolling pixel ocean bands in lower half
    for (band in 0 until 5) {
        val baseRow = rows * (0.56f + band * 0.08f)
        var cx = 0f
        while (cx < cols) {
            val wy = baseRow + sin((cx * 0.28f) + t * (1.2f + band * 0.2f) + band) * 0.8f
            drawCell(cx, wy, cellPx, waveColor, 0.22f + band * 0.05f)
            cx += 2f
        }
    }
}

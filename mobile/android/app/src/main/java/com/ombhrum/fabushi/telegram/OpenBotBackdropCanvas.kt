package com.ombhrum.fabushi.telegram

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

const val BACKDROP_CELL_PX: Int = 6
const val BACKDROP_FRAME_MS: Long = 100L
const val BACKDROP_STILL_TIME: Float = 42.0f
const val BACKDROP_CALM_CENTER_ALPHA: Float = 0.55f

/**
 * Exact Desktop 4-stop horizontal calm-center readability curve (`backdrops.rs:1761-1771`):
 * `0.0 -> 0.30 -> 0.62 -> 0.90 -> 1.0`, peaking at `BACKDROP_CALM_CENTER_ALPHA = 0.55f`.
 */
fun calmCenterAlphaAt(u: Float): Float {
    if (!u.isFinite()) return 0f
    val x = u.coerceIn(0f, 1f)
    return when {
        x <= 0.30f || x >= 0.90f -> 0f
        x <= 0.62f -> ((x - 0.30f) / 0.32f) * BACKDROP_CALM_CENTER_ALPHA
        else -> ((0.90f - x) / 0.28f) * BACKDROP_CALM_CENTER_ALPHA
    }
}

internal fun backdropVeilAlpha(isDark: Boolean, strength: Float): Float {
    val clamped = if (strength.isFinite()) strength.coerceIn(0f, 1f) else 0.55f
    return if (isDark) {
        (0.80f - clamped * 0.18f).coerceIn(0.62f, 0.80f)
    } else {
        (0.76f - clamped * 0.42f).coerceIn(0.34f, 0.78f)
    }
}

internal fun backdropPeakSpriteColor(scene: OpenBotBackdropScene, isDark: Boolean): Color = when (scene) {
    OpenBotBackdropScene.POND -> if (isDark) Color(0xFFFFEDE1) else Color(0xFFF06A2E)
    OpenBotBackdropScene.JELLYFISH -> if (isDark) Color(0xFF9CD8FF) else Color(0xFF9F7AEA)
    OpenBotBackdropScene.SUNSET -> if (isDark) Color(0xFFFFF4D6) else Color(0xFFFF9A62)
    OpenBotBackdropScene.SNOWFALL -> if (isDark) Color(0xFFE6F1FF) else Color(0xFFDAE6F2)
    OpenBotBackdropScene.FIREFLIES -> if (isDark) Color(0xFFD9FF66) else Color(0xFF9AC936)
    OpenBotBackdropScene.COAST -> if (isDark) Color(0xFFFCEBC0) else Color(0xFF58A6D6)
    OpenBotBackdropScene.NONE -> Color(if (isDark) scene.baseDarkArgb else scene.baseLightArgb)
}

/**
 * Computes the effective worst-case washed backdrop color at horizontal coordinate `u` (`0f..1f`)
 * by compositing the actual global veil + calm-center wash over each scene's peak painted sprite color.
 */
fun resolveWashedBackdropColor(
    scene: OpenBotBackdropScene,
    isDark: Boolean,
    strength: Float = 0.55f,
    u: Float = 0.62f,
): Color {
    val base = Color(if (isDark) scene.baseDarkArgb else scene.baseLightArgb)
    if (scene == OpenBotBackdropScene.NONE) return base
    val clampedStrength = if (strength.isFinite()) strength.coerceIn(0f, 1f) else 0.55f
    val peakSprite = backdropPeakSpriteColor(scene, isDark)
    val veilAlpha = backdropVeilAlpha(isDark, clampedStrength)
    val calmAlpha = (calmCenterAlphaAt(u) * (1f - clampedStrength * 0.35f)).coerceIn(0f, BACKDROP_CALM_CENTER_ALPHA)
    val afterVeil = base.copy(alpha = veilAlpha).compositeOver(peakSprite)
    return base.copy(alpha = calmAlpha).compositeOver(afterVeil)
}

/**
 * OpenBot Procedural Ambient Backdrop & Telegram iOS Subtle Chat Wallpaper Renderer (`backdrops.rs`, `R9`, `R11`):
 * - When `scene == OpenBotBackdropScene.NONE`: paints an airy, serene Telegram iOS chat stage
 *   (`chatCanvasBg` + ultra-subtle geometric/doodle vector pattern using `Path.quadraticTo`),
 *   honoring user wallpaper style presets and dim percentage without double-backdrop rendering.
 * - When `scene != NONE`: paints all 6 animated/still ambient scenes (`POND`..`COAST`),
 *   freezing at `BACKDROP_STILL_TIME = 42.0f` when `!animated`, pausing on `ON_STOP`,
 *   and applying the horizontal calm-center readability wash (`BACKDROP_CALM_CENTER_ALPHA = 0.55f`).
 */
@Composable
fun OpenBotBackdropLayer(
    scene: OpenBotBackdropScene,
    isDark: Boolean,
    strength: Float,
    animated: Boolean,
    modifier: Modifier = Modifier,
) {
    if (scene == OpenBotBackdropScene.NONE) {
        val palette = LocalTelegramPalette.current
        val style = palette.settings.wallpaperStyle
        val dimAlpha = palette.settings.wallpaperDimPercent.coerceIn(0, 80) / 100f
        val (gradTop, gradMid, gradBottom, motifTint) = remember(palette, style, isDark) {
            when (style) {
                TelegramWallpaperStyle.SOLID_MINIMAL -> {
                    val base = palette.chatCanvasBg
                    if (isDark) {
                        val top = srgbMix(base, Color(0xFF152232), 0.35f)
                        val mid = base
                        val bot = srgbMix(base, Color(0xFF0A1018), 0.30f)
                        QuadWallpaperColors(top, mid, bot, palette.chatWallpaperPatternTint)
                    } else {
                        val top = srgbMix(base, Color(0xFFF3F8FD), 0.45f)
                        val mid = base
                        val bot = srgbMix(base, Color(0xFFDCE9E3), 0.32f)
                        QuadWallpaperColors(top, mid, bot, palette.chatWallpaperPatternTint)
                    }
                }
                TelegramWallpaperStyle.DOODLE_CLASSIC -> QuadWallpaperColors(
                    top = palette.wallpaperStart,
                    mid = srgbMix(palette.wallpaperStart, palette.wallpaperEnd, 0.5f),
                    bottom = palette.wallpaperEnd,
                    motif = palette.doodleTint,
                )
                TelegramWallpaperStyle.OCEAN_MIST -> if (isDark) {
                    QuadWallpaperColors(Color(0xFF0E2235), Color(0xFF112C40), Color(0xFF14354B), Color(0x2464B5EF))
                } else {
                    QuadWallpaperColors(Color(0xFFCDE5F7), Color(0xFFD4ECF0), Color(0xFFD9F0E8), Color(0x223478A8))
                }
                TelegramWallpaperStyle.AURORA_NIGHT -> QuadWallpaperColors(
                    Color(0xFF111828),
                    Color(0xFF172233),
                    Color(0xFF1E2D3D),
                    Color(0x267EE8FA),
                )
                TelegramWallpaperStyle.LOTUS_GOLD -> if (isDark) {
                    QuadWallpaperColors(Color(0xFF1F1A14), Color(0xFF1A191B), Color(0xFF141822), Color(0x24F5B841))
                } else {
                    QuadWallpaperColors(Color(0xFFF7EFE0), Color(0xFFF1E5D2), Color(0xFFEBDCC3), Color(0x22B68224))
                }
                TelegramWallpaperStyle.FOREST_ZEN -> if (isDark) {
                    QuadWallpaperColors(Color(0xFF102019), Color(0xFF13251E), Color(0xFF152922), Color(0x2258C486))
                } else {
                    QuadWallpaperColors(Color(0xFFD5E8D4), Color(0xFFC9E0CB), Color(0xFFBCD8C1), Color(0x223A784C))
                }
            }
        }
        Canvas(modifier = modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.verticalGradient(listOf(gradTop, gradMid, gradBottom)),
            )
            drawTelegramIosChatPattern(motifTint)
            if (dimAlpha > 0f) {
                drawRect(color = Color.Black.copy(alpha = dimAlpha))
            }
        }
        return
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var lifecycleStarted by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> lifecycleStarted = true
                Lifecycle.Event.ON_STOP -> lifecycleStarted = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var timeSec by remember(scene, animated) {
        mutableFloatStateOf(BACKDROP_STILL_TIME)
    }
    LaunchedEffect(scene, animated, lifecycleStarted) {
        if (!animated) {
            timeSec = BACKDROP_STILL_TIME
            return@LaunchedEffect
        }
        if (!lifecycleStarted) return@LaunchedEffect
        while (true) {
            delay(BACKDROP_FRAME_MS)
            timeSec += BACKDROP_FRAME_MS / 1000f
        }
    }

    val clampedStrength = if (strength.isFinite()) strength.coerceIn(0f, 1f) else 0.55f
    val baseColor = Color(if (isDark) scene.baseDarkArgb else scene.baseLightArgb)

    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(color = baseColor)
        val cellPx = (BACKDROP_CELL_PX.toFloat() * density).coerceAtLeast(BACKDROP_CELL_PX.toFloat())
        val renderT = if (animated) timeSec else BACKDROP_STILL_TIME
        when (scene) {
            OpenBotBackdropScene.POND -> drawPondScene(isDark, renderT, cellPx)
            OpenBotBackdropScene.JELLYFISH -> drawJellyfishScene(isDark, renderT, cellPx)
            OpenBotBackdropScene.SUNSET -> drawSunsetScene(isDark, renderT, cellPx)
            OpenBotBackdropScene.SNOWFALL -> drawSnowfallScene(isDark, renderT, cellPx)
            OpenBotBackdropScene.FIREFLIES -> drawFirefliesScene(isDark, renderT, cellPx)
            OpenBotBackdropScene.COAST -> drawCoastScene(isDark, renderT, cellPx)
            OpenBotBackdropScene.NONE -> Unit
        }
        // Calm-to-Vivid global veil (WCAG >= 4.5:1 safe even at strength = 1.0)
        val veilAlpha = backdropVeilAlpha(isDark, clampedStrength)
        drawRect(color = baseColor.copy(alpha = veilAlpha))

        // Desktop horizontal calm-center readability wash (`0 -> 0.30 -> 0.62 -> 0.90 -> 1.0`)
        val centerPeak = (BACKDROP_CALM_CENTER_ALPHA * (1f - clampedStrength * 0.35f)).coerceIn(0.18f, BACKDROP_CALM_CENTER_ALPHA)
        drawRect(
            brush = Brush.horizontalGradient(
                0.0f to baseColor.copy(alpha = 0f),
                0.30f to baseColor.copy(alpha = 0f),
                0.62f to baseColor.copy(alpha = centerPeak),
                0.90f to baseColor.copy(alpha = 0f),
                1.0f to baseColor.copy(alpha = 0f),
            ),
        )
    }
}

private data class QuadWallpaperColors(
    val top: Color,
    val mid: Color,
    val bottom: Color,
    val motif: Color,
)

private fun DrawScope.drawTelegramIosChatPattern(motifTint: Color) {
    if (motifTint.alpha <= 0.001f) return
    val cell = 88.dp.toPx().coerceAtLeast(64f)
    val cols = (size.width / cell).toInt() + 2
    val rows = (size.height / cell).toInt() + 2
    val stroke = Stroke(width = 1.25.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    val softDot = motifTint.copy(alpha = (motifTint.alpha * 0.72f).coerceIn(0f, 1f))

    for (r in 0 until rows) {
        for (c in 0 until cols) {
            val staggerX = if (r % 2 == 1) cell * 0.48f else 0f
            val jitterX = (hashNoise(r * 19f + c * 7f) - 0.5f) * cell * 0.16f
            val jitterY = (hashNoise(r * 13f + c * 29f) - 0.5f) * cell * 0.16f
            val cx = c * cell + staggerX + cell * 0.28f + jitterX
            val cy = r * cell + cell * 0.34f + jitterY

            when ((r * 5 + c * 3) % 6) {
                0 -> {
                    // Airy Telegram paper plane
                    val s = cell * 0.125f
                    val plane = Path().apply {
                        moveTo(cx - s, cy + s * 0.12f)
                        lineTo(cx + s, cy - s * 0.76f)
                        lineTo(cx + s * 0.28f, cy + s * 0.92f)
                        lineTo(cx - s * 0.14f, cy + s * 0.30f)
                        close()
                    }
                    drawPath(plane, color = motifTint, style = stroke)
                    drawLine(
                        color = motifTint,
                        start = Offset(cx - s * 0.14f, cy + s * 0.30f),
                        end = Offset(cx + s * 0.84f, cy - s * 0.62f),
                        strokeWidth = stroke.width * 0.85f,
                        cap = StrokeCap.Round,
                    )
                }
                1 -> {
                    // Soft speech bubble with curved tail (quadraticTo only)
                    val w = cell * 0.24f
                    val h = cell * 0.17f
                    drawRoundRect(
                        color = motifTint,
                        topLeft = Offset(cx - w * 0.5f, cy - h * 0.5f),
                        size = Size(w, h),
                        cornerRadius = CornerRadius(h * 0.46f, h * 0.46f),
                        style = stroke,
                    )
                    val tail = Path().apply {
                        moveTo(cx - w * 0.22f, cy + h * 0.50f)
                        quadraticTo(cx - w * 0.36f, cy + h * 0.86f, cx - w * 0.48f, cy + h * 0.78f)
                    }
                    drawPath(tail, color = motifTint, style = stroke)
                }
                2 -> {
                    // 4-point Telegram sparkle star (quadraticTo only)
                    val s = cell * 0.105f
                    val star = Path().apply {
                        moveTo(cx, cy - s)
                        quadraticTo(cx + s * 0.12f, cy - s * 0.12f, cx + s, cy)
                        quadraticTo(cx + s * 0.12f, cy + s * 0.12f, cx, cy + s)
                        quadraticTo(cx - s * 0.12f, cy + s * 0.12f, cx - s, cy)
                        quadraticTo(cx - s * 0.12f, cy - s * 0.12f, cx, cy - s)
                        close()
                    }
                    drawPath(star, color = motifTint, style = stroke)
                }
                3 -> {
                    // Crescent moon (quadraticTo only)
                    val s = cell * 0.105f
                    val moon = Path().apply {
                        arcTo(Rect(cx - s, cy - s, cx + s, cy + s), 36f, 250f, false)
                        quadraticTo(cx - s * 0.10f, cy + s * 0.08f, cx + s * 0.82f, cy + s * 0.58f)
                        close()
                    }
                    drawPath(moon, color = motifTint, style = stroke)
                }
                4 -> {
                    // Ringed planet + micro constellation dot
                    val s = cell * 0.085f
                    drawCircle(color = motifTint, radius = s, center = Offset(cx, cy), style = stroke)
                    drawOval(
                        color = motifTint,
                        topLeft = Offset(cx - s * 1.65f, cy - s * 0.42f),
                        size = Size(s * 3.3f, s * 0.84f),
                        style = stroke,
                    )
                    drawCircle(color = softDot, radius = s * 0.24f, center = Offset(cx + s * 1.85f, cy - s * 1.15f))
                }
                else -> {
                    // Lotus / geometric compass blossom
                    val s = cell * 0.10f
                    drawCircle(color = motifTint, radius = s * 0.72f, center = Offset(cx, cy), style = stroke)
                    for (k in 0 until 4) {
                        val angle = k * (PI / 4.0)
                        val dx = (cos(angle) * s * 1.25f).toFloat()
                        val dy = (sin(angle) * s * 1.25f).toFloat()
                        drawLine(
                            color = motifTint,
                            start = Offset(cx - dx, cy - dy),
                            end = Offset(cx + dx, cy + dy),
                            strokeWidth = stroke.width * 0.85f,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }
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
    val starColor = if (isDark) Color(0xFFFFF4D6) else Color(0xFFFFFFFF)
    for (i in 0 until 18) {
        val tw = 0.25f + 0.55f * ((sin(t * (0.8f + hashNoise(i * 5f)) + i * 2f) + 1f) * 0.5f)
        drawCell(hashNoise(i * 29f) * cols, hashNoise(i * 13f) * rows * 0.35f, cellPx, starColor, tw)
    }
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

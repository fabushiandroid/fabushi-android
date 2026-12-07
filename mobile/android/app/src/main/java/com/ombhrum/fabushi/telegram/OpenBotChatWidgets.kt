package com.ombhrum.fabushi.telegram

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale

@Composable
internal fun TelegramModalOverlay(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.46f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

// ============================================================================
// 1. Composer Context Ring & Context Usage Sheet (Desktop v2.1.17 + OpenBot)
// ============================================================================

@Composable
fun ComposerContextRing(
    usage: ContextUsageState,
    palette: TelegramPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    sizeDp: Dp = 22.dp,
) {
    val activeColor = when {
        usage.compacting -> palette.primaryAccent
        usage.meterLevel == ContextMeterLevel.DANGER -> palette.destructiveRed
        usage.meterLevel == ContextMeterLevel.WARNING -> palette.warningColor
        usage.meterLevel == ContextMeterLevel.NORMAL -> palette.primaryAccent
        else -> palette.secondaryText
    }
    val trackColor = palette.groupedBorder.copy(alpha = 0.7f)
    val spinTransition = rememberInfiniteTransition(label = "ctx-ring-spin")
    val spinAngle by spinTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ctx-ring-angle",
    )
    val pct = usage.usedPercentRounded

    Box(
        modifier = modifier
            .size(32.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "Context usage $pct%" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(sizeDp)) {
            val stroke = 2.6.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            val topLeft = Offset(inset, inset)

            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            if (usage.compacting) {
                drawArc(
                    color = activeColor,
                    startAngle = spinAngle - 90f,
                    sweepAngle = 115f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            } else {
                val sweep = (usage.usedShare.coerceIn(0.03f, 1f)) * 360f
                drawArc(
                    color = activeColor,
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }
    }
}

@Composable
fun ContextUsageSheet(
    usage: ContextUsageState,
    palette: TelegramPalette,
    isZh: Boolean,
    onCompactNow: () -> Unit,
    onNewChat: () -> Unit,
    onDismiss: () -> Unit,
) {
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
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = if (isZh) "上下文占用" else "Context Window",
                                color = palette.primaryText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 18.sp,
                            )
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (usage.estimated) palette.warningSoftBg else palette.successSoftBg,
                            ) {
                                Text(
                                    text = if (usage.estimated) {
                                        if (isZh) "本地估算" else "Estimated"
                                    } else {
                                        if (isZh) "服务端上报" else "Server reported"
                                    },
                                    color = if (usage.estimated) palette.warningTextColor else palette.statusGreenText,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }
                        if (usage.model.isNotBlank()) {
                            Text(
                                text = usage.model,
                                color = palette.groupedSecondaryText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        TelegramIcon(TelegramGlyph.CLOSE, tint = palette.secondaryText, size = 20.dp)
                    }
                }

                if (!usage.manualError.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.destructiveRed.copy(alpha = 0.14f),
                        border = BorderStroke(0.6.dp, palette.destructiveRed.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = usage.manualError,
                            color = palette.destructiveRed,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }

                // Headline percentage + compact tokens
                val headlineColor = when (usage.meterLevel) {
                    ContextMeterLevel.DANGER -> palette.destructiveRed
                    ContextMeterLevel.WARNING -> palette.warningTextColor
                    else -> palette.primaryText
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${usage.usedPercentRounded}%",
                        color = headlineColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 34.sp,
                    )
                    Column(horizontalAlignment = Alignment.End) {
                        val usedStr = ContextUsageEngine.formatCompactTokens(usage.usedTokens, isZh)
                        val winStr = ContextUsageEngine.formatCompactTokens(usage.windowTokens, isZh)
                        Text(
                            text = if (isZh) "已用 $usedStr / $winStr" else "$usedStr / $winStr tokens",
                            color = palette.primaryText,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                        )
                        val freeStr = ContextUsageEngine.formatCompactTokens(usage.freeTokens, isZh)
                        Text(
                            text = if (isZh) "剩余可用 $freeStr" else "$freeStr free",
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                        )
                    }
                }

                // Segmented multi-category bar with 80% auto-compact threshold tick
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(18.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(6.dp)),
                    ) {
                        drawRect(color = palette.groupedRowBg)
                        val total = usage.windowTokens.coerceAtLeast(1L).toFloat()
                        var xCursor = 0f
                        usage.categories.forEach { slice ->
                            val frac = (slice.tokens.toFloat() / total).coerceIn(0f, 1f)
                            val w = (size.width * frac).coerceAtLeast(2f)
                            val col = Color(if (palette.isDark) slice.category.colorDarkArgb else slice.category.colorLightArgb)
                            if (xCursor < size.width) {
                                drawRect(
                                    color = col,
                                    topLeft = Offset(xCursor, 0f),
                                    size = Size(w.coerceAtMost(size.width - xCursor), size.height),
                                )
                                xCursor += w
                            }
                        }
                        usage.autoCompactAt?.let { threshold ->
                            val tickX = size.width * threshold.coerceIn(0.1f, 0.98f)
                            drawLine(
                                color = palette.warningColor,
                                start = Offset(tickX, 0f),
                                end = Offset(tickX, size.height),
                                strokeWidth = 2.dp.toPx(),
                            )
                        }
                    }
                }

                // 7-category + Free grouped breakdown (OpenBot grouped sheet tokens)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.groupedRowBg,
                    border = BorderStroke(0.5.dp, palette.groupedBorder),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        usage.categories.forEachIndexed { idx, slice ->
                            val dotColor = Color(
                                if (palette.isDark) slice.category.colorDarkArgb else slice.category.colorLightArgb,
                            )
                            val sharePct = if (usage.windowTokens > 0L) {
                                ((slice.tokens * 100.0) / usage.windowTokens.toDouble()).let {
                                    if (it < 0.1) "<0.1%" else String.format(Locale.US, "%.1f%%", it)
                                }
                            } else "0%"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(dotColor),
                                )
                                Text(
                                    text = if (isZh) slice.category.labelZh else slice.category.labelEn,
                                    color = palette.primaryText,
                                    fontSize = 14.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "${ContextUsageEngine.formatCompactTokens(slice.tokens, isZh)} ($sharePct)",
                                    color = palette.groupedSecondaryText,
                                    fontSize = 13.sp,
                                )
                            }
                            if (idx < usage.categories.lastIndex) {
                                HorizontalDivider(color = palette.groupedBorder.copy(alpha = 0.6f), thickness = 0.5.dp)
                            }
                        }
                        if (usage.categories.isNotEmpty()) {
                            HorizontalDivider(color = palette.groupedBorder.copy(alpha = 0.6f), thickness = 0.5.dp)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .border(1.dp, palette.groupedSecondaryText, CircleShape),
                            )
                            Text(
                                text = if (isZh) "可用空间" else "Free space",
                                color = palette.primaryText,
                                fontSize = 14.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = ContextUsageEngine.formatCompactTokens(usage.freeTokens, isZh),
                                color = palette.groupedSecondaryText,
                                fontSize = 13.sp,
                            )
                        }
                    }
                }

                // Auto-compact & Last compaction footnotes
                val autoPct = ((usage.autoCompactAt ?: 0.80f) * 100).toInt()
                Text(
                    text = if (isZh) {
                        "达到 $autoPct% 阈值时将自动触发无损摘要压缩。"
                    } else {
                        "Auto-compaction triggers automatically at $autoPct% context occupancy."
                    },
                    color = palette.groupedSecondaryText,
                    fontSize = 12.sp,
                )
                if (usage.lastCompactionBeforeTokens != null && usage.lastCompactionAfterTokens != null) {
                    val b = ContextUsageEngine.formatCompactTokens(usage.lastCompactionBeforeTokens, isZh)
                    val a = ContextUsageEngine.formatCompactTokens(usage.lastCompactionAfterTokens, isZh)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.successSoftBg,
                    ) {
                        Text(
                            text = if (isZh) "上次压缩：$b → $a 个 token" else "Last compacted: $b → $a tokens",
                            color = palette.statusGreenText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }

                // Action buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = onCompactNow,
                        enabled = usage.canCompactNow,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.primaryAccent,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text(
                            text = if (usage.compacting) {
                                if (isZh) "压缩中…" else "Compacting…"
                            } else {
                                if (isZh) "立即压缩" else "Compact Now"
                            },
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    OutlinedButton(
                        onClick = onNewChat,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, palette.groupedBorder),
                    ) {
                        Text(
                            text = if (isZh) "新对话" else "New Chat",
                            color = palette.primaryText,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ComposerCompactionNotice(
    usage: ContextUsageState,
    palette: TelegramPalette,
    isZh: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!usage.compacting) return
    var nowMs by remember(usage.compactionId) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(usage.compactionId, usage.compacting) {
        while (usage.compacting) {
            nowMs = System.currentTimeMillis()
            delay(250L)
        }
    }
    val elapsedMs = (nowMs - (usage.compactionStartedAtMs ?: nowMs)).coerceAtLeast(0L)
    val frac = ContextUsageEngine.estimatedCompactionFraction(elapsedMs, usage.compactionExpectedMs).toFloat()
    val rightLabel = ContextUsageEngine.formatCompactionProgress(elapsedMs, usage.compactionExpectedMs, completed = false)
    val label = ContextUsageEngine.compactionStatusLabel(
        ContextCompactionStatus.RUNNING,
        usage.compactionReason,
        isZh,
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
        color = palette.groupedRowBg,
        border = BorderStroke(0.75.dp, palette.groupedBorder),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TelegramIcon(
                        glyph = TelegramGlyph.HERMES_SPARK,
                        tint = palette.primaryAccent,
                        size = 16.dp,
                    )
                    Text(
                        text = label,
                        color = palette.primaryText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Text(
                    text = rightLabel,
                    color = palette.primaryAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(palette.groupedBorder),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(frac.coerceIn(0.05f, 1f))
                        .fillMaxHeight()
                        .background(palette.primaryAccent),
                )
            }
        }
    }
}

@Composable
fun ContextCompactionMarkerPill(
    marker: ContextCompactionMarkerModel,
    palette: TelegramPalette,
    isZh: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = palette.servicePillBg,
            border = BorderStroke(0.5.dp, palette.groupedBorder),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val iconTint = when (marker.status) {
                    ContextCompactionStatus.COMPLETED -> palette.statusGreenText
                    ContextCompactionStatus.FAILED -> palette.destructiveRed
                    ContextCompactionStatus.RUNNING -> palette.primaryAccent
                }
                TelegramIcon(
                    glyph = when (marker.status) {
                        ContextCompactionStatus.COMPLETED -> TelegramGlyph.CHECK_CIRCLE
                        ContextCompactionStatus.FAILED -> TelegramGlyph.INFO_CIRCLE
                        ContextCompactionStatus.RUNNING -> TelegramGlyph.HERMES_SPARK
                    },
                    tint = iconTint,
                    size = 14.dp,
                )
                Text(
                    text = marker.summaryText(isZh),
                    color = palette.servicePillFg,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

// ============================================================================
// 2. Staged Bot Progress: ChatPlan Card & Turn Thinking / Trace Waterfall (v2.1.9)
// ============================================================================

@Composable
fun ChatPlanCard(
    plan: ChatPlanCardModel,
    palette: TelegramPalette,
    isZh: Boolean,
    onToggleCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = palette.settings.chatDetails.reducedMotion,
) {
    // Desktop v2.1.26 Single-Active-Plan invariant (`E10`): checklist renders ONLY for >= 3 milestones
    if (plan.steps.size < 3) return
    val (doneCount, totalCount) = plan.progressCounts()
    val allDone = totalCount > 0 && doneCount == totalCount && !plan.stopped
    val fraction = if (totalCount > 0) doneCount.toFloat() / totalCount.toFloat() else 0f
    val spinDeg = if (reducedMotion) {
        0f
    } else {
        val spinTransition = rememberInfiniteTransition(label = "plan-step-spin")
        spinTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
            label = "plan-step-deg",
        ).value
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        color = palette.insetCardBg.copy(alpha = 0.96f),
        shadowElevation = if (palette.isDark) 0.dp else 2.dp,
        border = if (palette.isDark) BorderStroke(0.5.dp, palette.frostedBarDivider) else null,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleCollapse)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (allDone) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(palette.statusGreenText),
                        contentAlignment = Alignment.Center,
                    ) {
                        TelegramIcon(TelegramGlyph.CHECK_SINGLE, tint = Color.White, size = 12.dp)
                    }
                } else {
                    Canvas(modifier = Modifier.size(18.dp)) {
                        val stroke = 2.dp.toPx()
                        val inset = stroke / 2f
                        val arcSize = Size(size.width - stroke, size.height - stroke)
                        drawArc(
                            color = palette.groupedBorder,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = stroke),
                        )
                        drawArc(
                            color = if (plan.stopped) palette.destructiveRed else palette.primaryAccent,
                            startAngle = -90f,
                            sweepAngle = (fraction * 360f).coerceAtLeast(if (doneCount > 0) 20f else 0f),
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = plan.summaryText(isZh),
                        color = palette.primaryText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (plan.collapsed) {
                        val active = plan.activeStep()
                        if (active != null) {
                            Text(
                                text = active.text,
                                color = palette.groupedSecondaryText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                TelegramIcon(
                    glyph = if (plan.collapsed) TelegramGlyph.CHEVRON_DOWN else TelegramGlyph.ARROW_UP,
                    tint = palette.secondaryText,
                    size = 18.dp,
                )
            }

            AnimatedVisibility(visible = !plan.collapsed) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!plan.explanation.isNullOrBlank()) {
                        Text(
                            text = plan.explanation,
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                        )
                    }
                    plan.steps.forEach { step ->
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            when (step.status) {
                                ChatPlanStepStatus.COMPLETED -> {
                                    Box(
                                        modifier = Modifier
                                            .padding(top = 2.dp)
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(palette.statusGreenText),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        TelegramIcon(
                                            glyph = TelegramGlyph.CHECK_SINGLE,
                                            tint = Color.White,
                                            size = 11.dp,
                                        )
                                    }
                                }
                                ChatPlanStepStatus.IN_PROGRESS -> {
                                    Canvas(
                                        modifier = Modifier
                                            .padding(top = 2.dp)
                                            .size(16.dp),
                                    ) {
                                        val stroke = 2.dp.toPx()
                                        drawArc(
                                            color = palette.primaryAccent.copy(alpha = 0.25f),
                                            startAngle = 0f,
                                            sweepAngle = 360f,
                                            useCenter = false,
                                            style = Stroke(width = stroke),
                                        )
                                        drawArc(
                                            color = palette.primaryAccent,
                                            startAngle = spinDeg - 90f,
                                            sweepAngle = 110f,
                                            useCenter = false,
                                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                                        )
                                    }
                                }
                                ChatPlanStepStatus.PENDING -> {
                                    Canvas(
                                        modifier = Modifier
                                            .padding(top = 2.dp)
                                            .size(16.dp),
                                    ) {
                                        drawCircle(
                                            color = palette.groupedSecondaryText.copy(alpha = 0.65f),
                                            style = Stroke(
                                                width = 1.5.dp.toPx(),
                                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f), 0f),
                                            ),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = step.text,
                                color = when (step.status) {
                                    ChatPlanStepStatus.COMPLETED -> palette.groupedSecondaryText
                                    ChatPlanStepStatus.IN_PROGRESS -> palette.primaryText
                                    ChatPlanStepStatus.PENDING -> palette.secondaryText
                                },
                                fontSize = 13.sp,
                                fontWeight = if (step.status == ChatPlanStepStatus.IN_PROGRESS) FontWeight.Medium else FontWeight.Normal,
                                textDecoration = if (step.status == ChatPlanStepStatus.COMPLETED) TextDecoration.LineThrough else TextDecoration.None,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ChatTurnStepsRow(
    trace: TurnTraceWaterfallModel,
    palette: TelegramPalette,
    isZh: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val totalMs = trace.totalDurationMs()
    val stepCount = trace.steps.size.coerceAtLeast(trace.spans.size).coerceAtLeast(1)
    val summary = when {
        trace.unavailable && trace.steps.isEmpty() && trace.spans.isEmpty() ->
            if (isZh) "追踪不可用" else "Telemetry unavailable"
        totalMs <= 0L ->
            if (isZh) "$stepCount 个步骤" else "$stepCount steps"
        else -> {
            val durStr = formatTurnDuration(totalMs, isZh)
            if (isZh) "已思考 $durStr · $stepCount 个步骤" else "Thought for $durStr · $stepCount steps"
        }
    }
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = palette.frostedBarBg,
        border = BorderStroke(0.5.dp, palette.frostedBarDivider),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            TelegramIcon(
                glyph = TelegramGlyph.POLL_BARS,
                tint = palette.primaryAccent,
                size = 14.dp,
            )
            Text(
                text = summary,
                color = palette.secondaryText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
fun TurnThinkingAndTraceSheet(
    trace: TurnTraceWaterfallModel,
    palette: TelegramPalette,
    isZh: Boolean,
    onSearchChange: (String) -> Unit,
    onToggleRootCollapse: () -> Unit,
    onCycleReplaySpeed: () -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedTab by remember(trace.messageId) { mutableIntStateOf(0) } // 0 = Thinking Steps, 1 = Trace Waterfall
    var expandedFailedIds by remember(trace.messageId) { mutableStateOf(emptySet<String>()) }

    TelegramModalOverlay(onDismiss = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .padding(horizontal = 12.dp, vertical = 20.dp),
            shape = RoundedCornerShape(22.dp),
            color = palette.sheetBg,
            border = BorderStroke(0.75.dp, palette.groupedBorder),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isZh) "思考过程与执行追踪" else "Thinking & Trace Waterfall",
                            color = palette.primaryText,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp,
                        )
                        val headerMeta = if (trace.unavailable && trace.spans.isEmpty()) {
                            trace.unavailableReason ?: if (isZh) "追踪不可用" else "Telemetry unavailable"
                        } else if (trace.totalDurationMs() <= 0L && trace.spans.isEmpty()) {
                            if (isZh) "${trace.steps.size} 个未计时步骤" else "${trace.steps.size} untimed steps"
                        } else {
                            buildString {
                                append(formatTraceDuration(trace.totalDurationMs(), isZh))
                                append(" · ")
                                append(ContextUsageEngine.formatCompactTokens(trace.totalTokens, isZh))
                                append(" tokens · ")
                                append(formatTraceCostUsd(trace.totalCostUsd, isZh))
                            }
                        }
                        Text(
                            text = headerMeta,
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        TelegramIcon(TelegramGlyph.CLOSE, tint = palette.secondaryText, size = 20.dp)
                    }
                }

                // Segmented 2-tab switcher
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.groupedRowBg)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(
                        if (isZh) "思考与记忆 (${trace.steps.size})" else "Thinking (${trace.steps.size})",
                        if (isZh) "追踪瀑布流 (${trace.spans.size})" else "Trace Waterfall (${trace.spans.size})",
                    ).forEachIndexed { idx, label ->
                        val active = selectedTab == idx
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { selectedTab = idx },
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) palette.surfaceColor else Color.Transparent,
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    color = if (active) palette.primaryText else palette.groupedSecondaryText,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    fontSize = 13.sp,
                                )
                            }
                        }
                    }
                }

                if (trace.unavailable || (trace.steps.isEmpty() && trace.spans.isEmpty())) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp, horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = trace.unavailableReason ?: if (isZh) {
                                "暂无该消息的服务端执行追踪数据"
                            } else {
                                "No server trace telemetry available for this message"
                            },
                            color = palette.groupedSecondaryText,
                            fontSize = 13.sp,
                        )
                    }
                } else if (selectedTab == 0) {
                    // Thinking & Memory timeline
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(trace.steps, key = { it.id }) { step ->
                            val isExpanded = step.id in expandedFailedIds
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = palette.groupedRowBg,
                                border = BorderStroke(
                                    0.6.dp,
                                    if (step.failed) palette.destructiveRed.copy(alpha = 0.55f) else palette.groupedBorder,
                                ),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = step.failed && !step.stderr.isNullOrBlank()) {
                                            expandedFailedIds = if (isExpanded) expandedFailedIds - step.id else expandedFailedIds + step.id
                                        }
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = step.label,
                                            color = if (step.failed) palette.destructiveRed else palette.primaryText,
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 13.sp,
                                            modifier = Modifier.weight(1f),
                                        )
                                        step.durationMs?.let { dur ->
                                            Text(
                                                text = formatTraceDuration(dur, isZh),
                                                color = palette.groupedSecondaryText,
                                                fontSize = 11.sp,
                                            )
                                        }
                                    }
                                    if (step.isStrikethroughMemory && !step.previousText.isNullOrBlank()) {
                                        Text(
                                            text = step.previousText,
                                            color = palette.groupedSecondaryText,
                                            fontSize = 12.sp,
                                            textDecoration = TextDecoration.LineThrough,
                                        )
                                    }
                                    if (!step.detail.isNullOrBlank() && step.detail != step.label) {
                                        Text(
                                            text = step.detail,
                                            color = palette.secondaryText,
                                            fontSize = 12.sp,
                                        )
                                    }
                                    if (step.failed && !step.stderr.isNullOrBlank()) {
                                        Text(
                                            text = if (isExpanded) {
                                                if (isZh) "收起 stderr" else "Hide stderr"
                                            } else {
                                                if (isZh) "展开错误详情 (stderr)" else "Show stderr"
                                            },
                                            color = palette.destructiveRed,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        if (isExpanded) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = palette.codeBackground,
                                            ) {
                                                Text(
                                                    text = step.stderr,
                                                    color = palette.destructiveRed,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.sp,
                                                    modifier = Modifier.padding(8.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // Gantt Trace Waterfall (Desktop v2.1.9)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = trace.searchQuery,
                            onValueChange = onSearchChange,
                            placeholder = {
                                Text(
                                    text = if (isZh) "筛选 Span 名称或类型…" else "Filter spans…",
                                    fontSize = 13.sp,
                                )
                            },
                            leadingIcon = { TelegramIcon(TelegramGlyph.SEARCH, tint = palette.secondaryText, size = 18.dp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = palette.groupedRowBg,
                            border = BorderStroke(0.6.dp, palette.groupedBorder),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onCycleReplaySpeed),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                TelegramIcon(TelegramGlyph.HERMES_SPARK, tint = palette.primaryAccent, size = 15.dp)
                                Text(
                                    text = "${trace.replaySpeedLabel}x",
                                    color = palette.primaryText,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }

                    // Telemetry strip: LLM calls, tool calls, errors, collapse toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (isZh) {
                                "LLM ${trace.effectiveLlmCalls()} · 工具 ${trace.effectiveToolCalls()} · 错误 ${trace.effectiveErrorCount()}"
                            } else {
                                "LLM ${trace.effectiveLlmCalls()} · Tools ${trace.effectiveToolCalls()} · Errors ${trace.effectiveErrorCount()}"
                            },
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                        )
                        TextButton(onClick = onToggleRootCollapse) {
                            Text(
                                text = if (trace.rootCollapsed) {
                                    if (isZh) "展开全部" else "Expand"
                                } else {
                                    if (isZh) "折叠根节点" else "Collapse"
                                },
                                fontSize = 12.sp,
                            )
                        }
                    }

                    val visibleSpans = trace.filteredSpans()
                    val totalDur = trace.totalDurationMs().coerceAtLeast(1L)
                    val minStart = trace.spans.minOfOrNull { it.startMs } ?: 0L
                    val slowestId = trace.slowestSpanId()

                    // 5-tick time axis above Gantt waterfall (`0%`, `25%`, `50%`, `75%`, `100%`)
                    if (visibleSpans.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            listOf(0L, totalDur / 4L, totalDur / 2L, (totalDur * 3L) / 4L, totalDur).forEach { tickMs ->
                                Text(
                                    text = formatTraceDuration(tickMs, isZh),
                                    color = palette.groupedSecondaryText,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                )
                            }
                        }
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(visibleSpans, key = { it.id }) { span ->
                            val startFrac = ((span.startMs - minStart).toFloat() / totalDur.toFloat()).coerceIn(0f, 0.96f)
                            val widthFrac = (span.durationMs.toFloat() / totalDur.toFloat()).coerceIn(0.04f, 1f - startFrac)
                            val bandColor = if (span.failed) {
                                palette.destructiveRed
                            } else {
                                val paletteList = TraceSpanKind.HUE_BAND_ARGB
                                Color(paletteList[span.hueBand.coerceIn(0, paletteList.lastIndex)])
                            }
                            val isSlowest = span.id == slowestId && visibleSpans.size > 1
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = palette.groupedRowBg,
                                border = BorderStroke(
                                    0.6.dp,
                                    if (isSlowest) palette.warningColor else palette.groupedBorder,
                                ),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = (10 + span.depth * 10).dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Row(
                                            modifier = Modifier.weight(1f),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(bandColor),
                                            )
                                            Text(
                                                text = span.label,
                                                color = palette.primaryText,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (isSlowest) {
                                                Text(
                                                    text = if (isZh) "最慢" else "Slowest",
                                                    color = palette.warningTextColor,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                            }
                                        }
                                        Text(
                                            text = formatTraceDuration(span.durationMs, isZh),
                                            color = palette.groupedSecondaryText,
                                            fontSize = 11.sp,
                                        )
                                    }
                                    // Gantt bar
                                    Canvas(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(7.dp)
                                            .clip(RoundedCornerShape(4.dp)),
                                    ) {
                                        drawRect(color = palette.groupedBorder.copy(alpha = 0.45f))
                                        drawRect(
                                            color = bandColor,
                                            topLeft = Offset(size.width * startFrac, 0f),
                                            size = Size((size.width * widthFrac).coerceAtLeast(4f), size.height),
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
}

// ============================================================================
// 3. Antigravity-Style Background Tasks Composer Bar & Sheet (Desktop v2.1.18)
// ============================================================================

@Composable
fun BackgroundTasksComposerBar(
    tasks: List<BackgroundTaskItem>,
    palette: TelegramPalette,
    isZh: Boolean,
    onWakeTask: (String) -> Unit,
    onStopTask: (String) -> Unit,
    onOpenTaskChat: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeTasks = remember(tasks) { tasks.filter { it.status.isActive } }
    if (activeTasks.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable { expanded = !expanded },
            shape = RoundedCornerShape(14.dp),
            color = palette.groupedRowBg,
            border = BorderStroke(0.75.dp, palette.groupedBorder),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val hasSleep = activeTasks.any { it.status == BackgroundTaskStatus.SLEEPING }
                val hasAnomaly = activeTasks.any { it.status == BackgroundTaskStatus.ANOMALY_DETECTED }
                val dotColor = when {
                    hasAnomaly -> palette.warningColor
                    hasSleep -> palette.sleepVioletColor
                    else -> palette.primaryAccent
                }
                TelegramIcon(
                    glyph = if (hasSleep) TelegramGlyph.MOON else TelegramGlyph.MINI_APP_GRID,
                    tint = dotColor,
                    size = 16.dp,
                )
                Text(
                    text = if (isZh) {
                        "${activeTasks.size} 个后台任务运行中"
                    } else {
                        "${activeTasks.size} background tasks running"
                    },
                    color = palette.primaryText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                TelegramIcon(
                    glyph = if (expanded) TelegramGlyph.CHEVRON_DOWN else TelegramGlyph.ARROW_UP,
                    tint = palette.secondaryText,
                    size = 18.dp,
                )
            }
        }

        AnimatedVisibility(visible = expanded) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(16.dp),
                color = palette.sheetBg,
                border = BorderStroke(0.75.dp, palette.groupedBorder),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    activeTasks.forEach { task ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.groupedRowBg)
                                .clickable(enabled = !task.chatId.isNullOrBlank()) {
                                    task.chatId?.let(onOpenTaskChat)
                                }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = task.title,
                                    color = palette.primaryText,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val statusLabel = when (task.status) {
                                    BackgroundTaskStatus.SLEEPING -> if (isZh) "后台等待自动唤醒…" else "Sleeping · waiting for wakeup"
                                    BackgroundTaskStatus.WAITING -> if (isZh) "后台监听中…" else "Monitoring in background"
                                    BackgroundTaskStatus.ANOMALY_DETECTED -> if (isZh) "检测到异常，待确认" else "Anomaly detected"
                                    else -> task.detail.ifBlank { if (isZh) "执行中" else "Running" }
                                }
                                Text(
                                    text = statusLabel,
                                    color = if (task.status == BackgroundTaskStatus.SLEEPING) palette.sleepVioletColor else palette.groupedSecondaryText,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (task.status == BackgroundTaskStatus.SLEEPING || task.status == BackgroundTaskStatus.WAITING) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = palette.primaryAccent.copy(alpha = 0.14f),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { onWakeTask(task.id) },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        TelegramIcon(TelegramGlyph.HERMES_SPARK, tint = palette.primaryAccent, size = 13.dp)
                                        Text(
                                            text = if (isZh) "唤醒" else "Wake",
                                            color = palette.primaryAccent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                            IconButton(
                                onClick = { onStopTask(task.id) },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(11.dp)
                                        .clip(RoundedCornerShape(2.5.dp))
                                        .background(palette.destructiveRed),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// 4. Steerable FIFO Message Queue Bar & Sheet (Desktop v2.0.24 / OpenBot)
// ============================================================================

/** Pure-JVM E08 steer refusal badge helper distinguishing routine-run vs provider-unsupported vs generic failure. */
fun formatQueueSteerRefusalLabel(reason: String?, isZh: Boolean): String = when (reason?.trim()?.lowercase(Locale.ROOT)) {
    "routine-run", "routine_run" -> if (isZh) "未插入 · 定时任务" else "Not steered · Routine run"
    "provider-unsupported", "provider_unsupported" -> if (isZh) "未插入 · 模型不支持" else "Not steered · Provider unsupported"
    else -> if (isZh) "未插入 · 保持排队" else "Not steered"
}

// ============================================================================
// 3b. Compact Streaming Session HUD Pill (Desktop 5ad6f712e4, R15)
// ============================================================================

@Composable
fun StreamingSessionHudPill(
    hud: StreamingSessionHudState?,
    palette: TelegramPalette,
    isZh: Boolean,
    modifier: Modifier = Modifier,
) {
    if (hud == null || (!hud.active && hud.outputTokens <= 0L)) return
    val elapsedStr = if (hud.elapsedMs >= 1000L) {
        String.format(Locale.US, "%.1fs", hud.elapsedMs / 1000.0)
    } else {
        "${hud.elapsedMs}ms"
    }
    val tokStr = ContextUsageEngine.formatCompactTokens(hud.outputTokens, isZh)
    val tpsStr = if (hud.tokensPerSecond > 0.05) {
        String.format(Locale.US, "%.1f tok/s", hud.tokensPerSecond)
    } else ""
    val phaseLabel = hud.phase.trim().ifBlank { if (hud.active) (if (isZh) "生成中" else "Streaming") else (if (isZh) "已完成" else "Done") }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .testTag("streaming-session-hud-${hud.chatId}"),
        shape = RoundedCornerShape(999.dp),
        color = palette.frostedBarBg,
        border = BorderStroke(0.5.dp, palette.frostedBarDivider),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (hud.active) palette.statusGreenText else palette.primaryAccent),
            )
            Text(
                text = buildList {
                    add(phaseLabel)
                    if (tpsStr.isNotEmpty()) add(tpsStr)
                    if (hud.outputTokens > 0L) add("$tokStr tok")
                    if (hud.elapsedMs > 0L) add(elapsedStr)
                }.joinToString(" · "),
                color = palette.secondaryText,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ============================================================================
// 4. Antigravity-Style Composer Queue Tray (`R8`, `8d8746283f` / `v2.2.7`)
// ============================================================================

internal fun sanitizeQueueItemSingleLine(item: QueuedMessageItem): String {
    val src = item.sanitizedSingleLine.ifBlank { item.text }
    return src
        .replace('\r', ' ')
        .replace('\n', ' ')
        .replace(Regex("\\s+"), " ")
        .trim()
}

private data class QueueBadgeStyle(
    val label: String,
    val bg: Color,
    val fg: Color,
)

private fun resolveQueueBadgeStyle(
    badgeKind: String,
    isZh: Boolean,
    palette: TelegramPalette,
): QueueBadgeStyle = when (badgeKind.trim().lowercase(Locale.ROOT)) {
    "workflow" -> QueueBadgeStyle(
        label = if (isZh) "工作流" else "Workflow",
        bg = palette.primaryAccent.copy(alpha = 0.16f),
        fg = palette.primaryAccent,
    )
    "routine" -> QueueBadgeStyle(
        label = if (isZh) "例行" else "Routine",
        bg = palette.warningColor.copy(alpha = 0.18f),
        fg = palette.warningTextColor,
    )
    "subagent" -> QueueBadgeStyle(
        label = if (isZh) "子智能体" else "Subagent",
        bg = Color(0xFF8A4CFF).copy(alpha = 0.16f),
        fg = if (palette.isDark) Color(0xFFC4A1FF) else Color(0xFF6B2ED8),
    )
    "running" -> QueueBadgeStyle(
        label = if (isZh) "运行中" else "Running",
        bg = palette.secretGreen.copy(alpha = 0.16f),
        fg = palette.statusGreenText,
    )
    else -> QueueBadgeStyle(
        label = if (isZh) "排队" else "Queued",
        bg = palette.inputBg,
        fg = palette.secondaryText,
    )
}

@Composable
fun QueuedMessagesBarAndSheet(
    chatId: String,
    queued: List<QueuedMessageItem>,
    palette: TelegramPalette,
    isZh: Boolean,
    onSteerNow: (String) -> Unit,
    onMove: (String, Boolean) -> Unit,
    onEdit: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    modifier: Modifier = Modifier,
    paused: Boolean = false,
    onTogglePause: (() -> Unit)? = null,
    onRunNow: ((String) -> Unit)? = null,
    onMoveUp: ((String) -> Unit)? = null,
    onClearAll: (() -> Unit)? = null,
    isBotIdle: Boolean = false,
    onCopyText: ((String) -> Unit)? = null,
) {
    if (queued.isEmpty()) return
    val context = LocalContext.current
    var trayExpanded by remember(chatId) { mutableStateOf(true) }
    var expandedItemId by remember(chatId) { mutableStateOf<String?>(null) }
    var showSheet by remember(chatId) { mutableStateOf(false) }
    var editingItem by remember(chatId) { mutableStateOf<QueuedMessageItem?>(null) }
    var editBuffer by remember(chatId) { mutableStateOf("") }
    val hasRefused = queued.any { it.steerRefused }

    val copyItemText: (String) -> Unit = { txt ->
        if (onCopyText != null) {
            onCopyText(txt)
        } else {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("queued_message", txt))
        }
    }
    val triggerMoveUp: (String) -> Unit = { id ->
        if (onMoveUp != null) onMoveUp(id) else onMove(id, true)
    }
    val triggerRunOrSteer: (String) -> Unit = { id ->
        if (isBotIdle && onRunNow != null) onRunNow(id) else onSteerNow(id)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("composer-queue-tray-$chatId"),
        shape = RoundedCornerShape(14.dp),
        color = palette.warningSoftBg,
        border = BorderStroke(0.75.dp, palette.warningColor.copy(alpha = 0.45f)),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Collapsible Summary Header Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { trayExpanded = !trayExpanded }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("composer-queue-summary-bar"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TelegramIcon(
                    glyph = TelegramGlyph.CLOCK_SENDING,
                    tint = palette.warningTextColor,
                    size = 15.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = if (isZh) {
                                "${queued.size} 条排队" + if (paused) "（已暂停）" else ""
                            } else {
                                "${queued.size} queued" + if (paused) " (Paused)" else ""
                            },
                            color = palette.warningTextColor,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                        )
                        val headBadge = resolveQueueBadgeStyle(queued.first().badgeKind, isZh, palette)
                        if (queued.first().badgeKind != "message") {
                            Surface(shape = RoundedCornerShape(999.dp), color = headBadge.bg) {
                                Text(
                                    text = headBadge.label,
                                    color = headBadge.fg,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                        if (hasRefused) {
                            val firstRefused = queued.first { it.steerRefused }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = palette.destructiveRed.copy(alpha = 0.16f),
                            ) {
                                Text(
                                    text = formatQueueSteerRefusalLabel(firstRefused.steerRefusedReason, isZh),
                                    color = palette.destructiveRed,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                    if (!trayExpanded) {
                        Text(
                            text = sanitizeQueueItemSingleLine(queued.first()),
                            color = palette.primaryText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (onTogglePause != null) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = palette.surfaceColor.copy(alpha = 0.85f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onTogglePause),
                    ) {
                        Text(
                            text = if (paused) {
                                if (isZh) "继续" else "Resume"
                            } else {
                                if (isZh) "暂停" else "Pause"
                            },
                            color = palette.primaryText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                if (onClearAll != null && queued.size > 1) {
                    Text(
                        text = if (isZh) "清空" else "Clear",
                        color = palette.destructiveRed,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onClearAll)
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                            .testTag("composer-queue-clear-all"),
                    )
                }
                Text(
                    text = if (isZh) "管理" else "All",
                    color = palette.warningTextColor,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { showSheet = true }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
                TelegramIcon(
                    glyph = if (trayExpanded) TelegramGlyph.CHEVRON_DOWN else TelegramGlyph.CHEVRON_RIGHT,
                    tint = palette.warningTextColor,
                    size = 13.dp,
                )
            }

            // Inline Antigravity Single-Line Queue Rows with Tap-to-Expand Detail Card
            AnimatedVisibility(visible = trayExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    queued.take(4).forEachIndexed { idx, item ->
                        val isRowExpanded = expandedItemId == item.id
                        val badge = resolveQueueBadgeStyle(item.badgeKind, isZh, palette)
                        val singleLine = sanitizeQueueItemSingleLine(item)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = palette.surfaceColor.copy(alpha = 0.92f),
                            border = BorderStroke(
                                0.6.dp,
                                if (item.steerRefused) palette.warningColor else palette.groupedBorder,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    expandedItemId = if (isRowExpanded) null else item.id
                                }
                                .testTag("composer-queue-row-${item.id}"),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Surface(shape = RoundedCornerShape(6.dp), color = badge.bg) {
                                        Text(
                                            text = badge.label,
                                            color = badge.fg,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                        )
                                    }
                                    Text(
                                        text = singleLine,
                                        color = palette.primaryText,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (idx > 0) {
                                        Box(
                                            modifier = Modifier
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .clickable { triggerMoveUp(item.id) }
                                                .testTag("composer-queue-move-up-${item.id}"),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            TelegramIcon(TelegramGlyph.ARROW_UP, tint = palette.secondaryText, size = 13.dp)
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .clickable { onDelete(item.id) }
                                            .testTag("composer-queue-remove-${item.id}"),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        TelegramIcon(TelegramGlyph.CLOSE, tint = palette.secondaryText, size = 12.dp)
                                    }
                                }

                                // Tap-to-Expand Inline Detail Card (Copy / Edit / Run Now or Steer / Remove)
                                if (isRowExpanded) {
                                    HorizontalDivider(color = palette.groupedBorder.copy(alpha = 0.6f), thickness = 0.5.dp)
                                    if (editingItem?.id == item.id) {
                                        OutlinedTextField(
                                            value = editBuffer,
                                            onValueChange = { editBuffer = it },
                                            modifier = Modifier.fillMaxWidth(),
                                            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = palette.primaryText),
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                                        ) {
                                            TextButton(onClick = { editingItem = null }) {
                                                Text(if (isZh) "取消" else "Cancel", fontSize = 11.sp)
                                            }
                                            Button(
                                                onClick = {
                                                    onEdit(item.id, editBuffer)
                                                    editingItem = null
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                                            ) {
                                                Text(if (isZh) "保存" else "Save", fontSize = 11.sp)
                                            }
                                        }
                                    } else {
                                        Text(
                                            text = item.text,
                                            color = palette.primaryText,
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp,
                                        )
                                        if (item.steerRefused) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = palette.warningSoftBg,
                                                modifier = Modifier.testTag("queue-steer-refused-badge-${item.id}"),
                                            ) {
                                                Text(
                                                    text = formatQueueSteerRefusalLabel(item.steerRefusedReason, isZh),
                                                    color = palette.warningTextColor,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                                )
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = if (isZh) "复制" else "Copy",
                                                color = palette.primaryAccent,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .clickable { copyItemText(item.text) }
                                                    .padding(horizontal = 6.dp, vertical = 3.dp),
                                            )
                                            Text(
                                                text = if (isZh) "编辑" else "Edit",
                                                color = palette.primaryAccent,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .clickable {
                                                        editingItem = item
                                                        editBuffer = item.text
                                                    }
                                                    .padding(horizontal = 6.dp, vertical = 3.dp),
                                            )
                                            Spacer(Modifier.weight(1f))
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = palette.primaryAccent,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .clickable { triggerRunOrSteer(item.id) }
                                                    .testTag("composer-queue-run-now-${item.id}"),
                                            ) {
                                                Text(
                                                    text = if (isBotIdle && onRunNow != null) {
                                                        if (isZh) "立即发送" else "Run Now"
                                                    } else {
                                                        if (isZh) "立即插入" else "Steer"
                                                    },
                                                    color = Color.White,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (queued.size > 4) {
                        Text(
                            text = if (isZh) "查看全部 ${queued.size} 条排队消息…" else "View all ${queued.size} queued items…",
                            color = palette.warningTextColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clickable { showSheet = true }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }

    if (showSheet) {
        TelegramModalOverlay(onDismiss = { showSheet = false }) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 580.dp)
                    .padding(horizontal = 14.dp, vertical = 20.dp),
                shape = RoundedCornerShape(22.dp),
                color = palette.sheetBg,
                border = BorderStroke(0.75.dp, palette.groupedBorder),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (isZh) "排队消息 (${queued.size})" else "Queued Messages (${queued.size})",
                            color = palette.primaryText,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (onClearAll != null) {
                                TextButton(onClick = { onClearAll(); showSheet = false }) {
                                    Text(if (isZh) "清空全部" else "Clear All", color = palette.destructiveRed, fontSize = 12.sp)
                                }
                            }
                            if (onTogglePause != null) {
                                TextButton(onClick = onTogglePause) {
                                    Text(
                                        text = if (paused) {
                                            if (isZh) "恢复" else "Resume"
                                        } else {
                                            if (isZh) "暂停" else "Pause"
                                        },
                                        color = palette.primaryAccent,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                            IconButton(onClick = { showSheet = false }) {
                                TelegramIcon(TelegramGlyph.CLOSE, tint = palette.secondaryText, size = 20.dp)
                            }
                        }
                    }

                    if (editingItem != null) {
                        val target = editingItem!!
                        OutlinedTextField(
                            value = editBuffer,
                            onValueChange = { editBuffer = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(if (isZh) "编辑排队消息" else "Edit queued message") },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = { editingItem = null }) {
                                Text(if (isZh) "取消" else "Cancel")
                            }
                            Button(
                                onClick = {
                                    onEdit(target.id, editBuffer)
                                    editingItem = null
                                },
                            ) {
                                Text(if (isZh) "保存" else "Save")
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            queued.forEachIndexed { idx, item ->
                                val badge = resolveQueueBadgeStyle(item.badgeKind, isZh, palette)
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = palette.groupedRowBg,
                                    border = BorderStroke(
                                        0.6.dp,
                                        if (item.steerRefused) palette.warningColor else palette.groupedBorder,
                                    ),
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Surface(shape = RoundedCornerShape(6.dp), color = badge.bg) {
                                                Text(
                                                    text = badge.label,
                                                    color = badge.fg,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                )
                                            }
                                            Text(
                                                text = "#${idx + 1}",
                                                color = palette.groupedSecondaryText,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }
                                        Text(
                                            text = item.text,
                                            color = palette.primaryText,
                                            fontSize = 14.sp,
                                        )
                                        if (item.steerRefused) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = palette.warningSoftBg,
                                                modifier = Modifier.testTag("queue-steer-refused-badge-${item.id}"),
                                            ) {
                                                Text(
                                                    text = formatQueueSteerRefusalLabel(item.steerRefusedReason, isZh),
                                                    color = palette.warningTextColor,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                IconButton(
                                                    onClick = { triggerMoveUp(item.id) },
                                                    enabled = idx > 0,
                                                    modifier = Modifier.size(30.dp),
                                                ) {
                                                    TelegramIcon(TelegramGlyph.ARROW_UP, tint = palette.secondaryText, size = 16.dp)
                                                }
                                                IconButton(
                                                    onClick = { onMove(item.id, false) },
                                                    enabled = idx < queued.lastIndex,
                                                    modifier = Modifier.size(30.dp),
                                                ) {
                                                    TelegramIcon(TelegramGlyph.CHEVRON_DOWN, tint = palette.secondaryText, size = 16.dp)
                                                }
                                                IconButton(
                                                    onClick = { copyItemText(item.text) },
                                                    modifier = Modifier.size(30.dp),
                                                ) {
                                                    TelegramIcon(TelegramGlyph.COPY, tint = palette.secondaryText, size = 15.dp)
                                                }
                                                IconButton(
                                                    onClick = {
                                                        editingItem = item
                                                        editBuffer = item.text
                                                    },
                                                    modifier = Modifier.size(30.dp),
                                                ) {
                                                    TelegramIcon(TelegramGlyph.PENCIL, tint = palette.secondaryText, size = 16.dp)
                                                }
                                                IconButton(
                                                    onClick = { onDelete(item.id) },
                                                    modifier = Modifier.size(30.dp),
                                                ) {
                                                    TelegramIcon(TelegramGlyph.TRASH, tint = palette.destructiveRed, size = 16.dp)
                                                }
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = palette.primaryAccent,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .clickable { triggerRunOrSteer(item.id) },
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    TelegramIcon(TelegramGlyph.PLAY, tint = Color.White, size = 14.dp)
                                                    Text(
                                                        text = if (isBotIdle && onRunNow != null) {
                                                            if (isZh) "立即发送" else "Run Now"
                                                        } else {
                                                            if (isZh) "立即插入" else "Steer Now"
                                                        },
                                                        color = Color.White,
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.SemiBold,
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
            }
        }
    }
}

// ============================================================================
// 5. Composer Model Picker Sheet (Desktop v2.0.17 / Live Models + 5 Reasoning Chips)
// ============================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ComposerModelPickerSheet(
    currentModel: String,
    palette: TelegramPalette,
    isZh: Boolean,
    onSelectModel: (String) -> Unit,
    onDismiss: () -> Unit,
    liveModels: List<LiveModelOption> = emptyList(),
    reasoningEffort: ReasoningEffortLevel = ReasoningEffortLevel.MEDIUM,
    onSelectReasoningEffort: ((ReasoningEffortLevel) -> Unit)? = null,
) {
    var search by remember { mutableStateOf("") }
    var selectedRegion by remember { mutableStateOf("ALL") } // ALL | Global | CN
    val filteredLiveModels = remember(liveModels, search, selectedRegion) {
        val q = search.trim()
        liveModels.filter { m ->
            val regionOk = selectedRegion == "ALL" || m.region.equals(selectedRegion, ignoreCase = true)
            val queryOk = q.isEmpty() ||
                m.modelId.contains(q, ignoreCase = true) ||
                m.providerName.contains(q, ignoreCase = true) ||
                m.providerId.contains(q, ignoreCase = true)
            regionOk && queryOk
        }
    }
    val presets = remember(search, selectedRegion, filteredLiveModels) {
        val q = search.trim()
        val liveIds = filteredLiveModels.map { it.modelId.lowercase() }.toSet()
        MagpiePresetCatalog.PRESETS_48.filter { preset ->
            val regionOk = selectedRegion == "ALL" || preset.region.equals(selectedRegion, ignoreCase = true)
            val queryOk = q.isEmpty() ||
                preset.name.contains(q, ignoreCase = true) ||
                preset.flagshipModel.contains(q, ignoreCase = true) ||
                preset.id.contains(q, ignoreCase = true)
            regionOk && queryOk && preset.flagshipModel.lowercase() !in liveIds
        }
    }

    TelegramModalOverlay(onDismiss = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .padding(horizontal = 14.dp, vertical = 20.dp),
            shape = RoundedCornerShape(22.dp),
            color = palette.sheetBg,
            border = BorderStroke(0.75.dp, palette.groupedBorder),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (isZh) "选择推理模型" else "Select Model",
                        color = palette.primaryText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp,
                    )
                    IconButton(onClick = onDismiss) {
                        TelegramIcon(TelegramGlyph.CLOSE, tint = palette.secondaryText, size = 20.dp)
                    }
                }

                if (onSelectReasoningEffort != null) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ReasoningEffortLevel.entries.forEach { level ->
                            val active = level == reasoningEffort
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (active) palette.primaryAccent else palette.groupedRowBg,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { onSelectReasoningEffort(level) },
                            ) {
                                Text(
                                    text = if (isZh) level.labelZh else level.labelEn,
                                    color = if (active) Color.White else palette.primaryText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text(if (isZh) "搜索模型或供应商…" else "Search model or provider…") },
                    leadingIcon = { TelegramIcon(TelegramGlyph.SEARCH, tint = palette.secondaryText, size = 18.dp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("ALL" to (if (isZh) "全部" else "All"), "Global" to "Global", "CN" to (if (isZh) "国内" else "CN")).forEach { (key, label) ->
                        val active = selectedRegion == key
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (active) palette.primaryAccent else palette.groupedRowBg,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { selectedRegion = key },
                        ) {
                            Text(
                                text = label,
                                color = if (active) Color.White else palette.primaryText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (filteredLiveModels.isNotEmpty()) {
                        items(filteredLiveModels, key = { "live-${it.providerId}-${it.modelId}" }) { live ->
                            val isSelected = currentModel.equals(live.modelId, ignoreCase = true)
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) palette.primaryAccent.copy(alpha = 0.14f) else palette.groupedRowBg,
                                border = BorderStroke(
                                    0.75.dp,
                                    if (isSelected) palette.primaryAccent else palette.groupedBorder,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        onSelectModel(live.modelId)
                                        onDismiss()
                                    },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = live.modelId,
                                            color = palette.primaryText,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 14.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${live.providerName} · ${if (isZh) "已配置 Live" else "Live"}",
                                            color = palette.primaryAccent,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (isSelected) {
                                        TelegramIcon(TelegramGlyph.CHECK_SINGLE, tint = palette.primaryAccent, size = 18.dp)
                                    }
                                }
                            }
                        }
                    }
                    items(presets, key = { it.id }) { preset ->
                        val isSelected = currentModel.equals(preset.flagshipModel, ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) palette.primaryAccent.copy(alpha = 0.14f) else palette.groupedRowBg,
                            border = BorderStroke(
                                0.75.dp,
                                if (isSelected) palette.primaryAccent else palette.groupedBorder,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    onSelectModel(preset.flagshipModel)
                                    onDismiss()
                                },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = preset.flagshipModel,
                                        color = palette.primaryText,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                    )
                                    Text(
                                        text = "${preset.name} · ${preset.protocol}",
                                        color = palette.groupedSecondaryText,
                                        fontSize = 12.sp,
                                    )
                                }
                                if (isSelected) {
                                    TelegramIcon(TelegramGlyph.CHECK_SINGLE, tint = palette.primaryAccent, size = 18.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// 6. Multi-Bot Group Orchestration Floor Banner (`F20`, 8-hop Loop Guard & AwaitingReplies)
// ============================================================================

@Composable
fun MultiBotFloorBanner(
    floor: MultiBotFloorState?,
    palette: TelegramPalette,
    isZh: Boolean,
    modifier: Modifier = Modifier,
    onStopLoop: (() -> Unit)? = null,
    onResumeLoop: (() -> Unit)? = null,
) {
    if (floor == null || !floor.isActive) return
    var awaitingExpanded by remember(floor.chatId) { mutableStateOf(false) }
    val halted = floor.isLoopHalted

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
        color = if (halted) palette.warningSoftBg else palette.groupedRowBg,
        border = BorderStroke(0.75.dp, if (halted) palette.warningColor else palette.groupedBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TelegramIcon(
                    glyph = TelegramGlyph.RETRY_REFRESH,
                    tint = if (halted) palette.warningTextColor else palette.primaryAccent,
                    size = 15.dp,
                )
                val text = buildString {
                    if (halted) {
                        append(
                            if (isZh) "多智能体交接已达 ${floor.maxHops} 跳上限并暂停"
                            else "Assignment loop halted at ${floor.maxHops}-hop limit",
                        )
                    } else if (!floor.lastHandoffFrom.isNullOrBlank() && !floor.lastHandoffTo.isNullOrBlank()) {
                        append("${floor.lastHandoffFrom} → ${floor.lastHandoffTo}")
                    } else if (!floor.currentSpeaker.isNullOrBlank()) {
                        append(if (isZh) "当前发言：${floor.currentSpeaker}" else "Speaking: ${floor.currentSpeaker}")
                    }
                    if (!halted && floor.queuedCount > 0) {
                        if (isNotEmpty()) append(" · ")
                        append(if (isZh) "${floor.queuedCount} 排队" else "${floor.queuedCount} queued")
                    }
                    if (!halted && floor.loopHops > 0) {
                        if (isNotEmpty()) append(" · ")
                        append(if (isZh) "第 ${floor.loopHops}/${floor.maxHops} 跳" else "Hop ${floor.loopHops}/${floor.maxHops}")
                    }
                }
                Text(
                    text = text,
                    color = if (halted) palette.warningTextColor else palette.primaryText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (floor.awaitingReplies.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = palette.surfaceColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { awaitingExpanded = !awaitingExpanded },
                    ) {
                        Text(
                            text = if (isZh) "待回复 ${floor.awaitingReplies.size}" else "Awaiting ${floor.awaitingReplies.size}",
                            color = palette.primaryAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            if (halted && (onStopLoop != null || onResumeLoop != null)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    if (onStopLoop != null) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = palette.destructiveRed.copy(alpha = 0.16f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(onClick = onStopLoop),
                        ) {
                            Text(
                                text = if (isZh) "停止" else "Stop",
                                color = palette.destructiveRed,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                    if (onResumeLoop != null) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = palette.primaryAccent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(onClick = onResumeLoop),
                        ) {
                            Text(
                                text = if (isZh) "继续一轮" else "Resume",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = awaitingExpanded && floor.awaitingReplies.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    HorizontalDivider(color = palette.groupedBorder.copy(alpha = 0.6f), thickness = 0.5.dp)
                    floor.awaitingReplies.forEach { item ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FlowerFruitPlushAvatar(
                                seed = item.botId,
                                shape = item.avatarShape,
                                colorName = item.avatarColor,
                                plushState = when (item.status) {
                                    AwaitingBotReplyStatus.WORKING -> PlushState.WORKING
                                    AwaitingBotReplyStatus.FAILED -> PlushState.FAILED
                                    AwaitingBotReplyStatus.ASKED -> PlushState.WAITING
                                    else -> PlushState.IDLE
                                },
                                size = 22.dp,
                                reducedMotion = palette.settings.chatDetails.reducedMotion,
                            )
                            Text(
                                text = item.botName,
                                color = palette.primaryText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            val badgeColor = when (item.status) {
                                AwaitingBotReplyStatus.REPLIED -> palette.statusGreenText
                                AwaitingBotReplyStatus.FAILED -> palette.destructiveRed
                                AwaitingBotReplyStatus.WORKING -> palette.primaryAccent
                                AwaitingBotReplyStatus.STOPPED -> palette.secondaryText
                                AwaitingBotReplyStatus.ASKED -> palette.warningTextColor
                            }
                            Text(
                                text = if (isZh) item.status.labelZh else item.status.labelEn,
                                color = badgeColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// 7. Interactive ask_ui Card (All 4 Kinds: CONFIRM hold, QUICK_REPLIES, CHOICE, FORM)
// ============================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AskUiInteractiveCard(
    block: AskUiBlockModel,
    palette: TelegramPalette,
    isZh: Boolean,
    onSelectOption: (AskUiOption) -> Unit,
    modifier: Modifier = Modifier,
    onSubmitForm: ((Map<String, String>) -> Unit)? = null,
    hapticsEnabled: Boolean = palette.settings.chatDetails.hapticsEnabled,
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val formValues = remember(block.id) { mutableStateMapOf<String, String>() }
    val revealedSecretFields = remember(block.id) { mutableStateMapOf<String, Boolean>() }
    val isResolved = block.resolvedSelection != null || block.status == "submitted" || block.resolvedValues.isNotEmpty()

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = palette.insetCardBg.copy(alpha = 0.96f),
        shadowElevation = if (palette.isDark) 0.dp else 2.dp,
        border = if (palette.isDark) BorderStroke(0.5.dp, palette.frostedBarDivider) else null,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = block.title,
                color = palette.primaryText,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
            )
            if (block.prompt.isNotBlank()) {
                Text(
                    text = block.prompt,
                    color = palette.secondaryText,
                    fontSize = 13.sp,
                )
            }
            if (isResolved) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.successSoftBg,
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            TelegramIcon(TelegramGlyph.CHECK_CIRCLE, tint = palette.statusGreenText, size = 14.dp)
                            val label = block.resolvedSelection ?: if (isZh) "已提交表单" else "Submitted"
                            Text(
                                text = if (isZh) "已确认：$label" else "Confirmed: $label",
                                color = palette.statusGreenText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        block.resolvedValues.forEach { (k, v) ->
                            Text(
                                text = "$k: $v",
                                color = palette.secondaryText,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            } else {
                when (block.kind) {
                    AskUiBlockKind.CONFIRM -> {
                        val holdMs = block.confirmHoldMs?.coerceIn(400, 3000)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            block.options.forEach { opt ->
                                val bg = if (opt.isDestructive) palette.destructiveRed else palette.primaryAccent
                                if (holdMs != null && (opt.isDestructive || block.options.firstOrNull() == opt)) {
                                    var holdProgress by remember(block.id, opt.id) { mutableFloatStateOf(0f) }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(42.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(bg.copy(alpha = 0.22f))
                                            .border(1.dp, bg, RoundedCornerShape(12.dp))
                                            .pointerInput(block.id, opt.id, holdMs, hapticsEnabled) {
                                                detectTapGestures(
                                                    onPress = {
                                                        val start = System.currentTimeMillis()
                                                        val holdJob = scope.launch {
                                                            while (true) {
                                                                val elapsed = System.currentTimeMillis() - start
                                                                holdProgress = (elapsed.toFloat() / holdMs.toFloat()).coerceIn(0f, 1f)
                                                                if (elapsed >= holdMs) {
                                                                    if (hapticsEnabled) {
                                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                    }
                                                                    onSelectOption(opt)
                                                                    break
                                                                }
                                                                delay(20L)
                                                            }
                                                        }
                                                        tryAwaitRelease()
                                                        holdJob.cancel()
                                                        if (holdProgress < 1f) {
                                                            holdProgress = 0f
                                                        }
                                                    },
                                                )
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.CenterStart)
                                                .fillMaxHeight()
                                                .fillMaxWidth(holdProgress)
                                                .background(bg),
                                        )
                                        Text(
                                            text = if (isZh) "长按 ${holdMs / 1000f}s：${opt.label}" else "Hold ${holdMs}ms: ${opt.label}",
                                            color = if (holdProgress > 0.45f) wcagOnAccentTextColor(bg) else palette.primaryText,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                        )
                                    }
                                } else {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = bg,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onSelectOption(opt)
                                            },
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(opt.label, color = Color.White, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    AskUiBlockKind.CHOICE -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            block.options.forEach { opt ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = palette.surfaceColor,
                                    border = BorderStroke(
                                        0.75.dp,
                                        if (opt.isDestructive) palette.destructiveRed else palette.groupedBorder,
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onSelectOption(opt)
                                        },
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = opt.label,
                                            color = if (opt.isDestructive) palette.destructiveRed else palette.primaryText,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                        )
                                        if (opt.description.isNotBlank()) {
                                            Text(
                                                text = opt.description,
                                                color = palette.secondaryText,
                                                fontSize = 12.sp,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    AskUiBlockKind.FORM -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            block.fields.forEach { field ->
                                val secret = field.isSecret ||
                                    field.fieldType.equals("password", ignoreCase = true) ||
                                    AgentPayloadParsers.isSecretFieldName(field.name)
                                val revealed = revealedSecretFields[field.name] == true
                                val currentVal = formValues[field.name].orEmpty()
                                OutlinedTextField(
                                    value = currentVal,
                                    onValueChange = { formValues[field.name] = it },
                                    label = {
                                        Text(
                                            text = field.label + if (field.required) " *" else "",
                                            fontSize = 12.sp,
                                        )
                                    },
                                    placeholder = if (field.placeholder.isNotBlank()) {
                                        { Text(field.placeholder, fontSize = 12.sp) }
                                    } else null,
                                    singleLine = !field.fieldType.equals("textarea", ignoreCase = true),
                                    visualTransformation = if (secret && !revealed) {
                                        PasswordVisualTransformation()
                                    } else {
                                        VisualTransformation.None
                                    },
                                    trailingIcon = if (secret) {
                                        {
                                            TextButton(onClick = { revealedSecretFields[field.name] = !revealed }) {
                                                Text(
                                                    text = if (revealed) {
                                                        if (isZh) "隐藏" else "Hide"
                                                    } else {
                                                        if (isZh) "显示" else "Show"
                                                    },
                                                    color = palette.primaryAccent,
                                                    fontSize = 11.sp,
                                                )
                                            }
                                        }
                                    } else null,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            val allRequiredFilled = block.fields.none { f ->
                                f.required && formValues[f.name].isNullOrBlank()
                            }
                            Button(
                                enabled = allRequiredFilled && onSubmitForm != null,
                                onClick = {
                                    if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onSubmitForm?.invoke(formValues.toMap())
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.primaryAccent,
                                    contentColor = Color.White,
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(if (isZh) "提交" else "Submit", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    AskUiBlockKind.QUICK_REPLIES -> {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            block.options.forEach { opt ->
                                val bg = if (opt.isDestructive) palette.destructiveRed else palette.primaryAccent
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = bg,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onSelectOption(opt)
                                        },
                                ) {
                                    Text(
                                        text = opt.label,
                                        color = Color.White,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 13.sp,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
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

// ============================================================================
// 8. Account-Scoped SQLite Local Bot Assist & Reconnect Card (`F19` / v2.1.23–v2.2.6)
//    All 7 kinds: QrLogin, VaultLogin, ReuseConfirm, ClickCaptcha,
//    BrowserLivePreview, ConnectorAction, ErrorCard
// ============================================================================

@Composable
fun LocalBotAssistCard(
    card: LocalAssistCardModel,
    palette: TelegramPalette,
    isZh: Boolean,
    onReconnectConnector: (connectionId: String) -> Unit = {},
    onOpenBrowserUrl: (String) -> Unit = {},
    onUpdateStatus: (cardId: String, nextStatus: String) -> Unit = { _, _ -> },
    onDismissCard: (cardId: String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val payload = remember(card.payloadJson) {
        runCatching { JSONObject(card.payloadJson) }.getOrElse { JSONObject() }
    }
    var errorExpanded by remember(card.cardId) { mutableStateOf(false) }
    val isError = card.cardKind.equals("ErrorCard", ignoreCase = true)
    val isTerminal = card.terminal || card.status.lowercase(Locale.ROOT) in setOf("completed", "done", "resolved", "dismissed", "reconnected")

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .testTag("local-assist-card-${card.cardKind}"),
        shape = RoundedCornerShape(16.dp),
        color = if (isError) palette.destructiveRed.copy(alpha = 0.09f) else palette.insetCardBg.copy(alpha = 0.96f),
        shadowElevation = if (palette.isDark || isError) 0.dp else 2.dp,
        border = when {
            isError -> BorderStroke(0.75.dp, palette.destructiveRed.copy(alpha = 0.45f))
            palette.isDark -> BorderStroke(0.5.dp, palette.frostedBarDivider)
            else -> null
        },
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val heading = when (card.cardKind) {
                    "QrLogin" -> if (isZh) "扫码登录验证" else "QR Code Login"
                    "VaultLogin" -> if (isZh) "凭据保险库登录" else "Vault Credential Login"
                    "ReuseConfirm" -> if (isZh) "会话复用确认" else "Session Reuse Confirmation"
                    "ClickCaptcha" -> if (isZh) "人机交互验证" else "Interactive Verification"
                    "BrowserLivePreview" -> if (isZh) "浏览器实时接管" else "Browser Live Preview"
                    "ConnectorAction" -> if (isZh) "连接器重新授权" else "Connector Reconnect"
                    "ErrorCard" -> if (isZh) "执行诊断信息" else "Diagnostic Error"
                    else -> card.cardKind
                }
                Text(
                    text = heading,
                    color = if (isError) palette.destructiveRed else palette.primaryText,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (isTerminal) palette.successSoftBg else palette.warningSoftBg,
                ) {
                    Text(
                        text = card.status,
                        color = if (isTerminal) palette.statusGreenText else palette.warningTextColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }

            val accentContentColor = wcagOnAccentTextColor(palette.primaryAccent)
            when (card.cardKind) {
                "QrLogin" -> {
                    val qrData = payload.optNonNullString("qrUrl")
                        .ifBlank { payload.optNonNullString("url") }
                        .ifBlank { payload.optNonNullString("payload") }
                    val note = payload.optNonNullString("message").ifBlank {
                        if (isZh) "请使用对应客户端扫描下方二维码完成授权" else "Scan this QR code to complete sign-in"
                    }
                    Text(text = note, color = palette.secondaryText, fontSize = 12.sp)
                    if (qrData.isNotBlank()) {
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            QrCodeCanvas(payload = qrData, size = 160.dp)
                        }
                    }
                    if (!isTerminal) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onUpdateStatus(card.cardId, "Completed") },
                                colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = accentContentColor),
                            ) {
                                Text(if (isZh) "我已扫码完成" else "I've Scanned", fontSize = 12.sp)
                            }
                            TextButton(onClick = { onDismissCard(card.cardId) }) {
                                Text(if (isZh) "关闭" else "Dismiss", color = palette.secondaryText, fontSize = 12.sp)
                            }
                        }
                    }
                }

                "VaultLogin" -> {
                    val domain = payload.optNonNullString("domain")
                        .ifBlank { payload.optNonNullString("service", "Account").ifBlank { "Account" } }
                    Text(
                        text = if (isZh) "需要从安全凭据库填充 $domain 登录信息（绝不以明文存入聊天记录）。" else "Fill $domain credentials from Vault (never stored in plaintext).",
                        color = palette.secondaryText,
                        fontSize = 12.sp,
                    )
                    if (!isTerminal) {
                        Button(
                            onClick = { onUpdateStatus(card.cardId, "Completed") },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = accentContentColor),
                        ) {
                            Text(if (isZh) "授权安全填充" else "Authorize Vault Fill", fontSize = 12.sp)
                        }
                    }
                }

                "ReuseConfirm" -> {
                    val summary = payload.optNonNullString("summary").ifBlank {
                        if (isZh) "检测到可复用的已登录浏览器会话，是否继续复用？" else "Reuse existing authenticated session?"
                    }
                    Text(text = summary, color = palette.secondaryText, fontSize = 12.sp)
                    if (!isTerminal) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onUpdateStatus(card.cardId, "Approved") },
                                colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = accentContentColor),
                            ) {
                                Text(if (isZh) "复用会话" else "Reuse", fontSize = 12.sp)
                            }
                            OutlinedButton(onClick = { onUpdateStatus(card.cardId, "Declined") }) {
                                Text(if (isZh) "重新登录" else "Fresh Login", color = palette.primaryText, fontSize = 12.sp)
                            }
                        }
                    }
                }

                "ClickCaptcha", "BrowserLivePreview" -> {
                    val url = payload.optNonNullString("url")
                    val desc = payload.optNonNullString("instruction").ifBlank {
                        payload.optNonNullString("title").ifBlank {
                            if (isZh) "需要手动完成页面交互后恢复智能体执行。" else "Complete the interactive step in browser, then resume the bot."
                        }
                    }
                    Text(text = desc, color = palette.secondaryText, fontSize = 12.sp)
                    if (url.isNotBlank()) {
                        Text(text = url, color = palette.primaryAccent, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (!isTerminal) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (isSafeHttpUrl(url)) {
                                Button(
                                    onClick = { onOpenBrowserUrl(url) },
                                    colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = accentContentColor),
                                ) {
                                    Text(if (isZh) "打开浏览器接管" else "Open Takeover Browser", fontSize = 12.sp)
                                }
                            }
                            OutlinedButton(onClick = { onUpdateStatus(card.cardId, "Completed") }) {
                                Text(if (isZh) "我已完成，恢复智能体" else "I'm done — Resume Bot", color = palette.primaryText, fontSize = 12.sp)
                            }
                        }
                    }
                }

                "ConnectorAction" -> {
                    val connectionId = payload.optNonNullString("connectionId")
                        .ifBlank { payload.optNonNullString("connection_id") }
                    val reason = payload.optNonNullString("reason")
                        .ifBlank { payload.optNonNullString("message") }
                    val refreshPreserved = payload.optBoolean("refreshTokenPreserved", payload.optBoolean("refresh_token_preserved", false))
                    Text(
                        text = buildString {
                            if (connectionId.isNotBlank()) append("$connectionId · ")
                            append(reason.ifBlank { if (isZh) "连接凭据已过期，需要重新授权" else "Connector session expired and needs re-authorization" })
                        },
                        color = palette.secondaryText,
                        fontSize = 12.sp,
                    )
                    if (refreshPreserved) {
                        Text(
                            text = if (isZh) "已保留 refresh_token，一键重连无需重新配置" else "Refresh token preserved for one-tap reconnect",
                            color = palette.statusGreenText,
                            fontSize = 11.sp,
                        )
                    }
                    if (!isTerminal && connectionId.isNotBlank()) {
                        Button(
                            onClick = { onReconnectConnector(connectionId) },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = accentContentColor),
                            modifier = Modifier.testTag("local-card-reconnect-$connectionId"),
                        ) {
                            Text(if (isZh) "重新连接" else "Reconnect", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                "ErrorCard" -> {
                    val rawError = payload.optNonNullString("error")
                        .ifBlank { payload.optNonNullString("message", card.payloadJson).ifBlank { card.payloadJson } }
                    val sanitized = truncateUtf16SurrogateSafe(rawError, 1000)
                    val summary = truncateUtf16SurrogateSafe(sanitized.lineSequence().firstOrNull().orEmpty(), 140)
                    Text(text = summary, color = palette.destructiveRed, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    if (sanitized.length > summary.length || sanitized.contains('\n')) {
                        Text(
                            text = if (errorExpanded) {
                                if (isZh) "收起完整诊断" else "Hide details"
                            } else {
                                if (isZh) "展开脱敏诊断（<=1000字）" else "Expand diagnostics (<=1000 chars)"
                            },
                            color = palette.primaryAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { errorExpanded = !errorExpanded }
                                .padding(vertical = 2.dp),
                        )
                        if (errorExpanded) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = palette.codeBackground,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = sanitized,
                                    color = palette.primaryText,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(8.dp),
                                )
                            }
                        }
                    }
                }

                else -> {
                    Text(
                        text = payload.optNonNullString("message")
                            .ifBlank { truncateUtf16SurrogateSafe(card.payloadJson, 240) },
                        color = palette.secondaryText,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

internal fun truncateUtf16SurrogateSafe(text: String, maxChars: Int): String {
    if (maxChars <= 0 || text.isEmpty()) return ""
    if (text.length <= maxChars) return text
    var cut = maxChars
    if (cut > 0 && cut < text.length &&
        Character.isHighSurrogate(text[cut - 1]) &&
        Character.isLowSurrogate(text[cut])
    ) {
        cut -= 1
    }
    return text.substring(0, cut)
}

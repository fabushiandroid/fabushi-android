package com.ombhrum.fabushi.ui.tasks

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ombhrum.fabushi.model.BotSummary
import com.ombhrum.fabushi.model.SchedulePreviewItem
import com.ombhrum.fabushi.model.WorkflowRunRecord
import com.ombhrum.fabushi.model.WorkflowSummary
import java.util.TimeZone
import kotlinx.coroutines.delay

private enum class SchedulePreset(val label: String) {
    DAILY("每天"),
    WEEKLY("每周"),
    MONTHLY("每月"),
    HOURLY("每小时"),
    CUSTOM("自定义 Cron"),
}

private data class ParsedSchedule(
    val preset: SchedulePreset,
    val hour: Int = 8,
    val minute: Int = 30,
    val dayOfWeek: Int = 1,
    val dayOfMonth: Int = 1,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkflowDetailSheet(
    workflow: WorkflowSummary,
    botLabel: String,
    runs: List<WorkflowRunRecord>,
    loadingRuns: Boolean,
    isRunning: Boolean,
    onDismiss: () -> Unit,
    onRunNow: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onResumeCheckpoint: (String, Boolean, String?) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Text(workflow.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            if (workflow.description.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(workflow.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(10.dp))
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("计划：${formatCronHumanSummary(workflow.scheduleExpression)} (${workflow.scheduleExpression.ifBlank { "手动" }})", style = MaterialTheme.typography.bodySmall)
                    Text("执行助手：$botLabel · 时区：${workflow.timezone ?: TimeZone.getDefault().id}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = onRunNow, enabled = !isRunning, modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(10.dp)) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (isRunning) "运行中" else "立即运行")
                }
                OutlinedButton(onClick = onEdit, modifier = Modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(10.dp)) {
                    Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("编辑")
                }
                OutlinedButton(
                    onClick = onDelete,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(2.dp))
                    Text("删除")
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("最近运行记录", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))

            when {
                loadingRuns -> Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                }
                runs.isEmpty() -> Text(
                    text = "暂无执行记录，点击「立即运行」即可测试任务。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                else -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    runs.forEach { run -> RunHistoryRow(run = run, onResumeCheckpoint = onResumeCheckpoint) }
                }
            }
        }
    }
}

@Composable
private fun RunHistoryRow(
    run: WorkflowRunRecord,
    onResumeCheckpoint: (String, Boolean, String?) -> Unit,
) {
    var approvalNote by remember(run.runId) { mutableStateOf("") }
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TaskStatusPill(run.status)
                Text(formatTaskTimestamp(run.startedAtMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val meta = buildList {
                add("耗时 ${formatTaskDuration(run.durationMs)}")
                add("${run.stepsExecuted} 步")
                if (run.llmTokensUsed > 0L) add("${run.llmTokensUsed} tokens")
            }.joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            run.outputSummary?.takeIf { it.isNotBlank() }?.let { summary ->
                Text(summary, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            run.error?.takeIf { it.isNotBlank() }?.let { err ->
                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(8.dp))
                }
            }
            if (run.awaitingApproval) {
                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = run.pendingApprovalReason?.takeIf { it.isNotBlank() } ?: "此步骤需要人工审批确认",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        OutlinedTextField(approvalNote, { approvalNote = it }, label = { Text("审批备注（可选）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onResumeCheckpoint(run.runId, true, approvalNote.takeIf { it.isNotBlank() }) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                                Text("批准继续")
                            }
                            OutlinedButton(onClick = { onResumeCheckpoint(run.runId, false, approvalNote.takeIf { it.isNotBlank() }) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                                Text("拒绝")
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScheduleEditorSheet(
    editing: WorkflowSummary?,
    availableBots: List<BotSummary>,
    schedulePreview: List<SchedulePreviewItem>,
    previewError: String?,
    onPreview: (String, String?) -> Unit,
    onDismiss: () -> Unit,
    onSave: (name: String, prompt: String, botId: String?, cron: String, timezone: String) -> Unit,
) {
    val parsedInitial = remember(editing) { parseCronToPreset(editing?.scheduleExpression.orEmpty()) }
    var name by remember(editing) { mutableStateOf(editing?.name.orEmpty()) }
    var prompt by remember(editing) { mutableStateOf(editing?.description.orEmpty()) }
    var selectedBotId by remember(editing) { mutableStateOf(editing?.ownerBotId) }
    var preset by remember(editing) { mutableStateOf(parsedInitial.preset) }
    var hour by remember(editing) { mutableIntStateOf(parsedInitial.hour) }
    var minute by remember(editing) { mutableIntStateOf(parsedInitial.minute) }
    var dayOfWeek by remember(editing) { mutableIntStateOf(parsedInitial.dayOfWeek) }
    var dayOfMonth by remember(editing) { mutableIntStateOf(parsedInitial.dayOfMonth) }
    var customCron by remember(editing) { mutableStateOf(editing?.scheduleExpression.orEmpty().ifBlank { "30 8 * * *" }) }
    var timezone by remember(editing) { mutableStateOf(editing?.timezone?.takeIf { it.isNotBlank() } ?: TimeZone.getDefault().id) }

    val effectiveCron = when (preset) {
        SchedulePreset.DAILY -> "$minute $hour * * *"
        SchedulePreset.WEEKLY -> "$minute $hour * * $dayOfWeek"
        SchedulePreset.MONTHLY -> "$minute $hour $dayOfMonth * *"
        SchedulePreset.HOURLY -> "$minute * * * *"
        SchedulePreset.CUSTOM -> customCron.trim()
    }

    LaunchedEffect(effectiveCron, timezone) {
        delay(280L)
        onPreview(effectiveCron, timezone.takeIf { it.isNotBlank() })
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(if (editing == null) "新建定时任务" else "编辑定时任务", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(name, { name = it }, label = { Text("任务名称") }, placeholder = { Text("例如：每日早报摘要") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(prompt, { prompt = it }, label = { Text("任务说明 / 提示词") }, placeholder = { Text("描述希望机器人按计划执行的具体内容") }, minLines = 3, maxLines = 5, modifier = Modifier.fillMaxWidth())

            if (editing == null && availableBots.isNotEmpty()) {
                Text("目标机器人", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = selectedBotId == null, onClick = { selectedBotId = null }, label = { Text("默认助手") })
                    availableBots.forEach { bot ->
                        val idStr = bot.botId.toString()
                        FilterChip(
                            selected = selectedBotId == idStr,
                            onClick = { selectedBotId = idStr },
                            label = { Text(bot.displayName.ifBlank { "@${bot.username}" }) },
                            leadingIcon = { Icon(Icons.Rounded.Star, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        )
                    }
                }
            }

            Text("执行频率", style = MaterialTheme.typography.labelLarge)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SchedulePreset.entries.forEach { item ->
                    FilterChip(selected = preset == item, onClick = { preset = item }, label = { Text(item.label) })
                }
            }

            when (preset) {
                SchedulePreset.WEEKLY -> {
                    val weekdays = listOf(1 to "周一", 2 to "周二", 3 to "周三", 4 to "周四", 5 to "周五", 6 to "周六", 0 to "周日")
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        weekdays.forEach { (dow, label) ->
                            FilterChip(selected = dayOfWeek == dow, onClick = { dayOfWeek = dow }, label = { Text(label) })
                        }
                    }
                    TimeStepperRow(hour, minute, showHour = true, onHourChange = { hour = it }, onMinuteChange = { minute = it })
                }
                SchedulePreset.MONTHLY -> {
                    NumberStepperCard(
                        label = "每月日期",
                        valueText = "${dayOfMonth} 日",
                        onMinus = { dayOfMonth = if (dayOfMonth <= 1) 31 else dayOfMonth - 1 },
                        onPlus = { dayOfMonth = if (dayOfMonth >= 31) 1 else dayOfMonth + 1 },
                    )
                    TimeStepperRow(hour, minute, showHour = true, onHourChange = { hour = it }, onMinuteChange = { minute = it })
                }
                SchedulePreset.DAILY -> TimeStepperRow(hour, minute, showHour = true, onHourChange = { hour = it }, onMinuteChange = { minute = it })
                SchedulePreset.HOURLY -> TimeStepperRow(hour, minute, showHour = false, onHourChange = { hour = it }, onMinuteChange = { minute = it })
                SchedulePreset.CUSTOM -> OutlinedTextField(
                    value = customCron,
                    onValueChange = { customCron = it },
                    label = { Text("5 段 Cron 表达式（分 时 日 月 周）") },
                    placeholder = { Text("30 8 * * 1-5") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            OutlinedTextField(timezone, { timezone = it }, label = { Text("时区 (IANA)") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (previewError != null) Icons.Rounded.Warning else Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = if (previewError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("计划预览 · ${formatCronHumanSummary(effectiveCron)} ($effectiveCron)", style = MaterialTheme.typography.labelLarge)
                    }
                    when {
                        previewError != null -> Text(previewError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        schedulePreview.isEmpty() -> Text("正在校验下次触发时间…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else -> schedulePreview.take(4).forEachIndexed { idx, item ->
                            val label = item.formatted.ifBlank { formatTaskTimestamp(item.timestampMs) }
                            Text("${idx + 1}. $label", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            Button(
                onClick = { onSave(name.trim(), prompt.trim(), selectedBotId, effectiveCron, timezone.trim()) },
                enabled = name.isNotBlank() && effectiveCron.isNotBlank() && previewError == null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(if (editing == null) "保存并启用" else "保存修改")
            }
        }
    }
}

@Composable
private fun TimeStepperRow(
    hour: Int,
    minute: Int,
    showHour: Boolean,
    onHourChange: (Int) -> Unit,
    onMinuteChange: (Int) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        if (showHour) {
            NumberStepperCard(
                label = "小时",
                valueText = "%02d".format(hour),
                onMinus = { onHourChange((hour + 23) % 24) },
                onPlus = { onHourChange((hour + 1) % 24) },
                modifier = Modifier.weight(1f),
            )
        }
        NumberStepperCard(
            label = "分钟",
            valueText = "%02d".format(minute),
            onMinus = { onMinuteChange((minute + 55) % 60) },
            onPlus = { onMinuteChange((minute + 5) % 60) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun NumberStepperCard(
    label: String,
    valueText: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onMinus, modifier = Modifier.heightIn(min = 48.dp)) { Text("−") }
                Text(valueText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onPlus, modifier = Modifier.heightIn(min = 48.dp)) { Text("+") }
            }
        }
    }
}

private fun parseCronToPreset(expr: String): ParsedSchedule {
    val parts = expr.trim().split(Regex("\\s+"))
    if (parts.size != 5) return ParsedSchedule(SchedulePreset.DAILY)
    val min = parts[0].toIntOrNull()
    val hr = parts[1].toIntOrNull()
    val dom = parts[2]
    val mon = parts[3]
    val dow = parts[4]
    return when {
        min != null && parts[1] == "*" && dom == "*" && mon == "*" && dow == "*" ->
            ParsedSchedule(SchedulePreset.HOURLY, hour = 8, minute = min.coerceIn(0, 59))
        min != null && hr != null && dom == "*" && mon == "*" && dow == "*" ->
            ParsedSchedule(SchedulePreset.DAILY, hour = hr.coerceIn(0, 23), minute = min.coerceIn(0, 59))
        min != null && hr != null && dom == "*" && mon == "*" && dow.toIntOrNull() in 0..7 ->
            ParsedSchedule(SchedulePreset.WEEKLY, hour = hr.coerceIn(0, 23), minute = min.coerceIn(0, 59), dayOfWeek = dow.toInt() % 7)
        min != null && hr != null && dom.toIntOrNull() in 1..31 && mon == "*" && dow == "*" ->
            ParsedSchedule(SchedulePreset.MONTHLY, hour = hr.coerceIn(0, 23), minute = min.coerceIn(0, 59), dayOfMonth = dom.toInt())
        else -> ParsedSchedule(SchedulePreset.CUSTOM)
    }
}

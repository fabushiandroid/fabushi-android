package com.ombhrum.fabushi.ui.tasks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ombhrum.fabushi.model.BotSummary
import com.ombhrum.fabushi.model.CronJobSummary
import com.ombhrum.fabushi.model.WorkflowSummary
import com.ombhrum.fabushi.viewmodel.TasksViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class PendingCheckpointBannerItem(
    val runId: String,
    val workflowId: String,
    val workflowName: String,
    val reason: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(
    viewModel: TasksViewModel,
    isAuthenticated: Boolean = true,
    onRequestAuth: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    onShowMessage: (String) -> Unit = {},
) {
    val state by viewModel.uiState.collectAsState()
    var showEditorSheet by remember { mutableStateOf(false) }
    var editingWorkflow by remember { mutableStateOf<WorkflowSummary?>(null) }
    var deletingWorkflow by remember { mutableStateOf<WorkflowSummary?>(null) }
    var deletingCron by remember { mutableStateOf<CronJobSummary?>(null) }

    LaunchedEffect(isAuthenticated) {
        if (isAuthenticated) {
            viewModel.refresh(isAuthenticated = true)
        } else {
            viewModel.clearForGuest()
        }
    }
    LaunchedEffect(state.statusMessage, state.errorMessage, isAuthenticated) {
        if (!isAuthenticated) {
            if (state.statusMessage != null || state.errorMessage != null) {
                viewModel.clearNotices()
            }
            return@LaunchedEffect
        }
        state.statusMessage?.let { onShowMessage(it); viewModel.clearNotices() }
        state.errorMessage?.let { onShowMessage(it); viewModel.clearNotices() }
    }

    val pendingCheckpoints = remember(state.workflows, state.selectedRuns) {
        val fromRuns = state.selectedRuns.filter { it.awaitingApproval }.map { run ->
            val wfName = state.workflows.firstOrNull { it.workflowId == run.workflowId }?.name ?: "定时工作流"
            PendingCheckpointBannerItem(
                runId = run.runId,
                workflowId = run.workflowId,
                workflowName = wfName,
                reason = run.pendingApprovalReason?.takeIf { it.isNotBlank() } ?: "执行已到达人工检查点，请确认是否继续",
            )
        }
        val knownRunIds = fromRuns.map { it.runId }.toSet()
        val fromWorkflows = state.workflows.mapNotNull { wf ->
            val runId = wf.lastRunId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            if (runId in knownRunIds || !isAwaitingStatus(wf.lastRunStatus)) return@mapNotNull null
            PendingCheckpointBannerItem(
                runId = runId,
                workflowId = wf.workflowId,
                workflowName = wf.name,
                reason = "任务已暂停，等待人工审批后继续执行",
            )
        }
        fromRuns + fromWorkflows
    }

    val openNewEditor = {
        if (!isAuthenticated) {
            onRequestAuth()
        } else {
            editingWorkflow = null
            viewModel.clearPreview()
            showEditorSheet = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                        }
                    }
                },
                title = {
                    Column {
                        Text("定时任务", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        val total = if (isAuthenticated) state.workflows.size + state.cronJobs.size else 0
                        if (total > 0) {
                            Text(
                                text = "共 $total 项自动化计划",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    if (isAuthenticated) {
                        IconButton(onClick = { viewModel.refresh(isAuthenticated = true) }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
                        }
                        IconButton(onClick = openNewEditor) {
                            Icon(Icons.Rounded.Add, contentDescription = "新建定时任务")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when {
                !isAuthenticated ->
                    GuestTasksPlaceholder(onSignInClick = onRequestAuth)
                state.isLoading && state.workflows.isEmpty() && state.cronJobs.isEmpty() ->
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                state.workflows.isEmpty() && state.cronJobs.isEmpty() ->
                    EmptyTasksPlaceholder(onCreateClick = openNewEditor)
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (state.isLoading) {
                        item(key = "loading") { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
                    }
                    if (pendingCheckpoints.isNotEmpty()) {
                        item(key = "cp_hdr") { TaskSectionLabel("待审批检查点 (${pendingCheckpoints.size})") }
                        items(pendingCheckpoints, key = { "cp_${it.runId}" }) { item ->
                            PendingCheckpointCard(
                                item = item,
                                onApprove = { viewModel.resumeCheckpoint(item.runId, approved = true) },
                                onReject = { viewModel.resumeCheckpoint(item.runId, approved = false) },
                                onOpenDetails = { viewModel.openRuns(item.workflowId) },
                            )
                        }
                    }
                    if (state.workflows.isNotEmpty()) {
                        item(key = "wf_hdr") { TaskSectionLabel("定时工作流") }
                        items(state.workflows, key = { "wf_${it.workflowId}" }) { wf ->
                            WorkflowCard(
                                workflow = wf,
                                botLabel = resolveBotLabel(wf.ownerBotId, state.availableBots),
                                isRunning = wf.workflowId in state.runningWorkflowIds,
                                onToggleEnabled = { viewModel.toggleWorkflowEnabled(wf.workflowId, it) },
                                onRunNow = { viewModel.runNow(wf.workflowId) },
                                onClick = { viewModel.openRuns(wf.workflowId) },
                            )
                        }
                    }
                    if (state.cronJobs.isNotEmpty()) {
                        item(key = "cron_hdr") { TaskSectionLabel("机器人 Cron 计划") }
                        items(state.cronJobs, key = { "cron_${it.jobId}" }) { job ->
                            CronJobCard(
                                job = job,
                                botLabel = resolveBotLabel(job.botId?.toString(), state.availableBots),
                                onRunNow = { viewModel.runCronJob(job.jobId, job.botId) },
                                onDelete = { deletingCron = job },
                            )
                        }
                    }
                    item(key = "tail") { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }

    state.selectedWorkflow?.let { selected ->
        WorkflowDetailSheet(
            workflow = selected,
            botLabel = resolveBotLabel(selected.ownerBotId, state.availableBots),
            runs = state.selectedRuns,
            loadingRuns = state.loadingRuns,
            isRunning = selected.workflowId in state.runningWorkflowIds,
            onDismiss = { viewModel.closeRuns() },
            onRunNow = { viewModel.runNow(selected.workflowId) },
            onEdit = {
                editingWorkflow = selected
                viewModel.closeRuns()
                viewModel.clearPreview()
                showEditorSheet = true
            },
            onDelete = { deletingWorkflow = selected },
            onResumeCheckpoint = { runId, approved, note -> viewModel.resumeCheckpoint(runId, approved, note) },
        )
    }

    if (showEditorSheet) {
        ScheduleEditorSheet(
            editing = editingWorkflow,
            availableBots = state.availableBots,
            schedulePreview = state.schedulePreview,
            previewError = state.previewError,
            onPreview = { expr, tz -> viewModel.previewSchedule(expr, tz, count = 4) },
            onDismiss = {
                showEditorSheet = false
                editingWorkflow = null
                viewModel.clearPreview()
            },
            onSave = { name, prompt, botId, cron, tz ->
                val target = editingWorkflow
                if (target == null) {
                    viewModel.createWorkflow(
                        name = name,
                        description = prompt,
                        ownerBotId = botId,
                        scheduleExpression = cron,
                        timezone = tz,
                        onCreated = { showEditorSheet = false; viewModel.clearPreview() },
                    )
                } else {
                    viewModel.updateWorkflow(
                        workflowId = target.workflowId,
                        name = name,
                        description = prompt,
                        scheduleExpression = cron,
                        timezone = tz,
                        onUpdated = { showEditorSheet = false; editingWorkflow = null; viewModel.clearPreview() },
                    )
                }
            },
        )
    }

    deletingWorkflow?.let { wf ->
        AlertDialog(
            onDismissRequest = { deletingWorkflow = null },
            title = { Text("删除定时任务") },
            text = { Text("确认永久删除「${wf.name}」吗？相关定时触发将立即停止。") },
            confirmButton = {
                TextButton(onClick = { viewModel.deleteWorkflow(wf.workflowId); deletingWorkflow = null }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deletingWorkflow = null }) { Text("取消") } },
        )
    }

    deletingCron?.let { job ->
        AlertDialog(
            onDismissRequest = { deletingCron = null },
            title = { Text("删除 Cron 计划") },
            text = { Text("确认删除「${job.name}」吗？") },
            confirmButton = {
                TextButton(onClick = { viewModel.deleteCronJob(job.jobId, job.botId); deletingCron = null }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deletingCron = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun TaskSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, top = 4.dp, bottom = 2.dp),
    )
}

@Composable
private fun GuestTasksPlaceholder(onSignInClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.DateRange,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "登录后管理定时任务",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "当前为访客模式。登录 Fabushi 账号后即可创建云端机器人定时工作流、Cron 计划与审批检查点。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onSignInClick,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("立即登录 / 注册")
                }
            }
        }
    }
}

@Composable
private fun EmptyTasksPlaceholder(onCreateClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.DateRange,
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
        )
        Spacer(Modifier.height(14.dp))
        Text("暂无定时任务", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            text = "安排云端机器人按天、按周或自定义 Cron 自动整理汇报与巡检提醒。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onCreateClick, modifier = Modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp)) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("新建定时任务")
        }
    }
}

@Composable
private fun PendingCheckpointCard(
    item: PendingCheckpointBannerItem,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onOpenDetails: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.85f),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenDetails),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "人工审批 · ${item.workflowName}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = item.reason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.9f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onApprove, modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(10.dp)) {
                    Text("批准继续")
                }
                OutlinedButton(onClick = onReject, modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(10.dp)) {
                    Text("拒绝")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkflowCard(
    workflow: WorkflowSummary,
    botLabel: String,
    isRunning: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onRunNow: () -> Unit,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(workflow.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (workflow.description.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(workflow.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Switch(checked = workflow.enabled, onCheckedChange = onToggleEnabled)
            }
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TaskInfoPill(formatCronHumanSummary(workflow.scheduleExpression), MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                TaskInfoPill(botLabel, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                workflow.lastRunStatus?.takeIf { it.isNotBlank() }?.let { TaskStatusPill(it) }
            }
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                val nextText = when {
                    !workflow.enabled -> "已暂停"
                    !workflow.nextRunFormatted.isNullOrBlank() -> "下次: ${workflow.nextRunFormatted}"
                    workflow.nextRunAtMs != null -> "下次: ${formatTaskTimestamp(workflow.nextRunAtMs)}"
                    else -> "等待触发"
                }
                Text(nextText, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = onRunNow,
                    enabled = !isRunning,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    if (isRunning) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (isRunning) "运行中" else "立即运行")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CronJobCard(
    job: CronJobSummary,
    botLabel: String,
    onRunNow: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(job.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (job.prompt.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(job.prompt, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.Delete, contentDescription = "删除 Cron", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TaskInfoPill(formatCronHumanSummary(job.schedule), MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                TaskInfoPill(botLabel, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                job.lastStatus?.takeIf { it.isNotBlank() }?.let { TaskStatusPill(it) }
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                val nextLabel = when {
                    !job.enabled -> "已停用"
                    job.nextRunMs != null -> "下次: ${formatTaskTimestamp(job.nextRunMs)}"
                    else -> "已计划"
                }
                Text(nextLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FilledTonalButton(
                    onClick = onRunNow,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("立即运行")
                }
            }
        }
    }
}

@Composable
internal fun TaskInfoPill(text: String, containerColor: Color, contentColor: Color) {
    Surface(shape = RoundedCornerShape(8.dp), color = containerColor) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun TaskStatusPill(status: String) {
    val norm = status.lowercase(Locale.ROOT)
    val (label, bg, fg) = when {
        norm in setOf("succeeded", "success", "completed", "ok") ->
            Triple("成功", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
        isAwaitingStatus(norm) ->
            Triple("等待审批", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
        norm in setOf("failed", "error", "rejected", "cancelled") ->
            Triple("失败", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        norm in setOf("running", "in_progress", "queued") ->
            Triple("运行中", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
        else ->
            Triple(status, MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
    }
    TaskInfoPill(text = label, containerColor = bg, contentColor = fg)
}

internal fun formatCronHumanSummary(expr: String): String {
    val trimmed = expr.trim()
    if (trimmed.isBlank()) return "手动触发"
    val parts = trimmed.split(Regex("\\s+"))
    if (parts.size != 5) return trimmed
    val min = parts[0].toIntOrNull()
    val hr = parts[1].toIntOrNull()
    val dom = parts[2]
    val mon = parts[3]
    val dow = parts[4]
    val timeStr = if (min != null && hr != null) "%02d:%02d".format(hr, min) else null
    return when {
        min != null && parts[1] == "*" && dom == "*" && mon == "*" && dow == "*" -> "每小时 :%02d".format(min)
        timeStr != null && dom == "*" && mon == "*" && dow == "*" -> "每天 $timeStr"
        timeStr != null && dom == "*" && mon == "*" && dow.toIntOrNull() in 0..7 -> {
            val dayName = when (dow.toInt() % 7) {
                1 -> "周一"; 2 -> "周二"; 3 -> "周三"; 4 -> "周四"; 5 -> "周五"; 6 -> "周六"; else -> "周日"
            }
            "每$dayName $timeStr"
        }
        timeStr != null && dom.toIntOrNull() in 1..31 && mon == "*" && dow == "*" -> "每月 ${dom} 日 $timeStr"
        else -> trimmed
    }
}

internal fun isAwaitingStatus(status: String?): Boolean {
    val norm = status?.lowercase(Locale.ROOT) ?: return false
    return norm in setOf("awaiting_approval", "paused_checkpoint", "waiting_human")
}

internal fun resolveBotLabel(botIdRaw: String?, bots: List<BotSummary>): String {
    if (botIdRaw.isNullOrBlank()) return "默认助手"
    val bot = bots.firstOrNull {
        it.botId.toString() == botIdRaw || it.username.equals(botIdRaw, ignoreCase = true)
    }
    return bot?.displayName?.ifBlank { "@${bot.username}" } ?: "@$botIdRaw"
}

internal fun formatTaskTimestamp(ms: Long?): String {
    if (ms == null || ms <= 0L) return "—"
    return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
}

internal fun formatTaskDuration(ms: Long): String = when {
    ms <= 0L -> "<1s"
    ms < 1000L -> "${ms}ms"
    ms < 60_000L -> "%.1fs".format(ms / 1000.0)
    else -> "${ms / 60_000L}m ${(ms % 60_000L) / 1000L}s"
}

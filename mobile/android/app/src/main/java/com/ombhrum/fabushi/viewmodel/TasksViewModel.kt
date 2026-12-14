package com.ombhrum.fabushi.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ombhrum.fabushi.core.*
import com.ombhrum.fabushi.model.BotSummary
import com.ombhrum.fabushi.model.CronJobSummary
import com.ombhrum.fabushi.model.SchedulePreviewItem
import com.ombhrum.fabushi.model.WorkflowRunRecord
import com.ombhrum.fabushi.model.WorkflowSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TasksUiState(
    val workflows: List<WorkflowSummary> = emptyList(),
    val cronJobs: List<CronJobSummary> = emptyList(),
    val availableBots: List<BotSummary> = emptyList(),
    val isLoading: Boolean = false,
    val runningWorkflowIds: Set<String> = emptySet(),
    val selectedWorkflowId: String? = null,
    val selectedRuns: List<WorkflowRunRecord> = emptyList(),
    val loadingRuns: Boolean = false,
    val schedulePreview: List<SchedulePreviewItem> = emptyList(),
    val previewError: String? = null,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
) {
    val selectedWorkflow: WorkflowSummary?
        get() = selectedWorkflowId?.let { id -> workflows.firstOrNull { it.workflowId == id } }
}

/**
 * Mobile-first Scheduled Tasks & Workflows ViewModel backed 100% by Desktop's unified
 * `/api/v1/fabushi/workflows*`, `/api/v1/fabushi/cron*`, and `/api/v1/fabushi/schedules/preview`.
 */
class TasksViewModel(
    private val client: KernelClient,
    scopeOverride: CoroutineScope? = null,
) : ViewModel() {
    private val scope: CoroutineScope = scopeOverride ?: viewModelScope

    private val _uiState = MutableStateFlow(TasksUiState())
    val uiState: StateFlow<TasksUiState> = _uiState.asStateFlow()

    fun refresh(isAuthenticated: Boolean = true) {
        if (!isAuthenticated) {
            clearForGuest()
            return
        }
        scope.launch {
            val auth = client.authStatus().getOrNull()
            if (auth != null && !auth.authenticated) {
                clearForGuest()
                return@launch
            }
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val wfRes = client.listWorkflows()
            val cronRes = client.listCron()
            val bots = client.listBots().getOrNull()
            _uiState.update { st ->
                st.copy(
                    isLoading = false,
                    workflows = wfRes.getOrNull() ?: st.workflows,
                    cronJobs = cronRes.getOrNull() ?: st.cronJobs,
                    availableBots = bots ?: st.availableBots,
                    errorMessage = wfRes.exceptionOrNull()?.message,
                )
            }
        }
    }

    fun clearForGuest() {
        _uiState.value = TasksUiState()
    }

    fun toggleWorkflowEnabled(workflowId: String, enabled: Boolean) {
        scope.launch {
            val res = if (enabled) client.resumeWorkflow(workflowId) else client.pauseWorkflow(workflowId)
            res.onSuccess { updated ->
                _uiState.update { st ->
                    st.copy(
                        workflows = st.workflows.map { if (it.workflowId == workflowId) updated else it },
                        statusMessage = if (enabled) "定时任务已启用" else "定时任务已暂停",
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "状态切换失败") }
            }
        }
    }

    fun runNow(workflowId: String, dryRun: Boolean = false) {
        scope.launch {
            _uiState.update { it.copy(runningWorkflowIds = it.runningWorkflowIds + workflowId, errorMessage = null) }
            client.runWorkflow(workflowId, dryRun).onSuccess { report ->
                _uiState.update { st ->
                    val updatedRuns = if (st.selectedWorkflowId == workflowId) {
                        listOf(report) + st.selectedRuns.filterNot { it.runId == report.runId }
                    } else {
                        st.selectedRuns
                    }
                    st.copy(
                        runningWorkflowIds = st.runningWorkflowIds - workflowId,
                        selectedRuns = updatedRuns,
                        statusMessage = if (report.awaitingApproval) {
                            "任务等待人工审批确认"
                        } else {
                            "执行完成 (${report.status})"
                        },
                    )
                }
                refresh()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        runningWorkflowIds = it.runningWorkflowIds - workflowId,
                        errorMessage = err.message ?: "执行失败",
                    )
                }
            }
        }
    }

    fun openRuns(workflowId: String) {
        _uiState.update { it.copy(selectedWorkflowId = workflowId, loadingRuns = true, selectedRuns = emptyList()) }
        scope.launch {
            client.listWorkflowRuns(workflowId, limit = 20).onSuccess { runs ->
                if (_uiState.value.selectedWorkflowId == workflowId) {
                    _uiState.update { it.copy(loadingRuns = false, selectedRuns = runs) }
                }
            }.onFailure { err ->
                _uiState.update { it.copy(loadingRuns = false, errorMessage = err.message) }
            }
        }
    }

    fun closeRuns() {
        _uiState.update { it.copy(selectedWorkflowId = null, selectedRuns = emptyList(), loadingRuns = false) }
    }

    fun resumeCheckpoint(runId: String, approved: Boolean, note: String? = null) {
        scope.launch {
            client.resumeWorkflowRun(runId, approved, note).onSuccess { updated ->
                _uiState.update { st ->
                    st.copy(
                        selectedRuns = st.selectedRuns.map { if (it.runId == runId) updated else it },
                        statusMessage = if (approved) "已批准继续执行" else "已拒绝该检查点",
                    )
                }
                refresh()
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "审批恢复失败") }
            }
        }
    }

    fun previewSchedule(expression: String, timezone: String? = null, count: Int = 5) {
        val expr = expression.trim()
        if (expr.isBlank()) {
            _uiState.update { it.copy(schedulePreview = emptyList(), previewError = null) }
            return
        }
        scope.launch {
            client.previewSchedule(expr, timezone, count).onSuccess { runs ->
                _uiState.update { it.copy(schedulePreview = runs, previewError = null) }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(schedulePreview = emptyList(), previewError = err.message ?: "无效的定时表达式")
                }
            }
        }
    }

    fun clearPreview() {
        _uiState.update { it.copy(schedulePreview = emptyList(), previewError = null) }
    }

    fun createWorkflow(
        name: String,
        description: String,
        ownerBotId: String? = null,
        scheduleExpression: String,
        timezone: String? = null,
        misfirePolicy: String = "run_once_on_wake",
        onCreated: () -> Unit = {},
    ) {
        if (name.isBlank()) {
            _uiState.update { it.copy(errorMessage = "请输入任务名称") }
            return
        }
        scope.launch {
            client.createWorkflow(
                name = name.trim(),
                description = description.trim(),
                ownerBotId = ownerBotId,
                scheduleExpression = scheduleExpression.trim(),
                timezone = timezone?.trim()?.takeIf { it.isNotBlank() },
                misfirePolicy = misfirePolicy,
            ).onSuccess { created ->
                _uiState.update { st ->
                    st.copy(
                        workflows = listOf(created) + st.workflows,
                        statusMessage = "定时任务「${created.name}」已创建",
                        errorMessage = null,
                    )
                }
                onCreated()
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "创建任务失败") }
            }
        }
    }

    fun updateWorkflow(
        workflowId: String,
        name: String? = null,
        description: String? = null,
        scheduleExpression: String? = null,
        timezone: String? = null,
        enabled: Boolean? = null,
        onUpdated: () -> Unit = {},
    ) {
        scope.launch {
            client.updateWorkflow(workflowId, name, description, scheduleExpression, timezone, enabled)
                .onSuccess { updated ->
                    _uiState.update { st ->
                        st.copy(
                            workflows = st.workflows.map { if (it.workflowId == workflowId) updated else it },
                            statusMessage = "定时任务已更新",
                        )
                    }
                    onUpdated()
                }.onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "更新失败") }
                }
        }
    }

    fun deleteWorkflow(workflowId: String) {
        scope.launch {
            client.deleteWorkflow(workflowId).onSuccess {
                _uiState.update { st ->
                    st.copy(
                        workflows = st.workflows.filterNot { it.workflowId == workflowId },
                        selectedWorkflowId = if (st.selectedWorkflowId == workflowId) null else st.selectedWorkflowId,
                        statusMessage = "定时任务已删除",
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "删除失败") }
            }
        }
    }

    fun saveCronJob(
        name: String,
        schedule: String,
        prompt: String,
        jobId: String? = null,
        botId: Long? = null,
        chatId: Long? = null,
    ) {
        scope.launch {
            client.saveCron(name.trim(), schedule.trim(), prompt.trim(), jobId, botId, chatId)
                .onSuccess {
                    refresh()
                    _uiState.update { it.copy(statusMessage = "Cron 任务已保存") }
                }.onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "保存 Cron 失败") }
                }
        }
    }

    fun deleteCronJob(jobId: String, botId: Long? = null) {
        scope.launch {
            client.deleteCron(jobId, botId).onSuccess {
                _uiState.update { st ->
                    st.copy(
                        cronJobs = st.cronJobs.filterNot { it.jobId == jobId },
                        statusMessage = "Cron 任务已删除",
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    fun runCronJob(jobId: String, botId: Long? = null) {
        scope.launch {
            client.runCron(jobId, botId).onSuccess {
                _uiState.update { it.copy(statusMessage = "已触发 Cron 执行") }
                refresh()
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    fun clearNotices() {
        _uiState.update { it.copy(errorMessage = null, statusMessage = null) }
    }
}

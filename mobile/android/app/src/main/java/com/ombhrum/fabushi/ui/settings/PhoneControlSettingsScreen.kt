package com.ombhrum.fabushi.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ombhrum.fabushi.model.PhoneRunPolicy
import com.ombhrum.fabushi.model.SettingsSection
import com.ombhrum.fabushi.phonecontrol.PhoneControlStatusHelper
import com.ombhrum.fabushi.viewmodel.AppViewModel
import com.ombhrum.fabushi.viewmodel.SettingsViewModel
import kotlinx.coroutines.launch

@Composable
internal fun PhoneControlSettingsScreen(
    appViewModel: AppViewModel,
    settingsViewModel: SettingsViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val authState by appViewModel.uiState.collectAsState()
    val settingsState by settingsViewModel.uiState.collectAsState()
    val phoneControl = appViewModel.phoneControl

    val phoneEnabled by phoneControl.enabled.collectAsState()
    val runPolicy by phoneControl.runPolicy.collectAsState()
    val localNode by phoneControl.localNode.collectAsState()
    val pendingApprovals by phoneControl.pendingApprovals.collectAsState()
    val activeExecution by phoneControl.activeExecutionLabel.collectAsState()
    val driverStatus by phoneControl.driverStatus.collectAsState()
    val lastError by phoneControl.lastError.collectAsState()

    var liveStatus by remember { mutableStateOf(PhoneControlStatusHelper.query(context)) }
    var registering by remember { mutableStateOf(false) }

    val refreshAll = {
        liveStatus = PhoneControlStatusHelper.query(context)
        phoneControl.refreshDriverStatus()
        settingsViewModel.refreshSection(SettingsSection.PHONE_CONTROL)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                liveStatus = PhoneControlStatusHelper.query(context)
                phoneControl.refreshDriverStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val accessibilityEnabled = liveStatus.accessibilityEnabled || driverStatus.accessibilityEnabled
    val serviceConnected = liveStatus.serviceConnected || driverStatus.serviceConnected
    val isReady = accessibilityEnabled && serviceConnected

    val activeNode = localNode ?: settingsState.computerNodes.firstOrNull { it.isCurrentDevice }

    SettingsSubPageScaffold(
        title = "本机手机控制",
        onBack = onBack,
        actions = {
            IconButton(onClick = refreshAll) {
                Icon(Icons.Rounded.Refresh, contentDescription = "刷新状态")
            }
        },
    ) {
        if (settingsState.isLoading || registering) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        // 1. Main Kill-Switch
        SettingsGroupCard(
            title = "设备节点开关",
            footer = "开启后本机将注册为受控 LocalDevice 节点，统一供你的云端 Fabushi 机器人按安全策略调用。",
        ) {
            SettingsToggleRow(
                icon = Icons.Rounded.Phone,
                iconTint = Color(0xFF0A84FF),
                title = "启用本机手机控制",
                subtitle = if (phoneEnabled) "已接入实时控制通道" else "已关闭，拒绝所有控制指令",
                checked = phoneEnabled,
                onCheckedChange = { enabled ->
                    settingsViewModel.updatePhoneControlEnabled(enabled)
                    if (enabled) {
                        scope.launch {
                            registering = true
                            val snap = PhoneControlStatusHelper.query(context)
                            phoneControl.registerDevice(
                                displayName = snap.deviceModel.ifBlank { "Android Phone" },
                                osName = snap.osVersion,
                                resolution = snap.resolutionLabel,
                                deviceId = authState.deviceId.takeIf { it.isNotBlank() },
                            )
                            registering = false
                        }
                    }
                },
            )
        }

        // 2. Live Accessibility Service Status Card
        SettingsGroupCard(
            title = "Android 无障碍服务权限",
            footer = "采用零危险权限无障碍模式：无需 Root/ADB，自动脱敏密码输入框，并对付款/删除等不可逆操作内置防误触保护。",
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (isReady) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = if (isReady) Color(0xFF34C759) else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = when {
                                isReady -> "无障碍服务已连接"
                                accessibilityEnabled -> "已授权，等待系统绑定"
                                else -> "无障碍服务未开启"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isReady) Color(0xFF34C759).copy(alpha = 0.14f) else MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Text(
                            text = if (isReady) "就绪" else "需设置",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isReady) Color(0xFF1F7A38) else MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }

                Text(
                    text = "系统：${liveStatus.osVersion} (API ${liveStatus.androidApiLevel}) · 分辨率 ${liveStatus.resolutionLabel}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Button(
                    onClick = {
                        runCatching {
                            context.startActivity(PhoneControlStatusHelper.openAccessibilitySettingsIntent(context))
                        }.onFailure {
                            appViewModel.showToast("无法打开系统无障碍设置：${it.message}")
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (isReady) "管理系统无障碍设置" else "前往开启无障碍服务")
                }
            }
        }

        // 3. Pending Approvals & Active Execution
        if (pendingApprovals.isNotEmpty() || !activeExecution.isNullOrBlank()) {
            SettingsGroupCard(title = "待审批指令 (${pendingApprovals.size})") {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    activeExecution?.let { running ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "正在执行：$running",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }
                    pendingApprovals.forEach { cmd ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "${cmd.callerLabel} 请求操作本机",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                                Text(
                                    text = cmd.summary.ifBlank { cmd.operationJson.optString("op", "phone_op") },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { phoneControl.approveCommand(cmd.commandId) },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                        shape = RoundedCornerShape(10.dp),
                                    ) { Text("允许一次") }
                                    OutlinedButton(
                                        onClick = { phoneControl.denyCommand(cmd.commandId) },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                        shape = RoundedCornerShape(10.dp),
                                    ) { Text("拒绝") }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Run Policy Selector
        SettingsGroupCard(title = "执行安全策略") {
            val policies = listOf(
                Triple(PhoneRunPolicy.ASK_EVERY_TIME, "每次询问", "所有操作均弹出确认横幅，点击批准后执行（推荐）"),
                Triple(PhoneRunPolicy.ALLOW_READ_ONLY, "允许只读", "自动允许截屏与读取界面树，点击与输入仍需确认"),
                Triple(PhoneRunPolicy.ALWAYS_ALLOW_AUTHORIZED, "授权自动", "允许已授权机器人自动执行非高危操作"),
                Triple(PhoneRunPolicy.DISABLED, "禁用", "拒绝全部远程手机控制指令"),
            )
            policies.forEachIndexed { idx, (policy, title, subtitle) ->
                if (idx > 0) SettingsDivider()
                SettingsRadioRow(
                    label = title,
                    subtitle = subtitle,
                    selected = runPolicy == policy,
                    onClick = { settingsViewModel.updatePhoneControlPolicy(policy) },
                )
            }
        }

        // 5. Registered Node Info
        SettingsGroupCard(title = "已注册节点信息") {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (activeNode != null) {
                    Text(activeNode.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "节点 ID：${activeNode.nodeId} · ${if (activeNode.online) "在线" else "离线"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "系统：${activeNode.osName.ifBlank { liveStatus.osVersion }} · 待审批：${pendingApprovals.size} 项 · 绑定机器人：${activeNode.boundBotIds.size} 个",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = "本机尚未注册到云端节点列表（开启上方开关或点击下方立即注册）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                lastError?.takeIf { it.isNotBlank() }?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(4.dp))
                FilledTonalButton(
                    onClick = {
                        scope.launch {
                            registering = true
                            val snap = PhoneControlStatusHelper.query(context)
                            val res = phoneControl.registerDevice(
                                displayName = snap.deviceModel.ifBlank { "Android Phone" },
                                osName = snap.osVersion,
                                resolution = snap.resolutionLabel,
                                deviceId = authState.deviceId.takeIf { it.isNotBlank() },
                            )
                            registering = false
                            if (res.isSuccess) {
                                appViewModel.showToast("本机节点注册已同步")
                                settingsViewModel.refreshSection(SettingsSection.PHONE_CONTROL)
                            } else {
                                appViewModel.showToast(res.exceptionOrNull()?.message ?: "节点注册失败")
                            }
                        }
                    },
                    enabled = !registering,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(if (activeNode != null) "重新同步节点信息" else "立即注册本机节点")
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

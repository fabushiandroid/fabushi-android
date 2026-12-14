package com.ombhrum.fabushi.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ombhrum.fabushi.model.ByokProvider
import com.ombhrum.fabushi.model.SettingsSection
import com.ombhrum.fabushi.viewmodel.SettingsViewModel
import java.util.Locale

private data class ProviderPreset(
    val id: String,
    val label: String,
    val baseUrl: String,
    val defaultModels: String,
)

private val PROVIDER_PRESETS = listOf(
    ProviderPreset("openai", "OpenAI", "https://api.openai.com/v1", "gpt-4o, gpt-4o-mini"),
    ProviderPreset("anthropic", "Anthropic", "https://api.anthropic.com", "claude-sonnet-4-5, claude-3-7-sonnet"),
    ProviderPreset("deepseek", "DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat, deepseek-reasoner"),
    ProviderPreset("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o, anthropic/claude-3.7-sonnet"),
    ProviderPreset("custom", "自定义", "", ""),
)

@Composable
internal fun AiBillingScreen(
    settingsViewModel: SettingsViewModel,
    onBack: () -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val state by settingsViewModel.uiState.collectAsState()
    val context = LocalContext.current

    var showRedeemDialog by remember { mutableStateOf(false) }
    var showAddByokDialog by remember { mutableStateOf(false) }
    var deletingByok by remember { mutableStateOf<ByokProvider?>(null) }
    var showCreateKeyDialog by remember { mutableStateOf(false) }
    var selectedPaymentRail by remember { mutableStateOf("stripe") }

    val paymentRails = remember {
        listOf(
            "stripe" to "Stripe 国际卡",
            "alipay" to "支付宝",
            "wechat" to "微信支付",
        )
    }

    SettingsSubPageScaffold(
        title = "AI 供应商与订阅",
        onBack = onBack,
        actions = {
            IconButton(onClick = { settingsViewModel.refreshSection(SettingsSection.AI_PROVIDERS_BILLING) }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
            }
        },
    ) {
        if (state.isLoading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        // 1. Subscription & Credit Balance Card
        val billing = state.billingSummary
        SettingsGroupCard(title = "订阅方案与余额") {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = billing?.planName ?: "Free",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "状态：${billing?.status ?: "active"}" +
                                (billing?.renewsAtMs?.let { " · 续期 ${formatDateShort(it)}" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = formatCents(billing?.creditBalanceCents ?: 0L, billing?.currency ?: "USD"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }

                state.usage?.let { usage ->
                    val fraction = (usage.usedPercent / 100.0).toFloat().coerceIn(0f, 1f)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = usage.periodLabel.ifBlank { "周期用量" },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = usage.remainingLabel.ifBlank { "${usage.usedPercent.toInt()}% 已用" },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (usage.isLimited) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            )
                        }
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "支付方式",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        paymentRails.forEach { (railWire, railLabel) ->
                            FilterChip(
                                selected = selectedPaymentRail == railWire,
                                onClick = { selectedPaymentRail = railWire },
                                label = { Text(railLabel) },
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            settingsViewModel.startCheckout(
                                kind = "credits",
                                amountCents = 1000L,
                                paymentRail = selectedPaymentRail,
                            ) { url ->
                                openExternalUrl(context, url, onShowMessage)
                            }
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.ShoppingCart, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("充值点数")
                    }
                    OutlinedButton(
                        onClick = { showRedeemDialog = true },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.Star, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("兑换码")
                    }
                }
            }
        }

        // 2. Plans Catalog
        if (state.plans.isNotEmpty()) {
            SettingsGroupCard(title = "可选订阅套餐") {
                state.plans.forEachIndexed { idx, plan ->
                    if (idx > 0) SettingsDivider()
                    val isCurrent = billing?.planId.equals(plan.planId, ignoreCase = true)
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(plan.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "${formatCents(plan.priceMonthlyCents, plan.currency)}/月",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        if (plan.description.isNotBlank()) {
                            Text(plan.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (plan.features.isNotEmpty()) {
                            plan.features.take(4).forEach { feat ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(6.dp))
                                    Text(feat, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        FilledTonalButton(
                            onClick = {
                                settingsViewModel.startCheckout(
                                    kind = "subscription",
                                    planId = plan.planId,
                                    paymentRail = selectedPaymentRail,
                                ) { url ->
                                    openExternalUrl(context, url, onShowMessage)
                                }
                            },
                            enabled = !isCurrent,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(if (isCurrent) "当前已订阅" else "升级到 ${plan.name}")
                        }
                    }
                }
            }
        }

        // 3. BYOK Providers
        SettingsGroupCard(
            title = "自带 AI 供应商 (BYOK)",
            footer = "配置自定义 API Key 后，可在云端机器人对话中直接切换对应模型。",
        ) {
            if (state.byokProviders.isEmpty()) {
                Text(
                    text = "暂未添加自带 API 供应商，默认使用 Fabushi 平台网关。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(14.dp),
                )
            } else {
                state.byokProviders.forEachIndexed { idx, provider ->
                    if (idx > 0) SettingsDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(provider.displayName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "${provider.providerId} · ${provider.maskedKey}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (provider.baseUrl.isNotBlank()) {
                                Text(
                                    text = provider.baseUrl,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (provider.models.isNotEmpty()) {
                                Text(
                                    text = "模型：${provider.models.joinToString(", ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        IconButton(onClick = { deletingByok = provider }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "删除供应商", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            SettingsDivider()
            TextButton(
                onClick = { showAddByokDialog = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("添加 AI 供应商")
            }
        }

        // 4. Platform API Keys
        SettingsGroupCard(title = "API 密钥管理") {
            state.lastCreatedApiKeyPlaintext?.takeIf { it.isNotBlank() }?.let { plaintext ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "请立即妥善保存新生成的 API Key（仅展示一次）",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            text = plaintext,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    copyToClipboard(context, "Fabushi API Key", plaintext)
                                    onShowMessage("API Key 已复制到剪贴板")
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            ) { Text("复制密钥") }
                            OutlinedButton(
                                onClick = { settingsViewModel.dismissPlaintextApiKey() },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            ) { Text("我已保存") }
                        }
                    }
                }
            }

            if (state.apiKeys.isEmpty()) {
                Text(
                    text = "暂无平台 API 密钥",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(14.dp),
                )
            } else {
                state.apiKeys.forEachIndexed { idx, key ->
                    if (idx > 0) SettingsDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(key.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                text = "${key.prefix.ifBlank { "fbk_" }}•••• · ${key.scope} · ${formatDateShort(key.createdAtMs)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            onClick = { settingsViewModel.revokeApiKey(key.keyId) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("吊销", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            SettingsDivider()
            TextButton(
                onClick = { showCreateKeyDialog = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("创建新的 API 密钥")
            }
        }

        Spacer(Modifier.height(16.dp))
    }

    if (showRedeemDialog) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showRedeemDialog = false },
            title = { Text("兑换码") },
            text = {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text("输入兑换码") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = code.isNotBlank(),
                    onClick = {
                        settingsViewModel.redeemCode(code)
                        showRedeemDialog = false
                    },
                ) { Text("兑换") }
            },
            dismissButton = { TextButton(onClick = { showRedeemDialog = false }) { Text("取消") } },
        )
    }

    if (showAddByokDialog) {
        AddByokProviderDialog(
            onDismiss = { showAddByokDialog = false },
            onSave = { id, displayName, apiKey, baseUrl, models ->
                settingsViewModel.upsertByok(id, displayName, apiKey, baseUrl, models)
                showAddByokDialog = false
            },
        )
    }

    deletingByok?.let { provider ->
        AlertDialog(
            onDismissRequest = { deletingByok = null },
            title = { Text("删除供应商") },
            text = { Text("确认删除「${provider.displayName}」的 API 配置吗？") },
            confirmButton = {
                TextButton(onClick = {
                    settingsViewModel.deleteByok(provider.providerId)
                    deletingByok = null
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deletingByok = null }) { Text("取消") } },
        )
    }

    if (showCreateKeyDialog) {
        var keyName by remember { mutableStateOf("") }
        var keyScope by remember { mutableStateOf("default") }
        AlertDialog(
            onDismissRequest = { showCreateKeyDialog = false },
            title = { Text("创建 API 密钥") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = keyName,
                        onValueChange = { keyName = it },
                        label = { Text("密钥名称") },
                        placeholder = { Text("例如：自动化脚本") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("default" to "标准权限", "read_only" to "只读", "bots" to "机器人").forEach { (wire, label) ->
                            FilterChip(selected = keyScope == wire, onClick = { keyScope = wire }, label = { Text(label) })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = keyName.isNotBlank(),
                    onClick = {
                        settingsViewModel.createApiKey(keyName, keyScope)
                        showCreateKeyDialog = false
                    },
                ) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { showCreateKeyDialog = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun AddByokProviderDialog(
    onDismiss: () -> Unit,
    onSave: (providerId: String, displayName: String, apiKey: String, baseUrl: String?, models: List<String>) -> Unit,
) {
    var providerId by remember { mutableStateOf(PROVIDER_PRESETS.first().id) }
    var displayName by remember { mutableStateOf(PROVIDER_PRESETS.first().label) }
    var apiKey by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf(PROVIDER_PRESETS.first().baseUrl) }
    var modelsInput by remember { mutableStateOf(PROVIDER_PRESETS.first().defaultModels) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加 AI 供应商") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PROVIDER_PRESETS.forEach { preset ->
                        FilterChip(
                            selected = providerId == preset.id,
                            onClick = {
                                providerId = preset.id
                                if (preset.id != "custom") {
                                    displayName = preset.label
                                    baseUrl = preset.baseUrl
                                    modelsInput = preset.defaultModels
                                }
                            },
                            label = { Text(preset.label) },
                        )
                    }
                }
                OutlinedTextField(providerId, { providerId = it }, label = { Text("供应商 ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(displayName, { displayName = it }, label = { Text("显示名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text("Base URL（可选）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = modelsInput,
                    onValueChange = { modelsInput = it },
                    label = { Text("模型列表（逗号分隔）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = providerId.isNotBlank() && displayName.isNotBlank() && apiKey.isNotBlank(),
                onClick = {
                    val models = modelsInput.split(',', '，').map { it.trim() }.filter { it.isNotEmpty() }
                    onSave(providerId, displayName, apiKey, baseUrl.takeIf { it.isNotBlank() }, models)
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private fun formatCents(cents: Long, currency: String): String {
    val symbol = when (currency.uppercase(Locale.ROOT)) {
        "CNY", "RMB" -> "¥"
        "EUR" -> "€"
        else -> "$"
    }
    return "$symbol%.2f".format(cents / 100.0)
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

package com.ombhrum.fabushi.ui.chats

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.ombhrum.fabushi.NativeVoiceRecorder
import com.ombhrum.fabushi.model.BotCommandItem
import com.ombhrum.fabushi.model.BotSummary
import com.ombhrum.fabushi.model.InlineQueryItem
import com.ombhrum.fabushi.model.MessageRecord
import com.ombhrum.fabushi.model.ModelOption
import com.ombhrum.fabushi.ui.theme.LocalFabushiColors
import kotlinx.coroutines.delay

private val DefaultSlashCommands = listOf(
    BotCommandItem("/help", "查看机器人可用命令"),
    BotCommandItem("/model", "切换当前对话模型"),
    BotCommandItem("/new", "重置上下文开始新会话"),
    BotCommandItem("/schedule", "创建或查看定时任务"),
    BotCommandItem("/status", "查看当前智能体状态"),
)

/**
 * Clean Telegram/Desktop-aligned chat composer:
 * - Bot Menu Button ("打开应用") on app-bound bots (e.g. Global Fabushi)
 * - Merged bot + plugin + built-in slash command picker
 * - Native voice note recorder ([NativeVoiceRecorder])
 * - Context-aware `+` menu (Desktop v2.52.1: zero global miniapp clutter)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatComposer(
    text: String,
    isBotChat: Boolean,
    activeBot: BotSummary?,
    models: List<ModelOption>,
    replyTo: MessageRecord?,
    editing: MessageRecord?,
    inlineResults: List<InlineQueryItem>,
    sending: Boolean,
    canOpenApp: Boolean = false,
    openAppLabel: String = "打开应用",
    pluginSlashCommands: List<BotCommandItem> = emptyList(),
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onClearReplyOrEdit: () -> Unit,
    onPickMedia: () -> Unit,
    onOpenPollCreator: () -> Unit,
    onSelectBotModel: (String) -> Unit,
    onInlineQuery: (String, String) -> Unit,
    onOpenBotApp: () -> Unit = {},
    onSendVoiceNote: (filePath: String, fileName: String) -> Unit = { _, _ -> },
    onOpenBotInspector: () -> Unit = {},
    onOpenScheduledTasks: () -> Unit = {},
    onShowMessage: (String) -> Unit = {},
) {
    val ext = LocalFabushiColors.current
    val context = LocalContext.current
    var showModelSheet by remember { mutableStateOf(false) }
    var showAttachSheet by remember { mutableStateOf(false) }

    val voiceRecorder = remember(context) { NativeVoiceRecorder(context) }
    var isRecording by remember { mutableStateOf(false) }
    var recordingSeconds by remember { mutableIntStateOf(0) }

    DisposableEffect(voiceRecorder) {
        onDispose {
            if (voiceRecorder.isRecording) voiceRecorder.cancel()
        }
    }

    LaunchedEffect(isRecording) {
        if (!isRecording) {
            recordingSeconds = 0
        } else {
            while (isRecording) {
                delay(1_000L)
                recordingSeconds += 1
            }
        }
    }

    val startVoiceRecording: () -> Unit = {
        voiceRecorder.start()
            .onSuccess { isRecording = true }
            .onFailure { err -> onShowMessage(err.message ?: "启动录音失败") }
    }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoiceRecording() else onShowMessage("需要麦克风权限以录制语音消息")
    }

    val mergedSlashCommands = remember(activeBot?.commands, pluginSlashCommands) {
        val all = buildList {
            activeBot?.commands.orEmpty().forEach { item ->
                val cmd = if (item.command.startsWith("/")) item.command else "/${item.command}"
                add(item.copy(command = cmd))
            }
            pluginSlashCommands.forEach { item ->
                val cmd = if (item.command.startsWith("/")) item.command else "/${item.command}"
                add(item.copy(command = cmd))
            }
            addAll(DefaultSlashCommands)
        }
        all.distinctBy { it.command.lowercase() }
    }

    val slashMatches = remember(text, isBotChat, mergedSlashCommands) {
        if (isBotChat && text.startsWith("/") && !text.contains(" ")) {
            mergedSlashCommands.filter { it.command.startsWith(text, ignoreCase = true) }.take(8)
        } else {
            emptyList()
        }
    }

    LaunchedEffect(text) {
        if (text.startsWith("@") && text.contains(" ")) {
            val parts = text.removePrefix("@").split(" ", limit = 2)
            if (parts.size == 2 && parts[0].isNotBlank()) {
                onInlineQuery(parts[0], parts[1])
            }
        }
    }

    Surface(
        color = ext.cardSurface,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth().imePadding().navigationBarsPadding(),
    ) {
        Column {
            HorizontalDivider(color = ext.divider)

            // Slash command quick picker (Bot + Installed Plugins + Built-in)
            if (slashMatches.isNotEmpty()) {
                Column(modifier = Modifier.fillMaxWidth().background(ext.cardSurface)) {
                    slashMatches.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onTextChange("${item.command} ") }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = item.command,
                                color = ext.accent,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = item.description.ifBlank { item.appId ?: "插件命令" },
                                color = ext.secondaryText,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    HorizontalDivider(color = ext.divider)
                }
            }

            // Inline @bot results popup
            if (inlineResults.isNotEmpty() && text.startsWith("@")) {
                Column(modifier = Modifier.fillMaxWidth().background(ext.cardSurface)) {
                    inlineResults.take(5).forEach { item ->
                        ListItem(
                            headlineContent = { Text(item.title, maxLines = 1) },
                            supportingContent = { if (item.description.isNotBlank()) Text(item.description, maxLines = 1) },
                            modifier = Modifier.clickable {
                                onTextChange(item.sendText)
                                onSend()
                            },
                        )
                    }
                    HorizontalDivider(color = ext.divider)
                }
            }

            // Reply or Edit preview strip
            if (replyTo != null || editing != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(32.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(ext.accent),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (editing != null) "编辑消息" else "回复消息",
                            style = MaterialTheme.typography.labelMedium,
                            color = ext.accent,
                        )
                        Text(
                            text = (editing ?: replyTo)?.text.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onClearReplyOrEdit, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "取消", modifier = Modifier.size(18.dp))
                    }
                }
                HorizontalDivider(color = ext.divider)
            }

            // Compact Bot Model Pill
            if (isBotChat) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        onClick = { showModelSheet = true },
                        shape = RoundedCornerShape(14.dp),
                        color = ext.botBadgeBg,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Rounded.Build, contentDescription = null, tint = ext.botBadgeText, modifier = Modifier.size(13.dp))
                            Text(
                                text = "云端 · ${activeBot?.preferredModel ?: "默认模型"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = ext.botBadgeText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Active Voice Recording Bar OR Standard Input Row
            if (isRecording) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    IconButton(
                        onClick = {
                            voiceRecorder.cancel()
                            isRecording = false
                        },
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = "取消录音", tint = ext.dangerRed)
                    }
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier.size(10.dp).clip(CircleShape).background(ext.dangerRed),
                        )
                        val mins = recordingSeconds / 60
                        val secs = recordingSeconds % 60
                        Text(
                            text = "正在录音 %d:%02d".format(mins, secs),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Button(
                        onClick = {
                            isRecording = false
                            voiceRecorder.stop()
                                .onSuccess { rec -> onSendVoiceNote(rec.file.absolutePath, rec.file.name) }
                                .onFailure { err -> onShowMessage(err.message ?: "录音保存失败") }
                        },
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("发送语音")
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // Telegram/Desktop-style Bot Menu Button (`打开应用`) directly left of composer input!
                    if (isBotChat && canOpenApp) {
                        FilledTonalButton(
                            onClick = onOpenBotApp,
                            shape = RoundedCornerShape(20.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.height(44.dp),
                        ) {
                            Icon(Icons.Rounded.Apps, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = openAppLabel.take(6),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                            )
                        }
                    }

                    IconButton(onClick = { showAttachSheet = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = "附件与更多", tint = ext.secondaryText)
                    }
                    OutlinedTextField(
                        value = text,
                        onValueChange = onTextChange,
                        placeholder = { Text(if (isBotChat) "给机器人发消息或输入 /" else "消息") },
                        maxLines = 5,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier.weight(1f),
                    )

                    if (text.isBlank() && !sending) {
                        IconButton(
                            onClick = {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) startVoiceRecording()
                                else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(ext.botBadgeBg),
                        ) {
                            Icon(
                                Icons.Rounded.Mic,
                                contentDescription = "录制语音",
                                tint = ext.accent,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    } else {
                        IconButton(
                            onClick = onSend,
                            enabled = text.isNotBlank() && !sending,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(if (text.isNotBlank() && !sending) ext.accent else ext.divider),
                        ) {
                            if (sending) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                            } else {
                                Icon(
                                    Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = "发送",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Clean Context-Aware `+` Menu (Desktop v2.52.1: zero global miniapp clutter)
    if (showAttachSheet) {
        ModalBottomSheet(onDismissRequest = { showAttachSheet = false }) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                ListItem(
                    headlineContent = { Text("发送图片或文件") },
                    leadingContent = { Icon(Icons.Rounded.AttachFile, contentDescription = null, tint = ext.accent) },
                    modifier = Modifier.clickable {
                        showAttachSheet = false
                        onPickMedia()
                    },
                )
                ListItem(
                    headlineContent = { Text("发起投票") },
                    leadingContent = { Icon(Icons.Rounded.Poll, contentDescription = null, tint = ext.accent) },
                    modifier = Modifier.clickable {
                        showAttachSheet = false
                        onOpenPollCreator()
                    },
                )
                if (isBotChat) {
                    if (canOpenApp) {
                        ListItem(
                            headlineContent = { Text(openAppLabel) },
                            supportingContent = { Text("启动当前机器人绑定的交互应用") },
                            leadingContent = { Icon(Icons.Rounded.Apps, contentDescription = null, tint = ext.accent) },
                            modifier = Modifier.clickable {
                                showAttachSheet = false
                                onOpenBotApp()
                            },
                        )
                    }
                    ListItem(
                        headlineContent = { Text("机器人设置与动态") },
                        supportingContent = { Text("编辑 SOUL.md / MEMORY.md、技能与动态时间线") },
                        leadingContent = { Icon(Icons.Rounded.Tune, contentDescription = null, tint = ext.accent) },
                        modifier = Modifier.clickable {
                            showAttachSheet = false
                            onOpenBotInspector()
                        },
                    )
                    ListItem(
                        headlineContent = { Text("定时任务与自动化") },
                        leadingContent = { Icon(Icons.Rounded.Schedule, contentDescription = null, tint = ext.accent) },
                        modifier = Modifier.clickable {
                            showAttachSheet = false
                            onOpenScheduledTasks()
                        },
                    )
                }
            }
        }
    }

    if (showModelSheet) {
        ModalBottomSheet(onDismissRequest = { showModelSheet = false }) {
            Column(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 28.dp)) {
                Text("选择机器人模型", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 8.dp))
                if (models.isEmpty()) {
                    Text("当前使用 Fabushi 云端默认模型", color = ext.secondaryText, modifier = Modifier.padding(vertical = 12.dp))
                } else {
                    models.forEach { m ->
                        ListItem(
                            headlineContent = { Text(m.label) },
                            supportingContent = { Text(if (m.isByok) "${m.provider} · BYOK" else m.provider) },
                            modifier = Modifier.clickable {
                                showModelSheet = false
                                onSelectBotModel(m.id)
                            },
                        )
                    }
                }
            }
        }
    }
}

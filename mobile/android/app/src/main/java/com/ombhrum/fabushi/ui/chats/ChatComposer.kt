package com.ombhrum.fabushi.ui.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ombhrum.fabushi.model.BotSummary
import com.ombhrum.fabushi.model.InlineQueryItem
import com.ombhrum.fabushi.model.MessageRecord
import com.ombhrum.fabushi.model.ModelOption
import com.ombhrum.fabushi.ui.theme.LocalFabushiColors

private val DefaultSlashCommands = listOf(
    "/help" to "查看机器人可用命令",
    "/model" to "切换当前对话模型",
    "/new" to "重置上下文开始新会话",
    "/schedule" to "创建或查看定时任务",
    "/status" to "查看当前智能体状态",
)

/** Clean Telegram iOS chat composer supporting reply/edit, bot model picker, slash commands, polls & media. */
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
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onClearReplyOrEdit: () -> Unit,
    onPickMedia: () -> Unit,
    onOpenPollCreator: () -> Unit,
    onSelectBotModel: (String) -> Unit,
    onInlineQuery: (String, String) -> Unit,
) {
    val ext = LocalFabushiColors.current
    var showModelSheet by remember { mutableStateOf(false) }
    var showAttachSheet by remember { mutableStateOf(false) }

    val slashMatches = remember(text, isBotChat) {
        if (isBotChat && text.startsWith("/") && !text.contains(" ")) {
            DefaultSlashCommands.filter { it.first.startsWith(text, ignoreCase = true) }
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

            // Slash command quick picker
            if (slashMatches.isNotEmpty()) {
                Column(modifier = Modifier.fillMaxWidth().background(ext.cardSurface)) {
                    slashMatches.forEach { (cmd, desc) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onTextChange("$cmd ") }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(cmd, color = ext.accent, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                            Text(desc, color = ext.secondaryText, style = MaterialTheme.typography.bodySmall)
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

            // Compact Bot Model & Cloud Execution Pill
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

            // Input Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(onClick = { showAttachSheet = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = "附件与投票", tint = ext.secondaryText)
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = onTextChange,
                    placeholder = { Text(if (isBotChat) "给机器人发消息或输入 /" else "消息") },
                    maxLines = 5,
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.weight(1f),
                )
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

    if (showAttachSheet) {
        ModalBottomSheet(onDismissRequest = { showAttachSheet = false }) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                ListItem(
                    headlineContent = { Text("发送图片或文件") },
                    modifier = Modifier.clickable {
                        showAttachSheet = false
                        onPickMedia()
                    },
                )
                ListItem(
                    headlineContent = { Text("发起投票") },
                    modifier = Modifier.clickable {
                        showAttachSheet = false
                        onOpenPollCreator()
                    },
                )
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

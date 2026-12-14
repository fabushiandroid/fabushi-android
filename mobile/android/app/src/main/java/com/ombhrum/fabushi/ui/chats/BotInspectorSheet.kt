package com.ombhrum.fabushi.ui.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ombhrum.fabushi.model.*
import com.ombhrum.fabushi.ui.theme.LocalFabushiColors
import com.ombhrum.fabushi.ui.theme.avatarColorForId
import com.ombhrum.fabushi.viewmodel.ChatsUiState
import com.ombhrum.fabushi.viewmodel.ChatsViewModel

private enum class BotInspectorTab(val label: String) {
    OVERVIEW("概览"),
    ACTIVITY("动态"),
    SOUL_MEMORY("人格记忆"),
    SKILLS_TOOLS("技能工具"),
}

/**
 * Desktop v2.48 / v2.57 aligned Bot Inspector Bottom Sheet:
 * - Overview: Open App (Online/Auto + Local Offline `.fapp`), bound apps, model switcher, chat controls.
 * - Activity: 2-level filterable, day-grouped topic summaries -> click-through step timeline + copy/delete.
 * - Soul & Memory: Live `SOUL.md` & `MEMORY.md` / `USER.md` editors.
 * - Skills & Toolsets: Per-bot skill & toolset enable/disable toggles.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BotInspectorSheet(
    chat: ChatSummary,
    state: ChatsUiState,
    viewModel: ChatsViewModel,
    onDismiss: () -> Unit,
    onOpenBotApp: (ChatSummary, BotSummary?) -> Unit,
    onOpenOfflineFapp: (appId: String, title: String) -> Unit,
    onOpenBoundApp: (botUsername: String, shortName: String, url: String?, title: String) -> Unit,
    onOpenScheduledTasks: () -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val ext = LocalFabushiColors.current
    val bot = state.activeBot
    val resolvedBotId = state.resolvedBotId
    var activeTab by remember { mutableStateOf(BotInspectorTab.OVERVIEW) }

    LaunchedEffect(chat.chatId, resolvedBotId) {
        viewModel.loadBotInspector()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .navigationBarsPadding(),
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(avatarColorForId(chat.chatId)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = chat.title.take(1).uppercase(),
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = chat.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            val handle = bot?.username?.takeIf { it.isNotBlank() } ?: chat.username.orEmpty()
                            if (handle.isNotBlank()) append("@$handle · ")
                            append(bot?.preferredModel ?: chat.preferredModel ?: "默认模型")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { viewModel.loadBotInspector() }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = ext.accent)
                }
            }

            if (state.inspectorLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            // 4-tab bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BotInspectorTab.entries.forEach { tab ->
                    FilterChip(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        label = { Text(tab.label) },
                    )
                }
            }
            HorizontalDivider(color = ext.divider)

            if (resolvedBotId == null && !state.inspectorLoading && activeTab != BotInspectorTab.OVERVIEW) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ext.warningOrange.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "未能解析机器人 ID",
                                style = MaterialTheme.typography.titleSmall,
                                color = ext.warningOrange,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "当前对话缺少有效的机器人身份标识，无法读写人格、技能或工具集配置。",
                                style = MaterialTheme.typography.bodySmall,
                                color = ext.secondaryText,
                            )
                        }
                        FilledTonalButton(onClick = { viewModel.loadBotInspector() }) {
                            Text("重试")
                        }
                    }
                }
            }

            // Tab Body
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                when (activeTab) {
                    BotInspectorTab.OVERVIEW -> BotOverviewTab(
                        chat = chat,
                        bot = bot,
                        models = state.models,
                        onOpenBotApp = {
                            onDismiss()
                            onOpenBotApp(chat, bot)
                        },
                        onOpenOfflineFapp = { appId ->
                            onDismiss()
                            onOpenOfflineFapp(appId, chat.title)
                        },
                        onOpenBoundApp = { app ->
                            val botUser = bot?.username?.takeIf { it.isNotBlank() } ?: chat.username.orEmpty()
                            onDismiss()
                            onOpenBoundApp(botUser, app.shortName, app.url, app.title)
                        },
                        onSelectModel = { modelId ->
                            if (resolvedBotId != null) {
                                viewModel.setBotModel(resolvedBotId, modelId)
                            } else {
                                onShowMessage("未能解析机器人 ID，请点击右上角刷新重试")
                            }
                        },
                        onOpenScheduledTasks = {
                            onDismiss()
                            onOpenScheduledTasks()
                        },
                        onToggleMute = {
                            viewModel.toggleMuteChat(chat.chatId, !chat.isMuted)
                            onDismiss()
                        },
                        onClearHistory = {
                            viewModel.clearHistory(chat.chatId)
                            onDismiss()
                        },
                        onDeleteChat = {
                            onDismiss()
                            viewModel.deleteChat(chat.chatId)
                        },
                    )

                    BotInspectorTab.ACTIVITY -> BotActivityTab(
                        topics = state.activityTopics,
                        selectedFilter = state.activityFilter,
                        onSelectFilter = viewModel::setActivityFilter,
                        onDeleteTopic = viewModel::deleteActivityTopic,
                        onClearAll = viewModel::clearBotActivity,
                        onShowMessage = onShowMessage,
                    )

                    BotInspectorTab.SOUL_MEMORY -> BotSoulMemoryTab(
                        soul = state.botSoul,
                        memory = state.botMemory,
                        enabled = resolvedBotId != null,
                        onSaveSoul = viewModel::saveBotSoul,
                        onSaveMemory = viewModel::saveBotMemory,
                    )

                    BotInspectorTab.SKILLS_TOOLS -> BotSkillsToolsTab(
                        skills = state.botSkills,
                        toolsets = state.botToolsets,
                        botIdResolved = resolvedBotId != null,
                        onSaveSkill = { name, content, desc, cat, onDone ->
                            viewModel.saveBotSkill(
                                name = name,
                                content = content,
                                description = desc,
                                category = cat,
                                onSaved = onDone,
                            )
                        },
                        onApproveSkill = viewModel::approveBotSkill,
                        onDeleteSkill = viewModel::deleteBotSkill,
                        onToggleSkill = viewModel::toggleBotSkill,
                        onToggleToolset = viewModel::toggleBotToolset,
                    )
                }
            }
        }
    }
}

@Composable
private fun BotOverviewTab(
    chat: ChatSummary,
    bot: BotSummary?,
    models: List<ModelOption>,
    onOpenBotApp: () -> Unit,
    onOpenOfflineFapp: (String) -> Unit,
    onOpenBoundApp: (BotBoundApp) -> Unit,
    onSelectModel: (String) -> Unit,
    onOpenScheduledTasks: () -> Unit,
    onToggleMute: () -> Unit,
    onClearHistory: () -> Unit,
    onDeleteChat: () -> Unit,
) {
    val ext = LocalFabushiColors.current
    val canOpen = chat.canOpenApp || bot?.canOpenApp == true
    val openLabel = bot?.openAppLabel?.takeIf { it.isNotBlank() } ?: chat.openAppLabel
    val linkedFapp = bot?.linkedFappAppId ?: chat.linkedFappAppId
    var showModelMenu by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!bot?.description.isNullOrBlank()) {
            Text(
                text = bot?.description.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = ext.secondaryText,
            )
        }

        // Primary Bot App Launch Card
        if (canOpen) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = ext.botBadgeBg,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Apps, contentDescription = null, tint = ext.accent)
                        Text(
                            text = "机器人应用入口",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = onOpenBotApp,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(openLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (!linkedFapp.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = { onOpenOfflineFapp(linkedFapp) },
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("本地离线打开")
                            }
                        }
                    }
                }
            }
        }

        // Bound MiniApps list
        val boundApps = bot?.boundApps.orEmpty()
        if (boundApps.isNotEmpty()) {
            Text("绑定的应用 (${boundApps.size})", style = MaterialTheme.typography.labelLarge, color = ext.secondaryText)
            boundApps.forEach { app ->
                Surface(
                    onClick = { onOpenBoundApp(app) },
                    shape = RoundedCornerShape(12.dp),
                    color = ext.cardSurface,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Widgets, contentDescription = null, tint = ext.accent)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(app.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(app.shortName, style = MaterialTheme.typography.labelSmall, color = ext.secondaryText)
                        }
                        Text("打开", color = ext.accent, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        // Model selector
        if (models.isNotEmpty()) {
            Box {
                ListItem(
                    headlineContent = { Text("首选推理模型") },
                    supportingContent = { Text(bot?.preferredModel ?: chat.preferredModel ?: "跟随平台默认") },
                    leadingContent = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = ext.accent) },
                    trailingContent = { Text("切换", color = ext.accent) },
                    modifier = Modifier.clickable { showModelMenu = true },
                )
                DropdownMenu(expanded = showModelMenu, onDismissRequest = { showModelMenu = false }) {
                    models.forEach { m ->
                        DropdownMenuItem(
                            text = { Text("${m.label} (${m.provider})") },
                            onClick = {
                                showModelMenu = false
                                onSelectModel(m.id)
                            },
                        )
                    }
                }
            }
        }

        ListItem(
            headlineContent = { Text("定时任务与自动化") },
            supportingContent = { Text("管理该机器人的定时工作流与检查点") },
            leadingContent = { Icon(Icons.Rounded.Schedule, contentDescription = null, tint = ext.accent) },
            modifier = Modifier.clickable(onClick = onOpenScheduledTasks),
        )

        HorizontalDivider(color = ext.divider)

        ListItem(
            headlineContent = { Text(if (chat.isMuted) "取消静音" else "静音此对话") },
            leadingContent = { Icon(Icons.Rounded.NotificationsOff, contentDescription = null) },
            modifier = Modifier.clickable(onClick = onToggleMute),
        )
        ListItem(
            headlineContent = { Text("清空聊天记录") },
            leadingContent = { Icon(Icons.Rounded.CleaningServices, contentDescription = null) },
            modifier = Modifier.clickable(onClick = onClearHistory),
        )
        ListItem(
            headlineContent = { Text("删除对话", color = ext.dangerRed) },
            leadingContent = { Icon(Icons.Rounded.Delete, contentDescription = null, tint = ext.dangerRed) },
            modifier = Modifier.clickable(onClick = onDeleteChat),
        )
    }
}

@Composable
private fun BotActivityTab(
    topics: List<ActivityTopicSummary>,
    selectedFilter: String,
    onSelectFilter: (String) -> Unit,
    onDeleteTopic: (ActivityTopicSummary) -> Unit,
    onClearAll: () -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val ext = LocalFabushiColors.current
    val clipboard = LocalClipboardManager.current
    var selectedTopicId by remember { mutableStateOf<String?>(null) }
    val selectedTopic = remember(topics, selectedTopicId) {
        selectedTopicId?.let { id -> topics.firstOrNull { it.topicId == id } }
    }

    if (selectedTopic != null) {
        // Level 2: Topic Step Timeline
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { selectedTopicId = null }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回列表")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = selectedTopic.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${selectedTopic.statusLabel.ifBlank { selectedTopic.status }} · ${selectedTopic.stepCount} 步",
                        style = MaterialTheme.typography.labelSmall,
                        color = ext.secondaryText,
                    )
                }
                if (selectedTopic.clipboardText.isNotBlank()) {
                    IconButton(onClick = {
                        clipboard.setText(AnnotatedString(selectedTopic.clipboardText))
                        onShowMessage("已复制时间线摘要")
                    }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "复制", tint = ext.accent)
                    }
                }
                IconButton(onClick = {
                    onDeleteTopic(selectedTopic)
                    selectedTopicId = null
                }) {
                    Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = ext.dangerRed)
                }
            }
            HorizontalDivider(color = ext.divider)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (selectedTopic.summary.isNotBlank()) {
                    Text(
                        text = selectedTopic.summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ext.secondaryText,
                    )
                }
                selectedTopic.steps.forEachIndexed { idx, step ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = ext.cardSurface,
                        tonalElevation = 1.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 3.dp)
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(activityToneColor(step.statusTone, ext)),
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "${idx + 1}. ${step.title}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (step.timestampLabel.isNotBlank()) {
                                        Text(
                                            text = step.timestampLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ext.secondaryText,
                                        )
                                    }
                                }
                                if (step.detail.isNotBlank()) {
                                    Text(
                                        text = step.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ext.secondaryText,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        return
    }

    // Level 1: Filter chips + Day-bucketed Topic Summaries
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(
                "all" to "全部",
                "running" to "进行中",
                "needs_input" to "需要输入",
                "completed" to "已完成",
                "failed" to "失败",
            ).forEach { (key, label) ->
                FilterChip(
                    selected = selectedFilter == key,
                    onClick = { onSelectFilter(key) },
                    label = { Text(label) },
                )
            }
            if (topics.isNotEmpty()) {
                TextButton(onClick = onClearAll) {
                    Text("清空", color = ext.dangerRed)
                }
            }
        }

        if (topics.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
                Text("暂无机器人动态记录", style = MaterialTheme.typography.bodyMedium, color = ext.secondaryText)
            }
        } else {
            val grouped = remember(topics) { topics.groupBy { it.dayBucket.ifBlank { "近期" } } }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                grouped.forEach { (bucket, list) ->
                    Text(
                        text = bucket,
                        style = MaterialTheme.typography.labelMedium,
                        color = ext.secondaryText,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    list.forEach { topic ->
                        Surface(
                            onClick = { selectedTopicId = topic.topicId },
                            shape = RoundedCornerShape(12.dp),
                            color = ext.cardSurface,
                            tonalElevation = 1.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = topic.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = activityToneColor(topic.statusTone, ext).copy(alpha = 0.16f),
                                    ) {
                                        Text(
                                            text = topic.statusLabel.ifBlank { topic.status },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = activityToneColor(topic.statusTone, ext),
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                                val previewText = topic.preview.ifBlank { topic.summary }
                                if (previewText.isNotBlank()) {
                                    Text(
                                        text = previewText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ext.secondaryText,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = "${topic.stepCount} 个步骤 · 点击查看时间线",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ext.accent,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BotSoulMemoryTab(
    soul: BotSoulDoc?,
    memory: BotMemoryDoc?,
    enabled: Boolean = true,
    onSaveSoul: (personaName: String, content: String) -> Unit,
    onSaveMemory: (memoryMarkdown: String, userMarkdown: String?) -> Unit,
) {
    val ext = LocalFabushiColors.current
    var personaName by remember(soul) { mutableStateOf(soul?.personaName.orEmpty()) }
    var soulContent by remember(soul) { mutableStateOf(soul?.content.orEmpty()) }
    var memoryMd by remember(memory) { mutableStateOf(memory?.memoryMarkdown.orEmpty()) }
    var userMd by remember(memory) { mutableStateOf(memory?.userMarkdown.orEmpty()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("SOUL.md（人格与规则）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
            value = personaName,
            onValueChange = { personaName = it },
            label = { Text("角色名称") },
            enabled = enabled,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = soulContent,
            onValueChange = { soulContent = it },
            label = { Text("SOUL.md 内容") },
            enabled = enabled,
            minLines = 4,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { onSaveSoul(personaName.trim(), soulContent) },
            enabled = enabled,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("保存 SOUL.md")
        }

        HorizontalDivider(color = ext.divider)

        Text(
            text = "MEMORY.md（长期记忆 · ${memory?.entriesCount ?: 0} 条）",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        OutlinedTextField(
            value = memoryMd,
            onValueChange = { memoryMd = it },
            label = { Text("MEMORY.md") },
            enabled = enabled,
            minLines = 4,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = userMd,
            onValueChange = { userMd = it },
            label = { Text("USER.md（用户画像，可选）") },
            enabled = enabled,
            minLines = 2,
            maxLines = 5,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            onClick = { onSaveMemory(memoryMd, userMd.takeIf { it.isNotBlank() }) },
            enabled = enabled,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("保存 MEMORY.md")
        }
    }
}

@Composable
private fun BotSkillsToolsTab(
    skills: List<BotSkillItem>,
    toolsets: List<BotToolsetItem>,
    botIdResolved: Boolean = true,
    onSaveSkill: (name: String, content: String, description: String?, category: String?, onDone: () -> Unit) -> Unit,
    onApproveSkill: (String) -> Unit,
    onDeleteSkill: (String) -> Unit,
    onToggleSkill: (String, Boolean) -> Unit,
    onToggleToolset: (String, Boolean) -> Unit,
) {
    val ext = LocalFabushiColors.current
    var showCreateSkillDialog by remember { mutableStateOf(false) }
    var editingSkill by remember { mutableStateOf<BotSkillItem?>(null) }
    var deletingSkill by remember { mutableStateOf<BotSkillItem?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("机器人技能 (${skills.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            FilledTonalButton(
                onClick = {
                    editingSkill = null
                    showCreateSkillDialog = true
                },
                enabled = botIdResolved,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("新建技能", style = MaterialTheme.typography.labelMedium)
            }
        }
        if (skills.isEmpty()) {
            Text(
                text = if (botIdResolved) {
                    "暂未配置自定义技能，可点击上方「新建技能」或在「插件 → 技能」中安装。"
                } else {
                    "解析机器人 ID 后可查看并管理自定义技能。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = ext.secondaryText,
            )
        } else {
            skills.forEach { sk ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ext.cardSurface,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(enabled = botIdResolved) {
                                        editingSkill = sk
                                        showCreateSkillDialog = true
                                    },
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(sk.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    if (!sk.approved) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = ext.warningOrange.copy(alpha = 0.16f),
                                        ) {
                                            Text(
                                                text = "待审批",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ext.warningOrange,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                    if (sk.category.isNotBlank()) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = ext.botBadgeBg,
                                        ) {
                                            Text(
                                                text = sk.category,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ext.botBadgeText,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                if (sk.description.isNotBlank()) {
                                    Text(sk.description, style = MaterialTheme.typography.bodySmall, color = ext.secondaryText, maxLines = 2)
                                }
                            }
                            Switch(
                                checked = sk.enabled,
                                enabled = botIdResolved,
                                onCheckedChange = { onToggleSkill(sk.name, it) },
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!sk.approved) {
                                FilledTonalButton(
                                    onClick = { onApproveSkill(sk.name) },
                                    enabled = botIdResolved,
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("批准", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            TextButton(
                                onClick = {
                                    editingSkill = sk
                                    showCreateSkillDialog = true
                                },
                                enabled = botIdResolved,
                            ) { Text("编辑") }
                            TextButton(
                                onClick = { deletingSkill = sk },
                                enabled = botIdResolved,
                            ) { Text("删除", color = ext.dangerRed) }
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = ext.divider)

        Text("工具集权限 (${toolsets.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        if (toolsets.isEmpty()) {
            Text("使用默认工具集配置。", style = MaterialTheme.typography.bodySmall, color = ext.secondaryText)
        } else {
            toolsets.forEach { ts ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(ts.label.ifBlank { ts.name }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        if (ts.description.isNotBlank()) {
                            Text(ts.description, style = MaterialTheme.typography.bodySmall, color = ext.secondaryText, maxLines = 2)
                        }
                    }
                    Switch(
                        checked = ts.enabled,
                        enabled = botIdResolved,
                        onCheckedChange = { onToggleToolset(ts.name, it) },
                    )
                }
            }
        }
    }

    if (showCreateSkillDialog) {
        val editing = editingSkill
        var name by remember(editing) { mutableStateOf(editing?.name.orEmpty()) }
        var description by remember(editing) { mutableStateOf(editing?.description.orEmpty()) }
        var category by remember(editing) { mutableStateOf(editing?.category.orEmpty()) }
        var content by remember(editing) { mutableStateOf(editing?.content.orEmpty()) }
        AlertDialog(
            onDismissRequest = {
                showCreateSkillDialog = false
                editingSkill = null
            },
            title = { Text(if (editing == null) "新建机器人技能" else "编辑技能：${editing.name}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("技能名称 (slug/标识)") },
                        placeholder = { Text("例如：daily-briefing") },
                        enabled = editing == null,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text("简介（可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = category,
                        onValueChange = { category = it },
                        label = { Text("分类（可选）") },
                        placeholder = { Text("例如：productivity") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = content,
                        onValueChange = { content = it },
                        label = { Text("SKILL.md 指令内容") },
                        minLines = 4,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank() && content.isNotBlank(),
                    onClick = {
                        onSaveSkill(
                            name.trim(),
                            content,
                            description.trim().takeIf { it.isNotBlank() },
                            category.trim().takeIf { it.isNotBlank() },
                        ) {
                            showCreateSkillDialog = false
                            editingSkill = null
                        }
                    },
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showCreateSkillDialog = false
                    editingSkill = null
                }) { Text("取消") }
            },
        )
    }

    deletingSkill?.let { sk ->
        AlertDialog(
            onDismissRequest = { deletingSkill = null },
            title = { Text("删除技能") },
            text = { Text("确认删除技能「${sk.name}」吗？删除后机器人将不再加载该技能。") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteSkill(sk.name)
                    deletingSkill = null
                }) { Text("删除", color = ext.dangerRed) }
            },
            dismissButton = {
                TextButton(onClick = { deletingSkill = null }) { Text("取消") }
            },
        )
    }
}

private fun activityToneColor(tone: String, ext: com.ombhrum.fabushi.ui.theme.FabushiColors): Color =
    when (tone.lowercase()) {
        "running", "active" -> ext.accent
        "needs_input", "waiting" -> ext.warningOrange
        "failed", "error" -> ext.dangerRed
        else -> ext.onlineGreen
    }

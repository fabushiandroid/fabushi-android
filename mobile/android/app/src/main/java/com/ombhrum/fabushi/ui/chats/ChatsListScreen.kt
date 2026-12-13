package com.ombhrum.fabushi.ui.chats

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ombhrum.fabushi.model.*
import com.ombhrum.fabushi.ui.theme.LocalFabushiColors
import com.ombhrum.fabushi.ui.theme.avatarColorForId
import com.ombhrum.fabushi.viewmodel.ChatsViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class ComposeSheetKind { NONE, MENU, NEW_CHAT, NEW_GROUP, CREATE_BOT }

/**
 * Unified Humans + Bots Chat List (Telegram iOS aesthetic).
 * Clean top bar (`编辑`, `消息` + WS dot, `+` 3-option compose sheet), search bar, filter pills.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatsListScreen(
    viewModel: ChatsViewModel,
    wsStatus: WsConnectionStatus,
    isAuthenticated: Boolean = true,
    onRequestAuth: () -> Unit = {},
    onOpenBotApp: (ChatSummary) -> Unit = {},
    onOpenFlagshipOffline: () -> Unit = {},
    onShowMessage: (String) -> Unit = {},
) {
    val state by viewModel.uiState.collectAsState()
    val ext = LocalFabushiColors.current

    var editMode by remember { mutableStateOf(false) }
    var composeSheet by remember { mutableStateOf(ComposeSheetKind.NONE) }
    var actionTargetChat by remember { mutableStateOf<ChatSummary?>(null) }

    LaunchedEffect(state.openCreateBotRequested) {
        if (state.openCreateBotRequested) {
            composeSheet = ComposeSheetKind.CREATE_BOT
            viewModel.consumeCreateBotSheet()
        }
    }

    LaunchedEffect(state.statusMessage, state.errorMessage) {
        val msg = state.statusMessage ?: state.errorMessage
        if (msg != null) {
            onShowMessage(msg)
            viewModel.clearNotices()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ext.groupedBackground)
            .statusBarsPadding(),
    ) {
        // Telegram iOS Top Bar
        Surface(color = ext.cardSurface, tonalElevation = 0.dp) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (isAuthenticated) {
                        TextButton(onClick = { editMode = !editMode }) {
                            Text(if (editMode) "完成" else "编辑", color = ext.accent)
                        }
                    } else {
                        TextButton(onClick = onRequestAuth) {
                            Text("登录", color = ext.accent, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "消息",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        WsStatusDot(wsStatus)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isAuthenticated) {
                            IconButton(onClick = { viewModel.refresh() }) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = ext.accent)
                            }
                            IconButton(onClick = { composeSheet = ComposeSheetKind.MENU }) {
                                Icon(Icons.Rounded.Add, contentDescription = "新建", tint = ext.accent)
                            }
                        } else {
                            IconButton(onClick = onOpenFlagshipOffline) {
                                Icon(Icons.Rounded.Apps, contentDescription = "全球法布施", tint = ext.accent)
                            }
                        }
                    }
                }

                if (isAuthenticated) {
                    // Search Pill
                    OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = viewModel::updateSearchQuery,
                        placeholder = { Text("搜索聊天、机器人或消息", style = MaterialTheme.typography.bodyMedium) },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = ext.secondaryText) },
                        trailingIcon = if (state.searchQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "清除")
                                }
                            }
                        } else null,
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    )

                    // Folder & Filter Pills (`全部` / `机器人` / `未读` / Custom folders)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = state.selectedFilter == ChatFilter.ALL,
                            onClick = { viewModel.selectFilter(ChatFilter.ALL) },
                            label = { Text("全部") },
                        )
                        FilterChip(
                            selected = state.selectedFilter == ChatFilter.BOTS,
                            onClick = { viewModel.selectFilter(ChatFilter.BOTS) },
                            label = { Text("机器人") },
                        )
                        FilterChip(
                            selected = state.selectedFilter == ChatFilter.UNREAD,
                            onClick = { viewModel.selectFilter(ChatFilter.UNREAD) },
                            label = { Text("未读") },
                        )
                        state.folders.forEach { folder ->
                            FilterChip(
                                selected = state.selectedFilter == ChatFilter.FOLDER &&
                                    state.selectedFolderId == folder.folderId,
                                onClick = { viewModel.selectFilter(ChatFilter.FOLDER, folder.folderId) },
                                label = { Text(folder.title) },
                            )
                        }
                    }
                }
                HorizontalDivider(color = ext.divider)
            }
        }

        if (!isAuthenticated) {
            // Desktop v2.32.0 Guest-First Experience: direct offline Global Fabushi launch + sign-in CTA
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ext.cardSurface,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(ext.accent),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("法", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            }
                            Column {
                                Text("欢迎体验 Fabushi", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text("当前为访客模式，可直接使用离线应用与刷一刷", style = MaterialTheme.typography.bodySmall, color = ext.secondaryText)
                            }
                        }
                        Button(
                            onClick = onRequestAuth,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text("登录 / 注册以同步消息与云端机器人")
                        }
                    }
                }

                Surface(
                    onClick = onOpenFlagshipOffline,
                    shape = RoundedCornerShape(16.dp),
                    color = ext.botBadgeBg,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(ext.accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Public, contentDescription = null, tint = ext.accent, modifier = Modifier.size(26.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("全球法布施 · 内置旗舰应用", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("支持本地 3D 离线运行，无需登录即可打开", style = MaterialTheme.typography.bodySmall, color = ext.secondaryText)
                        }
                        FilledTonalButton(onClick = onOpenFlagshipOffline, shape = RoundedCornerShape(10.dp)) {
                            Text("打开应用")
                        }
                    }
                }
            }
        } else if (state.isRefreshing && state.chats.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            val chats = state.filteredChats
            LazyColumn(
                modifier = Modifier.fillMaxSize().background(ext.cardSurface),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                // Message search hits when searching
                if (state.searchQuery.trim().length >= 2 && state.searchResults.isNotEmpty()) {
                    item(key = "search-header") {
                        Text(
                            text = "消息搜索结果",
                            style = MaterialTheme.typography.labelMedium,
                            color = ext.secondaryText,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    items(state.searchResults, key = { "hit-${it.chatId}-${it.messageId}" }) { hit ->
                        ListItem(
                            headlineContent = { Text(hit.chatTitle.ifBlank { "对话 #${hit.chatId}" }, maxLines = 1) },
                            supportingContent = { Text(hit.text, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.combinedClickable(onClick = { viewModel.openChat(hit.chatId) }),
                        )
                        HorizontalDivider(color = ext.divider, modifier = Modifier.padding(start = 16.dp))
                    }
                }

                if (chats.isEmpty()) {
                    item(key = "empty") {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(40.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("暂无会话", style = MaterialTheme.typography.titleMedium, color = ext.secondaryText)
                            Button(onClick = { composeSheet = ComposeSheetKind.MENU }) {
                                Text("发起新对话或创建机器人")
                            }
                            OutlinedButton(onClick = onOpenFlagshipOffline) {
                                Text("打开「全球法布施」离线应用")
                            }
                        }
                    }
                } else {
                    items(chats, key = { it.chatId }) { chat ->
                        ChatRow(
                            chat = chat,
                            editMode = editMode,
                            onClick = { viewModel.openChat(chat.chatId) },
                            onLongClick = { actionTargetChat = chat },
                            onOpenApp = if (chat.canOpenApp) ({ onOpenBotApp(chat) }) else null,
                            onDelete = { viewModel.deleteChat(chat.chatId) },
                        )
                        HorizontalDivider(color = ext.divider, modifier = Modifier.padding(start = 74.dp))
                    }
                }
            }
        }
    }

    // Long-press quick actions sheet
    actionTargetChat?.let { target ->
        ModalBottomSheet(onDismissRequest = { actionTargetChat = null }) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                Text(
                    text = target.title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                if (target.canOpenApp) {
                    ListItem(
                        headlineContent = { Text(target.openAppLabel, color = ext.accent, fontWeight = FontWeight.SemiBold) },
                        leadingContent = { Icon(Icons.Rounded.Apps, contentDescription = null, tint = ext.accent) },
                        modifier = Modifier.combinedClickable(onClick = {
                            actionTargetChat = null
                            onOpenBotApp(target)
                        }),
                    )
                }
                ListItem(
                    headlineContent = { Text(if (target.isPinned) "取消置顶" else "置顶对话") },
                    leadingContent = { Icon(Icons.Rounded.Star, contentDescription = null) },
                    modifier = Modifier.combinedClickable(onClick = {
                        viewModel.togglePinChat(target.chatId, !target.isPinned)
                        actionTargetChat = null
                    }),
                )
                ListItem(
                    headlineContent = { Text(if (target.isMuted) "取消静音" else "静音通知") },
                    leadingContent = { Icon(Icons.Rounded.Notifications, contentDescription = null) },
                    modifier = Modifier.combinedClickable(onClick = {
                        viewModel.toggleMuteChat(target.chatId, !target.isMuted)
                        actionTargetChat = null
                    }),
                )
                ListItem(
                    headlineContent = { Text("清空聊天记录") },
                    leadingContent = { Icon(Icons.Rounded.Clear, contentDescription = null) },
                    modifier = Modifier.combinedClickable(onClick = {
                        viewModel.clearHistory(target.chatId)
                        actionTargetChat = null
                    }),
                )
                ListItem(
                    headlineContent = { Text("删除对话", color = ext.dangerRed) },
                    leadingContent = { Icon(Icons.Rounded.Delete, contentDescription = null, tint = ext.dangerRed) },
                    modifier = Modifier.combinedClickable(onClick = {
                        viewModel.deleteChat(target.chatId)
                        actionTargetChat = null
                    }),
                )
            }
        }
    }

    // Clean 3-option Compose Sheet + Focused Creators
    when (composeSheet) {
        ComposeSheetKind.MENU -> {
            ModalBottomSheet(onDismissRequest = { composeSheet = ComposeSheetKind.NONE }) {
                Column(modifier = Modifier.padding(bottom = 28.dp)) {
                    Text(
                        text = "新建",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    )
                    ListItem(
                        headlineContent = { Text("发起聊天 / 联系人") },
                        supportingContent = { Text("通过用户名发起私聊或从联系人选择") },
                        leadingContent = { Icon(Icons.Rounded.Person, contentDescription = null, tint = ext.accent) },
                        modifier = Modifier.combinedClickable(onClick = { composeSheet = ComposeSheetKind.NEW_CHAT }),
                    )
                    ListItem(
                        headlineContent = { Text("新建群组") },
                        supportingContent = { Text("与好友和机器人共同协作") },
                        leadingContent = { Icon(Icons.Rounded.Face, contentDescription = null, tint = ext.accent) },
                        modifier = Modifier.combinedClickable(onClick = { composeSheet = ComposeSheetKind.NEW_GROUP }),
                    )
                    ListItem(
                        headlineContent = { Text("创建机器人") },
                        supportingContent = { Text("创建专属 Fabushi AI 智能体") },
                        leadingContent = { Icon(Icons.Rounded.Build, contentDescription = null, tint = ext.accent) },
                        modifier = Modifier.combinedClickable(onClick = { composeSheet = ComposeSheetKind.CREATE_BOT }),
                    )
                }
            }
        }
        ComposeSheetKind.NEW_CHAT -> {
            NewDirectChatSheet(
                contacts = state.contacts,
                onDismiss = { composeSheet = ComposeSheetKind.NONE },
                onStartChat = { query ->
                    composeSheet = ComposeSheetKind.NONE
                    viewModel.createDirectChat(query)
                },
            )
        }
        ComposeSheetKind.NEW_GROUP -> {
            NewGroupSheet(
                contacts = state.contacts,
                onDismiss = { composeSheet = ComposeSheetKind.NONE },
                onCreate = { title, members, isChannel ->
                    composeSheet = ComposeSheetKind.NONE
                    viewModel.createGroupChat(title, members, isChannel)
                },
            )
        }
        ComposeSheetKind.CREATE_BOT -> {
            CreateBotSheet(
                models = state.models,
                onDismiss = { composeSheet = ComposeSheetKind.NONE },
                onCreateManual = { username, name, desc, model ->
                    composeSheet = ComposeSheetKind.NONE
                    viewModel.createBot(username, name, desc, model)
                },
                onCreateFromNl = { prompt ->
                    composeSheet = ComposeSheetKind.NONE
                    viewModel.createBotFromNl(prompt)
                },
            )
        }
        ComposeSheetKind.NONE -> Unit
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRow(
    chat: ChatSummary,
    editMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onOpenApp: (() -> Unit)? = null,
    onDelete: () -> Unit,
) {
    val ext = LocalFabushiColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (editMode) {
            IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = ext.dangerRed)
            }
            Spacer(Modifier.width(6.dp))
        }
        Box(
            modifier = Modifier
                .size(50.dp)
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
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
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
                    Text(
                        text = chat.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (chat.isBot) {
                        Surface(
                            color = ext.botBadgeBg,
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = "BOT",
                                style = MaterialTheme.typography.labelSmall,
                                color = ext.botBadgeText,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                    if (chat.isMuted) {
                        Text("🔇", style = MaterialTheme.typography.labelSmall)
                    }
                }
                Text(
                    text = formatShortTime(chat.updatedAtMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = ext.secondaryText,
                )
            }
            Spacer(Modifier.height(3.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val preview = when {
                    !chat.draftText.isNullOrBlank() -> "草稿: ${chat.draftText}"
                    chat.lastMessage.isNotBlank() -> chat.lastMessage
                    chat.isBot -> "点击开始与机器人对话"
                    else -> "暂无消息"
                }
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (!chat.draftText.isNullOrBlank()) ext.dangerRed else ext.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (onOpenApp != null && !editMode) {
                        Surface(
                            onClick = onOpenApp,
                            color = ext.accent.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(
                                text = if (chat.openAppLabel.length <= 4) chat.openAppLabel else "打开",
                                style = MaterialTheme.typography.labelSmall,
                                color = ext.accent,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    if (chat.isPinned) {
                        Icon(
                            Icons.Rounded.Star,
                            contentDescription = "已置顶",
                            tint = ext.secondaryText,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    if (chat.unreadCount > 0) {
                        Surface(
                            color = if (chat.isMuted) ext.secondaryText else ext.accent,
                            shape = CircleShape,
                        ) {
                            Text(
                                text = if (chat.unreadCount > 99) "99+" else chat.unreadCount.toString(),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WsStatusDot(status: WsConnectionStatus) {
    val ext = LocalFabushiColors.current
    val color = when (status) {
        WsConnectionStatus.CONNECTED -> ext.onlineGreen
        WsConnectionStatus.CONNECTING, WsConnectionStatus.RECONNECTING -> ext.warningOrange
        WsConnectionStatus.DISCONNECTED -> ext.secondaryText
    }
    Box(
        modifier = Modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(color),
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun NewDirectChatSheet(
    contacts: List<ContactSummary>,
    onDismiss: () -> Unit,
    onStartChat: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("发起聊天 / 联系人", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("输入 @用户名") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { onStartChat(query) }, enabled = query.isNotBlank()) {
                    Text("开始")
                }
            }
            if (contacts.isNotEmpty()) {
                Text("联系人", style = MaterialTheme.typography.labelMedium, color = LocalFabushiColors.current.secondaryText)
                contacts.take(12).forEach { contact ->
                    ListItem(
                        headlineContent = { Text(contact.displayName) },
                        supportingContent = { if (contact.username.isNotBlank()) Text("@${contact.username}") },
                        modifier = Modifier.combinedClickable(onClick = {
                            onStartChat(contact.username.ifBlank { contact.userId.toString() })
                        }),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewGroupSheet(
    contacts: List<ContactSummary>,
    onDismiss: () -> Unit,
    onCreate: (String, List<Long>, Boolean) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var isChannel by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<Long>() }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("新建群组", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("群组名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("创建为广播频道")
                Switch(checked = isChannel, onCheckedChange = { isChannel = it })
            }
            contacts.take(10).forEach { contact ->
                val checked = contact.userId in selected
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(contact.displayName)
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { if (it) selected += contact.userId else selected -= contact.userId },
                    )
                }
            }
            Button(
                onClick = { onCreate(title, selected.toList(), isChannel) },
                enabled = title.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("创建")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreateBotSheet(
    models: List<ModelOption>,
    onDismiss: () -> Unit,
    onCreateManual: (String, String, String, String?) -> Unit,
    onCreateFromNl: (String) -> Unit,
) {
    var useNaturalLanguage by remember { mutableStateOf(true) }
    var prompt by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var selectedModel by remember { mutableStateOf(models.firstOrNull()?.id) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("创建 Fabushi 机器人", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = useNaturalLanguage, onClick = { useNaturalLanguage = true }, label = { Text("一句话创建") })
                FilterChip(selected = !useNaturalLanguage, onClick = { useNaturalLanguage = false }, label = { Text("手动配置") })
            }
            if (useNaturalLanguage) {
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("描述你想要的机器人能力与人设") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { onCreateFromNl(prompt) },
                    enabled = prompt.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("智能创建")
                }
            } else {
                OutlinedTextField(value = displayName, onValueChange = { displayName = it }, label = { Text("显示名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("用户名 (如 my_helper_bot)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("人设与说明") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                if (models.isNotEmpty()) {
                    Text("默认模型: ${selectedModel ?: "跟随平台默认"}", style = MaterialTheme.typography.bodySmall)
                }
                Button(
                    onClick = { onCreateManual(username, displayName, description, selectedModel) },
                    enabled = username.isNotBlank() && displayName.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("创建机器人")
                }
            }
        }
    }
}

private fun formatShortTime(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    return fmt.format(Date(epochMs))
}

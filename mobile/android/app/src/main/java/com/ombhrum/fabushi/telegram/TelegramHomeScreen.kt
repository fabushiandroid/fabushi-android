package com.ombhrum.fabushi.telegram

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ombhrum.fabushi.ConversationKind
import kotlin.math.roundToInt

private val HOME_BUSY_BOT_STATES = setOf(
    "thinking", "writing", "running", "tool", "tool_running", "running_tool",
    "streaming", "routine_running", "searching", "browsing", "coding",
    "generating", "working", "executing", "planning", "compacting",
)

/**
 * Authentic Telegram iOS Home Screen (`v2.8.0` Spec R10):
 * - Calm 3-row frosted header: 48dp centered nav bar (`Edit` | `Chats`/live sync | `Compose`),
 *   36dp rounded iOS search pill, and horizontal underline folder tabs (extra filters tucked cleanly)
 * - Unified chronological chat list: crisp pinned rows at top (`pinnedRowBg` + angled pin icon)
 *   followed by regular chats in recency order and collapsible Archived at bottom
 * - 74dp Telegram iOS rows: 56dp avatar, outgoing `✓/✓✓` before tabular timestamp, muted glyph
 *   beside title, single right-aligned unread pill, 78dp text-aligned hairline divider, and smooth
 *   Telegram iOS swipe-to-reveal action buttons (Left: Mute/Delete/Archive; Right: Read/Pin)
 * - Calm skeleton loading state while initial sync hydrates (`isRefreshingChats && chats.isEmpty()`)
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun TelegramHomeScreen(
    state: TelegramUiState,
    onSelectFolder: (String) -> Unit,
    onToggleArchiveExpanded: () -> Unit,
    onGlobalSearchChange: (Boolean, String, GlobalSearchFilter) -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenChatAtMessage: (chatId: String, messageId: String) -> Unit = { cid, _ -> onOpenChat(cid) },
    onToggleSelectChat: (String) -> Unit,
    onClearSelection: () -> Unit,
    onTogglePinChat: (String) -> Unit,
    onToggleArchiveChat: (String) -> Unit,
    onToggleMuteChat: (String) -> Unit,
    onToggleUnreadChat: (String) -> Unit,
    onDeleteChat: (String) -> Unit,
    onCreateDialogKind: (ConversationKind) -> Unit,
    onOpenBotFather: () -> Unit,
    onAddContactByUsername: (String) -> Unit,
    onLockAppNow: () -> Unit,
    onRefreshChats: () -> Unit,
    onOpenWorkspaceDrawer: () -> Unit = {},
    onSwitchAccount: (String) -> Unit = {},
    onAddAccount: (displayName: String, phone: String, username: String) -> Unit = { _, _, _ -> },
    onOpenStory: (String) -> Unit = {},
    onSelectSavedTagFilter: (String?) -> Unit = {},
    onDeleteSavedTag: (String) -> Unit = {},
    onOpenFappCatalog: (() -> Unit)? = null,
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val reducedMotion = state.themeSettings.chatDetails.reducedMotion

    var editMode by remember { mutableStateOf(false) }
    var showComposeSheet by remember { mutableStateOf(false) }
    var showFiltersSheet by remember { mutableStateOf(false) }
    var showAccountSwitcher by remember { mutableStateOf(false) }
    var showAddContactDialog by remember { mutableStateOf(false) }
    var addContactInput by remember { mutableStateOf("") }
    var attentionFilter by remember { mutableStateOf("all") } // "all" | "waiting" | "running"
    var openSwipeChatId by remember { mutableStateOf<String?>(null) }

    val selectedTab = remember(state.folderTabs, state.selectedFolderId) {
        state.folderTabs.firstOrNull { it.id == state.selectedFolderId } ?: state.folderTabs.firstOrNull()
    }

    val nonArchivedChats = remember(state.chats, selectedTab, attentionFilter) {
        state.chats.filter { ch ->
            if (ch.isArchived) return@filter false
            if (selectedTab != null && !TelegramFolderFilter.matches(selectedTab, ch)) return@filter false
            val st = ch.botExecutionState.trim().lowercase()
            when (attentionFilter) {
                "waiting" -> st in setOf("awaiting_approval", "blocked", "needs_action")
                "running" -> st in HOME_BUSY_BOT_STATES
                else -> true
            }
        }
    }
    val archivedChats = remember(state.chats) { state.chats.filter { it.isArchived } }
    val pinnedChats = remember(nonArchivedChats) { nonArchivedChats.filter { it.isPinned } }
    val regularChats = remember(nonArchivedChats) { nonArchivedChats.filterNot { it.isPinned } }

    // Search results merging local chats + server search results + cached messages
    val searchQuery = state.globalSearchQuery.trim()
    val matchedChats = remember(state.chats, searchQuery, state.globalSearchFilter) {
        if (searchQuery.isBlank() || state.globalSearchFilter != GlobalSearchFilter.CHATS) emptyList()
        else state.chats.filter {
            it.title.contains(searchQuery, ignoreCase = true) ||
                it.preview.contains(searchQuery, ignoreCase = true) ||
                (it.username?.contains(searchQuery, ignoreCase = true) == true)
        }
    }
    val matchedMessages = remember(state.serverSearchResults, state.messagesByChat, searchQuery, state.globalSearchFilter) {
        if (searchQuery.isBlank()) emptyList()
        else {
            val combined = LinkedHashMap<String, TelegramMessageItem>()
            state.serverSearchResults.forEach { combined["${it.conversationId}:${it.id}"] = it }
            state.messagesByChat.values.flatten()
                .filter { msg ->
                    msg.text.contains(searchQuery, ignoreCase = true) ||
                        (msg.mediaFileName?.contains(searchQuery, ignoreCase = true) == true)
                }
                .forEach { combined.putIfAbsent("${it.conversationId}:${it.id}", it) }
            combined.values.filter { msg -> matchesGlobalSearchFilter(msg, state.globalSearchFilter) }
        }
    }

    val isSelecting = editMode || state.selectedChatIds.isNotEmpty()
    val hasActiveBackdrop = state.themeSettings.hasActiveBackdrop
    val hasBots = remember(state.chats) { state.chats.any { it.isBot && !it.isArchived } }
    val hasExtraFilters = hasBots || state.savedTags.isNotEmpty() || onOpenFappCatalog != null
    val hasActiveFilterPill = attentionFilter != "all" || !state.activeSavedTagFilter.isNullOrBlank()

    // Live Telegram iOS nav title status (Updating… / Connecting… / Offline)
    val navSyncStatus = remember(
        state.syncBannerText,
        state.isRefreshingChats,
        state.offlineLocalMode,
        state.serverWsConnected,
        state.isAuthenticated,
        strings.isEnglish,
    ) {
        when {
            !state.syncBannerText.isNullOrBlank() -> state.syncBannerText
            state.isRefreshingChats -> if (strings.isEnglish) "Updating…" else "同步中…"
            state.offlineLocalMode -> if (strings.isEnglish) "Offline Mode" else "离线模式"
            state.isAuthenticated && !state.serverWsConnected -> if (strings.isEnglish) "Connecting…" else "连接中…"
            else -> null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.appBackground)
            .testTag("telegram-home-screen"),
    ) {
        if (hasActiveBackdrop) {
            OpenBotBackdropLayer(
                scene = state.themeSettings.backdropScene,
                isDark = palette.isDark,
                strength = state.themeSettings.boundedBackdropStrength,
                animated = state.themeSettings.animationsEnabled && !reducedMotion,
            )
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // =================================================================
            // Calm 3-Row Telegram iOS Translucent Header
            // =================================================================
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (hasActiveBackdrop) Color.Transparent else palette.frostedBarBg)
                    .statusBarsPadding(),
            ) {
                // Row 1: 48dp Centered Telegram iOS Navigation Bar
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(horizontal = 10.dp),
                ) {
                    // Left: Compact Workspace Drawer + Borderless Edit
                    Row(
                        modifier = Modifier.align(Alignment.CenterStart),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onOpenWorkspaceDrawer)
                                .testTag("home-workspace-drawer-button"),
                            contentAlignment = Alignment.Center,
                        ) {
                            TelegramIcon(TelegramGlyph.HAMBURGER, tint = palette.topBarActionColor, size = 19.dp)
                        }
                        Text(
                            text = if (isSelecting) strings.done else strings.edit,
                            color = palette.topBarActionColor,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Normal,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    if (isSelecting) {
                                        editMode = false
                                        onClearSelection()
                                    } else {
                                        openSwipeChatId = null
                                        editMode = true
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 5.dp),
                        )
                    }

                    // Center: Bold "Chats" / "信息" or Animated Live Sync Status
                    Row(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 96.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (navSyncStatus != null && (state.isRefreshingChats || (state.isAuthenticated && !state.serverWsConnected))) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                color = palette.topBarActionColor,
                                strokeWidth = 1.8.dp,
                            )
                        }
                        Text(
                            text = navSyncStatus ?: if (strings.isEnglish) "Chats" else strings.tabMessages,
                            style = TelegramTypography.navTitle,
                            color = palette.topBarContent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Right: Optional Lock + Compact Filter/Apps + Compose
                    Row(
                        modifier = Modifier.align(Alignment.CenterEnd),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (state.passcodeConfigured) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onLockAppNow),
                                contentAlignment = Alignment.Center,
                            ) {
                                TelegramIcon(TelegramGlyph.LOCK_OPEN, tint = palette.topBarActionColor, size = 18.dp)
                            }
                        }
                        if (hasExtraFilters) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .clickable { showFiltersSheet = true }
                                    .testTag("home-filters-button"),
                                contentAlignment = Alignment.Center,
                            ) {
                                TelegramIcon(
                                    glyph = TelegramGlyph.MINI_APP_GRID,
                                    tint = if (hasActiveFilterPill) palette.primaryAccent else palette.topBarActionColor,
                                    size = 18.dp,
                                    filled = hasActiveFilterPill,
                                )
                                if (hasActiveFilterPill) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = (-5).dp, y = 5.dp)
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(palette.primaryAccent),
                                    )
                                }
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable { showComposeSheet = true }
                                .testTag("home-compose-button"),
                            contentAlignment = Alignment.Center,
                        ) {
                            TelegramIcon(TelegramGlyph.COMPOSE_SQUARE_PEN, tint = palette.topBarActionColor, size = 20.dp)
                        }
                    }
                }

                // Row 2: Compact 36dp Telegram iOS Search Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.inputBg)
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            TelegramIcon(TelegramGlyph.SEARCH, tint = palette.hintText, size = 15.dp)
                            Spacer(Modifier.width(7.dp))
                            Box(modifier = Modifier.weight(1f)) {
                                if (state.globalSearchQuery.isEmpty()) {
                                    Text(
                                        text = strings.searchPlaceholder,
                                        color = palette.hintText,
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                BasicTextField(
                                    value = state.globalSearchQuery,
                                    onValueChange = { q ->
                                        onGlobalSearchChange(q.isNotBlank() || state.globalSearchActive, q, state.globalSearchFilter)
                                    },
                                    singleLine = true,
                                    textStyle = TextStyle(color = palette.primaryText, fontSize = 15.sp),
                                    cursorBrush = SolidColor(palette.searchCursorColor),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (state.globalSearchQuery.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(palette.hintText.copy(alpha = 0.25f))
                                        .clickable { onGlobalSearchChange(true, "", state.globalSearchFilter) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TelegramIcon(TelegramGlyph.CLOSE, tint = palette.primaryText, size = 11.dp)
                                }
                            }
                        }
                    }
                    AnimatedVisibility(visible = state.globalSearchActive || state.globalSearchQuery.isNotEmpty()) {
                        Text(
                            text = strings.cancel,
                            color = palette.topBarActionColor,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Normal,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onGlobalSearchChange(false, "", GlobalSearchFilter.CHATS) }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                        )
                    }
                }

                // Row 3: Authentic Telegram iOS Horizontal Underline Folder Tabs (or Search Filter Tabs)
                if (state.globalSearchActive) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        items(GlobalSearchFilter.entries) { filter ->
                            val selected = filter == state.globalSearchFilter
                            TelegramUnderlineTab(
                                label = if (strings.isEnglish) filter.labelEn else filter.label,
                                badgeCount = 0,
                                selected = selected,
                                onClick = { onGlobalSearchChange(true, state.globalSearchQuery, filter) },
                            )
                        }
                    }
                } else if (state.folderTabs.size > 1) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        items(state.folderTabs, key = { it.id }) { folder ->
                            val selected = folder.id == state.selectedFolderId
                            val unreadInFolder = remember(state.chats, folder) {
                                state.chats.count { ch ->
                                    !ch.isArchived &&
                                        TelegramFolderFilter.matches(folder, ch) &&
                                        (ch.unreadCount > 0 || ch.markedUnread)
                                }
                            }
                            TelegramUnderlineTab(
                                label = localizeFolderTabTitle(folder, strings.isEnglish),
                                badgeCount = if (folder.id == "all") 0 else unreadInFolder,
                                selected = selected,
                                onClick = { onSelectFolder(folder.id) },
                            )
                        }
                    }
                }

                // Single unobtrusive active-filter pill ONLY when user explicitly enabled a filter
                if (hasActiveFilterPill && !state.globalSearchActive) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (attentionFilter != "all") {
                            ActiveFilterChip(
                                label = if (attentionFilter == "waiting") {
                                    if (strings.isEnglish) "Waiting for you" else "等你处理"
                                } else {
                                    if (strings.isEnglish) "Active Bots" else "执行中"
                                },
                                onClear = { attentionFilter = "all" },
                            )
                        }
                        if (!state.activeSavedTagFilter.isNullOrBlank()) {
                            ActiveFilterChip(
                                label = "#${state.activeSavedTagFilter}",
                                onClear = { onSelectSavedTagFilter(null) },
                            )
                        }
                    }
                }
            }

            // Bulk Selection Action Bar (clean frosted Telegram iOS edit toolbar)
            if (state.selectedChatIds.isNotEmpty()) {
                val selectedChats = state.selectedChatIds.mapNotNull { id ->
                    state.chats.firstOrNull { it.id == id }
                }
                val unreadSelectedIds = selectedChats
                    .filter { it.unreadCount > 0 || it.markedUnread }
                    .map { it.id }
                val bulkReadLabel = if (unreadSelectedIds.isNotEmpty() || selectedChats.isEmpty()) {
                    strings.markReadAction
                } else {
                    strings.markUnreadAction
                }
                val compactButtonPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                val compactButtonMod = Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 36.dp)

                Surface(
                    color = palette.frostedBarBg,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (strings.isEnglish) "${state.selectedChatIds.size} selected" else "已选 ${state.selectedChatIds.size} 项",
                            color = palette.primaryText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(8.dp))
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = {
                                    state.selectedChatIds.toList().forEach(onTogglePinChat)
                                    onClearSelection()
                                    editMode = false
                                },
                                contentPadding = compactButtonPadding,
                                modifier = compactButtonMod,
                            ) { Text(strings.pinAction, color = palette.topBarActionColor, fontSize = 12.sp, maxLines = 1) }
                            TextButton(
                                onClick = {
                                    state.selectedChatIds.toList().forEach(onToggleMuteChat)
                                    onClearSelection()
                                    editMode = false
                                },
                                contentPadding = compactButtonPadding,
                                modifier = compactButtonMod,
                            ) { Text(strings.muteAction, color = palette.topBarActionColor, fontSize = 12.sp, maxLines = 1) }
                            TextButton(
                                onClick = {
                                    val targets = unreadSelectedIds.ifEmpty { state.selectedChatIds.toList() }
                                    targets.forEach(onToggleUnreadChat)
                                    onClearSelection()
                                    editMode = false
                                },
                                contentPadding = compactButtonPadding,
                                modifier = compactButtonMod,
                            ) { Text(bulkReadLabel, color = palette.topBarActionColor, fontSize = 12.sp, maxLines = 1) }
                            TextButton(
                                onClick = {
                                    state.selectedChatIds.toList().forEach(onToggleArchiveChat)
                                    onClearSelection()
                                    editMode = false
                                },
                                contentPadding = compactButtonPadding,
                                modifier = compactButtonMod,
                            ) { Text(strings.archiveAction, color = palette.topBarActionColor, fontSize = 12.sp, maxLines = 1) }
                            TextButton(
                                onClick = {
                                    state.selectedChatIds.toList().forEach(onDeleteChat)
                                    onClearSelection()
                                    editMode = false
                                },
                                contentPadding = compactButtonPadding,
                                modifier = compactButtonMod,
                            ) { Text(strings.delete, color = palette.destructiveRed, fontSize = 12.sp, maxLines = 1) }
                        }
                    }
                }
            }

            if (!hasActiveBackdrop) {
                TelegramHairlineDivider(color = palette.frostedBarDivider)
            }

            // Main Content Surface
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                shape = if (hasActiveBackdrop) RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp) else RoundedCornerShape(0.dp),
                color = if (hasActiveBackdrop) palette.sheetBg.copy(alpha = 0.94f) else palette.appBackground,
            ) {
                if (state.globalSearchActive && searchQuery.isNotBlank()) {
                    // Global Search Results
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 6.dp),
                    ) {
                        if (matchedChats.isNotEmpty()) {
                            item {
                                Text(
                                    text = if (strings.isEnglish) "CHATS (${matchedChats.size})" else "匹配的对话 (${matchedChats.size})",
                                    style = TelegramTypography.sectionHeader,
                                    color = palette.secondaryText,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                )
                            }
                            items(matchedChats, key = { "search-chat-${it.id}" }) { chat ->
                                TelegramChatListRow(
                                    chat = chat,
                                    lastMessage = state.messagesByChat[chat.id]?.lastOrNull(),
                                    isEditMode = false,
                                    isSelected = false,
                                    isPinnedStyle = false,
                                    searchHighlight = searchQuery,
                                    reducedMotion = reducedMotion,
                                    onClick = { onOpenChat(chat.id) },
                                    onLongClick = {},
                                )
                                TelegramHairlineDivider(Modifier.padding(start = 78.dp))
                            }
                        }

                        if (matchedMessages.isNotEmpty()) {
                            item {
                                Text(
                                    text = if (strings.isEnglish) "MESSAGES (${matchedMessages.size})" else "消息 (${matchedMessages.size})",
                                    style = TelegramTypography.sectionHeader,
                                    color = palette.secondaryText,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                            items(matchedMessages, key = { "search-msg-${it.conversationId}-${it.id}" }) { msg ->
                                val chatTitle = state.chats.firstOrNull { it.id == msg.conversationId }?.title ?: msg.senderName
                                val highlightedMsgText = remember(msg.text, searchQuery, palette.isDark) {
                                    applySearchHighlight(AnnotatedString(msg.text), searchQuery, palette.isDark)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenChatAtMessage(msg.conversationId, msg.id) }
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = chatTitle,
                                                style = TelegramTypography.rowTitle,
                                                color = palette.primaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (msg.contentType != "text") {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = palette.inputBg,
                                                    modifier = Modifier.padding(horizontal = 6.dp),
                                                ) {
                                                    Text(
                                                        text = msg.contentType.uppercase(),
                                                        color = palette.primaryAccent,
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                                    )
                                                }
                                            }
                                            Text(
                                                text = msg.time,
                                                style = TelegramTypography.metaTimestamp,
                                                color = palette.secondaryText,
                                            )
                                        }
                                        Text(
                                            text = highlightedMsgText,
                                            style = TelegramTypography.rowPreview,
                                            color = palette.secondaryText,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                TelegramHairlineDivider(Modifier.padding(start = 16.dp))
                            }
                        }

                        if (matchedChats.isEmpty() && matchedMessages.isEmpty()) {
                            item {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(40.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = if (strings.isEnglish) "No results for \"$searchQuery\"" else "未找到与“$searchQuery”匹配的对话或消息",
                                        style = TelegramTypography.rowTitle,
                                        color = palette.primaryText,
                                    )
                                    Text(
                                        text = if (strings.isEnglish) "Try switching the filter tab above or searching a shorter keyword." else "可尝试切换上方筛选标签或缩短关键词",
                                        style = TelegramTypography.rowPreview,
                                        color = palette.secondaryText,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // Unified Chronological Telegram iOS Conversation List
                    PullToRefreshBox(
                        isRefreshing = state.isRefreshingChats,
                        onRefresh = onRefreshChats,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("telegram-chat-list"),
                        ) {
                            // 0. Server-Backed Stories Strip (only when stories exist — zero fake stories)
                            if (state.stories.isNotEmpty()) {
                                item(key = "home-stories-strip") {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("home-stories-strip"),
                                    ) {
                                        items(state.stories, key = { "story-${it.id}" }) { story ->
                                            Column(
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                                modifier = Modifier
                                                    .width(64.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .clickable { onOpenStory(story.id) }
                                                    .testTag("home-story-${story.id}"),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(56.dp)
                                                        .clip(CircleShape)
                                                        .border(
                                                            width = 2.dp,
                                                            color = if (story.viewed) palette.groupedBorder else palette.primaryAccent,
                                                            shape = CircleShape,
                                                        )
                                                        .padding(3.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    FlowerFruitPlushAvatar(
                                                        seed = story.avatarSeed.ifBlank { story.authorId },
                                                        size = 48.dp,
                                                        isDark = palette.isDark,
                                                        reducedMotion = reducedMotion,
                                                    )
                                                }
                                                Text(
                                                    text = story.authorName,
                                                    color = palette.primaryText,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                    TelegramHairlineDivider()
                                }
                            }

                            // 1. Calm Shimmer Loading Skeleton while initial sync hydrates
                            if (state.isRefreshingChats && nonArchivedChats.isEmpty() && archivedChats.isEmpty()) {
                                items(7, key = { "skeleton-row-$it" }) { idx ->
                                    TelegramChatRowSkeleton(reducedMotion = reducedMotion)
                                    if (idx < 6) {
                                        TelegramHairlineDivider(Modifier.padding(start = 78.dp))
                                    }
                                }
                            } else if (nonArchivedChats.isEmpty() && archivedChats.isEmpty()) {
                                // 2. Empty Chats State (only shown once sync is settled!)
                                item(key = "empty-chats") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 32.dp, vertical = 72.dp)
                                            .testTag("telegram-empty-chats-state"),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(68.dp)
                                                .clip(CircleShape)
                                                .background(palette.primaryAccent.copy(alpha = 0.12f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            TelegramIcon(
                                                glyph = TelegramGlyph.CHAT_BUBBLE,
                                                tint = palette.primaryAccent,
                                                size = 32.dp,
                                                filled = true,
                                            )
                                        }
                                        Text(
                                            text = strings.noChatsTitle,
                                            style = TelegramTypography.navTitle,
                                            color = palette.primaryText,
                                        )
                                        Text(
                                            text = strings.noChatsSubtitle,
                                            style = TelegramTypography.rowPreview,
                                            color = palette.secondaryText,
                                            textAlign = TextAlign.Center,
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Button(
                                            onClick = { showComposeSheet = true },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = palette.primaryAccent,
                                                contentColor = Color.White,
                                            ),
                                            shape = RoundedCornerShape(12.dp),
                                        ) {
                                            Text(strings.composeTitle, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            } else {
                                // 3. Pinned Chat Rows (crisp Telegram iOS pinned rows at top with subtle tint)
                                if (pinnedChats.isNotEmpty()) {
                                    items(pinnedChats, key = { "pin-${it.id}" }) { chat ->
                                        val isLastPinned = chat.id == pinnedChats.last().id
                                        SwipeableTelegramChatRow(
                                            chat = chat,
                                            lastMessage = state.messagesByChat[chat.id]?.lastOrNull(),
                                            isEditMode = isSelecting,
                                            isSelected = chat.id in state.selectedChatIds,
                                            isPinnedStyle = true,
                                            isSwipeOpen = openSwipeChatId == chat.id,
                                            reducedMotion = reducedMotion,
                                            onDragStarted = {
                                                if (openSwipeChatId != null && openSwipeChatId != chat.id) {
                                                    openSwipeChatId = null
                                                }
                                            },
                                            onSwipeStateChange = { open ->
                                                openSwipeChatId = if (open) chat.id else if (openSwipeChatId == chat.id) null else openSwipeChatId
                                            },
                                            onClick = {
                                                if (openSwipeChatId != null) {
                                                    openSwipeChatId = null
                                                } else if (isSelecting) {
                                                    onToggleSelectChat(chat.id)
                                                } else {
                                                    onOpenChat(chat.id)
                                                }
                                            },
                                            onLongClick = {
                                                openSwipeChatId = null
                                                onToggleSelectChat(chat.id)
                                            },
                                            onToggleRead = { onToggleUnreadChat(chat.id) },
                                            onTogglePin = { onTogglePinChat(chat.id) },
                                            onToggleMute = { onToggleMuteChat(chat.id) },
                                            onToggleArchive = { onToggleArchiveChat(chat.id) },
                                            onDelete = { onDeleteChat(chat.id) },
                                        )
                                        TelegramHairlineDivider(
                                            modifier = if (isLastPinned && regularChats.isNotEmpty()) Modifier else Modifier.padding(start = 78.dp),
                                        )
                                    }
                                }

                                // 4. Regular Chronological Chat Rows
                                items(regularChats, key = { it.id }) { chat ->
                                    SwipeableTelegramChatRow(
                                        chat = chat,
                                        lastMessage = state.messagesByChat[chat.id]?.lastOrNull(),
                                        isEditMode = isSelecting,
                                        isSelected = chat.id in state.selectedChatIds,
                                        isPinnedStyle = false,
                                        isSwipeOpen = openSwipeChatId == chat.id,
                                        reducedMotion = reducedMotion,
                                        onDragStarted = {
                                            if (openSwipeChatId != null && openSwipeChatId != chat.id) {
                                                openSwipeChatId = null
                                            }
                                        },
                                        onSwipeStateChange = { open ->
                                            openSwipeChatId = if (open) chat.id else if (openSwipeChatId == chat.id) null else openSwipeChatId
                                        },
                                        onClick = {
                                            if (openSwipeChatId != null) {
                                                openSwipeChatId = null
                                            } else if (isSelecting) {
                                                onToggleSelectChat(chat.id)
                                            } else {
                                                onOpenChat(chat.id)
                                            }
                                        },
                                        onLongClick = {
                                            openSwipeChatId = null
                                            onToggleSelectChat(chat.id)
                                        },
                                        onToggleRead = { onToggleUnreadChat(chat.id) },
                                        onTogglePin = { onTogglePinChat(chat.id) },
                                        onToggleMute = { onToggleMuteChat(chat.id) },
                                        onToggleArchive = { onToggleArchiveChat(chat.id) },
                                        onDelete = { onDeleteChat(chat.id) },
                                    )
                                    TelegramHairlineDivider(Modifier.padding(start = 78.dp))
                                }
                            }

                            // 5. Collapsible Archived Chats at Bottom
                            if (archivedChats.isNotEmpty()) {
                                item(key = "archived-header") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(64.dp)
                                            .clickable(onClick = onToggleArchiveExpanded)
                                            .padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(50.dp)
                                                .clip(CircleShape)
                                                .background(palette.swipeArchiveBg.copy(alpha = 0.22f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            TelegramIcon(
                                                glyph = TelegramGlyph.ARCHIVE,
                                                tint = palette.secondaryText,
                                                size = 22.dp,
                                                filled = true,
                                            )
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Text(
                                            text = if (strings.isEnglish) "Archived Chats" else "已归档对话",
                                            style = TelegramTypography.rowTitle,
                                            color = palette.primaryText,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Box(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(palette.unreadBadgeMuted)
                                                .padding(horizontal = 7.dp, vertical = 2.dp),
                                        ) {
                                            Text(
                                                text = archivedChats.size.toString(),
                                                color = palette.unreadBadgeMutedContent,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                        Spacer(Modifier.width(6.dp))
                                        TelegramIcon(
                                            glyph = if (state.archiveExpanded) TelegramGlyph.CHEVRON_DOWN else TelegramGlyph.CHEVRON_RIGHT,
                                            tint = palette.hintText,
                                            size = 14.dp,
                                        )
                                    }
                                    TelegramHairlineDivider(Modifier.padding(start = 74.dp))
                                }
                                if (state.archiveExpanded) {
                                    items(archivedChats, key = { "arch-${it.id}" }) { chat ->
                                        SwipeableTelegramChatRow(
                                            chat = chat,
                                            lastMessage = state.messagesByChat[chat.id]?.lastOrNull(),
                                            isEditMode = isSelecting,
                                            isSelected = chat.id in state.selectedChatIds,
                                            isPinnedStyle = false,
                                            isSwipeOpen = openSwipeChatId == chat.id,
                                            reducedMotion = reducedMotion,
                                            onDragStarted = {
                                                if (openSwipeChatId != null && openSwipeChatId != chat.id) {
                                                    openSwipeChatId = null
                                                }
                                            },
                                            onSwipeStateChange = { open ->
                                                openSwipeChatId = if (open) chat.id else if (openSwipeChatId == chat.id) null else openSwipeChatId
                                            },
                                            onClick = {
                                                if (openSwipeChatId != null) {
                                                    openSwipeChatId = null
                                                } else if (isSelecting) {
                                                    onToggleSelectChat(chat.id)
                                                } else {
                                                    onOpenChat(chat.id)
                                                }
                                            },
                                            onLongClick = {
                                                openSwipeChatId = null
                                                onToggleSelectChat(chat.id)
                                            },
                                            onToggleRead = { onToggleUnreadChat(chat.id) },
                                            onTogglePin = { onTogglePinChat(chat.id) },
                                            onToggleMute = { onToggleMuteChat(chat.id) },
                                            onToggleArchive = { onToggleArchiveChat(chat.id) },
                                            onDelete = { onDeleteChat(chat.id) },
                                        )
                                        TelegramHairlineDivider(Modifier.padding(start = 78.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Compose Bottom Sheet
        TelegramBottomSheet(visible = showComposeSheet, onDismiss = { showComposeSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = strings.composeTitle,
                    style = TelegramTypography.navTitle,
                    color = palette.primaryText,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                )
                ComposeSheetRow(
                    glyph = TelegramGlyph.CONTACTS,
                    badgeColor = palette.primaryAccent,
                    title = strings.addContactAction,
                    onClick = {
                        showComposeSheet = false
                        showAddContactDialog = true
                    },
                )
                ComposeSheetRow(
                    glyph = TelegramGlyph.CHAT_BUBBLE,
                    badgeColor = Color(0xFF34C759),
                    title = strings.newGroupAction,
                    onClick = {
                        showComposeSheet = false
                        onCreateDialogKind(ConversationKind.GROUP)
                    },
                )
                ComposeSheetRow(
                    glyph = TelegramGlyph.COMPOSE_SQUARE_PEN,
                    badgeColor = Color(0xFFFF9500),
                    title = strings.newChannelAction,
                    onClick = {
                        showComposeSheet = false
                        onCreateDialogKind(ConversationKind.CHANNEL)
                    },
                )
                ComposeSheetRow(
                    glyph = TelegramGlyph.SECRET_SHIELD,
                    badgeColor = Color(0xFF30B0C7),
                    title = strings.newSecretChatAction,
                    onClick = {
                        showComposeSheet = false
                        onCreateDialogKind(ConversationKind.SECRET)
                    },
                )
                ComposeSheetRow(
                    glyph = TelegramGlyph.BOT_ROBOT,
                    badgeColor = Color(0xFFAF52DE),
                    title = strings.newBotAction,
                    onClick = {
                        showComposeSheet = false
                        onOpenBotFather()
                    },
                )
                if (state.accounts.isNotEmpty()) {
                    TelegramHairlineDivider(Modifier.padding(vertical = 4.dp))
                    ComposeSheetRow(
                        glyph = TelegramGlyph.CONTACTS,
                        badgeColor = Color(0xFF5856D6),
                        title = if (strings.isEnglish) "Switch Account (${state.accounts.size})" else "切换账号 (${state.accounts.size})",
                        onClick = {
                            showComposeSheet = false
                            showAccountSwitcher = true
                        },
                    )
                }
            }
        }

        // Collapsible Filters & Mini Apps Sheet (replaces 2 permanently stacked Home header rows!)
        TelegramBottomSheet(visible = showFiltersSheet, onDismiss = { showFiltersSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = if (strings.isEnglish) "Filters & Mini Apps" else "筛选与小程序",
                    style = TelegramTypography.navTitle,
                    color = palette.primaryText,
                )

                if (onOpenFappCatalog != null) {
                    ComposeSheetRow(
                        glyph = TelegramGlyph.MINI_APP_GRID,
                        badgeColor = palette.primaryAccent,
                        title = if (strings.isEnglish) {
                            "Mini Apps (${state.fappCatalogState.installedApps.size} installed)"
                        } else {
                            ".fapp 小程序 (${state.fappCatalogState.installedApps.size} 已安装)"
                        },
                        onClick = {
                            showFiltersSheet = false
                            onOpenFappCatalog()
                        },
                    )
                }

                if (hasBots) {
                    Text(
                        text = if (strings.isEnglish) "BOT STATUS" else "智能体状态筛选",
                        style = TelegramTypography.sectionHeader,
                        color = palette.secondaryText,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val options = listOf(
                            "all" to (if (strings.isEnglish) "All" else "全部"),
                            "waiting" to (if (strings.isEnglish) "Needs You" else "等你处理"),
                            "running" to (if (strings.isEnglish) "Active" else "执行中"),
                        )
                        options.forEach { (key, label) ->
                            val sel = attentionFilter == key
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (sel) palette.selectedPillBackground else palette.inputBg,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        attentionFilter = key
                                        showFiltersSheet = false
                                    },
                            ) {
                                Text(
                                    text = label,
                                    color = if (sel) palette.selectedPillContent else palette.primaryText,
                                    fontSize = 13.sp,
                                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(vertical = 9.dp),
                                )
                            }
                        }
                    }
                }

                if (state.savedTags.isNotEmpty()) {
                    Text(
                        text = if (strings.isEnglish) "SAVED TAGS (LONG PRESS TO DELETE)" else "收藏标签（长按可删除）",
                        style = TelegramTypography.sectionHeader,
                        color = palette.secondaryText,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item(key = "tag-all") {
                            val sel = state.activeSavedTagFilter.isNullOrBlank()
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (sel) palette.selectedPillBackground else palette.inputBg,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        onSelectSavedTagFilter(null)
                                        showFiltersSheet = false
                                    },
                            ) {
                                Text(
                                    text = if (strings.isEnglish) "All Tags" else "全部标签",
                                    color = if (sel) palette.selectedPillContent else palette.primaryText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                        items(state.savedTags, key = { "sheet-tag-${it.tag}" }) { savedTag ->
                            val sel = state.activeSavedTagFilter == savedTag.tag
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (sel) palette.selectedPillBackground else palette.inputBg,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .combinedClickable(
                                        onClick = {
                                            onSelectSavedTagFilter(if (sel) null else savedTag.tag)
                                            showFiltersSheet = false
                                        },
                                        onLongClick = { onDeleteSavedTag(savedTag.tag) },
                                    ),
                            ) {
                                Text(
                                    text = "#${savedTag.tag} (${savedTag.count})",
                                    color = if (sel) palette.selectedPillContent else palette.primaryText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Add Contact / Start Direct Chat Dialog
        if (showAddContactDialog) {
            AlertDialog(
                onDismissRequest = { showAddContactDialog = false },
                containerColor = palette.modalBg,
                titleContentColor = palette.primaryText,
                textContentColor = palette.primaryText,
                title = { Text(strings.addContactAction) },
                text = {
                    OutlinedTextField(
                        value = addContactInput,
                        onValueChange = { addContactInput = it },
                        label = { Text(if (strings.isEnglish) "@username or phone" else "对方 @用户名或手机号") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = palette.primaryText,
                            unfocusedTextColor = palette.primaryText,
                            cursorColor = palette.searchCursorColor,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                confirmButton = {
                    Button(
                        enabled = addContactInput.isNotBlank(),
                        onClick = {
                            onAddContactByUsername(addContactInput.trim())
                            addContactInput = ""
                            showAddContactDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                    ) {
                        Text(if (strings.isEnglish) "Add & Chat" else "添加并聊天")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showAddContactDialog = false }) {
                        Text(strings.cancel, color = palette.topBarActionColor)
                    }
                },
            )
        }

        // Multi-Account Plush Switcher Sheet (`F10`)
        if (showAccountSwitcher) {
            MultiAccountPlushSwitcherSheet(
                accounts = state.accounts,
                activeAccountId = state.activeAccountId,
                onSwitchAccount = { id ->
                    onSwitchAccount(id)
                    showAccountSwitcher = false
                },
                onAddAccount = onAddAccount,
                onDismiss = { showAccountSwitcher = false },
            )
        }
    }
}

@Composable
private fun TelegramUnderlineTab(
    label: String,
    badgeCount: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    Column(
        modifier = Modifier
            .height(38.dp)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Spacer(Modifier.height(2.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.padding(horizontal = 2.dp),
        ) {
            Text(
                text = label,
                color = if (selected) palette.primaryAccent else palette.secondaryText,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
            if (badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (selected) palette.primaryAccent else palette.unreadBadgeMuted)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                        color = if (selected) palette.unreadBadgeContent else palette.unreadBadgeMutedContent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .width(if (selected) 28.dp else 0.dp)
                .height(2.5.dp)
                .clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
                .background(if (selected) palette.primaryAccent else Color.Transparent),
        )
    }
}

@Composable
private fun ActiveFilterChip(
    label: String,
    onClear: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = palette.primaryAccent.copy(alpha = 0.14f),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClear),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = label,
                color = palette.primaryAccent,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            TelegramIcon(TelegramGlyph.CLOSE, tint = palette.primaryAccent, size = 11.dp)
        }
    }
}

@Composable
private fun TelegramChatRowSkeleton(reducedMotion: Boolean) {
    val palette = LocalTelegramPalette.current
    val pulseAlpha = if (reducedMotion) {
        0.10f
    } else {
        val transition = rememberInfiniteTransition(label = "chat-skeleton")
        transition.animateFloat(
            initialValue = 0.06f,
            targetValue = 0.15f,
            animationSpec = infiniteRepeatable(
                animation = tween(900, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "skeleton-alpha",
        ).value
    }
    val fill = palette.primaryText.copy(alpha = pulseAlpha)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(74.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(fill),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(128.dp)
                        .height(14.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(fill),
                )
                Box(
                    modifier = Modifier
                        .width(38.dp)
                        .height(11.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(fill),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(fill),
            )
        }
    }
}

/**
 * Telegram iOS Swipe-to-Reveal Chat Row:
 * - Swipe Right reveals Read/Unread (`swipeReadBg`) + Pin/Unpin (`swipePinBg`)
 * - Swipe Left reveals Mute/Unmute (`swipeMuteBg`) + Delete (`swipeDeleteBg`) + Archive/Unarchive (`swipeArchiveBg`)
 */
@Composable
private fun SwipeableTelegramChatRow(
    chat: TelegramChatItem,
    lastMessage: TelegramMessageItem?,
    isEditMode: Boolean,
    isSelected: Boolean,
    isPinnedStyle: Boolean,
    isSwipeOpen: Boolean,
    reducedMotion: Boolean,
    onDragStarted: () -> Unit,
    onSwipeStateChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleRead: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val density = LocalDensity.current

    val actionWidthDp = 70.dp
    val rightRevealPx = with(density) { (actionWidthDp * 2).toPx() } // Read + Pin
    val leftRevealPx = with(density) { (actionWidthDp * 3).toPx() } // Mute + Delete + Archive

    var rawOffset by remember(chat.id) { mutableFloatStateOf(0f) }
    var isDragging by remember(chat.id) { mutableStateOf(false) }

    LaunchedEffect(isSwipeOpen) {
        if (!isSwipeOpen && !isDragging) {
            rawOffset = 0f
        }
    }
    LaunchedEffect(isEditMode) {
        if (isEditMode) {
            isDragging = false
            rawOffset = 0f
        }
    }

    val animatedOffset by animateFloatAsState(
        targetValue = rawOffset,
        animationSpec = if (reducedMotion) snap() else spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.85f),
        label = "tgSwipeRowOffset",
    )
    val displayOffset = if (isDragging) rawOffset else animatedOffset

    val rowBg = when {
        isSelected -> palette.hoverBg
        isPinnedStyle -> palette.pinnedRowBg
        else -> palette.appBackground
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(74.dp),
    ) {
        // Right-swipe revealed actions (Left side: Read + Pin)
        if (displayOffset > 2f) {
            Row(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight(),
            ) {
                val hasUnread = chat.unreadCount > 0 || chat.markedUnread
                SwipeRevealActionTile(
                    width = actionWidthDp,
                    background = palette.swipeReadBg,
                    glyph = TelegramGlyph.CHAT_BUBBLE,
                    label = if (hasUnread) strings.markReadAction else strings.markUnreadAction,
                    onClick = {
                        isDragging = false
                        rawOffset = 0f
                        onSwipeStateChange(false)
                        onToggleRead()
                    },
                )
                SwipeRevealActionTile(
                    width = actionWidthDp,
                    background = palette.swipePinBg,
                    glyph = TelegramGlyph.PIN,
                    label = if (chat.isPinned) strings.unpinAction else strings.pinAction,
                    onClick = {
                        isDragging = false
                        rawOffset = 0f
                        onSwipeStateChange(false)
                        onTogglePin()
                    },
                )
            }
        }

        // Left-swipe revealed actions (Right side: Mute + Delete + Archive)
        if (displayOffset < -2f) {
            Row(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight(),
            ) {
                SwipeRevealActionTile(
                    width = actionWidthDp,
                    background = palette.swipeMuteBg,
                    glyph = if (chat.isMuted) TelegramGlyph.BELL else TelegramGlyph.BELL_SLASH,
                    label = if (chat.isMuted) strings.unmuteAction else strings.muteAction,
                    onClick = {
                        isDragging = false
                        rawOffset = 0f
                        onSwipeStateChange(false)
                        onToggleMute()
                    },
                )
                SwipeRevealActionTile(
                    width = actionWidthDp,
                    background = palette.swipeDeleteBg,
                    glyph = TelegramGlyph.TRASH,
                    label = strings.delete,
                    onClick = {
                        isDragging = false
                        rawOffset = 0f
                        onSwipeStateChange(false)
                        onDelete()
                    },
                )
                SwipeRevealActionTile(
                    width = actionWidthDp,
                    background = palette.swipeArchiveBg,
                    glyph = TelegramGlyph.ARCHIVE,
                    label = if (chat.isArchived) strings.unarchiveAction else strings.archiveAction,
                    onClick = {
                        isDragging = false
                        rawOffset = 0f
                        onSwipeStateChange(false)
                        onToggleArchive()
                    },
                )
            }
        }

        // Foreground Telegram iOS Chat Row
        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset { IntOffset(displayOffset.roundToInt(), 0) }
                .background(rowBg)
                .pointerInput(chat.id, isEditMode) {
                    if (isEditMode) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = {
                            isDragging = true
                            onDragStarted()
                        },
                        onDragEnd = {
                            isDragging = false
                            rawOffset = when {
                                rawOffset > rightRevealPx * 0.42f -> {
                                    onSwipeStateChange(true)
                                    rightRevealPx
                                }
                                rawOffset < -leftRevealPx * 0.35f -> {
                                    onSwipeStateChange(true)
                                    -leftRevealPx
                                }
                                else -> {
                                    onSwipeStateChange(false)
                                    0f
                                }
                            }
                        },
                        onDragCancel = {
                            isDragging = false
                            rawOffset = 0f
                            onSwipeStateChange(false)
                        },
                        onHorizontalDrag = { _, dragAmount ->
                            rawOffset = (rawOffset + dragAmount).coerceIn(-leftRevealPx, rightRevealPx)
                        },
                    )
                },
        ) {
            TelegramChatListRow(
                chat = chat,
                lastMessage = lastMessage,
                isEditMode = isEditMode,
                isSelected = isSelected,
                isPinnedStyle = isPinnedStyle,
                reducedMotion = reducedMotion,
                onClick = onClick,
                onLongClick = onLongClick,
            )
        }
    }
}

@Composable
private fun SwipeRevealActionTile(
    width: androidx.compose.ui.unit.Dp,
    background: Color,
    glyph: TelegramGlyph,
    label: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .background(background)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        TelegramIcon(glyph = glyph, tint = Color.White, size = 19.dp, filled = true)
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TelegramChatListRow(
    chat: TelegramChatItem,
    lastMessage: TelegramMessageItem?,
    isEditMode: Boolean,
    isSelected: Boolean,
    isPinnedStyle: Boolean,
    searchHighlight: String = "",
    reducedMotion: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val liveBotStatus = formatBotActivitySubtitle(
        chat.botExecutionState,
        chat.botActivityDetail,
        if (strings.isEnglish) "en-US" else "zh-CN",
    )
    val execLower = chat.botExecutionState.trim().lowercase()
    val botWorkingActive = chat.isBot && execLower in setOf(
        "thinking", "tool", "running_tool", "writing", "working", "running", "routine_running",
    )
    val receiptKind = remember(chat.draftText, lastMessage) {
        resolveChatRowReceiptKind(chat, lastMessage)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(74.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isEditMode) {
            TelegramIcon(
                glyph = if (isSelected) TelegramGlyph.CHECK_CIRCLE else TelegramGlyph.CIRCLE_OUTLINE,
                tint = if (isSelected) palette.primaryAccent else palette.hintText,
                size = 22.dp,
            )
            Spacer(Modifier.width(10.dp))
        }

        // 56dp Telegram iOS Avatar
        TelegramAvatar(
            idSeed = chat.id,
            title = chat.title,
            size = 56.dp,
            kind = chat.kind,
            online = chat.online,
            isSecret = chat.isSecretChat,
            isCompanionGhost = chat.isCompanionGhost && !chat.isBot,
            avatarShape = chat.avatarShape,
            avatarColor = chat.avatarColor,
            avatarExpression = chat.avatarExpression,
            isBot = chat.isBot,
            botActivityActive = liveBotStatus != null,
            botExecutionState = chat.botExecutionState,
            ringKind = if (isSelected) SidebarPlushRingKind.SELECTED else SidebarPlushRingKind.DEFAULT,
            reducedMotion = reducedMotion,
        )

        Spacer(Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            // Top Row: [Lock?] Title [Verified?] [Muted?] --- [✓/✓✓?] Timestamp
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (chat.isSecretChat) {
                        TelegramIcon(
                            glyph = TelegramGlyph.LOCK_CLOSED,
                            tint = palette.secretGreen,
                            size = 13.dp,
                            filled = true,
                        )
                    }
                    val highlightedTitle = remember(chat.title, searchHighlight, palette.isDark) {
                        applySearchHighlight(AnnotatedString(chat.title), searchHighlight, palette.isDark)
                    }
                    Text(
                        text = highlightedTitle,
                        style = TelegramTypography.rowTitle,
                        color = if (chat.isSecretChat) palette.secretGreen else palette.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (chat.isVerified) {
                        TelegramIcon(TelegramGlyph.VERIFIED, tint = palette.primaryAccent, size = 14.dp)
                    }
                    if (chat.isMuted) {
                        TelegramIcon(TelegramGlyph.MUTE, tint = palette.hintText, size = 13.dp, filled = true)
                    }
                    if (botWorkingActive) {
                        Working3BallsSidebarBadge(
                            isDark = palette.isDark,
                            reducedMotion = reducedMotion,
                        )
                    }
                }

                Spacer(Modifier.width(8.dp))

                // Outgoing delivery receipt right before timestamp
                when (receiptKind) {
                    ChatRowReceiptKind.SENDING -> {
                        TelegramIcon(TelegramGlyph.CLOCK_SENDING, tint = palette.hintText, size = 13.dp)
                        Spacer(Modifier.width(3.dp))
                    }
                    ChatRowReceiptKind.SENT -> {
                        TelegramIcon(TelegramGlyph.CHECK_SINGLE, tint = palette.checkMarkColor, size = 14.dp)
                        Spacer(Modifier.width(3.dp))
                    }
                    ChatRowReceiptKind.READ -> {
                        TelegramIcon(TelegramGlyph.CHECK_DOUBLE, tint = palette.checkMarkColor, size = 15.dp)
                        Spacer(Modifier.width(3.dp))
                    }
                    ChatRowReceiptKind.NONE -> Unit
                }

                Text(
                    text = chat.time,
                    style = TelegramTypography.metaTimestamp,
                    color = palette.secondaryText,
                    fontSize = 13.sp,
                    maxLines = 1,
                )
            }

            // Bottom Row: 2-line Preview (with bold Group sender / red Draft: / live bot tint) + Single Right Badge/Pin Slot
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val previewSpec = resolveConversationPreview(chat, strings)
                val previewStyled = remember(
                    previewSpec,
                    chat.kind,
                    lastMessage?.senderName,
                    searchHighlight,
                    palette.isDark,
                    palette.primaryText,
                    palette.secondaryText,
                    palette.destructiveRed,
                    palette.warningTextColor,
                    palette.primaryAccent,
                    palette.sleepVioletColor,
                    execLower,
                ) {
                    if (searchHighlight.isNotBlank()) {
                        val full = (previewSpec.prefix ?: "") + previewSpec.body
                        applySearchHighlight(AnnotatedString(full), searchHighlight, palette.isDark)
                    } else {
                        buildAnnotatedString {
                            when {
                                previewSpec.tier == ConversationPreviewTier.DRAFT && previewSpec.prefix != null -> {
                                    withStyle(SpanStyle(color = palette.destructiveRed, fontWeight = FontWeight.Medium)) {
                                        append(previewSpec.prefix)
                                    }
                                    withStyle(SpanStyle(color = palette.secondaryText)) {
                                        append(previewSpec.body)
                                    }
                                }
                                previewSpec.tier == ConversationPreviewTier.PENDING_ACTION -> {
                                    withStyle(SpanStyle(color = palette.warningTextColor, fontWeight = FontWeight.Medium)) {
                                        if (previewSpec.prefix != null) append(previewSpec.prefix)
                                        append(previewSpec.body)
                                    }
                                }
                                previewSpec.tier == ConversationPreviewTier.LIVE_ACTIVITY -> {
                                    val tint = if (execLower in setOf("sleeping", "active_sleep")) {
                                        palette.sleepVioletColor
                                    } else {
                                        palette.primaryAccent
                                    }
                                    withStyle(SpanStyle(color = tint, fontWeight = FontWeight.Medium)) {
                                        append(previewSpec.body)
                                    }
                                }
                                chat.kind == ConversationKind.GROUP &&
                                    lastMessage != null &&
                                    lastMessage.senderName.isNotBlank() &&
                                    !previewSpec.body.startsWith("${lastMessage.senderName}:") -> {
                                    withStyle(SpanStyle(color = palette.primaryText, fontWeight = FontWeight.Medium)) {
                                        append("${lastMessage.senderName}: ")
                                    }
                                    withStyle(SpanStyle(color = palette.secondaryText)) {
                                        append(previewSpec.body)
                                    }
                                }
                                else -> {
                                    withStyle(SpanStyle(color = palette.secondaryText)) {
                                        append(previewSpec.body)
                                    }
                                }
                            }
                        }
                    }
                }

                Text(
                    text = previewStyled,
                    style = TelegramTypography.rowPreview,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                // Single clean bottom-right indicator: Unread pill > Marked Unread dot > Pinned icon
                if (chat.unreadCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
                            .clip(CircleShape)
                            .background(if (chat.isMuted) palette.unreadBadgeMuted else palette.unreadBadgeActive)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (chat.unreadCount > 99) "99+" else "${chat.unreadCount}",
                            color = if (chat.isMuted) palette.unreadBadgeMutedContent else palette.unreadBadgeContent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                } else if (chat.markedUnread) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(11.dp)
                            .clip(CircleShape)
                            .background(if (chat.isMuted) palette.unreadBadgeMuted else palette.unreadBadgeActive),
                    )
                } else if (isPinnedStyle || chat.isPinned) {
                    Spacer(Modifier.width(8.dp))
                    TelegramIcon(
                        glyph = TelegramGlyph.PIN,
                        tint = palette.hintText,
                        size = 15.dp,
                        filled = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun ComposeSheetRow(
    glyph: TelegramGlyph,
    badgeColor: Color,
    title: String,
    onClick: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(badgeColor),
            contentAlignment = Alignment.Center,
        ) {
            TelegramIcon(glyph = glyph, tint = Color.White, size = 18.dp, filled = true)
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            color = palette.primaryText,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        TelegramIcon(TelegramGlyph.CHEVRON_RIGHT, tint = palette.hintText, size = 14.dp)
    }
}

// ============================================================================
// Reusable Multi-Account Plush Switcher Sheet & Add Account Dialog (`F10`)
// ============================================================================

@Composable
internal fun MultiAccountPlushSwitcherSheet(
    accounts: List<TelegramAccount>,
    activeAccountId: String,
    onSwitchAccount: (String) -> Unit,
    onAddAccount: (displayName: String, phone: String, username: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    var showAddDialog by remember { mutableStateOf(false) }

    TelegramBottomSheet(visible = true, onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .testTag("multi-account-switcher-sheet"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (strings.isEnglish) "Accounts (${accounts.size}/4)" else "切换账号 (${accounts.size}/4)",
                    style = TelegramTypography.navTitle,
                    color = palette.primaryText,
                )
                if (accounts.size < 4) {
                    TextButton(onClick = { showAddDialog = true }) {
                        Text(if (strings.isEnglish) "+ Add Account" else "+ 添加账号", color = palette.primaryAccent)
                    }
                }
            }
            accounts.forEach { acc ->
                val isActive = acc.id == activeAccountId
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isActive) palette.primaryAccent.copy(alpha = 0.14f) else palette.insetCardBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onSwitchAccount(acc.id) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        FlowerFruitPlushAvatar(
                            seed = acc.id,
                            size = 40.dp,
                            ringKind = null,
                            isDark = palette.isDark,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = acc.displayName.ifBlank { acc.username.ifBlank { acc.id } },
                                color = palette.primaryText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                            )
                            val sub = listOfNotNull(
                                acc.username.takeIf { it.isNotBlank() }?.let { if (it.startsWith("@")) it else "@$it" },
                                acc.phone.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                            if (sub.isNotEmpty()) {
                                Text(sub, color = palette.secondaryText, fontSize = 12.sp)
                            }
                        }
                        if (isActive) {
                            TelegramIcon(TelegramGlyph.CHECK_CIRCLE, tint = palette.primaryAccent, size = 20.dp)
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        MultiAccountAddDialog(
            onDismiss = { showAddDialog = false },
            onAddAccount = { name, phone, user ->
                onAddAccount(name, phone, user)
                showAddDialog = false
            },
        )
    }
}

@Composable
internal fun MultiAccountAddDialog(
    onDismiss: () -> Unit,
    onAddAccount: (displayName: String, phone: String, username: String) -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    var displayName by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.modalBg,
        titleContentColor = palette.primaryText,
        textContentColor = palette.primaryText,
        title = { Text(if (strings.isEnglish) "Add Account" else "添加本地账号配置") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text(if (strings.isEnglish) "Display Name" else "显示名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text(if (strings.isEnglish) "@username" else "@用户名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text(if (strings.isEnglish) "Phone (optional)" else "手机号（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = displayName.isNotBlank(),
                onClick = { onAddAccount(displayName.trim(), phone.trim(), username.trim()) },
                colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
            ) {
                Text(strings.save)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel, color = palette.topBarActionColor)
            }
        },
    )
}

package com.ombhrum.fabushi.telegram

import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ombhrum.fabushi.ConversationKind
import kotlin.math.roundToInt

/**
 * Apple iOS Messages + Desktop v2.2.6 Attention-First Home Screen (`F13`, `F05`, `F11`, `R16`):
 * - Material 3 `PullToRefreshBox` wired to `refreshAllFromHost()`
 * - Strict Attention-First section order: `Pinned` -> `Waiting for you` (amber) -> `Unread` (lilac) -> `Regular` -> `Archived` (bottom)
 * - Flower & Fruit angora plush avatars with cutout rings & inline `Working3BallsSidebarBadge`
 * - Inline search highlight & media-type pills + Account Plush Switcher sheet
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
    val density = LocalDensity.current
    val reducedMotion = state.themeSettings.chatDetails.reducedMotion

    var editMode by remember { mutableStateOf(false) }
    var showComposeSheet by remember { mutableStateOf(false) }
    var showAccountSwitcher by remember { mutableStateOf(false) }
    var showAddContactDialog by remember { mutableStateOf(false) }
    var addContactInput by remember { mutableStateOf("") }
    var pinnedContextChatId by remember { mutableStateOf<String?>(null) }
    var attentionFilter by remember { mutableStateOf("all") } // "all" | "waiting" | "running"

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
                "running" -> st.isNotEmpty() && st != "idle"
                else -> true
            }
        }
    }
    val archivedChats = remember(state.chats) { state.chats.filter { it.isArchived } }
    val pinnedLayout = remember(nonArchivedChats) { partitionPinnedChatsGrid(nonArchivedChats) }
    val waitingForYouChats = remember(nonArchivedChats) {
        nonArchivedChats.filter { ch ->
            !ch.isPinned && ch.botExecutionState.trim().lowercase() in setOf("awaiting_approval", "blocked", "needs_action")
        }
    }
    val unreadChats = remember(nonArchivedChats, waitingForYouChats) {
        val waitIds = waitingForYouChats.map { it.id }.toSet()
        nonArchivedChats.filter { ch ->
            !ch.isPinned && ch.id !in waitIds && (ch.unreadCount > 0 || ch.markedUnread)
        }
    }
    val unpinnedChats = remember(nonArchivedChats, waitingForYouChats, unreadChats) {
        val excluded = (waitingForYouChats.map { it.id } + unreadChats.map { it.id }).toSet()
        nonArchivedChats.filter { !it.isPinned && it.id !in excluded }
    }

    // Search results merging local chats + real serverSearchResults + local cached messages filtered by GlobalSearchFilter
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
                animated = state.themeSettings.animationsEnabled && !state.themeSettings.chatDetails.reducedMotion,
            )
        }
        Column(modifier = Modifier.fillMaxSize()) {
            // Apple iOS + OpenBot Top Navigation Bar (Drawer + Edit | Lock? + Compose)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (hasActiveBackdrop) Color.Transparent else palette.topBarBackground)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(palette.inputBg.copy(alpha = 0.85f))
                                .clickable(onClick = onOpenWorkspaceDrawer)
                                .testTag("home-workspace-drawer-button"),
                            contentAlignment = Alignment.Center,
                        ) {
                            TelegramIcon(TelegramGlyph.HAMBURGER, tint = palette.primaryText, size = 16.dp)
                        }
                        Text(
                            text = if (isSelecting) strings.done else strings.edit,
                            color = palette.topBarActionColor,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    if (isSelecting) {
                                        editMode = false
                                        onClearSelection()
                                    } else {
                                        editMode = true
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                                .testTag("home-edit-button"),
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (state.accounts.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .clickable { showAccountSwitcher = true }
                                    .testTag("home-account-switcher-button"),
                                contentAlignment = Alignment.Center,
                            ) {
                                FlowerFruitPlushAvatar(
                                    seed = state.activeAccount?.id ?: "default-acct",
                                    size = 28.dp,
                                    ringKind = SidebarPlushRingKind.DEFAULT,
                                    isDark = palette.isDark,
                                    reducedMotion = reducedMotion,
                                )
                            }
                        }
                        if (state.passcodeConfigured) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onLockAppNow)
                                    .testTag("telegram-passcode-lock-button"),
                                contentAlignment = Alignment.Center,
                            ) {
                                TelegramIcon(TelegramGlyph.LOCK_CLOSED, tint = palette.topBarActionColor, size = 18.dp)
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
                            TelegramIcon(TelegramGlyph.COMPOSE_SQUARE_PEN, tint = palette.topBarActionColor, size = 21.dp)
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))

                // Large iOS Title + subtle real sync status pill
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = strings.tabMessages,
                        color = palette.topBarContent,
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (state.syncStatusLabel == "同步中…" || !state.serverWsConnected && state.isAuthenticated) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = palette.inputBg,
                            modifier = Modifier.clickable(onClick = onRefreshChats),
                        ) {
                            Text(
                                text = state.syncStatusLabel.ifBlank { if (strings.isEnglish) "Syncing" else "连接中" },
                                color = palette.secondaryText,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Single Inline Rounded Pill Search Bar (10dp radius, contrast-safe cursor!)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.inputBg)
                        .padding(horizontal = 10.dp)
                        .testTag("apple-inline-search-pill"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TelegramIcon(TelegramGlyph.SEARCH, tint = palette.secondaryText, size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (state.globalSearchQuery.isEmpty()) {
                            Text(
                                text = strings.searchPlaceholder,
                                color = palette.secondaryText,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = state.globalSearchQuery,
                            onValueChange = { q ->
                                onGlobalSearchChange(q.isNotEmpty(), q, state.globalSearchFilter)
                            },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = palette.primaryText,
                                fontSize = 15.sp,
                            ),
                            cursorBrush = SolidColor(palette.searchCursorColor),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("telegram-global-search-input"),
                        )
                    }
                    if (state.globalSearchQuery.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(palette.hintText.copy(alpha = 0.35f))
                                .clickable { onGlobalSearchChange(false, "", GlobalSearchFilter.CHATS) },
                            contentAlignment = Alignment.Center,
                        ) {
                            TelegramIcon(TelegramGlyph.CLOSE, tint = palette.primaryText, size = 12.dp)
                        }
                    }
                }

                // Folder Filter Pills (only when not searching and >1 tabs exist)
                if (!state.globalSearchActive && state.folderTabs.size > 1) {
                    Spacer(Modifier.height(10.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(state.folderTabs, key = { index, tab -> "folder_${index}_${tab.id}" }) { _, tab ->
                            val selected = tab.id == state.selectedFolderId
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (selected) palette.selectedPillBackground else palette.inputBg,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { onSelectFolder(tab.id) },
                            ) {
                                Text(
                                    text = tab.title,
                                    color = if (selected) palette.selectedPillContent else palette.primaryText,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }

                    // R11: Saved Messages Tag Filter Bar & R7 `.fapp` Catalog quick chip
                    if (state.savedTags.isNotEmpty() || onOpenFappCatalog != null) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .testTag("saved-tags-filter-bar"),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (onOpenFappCatalog != null) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = palette.primaryAccent.copy(alpha = 0.14f),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable(onClick = onOpenFappCatalog)
                                        .testTag("home-fapp-catalog-chip"),
                                ) {
                                    Text(
                                        text = if (strings.isEnglish) ".fapp Apps" else ".fapp 小程序",
                                        color = palette.primaryAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            if (state.savedTags.isNotEmpty()) {
                                val allSelected = state.activeSavedTagFilter.isNullOrBlank()
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (allSelected) palette.selectedPillBackground else palette.inputBg,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { onSelectSavedTagFilter(null) },
                                ) {
                                    Text(
                                        text = if (strings.isEnglish) "All Tags" else "全部标签",
                                        color = if (allSelected) palette.selectedPillContent else palette.primaryText,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    )
                                }
                                state.savedTags.forEach { tagItem ->
                                    val active = state.activeSavedTagFilter == tagItem.tag
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (active) palette.primaryAccent else palette.inputBg,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .combinedClickable(
                                                onClick = {
                                                    onSelectSavedTagFilter(if (active) null else tagItem.tag)
                                                },
                                                onLongClick = { onDeleteSavedTag(tagItem.tag) },
                                            )
                                            .testTag("saved-tag-chip-${tagItem.tag}"),
                                    ) {
                                        Text(
                                            text = buildString {
                                                append("#")
                                                append(tagItem.title.ifBlank { tagItem.tag })
                                                if (tagItem.count > 0) append(" (${tagItem.count})")
                                            },
                                            color = if (active) Color.White else palette.primaryText,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    // Quick Status Filter Pills (OpenBot attention-first home filtering)
                    if (state.chats.any { it.isBot }) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                "all" to (if (strings.isEnglish) "All Status" else "全部状态"),
                                "waiting" to (if (strings.isEnglish) "Waiting for you" else "等你处理"),
                                "running" to (if (strings.isEnglish) "Active" else "执行中"),
                            ).forEach { (key, label) ->
                                val active = attentionFilter == key
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = when {
                                        active && key == "waiting" -> palette.warningSoftBg
                                        active -> palette.selectedPillBackground
                                        else -> palette.inputBg
                                    },
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { attentionFilter = key },
                                ) {
                                    Text(
                                        text = label,
                                        color = when {
                                            active && key == "waiting" -> palette.warningTextColor
                                            active -> palette.selectedPillContent
                                            else -> palette.secondaryText
                                        },
                                        fontSize = 11.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Search Filter Pills when searching (fixed APPLE_DAY contrast!)
                if (state.globalSearchActive) {
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(GlobalSearchFilter.entries) { filter ->
                            val selected = filter == state.globalSearchFilter
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) palette.selectedPillBackground else palette.inputBg,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onGlobalSearchChange(true, state.globalSearchQuery, filter) },
                            ) {
                                Text(
                                    text = if (strings.isEnglish) filter.labelEn else filter.label,
                                    color = if (selected) palette.selectedPillContent else palette.primaryText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Bulk Selection Action Bar (operates on ALL selectedChatIds; scrollable & compact for 360dp screens)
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
                    color = palette.cardBg,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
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
                TelegramHairlineDivider()
            }

            // OpenBot 28dp top-rounded Home Backdrop Card when an ambient backdrop is active
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                shape = if (hasActiveBackdrop) RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp) else RoundedCornerShape(0.dp),
                color = if (hasActiveBackdrop) palette.sheetBg.copy(alpha = 0.94f) else palette.appBackground,
            ) {
                // Main Content: Global Search Results OR Pull-to-Refresh Attention-First Conversation List
                if (state.globalSearchActive && searchQuery.isNotBlank()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 8.dp),
                    ) {
                        if (matchedChats.isNotEmpty()) {
                            item {
                                Text(
                                    text = if (strings.isEnglish) "Conversations (${matchedChats.size})" else "匹配的对话 (${matchedChats.size})",
                                    color = palette.secondaryText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                )
                            }
                            items(matchedChats, key = { "search-chat-${it.id}" }) { chat ->
                                AppleChatListRow(
                                    chat = chat,
                                    isEditMode = false,
                                    isSelected = false,
                                    searchHighlight = searchQuery,
                                    reducedMotion = reducedMotion,
                                    onClick = { onOpenChat(chat.id) },
                                    onLongClick = {},
                                )
                                TelegramHairlineDivider(Modifier.padding(start = 80.dp))
                            }
                        }

                        if (matchedMessages.isNotEmpty()) {
                            item {
                                Text(
                                    text = if (strings.isEnglish) "Messages (${matchedMessages.size})" else "服务端与本地消息 (${matchedMessages.size})",
                                    color = palette.secondaryText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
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
                                                color = palette.primaryText,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 14.sp,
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
                                            Text(msg.time, color = palette.secondaryText, fontSize = 12.sp)
                                        }
                                        Text(
                                            text = highlightedMsgText,
                                            color = palette.secondaryText,
                                            fontSize = 13.sp,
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
                                        color = palette.primaryText,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 14.sp,
                                    )
                                    Text(
                                        text = if (strings.isEnglish) "Try switching the filter tab above or searching a shorter keyword." else "可尝试切换上方筛选标签或缩短关键词",
                                        color = palette.secondaryText,
                                        fontSize = 12.sp,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }
                } else {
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
                            // 0. Server-Backed Stories Strip (strictly hidden when state.stories is empty — zero fake stories!)
                            if (state.stories.isNotEmpty()) {
                                item(key = "home-stories-strip") {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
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
                                                        .size(54.dp)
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
                                                        size = 46.dp,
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

                            // 1. Pinned Chats Grid (`partitionPinnedChatsGrid`)
                            if (pinnedLayout.rows.isNotEmpty()) {
                                item(key = "apple-pinned-grid") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 14.dp)
                                            .testTag("apple-pinned-chats-grid"),
                                        verticalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        pinnedLayout.rows.forEach { rowChats ->
                                            if (pinnedLayout.centeredSingleRow) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
                                                ) {
                                                    rowChats.forEach { chat ->
                                                        PinnedAvatarCell(
                                                            chat = chat,
                                                            avatarSize = 82.dp,
                                                            reducedMotion = reducedMotion,
                                                            menuExpanded = pinnedContextChatId == chat.id,
                                                            onDismissMenu = { pinnedContextChatId = null },
                                                            onClick = {
                                                                if (isSelecting) onToggleSelectChat(chat.id)
                                                                else onOpenChat(chat.id)
                                                            },
                                                            onLongClick = { pinnedContextChatId = chat.id },
                                                            onUnpin = {
                                                                pinnedContextChatId = null
                                                                onTogglePinChat(chat.id)
                                                            },
                                                            onMute = {
                                                                pinnedContextChatId = null
                                                                onToggleMuteChat(chat.id)
                                                            },
                                                            onArchive = {
                                                                pinnedContextChatId = null
                                                                onToggleArchiveChat(chat.id)
                                                            },
                                                            onDelete = {
                                                                pinnedContextChatId = null
                                                                onDeleteChat(chat.id)
                                                            },
                                                        )
                                                    }
                                                }
                                            } else {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                ) {
                                                    rowChats.forEach { chat ->
                                                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                                            PinnedAvatarCell(
                                                                chat = chat,
                                                                avatarSize = 72.dp,
                                                                reducedMotion = reducedMotion,
                                                                menuExpanded = pinnedContextChatId == chat.id,
                                                                onDismissMenu = { pinnedContextChatId = null },
                                                                onClick = {
                                                                    if (isSelecting) onToggleSelectChat(chat.id)
                                                                    else onOpenChat(chat.id)
                                                                },
                                                                onLongClick = { pinnedContextChatId = chat.id },
                                                                onUnpin = {
                                                                    pinnedContextChatId = null
                                                                    onTogglePinChat(chat.id)
                                                                },
                                                                onMute = {
                                                                    pinnedContextChatId = null
                                                                    onToggleMuteChat(chat.id)
                                                                },
                                                                onArchive = {
                                                                    pinnedContextChatId = null
                                                                    onToggleArchiveChat(chat.id)
                                                                },
                                                                onDelete = {
                                                                    pinnedContextChatId = null
                                                                    onDeleteChat(chat.id)
                                                                },
                                                            )
                                                        }
                                                    }
                                                    repeat(3 - rowChats.size) {
                                                        Spacer(Modifier.weight(1f))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    TelegramHairlineDivider()
                                }
                            }

                            // 2. Attention-First "Waiting for you" Amber Group
                            if (waitingForYouChats.isNotEmpty()) {
                                item(key = "openbot-waiting-header") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(palette.warningSoftBg)
                                            .padding(horizontal = 16.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(palette.warningColor),
                                        )
                                        Text(
                                            text = if (strings.isEnglish) {
                                                "Waiting for you (${waitingForYouChats.size})"
                                            } else {
                                                "等你处理 (${waitingForYouChats.size})"
                                            },
                                            color = palette.warningTextColor,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                                items(waitingForYouChats, key = { "wait-${it.id}" }) { chat ->
                                    SwipeableAppleChatRow(
                                        chat = chat,
                                        densityPxThreshold = with(density) { 64.dp.toPx() },
                                        isEditMode = isSelecting,
                                        isSelected = chat.id in state.selectedChatIds,
                                        reducedMotion = reducedMotion,
                                        onClick = {
                                            if (isSelecting) onToggleSelectChat(chat.id) else onOpenChat(chat.id)
                                        },
                                        onLongClick = { onToggleSelectChat(chat.id) },
                                        onPin = { onTogglePinChat(chat.id) },
                                        onArchive = { onToggleArchiveChat(chat.id) },
                                    )
                                    TelegramHairlineDivider(Modifier.padding(start = 80.dp))
                                }
                            }

                            // 3. Attention-First "Unread" Lilac Group
                            if (unreadChats.isNotEmpty()) {
                                item(key = "openbot-unread-header") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(palette.sleepVioletColor.copy(alpha = 0.14f))
                                            .padding(horizontal = 16.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(palette.sleepVioletColor),
                                        )
                                        Text(
                                            text = if (strings.isEnglish) {
                                                "Unread (${unreadChats.size})"
                                            } else {
                                                "未读消息 (${unreadChats.size})"
                                            },
                                            color = palette.sleepVioletColor,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                                items(unreadChats, key = { "unread-${it.id}" }) { chat ->
                                    SwipeableAppleChatRow(
                                        chat = chat,
                                        densityPxThreshold = with(density) { 64.dp.toPx() },
                                        isEditMode = isSelecting,
                                        isSelected = chat.id in state.selectedChatIds,
                                        reducedMotion = reducedMotion,
                                        onClick = {
                                            if (isSelecting) onToggleSelectChat(chat.id) else onOpenChat(chat.id)
                                        },
                                        onLongClick = { onToggleSelectChat(chat.id) },
                                        onPin = { onTogglePinChat(chat.id) },
                                        onArchive = { onToggleArchiveChat(chat.id) },
                                    )
                                    TelegramHairlineDivider(Modifier.padding(start = 80.dp))
                                }
                            }

                            // 4. Regular Conversations List (or Empty State)
                            if (nonArchivedChats.isEmpty() && archivedChats.isEmpty()) {
                                item(key = "empty-chats") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 32.dp, vertical = 64.dp)
                                            .testTag("telegram-empty-chats-state"),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(64.dp)
                                                .clip(CircleShape)
                                                .background(palette.inputBg),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            TelegramIcon(TelegramGlyph.CHAT_BUBBLE, tint = palette.primaryAccent, size = 30.dp)
                                        }
                                        Text(
                                            text = strings.noChatsTitle,
                                            color = palette.primaryText,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = strings.noChatsSubtitle,
                                            color = palette.secondaryText,
                                            fontSize = 13.sp,
                                            textAlign = TextAlign.Center,
                                        )
                                        Button(
                                            onClick = { showComposeSheet = true },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = palette.primaryAccent,
                                                contentColor = Color.White,
                                            ),
                                            shape = RoundedCornerShape(12.dp),
                                        ) {
                                            Text(strings.composeTitle)
                                        }
                                    }
                                }
                            } else {
                                items(unpinnedChats, key = { it.id }) { chat ->
                                    SwipeableAppleChatRow(
                                        chat = chat,
                                        densityPxThreshold = with(density) { 64.dp.toPx() },
                                        isEditMode = isSelecting,
                                        isSelected = chat.id in state.selectedChatIds,
                                        reducedMotion = reducedMotion,
                                        onClick = {
                                            if (isSelecting) onToggleSelectChat(chat.id) else onOpenChat(chat.id)
                                        },
                                        onLongClick = { onToggleSelectChat(chat.id) },
                                        onPin = { onTogglePinChat(chat.id) },
                                        onArchive = { onToggleArchiveChat(chat.id) },
                                    )
                                    TelegramHairlineDivider(Modifier.padding(start = 80.dp))
                                }
                            }

                            // 5. Archived chats collapsible row strictly at the BOTTOM (`F11`)
                            if (archivedChats.isNotEmpty()) {
                                item(key = "archived-header") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable(onClick = onToggleArchiveExpanded)
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(CircleShape)
                                                .background(palette.inputBg),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            TelegramIcon(TelegramGlyph.ARCHIVE, tint = palette.secondaryText, size = 20.dp)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Text(
                                            text = if (strings.isEnglish) "Archived (${archivedChats.size})" else "已归档对话 (${archivedChats.size})",
                                            color = palette.primaryText,
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 15.sp,
                                            modifier = Modifier.weight(1f),
                                        )
                                        TelegramIcon(
                                            glyph = if (state.archiveExpanded) TelegramGlyph.CHEVRON_DOWN else TelegramGlyph.CHEVRON_RIGHT,
                                            tint = palette.hintText,
                                            size = 15.dp,
                                        )
                                    }
                                    TelegramHairlineDivider(Modifier.padding(start = 72.dp))
                                }
                                if (state.archiveExpanded) {
                                    items(archivedChats, key = { "arch-${it.id}" }) { chat ->
                                        SwipeableAppleChatRow(
                                            chat = chat,
                                            densityPxThreshold = with(density) { 64.dp.toPx() },
                                            isEditMode = isSelecting,
                                            isSelected = chat.id in state.selectedChatIds,
                                            reducedMotion = reducedMotion,
                                            onClick = {
                                                if (isSelecting) onToggleSelectChat(chat.id) else onOpenChat(chat.id)
                                            },
                                            onLongClick = { onToggleSelectChat(chat.id) },
                                            onPin = { onTogglePinChat(chat.id) },
                                            onArchive = { onToggleArchiveChat(chat.id) },
                                        )
                                        TelegramHairlineDivider(Modifier.padding(start = 80.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Apple Compose Bottom Sheet (always accessible from top-right Compose button!)
        TelegramBottomSheet(visible = showComposeSheet, onDismiss = { showComposeSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = strings.composeTitle,
                    color = palette.primaryText,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PinnedAvatarCell(
    chat: TelegramChatItem,
    avatarSize: androidx.compose.ui.unit.Dp,
    reducedMotion: Boolean = false,
    menuExpanded: Boolean,
    onDismissMenu: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onUnpin: () -> Unit,
    onMute: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val liveBotStatus = formatBotActivitySubtitle(
        chat.botExecutionState,
        chat.botActivityDetail,
        if (strings.isEnglish) "en-US" else "zh-CN",
    )

    Column(
        modifier = Modifier
            .width(92.dp)
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            TelegramAvatar(
                idSeed = chat.id,
                title = chat.title,
                size = avatarSize,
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
                ringKind = SidebarPlushRingKind.DEFAULT,
                reducedMotion = reducedMotion,
            )
            if (chat.unreadCount > 0 || chat.markedUnread) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .clip(CircleShape)
                        .background(if (chat.isMuted) palette.unreadBadgeMuted else palette.unreadBadgeActive)
                        .border(2.dp, palette.appBackground, CircleShape)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (chat.unreadCount > 99) "99+" else if (chat.unreadCount > 0) "${chat.unreadCount}" else "",
                        color = if (chat.isMuted) palette.unreadBadgeMutedContent else palette.unreadBadgeContent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = onDismissMenu,
            ) {
                DropdownMenuItem(text = { Text(strings.unpinAction) }, onClick = onUnpin)
                DropdownMenuItem(
                    text = { Text(if (chat.isMuted) strings.unmuteAction else strings.muteAction) },
                    onClick = onMute,
                )
                DropdownMenuItem(text = { Text(strings.archiveAction) }, onClick = onArchive)
                DropdownMenuItem(
                    text = { Text(strings.delete, color = palette.destructiveRed) },
                    onClick = onDelete,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = chat.title,
            color = palette.primaryText,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SwipeableAppleChatRow(
    chat: TelegramChatItem,
    densityPxThreshold: Float,
    isEditMode: Boolean,
    isSelected: Boolean,
    reducedMotion: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onPin: () -> Unit,
    onArchive: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    var rawOffset by remember(chat.id) { mutableFloatStateOf(0f) }
    val animatedOffset by animateFloatAsState(targetValue = rawOffset, label = "swipeRowOffset")
    val clampMax = densityPxThreshold * 1.45f

    Box(modifier = Modifier.fillMaxWidth()) {
        if (animatedOffset > 4f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(palette.primaryAccent)
                    .padding(start = 20.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = if (chat.isPinned) strings.unpinAction else strings.pinAction,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        } else if (animatedOffset < -4f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color(0xFF8E8E93))
                    .padding(end = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(
                    text = if (chat.isArchived) strings.unarchiveAction else strings.archiveAction,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Box(
            modifier = Modifier
                .offset { IntOffset(animatedOffset.roundToInt(), 0) }
                .background(if (isSelected) palette.hoverBg else palette.appBackground)
                .pointerInput(chat.id, isEditMode) {
                    if (isEditMode) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (rawOffset >= densityPxThreshold) onPin()
                            else if (rawOffset <= -densityPxThreshold) onArchive()
                            rawOffset = 0f
                        },
                        onDragCancel = { rawOffset = 0f },
                        onHorizontalDrag = { _, dragAmount ->
                            rawOffset = (rawOffset + dragAmount).coerceIn(-clampMax, clampMax)
                        },
                    )
                },
        ) {
            AppleChatListRow(
                chat = chat,
                isEditMode = isEditMode,
                isSelected = isSelected,
                reducedMotion = reducedMotion,
                onClick = onClick,
                onLongClick = onLongClick,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppleChatListRow(
    chat: TelegramChatItem,
    isEditMode: Boolean,
    isSelected: Boolean,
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
    val botWorkingActive = chat.isBot && execLower in setOf("thinking", "tool", "running_tool", "writing", "working", "running", "routine_running")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(68.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isEditMode) {
            TelegramIcon(
                glyph = if (isSelected) TelegramGlyph.CHECK_CIRCLE else TelegramGlyph.CIRCLE_OUTLINE,
                tint = if (isSelected) palette.primaryAccent else palette.hintText,
                size = 22.dp,
            )
            Spacer(Modifier.width(10.dp))
        } else {
            // Unread blue dot (iOS Messages signature indicator)
            Box(modifier = Modifier.width(12.dp), contentAlignment = Alignment.CenterStart) {
                if (chat.unreadCount > 0 || chat.markedUnread) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(if (chat.isMuted) palette.unreadBadgeMuted else palette.unreadBadgeActive),
                    )
                }
            }
        }

        TelegramAvatar(
            idSeed = chat.id,
            title = chat.title,
            size = 50.dp,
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

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val highlightedTitle = remember(chat.title, searchHighlight, palette.isDark) {
                    applySearchHighlight(AnnotatedString(chat.title), searchHighlight, palette.isDark)
                }
                Text(
                    text = highlightedTitle,
                    color = palette.primaryText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (botWorkingActive) {
                    Spacer(Modifier.width(6.dp))
                    Working3BallsSidebarBadge(
                        isDark = palette.isDark,
                        reducedMotion = reducedMotion,
                    )
                }
                if (chat.isMuted) {
                    Spacer(Modifier.width(4.dp))
                    TelegramIcon(TelegramGlyph.BELL_SLASH, tint = palette.hintText, size = 13.dp)
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = chat.time,
                    color = palette.secondaryText,
                    fontSize = 13.sp,
                    maxLines = 1,
                )
                Spacer(Modifier.width(3.dp))
                TelegramIcon(TelegramGlyph.CHEVRON_RIGHT, tint = palette.hintText, size = 12.dp)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val previewSpec = resolveConversationPreview(chat, strings)
                val previewText = if (previewSpec.prefix != null) {
                    previewSpec.prefix + previewSpec.body
                } else {
                    previewSpec.body
                }
                val highlightedPreview = remember(previewText, searchHighlight, palette.isDark) {
                    applySearchHighlight(AnnotatedString(previewText), searchHighlight, palette.isDark)
                }
                val previewColor = when {
                    execLower in setOf("sleeping", "active_sleep") -> palette.sleepVioletColor
                    previewSpec.tier == ConversationPreviewTier.PENDING_ACTION -> palette.warningTextColor
                    previewSpec.tier == ConversationPreviewTier.DRAFT -> palette.destructiveRed
                    previewSpec.tier == ConversationPreviewTier.LIVE_ACTIVITY -> palette.primaryAccent
                    else -> palette.secondaryText
                }
                Text(
                    text = highlightedPreview,
                    color = previewColor,
                    fontSize = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 18.sp,
                    modifier = Modifier.weight(1f),
                )
                if (execLower in setOf("awaiting_approval", "blocked", "needs_action")) {
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = palette.warningSoftBg,
                    ) {
                        Text(
                            text = if (strings.isEnglish) "Approval" else "待确认",
                            color = palette.warningTextColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                } else if (execLower in setOf("sleeping", "active_sleep")) {
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = palette.sleepVioletColor.copy(alpha = 0.16f),
                    ) {
                        Text(
                            text = if (strings.isEnglish) "Sleep" else "自动唤醒",
                            color = palette.sleepVioletColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
                if (chat.unreadCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (chat.isMuted) palette.unreadBadgeMuted else palette.unreadBadgeActive)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (chat.unreadCount > 99) "99+" else "${chat.unreadCount}",
                            color = if (chat.isMuted) palette.unreadBadgeMutedContent else palette.unreadBadgeContent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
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
                .clip(CircleShape)
                .background(badgeColor),
            contentAlignment = Alignment.Center,
        ) {
            TelegramIcon(glyph = glyph, tint = Color.White, size = 17.dp)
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
                    color = palette.primaryText,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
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
                    color = if (isActive) palette.primaryAccent.copy(alpha = 0.14f) else palette.groupedRowBg,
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

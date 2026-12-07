package com.ombhrum.fabushi.telegram

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ombhrum.fabushi.ConversationKind
import java.util.Locale

private enum class MuseInspectorTab {
    PROFILE,
    MEMBERS_OR_AGENT,
    SHARED_MEDIA,
    SETTINGS,
}

private enum class MuseMediaFilter(val labelZh: String, val labelEn: String) {
    MEDIA("媒体", "Media"),
    FILES("文件", "Files"),
    LINKS("链接", "Links"),
    COMMANDS("指令", "Commands"),
    VOICE("语音", "Voice"),
    MUSIC("音频", "Music"),
}

/**
 * Telegram iOS-Grade Peer & Bot Profile Inspector (`MuseInspectorSheet`):
 * Centered 84dp hero avatar + bold peer name + live status/handle subtitle,
 * 4 rounded iOS pill action buttons, borderless iOS Inset Grouped info & bot cards,
 * segmented Shared Media / Files / Links / Commands bar, and inline Flower & Fruit Plush
 * avatar customizer wired to `patchFabushiBot`.
 */
@Composable
internal fun MuseInspectorSheet(
    visible: Boolean,
    chat: TelegramChatItem,
    messages: List<TelegramMessageItem>,
    fabushiBot: FabushiBotItem?,
    computers: List<ComputerNodeItem>,
    boundNodeId: String?,
    onDismiss: () -> Unit,
    onToggleMute: () -> Unit,
    onTogglePin: () -> Unit,
    onSetTtl: (Int) -> Unit,
    onClearHistory: () -> Unit,
    onLeaveChat: () -> Unit,
    onOpenSecretVerify: () -> Unit,
    onOpenChannelStats: () -> Unit,
    onOpenMediaViewer: (TelegramMessageItem) -> Unit,
    onSendQuickCommand: (String) -> Unit,
    onPatchBot: (
        botId: String,
        displayName: String?,
        description: String?,
        avatarShape: String?,
        avatarColor: String?,
        preferredModel: String?,
        approvalMode: String?,
        avatarExpression: String?,
    ) -> Unit,
    onBindBotComputer: (botId: String, nodeId: String?, clear: Boolean) -> Unit,
    onToast: (String) -> Unit,
    onOpenContextUsage: () -> Unit = {},
    onStartNewChat: () -> Unit = {},
    onOpenUsageReport: () -> Unit = {},
    integrationsState: IntegrationsUiState = IntegrationsUiState(),
    onForkSession: (String) -> Unit = {},
    onDiffSession: (String) -> Unit = {},
    onRevertSession: (String) -> Unit = {},
    onUnrevertSession: (String) -> Unit = {},
    onShareSession: (String) -> Unit = {},
    onSetSessionMode: (String, String) -> Unit = { _, _ -> },
    onSetSessionGoal: (String, String) -> Unit = { _, _ -> },
    onOpenSearch: (() -> Unit)? = null,
) {
    if (!visible) return
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val context = LocalContext.current

    var activeTab by remember(chat.id) { mutableStateOf(MuseInspectorTab.PROFILE) }
    var mediaFilter by remember(chat.id) { mutableStateOf(MuseMediaFilter.MEDIA) }
    var editingAvatar by remember(chat.id) { mutableStateOf(false) }
    var editingBotConfig by remember(chat.id) { mutableStateOf(false) }

    val botIdKey = remember(fabushiBot, chat) {
        fabushiBot?.let {
            if (it.botUserId > 0L) it.botUserId.toString()
            else it.agentId.ifBlank { it.username }
        } ?: ""
    }
    val savedAvatarShape = fabushiBot?.avatarShape ?: chat.avatarShape
    val savedAvatarColor = fabushiBot?.avatarColor ?: chat.avatarColor
    val savedAvatarExpression = fabushiBot?.avatarExpression ?: chat.avatarExpression
    val savedDraft = remember(chat.id, savedAvatarShape, savedAvatarColor, savedAvatarExpression) {
        BotAvatarEditorDraft.fromSaved(
            seed = chat.id,
            savedShape = savedAvatarShape,
            savedColor = savedAvatarColor,
            savedExpression = savedAvatarExpression,
        )
    }
    var avatarDraft by remember(chat.id, savedDraft) { mutableStateOf(savedDraft) }
    var shuffleStep by remember(chat.id) { mutableIntStateOf(0) }
    var draftModel by remember(chat.id, fabushiBot?.preferredModel) {
        mutableStateOf(fabushiBot?.preferredModel.orEmpty())
    }
    var draftApproval by remember(chat.id, fabushiBot?.approvalMode) {
        mutableStateOf(fabushiBot?.approvalMode.orEmpty().ifBlank { "ask" })
    }
    var sessionControlsExpanded by remember(chat.id) { mutableStateOf(true) }
    var participantsExpanded by remember(chat.id) { mutableStateOf(true) }

    fun cancelAvatarEdit() {
        avatarDraft = savedDraft
        editingAvatar = false
    }

    val isBotChat = chat.isBot || fabushiBot != null
    val liveBotStatus = formatBotActivitySubtitle(
        executionState = chat.botExecutionState.ifBlank { fabushiBot?.executionState.orEmpty() },
        detail = chat.botActivityDetail,
        uiLanguage = if (strings.isEnglish) "en-US" else "zh-CN",
    )
    val handle = chat.username?.takeIf { it.isNotBlank() }?.let {
        if (it.startsWith("@")) it else "@$it"
    } ?: fabushiBot?.username?.takeIf { it.isNotBlank() }?.let {
        if (it.startsWith("@")) it else "@$it"
    }
    val peerStatusSubtitle = when {
        liveBotStatus != null -> liveBotStatus
        isBotChat -> if (strings.isEnglish) "bot" else "智能体机器人"
        chat.kind == ConversationKind.CHANNEL -> if (strings.isEnglish) "${chat.subscriberCount} subscribers" else "${chat.subscriberCount} 位订阅者"
        chat.kind == ConversationKind.GROUP -> if (strings.isEnglish) "${chat.memberCount} members" else "${chat.memberCount} 位成员"
        chat.online -> if (strings.isEnglish) "online" else "在线"
        else -> chat.subtitle.ifBlank { if (strings.isEnglish) "last seen recently" else "最近上线" }
    }

    TelegramBottomSheet(
        visible = visible,
        onDismiss = {
            cancelAvatarEdit()
            onDismiss()
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 650.dp)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(palette.insetGroupedCanvasBg)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .testTag("muse-inspector-sheet"),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top bar close action
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (strings.isEnglish) "Info" else "资料",
                    style = TelegramTypography.navTitle,
                    color = palette.primaryText,
                )
                Text(
                    text = strings.done,
                    color = palette.topBarActionColor,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            cancelAvatarEdit()
                            onDismiss()
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }

            Spacer(Modifier.height(8.dp))

            // 84dp Hero Avatar — strictly isolated from unsaved draft edits until saved (E18 / Desktop v2.2.5)
            Box(contentAlignment = Alignment.BottomEnd) {
                val previewDraft = if (isBotChat && editingAvatar) avatarDraft else savedDraft
                TelegramAvatar(
                    idSeed = chat.id,
                    title = chat.title,
                    size = 84.dp,
                    kind = chat.kind,
                    online = chat.online,
                    isSecret = chat.isSecretChat,
                    isCompanionGhost = chat.isCompanionGhost && !isBotChat,
                    avatarShape = if (isBotChat) previewDraft.shape.wireId else savedAvatarShape,
                    avatarColor = if (isBotChat) previewDraft.resolvedWireColor() else savedAvatarColor,
                    avatarExpression = if (isBotChat) previewDraft.expression.wireId else savedAvatarExpression,
                    isBot = isBotChat,
                    botActivityActive = liveBotStatus != null && !editingAvatar,
                    plushState = if (editingAvatar) PlushState.IDLE else PlushState.fromBotExecutionState(chat.botExecutionState),
                    ringKind = null,
                )
                if (fabushiBot != null && botIdKey.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(palette.primaryAccent)
                            .border(2.dp, palette.insetGroupedCanvasBg, CircleShape)
                            .clickable {
                                if (editingAvatar) {
                                    cancelAvatarEdit()
                                } else {
                                    avatarDraft = savedDraft
                                    editingAvatar = true
                                }
                            }
                            .testTag("muse-bot-avatar-edit-button"),
                        contentAlignment = Alignment.Center,
                    ) {
                        TelegramIcon(
                            TelegramGlyph.PENCIL,
                            tint = wcagOnAccentTextColor(palette.primaryAccent),
                            size = 14.dp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = chat.title,
                color = palette.primaryText,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = listOfNotNull(
                    peerStatusSubtitle.takeIf { it.isNotBlank() },
                    handle,
                ).joinToString(" · "),
                color = if (liveBotStatus != null || chat.online) palette.primaryAccent else palette.secondaryText,
                fontSize = 13.5.sp,
                fontWeight = if (liveBotStatus != null) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(enabled = handle != null) {
                        if (handle != null) {
                            copyToClipboard(context, handle)
                            onToast(if (strings.isEnglish) "Copied $handle" else "已复制 $handle")
                        }
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )

            Spacer(Modifier.height(14.dp))

            // 4 Sleek Telegram iOS Rounded Pill Action Buttons in a single row (Search, Mute/Unmute, Bot Menu or Pin, More)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PeerProfileActionPill(
                    glyph = TelegramGlyph.SEARCH,
                    label = if (strings.isEnglish) "Search" else "搜索",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (onOpenSearch != null) {
                            onDismiss()
                            onOpenSearch()
                        } else {
                            activeTab = MuseInspectorTab.SHARED_MEDIA
                        }
                    },
                )
                PeerProfileActionPill(
                    glyph = if (chat.isMuted) TelegramGlyph.BELL_SLASH else TelegramGlyph.BELL,
                    label = if (chat.isMuted) {
                        if (strings.isEnglish) "Unmute" else "取消静音"
                    } else {
                        if (strings.isEnglish) "Mute" else "静音"
                    },
                    filled = !chat.isMuted,
                    modifier = Modifier.weight(1f),
                    onClick = onToggleMute,
                )
                if (isBotChat) {
                    PeerProfileActionPill(
                        glyph = TelegramGlyph.BOT_ROBOT,
                        label = if (strings.isEnglish) "Bot Menu" else "指令菜单",
                        filled = activeTab == MuseInspectorTab.SHARED_MEDIA && mediaFilter == MuseMediaFilter.COMMANDS,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            activeTab = MuseInspectorTab.SHARED_MEDIA
                            mediaFilter = MuseMediaFilter.COMMANDS
                        },
                    )
                } else {
                    PeerProfileActionPill(
                        glyph = TelegramGlyph.PIN,
                        label = if (chat.isPinned) {
                            if (strings.isEnglish) "Unpin" else "取消置顶"
                        } else {
                            if (strings.isEnglish) "Pin" else "置顶"
                        },
                        filled = chat.isPinned,
                        modifier = Modifier.weight(1f),
                        onClick = onTogglePin,
                    )
                }
                PeerProfileActionPill(
                    glyph = TelegramGlyph.MORE_HORIZ,
                    label = if (strings.isEnglish) "More" else "更多",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        activeTab = if (activeTab == MuseInspectorTab.SETTINGS) {
                            MuseInspectorTab.PROFILE
                        } else {
                            MuseInspectorTab.SETTINGS
                        }
                    },
                )
            }

            // Inline Desktop v2.2.5 Flower & Fruit Plush Avatar Customizer (strictly isolated BotAvatarEditorDraft `E18`)
            if (editingAvatar && fabushiBot != null && botIdKey.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.insetCardBg,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (strings.isEnglish) "Flower & Fruit Plush (13)" else "花果安哥拉毛绒形态 (13 种)",
                                color = palette.secondaryText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = palette.inputBg,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            shuffleStep += 1
                                            avatarDraft = avatarDraft.shuffle(chat.id, shuffleStep)
                                        }
                                        .testTag("muse-bot-avatar-shuffle"),
                                ) {
                                    Text(
                                        text = if (strings.isEnglish) "Shuffle" else "随机",
                                        color = palette.primaryAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = palette.inputBg,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { avatarDraft = avatarDraft.resetToSeed(chat.id) }
                                        .testTag("muse-bot-avatar-reset"),
                                ) {
                                    Text(
                                        text = if (strings.isEnglish) "Reset" else "重置",
                                        color = palette.secondaryText,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }

                        // 13 selectable Flower & Fruit silhouettes (6 Flowers + 7 Fruits; internal `goutte` excluded)
                        PlushShape.SELECTABLE.chunked(3).forEach { rowShapes ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                rowShapes.forEach { shape ->
                                    val selected = avatarDraft.shape == shape
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (selected) palette.selectedPillBackground else palette.inputBg,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { avatarDraft = avatarDraft.withShape(shape) },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center,
                                        ) {
                                            FlowerFruitPlushAvatar(
                                                seed = chat.id,
                                                shape = shape.wireId,
                                                colorName = avatarDraft.resolvedWireColor(),
                                                expression = avatarDraft.expression.wireId,
                                                size = 20.dp,
                                                reducedMotion = true,
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                text = if (strings.isEnglish) shape.labelEn else shape.labelZh,
                                                color = if (selected) palette.selectedPillContent else palette.primaryText,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                                repeat(3 - rowShapes.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }

                        // 17+Auto color swatches (2 rows x 9 cols matching Desktop EDITOR_COLOR_COLS=9, ROWS=2)
                        Text(
                            text = if (strings.isEnglish) "Plush Palette (Auto + 17)" else "毛绒配色 (自动 + 17 色)",
                            color = palette.secondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val colorCells: List<PlushColorChoice?> = listOf(null) + AVATAR_COLOR_CHOICES
                        colorCells.chunked(9).forEach { rowChoices ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                rowChoices.forEach { choice ->
                                    if (choice == null) {
                                        val selected = avatarDraft.isAutoColor
                                        Box(
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clip(CircleShape)
                                                .background(resolvePlushInkColor(null, chat.id))
                                                .border(
                                                    width = if (selected) 2.5.dp else 1.dp,
                                                    color = if (selected) palette.primaryText else palette.borderColor,
                                                    shape = CircleShape,
                                                )
                                                .clickable { avatarDraft = avatarDraft.withAutoColor() },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "A",
                                                color = solidBubbleTextColor(resolvePlushInkColor(null, chat.id)),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    } else {
                                        val selected = avatarDraft.colorChoiceId.equals(choice.id, ignoreCase = true)
                                        Box(
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clip(CircleShape)
                                                .background(Color(choice.argb))
                                                .border(
                                                    width = if (selected) 2.5.dp else 1.dp,
                                                    color = if (selected) palette.primaryText else palette.borderColor,
                                                    shape = CircleShape,
                                                )
                                                .clickable { avatarDraft = avatarDraft.withColorChoice(choice.id) },
                                        )
                                    }
                                }
                            }
                        }

                        // Custom #RRGGBB hex color input (Master Spec §8.8, preserving testTag)
                        val customHexValid = avatarDraft.isCustomHexValid()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(resolvePlushInkColor(avatarDraft.resolvedWireColor(), chat.id))
                                    .border(1.dp, palette.borderColor, CircleShape),
                            )
                            OutlinedTextField(
                                value = avatarDraft.customHexInput,
                                onValueChange = { raw -> avatarDraft = avatarDraft.withCustomHex(raw) },
                                placeholder = {
                                    Text(
                                        text = if (strings.isEnglish) "Custom #RRGGBB (e.g. #1084FE)" else "自定义色值 #RRGGBB（如 #1084FE）",
                                        color = palette.hintText,
                                        fontSize = 12.sp,
                                    )
                                },
                                singleLine = true,
                                isError = !customHexValid,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = palette.primaryText,
                                    unfocusedTextColor = palette.primaryText,
                                    cursorColor = palette.searchCursorColor,
                                    focusedBorderColor = palette.primaryAccent,
                                    unfocusedBorderColor = palette.borderColor,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("muse-bot-custom-hex-input"),
                            )
                        }
                        if (!customHexValid) {
                            Text(
                                text = if (strings.isEnglish) "Use 6-digit hex format like #1084FE" else "请输入 6 位十六进制颜色，如 #1084FE",
                                color = palette.destructiveRed,
                                fontSize = 11.sp,
                            )
                        }

                        // 16 Eye Expressions (4-column grid matching Desktop EDITOR_EYES_COLS=4)
                        Text(
                            text = if (strings.isEnglish) "Eye Expression (16)" else "眼神表情 (16 种)",
                            color = palette.secondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        PlushExpression.entries.chunked(4).forEach { rowExprs ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                rowExprs.forEach { expr ->
                                    val selected = avatarDraft.expression == expr
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (selected) palette.selectedPillBackground else palette.inputBg,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { avatarDraft = avatarDraft.withExpression(expr) },
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = if (strings.isEnglish) expr.labelEn else expr.labelZh,
                                                color = if (selected) palette.selectedPillContent else palette.primaryText,
                                                fontSize = 10.sp,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = palette.inputBg,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { cancelAvatarEdit() },
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = strings.cancel,
                                        color = palette.primaryText,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 14.sp,
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    onPatchBot(
                                        botIdKey,
                                        null,
                                        null,
                                        avatarDraft.shape.wireId,
                                        avatarDraft.resolvedWireColor(),
                                        null,
                                        null,
                                        avatarDraft.expression.wireId,
                                    )
                                    editingAvatar = false
                                },
                                enabled = customHexValid,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.primaryAccent,
                                    contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1.4f),
                            ) {
                                Text(if (strings.isEnglish) "Save Avatar Style" else "保存头像样式")
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Strict Desktop v1.6.9 Inspector Tabs (`R10`):
            // - Group / Channel: Profile | Members | Media | Settings
            // - Bot & 1v1 User:  Profile | Media | Settings (zero Members on 1v1, zero Bound Computer clutter)
            val isGroupOrChannel = !isBotChat && (chat.kind == ConversationKind.GROUP || chat.kind == ConversationKind.CHANNEL)
            val tabs = buildList {
                add(MuseInspectorTab.PROFILE to (TelegramGlyph.INFO_CIRCLE to strings.inspectorProfile))
                if (isGroupOrChannel) {
                    add(MuseInspectorTab.MEMBERS_OR_AGENT to (TelegramGlyph.CONTACTS to strings.inspectorMembers))
                }
                add(MuseInspectorTab.SHARED_MEDIA to (TelegramGlyph.MEDIA_PHOTO to strings.inspectorSharedMedia))
                add(MuseInspectorTab.SETTINGS to (TelegramGlyph.SETTINGS_GEAR to strings.inspectorSettings))
            }
            if (activeTab == MuseInspectorTab.MEMBERS_OR_AGENT && !isGroupOrChannel) {
                activeTab = MuseInspectorTab.PROFILE
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = palette.inputBg,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    tabs.forEach { (tab, iconLabel) ->
                        val selected = activeTab == tab
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) palette.insetCardBg else Color.Transparent,
                            shadowElevation = if (selected && !palette.isDark) 1.dp else 0.dp,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { activeTab = tab },
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 7.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                TelegramIcon(
                                    glyph = iconLabel.first,
                                    tint = if (selected) palette.primaryAccent else palette.secondaryText,
                                    size = 16.dp,
                                    filled = selected,
                                )
                                Text(
                                    text = iconLabel.second,
                                    color = if (selected) palette.primaryText else palette.secondaryText,
                                    fontSize = 10.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            when (activeTab) {
                MuseInspectorTab.PROFILE -> {
                    // Borderless iOS Inset Grouped Info Card (Username, Bio, Secret Key, Channel Stats)
                    val bio = chat.peerBio?.takeIf { it.isNotBlank() }
                        ?: fabushiBot?.description?.takeIf { it.isNotBlank() }
                        ?: chat.subtitle.takeIf { it.isNotBlank() }
                        ?: if (strings.isEnglish) "No bio set." else "暂无简介说明。"

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.insetCardBg,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            if (handle != null) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            copyToClipboard(context, handle)
                                            onToast(if (strings.isEnglish) "Copied $handle" else "已复制 $handle")
                                        }
                                        .padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = if (strings.isEnglish) "username" else "用户名",
                                        color = palette.secondaryText,
                                        fontSize = 12.sp,
                                    )
                                    Text(
                                        text = handle,
                                        color = palette.primaryAccent,
                                        fontSize = 15.5.sp,
                                        fontWeight = FontWeight.Normal,
                                    )
                                }
                                TelegramHairlineDivider(Modifier.padding(start = 14.dp))
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = if (strings.isEnglish) {
                                        if (isBotChat) "about" else "bio"
                                    } else {
                                        if (isBotChat) "简介" else "个人简介"
                                    },
                                    color = palette.secondaryText,
                                    fontSize = 12.sp,
                                )
                                Text(
                                    text = bio,
                                    color = palette.primaryText,
                                    fontSize = 15.sp,
                                    lineHeight = 20.sp,
                                )
                            }
                            if (chat.isSecretChat) {
                                TelegramHairlineDivider(Modifier.padding(start = 14.dp))
                                MuseIconRow(
                                    glyph = TelegramGlyph.SECRET_SHIELD,
                                    badgeColor = palette.secretGreen,
                                    title = if (strings.isEnglish) "Encryption Key" else "端到端加密指纹",
                                    subtitle = if (chat.secretVerified) {
                                        if (strings.isEnglish) "Verified" else "已核验"
                                    } else {
                                        if (strings.isEnglish) "Tap to verify" else "点击核验"
                                    },
                                    onClick = {
                                        onDismiss()
                                        onOpenSecretVerify()
                                    },
                                )
                            }
                            if (chat.kind == ConversationKind.CHANNEL) {
                                TelegramHairlineDivider(Modifier.padding(start = 14.dp))
                                MuseIconRow(
                                    glyph = TelegramGlyph.POLL_BARS,
                                    badgeColor = Color(0xFF5856D6),
                                    title = if (strings.isEnglish) "Channel Statistics" else "频道统计",
                                    subtitle = if (strings.isEnglish) "${chat.subscriberCount} subscribers" else "${chat.subscriberCount} 订阅者",
                                    onClick = {
                                        onDismiss()
                                        onOpenChannelStats()
                                    },
                                )
                            }
                        }
                    }

                    if (isBotChat) {
                        Spacer(Modifier.height(14.dp))
                        // Borderless iOS Inset Grouped Bot Model / Context / Tools Card
                        Text(
                            text = if (strings.isEnglish) "BOT MODEL & TOOLS" else "智能体模型与工具",
                            style = TelegramTypography.sectionHeader,
                            color = palette.secondaryText,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, bottom = 6.dp),
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.insetCardBg,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (fabushiBot != null && botIdKey.isNotBlank()) {
                                    MuseIconRow(
                                        glyph = TelegramGlyph.HERMES_SPARK,
                                        badgeColor = Color(0xFF7845D7),
                                        title = if (strings.isEnglish) "Model & Approval" else "模型与审批策略",
                                        subtitle = "${fabushiBot.preferredModel.ifBlank { if (strings.isEnglish) "Default" else "默认" }} · ${fabushiBot.approvalMode.ifBlank { "ask" }}",
                                        onClick = { editingBotConfig = !editingBotConfig },
                                    )
                                    if (editingBotConfig) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            OutlinedTextField(
                                                value = draftModel,
                                                onValueChange = { draftModel = it },
                                                label = { Text(if (strings.isEnglish) "Preferred Model" else "首选模型") },
                                                singleLine = true,
                                                colors = OutlinedTextFieldDefaults.colors(
                                                    focusedTextColor = palette.primaryText,
                                                    unfocusedTextColor = palette.primaryText,
                                                    cursorColor = palette.searchCursorColor,
                                                ),
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                listOf("ask", "auto_edit", "full_access").forEach { mode ->
                                                    val sel = draftApproval == mode
                                                    Surface(
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = if (sel) palette.selectedPillBackground else palette.inputBg,
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .clickable { draftApproval = mode },
                                                    ) {
                                                        Text(
                                                            text = mode,
                                                            color = if (sel) palette.selectedPillContent else palette.primaryText,
                                                            fontSize = 11.sp,
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                        )
                                                    }
                                                }
                                            }
                                            Button(
                                                onClick = {
                                                    onPatchBot(
                                                        botIdKey,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        draftModel.trim().ifBlank { null },
                                                        draftApproval,
                                                        null,
                                                    )
                                                    editingBotConfig = false
                                                },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = palette.primaryAccent,
                                                    contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                                                ),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Text(strings.save)
                                            }
                                        }
                                    }
                                    TelegramHairlineDivider(Modifier.padding(start = 53.dp))
                                }
                                MuseIconRow(
                                    glyph = TelegramGlyph.POLL_BARS,
                                    badgeColor = Color(0xFF007AFF),
                                    title = if (strings.isEnglish) "Context & Memory" else "上下文窗口与记忆",
                                    onClick = {
                                        onDismiss()
                                        onOpenContextUsage()
                                    },
                                )
                                TelegramHairlineDivider(Modifier.padding(start = 53.dp))
                                MuseIconRow(
                                    glyph = TelegramGlyph.COMPOSE_SQUARE_PEN,
                                    badgeColor = Color(0xFF34C759),
                                    title = if (strings.isEnglish) "Start New Chat" else "开启新对话",
                                    onClick = {
                                        onDismiss()
                                        onStartNewChat()
                                    },
                                )
                                TelegramHairlineDivider(Modifier.padding(start = 53.dp))
                                MuseIconRow(
                                    glyph = TelegramGlyph.CLOCK_SENDING,
                                    badgeColor = Color(0xFFFF9500),
                                    title = if (strings.isEnglish) "Usage & Credits" else "用量报表与积分",
                                    onClick = {
                                        onDismiss()
                                        onOpenUsageReport()
                                    },
                                )
                            }
                        }

                        // R12: Session Controls (Fork / Diff / Revert / Unrevert / Share / Mode / Goal)
                        Spacer(Modifier.height(12.dp))
                        MuseCollapsibleHeader(
                            title = if (strings.isEnglish) "SESSION CONTROLS" else "会话工作流控制",
                            expanded = sessionControlsExpanded,
                            onToggle = { sessionControlsExpanded = !sessionControlsExpanded },
                        )
                        if (sessionControlsExpanded) {
                            var goalDraft by remember(chat.id) { mutableStateOf("") }
                            var selectedSessionMode by remember(chat.id) { mutableStateOf("code") }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = palette.insetCardBg,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("muse-session-controls-card"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        listOf(
                                            (if (strings.isEnglish) "Fork" else "分支") to { onForkSession(chat.id) },
                                            (if (strings.isEnglish) "Diff" else "差异") to { onDiffSession(chat.id) },
                                            (if (strings.isEnglish) "Revert" else "回退") to { onRevertSession(chat.id) },
                                            (if (strings.isEnglish) "Share" else "分享") to { onShareSession(chat.id) },
                                        ).forEach { (label, action) ->
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = palette.inputBg,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable(onClick = action),
                                            ) {
                                                Box(
                                                    modifier = Modifier.padding(vertical = 7.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Text(label, color = palette.primaryAccent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                                }
                                            }
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        listOf("code", "plan", "ask").forEach { mode ->
                                            val active = selectedSessionMode == mode
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = if (active) palette.primaryAccent else palette.inputBg,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .clickable {
                                                        selectedSessionMode = mode
                                                        onSetSessionMode(chat.id, mode)
                                                    },
                                            ) {
                                                Text(
                                                    text = mode.uppercase(Locale.ROOT),
                                                    color = if (active) Color.White else palette.secondaryText,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                        Spacer(Modifier.weight(1f))
                                        Text(
                                            text = if (strings.isEnglish) "Unrevert" else "取消回退",
                                            color = palette.secondaryText,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable { onUnrevertSession(chat.id) }
                                                .padding(horizontal = 6.dp, vertical = 3.dp),
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        OutlinedTextField(
                                            value = goalDraft,
                                            onValueChange = { goalDraft = it },
                                            placeholder = { Text(if (strings.isEnglish) "Set session goal…" else "设置会话目标…", fontSize = 12.sp) },
                                            singleLine = true,
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedTextColor = palette.primaryText,
                                                unfocusedTextColor = palette.primaryText,
                                                cursorColor = palette.searchCursorColor,
                                            ),
                                            modifier = Modifier.weight(1f),
                                        )
                                        Button(
                                            enabled = goalDraft.isNotBlank(),
                                            onClick = {
                                                onSetSessionGoal(chat.id, goalDraft.trim())
                                                goalDraft = ""
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                                            shape = RoundedCornerShape(10.dp),
                                        ) {
                                            Text(if (strings.isEnglish) "Goal" else "设定", fontSize = 11.sp)
                                        }
                                    }
                                    if (!integrationsState.lastSessionShareUrl.isNullOrBlank()) {
                                        val shareUrl = integrationsState.lastSessionShareUrl
                                        Text(
                                            text = (if (strings.isEnglish) "Share link: " else "分享链接：") + shareUrl,
                                            color = palette.primaryAccent,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.clickable {
                                                copyToClipboard(context, shareUrl)
                                                onToast(if (strings.isEnglish) "Copied share link" else "已复制分享链接")
                                            },
                                        )
                                    }
                                    if (!integrationsState.lastSessionOpOutput.isNullOrBlank()) {
                                        Text(
                                            text = integrationsState.lastSessionOpOutput,
                                            color = palette.secondaryText,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                MuseInspectorTab.MEMBERS_OR_AGENT -> {
                    MuseCollapsibleHeader(
                        title = if (strings.isEnglish) "PARTICIPANTS" else "会话成员",
                        expanded = participantsExpanded,
                        onToggle = { participantsExpanded = !participantsExpanded },
                    )
                    if (participantsExpanded) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.insetCardBg,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                val count = when (chat.kind) {
                                    ConversationKind.CHANNEL -> chat.subscriberCount
                                    ConversationKind.GROUP -> chat.memberCount
                                    else -> 2
                                }
                                Text(
                                    text = if (strings.isEnglish) "$count participant(s)" else "共 $count 位成员",
                                    color = palette.primaryText,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                )
                                Text(
                                    text = chat.title,
                                    color = palette.secondaryText,
                                    fontSize = 13.sp,
                                )
                            }
                        }
                    }
                }

                MuseInspectorTab.SHARED_MEDIA -> {
                    val visibleFilters = remember(isBotChat) {
                        if (isBotChat) {
                            listOf(
                                MuseMediaFilter.MEDIA,
                                MuseMediaFilter.FILES,
                                MuseMediaFilter.LINKS,
                                MuseMediaFilter.COMMANDS,
                            )
                        } else {
                            listOf(
                                MuseMediaFilter.MEDIA,
                                MuseMediaFilter.FILES,
                                MuseMediaFilter.LINKS,
                                MuseMediaFilter.VOICE,
                                MuseMediaFilter.MUSIC,
                            )
                        }
                    }
                    if (mediaFilter !in visibleFilters) {
                        mediaFilter = MuseMediaFilter.MEDIA
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = palette.inputBg,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            visibleFilters.forEach { filter ->
                                val selected = mediaFilter == filter
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (selected) palette.insetCardBg else Color.Transparent,
                                    shadowElevation = if (selected && !palette.isDark) 1.dp else 0.dp,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { mediaFilter = filter },
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 6.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = if (strings.isEnglish) filter.labelEn else filter.labelZh,
                                            color = if (selected) palette.primaryText else palette.secondaryText,
                                            fontSize = 11.5.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (mediaFilter == MuseMediaFilter.COMMANDS) {
                        val commands = listOf(
                            "/start" to (if (strings.isEnglish) "Start or restart bot" else "开始 / 重启机器人"),
                            "/help" to (if (strings.isEnglish) "Show available capabilities" else "查看能力与帮助"),
                            "/status" to (if (strings.isEnglish) "Check current status" else "查看运行状态"),
                            "/compact" to (if (strings.isEnglish) "Compact conversation context" else "压缩当前对话上下文"),
                            "/reset" to (if (strings.isEnglish) "Reset current session" else "重置当前会话"),
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.insetCardBg,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                commands.forEachIndexed { idx, (cmd, desc) ->
                                    MuseIconRow(
                                        glyph = TelegramGlyph.BOT_ROBOT,
                                        badgeColor = palette.secretGreen,
                                        title = cmd,
                                        subtitle = desc,
                                        onClick = {
                                            onDismiss()
                                            onSendQuickCommand(cmd)
                                        },
                                    )
                                    if (idx < commands.lastIndex) {
                                        TelegramHairlineDivider(Modifier.padding(start = 53.dp))
                                    }
                                }
                            }
                        }
                    } else {
                        val uriHandler = LocalUriHandler.current
                        val filteredMedia = remember(messages, mediaFilter) {
                            when (mediaFilter) {
                                MuseMediaFilter.MEDIA -> messages.filter { it.contentType in setOf("photo", "video", "videoNote") }
                                MuseMediaFilter.FILES -> messages.filter {
                                    it.contentType in setOf("file", "document") ||
                                        (it.mediaFileName != null && it.contentType !in setOf("photo", "video", "voice"))
                                }
                                MuseMediaFilter.VOICE -> messages.filter { it.contentType == "voice" }
                                MuseMediaFilter.LINKS -> messages.filter {
                                    extractFirstSafeHttpUrl(it.text, it.entities) != null
                                }
                                MuseMediaFilter.MUSIC -> messages.filter { it.mediaMimeType?.startsWith("audio/") == true && it.contentType != "voice" }
                                MuseMediaFilter.COMMANDS -> emptyList()
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.insetCardBg,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (filteredMedia.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(24.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (strings.isEnglish) "No shared items in this category." else "该分类暂无共享内容",
                                        color = palette.secondaryText,
                                        fontSize = 13.5.sp,
                                    )
                                }
                            } else {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    filteredMedia.take(20).forEachIndexed { idx, item ->
                                        val glyph = when (mediaFilter) {
                                            MuseMediaFilter.MEDIA -> TelegramGlyph.MEDIA_PHOTO
                                            MuseMediaFilter.FILES -> TelegramGlyph.DOCUMENT_FILE
                                            MuseMediaFilter.VOICE -> TelegramGlyph.MIC
                                            MuseMediaFilter.LINKS -> TelegramGlyph.LINK_CHAIN
                                            MuseMediaFilter.MUSIC -> TelegramGlyph.MUSIC_NOTE
                                            MuseMediaFilter.COMMANDS -> TelegramGlyph.BOT_ROBOT
                                        }
                                        MuseIconRow(
                                            glyph = glyph,
                                            badgeColor = palette.primaryAccent,
                                            title = item.mediaFileName ?: item.text.take(44).ifBlank { item.contentType },
                                            subtitle = "${item.senderName} · ${item.time}",
                                            onClick = {
                                                if (mediaFilter == MuseMediaFilter.LINKS) {
                                                    val link = extractFirstSafeHttpUrl(item.text, item.entities)
                                                    if (link != null) {
                                                        runCatching { uriHandler.openUri(link) }
                                                            .onFailure {
                                                                copyToClipboard(context, link)
                                                                onToast(if (strings.isEnglish) "Copied link" else "已复制链接")
                                                            }
                                                    }
                                                } else if (item.mediaBlobId != null || item.contentType in setOf("photo", "video", "file", "document")) {
                                                    onDismiss()
                                                    onOpenMediaViewer(item)
                                                }
                                            },
                                        )
                                        if (idx < filteredMedia.lastIndex && idx < 19) {
                                            TelegramHairlineDivider(Modifier.padding(start = 53.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                MuseInspectorTab.SETTINGS -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.insetCardBg,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            MuseIconRow(
                                glyph = TelegramGlyph.PIN,
                                badgeColor = palette.primaryAccent,
                                title = if (chat.isPinned) strings.unpinAction else strings.pinAction,
                                subtitle = if (chat.isPinned) {
                                    if (strings.isEnglish) "Pinned at top of chat list" else "已置顶到会话列表顶部"
                                } else {
                                    if (strings.isEnglish) "Pin this conversation" else "置顶此对话"
                                },
                                onClick = onTogglePin,
                            )
                            TelegramHairlineDivider(Modifier.padding(start = 53.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(29.dp)
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(Color(0xFFFF9500)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TelegramIcon(
                                        glyph = if (chat.isMuted) TelegramGlyph.BELL_SLASH else TelegramGlyph.BELL,
                                        tint = Color.White,
                                        size = 15.dp,
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        if (strings.isEnglish) "Mute Notifications" else "静音通知",
                                        color = palette.primaryText,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Normal,
                                    )
                                }
                                Switch(checked = chat.isMuted, onCheckedChange = { onToggleMute() })
                            }
                            TelegramHairlineDivider(Modifier.padding(start = 53.dp))
                            val nextTtl = when (chat.ttlSeconds) {
                                0 -> 30
                                30 -> 3600
                                3600 -> 86400
                                else -> 0
                            }
                            MuseIconRow(
                                glyph = TelegramGlyph.LOCK_CLOSED,
                                badgeColor = palette.secretGreen,
                                title = if (strings.isEnglish) "Auto-Delete Timer" else "阅后即焚定时",
                                subtitle = if (chat.ttlSeconds > 0) "${chat.ttlSeconds}s" else if (strings.isEnglish) "Off" else "关闭",
                                onClick = { onSetTtl(nextTtl) },
                            )
                            TelegramHairlineDivider(Modifier.padding(start = 53.dp))
                            MuseIconRow(
                                glyph = TelegramGlyph.TRASH,
                                badgeColor = palette.destructiveRed,
                                title = if (strings.isEnglish) "Clear History" else "清空聊天记录",
                                titleColor = palette.destructiveRed,
                                onClick = {
                                    onClearHistory()
                                    onDismiss()
                                },
                            )
                            if (chat.kind == ConversationKind.GROUP || chat.kind == ConversationKind.CHANNEL) {
                                TelegramHairlineDivider(Modifier.padding(start = 53.dp))
                                MuseIconRow(
                                    glyph = TelegramGlyph.SIGN_OUT,
                                    badgeColor = palette.destructiveRed,
                                    title = if (strings.isEnglish) "Leave Conversation" else "退出群组 / 频道",
                                    titleColor = palette.destructiveRed,
                                    onClick = {
                                        onLeaveChat()
                                        onDismiss()
                                    },
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun PeerProfileActionPill(
    glyph: TelegramGlyph,
    label: String,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.insetCardBg,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            TelegramIcon(
                glyph = glyph,
                tint = palette.primaryAccent,
                size = 20.dp,
                filled = filled,
            )
            Text(
                text = label,
                color = palette.primaryAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MuseCollapsibleHeader(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = TelegramTypography.sectionHeader,
            color = palette.secondaryText,
        )
        TelegramIcon(
            glyph = if (expanded) TelegramGlyph.CHEVRON_DOWN else TelegramGlyph.CHEVRON_RIGHT,
            tint = palette.secondaryText,
            size = 12.dp,
        )
    }
}

@Composable
private fun MuseIconRow(
    glyph: TelegramGlyph,
    badgeColor: Color,
    title: String,
    subtitle: String? = null,
    trailingText: String? = null,
    titleColor: Color? = null,
    onClick: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(29.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(badgeColor),
            contentAlignment = Alignment.Center,
        ) {
            TelegramIcon(glyph = glyph, tint = Color.White, size = 15.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = titleColor ?: palette.primaryText,
                fontSize = 15.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = palette.secondaryText,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!trailingText.isNullOrBlank()) {
            Text(
                text = trailingText,
                color = palette.primaryAccent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(4.dp))
        }
        TelegramIcon(TelegramGlyph.CHEVRON_RIGHT, tint = palette.hintText, size = 13.dp)
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("fabushi", text))
}

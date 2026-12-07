package com.ombhrum.fabushi.telegram

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ============================================================================
// Mobile-Native Bots & Mika Hub (`智能体` Tab — Telegram iOS Inset Grouped)
// ============================================================================

private data class QuickRailItem(
    val glyph: TelegramGlyph,
    val badgeColor: Color,
    val label: String,
    val badgeCount: Int = 0,
    val onClick: () -> Unit,
)

@Composable
fun BotFatherWorkspaceScreen(
    existingBots: List<TelegramChatItem>,
    fabushiBots: List<FabushiBotItem> = emptyList(),
    mikaSnapshot: MikaBridgeUiSnapshot = MikaBridgeUiSnapshot(),
    lastCreatedBotToken: String? = null,
    isAuthenticated: Boolean = false,
    onOpenBot: (FabushiBotItem) -> Unit,
    onOpenBotChat: (String) -> Unit,
    onOpenBotByUsername: (username: String, displayName: String, description: String) -> Unit,
    onOpenMikaWorkspace: () -> Unit,
    onCreateBot: (name: String, description: String, handleHint: String) -> Unit,
    onBotFatherNlCreate: (prompt: String) -> Unit = {},
    onRefreshBots: () -> Unit = {},
    onBack: () -> Unit,
    onOpenMarketplace: () -> Unit = {},
    onOpenUsage: () -> Unit = {},
    onOpenRoutines: () -> Unit = {},
    orcaInboxState: OrcaInboxUiState = OrcaInboxUiState(),
    onOpenOrca: () -> Unit = {},
    onOpenCommunity: () -> Unit = {},
    onOpenContentHub: () -> Unit = {},
    onOpenBilling: () -> Unit = {},
    onApproveOrcaItem: (OrcaInboxItem, Boolean) -> Unit = { _, _ -> },
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val context = LocalContext.current
    val inputColors = appleFieldColors(palette)

    var nlPrompt by remember { mutableStateOf("") }
    var botName by remember { mutableStateOf("") }
    var botHandle by remember { mutableStateOf("") }
    var botDescription by remember { mutableStateOf("") }
    var showCreateForm by remember { mutableStateOf(false) }

    // Deduplicate chat-only bots that are not already represented in `fabushiBots`
    val extraBotChats = remember(existingBots, fabushiBots) {
        existingBots.filter { ch ->
            fabushiBots.none { b ->
                (b.companionChatId != null && ch.id == b.companionChatId.toString()) ||
                    (b.botUserId > 0L && ch.peerUserId == b.botUserId) ||
                    matchesBotUsername(ch.username, b.username)
            }
        }
    }

    val totalBotsCount = fabushiBots.size + extraBotChats.size
    val quickRailItems = listOf(
        QuickRailItem(
            glyph = TelegramGlyph.BELL,
            badgeColor = Color(0xFFFF9500),
            label = "Orca",
            badgeCount = orcaInboxState.needsYouItems.size,
            onClick = onOpenOrca,
        ),
        QuickRailItem(
            glyph = TelegramGlyph.BOT_ROBOT,
            badgeColor = Color(0xFF007AFF),
            label = if (strings.isEnglish) "Market" else "应用市场",
            onClick = onOpenMarketplace,
        ),
        QuickRailItem(
            glyph = TelegramGlyph.CLOCK_SENDING,
            badgeColor = Color(0xFFFF6B00),
            label = if (strings.isEnglish) "Routines" else "定时任务",
            onClick = onOpenRoutines,
        ),
        QuickRailItem(
            glyph = TelegramGlyph.POLL_BARS,
            badgeColor = Color(0xFF34C759),
            label = if (strings.isEnglish) "Usage" else "用量报表",
            onClick = onOpenUsage,
        ),
        QuickRailItem(
            glyph = TelegramGlyph.SHARE_IOS,
            badgeColor = Color(0xFF0A84FF),
            label = if (strings.isEnglish) "Community" else "社区动态",
            onClick = onOpenCommunity,
        ),
        QuickRailItem(
            glyph = TelegramGlyph.MUSIC_NOTE,
            badgeColor = Color(0xFFFF2D55),
            label = if (strings.isEnglish) "Content" else "内容中心",
            onClick = onOpenContentHub,
        ),
        QuickRailItem(
            glyph = TelegramGlyph.TON_DIAMOND,
            badgeColor = Color(0xFF5856D6),
            label = if (strings.isEnglish) "Billing" else "订阅计费",
            onClick = onOpenBilling,
        ),
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.insetGroupedCanvasBg)
            .testTag("telegram-botfather-screen"),
    ) {
        TelegramNavHeader(
            title = strings.tabAgents,
            onBack = null,
            trailingContent = {
                TextButton(onClick = onRefreshBots) {
                    Text(
                        text = if (strings.isEnglish) "Refresh" else "刷新",
                        color = palette.topBarActionColor,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            },
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 0a. Compact Pinned Orca "Needs You" Strip (NEVER hidden when approvals/confirmations exist!)
            if (orcaInboxState.needsYouItems.isNotEmpty()) {
                item {
                    val topNeeds = orcaInboxState.needsYouItems.first()
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.warningSoftBg,
                        border = BorderStroke(0.75.dp, palette.warningColor.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .testTag("bots-orca-needs-you-strip"),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (strings.isEnglish) {
                                        "Needs You (${orcaInboxState.needsYouItems.size}) · ${topNeeds.title}"
                                    } else {
                                        "待你处理 (${orcaInboxState.needsYouItems.size}) · ${topNeeds.title}"
                                    },
                                    color = palette.warningTextColor,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = onOpenOrca) {
                                    Text(if (strings.isEnglish) "All" else "全部", fontSize = 12.sp)
                                }
                            }
                            if (topNeeds.summary.isNotBlank()) {
                                Text(
                                    text = topNeeds.summary,
                                    color = palette.primaryText,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { onApproveOrcaItem(topNeeds, true) },
                                    colors = ButtonDefaults.buttonColors(containerColor = palette.approveActionBg, contentColor = Color.White),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(if (strings.isEnglish) "Approve" else "批准", fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    onClick = { onApproveOrcaItem(topNeeds, false) },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(if (strings.isEnglish) "Decline" else "拒绝", color = palette.destructiveRed, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            // 0b. Crisp Horizontal Telegram iOS Icon + Label Quick-Action Rail
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(quickRailItems, key = { it.label }) { action ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.insetCardBg,
                            modifier = Modifier
                                .width(78.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = action.onClick),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(contentAlignment = Alignment.TopEnd) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(action.badgeColor),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        TelegramIcon(
                                            glyph = action.glyph,
                                            tint = Color.White,
                                            size = 19.dp,
                                        )
                                    }
                                    if (action.badgeCount > 0) {
                                        Box(
                                            modifier = Modifier
                                                .offset(x = 6.dp, y = (-5).dp)
                                                .clip(CircleShape)
                                                .background(palette.destructiveRed)
                                                .padding(horizontal = 5.dp, vertical = 1.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = if (action.badgeCount > 99) "99+" else action.badgeCount.toString(),
                                                color = Color.White,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = action.label,
                                    color = palette.primaryText,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }

            // 1. On-Device Mika Phone-Control Agent (Borderless Inset Card)
            item {
                val mikaReady = mikaSnapshot.accessibilityEnabled || mikaSnapshot.wirelessAdbPaired || mikaSnapshot.available
                val mikaStatusLabel = when {
                    mikaSnapshot.activeTask != null ->
                        if (strings.isEnglish) "Running: ${mikaSnapshot.activeTask.prompt}" else "执行中：${mikaSnapshot.activeTask.prompt}"
                    mikaSnapshot.accessibilityEnabled ->
                        if (strings.isEnglish) "Accessibility Ready · Tap to control phone" else "无障碍已就绪 · 点击进入控机工作台"
                    mikaSnapshot.wirelessAdbPaired ->
                        if (strings.isEnglish) "Wireless ADB Ready · Tap to open" else "无线 ADB 已配对 · 点击进入工作台"
                    else -> strings.mikaCardSubtitle
                }
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (strings.isEnglish) "ON-DEVICE AGENT" else "本机控机智能体",
                        style = TelegramTypography.sectionHeader,
                        color = palette.secondaryText,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                    AppleCard(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onOpenMikaWorkspace)
                            .testTag("bots-mika-card"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(palette.primaryAccent),
                                contentAlignment = Alignment.Center,
                            ) {
                                TelegramIcon(TelegramGlyph.MIKA_PHONE, tint = Color.White, size = 23.dp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = strings.mikaCardTitle,
                                        color = palette.primaryText,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 15.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (mikaReady) palette.secretGreen.copy(alpha = 0.14f) else palette.inputBg,
                                    ) {
                                        Text(
                                            text = if (mikaReady) {
                                                if (strings.isEnglish) "Ready" else "就绪"
                                            } else {
                                                if (strings.isEnglish) "On-Device" else "本机"
                                            },
                                            color = if (mikaReady) palette.statusGreenText else palette.secondaryText,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = mikaStatusLabel,
                                    color = palette.secondaryText,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TelegramIcon(TelegramGlyph.CHEVRON_RIGHT, tint = palette.hintText, size = 13.dp)
                        }
                    }
                }
            }

            // 2. Section Header: My Bots & Fabushi Bots
            item {
                Text(
                    text = if (strings.isEnglish) {
                        "MY BOTS & FABUSHI AGENTS ($totalBotsCount)"
                    } else {
                        "我的机器人与智能体 ($totalBotsCount)"
                    },
                    style = TelegramTypography.sectionHeader,
                    color = palette.secondaryText,
                    modifier = Modifier.padding(start = 28.dp),
                )
            }

            // Always-available @BotFather quick entry (works immediately on tap)
            item {
                AppleCard(
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            onOpenBotByUsername(
                                "BotFather",
                                "BotFather",
                                if (strings.isEnglish) "Create and manage your Fabushi bots and Mini Apps."
                                else "创建并管理您的 Fabushi 智能体与小程序。",
                            )
                        }
                        .testTag("bot-row-botfather"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TelegramAvatar(
                            idSeed = "botfather",
                            title = "BotFather",
                            size = 44.dp,
                            avatarShape = "crown",
                            avatarColor = "blue",
                            isBot = true,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "BotFather",
                                color = palette.primaryText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.5.sp,
                            )
                            Text(
                                text = if (strings.isEnglish) "@BotFather · Create & manage bots" else "@BotFather · 官方机器人创建与管理",
                                color = palette.secondaryText,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TelegramIcon(TelegramGlyph.CHEVRON_RIGHT, tint = palette.hintText, size = 13.dp)
                    }
                }
            }

            if (fabushiBots.isEmpty() && extraBotChats.isEmpty()) {
                item {
                    AppleCard(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = if (isAuthenticated) {
                                    if (strings.isEnglish) "No custom bots yet" else "尚未创建自定义智能体"
                                } else {
                                    if (strings.isEnglish) "Sign in to sync your bots" else "登录账号后自动同步云端智能体"
                                },
                                color = palette.primaryText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                            )
                            Text(
                                text = if (strings.isEnglish) {
                                    "Tap @BotFather above or describe a bot below to create one instantly."
                                } else {
                                    "点击上方 @BotFather 或在下方一句话描述，即可立刻创建并开始对话。"
                                },
                                color = palette.secondaryText,
                                fontSize = 12.5.sp,
                            )
                        }
                    }
                }
            }

            // Real Server Bots (`fabushiBots`) — EVERY click is guaranteed responsive via `onOpenBot(bot)`!
            items(fabushiBots, key = { "fbot_${it.botUserId}_${it.agentId}_${it.username}" }) { bot ->
                val activityText = formatBotActivitySubtitle(
                    bot.executionState,
                    null,
                    if (strings.isEnglish) "en-US" else "zh-CN",
                )
                val isBusy = activityText != null
                val hue = resolveBotHueColors(
                    bot.avatarColor.ifBlank { botHueNameForId(bot.botUserId) },
                    palette.isDark,
                )
                AppleCard(
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onOpenBot(bot) }
                        .testTag("bot-row-${bot.username.trimStart('@').lowercase()}"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TelegramAvatar(
                            idSeed = bot.agentId.ifBlank { bot.botUserId.toString() },
                            title = bot.displayName.ifBlank { bot.username },
                            size = 46.dp,
                            avatarShape = bot.avatarShape,
                            avatarColor = bot.avatarColor,
                            isBot = true,
                            botActivityActive = isBusy,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = bot.displayName.ifBlank { bot.username },
                                    color = palette.primaryText,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (bot.preferredModel.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = hue.pillBg,
                                    ) {
                                        Text(
                                            text = bot.preferredModel.substringAfterLast('/'),
                                            color = hue.pillText,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                            val handle = bot.username.takeIf { it.isNotBlank() }
                                ?.let { if (it.startsWith("@")) it else "@$it" }
                                .orEmpty()
                            val subtitle = activityText
                                ?: bot.description.takeIf { it.isNotBlank() }
                                ?: handle.ifBlank { if (strings.isEnglish) "Tap to chat" else "轻触开始对话" }
                            Text(
                                text = subtitle,
                                color = if (isBusy) palette.statusGreenText else palette.secondaryText,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TelegramIcon(TelegramGlyph.CHEVRON_RIGHT, tint = palette.hintText, size = 13.dp)
                    }
                }
            }

            // Extra Bot Chats already present in conversation list
            items(extraBotChats, key = { "cbot_${it.id}" }) { bot ->
                val activityText = formatBotActivitySubtitle(
                    bot.botExecutionState,
                    bot.botActivityDetail,
                    if (strings.isEnglish) "en-US" else "zh-CN",
                )
                AppleCard(
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onOpenBotChat(bot.id) }
                        .testTag("bot-chat-row-${bot.id}"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TelegramAvatar(
                            idSeed = bot.id,
                            title = bot.title,
                            size = 46.dp,
                            online = bot.online,
                            avatarShape = bot.avatarShape,
                            avatarColor = bot.avatarColor,
                            isBot = true,
                            botActivityActive = activityText != null,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = bot.title,
                                color = palette.primaryText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = activityText ?: bot.subtitle.ifBlank { bot.preview },
                                color = if (activityText != null) palette.statusGreenText else palette.secondaryText,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TelegramIcon(TelegramGlyph.CHEVRON_RIGHT, tint = palette.hintText, size = 13.dp)
                    }
                }
            }

            // Last Created Bot Token Banner (with Copy button)
            if (!lastCreatedBotToken.isNullOrBlank()) {
                item {
                    AppleCard(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (strings.isEnglish) "New Bot API Token" else "新创建的 Bot API Token",
                                    color = palette.statusGreenText,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                )
                                TextButton(onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("bot_token", lastCreatedBotToken))
                                }) {
                                    Text(strings.copy, color = palette.primaryAccent, fontSize = 12.sp)
                                }
                            }
                            Text(
                                text = lastCreatedBotToken,
                                color = palette.primaryText,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }

            // 3. Natural Language Quick Bot Creation (matching Desktop BotFather)
            item {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (strings.isEnglish) "CREATE A BOT" else "创建智能体",
                        style = TelegramTypography.sectionHeader,
                        color = palette.secondaryText,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                    AppleCard {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = if (strings.isEnglish) "Quick Create with BotFather" else "一句话创建智能体",
                                color = palette.primaryText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                            )
                            OutlinedTextField(
                                value = nlPrompt,
                                onValueChange = { nlPrompt = it },
                                label = {
                                    Text(
                                        if (strings.isEnglish) {
                                            "Describe what your bot should do..."
                                        } else {
                                            "描述你想要的智能体（例：帮我每天整理日程与摘要）"
                                        },
                                    )
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = inputColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                enabled = nlPrompt.isNotBlank() && isAuthenticated,
                                onClick = {
                                    onBotFatherNlCreate(nlPrompt.trim())
                                    nlPrompt = ""
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.primaryAccent,
                                    contentColor = Color.White,
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    if (strings.isEnglish) "Create & Open Chat" else "立即创建并开始对话",
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }

            // 4. Structured Manual Bot Creation (collapsible)
            item {
                AppleCard(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showCreateForm = !showCreateForm },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (strings.isEnglish) "Custom Bot Configuration" else "自定义创建智能体",
                                color = palette.primaryText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                            )
                            Text(
                                text = if (showCreateForm) strings.done else if (strings.isEnglish) "Expand" else "展开",
                                color = palette.topBarActionColor,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        if (showCreateForm) {
                            OutlinedTextField(
                                value = botName,
                                onValueChange = { botName = it },
                                label = { Text(if (strings.isEnglish) "Display Name" else "智能体名称") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                colors = inputColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = botHandle,
                                onValueChange = { botHandle = it },
                                label = { Text(if (strings.isEnglish) "@username_bot (optional)" else "@用户名_bot（可选）") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                colors = inputColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = botDescription,
                                onValueChange = { botDescription = it },
                                label = { Text(if (strings.isEnglish) "Description / Persona" else "简介与角色设定") },
                                shape = RoundedCornerShape(12.dp),
                                colors = inputColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                enabled = botName.isNotBlank() && isAuthenticated,
                                onClick = {
                                    onCreateBot(botName.trim(), botDescription.trim(), botHandle.trim())
                                    botName = ""
                                    botHandle = ""
                                    botDescription = ""
                                    showCreateForm = false
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.primaryAccent,
                                    contentColor = Color.White,
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(strings.newBotAction, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// Clean Mobile AI Providers Settings Subpage (Desktop Settings parity — zero local CLI/PII debug)
// ============================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiProvidersSettingsContent(
    gatewayState: MagpieGatewayUiState,
    onSetStrategy: (MagpieRoutingStrategy) -> Unit,
    onConfigureProvider: (providerId: String, apiKey: String) -> Unit,
    onSyncModelsDev: () -> Unit,
    mcpGrants: List<RemoteMcpGrantItem> = emptyList(),
    onIssueMcpGrant: (String) -> Unit = {},
    onRevokeMcpGrant: (String) -> Unit = {},
    integrationsState: IntegrationsUiState = IntegrationsUiState(),
    onRefreshIntegrations: () -> Unit = {},
    onConnectIntegrationApiKey: (integrationId: String, apiKey: String, baseUrl: String?) -> Unit = { _, _, _ -> },
    onActivateCredential: (String) -> Unit = {},
    onDeleteCredential: (String) -> Unit = {},
    extensionSignInState: ExtensionSignInUiState = ExtensionSignInUiState(),
    onRefreshExtensionSignIn: () -> Unit = {},
    onAnswerExtensionSignIn: (requestId: String, number: Int) -> Unit = { _, _ -> },
    onDenyExtensionSignIn: (requestId: String, snooze: String?) -> Unit = { _, _ -> },
    onClearExtensionSignInSnooze: () -> Unit = {},
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val isEn = strings.isEnglish
    val inputColors = appleFieldColors(palette)
    var selectedProviderId by remember { mutableStateOf("openai") }
    var apiKeyDraft by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var newMcpClientName by remember { mutableStateOf("") }
    var connectIntegrationId by remember { mutableStateOf<String?>(null) }
    var connectApiKey by remember { mutableStateOf("") }
    var connectBaseUrl by remember { mutableStateOf("") }

    val filteredPresets = remember(gatewayState.presets, query) {
        val q = query.trim().lowercase()
        val mobileProviders = gatewayState.presets.filterNot { it.region.equals("Local", ignoreCase = true) }
        if (q.isEmpty()) mobileProviders.take(18)
        else mobileProviders.filter {
            it.name.lowercase().contains(q) || it.id.lowercase().contains(q) || it.flagshipModel.lowercase().contains(q)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("settings-ai-providers-page"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // R14: Chrome Extension PKCE 3-Choice Number-Matching Sign-In Approval Card
        if (extensionSignInState.requests.isNotEmpty() || !extensionSignInState.snoozedUntil.isNullOrBlank()) {
            item {
                ExtensionSignInApprovalCard(
                    state = extensionSignInState,
                    isZh = !isEn,
                    onRefresh = onRefreshExtensionSignIn,
                    onAnswer = onAnswerExtensionSignIn,
                    onDeny = onDenyExtensionSignIn,
                    onClearSnooze = onClearExtensionSignInSnooze,
                )
            }
        }

        // R10: Official Remote MCP Hub — Account-Scoped Connectors & OAuth 2.1 Scopes
        item {
            AppleCard(modifier = Modifier.testTag("settings-mcp-grants-card")) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isEn) "AI MCP Hub · Remote Grants & Connectors" else "AI MCP 中心 · 远程授权与账号级连接器",
                                color = palette.primaryText,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                            )
                            Text(
                                text = if (isEn) {
                                    "Remote HTTP / Cloud MCP connectors (desktop-local STDIO stays on desktop)"
                                } else {
                                    "远程 HTTP / 云端 MCP 连接器授权（本地 STDIO 连接器仅在桌面端运行）"
                                },
                                color = palette.secondaryText,
                                fontSize = 11.sp,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = newMcpClientName,
                            onValueChange = { newMcpClientName = it },
                            label = { Text(if (isEn) "MCP Client Name" else "MCP 客户端名称") },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            colors = inputColors,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            enabled = newMcpClientName.isNotBlank(),
                            onClick = {
                                onIssueMcpGrant(newMcpClientName.trim())
                                newMcpClientName = ""
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(if (isEn) "Issue" else "签发", fontSize = 12.sp)
                        }
                    }

                    if (mcpGrants.isEmpty()) {
                        Text(
                            text = if (isEn) "No active Remote MCP OAuth 2.1 grants." else "暂无活跃的远程 MCP OAuth 2.1 授权。",
                            color = palette.secondaryText,
                            fontSize = 12.sp,
                        )
                    } else {
                        mcpGrants.forEach { grant ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = palette.inputBg,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("mcp-grant-row-${grant.familyId}"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = grant.clientName.ifBlank { grant.familyId },
                                                color = palette.primaryText,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 13.sp,
                                            )
                                            if (grant.expiresAtMs > 0L || grant.lastUsedMs > 0L) {
                                                Text(
                                                    text = buildList {
                                                        if (grant.lastUsedMs > 0L) add(if (isEn) "Used" else "已使用")
                                                        if (grant.expiresAtMs > 0L) add("exp ${grant.expiresAtMs / 1000L}")
                                                    }.joinToString(" · "),
                                                    color = palette.secondaryText,
                                                    fontSize = 10.sp,
                                                )
                                            }
                                        }
                                        TextButton(onClick = { onRevokeMcpGrant(grant.familyId) }) {
                                            Text(if (isEn) "Revoke" else "撤销", color = palette.destructiveRed, fontSize = 11.sp)
                                        }
                                    }

                                    // Scopes (explicitly highlighting `connectors:read` & `connectors:use`)
                                    if (grant.scopes.isNotEmpty()) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            grant.scopes.forEach { scope ->
                                                val isConnectorScope = scope.equals("connectors:read", ignoreCase = true) ||
                                                    scope.equals("connectors:use", ignoreCase = true)
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = if (isConnectorScope) palette.secretGreen.copy(alpha = 0.16f) else palette.primaryAccent.copy(alpha = 0.12f),
                                                ) {
                                                    Text(
                                                        text = scope,
                                                        color = if (isConnectorScope) palette.statusGreenText else palette.primaryAccent,
                                                        fontFamily = FontFamily.Monospace,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // R10: Account-Scoped `allowed_connector_ids` allowlist chips
                                    if (grant.allowedConnectorIds.isNotEmpty()) {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                text = if (isEn) "Allowed Cloud/HTTP Connectors (${grant.allowedConnectorIds.size})" else "允许的云端/HTTP 连接器 (${grant.allowedConnectorIds.size})",
                                                color = palette.secondaryText,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                grant.allowedConnectorIds.forEach { cid ->
                                                    Surface(
                                                        shape = RoundedCornerShape(999.dp),
                                                        color = palette.primaryAccent.copy(alpha = 0.14f),
                                                        modifier = Modifier.testTag("mcp-connector-chip-$cid"),
                                                    ) {
                                                        Text(
                                                            text = "MCP:$cid",
                                                            color = palette.primaryAccent,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Device Nodes Allowlist
                                    if (grant.allowedNodeIds.isNotEmpty()) {
                                        Text(
                                            text = (if (isEn) "Nodes: " else "设备节点：") + grant.allowedNodeIds.joinToString(", "),
                                            color = palette.secondaryText,
                                            fontSize = 10.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // R12: OpenCode Integrations & Credentials Viewer
        item {
            AppleCard(modifier = Modifier.testTag("settings-integrations-card")) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (isEn) "Integrations & Credentials" else "模型集成与凭据库",
                            color = palette.primaryText,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                        )
                        TextButton(onClick = onRefreshIntegrations) {
                            Text(if (isEn) "Refresh" else "刷新", color = palette.primaryAccent, fontSize = 12.sp)
                        }
                    }
                    if (integrationsState.loading) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.primaryAccent)
                    }
                    if (!integrationsState.error.isNullOrBlank()) {
                        Text(integrationsState.error, color = palette.destructiveRed, fontSize = 12.sp)
                    }
                    if (integrationsState.integrations.isNotEmpty()) {
                        integrationsState.integrations.forEach { item ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = palette.inputBg,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(item.name, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                            Text(
                                                text = "${item.category} · ${item.status}",
                                                color = if (item.connected) palette.statusGreenText else palette.secondaryText,
                                                fontSize = 11.sp,
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                connectIntegrationId = if (connectIntegrationId == item.id) null else item.id
                                                connectBaseUrl = item.defaultBaseUrl.orEmpty()
                                                connectApiKey = ""
                                            },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        ) {
                                            Text(
                                                if (item.connected) (if (isEn) "Reconnect" else "更新") else (if (isEn) "Connect" else "连接"),
                                                fontSize = 11.sp,
                                            )
                                        }
                                    }
                                    if (connectIntegrationId == item.id) {
                                        OutlinedTextField(
                                            value = connectApiKey,
                                            onValueChange = { connectApiKey = it },
                                            label = { Text("API Key") },
                                            singleLine = true,
                                            colors = inputColors,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        OutlinedTextField(
                                            value = connectBaseUrl,
                                            onValueChange = { connectBaseUrl = it },
                                            label = { Text(if (isEn) "Base URL (optional)" else "接口地址（可选）") },
                                            singleLine = true,
                                            colors = inputColors,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        Button(
                                            enabled = connectApiKey.isNotBlank(),
                                            onClick = {
                                                onConnectIntegrationApiKey(
                                                    item.id,
                                                    connectApiKey.trim(),
                                                    connectBaseUrl.trim().ifBlank { null },
                                                )
                                                connectIntegrationId = null
                                                connectApiKey = ""
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(if (isEn) "Save Credential" else "保存并连接", fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (integrationsState.credentials.isNotEmpty()) {
                        Text(
                            text = if (isEn) "Saved Credentials (${integrationsState.credentials.size})" else "已保存凭据 (${integrationsState.credentials.size})",
                            color = palette.secondaryText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        integrationsState.credentials.forEach { cred ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.inputBg)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = cred.label.ifBlank { cred.integrationId },
                                        color = palette.primaryText,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp,
                                    )
                                    Text(
                                        text = listOfNotNull(
                                            cred.authMethod.takeIf { it.isNotBlank() },
                                            cred.maskedHint.takeIf { it.isNotBlank() },
                                            if (cred.active) (if (isEn) "Active" else "当前启用") else null,
                                        ).joinToString(" · "),
                                        color = if (cred.active) palette.statusGreenText else palette.secondaryText,
                                        fontSize = 10.sp,
                                    )
                                }
                                if (!cred.active) {
                                    TextButton(onClick = { onActivateCredential(cred.id) }) {
                                        Text(if (isEn) "Activate" else "启用", color = palette.primaryAccent, fontSize = 11.sp)
                                    }
                                }
                                TextButton(onClick = { onDeleteCredential(cred.id) }) {
                                    Text(if (isEn) "Delete" else "删除", color = palette.destructiveRed, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            AppleCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = if (isEn) "Configure Provider API Key" else "配置模型供应商 API Key",
                        color = palette.primaryText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    )
                    Text(
                        text = if (isEn) {
                            "Selected: $selectedProviderId · Synced securely with Mika & Bot runtime."
                        } else {
                            "当前选中：$selectedProviderId · 配置后可用于智能体与 Mika 对话。"
                        },
                        color = palette.secondaryText,
                        fontSize = 12.sp,
                    )
                    OutlinedTextField(
                        value = apiKeyDraft,
                        onValueChange = { apiKeyDraft = it },
                        label = { Text("API Key (sk-... / AIza...)") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = inputColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            enabled = apiKeyDraft.isNotBlank(),
                            onClick = {
                                onConfigureProvider(selectedProviderId, apiKeyDraft.trim())
                                apiKeyDraft = ""
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.primaryAccent,
                                contentColor = Color.White,
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(strings.save, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = onSyncModelsDev,
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(
                                if (isEn) "Sync Models" else "同步模型目录",
                                color = palette.primaryAccent,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(if (isEn) "Filter providers..." else "筛选供应商（OpenAI / Claude / Gemini / DeepSeek…）") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = inputColors,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        items(filteredPresets, key = { it.id }) { preset ->
            val selected = preset.id == selectedProviderId
            AppleCard(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { selectedProviderId = preset.id },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = preset.name,
                            color = palette.primaryText,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                        Text(
                            text = "${preset.flagshipModel} · ${preset.protocol}",
                            color = palette.secondaryText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = when {
                            preset.configured -> palette.secretGreen.copy(alpha = 0.14f)
                            selected -> palette.primaryAccent.copy(alpha = 0.14f)
                            else -> palette.inputBg
                        },
                    ) {
                        Text(
                            text = when {
                                preset.configured -> if (isEn) "Configured" else "已配置"
                                selected -> if (isEn) "Selected" else "已选"
                                else -> if (isEn) "Select" else "选择"
                            },
                            color = when {
                                preset.configured -> palette.statusGreenText
                                selected -> palette.primaryAccent
                                else -> palette.secondaryText
                            },
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

// ============================================================================
// Chrome Extension PKCE 3-Choice Number-Matching Sign-In Approval Card (`R14`)
// ============================================================================

@Composable
fun ExtensionSignInApprovalCard(
    state: ExtensionSignInUiState,
    isZh: Boolean,
    onRefresh: () -> Unit,
    onAnswer: (requestId: String, number: Int) -> Unit,
    onDeny: (requestId: String, snooze: String?) -> Unit,
    onClearSnooze: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTelegramPalette.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.insetCardBg,
        border = if (state.requests.isNotEmpty()) BorderStroke(1.dp, palette.primaryAccent.copy(alpha = 0.65f)) else null,
        modifier = modifier
            .fillMaxWidth()
            .testTag("extension-signin-approval-card"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    TelegramIcon(TelegramGlyph.SECRET_SHIELD, tint = palette.primaryAccent, size = 18.dp)
                    Column {
                        Text(
                            text = if (isZh) "Chrome 扩展 PKCE 登录审批" else "Chrome Extension PKCE Sign-In",
                            color = palette.primaryText,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                        )
                        Text(
                            text = if (isZh) "点选与浏览器屏幕一致的数字完成授权" else "Tap the matching number shown in your browser",
                            color = palette.secondaryText,
                            fontSize = 11.sp,
                        )
                    }
                }
                TextButton(onClick = onRefresh) {
                    Text(if (isZh) "刷新" else "Refresh", color = palette.primaryAccent, fontSize = 12.sp)
                }
            }

            if (state.loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.primaryAccent)
            }
            if (!state.error.isNullOrBlank()) {
                Text(state.error, color = palette.destructiveRed, fontSize = 12.sp)
            }
            if (!state.lastMessage.isNullOrBlank()) {
                Text(state.lastMessage, color = palette.statusGreenText, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }

            if (!state.snoozedUntil.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.warningSoftBg)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (isZh) "扩展登录提醒已暂缓至 ${state.snoozedUntil}" else "Sign-in prompts snoozed until ${state.snoozedUntil}",
                        color = palette.warningTextColor,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onClearSnooze) {
                        Text(if (isZh) "恢复提醒" else "Unsnooze", color = palette.primaryAccent, fontSize = 11.sp)
                    }
                }
            }

            state.requests.forEach { req ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.inputBg,
                    border = BorderStroke(0.75.dp, palette.primaryAccent.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("extension-signin-request-${req.requestId}"),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = listOfNotNull(
                                req.platform.takeIf { it.isNotBlank() },
                                req.browserLabel.takeIf { it.isNotBlank() },
                            ).joinToString(" · "),
                            color = palette.primaryText,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        )
                        if (req.expiresAt.isNotBlank()) {
                            Text(
                                text = (if (isZh) "有效期至：" else "Expires: ") + req.expiresAt,
                                color = palette.secondaryText,
                                fontSize = 11.sp,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            req.choices.take(3).forEach { num ->
                                Button(
                                    onClick = { onAnswer(req.requestId, num) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = palette.primaryAccent,
                                        contentColor = Color.White,
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("extension-signin-choice-${req.requestId}-$num"),
                                ) {
                                    Text(
                                        text = num.toString().padStart(2, '0'),
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 18.sp,
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { onDeny(req.requestId, null) },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(if (isZh) "拒绝" else "Deny", color = palette.destructiveRed, fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = { onDeny(req.requestId, "1h") },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(if (isZh) "拒绝并静音 1h" else "Deny + Snooze 1h", color = palette.secondaryText, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// Shared Telegram iOS Primitives
// ============================================================================

@Composable
internal fun AppleSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTelegramPalette.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = palette.inputBg,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            options.forEachIndexed { idx, label ->
                val selected = idx == selectedIndex
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (selected) palette.insetCardBg else Color.Transparent,
                    shadowElevation = if (selected && !palette.isDark) 1.dp else 0.dp,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onSelect(idx) },
                ) {
                    Text(
                        text = label,
                        color = if (selected) palette.primaryText else palette.secondaryText,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AppleCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.insetCardBg,
        modifier = modifier.fillMaxWidth(),
    ) {
        content()
    }
}

@Composable
private fun appleFieldColors(palette: TelegramPalette) = OutlinedTextFieldDefaults.colors(
    focusedTextColor = palette.primaryText,
    unfocusedTextColor = palette.primaryText,
    cursorColor = palette.searchCursorColor,
    focusedBorderColor = palette.primaryAccent,
    unfocusedBorderColor = palette.borderColor,
    focusedContainerColor = palette.inputBg,
    unfocusedContainerColor = palette.inputBg,
    focusedLabelColor = palette.primaryAccent,
    unfocusedLabelColor = palette.secondaryText,
)

@Composable
internal fun WorkspaceTopBar(
    title: String,
    subtitle: String,
    glyph: TelegramGlyph,
    onBack: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    TelegramNavHeader(
        title = title,
        subtitle = subtitle.takeIf { it.isNotBlank() },
        backLabel = if (strings.isEnglish) "Back" else "返回",
        onBack = onBack,
        trailingContent = {
            Box(
                modifier = Modifier.padding(end = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                TelegramIcon(glyph, tint = palette.primaryAccent, size = 20.dp)
            }
        },
    )
}

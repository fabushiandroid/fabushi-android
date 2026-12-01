package com.ombhrum.fabushi.telegram

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.util.Locale

// ============================================================================
// 1. OpenBot Slide-Over Workspace Drawer (`app-drawer-shell.tsx` / `server-drawer-content.tsx`)
// ============================================================================

@Composable
fun OpenBotWorkspaceDrawer(
    visible: Boolean,
    state: TelegramUiState,
    palette: TelegramPalette,
    isZh: Boolean,
    onDismiss: () -> Unit,
    onOpenMarketplace: () -> Unit,
    onOpenUsage: () -> Unit,
    onOpenRoutines: () -> Unit,
    onOpenMika: () -> Unit,
    onOpenBots: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenWhatsNew: () -> Unit,
) {
    val activeBgTasks = state.backgroundTasks.count { it.status.isActive }
    val pendingApprovals = state.routinesTasks.approvals.count { it.status.equals("pending", ignoreCase = true) }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.42f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInHorizontally(initialOffsetX = { -it }),
        exit = slideOutHorizontally(targetOffsetX = { -it }),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(min = 276.dp, max = 316.dp),
            color = palette.sheetBg,
            shadowElevation = 12.dp,
            border = BorderStroke(0.5.dp, palette.groupedBorder),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Server connection & workspace header
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.groupedRowBg,
                    border = BorderStroke(0.6.dp, palette.groupedBorder),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.primaryAccent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            TelegramIcon(
                                glyph = TelegramGlyph.CLOUD_COMPUTER,
                                tint = if (state.serverWsConnected) palette.statusGreenText else palette.warningColor,
                                size = 20.dp,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Fabushi Workspace",
                                color = palette.primaryText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                            )
                            Text(
                                text = if (state.serverWsConnected) {
                                    if (isZh) "实时同步已连接" else "Realtime connected"
                                } else {
                                    state.serverEndpoint
                                },
                                color = palette.groupedSecondaryText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Workspace navigation list
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (isZh) "工作区工具" else "WORKSPACE",
                        color = palette.groupedSecondaryText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                    WorkspaceDrawerRow(
                        glyph = TelegramGlyph.MINI_APP_GRID,
                        title = if (isZh) "应用与智能体市场" else "Marketplace",
                        badge = state.marketplace.connections.size.takeIf { it > 0 }?.toString(),
                        palette = palette,
                        onClick = { onDismiss(); onOpenMarketplace() },
                    )
                    WorkspaceDrawerRow(
                        glyph = TelegramGlyph.POLL_BARS,
                        title = if (isZh) "用量报表与积分" else "Usage & Credits",
                        palette = palette,
                        onClick = { onDismiss(); onOpenUsage() },
                    )
                    WorkspaceDrawerRow(
                        glyph = TelegramGlyph.CLOCK_SENDING,
                        title = if (isZh) "定时任务与审批" else "Routines & Tasks",
                        badge = (pendingApprovals + activeBgTasks).takeIf { it > 0 }?.toString(),
                        badgeWarn = pendingApprovals > 0,
                        palette = palette,
                        onClick = { onDismiss(); onOpenRoutines() },
                    )
                    WorkspaceDrawerRow(
                        glyph = TelegramGlyph.BOT_ROBOT,
                        title = if (isZh) "智能体中心" else "Agents Studio",
                        badge = state.fabushiBots.size.takeIf { it > 0 }?.toString(),
                        palette = palette,
                        onClick = { onDismiss(); onOpenBots() },
                    )
                    WorkspaceDrawerRow(
                        glyph = TelegramGlyph.MIKA_PHONE,
                        title = if (isZh) "Mika 手机智能体" else "Mika Phone Agent",
                        badge = if (state.mikaSnapshot.available) "ON" else null,
                        palette = palette,
                        onClick = { onDismiss(); onOpenMika() },
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = palette.groupedBorder,
                        thickness = 0.6.dp,
                    )

                    WorkspaceDrawerRow(
                        glyph = TelegramGlyph.SETTINGS_GEAR,
                        title = if (isZh) "设置与外观工作室" else "Settings & Appearance",
                        palette = palette,
                        onClick = { onDismiss(); onOpenSettings() },
                    )
                    WorkspaceDrawerRow(
                        glyph = TelegramGlyph.HERMES_SPARK,
                        title = if (isZh) "新版本特性 v${FabushiWhatsNewCatalog.CURRENT_RELEASE_VERSION}" else "What's New v${FabushiWhatsNewCatalog.CURRENT_RELEASE_VERSION}",
                        palette = palette,
                        onClick = { onDismiss(); onOpenWhatsNew() },
                    )
                }

                // Account profile footer
                val account = state.activeAccount
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.groupedRowBg,
                    border = BorderStroke(0.5.dp, palette.groupedBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onDismiss(); onOpenSettings() },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(palette.primaryAccent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = (account?.displayName?.firstOrNull()?.uppercase() ?: "F"),
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = account?.displayName?.ifBlank { "Fabushi User" } ?: (if (isZh) "未登录" else "Signed Out"),
                                color = palette.primaryText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = account?.username?.ifBlank { state.syncStatusLabel } ?: state.syncStatusLabel,
                                color = palette.groupedSecondaryText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceDrawerRow(
    glyph: TelegramGlyph,
    title: String,
    palette: TelegramPalette,
    badge: String? = null,
    badgeWarn: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TelegramIcon(
            glyph = glyph,
            tint = palette.primaryText,
            size = 20.dp,
        )
        Text(
            text = title,
            color = palette.primaryText,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        if (!badge.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (badgeWarn) palette.warningSoftBg else palette.groupedRowBg,
            ) {
                Text(
                    text = badge,
                    color = if (badgeWarn) palette.warningTextColor else palette.groupedSecondaryText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}

// ============================================================================
// 2. Live Marketplace Screen & Listing Detail Sheet (`marketplace-screen.tsx`)
// ============================================================================

@Composable
fun MarketplaceScreen(
    state: TelegramUiState,
    palette: TelegramPalette,
    isZh: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSearchChange: (String) -> Unit,
    onFilterKind: (MarketplaceFilterKind) -> Unit,
    onSelectCategory: (String?) -> Unit,
    onToggleInstalledOnly: (Boolean) -> Unit,
    onConnectApp: (MarketplaceAppItem, String, String) -> Unit,
    onDisconnectApp: (String) -> Unit,
    onProbeApp: (String) -> Unit,
    onStartOAuth: (MarketplaceAppItem) -> Unit,
    onCancelOAuth: () -> Unit,
    onInstallAgent: (MarketplaceAgentItem) -> Unit,
    onInstallSkill: (MarketplaceSkillItem) -> Unit,
    onTryPrompt: (String) -> Unit,
) {
    val mp = state.marketplace
    val connById = remember(mp.connections) { mp.connections.associateBy { it.appId } }
    var selectedApp by remember { mutableStateOf<MarketplaceAppItem?>(null) }
    var selectedAgent by remember { mutableStateOf<MarketplaceAgentItem?>(null) }
    var selectedSkill by remember { mutableStateOf<MarketplaceSkillItem?>(null) }

    val categories = remember(mp.apps, mp.agents, mp.skills, mp.filterKind) {
        val raw = when (mp.filterKind) {
            MarketplaceFilterKind.ALL -> mp.apps.map { it.category } + mp.agents.map { it.category } + mp.skills.map { it.category }
            MarketplaceFilterKind.APPS -> mp.apps.map { it.category }
            MarketplaceFilterKind.AGENTS -> mp.agents.map { it.category }
            MarketplaceFilterKind.SKILLS -> mp.skills.map { it.category }
        }
        raw.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
    }

    val q = mp.searchQuery.trim()
    val filteredApps = remember(mp.apps, q, mp.selectedCategory, mp.installedOnly, connById) {
        mp.apps.filter { app ->
            val catOk = mp.selectedCategory == null || app.category.equals(mp.selectedCategory, ignoreCase = true)
            val instOk = !mp.installedOnly || connById.containsKey(app.appId)
            val qOk = q.isEmpty() ||
                app.name.contains(q, ignoreCase = true) ||
                app.tagline.contains(q, ignoreCase = true) ||
                (app.zhTagline?.contains(q, ignoreCase = true) == true) ||
                app.category.contains(q, ignoreCase = true)
            catOk && instOk && qOk
        }
    }
    val filteredAgents = remember(mp.agents, q, mp.selectedCategory, mp.installedOnly, state.fabushiBots) {
        val installedUsernames = state.fabushiBots.map { it.username.lowercase(Locale.ROOT) }.toSet()
        mp.agents.filter { ag ->
            val catOk = mp.selectedCategory == null || ag.category.equals(mp.selectedCategory, ignoreCase = true)
            val instOk = !mp.installedOnly || ag.slug.lowercase(Locale.ROOT) in installedUsernames
            val qOk = q.isEmpty() ||
                ag.name.contains(q, ignoreCase = true) ||
                ag.description.contains(q, ignoreCase = true) ||
                ag.category.contains(q, ignoreCase = true)
            catOk && instOk && qOk
        }
    }
    val filteredSkills = remember(mp.skills, q, mp.selectedCategory, mp.installedOnly, mp.installedSkillSlugs) {
        mp.skills.filter { sk ->
            val catOk = mp.selectedCategory == null || sk.category.equals(mp.selectedCategory, ignoreCase = true)
            val instOk = !mp.installedOnly || sk.slug in mp.installedSkillSlugs
            val qOk = q.isEmpty() ||
                sk.name.contains(q, ignoreCase = true) ||
                sk.description.contains(q, ignoreCase = true) ||
                sk.category.contains(q, ignoreCase = true)
            catOk && instOk && qOk
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.sheetBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack) {
                TelegramIcon(TelegramGlyph.BACK, tint = palette.primaryText, size = 22.dp)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isZh) "应用与智能体市场" else "Marketplace",
                    color = palette.primaryText,
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp,
                )
                Text(
                    text = if (isZh) {
                        "${mp.apps.size} 连接器 · ${mp.agents.size} 智能体 · ${mp.skills.size} 技能"
                    } else {
                        "${mp.apps.size} apps · ${mp.agents.size} agents · ${mp.skills.size} skills"
                    },
                    color = palette.groupedSecondaryText,
                    fontSize = 12.sp,
                )
            }
            IconButton(onClick = onRefresh) {
                TelegramIcon(TelegramGlyph.RETRY_REFRESH, tint = palette.primaryAccent, size = 20.dp)
            }
        }

        if (mp.loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.primaryAccent)
        }

        // OAuth pending banner
        mp.oauthPending?.let { oauth ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                shape = RoundedCornerShape(14.dp),
                color = palette.warningSoftBg,
                border = BorderStroke(0.75.dp, palette.warningColor.copy(alpha = 0.5f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = palette.warningTextColor)
                    Text(
                        text = if (isZh) "正在等待 ${oauth.connector} OAuth 授权完成…" else "Waiting for ${oauth.connector} OAuth…",
                        color = palette.warningTextColor,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onCancelOAuth) {
                        Text(if (isZh) "取消" else "Cancel")
                    }
                }
            }
        }

        // Search input + Installed toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = mp.searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text(if (isZh) "搜索连接器、智能体、技能…" else "Search apps, agents, skills…", fontSize = 13.sp) },
                leadingIcon = { TelegramIcon(TelegramGlyph.SEARCH, tint = palette.secondaryText, size = 18.dp) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
            )
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (mp.installedOnly) palette.primaryAccent else palette.groupedRowBg,
                border = BorderStroke(0.6.dp, if (mp.installedOnly) palette.primaryAccent else palette.groupedBorder),
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onToggleInstalledOnly(!mp.installedOnly) },
            ) {
                Text(
                    text = if (isZh) "已安装" else "Installed",
                    color = if (mp.installedOnly) Color.White else palette.primaryText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                )
            }
        }

        // Kind filter pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MarketplaceFilterKind.entries.forEach { kind ->
                val active = mp.filterKind == kind
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (active) palette.primaryAccent else palette.groupedRowBg,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { onFilterKind(kind) },
                ) {
                    Text(
                        text = if (isZh) kind.labelZh else kind.labelEn,
                        color = if (active) Color.White else palette.primaryText,
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
            }
        }

        // Optional Category pills
        if (categories.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (mp.selectedCategory == null) palette.primaryText else palette.groupedRowBg,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { onSelectCategory(null) },
                ) {
                    Text(
                        text = if (isZh) "全部分类" else "All Categories",
                        color = if (mp.selectedCategory == null) palette.sheetBg else palette.groupedSecondaryText,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
                categories.forEach { cat ->
                    val active = mp.selectedCategory.equals(cat, ignoreCase = true)
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (active) palette.primaryText else palette.groupedRowBg,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onSelectCategory(if (active) null else cat) },
                    ) {
                        Text(
                            text = cat,
                            color = if (active) palette.sheetBg else palette.groupedSecondaryText,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }

        // Catalog listings
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (mp.error != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.destructiveRed.copy(alpha = 0.12f),
                    ) {
                        Text(
                            text = mp.error,
                            color = palette.destructiveRed,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }

            if (mp.filterKind == MarketplaceFilterKind.ALL || mp.filterKind == MarketplaceFilterKind.APPS) {
                if (filteredApps.isNotEmpty()) {
                    item {
                        Text(
                            text = if (isZh) "连接器与 MCP 应用 (${filteredApps.size})" else "Connectors & Apps (${filteredApps.size})",
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    items(filteredApps, key = { "app-${it.appId}" }) { app ->
                        val conn = connById[app.appId]
                        val brandColor = remember(app.brandHex) { parseSafeHexColor(app.brandHex, palette.primaryAccent) }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.groupedRowBg,
                            border = BorderStroke(0.6.dp, palette.groupedBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { selectedApp = app },
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(brandColor.copy(alpha = 0.18f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = app.name.take(2).uppercase(Locale.ROOT),
                                        color = brandColor,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = app.name,
                                            color = palette.primaryText,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 15.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (app.verified) {
                                            TelegramIcon(TelegramGlyph.VERIFIED, tint = palette.primaryAccent, size = 14.dp)
                                        }
                                    }
                                    Text(
                                        text = (if (isZh) app.zhTagline else null)?.ifBlank { null } ?: app.tagline.ifBlank { app.description },
                                        color = palette.groupedSecondaryText,
                                        fontSize = 12.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (conn != null) palette.successSoftBg else palette.primaryAccent.copy(alpha = 0.14f),
                                ) {
                                    Text(
                                        text = if (conn != null) {
                                            if (isZh) "已连接" else "Connected"
                                        } else {
                                            if (isZh) "配置" else "Connect"
                                        },
                                        color = if (conn != null) palette.statusGreenText else palette.primaryAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (mp.filterKind == MarketplaceFilterKind.ALL || mp.filterKind == MarketplaceFilterKind.AGENTS) {
                if (filteredAgents.isNotEmpty()) {
                    item {
                        Text(
                            text = if (isZh) "精选智能体 (${filteredAgents.size})" else "Agents (${filteredAgents.size})",
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    items(filteredAgents, key = { "agent-${it.slug}" }) { agent ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.groupedRowBg,
                            border = BorderStroke(0.6.dp, palette.groupedBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { selectedAgent = agent },
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(palette.primaryAccent.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TelegramIcon(TelegramGlyph.BOT_ROBOT, tint = palette.primaryAccent, size = 22.dp)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = agent.name,
                                        color = palette.primaryText,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 15.sp,
                                    )
                                    Text(
                                        text = agent.description.ifBlank { agent.title },
                                        color = palette.groupedSecondaryText,
                                        fontSize = 12.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Button(
                                    onClick = { onInstallAgent(agent) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text(if (isZh) "安装" else "Install", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            if (mp.filterKind == MarketplaceFilterKind.ALL || mp.filterKind == MarketplaceFilterKind.SKILLS) {
                if (filteredSkills.isNotEmpty()) {
                    item {
                        Text(
                            text = if (isZh) "技能包 (${filteredSkills.size})" else "Skills (${filteredSkills.size})",
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    items(filteredSkills, key = { "skill-${it.slug}" }) { skill ->
                        val installed = skill.slug in mp.installedSkillSlugs
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.groupedRowBg,
                            border = BorderStroke(0.6.dp, palette.groupedBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { selectedSkill = skill },
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(palette.primaryAccent.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TelegramIcon(TelegramGlyph.PLUG_MCP, tint = palette.primaryAccent, size = 20.dp)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = skill.name, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    Text(
                                        text = skill.description,
                                        color = palette.groupedSecondaryText,
                                        fontSize = 12.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onInstallSkill(skill) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text(
                                        text = if (installed) (if (isZh) "已安装" else "Added") else (if (isZh) "添加" else "Add"),
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!mp.loading && filteredApps.isEmpty() && filteredAgents.isEmpty() && filteredSkills.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 42.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (isZh) "暂无匹配的市场项目，轻触右上角刷新" else "No matching marketplace listings. Tap refresh.",
                            color = palette.groupedSecondaryText,
                            fontSize = 14.sp,
                        )
                    }
                }
            }
        }
    }

    // Listing Detail Sheet for App/Connector
    selectedApp?.let { app ->
        val conn = connById[app.appId]
        var apiKeyInput by remember(app.appId) { mutableStateOf("") }
        var endpointInput by remember(app.appId) { mutableStateOf(conn?.endpoint ?: app.url.orEmpty()) }
        val brandColor = parseSafeHexColor(app.brandHex, palette.primaryAccent)

        TelegramModalOverlay(onDismiss = { selectedApp = null }) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 620.dp)
                    .padding(horizontal = 14.dp, vertical = 20.dp),
                shape = RoundedCornerShape(22.dp),
                color = palette.sheetBg,
                border = BorderStroke(0.75.dp, palette.groupedBorder),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    // Brand gradient hero header
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Brush.horizontalGradient(listOf(brandColor.copy(alpha = 0.25f), palette.groupedRowBg)))
                            .padding(16.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = app.name, color = palette.primaryText, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                Text(
                                    text = "${app.category} · v${app.version} · ${app.creatorName}",
                                    color = palette.groupedSecondaryText,
                                    fontSize = 12.sp,
                                )
                            }
                            IconButton(onClick = { selectedApp = null }) {
                                TelegramIcon(TelegramGlyph.CLOSE, tint = palette.secondaryText, size = 20.dp)
                            }
                        }
                    }

                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val desc = (if (isZh) app.zhDescription else null)?.ifBlank { null }
                            ?: app.description.ifBlank { app.tagline }
                        if (desc.isNotBlank()) {
                            Text(text = desc, color = palette.primaryText, fontSize = 14.sp)
                        }

                        if (conn != null) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = palette.successSoftBg,
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = if (isZh) "状态：已连接 (${conn.discoveredTools.size} 个工具)" else "Status: Connected (${conn.discoveredTools.size} tools)",
                                        color = palette.statusGreenText,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                    )
                                    conn.accountLabel?.let {
                                        Text(text = it, color = palette.primaryText, fontSize = 12.sp)
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onProbeApp(app.appId) }, modifier = Modifier.weight(1f)) {
                                    Text(if (isZh) "探测工具" else "Probe Tools")
                                }
                                OutlinedButton(
                                    onClick = {
                                        onDisconnectApp(app.appId)
                                        selectedApp = null
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(if (isZh) "断开连接" else "Disconnect", color = palette.destructiveRed)
                                }
                            }
                        } else {
                            if (app.authKind.equals("link", ignoreCase = true) || app.authKind.equals("account", ignoreCase = true)) {
                                Button(
                                    onClick = {
                                        onStartOAuth(app)
                                        selectedApp = null
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    TelegramIcon(TelegramGlyph.LINK_CHAIN, tint = Color.White, size = 16.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (isZh) "OAuth 一键授权连接" else "Connect with OAuth")
                                }
                            }
                            OutlinedTextField(
                                value = endpointInput,
                                onValueChange = { endpointInput = it },
                                label = { Text(if (isZh) "MCP / 服务端点 URL（可选）" else "Endpoint URL (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = apiKeyInput,
                                onValueChange = { apiKeyInput = it },
                                label = { Text(app.authLabel?.ifBlank { null } ?: (if (isZh) "API Key / 访问令牌（可选）" else "API Key / Token (optional)")) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                onClick = {
                                    onConnectApp(app, apiKeyInput, endpointInput)
                                    selectedApp = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Text(if (isZh) "连接此应用" else "Connect App", fontWeight = FontWeight.SemiBold)
                            }
                        }

                        // Example prompts ("Try in Chat")
                        if (app.prompts.isNotEmpty()) {
                            Text(
                                text = if (isZh) "示例提示词 · 点击在对话中试用" else "Example Prompts · Tap to try",
                                color = palette.groupedSecondaryText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            app.prompts.forEach { p ->
                                val text = (if (isZh) p.zhText else null)?.ifBlank { null } ?: p.text
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = palette.groupedRowBg,
                                    border = BorderStroke(0.5.dp, palette.groupedBorder),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            selectedApp = null
                                            onTryPrompt(text)
                                        },
                                ) {
                                    Text(
                                        text = text,
                                        color = palette.primaryText,
                                        fontSize = 13.sp,
                                        modifier = Modifier.padding(11.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Agent detail modal
    selectedAgent?.let { agent ->
        TelegramModalOverlay(onDismiss = { selectedAgent = null }) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 24.dp),
                shape = RoundedCornerShape(22.dp),
                color = palette.sheetBg,
                border = BorderStroke(0.75.dp, palette.groupedBorder),
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(text = agent.name, color = palette.primaryText, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        IconButton(onClick = { selectedAgent = null }) {
                            TelegramIcon(TelegramGlyph.CLOSE, tint = palette.secondaryText, size = 20.dp)
                        }
                    }
                    Text(text = agent.description.ifBlank { agent.title }, color = palette.secondaryText, fontSize = 14.sp)
                    if (agent.skills.isNotEmpty()) {
                        Text(
                            text = (if (isZh) "内置技能：" else "Skills: ") + agent.skills.joinToString(" · "),
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                        )
                    }
                    Button(
                        onClick = {
                            onInstallAgent(agent)
                            selectedAgent = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(if (isZh) "安装并开始对话" else "Install & Open Chat")
                    }
                }
            }
        }
    }

    // Skill detail modal
    selectedSkill?.let { skill ->
        TelegramModalOverlay(onDismiss = { selectedSkill = null }) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 24.dp),
                shape = RoundedCornerShape(22.dp),
                color = palette.sheetBg,
                border = BorderStroke(0.75.dp, palette.groupedBorder),
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(text = skill.name, color = palette.primaryText, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        IconButton(onClick = { selectedSkill = null }) {
                            TelegramIcon(TelegramGlyph.CLOSE, tint = palette.secondaryText, size = 20.dp)
                        }
                    }
                    Text(text = skill.description, color = palette.secondaryText, fontSize = 14.sp)
                    Button(
                        onClick = {
                            onInstallSkill(skill)
                            selectedSkill = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(if (isZh) "安装此技能" else "Install Skill")
                    }
                }
            }
        }
    }
}

private fun parseSafeHexColor(raw: String, fallback: Color): Color {
    val clean = raw.trim().removePrefix("#")
    val parsed = when (clean.length) {
        6 -> clean.toLongOrNull(16)?.let { Color(0xFF000000L or it) }
        8 -> clean.toLongOrNull(16)?.let { Color(it) }
        else -> null
    }
    return parsed ?: fallback
}

// ============================================================================
// 3. Usage & Credits Screen (`agent-usage-report.tsx` + Wallet)
// ============================================================================

@Composable
fun UsageAndCreditsScreen(
    state: TelegramUiState,
    palette: TelegramPalette,
    isZh: Boolean,
    onBack: () -> Unit,
    onSelectRangeDays: (Int) -> Unit,
    onRefresh: () -> Unit,
) {
    val uc = state.usageCredits
    var metricMode by remember { mutableIntStateOf(0) } // 0 = Tokens, 1 = Cost
    var selectedDayIndex by remember(uc.daily) { mutableIntStateOf(uc.daily.lastIndex.coerceAtLeast(0)) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.sheetBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack) {
                TelegramIcon(TelegramGlyph.BACK, tint = palette.primaryText, size = 22.dp)
            }
            Text(
                text = if (isZh) "用量报表与积分" else "Usage & Credits",
                color = palette.primaryText,
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onRefresh) {
                TelegramIcon(TelegramGlyph.RETRY_REFRESH, tint = palette.primaryAccent, size = 20.dp)
            }
        }

        if (uc.loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.primaryAccent)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Range selector (7D / 14D / 30D) + Metric switcher (Tokens / Cost)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(7, 14, 30).forEach { days ->
                        val active = uc.rangeDays == days
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (active) palette.primaryAccent else palette.groupedRowBg,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { onSelectRangeDays(days) },
                        ) {
                            Text(
                                text = "${days}D",
                                color = if (active) Color.White else palette.primaryText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.groupedRowBg)
                        .padding(2.dp),
                ) {
                    listOf(if (isZh) "Tokens" else "Tokens", if (isZh) "费用" else "Cost").forEachIndexed { idx, label ->
                        val active = metricMode == idx
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) palette.surfaceColor else Color.Transparent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { metricMode = idx },
                        ) {
                            Text(
                                text = label,
                                color = if (active) palette.primaryText else palette.groupedSecondaryText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }

            // Summary KPI Row
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                UsageKpiCard(
                    title = if (isZh) "处理 Token" else "Processed Tokens",
                    value = ContextUsageEngine.formatCompactTokens(uc.totals.processedTokens, isZh),
                    palette = palette,
                    modifier = Modifier.weight(1f),
                )
                UsageKpiCard(
                    title = if (isZh) "预估费用" else "Est. Cost",
                    value = formatTraceCostUsd(uc.totals.estimatedCostUsd, isZh),
                    palette = palette,
                    modifier = Modifier.weight(1f),
                )
            }

            // Interactive Daily Bar Chart (Canvas with tap-to-inspect)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.groupedRowBg,
                border = BorderStroke(0.6.dp, palette.groupedBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (isZh) "每日趋势（点击柱条查看详情）" else "Daily Trend (tap bar to inspect)",
                        color = palette.groupedSecondaryText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (uc.daily.isEmpty()) {
                        Text(
                            text = if (isZh) "该时间范围内暂无用量记录" else "No usage data in this window",
                            color = palette.groupedSecondaryText,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 22.dp),
                        )
                    } else {
                        val maxVal = remember(uc.daily, metricMode) {
                            uc.daily.maxOfOrNull {
                                if (metricMode == 0) it.processedTokens.toDouble() else it.estimatedCostUsd
                            }?.coerceAtLeast(0.0001) ?: 1.0
                        }
                        val barAccent = palette.primaryAccent
                        val barMuted = palette.primaryAccent.copy(alpha = 0.36f)
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(136.dp)
                                .pointerInput(uc.daily) {
                                    detectTapGestures { offset ->
                                        if (uc.daily.isNotEmpty() && size.width > 0) {
                                            val idx = ((offset.x / size.width.toFloat()) * uc.daily.size).toInt()
                                                .coerceIn(0, uc.daily.lastIndex)
                                            selectedDayIndex = idx
                                        }
                                    }
                                },
                        ) {
                            val count = uc.daily.size
                            val slotW = size.width / count.coerceAtLeast(1)
                            val barW = (slotW * 0.62f).coerceIn(6f, 36f)
                            uc.daily.forEachIndexed { idx, pt ->
                                val raw = if (metricMode == 0) pt.processedTokens.toDouble() else pt.estimatedCostUsd
                                val frac = (raw / maxVal).toFloat().coerceIn(0.04f, 1f)
                                val barH = size.height * frac
                                val left = idx * slotW + (slotW - barW) / 2f
                                drawRoundRect(
                                    color = if (idx == selectedDayIndex) barAccent else barMuted,
                                    topLeft = Offset(left, size.height - barH),
                                    size = Size(barW, barH),
                                    cornerRadius = CornerRadius(6f, 6f),
                                )
                            }
                        }
                        val inspected = uc.daily.getOrNull(selectedDayIndex.coerceIn(0, uc.daily.lastIndex))
                        inspected?.let { day ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(text = day.date, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text(
                                    text = "${ContextUsageEngine.formatCompactTokens(day.processedTokens, isZh)} tokens · ${formatTraceCostUsd(day.estimatedCostUsd, isZh)}",
                                    color = palette.primaryAccent,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp,
                                )
                            }
                        }
                    }
                }
            }

            // Providers breakdown
            if (uc.providers.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.groupedRowBg,
                    border = BorderStroke(0.6.dp, palette.groupedBorder),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (isZh) "供应商分布" else "By Provider",
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        uc.providers.forEach { p ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(text = p.provider, color = palette.primaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    text = "${ContextUsageEngine.formatCompactTokens(p.tokens, isZh)} · ${formatTraceCostUsd(p.costUsd, isZh)}",
                                    color = palette.groupedSecondaryText,
                                    fontSize = 13.sp,
                                )
                            }
                        }
                    }
                }
            }

            // Wallet Balance & Recent Transactions
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.groupedRowBg,
                border = BorderStroke(0.6.dp, palette.groupedBorder),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TelegramIcon(TelegramGlyph.TON_DIAMOND, tint = palette.primaryAccent, size = 20.dp)
                        Text(
                            text = if (isZh) "账户余额与交易流水" else "Wallet & Credits",
                            color = palette.primaryText,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text(text = "Stars", color = palette.groupedSecondaryText, fontSize = 12.sp)
                            Text(text = "${uc.starsBalance}", color = palette.primaryText, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(text = if (isZh) "算力额度" else "Credits", color = palette.groupedSecondaryText, fontSize = 12.sp)
                            Text(
                                text = String.format(Locale.US, "%.2f %s", uc.creditsBalance, uc.currency),
                                color = palette.statusGreenText,
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp,
                            )
                        }
                    }
                    if (uc.transactions.isNotEmpty()) {
                        HorizontalDivider(color = palette.groupedBorder, thickness = 0.6.dp)
                        uc.transactions.take(10).forEach { tx ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = tx.title, color = palette.primaryText, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (tx.timeLabel.isNotBlank()) {
                                        Text(text = tx.timeLabel, color = palette.groupedSecondaryText, fontSize = 11.sp)
                                    }
                                }
                                Text(
                                    text = (if (tx.amount >= 0) "+${tx.amount}" else "${tx.amount}") + " ${tx.kind}",
                                    color = if (tx.amount >= 0) palette.statusGreenText else palette.primaryText,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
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
private fun UsageKpiCard(
    title: String,
    value: String,
    palette: TelegramPalette,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = palette.groupedRowBg,
        border = BorderStroke(0.6.dp, palette.groupedBorder),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = title, color = palette.groupedSecondaryText, fontSize = 12.sp)
            Text(text = value, color = palette.primaryText, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        }
    }
}

// ============================================================================
// 4. Routines (Cron), Pending Approvals & Background Tasks Screen
// ============================================================================

@Composable
fun RoutinesAndTasksScreen(
    state: TelegramUiState,
    palette: TelegramPalette,
    isZh: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onCreateRoutine: (String, String, String) -> Unit,
    onToggleRoutine: (String, Boolean) -> Unit,
    onRunRoutine: (String) -> Unit,
    onDeleteRoutine: (String) -> Unit,
    onDecideApproval: (String, Boolean) -> Unit,
    onApproveTask: (String, Boolean) -> Unit,
    onWakeTask: (String) -> Unit,
    onStopTask: (String) -> Unit,
) {
    val rt = state.routinesTasks
    var showCreateDialog by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newSchedule by remember { mutableStateOf("0 9 * * *") }
    var newPrompt by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.sheetBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack) {
                TelegramIcon(TelegramGlyph.BACK, tint = palette.primaryText, size = 22.dp)
            }
            Text(
                text = if (isZh) "定时任务、审批与后台任务" else "Routines, Approvals & Tasks",
                color = palette.primaryText,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { showCreateDialog = true }) {
                TelegramIcon(TelegramGlyph.PLUS, tint = palette.primaryAccent, size = 20.dp)
            }
            IconButton(onClick = onRefresh) {
                TelegramIcon(TelegramGlyph.RETRY_REFRESH, tint = palette.primaryAccent, size = 20.dp)
            }
        }

        if (rt.loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.primaryAccent)
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Pending HITL Approvals
            val pendingApprovals = rt.approvals.filter { it.status.equals("pending", ignoreCase = true) }
            if (pendingApprovals.isNotEmpty()) {
                item {
                    Text(
                        text = if (isZh) "待你审批 (${pendingApprovals.size})" else "Pending Approvals (${pendingApprovals.size})",
                        color = palette.warningTextColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                items(pendingApprovals, key = { "appr-${it.id}" }) { appr ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = palette.warningSoftBg,
                        border = BorderStroke(0.75.dp, palette.warningColor.copy(alpha = 0.5f)),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                Text(text = appr.toolName, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text(text = appr.riskTier, color = palette.warningTextColor, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                            Text(text = appr.summary, color = palette.secondaryText, fontSize = 13.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { onDecideApproval(appr.id, true) },
                                    colors = ButtonDefaults.buttonColors(containerColor = palette.approveActionBg),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(if (isZh) "批准执行" else "Approve", color = Color.White)
                                }
                                OutlinedButton(
                                    onClick = { onDecideApproval(appr.id, false) },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(if (isZh) "拒绝" else "Deny", color = palette.destructiveRed)
                                }
                            }
                        }
                    }
                }
            }

            // Routines (Cron Jobs)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isZh) "定时例行任务 (${rt.routines.size})" else "Scheduled Routines (${rt.routines.size})",
                        color = palette.groupedSecondaryText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    TextButton(onClick = { showCreateDialog = true }) {
                        Text(if (isZh) "+ 新建" else "+ New")
                    }
                }
            }
            if (rt.routines.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.groupedRowBg,
                    ) {
                        Text(
                            text = if (isZh) "暂无定时任务，点击右上角 + 创建每天自动执行的智能体例程。" else "No routines yet. Tap + to schedule an agent routine.",
                            color = palette.groupedSecondaryText,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }
            } else {
                items(rt.routines, key = { "cron-${it.id}" }) { job ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = palette.groupedRowBg,
                        border = BorderStroke(0.6.dp, palette.groupedBorder),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = job.name, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                    Text(text = job.schedule, color = palette.primaryAccent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                                Switch(checked = job.enabled, onCheckedChange = { onToggleRoutine(job.id, it) })
                            }
                            Text(text = job.prompt, color = palette.secondaryText, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (job.lastRunStatus.isNotBlank()) {
                                Text(text = job.lastRunStatus, color = palette.groupedSecondaryText, fontSize = 11.sp)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onRunRoutine(job.id) }) {
                                    TelegramIcon(TelegramGlyph.PLAY, tint = palette.primaryAccent, size = 16.dp)
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (isZh) "立即运行" else "Run Now", fontSize = 12.sp)
                                }
                                TextButton(onClick = { onDeleteRoutine(job.id) }) {
                                    TelegramIcon(TelegramGlyph.TRASH, tint = palette.destructiveRed, size = 16.dp)
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (isZh) "删除" else "Delete", color = palette.destructiveRed, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            // Active Background & Server Tasks
            val allBg = state.backgroundTasks
            if (allBg.isNotEmpty()) {
                item {
                    Text(
                        text = if (isZh) "后台运行任务 (${allBg.size})" else "Background Tasks (${allBg.size})",
                        color = palette.groupedSecondaryText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                items(allBg, key = { "bgt-${it.id}" }) { task ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = palette.groupedRowBg,
                        border = BorderStroke(0.6.dp, palette.groupedBorder),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TelegramIcon(TelegramGlyph.MINI_APP_GRID, tint = palette.primaryAccent, size = 20.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = task.title, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text(text = "${task.status.wire} · ${task.detail}", color = palette.groupedSecondaryText, fontSize = 12.sp)
                            }
                            if (task.status == BackgroundTaskStatus.SLEEPING || task.status == BackgroundTaskStatus.WAITING) {
                                TextButton(onClick = {
                                    if (task.kind == BackgroundTaskKind.SERVER_TASK) onApproveTask(task.id, true) else onWakeTask(task.id)
                                }) {
                                    Text(if (isZh) "唤醒/批准" else "Wake")
                                }
                            }
                            TextButton(onClick = { onStopTask(task.id) }) {
                                Text(if (isZh) "停止" else "Stop", color = palette.destructiveRed)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        TelegramModalOverlay(onDismiss = { showCreateDialog = false }) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 24.dp),
                shape = RoundedCornerShape(22.dp),
                color = palette.sheetBg,
                border = BorderStroke(0.75.dp, palette.groupedBorder),
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (isZh) "新建定时例行任务" else "Create Scheduled Routine",
                        color = palette.primaryText,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                    )
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text(if (isZh) "任务名称" else "Routine Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newSchedule,
                        onValueChange = { newSchedule = it },
                        label = { Text(if (isZh) "Cron 表达式（如 0 9 * * *）" else "Cron Schedule") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newPrompt,
                        onValueChange = { newPrompt = it },
                        label = { Text(if (isZh) "执行指令提示词" else "Agent Prompt") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { showCreateDialog = false }) { Text(if (isZh) "取消" else "Cancel") }
                        Button(
                            onClick = {
                                onCreateRoutine(newName, newSchedule, newPrompt)
                                newName = ""
                                newPrompt = ""
                                showCreateDialog = false
                            },
                        ) {
                            Text(if (isZh) "创建" else "Create")
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// 5. In-Chat Mobile Browser Sheet (Desktop v2.1.11 parity)
// ============================================================================

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InChatBrowserSheet(
    browser: InChatBrowserState,
    palette: TelegramPalette,
    isZh: Boolean,
    onUpdateState: (String?, String?, Boolean?) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!browser.visible || !isSafeInChatBrowserUrl(browser.url)) return
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    TelegramModalOverlay(onDismiss = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 28.dp),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = palette.sheetBg,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding(),
            ) {
                // Toolbar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(onClick = onDismiss) {
                        TelegramIcon(TelegramGlyph.CLOSE, tint = palette.primaryText, size = 20.dp)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = browser.title.ifBlank { browser.url },
                            color = palette.primaryText,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = browser.url,
                            color = palette.groupedSecondaryText,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { if (webViewRef?.canGoBack() == true) webViewRef?.goBack() }) {
                        TelegramIcon(TelegramGlyph.CHEVRON_LEFT, tint = palette.secondaryText, size = 18.dp)
                    }
                    IconButton(onClick = { if (webViewRef?.canGoForward() == true) webViewRef?.goForward() }) {
                        TelegramIcon(TelegramGlyph.CHEVRON_RIGHT, tint = palette.secondaryText, size = 18.dp)
                    }
                    IconButton(onClick = { webViewRef?.reload() }) {
                        TelegramIcon(TelegramGlyph.RETRY_REFRESH, tint = palette.secondaryText, size = 18.dp)
                    }
                    IconButton(onClick = { clipboard.setText(AnnotatedString(browser.url)) }) {
                        TelegramIcon(TelegramGlyph.COPY, tint = palette.secondaryText, size = 18.dp)
                    }
                    IconButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(browser.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        },
                    ) {
                        TelegramIcon(TelegramGlyph.SHARE_IOS, tint = palette.primaryAccent, size = 18.dp)
                    }
                }

                if (browser.isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.primaryAccent)
                }

                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            webChromeClient = object : WebChromeClient() {
                                override fun onReceivedTitle(view: WebView?, title: String?) {
                                    if (!title.isNullOrBlank()) onUpdateState(null, title, null)
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val target = request?.url?.toString().orEmpty()
                                    return !isSafeInChatBrowserUrl(target)
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    onUpdateState(url, null, true)
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    onUpdateState(url, view?.title, false)
                                }
                            }
                            webViewRef = this
                            loadUrl(browser.url)
                        }
                    },
                    update = { wv ->
                        webViewRef = wv
                    },
                )
            }
        }
    }
}

// ============================================================================
// 6. Post-Update What's New Sheet (Desktop v2.0.14 parity -> v2.5.0)
// ============================================================================

@Composable
fun WhatsNewSheet(
    visible: Boolean,
    palette: TelegramPalette,
    isZh: Boolean,
    onDismiss: () -> Unit,
) {
    if (!visible) return
    TelegramModalOverlay(onDismiss = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp)
                .padding(horizontal = 16.dp, vertical = 22.dp),
            shape = RoundedCornerShape(24.dp),
            color = palette.sheetBg,
            border = BorderStroke(0.75.dp, palette.groupedBorder),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TelegramIcon(TelegramGlyph.HERMES_SPARK, tint = palette.primaryAccent, size = 20.dp)
                        Text(
                            text = if (isZh) "Fabushi v${FabushiWhatsNewCatalog.CURRENT_RELEASE_VERSION} 更新亮点" else "What's New in v${FabushiWhatsNewCatalog.CURRENT_RELEASE_VERSION}",
                            color = palette.primaryText,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        TelegramIcon(TelegramGlyph.CLOSE, tint = palette.secondaryText, size = 20.dp)
                    }
                }

                FabushiWhatsNewCatalog.HIGHLIGHTS_V250.forEach { item ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = palette.groupedRowBg,
                        border = BorderStroke(0.5.dp, palette.groupedBorder),
                    ) {
                        Column(modifier = Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = item.badge.uppercase(Locale.ROOT),
                                color = palette.primaryAccent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = if (isZh) item.titleZh else item.titleEn,
                                color = palette.primaryText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                            )
                            Text(
                                text = if (isZh) item.bodyZh else item.bodyEn,
                                color = palette.groupedSecondaryText,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                        }
                    }
                }

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(if (isZh) "开始体验" else "Got It", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

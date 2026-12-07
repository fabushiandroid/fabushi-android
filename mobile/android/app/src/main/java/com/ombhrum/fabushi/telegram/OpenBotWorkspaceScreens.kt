package com.ombhrum.fabushi.telegram

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.browser.customtabs.CustomTabsIntent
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
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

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
    onOpenCommunity: () -> Unit = {},
    onOpenBilling: () -> Unit = {},
    onOpenContentHub: () -> Unit = {},
    onOpenOrca: () -> Unit = {},
) {
    val activeBgTasks = state.backgroundTasks.count { it.status.isActive }
    val pendingApprovals = state.routinesTasks.approvals.count { it.status.equals("pending", ignoreCase = true) }
    val orcaNeedsYouCount = state.orcaInboxState.needsYouItems.size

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
                        glyph = TelegramGlyph.BELL,
                        title = if (isZh) "Orca 收件箱与 24 模板" else "Orca Inbox & Gallery",
                        badge = orcaNeedsYouCount.takeIf { it > 0 }?.toString(),
                        badgeWarn = orcaNeedsYouCount > 0,
                        palette = palette,
                        onClick = { onDismiss(); onOpenOrca() },
                    )
                    WorkspaceDrawerRow(
                        glyph = TelegramGlyph.SHARE_IOS,
                        title = if (isZh) "Bluesky 社区动态" else "Community (ATProto)",
                        badge = state.communityState.unreadNotificationCount.takeIf { it > 0 }?.toString(),
                        palette = palette,
                        onClick = { onDismiss(); onOpenCommunity() },
                    )
                    WorkspaceDrawerRow(
                        glyph = TelegramGlyph.MUSIC_NOTE,
                        title = if (isZh) "内容与创作中心" else "Content Hub",
                        badge = if (state.contentHubState.nowPlaying != null) "♪" else null,
                        palette = palette,
                        onClick = { onDismiss(); onOpenContentHub() },
                    )
                    WorkspaceDrawerRow(
                        glyph = TelegramGlyph.TON_DIAMOND,
                        title = if (isZh) "订阅套餐与多通道计费" else "Billing & Subscriptions",
                        badge = state.billingState.takeIf { it.lastSyncedAtMs > 0L }?.activePlanId?.uppercase(Locale.ROOT),
                        palette = palette,
                        onClick = { onDismiss(); onOpenBilling() },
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
    onDiagnoseApp: (String) -> Unit = onProbeApp,
    onReconnectApp: (String) -> Unit = {},
    onOpenContentHub: (() -> Unit)? = null,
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
            if (onOpenContentHub != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = palette.groupedRowBg,
                        border = BorderStroke(0.75.dp, palette.primaryAccent.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(onClick = onOpenContentHub),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TelegramIcon(TelegramGlyph.MUSIC_NOTE, tint = palette.primaryAccent, size = 20.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isZh) "探索内容与创作中心" else "Explore Content Hub",
                                    color = palette.primaryText,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                )
                                Text(
                                    text = if (isZh) "图书阅读器 · 音乐 · 游戏 · 小程序商店 · 我的创作" else "Books · Music · Games · App Store · My Creations",
                                    color = palette.groupedSecondaryText,
                                    fontSize = 11.sp,
                                )
                            }
                            TelegramIcon(TelegramGlyph.CHEVRON_RIGHT, tint = palette.primaryAccent, size = 16.dp)
                        }
                    }
                }
            }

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
                                    if (conn != null && !conn.lastError.isNullOrBlank()) {
                                        Text(
                                            text = conn.lastError,
                                            color = palette.warningTextColor,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                val needsReauth = conn?.status.equals("needs_reauth", ignoreCase = true)
                                val hasError = conn?.status.equals("error", ignoreCase = true)
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = when {
                                        needsReauth -> palette.warningSoftBg
                                        hasError -> palette.destructiveRed.copy(alpha = 0.14f)
                                        conn != null -> palette.successSoftBg
                                        else -> palette.primaryAccent.copy(alpha = 0.14f)
                                    },
                                ) {
                                    Text(
                                        text = when {
                                            needsReauth -> if (isZh) "需重连" else "Reauth"
                                            hasError -> if (isZh) "异常" else "Error"
                                            conn != null -> if (isZh) "已连接" else "Connected"
                                            else -> if (isZh) "配置" else "Connect"
                                        },
                                        color = when {
                                            needsReauth -> palette.warningTextColor
                                            hasError -> palette.destructiveRed
                                            conn != null -> palette.statusGreenText
                                            else -> palette.primaryAccent
                                        },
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
                            val needsReauth = conn.status.equals("needs_reauth", ignoreCase = true)
                            val isErr = conn.status.equals("error", ignoreCase = true)
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = when {
                                    needsReauth -> palette.warningSoftBg
                                    isErr -> palette.destructiveRed.copy(alpha = 0.12f)
                                    else -> palette.successSoftBg
                                },
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = when {
                                            needsReauth -> if (isZh) "状态：需要重新授权 (${conn.status})" else "Status: Needs Reauth (${conn.status})"
                                            isErr -> if (isZh) "状态：连接异常" else "Status: Connection Error"
                                            else -> if (isZh) "状态：已连接 (${conn.discoveredTools.size} 个工具)" else "Status: Connected (${conn.discoveredTools.size} tools)"
                                        },
                                        color = when {
                                            needsReauth -> palette.warningTextColor
                                            isErr -> palette.destructiveRed
                                            else -> palette.statusGreenText
                                        },
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                    )
                                    conn.accountLabel?.let {
                                        Text(text = it, color = palette.primaryText, fontSize = 12.sp)
                                    }
                                    conn.lastError?.takeIf { it.isNotBlank() }?.let { errTxt ->
                                        Text(text = errTxt, color = palette.warningTextColor, fontSize = 12.sp)
                                    }
                                }
                            }
                            if (needsReauth || isErr) {
                                Button(
                                    onClick = { onReconnectApp(app.appId) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = palette.primaryAccent,
                                        contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(if (isZh) "一键重新连接授权" else "Reconnect Connector")
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onDiagnoseApp(app.appId) }, modifier = Modifier.weight(1f)) {
                                    Text(if (isZh) "诊断健康度" else "Diagnose")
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
    onOpenBilling: (() -> Unit)? = null,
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
            if (onOpenBilling != null) {
                TextButton(onClick = onOpenBilling) {
                    Text(if (isZh) "订阅计费" else "Billing", color = palette.primaryAccent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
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
    onInspectTask: (BackgroundTaskItem) -> Unit = {},
    onRefreshWorkflows: () -> Unit = {},
    onCreateOrUpdateWorkflow: (
        id: String?,
        name: String,
        description: String,
        schedule: String?,
        timezone: String,
        executionMode: String,
        definitionJson: String,
        enabled: Boolean,
    ) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onValidateWorkflow: (String) -> Unit = {},
    onDeleteWorkflow: (String) -> Unit = {},
    onRunWorkflow: (id: String, dryRun: Boolean) -> Unit = { _, _ -> },
    onPauseOrResumeWorkflow: (id: String, pause: Boolean) -> Unit = { _, _ -> },
    onLoadWorkflowRuns: (String) -> Unit = {},
    onResumeWorkflowRunCheckpoint: (runId: String, approved: Boolean, note: String) -> Unit = { _, _, _ -> },
    onPreviewSchedule: (schedule: String, timezone: String, count: Int) -> Unit = { _, _, _ -> },
    onLoadCronHistory: (String) -> Unit = {},
) {
    val rt = state.routinesTasks
    val wfState = state.workflowsState
    var showCreateDialog by remember { mutableStateOf(false) }
    var showCreateWorkflowDialog by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newSchedule by remember { mutableStateOf("0 9 * * *") }
    var newPrompt by remember { mutableStateOf("") }
    var scheduleValidationError by remember { mutableStateOf<String?>(null) }
    var calendarMode by remember { mutableIntStateOf(0) } // 0 = Upcoming (6), 1 = 44-Day Strip
    var expandedWorkflowId by remember { mutableStateOf<String?>(null) }
    var expandedCronHistoryId by remember { mutableStateOf<String?>(null) }
    var previewCronExpr by remember { mutableStateOf("0 9 * * 1-5") }
    var previewTz by remember { mutableStateOf("Asia/Shanghai") }
    var checkpointNoteDraft by remember { mutableStateOf("") }
    var wfNameDraft by remember { mutableStateOf("") }
    var wfDescDraft by remember { mutableStateOf("") }
    var wfScheduleDraft by remember { mutableStateOf("0 9 * * *") }
    var wfTzDraft by remember { mutableStateOf("UTC") }
    var wfModeDraft by remember { mutableStateOf("workflow") }
    var wfJsonDraft by remember { mutableStateOf("""{"steps":[{"id":"step1","kind":"agent","prompt":"Summarize daily updates"}]}""") }
    val calendarDays = remember(rt.routines) { buildRoutineCalendarDays(LocalDate.now(), rt.routines, ROUTINE_CALENDAR_DAYS) }
    val upcomingRuns = remember(rt.routines) { computeUpcomingRoutineRuns(rt.routines, limit = ROUTINE_UPCOMING_LIMIT) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.sheetBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("workflows-routines-screen"),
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
                text = if (isZh) "工作流、纯脚本定时与任务" else "Workflows, Schedules & Tasks",
                color = palette.primaryText,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { scheduleValidationError = null; showCreateDialog = true }) {
                TelegramIcon(TelegramGlyph.PLUS, tint = palette.primaryAccent, size = 20.dp)
            }
            IconButton(onClick = { onRefresh(); onRefreshWorkflows() }) {
                TelegramIcon(TelegramGlyph.RETRY_REFRESH, tint = palette.primaryAccent, size = 20.dp)
            }
        }

        if (rt.loading || wfState.loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.primaryAccent)
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Mobile 44-Day / Upcoming Routine Calendar (`F24`, `UPCOMING_LIMIT = 6`)
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.groupedRowBg,
                    border = BorderStroke(0.6.dp, palette.groupedBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (isZh) "例行排期日历 (${ROUTINE_CALENDAR_DAYS} 天)" else "Routine Schedule ($ROUTINE_CALENDAR_DAYS Days)",
                                color = palette.primaryText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf(
                                    0 to (if (isZh) "即将运行" else "Upcoming"),
                                    1 to (if (isZh) "44 天日历" else "44-Day"),
                                ).forEach { (idx, label) ->
                                    val sel = calendarMode == idx
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (sel) palette.primaryAccent else palette.inputBg,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .clickable { calendarMode = idx },
                                    ) {
                                        Text(
                                            text = label,
                                            color = if (sel) wcagOnAccentTextColor(palette.primaryAccent) else palette.primaryText,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                        }

                        if (calendarMode == 0) {
                            if (upcomingRuns.isEmpty()) {
                                Text(
                                    text = if (isZh) "暂无已启用的定时排期（最小间隔 >= 3 分钟）" else "No enabled upcoming runs (min interval >= 3m)",
                                    color = palette.groupedSecondaryText,
                                    fontSize = 12.sp,
                                )
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    upcomingRuns.forEach { run ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = "${run.routineName} (${run.schedule})",
                                                color = palette.primaryText,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Text(
                                                text = run.formattedLocalTime,
                                                color = palette.primaryAccent,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                calendarDays.forEach { day ->
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (day.scheduledRoutineCount > 0) palette.primaryAccent.copy(alpha = 0.16f) else palette.inputBg,
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            Text(day.dayOfWeekShort, color = palette.groupedSecondaryText, fontSize = 10.sp)
                                            Text("${day.dayOfMonth}", color = palette.primaryText, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                            Text(
                                                text = if (day.scheduledRoutineCount > 0) "${day.scheduledRoutineCount}•" else "—",
                                                color = if (day.scheduledRoutineCount > 0) palette.primaryAccent else palette.groupedSecondaryText,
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
                    TextButton(onClick = { scheduleValidationError = null; showCreateDialog = true }) {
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
                    val historyExpanded = expandedCronHistoryId == job.id
                    val historyItems = wfState.cronHistoryByJobId[job.id].orEmpty()
                    val isScriptMode = job.executionMode.equals("script", ignoreCase = true)
                    val isWorkflowMode = job.executionMode.equals("workflow", ignoreCase = true)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = palette.groupedRowBg,
                        border = BorderStroke(0.6.dp, palette.groupedBorder),
                        modifier = Modifier.testTag("cron-job-card-${job.id}"),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(text = job.name, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                        // V55 Script / Workflow Execution Mode Badge (`R9`)
                                        val badgeTint = when {
                                            isScriptMode -> palette.statusGreenText
                                            isWorkflowMode -> palette.primaryAccent
                                            else -> palette.secondaryText
                                        }
                                        Surface(shape = RoundedCornerShape(6.dp), color = badgeTint.copy(alpha = 0.14f)) {
                                            Text(
                                                text = when {
                                                    isScriptMode -> if (isZh) "纯脚本·0 Token" else "Script · 0-tok"
                                                    isWorkflowMode -> if (isZh) "工作流" else "Workflow"
                                                    else -> if (isZh) "智能体" else "Agent"
                                                },
                                                color = badgeTint,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                    Text(
                                        text = "${job.schedule} · ${job.timezone.ifBlank { "UTC" }}",
                                        color = palette.primaryAccent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                                Switch(checked = job.enabled, onCheckedChange = { onToggleRoutine(job.id, it) })
                            }
                            if (isScriptMode && (!job.scriptProgram.isNullOrBlank() || !job.interpreter.isNullOrBlank())) {
                                Text(
                                    text = listOfNotNull(job.interpreter, job.scriptProgram, job.scriptCwd).joinToString(" · "),
                                    color = palette.statusGreenText,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            } else if (job.prompt.isNotBlank()) {
                                Text(text = job.prompt, color = palette.secondaryText, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            if (job.lastRunStatus.isNotBlank()) {
                                Text(text = job.lastRunStatus, color = palette.groupedSecondaryText, fontSize = 11.sp)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = { onRunRoutine(job.id) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    TelegramIcon(TelegramGlyph.PLAY, tint = palette.primaryAccent, size = 14.dp)
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (isZh) "立即运行" else "Run", fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        if (historyExpanded) {
                                            expandedCronHistoryId = null
                                        } else {
                                            expandedCronHistoryId = job.id
                                            onLoadCronHistory(job.id)
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag("cron-history-toggle-${job.id}"),
                                ) {
                                    Text(if (isZh) "执行历史" else "History", fontSize = 11.sp)
                                }
                                TextButton(onClick = { onDeleteRoutine(job.id) }) {
                                    Text(if (isZh) "删除" else "Delete", color = palette.destructiveRed, fontSize = 11.sp)
                                }
                            }
                            if (historyExpanded) {
                                HorizontalDivider(color = palette.groupedBorder, thickness = 0.5.dp)
                                if (historyItems.isEmpty()) {
                                    Text(
                                        text = if (isZh) "暂无历史执行记录" else "No execution history yet",
                                        color = palette.groupedSecondaryText,
                                        fontSize = 11.sp,
                                    )
                                } else {
                                    historyItems.take(6).forEach { h ->
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(palette.inputBg)
                                                .padding(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text(
                                                    text = h.status.uppercase(Locale.ROOT),
                                                    color = if (h.error.isNullOrBlank()) palette.statusGreenText else palette.destructiveRed,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                                if (h.runId.isNotBlank()) {
                                                    Text(h.runId.take(10), color = palette.groupedSecondaryText, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                                                }
                                            }
                                            if (h.output.isNotBlank()) {
                                                Text(h.output, color = palette.primaryText, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            }
                                            if (!h.error.isNullOrBlank()) {
                                                Text(h.error, color = palette.destructiveRed, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // R9: Unified Internal Workflows Manager (List / Create / Validate / Run / Dry-Run / Pause / Resume / HumanCheckpoint)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isZh) "统一工作流 (${wfState.workflows.size})" else "Unified Workflows (${wfState.workflows.size})",
                        color = palette.groupedSecondaryText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    TextButton(
                        onClick = { showCreateWorkflowDialog = true },
                        modifier = Modifier.testTag("workflows-new-button"),
                    ) {
                        Text(if (isZh) "+ 新建工作流" else "+ New Workflow", color = palette.primaryAccent, fontSize = 12.sp)
                    }
                }
            }
            if (!wfState.error.isNullOrBlank()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.destructiveRed.copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(wfState.error, color = palette.destructiveRed, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
                    }
                }
            }
            if (wfState.workflows.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.groupedRowBg,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (isZh) "暂无服务端工作流，点击“+ 新建工作流”创建带人工审批节点或多步骤脚本的自动化流程。" else "No workflows yet. Tap + New Workflow to build automated or checkpointed flows.",
                            color = palette.groupedSecondaryText,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            } else {
                items(wfState.workflows, key = { "u-wf-${it.id}" }) { wf ->
                    val runsExpanded = expandedWorkflowId == wf.id
                    val runs = wfState.runsByWorkflowId[wf.id].orEmpty()
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = palette.groupedRowBg,
                        border = BorderStroke(0.6.dp, palette.groupedBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("workflow-card-${wf.id}"),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(wf.name, color = palette.primaryText, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        Surface(shape = RoundedCornerShape(6.dp), color = palette.primaryAccent.copy(alpha = 0.14f)) {
                                            Text(
                                                text = wf.executionMode.uppercase(Locale.ROOT),
                                                color = palette.primaryAccent,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                            )
                                        }
                                        if (wf.paused) {
                                            Surface(shape = RoundedCornerShape(6.dp), color = palette.warningSoftBg) {
                                                Text(
                                                    text = if (isZh) "已暂停" else "Paused",
                                                    color = palette.warningTextColor,
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                    }
                                    val meta = buildList {
                                        if (!wf.schedule.isNullOrBlank()) add("${wf.schedule} (${wf.timezone})")
                                        if (wf.stepCount > 0) add(if (isZh) "${wf.stepCount} 步骤" else "${wf.stepCount} steps")
                                        if (wf.lastRunStatus.isNotBlank()) add(wf.lastRunStatus)
                                    }.joinToString(" · ")
                                    if (meta.isNotBlank()) {
                                        Text(meta, color = palette.groupedSecondaryText, fontSize = 11.sp)
                                    }
                                }
                            }
                            if (wf.description.isNotBlank()) {
                                Text(wf.description, color = palette.secondaryText, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Button(
                                    onClick = { onRunWorkflow(wf.id, false) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                                ) {
                                    Text(if (isZh) "运行" else "Run", fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = { onRunWorkflow(wf.id, true) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(if (isZh) "演练" else "Dry-Run", fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = { onPauseOrResumeWorkflow(wf.id, !wf.paused) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(if (wf.paused) (if (isZh) "恢复" else "Resume") else (if (isZh) "暂停" else "Pause"), fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        if (runsExpanded) {
                                            expandedWorkflowId = null
                                        } else {
                                            expandedWorkflowId = wf.id
                                            onLoadWorkflowRuns(wf.id)
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(if (isZh) "记录" else "Runs", fontSize = 11.sp)
                                }
                                TextButton(onClick = { onDeleteWorkflow(wf.id) }) {
                                    Text(if (isZh) "删除" else "Delete", color = palette.destructiveRed, fontSize = 11.sp)
                                }
                            }

                            if (runsExpanded) {
                                HorizontalDivider(color = palette.groupedBorder, thickness = 0.5.dp)
                                if (runs.isEmpty()) {
                                    Text(
                                        text = if (isZh) "暂无运行记录" else "No runs recorded yet",
                                        color = palette.groupedSecondaryText,
                                        fontSize = 11.sp,
                                    )
                                } else {
                                    runs.take(5).forEach { run ->
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (run.isWaitingCheckpoint) palette.warningSoftBg else palette.inputBg,
                                            border = BorderStroke(
                                                0.6.dp,
                                                if (run.isWaitingCheckpoint) palette.warningColor else palette.groupedBorder,
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("workflow-run-${run.runId}"),
                                        ) {
                                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                ) {
                                                    Text(
                                                        text = "${run.status.uppercase(Locale.ROOT)}" + if (run.dryRun) " (DRY)" else "",
                                                        color = if (run.isWaitingCheckpoint) palette.warningTextColor else palette.primaryAccent,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 11.sp,
                                                    )
                                                    Text(run.runId.take(12), color = palette.groupedSecondaryText, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                                                }
                                                if (run.output.isNotBlank()) {
                                                    Text(run.output, color = palette.primaryText, fontSize = 11.sp, maxLines = 3)
                                                }
                                                if (!run.error.isNullOrBlank()) {
                                                    Text(run.error, color = palette.destructiveRed, fontSize = 11.sp)
                                                }
                                                run.steps.forEach { st ->
                                                    Text(
                                                        text = "• ${st.name} [${st.status}]" + (st.durationMs?.let { " (${it}ms)" } ?: ""),
                                                        color = palette.secondaryText,
                                                        fontSize = 11.sp,
                                                    )
                                                }
                                                // R9: HumanCheckpoint Approval Resume Card
                                                if (run.isWaitingCheckpoint) {
                                                    Surface(
                                                        shape = RoundedCornerShape(10.dp),
                                                        color = palette.surfaceColor,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .testTag("workflow-human-checkpoint-${run.runId}"),
                                                    ) {
                                                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                            Text(
                                                                text = run.checkpointPrompt?.takeIf { it.isNotBlank() }
                                                                    ?: if (isZh) "工作流停在人工审批检查点，确认是否继续执行？" else "HumanCheckpoint awaiting your approval to resume",
                                                                color = palette.warningTextColor,
                                                                fontWeight = FontWeight.SemiBold,
                                                                fontSize = 12.sp,
                                                            )
                                                            OutlinedTextField(
                                                                value = checkpointNoteDraft,
                                                                onValueChange = { checkpointNoteDraft = it },
                                                                label = { Text(if (isZh) "审批备注（可选）" else "Note (optional)", fontSize = 11.sp) },
                                                                singleLine = true,
                                                                modifier = Modifier.fillMaxWidth(),
                                                            )
                                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                                Button(
                                                                    onClick = {
                                                                        onResumeWorkflowRunCheckpoint(run.runId, true, checkpointNoteDraft.trim())
                                                                        checkpointNoteDraft = ""
                                                                    },
                                                                    colors = ButtonDefaults.buttonColors(containerColor = palette.approveActionBg, contentColor = Color.White),
                                                                    modifier = Modifier.weight(1f),
                                                                ) {
                                                                    Text(if (isZh) "批准继续" else "Approve & Resume", fontSize = 11.sp)
                                                                }
                                                                OutlinedButton(
                                                                    onClick = {
                                                                        onResumeWorkflowRunCheckpoint(run.runId, false, checkpointNoteDraft.trim())
                                                                        checkpointNoteDraft = ""
                                                                    },
                                                                    modifier = Modifier.weight(1f),
                                                                ) {
                                                                    Text(if (isZh) "驳回" else "Reject", color = palette.destructiveRed, fontSize = 11.sp)
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // R9: Cron Schedule Previewer with IANA Timezone
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.groupedRowBg,
                    border = BorderStroke(0.6.dp, palette.groupedBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("schedule-preview-card"),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (isZh) "Cron 排期预览 (IANA 时区)" else "Cron Schedule Preview (IANA TZ)",
                            color = palette.primaryText,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = previewCronExpr,
                                onValueChange = { previewCronExpr = it },
                                label = { Text("Cron / @monthly") },
                                singleLine = true,
                                modifier = Modifier.weight(1.2f),
                            )
                            OutlinedTextField(
                                value = previewTz,
                                onValueChange = { previewTz = it },
                                label = { Text("IANA TZ") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf("UTC", "Asia/Shanghai", "America/Los_Angeles").forEach { tz ->
                                    val sel = previewTz == tz
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (sel) palette.primaryAccent else palette.inputBg,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .clickable { previewTz = tz },
                                    ) {
                                        Text(
                                            text = tz.substringAfterLast('/'),
                                            color = if (sel) Color.White else palette.secondaryText,
                                            fontSize = 10.sp,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                            Button(
                                enabled = previewCronExpr.isNotBlank(),
                                onClick = { onPreviewSchedule(previewCronExpr.trim(), previewTz.trim().ifBlank { "UTC" }, 5) },
                                colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                            ) {
                                Text(if (isZh) "预览触发时间" else "Preview", fontSize = 11.sp)
                            }
                        }
                        if (wfState.schedulePreviewRuns.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                wfState.schedulePreviewRuns.forEachIndexed { idx, runTs ->
                                    Text(
                                        text = "${idx + 1}. $runTs",
                                        color = palette.primaryAccent,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Workflows / Global Runs Inspection (`F24`)
            if (state.cloudComputer.globalTasks.isNotEmpty()) {
                item {
                    Text(
                        text = if (isZh) "工作流运行记录 (${state.cloudComputer.globalTasks.size})" else "Workflow Runs (${state.cloudComputer.globalTasks.size})",
                        color = palette.groupedSecondaryText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                items(state.cloudComputer.globalTasks, key = { "wf-${it.id}" }) { wf ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = palette.groupedRowBg,
                        border = BorderStroke(0.6.dp, palette.groupedBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(wf.title, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text(wf.state.label, color = palette.primaryAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (wf.detail.isNotBlank()) {
                                Text(wf.detail, color = palette.groupedSecondaryText, fontSize = 12.sp)
                            }
                            LinearProgressIndicator(
                                progress = { (wf.progressPercent.coerceIn(0, 100)) / 100f },
                                modifier = Modifier.fillMaxWidth(),
                                color = palette.primaryAccent,
                            )
                        }
                    }
                }
            }

            // Unified Hermes + Mika Background Tasks (`Wake` / `Inspect` / `Stop`)
            val allBg = state.backgroundTasks
            if (allBg.isNotEmpty()) {
                item {
                    Text(
                        text = if (isZh) "统一后台任务 · Hermes & Mika (${allBg.size})" else "Unified Background Tasks · Hermes & Mika (${allBg.size})",
                        color = palette.groupedSecondaryText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                items(allBg, key = { "bgt-${it.id}" }) { task ->
                    val isMika = task.kind == BackgroundTaskKind.MIKA_PHONE
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = palette.groupedRowBg,
                        border = BorderStroke(0.6.dp, palette.groupedBorder),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isMika) palette.sleepVioletColor.copy(alpha = 0.20f) else palette.primaryAccent.copy(alpha = 0.16f),
                                ) {
                                    Text(
                                        text = if (isMika) "Mika" else "Hermes",
                                        color = if (isMika) palette.sleepVioletColor else palette.primaryAccent,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = task.title, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    Text(text = "${task.status.wire} · ${task.detail}", color = palette.groupedSecondaryText, fontSize = 12.sp)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (task.status == BackgroundTaskStatus.SLEEPING || task.status == BackgroundTaskStatus.WAITING) {
                                    OutlinedButton(onClick = {
                                        if (task.kind == BackgroundTaskKind.SERVER_TASK) onApproveTask(task.id, true) else onWakeTask(task.id)
                                    }) {
                                        Text(if (isZh) "唤醒/批准" else "Wake", fontSize = 12.sp)
                                    }
                                }
                                OutlinedButton(onClick = { onInspectTask(task) }) {
                                    Text(if (isZh) "查看详情" else "Inspect", fontSize = 12.sp)
                                }
                                TextButton(onClick = { onStopTask(task.id) }) {
                                    Text(if (isZh) "停止" else "Stop", color = palette.destructiveRed, fontSize = 12.sp)
                                }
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
                        onValueChange = {
                            newSchedule = it
                            scheduleValidationError = validateRoutineCronInterval(it).exceptionOrNull()?.message
                        },
                        label = { Text(if (isZh) "Cron 表达式（间隔 >= 3 分钟，如 0 9 * * *）" else "Cron Schedule (>= 3m interval)") },
                        singleLine = true,
                        isError = scheduleValidationError != null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (scheduleValidationError != null) {
                        Text(
                            text = scheduleValidationError!!,
                            color = palette.destructiveRed,
                            fontSize = 12.sp,
                        )
                    }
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
                                val check = validateRoutineCronInterval(newSchedule)
                                if (check.isFailure) {
                                    scheduleValidationError = check.exceptionOrNull()?.message
                                    return@Button
                                }
                                onCreateRoutine(newName, newSchedule, newPrompt)
                                newName = ""
                                newPrompt = ""
                                scheduleValidationError = null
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

    if (showCreateWorkflowDialog) {
        TelegramModalOverlay(onDismiss = { showCreateWorkflowDialog = false }) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 24.dp),
                shape = RoundedCornerShape(22.dp),
                color = palette.sheetBg,
                border = BorderStroke(0.75.dp, palette.groupedBorder),
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = if (isZh) "创建 / 校验工作流" else "Create & Validate Workflow",
                        color = palette.primaryText,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                    )
                    OutlinedTextField(
                        value = wfNameDraft,
                        onValueChange = { wfNameDraft = it },
                        label = { Text(if (isZh) "工作流名称" else "Workflow Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = wfDescDraft,
                        onValueChange = { wfDescDraft = it },
                        label = { Text(if (isZh) "说明（可选）" else "Description (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("workflow", "script", "agent").forEach { mode ->
                            val sel = wfModeDraft == mode
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (sel) palette.primaryAccent else palette.inputBg,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { wfModeDraft = mode },
                            ) {
                                Text(
                                    text = mode.uppercase(Locale.ROOT),
                                    color = if (sel) Color.White else palette.primaryText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = wfScheduleDraft,
                            onValueChange = { wfScheduleDraft = it },
                            label = { Text("Cron (optional)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = wfTzDraft,
                            onValueChange = { wfTzDraft = it },
                            label = { Text("IANA TZ") },
                            singleLine = true,
                            modifier = Modifier.weight(0.9f),
                        )
                    }
                    OutlinedTextField(
                        value = wfJsonDraft,
                        onValueChange = { wfJsonDraft = it },
                        label = { Text(if (isZh) "工作流定义 JSON" else "Workflow Definition JSON") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!wfState.lastValidationMessage.isNullOrBlank()) {
                        Text(
                            text = wfState.lastValidationMessage,
                            color = if (wfState.lastValidationValid == true) palette.statusGreenText else palette.destructiveRed,
                            fontSize = 12.sp,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        TextButton(onClick = { showCreateWorkflowDialog = false }) {
                            Text(if (isZh) "取消" else "Cancel")
                        }
                        OutlinedButton(onClick = { onValidateWorkflow(wfJsonDraft) }) {
                            Text(if (isZh) "校验" else "Validate", fontSize = 12.sp)
                        }
                        Button(
                            enabled = wfNameDraft.isNotBlank(),
                            onClick = {
                                onCreateOrUpdateWorkflow(
                                    null,
                                    wfNameDraft.trim(),
                                    wfDescDraft.trim(),
                                    wfScheduleDraft.trim().ifBlank { null },
                                    wfTzDraft.trim().ifBlank { "UTC" },
                                    wfModeDraft,
                                    wfJsonDraft.trim().ifBlank { "{}" },
                                    true,
                                )
                                wfNameDraft = ""
                                wfDescDraft = ""
                                showCreateWorkflowDialog = false
                            },
                        ) {
                            Text(if (isZh) "保存" else "Save", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// 5. In-Chat Mobile Browser Sheet — Takeover Resume, OAuth Custom Tabs & Download Safeguards (`F22`, `R19`, `E13`)
// ============================================================================

private val DANGEROUS_EXECUTABLE_EXTENSIONS: Set<String> = setOf(
    "apk", "xapk", "apks", "apkm", "aab",
    "exe", "msi", "bat", "cmd", "com", "scr", "ps1", "vbs",
    "sh", "bash", "zsh", "dex", "jar",
    "dmg", "pkg", "appimage", "bin", "so", "elf", "deb", "rpm",
)

private val DANGEROUS_EXECUTABLE_MIMES: Set<String> = setOf(
    "application/vnd.android.package-archive",
    "application/x-apk",
    "application/x-android-package-archive",
    "application/x-msdownload",
    "application/x-msdos-program",
    "application/vnd.microsoft.portable-executable",
    "application/x-ms-installer",
    "application/x-msi",
    "application/x-bat",
    "application/x-sh",
    "application/x-shellscript",
    "application/x-executable",
    "application/x-dosexec",
    "application/java-archive",
    "application/x-mach-binary",
    "application/x-apple-diskimage",
    "application/x-debian-package",
    "application/x-rpm",
)

private val URL_SCHEME_PREFIX_REGEX = Regex("""^[A-Za-z][A-Za-z0-9+.-]*://""")
private val CD_FILENAME_STAR_REGEX = Regex("""(?i)\bfilename\*\s*=\s*(?:"([^"]*)"|'([^']*)'|([^;\r\n]+))""")
private val CD_FILENAME_REGEX = Regex("""(?i)\bfilename\s*=\s*(?:"((?:\\.|[^"\\])*)"|'((?:\\.|[^'\\])*)'|([^;\r\n]+))""")

private fun safePercentDecodeOnce(input: String, decodePlusAsSpace: Boolean = false): String {
    if (!input.contains('%') && (!decodePlusAsSpace || !input.contains('+'))) return input
    val bytes = java.io.ByteArrayOutputStream(input.length)
    var i = 0
    while (i < input.length) {
        val ch = input[i]
        if (ch == '%' && i + 2 < input.length) {
            val hi = Character.digit(input[i + 1], 16)
            val lo = Character.digit(input[i + 2], 16)
            if (hi >= 0 && lo >= 0) {
                bytes.write((hi shl 4) or lo)
                i += 3
                continue
            }
        }
        if (decodePlusAsSpace && ch == '+') {
            bytes.write(' '.code)
            i++
        } else {
            val cp = input.codePointAt(i)
            val charCount = Character.charCount(cp)
            val utf8 = input.substring(i, i + charCount).toByteArray(Charsets.UTF_8)
            bytes.write(utf8, 0, utf8.size)
            i += charCount
        }
    }
    return String(bytes.toByteArray(), Charsets.UTF_8)
}

private fun safePercentDecode(input: String, decodePlusAsSpace: Boolean = false): String {
    val first = safePercentDecodeOnce(input, decodePlusAsSpace)
    return if (first != input && first.contains('%')) {
        safePercentDecodeOnce(first, decodePlusAsSpace)
    } else first
}

private fun extractContentDispositionFilenames(rawHeader: String): List<String> {
    if (rawHeader.isBlank()) return emptyList()
    val out = mutableListOf<String>()
    CD_FILENAME_STAR_REGEX.findAll(rawHeader).forEach { match ->
        val rawVal = (match.groupValues[1].ifEmpty {
            match.groupValues[2].ifEmpty { match.groupValues[3] }
        }).trim()
        if (rawVal.isNotEmpty()) {
            val idx1 = rawVal.indexOf('\'')
            val idx2 = if (idx1 >= 0) rawVal.indexOf('\'', idx1 + 1) else -1
            val encodedPart = if (idx2 >= 0) rawVal.substring(idx2 + 1) else rawVal
            val decoded = safePercentDecode(encodedPart).trim()
            if (decoded.isNotEmpty()) out += decoded
            if (encodedPart.isNotEmpty() && encodedPart != decoded) out += encodedPart
        }
    }
    CD_FILENAME_REGEX.findAll(rawHeader).forEach { match ->
        val rawVal = (match.groupValues[1].ifEmpty {
            match.groupValues[2].ifEmpty { match.groupValues[3] }
        }).trim()
        if (rawVal.isNotEmpty()) {
            val unescaped = rawVal.replace(Regex("""\\(.)"""), "$1").trim()
            if (unescaped.isNotEmpty()) {
                out += unescaped
                val decoded = safePercentDecode(unescaped).trim()
                if (decoded.isNotEmpty() && decoded != unescaped) out += decoded
            }
        }
    }
    return out
}

private fun stripUrlSchemeAndAuthority(raw: String): String {
    if (!URL_SCHEME_PREFIX_REGEX.containsMatchIn(raw)) return raw
    val afterScheme = raw.substringAfter("://")
    val slashIdx = afterScheme.indexOf('/')
    return if (slashIdx >= 0) afterScheme.substring(slashIdx) else ""
}

private fun hasDangerousExecutableExtension(candidate: String): Boolean {
    if (candidate.isBlank()) return false
    val variants = listOf(candidate, safePercentDecode(candidate))
    for (variant in variants) {
        val leaf = variant
            .replace('\\', '/')
            .substringAfterLast('/')
            .trim { ch -> ch <= ' ' || ch.isISOControl() || ch == '"' || ch == '\'' || ch == ';' }
            .trimEnd { ch -> ch <= ' ' || ch.isISOControl() || ch == '.' || ch == '"' || ch == '\'' || ch == ';' }
        val dotIdx = leaf.lastIndexOf('.')
        if (dotIdx in 0 until leaf.lastIndex) {
            val ext = leaf.substring(dotIdx + 1).lowercase(Locale.ROOT)
            if (ext in DANGEROUS_EXECUTABLE_EXTENSIONS) return true
        }
    }
    return false
}

/**
 * Pure-JVM executable / binary download detector (`F22`, `E13`):
 * flags `.apk`/`.exe`/`.sh`/`.dex`/`.jar`/etc. across MIME types, RFC 6266 / RFC 5987
 * `Content-Disposition` filenames, percent-encoded URL paths, trailing dots, and query parameters
 * (stripping `scheme://host` so `.com` hostnames never false-positive) so `InChatBrowserSheet`
 * ALWAYS gates them behind an explicit user confirmation dialog.
 */
@JvmOverloads
fun isDangerousExecutableDownload(
    urlOrFilename: String,
    mimeType: String? = null,
    contentDisposition: String? = null,
): Boolean {
    val normMime = mimeType?.trim()?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim().orEmpty()
    if (normMime in DANGEROUS_EXECUTABLE_MIMES) return true

    if (!contentDisposition.isNullOrBlank()) {
        val cdNames = extractContentDispositionFilenames(contentDisposition)
        if (cdNames.any(::hasDangerousExecutableExtension)) return true
    }

    val trimmed = urlOrFilename.trim()
    if (trimmed.isEmpty()) return false

    // Also inspect RFC 6266 / RFC 5987 headers passed directly in `urlOrFilename`
    if (trimmed.contains("filename", ignoreCase = true)) {
        val inlineCdNames = extractContentDispositionFilenames(trimmed)
        if (inlineCdNames.any(::hasDangerousExecutableExtension)) return true
    }

    val withoutFragment = trimmed.substringBefore('#')
    val pathOnly = stripUrlSchemeAndAuthority(withoutFragment.substringBefore('?'))
    if (hasDangerousExecutableExtension(pathOnly) || hasDangerousExecutableExtension(safePercentDecode(pathOnly))) {
        return true
    }

    val queryOnly = withoutFragment.substringAfter('?', "")
    if (queryOnly.isNotEmpty()) {
        for (pair in queryOnly.split('&', ';')) {
            if (pair.isBlank()) continue
            val rawVal = pair.substringAfter('=', pair).trim()
            if (rawVal.isEmpty()) continue
            val decodedVal = safePercentDecode(rawVal, decodePlusAsSpace = true)
            val cleanedVal = stripUrlSchemeAndAuthority(decodedVal).substringBefore('?').substringBefore('#')
            val cleanedRaw = stripUrlSchemeAndAuthority(rawVal).substringBefore('?').substringBefore('#')
            if (hasDangerousExecutableExtension(cleanedVal) || hasDangerousExecutableExtension(cleanedRaw)) {
                return true
            }
            if (decodedVal.contains("filename", ignoreCase = true)) {
                if (extractContentDispositionFilenames(decodedVal).any(::hasDangerousExecutableExtension)) {
                    return true
                }
            }
        }
    }
    return false
}

internal enum class RedirectedDownloadDecision {
    ALLOW,
    BLOCK_UNSAFE_URL,
    REQUIRE_EXECUTABLE_CONFIRMATION,
}

internal fun evaluateRedirectedDownloadResponse(
    userConfirmed: Boolean,
    finalUrl: String,
    responseContentType: String?,
    responseContentDisposition: String?,
): RedirectedDownloadDecision {
    if (!isSafeInChatBrowserUrl(finalUrl)) return RedirectedDownloadDecision.BLOCK_UNSAFE_URL
    if (!userConfirmed && isDangerousExecutableDownload(finalUrl, responseContentType, responseContentDisposition)) {
        return RedirectedDownloadDecision.REQUIRE_EXECUTABLE_CONFIRMATION
    }
    return RedirectedDownloadDecision.ALLOW
}

private fun resolveBrowserDownloadFilename(
    url: String,
    contentDisposition: String?,
    mimeType: String?,
): String {
    val fromCd = contentDisposition?.let(::extractContentDispositionFilenames)
        ?.firstOrNull { it.isNotBlank() }
        ?.replace('\\', '/')
        ?.substringAfterLast('/')
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    if (fromCd != null) return fromCd
    val guessed = runCatching { URLUtil.guessFileName(url, contentDisposition, mimeType) }
        .getOrNull()
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    if (guessed != null) return guessed
    return stripUrlSchemeAndAuthority(url.substringBefore('?').substringBefore('#'))
        .substringAfterLast('/')
        .ifBlank { "download.bin" }
}

private data class PendingBrowserDownload(
    val url: String,
    val filename: String,
    val mimeType: String?,
    val host: String,
    val contentDisposition: String? = null,
)

private sealed interface DownloadExecutionResult {
    data class Success(val file: File, val resolvedMime: String?) : DownloadExecutionResult
    data class NeedsConfirmation(val pending: PendingBrowserDownload) : DownloadExecutionResult
}

private val browserDownloadClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
}

private const val MAX_BROWSER_DOWNLOAD_BYTES = 64L * 1024L * 1024L

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InChatBrowserSheet(
    browser: InChatBrowserState,
    palette: TelegramPalette,
    isZh: Boolean,
    onUpdateState: (String?, String?, Boolean?) -> Unit,
    onDismiss: () -> Unit,
    onResumeBotTakeover: () -> Unit = {},
    onOpenCustomTab: ((String) -> Unit)? = null,
    onShowToast: (String) -> Unit = {},
    onReportNavigationFailed: (String) -> Unit = {},
    onReloadBrowser: () -> Unit = {},
) {
    if (!browser.visible || !isSafeInChatBrowserUrl(browser.url)) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var lastLoadedUrl by remember { mutableStateOf(browser.url) }
    var lastReloadNonce by remember { mutableIntStateOf(browser.reloadNonce) }
    var pendingExecutableDownload by remember { mutableStateOf<PendingBrowserDownload?>(null) }
    var downloadActiveName by remember { mutableStateOf<String?>(null) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    wv.destroy()
                }
            }
            webViewRef = null
        }
    }

    val latestIsZh by rememberUpdatedState(isZh)
    val latestOnUpdateState by rememberUpdatedState(onUpdateState)
    val latestOnShowToast by rememberUpdatedState(onShowToast)
    val latestOnOpenCustomTab by rememberUpdatedState(onOpenCustomTab)
    val latestOnReportNavigationFailed by rememberUpdatedState(onReportNavigationFailed)

    val launchCustomTabSafe: (String) -> Unit = { targetUrl ->
        if (isSafeInChatBrowserUrl(targetUrl)) {
            val openCustom = latestOnOpenCustomTab
            if (openCustom != null) {
                openCustom(targetUrl)
            } else {
                val ok = runCatching {
                    CustomTabsIntent.Builder()
                        .setShowTitle(true)
                        .build()
                        .launchUrl(context, Uri.parse(targetUrl))
                }.isSuccess
                if (!ok) {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
            }
        } else {
            latestOnShowToast(if (latestIsZh) "已拦截不安全的链接协议" else "Blocked unsafe URL scheme")
        }
    }
    val latestLaunchCustomTabSafe by rememberUpdatedState(launchCustomTabSafe)

    val startDownload: (PendingBrowserDownload, Boolean) -> Unit = { dl, userConfirmed ->
        if (!isSafeInChatBrowserUrl(dl.url)) {
            latestOnShowToast(if (latestIsZh) "已拦截不安全的下载链接" else "Blocked unsafe download URL")
        } else {
            downloadActiveName = dl.filename
            downloadProgress = 0.05f
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching<DownloadExecutionResult> {
                        val req = Request.Builder().url(dl.url).get().build()
                        browserDownloadClient.newCall(req).execute().use { resp ->
                            check(resp.isSuccessful) { "HTTP ${resp.code}" }
                            val finalUrl = resp.request.url.toString()
                            val respContentType = resp.header("Content-Type") ?: dl.mimeType
                            val respContentDisp = resp.header("Content-Disposition") ?: dl.contentDisposition
                            when (
                                evaluateRedirectedDownloadResponse(
                                    userConfirmed = userConfirmed,
                                    finalUrl = finalUrl,
                                    responseContentType = respContentType,
                                    responseContentDisposition = respContentDisp,
                                )
                            ) {
                                RedirectedDownloadDecision.BLOCK_UNSAFE_URL -> {
                                    error(if (latestIsZh) "已拦截重定向到不安全的下载链接" else "Blocked unsafe redirected download URL")
                                }
                                RedirectedDownloadDecision.REQUIRE_EXECUTABLE_CONFIRMATION -> {
                                    val resolvedName = resolveBrowserDownloadFilename(finalUrl, respContentDisp, respContentType)
                                    val resolvedHost = resp.request.url.host
                                    return@use DownloadExecutionResult.NeedsConfirmation(
                                        PendingBrowserDownload(
                                            url = finalUrl,
                                            filename = resolvedName,
                                            mimeType = respContentType,
                                            host = resolvedHost,
                                            contentDisposition = respContentDisp,
                                        ),
                                    )
                                }
                                RedirectedDownloadDecision.ALLOW -> Unit
                            }

                            val body = resp.body
                            val contentLen = body.contentLength()
                            val dir = File(context.cacheDir, "downloads").apply { mkdirs() }
                            val rawFileName = resolveBrowserDownloadFilename(finalUrl, respContentDisp, respContentType)
                            val safeName = rawFileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "download.bin" }
                            val target = File(dir, safeName)
                            var written = 0L
                            var lastReportedPct = 0.05f
                            body.byteStream().use { input ->
                                FileOutputStream(target).use { output ->
                                    val buf = ByteArray(16 * 1024)
                                    while (true) {
                                        val read = input.read(buf)
                                        if (read <= 0) break
                                        written += read
                                        check(written <= MAX_BROWSER_DOWNLOAD_BYTES) { "Download exceeds 64 MiB limit" }
                                        output.write(buf, 0, read)
                                        if (contentLen > 0L) {
                                            val pct = (written.toFloat() / contentLen.toFloat()).coerceIn(0.05f, 0.99f)
                                            if (pct - lastReportedPct >= 0.02f || pct >= 0.99f) {
                                                lastReportedPct = pct
                                                withContext(Dispatchers.Main) {
                                                    downloadProgress = pct
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            DownloadExecutionResult.Success(target, respContentType)
                        }
                    }
                }
                downloadActiveName = null
                downloadProgress = 0f
                res.onSuccess { outcome ->
                    when (outcome) {
                        is DownloadExecutionResult.NeedsConfirmation -> {
                            pendingExecutableDownload = outcome.pending
                        }
                        is DownloadExecutionResult.Success -> {
                            val file = outcome.file
                            latestOnShowToast(if (latestIsZh) "已下载：${file.name}" else "Downloaded: ${file.name}")
                            runCatching {
                                val uri = FileProvider.getUriForFile(context, "${context.packageName}.media", file)
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = outcome.resolvedMime ?: "application/octet-stream"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(share, file.name))
                            }
                        }
                    }
                }.onFailure { err ->
                    latestOnShowToast(if (latestIsZh) "下载失败：${err.message}" else "Download failed: ${err.message}")
                }
            }
        }
    }
    val latestStartDownload by rememberUpdatedState(startDownload)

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
                    IconButton(onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("url", browser.url))
                        onShowToast(if (isZh) "已复制链接" else "Link copied")
                    }) {
                        TelegramIcon(TelegramGlyph.COPY, tint = palette.secondaryText, size = 18.dp)
                    }
                    // OAuth Custom Tab Launch Action
                    IconButton(onClick = { launchCustomTabSafe(browser.url) }) {
                        TelegramIcon(
                            TelegramGlyph.SHARE_IOS,
                            tint = if (browser.isOAuthFlow) palette.warningColor else palette.primaryAccent,
                            size = 18.dp,
                        )
                    }
                }

                if (browser.isOAuthFlow) {
                    Surface(
                        color = palette.groupedRowBg,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = if (isZh) "OAuth 登录建议使用系统安全标签页" else "Use Custom Tab for secure OAuth sign-in",
                                color = palette.groupedSecondaryText,
                                fontSize = 11.sp,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { launchCustomTabSafe(browser.url) }) {
                                Text(if (isZh) "用 Custom Tab 打开" else "Custom Tab", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                if (browser.isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.primaryAccent)
                }

                // Live Download Progress Bar
                downloadActiveName?.let { dlName ->
                    Surface(color = palette.groupedRowBg, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = if (isZh) "正在下载：$dlName (${(downloadProgress * 100).toInt()}%)" else "Downloading: $dlName (${(downloadProgress * 100).toInt()}%)",
                                color = palette.primaryText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            LinearProgressIndicator(
                                progress = { downloadProgress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                                color = palette.primaryAccent,
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    if (!browser.launchReady) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp)
                                .testTag("miniapp-launch-preparing"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            CircularProgressIndicator(color = palette.primaryAccent, modifier = Modifier.size(30.dp))
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = if (isZh) "正在签名小程序会话…" else "Preparing signed MiniApp session…",
                                color = palette.secondaryText,
                                fontSize = 13.sp,
                            )
                        }
                    } else {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    settings.setSupportMultipleWindows(true)
                                    settings.javaScriptCanOpenWindowsAutomatically = true
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onReceivedTitle(view: WebView?, title: String?) {
                                            if (!title.isNullOrBlank()) latestOnUpdateState(null, title, null)
                                        }

                                        override fun onCreateWindow(
                                            view: WebView?,
                                            isDialog: Boolean,
                                            isUserGesture: Boolean,
                                            resultMsg: Message?,
                                        ): Boolean {
                                            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                            val popup = WebView(ctx).apply {
                                                settings.allowFileAccess = false
                                                settings.allowContentAccess = false
                                                webViewClient = object : WebViewClient() {
                                                    override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                                                        val target = req?.url?.toString().orEmpty()
                                                        if (isSafeInChatBrowserUrl(target)) {
                                                            if (isOAuthBrowserUrl(target)) {
                                                                latestLaunchCustomTabSafe(target)
                                                            } else {
                                                                lastLoadedUrl = target
                                                                view?.loadUrl(target)
                                                            }
                                                        } else {
                                                            latestOnShowToast(if (latestIsZh) "已拦截不安全的弹窗链接" else "Blocked unsafe popup URL")
                                                        }
                                                        v?.stopLoading()
                                                        v?.post { runCatching { v.destroy() } }
                                                        return true
                                                    }
                                                }
                                            }
                                            transport.webView = popup
                                            resultMsg.sendToTarget()
                                            return true
                                        }
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                            val target = request?.url?.toString().orEmpty()
                                            return !isSafeInChatBrowserUrl(target)
                                        }

                                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                            if (!url.isNullOrBlank() && isSafeInChatBrowserUrl(url)) {
                                                lastLoadedUrl = url
                                            }
                                            latestOnUpdateState(url, null, true)
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            if (!url.isNullOrBlank() && isSafeInChatBrowserUrl(url)) {
                                                lastLoadedUrl = url
                                            }
                                            latestOnUpdateState(url, view?.title, false)
                                        }

                                        override fun onReceivedError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            error: WebResourceError?,
                                        ) {
                                            if (request?.isForMainFrame == true) {
                                                val desc = error?.description?.toString()?.takeIf { it.isNotBlank() }
                                                    ?: if (latestIsZh) "页面加载失败" else "Navigation failed"
                                                latestOnReportNavigationFailed(desc)
                                            }
                                        }
                                    }
                                    setDownloadListener { dlUrl, _, contentDisposition, mimeType, _ ->
                                        if (!isSafeInChatBrowserUrl(dlUrl)) {
                                            latestOnShowToast(if (latestIsZh) "已拦截不安全的下载协议" else "Blocked unsafe download scheme")
                                            return@setDownloadListener
                                        }
                                        val guessedName = resolveBrowserDownloadFilename(dlUrl, contentDisposition, mimeType)
                                        val host = runCatching { URI(dlUrl).host.orEmpty() }.getOrDefault("")
                                        val pending = PendingBrowserDownload(dlUrl, guessedName, mimeType, host, contentDisposition)
                                        if (isDangerousExecutableDownload(guessedName, mimeType, contentDisposition) ||
                                            isDangerousExecutableDownload(dlUrl, mimeType, contentDisposition)
                                        ) {
                                            pendingExecutableDownload = pending
                                        } else {
                                            latestStartDownload(pending, false)
                                        }
                                    }
                                    webViewRef = this
                                    lastLoadedUrl = browser.url
                                    loadUrl(browser.url)
                                }
                            },
                            update = { wv ->
                                webViewRef = wv
                                if (browser.reloadNonce != lastReloadNonce) {
                                    lastReloadNonce = browser.reloadNonce
                                    if (isSafeInChatBrowserUrl(browser.url)) {
                                        lastLoadedUrl = browser.url
                                        wv.loadUrl(browser.url)
                                    } else {
                                        wv.reload()
                                    }
                                } else if (browser.url != lastLoadedUrl && isSafeInChatBrowserUrl(browser.url)) {
                                    lastLoadedUrl = browser.url
                                    if (wv.url != browser.url) {
                                        wv.loadUrl(browser.url)
                                    }
                                }
                            },
                        )
                    }

                    // R6: Visible NavigationFailed Error State + Explicit Reload CTA
                    if (browser.navigationFailed) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(palette.sheetBg.copy(alpha = 0.96f))
                                .padding(24.dp)
                                .testTag("miniapp-navigation-failed-card"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = palette.groupedRowBg,
                                border = BorderStroke(0.8.dp, palette.destructiveRed.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    TelegramIcon(TelegramGlyph.INFO_CIRCLE, tint = palette.destructiveRed, size = 28.dp)
                                    Text(
                                        text = if (isZh) "页面加载失败 (NavigationFailed)" else "Page Failed to Load",
                                        color = palette.primaryText,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                    )
                                    Text(
                                        text = browser.errorMessage?.takeIf { it.isNotBlank() }
                                            ?: if (isZh) "无法连接到目标页面，请检查网络后重新加载。" else "Could not reach the page. Check your connection and reload.",
                                        color = palette.secondaryText,
                                        fontSize = 12.sp,
                                    )
                                    Button(
                                        onClick = {
                                            onReloadBrowser()
                                            if (isSafeInChatBrowserUrl(browser.url)) {
                                                webViewRef?.loadUrl(browser.url)
                                            } else {
                                                webViewRef?.reload()
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = palette.primaryAccent,
                                            contentColor = Color.White,
                                        ),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.testTag("miniapp-navigation-reload-button"),
                                    ) {
                                        TelegramIcon(TelegramGlyph.RETRY_REFRESH, tint = Color.White, size = 16.dp)
                                        Spacer(Modifier.width(6.dp))
                                        Text(if (isZh) "重新加载" else "Reload", fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                }

                // Sticky Browser Takeover Resume Footer CTA (`F22`, `R19`, `E13`)
                if (browser.takeoverMode) {
                    HorizontalDivider(color = palette.groupedBorder, thickness = 0.75.dp)
                    Surface(
                        color = palette.groupedRowBg,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("in-chat-browser-takeover-footer"),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (browser.takeoverInstruction.isNotBlank()) {
                                Text(
                                    text = browser.takeoverInstruction,
                                    color = palette.groupedSecondaryText,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Button(
                                onClick = onResumeBotTakeover,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.approveActionBg,
                                    contentColor = Color.White,
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("in-chat-browser-resume-bot-cta"),
                            ) {
                                Text(
                                    text = if (isZh) "我已完成操作 — 恢复智能体" else "I'm done — Resume Bot",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Executable Download Safeguard Confirmation Dialog (`F22`, `E13`)
    pendingExecutableDownload?.let { dl ->
        AlertDialog(
            onDismissRequest = { pendingExecutableDownload = null },
            containerColor = palette.modalBg,
            titleContentColor = palette.primaryText,
            textContentColor = palette.primaryText,
            title = { Text(if (isZh) "可执行文件下载安全提醒" else "Executable Download Warning") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (isZh) "检测到正在下载可执行或安装包文件，请确认来源可信后再继续：" else "You are about to download an executable or package file. Confirm you trust this source:",
                        color = palette.warningTextColor,
                        fontSize = 13.sp,
                    )
                    Text(text = "${if (isZh) "文件名" else "File"}: ${dl.filename}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    if (dl.host.isNotBlank()) {
                        Text(text = "${if (isZh) "来源主机" else "Host"}: ${dl.host}", color = palette.secondaryText, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingExecutableDownload = null
                        startDownload(dl, true)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.destructiveRed, contentColor = Color.White),
                ) {
                    Text(if (isZh) "信任并下载" else "Download Anyway")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingExecutableDownload = null }) {
                    Text(if (isZh) "取消拦截" else "Cancel")
                }
            },
        )
    }
}

// ============================================================================
// 6. Post-Update What's New Sheet (Desktop v2.7.1 parity -> Android v2.7.0)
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

                FabushiWhatsNewCatalog.HIGHLIGHTS_V260.forEach { item ->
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

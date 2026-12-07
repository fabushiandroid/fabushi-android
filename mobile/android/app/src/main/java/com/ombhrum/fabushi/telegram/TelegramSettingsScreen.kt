package com.ombhrum.fabushi.telegram

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ombhrum.fabushi.AndroidUpdatePhase
import com.ombhrum.fabushi.AndroidUpdateUiState
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Telegram iOS-Grade Grouped Inset Settings Screen (`F15`, `F02`, `F10`, `F34`):
 * Features centered 88dp Profile Hero with QR + Edit, collapsible Multi-Account Switcher,
 * borderless iOS Inset Grouped cards prioritizing Core Messaging settings first and
 * Ecosystem & AI tools neatly grouped below, truthful authenticated sessions, Sign Out,
 * live `zh-CN` <-> `en-US` switching, 4-tab Appearance Studio + Custom JSON Themes,
 * haptics & reduced-motion controls, and real `cacheDir` measurement/clearing.
 */
@Composable
fun TelegramSettingsScreen(
    state: TelegramUiState,
    updateState: AndroidUpdateUiState?,
    onSelectPage: (TelegramSettingsPage) -> Unit,
    onUpdateProfile: (displayName: String, username: String, bio: String) -> Unit,
    onUpdateTheme: ((TelegramThemeSettings) -> TelegramThemeSettings) -> Unit,
    onConfigurePasscode: (String) -> Unit,
    onDisablePasscode: () -> Unit,
    onLockAppNow: () -> Unit,
    onClearLocalMediaCache: () -> Unit,
    onUpsertCustomFolder: (title: String, contacts: Boolean, bots: Boolean, groups: Boolean, channels: Boolean, excludeMuted: Boolean) -> Unit,
    onDeleteCustomFolder: (String) -> Unit,
    onUpdatePowerAndNotifications: (Int, Boolean) -> Unit,
    onUpdateLanguageAndTranslate: (String, Boolean, Boolean) -> Unit,
    onConfigureServerEndpoint: (String, Boolean, String) -> Unit,
    onOpenTonWallet: () -> Unit,
    onOpenGlobalDharma: () -> Unit = {},
    onSetMagpieStrategy: (MagpieRoutingStrategy) -> Unit = {},
    onConfigureAiProvider: (String, String) -> Unit = { _, _ -> },
    onSyncModelsDev: () -> Unit = {},
    onCheckForUpdates: () -> Unit,
    onDownloadAndInstallUpdate: () -> Unit,
    onInitSplitKeyVault: (String) -> Unit = {},
    onRequestDeviceVaultSync: () -> Unit = {},
    onRefreshSessions: () -> Unit = {},
    onRevokeSession: (String) -> Unit = {},
    onRevokeOtherSessions: () -> Unit = {},
    onSignOut: () -> Unit = {},
    onBackToHome: () -> Unit,
    onOpenMarketplace: () -> Unit = {},
    onOpenUsage: () -> Unit = {},
    onOpenRoutines: () -> Unit = {},
    onOpenWhatsNew: () -> Unit = {},
    onValidateCustomTheme: ((String) -> Result<JSONObject>)? = null,
    onSaveCustomTheme: (String) -> Unit = {},
    onDeleteCustomTheme: (String) -> Unit = {},
    onRefreshCustomThemes: () -> Unit = {},
    onSwitchAccount: (String) -> Unit = {},
    onAddAccount: (displayName: String, phone: String, username: String) -> Unit = { _, _, _ -> },
    onOpenBilling: () -> Unit = {},
    onOpenCommunity: () -> Unit = {},
    onOpenContentHub: () -> Unit = {},
    onOpenOrca: () -> Unit = {},
    onIssueMcpGrant: (String) -> Unit = {},
    onRevokeMcpGrant: (String) -> Unit = {},
    onRefreshIntegrations: () -> Unit = {},
    onConnectIntegrationApiKey: (integrationId: String, apiKey: String, baseUrl: String?) -> Unit = { _, _, _ -> },
    onActivateCredential: (String) -> Unit = {},
    onDeleteCredential: (String) -> Unit = {},
    onRefreshExtensionSignIn: () -> Unit = {},
    onAnswerExtensionSignIn: (requestId: String, number: Int) -> Unit = { _, _ -> },
    onDenyExtensionSignIn: (requestId: String, snooze: String?) -> Unit = { _, _ -> },
    onClearExtensionSignInSnooze: () -> Unit = {},
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val page = state.settingsPage
    val reducedMotion = state.themeSettings.chatDetails.reducedMotion

    BackHandler {
        if (page == TelegramSettingsPage.OVERVIEW) onBackToHome()
        else onSelectPage(TelegramSettingsPage.OVERVIEW)
    }

    AnimatedContent(
        targetState = page,
        transitionSpec = {
            if (reducedMotion) {
                fadeIn(snap(0)) togetherWith fadeOut(snap(0))
            } else {
                val forward = targetState != TelegramSettingsPage.OVERVIEW && initialState == TelegramSettingsPage.OVERVIEW
                if (forward) {
                    (slideInHorizontally(tween(220)) { it / 4 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(200)) { -it / 6 } + fadeOut(tween(150)))
                } else {
                    (slideInHorizontally(tween(220)) { -it / 4 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(200)) { it / 6 } + fadeOut(tween(150)))
                }
            }
        },
        label = "settingsPageTransition",
        modifier = Modifier
            .fillMaxSize()
            .background(palette.insetGroupedCanvasBg)
            .testTag("telegram-settings-screen"),
    ) { targetPage ->
        Column(modifier = Modifier.fillMaxSize()) {
            if (targetPage == TelegramSettingsPage.OVERVIEW) {
                SettingsOverviewContent(
                    state = state,
                    updateState = updateState,
                    onSelectPage = onSelectPage,
                    onOpenTonWallet = onOpenTonWallet,
                    onOpenGlobalDharma = onOpenGlobalDharma,
                    onCheckForUpdates = onCheckForUpdates,
                    onDownloadAndInstallUpdate = onDownloadAndInstallUpdate,
                    onSignOut = onSignOut,
                    onOpenMarketplace = onOpenMarketplace,
                    onOpenUsage = onOpenUsage,
                    onOpenRoutines = onOpenRoutines,
                    onOpenWhatsNew = onOpenWhatsNew,
                    onSwitchAccount = onSwitchAccount,
                    onAddAccount = onAddAccount,
                    onOpenBilling = onOpenBilling,
                    onOpenCommunity = onOpenCommunity,
                    onOpenContentHub = onOpenContentHub,
                    onOpenOrca = onOpenOrca,
                    onRefreshExtensionSignIn = onRefreshExtensionSignIn,
                    onAnswerExtensionSignIn = onAnswerExtensionSignIn,
                    onDenyExtensionSignIn = onDenyExtensionSignIn,
                    onClearExtensionSignInSnooze = onClearExtensionSignInSnooze,
                )
            } else {
                TelegramNavHeader(
                    title = localizedPageTitle(targetPage, strings),
                    backLabel = strings.settingsTitle,
                    onBack = { onSelectPage(TelegramSettingsPage.OVERVIEW) },
                )
                if (targetPage == TelegramSettingsPage.AI_PROVIDERS) {
                    AiProvidersSettingsContent(
                        gatewayState = state.magpieGateway,
                        onSetStrategy = onSetMagpieStrategy,
                        onConfigureProvider = onConfigureAiProvider,
                        onSyncModelsDev = onSyncModelsDev,
                        mcpGrants = state.remoteMcpGrants,
                        onIssueMcpGrant = onIssueMcpGrant,
                        onRevokeMcpGrant = onRevokeMcpGrant,
                        integrationsState = state.integrationsState,
                        onRefreshIntegrations = onRefreshIntegrations,
                        onConnectIntegrationApiKey = onConnectIntegrationApiKey,
                        onActivateCredential = onActivateCredential,
                        onDeleteCredential = onDeleteCredential,
                        extensionSignInState = state.extensionSignInState,
                        onRefreshExtensionSignIn = onRefreshExtensionSignIn,
                        onAnswerExtensionSignIn = onAnswerExtensionSignIn,
                        onDenyExtensionSignIn = onDenyExtensionSignIn,
                        onClearExtensionSignInSnooze = onClearExtensionSignInSnooze,
                    )
                } else {
                    SettingsSubPageContent(
                        page = targetPage,
                        state = state,
                        onUpdateProfile = onUpdateProfile,
                        onUpdateTheme = onUpdateTheme,
                        onConfigurePasscode = onConfigurePasscode,
                        onDisablePasscode = onDisablePasscode,
                        onLockAppNow = onLockAppNow,
                        onClearLocalMediaCache = onClearLocalMediaCache,
                        onUpsertCustomFolder = onUpsertCustomFolder,
                        onDeleteCustomFolder = onDeleteCustomFolder,
                        onUpdatePowerAndNotifications = onUpdatePowerAndNotifications,
                        onUpdateLanguageAndTranslate = onUpdateLanguageAndTranslate,
                        onConfigureServerEndpoint = onConfigureServerEndpoint,
                        onOpenTonWallet = onOpenTonWallet,
                        onInitSplitKeyVault = onInitSplitKeyVault,
                        onRequestDeviceVaultSync = onRequestDeviceVaultSync,
                        onRefreshSessions = onRefreshSessions,
                        onRevokeSession = onRevokeSession,
                        onRevokeOtherSessions = onRevokeOtherSessions,
                        onValidateCustomTheme = onValidateCustomTheme,
                        onSaveCustomTheme = onSaveCustomTheme,
                        onDeleteCustomTheme = onDeleteCustomTheme,
                        onRefreshCustomThemes = onRefreshCustomThemes,
                        onOpenBilling = onOpenBilling,
                        onRefreshExtensionSignIn = onRefreshExtensionSignIn,
                        onAnswerExtensionSignIn = onAnswerExtensionSignIn,
                        onDenyExtensionSignIn = onDenyExtensionSignIn,
                        onClearExtensionSignInSnooze = onClearExtensionSignInSnooze,
                    )
                }
            }
        }
    }
}

private fun localizedPageTitle(page: TelegramSettingsPage, strings: AppleUiStrings): String = when (page) {
    TelegramSettingsPage.OVERVIEW -> strings.settingsTitle
    TelegramSettingsPage.PROFILE_BIO -> strings.settingsProfile
    TelegramSettingsPage.CHAT_THEMES -> strings.settingsAppearance
    TelegramSettingsPage.PRIVACY_SECURITY -> strings.settingsPrivacySecurity
    TelegramSettingsPage.NOTIFICATIONS_SOUNDS -> strings.settingsNotifications
    TelegramSettingsPage.DATA_STORAGE -> strings.settingsDataStorage
    TelegramSettingsPage.CHAT_FOLDERS -> strings.settingsFolders
    TelegramSettingsPage.DEVICES_SESSIONS -> strings.settingsActiveSessions
    TelegramSettingsPage.POWER_SAVING -> strings.settingsPowerSaving
    TelegramSettingsPage.LANGUAGE_TRANSLATE -> strings.settingsLanguage
    TelegramSettingsPage.STARS_WALLET -> strings.settingsTonWallet
    TelegramSettingsPage.AI_PROVIDERS -> strings.settingsAiProviders
    TelegramSettingsPage.PROXY_SERVER -> strings.settingsServerProxy
}

@Composable
private fun SettingsOverviewContent(
    state: TelegramUiState,
    updateState: AndroidUpdateUiState?,
    onSelectPage: (TelegramSettingsPage) -> Unit,
    onOpenTonWallet: () -> Unit,
    onOpenGlobalDharma: () -> Unit,
    onCheckForUpdates: () -> Unit,
    onDownloadAndInstallUpdate: () -> Unit,
    onSignOut: () -> Unit,
    onOpenMarketplace: () -> Unit = {},
    onOpenUsage: () -> Unit = {},
    onOpenRoutines: () -> Unit = {},
    onOpenWhatsNew: () -> Unit = {},
    onSwitchAccount: (String) -> Unit = {},
    onAddAccount: (displayName: String, phone: String, username: String) -> Unit = { _, _, _ -> },
    onOpenBilling: () -> Unit = {},
    onOpenCommunity: () -> Unit = {},
    onOpenContentHub: () -> Unit = {},
    onOpenOrca: () -> Unit = {},
    onRefreshExtensionSignIn: () -> Unit = {},
    onAnswerExtensionSignIn: (requestId: String, number: Int) -> Unit = { _, _ -> },
    onDenyExtensionSignIn: (requestId: String, snooze: String?) -> Unit = { _, _ -> },
    onClearExtensionSignInSnooze: () -> Unit = {},
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val context = LocalContext.current
    val account = state.activeAccount
    var showAddAccountDialog by remember { mutableStateOf(false) }
    var showProfileQrDialog by remember { mutableStateOf(false) }
    var accountsExpanded by remember { mutableStateOf(false) }

    val displayName = account?.displayName?.takeIf { it.isNotBlank() }
        ?: if (state.offlineLocalMode) strings.offlineMode else strings.signedOutTitle
    val formattedHandle = account?.username?.takeIf { it.isNotBlank() }?.let {
        if (it.startsWith("@")) it else "@$it"
    }
    val detailParts = listOfNotNull(
        formattedHandle,
        account?.phone?.takeIf { it.isNotBlank() },
    )
    val heroSubtitle = if (detailParts.isNotEmpty()) {
        detailParts.joinToString(" · ")
    } else if (state.isAuthenticated) {
        account?.bio?.takeIf { it.isNotBlank() } ?: state.serverEndpoint
    } else {
        state.serverEndpoint
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Authentic Telegram iOS Profile Hero: top-left QR, top-right Edit, centered 88dp avatar + bold name + muted @handle · phone
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .clickable { showProfileQrDialog = true }
                            .testTag("settings-qr-button"),
                        contentAlignment = Alignment.Center,
                    ) {
                        TelegramIcon(
                            glyph = TelegramGlyph.QR_CODE,
                            tint = palette.topBarActionColor,
                            size = 22.dp,
                        )
                    }
                    if (state.isAuthenticated && !state.serverWsConnected) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = palette.insetCardBg,
                        ) {
                            Text(
                                text = if (strings.isEnglish) "Connecting…" else "同步中…",
                                color = palette.secondaryText,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }
                    Text(
                        text = if (strings.isEnglish) "Edit" else "编辑",
                        color = palette.topBarActionColor,
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelectPage(TelegramSettingsPage.PROFILE_BIO) }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .testTag("settings-edit-profile-button"),
                    )
                }

                Spacer(Modifier.height(4.dp))

                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onSelectPage(TelegramSettingsPage.PROFILE_BIO) }
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    TelegramAvatar(
                        idSeed = account?.id ?: "account-none",
                        title = displayName,
                        size = 88.dp,
                        online = state.isAuthenticated && state.serverWsConnected,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = displayName,
                        color = palette.primaryText,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = heroSubtitle,
                        color = palette.secondaryText,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // R14: Prominent Chrome Extension PKCE 3-Choice Sign-In Approval Card when pending
        if (state.extensionSignInState.requests.isNotEmpty()) {
            item {
                ExtensionSignInApprovalCard(
                    state = state.extensionSignInState,
                    isZh = !strings.isEnglish,
                    onRefresh = onRefreshExtensionSignIn,
                    onAnswer = onAnswerExtensionSignIn,
                    onDeny = onDenyExtensionSignIn,
                    onClearSnooze = onClearExtensionSignInSnooze,
                )
            }
        }

        // Collapsible Compact Multi-Account Switcher — ONLY rendered as its own card when `accounts.size > 1`
        if (state.accounts.size > 1) {
            item {
                SettingsInsetGroup(modifier = Modifier.testTag("settings-accounts-group")) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { accountsExpanded = !accountsExpanded }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        FlowerFruitPlushAvatar(
                            seed = account?.id ?: state.activeAccountId,
                            size = 29.dp,
                            ringKind = null,
                            isDark = palette.isDark,
                            reducedMotion = state.themeSettings.chatDetails.reducedMotion,
                        )
                        Text(
                            text = if (strings.isEnglish) {
                                "Accounts (${state.accounts.size})"
                            } else {
                                "多账号切换 (${state.accounts.size})"
                            },
                            color = palette.primaryText,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Normal,
                            modifier = Modifier.weight(1f),
                        )
                        TelegramIcon(
                            glyph = if (accountsExpanded) TelegramGlyph.CHEVRON_DOWN else TelegramGlyph.CHEVRON_RIGHT,
                            tint = palette.hintText,
                            size = 13.dp,
                        )
                    }
                    AnimatedVisibility(visible = accountsExpanded) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SettingsRowDivider()
                            state.accounts.forEachIndexed { idx, acc ->
                                val isActive = acc.id == state.activeAccountId
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSwitchAccount(acc.id) }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    FlowerFruitPlushAvatar(
                                        seed = acc.id,
                                        size = 32.dp,
                                        ringKind = null,
                                        isDark = palette.isDark,
                                        reducedMotion = state.themeSettings.chatDetails.reducedMotion,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = acc.displayName.ifBlank { acc.username.ifBlank { acc.id } },
                                            color = palette.primaryText,
                                            fontSize = 15.sp,
                                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val sub = acc.username.takeIf { it.isNotBlank() }?.let { if (it.startsWith("@")) it else "@$it" }
                                            ?: acc.phone.takeIf { it.isNotBlank() }
                                        if (sub != null) {
                                            Text(text = sub, color = palette.secondaryText, fontSize = 12.sp, maxLines = 1)
                                        }
                                    }
                                    if (isActive) {
                                        TelegramIcon(TelegramGlyph.CHECK_CIRCLE, tint = palette.primaryAccent, size = 18.dp)
                                    }
                                }
                                if (idx < state.accounts.lastIndex || state.accounts.size < 4) {
                                    SettingsRowDivider()
                                }
                            }
                            if (state.accounts.size < 4) {
                                SettingsAddAccountRow(
                                    count = state.accounts.size,
                                    isEnglish = strings.isEnglish,
                                    onClick = { showAddAccountDialog = true },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Core Messaging Group 1: Add Account (single-account mode), Profile, Devices & Sessions, Chat Folders
        item {
            SettingsInsetGroup {
                if (state.accounts.size <= 1 && state.accounts.size < 4) {
                    SettingsAddAccountRow(
                        count = state.accounts.size,
                        isEnglish = strings.isEnglish,
                        onClick = { showAddAccountDialog = true },
                        modifier = Modifier.testTag("settings-accounts-group"),
                    )
                    SettingsRowDivider()
                }
                SettingsInsetRow(
                    glyph = TelegramGlyph.CONTACTS,
                    badgeColor = Color(0xFF007AFF),
                    title = strings.settingsProfile,
                    trailingValue = formattedHandle.orEmpty(),
                    onClick = { onSelectPage(TelegramSettingsPage.PROFILE_BIO) },
                )
                SettingsRowDivider()
                SettingsInsetRow(
                    glyph = TelegramGlyph.CLOUD_COMPUTER,
                    badgeColor = Color(0xFFFF9500),
                    title = strings.settingsActiveSessions,
                    trailingValue = if (state.isAuthenticated) "${state.serverSessions.size}" else "—",
                    onClick = { onSelectPage(TelegramSettingsPage.DEVICES_SESSIONS) },
                )
                SettingsRowDivider()
                SettingsInsetRow(
                    glyph = TelegramGlyph.FOLDER,
                    badgeColor = Color(0xFF30B0C7),
                    title = strings.settingsFolders,
                    trailingValue = "${state.folderTabs.size}",
                    onClick = { onSelectPage(TelegramSettingsPage.CHAT_FOLDERS) },
                )
            }
        }

        // Core Messaging Group 2: Notifications, Privacy & Security, Data & Storage, Appearance, Power Saving, Language, Server & Proxy
        item {
            val cacheLabel = if (state.storageCacheMb <= 0.0) "0 MB" else "%.2f MB".format(state.storageCacheMb)
            SettingsInsetGroup {
                SettingsInsetRow(
                    glyph = TelegramGlyph.BELL,
                    badgeColor = Color(0xFFFF3B30),
                    title = strings.settingsNotifications,
                    trailingValue = if (state.inAppSoundsEnabled) {
                        if (strings.isEnglish) "On" else "开启"
                    } else {
                        if (strings.isEnglish) "Muted" else "静音"
                    },
                    onClick = { onSelectPage(TelegramSettingsPage.NOTIFICATIONS_SOUNDS) },
                )
                SettingsRowDivider()
                SettingsInsetRow(
                    glyph = TelegramGlyph.LOCK_CLOSED,
                    badgeColor = Color(0xFF8E8E93),
                    title = strings.settingsPrivacySecurity,
                    trailingValue = if (state.passcodeConfigured) {
                        if (strings.isEnglish) "On" else "已开启"
                    } else {
                        if (strings.isEnglish) "Off" else "未设置"
                    },
                    onClick = { onSelectPage(TelegramSettingsPage.PRIVACY_SECURITY) },
                )
                SettingsRowDivider()
                SettingsInsetRow(
                    glyph = TelegramGlyph.DOCUMENT_FILE,
                    badgeColor = Color(0xFF34C759),
                    title = strings.settingsDataStorage,
                    trailingValue = cacheLabel,
                    onClick = { onSelectPage(TelegramSettingsPage.DATA_STORAGE) },
                )
                SettingsRowDivider()
                SettingsInsetRow(
                    glyph = TelegramGlyph.SUN,
                    badgeColor = Color(0xFF007AFF),
                    title = strings.settingsAppearance,
                    trailingValue = state.themeSettings.preset.label,
                    onClick = { onSelectPage(TelegramSettingsPage.CHAT_THEMES) },
                )
                SettingsRowDivider()
                SettingsInsetRow(
                    glyph = TelegramGlyph.MOON,
                    badgeColor = Color(0xFFFF9500),
                    title = strings.settingsPowerSaving,
                    trailingValue = "${state.powerSavingThreshold}%",
                    onClick = { onSelectPage(TelegramSettingsPage.POWER_SAVING) },
                )
                SettingsRowDivider()
                SettingsInsetRow(
                    glyph = TelegramGlyph.TRANSLATE,
                    badgeColor = Color(0xFFAF52DE),
                    title = strings.settingsLanguage,
                    trailingValue = if (isEnglishLanguage(state.uiLanguage)) "English" else "简体中文",
                    onClick = { onSelectPage(TelegramSettingsPage.LANGUAGE_TRANSLATE) },
                )
                SettingsRowDivider()
                SettingsInsetRow(
                    glyph = TelegramGlyph.LINK_CHAIN,
                    badgeColor = Color(0xFF5856D6),
                    title = strings.settingsServerProxy,
                    trailingValue = state.serverEndpoint.removePrefix("http://").removePrefix("https://").take(20),
                    onClick = { onSelectPage(TelegramSettingsPage.PROXY_SERVER) },
                )
            }
        }

        // Ecosystem & AI Tools Section (neatly grouped below Core Messaging Settings)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (strings.isEnglish) "AI & OPENBOT WORKSPACE" else "智能体与工作台",
                    style = TelegramTypography.sectionHeader,
                    color = palette.secondaryText,
                    modifier = Modifier.padding(start = 14.dp),
                )
                SettingsInsetGroup {
                    SettingsInsetRow(
                        glyph = TelegramGlyph.HERMES_SPARK,
                        badgeColor = Color(0xFF7845D7),
                        title = strings.settingsAiProviders,
                        trailingValue = state.magpieGateway.presets.count { it.configured }.takeIf { it > 0 }?.toString().orEmpty(),
                        onClick = { onSelectPage(TelegramSettingsPage.AI_PROVIDERS) },
                    )
                    SettingsRowDivider()
                    SettingsInsetRow(
                        glyph = TelegramGlyph.BOT_ROBOT,
                        badgeColor = Color(0xFF126FD4),
                        title = if (strings.isEnglish) "Marketplace" else "应用与智能体市场",
                        trailingValue = state.marketplace.connections.size.takeIf { it > 0 }?.toString().orEmpty(),
                        onClick = onOpenMarketplace,
                    )
                    SettingsRowDivider()
                    SettingsInsetRow(
                        glyph = TelegramGlyph.BELL,
                        badgeColor = Color(0xFFFF9500),
                        title = if (strings.isEnglish) "Orca Inbox & Gallery" else "Orca 收件箱与模板",
                        trailingValue = state.orcaInboxState.needsYouItems.size.takeIf { it > 0 }?.toString().orEmpty(),
                        onClick = onOpenOrca,
                    )
                    SettingsRowDivider()
                    SettingsInsetRow(
                        glyph = TelegramGlyph.CLOCK_SENDING,
                        badgeColor = Color(0xFFD2550A),
                        title = if (strings.isEnglish) "Routines & Tasks" else "定时任务与审批",
                        trailingValue = state.routinesTasks.routines.size.takeIf { it > 0 }?.toString().orEmpty(),
                        onClick = onOpenRoutines,
                    )
                    SettingsRowDivider()
                    SettingsInsetRow(
                        glyph = TelegramGlyph.POLL_BARS,
                        badgeColor = Color(0xFF0D9655),
                        title = if (strings.isEnglish) "Usage & Credits" else "用量报表与积分",
                        trailingValue = ContextUsageEngine.formatCompactTokens(state.usageCredits.totals.processedTokens, !strings.isEnglish),
                        onClick = onOpenUsage,
                    )
                }
            }
        }

        // Wallet, Membership, Community & MiniApps
        item {
            val syncedBilling = state.billingState.takeIf { it.lastSyncedAtMs > 0L }
            val billingTrailing = if (syncedBilling != null) {
                "${syncedBilling.activePlanId.uppercase()} · ${formatBillingCents(syncedBilling.creditBalanceCents, syncedBilling.currency)}"
            } else ""
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (strings.isEnglish) "WALLET, COMMUNITY & MINI APPS" else "钱包、社区与小程序",
                    style = TelegramTypography.sectionHeader,
                    color = palette.secondaryText,
                    modifier = Modifier.padding(start = 14.dp),
                )
                SettingsInsetGroup {
                    SettingsInsetRow(
                        glyph = TelegramGlyph.TON_DIAMOND,
                        badgeColor = Color(0xFF0098EA),
                        title = strings.settingsTonWallet,
                        trailingValue = if (state.tonWallet.initialized) {
                            "%.2f TON".format(state.tonWallet.tonBalance)
                        } else {
                            if (strings.isEnglish) "Setup" else "未创建"
                        },
                        onClick = onOpenTonWallet,
                    )
                    SettingsRowDivider()
                    SettingsInsetRow(
                        glyph = TelegramGlyph.CHECK_CIRCLE,
                        badgeColor = Color(0xFF0A84FF),
                        title = if (strings.isEnglish) "Membership & Billing" else "会员订阅与计费",
                        trailingValue = billingTrailing,
                        onClick = onOpenBilling,
                    )
                    SettingsRowDivider()
                    SettingsInsetRow(
                        glyph = TelegramGlyph.SHARE_IOS,
                        badgeColor = Color(0xFF0066CC),
                        title = if (strings.isEnglish) "Community (Bluesky)" else "Bluesky 社区动态",
                        trailingValue = state.communityState.unreadNotificationCount.takeIf { it > 0 }?.toString().orEmpty(),
                        onClick = onOpenCommunity,
                    )
                    SettingsRowDivider()
                    SettingsInsetRow(
                        glyph = TelegramGlyph.MUSIC_NOTE,
                        badgeColor = Color(0xFFFF2D55),
                        title = if (strings.isEnglish) "Content Hub" else "内容与创作中心",
                        trailingValue = if (state.contentHubState.nowPlaying != null) "♪" else "",
                        onClick = onOpenContentHub,
                    )
                    SettingsRowDivider()
                    SettingsInsetRow(
                        glyph = TelegramGlyph.DHARMA_WHEEL,
                        badgeColor = Color(0xFFD99B26),
                        title = strings.settingsGlobalDharma,
                        trailingValue = if (state.globalDharma.myMeritPoints > 0) "${state.globalDharma.myMeritPoints}" else "",
                        onClick = onOpenGlobalDharma,
                    )
                    SettingsRowDivider()
                    SettingsInsetRow(
                        glyph = TelegramGlyph.MINI_APP_GRID,
                        badgeColor = Color(0xFF7442D1),
                        title = if (strings.isEnglish) "What's New" else "版本更新亮点",
                        trailingValue = "v${FabushiWhatsNewCatalog.CURRENT_RELEASE_VERSION}",
                        onClick = onOpenWhatsNew,
                    )
                }
            }
        }

        // App Self-Update Card
        if (updateState != null) {
            item {
                UpdateStatusCard(
                    updateState = updateState,
                    isEnglish = strings.isEnglish,
                    onCheck = onCheckForUpdates,
                    onInstall = onDownloadAndInstallUpdate,
                )
            }
        }

        // Sign Out (Destructive Red) or Sign In
        item {
            SettingsInsetGroup {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onSignOut)
                        .padding(vertical = 14.dp)
                        .testTag("settings-sign-out-button"),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TelegramIcon(
                            glyph = TelegramGlyph.SIGN_OUT,
                            tint = if (state.isAuthenticated) palette.destructiveRed else palette.primaryAccent,
                            size = 18.dp,
                        )
                        Text(
                            text = if (state.isAuthenticated) strings.signOut else strings.signIn,
                            color = if (state.isAuthenticated) palette.destructiveRed else palette.primaryAccent,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }

    if (showAddAccountDialog) {
        MultiAccountAddDialog(
            onDismiss = { showAddAccountDialog = false },
            onAddAccount = { name, phone, uname ->
                onAddAccount(name, phone, uname)
                showAddAccountDialog = false
            },
        )
    }

    if (showProfileQrDialog) {
        val qrPayload = formattedHandle?.let { "https://fabushi.app/$it" }
            ?: account?.id?.takeIf { it.isNotBlank() }?.let { "fabushi://user/$it" }
            ?: state.serverEndpoint
        AlertDialog(
            onDismissRequest = { showProfileQrDialog = false },
            containerColor = palette.insetCardBg,
            title = {
                Text(
                    text = displayName,
                    color = palette.primaryText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    QrCodeCanvas(payload = qrPayload, size = 192.dp)
                    Text(
                        text = formattedHandle ?: heroSubtitle,
                        color = palette.primaryAccent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("fabushi_profile", formattedHandle ?: qrPayload))
                        showProfileQrDialog = false
                    },
                ) {
                    Text(
                        text = if (strings.isEnglish) "Copy" else "复制",
                        color = palette.primaryAccent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showProfileQrDialog = false }) {
                    Text(strings.done, color = palette.secondaryText)
                }
            },
        )
    }
}

@Composable
private fun SettingsAddAccountRow(
    count: Int,
    isEnglish: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTelegramPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(29.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(palette.primaryAccent),
            contentAlignment = Alignment.Center,
        ) {
            TelegramIcon(TelegramGlyph.PLUS, tint = Color.White, size = 16.dp)
        }
        Text(
            text = if (isEnglish) "Add Account ($count/4)" else "添加账号 ($count/4)",
            color = palette.primaryAccent,
            fontSize = 16.sp,
            fontWeight = FontWeight.Normal,
        )
    }
}

@Composable
private fun SettingsInsetGroup(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.insetCardBg,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
private fun SettingsInsetRow(
    glyph: TelegramGlyph,
    badgeColor: Color,
    title: String,
    trailingValue: String = "",
    onClick: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(29.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(badgeColor),
            contentAlignment = Alignment.Center,
        ) {
            TelegramIcon(glyph = glyph, tint = Color.White, size = 16.dp)
        }
        Spacer(Modifier.width(14.dp))
        Text(
            text = title,
            color = palette.primaryText,
            fontSize = 16.sp,
            fontWeight = FontWeight.Normal,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailingValue.isNotBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = trailingValue,
                color = palette.secondaryText,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(6.dp))
        TelegramIcon(TelegramGlyph.CHEVRON_RIGHT, tint = palette.hintText, size = 13.dp)
    }
}

@Composable
private fun SettingsRowDivider() {
    TelegramHairlineDivider(modifier = Modifier.padding(start = 57.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsSubPageContent(
    page: TelegramSettingsPage,
    state: TelegramUiState,
    onUpdateProfile: (String, String, String) -> Unit,
    onUpdateTheme: ((TelegramThemeSettings) -> TelegramThemeSettings) -> Unit,
    onConfigurePasscode: (String) -> Unit,
    onDisablePasscode: () -> Unit,
    onLockAppNow: () -> Unit,
    onClearLocalMediaCache: () -> Unit,
    onUpsertCustomFolder: (String, Boolean, Boolean, Boolean, Boolean, Boolean) -> Unit,
    onDeleteCustomFolder: (String) -> Unit,
    onUpdatePowerAndNotifications: (Int, Boolean) -> Unit,
    onUpdateLanguageAndTranslate: (String, Boolean, Boolean) -> Unit,
    onConfigureServerEndpoint: (String, Boolean, String) -> Unit,
    onOpenTonWallet: () -> Unit,
    onInitSplitKeyVault: (String) -> Unit,
    onRequestDeviceVaultSync: () -> Unit,
    onRefreshSessions: () -> Unit,
    onRevokeSession: (String) -> Unit,
    onRevokeOtherSessions: () -> Unit,
    onValidateCustomTheme: ((String) -> Result<JSONObject>)? = null,
    onSaveCustomTheme: (String) -> Unit = {},
    onDeleteCustomTheme: (String) -> Unit = {},
    onRefreshCustomThemes: () -> Unit = {},
    onOpenBilling: () -> Unit = {},
    onRefreshExtensionSignIn: () -> Unit = {},
    onAnswerExtensionSignIn: (requestId: String, number: Int) -> Unit = { _, _ -> },
    onDenyExtensionSignIn: (requestId: String, snooze: String?) -> Unit = { _, _ -> },
    onClearExtensionSignInSnooze: () -> Unit = {},
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val inputColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = palette.primaryText,
        unfocusedTextColor = palette.primaryText,
        cursorColor = palette.searchCursorColor,
        focusedBorderColor = palette.primaryAccent,
        unfocusedBorderColor = palette.borderColor,
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        when (page) {
            TelegramSettingsPage.PROFILE_BIO -> {
                item {
                    val acc = state.activeAccount
                    var displayName by remember(acc?.id, acc?.displayName) { mutableStateOf(acc?.displayName.orEmpty()) }
                    var username by remember(acc?.id, acc?.username) { mutableStateOf(acc?.username.orEmpty()) }
                    var bio by remember(acc?.id, acc?.bio) { mutableStateOf(acc?.bio.orEmpty()) }
                    SettingsInsetGroup {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedTextField(
                                value = displayName,
                                onValueChange = { displayName = it },
                                label = { Text(if (strings.isEnglish) "Display Name" else "显示名称") },
                                singleLine = true,
                                colors = inputColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = username,
                                onValueChange = { username = it },
                                label = { Text(if (strings.isEnglish) "Username (@handle)" else "用户名 (@handle)") },
                                singleLine = true,
                                colors = inputColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = bio,
                                onValueChange = { bio = it },
                                label = { Text(if (strings.isEnglish) "Bio" else "个人简介") },
                                minLines = 2,
                                colors = inputColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                enabled = state.isAuthenticated && displayName.isNotBlank(),
                                onClick = { onUpdateProfile(displayName.trim(), username.trim(), bio.trim()) },
                                colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(strings.save)
                            }
                        }
                    }
                }
            }

            TelegramSettingsPage.CHAT_THEMES -> {
                item {
                    OpenBotAppearanceStudioContent(
                        cur = state.themeSettings,
                        palette = palette,
                        isZh = !strings.isEnglish,
                        onUpdateTheme = onUpdateTheme,
                        customThemes = state.customThemes,
                        onValidateCustomTheme = onValidateCustomTheme,
                        onSaveCustomTheme = onSaveCustomTheme,
                        onDeleteCustomTheme = onDeleteCustomTheme,
                        onRefreshCustomThemes = onRefreshCustomThemes,
                    )
                }
            }

            TelegramSettingsPage.PRIVACY_SECURITY -> {
                item {
                    var pinDraft by remember { mutableStateOf("") }
                    SettingsInsetGroup {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = if (strings.isEnglish) "Passcode Lock (Rust Argon2id)" else "应用锁密码 (Rust Argon2id)",
                                color = palette.primaryText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                            )
                            OutlinedTextField(
                                value = pinDraft,
                                onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) pinDraft = it },
                                label = { Text(if (strings.isEnglish) "4-digit PIN" else "设置 4 位数字密码") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                colors = inputColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = pinDraft.length == 4,
                                    onClick = {
                                        onConfigurePasscode(pinDraft)
                                        pinDraft = ""
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                                ) {
                                    Text(if (strings.isEnglish) "Enable" else "启用密码锁")
                                }
                                if (state.passcodeConfigured) {
                                    OutlinedButton(onClick = onLockAppNow) {
                                        Text(if (strings.isEnglish) "Lock Now" else "立即锁定", color = palette.primaryAccent)
                                    }
                                    TextButton(onClick = onDisablePasscode) {
                                        Text(if (strings.isEnglish) "Disable" else "关闭", color = palette.destructiveRed)
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    var vaultPassword by remember { mutableStateOf("") }
                    SettingsInsetGroup(modifier = Modifier.testTag("settings-user-vault-card")) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = if (strings.isEnglish) "Split-Key User Vault" else "分片密钥保险库 (Split-Key Vault)",
                                color = palette.primaryText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                            )
                            Text(
                                text = if (state.userVault.initialized) {
                                    if (strings.isEnglish) {
                                        "Initialized · ${state.userVault.kdfAlg} v${state.userVault.keyVersion} · ${state.userVault.encryptedItemCount} encrypted items"
                                    } else {
                                        "状态：已初始化 · ${state.userVault.kdfAlg} v${state.userVault.keyVersion} · 已加密 ${state.userVault.encryptedItemCount} 项"
                                    }
                                } else {
                                    state.userVault.lastVaultMessage
                                },
                                color = palette.secondaryText,
                                fontSize = 12.sp,
                            )
                            OutlinedTextField(
                                value = vaultPassword,
                                onValueChange = { vaultPassword = it },
                                label = { Text(if (strings.isEnglish) "Master Password" else "主密码") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                colors = inputColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = vaultPassword.length >= 6,
                                    onClick = {
                                        onInitSplitKeyVault(vaultPassword)
                                        vaultPassword = ""
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                                ) {
                                    Text(if (strings.isEnglish) "Initialize Vault" else "初始化保险库")
                                }
                                OutlinedButton(onClick = onRequestDeviceVaultSync) {
                                    Text(if (strings.isEnglish) "Sync Devices" else "请求跨设备同步", color = palette.primaryAccent)
                                }
                            }
                        }
                    }
                }
            }

            TelegramSettingsPage.DEVICES_SESSIONS -> {
                item {
                    ExtensionSignInApprovalCard(
                        state = state.extensionSignInState,
                        isZh = !strings.isEnglish,
                        onRefresh = onRefreshExtensionSignIn,
                        onAnswer = onAnswerExtensionSignIn,
                        onDeny = onDenyExtensionSignIn,
                        onClearSnooze = onClearExtensionSignInSnooze,
                    )
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (strings.isEnglish) "Active Sessions (${state.serverSessions.size})" else "活跃登录会话 (${state.serverSessions.size})",
                            color = palette.secondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        TextButton(onClick = onRefreshSessions) {
                            Text(if (strings.isEnglish) "Refresh" else "刷新", color = palette.topBarActionColor)
                        }
                    }
                    SettingsInsetGroup {
                        if (state.serverSessions.isEmpty()) {
                            Box(modifier = Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = if (state.isAuthenticated) {
                                        if (strings.isEnglish) "No active server sessions returned." else "服务端暂无返回活跃会话记录。"
                                    } else {
                                        if (strings.isEnglish) "Sign in to view active device sessions." else "登录服务器账号后可查看并管理活跃设备会话。"
                                    },
                                    color = palette.secondaryText,
                                    fontSize = 13.sp,
                                )
                            }
                        } else {
                            state.serverSessions.forEachIndexed { idx, session ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(
                                                text = session.deviceName.ifBlank { session.platform.ifBlank { "Device" } },
                                                color = palette.primaryText,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 14.sp,
                                            )
                                            if (session.isCurrent) {
                                                Surface(shape = RoundedCornerShape(6.dp), color = palette.secretGreen.copy(alpha = 0.16f)) {
                                                    Text(
                                                        text = if (strings.isEnglish) "Current" else "当前设备",
                                                        color = palette.statusGreenText,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    )
                                                }
                                            }
                                        }
                                        val meta = listOfNotNull(
                                            session.platform.takeIf { it.isNotBlank() },
                                            session.ipAddress.takeIf { it.isNotBlank() },
                                        ).joinToString(" · ")
                                        if (meta.isNotBlank()) {
                                            Text(meta, color = palette.secondaryText, fontSize = 12.sp)
                                        }
                                    }
                                    if (!session.isCurrent) {
                                        TextButton(onClick = { onRevokeSession(session.sessionId) }) {
                                            Text(if (strings.isEnglish) "Revoke" else "注销", color = palette.destructiveRed)
                                        }
                                    }
                                }
                                if (idx < state.serverSessions.lastIndex) {
                                    TelegramHairlineDivider(Modifier.padding(start = 14.dp))
                                }
                            }
                        }
                    }
                    if (state.serverSessions.count { !it.isCurrent } > 0) {
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = onRevokeOtherSessions,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.destructiveRed, contentColor = Color.White),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (strings.isEnglish) "Terminate All Other Sessions" else "注销其他所有设备会话")
                        }
                    }
                }
            }

            TelegramSettingsPage.LANGUAGE_TRANSLATE -> {
                item {
                    val languages = listOf(
                        "zh-CN" to "简体中文",
                        "en-US" to "English",
                    )
                    val currentCanonical = if (isEnglishLanguage(state.uiLanguage)) "en-US" else "zh-CN"
                    SettingsInsetGroup {
                        languages.forEachIndexed { idx, (code, label) ->
                            val selected = currentCanonical == code
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onUpdateLanguageAndTranslate(code, state.showTranslateButton, state.autoTranslateChannels)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 13.dp)
                                    .testTag("settings-lang-$code"),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(label, color = palette.primaryText, fontSize = 15.sp, modifier = Modifier.weight(1f))
                                if (selected) {
                                    TelegramIcon(TelegramGlyph.CHECK_SINGLE, tint = palette.primaryAccent, size = 18.dp)
                                }
                            }
                            if (idx < languages.lastIndex) TelegramHairlineDivider(Modifier.padding(start = 14.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    SettingsInsetGroup {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (strings.isEnglish) "Show Translate Button" else "在消息菜单中显示翻译入口",
                                color = palette.primaryText,
                                fontSize = 14.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = state.showTranslateButton,
                                onCheckedChange = { onUpdateLanguageAndTranslate(currentCanonical, it, state.autoTranslateChannels) },
                            )
                        }
                    }
                }
            }

            TelegramSettingsPage.DATA_STORAGE -> {
                item {
                    val cacheLabel = if (state.storageCacheMb <= 0.0) "0.00 MB" else "%.2f MB".format(state.storageCacheMb)
                    SettingsInsetGroup {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = if (strings.isEnglish) "Local Cache Directory" else "本机缓存占用 (cacheDir)",
                                color = palette.secondaryText,
                                fontSize = 12.sp,
                            )
                            Text(cacheLabel, color = palette.primaryText, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            Button(
                                onClick = onClearLocalMediaCache,
                                colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings-clear-cache-button"),
                            ) {
                                Text(if (strings.isEnglish) "Clear Local Cache" else "清理本机媒体与临时缓存")
                            }
                        }
                    }
                }
            }

            TelegramSettingsPage.PROXY_SERVER -> {
                item {
                    var endpointDraft by remember(state.serverEndpoint) { mutableStateOf(state.serverEndpoint) }
                    var proxyEnabled by remember(state.proxyEnabled) { mutableStateOf(state.proxyEnabled) }
                    var proxyHost by remember(state.proxyHost) { mutableStateOf(state.proxyHost) }
                    SettingsInsetGroup {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = endpointDraft,
                                onValueChange = { endpointDraft = it },
                                label = { Text(if (strings.isEnglish) "Server URL" else "同步服务器地址") },
                                singleLine = true,
                                colors = inputColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (strings.isEnglish) "Enable Proxy" else "启用代理",
                                    color = palette.primaryText,
                                    fontSize = 14.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                Switch(checked = proxyEnabled, onCheckedChange = { proxyEnabled = it })
                            }
                            if (proxyEnabled) {
                                OutlinedTextField(
                                    value = proxyHost,
                                    onValueChange = { proxyHost = it },
                                    label = { Text("SOCKS5 / HTTP Host:Port") },
                                    singleLine = true,
                                    colors = inputColors,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        endpointDraft = DEFAULT_DESKTOP_SERVER_URL
                                        onConfigureServerEndpoint(DEFAULT_DESKTOP_SERVER_URL, proxyEnabled, proxyHost)
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(strings.resetDefaultServer, color = palette.primaryAccent)
                                }
                                Button(
                                    onClick = {
                                        onConfigureServerEndpoint(
                                            endpointDraft.trim().ifBlank { DEFAULT_DESKTOP_SERVER_URL },
                                            proxyEnabled,
                                            proxyHost.trim(),
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(strings.save)
                                }
                            }
                        }
                    }
                }
            }

            TelegramSettingsPage.NOTIFICATIONS_SOUNDS -> {
                item {
                    SettingsInsetGroup {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (strings.isEnglish) "In-App Notification Sounds" else "应用内消息提示音",
                                    color = palette.primaryText,
                                    fontSize = 15.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                Switch(
                                    checked = state.inAppSoundsEnabled,
                                    onCheckedChange = { onUpdatePowerAndNotifications(state.powerSavingThreshold, it) },
                                )
                            }
                            SettingsRowDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (strings.isEnglish) "Haptic Feedback" else "触感振动反馈",
                                    color = palette.primaryText,
                                    fontSize = 15.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                Switch(
                                    checked = state.themeSettings.chatDetails.hapticsEnabled,
                                    onCheckedChange = { v ->
                                        onUpdateTheme { it.copy(chatDetails = it.chatDetails.copy(hapticsEnabled = v)) }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            TelegramSettingsPage.POWER_SAVING -> {
                item {
                    SettingsInsetGroup {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = if (strings.isEnglish) "Low-Battery Threshold: ${state.powerSavingThreshold}%" else "自动省电电量阈值：${state.powerSavingThreshold}%",
                                color = palette.primaryText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Slider(
                                value = state.powerSavingThreshold.toFloat(),
                                onValueChange = { onUpdatePowerAndNotifications(it.roundToInt(), state.inAppSoundsEnabled) },
                                valueRange = 0f..50f,
                            )
                            TelegramHairlineDivider()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (strings.isEnglish) "Reduced Motion (Static Backdrops)" else "减弱动态效果（静止背景省电）",
                                    color = palette.primaryText,
                                    fontSize = 14.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                Switch(
                                    checked = state.themeSettings.chatDetails.reducedMotion,
                                    onCheckedChange = { v ->
                                        onUpdateTheme { it.copy(chatDetails = it.chatDetails.copy(reducedMotion = v)) }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            TelegramSettingsPage.CHAT_FOLDERS -> {
                item {
                    var folderTitle by remember { mutableStateOf("") }
                    var includeContacts by remember { mutableStateOf(true) }
                    var includeBots by remember { mutableStateOf(false) }
                    var includeGroups by remember { mutableStateOf(true) }
                    var includeChannels by remember { mutableStateOf(false) }
                    var excludeMuted by remember { mutableStateOf(false) }
                    SettingsInsetGroup {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = folderTitle,
                                onValueChange = { folderTitle = it },
                                label = { Text(if (strings.isEnglish) "Folder Name" else "新建文件夹名称") },
                                singleLine = true,
                                colors = inputColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FilterChipToggle(if (strings.isEnglish) "Private" else "私聊", includeContacts) { includeContacts = !includeContacts }
                                FilterChipToggle(if (strings.isEnglish) "Groups" else "群组", includeGroups) { includeGroups = !includeGroups }
                                FilterChipToggle(if (strings.isEnglish) "Bots" else "机器人", includeBots) { includeBots = !includeBots }
                                FilterChipToggle(if (strings.isEnglish) "Channels" else "频道", includeChannels) { includeChannels = !includeChannels }
                                FilterChipToggle(if (strings.isEnglish) "Exclude Muted" else "排除静音", excludeMuted) { excludeMuted = !excludeMuted }
                            }
                            Button(
                                enabled = folderTitle.isNotBlank(),
                                onClick = {
                                    onUpsertCustomFolder(
                                        folderTitle.trim(),
                                        includeContacts,
                                        includeBots,
                                        includeGroups,
                                        includeChannels,
                                        excludeMuted,
                                    )
                                    folderTitle = ""
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(if (strings.isEnglish) "Save Folder" else "保存对话文件夹")
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    SettingsInsetGroup {
                        state.folderTabs.forEachIndexed { idx, tab ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(tab.title, color = palette.primaryText, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                if (!tab.isBuiltIn) {
                                    TextButton(onClick = { onDeleteCustomFolder(tab.id) }) {
                                        Text(strings.delete, color = palette.destructiveRed)
                                    }
                                }
                            }
                            if (idx < state.folderTabs.lastIndex) TelegramHairlineDivider(Modifier.padding(start = 14.dp))
                        }
                    }
                }
            }

            TelegramSettingsPage.STARS_WALLET -> {
                item {
                    SettingsInsetGroup {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "TON: ${"%.4f".format(state.tonWallet.tonBalance)} · Stars: ${state.tonWallet.starsBalance}",
                                color = palette.primaryText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Button(
                                onClick = onOpenTonWallet,
                                colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(if (strings.isEnglish) "Open TON Wallet" else "打开 TON 自托管钱包")
                            }
                            OutlinedButton(
                                onClick = onOpenBilling,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(if (strings.isEnglish) "Manage Subscriptions & Credits" else "管理订阅套餐与多通道计费")
                            }
                        }
                    }
                }
            }

            TelegramSettingsPage.AI_PROVIDERS,
            TelegramSettingsPage.OVERVIEW -> Unit
        }
    }
}

@Composable
private fun FilterChipToggle(label: String, active: Boolean, onClick: () -> Unit) {
    val palette = LocalTelegramPalette.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (active) palette.selectedPillBackground else palette.inputBg,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            color = if (active) palette.selectedPillContent else palette.primaryText,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

private fun formatUpdatePhaseLabel(updateState: AndroidUpdateUiState, isEnglish: Boolean): String {
    val pct = updateState.progressPercent?.let { " $it%" }.orEmpty()
    return when (updateState.phase) {
        AndroidUpdatePhase.DISABLED -> if (isEnglish) "Disabled" else "未启用"
        AndroidUpdatePhase.CHECKING -> if (isEnglish) "Checking…" else "正在检查…"
        AndroidUpdatePhase.UP_TO_DATE -> if (isEnglish) "Up to Date" else "已是最新"
        AndroidUpdatePhase.AVAILABLE -> if (isEnglish) "Update Available" else "发现新版本"
        AndroidUpdatePhase.DOWNLOADING -> if (isEnglish) "Downloading$pct" else "正在下载$pct"
        AndroidUpdatePhase.WAITING_FOR_PERMISSION -> if (isEnglish) "Permission Needed" else "等待安装授权"
        AndroidUpdatePhase.INSTALLING -> if (isEnglish) "Installing…" else "正在安装…"
        AndroidUpdatePhase.ERROR -> if (isEnglish) "Check Failed" else "检查失败"
    }
}

@Composable
private fun UpdateStatusCard(
    updateState: AndroidUpdateUiState,
    isEnglish: Boolean,
    onCheck: () -> Unit,
    onInstall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTelegramPalette.current
    val statusBg = when (updateState.phase) {
        AndroidUpdatePhase.AVAILABLE, AndroidUpdatePhase.UP_TO_DATE -> palette.secretGreen.copy(alpha = 0.14f)
        AndroidUpdatePhase.ERROR -> palette.destructiveRed.copy(alpha = 0.14f)
        else -> palette.primaryAccent.copy(alpha = 0.12f)
    }
    val statusFg = when (updateState.phase) {
        AndroidUpdatePhase.AVAILABLE, AndroidUpdatePhase.UP_TO_DATE -> palette.statusGreenText
        AndroidUpdatePhase.ERROR -> palette.destructiveRed
        else -> palette.primaryAccent
    }
    SettingsInsetGroup {
        Column(modifier = modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (isEnglish) "App Updates · v${updateState.currentVersion}" else "应用更新 · v${updateState.currentVersion}",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = palette.primaryText,
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = statusBg,
                ) {
                    Text(
                        text = formatUpdatePhaseLabel(updateState, isEnglish),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = statusFg,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
            }
            if (!updateState.message.isNullOrBlank()) {
                Text(updateState.message, fontSize = 12.5.sp, color = palette.secondaryText)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (updateState.phase == AndroidUpdatePhase.AVAILABLE || updateState.phase == AndroidUpdatePhase.WAITING_FOR_PERMISSION) {
                    Button(
                        onClick = onInstall,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.approveActionBg,
                            contentColor = palette.approveActionContent,
                        ),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(
                            if (isEnglish) "Download & Install v${updateState.availableVersion ?: ""}"
                            else "下载并安装 v${updateState.availableVersion ?: ""}",
                        )
                    }
                }
                TextButton(onClick = onCheck) {
                    Text(
                        text = if (isEnglish) "Check for Updates" else "检查更新",
                        color = palette.topBarActionColor,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

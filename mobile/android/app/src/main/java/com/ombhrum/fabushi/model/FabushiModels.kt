package com.ombhrum.fabushi.model

import org.json.JSONObject

/** 4 Desktop-aligned top-level navigation tabs (`消息` / `刷一刷` / `插件` / `设置`). */
enum class MainTab {
    CHATS,
    SWIPE,
    PLUGINS,
    SETTINGS,
}

/** Consolidated single-entry Settings sections (Desktop v2.60.2 parity). */
enum class SettingsSection {
    OVERVIEW,
    PROFILE_ACCOUNTS,
    APPEARANCE_LANGUAGE,
    PRIVACY_SECURITY,
    NOTIFICATIONS_STORAGE,
    AI_PROVIDERS_BILLING,
    PHONE_CONTROL,
    PLUGINS_MANAGER,
    SCHEDULED_TASKS,
    DISCOVER_CONNECTORS,
    ABOUT_UPDATE,
}

enum class WsConnectionStatus(val wire: String) {
    DISCONNECTED("disconnected"),
    CONNECTING("connecting"),
    CONNECTED("connected"),
    RECONNECTING("reconnecting");

    companion object {
        fun fromWire(raw: String?): WsConnectionStatus =
            entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) } ?: DISCONNECTED
    }
}

// ============================================================================
// Auth & Accounts
// ============================================================================

data class AuthStatus(
    val authenticated: Boolean = false,
    val serverUrl: String = "",
    val userId: Long? = null,
    val username: String? = null,
    val deviceId: String = "",
    val passcodeEnabled: Boolean = false,
    val wsStatus: WsConnectionStatus = WsConnectionStatus.DISCONNECTED,
)

data class EndpointStatus(
    val serverUrl: String,
    val reachable: Boolean,
    val serverVersion: String? = null,
)

data class KdfParamsInfo(
    val authVersion: Int = 2,
    val authSaltB64: String = "",
)

data class UserProfile(
    val userId: Long,
    val username: String,
    val firstName: String = "",
    val lastName: String = "",
    val bio: String = "",
    val avatarUrl: String? = null,
) {
    val displayName: String
        get() = listOf(firstName, lastName).filter { it.isNotBlank() }.joinToString(" ")
            .ifBlank { username.ifBlank { "User #$userId" } }
}

data class AccountRecord(
    val accountId: String,
    val userId: Long,
    val username: String,
    val displayName: String = "",
    val serverUrl: String = "",
    val isActive: Boolean = false,
)

data class SessionRecord(
    val sessionId: String,
    val deviceName: String,
    val platform: String = "",
    val ipAddress: String = "",
    val createdAtMs: Long = 0L,
    val lastActiveMs: Long = 0L,
    val isCurrent: Boolean = false,
)

data class AuthSessionInfo(
    val userId: Long,
    val username: String,
    val sessionId: String = "",
    val firstName: String = "",
)

data class AuthStepResult(
    val status: String, // "authenticated" | "2fa_required"
    val session: AuthSessionInfo? = null,
    val twoFaHint: String? = null,
)

data class AlipayLoginChallenge(
    val attemptId: String,
    val authUrl: String,
    val qrCode: String? = null,
    val expiresAtMs: Long = 0L,
    val status: String = "pending",
    val session: AuthSessionInfo? = null,
)

data class AuthUiState(
    val isInitialized: Boolean = false,
    val isAuthenticated: Boolean = false,
    val showAuthModal: Boolean = false,
    val authModalReason: String? = null,
    val passcodeLocked: Boolean = false,
    val passcodeEnabled: Boolean = false,
    val serverUrl: String = "",
    val serverReachable: Boolean? = null,
    val serverVersion: String? = null,
    val deviceId: String = "",
    val activeUser: UserProfile? = null,
    val accounts: List<AccountRecord> = emptyList(),
    val activeTab: MainTab = MainTab.CHATS,
    val wsStatus: WsConnectionStatus = WsConnectionStatus.DISCONNECTED,
    val authBusy: Boolean = false,
    val authError: String? = null,
    val twoFaRequired: Boolean = false,
    val twoFaHint: String? = null,
    val emailCodeSent: Boolean = false,
    val alipayChallenge: AlipayLoginChallenge? = null,
    val activePluginSession: ActivePluginSession? = null,
    val pendingSwipeTargetAppId: String? = null,
    val toastMessage: String? = null,
)

// ============================================================================
// Chats, Folders & Contacts
// ============================================================================

enum class ChatFilter {
    ALL,
    BOTS,
    UNREAD,
    FOLDER,
}

data class ChatSummary(
    val chatId: Long,
    val title: String,
    val chatType: Int = 0, // 0=direct, 1=group, 2=channel, 4=bot_dm
    val unreadCount: Int = 0,
    val lastMessage: String = "",
    val isGroup: Boolean = false,
    val isChannel: Boolean = false,
    val isBot: Boolean = false,
    val isPinned: Boolean = false,
    val isMuted: Boolean = false,
    val isArchived: Boolean = false,
    val avatarColor: Long = 0L,
    val updatedAtMs: Long = 0L,
    val peerUserId: Long? = null,
    val username: String? = null,
    val ttlSeconds: Int = 0,
    val draftText: String? = null,
    val preferredModel: String? = null,
    val hasMiniApp: Boolean = false,
    val menuButtonType: String? = null,
    val menuButtonText: String? = null,
    val menuButtonUrl: String? = null,
    val botShortName: String? = null,
    val mainAppUri: String? = null,
    val linkedFappAppId: String? = null,
    val peerAvatarShape: String? = null,
    val peerAvatarColor: String? = null,
) {
    val canOpenApp: Boolean
        get() = hasMiniApp ||
            !menuButtonUrl.isNullOrBlank() ||
            !botShortName.isNullOrBlank() ||
            !linkedFappAppId.isNullOrBlank() ||
            !mainAppUri.isNullOrBlank()

    val openAppLabel: String
        get() = menuButtonText?.takeIf { it.isNotBlank() } ?: "打开应用"
}

data class ChatFolder(
    val folderId: Long,
    val title: String,
    val icon: String = "",
    val includedChatIds: List<Long> = emptyList(),
    val excludedChatIds: List<Long> = emptyList(),
)

data class ChatMember(
    val userId: Long,
    val role: String = "member",
    val username: String? = null,
    val firstName: String = "",
    val lastName: String = "",
    val isBot: Boolean = false,
) {
    val displayName: String
        get() = listOf(firstName, lastName).filter { it.isNotBlank() }.joinToString(" ")
            .ifBlank { username ?: "User #$userId" }
}

data class ContactSummary(
    val userId: Long,
    val username: String = "",
    val firstName: String = "",
    val lastName: String = "",
    val isBot: Boolean = false,
    val isOnline: Boolean = false,
) {
    val displayName: String
        get() = listOf(firstName, lastName).filter { it.isNotBlank() }.joinToString(" ")
            .ifBlank { username.ifBlank { "User #$userId" } }
}

data class BlockedUser(
    val userId: Long,
    val username: String = "",
    val displayName: String = "",
)

data class PeerResolution(
    val userId: Long? = null,
    val chatId: Long? = null,
    val username: String? = null,
    val title: String? = null,
    val isBot: Boolean = false,
)

data class CachedSnapshot(
    val chats: List<ChatSummary> = emptyList(),
    val folders: List<ChatFolder> = emptyList(),
    val drafts: Map<Long, String> = emptyMap(),
    val contacts: List<ContactSummary> = emptyList(),
)

// ============================================================================
// Messages, Media, Polls & Side Chats
// ============================================================================

enum class MessageSendState {
    SENT,
    SENDING,
    FAILED,
}

data class MessageReaction(
    val emoji: String,
    val count: Int,
    val chosen: Boolean = false,
)

data class InlineButton(
    val text: String,
    val callbackData: String? = null,
    val url: String? = null,
    val webAppUrl: String? = null,
    val switchInlineQuery: String? = null,
    val copyText: String? = null,
)

data class PollOption(
    val id: Int,
    val text: String,
    val voterCount: Int = 0,
    val chosen: Boolean = false,
)

data class PollInfo(
    val pollId: Long,
    val question: String,
    val options: List<PollOption> = emptyList(),
    val totalVoters: Int = 0,
    val isClosed: Boolean = false,
    val isAnonymous: Boolean = true,
    val multipleChoice: Boolean = false,
    val isQuiz: Boolean = false,
)

data class MessageRecord(
    val messageId: Long,
    val chatId: Long,
    val senderId: Long,
    val senderName: String = "",
    val text: String = "",
    val dateMs: Long = 0L,
    val isOutgoing: Boolean = false,
    val isEdited: Boolean = false,
    val isStreaming: Boolean = false,
    val replyToId: Long? = null,
    val replySnippet: String? = null,
    val forwardFrom: String? = null,
    val mediaType: String? = null, // "image" | "video" | "voice" | "file"
    val mediaFileId: String? = null,
    val mediaUrl: String? = null,
    val fileName: String? = null,
    val voiceDurationSec: Int? = null,
    val poll: PollInfo? = null,
    val inlineKeyboard: List<List<InlineButton>> = emptyList(),
    val replyKeyboard: List<List<String>> = emptyList(),
    val reactions: List<MessageReaction> = emptyList(),
    val clientNonce: Long? = null,
    val sendState: MessageSendState = MessageSendState.SENT,
)

data class MessagePage(
    val chatId: Long,
    val messages: List<MessageRecord>,
    val hasMore: Boolean,
    val fromCache: Boolean,
)

data class SendMessageResult(
    val messageId: Long,
    val chatId: Long,
    val pts: Long,
    val dateMs: Long,
    val senderId: Long,
    val text: String,
    val clientNonce: Long? = null,
    val duplicate: Boolean = false,
)

data class PinnedMessage(
    val messageId: Long,
    val text: String,
    val senderId: Long = 0L,
    val dateMs: Long = 0L,
)

data class SearchHit(
    val chatId: Long,
    val messageId: Long,
    val text: String,
    val chatTitle: String = "",
    val dateMs: Long = 0L,
)

data class UploadedMedia(
    val fileId: String,
    val url: String? = null,
    val mimeType: String = "application/octet-stream",
    val sizeBytes: Long = 0L,
)

data class DownloadedMedia(
    val fileId: String,
    val localPath: String,
    val sizeBytes: Long = 0L,
)

data class ScheduledMessage(
    val scheduledId: Long,
    val chatId: Long,
    val text: String,
    val scheduledAtMs: Long,
)

data class SideChatThread(
    val chatId: Long,
    val threadId: String,
    val title: String,
    val sortOrder: Long = 0L,
    val isActive: Boolean = false,
    val updatedAtMs: Long = 0L,
)

data class SideChatMessage(
    val messageId: Long,
    val chatId: Long,
    val threadId: String,
    val senderId: Long,
    val text: String,
    val isOutgoing: Boolean,
    val dateMs: Long,
)

data class CallbackAnswer(
    val ok: Boolean,
    val alertText: String? = null,
    val url: String? = null,
)

data class InlineQueryItem(
    val id: String,
    val title: String,
    val description: String = "",
    val sendText: String = "",
)

// ============================================================================
// Bots & Models
// ============================================================================

data class BotCommandItem(
    val command: String,
    val description: String = "",
    val appId: String? = null,
)

data class BotBoundApp(
    val shortName: String,
    val title: String,
    val url: String? = null,
    val isMain: Boolean = false,
)

data class BotSummary(
    val botId: Long,
    val username: String,
    val displayName: String,
    val description: String = "",
    val preferredModel: String? = null,
    val thinkingLevel: String = "medium",
    val approvalMode: String = "ask",
    val isOfficial: Boolean = false,
    val ownerUserId: Long? = null,
    val miniAppUrl: String? = null,
    val agentId: String? = null,
    val companionChatId: Long? = null,
    val menuButtonType: String? = null,
    val menuButtonText: String? = null,
    val menuButtonUrl: String? = null,
    val hasMainApp: Boolean = false,
    val mainAppShortName: String? = null,
    val commands: List<BotCommandItem> = emptyList(),
    val boundApps: List<BotBoundApp> = emptyList(),
    val linkedFappAppId: String? = null,
) {
    val canOpenApp: Boolean
        get() = hasMainApp ||
            !miniAppUrl.isNullOrBlank() ||
            !menuButtonUrl.isNullOrBlank() ||
            !mainAppShortName.isNullOrBlank() ||
            boundApps.isNotEmpty() ||
            !linkedFappAppId.isNullOrBlank()

    val openAppLabel: String
        get() = menuButtonText?.takeIf { it.isNotBlank() } ?: "打开应用"
}

data class ModelOption(
    val id: String,
    val label: String,
    val provider: String = "Fabushi",
    val isByok: Boolean = false,
    val contextWindow: Int? = null,
)

// ============================================================================
// Scheduled Tasks & Workflows
// ============================================================================

data class WorkflowSummary(
    val workflowId: String,
    val name: String,
    val description: String = "",
    val ownerBotId: String? = null,
    val enabled: Boolean = true,
    val executionMode: String = "script",
    val scheduleExpression: String = "",
    val timezone: String? = null,
    val misfirePolicy: String = "run_once_on_wake",
    val nextRunAtMs: Long? = null,
    val nextRunFormatted: String? = null,
    val lastRunId: String? = null,
    val lastRunStatus: String? = null,
    val lastRunAtMs: Long? = null,
)

data class WorkflowRunRecord(
    val runId: String,
    val workflowId: String,
    val status: String,
    val dryRun: Boolean = false,
    val triggerSource: String = "manual",
    val llmTokensUsed: Long = 0L,
    val stepsExecuted: Int = 0,
    val startedAtMs: Long = 0L,
    val finishedAtMs: Long? = null,
    val durationMs: Long = 0L,
    val pendingApprovalReason: String? = null,
    val error: String? = null,
    val outputSummary: String? = null,
) {
    val awaitingApproval: Boolean
        get() = !pendingApprovalReason.isNullOrBlank() ||
            status.equals("awaiting_approval", ignoreCase = true) ||
            status.equals("paused_checkpoint", ignoreCase = true) ||
            status.equals("waiting_human", ignoreCase = true)
}

data class SchedulePreviewItem(
    val timestampMs: Long,
    val formatted: String,
)

data class CronJobSummary(
    val jobId: String,
    val name: String,
    val schedule: String,
    val prompt: String,
    val chatId: Long? = null,
    val botId: Long? = null,
    val enabled: Boolean = true,
    val lastRunMs: Long? = null,
    val nextRunMs: Long? = null,
    val lastStatus: String? = null,
)

// ============================================================================
// Unified Phone Control / Computers (Desktop Phase-3 Wire Contract)
// ============================================================================

enum class PhoneRunPolicy(val wire: String) {
    ASK_EVERY_TIME("ask_every_time"),
    ALLOW_READ_ONLY("allow_read_only"),
    ALWAYS_ALLOW_AUTHORIZED("always_allow_authorized"),
    DISABLED("disabled");

    companion object {
        fun fromWire(raw: String?): PhoneRunPolicy =
            entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) } ?: ASK_EVERY_TIME
    }
}

data class ComputerNodeRecord(
    val nodeId: String,
    val displayName: String,
    val kind: String = "local_device",
    val osName: String = "",
    val resolution: String = "",
    val online: Boolean = false,
    val isCurrentDevice: Boolean = false,
    val deviceId: String? = null,
    val runPolicy: PhoneRunPolicy = PhoneRunPolicy.ASK_EVERY_TIME,
    val boundBotIds: List<Long> = emptyList(),
    val lastSeenMs: Long = 0L,
)

data class PendingPhoneCommand(
    val commandId: String,
    val nodeId: String,
    val targetDeviceId: String,
    val callerBotId: Long? = null,
    val callerLabel: String,
    val requiresUserApproval: Boolean,
    val approved: Boolean,
    val operationJson: JSONObject,
    val summary: String = "",
    val createdAtMs: Long = 0L,
)

data class PhoneCommandResult(
    val ok: Boolean,
    val exitCode: Int = if (ok) 0 else 1,
    val stdout: String = "",
    val stderr: String = "",
    val entries: List<String> = emptyList(),
    val dataUrl: String? = null,
    val durationMs: Long = 0L,
)

data class PhoneControlDriverStatus(
    val accessibilityEnabled: Boolean = false,
    val serviceConnected: Boolean = false,
    val androidApiLevel: Int = 0,
    val screenWidth: Int = 0,
    val screenHeight: Int = 0,
    val supportedOps: List<String> = emptyList(),
)

// ============================================================================
// Billing, Providers & Marketplace
// ============================================================================

data class SubscriptionPlan(
    val planId: String,
    val name: String,
    val priceMonthlyCents: Long = 0L,
    val currency: String = "USD",
    val description: String = "",
    val features: List<String> = emptyList(),
)

data class BillingSummary(
    val planId: String = "free",
    val planName: String = "Free",
    val status: String = "active",
    val creditBalanceCents: Long = 0L,
    val currency: String = "USD",
    val renewsAtMs: Long? = null,
)

data class UsageSummary(
    val usedPercent: Double = 0.0,
    val remainingLabel: String = "",
    val periodLabel: String = "",
    val isLimited: Boolean = false,
)

data class ByokProvider(
    val providerId: String,
    val displayName: String,
    val baseUrl: String = "",
    val maskedKey: String = "",
    val models: List<String> = emptyList(),
    val enabled: Boolean = true,
)

data class ApiKeyRecord(
    val keyId: String,
    val name: String,
    val prefix: String = "",
    val scope: String = "default",
    val createdAtMs: Long = 0L,
)

data class MarketplaceItem(
    val id: String,
    val name: String,
    val description: String = "",
    val category: String = "apps",
    val verified: Boolean = false,
    val connected: Boolean = false,
    val authType: String = "none",
    val kind: String = "connector", // "connector" | "plugin" | "agent" | "skill"
    val slug: String = "",
    val tagline: String = "",
    val installs: Long = 0L,
    val brandHex: String? = null,
)

data class MarketplaceConnection(
    val connectionId: String,
    val appId: String,
    val name: String,
    val status: String = "connected",
)

data class MarketplaceCatalogBundle(
    val apps: List<MarketplaceItem> = emptyList(),
    val agents: List<MarketplaceItem> = emptyList(),
    val skills: List<MarketplaceItem> = emptyList(),
    val connections: List<MarketplaceConnection> = emptyList(),
    val isOfflineBundled: Boolean = false,
) {
    val allItems: List<MarketplaceItem>
        get() = apps + agents + skills
}

data class OAuthStartResult(
    val attemptId: String,
    val authorizeUrl: String,
)

// ============================================================================
// Vault, Preferences & Storage
// ============================================================================

data class VaultEnvelopeStatus(
    val initialized: Boolean = false,
    val kdfAlgorithm: String = "",
    val updatedAtMs: Long? = null,
)

data class ProxyConfig(
    val type: String = "direct", // "direct" | "http" | "socks5"
    val host: String = "",
    val port: Int = 0,
    val username: String? = null,
    val password: String? = null,
)

data class AppPreferences(
    val themeMode: String = "system", // "system" | "light" | "dark"
    val language: String = "zh-CN",   // "zh-CN" | "en"
    val notificationsEnabled: Boolean = true,
    val phoneControlEnabled: Boolean = false,
    val phoneControlPolicy: PhoneRunPolicy = PhoneRunPolicy.ASK_EVERY_TIME,
    val keepAwakeWhenLocked: Boolean = true,
    val proxy: ProxyConfig? = null,
)

data class StorageStats(
    val dbBytes: Long = 0L,
    val mediaCacheBytes: Long = 0L,
    val appsBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val cachedChats: Int = 0,
)

// ============================================================================
// Desktop-Aligned Plugin System, MiniApps & Swipe Feed (v2.60.2 Parity)
// ============================================================================

enum class PluginOverlayMode {
    FAPP_LOOPBACK,
    MINIAPP_ONLINE,
    HOSTED_WEB_GAME,
    CODE_SCENE,
}

data class ActivePluginSession(
    val title: String,
    val url: String?,
    val mode: PluginOverlayMode,
    val appId: String? = null,
    val sceneId: String? = null,
    val botUsername: String? = null,
    val shortName: String? = null,
    val chatId: Long? = null,
    val bridgeMode: String = "fabushi_host_v1", // "fabushi_host_v1" | "telegram_webapp" | "none" | "compatReadOnly"
    val initData: String = "",
    val uiSchemaJson: String? = null,
    val webMcpBridgeJs: String? = null,
    val controlsHint: String? = null,
    val tourSupported: Boolean = false,
    val autoPlayTour: Boolean = false,
    val offlineFallback: Boolean = false,
    val fallbackReason: String? = null,
    val allowedNavOrigins: List<String> = emptyList(),
    val canonicalOrigin: String? = null,
    val attributionText: String? = null,
    val dprTier: String = "auto",
)

data class InstalledPlugin(
    val appId: String,
    val slug: String,
    val name: String,
    val version: String,
    val previousVersion: String? = null,
    val description: String = "",
    val category: String = "utilities",
    val trustTier: String = "community",
    val distributionKind: String = "fapp",
    val status: String = "active",
    val enabled: Boolean = true,
    val hasRollback: Boolean = false,
    val hasUi: Boolean = true,
    val swipeFeedEligible: Boolean = false,
    val tourSupported: Boolean = false,
    val autoPlayTour: Boolean = false,
    val controlsHint: String? = null,
    val capabilities: List<String> = emptyList(),
    val slashCommands: List<BotCommandItem> = emptyList(),
    val aiToolNames: List<String> = emptyList(),
    val sourceProtected: Boolean = false,
    val paid: Boolean = false,
    val priceSummary: String? = null,
    val companionBotUsername: String? = null,
    val isFlagship: Boolean = false,
    val crashCount: Int = 0,
    val quarantineReason: String? = null,
    val hostedLaunchUrl: String? = null,
    val bridgeMode: String = "fabushi_host_v1",
    val allowedNavOrigins: List<String> = emptyList(),
    val canonicalOrigin: String? = null,
    val attributionText: String? = null,
    val assetKind: String = "ui_plugin",
    val renderEngine: String = "dom",
    val hasAudio: Boolean = false,
    val coverUrl: String? = null,
)

data class PluginCatalogItem(
    val appId: String,
    val slug: String,
    val name: String,
    val version: String,
    val description: String = "",
    val category: String = "utilities",
    val trustTier: String = "community",
    val distributionKind: String = "fapp",
    val installCount: Long = 0L,
    val isInstalled: Boolean = false,
    val installedVersion: String? = null,
    val hasUi: Boolean = true,
    val swipeFeedEligible: Boolean = false,
    val tourSupported: Boolean = false,
    val autoPlayTour: Boolean = false,
    val controlsHint: String? = null,
    val hostedLaunchUrl: String? = null,
    val coverUrl: String? = null,
    val publisherName: String? = null,
    val domainVerified: Boolean = false,
    val sourceProtected: Boolean = false,
    val paid: Boolean = false,
    val priceSummary: String? = null,
    val allowedNavOrigins: List<String> = emptyList(),
    val canonicalOrigin: String? = null,
    val attributionText: String? = null,
    val bridgeMode: String = "fabushi_host_v1",
    val assetKind: String = "ui_plugin",
    val renderEngine: String = "dom",
    val hasAudio: Boolean = false,
    val reviewScore: Int? = null,
    val iconEmoji: String? = null,
)

data class PluginArchivePreview(
    val appId: String,
    val slug: String,
    val name: String,
    val version: String,
    val description: String = "",
    val packageKind: String = "fapp",
    val sourceFormat: String = "zip",
    val trustTier: String = "community",
    val isUpgrade: Boolean = false,
    val previousVersion: String? = null,
    val requiresPermissionApproval: Boolean = false,
    val requestedCapabilities: List<String> = emptyList(),
    val addedCapabilities: List<String> = emptyList(),
    val removedCapabilities: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val skillsCount: Int = 0,
    val mcpCount: Int = 0,
    val automationsCount: Int = 0,
    val hasUi: Boolean = true,
)

data class PluginLaunchInfo(
    val appId: String,
    val name: String,
    val version: String,
    val distributionKind: String = "fapp",
    val launchUrl: String? = null,
    val baseOrigin: String? = null,
    val bridgeMode: String = "fabushi_host_v1",
    val hasUi: Boolean = true,
    val uiSchemaJson: String? = null,
    val controlsHint: String? = null,
    val tourSupported: Boolean = false,
    val autoPlayTour: Boolean = false,
    val sourceProtected: Boolean = false,
    val companionBotUsername: String? = null,
    val webMcpBridgeJs: String? = null,
    val canonicalOrigin: String? = null,
    val allowedNavOrigins: List<String> = emptyList(),
    val bridgeInjection: String? = null,
    val attributionText: String? = null,
    val assetKind: String = "ui_plugin",
    val renderEngine: String = "dom",
    val hasAudio: Boolean = false,
    val coverUrl: String? = null,
    val offlineMode: Boolean = true,
)

data class MiniAppLaunchResult(
    val launchMode: String = "web_view",
    val webAppUrl: String? = null,
    val appTitle: String = "",
    val botUsername: String = "",
    val shortName: String = "",
    val appId: String? = null,
    val chatId: Long? = null,
    val initData: String = "",
    val uiSchemaJson: String? = null,
    val offlineFallback: Boolean = false,
    val fallbackReason: String? = null,
    val webMcpBridgeJs: String? = null,
)

data class SwipeFeedItem(
    val id: String,
    val sourceKind: String, // "installed_plugin" | "catalog_plugin" | "hosted_web_game" | "code_scene"
    val appId: String? = null,
    val sceneId: String? = null,
    val slug: String = "",
    val title: String,
    val description: String = "",
    val version: String = "",
    val category: String = "scene3d",
    val distributionKind: String = "fapp",
    val installed: Boolean = false,
    val launchUrl: String? = null,
    val tourSupported: Boolean = false,
    val autoPlayTour: Boolean = false,
    val controlsHint: String? = null,
    val coverUrl: String? = null,
    val likeCount: Long = 0L,
    val bookmarkCount: Long = 0L,
    val viewerLiked: Boolean = false,
    val viewerBookmarked: Boolean = false,
    val authorName: String? = null,
    val authorBotId: Long? = null,
    val companionBotUsername: String? = null,
    val assetKind: String = "scene3d",
    val renderEngine: String = "dom",
    val hasAudio: Boolean = false,
    val allowedNavOrigins: List<String> = emptyList(),
    val bridgeMode: String = "fabushi_host_v1",
    val attributionText: String? = null,
    val canonicalOrigin: String? = null,
)

data class PreparedSwipeItem(
    val appId: String,
    val version: String = "",
    val distributionKind: String = "fappBundle",
    val launchUrl: String? = null,
    val baseOrigin: String? = null,
    val bridgeMode: String = "fabushi_host_v1",
    val allowedNavOrigins: List<String> = emptyList(),
    val canonicalOrigin: String? = null,
    val attributionText: String? = null,
    val hydratedEphemeral: Boolean = false,
    val tourSupported: Boolean = false,
    val autoPlayTour: Boolean = false,
    val controlsHint: String? = null,
    val assetKind: String = "scene3d",
    val renderEngine: String = "dom",
    val hasAudio: Boolean = false,
    val coverUrl: String? = null,
)

data class PersonalWebShortcut(
    val shortcutId: String,
    val name: String,
    val url: String,
    val iconEmoji: String = "🌐",
    val category: String = "web",
    val updatedAtMs: Long = 0L,
)

data class SceneComment(
    val commentId: String,
    val authorName: String,
    val content: String,
    val createdAtMs: Long = 0L,
)

// ============================================================================
// Hermes Bot Inspector (SOUL.md / MEMORY.md / Skills / Toolsets / Approvals / Activity)
// ============================================================================

data class BotSoulDoc(
    val botId: Long? = null,
    val personaName: String = "",
    val content: String = "",
    val systemPrompt: String? = null,
    val welcomeMessage: String? = null,
    val model: String? = null,
)

data class BotMemoryDoc(
    val memoryMarkdown: String = "",
    val userMarkdown: String = "",
    val entriesCount: Int = 0,
)

data class BotSkillItem(
    val name: String,
    val description: String = "",
    val category: String = "",
    val content: String = "",
    val enabled: Boolean = true,
    val approved: Boolean = true,
)

data class BotToolsetItem(
    val name: String,
    val label: String = name,
    val description: String = "",
    val enabled: Boolean = true,
    val toolCount: Int = 0,
)

data class HermesApprovalItem(
    val approvalId: String,
    val sessionId: String = "",
    val toolName: String = "",
    val commandPreview: String = "",
    val reason: String = "",
    val riskLevel: String = "medium",
    val status: String = "pending",
    val createdAtMs: Long = 0L,
)

data class ActivityStepItem(
    val eventId: String,
    val kind: String,
    val title: String,
    val detail: String = "",
    val status: String = "completed",
    val statusTone: String = "completed",
    val statusLabel: String = "",
    val sourceRef: String? = null,
    val createdAtMs: Long = 0L,
    val timestampLabel: String = "",
)

data class ActivityTopicSummary(
    val topicId: String,
    val botId: String,
    val kind: String = "chat",
    val title: String,
    val summary: String = "",
    val preview: String = "",
    val status: String = "completed",
    val statusTone: String = "completed",
    val statusLabel: String = "",
    val icon: String = "general",
    val dayBucket: String = "",
    val isScheduled: Boolean = false,
    val isSynthetic: Boolean = false,
    val stepCount: Int = 0,
    val steps: List<ActivityStepItem> = emptyList(),
    val clipboardText: String = "",
    val updatedAtMs: Long = 0L,
)

// ============================================================================
// Realtime Host Events (Section 18.2 + Desktop v2.64.0 Events)
// ============================================================================

sealed class HostEvent {
    data class WsStatus(
        val status: WsConnectionStatus,
        val detail: String? = null,
    ) : HostEvent()

    data class MessageNew(
        val chatId: Long,
        val pts: Long,
        val message: MessageRecord,
    ) : HostEvent()

    data class MessageEdit(
        val chatId: Long,
        val pts: Long,
        val message: MessageRecord,
    ) : HostEvent()

    data class MessageDelete(
        val chatId: Long,
        val pts: Long,
        val messageIds: List<Long>,
    ) : HostEvent()

    data class Typing(
        val chatId: Long,
        val userId: Long,
        val action: String,
    ) : HostEvent()

    data class ReadHistory(
        val chatId: Long,
        val maxId: Long,
        val outbox: Boolean,
    ) : HostEvent()

    data class ReactionUpdated(
        val chatId: Long,
        val messageId: Long,
        val reactions: List<MessageReaction>,
    ) : HostEvent()

    data class PinnedChanged(
        val chatId: Long,
        val pinnedIds: List<Long>,
    ) : HostEvent()

    data class PollUpdated(
        val chatId: Long,
        val messageId: Long,
        val poll: PollInfo,
    ) : HostEvent()

    data class DraftUpdated(
        val chatId: Long,
        val topicId: Long?,
        val draftText: String?,
    ) : HostEvent()

    data class PtsGap(
        val chatId: Long,
        val localPts: Long,
        val remotePts: Long,
    ) : HostEvent()

    data class ComputerCommandDispatched(
        val command: PendingPhoneCommand,
    ) : HostEvent()

    data class ComputerCommandCancelled(
        val commandId: String,
        val computerId: String,
    ) : HostEvent()

    data class BotActivityChanged(
        val chatId: Long,
        val botUserId: Long,
        val state: String,
        val detail: String? = null,
    ) : HostEvent()

    data class AgentFloorChanged(
        val chatId: Long,
        val currentSpeaker: String?,
        val queuedCount: Int,
        val loopHops: Int,
    ) : HostEvent()

    data class AgentHandoff(
        val chatId: Long,
        val fromAgent: String,
        val toAgent: String,
        val hop: Int,
        val maxHops: Int,
    ) : HostEvent()

    data class MiniAppWebMcpCommand(
        val commandJson: JSONObject,
    ) : HostEvent()

    data class MiniAppControlStatus(
        val botUsername: String,
        val shortName: String,
        val chatId: Long,
        val botUserId: Long,
        val appTitle: String,
        val mode: String,
        val statusText: String,
        val activeTool: String? = null,
    ) : HostEvent()

    data class CallbackQueryAnswered(
        val queryId: String,
        val chatId: Long,
        val messageId: Long,
        val text: String? = null,
        val showAlert: Boolean = false,
        val url: String? = null,
    ) : HostEvent()

    data class SceneBridgeEvent(
        val sceneId: String,
        val kind: String,
        val payloadJson: JSONObject,
        val slug: String = sceneId,
        val detail: String? = null,
        val tourSupported: Boolean? = null,
        val tourState: String? = null,
        val tourElapsedSecs: Double? = null,
        val tourDurationSecs: Double? = null,
        val capability: String? = null,
        val fps: Double? = null,
        val dprScale: Double? = null,
        val frameMs: Double? = null,
        val drsScale: Double? = null,
        val governorActive: Boolean? = null,
        val bootMs: Double? = null,
    ) : HostEvent()

    data class PluginShellAction(
        val appId: String,
        val method: String,
        val params: JSONObject,
    ) : HostEvent()

    data class WsAck(
        val clientNonce: Long,
        val messageId: Long,
        val pts: Long,
    ) : HostEvent()

    data class WsError(
        val code: Int,
        val message: String,
    ) : HostEvent()
}

data class PollEventsBatch(
    val events: List<HostEvent>,
    val droppedCount: Long,
    val wsStatus: WsConnectionStatus,
)

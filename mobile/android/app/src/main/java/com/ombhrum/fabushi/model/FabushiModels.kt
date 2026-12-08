package com.ombhrum.fabushi.model

import org.json.JSONObject

/** Strictly 3 primary top-level navigation tabs matching Desktop triad + Telegram iOS simplicity. */
enum class MainTab {
    CHATS,
    TASKS,
    SETTINGS,
}

/** Consolidated single-entry Settings sections (zero duplicate entries). */
enum class SettingsSection {
    OVERVIEW,
    PROFILE_ACCOUNTS,
    APPEARANCE_LANGUAGE,
    PRIVACY_SECURITY,
    NOTIFICATIONS_STORAGE,
    AI_PROVIDERS_BILLING,
    PHONE_CONTROL,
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
    val chatType: Int = 0, // 0=direct, 1=group, 2=channel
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
)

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
)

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
)

data class MarketplaceConnection(
    val connectionId: String,
    val appId: String,
    val name: String,
    val status: String = "connected",
)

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
    val proxy: ProxyConfig? = null,
)

data class StorageStats(
    val dbBytes: Long = 0L,
    val mediaCacheBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val cachedChats: Int = 0,
)

// ============================================================================
// Realtime Host Events (Section 18.2)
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
